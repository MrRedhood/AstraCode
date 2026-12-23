package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.w3c.dom.Element

internal data class LocalTestTarget(val path:String,val name:String,val framework:String,val command:String)
private fun localTestSafe(path:String)=runCatching{
    WorkspaceSafety.validatePath(path)==path && isAiWorkspaceTextFile(path) && !isSigningMaterial(path) &&
        path.matches(Regex("[A-Za-z0-9_./+-]{1,220}"))
}.getOrDefault(false)
internal fun discoverLocalTests(sources:Map<String,String>):List<LocalTestTarget>{
    return sources.toSortedMap().entries.asSequence().filter{localTestSafe(it.key)}.flatMap{(path,source)->
        val file=path.substringAfterLast('/')
        val gradle=Regex("""(?:(.*)/)?src/(test|androidTest)/(?:java|kotlin)/.+\.(?:kt|java)""").matchEntire(path)
        when{
            gradle!=null && source.length<=65536 && (Regex("""@(?:org\.junit\.(?:jupiter\.api\.)?)?Test\b""").containsMatchIn(source)||
                Regex("""\bextends\s+TestCase\b""").containsMatchIn(source))->{
                val module=gradle.groupValues[1]
                val modulePath=module.replace('/',':')
                val sourceSet=gradle.groupValues[2]
                val taskPrefix=if(modulePath.isBlank())":" else ":"+modulePath+":"
                val pkg=Regex("""(?m)^\s*package\s+([A-Za-z_][A-Za-z0-9_.]*)\s*;?\s*$""").find(source)?.groupValues?.get(1).orEmpty()
                // JVM class names are conventional filename declarations only, not arbitrary regex matches.
                val cls=file.substringBeforeLast('.')
                val safeClass=cls.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,100}"))&&
                    Regex("""\bclass\s+"""+Regex.escape(cls)+"""\b""").containsMatchIn(source)
                if(!safeClass||module.split('/').any{it.isNotEmpty()&&!it.matches(Regex("[A-Za-z0-9_-]+"))})emptySequence()
                else{
                    val fq=(if(pkg.isBlank())"" else "$pkg.")+cls
                    val prefix=if(module.isBlank())"" else "$module/"
                    val android=(sources[prefix+"build.gradle.kts"].orEmpty()+sources[prefix+"build.gradle"].orEmpty()).contains("com.android.")
                    val command=if(sourceSet=="androidTest") "./gradlew --offline "+taskPrefix+"connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class="+shellQuote(fq)
                    else "./gradlew --offline "+taskPrefix+(if(android)"testDebugUnitTest" else "test")+" --tests "+shellQuote(fq)
                    sequenceOf(LocalTestTarget(path,fq,if(sourceSet=="androidTest")"Android instrumentation" else "Gradle JVM",command))
                }
            }
            path.endsWith(".py")&&(file.startsWith("test_")||file.endsWith("_test.py"))->sequenceOf(LocalTestTarget(path,file,"pytest","python -m pytest "+shellQuote(path)))
            (path.endsWith(".js")||path.endsWith(".mjs")||path.endsWith(".cjs"))&&(file.contains(".test.")||path.startsWith("test/")||path.startsWith("tests/"))->
                sequenceOf(LocalTestTarget(path,file,"Node test","node --test "+shellQuote(path)))
            else->emptySequence()
        }
    }.take(500).toList()
}
internal data class CoverageLine(val number:Int,val hits:Int)
internal data class CoverageFile(val reported:String,val matches:List<String>,val lines:List<CoverageLine>){
    val covered get()=lines.count{it.hits>0}
}
private fun coverageMatch(name:String,known:Set<String>):List<String>{
    require(name.length in 1..500&&name.none(Char::isISOControl))
    val value=name.replace('\\','/')
    require(value.split('/').none{it==".."}){"Report source path traverses directories"}
    // Match only saved known project paths, never open the untrusted path in a report.
    val matched=known.filter{it==value||value.endsWith("/"+it)||it.endsWith("/"+value)}.sorted()
    return if(matched.isNotEmpty())matched.take(20)else emptyList()
}
internal fun parseLcovCoverage(text:String,known:Set<String>):List<CoverageFile>{
    require(text.length in 1..1_048_576&&'\u0000' !in text)
    val files=ArrayList<CoverageFile>()
    var source:String?=null
    val lines=linkedMapOf<Int,Int>()
    fun finish(){
        val name=requireNotNull(source){"Coverage record lacks SF"}
        require(lines.isNotEmpty()){"Coverage record lacks line hits"}
        files+=CoverageFile(name.take(500),coverageMatch(name,known),lines.map{CoverageLine(it.key,it.value)}.sortedBy{it.number})
        require(files.size<=1000){"Too many coverage files"}
        source=null;lines.clear()
    }
    var total=0
    text.lineSequence().forEach{raw->
        val line=raw.trimEnd('\r')
        when{
            line.startsWith("SF:")->{require(source==null){"Unterminated coverage record"};source=line.substring(3)}
            line.startsWith("DA:")->{
                require(source!=null)
                val parts=line.substring(3).split(',')
                require(parts.size in 2..3)
                val number=parts[0].toIntOrNull()?.takeIf{it in 1..10_000_000}?:error("Invalid line number")
                val hits=parts[1].toIntOrNull()?.takeIf{it>=0}?:error("Invalid hit count")
                require(++total<=50000)
                require(number !in lines){"Duplicate line evidence"}
                lines[number]=hits
            }
            line=="end_of_record"->finish()
        }
    }
    require(source==null&&files.isNotEmpty()){"Incomplete or empty LCOV report"}
    return files
}
private fun coverageChildren(parent:Element,tag:String)=(0 until parent.childNodes.length).mapNotNull{parent.childNodes.item(it) as? Element}.filter{it.tagName==tag}
internal fun parseJacocoCoverage(raw:String,known:Set<String>):List<CoverageFile>{
    require(raw.length in 1..1_048_576&&'\u0000' !in raw)
    // JaCoCo's standard DTD declaration is optional metadata. Remove only exact documented declaration.
    val text=raw.replace("""<!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">""","")
    require(!text.contains("<!DOCTYPE",true)&&!text.contains("<!ENTITY",true)&&!text.contains("http://www.w3.org/2001/XInclude",true)){"Unsafe report format"}
    val parser=DocumentBuilderFactory.newInstance().apply{isValidating=false;isNamespaceAware=false;isExpandEntityReferences=false;try{isXIncludeAware=false}catch(_:UnsupportedOperationException){/* XInclude namespace rejected above. */}}.newDocumentBuilder()
    parser.setEntityResolver{_,_->throw SAXException("External entities blocked")}
    val root=parser.parse(InputSource(StringReader(text))).documentElement
    require(root.tagName=="report")
    val files=ArrayList<CoverageFile>();var total=0
    fun scan(parent:Element,depth:Int){
        require(depth<=12)
        coverageChildren(parent,"group").forEach{scan(it,depth+1)}
        coverageChildren(parent,"package").forEach{pkg->
            val packagePath=pkg.getAttribute("name")
            require(packagePath.isEmpty()||packagePath.matches(Regex("[A-Za-z0-9_/$.]+")))
            coverageChildren(pkg,"sourcefile").forEach{source->
                val name=source.getAttribute("name")
                require(name.matches(Regex("[A-Za-z0-9_.+-]{1,180}")))
                val path=if(packagePath.isBlank())name else "$packagePath/$name"
                val values=linkedMapOf<Int,Int>()
                coverageChildren(source,"line").forEach{line->
                    val n=line.getAttribute("nr").toIntOrNull()?.takeIf{it in 1..10_000_000}?:error("Invalid line")
                    val count=line.getAttribute("ci").toIntOrNull()?.takeIf{it>=0}?:error("Invalid covered instruction count")
                    val missed=line.getAttribute("mi").toIntOrNull()?.takeIf{it>=0}?:error("Invalid missed instruction count")
                    if(count>0||missed>0){
                        require(++total<=50000&&n !in values)
                        values[n]=count
                    }
                }
                if(values.isNotEmpty()){
                    require(files.size<1000)
                    files+=CoverageFile(path,coverageMatch(path,known),values.map{CoverageLine(it.key,it.value)}.sortedBy{it.number})
                }
            }
        }
    }
    scan(root,0);require(files.isNotEmpty()){"No source-line coverage"}
    return files
}
internal data class MutantCandidate(val line:Int,val replacement:String,val summary:String)
internal fun localMutationCandidates(path:String,source:String):List<MutantCandidate>{
    require(localTestSafe(path)&&path.substringAfterLast('.').lowercase() in setOf("kt","java","py","js","ts","mjs","cjs")&&
        discoverLocalTests(mapOf(path to source)).isEmpty()&&!path.split('/').any{it in setOf("test","tests","androidTest")}&&source.length<=65536&&cleaned(source)==source)
    require('\r' !in source&&source.endsWith("\n")){"Use LF source ending in newline"}
    return source.dropLast(1).split('\n').mapIndexedNotNull{i,line->
        val match=Regex("""(\s*return\s+)(true|false|True|False|0|1)(;?\s*)""").matchEntire(line)?:return@mapIndexedNotNull null
        val literal=match.groupValues[2]
        val replacement=when(literal){"true"->"false";"false"->"true";"True"->"False";"False"->"True";"0"->"1";else->"0"}
        MutantCandidate(i+1,match.groupValues[1]+replacement+match.groupValues[3],literal+" → "+replacement)
    }.take(24)
}
internal fun localMutationPatch(path:String,source:String,candidate:MutantCandidate):ComparisonPatch{
    require(candidate in localMutationCandidates(path,source)){"Mutation no longer matches source"}
    val lines=source.dropLast(1).split('\n')
    val index=candidate.line-1
    val start=maxOf(0,index-3);val end=minOf(lines.size,index+4)
    require(end-start>=2){"Need surrounding text for safe Git patch"}
    val patch=buildString{
        appendLine("diff --git a/$path b/$path");appendLine("--- a/$path");appendLine("+++ b/$path")
        appendLine("@@ -"+(start+1)+","+(end-start)+" +"+(start+1)+","+(end-start)+" @@")
        for(i in start until end){
            if(i==index){appendLine("-"+lines[i]);appendLine("+"+candidate.replacement)}
            else appendLine(" "+lines[i])
        }
    }
    return validateComparisonPatch(patch)
}
internal fun localMutationSummary(outcome:LocalComparisonTestResult):String{
    if(outcome.baselineExit!=0)return "Baseline did not pass; no mutation conclusion."
    fun result(raw:String)=when(raw){"0"->"Survived: trusted command still passed";"1"->"Rejected by trusted command (verify that tests, not compilation, caused failure)";else->"Indeterminate: "+raw}
    return "Baseline passed.\nMutation A: "+result(outcome.left)+"\nMutation B: "+result(outcome.right)+
        "\nNo source changes applied. This bounded two-variant experiment is not a full-project mutation score."
}

internal fun resolvedLocalTestCommand(target:LocalTestTarget,sources:Map<String,String>):String{
    if(!target.command.startsWith("./gradlew --offline "))return target.command
    require(target in discoverLocalTests(sources)){"Saved test target changed"}
    val version=requireNotNull(pocketGradleVersion(sources["gradle/wrapper/gradle-wrapper.properties"].orEmpty())){"Pin and cache the exact Gradle distribution before running offline tests"}
    val suffix=target.command.removePrefix("./gradlew --offline ")
    val dollar='$'
    return pocketGradleChooser(version)+"\nsh \""+dollar+"astra_gradle\" --offline --no-daemon --max-workers=2 "+suffix
}
