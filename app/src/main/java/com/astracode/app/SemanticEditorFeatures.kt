package com.astracode.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle

internal data class EditorInlayHint(val offset:Int,val label:String)
internal data class SemanticEditorReceipt(
    val path:String,val source:String,val tree:LocalStructure.Tree,
    val semantic:List<SyntaxHighlightSpan>,val rainbow:List<SyntaxHighlightSpan>,val hints:List<EditorInlayHint>
) {
    fun matches(file:String,text:String)=path==file&&source==text
    fun scopeAt(line:Int):LocalStructure.Node? = tree.nodes.asSequence().filter {
        it.kind in setOf("fun","function","class","interface","object","record","enum") &&
            it.line<=line&&tree.lineAt(it.end)>=line&&it.end>it.start
    }.minByOrNull{it.end-it.start}
    fun declarationAt(caret:Int):Pair<LocalStructure.Declaration,Int>?{
        val token=tree.tokens.firstOrNull{it.kind=="id"&&caret in it.start..it.end}?:return null
        val decl=tree.declarations.singleOrNull{it.name==token.text}?:return null
        return decl to tree.lineAt(tree.tokens[decl.index].start)
    }
    fun candidateReferenceCount(decl:LocalStructure.Declaration)=tree.tokens.count{it.kind=="id"&&it.text==decl.name}-1
}
internal fun analyzeEditorSemantics(path:String,source:String):SemanticEditorReceipt?{
    if(source.length>64000||!LocalStructure.supported(path))return null
    val tree=LocalStructure.parse(path,source)
    if(!tree.valid)return null
    val semantic=mutableListOf<SyntaxHighlightSpan>()
    val rainbow=mutableListOf<SyntaxHighlightSpan>()
    val hints=mutableListOf<EditorInlayHint>()
    fun span(token:LocalStructure.Token,color:Color)=SyntaxHighlightSpan(token.start,token.end,SpanStyle(color=color))
    val groups=tree.declarations.groupBy{it.name}
    val bodies=tree.declarations.filter{it.kind in setOf("fun","function")}.mapNotNull{it.body}.toSet()
    val directLocals=mutableMapOf<String,Pair<Int,Int>>() // body id, declaration token index
    for(decl in tree.declarations.take(2000)){
        val name=tree.tokens.getOrNull(decl.index+1)?:continue
        if(name.text!=decl.name)continue
        val color=when(decl.kind){
            "fun","function"->SyntaxPalette.Function
            "class","interface","object","enum","record"->SyntaxPalette.Type
            else->SyntaxPalette.Property
        }
        semantic+=span(name,color)
        val token=tree.tokens[decl.index]
        if(groups[decl.name]?.size==1&&decl.kind in setOf("val","let","const")&&token.group in bodies){
            directLocals[decl.name]=token.group to decl.index+1
        }
        if(hints.size<80&&decl.kind in setOf("val","var","let","const")&&decl.typeHint!=null&&
            tree.tokens.getOrNull(decl.index+2)?.text=="="){
            hints+=EditorInlayHint(name.end," : "+decl.typeHint)
        }
    }
    tree.tokens.withIndex().forEach{(index,token)->
        if(token.kind!="id")return@forEach
        val declaration=directLocals[token.text]?:return@forEach
        if(index<=declaration.second)return@forEach
        // Only directly resolved body/group references; nested blocks or member
        // accesses require a real language server.
        val ancestry=generateSequence(tree.nodes[token.group]){node->tree.nodes.getOrNull(node.parent)}
            .takeWhile{it.id!=declaration.first}.toList()
        val belongs=generateSequence(tree.nodes[token.group]){node->tree.nodes.getOrNull(node.parent)}
            .any{it.id==declaration.first}
        if(belongs&&ancestry.none{it.kind=="block"}&&
            tree.tokens.getOrNull(index-1)?.text !in setOf(".","?.","::","@")&&
            tree.tokens.getOrNull(index+1)?.text !in setOf(":", "=")){
            semantic+=span(token,SyntaxPalette.Property)
        }
    }
    val colors=listOf(Color(0xFFF7C06D),Color(0xFF77D8D4),Color(0xFFD5A9F4),Color(0xFFB0DE86))
    val stack=mutableListOf<Char>()
    for(token in tree.tokens){
        if(token.kind=="open"){
            rainbow+=span(token,colors[stack.size%colors.size]);stack+=token.text.single()
        }else if(token.kind=="close"&&stack.isNotEmpty()){
            stack.removeAt(stack.lastIndex);rainbow+=span(token,colors[stack.size%colors.size])
        }
    }
    return SemanticEditorReceipt(path,source,tree,semantic.distinctBy{it.start to it.end}.sortedBy{it.start},rainbow.sortedBy{it.start},(hints+localParameterHints(tree)).distinctBy{it.offset})
}
internal data class EditorCodeLens(val line:Int,val text:String)
internal const val EDITOR_CODE_LENS_MARKER="\u2063↳ "
internal fun buildEditorCodeLenses(receipt:SemanticEditorReceipt,diagnosticLines:List<Int>?):List<EditorCodeLens>{
    val sourceLines=receipt.source.lines()
    val tree=receipt.tree
    val counts=tree.tokens.filter{it.kind=="id"}.groupingBy{it.text}.eachCount()
    val grouped=tree.declarations.groupingBy{it.name}.eachCount()
    return tree.declarations.asSequence().filter{it.kind in setOf("fun","function","class","interface","object","enum","record")}
        .take(60).map{decl->
            val start=tree.lineAt(tree.tokens[decl.index].start)
            val end=decl.body?.let{tree.lineAt(tree.nodes[it].end)}?:start
            val refs=if(grouped[decl.name]==1)"~${((counts[decl.name]?:1)-1).coerceAtLeast(0)} refs" else "ambiguous refs"
            val diagnostics=diagnosticLines?.count{it in start..end}?.let{"$it diagnostics"}?:"diagnostics unavailable"
            val annotation=sourceLines.subList((start-3).coerceAtLeast(0),start).any{
                it.trimStart().matches(Regex("@(?:org[.]junit(?:[.]jupiter[.]api)?[.])?Test(?:[ \t]*\\(.*\\))?(?:[ \t]+.*)?"))
            }
            EditorCodeLens(start,refs+" · "+diagnostics+(if(annotation)" · test declaration (not run)" else ""))
        }.distinctBy{it.line}.toList()
}

/** Local same-file parameter names only, no external overload or compiler inference. */
internal fun localParameterHints(tree:LocalStructure.Tree):List<EditorInlayHint>{
    if(!tree.valid)return emptyList()
    val declarations=tree.declarations.groupBy{it.name}
    val groupsByStart=tree.nodes.filter{it.kind=="parameters/expression"}.associateBy{it.start}
    val tokensByGroup=tree.tokens.groupBy{it.group}
    val functions=linkedMapOf<String,List<String>>()
    fun directArguments(open:LocalStructure.Token):List<List<LocalStructure.Token>>?{
        val node=groupsByStart[open.start]?:return null
        val direct=tokensByGroup[node.id].orEmpty().filter{it.start>node.start&&it.end<node.end}
        if(direct.isEmpty())return emptyList()
        val result=mutableListOf<MutableList<LocalStructure.Token>>(mutableListOf())
        for(token in direct){
            if(token.text==",")result+=mutableListOf<LocalStructure.Token>()
            else result.last()+=token
        }
        return result.takeIf{it.size<=12&&it.all{row->row.isNotEmpty()}}
    }
    for(decl in tree.declarations.filter{it.kind in setOf("fun","function")}.take(100)){
        val keyword=tree.tokens[decl.index]
        if(keyword.group!=0||declarations[decl.name]?.size!=1)continue
        val open=tree.tokens.getOrNull(decl.index+2)?.takeIf{it.text=="("}?:continue
        val params=directArguments(open)?:continue
        val names=params.mapNotNull{part->
            val first=part.first()
            if(first.kind!="id"||part.any{it.text in setOf("=","...","{","[")})null
            else if(part.size>1&&part[1].text!=":")null else first.text
        }
        if(names.size==params.size&&names.distinct().size==names.size)functions[decl.name]=names
    }
    val result=mutableListOf<EditorInlayHint>()
    for((index,token) in tree.tokens.withIndex()){
        val names=functions[token.text]?:continue
        if(names.isEmpty()||tree.tokens.getOrNull(index-1)?.text in setOf("fun","function",".","?.","::","new"))continue
        val open=tree.tokens.getOrNull(index+1)?.takeIf{it.text=="("}?:continue
        val args=directArguments(open)?:continue
        if(args.size!=names.size||args.any{part->part.any{it.text=="="}})continue
        args.zip(names).forEach{(argument,name)->
            if(result.size<60&&argument.first().text!=name)result+=EditorInlayHint(argument.first().start,name+": ")
        }
        if(result.size>=60)break
    }
    return result
}

internal fun mergeEditorSyntaxSpans(base:List<SyntaxHighlightSpan>,overlay:List<SyntaxHighlightSpan>):List<SyntaxHighlightSpan>{
    if(overlay.isEmpty())return base
    val sorted=overlay.sortedBy{it.start}
    val result=mutableListOf<SyntaxHighlightSpan>()
    var overlayIndex=0
    for(span in base.sortedBy{it.start}){
        while(overlayIndex<sorted.size&&sorted[overlayIndex].end<=span.start)overlayIndex++
        var cursor=span.start;var i=overlayIndex
        while(i<sorted.size&&sorted[i].start<span.end){
            val item=sorted[i]
            if(cursor<item.start)result+=span.copy(start=cursor,end=minOf(item.start,span.end))
            cursor=maxOf(cursor,item.end);i++
        }
        if(cursor<span.end)result+=span.copy(start=cursor,end=span.end)
    }
    return (result+sorted).sortedBy{it.start}
}
