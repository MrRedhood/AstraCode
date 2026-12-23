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
