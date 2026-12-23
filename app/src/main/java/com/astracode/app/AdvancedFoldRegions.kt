package com.astracode.app

internal fun findAdvancedFoldRegions(path:String,text:String):List<CodeFoldRegion>{
    if(path.substringAfterLast('.').lowercase()!="py")return findCodeFoldRegions(text)
    // Ambiguous multiline literals/continuations or tab indentation: use no guessed folds.
    if(text.length>160000 || text.contains("\"\"\"") || text.contains("'''") ||
        text.lineSequence().any{it.endsWith("\\")||it.takeWhile{char->char==' '||char=='\t'}.contains('\t')})return emptyList()
    val lines=text.split('\n')
    val starts=IntArray(lines.size)
    for(i in 1 until lines.size)starts[i]=starts[i-1]+lines[i-1].length+1
    data class Header(val line:Int,val indent:Int,val colon:Int,val label:String)
    val stack=mutableListOf<Header>()
    val output=mutableListOf<CodeFoldRegion>()
    val header=Regex("^(?:async[ \t]+)?(?:def|class|if|elif|else|for|while|try|except|finally|with|match|case)\\b.*:$")
    var lastCode=-1
    fun close(nextIndent:Int){
        while(stack.isNotEmpty() && stack.last().indent>=nextIndent){
            val item=stack.removeAt(stack.lastIndex)
            if(lastCode>item.line){
                val end=starts[lastCode]+lines[lastCode].trimEnd().length-1
                if(end>item.colon) output+=CodeFoldRegion(item.line+1,lastCode+1,item.colon,end,item.label,"indent")
            }
        }
    }
    for(i in lines.indices){
        val raw=lines[i]
        val trimmed=raw.trim()
        if(trimmed.isBlank()||trimmed.startsWith("#"))continue
        val indent=raw.takeWhile{it==' '}.length
        close(indent)
        if(header.matches(trimmed)) {
            require(stack.size<128){"Too deeply nested Python source"}
            stack+=Header(i,indent,starts[i]+raw.lastIndexOf(':'),trimmed.take(36))
        }
        lastCode=i
    }
    close(-1)
    return output.sortedWith(compareBy<CodeFoldRegion>{it.startLine}.thenByDescending{it.endLine})
}
