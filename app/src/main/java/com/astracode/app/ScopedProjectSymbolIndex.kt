package com.astracode.app

internal data class ScopedProjectSymbol(val path:String,val line:Int,val column:Int,val namespace:String,val owner:String,val name:String,val kind:String){
    val qualified:String get()=listOf(namespace,owner,name).filter{it.isNotBlank()}.joinToString(".")
}
internal data class ScopedSymbolReference(val path:String,val line:Int,val column:Int,val confidence:String)
internal data class ScopedReferenceReport(val hits:List<ScopedSymbolReference>,val ambiguous:Boolean,val truncated:Boolean)
private data class SourceScope(val name:String,val depth:Int,val kind:String)
private val scopeType=Regex("""\b(?:class|interface|object|record|enum(?:\s+class)?|struct)\s+([A-Za-z_]\w*)""")
private val kotlinMember=Regex("""\b(?:fun\s+(?:<[^>]{1,160}>\s*)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(|(?:val|var)\s+([A-Za-z_]\w*))""")
private val javaMethod=Regex("""(?:^|[;{}])\s*(?:@[A-Za-z_][\w.]*\s+)*(?:(?:public|private|protected|static|final|abstract|native|synchronized|default|strictfp)\s+)*(?:[A-Za-z_]\w*(?:\.[A-Za-z_]\w*)*(?:<[^;{}()]{1,120}>)?(?:\[\])?\s+)+([A-Za-z_]\w*)\s*\(""")
private val jsFunction=Regex("""\b(?:function\s+([A-Za-z_$][\w$]*)\s*\(|(?:const|let|var)\s+([A-Za-z_$][\w$]*))""")
private val jsMethod=Regex("""^\s*(?:(?:public|private|protected|static|async|readonly|override)\s+)*([A-Za-z_$][\w$]*)\s*\([^;{}]*\)\s*(?::[^{}]+)?\s*\{""")
private val pythonDeclaration=Regex("""^\s*(?:async\s+)?(class|def)\s+([A-Za-z_]\w*)""")
private val excludedMethods=setOf("if","else","for","while","switch","when","catch","return","throw","new","super","this","try","with","synchronized")
internal fun scopedLanguage(path:String)=path.substringAfterLast('.',"").lowercase()
internal fun scopedMasked(path:String,body:String):String{
    val lang=scopedLanguage(path)
    val masked=maskJvmSource(body,lang=="kt")
    return if(lang=="py")masked.lineSequence().joinToString("\n"){line->val hash=line.indexOf('#');if(hash<0)line else line.substring(0,hash)+" ".repeat(line.length-hash)} else masked
}
internal class ScopedProjectSymbolIndex(files:Map<String,String>){
    private val source=files.toSortedMap().filterKeys{scopedLanguage(it) in setOf("kt","java","js","mjs","cjs","ts","tsx","jsx","py")}.entries.take(1000)
        .filter{it.value.length<=512*1024}.associate{it.key to scopedMasked(it.key,it.value)}
    val symbols:List<ScopedProjectSymbol> = buildList{
        for((path,masked) in source){
            if(size>=40000)break
            val lang=scopedLanguage(path)
            val namespace=if(lang in setOf("kt","java"))jvmHeader(masked).namespace else path.substringBeforeLast('.').replace('/','.')
            val scopes=mutableListOf<SourceScope>()
            var depth=0
            var pending:Triple<String,Int,String>?=null
            masked.lineSequence().forEachIndexed{index,line->
                if(size>=40000 || line.length>3000)return@forEachIndexed
                val trimmed=line.trimStart()
                if(trimmed.isBlank() || trimmed.startsWith("package ") || trimmed.startsWith("import "))return@forEachIndexed
                if(lang=="py"){
                    val indent=line.takeWhile{it==' ' || it=='\t'}.fold(0){total,ch->total+if(ch=='\t')4 else 1}
                    while(scopes.isNotEmpty() && indent<=scopes.last().depth)scopes.removeAt(scopes.lastIndex)
                    pythonDeclaration.find(line)?.let{hit->
                        val name=hit.groupValues[2];val kind=hit.groupValues[1]
                        add(ScopedProjectSymbol(path,index+1,hit.groups[2]!!.range.first+1,namespace,scopes.joinToString("."){it.name},name,kind))
                        scopes+=SourceScope(name,indent,kind)
                    }
                    return@forEachIndexed
                }
                val leading=trimmed.takeWhile{it=='}'}.length
                val effective=(depth-leading).coerceAtLeast(0)
                while(scopes.isNotEmpty() && scopes.last().depth>effective)scopes.removeAt(scopes.lastIndex)
                fun depthAt(position:Int):Int=line.take(position).fold(depth){d,ch->if(ch=='{')d+1 else if(ch=='}')(d-1).coerceAtLeast(0) else d}
                if(pending!=null && effective==pending!!.second && trimmed.startsWith("{")){
                    val (name,_,kind)=pending!!
                    scopes+=SourceScope(name,effective+1,kind);pending=null
                }else if(pending!=null && (trimmed.startsWith("}") || ';' in line || '=' in line || scopeType.containsMatchIn(line) || kotlinMember.containsMatchIn(line) || javaMethod.containsMatchIn(line) || jsFunction.containsMatchIn(line)))pending=null
                val owner=scopes.joinToString("."){it.name}
                val type=scopeType.find(line)
                val member=when(lang){
                    "kt"->kotlinMember.find(line)
                    "java"->javaMethod.find(line)
                    else->jsFunction.find(line) ?:jsMethod.find(line)
                }
                if(type!=null){
                    val name=type.groupValues[1]
                    add(ScopedProjectSymbol(path,index+1,type.groups[1]!!.range.first+1,namespace,owner,name,"type"))
                    val brace=line.indexOf('{',type.range.last+1)
                    if(brace>=0)scopes+=SourceScope(name,depthAt(brace)+1,"type")
                    else if(!trimmed.endsWith(";"))pending=Triple(name,effective,"type")
                }
                if(member!=null){
                    val group=(1 until member.groups.size).firstOrNull{member.groups[it]?.value?.isNotBlank()==true}
                    val name=group?.let{member.groupValues[it]}
                    if(name!=null && name !in excludedMethods){
                        val kind=if(lang=="kt" && group==2 || lang !in setOf("kt","java") && member.groupValues.size>2 && group==2)"property" else "method"
                        val actualOwner=scopes.joinToString("."){it.name}
                        add(ScopedProjectSymbol(path,index+1,member.groups[group!!]!!.range.first+1,namespace,actualOwner,name,kind))
                        if(kind=="method"){
                            val brace=line.indexOf('{',member.range.last+1)
                            if(brace>=0)scopes+=SourceScope(name,depthAt(brace)+1,"method")
                            else if(!trimmed.endsWith(";") && '=' !in line)pending=Triple(name,effective,"method")
                        }
                    }
                }
                line.forEach{ch->if(ch=='{')depth++ else if(ch=='}')depth=(depth-1).coerceAtLeast(0)}
                while(scopes.isNotEmpty() && scopes.last().depth>depth)scopes.removeAt(scopes.lastIndex)
            }
        }
    }
    val indexedFiles get()=source.size
    fun search(query:String)=symbols.filter{it.qualified.contains(query,true) || it.path.contains(query,true)}.take(150)
    fun references(symbol:ScopedProjectSymbol,limit:Int=150):ScopedReferenceReport{
        require(symbol in symbols && limit in 1..250)
        val sameName=symbols.filter{it.name==symbol.name}
        val ambiguous=sameName.size>1
        val pattern=Regex("(?<![A-Za-z0-9_$])"+Regex.escape(symbol.name)+"(?![A-Za-z0-9_$])")
        val owner=symbol.owner.substringAfterLast('.')
        val hits=mutableListOf(ScopedSymbolReference(symbol.path,symbol.line,symbol.column,"Indexed declaration"))
        var truncated=false
        for((path,body) in source){
            body.lineSequence().forEachIndexed{index,line->
                if(index+1==symbol.line && path==symbol.path)return@forEachIndexed
                pattern.findAll(line).forEach{hit->
                    if(hits.size>=limit){truncated=true;return@forEach}
                    val prefix=line.substring(0,hit.range.first).trimEnd()
                    val confidence=when{
                        owner.isNotBlank() && prefix.endsWith(owner+".")->"Owner-qualified token candidate"
                        ambiguous->"Ambiguous same-name token"
                        path==symbol.path->"Same-source token candidate"
                        else->"Project token candidate"
                    }
                    hits+=ScopedSymbolReference(path,index+1,hit.range.first+1,confidence)
                }
            }
            if(truncated)break
        }
        return ScopedReferenceReport(hits,ambiguous,truncated)
    }
}
