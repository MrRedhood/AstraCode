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
/** Masks comments and literal regions without moving UTF-16 columns. Script
 * interpolation and escaped/quoted identifiers are deliberately omitted:
 * this remains candidate scanning, not a full language lexer. */
internal fun scopedMasked(path:String,body:String):String{
    val lang=scopedLanguage(path)
    if(lang in setOf("kt","java")){
        val chars=maskJvmSource(body,lang=="kt").toCharArray()
        body.forEachIndexed{index,ch->if(ch=='\r')chars[index]=ch}
        if(lang!="kt")return String(chars)
        var at=0
        while(at<chars.size){
            if(chars[at].code!=96){at++;continue}
            var next=at+1
            while(next<chars.size&&chars[next].code!=96&&chars[next]!='\r'&&chars[next]!='\n')next++
            if(next<chars.size&&chars[next].code==96)next++
            for(i in at until next)chars[i]=' '
            at=next
        }
        return String(chars)
    }
    if(lang !in setOf("py","js","mjs","cjs","ts","tsx","jsx"))return body
    val python=lang=="py"
    val output=body.toCharArray()
    fun mask(from:Int,to:Int){for(i in from until to)if(output[i]!='\n'&&output[i]!='\r')output[i]=' '}
    fun lineEnd(start:Int):Int{
        var at=start
        while(at<body.length&&body[at]!='\n'&&body[at]!='\r')at++
        return at
    }
    fun blockEnd(start:Int)=body.indexOf("*/",start+2).let{if(it<0)body.length else it+2}
    fun quoted(start:Int):Int{
        val quote=body[start]
        val triple=python&&start+2<body.length&&body[start+1]==quote&&body[start+2]==quote
        var at=start+if(triple)3 else 1
        while(at<body.length){
            if(body[at]=='\\'){at=(at+2).coerceAtMost(body.length);continue}
            if(body[at]==quote){
                if(!triple)return at+1
                if(at+2<body.length&&body[at+1]==quote&&body[at+2]==quote)return at+3
            }
            if(!triple&&body[at] in "\r\n")return at
            at++
        }
        return body.length
    }
    fun regexEnd(start:Int):Int?{
        var at=start+1;var bracket=false
        while(at<body.length&&body[at] !in "\r\n"){
            when(body[at]){
                '\\'->{at+=2;continue}
                '['->bracket=true
                ']'->bracket=false
                '/'->if(!bracket){
                    at++
                    while(at<body.length&&body[at] in 'a'..'z')at++
                    return at
                }
            }
            at++
        }
        return null
    }
    fun likelyRegex(start:Int):Boolean{
        var previous=start-1
        while(previous>=0&&output[previous].isWhitespace())previous--
        if(previous<0||output[previous] in "=([{,:;!?&|")return true
        if(output[previous].isLetter()){
            var first=previous
            while(first>0&&(output[first-1].isLetterOrDigit()||output[first-1]=='_'))first--
            return String(output,first,previous-first+1) in setOf("return","throw","case","yield","await","else","do","void","typeof","delete")
        }
        return false
    }
    // Mask entire template literals, including balanced interpolations and
    // nested templates. Ambiguous/unclosed input is conservatively hidden.
    lateinit var templateEnd:(Int,Int)->Int
    fun interpolation(start:Int,depth:Int):Int{
        if(depth>32)return body.length
        var at=start;var braces=1
        while(at<body.length){
            val ch=body[at]
            when{
                ch.code==96->at=templateEnd(at,depth+1)
                ch=='"'||ch=='\''->at=quoted(at)
                body.startsWith("//",at)->at=lineEnd(at)
                body.startsWith("/*",at)->at=blockEnd(at)
                ch=='/'->at=regexEnd(at)?:at+1
                ch=='{'->{braces++;if(braces>128)return body.length;at++}
                ch=='}'->{braces--;at++;if(braces==0)return at}
                else->at++
            }
        }
        return body.length
    }
    templateEnd={start,depth->
        if(depth>32)body.length else {
            var at=start+1;var finished=false
            while(at<body.length&&!finished){
                when{
                    body[at]=='\\'->at=(at+2).coerceAtMost(body.length)
                    body[at].code==96->{at++;finished=true}
                    body[at]=='$'&&body.getOrNull(at+1)=='{'->at=interpolation(at+2,depth+1)
                    else->at++
                }
            }
            at
        }
    }
    fun pythonPrefix(start:Int):Int{
        var first=start
        while(first>0&&start-first<2&&body[first-1].lowercaseChar() in "rbfut")first--
        if(first==start||first>0&&(body[first-1].isLetterOrDigit()||body[first-1]=='_'))return start
        return if(body.substring(first,start).lowercase() in setOf("r","b","f","u","t","br","rb","fr","rf","tr","rt"))first else start
    }
    var at=0
    while(at<body.length){
        val ch=body[at]
        when{
            python&&ch=='#'->{val end=lineEnd(at);mask(at,end);at=end}
            !python&&body.startsWith("//",at)->{val end=lineEnd(at);mask(at,end);at=end}
            !python&&body.startsWith("/*",at)->{val end=blockEnd(at);mask(at,end);at=end}
            ch=='"'||ch=='\''->{val end=quoted(at);mask(if(python)pythonPrefix(at) else at,end);at=end}
            !python&&ch.code==96->{val end=templateEnd(at,0);mask(at,end);at=end}
            !python&&ch=='/'&&likelyRegex(at)->{val end=regexEnd(at);if(end==null)at++ else {mask(at,end);at=end}}
            else->at++
        }
    }
    return String(output)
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
                pattern.findAll(line).forEach{hit->
                    if(index+1==symbol.line && path==symbol.path && hit.range.first+1==symbol.column)return@forEach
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
