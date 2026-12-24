package com.astracode.app

import java.util.Locale

/** A selected individual grammar document, not executable code or an installed rule. */
internal data class TextMateDocumentMember(
    val scope:String,
    val raw:String,
    val declaredExtensions:List<String>?
)

internal data class TextMateDocumentDraft(val json:String,val descriptions:List<String>)

internal const val MAX_TEXTMATE_DOCUMENTS=6
private val documentScope=Regex("[A-Za-z0-9_.-]{1,96}")
private val documentSuffix=Regex("[A-Za-z0-9_+-]{1,24}(?:[.][A-Za-z0-9_+-]{1,24}){0,2}")

private fun checkedDocumentSuffixes(names:List<String>):List<String>{
    val suffixes=names.map{it.lowercase(Locale.ROOT)}
    require(suffixes.size<=12&&suffixes.all{documentSuffix.matches(it)}&&suffixes.distinct().size==suffixes.size) {
        "Use up to 12 distinct valid file extensions per grammar"
    }
    return suffixes
}

internal fun parseTextMateDocument(raw:String):TextMateDocumentMember{
    require(raw.toByteArray(Charsets.UTF_8).size<=LocalTextMateGrammars.GRAMMAR_LIMIT){"Individual grammar exceeds 32 KiB"}
    val fields=ContractJson(raw,LocalTextMateGrammars.GRAMMAR_LIMIT).parse() as? Map<*,*>
        ?:error("Multi-document import accepts individual grammar objects, not arrays")
    val scope=fields["scopeName"] as? String?:error("Each grammar needs a scopeName")
    require(documentScope.matches(scope)){"Invalid grammar scope name"}
    val declared=if(fields.containsKey("fileTypes")){
        val types=fields["fileTypes"] as? List<*>?:error("Invalid fileTypes")
        checkedDocumentSuffixes(types.map{it as? String?:error("Invalid file extension")})
    }else null
    return TextMateDocumentMember(scope,raw,declared)
}

internal fun checkedTextMateDocuments(members:List<TextMateDocumentMember>):List<TextMateDocumentMember>{
    require(members.size in 1..MAX_TEXTMATE_DOCUMENTS){"Select one to six individual JSON grammar files"}
    require(members.map{it.scope}.distinct().size==members.size){"Duplicate grammar scopes in selection"}
    require(members.sumOf{it.raw.toByteArray(Charsets.UTF_8).size}+members.size+1<=LocalTextMateGrammars.BUNDLE_LIMIT){"Grammar selection exceeds aggregate size limit"}
    return members.toList()
}

internal fun textMateDocumentSuffixes(input:String):List<String>{
    val values=input.split(',').map{it.trim().removePrefix(".")}.filter{it.isNotEmpty()}
    require(values.isNotEmpty()){"Enter extensions or explicitly choose embedded-only"}
    return checkedDocumentSuffixes(values)
}

/**
 * Assemble a reviewed draft; a missing fileTypes is never silently chosen.
 * Explicit empty lists represent embedded-only dependencies. Installation and
 * cross-scope regex/dependency validation remain the existing separate action.
 */
internal fun assembleTextMateDocuments(
    members:List<TextMateDocumentMember>,associations:Map<String,List<String>>
):TextMateDocumentDraft{
    val valid=checkedTextMateDocuments(members.map{parseTextMateDocument(it.raw)})
    require(associations.keys.all{key->valid.any{it.scope==key&&it.declaredExtensions==null}}){"Unexpected grammar association"}
    val descriptions=mutableListOf<String>()
    val used=mutableSetOf<String>()
    val documents=valid.map{member->
        val suffixes=member.declaredExtensions?:checkedDocumentSuffixes(
            associations[member.scope]?:error("Choose file extensions or embedded-only for "+member.scope)
        )
        require(suffixes.all{used.add(it)}){"File extension conflict in selected grammars"}
        descriptions+=member.scope+" · "+suffixes.joinToString().ifBlank{"Embedded grammar only"}
        val raw=if(member.declaredExtensions!=null)member.raw else
            member.raw.trimEnd().dropLast(1)+",\"fileTypes\":["+suffixes.joinToString(","){"\"$it\""}+"]}"
        require(raw.toByteArray(Charsets.UTF_8).size<=LocalTextMateGrammars.GRAMMAR_LIMIT){"Grammar exceeds 32 KiB after file association"}
        raw
    }
    val json=documents.joinToString(",","[","]")
    require(json.toByteArray(Charsets.UTF_8).size<=LocalTextMateGrammars.BUNDLE_LIMIT){"Assembled bundle exceeds size limit"}
    return TextMateDocumentDraft(json,descriptions)
}
