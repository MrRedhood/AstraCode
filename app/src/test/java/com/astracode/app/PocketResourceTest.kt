package com.astracode.app

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class PocketResourceTest {
    private val healthy=PocketResourceSample(8,4096,8192,false,75,false,false,0,5000,64000,40960,100,1000)
    @Test fun allocationUsesActualInputs(){
        assertEquals(4,pocketBuildAllocation(healthy,false).workers)
        assertEquals(1,pocketBuildAllocation(healthy,true).workers)
        assertEquals(512,pocketBuildAllocation(healthy,true).heapMiB)
        assertEquals(1,pocketBuildAllocation(healthy.copy(thermal=2),false).workers)
        assertEquals(1,pocketBuildAllocation(healthy.copy(battery=22),false).workers)
        assertEquals(1,pocketBuildAllocation(healthy.copy(saver=true),false).workers)
        assertEquals(2,pocketBuildAllocation(healthy.copy(availableMiB=1024),false).workers)
        assertNotNull(pocketBuildAllocation(healthy.copy(thermal=4),false).blocked)
        assertNotNull(pocketBuildAllocation(healthy.copy(availableMiB=300),false).blocked)
        assertNotNull(pocketBuildAllocation(healthy.copy(storageFreeMiB=250),false).blocked)
        assertNotNull(pocketBuildAllocation(healthy.copy(battery=9),false).blocked)
        assertNull(pocketBuildAllocation(healthy.copy(battery=9,charging=true),false).blocked)
        assertEquals(12.5,pocketAppCpuPercent(healthy,healthy.copy(appCpuMillis=1100,elapsedMillis=2000))!!,0.0001)
        assertNull(pocketAppCpuPercent(healthy,healthy))
    }
    @Test fun scanMeasuresGroupsAndDoesNotFollowLinks(){
        val root=Files.createTempDirectory("pocket-storage").toFile().canonicalFile
        val external=Files.createTempFile("pocket-private",".txt")
        try{
            java.io.File(root,"src/Main.kt").apply{parentFile!!.mkdirs();writeText("abc")}
            java.io.File(root,"node_modules/lib/data").apply{parentFile!!.mkdirs();writeBytes(ByteArray(10))}
            java.io.File(root,"build/old.out").apply{parentFile!!.mkdirs();writeText("12345");setLastModified(10000L)}
            Files.createSymbolicLink(java.io.File(root,"linked").toPath(),external)
            val result=inspectPocketStorage(root,40L*86400000L)
            assertEquals(3L,result.groups.getValue("Source and configuration").bytes)
            assertEquals(10L,result.groups.getValue("Dependencies and caches").bytes)
            assertEquals(5L,result.oldGeneratedBytes)
            assertEquals(1,result.skipped)
            assertTrue(result.complete)
            assertFalse(inspectPocketStorage(root,maxEntries=2).complete)
            assertTrue(Files.isRegularFile(external))
        }finally{root.deleteRecursively();Files.deleteIfExists(external)}
    }

    @Test fun lowProfileRetainsUserOptionsAndOnlyChangesEffectiveSettings(){
        val original=AstraWorkspaceOptions(compactMinimap=true,miniEditorMascot=true,terminalScrollback=5000,parallelComparisonLimit=3,idleGestures=true,localSyntaxChecks=true)
        val reduced=pocketEffectiveUiOptions(original,true)
        assertFalse(reduced.compactMinimap)
        assertFalse(reduced.miniEditorMascot)
        assertEquals(1000,reduced.terminalScrollback)
        assertEquals(1,reduced.parallelComparisonLimit)
        assertFalse(reduced.idleGestures)
        assertTrue(reduced.localSyntaxChecks)
        assertEquals(5000,original.terminalScrollback)
        assertEquals(original,pocketEffectiveUiOptions(original,false))
        assertEquals(8L*1024*1024,pocketNewEditorLimit(16L*1024*1024,true))
    }

}
