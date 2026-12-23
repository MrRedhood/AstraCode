package com.astracode.connectors

import android.content.Context
import java.io.Closeable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicBoolean

class AstraOfflineException : IOException("AstraOffline blocks external service requests. Disable it explicitly to reconnect.")

/** A process-wide gate for app-managed external sessions, not an Android firewall. */
internal class OfflineRequestGate(initial:Boolean=false){
    @Volatile var offline:Boolean=initial
        private set
    private var active=0
    private val connections=IdentityHashMap<HttpURLConnection,Closeable>()
    @Synchronized fun activeCount()=active
    @Synchronized fun switch(value:Boolean,persist:()->Unit={}){
        if(value==offline)return
        if(value)check(active==0){"Stop or finish active managed online requests/browser sessions first."}
        val previous=offline
        offline=value
        try{persist()}catch(error:Throwable){offline=previous;throw error}
    }
    @Synchronized fun requireOnline(){if(offline)throw AstraOfflineException()}
    fun begin():Closeable{
        synchronized(this){requireOnline();active++}
        val closed=AtomicBoolean()
        return Closeable {
            if(closed.compareAndSet(false,true))synchronized(this){check(active>0);active--}
        }
    }
    fun openHttp(url:URL):HttpURLConnection{
        val lease=begin()
        try{
            val connection=url.openConnection() as HttpURLConnection
            synchronized(this){connections[connection]=lease}
            return connection
        }catch(error:Throwable){lease.close();throw error}
    }
    fun closeHttp(connection:HttpURLConnection){
        try{connection.disconnect()}finally{
            val lease=synchronized(this){connections.remove(connection)}
            lease?.close()
        }
    }
}
object AstraOfflineNetwork{
    const val PREFERENCES="astra-offline-network"
    const val KEY="offline"
    private val gate=OfflineRequestGate()
    @Volatile private var initialized=false
    val enabled:Boolean get()=gate.offline
    val activeExternalCount:Int get()=gate.activeCount()
    @Synchronized fun initialize(context:Context){
        if(initialized)return
        val wanted=context.applicationContext.getSharedPreferences(PREFERENCES,Context.MODE_PRIVATE).getBoolean(KEY,false)
        gate.switch(wanted)
        initialized=true
    }
    fun setOffline(context:Context,value:Boolean){
        initialize(context)
        gate.switch(value){
            check(context.applicationContext.getSharedPreferences(PREFERENCES,Context.MODE_PRIVATE).edit().putBoolean(KEY,value).commit())
        }
    }
    /** Explicitly reject before any managed network work or interactive external app launch. */
    fun requireOnline()=gate.requireOnline()
    fun beginExternal():Closeable=gate.begin()
    fun openHttp(url:URL):HttpURLConnection=gate.openHttp(url)
    fun closeHttp(connection:HttpURLConnection)=gate.closeHttp(connection)
    fun literalLoopback(host:String?):Boolean=host=="127.0.0.1"||host=="::1"||host=="[::1]"
}
