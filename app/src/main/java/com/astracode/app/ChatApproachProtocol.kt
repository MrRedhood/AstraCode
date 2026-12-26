package com.astracode.app

import com.astracode.connectors.ActivityKind
import com.astracode.connectors.AiSecretRedactor
import com.astracode.connectors.MessageActivity
import com.astracode.connectors.PublicReasoningSource

/** Optional public explanation attached only to the opted-in ordinary final
 * answer. It is display metadata, never a request for hidden reasoning. */
internal data class ChatPublicApproach(val answer:String,val receipt:MessageActivity)
internal object ChatApproachProtocol {
    private const val marker="ASTRA_APPROACH"
    private val fenceLine=Regex("(?m)^ {0,3}(`{3,}|~{3,})([^\\n\\r]*)$")
    private fun outsideFence(body:String):Boolean {
        var open:String?=null
        for(match in fenceLine.findAll(body)){
            val marker=match.groupValues[1]
            val info=match.groupValues[2].trim()
            val current=open
            if(current==null){
                if(marker.first()!='`'||'`' !in info)open=marker
            }else if(marker.first()==current.first()&&marker.length>=current.length&&info.isEmpty())open=null
        }
        return open==null
    }
    private fun acceptableBody(body:String):Boolean =
        body.isNotBlank()&&!ChatProtocol.hasRequest(body)&&outsideFence(body)&&
            !body.trimStart().startsWith("ASTRA_QUESTION")&&
            !body.lineSequence().any{line->val value=line.trimStart()
                value.startsWith("ASTRA_PLAN_COMPLETE")||value.startsWith("ASTRA_PLAN_RETAINED")||
                    value.startsWith(marker)}
    private fun split(text:String):Pair<String,String>? {
        val trimmed=text.trimEnd()
        val newline=trimmed.lastIndexOf('\n')
        if(newline<0)return null
        val body=trimmed.substring(0,newline).removeSuffix("\r")
        val suffix=trimmed.substring(newline+1)
        return body to suffix
    }
    fun extract(text:String):ChatPublicApproach?=runCatching {
        val (body,line)=split(text)?:return null
        require(line.startsWith("$marker ")&&line.length<=2_500&&acceptableBody(body))
        val json=line.removePrefix(marker).trim()
        require(json.startsWith('{')&&json.endsWith('}'))
        val objectValue=ContractJson(json,2_500).parse() as Map<*,*>
        require(objectValue.keys==setOf("summary"))
        val raw=objectValue["summary"] as String
        require(raw.length in 1..600&&raw.isNotBlank()&&raw.none{(it.isISOControl()&&it!='\n'&&it!='\t')||
            it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}&&
            listOf("ASTRA_TOOL","ASTRA_QUESTION","ASTRA_PLAN_COMPLETE","ASTRA_PLAN_RETAINED",marker).none{it in raw})
        val safe=AiSecretRedactor.redact(raw).content.trim()
        require(safe.isNotBlank())
        ChatPublicApproach(body,MessageActivity(ActivityKind.SUMMARY,safe,operationLabel=PublicReasoningSource.ModelExplanation.label).safe())
    }.getOrNull()
    /** Only an opted-in live preview hides the unfinished framing line. A
     * malformed, quoted or conflicting final marker remains ordinary output. */
    fun livePreview(text:String):String {
        val (body,suffix)=split(text)?:return text
        return if(suffix.isNotEmpty()&&(marker.startsWith(suffix)||suffix.startsWith("$marker "))&&acceptableBody(body))body else text
    }
}
