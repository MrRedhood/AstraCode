package com.astracode.app

/** Bounded concrete syntax tree for common brace languages, not a compiler/type checker. */
internal object LocalStructure {
    const val MAX_SOURCE = 160_000
    private const val MAX_TOKENS = 25_000
    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")
    private val reserved = setOf("class","interface","enum","object","record","fun","function","var","val","let","const","if","else","when","switch","while","for","do","try","catch","finally","return","throw","break","continue","new","import","package","null","true","false","this","super","as","in","is","constructor","type","public","private","protected","static","abstract","export","default","await","async","yield","void","int","boolean","String")
    private val words = setOf("class","interface","enum","object","record","fun","function","val","var","let","const","if","else","when","switch","while","for","try","catch","finally","return","throw","break","continue")
    internal data class Token(val text:String,val kind:String,val start:Int,val end:Int,val group:Int)
    internal data class Node(val id:Int,val parent:Int,val kind:String,val name:String,val start:Int,val end:Int,val line:Int)
    internal data class Expr(val kind:String,val value:String,val start:Int,val end:Int,val children:List<Expr> = emptyList()) {
        fun inferred():String? {
            if(kind=="literal") return when {
                value in setOf("true","false")->"Boolean"
                value=="null"->"Null literal"
                value.startsWith("\"")->"String"
                value.matches(Regex("[0-9][0-9_]*"))->"Integer literal"
                value.matches(Regex("[0-9][0-9_]*[.][0-9_]+"))->"Decimal literal"
                else->null
            }
            if(kind=="unary") return when {
                value=="!" && children.singleOrNull()?.inferred()=="Boolean"->"Boolean"
                value in setOf("+","-") && children.singleOrNull()?.inferred() in setOf("Integer literal","Decimal literal")->children.single().inferred()
                else->null
            }
            if(kind=="group")return children.singleOrNull()?.inferred()
            if(kind!="binary" || children.size!=2)return null
            val left=children[0].inferred();val right=children[1].inferred()
            val numbers=setOf("Integer literal","Decimal literal","Numeric expression")
            return when {
                value in setOf("==","!=","<",">","<=",">=") && left!=null && right!=null->"Boolean expression"
                value in setOf("&&","||") && left=="Boolean" && right=="Boolean"->"Boolean expression"
                value=="+" && left=="String" && right=="String"->"String"
                value in setOf("+","-","*","/","%") && left in numbers && right in numbers->"Numeric expression"
                else->null
            }
        }
    }
    private fun parseExpression(tokens:List<Token>):Expr? {
        if(tokens.isEmpty() || tokens.size>160)return null
        val precedence=mapOf("||" to 1,"&&" to 2,"==" to 3,"!=" to 3,"<" to 4,">" to 4,"<=" to 4,">=" to 4,"+" to 5,"-" to 5,"*" to 6,"/" to 6,"%" to 6)
        var at=0
        fun expression(min:Int,depth:Int):Expr? {
            if(depth>24)return null
            val first=tokens.getOrNull(at++)?:return null
            var left=when {
                first.text in setOf("!","+","-")-> {
                    val child=expression(7,depth+1)?:return null
                    Expr("unary",first.text,first.start,child.end,listOf(child))
                }
                first.text=="("->{
                    val child=expression(0,depth+1)?:return null
                    val close=tokens.getOrNull(at++)?.takeIf{it.text==")"}?:return null
                    Expr("group","()",first.start,close.end,listOf(child))
                }
                first.kind in setOf("number","string") || first.text in setOf("true","false","null")->Expr("literal",first.text,first.start,first.end)
                first.kind=="id"->Expr("reference",first.text,first.start,first.end)
                else->return null
            }
            while(at<tokens.size) {
                val op=tokens[at]
                val power=precedence[op.text]?:break
                if(power<min)break
                at++
                val right=expression(power+1,depth+1)?:return null
                left=Expr("binary",op.text,left.start,right.end,listOf(left,right))
            }
            return left
        }
        val root=expression(0,0)?:return null
        return root.takeIf{at==tokens.size}
    }
    internal data class Declaration(val kind:String,val name:String,val index:Int,val body:Int?,val typeHint:String?)
    internal data class Tree(val path:String,val source:String,val tokens:List<Token>,val nodes:List<Node>,val declarations:List<Declaration>,val valid:Boolean,val notice:String,val comments:List<Token> = emptyList()) {
        private val lineStarts=buildList { add(0);source.forEachIndexed{index,char->if(char=='\n')add(index+1)} }
        fun lineAt(offset:Int):Int {
            val found=lineStarts.binarySearch(offset.coerceIn(0,source.length))
            return if(found>=0)found+1 else -found-1
        }
        fun search(kind:String,name:String):List<Node> = nodes.asSequence().filter {
            (kind.isBlank() || it.kind.equals(kind,true)) && (name.isBlank() || it.name.contains(name,true))
        }.take(200).toList()
    }
    fun supported(path:String) = path.substringAfterLast('.', "").lowercase() in setOf("kt","kts","java","js","mjs","cjs","ts")
    fun parse(path:String,source:String):Tree {
        require(supported(path)) { "Structural parser supports Kotlin, Java and JS/TS brace syntax only" }
        require(source.length<=MAX_SOURCE) { "Structural parser limit is 160,000 UTF-16 units" }
        val lineStarts=mutableListOf(0)
        source.forEachIndexed{index,char->if(char=='\n')lineStarts+=index+1}
        fun line(offset:Int):Int { val found=lineStarts.binarySearch(offset);return if(found>=0)found+1 else -found-1 }
        val tokens=mutableListOf<Token>()
        data class Group(val id:Int,val parent:Int,val start:Int,val opening:Char,var end:Int)
        val groups=mutableListOf(Group(0,-1,0,' ',source.length))
        val stack=mutableListOf(0)
        var valid=true
        var notice=""
        var at=0
        fun bad(message:String) { valid=false; if(notice.isEmpty()) notice=message }
        fun token(start:Int,end:Int,kind:String,group:Int=stack.last()) {
            require(tokens.size<MAX_TOKENS) { "Structural parser token limit exceeded" }
            tokens+=Token(source.substring(start,end),kind,start,end,group)
        }
        while(at<source.length) {
            val c=source[at]
            if(c.isWhitespace()) { at++; continue }
            val start=at
            when {
                source.startsWith("//",at) -> {
                    at=source.indexOf('\n',at+2).let{if(it<0)source.length else it};token(start,at,"comment")
                }
                source.startsWith("/*",at) -> {
                    at+=2; var depth=1
                    while(at<source.length && depth>0) {
                        if(source.startsWith("/*",at)) { depth++;at+=2 }
                        else if(source.startsWith("*/",at)) {depth--;at+=2}
                        else at++
                    }
                    if(depth>0)bad("Unclosed block comment");token(start,at,"comment")
                }
                c=='"' || c=='\'' || c.code==96 -> {
                    val triple=c=='"' && source.startsWith("\"\"\"",at)
                    val step=if(triple)3 else 1
                    at+=step; var done=false
                    while(at<source.length) {
                        if(triple && source.startsWith("\"\"\"",at)) { at+=3;done=true;break }
                        if(!triple && source[at]==c) {at++;done=true;break}
                        if(!triple && source[at]=='\\' && at+1<source.length) at+=2 else at++
                    }
                    if(!done)bad("Unclosed string or quoted identifier")
                    token(start,at,"string")
                }
                c.isLetter() || c=='_' || c=='$' -> {
                    at++;while(at<source.length && (source[at].isLetterOrDigit() || source[at] in "_$"))at++
                    token(start,at,if(source.substring(start,at) in reserved) "keyword" else "id")
                }
                c.isDigit() -> {
                    at++;while(at<source.length && (source[at].isLetterOrDigit() || source[at] in "_."))at++
                    token(start,at,"number")
                }
                c in "{[(" -> {
                    require(stack.size<64){"Structural nesting limit exceeded"}
                    token(start,++at,"open")
                    val id=groups.size
                    groups+=Group(id,stack.last(),start,c,source.length);stack+=id
                }
                c in "}])" -> {
                    val expected=when(c){'}'->'{';']'->'[';else->'('}
                    if(stack.size==1 || groups[stack.last()].opening!=expected) {bad("Mismatched delimiter");token(start,++at,"close")}
                    else { val id=stack.removeAt(stack.lastIndex);groups[id].end=at+1;token(start,++at,"close") }
                }
                else -> {
                    val op=listOf("::","?.","->","=>","&&","||","==","!=","<=",">=","++","--","+=","-=","*=","/=").firstOrNull { source.startsWith(it,at) }
                    at+=op?.length?:1; token(start,at,"punct")
                }
            }
        }
        if(stack.size>1)bad("Unclosed group")
        // Comments remain in the syntax tree token stream, but cannot become declarations.
        val significant=tokens.filter{it.kind!="comment"}
        val groupsByStart=groups.associateBy{it.start}
        val decl=mutableListOf<Declaration>()
        val nodes=groups.map { g ->
            val kind=when(g.opening){'{'->"block";'('->"parameters/expression";'['->"brackets";else->"file"}
            Node(g.id,g.parent,kind,"",g.start,g.end,line(g.start))
        }.toMutableList()
        fun hint(nameIndex:Int):String? {
            val next=significant.getOrNull(nameIndex+1)?:return null
            if(next.text==":")return significant.getOrNull(nameIndex+2)?.takeIf{it.kind in setOf("id","keyword")}?.text
            return null
        }
        for(i in significant.indices) {
            val t=significant[i]
            if(t.text !in words)continue
            val named=t.text in setOf("class","interface","enum","object","record","fun","function","val","var","let","const")
            val next=significant.getOrNull(i+1)
            val name=if(named) next?.takeIf { it.kind=="id" }?.text ?: continue else ""
            var body:Int?=null
            var end=next?.end?:t.end
            if(t.text in setOf("fun","function","class","interface","enum","object","record")) {
                // Conservative direct group lookup: skip parameter subgroups, refuse another declaration or '='.
                val nextBlock=significant.asSequence().drop(i+2).take(180).filter{it.group==t.group}
                    .takeWhile { it.text !in setOf("=",";","fun","function","class","val","var","let","const") }
                    .firstOrNull { it.text=="{" }
                if(nextBlock!=null) { body=groupsByStart[nextBlock.start]?.id;end=body?.let{groups[it].end}?:end }
            }
            var typeHint=if(named)hint(i+1) else null
            nodes+=Node(nodes.size,t.group,t.text,name,t.start,end,line(t.start))
            if(t.text in setOf("val","var","let","const") && significant.getOrNull(i+2)?.text=="=") {
                val lineNo=line(t.start)
                val exprTokens=significant.asSequence().drop(i+3).take(161).takeWhile {
                    line(it.start)==lineNo && it.text !in setOf(";","}","fun","function","val","var","let","const")
                }.toList()
                val expr=parseExpression(exprTokens)
                if(expr!=null) {
                    fun insertExpr(e:Expr,parent:Int) {
                        val nodeId=nodes.size
                        // Literal contents are not copied to analysis output; only type/kind.
                        nodes+=Node(nodeId,parent,"expr:"+e.kind,if(e.kind=="literal")e.inferred().orEmpty() else e.value,e.start,e.end,line(e.start))
                        e.children.forEach{insertExpr(it,nodeId)}
                    }
                    insertExpr(expr,nodes.last().id)
                    typeHint=expr.inferred() ?: typeHint
                }
            }
            if(named)decl+=Declaration(t.text,name,i,body,typeHint)
        }
        return Tree(path,source,significant,nodes,decl,valid,notice,tokens.filter{it.kind=="comment"})
    }
    fun estimatedComplexity(tree:Tree):List<Pair<Declaration,Int>> = tree.declarations.filter { it.kind in setOf("fun","function") && it.body!=null }.take(200).map { decl ->
        val region=tree.nodes[requireNotNull(decl.body)]
        val branches=tree.tokens.count{it.start in region.start until region.end && it.text in setOf("if","for","while","case","catch","&&","||","when")}
        decl to 1+branches
    }.sortedByDescending { it.second }
    fun localUnusedCandidates(tree:Tree):List<Declaration> {
        if(!tree.valid)return emptyList()
        val bodyIds=tree.declarations.filter{it.kind in setOf("fun","function")}.mapNotNull{it.body}.toSet()
        val counts=tree.tokens.filter{it.kind=="id"}.groupingBy{it.text}.eachCount()
        val strings=tree.tokens.filter{it.kind=="string"}.map{it.text}
        return tree.declarations.asSequence().filter { decl ->
            decl.kind in setOf("val","let","const") &&
                tree.tokens[decl.index].group in bodyIds && counts[decl.name]==1
        }.take(200).filter{decl->strings.none{it.contains(decl.name)}}.toList()
    }
    private fun repeatedBodyGroups(tree:Tree,normalize:Boolean):List<List<Declaration>>{
        val candidates=tree.declarations.filter{it.kind in setOf("fun","function")&&it.body!=null}.take(200)
        return candidates.mapNotNull{decl->
            val block=tree.nodes[requireNotNull(decl.body)]
            val body=tree.tokens.asSequence().filter{it.start>block.start&&it.end<block.end}.take(4001).toList()
            if(body.size !in 6..4000)return@mapNotNull null
            val ids=linkedMapOf<String,Int>()
            val pattern=body.joinToString("\u0001"){token->
                when{
                    !normalize->token.text
                    token.kind=="id"->"id"+ids.getOrPut(token.text){ids.size}
                    token.kind in setOf("number","string")->token.kind
                    else->token.text
                }
            }
            contentId(pattern.toByteArray()) to decl
        }.groupBy({it.first},{it.second}).values.filter{it.size>1}
    }
    fun duplicateBodies(tree:Tree):List<List<Declaration>> = repeatedBodyGroups(tree,false)
    fun duplicatePatterns(tree:Tree):List<List<Declaration>> = repeatedBodyGroups(tree,true)
    fun renameLocal(tree:Tree,old:String,new:String):String {
        require(tree.valid){"Fix structural errors first"}
        require(tree.tokens.none{it.text=="/" || it.text=="/=" || (it.kind=="string" && it.text.firstOrNull()?.code==96)}){"Regular expression, division or quoted identifier needs a language server"}
        require(tree.path.substringAfterLast('.') in setOf("kt","kts","js","mjs","cjs","ts")){"Rename supports Kotlin and JavaScript/TypeScript local declarations"}
        require(identifier.matches(new) && new !in reserved && old!=new){"Choose a novel identifier"}
        val decl=tree.declarations.singleOrNull{it.name==old && it.kind in setOf("val","let","const")}
            ?:error("Require one unambiguous immutable local declaration")
        val body=tree.tokens[decl.index].group
        require(tree.declarations.any{it.body==body && it.kind in setOf("fun","function")}){"Declaration must be a direct function-body local"}
        val region=tree.nodes[body]
        val inBody=tree.tokens.withIndex().filter{it.value.start>region.start && it.value.end<region.end}
        require(inBody.none{it.value.text==new || (it.value.kind=="string" && (it.value.text.contains(old) || it.value.text.contains('$')))}){"New name conflicts or string/template references require a language server"}
        require(tree.declarations.count{it.name==old}==1){"Shadowed identifiers require semantic refactoring"}
        val refs=inBody.filter{it.value.text==old && it.value.kind=="id"}
        require(refs.isNotEmpty() && refs.all{it.index>=decl.index+1}){"Reference before declaration"}
        fun ancestors(group:Int):Sequence<Node> = generateSequence(tree.nodes[group]){n->if(n.parent<0)null else tree.nodes[n.parent]}
        require(refs.all{
            val idx=it.index
            val token=it.value
            val prior=tree.tokens.getOrNull(idx-1)?.text
            val next=tree.tokens.getOrNull(idx+1)?.text
            ancestors(token.group).takeWhile{n->n.id!=body}.none{n->n.kind=="block"} &&
                prior !in setOf(".","?.","::","@","#") &&
                (idx==decl.index+1 || next !in setOf("=","+=","-=","++","--",":"))
        }){"Member, nested scope, object shorthand or named-argument reference requires semantic refactoring"}
        var output=tree.source
        refs.asReversed().forEach{(_,token)->output=output.replaceRange(token.start,token.end,new)}
        require(parse(tree.path,output).valid){"Rename produced invalid structure"}
        return output
    }
    /** Only extracts a simple literal returned on its own direct function-body line. */
    fun extractReturnLiteral(tree:Tree,lineNumber:Int,name:String):String {
        require(tree.valid && identifier.matches(name) && name !in reserved && tree.tokens.none{it.text==name})
        val kotlin=tree.path.substringAfterLast('.') in setOf("kt","kts")
        require(kotlin || tree.path.substringAfterLast('.') in setOf("js","mjs","cjs","ts"))
        val bodyIds=tree.declarations.filter{it.kind in setOf("fun","function")}.mapNotNull{it.body}.toSet()
        require('\r' !in tree.source){"Convert CRLF via reviewed editor operation first"}
        val line=tree.source.lines().getOrNull(lineNumber-1)?:error("No selected line")
        val match=Regex("""^([ \t]*)return[ \t]+(-?[0-9]+(?:[.][0-9]+)?|true|false|null|"(?:[^"\\$]|\\["\\nrt])*")([ \t]*;?[ \t]*)$""").matchEntire(line)
            ?:error("Select an isolated return statement containing a simple literal")
        val lineStart=tree.source.lineSequence().take(lineNumber-1).sumOf{it.length+1}
        val token=tree.tokens.singleOrNull{it.start==lineStart+match.groupValues[1].length && it.text=="return"}
            ?:error("Return is not a source token")
        require(token.group in bodyIds){"Only direct function-body returns are supported"}
        // A preceding control statement might govern an unbraced return. Refuse conservatively.
        val previous=tree.source.lines().take(lineNumber-1).lastOrNull{it.isNotBlank()}?.trim().orEmpty()
        require(previous.endsWith("{") || previous.endsWith(";") || previous.endsWith("}")){"Ambiguous preceding statement"}
        require(!previous.startsWith("if") && !previous.startsWith("else") && !previous.startsWith("while") && !previous.startsWith("for"))
        val indent=match.groupValues[1];val value=match.groupValues[2];val tail=match.groupValues[3]
        val declaration=indent+(if(kotlin)"val " else "const ")+name+" = "+value+(if(kotlin)"" else ";")
        val output=tree.source.replaceRange(lineStart,lineStart+line.length,declaration+"\n"+indent+"return "+name+tail)
        require(parse(tree.path,output).valid)
        return output
    }
    fun unreachableCandidates(tree:Tree):List<Int> {
        if(!tree.valid)return emptyList()
        val lines=tree.source.lines()
        val bodyIds=tree.declarations.filter{it.kind in setOf("fun","function")}.mapNotNull{it.body}.toSet()
        val out=mutableListOf<Int>()
        val previousCode=arrayOfNulls<String>(lines.size)
        var previousText:String?=null
        for(i in lines.indices){
            previousCode[i]=previousText
            if(lines[i].isNotBlank())previousText=lines[i].trim()
        }
        var checked=0
        for((index,t) in tree.tokens.withIndex()){
            if(t.text!="return" || t.group !in bodyIds)continue
            if(++checked>250)break
            val n=tree.lineAt(t.start)
            val raw=lines[n-1].trim()
            if(!raw.matches(Regex("return(?:[ \t]+[-A-Za-z0-9_.]+)?;?")))continue
            val previous=previousCode[n-1].orEmpty()
            if(!previous.endsWith("{") && !previous.endsWith(";") && !previous.endsWith("}"))continue
            if(previous.startsWith("if") || previous.startsWith("else") || previous.startsWith("while") || previous.startsWith("for"))continue
            val next=tree.tokens.asSequence().drop(index+1).take(80).firstOrNull{
                it.group==t.group && tree.lineAt(it.start)>n
            } ?:continue
            if(next.text in setOf("val","let","const","return","throw"))out+=tree.lineAt(next.start)
            if(out.size>=100)break
        }
        return out.distinct()
    }
    fun organizeImports(path:String,source:String):String {
        require(path.substringAfterLast('.') in setOf("kt","kts","java")){"Import organization supports Kotlin and Java"}
        require(source.length<=MAX_SOURCE)
        val regex=Regex("^[ \t]*import[ \t]+(?:static[ \t]+)?[A-Za-z_][A-Za-z0-9_]*(?:[.](?:[A-Za-z_][A-Za-z0-9_]*|[*]))+(?:[ \t]+as[ \t]+[A-Za-z_][A-Za-z0-9_]*)?[ \t]*;?[ \t]*$")
        val lines=source.split('\n').toMutableList()
        var i=0
        // Only initial package/header region; no reordering comments or strings.
        if(lines.firstOrNull()?.trim()?.startsWith("package ")==true)i++
        while(i<lines.size && lines[i].isBlank())i++
        val start=i
        while(i<lines.size && regex.matches(lines[i]))i++
        require(start<i){"No contiguous unannotated import block at file header"}
        val ordered=lines.subList(start,i).distinct().sorted()
        return (lines.take(start)+ordered+lines.drop(i)).joinToString("\n")
    }
}
