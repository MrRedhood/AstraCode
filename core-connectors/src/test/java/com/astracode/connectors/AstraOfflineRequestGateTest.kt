package com.astracode.connectors

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.net.URLStreamHandler
import org.junit.Assert.*
import org.junit.Test

class AstraOfflineRequestGateTest{
    @Test fun cannotEnableDuringActiveLeaseAndStopsNewCallsBeforeOpening(){
        val gate=OfflineRequestGate()
        val lease=gate.begin()
        assertEquals(1,gate.activeCount())
        assertTrue(runCatching{gate.switch(true)}.isFailure)
        assertFalse(gate.offline)
        lease.close();lease.close()
        assertEquals(0,gate.activeCount())
        var saved=0
        gate.switch(true){saved++}
        assertEquals(1,saved)
        assertTrue(gate.offline)
        var opens=0
        val url=URL(null,"https://example.test/",object:URLStreamHandler(){
            override fun openConnection(u:URL):URLConnection{opens++;error("No real request expected")}
        })
        assertTrue(runCatching{gate.openHttp(url)}.exceptionOrNull() is AstraOfflineException)
        assertEquals(0,opens)
        gate.switch(false)
        assertTrue(runCatching{gate.openHttp(url)}.isFailure)
        assertEquals(1,opens)
        assertEquals(0,gate.activeCount())
    }
    @Test fun connectionLeaseHeldUntilActualClose(){
        val gate=OfflineRequestGate()
        var closed=false
        val url=URL(null,"https://example.test/",object:URLStreamHandler(){
            override fun openConnection(u:URL):URLConnection=object:HttpURLConnection(u){
                override fun connect(){connected=true}
                override fun disconnect(){closed=true}
                override fun usingProxy()=false
            }
        })
        val c=gate.openHttp(url)
        assertEquals(1,gate.activeCount())
        assertTrue(runCatching{gate.switch(true)}.isFailure)
        gate.closeHttp(c)
        assertTrue(closed)
        assertEquals(0,gate.activeCount())
        gate.switch(true)
        assertTrue(AstraOfflineNetwork.literalLoopback("127.0.0.1"))
        assertFalse(AstraOfflineNetwork.literalLoopback("localhost.example"))
    }
}
