package com.astracode.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.*
import java.net.*
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class PocketServiceSuiteTest{
    private fun request(url:String,method:String="GET",suffix:String="",body:ByteArray=byteArrayOf(),host:String?=null,origin:String?=null):String{
        val uri=URI(url)
        return Socket("127.0.0.1",uri.port).use{socket->
            socket.soTimeout=8000
            val head=buildString{
                append(method+" "+uri.rawPath+suffix+" HTTP/1.1\r\nHost: "+(host?:"127.0.0.1:"+uri.port)+"\r\n")
                if(origin!=null)append("Origin: "+origin+"\r\n")
                if(method in setOf("POST","PUT"))append("Content-Type: application/octet-stream\r\nContent-Length: "+body.size+"\r\n")
                append("\r\n")
            }
            socket.getOutputStream().apply{write(head.toByteArray());write(body);flush()}
            socket.getInputStream().readBytes().toString(Charsets.UTF_8)
        }
    }
    @Test fun privateActualStaticMockGatewayAndObjectServers(){
        val config=PocketServiceConfig(
            setOf(PocketServiceKind.WEB,PocketServiceKind.MOCK,PocketServiceKind.GATEWAY,PocketServiceKind.OBJECTS),
            assets=mapOf("index.html" to "<p>static test</p>","style.css" to "p{color:red}"),
            mocks=listOf(PocketMock("GET","/health",200,"{\"ok\":true}"))
        )
        val suite=PocketServiceSuite(config)
        val probes=mutableListOf<Pair<URI,Socket>>()
        try{suite.use{
            // Reserve distinct source ports while the listeners still own their destinations.
            // Linux can otherwise choose the just-freed destination as its own source port.
            suite.endpoints.values.forEach{url->
                val endpoint=URI(url)
                val probe=Socket().apply{bind(InetSocketAddress("127.0.0.1",0))}
                probes+=endpoint to probe
                assertNotEquals(endpoint.port,probe.localPort)
            }
            val web=suite.endpoints.getValue(PocketServiceKind.WEB)
            assertTrue(request(web).contains("static test"))
            assertTrue(request(web,suffix="style.css").contains("color:red"))
            assertTrue(request(web,suffix="unknown.js").startsWith("HTTP/1.1 404"))
            assertTrue(request(web,host="evil.invalid").startsWith("HTTP/1.1 403"))
            assertTrue(request(web,origin="https://evil.invalid").startsWith("HTTP/1.1 403"))
            val fake=web.replace(Regex("/session/[a-f0-9]+/"),"/session/wrong/")
            assertTrue(request(fake).startsWith("HTTP/1.1 403"))
            assertTrue(request(suite.endpoints.getValue(PocketServiceKind.GATEWAY),suffix="health").contains("{\"ok\":true}"))
            val objects=suite.endpoints.getValue(PocketServiceKind.OBJECTS)
            assertTrue(request(objects,"PUT","objects/item","demo-data".toByteArray()).startsWith("HTTP/1.1 201"))
            assertTrue(request(objects,"GET","objects/item").endsWith("demo-data"))
            assertTrue(request(objects,"DELETE","objects/item").startsWith("HTTP/1.1 204"))
            assertTrue(request(objects,"GET","objects/item").startsWith("HTTP/1.1 404"))
        }
        assertFalse(suite.active)
        assertTrue("All actual owned server sockets must be closed",suite.ownedListenersClosed)
        assertTrue("All local accept/connection workers must stop",suite.awaitStopped(3000))
        probes.forEach{(endpoint,probe)->
            val failure=runCatching{probe.connect(InetSocketAddress("127.0.0.1",endpoint.port),500)}.exceptionOrNull()
            assertTrue("Closed listener still accepts a distinct source connection: "+endpoint.port,failure is IOException)
        }
        }finally{suite.close();probes.forEach{runCatching{it.second.close()}}}
    }
    @Test fun concurrentCloseTerminatesConnectedIncompleteRequest(){
        val suite=PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.WEB),assets=mapOf("index.html" to "private fixture")))
        val endpoint=URI(suite.endpoints.getValue(PocketServiceKind.WEB))
        Socket("127.0.0.1",endpoint.port).use{client->
            client.soTimeout=2000
            try{
                client.getOutputStream().apply{write(("GET "+endpoint.rawPath+" HTTP/1.1\r\nHost: 127.0.0.1:"+endpoint.port+"\r\n").toByteArray());flush()}
                val threads=List(2){Thread{suite.close()}.apply{start()}}
                threads.forEach{it.join(2000);assertFalse(it.isAlive)}
                assertTrue(suite.ownedListenersClosed);assertTrue(suite.awaitStopped(3000))
                val result=runCatching{client.getInputStream().read()}
                assertTrue("Old authorized connection returned data or did not close",result.getOrNull()==-1||result.exceptionOrNull() is SocketException)
            }finally{suite.close()}
        }
    }
    @Test fun actualFailureSimulationAndPathValidation(){
        val conf=PocketServiceConfig(setOf(PocketServiceKind.MOCK),mocks=listOf(PocketMock("GET","/health",200,"{}")),delayMillis=100,failure=PocketFailure.UNAVAILABLE)
        PocketServiceSuite(conf).use{suite->
            val start=System.nanoTime()
            val response=request(suite.endpoints.getValue(PocketServiceKind.MOCK),suffix="health")
            assertTrue(response.startsWith("HTTP/1.1 503"))
            assertTrue(System.nanoTime()-start>=90_000_000L)
        }
        assertTrue(runCatching{pocketPath("/a/../secret")}.isFailure)
        assertTrue(runCatching{PocketServiceConfig(setOf(PocketServiceKind.GATEWAY))}.isFailure)
        assertTrue(runCatching{pocketReadRequest("GET /x HTTP/1.1\r\nHost: x\r\nHost: y\r\n\r\n".byteInputStream())}.isFailure)
    }
    @Test fun actualWebSocketHandshakeMaskedEchoAndClose(){
        PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.WEBSOCKET))).use{suite->
            val endpoint=URI(suite.endpoints.getValue(PocketServiceKind.WEBSOCKET))
            Socket("127.0.0.1",endpoint.port).use{socket->
                socket.soTimeout=5000
                val out=socket.getOutputStream()
                val header="GET "+endpoint.path+" HTTP/1.1\r\nHost: 127.0.0.1:"+endpoint.port+"\r\nConnection: Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n"
                out.write(header.toByteArray());out.flush()
                val input=BufferedInputStream(socket.getInputStream())
                val response=ByteArrayOutputStream()
                while(!response.toString("US-ASCII").endsWith("\r\n\r\n")){val b=input.read();assertTrue(b>=0);response.write(b);assertTrue(response.size()<1024)}
                assertTrue(response.toString("US-ASCII").contains("s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))
                val payload="hello".toByteArray();val mask=byteArrayOf(1,2,3,4)
                out.write(0x81);out.write(128 or payload.size);out.write(mask);out.write(ByteArray(payload.size){i->(payload[i].toInt() xor mask[i%4].toInt()).toByte()});out.flush()
                assertEquals(0x81,input.read());assertEquals(5,input.read())
                assertArrayEquals(payload,ByteArray(5){input.read().toByte()})
                out.write(byteArrayOf(0x88.toByte(),0x80.toByte(),1,2,3,4));out.flush()
                assertEquals(0x88,input.read());assertEquals(0,input.read())
            }
        }
    }
    private fun runtime(kind:PocketRuntimeKind){
        val exists=runCatching{ProcessBuilder(kind.executable,"--version").redirectErrorStream(true).start().let{it.waitFor(5,TimeUnit.SECONDS)&&it.exitValue()==0}}.getOrDefault(false)
        assumeTrue("Compatible "+kind.executable+" absent.",exists)
        val root=Files.createTempDirectory("astra-runtime-test").toFile()
        val file=File(root,"fixture."+kind.suffix)
        val port=ServerSocket(0).use{it.localPort}
        file.writeText(pocketRuntimeStarter(kind))
        val proc=ProcessBuilder(kind.executable,file.absolutePath,port.toString()).redirectErrorStream(true).start()
        try{
            val runtime=if(kind==PocketRuntimeKind.NODE)"node" else  "python"
            var healthy=false
            repeat(20){if(!healthy){Thread.sleep(100);healthy=pocketRuntimeHealthy(port,runtime)}}
            assertTrue(kind.name+" runtime health not observed",healthy)
        }finally{proc.destroyForcibly();proc.waitFor(5,TimeUnit.SECONDS);root.deleteRecursively()}
    }
    @Test fun actualNodeStarter()=runtime(PocketRuntimeKind.NODE)
    @Test fun actualPythonStarter()=runtime(PocketRuntimeKind.PYTHON)
}
