package com.astracode.app

import com.astracode.connectors.ExternalInstructionGuard

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile
import org.json.JSONObject

internal data class ReleaseHandoffReceipt(val commit:String,val source:String,val artifactName:String,val artifactHash:String,val artifactBytes:Long,val certificateHash:String,val buildCommand:String,val testCommand:String,val at:Long,val unitTests:Int,val apkCompatibility:String){
    init{
        require(commit.matches(Regex("[a-f0-9]{40}|[a-f0-9]{64}")) && listOf(source,artifactHash,certificateHash).all{it.matches(Regex("[a-f0-9]{64}"))})
        require(artifactName in setOf("app-release.apk","app-release.aab") && artifactBytes in 1..128L*1024*1024 && at>0 && unitTests>0 && apkCompatibility.length<=1200 && cleaned(apkCompatibility)==apkCompatibility)
        require(listOf(buildCommand,testCommand).all{it.length in 1..4096 && cleaned(it)==it})
    }
    fun encode():String=JSONObject().put("format","astra-release-handoff-1").put("commit",commit).put("observedSource",source)
        .put("artifact",artifactName).put("sha256",artifactHash).put("bytes",artifactBytes).put("certificateSha256",certificateHash)
        .put("buildCommand",buildCommand).put("testCommand",testCommand).put("observedAt",at).put("passingReleaseUnitTests",unitTests).put("apkCompatibility",apkCompatibility)
        .put("scope","Observed local clean source, configured build/test command exit success, fresh unsigned artifact and verified signing. Device install, store policy and publishing not implied.").toString(2)
}
internal fun localReleaseNotes(raw:String):String{
    val rows=raw.lines().mapNotNull{line->
        val parts=line.split('\t',limit=2)
        if(parts.size!=2 || !parts[0].matches(Regex("[a-f0-9]{7,40}")))null
        else cleaned(parts[1]).replace(Regex("[\\p{Cntrl}]")," ").trim().take(220).takeIf{it.isNotBlank() && ExternalInstructionGuard.detect(it).isEmpty()}?.let{ "- "+it+" ("+parts[0]+")" }
    }.take(12)
    require(rows.isNotEmpty()){"No eligible recent commit subjects."}
    return rows.joinToString("\n",prefix="# Release notes draft\n\n")
}
internal fun releaseAssistantCommands(module:String,variant:String,bundle:Boolean,offlineVersion:String?=null):Pair<String,String>{
    require(module.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")) && variant.matches(Regex("[a-z][a-zA-Z0-9]*Release|release")))
    val task=":"+module.replace('/',':')+":"
    val v=variant.replaceFirstChar{it.uppercase()}
    val flags="--no-daemon --max-workers=2 --rerun-tasks -Pandroid.aapt2FromMavenOverride=\"DOLLARPREFIX/bin/aapt2\"".replace("DOLLAR","$")
    val d='$'
    val invocation=if(offlineVersion==null)"sh gradlew " else pocketGradleChooser(offlineVersion)+"sh \"${d}astra_gradle\" --offline "
    return invocation+flags+" "+task+(if(bundle)"bundle" else "assemble")+v to invocation+flags+" "+task+"test"+v+"UnitTest "+task+"lint"+v
}
internal fun buildReleaseHandoff(signed:File,destination:File,receipt:ReleaseHandoffReceipt,notes:String){
    require(signed.isFile && signed.length()==receipt.artifactBytes && signed.inputStream().use{cacheDigest(it)}==receipt.artifactHash)
    require(notes.length in 1..12000 && cleaned(notes)==notes && ExternalInstructionGuard.detect(notes).isEmpty())
    try{
        ZipOutputStream(destination.outputStream()).use{zip->
            zip.putNextEntry(ZipEntry(receipt.artifactName));signed.inputStream().use{check(it.copyTo(zip)==receipt.artifactBytes)};zip.closeEntry()
            zip.putNextEntry(ZipEntry("release-notes.md"));zip.write(notes.toByteArray());zip.closeEntry()
            zip.putNextEntry(ZipEntry("release-receipt.json"));zip.write(receipt.encode().toByteArray());zip.closeEntry()
        }
        ZipFile(destination).use{zip->
            require(zip.entries().asSequence().map{it.name}.toSet()==setOf(receipt.artifactName,"release-notes.md","release-receipt.json"))
            val entry=requireNotNull(zip.getEntry(receipt.artifactName));require(entry.size==receipt.artifactBytes)
            require(zip.getInputStream(entry).use{cacheDigest(it)}==receipt.artifactHash)
        }
    }catch(error:Throwable){destination.delete();throw error}
}

internal fun releaseUnitTestCount(root:File,module:String,variant:String,since:Long):Int{
    require(module.matches(Regex("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*")) && variant.matches(Regex("[a-z][a-zA-Z0-9]*Release|release")))
    val folder=File(root,module+"/build/test-results/test"+variant.replaceFirstChar{it.uppercase()}+"UnitTest")
    require(folder.canonicalFile==folder.absoluteFile)
    val reports=folder.listFiles().orEmpty().filter{it.name.startsWith("TEST-") && it.extension=="xml"}
    require(reports.size<=2000)
    var passed=0
    reports.filter{it.lastModified()>=since-1500}.forEach{file->
        require(file.isFile && file.canonicalFile==file.absoluteFile)
        val header=file.bufferedReader().use{reader->val chars=CharArray(4096);val n=reader.read(chars);if(n>0)String(chars,0,n) else ""}
        val suite=requireNotNull(Regex("<testsuite\\s+[^>]*>").find(header)).value
        fun count(name:String)=requireNotNull(Regex("""\s$name="(\d+)"""").find(suite)?.groupValues?.get(1)?.toIntOrNull())
        require(count("failures")==0 && count("errors")==0)
        val executed=count("tests")-count("skipped")
        require(executed in 0..100000)
        passed+=executed
    }
    require(passed>0){"No fresh passing release unit tests. Add runnable tests before release handoff."}
    return passed
}
