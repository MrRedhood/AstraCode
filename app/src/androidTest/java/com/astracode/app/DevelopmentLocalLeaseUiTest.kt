package com.astracode.app

import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import com.astracode.filesystem.FileManagementSystem
import com.astracode.ui.theme.AstraCodeTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class DevelopmentLocalLeaseUiTest {
    @get:Rule val compose=createComposeRule()

    @Test fun localOnlyTaskDoesNotRequireProviderAndReleasesForegroundLeaseAfterCompletionAndCancellation(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val root=Files.createTempDirectory(context.cacheDir.toPath(),"local-development-lease").toFile()
        val id=UUID.randomUUID().toString()
        val prefs=context.getSharedPreferences("local-lease-$id",Context.MODE_PRIVATE)
        val provider=AiProvider.OPENAI_COMPATIBLE
        // Deliberately unreviewed, unconfigured destination. No request may be
        // made; a local task must not be gated by an unrelated AI route.
        prefs.edit().putString("chat_route",provider.id).putString("model_"+provider.id,"local-fixture")
            .putString("base_url_"+provider.id,"https://example.invalid/v1").commit()
        val entered=AtomicInteger()
        val visible=mutableStateOf(true)
        try{
            FileManagementSystem(root.toPath()).use{storage->
                val run=DevelopmentRun(context,id,storage,prefs,ExtensionShelf(context,id),Mutex()).apply{loaded=true}
                run.latest={ChatAccess(null,root.path,{error("No external tool is part of the local lease fixture.")},{})}
                var owner:CoroutineScope?=null
                fun await(label:String,condition:()->Boolean){
                    try{compose.waitUntil(15_000,condition)}
                    catch(error:Throwable){throw AssertionError("$label · status=${run.status}; jobActive=${run.active}; foregroundLease=${DevelopmentService.stopRun!=null}; entered=${entered.get()}",error)}
                }
                try{
                    compose.setContent{
                        AstraCodeTheme{
                            if(visible.value){
                                val scope=rememberCoroutineScope()
                                SideEffect{owner=scope}
                                Text(run.status)
                            }
                        }
                    }
                    compose.runOnIdle{
                        assertNull("Unexpected lease before local task",DevelopmentService.stopRun)
                        run.launchSystem(requireNotNull(owner),"Local first",AstraSystem.FORGE){entered.incrementAndGet()}
                    }
                    await("First actual local task completed"){
                        entered.get()==1&&!run.active&&run.status=="Completed · Local first"&&DevelopmentService.stopRun==null
                    }
                    compose.runOnIdle{
                        run.launchSystem(requireNotNull(owner),"Local cancellable",AstraSystem.FORGE){
                            entered.incrementAndGet()
                            awaitCancellation()
                        }
                    }
                    await("Cancellable task actually entered and owns lease"){
                        entered.get()==2&&run.active&&DevelopmentService.stopRun!=null
                    }
                    compose.runOnIdle{run.cancel()}
                    await("Cancellation released actual local task lease"){
                        !run.active&&run.status=="Stopped"&&DevelopmentService.stopRun==null
                    }
                    compose.runOnIdle{
                        run.launchSystem(requireNotNull(owner),"Local after cancel",AstraSystem.FORGE){entered.incrementAndGet()}
                    }
                    await("Next local task completed after cancellation"){
                        entered.get()==3&&!run.active&&run.status=="Completed · Local after cancel"&&DevelopmentService.stopRun==null
                    }
                }finally{
                    // Never reset the static service token: let the owning job's
                    // actual finally release it and settle before closing storage.
                    compose.runOnIdle{if(run.active)run.cancel();visible.value=false}
                    if(run.active)await("Local fixture disposed and released lease"){!run.active}
                    compose.waitForIdle()
                }
            }
        }finally{prefs.edit().clear().commit();root.deleteRecursively()}
    }
}
