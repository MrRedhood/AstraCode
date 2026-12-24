package com.astracode.connectors

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProviderCredentialDisplayClockTest{
    @Test fun renderingSnapshotIsNonblockingWhileActualMutationWaitsAndFinishes(){
        val clock=ProviderCredentialDisplayClock()
        val observed=java.util.concurrent.CopyOnWriteArrayList<ProviderCredentialDisplayEpoch>()
        val subscription=clock.observe{observed.add(it)}
        val pool=Executors.newFixedThreadPool(2)
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        try{
            val mutation=pool.submit<Unit>{clock.aroundMutation{
                entered.countDown()
                check(release.await(5,TimeUnit.SECONDS))
            }}
            assertTrue(entered.await(2,TimeUnit.SECONDS))
            val visible=pool.submit<ProviderCredentialDisplayEpoch>{clock.current()}.get(1,TimeUnit.SECONDS)
            assertEquals(ProviderCredentialDisplayEpoch(1,true),visible)
            release.countDown()
            mutation.get(2,TimeUnit.SECONDS)
            assertEquals(ProviderCredentialDisplayEpoch(2,false),clock.current())
            assertEquals(listOf(ProviderCredentialDisplayEpoch(0,false),ProviderCredentialDisplayEpoch(1,true),ProviderCredentialDisplayEpoch(2,false)),observed)
            subscription.close()
            assertTrue(runCatching{clock.aroundMutation{error("fixture")}}.isFailure)
            assertEquals(ProviderCredentialDisplayEpoch(4,false),clock.current())
            assertEquals(3,observed.size)
        }finally{release.countDown();subscription.close();pool.shutdownNow()}
    }
}
