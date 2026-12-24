package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.buildengine.BuildDiagnosticParser
import com.astracode.buildengine.BuildDiagnosticSeverity
import com.astracode.connectors.ActivityKind
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import kotlinx.coroutines.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

internal enum class WorkspaceProblemLevel(val title:String){ERROR("Error"),WARNING("Warning"),INFO("Info")}
internal enum class WorkspaceProblemKind(val title:String){SYNTAX("Syntax"),STRUCTURE("Structure"),CONFIGURATION("Configuration"),TASK("TODO / FIXME"),IMPORTS("Imports"),COMPILER("Compiler"),LIMIT("Analysis limit")}
internal enum class WorkspaceProblemRepair{JSON_TRAILING_COMMA,ORGANIZE_IMPORTS,UNIQUE_LOCAL_IMPORT}
internal data class WorkspaceProblem(
    val path:String,val digest:String,val line:Int?,val column:Int?,val severity:WorkspaceProblemLevel,val kind:WorkspaceProblemKind,
    val message:String,val repair:WorkspaceProblemRepair?=null,val argument:String?=null
)
internal data class InspectedProblemFile(val path:String,val digest:String,val bytes:Long,val findings:List<WorkspaceProblem>,val limited:Boolean)
internal data class WorkspaceProblemScan(val files:List<InspectedProblemFile>,val candidates:Int,val skipped:Int,val capped:Boolean,val reused:Int,val refreshed:Int,val prefix:String){
    val findings:List<WorkspaceProblem> get()=files.flatMap{it.findings}
    val scannedBytes:Long get()=files.sumOf{it.bytes}
    val complete get()=!capped&&skipped==0&&files.size==candidates&&files.none{it.limited}
}
private val problemExtensions=setOf("json","xml","yaml","yml","toml","kt","kts","java","js","mjs","cjs","ts")
internal fun workspaceProblemPath(path:String):Boolean=runCatching{
    WorkspaceSafety.validatePath(path)==path&&isAiWorkspaceTextFile(path)&&!isSigningMaterial(path)&&
        path.length<=350&&path==cleaned(path)&&path.none(Char::isISOControl)&&
        path.split('/').none{it.startsWith('.')||it in setOf("build","dist","node_modules","vendor","secrets","credentials")}&&
        path.substringAfterLast('.').lowercase() in problemExtensions
}.getOrDefault(false)
private fun problemText(raw:String,limit:Int=240):String=cleaned(raw).take(limit).map{
    if((it.isISOControl()&&it !in "\n\t")||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069')'�' else it
}.joinToString("")
private fun maximumProblemChars(path:String):Int=when(path.substringAfterLast('.').lowercase()){
    "yaml","yml","toml"->65536
    "json","xml"->131072
    else->LocalStructure.MAX_SOURCE
}
private fun readProblemSource(storage:WorkspaceStorage,path:String,declaredBytes:Long,checkActive:()->Unit={}):String?{
    if(storage !is FileManagementSystem||!workspaceProblemPath(path)||declaredBytes !in 0L..524288L)return null
    // The inventory is a hint: a concurrent writer may have enlarged or replaced
    // the file. Enforce the source limit in the no-follow fresh byte reader itself.
    val bytes=storage.readBytesBounded(path,524288L,checkActive)
    val text=try{
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }catch(_:CharacterCodingException){return null}
    if(text.startsWith('\uFEFF')||text.length>maximumProblemChars(path)||text!=cleaned(text))return null
    return text
}
internal fun currentProblemSource(storage:WorkspaceStorage,path:String):String?{
    val entry=findWorkspaceEntry(storage,path)?:return null
    return readProblemSource(storage,path,entry.sizeBytes)
}
internal fun inspectWorkspaceSource(path:String,source:String):InspectedProblemFile{
    require(workspaceProblemPath(path)&&source.length<=maximumProblemChars(path)&&source==cleaned(source))
    val bytes=source.toByteArray()
    require(bytes.size<=524288)
    val digest=contentId(bytes)
    val results=mutableListOf<WorkspaceProblem>();var limited=false
    val suffix=path.substringAfterLast('.').lowercase()
    fun add(level:WorkspaceProblemLevel,kind:WorkspaceProblemKind,message:String,line:Int?=null,column:Int?=null,repair:WorkspaceProblemRepair?=null,arg:String?=null){
        if(results.size>=120){limited=true;return}
        results+=WorkspaceProblem(path,digest,line,column,level,kind,problemText(message),repair,arg)
    }
    when(suffix){
        "json","xml"->{
            val issue=if(source.isBlank())LocalEditorIssue(1,1,"Empty "+suffix.uppercase()+" document") else localEditorSyntax(path,source)
            if(issue!=null){
                val repair=if(suffix=="json"&&runCatching{repairOfflineJsonTrailingComma(source)!=null}.getOrDefault(false))WorkspaceProblemRepair.JSON_TRAILING_COMMA else null
                val unsupported=issue.message.contains("not checked",true)||issue.message.contains("limit reached",true)||issue.message.contains("not supported",true)
                if(unsupported)limited=true
                add(if(unsupported)WorkspaceProblemLevel.WARNING else WorkspaceProblemLevel.ERROR,
                    if(unsupported)WorkspaceProblemKind.LIMIT else WorkspaceProblemKind.SYNTAX,issue.message,issue.line,issue.column,repair)
            }else if(suffix=="json"){
                // Existing syntax diagnostics permit duplicate member names. The
                // app's strict contract parser rejects duplicates/complexity; report
                // that distinction rather than declaring all JSON invalid.
                if(runCatching{ContractJson(source).parse()}.isFailure){
                    add(WorkspaceProblemLevel.WARNING,WorkspaceProblemKind.CONFIGURATION,"Accepted syntax; strict local JSON structure/uniqueness validation did not pass.")
                    limited=true
                }
            }
        }
        "yaml","yml","toml"->{
            val check=EditorX.configValidate(if(suffix=="toml")"TOML" else "YAML",source)
            if(!check.supported)limited=true
            check.findings.take(80).forEach{message->
                val location=Regex("""(?i)^line\s+(\d+)(?:,\s*column\s+(\d+))?""").find(message)
                val line=location?.groupValues?.getOrNull(1)?.toIntOrNull()
                val col=location?.groupValues?.getOrNull(2)?.toIntOrNull()
                add(if(check.supported)WorkspaceProblemLevel.ERROR else WorkspaceProblemLevel.WARNING,
                    if(check.supported)WorkspaceProblemKind.CONFIGURATION else WorkspaceProblemKind.LIMIT,message,line,col)
            }
        }
        else->{
            // A lexical syntax tree can locate comments and common delimiter
            // mismatches only. It is not a language compiler or semantic checker.
            val tree=try{LocalStructure.parse(path,source)}catch(_:IllegalArgumentException){null}
            if(tree==null){
                limited=true;add(WorkspaceProblemLevel.WARNING,WorkspaceProblemKind.LIMIT,"Structural scan exceeded the local token/grammar limit.")
            }else{
                if(!tree.valid)add(WorkspaceProblemLevel.WARNING,WorkspaceProblemKind.STRUCTURE,tree.notice.ifBlank{"Structural delimiters may be unbalanced; use the compiler."})
                val marker=Regex("""\b(?:TODO|FIXME|HACK|XXX)\b""")
                for(token in tree.comments){
                    for(hit in marker.findAll(token.text)){
                        if(results.size>=120){limited=true;break}
                        val position=token.start+hit.range.first
                        val line=tree.lineAt(position)
                        val before=source.lastIndexOf('\n',position-1)+1
                        val remaining=token.text.substring(hit.range.first).substringBefore('\n').trim()
                        add(WorkspaceProblemLevel.INFO,WorkspaceProblemKind.TASK,remaining,line,position-before+1)
                    }
                    if(results.size>=120)break
                }
                if(tree.valid&&suffix in setOf("kt","kts","java")){
                    val organized=runCatching{LocalStructure.organizeImports(path,source)}.getOrNull()
                    if(organized!=null&&organized!=source){
                        val first=source.lines().indexOfFirst{it.trimStart().startsWith("import ")}.takeIf{it>=0}?.plus(1)
                        add(WorkspaceProblemLevel.INFO,WorkspaceProblemKind.IMPORTS,"Contiguous explicit imports can be sorted and exact duplicates removed.",first,1,WorkspaceProblemRepair.ORGANIZE_IMPORTS)
                    }
                }
            }
        }
    }
    return InspectedProblemFile(path,digest,bytes.size.toLong(),results,limited)
}
internal suspend fun scanWorkspaceProblems(storage:WorkspaceStorage,prefix:String,previous:WorkspaceProblemScan?=null):WorkspaceProblemScan{
    require(storage is FileManagementSystem)
    val scope=prefix.trim().removeSuffix("/")
    if(scope.isNotBlank())WorkspaceSafety.validatePath(scope)
    val inventory=requireNotNull(chatSnapshot(storage)){"Project inventory exceeded a safe scan or could not be read"}
    val candidates=inventory.values.filter{workspaceProblemPath(it.path)&&(scope.isBlank()||it.path==scope||it.path.startsWith("$scope/"))}.sortedBy{it.path}
    val cached=previous?.takeIf{it.prefix==scope}?.files?.associateBy{it.path}.orEmpty()
    val rows=mutableListOf<InspectedProblemFile>();var skipped=0;var capped=false;var reused=0;var refreshed=0;var bytes=0L;var findings=0
    val scanContext=currentCoroutineContext()
    for(entry in candidates){
        currentCoroutineContext().ensureActive()
        if(entry.sizeBytes !in 0L..524288L){skipped++;continue}
        if(rows.size>=1200||bytes+entry.sizeBytes>16L*1024*1024||findings>=3000){capped=true;break}
        val source=try{readProblemSource(storage,entry.path,entry.sizeBytes){scanContext.ensureActive()}}catch(e:CancellationException){throw e}catch(_:Exception){null}
        if(source==null){skipped++;continue}
        val observedBytes=source.toByteArray()
        if(bytes+observedBytes.size>16L*1024*1024){capped=true;break}
        val digest=contentId(observedBytes)
        val old=cached[entry.path]?.takeIf{it.digest==digest&&!it.limited}
        val observed=if(old!=null){reused++;old}else{
            refreshed++
            try{inspectWorkspaceSource(entry.path,source)}catch(e:CancellationException){throw e}catch(_:Exception){
                InspectedProblemFile(entry.path,digest,observedBytes.size.toLong(),
                    listOf(WorkspaceProblem(entry.path,digest,null,null,WorkspaceProblemLevel.WARNING,WorkspaceProblemKind.LIMIT,"Local analyzer rejected this source; inspect manually.")),true)
            }
        }
        val remaining=3000-findings
        val subset=observed.findings.take(remaining)
        rows+=observed.copy(findings=subset,limited=observed.limited||subset.size!=observed.findings.size)
        findings+=subset.size;bytes+=observed.bytes
        if(subset.size!=observed.findings.size){capped=true;break}
    }
    return WorkspaceProblemScan(rows,candidates.size,skipped,capped,reused,refreshed,scope)
}

/** Only recognize an uppercase simple Kotlin/JVM type exactly in a diagnostic
 * line's current non-comment/non-string source. Never interpret build output as commands. */
internal fun unresolvedDiagnosticType(path:String,line:Int,message:String,source:String,column:Int?=null):String?{
    if(path.substringAfterLast('.').lowercase() !in setOf("kt","java")||line<=0)return null
    val match=Regex("""^Unresolved reference\s*:?\s*['"]?([A-Z][A-Za-z0-9_]{0,63})['"]?\.?\s*$""",RegexOption.IGNORE_CASE).matchEntire(message.trim())?:return null
    val name=match.groupValues[1]
    if(!name.first().isUpperCase())return null
    val masked=scopedMasked(path,source).lineSequence().drop(line-1).firstOrNull()?.take(3000)?:return null
    val token=Regex("""(?<![A-Za-z0-9_$])"""+Regex.escape(name)+"""(?![A-Za-z0-9_$])""")
    return name.takeIf{token.findAll(masked).any{hit->column==null||column>0&&column-1 in hit.range}}
}
internal data class WorkspaceCompilerScan(val recognized:Int,val findings:List<WorkspaceProblem>,val capped:Boolean)
internal fun inspectCompilerProblems(storage:WorkspaceStorage,log:String):WorkspaceCompilerScan{
    require(storage is FileManagementSystem&&log.length<=100000)
    val parser=BuildDiagnosticParser()
    val recognized=parser.parse(log,storage.rootDirectory.toFile()).distinctBy{listOf(it.path,it.line,it.column,it.message)}
    val rows=mutableListOf<WorkspaceProblem>();var bytes=0L;var capped=recognized.size>150
    // Read each referenced source only once, and discard it before the next file.
    for((path,diagnostics) in recognized.take(150).groupBy{it.path}){
        if(!workspaceProblemPath(path))continue
        val source=runCatching{currentProblemSource(storage,path)}.getOrNull()?:continue
        val size=source.toByteArray().size
        if(bytes+size>16L*1024*1024){capped=true;break}
        bytes+=size
        val digest=contentId(source.toByteArray());val lineCount=source.lineSequence().count()
        for(diagnostic in diagnostics){
            if(diagnostic.line !in 1..lineCount)continue
            val type=unresolvedDiagnosticType(path,diagnostic.line,diagnostic.message,source,diagnostic.column)
            rows+=WorkspaceProblem(path,digest,diagnostic.line,diagnostic.column,
                when(diagnostic.severity){BuildDiagnosticSeverity.ERROR->WorkspaceProblemLevel.ERROR;BuildDiagnosticSeverity.WARNING->WorkspaceProblemLevel.WARNING;else->WorkspaceProblemLevel.INFO},
                WorkspaceProblemKind.COMPILER,problemText(diagnostic.message),if(type==null)null else WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT,type)
        }
    }
    return WorkspaceCompilerScan(recognized.size,rows,capped)
}
internal fun prepareProblemRevision(row:WorkspaceProblem,source:String,allSources:Map<String,String> = emptyMap()):Revision{
    require(workspaceProblemPath(row.path)&&contentId(source.toByteArray())==row.digest){"Saved source changed since inspection"}
    val after=when(row.repair){
        WorkspaceProblemRepair.JSON_TRAILING_COMMA->requireNotNull(repairOfflineJsonTrailingComma(source)){"No deterministic trailing-comma correction remains"}
        WorkspaceProblemRepair.ORGANIZE_IMPORTS->LocalStructure.organizeImports(row.path,source)
        WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT->{
            val name=requireNotNull(row.argument)
            check(unresolvedDiagnosticType(row.path,requireNotNull(row.line),row.message,source,row.column)==name){"Current source does not contain the reported type token"}
            require(allSources[row.path]==source)
            proposeLocalTypeImport(row.path,allSources,name).updated
        }
        null->error("No deterministic correction for this finding")
    }
    require(after!=source&&after==cleaned(after)&&after.toByteArray().size<=524288)
    if(row.repair==WorkspaceProblemRepair.JSON_TRAILING_COMMA)require(localEditorSyntax(row.path,after)==null)
    if(row.repair in setOf(WorkspaceProblemRepair.ORGANIZE_IMPORTS,WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT))
        require(LocalStructure.parse(row.path,after).valid){"Proposed source does not pass bounded structural verification"}
    return Revision(row.path,source,after)
}
/** Reviewed deterministic text correction uses the same workspace queue,
 * protected-path rules, pending transaction journal and source-history record.
 * A scoped checkpoint avoids rescanning large unrelated project contents. */
internal suspend fun DevelopmentRun.applyReviewedProblemRevision(row:WorkspaceProblem,edit:Revision){
    require(row.path==edit.path&&workspaceProblemPath(edit.path)&&edit.before!=null&&edit.after!=null&&edit.before!=edit.after&&edit.after==cleaned(edit.after))
    authorize(ChatTool.WRITE,"Apply deterministic reviewed correction to "+edit.path)
    check(gate.review("Apply exact reviewed correction?",edit.diff()+"\nCreate a fresh scoped Source tools undo checkpoint for this file. No unrelated source or build files are changed.","Apply correction"))
    withGuardedLocalMutation{
        val latest=withContext(Dispatchers.IO){
            val current=requireNotNull(projectText(storage,edit.path))
            val candidates=if(row.repair==WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT)projectSources(storage) else emptyMap()
            prepareProblemRevision(row,current,candidates)
        }
        check(latest==edit){"Deterministic source/declaration evidence changed after review; prepare a new correction"}
        withContext(NonCancellable+Dispatchers.IO){
            ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(edit.path))
            check(projectText(storage,edit.path)==edit.before){"Saved source changed during review"}
            check(records.read("pending").isEmpty()){"Recover interrupted edits first"}
            records.save("checkpoint",mapOf(edit.path to requireNotNull(edit.before),
                "@paths" to edit.path,"@time" to System.currentTimeMillis().toString(),"@turn" to java.util.UUID.randomUUID().toString()))
            ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(edit.path))
            applyRevisions(storage,records,listOf(edit))
        }
        refresh(mapOf(edit.path to ActivityKind.EDITED))
    }
    event("Applied reviewed local correction to "+edit.path)
    inspect()
}
internal fun verificationContextPaths(path:String):Set<String>{
    require(workspaceProblemPath(path))
    val layout=Regex("""(?:(.*)/)?src/(main|test|androidTest)/(?:java|kotlin)/.+\.(?:java|kt)""").matchEntire(path)
        ?:return setOf(path)
    val prefix=layout.groupValues[1].let{if(it.isBlank())"" else it+"/"}
    return linkedSetOf(path,prefix+"build.gradle",prefix+"build.gradle.kts","gradle/wrapper/gradle-wrapper.properties","settings.gradle","settings.gradle.kts")
}
internal fun loadProblemVerificationContext(storage:WorkspaceStorage,path:String):Map<String,String>{
    val actual=requireNotNull(projectText(storage,path)){"Source missing or protected"}
    val result=linkedMapOf(path to actual)
    for(extra in verificationContextPaths(path)-path)projectText(storage,extra)?.let{result[extra]=it}
    return result
}
internal fun problemVerificationCommand(path:String,context:Map<String,String>):String{
    require(path in context&&workspaceProblemPath(path))
    val suffix=path.substringAfterLast('.').lowercase()
    if(suffix in setOf("js","mjs","cjs"))return "node --check "+shellQuote("./"+path)
    val layout=Regex("""(?:(.*)/)?src/(main|test|androidTest)/(?:java|kotlin)/.+\.(?:java|kt)""").matchEntire(path)
        ?:error("No supported compiler task for this saved path; local analyzer verification is available")
    val module=layout.groupValues[1];val sourceSet=layout.groupValues[2]
    require(module.isBlank()||module.split('/').all{it.matches(Regex("[A-Za-z0-9_-]+"))})
    val prefix=if(module.isBlank())"" else "$module/"
    val build=context[prefix+"build.gradle.kts"].orEmpty()+context[prefix+"build.gradle"].orEmpty()
    val android=("com.android." in build||"libs.plugins.android.application" in build||"libs.plugins.android.library" in build)
    val gradleTask=when{
        android&&sourceSet=="main"->"assembleDebug"
        android&&sourceSet=="test"->"testDebugUnitTest"
        android&&sourceSet=="androidTest"&&suffix=="kt"->"compileDebugAndroidTestKotlin"
        android&&sourceSet=="androidTest"->"compileDebugAndroidTestJavaWithJavac"
        !android&&sourceSet=="test"&&build.isNotBlank()->"test"
        !android&&sourceSet=="main"&&suffix=="kt"&&build.contains("kotlin",true)->"compileKotlin"
        !android&&sourceSet=="main"&&suffix=="java"&&build.contains("java",true)->"compileJava"
        else->error("Could not confirm a conventional Gradle compile/test target from the saved module configuration")
    }
    val version=requireNotNull(pocketGradleVersion(context["gradle/wrapper/gradle-wrapper.properties"].orEmpty())){"Pin and cache the project's exact Gradle distribution before verification"}
    val task=(if(module.isBlank())":" else ":"+module.replace('/',':')+":")+gradleTask
    val dollar='$'
    return pocketGradleChooser(version)+"\nsh \""+dollar+"astra_gradle\" --offline --no-daemon --max-workers=2 "+task
}
