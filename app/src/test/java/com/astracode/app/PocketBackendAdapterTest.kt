package com.astracode.app

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class PocketBackendAdapterTest{
    private fun verify(kind:PocketRuntimeKind){
        val exists=runCatching{ProcessBuilder(kind.executable,"--version").redirectErrorStream(true).start().let{it.waitFor(5,TimeUnit.SECONDS)&&it.exitValue()==0}}.getOrDefault(false)
        assumeTrue(exists)
        val root=Files.createTempDirectory("astra-backend-adapter").toFile()
        val entry=java.io.File(root,if(kind==PocketRuntimeKind.NODE)"app.mjs" else  "app.py")
        entry.writeText(if(kind==PocketRuntimeKind.NODE)
            "export default (req,res)=>{const b='actual '+req.url;res.writeHead(200,{'Content-Length':b.length});res.end(b)}"
            else "def app(env,start):\n    body=('actual '+env['PATH_INFO']).encode()\n    start('200 OK',[('Content-Length',str(len(body)))])\n    return [body]\n")
        val port=ServerSocket(0).use{it.localPort}
        val token="a".repeat(48)
        val argv=if(kind==PocketRuntimeKind.NODE)listOf(kind.executable,"--input-type=module","-",entry.path,port.toString(),token)
            else listOf(kind.executable,"-",entry.path,port.toString(),token)
        val process=ProcessBuilder(argv).redirectErrorStream(true).start()
        try{
            process.outputStream.use{it.write(pocketBackendAdapter(kind).toByteArray())}
            val prefix="/session/"+token
            val runtime=if(kind==PocketRuntimeKind.NODE)"node" else  "python"
            var observed=false
            repeat(25){if(!observed){Thread.sleep(100);observed=pocketRuntimeHealthy(port,runtime,prefix+"/__astra_local_health")}}
            assertTrue(observed)
            fun get(path:String)=Socket("127.0.0.1",port).use{s->
                s.soTimeout=4000
                s.getOutputStream().apply{write(("GET "+path+" HTTP/1.1\r\nHost: 127.0.0.1:"+port+"\r\nConnection: close\r\n\r\n").toByteArray());flush()}
                s.getInputStream().readBytes().toString(Charsets.UTF_8)
            }
            assertTrue(get("/outside").contains("403"))
            assertTrue(get(prefix+"/hello").endsWith("actual /hello"))
        }finally{process.destroyForcibly();process.waitFor(5,TimeUnit.SECONDS);root.deleteRecursively()}
    }
    @Test fun actualNodeHandlerAdapter()=verify(PocketRuntimeKind.NODE)
    @Test fun actualPythonWsgiAdapter()=verify(PocketRuntimeKind.PYTHON)
    @Test fun exactPlanRejectsUnsafePathAndToken(){
        assertTrue(runCatching{PocketBackendPlan(PocketRuntimeKind.PYTHON,"../secret.py",1234,"a".repeat(48))}.isFailure)
        assertTrue(runCatching{PocketBackendPlan(PocketRuntimeKind.NODE,"app.js",1234,"bad")}.isFailure)
    }
}
