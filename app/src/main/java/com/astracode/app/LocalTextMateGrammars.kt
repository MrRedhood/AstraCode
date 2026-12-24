package com.astracode.app

import android.content.Context
import androidx.compose.ui.text.SpanStyle
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.regex.Pattern

/**
 * Bounded data-only TextMate JSON grammar subset (Java regex dialect).
 * Supports local and explicitly imported scope/repository includes, ordered match and begin/end rules with
 * nested patterns, consuming recursive includes and named capture scopes. Unsupported Oniguruma constructs are refused.
 */
internal object LocalTextMateGrammars {
    const val GRAMMAR_LIMIT=32768
    const val BUNDLE_LIMIT=6*GRAMMAR_LIMIT+4096
    private const val PREF="astracode_textmate_v1"
    private const val MAX_RULES=96
    private const val MAX_SPANS=2500
    private const val ACCESS_LIMIT=350000
    private const val MAX_MATCH_ATTEMPTS=24000
    sealed interface Entry
    data class Reference(val key:String):Entry
    data class Group(val entries:List<Entry>):Entry
    data class Rule(val id:Int,val scope:String?,val begin:Pattern,val end:Pattern?=null,
                    val children:List<Entry> = emptyList(),val contentScope:String?=null,
                    val beginCaptures:Map<Int,String> = emptyMap(),val endCaptures:Map<Int,String> = emptyMap()):Entry
    data class Grammar(val scope:String,val name:String,val extensions:List<String>,val rules:List<Entry>,
                       val repository:Map<String,Entry>,val raw:String)
    // Entries retain their declaring grammar: a local #include inside an imported
    // external grammar must resolve against that grammar, not the host.
    private data class OwnedRule(val owner:Grammar,val rule:Rule)
    private data class IncludeKey(val scope:String,val repositoryKey:String?)
    private fun flatten(entries:List<Entry>,owner:Grammar,available:Map<String,Grammar>):List<OwnedRule>{
        val output=mutableListOf<OwnedRule>()
        var expanded=0
        fun visit(entry:Entry,declaring:Grammar,chain:Set<IncludeKey>,depth:Int){
            require(depth<=8 && ++expanded<=MAX_RULES*4){"Grammar include expansion limit exceeded"}
            when(entry){
                is Rule->{require(output.size<MAX_RULES);output+=OwnedRule(declaring,entry)}
                is Group->entry.entries.forEach{visit(it,declaring,chain,depth+1)}
                is Reference->{
                    val target=if(entry.key.startsWith("#"))declaring else
                        available[entry.key.substringBefore('#')]?:error("Missing imported scope include")
                    val repositoryKey=if('#' in entry.key)entry.key.substringAfter('#') else null
                    val key=IncludeKey(target.scope,repositoryKey)
                    require(key !in chain){"Non-consuming recursive include"}
                    val contents=if(repositoryKey==null)target.rules else
                        listOf(target.repository[repositoryKey]?:error("Missing repository include"))
                    contents.forEach{visit(it,target,chain+key,depth+1)}
                }
            }
        }
        entries.forEach{visit(it,owner,emptySet(),0)}
        return output
    }
    @Volatile private var state:List<Grammar> = emptyList()
    private val scopeName=Regex("[A-Za-z0-9_.-]{1,96}")
    private val extension=Regex("[A-Za-z0-9_+-]{1,24}(?:[.][A-Za-z0-9_+-]{1,24}){0,2}")
    private fun pattern(value:Any?,isEnd:Boolean):Pattern {
        val text=value as? String?:error("Expected a pattern string")
        require(text.length in 1..180){"Pattern length must be 1–180 characters"}
        // No lookarounds, conditionals, inline mode changes, recursion or backreferences.
        require(!Regex("\\\\(?:[1-9]|k|g)").containsMatchIn(text) &&
            !Regex("\\(\\?(?!:)").containsMatchIn(text)){"Unsupported regex construct"}
        val compiled=Pattern.compile(text,Pattern.MULTILINE)
        if(!isEnd)require(!compiled.matcher("").find()){"A match or begin pattern must consume text"}
        return compiled
    }
    fun parse(raw:String, selectedFileTypes:List<String> = emptyList()):Grammar =
        checked(listOf(parseEntryDocument(raw,selectedFileTypes,false))).single()

    private fun parseEntryDocument(raw:String,selectedFileTypes:List<String>,allowDependency:Boolean):Grammar{
        require(raw.toByteArray(Charsets.UTF_8).size<=GRAMMAR_LIMIT)
        val obj=ContractJson(raw,GRAMMAR_LIMIT).parse() as? Map<*,*>?:error("Expected a TextMate grammar object")
        val allowed=setOf("scopeName","name","fileTypes","patterns","repository","uuid","comment","information_for_contributors")
        require(obj.keys.all{it in allowed}){"Unsupported TextMate grammar fields"}
        val scope=obj["scopeName"] as? String?:error("Missing scopeName")
        require(scopeName.matches(scope))
        val label=(obj["name"] as? String?:scope)
        require(label.length in 1..80 && label.none{it.isISOControl()})
        val names=if(obj.containsKey("fileTypes"))obj["fileTypes"] as? List<*>?:error("Invalid fileTypes")
            else selectedFileTypes
        require(names.isNotEmpty() || (allowDependency && obj.containsKey("fileTypes"))){"Choose file extensions or set explicit empty fileTypes for a bundle dependency"}
        require(names.size<=12)
        val extensions=names.map{
            val value=(it as? String?:error("Invalid file type")).lowercase(Locale.ROOT)
            require(extension.matches(value));value
        }
        require(extensions.distinct().size==extensions.size)
        val repo=if(obj.containsKey("repository"))obj["repository"] as? Map<*,*>?:error("Invalid repository") else emptyMap<Any,Any>()
        require(repo.size<=32 && repo.keys.all{it is String&&scopeName.matches(it)})
        fun captures(value:Any?, compiled:Pattern):Map<Int,String>{
            val map=value as? Map<*,*>?:error("Expected capture object")
            require(map.size<=16){"Too many captures"}
            val groupCount=compiled.matcher("").groupCount()
            return map.entries.associate{(key,value)->
                require(key is String && Regex("0|[1-9][0-9]?").matches(key)){"Invalid capture group index"}
                val index=key.toInt()
                require(index<=groupCount){"Capture refers to a missing regex group"}
                val fields=value as? Map<*,*>?:error("Invalid capture")
                require(fields.keys==setOf("name")){"Only named capture scopes are supported"}
                val name=fields["name"] as? String?:error("Invalid capture scope")
                require(scopeName.matches(name))
                index to name
            }
        }
        var count=0
        fun parseEntry(value:Any?,depth:Int):Entry{
            require(depth<=8 && ++count<=MAX_RULES){"Grammar exceeds allowed rules or depth"}
            val id=count
            val rule=value as? Map<*,*>?:error("Expected rule object")
            require(rule.keys.all{it in setOf("include","match","begin","end","name","patterns","comment","captures","beginCaptures","endCaptures","contentName")}){"Unsupported rule field (while or injections not supported)"}
            if(rule.containsKey("include")){
                require(rule.keys.all{it in setOf("include","comment")})
                val include=rule["include"] as? String?:error("Invalid include")
                if(include.startsWith("#")){
                    require(repo.containsKey(include.drop(1))){"Missing repository include"}
                }else{
                    val external=include.substringBefore('#')
                    val key=include.substringAfter('#',"")
                    require(scopeName.matches(external) && ('#' !in include || scopeName.matches(key))){"Unsupported scope include"}
                }
                return Reference(include)
            }
            if(!rule.containsKey("match")&&!rule.containsKey("begin")){
                require(rule.keys.all{it in setOf("patterns","comment")})
                val patterns=rule["patterns"] as? List<*>?:error("Empty rule")
                require(patterns.isNotEmpty())
                return Group(patterns.map{parseEntry(it,depth+1)})
            }
            fun optionalScope(key:String):String?{
                if(!rule.containsKey(key))return null
                val name=rule[key] as? String?:error("Invalid scope")
                require(scopeName.matches(name));return name
            }
            val name=optionalScope("name")
            if(rule.containsKey("match")){
                require(rule.keys.all{it in setOf("match","name","comment","captures")}){"A match rule cannot contain begin/end"}
                val compiled=pattern(rule["match"],false)
                val groups=if(rule.containsKey("captures"))captures(rule["captures"],compiled) else emptyMap()
                require(name!=null||groups.isNotEmpty()){"A match rule needs a scope or named captures"}
                return Rule(id,name,compiled,beginCaptures=groups)
            }
            require(rule.containsKey("end"))
            val begin=pattern(rule["begin"],false)
            val end=pattern(rule["end"],true)
            val patterns=if(rule.containsKey("patterns"))rule["patterns"] as? List<*>?:error("Invalid child patterns") else emptyList<Any>()
            val common=rule.containsKey("captures")
            fun groups(key:String,compiled:Pattern):Map<Int,String> = when{
                rule.containsKey(key)->captures(rule[key],compiled)
                common->captures(rule["captures"],compiled)
                else->emptyMap()
            }
            // Validate common captures even when delimiter-specific fields override them.
            if(common){captures(rule["captures"],begin);captures(rule["captures"],end)}
            return Rule(id,name,begin,end,patterns.map{parseEntry(it,depth+1)},optionalScope("contentName"),
                groups("beginCaptures",begin),groups("endCaptures",end))
        }
        val patterns=obj["patterns"] as? List<*>?:error("Missing patterns")
        require(patterns.isNotEmpty())
        val repository=repo.entries.associate{(key,value)->(key as String) to parseEntry(value,0)}
        val rules=patterns.map{parseEntry(it,0)}
        // Persist an explicit local file association even when upstream grammar
        // gets its extension from an external extension manifest.
        val stored=if(obj.containsKey("fileTypes"))raw else
            raw.trimEnd().dropLast(1)+",\"fileTypes\":["+extensions.joinToString(","){"\"$it\""}+"]}"
        require(stored.toByteArray(Charsets.UTF_8).size<=GRAMMAR_LIMIT)
        return Grammar(scope,label,extensions,rules,repository,stored)
    }
    fun match(path:String):Grammar?{
        val file=path.replace('\\','/').substringAfterLast('/').lowercase(Locale.ROOT)
        return state.asSequence().flatMap{g->g.extensions.asSequence().map{g to it}}
            .filter{(_,ext)->file==ext||file.endsWith(".$ext")}.maxByOrNull{(_,ext)->ext.length}?.first
    }
    fun descriptions():List<String> = state.map{it.name+" · "+it.scope+" · "+(it.extensions.joinToString().ifBlank{"Embedded grammar only"})}
    fun current():List<Grammar> = state
    private fun checked(items:List<Grammar>):List<Grammar>{
        require(items.size<=6)
        require(items.map{it.scope}.distinct().size==items.size)
        require(items.flatMap{it.extensions}.let{it.distinct().size==it.size}){"A file type may belong to only one imported TextMate grammar"}
        val available=items.associateBy{it.scope}
        val validated=mutableSetOf<Pair<String,Int>>()
        val pending=java.util.ArrayDeque<Pair<Grammar,List<Entry>>>()
        items.forEach{owner->
            pending.add(owner to owner.rules)
            owner.repository.values.forEach{pending.add(owner to listOf(it))}
        }
        while(pending.isNotEmpty()){
            val (owner,entries)=pending.removeFirst()
            val rules=flatten(entries,owner,available)
            require(rules.isNotEmpty())
            rules.forEach{(declaring,rule)->
                if(validated.add(declaring.scope to rule.id)&&rule.children.isNotEmpty())pending.add(declaring to rule.children)
            }
        }
        return items.toList()
    }
    @Synchronized fun load(context:Context){
        val raw=context.getSharedPreferences(PREF,Context.MODE_PRIVATE).getString("items","[]")?:"[]"
        state=runCatching{
            val saved=ContractJson(raw,512*1024).parse() as? List<*>?:error("Invalid grammar store")
            checked(saved.map{parseEntryDocument(it as? String?:error("Invalid grammar"),emptyList(),true)})
        }.getOrElse{emptyList()}
    }
    // A bundle is a JSON array of ordinary grammar objects. Parse all members
    // before replacing anything; rejected graph edits leave old rules intact.
    private fun documents(raw:String,selectedFileTypes:List<String>):List<Grammar>{
        if(!raw.trimStart().startsWith("["))return listOf(parseEntryDocument(raw,selectedFileTypes,false))
        require(selectedFileTypes.isEmpty()){"Bundle members declare fileTypes individually"}
        require(raw.toByteArray(Charsets.UTF_8).size<=BUNDLE_LIMIT){"Grammar bundle exceeds size limit"}
        val items=ContractJson(raw,BUNDLE_LIMIT).parse() as? List<*>?:error("Expected grammar array")
        require(items.size in 1..6){"Choose one to six grammar objects"}
        return items.map{item->
            val fields=item as? Map<*,*>?:error("Expected grammar object in bundle")
            // ContractJson already enforces strict JSON, depth and duplicate keys.
            // Re-encode maps to store each member with its own byte limit.
            parseEntryDocument(JSONObject(fields).toString(),emptyList(),true)
        }
    }
    fun parseBundle(raw:String):List<Grammar> = checked(documents(raw,emptyList()))
    @Synchronized fun save(context:Context,raw:String,selectedFileTypes:List<String> = emptyList()){
        val incoming=documents(raw,selectedFileTypes)
        val scopes=incoming.map{it.scope}
        require(scopes.distinct().size==scopes.size){"Duplicate scope in grammar bundle"}
        val next=checked(state.filterNot{it.scope in scopes}+incoming)
        persist(context,next)
    }
    @Synchronized fun reset(context:Context)=persist(context,emptyList())
    private fun persist(context:Context,items:List<Grammar>){
        check(context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit()
            .putString("items",JSONArray(items.map{it.raw}).toString()).commit()){"Could not persist TextMate grammar"}
        state=items
    }
    fun installForTest(items:List<Grammar>){state=checked(items)}
    private class Guard(private val text:String,private val budget:IntArray=intArrayOf(ACCESS_LIMIT),
                        private val from:Int=0,private val to:Int=text.length):CharSequence{
        override val length get()=to-from
        override fun get(index:Int):Char{
            require(index in 0 until length)
            check(--budget[0]>=0){"Grammar evaluation budget exceeded"}
            return text[from+index]
        }
        override fun subSequence(startIndex:Int,endIndex:Int):CharSequence{
            require(startIndex in 0..length&&endIndex in startIndex..length)
            return Guard(text,budget,from+startIndex,from+endIndex)
        }
        override fun toString()=text.substring(from,to)
    }
    private fun style(scope:String)=SpanStyle(color=when{
        scope.startsWith("comment")->SyntaxPalette.Comment
        scope.startsWith("string")->SyntaxPalette.String
        scope.startsWith("keyword")||scope.startsWith("storage")->SyntaxPalette.Keyword
        scope.startsWith("entity.name.function")||scope.startsWith("support.function")->SyntaxPalette.Function
        scope.startsWith("entity.name.type")||scope.startsWith("support.type")->SyntaxPalette.Type
        scope.startsWith("constant.numeric")->SyntaxPalette.Number
        scope.startsWith("constant")->SyntaxPalette.Constant
        scope.startsWith("entity.name.tag")->SyntaxPalette.Tag
        scope.startsWith("entity.other.attribute-name")->SyntaxPalette.Attribute
        scope.startsWith("variable") ->SyntaxPalette.Property
        scope.startsWith("punctuation") ->SyntaxPalette.Annotation
        else->SyntaxPalette.Markup
    })
    // Android's native regex implementation may copy the CharSequence into a
    // String. Guard alone therefore is not a portable ReDoS defense. Decline
    // nested or alternated repeated groups before matching (even on JVM).
    private fun riskyRepeatedGroup(expression:String):Boolean{
        val groups=mutableListOf<Boolean>()
        var inClass=false
        var previousGroupRisk=false
        var previousGroup=false
        var i=0
        while(i<expression.length){
            val c=expression[i++]
            if(c=='\\'){i++;previousGroup=false;continue}
            if(inClass){if(c==']')inClass=false;continue}
            if(c=='['){inClass=true;previousGroup=false;continue}
            when(c){
                '('->{groups.add(false);previousGroup=false
                    if(expression.startsWith("?:",i))i+=2
                }
                ')'->{previousGroupRisk=groups.removeLastOrNull()?:return true;previousGroup=true
                    if(previousGroupRisk&&groups.isNotEmpty())groups[groups.lastIndex]=true
                }
                '*','+','{'->{
                    if(previousGroup&&previousGroupRisk)return true
                    if(groups.isNotEmpty())groups[groups.lastIndex]=true
                    if(c=='{'){val end=expression.indexOf('}',i);if(end>=i)i=end+1}
                    previousGroup=false
                }
                '?','|'->{if(groups.isNotEmpty())groups[groups.lastIndex]=true;previousGroup=false}
                else->previousGroup=false
            }
        }
        return false
    }

    private data class Captured(val group:Int,val start:Int,val end:Int,val scope:String)
    private data class Located(val start:Int,val end:Int,val captures:List<Captured>)
    private data class Hit(val owned:OwnedRule,val found:Located)
    /** Null means budget/unsupported match failure; the caller uses normal lexer fallback. */
    fun render(grammar:Grammar,text:String):List<SyntaxHighlightSpan>?{
        if(text.length>160000)return null
        return try{
            val snapshot=state
            // A stale editor grammar cannot combine with a newer registry.
            val available=if(snapshot.any{it===grammar})snapshot.associateBy{it.scope} else mapOf(grammar.scope to grammar)
            val guarded=Guard(text)
            val output=mutableListOf<SyntaxHighlightSpan>()
            val hazardCache=mutableMapOf<Pattern,Boolean>()
            val flattened=java.util.IdentityHashMap<List<Entry>,List<OwnedRule>>()
            var attempts=0
            fun emit(start:Int,end:Int,scope:String?){
                if(scope==null||end<=start)return
                require(output.size<MAX_SPANS){"Too many TextMate spans"}
                output+=SyntaxHighlightSpan(start,end,style(scope))
            }
            fun locate(pattern:Pattern,from:Int,to:Int,captures:Map<Int,String>):Located?{
                require(++attempts<=MAX_MATCH_ATTEMPTS){"Grammar matching limit exceeded"}
                require(!hazardCache.getOrPut(pattern){riskyRepeatedGroup(pattern.pattern())}){"Potentially expensive repeated group"}
                val matcher=pattern.matcher(guarded).region(from,to).useAnchoringBounds(false)
                if(!matcher.find())return null
                val start=matcher.start();val end=matcher.end()
                val ranges=captures.mapNotNull{(group,scope)->
                    val a=matcher.start(group);val b=matcher.end(group)
                    if(a>=start&&b<=end&&b>a)Captured(group,a,b,scope) else null
                }
                return Located(start,end,ranges)
            }
            fun emitMatched(hit:Located,scope:String?){
                val points=(listOf(hit.start,hit.end)+hit.captures.flatMap{listOf(it.start,it.end)}).distinct().sorted()
                points.zipWithNext().forEach{(a,b)->
                    val captured=hit.captures.filter{it.start<=a&&it.end>=b}.maxByOrNull{it.group}
                    emit(a,b,captured?.scope?:scope)
                }
            }
            var steps=0
            fun scan(owner:Grammar,entries:List<Entry>,from:Int,to:Int,outer:String?,stop:Rule?,depth:Int):Int{
                require(depth<=8){"Recursive grammar depth exceeded"}
                val rules=flattened[entries]?:flatten(entries,owner,available).also{flattened[entries]=it}
                var at=from
                while(at<to){
                    require(++steps<=MAX_SPANS*4){"Grammar evaluation step limit exceeded"}
                    val closing=stop?.let{rule->rule.end?.let{locate(it,at,to,rule.endCaptures)}}
                    var hit:Hit?=null
                    for(owned in rules){
                        val result=locate(owned.rule.begin,at,to,owned.rule.beginCaptures)?:continue
                        if(hit==null||result.start<hit.found.start)hit=Hit(owned,result)
                        if(hit?.found?.start==at)break
                    }
                    val selected=hit
                    if(closing!=null&&(selected==null||closing.start<=selected.found.start)){
                        emit(at,closing.start,outer)
                        emitMatched(closing,stop?.scope)
                        return closing.end
                    }
                    if(selected==null){emit(at,to,outer);return to}
                    val found=selected.found
                    require(found.end>found.start){"Zero-width rule is unsupported"}
                    emit(at,found.start,outer)
                    val rule=selected.owned.rule
                    emitMatched(found,rule.scope)
                    at=if(rule.end==null)found.end else scan(selected.owned.owner,rule.children,found.end,to,rule.contentScope?:rule.scope,rule,depth+1)
                }
                return at
            }
            scan(grammar,grammar.rules,0,text.length,null,null,0)
            output
        }catch(error:Exception){null}catch(error:StackOverflowError){null}
    }
}
