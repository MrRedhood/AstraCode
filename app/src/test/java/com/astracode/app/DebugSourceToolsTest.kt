package com.astracode.app

import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class DebugSourceToolsTest {
    @Test fun actualJdwpPathlessMetadataOnlyMatchesKnownSources(){
        val frame=DebugStackFrame(1,DebugLocation(1,2,3,4),"demo.Worker.run:3","demo.Worker","Worker.kt",3)
        val path="app/src/main/java/demo/Worker.kt"
        val candidates=debugSourceCandidates(frame,setOf(path,"lib/src/main/java/other/Worker.kt","../Worker.kt","build/Worker.kt"))
        assertEquals(path,candidates.first().path)
        assertTrue(candidates.first().packagePathMatch)
        assertTrue(candidates.none{it.path.startsWith("../")||it.path.startsWith("build")})
        assertTrue(debugSourceCandidates(frame.copy(sourceFile="../Worker.kt"),setOf(path)).isEmpty())
        assertTrue(debugSourceCandidates(frame.copy(sourceFile=null),setOf(path)).isEmpty())
        val root=Files.createTempDirectory("debug-source-peek")
        try{
            FileManagementSystem(root).use{storage->
                val source="package demo\nclass Worker {\n    fun run() {}\n}"
                storage.writeText(path,source)
                val peek=loadDebugSourcePeek(storage,frame,candidates.first())
                assertTrue(peek.packageMatches);assertEquals(3,peek.line);assertTrue(peek.excerpt.contains("▶ 3:"))
                assertEquals(contentId(source.toByteArray()),peek.digest)
                assertTrue(runCatching{loadDebugSourcePeek(storage,frame.copy(sourceLine=100),candidates.first())}.isFailure)
                storage.writeText(path,source.replace("package demo","package other"))
                assertFalse(loadDebugSourcePeek(storage,frame,candidates.first()).packageMatches)
            }
        }finally{root.toFile().deleteRecursively()}
    }
    @Test fun reusableBreakpointsPersistOnlyValidatedClassAndLine(){
        val first=DebugBreakpointPreset("demo.app","demo.Worker",10,"Worker start")
        val second=DebugBreakpointPreset("demo.app","demo.Outer\$Inner",24,"Inner")
        val state=updateDebugBreakpointPresets(listOf(first),second)
        assertEquals(state.sortedBy{it.binaryClass},decodeDebugBreakpointPresets(encodeDebugBreakpointPresets(state)))
        val edited=updateDebugBreakpointPresets(state,first.copy(label="Changed"))
        assertEquals(2,edited.size);assertEquals("Changed",edited.single{it.id==first.id}.label)
        assertTrue(runCatching{DebugBreakpointPreset("demo.app","../Outside",5,"Unsafe")}.isFailure)
        assertTrue(runCatching{DebugBreakpointPreset("demo.app","demo.Worker",0,"Invalid")}.isFailure)
        assertTrue(runCatching{decodeDebugBreakpointPresets(mapOf("wrong" to encodeDebugBreakpointPresets(listOf(first)).values.single()))}.isFailure)
    }
}
