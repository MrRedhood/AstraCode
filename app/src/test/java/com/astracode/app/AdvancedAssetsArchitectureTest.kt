package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class AdvancedAssetsArchitectureTest {
    @Test fun singlePathRoundTripsWithoutDiscardingUnsupportedArtwork(){
        listOf("Rectangle","Circle","Diamond").forEach{kind->
            val art=advancedArtworkPreset(kind,3,"#123ABC")
            assertEquals(art,parseAdvancedArtwork(art.svg(),true))
            assertEquals(art,parseAdvancedArtwork(art.vector(),false))
        }
        val valid=advancedArtworkPreset("Diamond",3,"#123ABC").svg()
        assertTrue(runCatching{parseAdvancedArtwork(valid.replace("<path","<path stroke=\"#FFF\""),true)}.isFailure)
        assertTrue(runCatching{parseAdvancedArtwork(valid.replace("</svg>","<script/> </svg>"),true)}.isFailure)
        assertTrue(runCatching{AdvancedArtwork("M 9e999,0 L 2,2 Z","#123ABC")}.isFailure)
        assertTrue(runCatching{advancedAssetPath("../secret.png")}.isFailure)
        val icon=advancedIconFiles("app/src/main/res/drawable/mark.png","launcher","#123ABC")
        assertEquals(3,icon.size)
        assertTrue(icon.getValue("app/src/main/res/mipmap-anydpi-v26/launcher.xml").contains("@drawable/mark"))
        assertTrue(runCatching{advancedIconFiles("app/src/main/res/drawable/mark.png","mark","#123ABC")}.isFailure)
        assertTrue(advancedPaletteXml(listOf("#123456","#ABCDEF"),"shade").contains("shade_2"))
        assertTrue(advancedGradientXml("#112233","#445566",45).contains("android:angle=\"45\""))
        assertTrue(runCatching{advancedGradientXml("#112233","#445566",13)}.isFailure)
    }
    @Test fun binaryPublicationDoesNotOverwriteAndReferencesAreCandidates(){
        val root=Files.createTempDirectory("assets-checked")
        try{
            FileManagementSystem(root).use{storage->
                val target="app/src/main/res/drawable/logo.png"
                val bytes=byteArrayOf(1,2,3,4)
                advancedAssetExport(storage,target,bytes)
                assertArrayEquals(bytes,advancedAssetRead(storage,target))
                assertTrue(runCatching{advancedAssetExport(storage,target,byteArrayOf(7,8,9))}.isFailure)
                assertArrayEquals(bytes,storage.readBytes(target))
                val refs=advancedAssetReferences(target,mapOf("Main.kt" to "val first= R.drawable.logo\nval next=R.drawable.logo2",
                    "layout.xml" to "<ImageView android:src=\"@drawable/logo\"/>","README.md" to "logo.png"))
                assertEquals(3,refs.size)
                assertFalse(refs.any{it.path=="Main.kt"&&it.line==2})
            }
        }finally{root.toFile().deleteRecursively()}
    }
    @Test fun actualStaticModelsDeriveObservedEdgesAndIgnoreCommentedDependencies(){
        val files=mapOf(
            "app/build.gradle.kts" to "dependencies {\nimplementation(project(\":lib\"))\n// implementation(project(\":unrelated\"))\n}",
            "lib/build.gradle.kts" to "implementation(project(\":app\"))",
            "unrelated/build.gradle.kts" to "",
            "app/src/A.kt" to "class Child : Base() {\nfun a() { b() }\nval result = incoming\n}\n// class Ignored\n",
            "lib/src/B.kt" to "open class Base\nfun b() { if (true) println(\"see a()\") }\n// TODO improve"
        )
        val snap=architectSnapshot(files)
        assertTrue(snap.classes.nodes.any{it.name=="Child"})
        assertFalse(snap.classes.nodes.any{it.name=="Ignored"})
        assertTrue(snap.classes.edges.any{it.evidence.contains("inheritance")})
        assertEquals(2,snap.modules.edges.size)
        assertTrue(snap.cycles.any{it.toSet()==setOf(":app",":lib")})
        assertTrue(snap.calls.edges.any{it.from.contains(":a")&&it.to.contains(":b")})
        assertFalse(snap.calls.edges.any{it.from.contains(":b")&&it.to.contains(":a")})
        assertTrue(snap.data.edges.any{it.from.endsWith("incoming")&&it.to.endsWith("result")})
        assertTrue(snap.metrics.any{it.path=="lib/src/B.kt"&&it.todos==1&&it.decisions==1})
        assertTrue(architectBoundaryViolations(snap,"app/ -> lib/").isNotEmpty())
    }
    @Test fun navigationRecognizesAndEditsOnlyLocalDestinations(){
        val path="app/src/main/res/navigation/root.xml"
        val source="""<navigation xmlns:android="http://schemas.android.com/apk/res/android" xmlns:app="http://schemas.android.com/apk/res-auto" android:id="@+id/root">
<fragment android:id="@+id/home" android:name="example.Home"/>
<fragment android:id="@+id/detail" android:name="example.Detail"/>
</navigation>"""
        val original=architectNavigation(path,source)
        assertEquals(2,original.nodes.size)
        assertTrue(original.edges.isEmpty())
        val next=architectAddNavigationAction(path,source,"home","detail","action_home")
        assertEquals(1,architectNavigation(path,next).edges.size)
        assertTrue(runCatching{architectAddNavigationAction(path,next,"home","detail","action_home")}.isFailure)
        assertTrue(runCatching{architectAddNavigationAction(path,source,"home","outside","action_out")}.isFailure)
    }
    @Test fun cmapInspectionMeasuresSpecificFontMappingsNotPlatformFallback(){
        fun fixture(format:Int):ByteArray {
            val length=if(format==12)28 else 32
            val bytes=ByteArray(64+length)
            val buffer=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.BIG_ENDIAN)
            fun u16(at:Int,value:Int){buffer.putShort(at,value.toShort())}
            fun u32(at:Int,value:Int){buffer.putInt(at,value)}
            fun tag(at:Int,value:String){value.toByteArray().copyInto(bytes,at)}
            u32(0,0x10000);u16(4,2)
            tag(12,"maxp");u32(20,44);u32(24,6)
            tag(28,"cmap");u32(36,52);u32(40,12+length)
            u32(44,0x10000);u16(48,400)
            u16(52,0);u16(54,1);u16(56,3);u16(58,if(format==12)10 else 1);u32(60,12)
            val start=64;u16(start,format)
            if(format==12){
                u32(start+4,length);u32(start+12,1);u32(start+16,65);u32(start+20,67);u32(start+24,1)
            }else{
                u16(start+2,length);u16(start+6,4);u16(start+14,67);u16(start+16,65535)
                u16(start+20,65);u16(start+22,65535);u16(start+24,-64);u16(start+26,1)
            }
            return bytes
        }
        for(format in listOf(4,12)){
            val bytes=fixture(format)
            val info=advancedFontCoverage(bytes,"A B D")
            assertEquals(format,info.format)
            assertEquals(3,info.totalMapped)
            assertEquals(2,info.sampleMapped)
            assertEquals(3,info.sampleTotal)
            assertEquals(400,info.glyphCount)
            bytes[40]=127
            assertTrue(runCatching{advancedFontCoverage(bytes,"A")}.isFailure)
        }
    }

    @Test fun lintEvidenceMustHaveExactSingleResourceAndEveryInputByteStillMatched(){
        val root=Files.createTempDirectory("lint-unused").toFile().canonicalFile
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val png="app/src/main/res/drawable/mark.png"
                val font="app/src/main/res/font/type.ttf"
                storage.writeText("Main.kt","fun main() {}")
                storage.writeBytes(png,byteArrayOf(1,2,3))
                storage.writeBytes(font,byteArrayOf(4,5,6))
                val input=advancedLintInputFingerprint(root)
                val report="""<issues format="6" by="lint 9.0">
 <issue id="UnusedResources" severity="Warning" message="The resource R.drawable.mark appears to be unused"><location file="${root.path}/$png"/></issue>
 <issue id="UnusedResources" severity="Warning" message="The resource R.font.type appears to be unused"><location file="src/main/res/font/type.ttf"/><location file="src/main/res/font-hdpi/type.ttf"/></issue>
 <issue id="UnusedResources" severity="Warning" message="The resource R.drawable.other appears to be unused"><location file="$png"/></issue>
 <issue id="UnusedResources" severity="Ignore" message="R.font.type"><location file="$font"/></issue>
 <issue id="ObsoleteLayoutParam" severity="Warning" message="R.font.type"><location file="$font"/></issue>
 <issue id="UnusedResources" severity="Warning" message="R.drawable.mark"><location file="/outside/project/$png"/></issue>
 <issue id="UnusedResources" severity="Warning" message="R.drawable.mark"><location file="app/src/main/res/drawable/mark.xml"/></issue>
 </issues>"""
                storage.writeText(ADVANCED_LINT_REPORT,report)
                assertEquals(setOf(png),advancedLintCandidates(root.path,report))
                val receipt=advancedLintReceipt(storage,root,input,report.toByteArray(),null)
                assertEquals(setOf(png),receipt.assets.keys)
                assertArrayEquals(byteArrayOf(1,2,3),verifyAdvancedLintRemoval(storage,root,receipt,png))
                assertTrue(runCatching{verifyAdvancedLintRemoval(storage,root,receipt,font)}.isFailure)
                storage.writeText(ADVANCED_LINT_REPORT,report.replace("lint 9.0","lint 9.1"))
                assertTrue(runCatching{verifyAdvancedLintRemoval(storage,root,receipt,png)}.isFailure)
                storage.writeText(ADVANCED_LINT_REPORT,report)
                storage.writeText("Main.kt","fun main() { println(1) }")
                assertTrue(runCatching{verifyAdvancedLintRemoval(storage,root,receipt,png)}.isFailure)
                storage.writeText("Main.kt","fun main() {}")
                storage.writeBytes(png,byteArrayOf(1,2,4))
                assertTrue(runCatching{verifyAdvancedLintRemoval(storage,root,receipt,png)}.isFailure)
                assertTrue(runCatching{advancedLintCandidates(root.path,"<!DOCTYPE issues><issues format=\"6\" by=\"lint\"/>")}.isFailure)
            }
        }finally{root.deleteRecursively()}
    }
    @Test fun localDataFlowChainsVersionsAndBindsUniqueCallsWithoutJoiningBranchesOrOverloads(){
        val files=mapOf("Example.kt" to """
fun relay(input: String) {
    val first = input
    var second = first
    second = input
    consume(second)
    ambiguous(second)
}
fun consume(item: String) {
    val finalValue = item
}
fun ambiguous(a: String) {}
fun ambiguous(b: Int) {}
fun separate(input: String) {
    val finalValue = input
}
fun branched(input: String) {
    if (ready) {
        val hidden = input
    }
    consume(input)
}
fun compound(input: String) {
    val early = input
    val unknown = early + suffix
    consume(early)
}
""".trimIndent())
        val graph=architectSnapshot(files).data
        val all=graph.nodes.associateBy{it.id}
        fun has(from:(ArchitectNode)->Boolean,to:(ArchitectNode)->Boolean)=graph.edges.any{edge->
            from(all.getValue(edge.from))&&to(all.getValue(edge.to))
        }
        assertTrue(has({it.name=="input"&&":relay:param:" in it.id},{it.name=="first"&&":relay:" in it.id}))
        assertTrue(has({it.name=="first"&&":relay:" in it.id},{it.name=="second"&&it.kind=="local definition"}))
        assertTrue(has({it.name=="input"&&":relay:param:" in it.id},{it.name=="second"&&it.kind=="assignment version"}))
        assertTrue(has({it.name=="second"&&it.kind=="assignment version"},{it.kind=="argument 1 to consume"}))
        assertFalse(has({it.name=="second"&&it.kind=="local definition"},{it.kind=="argument 1 to consume"}))
        assertTrue(has({it.kind=="argument 1 to consume"&&":relay:" in it.id},{it.name=="item"&&":consume:param:" in it.id}))
        assertTrue(has({it.name=="item"&&":consume:param:" in it.id},{it.name=="finalValue"&&":consume:" in it.id}))
        assertFalse(has({it.kind=="argument 1 to ambiguous"},{":ambiguous:param:" in it.id}))
        assertFalse(graph.nodes.any{it.name=="hidden"})
        assertFalse(graph.nodes.any{":compound:" in it.id&&it.kind=="argument 1 to consume"})
        assertFalse(has({":separate:" in it.id},{":consume:" in it.id}))
    }

    @Test fun hiddenAssetRecoveryOnlyClearsExactReceiptAndPayloadNeverPublishedOutput(){
        val root=Files.createTempDirectory("asset-stage-recovery")
        try{
            FileManagementSystem(root).use{storage->
                val path="app/src/main/res/drawable/kept.png"
                val bytes=byteArrayOf(1,2,3,4)
                val original=byteArrayOf(9,8,7)
                storage.writeBytes(path,original)
                assertTrue(com.astracode.app.storage.WorkspaceSafety.isReservedPath(ADVANCED_ASSET_STAGE_ROOT))
                storage.createDirectory(ADVANCED_ASSET_STAGE_ROOT)
                val receipt=AdvancedAssetStageReceipt(path,bytes.size,contentId(bytes))
                fun stage(id:String,withPayload:Boolean=true):String {
                    val folder="$ADVANCED_ASSET_STAGE_ROOT/$id"
                    storage.createDirectory(folder)
                    storage.writeText("$folder/receipt.txt",receipt.encode())
                    if(withPayload)storage.writeBytes("$folder/payload.bin",bytes)
                    return folder
                }
                val good="asset-12345678-1234-1234-1234-123456789abc"
                val wrong="asset-12345678-1234-1234-1234-123456789abd"
                val unknown="asset-12345678-1234-1234-1234-123456789abe"
                val receiptOnly="asset-12345678-1234-1234-1234-123456789abf"
                val goodFolder=stage(good)
                val wrongFolder=stage(wrong)
                val unknownFolder=stage(unknown)
                val receiptFolder=stage(receiptOnly,false)
                storage.writeBytes("$wrongFolder/payload.bin",byteArrayOf(2,3,4,5))
                storage.writeText("$unknownFolder/user-note.txt","keep")
                var inspected=inspectAdvancedAssetStages(storage).associateBy{it.id}
                assertTrue(inspected.getValue(good).recoverable)
                assertFalse(inspected.getValue(wrong).recoverable)
                assertFalse(inspected.getValue(unknown).recoverable)
                assertFalse(inspected.getValue(receiptOnly).recoverable) // target differs
                val old=inspected.getValue(good)
                storage.writeBytes("$goodFolder/payload.bin",byteArrayOf(8,8,8,8))
                assertTrue(runCatching{cleanAdvancedAssetStage(storage,old)}.isFailure)
                assertTrue(storage.exists("$goodFolder/payload.bin"))
                storage.writeBytes("$goodFolder/payload.bin",bytes)
                inspected=inspectAdvancedAssetStages(storage).associateBy{it.id}
                cleanAdvancedAssetStage(storage,inspected.getValue(good))
                assertFalse(storage.exists(goodFolder))
                assertArrayEquals(original,storage.readBytes(path))
                assertTrue(storage.exists("$wrongFolder/payload.bin"))
                assertTrue(storage.exists("$unknownFolder/user-note.txt"))
                assertTrue(storage.exists("$receiptFolder/receipt.txt"))
                val output="app/src/main/res/drawable/new.png"
                advancedAssetExport(storage,output,bytes)
                assertArrayEquals(bytes,storage.readBytes(output))
                assertEquals(3,inspectAdvancedAssetStages(storage).size)
            }
        }finally{root.toFile().deleteRecursively()}
    }

    @Test fun laterBoundaryMatchAndRepeatedReferencesOnOneLineAreNotLost(){
        val logo="app/src/main/res/drawable/logo.png"
        val prefix="val falsePositive=R.drawable.logo2;"
        val actual=" val first=R.drawable.logo; val second=R.drawable.logo"
        val full="file: $logo; file: logo.png"
        val hits=advancedAssetReferences(logo,mapOf("Main.kt" to (prefix+actual+"\nval other=R.drawable.logo2"),
            "README.md" to full))
        val source=hits.filter{it.path=="Main.kt"}
        assertEquals(2,source.size)
        assertTrue(source.all{it.line==1&&it.evidence=="R.drawable.logo"})
        assertEquals(listOf((prefix+actual).indexOf("R.drawable.logo",prefix.length)+1,(prefix+actual).lastIndexOf("R.drawable.logo")+1),source.map{it.column})
        val paths=hits.filter{it.path=="README.md"}
        assertEquals(listOf(logo,"logo.png"),paths.map{it.evidence})
        assertEquals(listOf(full.indexOf(logo)+1,full.lastIndexOf("logo.png")+1),paths.map{it.column})
    }

}
