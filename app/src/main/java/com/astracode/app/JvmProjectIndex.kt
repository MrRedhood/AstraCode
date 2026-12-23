package com.astracode.app

internal enum class JvmSymbolVisibility { PUBLIC, PACKAGE, INTERNAL }
internal data class JvmProjectSymbol(val path:String,val line:Int,val namespace:String,val name:String,val kind:String,
    val visibility:JvmSymbolVisibility,val module:String) {
    val qualified get()=if(namespace.isBlank())name else "$namespace.$name"
}
internal data class JvmImport(val qualified:String,val alias:String?,val wildcard:Boolean,val line:Int)
internal data class JvmHeader(val namespace:String,val imports:List<JvmImport>)
internal data class VisibleJvmSymbol(val name:String,val symbol:JvmProjectSymbol,val rank:Int,val reason:String)
internal data class JvmReferenceHit(val path:String,val line:Int,val column:Int,val label:String)
internal data class JvmReferenceResult(val hits:List<JvmReferenceHit>,val truncated:Boolean,val ambiguous:Boolean)

internal fun isJvmProjectSource(path:String)=path.endsWith(".kt") || path.endsWith(".java")
private fun jvmModule(path:String)=path.substringBefore("/src/","").takeIf { !it.startsWith("src/") }.orEmpty()

/** Mask comments and quoted literals without changing line/column positions. */
internal fun maskJvmSource(text:String,kotlin:Boolean):String {
    val out=StringBuilder(text.length)
    var i=0;var block=0;var lineComment=false;var quote:Char?=null;var triple=false
    fun hide(count:Int) { repeat(count) { val ch=text[i++];out.append(if(ch=='\n')'\n' else ' ') } }
    while(i<text.length) {
        val ch=text[i]
        when {
            lineComment -> { hide(1);if(ch=='\n')lineComment=false }
            block>0 -> when {
                text.startsWith("*/",i)->{hide(2);block--}
                kotlin && text.startsWith("/*",i)->{hide(2);block++}
                else->hide(1)
            }
            triple -> if(text.startsWith("\"\"\"",i)){hide(3);triple=false}else hide(1)
            quote!=null -> when {
                ch=='\\' && i+1<text.length && text[i+1]!='\n' ->hide(2)
                ch==quote -> {hide(1);quote=null}
                ch=='\n' -> {hide(1);quote=null}
                else -> hide(1)
            }
            text.startsWith("//",i)->{hide(2);lineComment=true}
            text.startsWith("/*",i)->{hide(2);block=1}
            text.startsWith("\"\"\"",i)->{hide(3);triple=true}
            ch=='"' || ch=='\'' -> {quote=ch;hide(1)}
            else->{out.append(ch);i++}
        }
    }
    return out.toString()
}
private val namespacePattern=Regex("""^\s*package\s+([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)\s*;?\s*$""")
private val importPattern=Regex("""^\s*import\s+([A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*)(\.\*)?(?:\s+as\s+([A-Za-z_]\w*))?\s*;?\s*$""")
internal fun jvmHeader(masked:String):JvmHeader {
    var namespace=""
    val imports=mutableListOf<JvmImport>()
    masked.lineSequence().take(3000).forEachIndexed { index,line ->
        if(line.length>2000)return@forEachIndexed
        namespacePattern.matchEntire(line)?.let { namespace=it.groupValues[1] }
        importPattern.matchEntire(line)?.let { hit ->
            if(imports.size<400)imports+=JvmImport(hit.groupValues[1],hit.groupValues[3].ifBlank { null },hit.groupValues[2].isNotEmpty(),index+1)
        }
    }
    return JvmHeader(namespace,imports)
}
private val declaration=Regex("""^\s*(?:@[A-Za-z_][\w.]*(?:\([^)]{0,160}\))?\s+)*((?:(?:public|private|protected|internal|final|abstract|open|data|sealed|annotation|expect|actual|inline|suspend|tailrec|const|lateinit|external|value|strictfp|static|non-sealed)\s+)*)((?:enum\s+class|annotation\s+class|class|interface|object|typealias|fun|val|var|record|enum))\s+([A-Za-z_]\w*)\b""")
private val standaloneModifiers=setOf("public","private","protected","internal","final","abstract","open","data","sealed","expect","actual","inline","suspend","const")
private fun parseJvmDeclarations(path:String,masked:String,header:JvmHeader):List<JvmProjectSymbol> {
    val kotlin=path.endsWith(".kt")
    var depth=0
    var previousModifiers=""
    val found=mutableListOf<JvmProjectSymbol>()
    masked.lineSequence().forEachIndexed { index,line ->
        if(depth==0) {
            val trimmed=line.trim()
            val hit=if(line.length<=2000)declaration.find(line) else null
            if(hit!=null && found.size<3000) {
                val mods=(previousModifiers+" "+hit.groupValues[1]).trim().split(Regex("\\s+")).toSet()
                val kind=hit.groupValues[2]
                if("private" !in mods && "protected" !in mods && (kotlin || kind in setOf("class","interface","record","enum"))) {
                    val visibility=when {
                        kotlin && "internal" in mods->JvmSymbolVisibility.INTERNAL
                        kotlin || "public" in mods->JvmSymbolVisibility.PUBLIC
                        else->JvmSymbolVisibility.PACKAGE
                    }
                    found+=JvmProjectSymbol(path,index+1,header.namespace,hit.groupValues[3],kind,visibility,jvmModule(path))
                }
                previousModifiers=""
            } else if(trimmed.length in 1..160 && trimmed.split(Regex("\\s+")).all { it in standaloneModifiers })previousModifiers=(previousModifiers+" "+trimmed).takeLast(200)
            else if(trimmed.isNotBlank() && !trimmed.startsWith("@"))previousModifiers=""
        }
        for(ch in line) {
            if(ch=='{')depth++
            if(ch=='}')depth=(depth-1).coerceAtLeast(0)
        }
    }
    return found
}

internal class JvmProjectIndex(files:Map<String,String>) {
    val headers:Map<String,JvmHeader>
    val symbols:List<JvmProjectSymbol>
    init {
        val indexed=linkedMapOf<String,JvmHeader>()
        val all=mutableListOf<JvmProjectSymbol>()
        for((path,text) in files.toSortedMap()) {
            if(!isJvmProjectSource(path) || text.length>512*1024 || all.size>=30000)continue
            val masked=maskJvmSource(text,path.endsWith(".kt"))
            val header=jvmHeader(masked)
            indexed[path]=header
            all+=parseJvmDeclarations(path,masked,header).take(30000-all.size)
        }
        headers=indexed
        symbols=all
    }
    private val byQualified=symbols.groupBy{it.qualified}
    private val byPackage=symbols.groupBy{it.namespace}
    private val byName=symbols.groupBy{it.name}
    fun declaration(path:String,line:Int,name:String)=symbols.singleOrNull{it.path==path && it.line==line && it.name==name}
    fun matches(query:String)=symbols.filter { query.isBlank() || it.qualified.contains(query,true) || it.path.contains(query,true) }
    private fun accessible(symbol:JvmProjectSymbol,path:String,header:JvmHeader)=when(symbol.visibility) {
        JvmSymbolVisibility.PUBLIC->true
        JvmSymbolVisibility.PACKAGE->symbol.namespace==header.namespace
        JvmSymbolVisibility.INTERNAL->symbol.module==jvmModule(path)
    }
    private fun visible(path:String,header:JvmHeader,prefix:String):List<VisibleJvmSymbol> {
        val exact=header.imports.filterNot{it.wildcard}
        // An explicit import of another same-name declaration blocks package/wildcard auto-suggestion.
        val explicitNames=exact.groupBy{it.alias ?: it.qualified.substringAfterLast('.')}
        val list=mutableListOf<VisibleJvmSymbol>()
        for((name,imports) in explicitNames) {
            if(!name.startsWith(prefix,true))continue
            if(imports.map{it.qualified}.distinct().size!=1)continue
            val symbol=byQualified[imports.first().qualified]?.singleOrNull() ?:continue
            if(accessible(symbol,path,header))list+=VisibleJvmSymbol(name,symbol,0,"Explicit import")
        }
        for(wild in header.imports.filter{it.wildcard}.distinctBy{it.qualified}) {
            byPackage[wild.qualified].orEmpty().forEach { symbol ->
                if(symbol.name.startsWith(prefix,true) && symbol.name !in explicitNames && byQualified[symbol.qualified]?.size==1 && accessible(symbol,path,header))
                    list+=VisibleJvmSymbol(symbol.name,symbol,1,"Wildcard-visible")
            }
        }
        byPackage[header.namespace].orEmpty().forEach { symbol ->
            if(symbol.name.startsWith(prefix,true) && symbol.name !in explicitNames && byQualified[symbol.qualified]?.size==1 && accessible(symbol,path,header))
                list+=VisibleJvmSymbol(symbol.name,symbol,2,"Package-visible")
        }
        return list.groupBy{it.name}.values.mapNotNull { candidates ->
            // Prefer a definite explicit import, otherwise do not guess among same-name candidates.
            val firstRank=candidates.minOf{it.rank}
            val ranked=candidates.filter{it.rank==firstRank}.distinctBy{it.symbol.qualified}
            if(firstRank!=0 && candidates.map{it.symbol.qualified}.distinct().size>1)null else ranked.singleOrNull()
        }
    }
    fun completions(path:String,text:String,prefix:String):List<String> {
        if(!isJvmProjectSource(path) || prefix.isBlank())return emptyList()
        val header=jvmHeader(maskJvmSource(text.take(65536),path.endsWith(".kt")))
        return visible(path,header,prefix).asSequence().filter{it.symbol.path!=path && it.name.startsWith(prefix,true) && it.name!=prefix}
            .sortedWith(compareBy<VisibleJvmSymbol>{it.rank}.thenBy{it.name.length}.thenBy{it.name})
            .map{it.name}.distinct().take(12).toList()
    }
    private fun visibleForSymbol(path:String,header:JvmHeader,symbol:JvmProjectSymbol):List<VisibleJvmSymbol> {
        val exact=header.imports.filterNot { it.wildcard }.groupBy { it.alias ?: it.qualified.substringAfterLast('.') }
        val result=exact.mapNotNull { (name,imports) ->
            if(imports.map{it.qualified}.distinct()==listOf(symbol.qualified))VisibleJvmSymbol(name,symbol,0,"Explicit import") else null
        }.toMutableList()
        val namespaces=header.imports.filter{it.wildcard}.map{it.qualified}.toSet()+header.namespace
        if(symbol.name !in exact && symbol.namespace in namespaces) {
            val competitors=byName[symbol.name].orEmpty().filter { it.namespace in namespaces &&
                byQualified[it.qualified]?.size==1 && accessible(it,path,header) }
            if(competitors.distinctBy{it.qualified}.singleOrNull()==symbol)
                result+=VisibleJvmSymbol(symbol.name,symbol,if(symbol.namespace==header.namespace)2 else 1,
                    if(symbol.namespace==header.namespace)"Package-visible" else "Wildcard-visible")
        }
        return result
    }

    fun references(symbol:JvmProjectSymbol,files:Map<String,String>,limit:Int=100):JvmReferenceResult {
        require(symbol in symbols && limit in 1..250)
        val unique=byQualified[symbol.qualified]?.size==1
        val hits=linkedSetOf(JvmReferenceHit(symbol.path,symbol.line,1,"Indexed declaration"))
        if(!unique)return JvmReferenceResult(hits.toList(),false,true)
        var truncated=false
        for((path,header) in headers) {
            val body=files[path] ?:continue
            if(!accessible(symbol,path,header))continue
            val imports=header.imports.filter { !it.wildcard && it.qualified==symbol.qualified }
            val importLines=imports.map { it.line }.toSet()
            imports.forEach { hits+=JvmReferenceHit(path,it.line,1,"Resolved import target") }
            val scope=visibleForSymbol(path,header,symbol)
            for(item in scope) {
                val occurrences=findSymbolOccurrences(mapOf(path to body),item.name,emptyList(),limit)
                truncated=truncated || occurrences.truncated
                occurrences.occurrences.filter { it.kind!=SymbolOccurrenceKind.IMPORT && !(path==symbol.path && it.line==symbol.line) }
                    .forEach { occurrence -> hits+=JvmReferenceHit(path,occurrence.line,occurrence.column,item.reason+" candidate") }
            }
            if(symbol.namespace.isNotBlank()) {
                val pattern=Regex("(?<![A-Za-z0-9_])"+Regex.escape(symbol.qualified)+"(?![A-Za-z0-9_])")
                maskJvmSource(body,path.endsWith(".kt")).lineSequence().forEachIndexed { index,line ->
                    if(index+1 !in importLines && !line.trimStart().startsWith("import ") && !line.trimStart().startsWith("package "))
                        pattern.findAll(line).forEach { hit -> if(hits.size<=limit)hits+=JvmReferenceHit(path,index+1,hit.range.first+1,"Qualified token candidate") else truncated=true }
                }
            }
            if(hits.size>limit){truncated=true;break}
        }
        return JvmReferenceResult(hits.take(limit),truncated,false)
    }
}
