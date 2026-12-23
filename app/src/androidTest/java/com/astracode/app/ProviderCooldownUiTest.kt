package com.astracode.app
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AiProvider
import com.astracode.connectors.AiProviderRequestException
import com.astracode.connectors.ProviderCooldownStore
import org.junit.Assert.*
import org.junit.Test

class ProviderCooldownUiTest{
    @Test fun providerPauseSurvivesNewStoreAndFiniteDelayCannotBeClearedEarly(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        val provider=AiProvider.CEREBRAS;val store=ProviderCooldownStore(context)
        val now=System.currentTimeMillis()
        try{
            store.record(provider,now+60000,now)
            val next=ProviderCooldownStore(context)
            val paused=runCatching{next.requireAvailable(provider,now+1000)}.exceptionOrNull() as AiProviderRequestException
            assertEquals(429,paused.statusCode);assertFalse(paused.initialHttpFailure)
            assertTrue(runCatching{next.clearManual(provider.id)}.isFailure)
            next.requireAvailable(provider,now+60001)
            store.record(provider,null,now+60001)
            assertTrue(runCatching{next.requireAvailable(provider,now+120000)}.isFailure)
            assertTrue(next.clearManual(provider.id))
            next.requireAvailable(provider,now+120000)
        }finally{runCatching{store.record(provider,null,now+120000);store.clearManual(provider.id)}}
    }
}
