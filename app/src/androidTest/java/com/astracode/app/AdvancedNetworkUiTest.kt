package com.astracode.app

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AstraOfflineException
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class AdvancedNetworkUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun stationHasIndependentProtocolAndTrafficControls(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-network").toFile()
        try{FileManagementSystem(root.toPath()).use{storage->
            val id=UUID.randomUUID().toString()
            val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("advanced-network-test",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Bench(run,rememberCoroutineScope()).advancedNetworkPanel()}}}
            compose.onNodeWithTag("advanced-http-send").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("advanced-network-graphql").performScrollTo().performClick()
            compose.onNodeWithText("Review and run GraphQL query").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("advanced-network-websocket").performScrollTo().performClick()
            compose.onNodeWithText("Review and inspect WebSocket frames").performScrollTo().assertIsDisplayed()
        }}finally{root.deleteRecursively()}
    }
    @Test fun exactLoopbackWorksWhenOnlineGateBlocksPrivateLan(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        AstraOfflineNetwork.setOffline(context,true)
        try{
            PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.MOCK),mocks=listOf(PocketMock("GET","/health",200,"{\"ok\":true}")))).use{suite->
                val uri=java.net.URI(suite.endpoints.getValue(PocketServiceKind.MOCK)+"health")
                val reply=advancedHttp(AdvancedNetRequest(AdvancedNetTarget("http",uri.host,uri.port,uri.rawPath),"GET"))
                assertEquals(200,reply.status);assertEquals("{\"ok\":true}",reply.text())
                val lan=AdvancedNetRequest(AdvancedNetTarget("https","192.168.1.20",443,"/"),"GET")
                assertTrue(runCatching{advancedHttp(lan)}.exceptionOrNull() is AstraOfflineException)
                assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            }
        }finally{AstraOfflineNetwork.setOffline(context,false)}
    }
}

class AdvancedToolchainUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun archiveDocumentProvidersRespectManagedOfflineGate()=runBlocking{
        val context=ApplicationProvider.getApplicationContext<Context>()
        val local=Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2Flocal.zip")
        val unknown=Uri.parse("content://example.remote.documents/document/remote.zip")
        var readUnknown=false
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assertEquals("local",guardedDevelopmentArchiveRead(local){"local"})
            assertTrue(runCatching{guardedDevelopmentArchiveRead(unknown){readUnknown=true}}.exceptionOrNull() is AstraOfflineException)
            assertFalse(readUnknown)
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
            assertTrue(runCatching{guardedDevelopmentArchiveRead(Uri.parse("file:///etc/hosts")){error("Unexpected read")}}.isFailure)
        }finally{AstraOfflineNetwork.setOffline(context,false)}
        val previous=AstraOfflineNetwork.activeExternalCount
        assertEquals("remote",guardedDevelopmentArchiveRead(unknown){
            assertEquals(previous+1,AstraOfflineNetwork.activeExternalCount)
            readUnknown=true;"remote"
        })
        assertTrue(readUnknown)
        assertEquals(previous,AstraOfflineNetwork.activeExternalCount)
        assertTrue(runCatching{guardedDevelopmentArchiveRead(unknown){error("Fixture stream failure")}}.isFailure)
        assertEquals(previous,AstraOfflineNetwork.activeExternalCount)
    }
    @Test fun packageGraphVersionsAndJournalAreFocusedPanels(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"advanced-toolchain").toFile()
        try{FileManagementSystem(root.toPath()).use{storage->
            val id=UUID.randomUUID().toString()
            val run=DevelopmentRun(context,id,storage,context.getSharedPreferences("advanced-toolchain-test",Context.MODE_PRIVATE),ExtensionShelf(context,id),Mutex()).apply{loaded=true}
            compose.setContent{AstraCodeTheme{Column(Modifier.verticalScroll(rememberScrollState())){Bench(run,rememberCoroutineScope()).advancedToolchainPanel()}}}
            compose.onNodeWithTag("advanced-toolchain-graph").performScrollTo().performClick()
            compose.onNodeWithText("Read npm direct/transitive graph").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("advanced-toolchain-versions").performScrollTo().performClick()
            compose.onNodeWithText("Compare Debian versions").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("advanced-toolchain-journal").performScrollTo().performClick()
            compose.onNodeWithText("Persistent tool installation journal").performScrollTo().assertIsDisplayed()
        }}finally{root.deleteRecursively()}
    }
}
