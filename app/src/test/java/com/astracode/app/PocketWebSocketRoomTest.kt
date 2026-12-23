package com.astracode.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class PocketWebSocketRoomTest{
    @Test fun actualTwoPeerRoomBroadcast(){
        PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.WEBSOCKET))).use{suite->
            val uri=URI(suite.endpoints.getValue(PocketServiceKind.WEBSOCKET).removeSuffix("/echo")+"/room")
            fun open():Pair<Socket,BufferedInputStream>{
                val socket=Socket("127.0.0.1",uri.port);socket.soTimeout=5000
                try{
                    val head="GET "+uri.path+" HTTP/1.1\r\nHost: 127.0.0.1:"+uri.port+"\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                    socket.getOutputStream().apply{write(head.toByteArray());flush()}
                    val input=BufferedInputStream(socket.getInputStream());val buffer=ByteArrayOutputStream()
                    while(!buffer.toString("US-ASCII").endsWith("\r\n\r\n")){
                        val b=input.read();check(b>=0);buffer.write(b);check(buffer.size()<=1024)
                    }
                    assertTrue(buffer.toString("US-ASCII").startsWith("HTTP/1.1 101"))
                    return socket to input
                }catch(e:Throwable){socket.close();throw e}
            }
            val (a,first)=open()
            a.use{
                val (b,second)=open()
                b.use{
                    val payload="room message".toByteArray();val mask=byteArrayOf(4,5,6,7)
                    a.getOutputStream().apply{
                        write(0x81);write(payload.size or 128);write(mask)
                        write(ByteArray(payload.size){i->(payload[i].toInt() xor mask[i%4].toInt()).toByte()});flush()
                    }
                    listOf(first,second).forEach{input->
                        assertEquals(0x81,input.read());assertEquals(payload.size,input.read())
                        assertArrayEquals(payload,ByteArray(payload.size){input.read().toByte()})
                    }
                }
            }
        }
    }
    @Test fun actualResponseFreeTimeout(){
        val config=PocketServiceConfig(setOf(PocketServiceKind.MOCK),mocks=listOf(PocketMock("GET","/test",200,"{}")),failure=PocketFailure.TIMEOUT)
        PocketServiceSuite(config).use{suite->
            val uri=URI(suite.endpoints.getValue(PocketServiceKind.MOCK))
            Socket("127.0.0.1",uri.port).use{s->
                s.soTimeout=7000
                val head="GET "+uri.path+"test HTTP/1.1\r\nHost: 127.0.0.1:"+uri.port+"\r\n\r\n"
                val start=System.nanoTime()
                s.getOutputStream().apply{write(head.toByteArray());flush()}
                assertEquals(-1,s.getInputStream().read())
                assertTrue(System.nanoTime()-start>=3_900_000_000L)
            }
        }
    }
}
