package com.astracode.app

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AstraOfflineException
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.ui.theme.AstraCodeTheme
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AstraOfflineModeUiTest{
    @get:Rule val compose=createComposeRule()
    @Test fun offlineBrowserUsesInertLocalViewerAndNeverFollowsRedirect() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        AstraOfflineNetwork.setOffline(context,true)
        val listener=java.net.ServerSocket(0,1,java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1)))
        listener.soTimeout=10_000
        val received=java.util.concurrent.atomic.AtomicInteger()
        val worker=Thread{
            runCatching{listener.accept().use{socket->
                socket.soTimeout=5000
                received.incrementAndGet()
                val reader=socket.getInputStream().bufferedReader()
                while(true){val line=reader.readLine()?:break;if(line.isEmpty())break}
                socket.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: https://example.invalid/blocked\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                socket.getOutputStream().flush()
            }}
        }
        worker.start()
        try{
            compose.setContent{AstraCodeTheme{BrowserPane("http://127.0.0.1:"+listener.localPort,{})}}
            compose.waitUntil(15_000){compose.onAllNodesWithText("Local endpoint HTTP 302").fetchSemanticsNodes().isNotEmpty()}
            compose.onNodeWithText("Static local text preview: no scripts, subresources or redirects.").assertExists()
            assertEquals(1,received.get())
            assertEquals(0,AstraOfflineNetwork.activeExternalCount)
        }finally{
            listener.close();worker.join(2000);AstraOfflineNetwork.setOffline(context,false)
        }
    }

    @Test fun explicitModePersistsAndBlocksManagedHttpBeforeNetwork(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        AstraOfflineNetwork.setOffline(context,false)
        try{
            compose.setContent{AstraCodeTheme{AstraOfflineSettingsPanel()}}
            compose.onNodeWithText("Enable AstraOffline").performClick()
            compose.onNodeWithText("Enable offline mode").performClick()
            compose.runOnIdle{
                assertTrue(AstraOfflineNetwork.enabled)
                assertTrue(context.getSharedPreferences(AstraOfflineNetwork.PREFERENCES,Context.MODE_PRIVATE).getBoolean(AstraOfflineNetwork.KEY,false))
            }
            val leaseError=runCatching{AstraOfflineNetwork.beginExternal()}.exceptionOrNull()
            assertTrue(leaseError is AstraOfflineException)
            // Interceptor must reject before DNS; no real request can leave.
            val error=java.util.concurrent.Executors.newSingleThreadExecutor().let{pool->
                try{pool.submit(java.util.concurrent.Callable<Throwable?>{runCatching{webClient.newCall(Request.Builder().url("https://example.invalid/").build()).execute().close()}.exceptionOrNull()}).get(5,java.util.concurrent.TimeUnit.SECONDS)}
                finally{pool.shutdownNow()}
            }
            assertTrue(error is AstraOfflineException)
            compose.onNodeWithText("Disable AstraOffline").performClick()
            compose.onNodeWithText("Disable offline mode").performClick()
            compose.runOnIdle{assertFalse(AstraOfflineNetwork.enabled)}
        }finally{AstraOfflineNetwork.setOffline(context,false)}
    }
}
