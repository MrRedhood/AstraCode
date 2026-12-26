package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.AiModelCapabilities
import com.astracode.connectors.AiProvider
import com.astracode.connectors.providerEndpointIdentity
import java.util.Locale

/** Opt-in user-message guidance only; never a claim of a native reasoning engine. */
internal const val CHAT_THINKING_GUIDANCE="Check assumptions and verify before answering; give concise result. If useful, finish a normal answer with ASTRA_APPROACH {\"summary\":\"brief public checks\"} on its own line (max 600 chars). Never add it to tool/question/plan directives; no private reasoning."

internal fun withChatThinkingGuidance(request:String,enabled:Boolean):String =
    if(enabled)request+"\n\n"+CHAT_THINKING_GUIDANCE else request

internal enum class ChatThinkingAvailability(val canToggle:Boolean,val explanation:String,val shortReason:String){
    PROMPT_ONLY(true,"Adds one short verification instruction; no extra model request.","Prompt guidance"),
    UNKNOWN(true,"Native support unknown; this is prompt guidance only.","Support unknown"),
    NATIVE(false,"Model supports built-in thinking; no extra guidance is injected.","Built-in thinking"),
    CHECKING(false,"Checking the selected model.","Checking model"),
    CHOOSE_MODEL(false,"Choose an API model first.","Choose model"),
    COMPARISON(false,"Choose one API model to use prompt guidance.","Single model only"),
    LOCAL(false,"External agents manage their own thinking settings.","Agent managed")
}

private val nativeThinkingParameters=setOf("reasoning","reasoning_effort","include_reasoning","thinking",
    "enable_thinking","thinking_budget","thinking_level")

private fun familyStarts(model:String,family:String):Boolean =
    model==family||model.startsWith("$family-")

/**
 * Positive capability evidence has priority. Only documented first-party
 * model families are inferred, never arbitrary custom endpoint aliases.
 * OpenRouter names carry a vendor namespace; otherwise unknown stays unknown.
 * References: developers.openai.com/api/docs/guides/reasoning,
 * ai.google.dev/gemini-api/docs/thinking, platform.claude.com/docs/en/models/overview,
 * api-docs.deepseek.com/guides/thinking_mode/, help.aliyun.com/en/model-studio/deep-thinking.
 */
private fun documentedThinking(provider:AiProvider,modelId:String):ChatThinkingAvailability {
    var model=modelId.lowercase(Locale.ROOT)
    val vendor=if(provider==AiProvider.OPENROUTER){
        val prefix=model.substringBefore('/',"")
        model=model.substringAfter('/',model)
        when(prefix){
            "openai"->AiProvider.OPENAI
            "google"->AiProvider.GOOGLE_GEMINI
            "anthropic"->AiProvider.ANTHROPIC
            "deepseek"->AiProvider.DEEPSEEK
            "qwen"->AiProvider.QWEN
            "mistralai"->AiProvider.MISTRAL
            "x-ai"->AiProvider.XAI
            else->return ChatThinkingAvailability.UNKNOWN
        }
    }else provider
    val native=when(vendor){
        AiProvider.OPENAI->
            listOf("o1","o3","o4-mini","gpt-oss-20b","gpt-oss-120b").any{familyStarts(model,it)}||
                // Chat/instant variants are not inferred as native reasoning.
                (!model.contains("-chat")&&!model.contains("-instant")&&
                    Regex("^gpt-[56](?:\\.\\d+)?(?:-(?:astra|sol|luna|terra|mini|nano|pro|codex)(?:-[a-z0-9.-]+)?|-[0-9]{4}-[0-9]{2}-[0-9]{2})?$").matches(model))
        AiProvider.GOOGLE_GEMINI->{
            model=model.removePrefix("models/")
            listOf("gemini-2.5-pro","gemini-2.5-flash","gemini-2.5-flash-lite","gemini-3-pro",
                "gemini-3-flash","gemini-3.1-pro","gemini-3.1-flash-lite","gemini-3.5-flash-lite",
                "gemini-3.6-flash","gemini-3.8-flash","gemini-4-carbon","gemini-4-neon",
                "gemini-4-hydrogen","gemini-helium").any{familyStarts(model,it)}
        }
        AiProvider.ANTHROPIC->familyStarts(model,"claude-3-7-sonnet")||
            Regex("^claude-(?:sonnet|opus)-(?:4|5)(?:-[0-9]+)*(?:-[a-z0-9.-]+)?$").matches(model)||
            Regex("^claude-haiku-(?:4-5|5)(?:-[a-z0-9.-]+)?$").matches(model)||
            familyStarts(model,"claude-fable-5")||familyStarts(model,"claude-mythos-5")
        AiProvider.DEEPSEEK->listOf("deepseek-reasoner","deepseek-r1","deepseek-v3.2",
            "deepseek-v4-pro","deepseek-v4-flash","deepseek-v4.1-flash","deepseek-flash").any{familyStarts(model,it)}
        AiProvider.QWEN->(!model.contains("-instruct")&&!model.contains("-coder")&&!model.contains("-embedding"))&&
            (listOf("qwq","qwen3-max","qwen3-flash","qwen3-vl-plus","qwen3-omni-flash","qwen-plus-2025-04-28",
                "qwen3.5-plus","qwen3.5-flash","qwen3.6-plus","qwen3.6-flash","qwen3.7-max","qwen3.7-plus",
                "qwen3.7-flash","qwen3.8-max","qwen3.8-flash","qwen4-max").any{familyStarts(model,it)}||
                Regex("^qwen3-(?:0\\.6b|1\\.7b|4b|8b|14b|30b-a3b|32b|235b-a22b)(?:-thinking(?:-[a-z0-9.-]+)?)?$").matches(model)||
                (model.startsWith("qwen3-")&&model.contains("-thinking")))
        // Official provider docs list these exact families; do not infer from
        // arbitrary "reasoning" words or a custom hosted model alias.
        AiProvider.MISTRAL->listOf("magistral-medium","magistral-small","mistral-medium-3-5",
            "mistral-large-4","mistral-small-4").any{familyStarts(model,it)}
        AiProvider.XAI->!model.contains("non-reasoning")&&
            listOf("grok-3-mini","grok-4","grok-4.3","grok-4.5","grok-4.6","grok-4.7",
                "grok-4.20-multi-agent").any{familyStarts(model,it)}
        AiProvider.GROQ->listOf("openai/gpt-oss-20b","openai/gpt-oss-120b","qwen/qwen3-32b",
            "qwen/qwen3.6-27b","qwen/qwen3.8-27b","deepseek-r1-distill-llama-70b",
            "deepseek-r1-distill-qwen-32b").any{familyStarts(model,it)}
        AiProvider.CEREBRAS->listOf("gpt-oss-120b","qwen-3.8-27b").any{familyStarts(model,it)}
        else->false
    }
    if(native)return ChatThinkingAvailability.NATIVE
    val ordinary=when(vendor){
        AiProvider.OPENAI->listOf("gpt-4o","gpt-4.1","gpt-3.5-turbo").any{familyStarts(model,it)}
        AiProvider.GOOGLE_GEMINI->listOf("gemini-1.5-pro","gemini-1.5-flash","gemini-2.0-flash").any{familyStarts(model,it)}
        AiProvider.ANTHROPIC->listOf("claude-3-haiku","claude-3-opus","claude-3-sonnet",
            "claude-3-5-haiku","claude-3-5-sonnet").any{familyStarts(model,it)}
        else->false
    }
    return if(ordinary)ChatThinkingAvailability.PROMPT_ONLY else ChatThinkingAvailability.UNKNOWN
}

internal fun chatThinkingAvailability(route:ChatRoute,metadata:AiModelCapabilities?,
    checked:Boolean=true,comparing:Boolean=false):ChatThinkingAvailability{
    if(comparing)return ChatThinkingAvailability.COMPARISON
    if(route.cli!=null)return ChatThinkingAvailability.LOCAL
    if(route.model.isBlank())return ChatThinkingAvailability.CHOOSE_MODEL
    if(!checked)return ChatThinkingAvailability.CHECKING
    val parameters=metadata?.takeIf{it.provider==route.provider&&it.modelId==route.model}
        ?.supportedParameters.orEmpty().map{it.lowercase(Locale.ROOT)}.toSet()
    if(parameters.any{it in nativeThinkingParameters})return ChatThinkingAvailability.NATIVE
    return documentedThinking(route.provider,route.model)
}

/** Exact model/endpoint scope, not a global preference or unreviewed raw URL. */
internal fun chatThinkingPreferenceKey(route:ChatRoute,baseUrl:String):String{
    val endpoint=if(route.provider.customEndpoint){
        runCatching{providerEndpointIdentity(route.provider,baseUrl)}.getOrElse{baseUrl.trim()}
    }else ""
    return "chat-thinking-"+contentId(listOf(route.id,route.model,endpoint).joinToString("\u0000").toByteArray(Charsets.UTF_8))
}

@Composable
internal fun ChatThinkingControl(
    availability:ChatThinkingAvailability,selected:Boolean,enabled:Boolean,toggle:()->Unit,
    modifier:Modifier=Modifier,compact:Boolean=false,
){
    val active=selected&&availability.canToggle
    val ink=if(active)MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier.heightIn(min=48.dp).chatPane(12,active).testTag("chat-composer-thinking")
        .semantics{stateDescription=availability.explanation}
        .toggleable(value=active,enabled=enabled&&availability.canToggle,role=Role.Switch,onValueChange={toggle()})
        .padding(horizontal=if(compact)4.dp else 10.dp,vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
        if(!compact)Icon(Icons.Outlined.Psychology,null,Modifier.size(19.dp),tint=ink)
        Column(Modifier.weight(1f),horizontalAlignment=if(compact)Alignment.CenterHorizontally else Alignment.Start){
            Text(if(active)"Thinking ✓"else"Thinking",style=MaterialTheme.typography.labelMedium,color=ink,
                maxLines=2,overflow=TextOverflow.Ellipsis,textAlign=if(compact)TextAlign.Center else TextAlign.Start)
            Text(if(compact)availability.shortReason else availability.explanation,
                style=MaterialTheme.typography.labelSmall,color=ink,maxLines=if(compact)2 else 3,
                overflow=TextOverflow.Ellipsis,textAlign=if(compact)TextAlign.Center else TextAlign.Start)
        }
    }
}
