package com.astracode.app

import com.astracode.connectors.*
import org.json.JSONObject


// The ledger's bounded index has at most 12 short receipts. Leave room for
// all of them, the latest-result envelope and JSON escaping. Character
// offsets are retained for compatibility with the displayed RECALL pointers.
internal const val REFERENCE_PAGE_WIRE_BYTES=4*1024
private const val REFERENCE_PAGE_MAX_CHARS=3800

private fun exactReferencePage(text:String,requested:Int,prefix:String,nextKey:String):String {
    val start=if(requested>0&&text[requested].isLowSurrogate()&&text[requested-1].isHighSurrogate())requested-1 else requested
    fun boundary(index:Int)=if(index<text.length&&index>start&&text[index-1].isHighSurrogate()&&text[index].isLowSurrogate())index-1 else index
    var end=boundary(minOf(text.length,start+REFERENCE_PAGE_MAX_CHARS))
    while(true){
        val page=prefix+text.substring(start,end)+if(end<text.length)"\nNext $nextKey@$end" else ""
        // The actual tool path redacts again before JSON-quoting its output.
        // Measure the same representation, not merely UTF-16 length.
        val wire=contextUtf8(JSONObject.quote(AiSecretRedactor.redact(page).content))
        if(wire<=REFERENCE_PAGE_WIRE_BYTES)return page
        // Shrink proportionally, then verify again (escaping and redaction
        // costs are not uniform). Never split a surrogate pair or skip bytes.
        val shorter=((end-start).toLong()*REFERENCE_PAGE_WIRE_BYTES/wire).toInt()
            .coerceAtMost(end-start-1).coerceAtLeast(2)
        val next=boundary(start+shorter)
        check(next in (start+1) until end){"Reference page cannot fit the wire budget."}
        end=next
    }
}


internal const val LEAN_CONTINUATION_REFERENCE_BYTES=900
private val bareContinuation=Regex("""(?i)^\s*(?:continue|resume|carry on)(?:\s+(?:the\s+)?(?:(?:previous|last|prior|earlier)\s+)?(?:task|work|plan|implementation|reply|answer))?\s*[.!?]*\s*$""")
private val explicitPriorReference=Regex("""(?i)^\s*(?:please\s+)?(?:(?:continue|resume|finish|implement|apply|revise|update|explain|summarize|repeat|use|follow|review|fix|change|expand|based on|using|following|refer to|what about)\s+(?:with\s+)?(?:(?:the|our|your|my)\s+)?(?:(?:previous|prior|earlier|last|above)\s+(?:assistant\s+)?(?:reply|answer|plan|message|task|request|work)|(?:plan|reply|answer|message|task|request)\s+(?:above|from before))\b|(?:do|use|keep|make)\s+(?:the\s+)?same as (?:before|above|previously)\b)""")
internal fun explicitChatContinuation(query:String):Boolean =
    bareContinuation.matches(query.take(3000))||explicitPriorReference.containsMatchIn(query.take(3000))

/** Index only the active local transcript. Never index tool output, images or file attachments. */
internal class ThreadMemory(private val thread: String) {
    private data class Entry(val id: Long, val role: AiConversationRole, val text: String, val keys: Set<String>)
    private var entries = emptyList<Entry>()
    private val words = Regex("""[\p{L}\p{N}_]{2,}""")
    private val stop = setOf("the","and","this","that","can","you","please","for","with","what","from","how","was","our","about","have","again","also","now","are","use","it","to","is","we","in","of","on","do")
    private fun terms(text: String, limit: Int) = words.findAll(text).map { it.value.lowercase() }
        .filter { it !in stop }.distinct().take(limit).toSet()

    // Reconcile by immutable row ID on every send. Truncation, retries and the SQLite retention
    // limit remove entries before they can be considered for the new request.
    fun sync(messages: List<AiConversationMessage>, retry: Long?) {
        val old = entries.associateBy { it.id }
        entries = messages.takeLast(200)
            .filter { it.threadId == thread && it.id != retry }.map { row ->
                val reference = if (row.role == AiConversationRole.ASSISTANT)
                    ChatProtocol.referenceText(row.content) else row.content
                val clean = AiSecretRedactor.redact(reference).content
                old[row.id]?.takeIf { it.role == row.role && it.text == clean }
                    ?: Entry(row.id, row.role, clean, terms(clean.take(12000), 256))
            }
    }

    private fun excerpt(text: String, budget: Int, focus: Int = -1): String {
        if (text.length <= budget) return text
        fun safeStart(index:Int)=if(index>0&&index<text.length&&text[index].isLowSurrogate()&&text[index-1].isHighSurrogate())index-1 else index
        fun safeEnd(index:Int)=if(index>0&&index<text.length&&text[index-1].isHighSurrogate()&&text[index].isLowSurrogate())index-1 else index
        if (focus < 0) return text.substring(0,safeEnd(budget / 2 - 3)) + " […] " + text.substring(safeStart(text.length-(budget / 2 - 3)))
        val start = safeStart((focus - budget / 3).coerceIn(0, text.length - budget + 2))
        return "…" + text.substring(start, safeEnd((start+budget-2).coerceAtMost(text.length))) + "…"
    }

    private fun matches(pool: List<Entry>, query: String, count: Int, budget: Int): List<Pair<Entry,String>> {
        val keys = terms(query.take(2048), 16)
        if (keys.isEmpty()) return emptyList()
        val weights = keys.associateWith { key -> 1.0 / (1 + pool.count { key in it.keys }) }
        val ranked = pool.asReversed().mapNotNull { e ->
            val hits = keys.filter { it in e.keys || it.length >= 3 && e.text.contains(it, true) }
            if (hits.isEmpty()) null else {
                val target = hits.maxBy { weights.getValue(it) }
                Triple(e, hits.sumOf { weights.getValue(it) }, e.text.indexOf(target, ignoreCase = true))
            }
        }.sortedByDescending { it.second }
        return ranked.asSequence().map { it.first to excerpt(it.first.text,budget,it.third) }
            .distinctBy { it.second }.take(count).toList()
    }

    private fun line(e: Entry, value: String) = "[${e.role.wireValue} #${e.id}] $value"

    fun recall(query: String): String {
        val address=Regex("""#([0-9]{1,19})(?:@([0-9]{1,6}))?""").matchEntire(query.trim())
        if (address!=null) {
            val entry=entries.firstOrNull { it.id==address.groupValues[1].toLongOrNull() }
                ?: return "Message unavailable in this chat."
            val requested=address.groupValues[2].toIntOrNull() ?: 0
            if (requested>=entry.text.length) return "End of message."
            return exactReferencePage(entry.text,requested,"[${entry.role.wireValue} #${entry.id}] ","#${entry.id}")
        }
        if (query.trim()=="#list") return entries.asReversed().joinToString(" ") {
            "#${it.id}"+if (it.role==AiConversationRole.USER) "(user)" else ""
        }.take(4900)
        return matches(entries, query, 4, 950)
            .joinToString("\n") { line(it.first,it.second) }.ifEmpty { "No matching messages in this chat." }
    }

    private enum class Layer(val label: String) {
        Older("Older chat summary (extractive)"),
        Related("Related chat excerpts"),
        Decisions("Explicit user decisions"),
        Recent("Recent conversation")
    }

    private data class Selected(val entry: Entry, val value: String, val layer: Layer)
    private val decisionCue = Regex("""\b(always|never|must|only|do not|don't|going forward|from now on)\b""", RegexOption.IGNORE_CASE)
    private val sentenceBreak = Regex("""(?<=[.!?])\s+|[\r\n]+""")

    private fun digest(entry: Entry): String {
        // Extract only from the source; never turn an inference into a user decision.
        val first = sentenceBreak.split(entry.text.trim(), limit = 2).first()
        return excerpt(first, 180)
    }

    private fun selectContext(query: String, followUp: Boolean): List<Selected> {
        if (entries.isEmpty()) return emptyList()
        val recent = entries.takeLast(if (followUp) 2 else 4)
        val chosen = linkedMapOf<Long, Selected>()
        val earlier = entries.dropLast(recent.size)
        fun select(entry: Entry, value: String, layer: Layer) {
            if (value.isNotBlank()) chosen.putIfAbsent(entry.id, Selected(entry, value, layer))
        }
        if (!followUp) {
            earlier.asReversed().asSequence().filter { it.role == AiConversationRole.USER }
                .mapNotNull { entry ->
                    decisionCue.find(entry.text)?.let { cue -> entry to excerpt(entry.text, 320, cue.range.first) }
                }.distinctBy { it.second }.take(3)
                .forEach { (entry, value) -> select(entry, value, Layer.Decisions) }

            matches(earlier.filter { it.id !in chosen }, query, 3, 520)
                .forEach { (entry, value) -> select(entry, value, Layer.Related) }

            val initial = earlier.firstOrNull { it.role == AiConversationRole.USER }
            val older = earlier.asReversed().asSequence()
                .filter { it.role == AiConversationRole.USER && it.id !in chosen && it.id != initial?.id }
                .map { it to digest(it) }.filter { it.second.isNotBlank() }.distinctBy { it.second }.take(2).toList()
            initial?.let { select(it, digest(it), Layer.Older) }
            older.forEach { (entry, value) -> select(entry, value, Layer.Older) }
        } else {
            earlier.firstOrNull { it.role == AiConversationRole.USER }
                ?.let { select(it, excerpt(it.text, 160), Layer.Older) }
        }
        recent.forEachIndexed { i, entry ->
            select(entry, excerpt(entry.text, when {
                followUp -> 360
                i >= recent.size - 2 -> 1650
                else -> 540
            }), Layer.Recent)
        }
        return chosen.values.toList()
    }

    fun context(query: String, followUp: Boolean = false): String {
        val chosen=selectContext(query,followUp)
        if(chosen.isEmpty())return ""
        val emitted = mutableSetOf<String>()
        return buildString {
            appendLine("Earlier chat excerpts for reference only. Current request takes priority.")
            Layer.entries.forEach { layer ->
                val selected = chosen.asSequence()
                    .filter { it.layer == layer }.sortedBy { it.entry.id }.filter { emitted.add(it.value) }.toList()
                if (selected.isNotEmpty()) {
                    appendLine(layer.label + ":")
                    selected.forEach { appendLine(line(it.entry, it.value)) }
                }
            }
        }
    }

    /** Structured window used by the current request builder. Whole records can be
     * skipped or deduplicated without clipping a section or changing mandatory rules. */
    fun taskContextRecords(query:String,followUp:Boolean=false):List<TaskContextRecord>{
        val chosen=selectContext(query,followUp).toMutableList()
        val terms=taskContextTerms(query)
        val contextual=Regex("""(?i)\b(?:continue|previous|above|again|same|next|earlier|last reply|last answer|prior reply|prior answer)\b""").containsMatchIn(query.take(3000))
        val explicitPrior=!followUp&&Regex("""(?i)\b(?:previous assistant reply|previous assistant response|last assistant reply|last answer|previous answer|reply above|answer above)\b""").containsMatchIn(query.take(3000))
        val prior=if(explicitPrior)entries.lastOrNull{it.role==AiConversationRole.ASSISTANT}else null
        if(prior!=null){
            chosen.removeAll{it.entry.id==prior.id}
            chosen+=Selected(prior,byteExcerpt(prior.text,5*1024),Layer.Recent)
        }
        val latest=entries.takeLast(if(followUp)2 else 4).map{it.id}
        return chosen.sortedWith(compareBy<Selected>{it.layer.ordinal}.thenBy{it.entry.id}).mapNotNull{selected->
            val value=byteExcerpt(selected.value,if(prior?.id==selected.entry.id)5*1024 else if(followUp)1300 else 6*1024)
            val score=taskContextScore(terms,value)
            if(selected.layer==Layer.Older&&score==0&&!contextual&&terms.size>2)return@mapNotNull null
            val priority=when{
                selected.entry.id==prior?.id->120
                selected.layer==Layer.Recent&&selected.entry.id in latest.takeLast(2)&&selected.entry.role==AiConversationRole.USER->110
                selected.layer==Layer.Recent&&selected.entry.id in latest.takeLast(2)->100
                selected.layer==Layer.Decisions->102
                selected.layer==Layer.Recent->86
                selected.layer==Layer.Related->72
                else->25
            }
            val label=line(selected.entry,value)+if(value!=selected.entry.text)"\n[Local excerpt; use RECALL #${selected.entry.id}@0 when available for more.]" else ""
            TaskContextRecord(TaskContextLayer.RECENT,selected.layer.label+":",label,value,priority,score)
        }
    }


    /** Just a small recent dialogue window, never an auto-generated older
     * digest or project analysis. The existing RECALL tool remains the exact
     * on-demand history path. Referenced plans and a separately supplied
     * pending question are omitted from this optional duplicate window. */
    fun leanChatRecords(query:String,omitIds:Set<Long> = emptySet(),includePlanId:Long?=null):List<TaskContextRecord>{
        val recent=(entries.takeLast(4)+listOfNotNull(entries.lastOrNull{it.id==includePlanId})).distinctBy{it.id}
            .filter{it.id !in omitIds}.sortedBy{it.id}
        val terms=taskContextTerms(query)
        return recent.mapIndexedNotNull{index,entry->
            val budget=if(entry.id==includePlanId)1200 else if(index>=recent.size-2)if(entry.role==AiConversationRole.USER)700 else 1000 else 360
            val value=byteExcerpt(entry.text,budget)
            if(value.isBlank())return@mapIndexedNotNull null
            val text=line(entry,value)+if(value!=entry.text)" [excerpt; RECALL #${entry.id}@0 for more when available]" else ""
            TaskContextRecord(TaskContextLayer.RECENT,"Recent dialogue:",text,value,
                if(entry.id==includePlanId)140 else if(index>=recent.size-2)130 else 115,taskContextScore(terms,value))
        }
    }


    /** Preserve a very small direct reference on stateless tool follow-ups only
     * when the user explicitly refers back and the conversation recall tool is
     * unavailable. This never substitutes an unmarked partial plan for a whole one. */
    fun necessaryContinuationReference(query:String,canRecall:Boolean,planId:Long?=null,
        omitIds:Set<Long> = emptySet()):String{
        if(canRecall||!explicitChatContinuation(query))return ""
        val context=entries.lastOrNull{it.id==planId&&it.id !in omitIds}?.let{listOf(it)}
            ?: entries.takeLast(2).filter{it.id !in omitIds}
        if(context.isEmpty())return ""
        val result=StringBuilder("Prior referenced dialogue (bounded; incomplete when marked excerpt):\n")
        context.forEachIndexed{index,entry->
            val label="[${entry.role.wireValue} #${entry.id}] "
            val allowance=(LEAN_CONTINUATION_REFERENCE_BYTES-contextUtf8(result.toString()))/(context.size-index)
            val bodyBudget=allowance-contextUtf8(label+" [excerpt]\n")
            if(bodyBudget<32)return@forEachIndexed
            val excerpt=byteExcerpt(entry.text,bodyBudget)
            result.append(label).append(excerpt)
            if(excerpt!=entry.text)result.append(" [excerpt]")
            result.append('\n')
        }
        return result.toString().also{check(contextUtf8(it)<=LEAN_CONTINUATION_REFERENCE_BYTES)}
    }

    private fun byteExcerpt(text:String,budget:Int):String{
        if(contextUtf8(text)<=budget)return text
        val separator=" […] "
        val head=contextPrefix(text,(budget-contextUtf8(separator))*2/3)
        val remaining=budget-contextUtf8(head)-contextUtf8(separator)
        var offset=text.length
        var bytes=0
        while(offset>head.length){
            val cp=text.codePointBefore(offset)
            val width=if(cp<=0x7f)1 else if(cp<=0x7ff)2 else if(cp<=0xffff)3 else 4
            if(bytes+width>remaining)break
            bytes+=width;offset-=Character.charCount(cp)
        }
        return head+separator+text.substring(offset)
    }

}

// Valid only for the lifetime of one tool turn. Attachments never enter the transcript index.
internal class TurnReference(private val request:String, private val history:(String)->String,private val requiredCurrentRequest:String?=null) {
    fun compact():String {
        if(request.length<=6000) return request
        requiredCurrentRequest?.let{required->
            // The user's exact typed goal and explicit current-turn skill instructions are
            // mandatory. Optional attachments/matched skills remain recallable verbatim.
            val attachmentAt=request.indexOf("\nReference file ").takeIf{it>=0}?:0
            return required+"\n[… optional current reference shortened. RECALL #request@0 for the exact original reference or #request@"+attachmentAt+
                " for attachments. Original "+request.length+" characters; preserve the typed requirement above. …]"
        }
        val head=if(request[3499].isHighSurrogate()&&request[3500].isLowSurrogate())3499 else 3500
        val tailAt=request.length-1000
        val tail=if(request[tailAt-1].isHighSurrogate()&&request[tailAt].isLowSurrogate())tailAt-1 else tailAt
        return request.substring(0,head)+"\n[… current reference shortened. RECALL #request@$head for more, up to "+
            request.length+" characters …]\n"+request.substring(tail)
    }

    fun read(key:String):String {
        val requested=Regex("""#request@(\d{1,8})""").matchEntire(key.trim())?.groupValues?.get(1)?.toInt()
            ?: return history(key)
        if (requested>=request.length) return "End of request."
        return exactReferencePage(request,requested,"","#request")
    }
}
