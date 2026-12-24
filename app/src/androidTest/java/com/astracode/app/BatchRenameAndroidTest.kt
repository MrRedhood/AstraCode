package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class BatchRenameAndroidTest{
    @Test fun actualFileRenamePreservesBytesAndNoOverwrite(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"rename-fixture").toFile()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            root.resolve("A.kt").writeText("A")
            root.resolve("B.kt").writeText("B")
            FileManagementSystem(root.toPath()).use{storage->
                root.resolve("new_B.kt").writeText("keep")
                assertTrue(runCatching{applyReviewedBatchRename(storage,records,setOf("A.kt","B.kt"),"new_")}.isFailure)
                assertEquals("keep",root.resolve("new_B.kt").readText())
                assertEquals("A",root.resolve("A.kt").readText());assertTrue(pendingBatchRename(records).isEmpty())
                root.resolve("new_B.kt").delete()
                val outcome=applyReviewedBatchRename(storage,records,setOf("A.kt","B.kt"),"new_")
                assertTrue(outcome.success);assertFalse(root.resolve("A.kt").exists())
                assertEquals("A",root.resolve("new_A.kt").readText());assertEquals("B",root.resolve("new_B.kt").readText())
                assertEquals(2,pendingBatchRename(records).size)
                acknowledgeBatchRename(records);assertTrue(pendingBatchRename(records).isEmpty())
            }
        }finally{root.deleteRecursively()}
    }
}
