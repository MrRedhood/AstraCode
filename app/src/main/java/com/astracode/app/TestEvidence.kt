package com.astracode.app

import android.net.Uri
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import kotlinx.coroutines.*
import org.json.JSONObject

internal const val TEST_EVIDENCE_BYTES=1_048_576
internal const val TEST_EVIDENCE_CASES=2500
internal const val testEvidenceHistorySlot="local-test-evidence-history-v1"

internal enum class TestCaseOutcome(val title:String){PASSED("Passed"),FAILED("Failed"),ERROR("Error"),SKIPPED("Skipped")}

internal data class TestReportCase(
    val suite:String,val className:String,val name:String,val fileHint:String?,val lineHint:Int?,
    val outcome:TestCaseOutcome,val milliseconds:Long?,val message:String,val detail:String
){
    val identity:String=contentId(listOf(suite,className,name).joinToString("\u0000").toByteArray())
    val label:String=listOf(className,name).filter{it.isNotBlank()}.joinToString(" · ").ifBlank{suite}
}

internal data class LocalTestReport(val digest:String,val cases:List<TestReportCase>,val ignoredTimes:Int,val curtailedDetails:Boolean){
    val counts:Map<TestCaseOutcome,Int> by lazy{TestCaseOutcome.entries.associateWith{outcome->cases.count{it.outcome==outcome}}}
    val knownTimeCases:Int by lazy{cases.count{it.milliseconds!=null}}
    val milliseconds:Long by lazy{cases.sumOf{it.milliseconds?:0L}}
    val ambiguousIdentities:Set<String> by lazy{cases.groupingBy{it.identity}.eachCount().filterValues{it>1}.keys}
}

private fun evidencePlain(raw:String,limit:Int):String=cleaned(raw).take(limit).map{ch->
    if((ch.isISOControl()&&ch !in "\n\t")||ch in '\u202a'..'\u202e'||ch in '\u2066'..'\u2069')'�' else ch
}.joinToString("").take(limit)

private fun evidencePathHint(raw:String):String?{
    val value=raw.trim().replace('\\','/')
    if(value.length !in 1..400||value!=cleaned(value)||value.any(Char::isISOControl)||
        value.split('/').any{it==".."||it.startsWith(".astracode-")})return null
    return value
}

private data class ParsingCase(
    val suite:String,val clazz:String,val name:String,val file:String?,val line:Int?,val ms:Long?,val depth:Int,
    var outcome:TestCaseOutcome=TestCaseOutcome.PASSED,val message:StringBuilder=StringBuilder(),val detail:StringBuilder=StringBuilder()
)

/** Report contents are untrusted data. Reject external entities and bound the
 * actual SAX structure before creating local display rows. Do not trust suite counters. */
internal fun parseLocalTestReport(bytes:ByteArray):LocalTestReport{
    require(bytes.size in 1..TEST_EVIDENCE_BYTES){"Select a UTF-8 JUnit XML report within 1 MiB"}
    val decoded=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    require('\u0000' !in decoded&&!decoded.contains("<!DOCTYPE",true)&&!decoded.contains("<!ENTITY",true)&&
        !decoded.contains("http://www.w3.org/2001/XInclude",true)){"Unsafe XML report; DTDs, entities and XInclude are not supported"}
    val rows=mutableListOf<TestReportCase>()
    val suites=mutableListOf<Pair<Int,String>>()
    var current:ParsingCase?=null
    var detailDepth:Int?=null
    val elements=mutableListOf<String>()
    var depth=0;var nodes=0;var root=false;var rootEnded=false;var ignoredTimes=0;var detailBudget=350000;var curtailed=false
    fun appendBounded(out:StringBuilder,chars:CharArray,start:Int,length:Int,limit:Int){
        val n=minOf(length,(limit-out.length).coerceAtLeast(0),detailBudget)
        if(n>0){out.append(chars,start,n);detailBudget-=n}
        if(n<length)curtailed=true
    }
    val handler=object:DefaultHandler(){
        override fun startElement(uri:String?,localName:String?,qName:String?,attrs:Attributes){
            val tag=qName.orEmpty()
            val parent=elements.lastOrNull()
            elements+=tag
            require(++depth<=32&&++nodes<=50000&&attrs.length<=64){"Test report structure exceeds local limits"}
            if(depth==1){require(!root&&tag in setOf("testsuite","testsuites")){"Expected JUnit testsuite or testsuites"};root=true}
            when(tag){
                "testsuite"->{
                    require(current==null&&(parent==null||parent in setOf("testsuite","testsuites"))){"Malformed nested test suite"}
                    suites+=depth to evidencePlain(attrs.getValue("name").orEmpty().ifBlank{"Unnamed suite"},200)
                }
                "testcase"->{
                    require(current==null&&suites.lastOrNull()?.first==depth-1&&parent=="testsuite"&&rows.size<TEST_EVIDENCE_CASES){"Too many tests or malformed nested testcase"}
                    val name=evidencePlain(requireNotNull(attrs.getValue("name")){"Testcase lacks its name"},250)
                    require(name.isNotBlank())
                    val rawTime=attrs.getValue("time")
                    val value=rawTime?.takeIf{it.length<=32}?.toDoubleOrNull()
                    val ms=value?.takeIf{it.isFinite()&&it in 0.0..86400.0}?.let{(it*1000.0).toLong()}
                    if(rawTime!=null&&ms==null)ignoredTimes++
                    val line=attrs.getValue("line")?.toIntOrNull()?.takeIf{it in 1..10_000_000}
                    current=ParsingCase(suites.joinToString(" › "){it.second}.take(400),evidencePlain(attrs.getValue("classname").orEmpty(),240),
                        name,evidencePathHint(attrs.getValue("file").orEmpty()),line,ms,depth)
                }
                "failure","error","skipped"->{
                    val active=current
                    if(active!=null&&depth==active.depth+1){
                        val outcome=when(tag){"error"->TestCaseOutcome.ERROR;"failure"->TestCaseOutcome.FAILED;else->TestCaseOutcome.SKIPPED}
                        fun rank(value:TestCaseOutcome)=when(value){TestCaseOutcome.PASSED->0;TestCaseOutcome.SKIPPED->1;TestCaseOutcome.FAILED->2;TestCaseOutcome.ERROR->3}
                        if(rank(outcome)>rank(active.outcome))active.outcome=outcome
                        val msg=attrs.getValue("message").orEmpty()
                        if(msg.isNotBlank()){
                            if(active.message.isNotEmpty())active.message.append('\n')
                            val chars=msg.toCharArray()
                            appendBounded(active.message,chars,0,chars.size,500)
                        }
                        if(active.detail.isNotEmpty())active.detail.append('\n')
                        detailDepth=depth
                    }
                }
            }
        }
        override fun characters(ch:CharArray,start:Int,length:Int){
            current?.let{active->if(detailDepth!=null)appendBounded(active.detail,ch,start,length,4000)}
        }
        override fun endElement(uri:String?,localName:String?,qName:String?){
            val tag=qName.orEmpty()
            if(detailDepth==depth)detailDepth=null
            if(tag=="testcase"){
                val active=requireNotNull(current)
                require(active.depth==depth)
                rows+=TestReportCase(active.suite,active.clazz,active.name,active.file,active.line,active.outcome,active.ms,
                    evidencePlain(active.message.toString(),500),evidencePlain(active.detail.toString(),4000))
                current=null
            }
            if(tag=="testsuite"){
                require(suites.lastOrNull()?.first==depth)
                suites.removeAt(suites.lastIndex)
            }
            require(elements.lastOrNull()==tag);elements.removeAt(elements.lastIndex)
            if(depth==1)rootEnded=true
            depth--
        }
        override fun error(e:SAXParseException){throw e}
        override fun fatalError(e:SAXParseException){throw e}
        override fun resolveEntity(publicId:String?,systemId:String?):InputSource{throw SAXException("External report entities blocked")}
    }
    val factory=SAXParserFactory.newInstance().apply{
        isNamespaceAware=false;isValidating=false
        try{isXIncludeAware=false}catch(_:UnsupportedOperationException){ }
        runCatching{setFeature("http://xml.org/sax/features/external-general-entities",false)}
        runCatching{setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
        runCatching{setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}
    }
    factory.newSAXParser().parse(InputSource(StringReader(decoded)),handler)
    require(root&&rootEnded&&depth==0&&current==null&&suites.isEmpty()&&elements.isEmpty()){"Incomplete test report"}
    return LocalTestReport(contentId(bytes),rows,ignoredTimes,curtailed)
}

internal suspend fun readTestEvidenceStream(input:InputStream):ByteArray{
    val out=ByteArrayOutputStream()
    val chunk=ByteArray(8192)
    while(true){
        currentCoroutineContext().ensureActive()
        val n=input.read(chunk)
        if(n<0)break
        require(n>0&&out.size()+n<=TEST_EVIDENCE_BYTES){"JUnit XML report exceeds 1 MiB"}
        out.write(chunk,0,n)
    }
    return out.toByteArray()
}
/** The picker may return third-party cloud authorities. Keep its actual read
 * under the shared offline gate; only known built-in local document providers
 * can be read in AstraZero. The callback is injectable for local test fixtures. */
internal suspend fun readPickedTestReport(uri:Uri,open:()->InputStream):LocalTestReport=
    guardedDevelopmentArchiveRead(uri){
        withContext(Dispatchers.IO){
            val bytes=open().use{readTestEvidenceStream(it)}
            parseLocalTestReport(bytes)
        }
    }
internal fun testEvidenceFilePath(path:String):String{
    val safe=WorkspaceSafety.validatePath(path)
    require(safe.length<=500&&safe.endsWith(".xml",true)&&safe==cleaned(safe)&&
        safe.none(Char::isISOControl)&&!isSigningMaterial(safe)&&safe.split('/').none{it.startsWith('.')}){"Choose an explicit saved project XML report"}
    return safe
}
internal fun loadLocalTestReport(storage:WorkspaceStorage,path:String):LocalTestReport{
    require(storage is FileManagementSystem){"Use a private project"}
    val file=testEvidenceFilePath(path)
    require((findWorkspaceEntry(storage,file)?.sizeBytes?:-1L) in 1L..TEST_EVIDENCE_BYTES.toLong()){"Report missing or too large"}
    return parseLocalTestReport(storage.readBytesBounded(file,TEST_EVIDENCE_BYTES.toLong()))
}

internal data class TestSourceCandidate(val path:String,val reason:String,val reportedLine:Int?,val rank:Int)
private val testSourceSuffixes=setOf("kt","java","py","js","mjs","cjs","ts","jsx","tsx")
internal fun testSourcePath(path:String):Boolean=runCatching{
    WorkspaceSafety.validatePath(path)==path&&isAiWorkspaceTextFile(path)&&!isSigningMaterial(path)&&
        path.length<=350&&path==cleaned(path)&&path.none(Char::isISOControl)&&
        path.split('/').none{it.startsWith('.')||it in setOf("build","node_modules","dist")}&&
        path.substringAfterLast('.').lowercase() in testSourceSuffixes
}.getOrDefault(false)

internal fun testReportSources(row:TestReportCase,known:Set<String>):List<TestSourceCandidate>{
    val hint=row.fileHint
    val fileSuffixes=mutableListOf<String>()
    val clazz=row.className.substringBefore('$')
    if(clazz.matches(Regex("[A-Za-z_][A-Za-z0-9_.]{0,200}"))){
        val stem=clazz.replace('.','/')
        fileSuffixes+=stem+".kt";fileSuffixes+=stem+".java"
        if(stem.endsWith("Kt"))fileSuffixes+=stem.removeSuffix("Kt")+".kt"
        // pytest class names may include module and class. Try module prefixes,
        // but report ambiguity instead of guessing between same-named paths.
        val sections=stem.split('/')
        for(n in sections.size downTo maxOf(1,sections.size-2))fileSuffixes+=sections.take(n).joinToString("/")+".py"
    }
    val stack=Regex("""\(([A-Za-z0-9_.+-]{1,180}):([0-9]{1,7})\)""").findAll(row.detail).mapNotNull{m->
        m.groupValues[2].toIntOrNull()?.takeIf{it>0}?.let{m.groupValues[1] to it}
    }.take(50).toList()
    val expectedLeaves=fileSuffixes.map{it.substringAfterLast('/')}.toSet()
    fun suffixMatch(value:String,path:String)=value==path||value.endsWith("/"+path)||path.endsWith("/"+value)
    return known.asSequence().filter(::testSourcePath).mapNotNull{path->
        val leaf=path.substringAfterLast('/')
        val fromHint=hint!=null&&suffixMatch(hint,path)
        val fromClass=fileSuffixes.any{suffixMatch(it,path)}
        val fromLeaf=leaf in expectedLeaves
        val frame=stack.firstOrNull{it.first==leaf}
        when{
            fromHint->TestSourceCandidate(path,"Report file hint matched saved workspace",row.lineHint?:frame?.second,100)
            fromClass->TestSourceCandidate(path,"Reported class/module matched saved source suffix",frame?.second,85)
            fromLeaf->TestSourceCandidate(path,"Matching class filename; review candidate",frame?.second,60)
            frame!=null->TestSourceCandidate(path,"Stack frame filename candidate",frame.second,40)
            else->null
        }
    }.sortedWith(compareByDescending<TestSourceCandidate>{it.rank}.thenBy{it.path}).take(20).toList()
}

internal fun testEvidenceSourceLine(row:TestReportCase,candidate:TestSourceCandidate,source:String):Int{
    val lines=source.lines()
    val declared=candidate.reportedLine?.takeIf{it in 1..lines.size}
    if(declared!=null)return declared
    val name=row.name.substringBefore('(').substringBefore('[').trim()
    if(name.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,100}"))){
        val expression=Regex("""\b(?:fun\s+|def\s+|(?:void|public|private|protected|static)\s+[^;{}()]*?)"""+Regex.escape(name)+"""\s*\(""")
        val matches=lines.mapIndexedNotNull{index,line->if(expression.containsMatchIn(line.take(2000)))index+1 else null}
        if(matches.size==1)return matches.single()
    }
    return 1
}

/** Store only hashed identities, outcome and measured duration. No report
 * message, filesystem hint, suite, case label, stack trace or raw contents. */
internal data class TestEvidenceObservation(val outcome:TestCaseOutcome,val milliseconds:Long?)
internal data class TestEvidenceSnapshot(val digest:String,val capturedAt:Long,val cases:Map<String,TestEvidenceObservation>,val ambiguous:Set<String>,val total:Int){
    init{
        require(digest.matches(Regex("[a-f0-9]{64}"))&&capturedAt>0&&cases.size<=TEST_EVIDENCE_CASES)
        require((cases.keys+ambiguous).all{it.matches(Regex("[a-f0-9]{64}"))}&&ambiguous.size<=TEST_EVIDENCE_CASES&&total in 0..TEST_EVIDENCE_CASES&&cases.size+2*ambiguous.size<=total&&cases.keys.none{it in ambiguous})
        require(cases.values.all{it.milliseconds==null||it.milliseconds in 0L..86_400_000L})
    }
    companion object{
        fun from(report:LocalTestReport,now:Long):TestEvidenceSnapshot{
            val repeated=report.ambiguousIdentities
            return TestEvidenceSnapshot(report.digest,now,report.cases.filter{it.identity !in repeated}.associate{it.identity to TestEvidenceObservation(it.outcome,it.milliseconds)},repeated,report.cases.size)
        }
    }
}
internal data class TestEvidenceChange(val identity:String,val before:TestCaseOutcome?,val after:TestCaseOutcome?)
internal data class TestEvidenceComparison(val regressions:List<TestEvidenceChange>,val recovered:List<TestEvidenceChange>,val changed:List<TestEvidenceChange>,val new:Int,val missing:Int)
internal fun compareTestEvidence(previous:TestEvidenceSnapshot,current:TestEvidenceSnapshot):TestEvidenceComparison{
    val changed=(previous.cases.keys intersect current.cases.keys).mapNotNull{key->
        val a=previous.cases.getValue(key).outcome;val b=current.cases.getValue(key).outcome
        if(a==b)null else TestEvidenceChange(key,a,b)
    }
    val bad=setOf(TestCaseOutcome.FAILED,TestCaseOutcome.ERROR)
    val regressions=changed.filter{it.before==TestCaseOutcome.PASSED&&it.after in bad}
    val recovered=changed.filter{it.before in bad&&it.after==TestCaseOutcome.PASSED}
    return TestEvidenceComparison(regressions,recovered,changed.filter{it !in regressions&&it !in recovered},
        (current.cases.keys-previous.cases.keys-previous.ambiguous).size,(previous.cases.keys-current.cases.keys-current.ambiguous).size)
}
internal fun encodeTestEvidenceHistory(snapshots:List<TestEvidenceSnapshot>):Map<String,String>{
    require(snapshots.size<=4&&snapshots.map{it.digest}.distinct().size==snapshots.size)
    return snapshots.associate{snap->
        val obj=JSONObject().put("time",snap.capturedAt).put("ambiguous",org.json.JSONArray(snap.ambiguous.toList())).put("total",snap.total)
        val cases=JSONObject()
        snap.cases.forEach{(key,value)->cases.put(key,value.outcome.name+":"+value.milliseconds?.toString().orEmpty())}
        obj.put("cases",cases)
        snap.digest to obj.toString()
    }.also{require(it.values.sumOf{value->value.length}<=2_000_000)}
}
internal fun decodeTestEvidenceHistory(rows:Map<String,String>):List<TestEvidenceSnapshot>{
    require(rows.size<=4&&rows.values.sumOf{it.length}<=2_000_000)
    return rows.map{(digest,body)->
        val obj=JSONObject(body);require(obj.keys().asSequence().toSet()==setOf("time","ambiguous","total","cases"))
        val cases=obj.getJSONObject("cases");require(cases.length()<=TEST_EVIDENCE_CASES)
        val observed=cases.keys().asSequence().associateWith{key->
            val stored=cases.getString(key)
            val parts=stored.split(':');require(parts.size==2)
            TestEvidenceObservation(TestCaseOutcome.valueOf(parts.first()),if(parts[1].isBlank())null else requireNotNull(parts[1].toLongOrNull()))
        }
        val ambiguous=obj.getJSONArray("ambiguous");require(ambiguous.length()<=TEST_EVIDENCE_CASES)
        val ids=(0 until ambiguous.length()).map{ambiguous.getString(it)}
        require(ids.toSet().size==ids.size)
        TestEvidenceSnapshot(digest,obj.getLong("time"),observed,ids.toSet(),obj.getInt("total"))
    }.sortedByDescending{it.capturedAt}
}
internal fun appendTestEvidenceHistory(old:List<TestEvidenceSnapshot>,next:TestEvidenceSnapshot):List<TestEvidenceSnapshot>{
    if(old.any{it.digest==next.digest})return old // repeated identical bytes do not create a new observation
    return (listOf(next)+old).sortedByDescending{it.capturedAt}.take(4)
}

/** Read only the actual selected saved test and exact build profile context,
 * then re-read that context after review before dispatching the supported command. */
internal fun testTargetContextPaths(path:String):Set<String>{
    require(testSourcePath(path))
    val module=Regex("""(?:(.*)/)?src/(?:test|androidTest)/(?:java|kotlin)/.+\.(?:kt|java)""").matchEntire(path)?.groupValues?.get(1)
    if(module==null)return setOf(path)
    val prefix=module.let{if(it.isBlank())"" else it+"/"}
    return linkedSetOf(path,"gradle/wrapper/gradle-wrapper.properties",prefix+"build.gradle.kts",prefix+"build.gradle",
        "settings.gradle.kts","settings.gradle")
}
internal fun loadTestTargetContext(storage:WorkspaceStorage,path:String):Map<String,String>{
    val selected=requireNotNull(projectText(storage,path)){"Selected test source is missing or protected"}
    val rows=linkedMapOf(path to selected)
    for(item in testTargetContextPaths(path)-path){
        projectText(storage,item)?.let{rows[item]=it}
    }
    return rows
}
internal fun reportRerunTarget(path:String,context:Map<String,String>):Pair<LocalTestTarget,String>{
    val target=discoverLocalTests(context).singleOrNull{it.path==path}?:error("Not a uniquely recognized saved local test target")
    return target to resolvedLocalTestCommand(target,context)
}

internal data class LocalReportFile(val path:String,val bytes:Long,val modifiedAt:java.time.Instant)
internal data class ReportDiscovery(val files:List<LocalReportFile>,val capped:Boolean)
/** Search known report roots only, never recurse through arbitrary full build
 * caches. The selected XML file is always parsed separately after review. */
internal suspend fun discoverTestReports(storage:WorkspaceStorage):ReportDiscovery{
    require(storage is FileManagementSystem)
    val roots=mutableListOf("")
    val modules=storage.listDirectory("").filter{it.type==com.astracode.filesystem.FileEntryType.DIRECTORY&&
        !it.name.startsWith('.')&&it.name !in setOf("build","node_modules","dist","vendor","src")}
    val moduleLimit=modules.size>60
    for(module in modules.take(60)){
        currentCoroutineContext().ensureActive()
        if(storage.exists(module.path+"/build.gradle")||storage.exists(module.path+"/build.gradle.kts"))roots+=module.path
    }
    val dirs=roots.flatMap{root->
        val prefix=if(root.isBlank())"" else "$root/"
        listOf(prefix+"build/test-results",prefix+"build/outputs/androidTest-results/connected",prefix+"test-results",prefix+"reports/tests")
    }
    val pending=ArrayDeque<Pair<String,Int>>()
    dirs.filter{storage.exists(it)}.forEach{pending.add(it to 0)}
    val found=mutableListOf<LocalReportFile>();var visited=0;var capped=false
    while(pending.isNotEmpty()){
        currentCoroutineContext().ensureActive()
        val (dir,depth)=pending.removeFirst()
        val entries=try{storage.listDirectory(dir)}catch(_:Exception){continue}
        for(entry in entries){
            if(++visited>2500){capped=true;break}
            if(entry.type==com.astracode.filesystem.FileEntryType.DIRECTORY&&depth<7&&!entry.name.startsWith('.'))pending.add(entry.path to depth+1)
            else if(entry.type==com.astracode.filesystem.FileEntryType.FILE&&entry.sizeBytes in 1L..TEST_EVIDENCE_BYTES.toLong()&&
                runCatching{testEvidenceFilePath(entry.path)}.isSuccess){
                found+=LocalReportFile(entry.path,entry.sizeBytes,entry.modifiedAt)
                if(found.size>=200){capped=true;break}
            }
        }
        if(capped)break
    }
    return ReportDiscovery(found.distinctBy{it.path}.sortedByDescending{it.modifiedAt}.take(80),capped||found.size>80||moduleLimit)
}
