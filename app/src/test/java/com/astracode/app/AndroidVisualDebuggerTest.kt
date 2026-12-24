package com.astracode.app

import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AndroidVisualDebuggerTest{
    private fun body(block:DataOutputStream.()->Unit):ByteArray=ByteArrayOutputStream().let{b->DataOutputStream(b).use{it.block()};b.toByteArray()}
    private fun DataOutputStream.text(value:String){val bytes=value.toByteArray();writeInt(bytes.size);write(bytes)}
    private fun DataOutputStream.location(index:Long=4){writeByte(1);writeLong(10);writeLong(20);writeLong(index)}
    private fun DataInputStream.exact(n:Int)=ByteArray(n).also{readFully(it)}
    @Test fun compositeEventsRespectIdWidths(){
        val s=DebugIdSizes(4,8,4,8,8)
        val event=body{writeByte(2);writeInt(1);writeByte(2);writeInt(3);writeInt(7);location()}
        val hit=decodeDebugEvents(event,s).single()
        assertEquals(7L,hit.thread);assertEquals(4L,hit.location!!.index)
        assertEquals("Ldemo/Outer\$Inner;",debugClassSignature("demo.Outer\$Inner"))
        assertTrue(runCatching{decodeDebugEvents(event.copyOf(10),s)}.isFailure)
    }
    @Test fun actualLoopbackAdbJdwpTransportBreakpointStackLocalsStepAndDetach(){
        val server=ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))
        val worker=Executors.newSingleThreadExecutor()
        val future=worker.submit{
            server.accept().use{socket->
                socket.soTimeout=10000
                val input=DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output=DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                fun service(expected:String){
                    val n=input.exact(4).toString(Charsets.US_ASCII).toInt(16)
                    assertEquals(expected,input.exact(n).toString(Charsets.US_ASCII))
                    output.write("OKAY".toByteArray());output.flush()
                }
                fun command(set:Int,cmd:Int,response:ByteArray=byteArrayOf(),error:Int=0):ByteArray{
                    val length=input.readInt();val id=input.readInt();assertEquals(0,input.readUnsignedByte())
                    assertEquals(set,input.readUnsignedByte());assertEquals(cmd,input.readUnsignedByte())
                    val data=input.exact(length-11)
                    output.writeInt(response.size+11);output.writeInt(id);output.writeByte(128);output.writeShort(error);output.write(response);output.flush()
                    return data
                }
                fun event(kind:Int,request:Int,index:Long){
                    val payload=body{writeByte(2);writeInt(1);writeByte(kind);writeInt(request);writeLong(7);location(index)}
                    output.writeInt(payload.size+11);output.writeInt(990+request);output.writeByte(0);output.writeByte(64);output.writeByte(100);output.write(payload);output.flush()
                }
                service("host:transport:emulator-5554");service("jdwp:123")
                assertEquals("JDWP-Handshake",input.exact(14).toString(Charsets.US_ASCII));output.write("JDWP-Handshake".toByteArray());output.flush()
                command(1,7,body{repeat(5){writeInt(8)}})
                command(1,2,body{writeInt(1);writeByte(1);writeLong(10);writeInt(2)})
                val methods=body{writeInt(1);writeLong(20);text("run");text("()V");writeInt(1)}
                command(2,5,methods)
                val lines=body{writeLong(0);writeLong(8);writeInt(2);writeLong(4);writeInt(10);writeLong(6);writeInt(11)}
                command(6,1,lines)
                val breakpoint=command(15,1,body{writeInt(8)})
                assertEquals(2,breakpoint[0].toInt());event(2,8,4)
                command(15,2)
                command(11,7,body{writeInt(1)})
                command(11,6,body{writeInt(1);writeLong(30);location(4)})
                command(2,1,body{text("Ldemo/Worker;")});command(2,5,methods);command(6,1,lines);command(2,7,body{text("Worker.kt")})
                command(6,2,body{writeInt(0);writeInt(1);writeLong(0);text("count");text("I");writeInt(10);writeInt(1)})
                command(16,1,body{writeInt(1);writeByte('I'.code);writeInt(42)})
                val step=command(15,1,body{writeInt(9)})
                assertEquals(1,step[0].toInt())
                command(1,9);event(1,9,6);command(15,2)
                command(11,7,body{writeInt(1)})
                command(11,6,body{writeInt(1);writeLong(31);location(6)})
                command(2,1,body{text("Ldemo/Worker;")});command(2,5,methods);command(6,1,lines);command(2,7,error=101)
                command(1,6)
            }
        }
        try{
            AndroidVisualDebugger.attachLocal("emulator-5554",123,server.localPort).use{debugger->
                assertEquals(4L,debugger.setBreakpoint("demo.Worker",10).index)
                assertEquals(2,debugger.awaitStop().kind);assertTrue(debugger.paused)
                val frame=debugger.stack(7).single();assertTrue(frame.label.contains("run:10"))
                assertEquals("demo.Worker",frame.binaryClass);assertEquals("Worker.kt",frame.sourceFile);assertEquals(10,frame.sourceLine)
                assertEquals("42",debugger.locals(7,frame).single().value)
                assertEquals(6L,debugger.step(7,1).location!!.index)
                assertTrue(debugger.paused)
                val stripped=debugger.stack(7).single();assertNull(stripped.sourceFile);assertEquals(11,stripped.sourceLine);assertTrue(debugger.paused)
                debugger.dispose()
            }
            future.get(15,TimeUnit.SECONDS)
        }finally{server.close();worker.shutdownNow()}
    }
}
