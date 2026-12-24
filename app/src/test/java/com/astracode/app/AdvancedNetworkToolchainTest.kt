package com.astracode.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AdvancedNetworkToolchainTest{
    @Test fun localTargetsAndRealHttpGraphQlWebsocket(){
        listOf("8.8.8.8","localhost","127.0.0.2","169.254.169.254","192.168.001.2","0.0.0.0").forEach{
            assertTrue(runCatching{AdvancedNetTarget("http",it,8080,"/")}.isFailure)
        }
        listOf("//other","/../other","/x/%2e%2e/foo","/x#f","/x\\evil").forEach{
            assertTrue(runCatching{AdvancedNetTarget("http","127.0.0.1",8080,it)}.isFailure)
        }
        val lan=AdvancedNetTarget("http","192.168.0.2",8080,"/")
        assertTrue(runCatching{advancedHttp(AdvancedNetRequest(lan,"GET"))}.isFailure)
        assertTrue(runCatching{advancedWebSocket(lan.copy(scheme="ws"),"test")}.isFailure)
        fun from(url:String,append:String=""):AdvancedNetTarget{
            val uri=java.net.URI(url);return AdvancedNetTarget(uri.scheme,uri.host,uri.port,uri.rawPath+append)
        }
        val mocks=listOf(PocketMock("GET","/health",200,"{\"ok\":true}"),
            PocketMock("POST","/graphql",200,"{\"data\":{\"__schema\":{\"types\":[{\"kind\":\"OBJECT\",\"name\":\"Query\"}]}}}"))
        PocketServiceSuite(PocketServiceConfig(setOf(PocketServiceKind.MOCK,PocketServiceKind.WEBSOCKET),mocks=mocks)).use{suite->
            val mock=suite.endpoints.getValue(PocketServiceKind.MOCK)
            val ws=from(suite.endpoints.getValue(PocketServiceKind.WEBSOCKET))
            val target=from(mock,"health")
            val reply=advancedHttp(AdvancedNetRequest(target,"GET"))
            assertEquals(200,reply.status);assertEquals("{\"ok\":true}",reply.text())
            assertTrue(AdvancedManagedPorts.snapshot().any{it.port==target.port})
            val schema=advancedHttp(AdvancedNetRequest(from(mock,"graphql"),"POST",graphqlPayload(ADVANCED_GRAPH_QUERY,"{}")))
            assertEquals(listOf("OBJECT · Query"),advancedGraphQlTypes(schema))
            val frames=advancedWebSocket(ws,"mobile workstation")
            assertEquals("mobile workstation",frames.single{it.direction=="Received"&&it.kind=="Text"}.preview)
        }
        assertTrue(AdvancedManagedPorts.snapshot().none{it.label.startsWith("Pocket")})
    }
    @Test fun redirectIsNotFollowedAndLargeResponseIsRefused(){
        val address=InetAddress.getByName("127.0.0.1")
        ServerSocket(0,2,address).use{other->
            other.soTimeout=300
            fun serving(body:String):Pair<ServerSocket,Thread>{
                val server=ServerSocket(0,2,address)
                val worker=thread(isDaemon=true){
                    server.use{listener->listener.accept().use{socket->
                        socket.soTimeout=3000
                        val reader=socket.getInputStream().bufferedReader()
                        while(true){if(reader.readLine().isNullOrEmpty())break}
                        socket.getOutputStream().write(body.toByteArray(Charsets.US_ASCII));socket.getOutputStream().flush()
                    }}
                }
                return server to worker
            }
            val (redirect,redirectThread)=serving("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:"+other.localPort+"/redirected\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
            val redirected=advancedHttp(AdvancedNetRequest(AdvancedNetTarget("http","127.0.0.1",redirect.localPort,"/"),"GET"))
            assertEquals(302,redirected.status);redirectThread.join(3000)
            assertTrue(runCatching{other.accept()}.exceptionOrNull() is SocketTimeoutException)
            val (large,largeThread)=serving("HTTP/1.1 200 OK\r\nContent-Length: 65537\r\nConnection: close\r\n\r\n")
            assertTrue(runCatching{advancedHttp(AdvancedNetRequest(AdvancedNetTarget("http","127.0.0.1",large.localPort,"/"),"GET"))}.isFailure)
            largeThread.join(3000)
        }
    }
    @Test fun collectionsCompareExactStatusBodyAndRejectSessionSecrets(){
        val target=AdvancedNetTarget("http","127.0.0.1",8080,"/items")
        val request=AdvancedNetRequest(target,"POST","{\"name\":\"sample\"}")
        val response=AdvancedNetResponse(200,20,"[]".toByteArray(),mapOf("Content-Type" to "application/json"))
        val saved=AdvancedSavedRequest("Local items",request,200,response.digest)
        assertEquals(saved,AdvancedSavedRequest.decode(saved.encode()))
        val secretLikeName="sk-"+"a".repeat(24)
        assertTrue(cleaned(secretLikeName)!=secretLikeName)
        assertTrue(runCatching{AdvancedSavedRequest(secretLikeName,request)}.isFailure)
        assertTrue(saved.matches(response))
        assertFalse(saved.matches(response.copy(status=201)))
        assertFalse(saved.matches(response.copy(bytes="[1]".toByteArray())))
        assertTrue(runCatching{AdvancedSavedRequest("Secret",request.copy(target=target.copy(path="/session/abc")))}.isFailure)
        assertTrue(runCatching{AdvancedSavedRequest("Secret",request.copy(target=target.copy(path="/items?key=a")))}.isFailure)
        assertTrue(runCatching{AdvancedSavedRequest("Secret",request.copy(body="{\"password\":\"text\"}"))}.isFailure)
    }
    @Test fun generatedOpenApiIsCompiledAndSchemaMismatchIsObserved(){
        val spec=advancedOpenApi("Fixture","GET","/health",200,"{\"type\":\"object\",\"required\":[\"ok\"],\"properties\":{\"ok\":{\"type\":\"boolean\"}}}")
        assertEquals("/health",documentedOperations(spec).single().path)
        val contract=ApiResponseContract(spec,"GET","/health",200)
        assertTrue(contract.verify(200,"{\"ok\":true}").passed)
        assertFalse(contract.verify(200,"{\"ok\":\"yes\"}").passed)
        assertTrue(runCatching{advancedOpenApi("Bad","GET","/health",200,"{\"type\":\"unsupported\"}")}.isFailure)
    }
    @Test fun actualOpenSslDevelopmentCertIsSelfVerifiedAndPublicOnly(){
        assumeTrue(File("/usr/bin/openssl").canExecute()&&File("/bin/bash").canExecute())
        val home=Files.createTempDirectory("astra-dev-cert").toFile()
        try{
            val id=advancedCertificateId()
            fun execute(script:String):String{
                val process=ProcessBuilder("/bin/bash","-c",script).redirectErrorStream(true).apply{environment()["HOME"]=home.absolutePath}.start()
                assertTrue(process.waitFor(25,TimeUnit.SECONDS));val out=process.inputStream.bufferedReader().readText();assertEquals(out,0,process.exitValue());return out
            }
            val summary=execute(advancedTlsCreate(id,"127.0.0.1"))
            assertTrue(summary.contains("127.0.0.1"))
            val pem=advancedTlsPublicPem(execute(advancedTlsInspect(id,true)))
            assertTrue(pem.startsWith("-----BEGIN CERTIFICATE-----"))
            assertFalse(pem.contains("PRIVATE KEY"))
            assertTrue(File(home,".astracode-dev-certs/"+id+"/key.pem").isFile)
            assertTrue(runCatching{advancedTlsInspect("../unsafe")}.isFailure)
            assertTrue(runCatching{advancedTlsCreate(id,"8.8.8.8")}.isFailure)
        }finally{home.deleteRecursively()}
    }
    @Test fun npmLockGraphResolvesNestedDirectAndTransitiveEdges(){
        val graph=advancedNpmGraph("""{"lockfileVersion":3,"packages":{"":{"dependencies":{"a":"^1.0"},"devDependencies":{"c":"1.0.0"}},"node_modules/a":{"version":"1.0.0","dependencies":{"x":"^2"},"optionalDependencies":{"absent":"1.0"}},"node_modules/a/node_modules/x":{"version":"2.0.0","peerDependencies":{"c":"1.0.0"}},"node_modules/x":{"version":"1.0.0"},"node_modules/c":{"version":"1.0.0"}}}""")
        assertEquals(setOf("a","c"),graph.nodes.filter{it.direct}.map{it.name}.toSet())
        assertEquals("node_modules/a/node_modules/x",graph.edges.single{it.from=="node_modules/a"&&it.name=="x"}.to)
        assertEquals("node_modules/c",graph.edges.single{it.name=="c"&&it.from.isNotEmpty()}.to)
        assertNull(graph.edges.single{it.name=="absent"}.to)
        assertTrue(graph.edges.single{it.name=="absent"}.optional)
        assertTrue(runCatching{advancedNpmGraph("""{"lockfileVersion":1,"packages":{}}""")}.isFailure)
        assertTrue(runCatching{advancedNpmGraph("""{"lockfileVersion":3,"packages":{"":{},"../other":{"version":"1.0"}}}""")}.isFailure)
    }
    @Test fun archiveDigestJournalAndLocalVersionOrdering(){
        val bytes="test archive contents".toByteArray()
        assertEquals(bytes.size.toLong() to contentId(bytes),advancedArchiveDigest(ByteArrayInputStream(bytes)))
        assertTrue(runCatching{advancedArchiveDigest(ByteArrayInputStream(bytes),5)}.isFailure)
        val home=Files.createTempDirectory("astra-import-sdk").toFile()
        try{
            val wrong=File(home,"wrong.zip").apply{writeBytes(bytes)}
            assertTrue(runCatching{advancedImportPinnedSdk(home,pocketSdkComponents.first(),wrong)}.isFailure)
            assertFalse(File(home,".cache/astra-sdk/"+pocketSdkComponents.first().archiveName).exists())
        }finally{home.deleteRecursively()}
        val journal=(1..45).map{ToolJournalEntry("apt:git",ToolTransferPhase.COMPLETE,it.toLong(),1000L+it)}
        assertEquals(journal.take(40),readToolJournal(writeToolJournal(journal)))
        assertTrue(runCatching{ToolJournalEntry("apt:; rm",ToolTransferPhase.COMPLETE,1,1000)}.isFailure)
        assertTrue(runCatching{advancedAptCompare("1;id","2.0")}.isFailure)
        assumeTrue(File("/usr/bin/dpkg").canExecute()&&File("/bin/bash").canExecute())
        val process=ProcessBuilder("/bin/bash","-c",advancedAptCompare("1:1.0","2.0")).redirectErrorStream(true).start()
        assertTrue(process.waitFor(5,TimeUnit.SECONDS));assertEquals(0,process.exitValue())
        assertTrue(process.inputStream.bufferedReader().readText().contains("ASTRA_VERSION_ORDER:newer"))
    }
}
