package com.astracode.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.astracode.connectors.AstraOfflineException
import com.astracode.connectors.AstraOfflineNetwork
import org.junit.Assert.*
import org.junit.Test

class AstraOfflinePocketContractUiTest{
    @Test fun realLoopbackGatewayAndContractRemainAvailableInOfflineMode(){
        val context=ApplicationProvider.getApplicationContext<Context>()
        assertTrue(matchesApiContractPath("/items/{id}","/items/123"))
        assertFalse(matchesApiContractPath("/items/{id}","/items/%2f"))
        assertFalse(matchesApiContractPath("/items/{id}","/items/"))
        AstraOfflineNetwork.setOffline(context,true)
        try{
            assertTrue(runCatching{AstraOfflineNetwork.beginExternal()}.exceptionOrNull() is AstraOfflineException)
            val mock=PocketMock("GET","/health",200,"{\"ok\":true}")
            val spec="""{"openapi":"3.0.3","paths":{"/health":{"get":{"responses":{"200":{"content":{"application/json":{"schema":{"type":"object","required":["ok"],"properties":{"ok":{"type":"boolean"}},"additionalProperties":false}}}}}}}}}"""
            PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.GATEWAY,PocketServiceKind.MOCK),mocks=listOf(mock))).use{suite->
                val reply=suite.localRequest(PocketServiceKind.GATEWAY,"GET","/health",byteArrayOf(),"application/json")
                assertEquals(200,reply.status)
                assertEquals("{\"ok\":true}",reply.body.toString(Charsets.UTF_8))
                val result=pocketLocalContract(suite,PocketServiceKind.GATEWAY,spec,"/health","GET","/health",200,null)
                assertTrue(result.evidence.errors.joinToString(),result.evidence.passed)
                assertEquals(200,result.status)
                assertEquals(0,AstraOfflineNetwork.activeExternalCount)
                assertTrue(runCatching{suite.localRequest(PocketServiceKind.GATEWAY,"GET","http://outside.invalid/",byteArrayOf(),"application/json")}.isFailure)
            }
        }finally{AstraOfflineNetwork.setOffline(context,false)}
    }
}
