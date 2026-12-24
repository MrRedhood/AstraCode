package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Deliberately narrow allowlist, not a length heuristic or a second AI classifier. */
fun isStandaloneLiteralPrompt(text:String):Boolean {
    val normalized=text.trim().lowercase(Locale.ROOT).trimEnd('!','.','?').trim()
    if(text.length>64 || text.any{it.isISOControl()})return false
    return normalized in setOf("hi","hello","hey","good morning","good afternoon","good evening",
        "how are you","what can you do","what do you do","what are your capabilities",
        "who are you","what you can do")
}

/** Provider-required envelope only. No system/user prefixes, history, skills, cache or tools. */
internal fun literalChatRequest(provider:AiProvider,model:String,prompt:String,maxOutputTokens:Int):JSONObject {
    require(isStandaloneLiteralPrompt(prompt))
    require(model.isNotBlank() && model.length<=256)
    require(maxOutputTokens in 1..12000)
    val message=JSONObject().put("role","user").put("content",prompt)
    val body=JSONObject().put("model",model)
    return when(provider){
        AiProvider.OPENAI -> body.put("store",false).put("input",JSONArray().put(message)).put("max_output_tokens",maxOutputTokens)
        AiProvider.GOOGLE_GEMINI -> body.put("input",prompt)
        AiProvider.ANTHROPIC -> body.put("messages",JSONArray().put(message)).put("max_tokens",maxOutputTokens)
        AiProvider.OPENROUTER -> body.put("messages",JSONArray().put(message)).put("max_tokens",maxOutputTokens)
            .put("provider",JSONObject().put("allow_fallbacks",false))
            .put("stream_options",JSONObject().put("include_usage",true))
        else -> body.put("messages",JSONArray().put(message)).put(provider.chatTokenLimitField,maxOutputTokens)
    }
}
