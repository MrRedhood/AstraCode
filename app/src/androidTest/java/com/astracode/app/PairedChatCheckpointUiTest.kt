package com.astracode.app

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiConversationRole
import com.astracode.connectors.AiConversationStore
import com.astracode.connectors.AiConversationThread
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference

class PairedChatCheckpointUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun reviewedRestoreRecoversSourcesAndBranchesOnlyThroughTheSavedMessage() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "paired-checkpoint-" + java.util.UUID.randomUUID()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"paired").toFile()
        val records = ProjectRecords(context,workspace)
        try {
            FileManagementSystem(root.toPath()).use { files ->
                AiConversationStore(context).use { store ->
                    val original = store.createThread(workspace,"Example")
                    val point = store.appendMessage(original.id,AiConversationRole.USER,"First request")
                    files.writeText("App.kt","// original")
                    val paired = PairedChatCheckpoints(workspace,files,records,Mutex(),{}, {})
                    val branch = AtomicReference<AiConversationThread?>()
                    val visible = mutableStateOf(true)
                    compose.setContent {
                        AstraCodeTheme {
                            if (visible.value) PairedChatCheckpointDialog(paired,store,original,point.id,
                                openBranch = { branch.set(it); visible.value = false },close = { visible.value = false })
                        }
                    }
                    try {
                        compose.waitUntil(10000) {
                            compose.onAllNodesWithText("No checkpoint saved in this project.").fetchSemanticsNodes().isNotEmpty()
                        }
                        compose.onNodeWithTag("save-paired-checkpoint").performClick()
                        compose.waitUntil(10000) {
                            compose.onAllNodesWithText("Chat point and saved source captured locally.").fetchSemanticsNodes().isNotEmpty()
                        }
                        store.appendMessage(original.id,AiConversationRole.ASSISTANT,"Later reply")
                        files.writeText("App.kt","// changed")
                        files.writeText("Later.kt","// keep later files")
                        compose.onNodeWithTag("preview-paired-checkpoint").performClick()
                        compose.waitUntil(10000) {
                            compose.onAllNodesWithText("1 newer source files will remain.").fetchSemanticsNodes().isNotEmpty()
                        }
                        assertEquals("// changed",files.readText("App.kt").text)
                        compose.onNodeWithTag("restore-paired-checkpoint").performClick()
                        compose.waitUntil(10000) { branch.get() != null }
                        val restored = requireNotNull(branch.get())
                        assertNotEquals(original.id,restored.id)
                        assertEquals(listOf("First request"),store.loadMessages(restored.id).map { it.content })
                        assertEquals(2,store.loadMessages(original.id).size)
                        assertEquals("// original",files.readText("App.kt").text)
                        assertEquals("// keep later files",files.readText("Later.kt").text)
                    } finally {
                        compose.runOnIdle { visible.value = false }
                        compose.waitForIdle()
                    }
                }
            }
        } finally {
            records.save("chat-source-checkpoint",emptyMap())
            root.deleteRecursively()
        }
    }

    @Test fun journalFinishesAnInterruptedForkOnlyWhenTheReviewedSourceIsPresent() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val workspace = "paired-recovery-" + java.util.UUID.randomUUID()
        val root = Files.createTempDirectory(context.cacheDir.toPath(),"paired-journal").toFile()
        val records = ProjectRecords(context,workspace)
        try {
            FileManagementSystem(root.toPath()).use { files ->
                AiConversationStore(context).use { store ->
                    val main = store.createThread(workspace,"Example")
                    val message = store.appendMessage(main.id,AiConversationRole.USER,"Before")
                    files.writeText("App.kt","// before restore")
                    val before = sourceFingerprint(projectSources(files))
                    val expected = sourceFingerprint(mapOf("App.kt" to "// restored"))
                    val reserved = java.util.UUID.randomUUID().toString()
                    records.save("chat-source-restore-pending",mapOf("before" to before,"after" to expected,
                        "branch" to reserved,"thread" to main.id,"message" to message.id.toString(),
                        "file:App.kt" to "EDITED"))
                    val manager = PairedChatCheckpoints(workspace,files,records,Mutex(),{}, {})
                    assertTrue(runCatching { manager.resumeRestore(store) }.isFailure)
                    assertNull(store.getThread(reserved))
                    assertEquals("// before restore",files.readText("App.kt").text)
                    files.writeText("App.kt","// restored")
                    val returned = manager.resumeRestore(store)
                    assertEquals(reserved,returned.id)
                    assertEquals(reserved,store.finishPairedSourceFork(workspace,main.id,message.id,reserved).id)
                    assertFalse(manager.hasPendingRestore())
                    assertEquals(2,store.listThreads(workspace).size)
                }
            }
        } finally {
            records.save("chat-source-restore-pending",emptyMap())
            root.deleteRecursively()
        }
    }
}
