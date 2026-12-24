package com.astracode.app

import com.astracode.connectors.AiSecretRedactor
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

internal const val CHAT_RECIPE_SLOT="chat-prompt-recipes-v1"
internal const val MAX_CHAT_RECIPES=24
internal const val MAX_RECIPE_TITLE=64
internal const val MAX_RECIPE_BODY=4_000
internal const val MAX_RECIPE_VARIABLES=8
internal const val MAX_RECIPE_VALUE=2_000
private const val MAX_RECIPE_EXPANSION=18_000
private const val MAX_CHAT_DRAFT=30_000
private const val MAX_RECIPE_LIBRARY_BYTES=196_608

internal data class ChatPromptRecipe(
    val id:String,val title:String,val body:String,val builtIn:Boolean=false,
)

private sealed interface PromptPart {
    data class Literal(val text:String):PromptPart
    data class Variable(val name:String):PromptPart
}

private val variablePattern=Regex("""\{\{([A-Za-z][A-Za-z0-9_]{0,31})\}\}""")

/** Exact, non-recursive template syntax. Escape an opener with a backslash to keep it literal. */
private fun recipeParts(body:String):List<PromptPart> {
    require(body.length<=MAX_RECIPE_BODY)
    val parts=ArrayList<PromptPart>()
    val literal=StringBuilder()
    fun flush(){if(literal.isNotEmpty()){parts+=PromptPart.Literal(literal.toString());literal.setLength(0)}}
    var i=0
    while(i<body.length){
        if(body.startsWith("\\{{",i)){
            literal.append("{{");i+=3;continue
        }
        val token=if(body.startsWith("{{",i))variablePattern.matchAt(body,i)else null
        if(token!=null){
            flush();parts+=PromptPart.Variable(token.groupValues[1]);i=token.range.last+1
        }else{literal.append(body[i]);i++}
    }
    flush()
    return parts
}

internal fun recipeVariables(body:String):List<String> =
    recipeParts(body).mapNotNull{(it as? PromptPart.Variable)?.name}.distinct().also{
        require(it.size<=MAX_RECIPE_VARIABLES){"At most eight distinct variables in one recipe."}
    }

private fun promptSafeText(value:String,allowMultiline:Boolean):Boolean {
    var index=0
    while(index<value.length){
        val ch=value[index]
        if(ch.isHighSurrogate()){
            if(index+1==value.length||!value[index+1].isLowSurrogate())return false
            index+=2;continue
        }
        if(ch.isLowSurrogate()||ch.isISOControl()&&!(allowMultiline&&(ch=='\n'||ch=='\r'||ch=='\t')))return false
        index++
    }
    return true
}

internal fun boundedRecipeInput(value:String,limit:Int):String {
    require(limit>=1)
    if(value.length<=limit)return value
    val end=if(value[limit].isLowSurrogate()&&value[limit-1].isHighSurrogate())limit-1 else limit
    return value.substring(0,end)
}

internal fun validateChatRecipe(title:String,body:String){
    val name=title.trim()
    require(name.length in 1..MAX_RECIPE_TITLE&&promptSafeText(name,false)){"Use a single-line recipe name (1–64 characters)."}
    require(body.isNotBlank()&&body.length<=MAX_RECIPE_BODY&&body.toByteArray(Charsets.UTF_8).size<=8192&&promptSafeText(body,true)){
        "Use nonblank template text up to 4,000 characters and 8 KiB."
    }
    require(!AiSecretRedactor.redact(name).wasRedacted&&!AiSecretRedactor.redact(body).wasRedacted){
        "Remove credentials and private key material before saving a recipe."
    }
    recipeVariables(body)
}

/** Variables are substituted exactly once. A value containing {{another}} remains literal data. */
internal fun expandChatRecipe(body:String,values:Map<String,String>):String{
    require(body.isNotBlank()&&body.length<=MAX_RECIPE_BODY&&body.toByteArray(Charsets.UTF_8).size<=8192&&promptSafeText(body,true))
    val names=recipeVariables(body)
    require(values.keys==names.toSet()){"Fill the current recipe's variable fields only."}
    values.forEach{(name,value)->
        require(value.isNotBlank()&&value.length<=MAX_RECIPE_VALUE&&value.toByteArray(Charsets.UTF_8).size<=4096&&promptSafeText(value,true)){
            "Fill {{$name}} with 1–2,000 characters (up to 4 KiB)."
        }
    }
    val result=buildString{
        recipeParts(body).forEach{part->
            append(when(part){is PromptPart.Literal->part.text;is PromptPart.Variable->values.getValue(part.name)})
            require(length<=MAX_RECIPE_EXPANSION){"Expanded prompt exceeds 18,000 characters."}
        }
    }
    require(result.isNotBlank()&&result.toByteArray(Charsets.UTF_8).size<=36_000){"Expanded prompt is empty or exceeds 36 KiB."}
    require(!AiSecretRedactor.redact(result).wasRedacted){"Remove credentials from the preview before inserting."}
    return result
}

/** Insert-only: never clears a draft or silently clips a recipe. */
internal fun appendChatRecipe(existing:String,expanded:String):String? {
    if(expanded.isBlank())return null
    val next=if(existing.isEmpty())expanded else existing+"\n\n"+expanded
    return next.takeIf{it.length<=MAX_CHAT_DRAFT}
}

internal val builtInChatPromptRecipes=listOf(
    ChatPromptRecipe("builtin-diagnose","Diagnose a build failure",
        "Investigate the following build or runtime failure: {{failure}}. Relevant project area: {{scope}}. Distinguish observed diagnostics from hypotheses, identify the smallest safe repair, and describe how to verify it. Do not report success without actual evidence.",true),
    ChatPromptRecipe("builtin-review","Review a code change",
        "Review {{scope}} against {{requirements}}. Prioritize concrete correctness, security, accessibility, performance and regression concerns. Cite the affected files or observed evidence and recommend minimal changes. Do not apply changes unless separately requested and permitted.",true),
    ChatPromptRecipe("builtin-tests","Design focused tests",
        "Propose focused tests for {{behavior}} in {{scope}}. Cover expected results, edge cases and failure cases. Identify prerequisites, show how to run the relevant tests, and distinguish generated tests from tests actually executed.",true),
    ChatPromptRecipe("builtin-explain","Understand unfamiliar code",
        "Explain {{scope}} at {{depth}} detail. Trace key data flow or control flow, define relevant concepts, identify important dependencies and illustrate a small example. Separate verified project facts from assumptions.",true),
    ChatPromptRecipe("builtin-refactor","Plan a safe refactor",
        "Plan a minimal refactor of {{scope}} to achieve {{goal}} while preserving {{constraints}}. Identify the smallest affected source areas, compatibility concerns and regression checks. Present the plan for review before edits.",true),
    ChatPromptRecipe("builtin-offline","Check offline readiness",
        "Review {{scope}} for on-device offline development. Identify which actual installed tools, cached dependencies and reproducible local checks are required. Distinguish verified readiness from missing or untested dependencies; do not invent build results.",true),
)

internal data class ChatRecipeSave(val recipe:ChatPromptRecipe,val library:List<ChatPromptRecipe>)

/** Encrypted project records, exact-base updates, no provider or global user settings. */
internal class ChatPromptRecipeStore(private val records:ProjectRecords) {
    private companion object { val lock=Any() }

    private fun decode(id:String,raw:String):ChatPromptRecipe{
        require(UUID.fromString(id).toString()==id){"Invalid stored recipe identifier."}
        val row=JSONObject(raw)
        require(row.keys().asSequence().toSet()==setOf("version","title","body")&&row.get("version") is Number&&row.getInt("version")==1)
        val title=row.get("title") as? String?:error("Invalid stored recipe title.")
        val body=row.get("body") as? String?:error("Invalid stored recipe body.")
        validateChatRecipe(title,body)
        require(title==title.trim())
        return ChatPromptRecipe(id,title,body)
    }

    private fun readLocked():List<ChatPromptRecipe>{
        val rows=records.read(CHAT_RECIPE_SLOT)
        require(rows.size<=MAX_CHAT_RECIPES){"Recipe library exceeds its supported limit."}
        require(rows.values.sumOf{it.toByteArray(Charsets.UTF_8).size}<=MAX_RECIPE_LIBRARY_BYTES)
        val recipes=rows.map{(id,value)->decode(id,value)}
        require(recipes.map{it.title.lowercase(Locale.ROOT)}.distinct().size==recipes.size){"Duplicate recipe names in storage."}
        return recipes.sortedBy{it.title.lowercase(Locale.ROOT)}
    }

    fun list():List<ChatPromptRecipe> = synchronized(lock){readLocked()}

    private fun writeLocked(items:List<ChatPromptRecipe>){
        require(items.size<=MAX_CHAT_RECIPES&&items.all{!it.builtIn})
        val encoded=items.associate{recipe->
            recipe.id to JSONObject().put("version",1).put("title",recipe.title).put("body",recipe.body).toString()
        }
        require(encoded.size==items.size&&encoded.values.sumOf{it.toByteArray(Charsets.UTF_8).size}<=MAX_RECIPE_LIBRARY_BYTES){
            "This project recipe library is too large; remove an unused recipe first."
        }
        records.save(CHAT_RECIPE_SLOT,encoded)
    }

    /** Editing requires the exact previously displayed custom recipe. Built-ins cannot be overwritten. */
    fun save(original:ChatPromptRecipe?,title:String,body:String):ChatRecipeSave = synchronized(lock){
        validateChatRecipe(title,body)
        val current=readLocked()
        val name=title.trim()
        if(original!=null){
            require(!original.builtIn&&current.firstOrNull{it.id==original.id}==original){"The recipe changed; reopen it before editing."}
        }else require(current.size<MAX_CHAT_RECIPES){"This project already has 24 custom recipes."}
        require(current.none{it.id!=original?.id&&it.title.equals(name,ignoreCase=true)}){"A custom recipe with this name already exists."}
        val next=ChatPromptRecipe(original?.id?:UUID.randomUUID().toString(),name,body)
        val library=(current.filterNot{it.id==next.id}+next).sortedBy{it.title.lowercase(Locale.ROOT)}
        writeLocked(library)
        ChatRecipeSave(next,library)
    }

    fun delete(original:ChatPromptRecipe):List<ChatPromptRecipe> = synchronized(lock){
        val current=readLocked()
        require(!original.builtIn&&current.firstOrNull{it.id==original.id}==original){"The recipe changed; reopen it before deleting."}
        val remaining=current.filterNot{it.id==original.id}
        writeLocked(remaining)
        remaining
    }
}
