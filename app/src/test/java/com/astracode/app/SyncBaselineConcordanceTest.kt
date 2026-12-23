package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SyncBaselineConcordanceTest{
    private fun exchange(a:SyncBaselineOffer,b:SyncBaselineOffer):Pair<SyncBaselineReceipt,SyncBaselineReceipt>{
        val server=SyncBaselineController("127.0.0.1",true)
        val invite=parseSyncBaselineInvite(syncBaselineInvite(server.invite),true)
        val executor=Executors.newSingleThreadExecutor()
        try{
            val future=executor.submit<SyncBaselineReceipt>{server.exchange(a,15)}
            val receiver=SyncBaselinePeer(invite,true)
            val result=receiver.exchange(b)
            return future.get(15,TimeUnit.SECONDS) to result
        }finally{server.close();server.invite.destroy();invite.destroy();executor.shutdownNow()}
    }
    @Test fun actualAuthenticatedMatchAndMismatchAgreeOnBothSides(){
        val snapshot=mapOf("source:Main.kt" to "fun main() {}","progress:goal" to "Current")
        val local=SyncBaselineOffer.create("demo",snapshot,false)
        assertEquals(local,SyncBaselineOffer.decode(local.encode()))
        val same=exchange(local,local)
        assertTrue(same.first.matches);assertTrue(same.second.matches)
        val changed=SyncBaselineOffer.create("demo",snapshot+("progress:goal" to "Different"),false)
        val different=exchange(local,changed)
        assertFalse(different.first.matches);assertFalse(different.second.matches)
        assertEquals(changed,different.first.peer);assertEquals(local,different.second.peer)
    }
    @Test fun differentPairAssetModeOrCountCannotAdvanceBaseline(){
        val local=SyncBaselineOffer.create("demo",mapOf("source:Main.kt" to "one"),false)
        for(other in listOf(local.copy(pair="other"),local.copy(assets=true),local.copy(count=2))){
            val result=exchange(local,other)
            assertFalse(result.first.matches);assertFalse(result.second.matches)
        }
        assertTrue(runCatching{SyncBaselineOffer.decode("""{"pair":"demo","digest":"bad","count":2,"assets":false}""".toByteArray())}.isFailure)
    }
}
