package com.astracode.connectors

/** Only documented provider-returned text or a separately requested public
 * explanation can use these labels. Raw/private reasoning fields, opaque
 * signatures and hidden tool continuations never use this presentation path. */
enum class PublicReasoningSource(val label:String) {
    ProviderSummary("Provider summary"),
    ProviderOutput("Provider reasoning"),
    ModelExplanation("Model explanation"),
}

private const val MAX_PUBLIC_REASONING_INPUT=4_096
private const val MAX_PUBLIC_REASONING_DISPLAY=1_800

/** One bounded presentation ledger per provider response. It never participates
 * in answer text, tool calls, usage, finalPayload or provider continuations. */
internal class PublicReasoningBuffer {
    private data class Part(val ordinal:Int,val source:PublicReasoningSource,
        val raw:StringBuilder=StringBuilder(),var clipped:Boolean=false,var done:Boolean=false,
        var lastPreview:String="")
    private val parts=linkedMapOf<String,Part>()
    private var retainedChars=0
    private var previewCount=0
    private fun get(key:String,source:PublicReasoningSource):Part? {
        parts[key]?.let{return it.takeIf{part->part.source==source}}
        if(parts.size>=16)return null
        return Part(parts.size,source).also{parts[key]=it}
    }

    private fun safe(part:Part,preview:Boolean):String {
        val value=part.raw.toString()
        // Do not display an unfinished token; a split credential prefix can
        // become recognizable only when the provider sends the rest of it.
        val end=if(!preview&&!part.clipped||value.lastOrNull()?.isWhitespace()==true)value.length
            else value.indexOfLast(Char::isWhitespace).let{if(it<0)0 else it+1}
        var candidate=value.take(end)
        // The common redactor covers complete PEM material. During streaming
        // its closing delimiter may not have arrived yet; hide that tail too.
        val begin=Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----").findAll(candidate).lastOrNull()
        if(begin!=null&&!Regex("-----END [A-Z ]*PRIVATE KEY-----").containsMatchIn(candidate.substring(begin.range.last+1)))
            candidate=candidate.take(begin.range.first)+"[REDACTED PRIVATE KEY]"
        val clean=AiSecretRedactor.redact(candidate).content
            .filterNot{it.isISOControl()&&it!='\n'&&it!='\t'||
                it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.trim()
        if(clean.isEmpty())return ""
        val clipped=part.clipped||clean.length>MAX_PUBLIC_REASONING_DISPLAY
        val max=if(clipped)MAX_PUBLIC_REASONING_DISPLAY-2 else MAX_PUBLIC_REASONING_DISPLAY
        var head=clean.take(max)
        if(head.lastOrNull()?.isHighSurrogate()==true)head=head.dropLast(1)
        return head+if(clipped)" …" else ""
    }

    private fun append(part:Part,fragment:String) {
        val take=minOf(fragment.length,(MAX_PUBLIC_REASONING_INPUT-retainedChars).coerceAtLeast(0))
        if(take<fragment.length)part.clipped=true
        if(take>0){part.raw.append(fragment,0,take);retainedChars+=take}
    }

    fun delta(key:String,source:PublicReasoningSource,fragment:String,onEvent:(AiStreamEvent)->Unit){
        if(fragment.isEmpty())return
        val part=get(key,source)?:return
        if(part.done||part.clipped)return
        append(part,fragment)
        val text=safe(part,true)
        // Full snapshots are replacement values, not multiple assistant replies
        // or appended fragments. At most ~30 updates for the bounded preview.
        if(previewCount<64&&text.isNotBlank()&&text!=part.lastPreview&&
            (part.lastPreview.isEmpty()||text.length-part.lastPreview.length>=64||
                fragment.endsWith('\n')||part.clipped)){
            part.lastPreview=text
            previewCount++
            onEvent(AiStreamEvent.PublicReasoning(text,source,false,part.ordinal))
        }
    }

    fun complete(key:String,source:PublicReasoningSource,finalText:String?=null,onEvent:(AiStreamEvent)->Unit){
        val part=get(key,source)?:return
        if(part.done)return
        if(finalText!=null){
            // A provider's finalized public summary is the snapshot for this
            // part, not extra text to append to the streamed preview.
            retainedChars-=part.raw.length
            part.raw.clear();part.clipped=false
            append(part,finalText)
        }
        part.done=true
        val text=safe(part,false)
        if(text.isNotBlank()||part.lastPreview.isNotEmpty())
            onEvent(AiStreamEvent.PublicReasoning(text,source,true,part.ordinal))
        // The final sanitized receipt has left the presentation path. Keep
        // only its identity/used budget to avoid duplicate done events.
        part.raw.clear()
    }
}
