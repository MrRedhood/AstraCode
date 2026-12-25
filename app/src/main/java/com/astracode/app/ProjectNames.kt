package com.astracode.app

import java.text.Normalizer
import org.json.JSONObject

/** Display names are not file paths or build-language identifiers. Keep
 * ordinary Unicode and punctuation, but reject invisible controls/oversize
 * values before allocating a project or editing its saved bookmark. */
internal fun projectNameProblem(raw:String):String? {
    if(raw.length>160)return "Use at most 80 characters for the project name."
    val value=raw.trim()
    if(value.isEmpty()||value.all{it.isWhitespace()||Character.getType(it)==Character.FORMAT.toInt()})
        return "Enter a visible project name."
    if(value.length>80)return "Use at most 80 characters for the project name."
    var index=0
    while(index<raw.length){
        val ch=raw[index]
        val code=when{
            Character.isHighSurrogate(ch)->{
                if(index+1>=raw.length||!Character.isLowSurrogate(raw[index+1]))
                    return "Use a valid single-line project name."
                Character.toCodePoint(ch,raw[++index])
            }
            Character.isLowSurrogate(ch)->return "Use a valid single-line project name."
            else->ch.code
        }
        if(Character.isISOControl(code)||code in setOf(0x061c,0x200e,0x200f,0x2028,0x2029)||
            code in 0x202a..0x202e||code in 0x2066..0x2069||
            code in 0xfdd0..0xfdef||(code and 0xffff) in setOf(0xfffe,0xffff))
            return "Use a visible single-line project name without control characters."
        index++
    }
    return null
}

/** Build/package identifier; never interpolate a raw display name into code,
 * Gradle, CMake, JSON identifiers, or shell commands. */
internal fun projectMachineSlug(displayName:String):String {
    require(projectNameProblem(displayName)==null)
    val normalized=Normalizer.normalize(displayName.trim(),Normalizer.Form.NFKD)
    val slug=buildString{
        var separator=false
        for(ch in normalized){
            if(ch in 'a'..'z'||ch in 'A'..'Z'||ch in '0'..'9'){
                if(separator&&isNotEmpty())append('-')
                append(ch.lowercaseChar());separator=false
            }else if(Character.getType(ch)!=Character.NON_SPACING_MARK.toInt())separator=true
            if(length>=60)break
        }
    }.take(60).trim('-')
    return slug.ifEmpty{"astra-project"}
}

internal fun escapeProjectMarkup(value:String):String =
    value.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
        .replace("\"","&quot;").replace("'","&#39;")

internal const val PROJECT_LABEL_RESOURCE_PATH="app/src/main/res/values/astracode_name.xml"
internal const val PROJECT_LABEL_RESOURCE_NAME="astracode_project_label"

/** Android string parsing happens after XML. Quote to preserve whitespace,
 * escape Android metacharacters separately, and disable %-format parsing. */
internal fun androidProjectLabelXml(displayName:String):String {
    require(projectNameProblem(displayName)==null)
    val quoted=buildString{
        append('"')
        displayName.trim().forEach{ch->
            if(ch in setOf('\\','"','\'','@','?'))append('\\')
            append(ch)
        }
        append('"')
    }
    return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n" +
        "    <string name=\"$PROJECT_LABEL_RESOURCE_NAME\" translatable=\"false\" formatted=\"false\">" +
        escapeProjectMarkup(quoted)+"</string>\n</resources>\n"
}

internal fun namedNodeStarterMetadata(original:String,displayName:String,lock:Boolean):String {
    val slug=projectMachineSlug(displayName)
    return JSONObject(original).apply{
        put("name",slug)
        if(lock)getJSONObject("packages").getJSONObject("").put("name",slug)
    }.toString(2)+"\n"
}
