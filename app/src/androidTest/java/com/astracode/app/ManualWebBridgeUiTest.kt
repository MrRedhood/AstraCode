package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ManualWebBridgeUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun manualPastePreviewAndExplicitLocalApprovalWorkOffline(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"manual-web-ui")
        val workspace=UUID.randomUUID().toString()
        val ledger=AstraOperationLedger(ProjectRecords(context,workspace))
        val prior=AstraOfflineNetwork.enabled
        AstraOfflineNetwork.setOffline(context,true)
        try{FileManagementSystem(root).use{storage->
            val access=ChatAccess(null,root.toString(),{error("unguarded")},{},
                operationLedger=ledger,
                webBridgeSnapshot={manualWebFileBaseline(storage,it)},
                webBridgeExecute={call,base->changeChatFile(storage,call,expectedBridge=base)})
            compose.setContent{AstraCodeTheme{ManualWebBridgeDialog(WebChat.QWEN,workspace,setOf(ChatTool.CREATE),false,{access},{},{})}}
            compose.onNodeWithTag("manual-web-target").performScrollTo().performTextInput("Demo.kt")
            compose.onNodeWithTag("manual-web-task").performScrollTo().performTextInput("Create the demo file")
            compose.onNodeWithTag("manual-web-prepare").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis=10000){compose.onAllNodesWithText("Copy reviewed request").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithTag("manual-web-proposal").performScrollTo().performTextReplacement("""{"name":"CREATE","input":"Demo.kt","replacement":"val answer = 42\n"}""")
            compose.onNodeWithTag("manual-web-preview").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis=10000){compose.onAllNodesWithTag("manual-web-execute").fetchSemanticsNodes().isNotEmpty()}
            assertFalse(storage.exists("Demo.kt"))
            compose.onNodeWithTag("manual-web-execute").performScrollTo().performClick()
            compose.waitUntil(timeoutMillis=10000){compose.onAllNodesWithTag("astra-tool-confirm").fetchSemanticsNodes().isNotEmpty()}
            assertFalse(storage.exists("Demo.kt"))
            compose.onNodeWithTag("astra-tool-confirm").performClick()
            compose.waitUntil(timeoutMillis=10000){storage.exists("Demo.kt")}
            compose.waitUntil(timeoutMillis=10000){compose.onAllNodesWithText("Local action completed. Verify result.").fetchSemanticsNodes().isNotEmpty()}
            assertEquals("val answer = 42\n",storage.readTextFresh("Demo.kt").text)
            assertTrue(runBlocking{ledger.read()}.any{it.phase==AstraOperationPhase.COMPLETED&&it.system==AstraSystem.CORE})
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }}finally{AstraOfflineNetwork.setOffline(context,prior);root.toFile().deleteRecursively()}
    }
}
