package com.astracode.app

import com.astracode.connectors.AiSecretRedactor
import java.util.Locale

/** A model question is presentation data, never authorization or a tool call. */
internal data class ChatUserQuestion(val question: String, val options: List<String>) {
    fun referenceText(): String = buildString {
        append(question)
        if (options.isNotEmpty()) {
            append("\nChoices:")
            options.forEach { append("\n- ").append(it) }
        }
    }
}

internal object ChatQuestionProtocol {
    private const val marker = "ASTRA_QUESTION"
    private const val maxFrame = 8_000
    private const val maxQuestion = 1_600
    private const val maxOption = 300

    private fun frameStart(text: String): Boolean {
        val beginning=text.trimStart()
        return beginning.startsWith(marker) &&
            (beginning.length==marker.length || beginning[marker.length].isWhitespace() || beginning[marker.length]=='{')
    }
    private fun validText(value: String, maximum: Int, multiline: Boolean): Boolean =
        value.length in 1..maximum && value == value.trim() &&
            value.none { (it.isISOControl() && !(multiline && it in "\n\t")) ||
                it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' } &&
            !AiSecretRedactor.redact(value).wasRedacted

    private fun structured(text: String): ChatUserQuestion? = runCatching {
        require(text.length<=maxFrame && frameStart(text))
        val json=text.trim().removePrefix(marker).trim()
        require(json.startsWith('{') && json.endsWith('}'))
        val parsed=ContractJson(json,maxFrame).parse() as Map<*,*>
        require(parsed.keys==setOf("question","options"))
        val question=parsed["question"] as String
        require(validText(question,maxQuestion,true))
        val raw=parsed["options"] as List<*>
        require(raw.isEmpty() || raw.size in 2..5)
        val options=raw.map { it as String }
        require(options.all { validText(it,maxOption,false) } &&
            options.map { it.lowercase(Locale.ROOT) }.distinct().size==options.size)
        ChatUserQuestion(question,options)
    }.getOrNull()

    // A plain, standalone, unmistakable question from a nonconforming model is
    // also useful. Never invent choices or extract speculative questions from
    // code, quoted content, or longer reasoning/answer paragraphs.
    private val plainPrefix=Regex("(?i)^(who|what|when|where|why|which|how|can|could|would|should|do|does|did|is|are|have|has|will|may)\\b")
    private fun plain(text:String):ChatUserQuestion? {
        val value=text.trim()
        return if(value.length<=400 && validText(value,400,false) &&
            value.endsWith('?') && value.count{it=='?'}==1 &&
            value.none{it in "`{}<>[]\""} && plainPrefix.containsMatchIn(value))
            ChatUserQuestion(value,emptyList()) else null
    }

    fun parse(text:String):ChatUserQuestion? = if(frameStart(text))structured(text)else plain(text)

    /** Discard partial protocol JSON from the live renderer. Only a complete,
     * standalone valid question becomes an interactive question card. */
    fun projection(text:String,streaming:Boolean):String? {
        val beginning=text.trimStart()
        if(streaming && beginning.isNotEmpty() && marker.startsWith(beginning))return ""
        if(!frameStart(text))return null
        if(streaming)return ""
        return structured(text)?.referenceText()
            ?: "The model returned an incomplete or invalid question. Ask it to restate the question."
    }
}

/** Inserting an answer preserves any user draft and never sends automatically.
 * Repeated selection of the identical suffix is idempotent. */
internal fun appendChatQuestionAnswer(existing:String,answer:String):String? {
    if(answer.isBlank() || answer.length>3_000)return null
    if(existing==answer || existing.endsWith("\n\n"+answer))return existing
    return appendChatRecipe(existing,answer)
}
