package com.astracode.app

import com.astracode.connectors.AstraOfflineNetwork
import java.io.Closeable
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer

/** Hold a managed network lease through reading or closing the real response body. */
internal object AstraOfflineHttpInterceptor:Interceptor{
    override fun intercept(chain:Interceptor.Chain):Response{
        val lease=AstraOfflineNetwork.beginExternal()
        try{
            val response=chain.proceed(chain.request())
            val body=response.body
            // WebSocket probes hold a separate coroutine-lifetime lease through cancel/close.
            if(body==null||chain.request().header("Upgrade").equals("websocket",ignoreCase=true)){
                lease.close()
                return response
            }
            return response.newBuilder().body(LeasedBody(body,lease)).build()
        }catch(error:Throwable){lease.close();throw error}
    }
    private class LeasedBody(private val body:ResponseBody,private val lease:Closeable):ResponseBody(){
        private val guarded by lazy{
            object:ForwardingSource(body.source()){
                override fun read(sink:okio.Buffer,byteCount:Long):Long{
                    return try{super.read(sink,byteCount).also{if(it==-1L)lease.close()}}
                    catch(error:Throwable){lease.close();throw error}
                }
                override fun close(){try{super.close()}finally{lease.close()}}
            }.buffer()
        }
        override fun contentType():MediaType?=body.contentType()
        override fun contentLength():Long=body.contentLength()
        override fun source():BufferedSource=guarded
    }
}
