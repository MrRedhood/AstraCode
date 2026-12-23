package com.astracode.connectors

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom

internal fun openAiPromptCacheModel(model:String):Boolean{
    if(model=="gpt-5"||model.startsWith("gpt-5-"))return true
    val minor=Regex("^gpt-5\\.(\\d+)(?:-|$)").find(model)?.groupValues?.get(1)?.toIntOrNull()
    if(minor!=null)return minor<6
    return listOf("gpt-4.1","gpt-4o","o1","o3","o4-mini").any{model==it||model.startsWith(it+"-")}
}
internal fun isolatedPromptCacheKey(salt:String,workspace:String,model:String):String{
    require(salt.matches(Regex("[a-f0-9]{64}"))&&workspace.length in 1..512&&model.length in 1..160)
    return MessageDigest.getInstance("SHA-256").digest((salt+"\u0000"+workspace+"\u0000"+model).toByteArray())
        .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}
}
private val cacheKeyLock=Any()
internal fun officialOpenAiPromptCacheHint(context:Context,provider:AiProvider,workspace:String?,model:String,textLength:Int):String?{
    if(provider!=AiProvider.OPENAI||workspace==null||textLength<4096||!openAiPromptCacheModel(model))return null
    return synchronized(cacheKeyLock){
        val prefs=context.applicationContext.getSharedPreferences("astracode-provider-cache-routing",Context.MODE_PRIVATE)
        val salt=prefs.getString("installation",null)?.takeIf{it.matches(Regex("[a-f0-9]{64}"))}?:ByteArray(32).also(SecureRandom()::nextBytes)
            .joinToString(""){(it.toInt() and 255).toString(16).padStart(2,'0')}.also{check(prefs.edit().putString("installation",it).commit())}
        isolatedPromptCacheKey(salt,workspace,model)
    }
}
