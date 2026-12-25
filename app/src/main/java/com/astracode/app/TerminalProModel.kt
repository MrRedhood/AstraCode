package com.astracode.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.nio.file.Files

internal data class TerminalSessionDraft(val id:Int,val name:String,val relative:String)
internal data class TerminalLayoutDraft(val sessions:List<TerminalSessionDraft>,val active:Int,val secondary:Int?)
internal enum class TerminalShellProfile(val tool:String,val title:String) {
    BASH("bash","Bash"), SH("sh","POSIX sh"), ZSH("zsh","Zsh"), FISH("fish","Fish")
}
internal data class CommandBookmark(val name:String,val command:String)

private fun terminalProfileKey(root:File):String =
    MessageDigest.getInstance("SHA-256").digest(root.canonicalPath.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/** Persist only explicitly reviewed launch settings. No PTY transcripts/history, process IDs or input replay. */
internal class TerminalProStore(context:Context,private val root:File) {
    private val preferences=context.applicationContext.getSharedPreferences("terminal_pro_v1",Context.MODE_PRIVATE)
    private val key=terminalProfileKey(root)
    private fun get(field:String)=preferences.getString(key+"."+field,null)
    private fun set(field:String,value:String){require(preferences.edit().putString(key+"."+field,value).commit()){"Could not save settings"}}
    fun directory(relative:String):File = terminalLocalDirectory(root,relative)
    fun layout():TerminalLayoutDraft?=runCatching{
        val json=JSONObject(get("layout")?:return@runCatching null)
        val array=json.getJSONArray("sessions")
        require(array.length() in 1..4)
        val sessions=(0 until array.length()).map { i ->
            val row=array.getJSONObject(i)
            val draft=TerminalSessionDraft(row.getInt("id"),row.getString("name"),row.getString("directory"))
            require(draft.id in 1..1000000&&draft.name.matches(Regex("[A-Za-z0-9 _.-]{1,32}")))
            // A moved or deleted folder does not make the saved layout unrecoverable.
            if(runCatching{directory(draft.relative)}.isFailure)draft.copy(relative="")else draft
        }
        require(sessions.map{it.id}.distinct().size==sessions.size&&sessions.first().id==1)
        require(sessions.map{it.name}.distinct().size==sessions.size)
        val active=json.getInt("active")
        val secondary=json.optInt("secondary",-1).takeIf{it>0}
        require(sessions.any{it.id==active}&&(secondary==null||secondary!=active&&sessions.any{it.id==secondary}))
        TerminalLayoutDraft(sessions,active,secondary)
    }.getOrNull()
    fun saveLayout(layout:TerminalLayoutDraft){
        require(layout.sessions.size in 1..4)
        val rows=JSONArray()
        layout.sessions.forEach{session->
            require(session.name.matches(Regex("[A-Za-z0-9 _.-]{1,32}")))
            directory(session.relative)
            rows.put(JSONObject().put("id",session.id).put("name",session.name).put("directory",session.relative))
        }
        set("layout",JSONObject().put("sessions",rows).put("active",layout.active)
            .put("secondary",layout.secondary?:-1).toString())
    }
    fun clearLayout(){require(preferences.edit().remove(key+".layout").commit())}
    fun profile():TerminalShellProfile=TerminalShellProfile.entries.firstOrNull{it.name==get("profile")}?:TerminalShellProfile.BASH
    fun saveProfile(profile:TerminalShellProfile)=set("profile",profile.name)
    fun environment():Map<String,String> = runCatching {
        val value=JSONObject(get("environment")?:return@runCatching emptyMap<String,String>())
        val keys=value.keys().asSequence().toList()
        require(keys.size<=30)
        keys.associateWith{value.getString(it)}.also{all->all.forEach{(name,data)->validateTerminalEnvironment(name,data)}}
    }.getOrDefault(emptyMap())
    fun saveEnvironment(values:Map<String,String>){
        require(values.size<=30)
        val json=JSONObject()
        values.toSortedMap().forEach{(name,data)->validateTerminalEnvironment(name,data);json.put(name,data)}
        set("environment",json.toString())
    }
    fun bookmarks():List<CommandBookmark> = runCatching {
        val value=JSONArray(get("bookmarks")?:return@runCatching emptyList<CommandBookmark>())
        require(value.length()<=30)
        (0 until value.length()).map { i ->
            val item=value.getJSONObject(i)
            CommandBookmark(item.getString("name"),item.getString("command")).also(::validateCommandBookmark)
        }
    }.getOrDefault(emptyList())
    fun saveBookmarks(values:List<CommandBookmark>){
        require(values.size<=30&&values.map{it.name}.distinct().size==values.size)
        val json=JSONArray()
        values.forEach{validateCommandBookmark(it);json.put(JSONObject().put("name",it.name).put("command",it.command))}
        set("bookmarks",json.toString())
    }
}

internal fun terminalLocalDirectory(root:File,relative:String):File{
    require(relative.length<=512&&relative==relative.trim()&&'\\' !in relative&&'\u0000' !in relative)
    require(relative.isEmpty()||relative.split('/').all{it.isNotEmpty()&&it!="."&&it!=".."&&it!=".git"&&!it.startsWith(".astracode-")})
    val base=root.canonicalFile
    val target=File(base,relative)
    val canonical=target.canonicalFile
    require(canonical==target.absoluteFile&&(canonical==base||canonical.path.startsWith(base.path+File.separator))&&canonical.isDirectory){"Choose an existing workspace folder"}
    return canonical
}

/** No loader/path/profile override and no likely credentials in the plain local project profile. */
internal fun validateTerminalEnvironment(name:String,value:String){
    require(name.matches(Regex("[A-Z][A-Z0-9_]{0,49}"))){"Use a capitalized variable name"}
    require(name !in setOf("PATH","HOME","SHELL","PREFIX","PROJECT","TMPDIR","TMP","TEMP","ENV","BASH_ENV","IFS","CDPATH","PWD","OLDPWD","SHELLOPTS","BASHOPTS","PS1","PS4","PROMPT_COMMAND","TERM","TERMINFO","LANG","SUDO_ASKPASS","SSH_ASKPASS","USER","LOGNAME","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","PYTHONPATH","PYTHONHOME","RUBYOPT","PERL5OPT","NODE_OPTIONS","GCONV_PATH","SSL_CERT_FILE","SSL_CERT_DIR","CURL_CA_BUNDLE")&&
        listOf("ASTRA","ANDROID","LC_","LD_","DYLD_","BASH_","GIT_","SSH_","APT_","DPKG_","MAVEN_","GRADLE_","PROOT_","JAVA_").none(name::startsWith)){"This variable is reserved for the runtime"}
    require(!Regex("(?i)(PASSWORD|PASSWD|SECRET|TOKEN|KEY|CREDENTIAL|COOKIE|AUTH)").containsMatchIn(name)){"Do not store credentials here"}
    require(value.length<=1024&&value.none(Char::isISOControl)&&!terminalRetentionSensitive("",name+"="+value)){"Unsafe or sensitive value"}
}

/** The profile may extend the managed launch configuration, never replace existing runtime keys. */
internal fun mergeTerminalProjectEnvironment(runtime:Map<String,String>,custom:Map<String,String>):Map<String,String>{
    require(custom.size<=30)
    custom.forEach{(name,value)->validateTerminalEnvironment(name,value);require(name !in runtime){"This variable is managed by the runtime"}}
    return runtime+custom
}
private const val BOOKMARK_ARGUMENT_MARKER = "{{arg}}"
internal fun validateCommandBookmark(bookmark:CommandBookmark){
    require(bookmark.name.matches(Regex("[A-Za-z0-9 _.-]{1,40}"))&&bookmark.command.length in 1..2048&&
        bookmark.command.none(Char::isISOControl)&&!terminalRetentionSensitive(bookmark.command,"")){"Choose a short, non-sensitive command bookmark"}
}
/** The single optional argument is literal, shell-quoted, and never interpreted during insertion. */
internal fun terminalBookmarkDraft(bookmark:CommandBookmark,argument:String):String{
    validateCommandBookmark(bookmark)
    require(argument.length<=512&&argument.none(Char::isISOControl)&&!terminalRetentionSensitive("",argument))
    // Only substitute a standalone marker; it must not be inside a pre-existing shell quote.
    if(BOOKMARK_ARGUMENT_MARKER !in bookmark.command)return bookmark.command
    require(bookmark.command.none{it=='\''||it=='"'||it=='\u0060'||it=='\\'}&&
        bookmark.command.split(BOOKMARK_ARGUMENT_MARKER).size==2)
    val index=bookmark.command.indexOf(BOOKMARK_ARGUMENT_MARKER)
    require(index==0||bookmark.command[index-1].isWhitespace())
    val end=index+BOOKMARK_ARGUMENT_MARKER.length
    require(end==bookmark.command.length||bookmark.command[end].isWhitespace())
    return bookmark.command.replace(BOOKMARK_ARGUMENT_MARKER,terminalShellQuote(argument))
}
internal fun terminalShellQuote(value:String)="'"+value.replace("'","'\\''")+"'"

/** Read the tool tokens of simple commands / pipelines; complex syntax is explicitly not guessed. */
internal fun terminalDependencyNames(input:String):List<String>{
    require(input.length in 1..2048&&!input.any{it in listOf('\n','\r','\u0000','\u0060','$','\\','\'','"','<','>','(',')','{','}','!','*','?','[',']')}){"Use simple commands and pipelines, without substitutions, quotes or shell scripts"}
    require(!Regex("(?<!&)&(?!&)").containsMatchIn(input)){"Background commands require manual dependency review"}
    val tokens=input.split(Regex("\\|\\||&&|[|;]")).map{it.trim()}
    require(tokens.size in 1..12&&tokens.all{it.isNotEmpty()}){"Use a complete simple command or pipeline"}
    return tokens.map{segment->segment.split(Regex("\\s+")).first().also{
        require(it.matches(Regex("[A-Za-z][A-Za-z0-9_.+-]{0,63}"))){"Only simple command names are supported"}}
    }.distinct()
}
internal fun terminalToolSource(runtime:TermuxShell,name:String):TerminalToolSource{
    require(name.matches(Regex("[A-Za-z][A-Za-z0-9_.+-]{0,63}")))
    if(name in setOf("cd","pwd","printf","echo","read","test","export","unset","set","type","command","help","true","false","alias","jobs","wait","kill","umask"))
        return TerminalToolSource.BUILTIN
    if(name=="pkg")return TerminalToolSource.APP_COMMAND
    runtime.availableExecutable(name)?.let{return it.source}
    if(listOf(File("/system/bin",name),File("/system/xbin",name)).any{it.isFile&&it.canExecute()})
        return TerminalToolSource.SYSTEM
    return TerminalToolSource.MISSING
}
internal fun terminalToolAvailable(runtime:TermuxShell,name:String):Boolean=terminalToolSource(runtime,name).available
internal enum class TerminalFilter(val label:String) { ALL("All"), ERRORS("Errors"), WARNINGS("Warnings"), MATCH("Matches") }
internal fun terminalFilteredOutput(output:String,filter:TerminalFilter,query:String):String{
    val clean=safeTerminalDisplay(output.take(20000))
    val pattern=when(filter){TerminalFilter.ERRORS->Regex("(?i)\\b(?:error|fatal|failed|exception|traceback)\\b")
        TerminalFilter.WARNINGS->Regex("(?i)\\b(?:warn|warning|deprecated)\\b");else->null}
    return clean.lineSequence().filter{line->
        (query.isBlank()||line.contains(query,true))&&
            (filter!=TerminalFilter.MATCH||query.isNotBlank())&&(pattern==null||pattern.containsMatchIn(line))
    }.take(300).joinToString("\n")
}
internal data class TerminalMetric(val label:String,val value:Double,val percent:Boolean)
/** Supports explicit two-column comma/tab numeric rows and labeled percentages. No arbitrary output interpreted as progress. */
internal fun terminalMetrics(output:String):List<TerminalMetric>{
    if(terminalRetentionSensitive("",output))return emptyList()
    val rows=safeTerminalDisplay(output.take(20000)).lineSequence().mapNotNull{line->
        val pair=Regex("""^([A-Za-z][A-Za-z0-9 _./-]{0,39})[,:\t]\s*(-?\d{1,9}(?:\.\d{1,5})?)\s*(%)?$""").matchEntire(line.trim())?:return@mapNotNull null
        val n=pair.groupValues[2].toDoubleOrNull()?:return@mapNotNull null
        val percent=pair.groupValues[3]=="%"
        if(!n.isFinite()||n<0.0||percent&&n>100.0)null else TerminalMetric(pair.groupValues[1],n,percent)
    }.take(20).toList()
    // Never compare values of different units.
    return if(rows.map{it.percent}.distinct().size<=1)rows else emptyList()
}
