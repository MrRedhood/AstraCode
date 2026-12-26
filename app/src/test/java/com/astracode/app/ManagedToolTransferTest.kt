package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class ManagedToolTransferTest{
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun fixture(block:(ServerSocket,URL)->Unit){
        ServerSocket(0,8,InetAddress.getByName("127.0.0.1")).use{server->
            server.soTimeout=4000
            block(server,URL("http://127.0.0.1:"+server.localPort+"/tool.zip"))
        }
    }
    private fun headers(socket:Socket):Map<String,String>{
        socket.soTimeout=4000
        val reader=socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        require(reader.readLine()?.startsWith("GET ")==true)
        val rows=linkedMapOf<String,String>()
        while(true){val line=reader.readLine().orEmpty();if(line.isEmpty())break;rows[line.substringBefore(':').lowercase()]=line.substringAfter(':').trim()}
        return rows
    }
    private fun respond(socket:Socket,status:String,headers:Map<String,String>,bytes:ByteArray){
        val output=socket.getOutputStream()
        output.write(("HTTP/1.1 "+status+"\r\nConnection: close\r\n"+headers.entries.joinToString(""){it.key+": "+it.value+"\r\n"}+"\r\n").toByteArray(Charsets.US_ASCII))
        output.write(bytes);output.flush()
    }
    private fun serve(server:ServerSocket,actions:List<(Socket,Map<String,String>)->Unit>):Pair<Thread,AtomicReference<Throwable?>>{
        val failure=AtomicReference<Throwable?>(null)
        val worker=thread(isDaemon=true){
            try{actions.forEach{action->server.accept().use{socket->action(socket,headers(socket))}}}
            catch(t:Throwable){failure.set(t)}
        }
        return worker to failure
    }
    private fun await(worker:Pair<Thread,AtomicReference<Throwable?>>){
        worker.first.join(6000)
        assertFalse("HTTP fixture did not settle",worker.first.isAlive)
        worker.second.get()?.let{throw AssertionError("HTTP fixture failed",it)}
    }
    private fun download(target:File,expected:String,url:URL,progress:(ToolTransferProgress)->Unit={}):File=
        downloadPinnedToolArchive(target,expected,url,{it.openConnection() as HttpURLConnection},{it.disconnect()},progress)

    @Test fun aptStatusFramesAreTypedAndBoundsChecked(){
        assertEquals(23.5,aptTransferProgress("dlstatus:2:23.5:Downloading",false)!!.percent!!,0.0001)
        assertEquals(80.0,aptTransferProgress("pmstatus:git:80:Configuring",true)!!.percent!!,0.0001)
        assertEquals(42.5,aptTransferProgress("pmstatus:openjdk-17:aarch64:42.5:Preparing: package",true)!!.percent!!,0.0001)
        assertNull(aptTransferProgress("pmstatus:git:aarch64:NaN:Bad",true))
        for(invalid in listOf("dlstatus:2:100.1:bad","dlstatus:2:NaN:bad","dlstatus:-1:24:bad","dlstatus:x:24:bad","pmstatus:git:100:fake","arbitrary:2:0:value"))
            assertNull(aptTransferProgress(invalid,false))
        val acquisition=aptToolDownloadScript(listOf("git","openssh"))
        val install=aptToolInstallScript(listOf("git","openssh"))
        assertTrue(acquisition.contains("--download-only"))
        assertTrue(acquisition.indexOf("_astra_apt update") in 0 until acquisition.indexOf("_astra_apt install"))
        assertFalse(acquisition.contains("dpkg -s"))
        assertTrue(install.contains("--no-download"))
        assertFalse(install.contains("_astra_apt update"))
        assertTrue(install.contains("dpkg -s git"))
        assertFalse(install.contains("--allow-unauthenticated"))
        assertNull(ToolTransferSpec.restore("apt:git;exit"))
        assertEquals(listOf("git","openssh"),ToolTransferSpec.restore("apt:git openssh")!!.packages)
        assertNull(ToolTransferSpec.restore("sdk:other.zip"))
    }

    @Test fun androidToolInstallRequestsCompatibleCppRuntimeAndVerifiesExecutable(){
        val group=PhoneRuntime.packages.single{it.label=="Android tools"}
        val names=group.packages.split(' ')
        assertEquals(listOf("aapt2","apksigner","libc++"),names)
        val acquisition=aptToolDownloadScript(names)
        val install=aptToolInstallScript(names)
        assertTrue(acquisition.contains("--download-only --no-remove -o APT::Status-Fd=3 aapt2 apksigner libc++"))
        assertTrue(install.contains("--no-download --no-remove -o APT::Status-Fd=3 aapt2 apksigner libc++"))
        assertTrue(install.contains("dpkg-query -W aapt2 && \"\$PREFIX/bin/aapt2\" version || exit 1"))
        assertTrue(install.contains("dpkg-query -W libc++ || exit 1"))
        assertFalse(install.contains("_astra_apt update"))
        assertFalse(install.contains("--allow-unauthenticated"))
    }

    @Test fun cancelledOrInterruptedBytesResumeWithStrongValidatorAndExactRange(){
        val root=Files.createTempDirectory("astra-tool-transfer").toFile()
        try{
            val target=File(root,"sdk.zip")
            val whole=ByteArray(120000){(it%251).toByte()}
            val sent=32000
            fixture{server,url->
                val worker=serve(server,listOf(
                    {socket,headers->
                        assertNull(headers["range"])
                        val out=socket.getOutputStream()
                        out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: "+whole.size+"\r\nETag: \"v1\"\r\n\r\n").toByteArray())
                        out.write(whole,0,sent);out.flush();Thread.sleep(250)
                    },
                    {socket,headers->
                        val offset=headers["range"]!!.removePrefix("bytes=").removeSuffix("-").toInt()
                        assertTrue(offset in 1..sent)
                        assertEquals("\"v1\"",headers["if-range"])
                        respond(socket,"206 Partial Content",mapOf("ETag" to "\"v1\"","Content-Range" to "bytes $offset-${whole.lastIndex}/${whole.size}","Content-Length" to (whole.size-offset).toString()),whole.copyOfRange(offset,whole.size))
                    }
                ))
                assertThrows(Exception::class.java){
                    try{download(target,digest(whole),url){
                        if((it.currentBytes?:0)>0)Thread.currentThread().interrupt()
                    }}finally{Thread.interrupted()}
                }
                assertFalse(target.exists())
                val part=File(root,"sdk.zip.astra-part")
                assertTrue(part.length() in 1L..sent.toLong())
                val progress=mutableListOf<ToolTransferProgress>()
                download(target,digest(whole),url){progress+=it}
                assertArrayEquals(whole,target.readBytes())
                assertFalse(part.exists())
                assertEquals(100.0,progress.last().percent!!,0.0)
                assertTrue(progress.first().currentBytes!!>0)
                await(worker)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun changedTagAndInvalidPartialRestartRatherThanAppending(){
        val root=Files.createTempDirectory("astra-tool-restart").toFile()
        try{
            val target=File(root,"sdk.zip")
            val finalBytes=ByteArray(120){it.toByte()}
            File(root,"sdk.zip.astra-part").writeBytes(ByteArray(10){77})
            File(root,"sdk.zip.astra-etag").writeText("\"old\"")
            fixture{server,url->
                val worker=serve(server,listOf(
                    {socket,headers->
                        assertEquals("bytes=10-",headers["range"])
                        assertEquals("\"old\"",headers["if-range"])
                        respond(socket,"206 Partial Content",mapOf("ETag" to "\"new\"","Content-Range" to "bytes 10-119/120","Content-Length" to "110"),finalBytes.copyOfRange(10,120))
                    },
                    {socket,headers->
                        assertNull(headers["range"]);assertNull(headers["if-range"])
                        respond(socket,"200 OK",mapOf("ETag" to "\"new\"","Content-Length" to "120"),finalBytes)
                    }
                ))
                download(target,digest(finalBytes),url)
                assertArrayEquals(finalBytes,target.readBytes())
                await(worker)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun unknownSizeNeverInventsPercentAndBadDigestIsNotPublished(){
        val root=Files.createTempDirectory("astra-tool-unknown").toFile()
        try{
            val data=byteArrayOf(1,2,3,4)
            val target=File(root,"sdk.zip")
            fixture{server,url->
                val worker=serve(server,listOf({socket,_->respond(socket,"200 OK",emptyMap(),data)}))
                val progress=mutableListOf<ToolTransferProgress>()
                download(target,digest(data),url){progress+=it}
                assertTrue(progress.dropLast(1).all{it.totalBytes==null&&it.percent==null})
                assertEquals(100.0,progress.last().percent!!,0.0)
                await(worker)
            }
            fixture{server,url->
                val worker=serve(server,listOf({socket,_->respond(socket,"200 OK",mapOf("Content-Length" to "4"),byteArrayOf(9,9,9,9))}))
                assertThrows(Exception::class.java){download(target,digest(byteArrayOf(5,6,7,8)),url)}
                assertArrayEquals(data,target.readBytes())
                assertFalse(File(root,"sdk.zip.astra-part").exists())
                await(worker)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun measuredLowSpacePreservesMatchingPartialAndResumeNeedsOnlyRemainingBytes(){
        val root=Files.createTempDirectory("astra-tool-space").toFile()
        try{
            val full=ByteArray(512){(it%251).toByte()}
            val offset=128
            val target=File(root,"sdk.zip")
            val part=File(root,"sdk.zip.astra-part").apply{writeBytes(full.copyOfRange(0,offset))}
            val validator=File(root,"sdk.zip.astra-etag").apply{writeText("\"same\"")}
            val remaining=full.size-offset
            val needed=remaining+toolArchiveSpaceReserve
            fixture{server,url->
                val action:(Socket,Map<String,String>)->Unit={socket,request->
                    assertEquals("bytes=$offset-",request["range"])
                    assertEquals("\"same\"",request["if-range"])
                    respond(socket,"206 Partial Content",mapOf("ETag" to "\"same\"",
                        "Content-Range" to "bytes $offset-${full.lastIndex}/${full.size}",
                        "Content-Length" to remaining.toString()),full.copyOfRange(offset,full.size))
                }
                val worker=serve(server,listOf({socket,request->
                    try{action(socket,request)}catch(_:java.net.SocketException){} // Client rejected storage before reading bytes.
                },action))
                val error=assertThrows(ToolArchiveSpaceException::class.java){
                    downloadPinnedToolArchive(target,digest(full),url,{it.openConnection() as HttpURLConnection},
                        {it.disconnect()},observe={},usableBytes={volume->assertEquals(root.canonicalFile,volume.canonicalFile);needed-1})
                }
                assertEquals(needed,error.requiredBytes)
                assertEquals(needed-1,error.availableBytes)
                assertFalse(target.exists())
                assertArrayEquals(full.copyOfRange(0,offset),part.readBytes())
                assertEquals("\"same\"",validator.readText())
                // Exactly the remaining bytes plus reserve is sufficient; the
                // existing partial is not counted as a new allocation.
                downloadPinnedToolArchive(target,digest(full),url,{it.openConnection() as HttpURLConnection},
                    {it.disconnect()},observe={},usableBytes={needed})
                assertArrayEquals(full,target.readBytes())
                assertFalse(part.exists())
                assertFalse(validator.exists())
                await(worker)
            }
        }finally{root.deleteRecursively()}
    }

    @Test fun insufficientFreshStorageDoesNotCreateAnUntrustedCacheEntry(){
        val root=Files.createTempDirectory("astra-tool-space-fresh").toFile()
        try{
            val target=File(root,"sdk.zip")
            val data=ByteArray(256){it.toByte()}
            fixture{server,url->
                val worker=serve(server,listOf({socket,_->
                    try{respond(socket,"200 OK",mapOf("Content-Length" to data.size.toString(),"ETag" to "\"fresh\""),data)}
                    catch(_:java.net.SocketException){} // Early measured-space rejection closes the body.
                }))
                assertThrows(ToolArchiveSpaceException::class.java){
                    downloadPinnedToolArchive(target,digest(data),url,{it.openConnection() as HttpURLConnection},
                        {it.disconnect()},observe={},usableBytes={toolArchiveSpaceReserve})
                }
                assertFalse(target.exists())
                assertFalse(File(root,"sdk.zip.astra-part").exists())
                assertFalse(File(root,"sdk.zip.astra-etag").exists())
                await(worker)
            }
        }finally{root.deleteRecursively()}
    }

}
