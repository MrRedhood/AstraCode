package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.net.Socket
import java.net.URI

class PocketSqliteServiceAndroidTest{
    @Test fun realLoopbackSqliteServiceWritesOnlyTemporaryFixture(){
        PocketSqliteStore().use{db->
            PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.SQLITE)),db::respond).use{suite->
                val endpoint=URI(suite.endpoints.getValue(PocketServiceKind.SQLITE))
                fun request(method:String,suffix:String,body:String=""):String=Socket("127.0.0.1",endpoint.port).use{socket->
                    socket.soTimeout=5000
                    val bytes=body.toByteArray()
                    val header=method+" "+endpoint.path+suffix+" HTTP/1.1\r\nHost: 127.0.0.1:"+endpoint.port+"\r\nContent-Type: application/json\r\nContent-Length: "+bytes.size+"\r\n\r\n"
                    socket.getOutputStream().apply{write(header.toByteArray());write(bytes);flush()}
                    socket.getInputStream().readBytes().toString(Charsets.UTF_8)
                }
                assertTrue(request("POST","rows","{\"label\":\"sample\"}").startsWith("HTTP/1.1 201"))
                assertTrue(request("GET","rows").contains("sample"))
                assertTrue(request("DELETE","rows/1").startsWith("HTTP/1.1 204"))
                assertTrue(request("GET","rows").endsWith("[]"))
            }
        }
    }
}
