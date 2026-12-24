package com.astracode.app

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class ExplorerCompareDomainAndroidTest {
    @Test fun realSelectedMergeIsStaleSafeAndRestorableAfterRestart(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"explorer-compare").toFile()
        val id=UUID.randomUUID().toString()
        val records=ProjectRecords(context,id)
        val original="val a=1\r\n// anchor\nval b=1"
        val reference="val a=2\r\n// anchor\nval b=2"
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Target.kt",original)
                storage.writeText("Reference.kt",reference)
                val reviewed=prepareExplorerComparison(storage,"Target.kt","Reference.kt")
                assertTrue(reviewed.canMerge(ExplorerCompareSide.LEFT))
                assertEquals(2,requireNotNull(reviewed.text).hunks.size)
                storage.writeText("Reference.kt",reference+"\n")
                assertTrue(runCatching{applyExplorerComparison(storage,records,reviewed,ExplorerCompareSide.LEFT,setOf(0))}.isFailure)
                assertEquals(original,storage.readText("Target.kt").text);assertNull(readExplorerCompareUndo(records))
                storage.writeText("Reference.kt",reference)
                storage.writeText("Target.kt",original+"\n")
                assertTrue(runCatching{applyExplorerComparison(storage,records,reviewed,ExplorerCompareSide.LEFT,setOf(0))}.isFailure)
                assertEquals(original+"\n",storage.readText("Target.kt").text);assertNull(readExplorerCompareUndo(records))
                storage.writeText("Target.kt",original)
                assertTrue(runCatching{applyExplorerComparison(storage,records,reviewed,ExplorerCompareSide.LEFT,setOf(0)){error("Protected project rule")}}.isFailure)
                assertNull(readExplorerCompareUndo(records))
                val receipt=applyExplorerComparison(storage,records,reviewed,ExplorerCompareSide.LEFT,setOf(0))
                val expected="val a=2\r\n// anchor\nval b=1"
                assertTrue(receipt.committed)
                assertArrayEquals(expected.toByteArray(),storage.readBytes("Target.kt"))
                assertEquals(reference,storage.readText("Reference.kt").text)
                assertTrue(records.read("pending").isEmpty())
                val reopened=ProjectRecords(context,id)
                assertEquals(receipt,readExplorerCompareUndo(reopened))
                assertEquals(ExplorerMergeReceiptState.MERGED,inspectExplorerCompareUndo(storage,reopened,receipt))
                storage.writeText("Target.kt","user change")
                assertTrue(runCatching{undoExplorerComparison(storage,reopened,receipt)}.isFailure)
                assertEquals("user change",storage.readText("Target.kt").text)
                assertEquals(receipt,readExplorerCompareUndo(reopened))
                storage.writeText("Target.kt",expected)
                assertTrue(runCatching{undoExplorerComparison(storage,reopened,receipt){error("Protected")}}.isFailure)
                assertEquals(expected,storage.readText("Target.kt").text)
                undoExplorerComparison(storage,reopened,receipt)
                assertArrayEquals(original.toByteArray(),storage.readBytes("Target.kt"))
                assertEquals(reference,storage.readText("Reference.kt").text)
                assertNull(readExplorerCompareUndo(records))
            }
        }finally{records.save(EXPLORER_COMPARE_UNDO_SLOT,emptyMap());records.save("pending",emptyMap());root.deleteRecursively()}
    }

    @Test fun binaryProtectedLinksAndBudgetDoNotBecomeWritable(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"explorer-compare-binary").toFile()
        val outside=Files.createTempDirectory(context.cacheDir.toPath(),"explorer-compare-outside").toFile()
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeBytes("left.png",byteArrayOf(0,1,2,3))
                storage.writeBytes("right.png",byteArrayOf(0,1,7,3,9))
                val compared=prepareExplorerComparison(storage,"left.png","right.png")
                val binary=requireNotNull(compared.binary)
                assertEquals(2,binary.count)
                assertEquals(listOf(2,4),binary.firstDifferences.map{it.offset})
                assertTrue(compared.showBinaryBytes)
                assertFalse(compared.canMerge(ExplorerCompareSide.LEFT))
                storage.writeText(".env","fixture")
                assertTrue(runCatching{prepareExplorerComparison(storage,".env","right.png")}.isFailure)
                storage.writeText("private.jks","fixture")
                assertTrue(runCatching{prepareExplorerComparison(storage,"private.jks","right.png")}.isFailure)
                storage.writeText("Token.kt","val apiKey = \"sk-abcdefghijklmnopqrstuvwxyz123456\"")
                // Known synthetic redactor fixture, never a real credential.
                assertNotEquals(storage.readText("Token.kt").text,cleaned(storage.readText("Token.kt").text))
                assertTrue(runCatching{prepareExplorerComparison(storage,"Token.kt","right.png")}.isFailure)
                outside.resolve("outside.kt").writeText("val outside=true")
                Files.createSymbolicLink(root.toPath().resolve("redirect.kt"),outside.resolve("outside.kt").toPath())
                assertTrue(runCatching{prepareExplorerComparison(storage,"redirect.kt","right.png")}.isFailure)
                java.io.RandomAccessFile(root.resolve("huge.bin"),"rw").use{it.setLength(EXPLORER_COMPARE_LIMIT.toLong()+1)}
                assertTrue(runCatching{prepareExplorerComparison(storage,"huge.bin","right.png")}.isFailure)
            }
        }finally{root.deleteRecursively();outside.deleteRecursively()}
    }

    @Test fun pendingProjectTransactionBlocksUndoAndReceiptClearing(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"explorer-compare-pending").toFile()
        val records=ProjectRecords(context,UUID.randomUUID().toString())
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Target.kt","val x=1")
                storage.writeText("Reference.kt","val x=2")
                val cmp=prepareExplorerComparison(storage,"Target.kt","Reference.kt")
                val receipt=applyExplorerComparison(storage,records,cmp,ExplorerCompareSide.LEFT,setOf(0))
                records.save("pending",mapOf("other.kt" to "{\"old\":\"one\",\"new\":\"two\"}"))
                assertEquals(ExplorerMergeReceiptState.PENDING_RECOVERY,inspectExplorerCompareUndo(storage,records,receipt))
                assertTrue(runCatching{undoExplorerComparison(storage,records,receipt)}.isFailure)
                assertTrue(runCatching{clearExplorerComparisonReceipt(records,receipt)}.isFailure)
                assertEquals("val x=2",storage.readText("Target.kt").text)
                records.save("pending",emptyMap())
                clearExplorerComparisonReceipt(records,receipt)
                assertNull(readExplorerCompareUndo(records))
                assertEquals("val x=2",storage.readText("Target.kt").text)
            }
        }finally{records.save(EXPLORER_COMPARE_UNDO_SLOT,emptyMap());records.save("pending",emptyMap());root.deleteRecursively()}
    }
}

class ExplorerCompareUiTest {
    @get:Rule val compose=createComposeRule()
    @Test fun actualNavigatorCompareReviewAndUndo(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"navigator-compare-ui").toFile()
        val id=UUID.randomUUID().toString();val records=ProjectRecords(context,id)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                storage.writeText("Target.kt","val a=1\n// anchor\nval b=1")
                storage.writeText("Reference.kt","val a=2\n// anchor\nval b=2")
                var edited=0;var lease=false
                val access=ExplorerNavigatorAccess(storage,records,id,"",null,emptyList(),{true},{},{_,_->},{_,_->},
                    tryBeginMutation={if(lease)false else {lease=true;true}},finishMutation={lease=false},
                    onEdited={paths->assertEquals(listOf("Target.kt"),paths);edited++})
                compose.setContent{AstraCodeTheme{
                    ExplorerNavigatorDialog(access,ExplorerGitSnapshot.unavailable("No repository"),true,{},{},{},{},{})
                }}
                compose.onNodeWithTag("explorer-navigator-tab-5").performScrollTo().performClick()
                val list=compose.onNodeWithTag("explorer-compare-panel")
                list.performScrollToNode(hasTestTag("explorer-compare-left"))
                compose.onNodeWithTag("explorer-compare-left").performTextInput("Target.kt")
                list.performScrollToNode(hasTestTag("explorer-compare-right"))
                compose.onNodeWithTag("explorer-compare-right").performTextInput("Reference.kt")
                compose.onNodeWithTag("explorer-compare-read").performScrollTo().performClick()
                compose.waitUntil(15_000){compose.onAllNodesWithText("Compared exact local bytes. No files changed.").fetchSemanticsNodes().isNotEmpty()}
                list.performScrollToNode(hasTestTag("explorer-compare-hunk-0"))
                compose.waitUntil(15_000){compose.onAllNodes(hasTestTag("explorer-compare-hunk-0") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                compose.onNodeWithTag("explorer-compare-hunk-0").assertIsEnabled().performClick()
                list.performScrollToNode(hasTestTag("explorer-compare-review"))
                compose.onNodeWithTag("explorer-compare-review").assertIsEnabled().performClick()
                assertEquals("val a=1\n// anchor\nval b=1",storage.readText("Target.kt").text)
                compose.onNodeWithTag("explorer-compare-confirm").performClick()
                compose.waitUntil(20_000){readExplorerCompareUndo(records)?.committed==true&&edited==1}
                assertEquals("val a=2\n// anchor\nval b=1",storage.readText("Target.kt").text)
                assertEquals("val a=2\n// anchor\nval b=2",storage.readText("Reference.kt").text)
                list.performScrollToNode(hasTestTag("explorer-compare-undo"))
                compose.onNodeWithTag("explorer-compare-undo").performClick()
                compose.onNodeWithTag("explorer-compare-confirm").performClick()
                compose.waitUntil(20_000){readExplorerCompareUndo(records)==null&&edited==2}
                assertEquals("val a=1\n// anchor\nval b=1",storage.readText("Target.kt").text)
                compose.runOnIdle{assertFalse(lease)}
            }
        }finally{records.save(EXPLORER_COMPARE_UNDO_SLOT,emptyMap());records.save("pending",emptyMap());root.deleteRecursively()}
    }
}
