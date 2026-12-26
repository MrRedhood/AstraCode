package com.astracode.connectors

import org.json.JSONObject
import java.io.BufferedReader

sealed interface AiStreamEvent {
    data class TextDelta(val text: String, val agentId: String? = null) : AiStreamEvent
    data class Status(val message: String, val agentId: String? = null, val publicSummary: Boolean = false) : AiStreamEvent
    /** Redacted bounded snapshot of documented public provider reasoning. A
     * completed part may be saved as presentation metadata; previews never are. */
    data class PublicReasoning(val text:String,val source:PublicReasoningSource,val completed:Boolean,
        val part:Int=0,val agentId:String?=null) : AiStreamEvent
    data class ToolStarted(val name: String, val agentId: String? = null) : AiStreamEvent
    data class ToolFinished(
        val name: String,
        val succeeded: Boolean,
        val target: String = "",
        val elapsedMs: Long? = null,
        val agentId: String? = null,
    ) : AiStreamEvent
    data class Usage(
        val usage: AiTokenUsage,
        val agentId: String? = null,
    ) : AiStreamEvent
}

data class AiStreamToolCall(
    val id: String,
    val name: String,
    val arguments: JSONObject,
)

private const val MAX_TOKEN_COUNTER=1_000_000_000_000L
private fun validCounter(value:Long?):Long?=value?.takeIf{it in 0L..MAX_TOKEN_COUNTER}
private fun checkedCounterSum(left:Long?,right:Long?):Long?{
    val l=validCounter(left)?:return null
    val r=validCounter(right)?:return null
    return runCatching{Math.addExact(l,r)}.getOrNull()?.let(::validCounter)
}
data class AiTokenUsage(
    val inputTokens:Long?=null,
    val outputTokens:Long?=null,
    val totalTokens:Long?=null,
    val cachedInputTokens:Long?=null,
    val estimatedCostUsd:Double?=null,
){
    internal fun normalized():AiTokenUsage{
        val input=validCounter(inputTokens)
        val output=validCounter(outputTokens)
        val sum=checkedCounterSum(input,output)
        val cached=validCounter(cachedInputTokens)?.takeIf{input==null||it<=input}
        val total=validCounter(totalTokens)?.takeIf{if(input!=null&&output!=null)sum!=null&&it>=sum else true}
        val price=estimatedCostUsd?.takeIf{it.isFinite()&&it>=0.0&&input!=null&&output!=null&&cached!=null}
        return AiTokenUsage(input,output,total,cached,price)
    }
    fun withPricing(pricing:AiModelPricing?):AiTokenUsage{
        val known=normalized()
        if(pricing==null)return known
        val input=known.inputTokens
        val output=known.outputTokens
        val cached=known.cachedInputTokens
        // A missing/contradictory cache count means the actual discounted share
        // is unknown. Do not silently price it as zero or fail the real response.
        val cost=if(input!=null&&output!=null&&cached!=null)runCatching{
            pricing.estimateCostUsd(input,output,cached)
        }.getOrNull()?.takeIf{it.isFinite()&&it>=0.0}else null
        return known.copy(estimatedCostUsd=cost)
    }
    /** Unknown or inconsistent counters remain unknown; overflow cannot become
     * a negative displayed token total or an unrelated pricing failure. */
    fun plus(other:AiTokenUsage):AiTokenUsage{
        val a=normalized();val b=other.normalized()
        val cost=if(a.estimatedCostUsd!=null&&b.estimatedCostUsd!=null)
            (a.estimatedCostUsd+b.estimatedCostUsd).takeIf{it.isFinite()}else null
        return AiTokenUsage(checkedCounterSum(a.inputTokens,b.inputTokens),
            checkedCounterSum(a.outputTokens,b.outputTokens),checkedCounterSum(a.totalTokens,b.totalTokens),
            checkedCounterSum(a.cachedInputTokens,b.cachedInputTokens),cost).normalized()
    }
}

/** Provider-returned protocol continuation, held only in memory for the same tool loop. */
class AiToolContinuation internal constructor(private val exact:String){
    internal fun appendTo(message:JSONObject){message.put("reasoning_content",exact)}
    override fun toString()="[private provider continuation]"
}

data class AiStreamResult(
    val text: String,
    val toolCalls: List<AiStreamToolCall>,
    val finalPayload: JSONObject?,
    val interactionId: String? = null,
    val usage: AiTokenUsage? = null,
    val toolContinuation:AiToolContinuation?=null,
    val publicRefusal:Boolean=false,
)

/** Incrementally converts provider-specific SSE data events into common output. */
class AiStreamAccumulator(private val provider: AiProvider,private val retainToolContinuation:Boolean=false,
    private val allowRefusalText:Boolean=false) {
    private data class ToolBuilder(
        var id: String = "",
        var name: String = "",
        val arguments: StringBuilder = StringBuilder(),
        var nativeStarted:Boolean=false,
        var nativeFinished:Boolean=false,
        var explicitEmptyArguments:Boolean=false,
        var argumentsFinalized:Boolean=false,
        var nativeItemId:String="",
    )

    // Responses refusal text is ordinary public output, not private reasoning.
    // Only a conversational caller may expose it as a reply. Structured and
    // tool callers must terminate without interpreting it as a proposal.
    private data class RefusalPart(val value:StringBuilder=StringBuilder(),var done:Boolean=false)
    private val openAiRefusals=linkedMapOf<Triple<String,Int,Int>,RefusalPart>()
    private var refusalChars=0

    private val text = StringBuilder()
    private val tools = linkedMapOf<String, ToolBuilder>()
    private var finalPayload: JSONObject? = null
    private var nativeTerminal:String?=null
    private var chatFinishReason:String?=null
    private var lastOpenAiSequence:Long?=null
    private var lastOpenAiEventDigest:ByteArray?=null
    private val nativeProtocol=provider in setOf(AiProvider.OPENAI,AiProvider.GOOGLE_GEMINI,AiProvider.ANTHROPIC)
    internal var terminalFrameReceived=false
        private set
    private var geminiInteractionId = ""
    private val publicReasoning=PublicReasoningBuffer()
    private val geminiThoughts=linkedSetOf<String>()
    private val anthropicThinking=linkedSetOf<String>()
    private val deepSeekContinuation=StringBuilder()
    private var observedDeepSeekContinuation=false
    private var inputTokens: Long? = null
    private var outputTokens: Long? = null
    private var totalTokens: Long? = null
    private var invalidReportedTotal=false
    private var cachedInputTokens: Long? = null

    fun accept(data: String, onEvent: (AiStreamEvent) -> Unit = {}) {
        // Once an explicit terminal frame arrives, never mutate the result with trailing data.
        if(terminalFrameReceived||data.isBlank())return
        if(data.trim()=="[DONE]"){
            terminalFrameReceived=true
            return
        }
        val json = try {
            JSONObject(data)
        } catch (error: Exception) {
            throw AiProviderProtocolException(
                provider.displayName + " stream returned malformed JSON",
            )
        }
        // Responses event sequences identify a wire event, not its text. An
        // exact replay must not emit the same delta, summary or tool twice.
        // Legacy frames without a sequence retain normal provider semantics.
        if(provider==AiProvider.OPENAI&&!acceptOpenAiSequence(json,data))return
        // All error envelopes share one classifier, and usage may be delivered in
        // this same failing event. A stream error is never an initial HTTP failure.
        if((json.has("error")&&!json.isNull("error"))||json.optString("type")=="error"||json.optString("event_type")=="error"){
            captureErrorUsage(json)
            terminalFrameReceived=true
            throw streamError(json,provider.displayName+" streaming failed")
        }

        when (provider) {
            AiProvider.OPENAI -> acceptOpenAi(json, onEvent)
            AiProvider.GOOGLE_GEMINI -> acceptGemini(json, onEvent)
            AiProvider.ANTHROPIC -> acceptAnthropic(json, onEvent)
            AiProvider.QWEN,
            AiProvider.DEEPSEEK, AiProvider.GROQ, AiProvider.MISTRAL, AiProvider.XAI,
            AiProvider.CEREBRAS, AiProvider.NVIDIA,
            AiProvider.OPENROUTER, AiProvider.OPENAI_COMPATIBLE -> acceptChatCompletion(json, onEvent)
        }
    }

    private fun acceptOpenAiSequence(json:JSONObject,data:String):Boolean{
        if(!json.has("sequence_number"))return true
        val sequence=(json.opt("sequence_number") as? Number)?.toString()?.toLongOrNull()
            ?.takeIf{it>=0L}?:throw AiProviderProtocolException("Invalid Responses event sequence")
        val previous=lastOpenAiSequence
        protocol(previous==null||sequence>=previous,"Responses event sequence moved backwards")
        val digest=java.security.MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
        if(sequence==previous){
            // Keep only the last event digest, not private raw response data.
            // Contradictory or out-of-order frames are a protocol failure, never
            // silently treated as another executable output.
            protocol(lastOpenAiEventDigest?.contentEquals(digest)==true,"Contradictory Responses event replay")
            return false
        }
        lastOpenAiSequence=sequence
        lastOpenAiEventDigest=digest
        return true
    }

    /** Parser snapshots are useful for display/tests only. The transport uses
     * completedResult, which cannot return any executable unfinished tool call. */
    fun result():AiStreamResult=buildResult(false)

    internal fun completedResult():AiStreamResult{
        val payload=finalPayload?:throw AiProviderProtocolException(provider.displayName+" stream ended without a completion event")
        if(nativeProtocol&&nativeTerminal==null)throw AiProviderProtocolException(provider.displayName+" stream ended before its native terminal frame")
        val status=payload.optString("status")
        if(status in setOf("failed","cancelled","incomplete"))throw AiProviderRequestException(
            provider.displayName+" returned status "+status,null,false)
        protocol(status in setOf("completed","requires_action"),"Unknown provider completion status")
        when(provider){
            AiProvider.OPENAI->{
                protocol(nativeTerminal=="response.completed"&&status=="completed","Contradictory Responses completion")
                val terminalRefusal=payload.optJSONArray("output")?.let{items->
                    (0 until items.length()).any{index->
                        val parts=items.optJSONObject(index)?.optJSONArray("content")
                        parts!=null&&(0 until parts.length()).any{part->parts.optJSONObject(part)?.optString("type")=="refusal"}
                    }
                }==true
                if(openAiRefusals.isNotEmpty()||terminalRefusal){
                    if(!allowRefusalText||tools.isNotEmpty())throw AiProviderRequestException(
                        "OpenAI declined the structured or tool request.",null,false,restrictedFailure=true)
                    protocol(openAiRefusals.isNotEmpty()&&openAiRefusals.values.all{it.done&&it.value.isNotBlank()},
                        "OpenAI refusal text did not complete")
                    // When a final output snapshot is supplied, it must agree
                    // with each verified streamed public refusal part.
                    if(payload.has("output")){
                        val items=payload.optJSONArray("output")
                            ?:throw AiProviderProtocolException("Invalid Responses refusal terminal output")
                        val received=linkedMapOf<Triple<String,Int,Int>,String>()
                        for(outputIndex in 0 until items.length()){
                            val item=items.optJSONObject(outputIndex)?:continue
                            val parts=item.optJSONArray("content")?:continue
                            for(contentIndex in 0 until parts.length()){
                                val part=parts.optJSONObject(contentIndex)?:continue
                                if(part.optString("type")!="refusal")continue
                                val itemId=item.opt("id") as? String
                                    ?:throw AiProviderProtocolException("Missing terminal Responses refusal item identifier")
                                val value=part.opt("refusal") as? String
                                    ?:throw AiProviderProtocolException("Invalid terminal Responses refusal text")
                                received[Triple(itemId,outputIndex,contentIndex)]=value
                            }
                        }
                        protocol(received==openAiRefusals.mapValues{it.value.value.toString()},
                            "Terminal Responses refusal contradicts streamed text")
                    }
                }
                // If the terminal snapshot enumerates function calls, they must match
                // the fully received streamed calls; never manufacture omitted calls.
                payload.optJSONArray("output")?.let{items->
                    val calls=(0 until items.length()).mapNotNull{items.optJSONObject(it)}
                        .filter{it.optString("type")=="function_call"}
                    protocol(calls.size==tools.size&&calls.map{it.optString("call_id")}.toSet()==tools.values.map{it.id}.toSet(),
                        "Terminal Responses function calls do not match streamed calls")
                    for(call in calls){
                        val tool=tools.values.singleOrNull{it.id==call.optString("call_id")}
                            ?:throw AiProviderProtocolException("Ambiguous streamed tool identity")
                        protocol(call.optString("name")==tool.name&&call.optString("arguments")==tool.arguments.toString(),
                            "Terminal Responses function signature or arguments contradict streamed call")
                    }
                }
            }
            AiProvider.GOOGLE_GEMINI->{
                protocol(nativeTerminal=="interaction.completed"&&(status=="requires_action")==tools.isNotEmpty(),
                    "Gemini continuation status does not match client tool calls")
                if(status=="requires_action")protocol(geminiInteractionId.isNotBlank(),"Missing Gemini interaction continuation identifier")
            }
            AiProvider.ANTHROPIC->{
                protocol(nativeTerminal=="message_stop","Missing Anthropic message_stop")
                val reason=payload.optString("stop_reason")
                protocol(reason in setOf("end_turn","stop_sequence","tool_use","refusal")&&(reason=="tool_use")==tools.isNotEmpty(),
                    "Anthropic stop reason contradicts received tool calls")
            }
            else->{
                // Chat-compatible providers may close at a valid finish_reason without [DONE].
                protocol(chatFinishReason in setOf("stop","tool_calls")&&status=="completed"&&
                    (chatFinishReason=="tool_calls")==tools.isNotEmpty(),"Chat finish reason contradicts received tool calls")
            }
        }
        val result=buildResult(true)
        protocol(result.text.isNotBlank()||result.toolCalls.isNotEmpty(),"The AI stream returned no text or completed tool calls")
        return result
    }

    private fun protocol(accepted:Boolean,message:String){
        if(!accepted)throw AiProviderProtocolException(message)
    }
    private fun ToolBuilder.validIdentity()=id.length in 1..256&&id.none{it.isWhitespace()||it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&
        name.matches(Regex("[A-Za-z0-9_-]{1,128}"))
    private fun toolFor(key:String):ToolBuilder{
        protocol(key.toIntOrNull()?.let{it in 0..4096}==true,"Invalid tool call index")
        protocol(key in tools||tools.size<64,"Too many tool calls in one model response")
        return tools.getOrPut(key){ToolBuilder()}
    }
    private fun nativeIndex(event:JSONObject,field:String):String{
        val raw=event.opt(field)
        protocol(raw is Number&&raw.toDouble()==raw.toInt().toDouble(),"Missing or invalid native tool index")
        return (raw as Number).toInt().toString()
    }
    private fun beginNativeTool(tool:ToolBuilder,id:String,name:String){
        protocol(!tool.nativeStarted&&!tool.nativeFinished,"Duplicate native tool start")
        tool.id=id;tool.name=name;tool.nativeStarted=true
        protocol(tool.validIdentity(),"Missing or invalid native tool identity")
    }
    private fun confirmFinalArguments(tool:ToolBuilder,raw:String){
        protocol(raw.isNotBlank(),"Missing final native function arguments")
        if(tool.arguments.isEmpty())appendToolArguments(tool,raw)
        else protocol(tool.arguments.toString()==raw,"Final function arguments contradict streamed arguments")
        tool.argumentsFinalized=true
    }
    private fun buildResult(strict:Boolean): AiStreamResult {
        if(strict){
            protocol(tools.values.map{it.id}.distinct().size==tools.size,"Duplicate tool call identities")
            for(builder in tools.values){
                protocol(builder.validIdentity(),"Missing or invalid tool call identity")
                if(nativeProtocol)protocol(builder.nativeStarted&&builder.nativeFinished,"Native tool call did not finish")
                protocol(builder.arguments.isNotBlank()||builder.explicitEmptyArguments,"Missing completed tool arguments")
            }
        }
        val parsed = tools.map { (key, builder) ->
            if(provider in setOf(AiProvider.QWEN,AiProvider.DEEPSEEK)&&
                (builder.id.isBlank()||builder.id.any(Char::isISOControl)||!builder.name.matches(Regex("[A-Za-z0-9_-]{1,128}"))))
                throw AiProviderProtocolException("Missing or invalid native tool call identity")
            val args = try {
                val raw=builder.arguments.toString().ifBlank{"{}"}
                if(strict){
                    strictProviderToolArguments(raw)
                }else JSONObject(raw)
            } catch (error: Exception) {
                throw AiProviderProtocolException(
                    "The AI returned malformed tool arguments",
                )
            }
            AiStreamToolCall(
                id = builder.id.ifBlank { key },
                name = builder.name,
                arguments = args,
            )
        }
        return AiStreamResult(
            text.toString(),
            parsed,
            finalPayload,
            geminiInteractionId.ifBlank { null },
            observedUsage(),
            if(observedDeepSeekContinuation&&parsed.isNotEmpty())AiToolContinuation(deepSeekContinuation.toString()) else null,
            publicRefusal=openAiRefusals.isNotEmpty(),
        )
    }

    /** Known counters are available even when a provider response or tool payload fails. */
    internal fun observedUsage():AiTokenUsage?{
        val input=validCounter(inputTokens)
        val output=validCounter(outputTokens)
        val total=totalTokens?:if(!invalidReportedTotal)checkedCounterSum(input,output)else null
        val result=AiTokenUsage(input,output,total,cachedInputTokens).normalized()
        return result.takeIf{it.inputTokens!=null||it.outputTokens!=null||it.totalTokens!=null||it.cachedInputTokens!=null}
    }

    fun interactionId(): String = geminiInteractionId

    private fun acceptOpenAi(json: JSONObject, onEvent: (AiStreamEvent) -> Unit) {
        when (json.optString("type")) {
            "response.reasoning_summary_text.delta", "response.reasoning_summary_text.done" -> {
                // Only the documented public summary events, never reasoning_text
                // deltas or encrypted reasoning items, belong in this disclosure.
                val index=json.optInt("summary_index",0)
                if(index !in 0..4096)return
                val part="openai:${json.optString("item_id").take(256)}:$index"
                if(json.optString("type")=="response.reasoning_summary_text.delta"){
                    (json.opt("delta") as? String)?.let{
                        publicReasoning.delta(part,PublicReasoningSource.ProviderSummary,it,onEvent)
                    }
                }else publicReasoning.complete(part,PublicReasoningSource.ProviderSummary,
                    json.opt("text") as? String,onEvent)
            }
            "response.output_text.delta" -> appendText(json.optString("delta"), onEvent)
            "response.refusal.delta", "response.refusal.done" -> acceptOpenAiRefusal(json,onEvent)
            "response.output_item.added", "response.output_item.done" -> {
                val item = json.optJSONObject("item") ?: return
                if (item.optString("type") == "function_call") {
                    val index=nativeIndex(json,"output_index")
                    val tool=toolFor(index)
                    val id=item.optString("call_id")
                    val name=item.optString("name")
                    val arguments=item.opt("arguments") as? String
                    if(json.optString("type")=="response.output_item.added"){
                        beginNativeTool(tool,id,name)
                        val itemId=item.optString("id")
                        protocol(itemId.length in 1..256&&itemId.none{it.isISOControl()||it.isWhitespace()},"Missing or invalid Responses item identifier")
                        tool.nativeItemId=itemId
                        if(!arguments.isNullOrBlank())appendToolArguments(tool,arguments)
                        if(name.isNotBlank())onEvent(AiStreamEvent.Status("Model requested a tool"))
                    }else{
                        protocol(tool.nativeStarted&&!tool.nativeFinished&&tool.id==id&&tool.name==name&&tool.nativeItemId==item.optString("id"),
                            "Responses tool done identity contradicts its start")
                        protocol(!item.has("status")||item.optString("status")=="completed","Responses tool item did not complete")
                        confirmFinalArguments(tool,arguments.orEmpty())
                        tool.nativeFinished=true
                    }
                }
            }
            "response.function_call_arguments.delta" -> {
                val key=nativeIndex(json,"output_index")
                val tool=toolFor(key)
                protocol(tool.nativeStarted&&tool.nativeItemId==json.optString("item_id"),"Function arguments do not match native tool item")
                appendToolArguments(tool,json.opt("delta") as? String?:throw AiProviderProtocolException("Invalid function argument fragment"))
            }
            "response.function_call_arguments.done" -> {
                val key=nativeIndex(json,"output_index")
                val tool=toolFor(key)
                protocol(tool.nativeStarted&&!tool.nativeFinished&&tool.nativeItemId==json.optString("item_id"),"Unmatched final function arguments")
                confirmFinalArguments(tool,(json.opt("arguments") as? String).orEmpty())
            }
            "response.completed", "response.incomplete", "response.failed", "response.cancelled" -> {
                val event=json.optString("type")
                terminalFrameReceived=true
                nativeTerminal=event
                finalPayload=json.optJSONObject("response")
                captureOpenAiUsage(finalPayload?.optJSONObject("usage")?:json.optJSONObject("usage"))
                protocol(finalPayload?.optString("status")==event.removePrefix("response."),"Responses terminal event and status disagree")
                if(event=="response.failed"){
                    val responseError=finalPayload?.optJSONObject("error")?:JSONObject()
                    throw streamError(JSONObject().put("error",responseError),"OpenAI response failed")
                }
            }
            "error" -> throw streamError(json, "OpenAI streaming failed")
        }
    }

    private fun acceptOpenAiRefusal(json:JSONObject,onEvent:(AiStreamEvent)->Unit){
        val itemId=json.opt("item_id") as? String?:throw AiProviderProtocolException("Missing Responses refusal item identifier")
        protocol(itemId.length in 1..256&&itemId.none{it.isWhitespace()||it.isISOControl()},"Invalid Responses refusal item identifier")
        fun refusalIndex(field:String):Int=nativeIndex(json,field).toIntOrNull()?.takeIf{it in 0..4096}
            ?:throw AiProviderProtocolException("Invalid Responses refusal index")
        val outputIndex=refusalIndex("output_index")
        val contentIndex=refusalIndex("content_index")
        val key=Triple(itemId,outputIndex,contentIndex)
        protocol(key in openAiRefusals||openAiRefusals.size<64,"Too many Responses refusal parts")
        val part=openAiRefusals.getOrPut(key){RefusalPart()}
        protocol(!part.done,"Responses refusal arrived after its completion")
        fun append(value:String){
            protocol(refusalChars+value.length<=MAX_STREAM_TEXT_CHARS,"Responses refusal exceeded the output size limit")
            refusalChars+=value.length
            part.value.append(value)
            if(allowRefusalText)appendText(value,onEvent)
        }
        if(json.optString("type")=="response.refusal.delta"){
            append(json.opt("delta") as? String?:throw AiProviderProtocolException("Invalid Responses refusal delta"))
        }else{
            val value=json.opt("refusal") as? String?:throw AiProviderProtocolException("Invalid Responses refusal text")
            protocol(value.isNotBlank(),"Empty Responses refusal text")
            // A provider may send the finalized text without partial deltas.
            if(part.value.isEmpty())append(value)
            else protocol(part.value.toString()==value,"Final Responses refusal contradicts streamed text")
            part.done=true
        }
    }

    private fun acceptGemini(json: JSONObject, onEvent: (AiStreamEvent) -> Unit) {
        when (json.optString("event_type")) {
            "interaction.created" -> {
                val createdId=json.optJSONObject("interaction")?.optString("id").orEmpty()
                protocol(geminiInteractionId.isBlank()||createdId==geminiInteractionId,"Gemini interaction identifiers disagree")
                geminiInteractionId=createdId
            }
            "step.start" -> {
                val step = json.optJSONObject("step") ?: return
                if (step.optString("type") == "function_call") {
                    val index=nativeIndex(json,"index")
                    val tool=toolFor(index)
                    beginNativeTool(tool,step.optString("id"),step.optString("name"))
                    // Gemini starts a function with empty arguments and streams JSON fragments.
                    // Explicit {} supports zero-argument tools; do not invent absent args.
                    step.optJSONObject("arguments")?.let{initial->
                        protocol(initial.length()==0,"Unexpected nonempty Gemini initial arguments")
                        tool.explicitEmptyArguments=true
                    }
                    if(tool.name.isNotBlank())onEvent(AiStreamEvent.Status("Model requested a tool"))
                }
            }
            "step.delta" -> {
                val delta = json.optJSONObject("delta") ?: return
                when (delta.optString("type")) {
                    "text" -> appendText(delta.optString("text"), onEvent)
                    "thought_summary" -> {
                        val part = delta.optJSONObject("content") ?: return
                        if(part.optString("type")=="text"){
                            val index=json.optInt("index",-1)
                            val key="gemini:$index"
                            if(index in -1..4096 && (key in geminiThoughts||geminiThoughts.size<16)){
                                geminiThoughts+=key
                                (part.opt("text") as? String)?.let{
                                    publicReasoning.delta(key,PublicReasoningSource.ProviderSummary,it,onEvent)
                                }
                            }
                        }
                    }
                    "arguments_delta" -> {
                        val key=nativeIndex(json,"index")
                        val tool=toolFor(key)
                        protocol(tool.nativeStarted,"Gemini arguments arrived before tool start")
                        appendToolArguments(tool,delta.opt("arguments") as? String?:throw AiProviderProtocolException("Invalid Gemini argument fragment"))
                    }
                }
            }
            "step.stop"->{
                val thoughtKey="gemini:${json.optInt("index",-1)}"
                if(thoughtKey in geminiThoughts)publicReasoning.complete(thoughtKey,PublicReasoningSource.ProviderSummary,onEvent=onEvent)
                val key=nativeIndex(json,"index")
                tools[key]?.let{tool->
                    protocol(tool.nativeStarted&&!tool.nativeFinished,"Unmatched Gemini tool stop")
                    tool.nativeFinished=true
                }
            }
            "interaction.completed" -> {
                terminalFrameReceived=true
                nativeTerminal="interaction.completed"
                geminiThoughts.forEach{
                    publicReasoning.complete(it,PublicReasoningSource.ProviderSummary,onEvent=onEvent)
                }
                finalPayload = json.optJSONObject("interaction")
                captureGeminiUsage(finalPayload?.optJSONObject("usage")?:json.optJSONObject("usage"))
                val status=finalPayload?.optString("status").orEmpty()
                protocol(status in setOf("completed","requires_action","failed","cancelled","incomplete"),"Unknown Gemini terminal status")
                val exactId=finalPayload?.optString("id").orEmpty()
                protocol(geminiInteractionId.isBlank()||exactId.isBlank()||geminiInteractionId==exactId,"Gemini interaction identifiers disagree")
                if(geminiInteractionId.isBlank())geminiInteractionId=exactId
            }
            "error" -> throw streamError(json, "Gemini streaming failed")
        }
    }

    private fun acceptAnthropic(json: JSONObject, onEvent: (AiStreamEvent) -> Unit) {
        when (json.optString("type")) {
            "message_start" -> captureAnthropicUsage(json.optJSONObject("message")?.optJSONObject("usage"))
            "content_block_start" -> {
                val block = json.optJSONObject("content_block") ?: return
                if(block.optString("type")=="thinking"){
                    val index=json.optInt("index",-1)
                    val key="anthropic:$index"
                    if(index in 0..4096&&(key in anthropicThinking||anthropicThinking.size<16)){
                        anthropicThinking+=key
                        (block.opt("thinking") as? String)?.let{
                            publicReasoning.delta(key,PublicReasoningSource.ProviderOutput,it,onEvent)
                        }
                    }
                }else if (block.optString("type") == "tool_use") {
                    val tool=toolFor(nativeIndex(json,"index"))
                    beginNativeTool(tool,block.optString("id"),block.optString("name"))
                    block.optJSONObject("input")?.let{
                        protocol(it.length()==0,"Unexpected nonempty Anthropic initial tool input")
                        tool.explicitEmptyArguments=true
                    }
                    onEvent(AiStreamEvent.Status("Model requested a tool"))
                }
            }
            "content_block_delta" -> {
                protocol(finalPayload==null,"Anthropic content arrived after its stop reason")
                val delta = json.optJSONObject("delta") ?: return
                when (delta.optString("type")) {
                    "text_delta" -> appendText(delta.optString("text"), onEvent)
                    "thinking_delta" -> {
                        val key="anthropic:${json.optInt("index",-1)}"
                        if(key in anthropicThinking)(delta.opt("thinking") as? String)?.let{
                            publicReasoning.delta(key,PublicReasoningSource.ProviderOutput,it,onEvent)
                        }
                    }
                    "input_json_delta" -> {
                        val tool=toolFor(nativeIndex(json,"index"))
                        protocol(tool.nativeStarted,"Anthropic arguments arrived before tool start")
                        appendToolArguments(tool,delta.opt("partial_json") as? String?:throw AiProviderProtocolException("Invalid Anthropic argument fragment"))
                    }
                }
            }
            "content_block_stop"->{
                val thinkingKey="anthropic:${json.optInt("index",-1)}"
                if(thinkingKey in anthropicThinking)publicReasoning.complete(thinkingKey,PublicReasoningSource.ProviderOutput,onEvent=onEvent)
                val key=json.optInt("index",-1).toString()
                tools[key]?.let{tool->
                    protocol(tool.nativeStarted&&!tool.nativeFinished,"Unmatched Anthropic tool stop")
                    tool.nativeFinished=true
                }
            }
            "message_delta" -> {
                captureAnthropicUsage(json.optJSONObject("usage"))
                val rawReason=json.optJSONObject("delta")?.opt("stop_reason")
                protocol(rawReason==null||rawReason==JSONObject.NULL||rawReason is String,"Invalid Anthropic stop reason")
                val reason=rawReason as? String
                // Usage-only deltas do not establish a completed response.
                if(!reason.isNullOrBlank()){
                    val incomplete=setOf("max_tokens","model_context_window_exceeded","pause_turn")
                    protocol(reason in (incomplete+setOf("end_turn","stop_sequence","tool_use","refusal")),"Unknown Anthropic stop reason")
                    protocol(finalPayload==null||finalPayload?.optString("stop_reason")==reason,"Contradictory Anthropic stop reasons")
                    finalPayload=JSONObject().put("status",if(reason in incomplete)"incomplete" else "completed")
                        .put("stop_reason",reason)
                }
            }
            "message_stop" -> {
                terminalFrameReceived=true
                nativeTerminal="message_stop"
            }
            "error" -> throw streamError(json, "Anthropic streaming failed")
        }
    }

    private fun acceptChatCompletion(json:JSONObject,onEvent:(AiStreamEvent)->Unit){
        captureChatCompletionUsage(json.optJSONObject("usage"))
        val choices=json.optJSONArray("choices")?:return
        if(choices.length()==0)return // usage-only provider chunk
        protocol(choices.length()==1,"The provider returned unexpected multiple choices")
        val choice=choices.optJSONObject(0)?:throw AiProviderProtocolException("Invalid chat choice")
        protocol(choice.optInt("index",0)==0,"Unexpected chat choice index")
        val previous=chatFinishReason
        val finish=choice.opt("finish_reason")
        if(finish!=null&&finish!=JSONObject.NULL){
            val reason=finish as? String?:throw AiProviderProtocolException("Invalid chat finish reason")
            val status=when(reason){
                "stop","tool_calls"->"completed"
                "length","model_length","content_filter","function_call"->"incomplete"
                "error","insufficient_system_resource","aborted"->"failed"
                else->throw AiProviderProtocolException("Unknown chat finish reason")
            }
            protocol(previous==null||previous==reason,"Contradictory chat finish reasons")
            chatFinishReason=reason
            finalPayload=JSONObject().put("status",status).put("finish_reason",reason)
        }
        val delta=choice.optJSONObject("delta")?:return
        val content=delta.opt("content")
        val reasonText=delta.opt("reasoning_content")
        // These official APIs deliberately expose a distinct readable reasoning
        // output field. Do not interpret arbitrary compatible-route fields or
        // inline <think> tags, and never expose the exact continuation object.
        val exposedReasoning=when(provider){
            AiProvider.DEEPSEEK,AiProvider.QWEN->reasonText as? String
            AiProvider.GROQ->delta.opt("reasoning") as? String
            else->null
        }
        val calls=delta.optJSONArray("tool_calls")
        protocol(!delta.has("tool_calls")||delta.isNull("tool_calls")||calls!=null,"Invalid chat tool call list")
        if(previous!=null){
            // OpenRouter may repeat the same finish_reason on a final usage-only
            // chunk. No provider may append text/tool data after the finish.
            protocol(!(content is String&&content.isNotEmpty())&&!(content is org.json.JSONArray&&content.length()>0)&&
                !(reasonText is String&&reasonText.isNotEmpty())&&exposedReasoning.isNullOrEmpty()&&(calls==null||calls.length()==0)&&
                (!delta.has("function_call")||delta.isNull("function_call")),
                "Provider sent new output after its chat finish reason")
            return
        }
        protocol(!delta.has("function_call")||delta.isNull("function_call"),"Legacy function_call streaming is not supported")
        if(provider==AiProvider.DEEPSEEK&&retainToolContinuation&&reasonText is String){
            if(deepSeekContinuation.length+reasonText.length>512*1024)throw AiProviderProtocolException("DeepSeek tool continuation exceeds the bounded protocol limit")
            observedDeepSeekContinuation=true;deepSeekContinuation.append(reasonText)
        }
        if(!exposedReasoning.isNullOrEmpty()){
            publicReasoning.delta("chat",PublicReasoningSource.ProviderOutput,exposedReasoning,onEvent)
        }
        if(chatFinishReason!=null){
            publicReasoning.complete("chat",PublicReasoningSource.ProviderOutput,onEvent=onEvent)
        }
        when(content){
            is String->appendText(content,onEvent)
            is org.json.JSONArray->for(i in 0 until content.length()){
                val part=content.optJSONObject(i)?:continue
                if(part.optString("type")=="text")appendText(part.optString("text"),onEvent)
            }
        }
        if(calls==null)return
        protocol(calls.length()<=64,"Too many simultaneous tool fragments")
        for(i in 0 until calls.length()){
            val call=calls.optJSONObject(i)?:throw AiProviderProtocolException("Malformed chat tool fragment")
            protocol(!call.has("type")||call.isNull("type")||call.optString("type")=="function","Unsupported chat tool type")
            val rawIndex=call.opt("index")
            protocol(rawIndex==null||rawIndex==JSONObject.NULL||
                rawIndex is Number&&rawIndex.toDouble()==rawIndex.toInt().toDouble(),"Invalid chat tool index")
            val index=call.optInt("index",i).toString()
            val builder=toolFor(index)
            val fragmented=provider in setOf(AiProvider.QWEN,AiProvider.DEEPSEEK)
            val rawId=call.opt("id")
            protocol(rawId==null||rawId==JSONObject.NULL||rawId is String,"Invalid chat tool identifier")
            val id=rawId as? String
            if(!id.isNullOrEmpty()){
                if(!fragmented)protocol(builder.id.isBlank()||builder.id==id,"Contradictory chat tool identifier")
                builder.id=if(fragmented)builder.id+id else id
            }
            val function=call.optJSONObject("function")
            protocol(!call.has("function")||call.isNull("function")||function!=null,"Invalid chat function fragment")
            if(function==null)continue
            val rawName=function.opt("name")
            protocol(rawName==null||rawName==JSONObject.NULL||rawName is String,"Invalid chat function name")
            val name=rawName as? String
            if(!name.isNullOrEmpty()){
                if(!fragmented)protocol(builder.name.isBlank()||builder.name==name,"Contradictory chat tool name")
                val priorName=builder.name
                builder.name=if(fragmented)builder.name+name else name
                if(!fragmented&&priorName.isBlank())onEvent(AiStreamEvent.Status("Model requested a tool"))
            }
            if(builder.id.length>256||builder.name.length>128)throw AiProviderProtocolException("Invalid tool call identifier")
            if(function.has("arguments")&&!function.isNull("arguments")){
                val arguments=function.opt("arguments") as? String?:throw AiProviderProtocolException("Tool arguments fragment must be a JSON string")
                appendToolArguments(builder,arguments)
            }
        }
    }

    private fun captureOpenAiUsage(usage: JSONObject?) {
        if (usage == null) return
        inputTokens=usage.updatedCounter("input_tokens",inputTokens)
        outputTokens=usage.updatedCounter("output_tokens",outputTokens)
        captureReportedTotal(usage,"total_tokens")
        usage.optJSONObject("input_tokens_details")?.let{cachedInputTokens=it.updatedCounter("cached_tokens",cachedInputTokens)}
    }

    private fun captureGeminiUsage(usage: JSONObject?) {
        if (usage == null) return
        inputTokens=usage.updatedCounter("total_input_tokens",inputTokens)
        outputTokens=usage.updatedCounter("total_output_tokens",outputTokens)
        captureReportedTotal(usage,"total_tokens")
        cachedInputTokens=usage.updatedCounter("total_cached_tokens",cachedInputTokens)
    }

    private fun captureAnthropicUsage(usage:JSONObject?) {
        if (usage == null) return
        inputTokens=usage.updatedCounter("input_tokens",inputTokens)
        outputTokens=usage.updatedCounter("output_tokens",outputTokens)
        totalTokens=checkedCounterSum(inputTokens,outputTokens)
        val readPresent=usage.has("cache_read_input_tokens")&&!usage.isNull("cache_read_input_tokens")
        val creationPresent=usage.has("cache_creation_input_tokens")&&!usage.isNull("cache_creation_input_tokens")
        if(readPresent||creationPresent){
            val cacheRead=if(readPresent)usage.optTokenCount("cache_read_input_tokens")else 0L
            val cacheCreated=if(creationPresent)usage.optTokenCount("cache_creation_input_tokens")else 0L
            cachedInputTokens=checkedCounterSum(cacheRead,cacheCreated)
        }
    }

    private fun captureChatCompletionUsage(usage: JSONObject?) {
        if (usage == null) return
        inputTokens=usage.updatedCounter("prompt_tokens",inputTokens)
        outputTokens=usage.updatedCounter("completion_tokens",outputTokens)
        captureReportedTotal(usage,"total_tokens")
        usage.optJSONObject("prompt_tokens_details")?.let{cachedInputTokens=it.updatedCounter("cached_tokens",cachedInputTokens)}
    }

    private fun JSONObject.updatedCounter(key:String,previous:Long?):Long?=
        if(has(key)&&!isNull(key))optTokenCount(key)else previous
    private fun captureReportedTotal(usage:JSONObject,key:String){
        if(usage.has(key)&&!usage.isNull(key)){
            totalTokens=usage.optTokenCount(key)
            invalidReportedTotal=totalTokens==null
        }
    }
    private fun JSONObject.optTokenCount(key: String): Long? {
        val raw = opt(key)
        return when (raw) {
            is Number -> raw.toString().toLongOrNull()?.takeIf { it in 0L..MAX_TOKEN_COUNTER }
            is String -> raw.toLongOrNull()?.takeIf { it in 0L..1_000_000_000_000L }
            else -> null
        }
    }

    private fun captureErrorUsage(json:JSONObject){
        when(provider){
            AiProvider.OPENAI->captureOpenAiUsage(json.optJSONObject("usage")?:json.optJSONObject("response")?.optJSONObject("usage"))
            AiProvider.GOOGLE_GEMINI->captureGeminiUsage(json.optJSONObject("usage")?:json.optJSONObject("interaction")?.optJSONObject("usage"))
            AiProvider.ANTHROPIC->captureAnthropicUsage(json.optJSONObject("usage")?:json.optJSONObject("message")?.optJSONObject("usage"))
            else->captureChatCompletionUsage(json.optJSONObject("usage"))
        }
    }
    private fun streamError(json:JSONObject,fallbackMessage:String):AiProviderRequestException{
        terminalFrameReceived=true
        val safe=classifyProviderFailure(provider,json,internalMessage=fallbackMessage)
        return AiProviderRequestException(safe.message,safe.statusCode,safe.retryable,initialHttpFailure=false,restrictedFailure=safe.restricted)
    }

    private fun appendText(value: String, onEvent: (AiStreamEvent) -> Unit) {
        if (value.isEmpty()) return
        if (text.length + value.length > MAX_STREAM_TEXT_CHARS) {
            throw AiProviderProtocolException("The AI stream exceeded the output size limit")
        }
        text.append(value)
        onEvent(AiStreamEvent.TextDelta(value))
    }

    private fun appendToolArguments(builder: ToolBuilder, value: String) {
        protocol(!builder.nativeFinished&&!builder.argumentsFinalized,"Tool arguments arrived after native tool completion")
        if (builder.arguments.length + value.length > MAX_TOOL_ARGUMENT_CHARS) {
            throw AiProviderProtocolException("The AI tool arguments exceeded the size limit")
        }
        builder.arguments.append(value)
    }

    private companion object {
        const val MAX_STREAM_TEXT_CHARS = 2 * 1024 * 1024
        const val MAX_TOOL_ARGUMENT_CHARS = 128 * 1024
    }
}

/**
 * Reads standard SSE frames without waiting for HTTP EOF after a verified protocol
 * terminal marker. Chat-completion finish_reason is deliberately not terminal:
 * providers may send a usage-only chunk before [DONE]. A final unterminated frame
 * remains accepted for compatible providers that close instead of sending [DONE].
 */
object AiSseReader {
    fun read(
        reader: BufferedReader,
        accumulator: AiStreamAccumulator,
        onEvent: (AiStreamEvent) -> Unit = {},
    ) {
        if(accumulator.terminalFrameReceived)return
        val lines=BoundedSseLines(reader)
        val frame=StringBuilder()
        var hasData=false
        var firstLine=true
        var totalCharacters=0L
        while(true){
            val raw=lines.next()?:break
            totalCharacters+=raw.length.toLong()+1L // Empty lines also consume the bounded stream budget.
            if(totalCharacters>MAX_SSE_STREAM_CHARS)throw AiProviderProtocolException("The AI event stream exceeded the size limit")
            val line=if(firstLine)raw.removePrefix("\uFEFF")else raw
            firstLine=false
            if(line.isEmpty()){
                if(hasData)accumulator.accept(frame.toString(),onEvent)
                if(accumulator.terminalFrameReceived)return
                frame.setLength(0)
                hasData=false
                continue
            }
            if(line.startsWith(':'))continue
            val data=when{
                line=="data"->""
                line.startsWith("data:")->line.substring(5).removePrefix(" ")
                else->continue
            }
            val extra=data.length+if(hasData)1 else 0
            if(frame.length+extra>MAX_SSE_FRAME_CHARS)throw AiProviderProtocolException("An AI event exceeded the size limit")
            if(hasData)frame.append('\n')
            frame.append(data)
            hasData=true
        }
        if(hasData)accumulator.accept(frame.toString(),onEvent)
    }

    /** Standard SSE permits LF, CRLF and CR. Avoid a blocking peek after CR,
     * and cap each line before allocating it in memory. */
    private class BoundedSseLines(private val reader:BufferedReader){
        private var skipLf=false
        fun next():String?{
            val line=StringBuilder()
            while(true){
                val value=reader.read()
                if(value<0)return if(line.isEmpty())null else line.toString()
                if(skipLf){
                    skipLf=false
                    if(value=='\n'.code)continue
                }
                if(value=='\r'.code){
                    skipLf=true
                    return line.toString()
                }
                if(value=='\n'.code)return line.toString()
                if(line.length>=MAX_SSE_LINE_CHARS)throw AiProviderProtocolException("An SSE line exceeded the size limit")
                line.append(value.toChar())
            }
        }
    }

    private const val MAX_SSE_LINE_CHARS=2*1024*1024
    private const val MAX_SSE_FRAME_CHARS=2*1024*1024
    private const val MAX_SSE_STREAM_CHARS=8L*1024L*1024L
}
