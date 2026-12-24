package com.astracode.app

import org.junit.Assert.*
import org.junit.Test

class WorkspaceProblemsTest {
    @Test fun exactJsonCorrectionsAndRealSyntaxFindings(){
        val source="{\"value\":1,}"
        val inspected=inspectWorkspaceSource("sample.json",source)
        val row=inspected.findings.single{it.kind==WorkspaceProblemKind.SYNTAX}
        assertEquals(WorkspaceProblemLevel.ERROR,row.severity)
        assertEquals(WorkspaceProblemRepair.JSON_TRAILING_COMMA,row.repair)
        assertEquals(1,row.line)
        val correction=prepareProblemRevision(row,source)
        assertEquals("{\"value\":1}",correction.after)
        assertTrue(inspectWorkspaceSource("sample.json",correction.after!!).findings.isEmpty())
        assertTrue(runCatching{prepareProblemRevision(row,source+"\n")}.isFailure)
        assertTrue(inspectWorkspaceSource("broken.json","{ nope").findings.all{it.repair==null})
        val duplicate=inspectWorkspaceSource("duplicate.json","{\"x\":1,\"x\":2}")
        assertTrue(duplicate.findings.any{it.severity==WorkspaceProblemLevel.WARNING})
        assertTrue(inspectWorkspaceSource("layout.xml","<LinearLayout>").findings.isNotEmpty())
        assertTrue(inspectWorkspaceSource("settings.yaml","value: 1\nvalue: 2").findings.isNotEmpty())
        assertTrue(inspectWorkspaceSource("libs.toml","value = 1\nvalue = 2").findings.isNotEmpty())
        assertFalse(workspaceProblemPath("../outside.kt"))
        assertFalse(workspaceProblemPath(".git/settings.json"))
    }
    @Test fun structureTasksComeFromCommentsAndImportSortingIsExact(){
        val source="""package demo
import sample.Z
import sample.A
import sample.Z
fun run() {
    val text = "TODO not a task"
    // TODO improve actual implementation
    /* FIXME second actual task */
    println(text)
}
"""
        val file=inspectWorkspaceSource("Main.kt",source)
        val tasks=file.findings.filter{it.kind==WorkspaceProblemKind.TASK}
        assertEquals(2,tasks.size)
        assertTrue(tasks.any{it.message.contains("improve actual")})
        assertFalse(tasks.any{it.message.contains("not a task")})
        val import=file.findings.single{it.repair==WorkspaceProblemRepair.ORGANIZE_IMPORTS}
        val next=prepareProblemRevision(import,source).after!!
        assertTrue(next.contains("import sample.A\nimport sample.Z"))
        assertEquals(1,Regex("import sample.Z").findAll(next).count())
        assertTrue(inspectWorkspaceSource("Main.kt",next).findings.none{it.repair==WorkspaceProblemRepair.ORGANIZE_IMPORTS})
        assertTrue(inspectWorkspaceSource("Bad.kt","fun bad( {").findings.any{it.kind==WorkspaceProblemKind.STRUCTURE})
    }
    @Test fun compilerTypeCorrectionRequiresExactCurrentTokenAndUnambiguousProjectType(){
        val path="app/src/main/java/demo/Main.kt"
        val source="package demo\nfun main() { val x = Widget() }\n"
        val index=source.lines()[1].indexOf("Widget")+1
        val message="Unresolved reference 'Widget'."
        assertEquals("Widget",unresolvedDiagnosticType(path,2,message,source,index))
        assertNull(unresolvedDiagnosticType(path,2,message,source,1))
        assertNull(unresolvedDiagnosticType(path,2,message,"package demo\n// Widget()",5))
        assertNull(unresolvedDiagnosticType(path,2,message,"package demo\nval x = \"Widget\""))
        val row=WorkspaceProblem(path,contentId(source.toByteArray()),2,index,WorkspaceProblemLevel.ERROR,WorkspaceProblemKind.COMPILER,message,WorkspaceProblemRepair.UNIQUE_LOCAL_IMPORT,"Widget")
        val files=mapOf(path to source,"lib/src/main/java/other/Widget.kt" to "package other\nclass Widget")
        val edit=prepareProblemRevision(row,source,files)
        assertTrue(edit.after!!.contains("import other.Widget"))
        assertTrue(runCatching{prepareProblemRevision(row,source,files+("Duplicate.kt" to "package elsewhere\nclass Widget"))}.isFailure)
    }
    @Test fun verificationUsesKnownCachedGradleOrLocalNodeSyntax(){
        val node="src/index.js"
        assertEquals("node --check './src/index.js'",problemVerificationCommand(node,mapOf(node to "const x=1")))
        val source="app/src/main/java/demo/Main.kt"
        val context=mapOf(source to "package demo\nclass Main","app/build.gradle.kts" to "plugins { id(\"com.android.application\") }",
            "gradle/wrapper/gradle-wrapper.properties" to "distributionUrl=https://services.gradle.org/distributions/gradle-8.13-bin.zip")
        val result=problemVerificationCommand(source,context)
        assertTrue(result.contains("--offline --no-daemon --max-workers=2 :app:assembleDebug"))
        assertTrue(runCatching{problemVerificationCommand(source,context-"gradle/wrapper/gradle-wrapper.properties")}.isFailure)
        assertTrue(runCatching{problemVerificationCommand("config.json",mapOf("config.json" to "{}"))}.isFailure)
    }
    @Test fun actualSavedSourceInspectionRejectsBomMalformedAndOverLimitBytes(){
        val root=java.nio.file.Files.createTempDirectory("bounded-problems")
        try{
            com.astracode.filesystem.FileManagementSystem(root).use{storage->
                storage.writeBytes("good.json","{\"x\":1}".toByteArray())
                storage.writeBytes("bom.json",byteArrayOf(0xef.toByte(),0xbb.toByte(),0xbf.toByte())+"{}".toByteArray())
                storage.writeBytes("bad.json",byteArrayOf(0xff.toByte(),0x01))
                storage.writeBytes("too-big.json",ByteArray(524289){' '.code.toByte()})
                assertEquals("{\"x\":1}",currentProblemSource(storage,"good.json"))
                assertNull(currentProblemSource(storage,"bom.json"))
                assertNull(currentProblemSource(storage,"bad.json"))
                assertNull(currentProblemSource(storage,"too-big.json"))
                val result=kotlinx.coroutines.runBlocking{scanWorkspaceProblems(storage,"")}
                assertEquals(listOf("good.json"),result.files.map{it.path})
                assertEquals(3,result.skipped)
                assertFalse(result.complete)
            }
        }finally{root.toFile().deleteRecursively()}
    }
}
