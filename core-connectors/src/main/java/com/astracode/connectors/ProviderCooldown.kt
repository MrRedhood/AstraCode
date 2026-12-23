package com.astracode.connectors

import android.content.Context
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.json.JSONObject

/** User-visible scheduling, not quota bypass or automatic retry. Stores provider IDs and timestamps only. */
data class ProviderCooldown(val providerId:String,val observedAt:Long,val resumeAt:Long?,val manual:Boolean){
    init{require(providerId.length in 1..100&&observedAt>0&&(resumeAt==null||resumeAt>=observedAt)&&manual==(resumeAt==null))}
    fun active(now:Long)=manual||requireNotNull(resumeAt)>now
}
fun retryAfterEpochMillis(header:String?,now:Long):Long?{
    val value=header?.trim()?.takeIf{it.length in 1..100}?:return null
    if(value.all(Char::isDigit)){
        val seconds=value.toLongOrNull()?:return null
        // Refuse unrealistic/overflow intervals rather than shortening a provider's delay.
        if(seconds>365L*24*60*60)return null
        return runCatching{Math.addExact(now,seconds*1000L)}.getOrNull()
    }
    return runCatching{ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli().coerceAtLeast(now)}
        .getOrNull()?.takeIf{it-now<=365L*24*60*60*1000}
}
class ProviderCooldownStore(context:Context){
    private val prefs=context.applicationContext.getSharedPreferences("astracode-provider-cooldowns",Context.MODE_PRIVATE)
    private companion object{val lock=Any();val live=mutableMapOf<String,ProviderCooldown>()}
    private fun read(id:String):ProviderCooldown?=live[id]?:prefs.getString(id,null)?.let{raw->
        val o=JSONObject(raw);ProviderCooldown(id,o.getLong("observed"),if(o.isNull("resume"))null else o.getLong("resume"),o.getBoolean("manual"))
    }
    fun active(now:Long=System.currentTimeMillis()):List<ProviderCooldown> = synchronized(lock){
        AiProvider.entries.mapNotNull{read(it.id)}.filter{it.active(now)}
    }
    fun requireAvailable(provider:AiProvider,now:Long=System.currentTimeMillis()){
        val row=synchronized(lock){read(provider.id)}
        if(row?.active(now)==true)throw AiProviderRequestException(provider.displayName+
            if(row.manual)" is paused after a rate-limit/quota response. Check your provider before explicitly clearing the pause." else
                " is paused until "+java.util.Date(requireNotNull(row.resumeAt))+" per Retry-After; no request sent.",
            429,false,initialHttpFailure=false,retryAfterAt=row.resumeAt)
    }
    fun record(provider:AiProvider,resumeAt:Long?,now:Long=System.currentTimeMillis())=synchronized(lock){
        val old=read(provider.id)?.takeIf{it.active(now)}
        val until=if(resumeAt==null||old?.manual==true)null else maxOf(resumeAt,old?.resumeAt?:resumeAt).coerceAtLeast(now)
        val row=ProviderCooldown(provider.id,now,until,until==null)
        live[provider.id]=row
        prefs.edit().putString(provider.id,JSONObject().put("observed",row.observedAt).put("resume",row.resumeAt?:JSONObject.NULL).put("manual",row.manual).toString()).commit()
    }
    /** Only a user-confirmed resolved indefinite quota/rate condition may be cleared; finite cooldowns cannot be shortened. */
    fun clearManual(providerId:String):Boolean=synchronized(lock){
        val row=read(providerId)?:return@synchronized false
        require(row.manual){"Wait until the provider Retry-After time."}
        if(prefs.edit().remove(providerId).commit()){live.remove(providerId);true}else false
    }
}
