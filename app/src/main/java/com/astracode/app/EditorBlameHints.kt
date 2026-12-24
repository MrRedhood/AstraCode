package com.astracode.app

import com.astracode.connectors.GitBlamePage

internal data class EditorBlameHint(val line:Int,val text:String)

/** Presentation only. No virtual label is ever inserted into source storage. */
internal fun editorBlameHints(source:String,page:GitBlamePage):List<EditorBlameHint>{
    if(shouldUseVirtualizedEditor(source.length)||page.lines.size>24||!page.head.matches(Regex("[0-9a-f]{40}")))return emptyList()
    val lineCount=source.count{it=='\n'}+1
    fun safe(value:String,limit:Int)=value.filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.take(limit)
    return page.lines.filter{it.line in 1..lineCount&&it.commit.matches(Regex("[0-9a-f]{40}"))}
        .distinctBy{it.line}.map{row->
            EditorBlameHint(row.line,row.commit.take(8)+" · "+safe(row.author,22)+" · "+safe(row.summary,45))
        }
}
