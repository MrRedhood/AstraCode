package com.astracode.app

/** Bounded transient preview of a real text write or editor-buffer edit. Never saved to chat history. */
internal fun chatMutationPreview(path:String,before:String?,after:String,buffer:Boolean=false):String? {
    if (path.length>240 || cleaned(path)!=path || before!=null && before.length>131_072 || after.length>131_072) return null
    if (before==after) return null
    val old=before?.let { cleaned(it).lines() }.orEmpty()
    val updated=cleaned(after).lines()
    val first=(0 until minOf(old.size,updated.size)).firstOrNull { old[it]!=updated[it] } ?: minOf(old.size,updated.size)
    var suffix=0
    while (suffix+first<minOf(old.size,updated.size) && old[old.lastIndex-suffix]==updated[updated.lastIndex-suffix]) suffix++
    val removed=old.subList(first,old.size-suffix)
    val added=updated.subList(first,updated.size-suffix)
    val header=(if(buffer) "Editor buffer change (not a saved-file claim)" else "Recorded file write") + "\n$path · line " + (first+1)
    val rows=(removed.take(40).map{"− "+it}+added.take(40).map{"+ "+it})
    val raw=header+"\n"+rows.joinToString("\n")
    return cleaned(raw).take(5500) + if (removed.size>40 || added.size>40 || raw.length>5500) "\n… additional diff omitted" else ""
}

internal fun emitMutationPreview(path:String,before:String?,after:String,buffer:Boolean,receive:(String)->Unit) {
    // A presentation failure must never turn an already completed write into a reported failure.
    try { chatMutationPreview(path,before,after,buffer)?.let(receive) } catch (_:Exception) {}
}
