package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class ProtectedLeaseAndroidTest{
    @Test fun actualUnlockWorkingCopyStaleRelockRefusedAndVerifiedCleanup(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val origin="lease-orig-"+UUID.randomUUID()
        val records=ProjectRecords(context,origin)
        val parent=Files.createTempDirectory(context.cacheDir.toPath(),"lease-fixture").toFile().canonicalFile
        var lease:ProtectedLease?=null
        try{
            val vault=ProtectedTextWorkspace(records)
            vault.create(mapOf("src/Main.kt" to "fun main() = 1","other.txt" to "keep"))
            val created=beginProtectedLease(context,origin,parent,"Fixture",15);lease=created
            markProtectedLeaseOpen(context,origin,created)
            val root=leaseRoot(parent,created)
            assertEquals("fun main() = 1",File(root,"src/Main.kt").readText())
            assertTrue(isProtectedLeaseWorkspace(context,origin))
            assertTrue(isProtectedLeaseWorkspace(context,created.targetId))
            assertTrue(runCatching{vault.save("other.txt","keep","external change")}.isFailure)
            File(root,"src/Main.kt").writeText("fun main() = 2")
            val preview=reviewProtectedLease(context,origin,parent)
            File(root,"src/Main.kt").writeText("fun main() = 3")
            assertTrue(runCatching{sealProtectedLease(context,origin,parent,preview.digest)}.isFailure)
            assertEquals("fun main() = 3",File(root,"src/Main.kt").readText())
            assertEquals("fun main() = 1",vault.read("src/Main.kt"))
            File(root,"build-output.bin").writeBytes(byteArrayOf(-1,0,1))
            assertTrue(runCatching{reviewProtectedLease(context,origin,parent)}.isFailure)
            assertTrue(File(root,"build-output.bin").exists())
            File(root,"build-output.bin").delete()
            val sealed=sealProtectedLease(context,origin,parent,reviewProtectedLease(context,origin,parent).digest)
            assertEquals("fun main() = 3",vault.read("src/Main.kt"))
            assertTrue(root.exists()) // encrypted record verified before cleanup
            cleanupSealedLease(context,origin,parent,sealed)
            assertFalse(root.exists())
            assertEquals("keep",vault.read("other.txt"))
            finishProtectedLease(context,origin,parent,sealed)
            assertNull(protectedLeaseRead(records))
            assertFalse(isProtectedLeaseWorkspace(context,created.targetId))
        }finally{
            lease?.let{ProjectRecords(context,it.targetId).save(protectedLeaseBacklink,emptyMap())}
            records.save(protectedLeaseSlot,emptyMap());records.save(protectedWorkspaceSlot,emptyMap())
            parent.deleteRecursively()
        }
    }
    @Test fun interruptedReservedCopyNeverTreatsMissingFilesAsDeletions(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val origin="lease-recover-"+UUID.randomUUID()
        val records=ProjectRecords(context,origin)
        val parent=Files.createTempDirectory(context.cacheDir.toPath(),"lease-recovery").toFile().canonicalFile
        var lease:ProtectedLease?=null
        try{
            val vault=ProtectedTextWorkspace(records)
            vault.create(mapOf("a.kt" to "one","b.kt" to "two"))
            val pending=beginProtectedLease(context,origin,parent,"Reserved",15);lease=pending
            val root=leaseRoot(parent,pending)
            File(root,"b.kt").delete()
            assertTrue(runCatching{reviewProtectedLease(context,origin,parent)}.isFailure)
            assertEquals("two",vault.read("b.kt"))
            assertTrue(recoverReservedProtectedLease(context,origin,parent,pending))
            assertEquals("two",File(root,"b.kt").readText())
            File(root,"a.kt").writeText("unexpected")
            assertFalse(recoverReservedProtectedLease(context,origin,parent,pending))
            assertEquals("unexpected",File(root,"a.kt").readText())
            assertEquals("one",vault.read("a.kt"))
        }finally{
            lease?.let{ProjectRecords(context,it.targetId).save(protectedLeaseBacklink,emptyMap())}
            records.save(protectedLeaseSlot,emptyMap());records.save(protectedWorkspaceSlot,emptyMap())
            parent.deleteRecursively()
        }
    }
}
