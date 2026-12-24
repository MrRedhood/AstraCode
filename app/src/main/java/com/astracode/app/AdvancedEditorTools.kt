package com.astracode.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal data class EditorCursorRange(val start:Int,val end:Int) {
    val length get()=end-start
    fun selection()=TextRange(start,end)
}
internal data class EditorMultiCursor(val source:String,val ranges:List<EditorCursorRange>,val primary:Int)
internal data class EditorMirror(val value:TextFieldValue,val session:EditorMultiCursor)
internal object MultiCursorEditing {
    const val LIMIT=20
    private const val MAX_TEXT=160000
    private fun id(c:Char)=c=='_'||c.isLetterOrDigit()
    private fun requireRanges(text:String,ranges:List<EditorCursorRange>) {
        require(text.length<=MAX_TEXT && ranges.size in 2..LIMIT)
        require(ranges.all{it.start in 0..text.length && it.end in it.start..text.length &&
            !splitsSurrogatePair(text,it.start)&&!splitsSurrogatePair(text,it.end)})
        require(ranges.zipWithNext().all{(a,b)->a.end<=b.start && a.start!=b.start}){"Overlapping cursors"}
    }
    fun occurrences(value:TextFieldValue):EditorMultiCursor {
        var a=value.selection.min;var b=value.selection.max
        val text=value.text
        if(a==b){
            while(a>0 && id(text[a-1]))a--
            while(b<text.length && id(text[b]))b++
        }
        require(a<b && text.substring(a,b).all(::id)){"Select one identifier"}
        val search=text.substring(a,b)
        val result=mutableListOf<EditorCursorRange>()
        var at=0
        while(at<=text.length-search.length){
            val match=text.indexOf(search,at);if(match<0)break
            if((match==0 || !id(text[match-1])) && (match+search.length==text.length || !id(text[match+search.length]))) {
                result+=EditorCursorRange(match,match+search.length)
                require(result.size<=LIMIT){"More than 20 matches; narrow your selection"}
            }
            at=match+search.length
        }
        requireRanges(text,result)
        val primary=result.indexOfFirst{it.start==a&&it.end==b}
        require(primary>=0){"Select a complete identifier"}
        return EditorMultiCursor(text,result,primary)
    }
    /** UTF-16 columns, no tabs, no split surrogate pairs, no padding short lines. */
    fun column(value:TextFieldValue):EditorMultiCursor {
        val text=value.text
        require('\r' !in text){"Column mode uses LF lines"}
        val starts=mutableListOf(0)
        text.forEachIndexed{i,c->if(c=='\n')starts+=i+1}
        fun row(offset:Int):Int {val hit=starts.binarySearch(offset);return if(hit>=0)hit else -hit-2}
        val rowA=row(value.selection.start); val rowB=row(value.selection.end)
        require(rowA!=rowB){"Select across at least two lines"}
        val colA=value.selection.start-starts[rowA];val colB=value.selection.end-starts[rowB]
        val top=minOf(rowA,rowB);val last=maxOf(rowA,rowB)
        require(last-top+1<=LIMIT)
        val ranges=(top..last).map { r ->
            val end=if(r<starts.lastIndex)starts[r+1]-1 else text.length
            val line=text.substring(starts[r],end)
            require('\t' !in line && maxOf(colA,colB)<=line.length){"A selected line is short or has a tab"}
            EditorCursorRange(starts[r]+minOf(colA,colB),starts[r]+maxOf(colA,colB))
        }
        requireRanges(text,ranges)
        return EditorMultiCursor(text,ranges,rowB-top)
    }
    fun mirror(old:TextFieldValue,next:TextFieldValue,session:EditorMultiCursor):EditorMirror? {
        if(old.text!=session.source || next.composition!=null || old.composition!=null)return null
        val primary=session.ranges.getOrNull(session.primary)?:return null
        if(old.selection.min!=primary.start || old.selection.max!=primary.end || next.text==old.text)return null
        val text=old.text
        var startDelta=0;var endDelta=0
        val replacement:String
        val selectedEnd:Boolean
        if(primary.length>0){
            val middleEnd=next.text.length-text.length+primary.end
            if(middleEnd<primary.start||middleEnd>next.text.length||
                !next.text.startsWith(text.substring(0,primary.start))||
                !next.text.endsWith(text.substring(primary.end)))return null
            replacement=next.text.substring(primary.start,middleEnd);selectedEnd=true
        }else{
            val edit=minimalEditorTextEdit(text,next.text)?:return null
            if(edit.start>primary.start||edit.end<primary.end||edit.end-edit.start>2)return null
            startDelta=edit.start-primary.start;endDelta=edit.end-primary.end
            replacement=edit.replacement;selectedEnd=false
        }
        val edits=session.ranges.map {
            if(selectedEnd)it else EditorCursorRange(it.start+startDelta,it.end+endDelta)
        }
        requireRanges(text,edits)
        val projected=text.length.toLong()+edits.sumOf{replacement.length.toLong()-it.length}
        require(projected in 0..MAX_TEXT.toLong()){"Multi-cursor output exceeds limit"}
        val output=StringBuilder(text)
        edits.asReversed().forEach{output.replace(it.start,it.end,replacement)}
        var delta=0
        val positions=edits.map{r->
            val p=r.start+delta+replacement.length
            delta+=replacement.length-r.length
            EditorCursorRange(p,p)
        }
        val result=output.toString()
        requireRanges(result,positions)
        val nextSession=EditorMultiCursor(result,positions,session.primary)
        return EditorMirror(TextFieldValue(result,nextSession.ranges[session.primary].selection()),nextSession)
    }
}
internal data class EditorPlaceholderSession(val source:String,val ranges:List<EditorCursorRange>,val active:Int,val mirrors:Map<Int,List<EditorCursorRange>> = emptyMap())
internal data class EditorTemplateResult(val value:TextFieldValue,val session:EditorPlaceholderSession)
internal object EditorAdvancedText {
    fun surround(value:TextFieldValue,left:String,right:String):TextFieldValue {
        val a=value.selection.min;val b=value.selection.max
        require(!splitsSurrogatePair(value.text,a)&&!splitsSurrogatePair(value.text,b))
        val result=value.text.replaceRange(a,b,left+value.text.substring(a,b)+right)
        return TextFieldValue(result,TextRange(a+left.length,b+left.length))
    }
    fun move(value:TextFieldValue,dx:Int,dy:Int):TextFieldValue {
        val text=value.text
        var at=value.selection.end
        if(dy!=0){
            val start=if(at==0)0 else text.lastIndexOf('\n',at-1)+1
            val column=at-start
            val targetStart=if(dy<0){
                if(start==0)return value
                if(start==1)0 else text.lastIndexOf('\n',start-2)+1
            }else{
                val end=text.indexOf('\n',at)
                if(end<0)return value
                end+1
            }
            val targetEnd=text.indexOf('\n',targetStart).let{if(it<0)text.length else it}
            at=(targetStart+column).coerceAtMost(targetEnd)
            if(splitsSurrogatePair(text,at))at--
        }else if(dx<0&&at>0){at--;if(splitsSurrogatePair(text,at))at--}
        else if(dx>0&&at<text.length){at++;if(splitsSurrogatePair(text,at))at++}
        return value.copy(selection=TextRange(at),composition=null)
    }
    fun smartSelection(path:String,value:TextFieldValue):TextFieldValue {
        if(value.text.length>32000 || !LocalStructure.supported(path))return value
        val tree=LocalStructure.parse(path,value.text)
        if(!tree.valid)return value
        val a=value.selection.min;val b=value.selection.max
        val token=tree.tokens.firstOrNull{a>=it.start && b<=it.end && (a>it.start||b<it.end)}
        val options=buildList {
            if(token!=null)add(EditorCursorRange(token.start,token.end))
            tree.nodes.filter{it.start<=a&&it.end>=b&&(it.start<a||it.end>b)}.forEach{add(EditorCursorRange(it.start,it.end))}
        }
        val enclosing=options.minByOrNull{it.length}?:return value
        return value.copy(selection=enclosing.selection(),composition=null)
    }
    fun template(value:TextFieldValue,path:String):EditorTemplateResult {
        val kotlin=path.substringAfterLast('.') in setOf("kt","kts")
        val js=path.substringAfterLast('.') in setOf("js","mjs","cjs","ts")
        require(kotlin||js){"Function template supports Kotlin and JavaScript/TypeScript"}
        val template=if(kotlin)"fun functionName(parameter: String) {\n    // body\n}" else "function functionName(parameter) {\n    // body\n}"
        val at=value.selection.min
        val text=value.text.replaceRange(at,value.selection.max,template)
        val ranges=listOf("functionName","parameter","// body").map{marker->
            val offset=template.indexOf(marker)+at
            EditorCursorRange(offset,offset+marker.length)
        }
        return EditorTemplateResult(TextFieldValue(text,ranges.first().selection()),EditorPlaceholderSession(text,ranges,0))
    }
    fun fromSnippet(value:TextFieldValue,snippet:com.astracode.connectors.Snippet):EditorTemplateResult {
        val at=value.selection.min
        val expanded=snippet.expandSlots(value.text.substring(at,value.selection.max))
        val source=value.text.replaceRange(at,value.selection.max,expanded.text)
        require(source.length<=160000)
        val all=expanded.slots.map{slot->slot.ranges.map{range->EditorCursorRange(at+range.first,at+range.last+1)}}
        val primary=all.map{it.first()}
        val mirrors=all.mapIndexedNotNull{index,ranges->ranges.drop(1).takeIf{it.isNotEmpty()}?.let{index to it}}.toMap()
        val ordered=all.flatten().sortedBy{it.start}
        // Multiple zero-width fields at same position need a different linked-edit model.
        require(ordered.zipWithNext().all{(a,b)->a.end<=b.start&&a.start!=b.start}){"Adjacent empty placeholders use the basic snippet editor"}
        return EditorTemplateResult(TextFieldValue(source,primary.first().selection()),
            EditorPlaceholderSession(source,primary,0,mirrors))
    }
    fun surroundBlock(value:TextFieldValue,path:String,kind:String):EditorTemplateResult {
        val source=value.text
        require('\r' !in source&&!value.selection.collapsed)
        val first=value.selection.min;val last=value.selection.max
        require(first==0||source[first-1]=='\n'){"Select complete source lines"}
        require(last==source.length||source[last]=='\n'||source[last-1]=='\n'){"Select complete source lines"}
        val selected=source.substring(first,last);val trailing=selected.endsWith('\n')
        val clean=selected.removeSuffix("\n")
        val indent=clean.lineSequence().filter{it.isNotBlank()}.minOfOrNull{it.takeWhile{c->c==' '}.length}?:0
        require(clean.lineSequence().none{it.takeWhile{c->c==' '||c=='\t'}.contains('\t')}){"Use space-indented source for block wraps"}
        val pad=" ".repeat(indent)
        val nested=clean.lines().joinToString("\n"){if(it.isBlank())it else "    "+it}
        val ext=path.substringAfterLast('.')
        val py=ext=="py"
        require(py||ext in setOf("kt","kts","java","js","mjs","cjs","ts")){"Block wraps support Python and common brace languages"}
        val kotlin=ext in setOf("kt","kts")
        val java=ext=="java"
        val marker=when(kind){"if"->"condition";"loop"->"items";else->"handleError"}
        val open=when(kind){
            "if"->if(py)"if condition:" else "if (condition) {"
            "loop"->when{py->"for item in items:";kotlin->"for (item in items) {";java->"for (Object item : items) {";else->"for (const item of items) {"}
            "try"->if(py)"try:" else "try {"
            else->error("Unsupported wrapper")
        }
        val close=when{
            kind=="try"&&py->"\n"+pad+"except Exception as error:\n"+pad+"    handleError"
            kind=="try"&&kotlin->"\n"+pad+"} catch (error: Exception) {\n"+pad+"    handleError\n"+pad+"}"
            kind=="try"&&java->"\n"+pad+"} catch (Exception error) {\n"+pad+"    handleError;\n"+pad+"}"
            kind=="try"->"\n"+pad+"} catch (error) {\n"+pad+"    handleError;\n"+pad+"}"
            py->""
            else->"\n"+pad+"}"
        }
        val wrapped=pad+open+"\n"+nested+close+(if(trailing)"\n" else "")
        val relative=if(kind=="try")wrapped.lastIndexOf(marker) else wrapped.indexOf(marker)
        val output=source.replaceRange(first,last,wrapped)
        require(output.length<=160000)
        val range=EditorCursorRange(first+relative,first+relative+marker.length)
        return EditorTemplateResult(TextFieldValue(output,range.selection()),EditorPlaceholderSession(output,listOf(range),0))
    }
    fun mirrorPlaceholder(old:TextFieldValue,next:TextFieldValue,state:EditorPlaceholderSession):Pair<TextFieldValue,EditorPlaceholderSession>?{
        if(old.text!=state.source||next.composition!=null)return null
        val edit=minimalEditorTextEdit(old.text,next.text)?:return null
        val current=state.ranges[state.active]
        if(edit.start<current.start||edit.end>current.end)return null
        val siblings=state.mirrors[state.active].orEmpty()
        val linked=(listOf(current)+siblings).sortedBy{it.start}
        val source=old.text
        val expected=source.substring(current.start,current.end)
        require(linked.all{source.substring(it.start,it.end)==expected})
        val delta=edit.replacement.length-(edit.end-edit.start)
        val edits=linked.map{
            val a=it.start+(edit.start-current.start);val b=it.start+(edit.end-current.start)
            require(!splitsSurrogatePair(source,a)&&!splitsSurrogatePair(source,b))
            EditorCursorRange(a,b)
        }
        val projected=source.length+delta*edits.size;require(projected in 0..160000)
        val output=StringBuilder(source)
        edits.asReversed().forEach{output.replace(it.start,it.end,edit.replacement)}
        fun shifted(range:EditorCursorRange):EditorCursorRange{
            val own=linked.indexOf(range)
            val preceding=edits.withIndex().count{(index,other)->index!=own&&other.end<=range.start}
            val shift=preceding*delta
            return EditorCursorRange(range.start+shift,range.end+shift+(if(own>=0)delta else 0))
        }
        val sourceNext=output.toString()
        val ranges=state.ranges.map(::shifted)
        val mirrors=state.mirrors.mapValues{(_,list)->list.map(::shifted)}
        val primaryShift=ranges[state.active].start-current.start
        val caret=TextRange((next.selection.start+primaryShift).coerceIn(0,sourceNext.length),
            (next.selection.end+primaryShift).coerceIn(0,sourceNext.length))
        return TextFieldValue(sourceNext,caret) to EditorPlaceholderSession(sourceNext,ranges,state.active,mirrors)
    }
    fun updatePlaceholder(old:TextFieldValue,next:TextFieldValue,state:EditorPlaceholderSession):EditorPlaceholderSession? {
        if(old.text!=state.source)return null
        val current=state.ranges[state.active]
        if(next.text==old.text){
            return state.takeIf{next.selection.min>=current.start&&next.selection.max<=current.end}
        }
        val edit=minimalEditorTextEdit(old.text,next.text)?:return null
        if(edit.start<current.start||edit.end>current.end)return null
        return mirrorPlaceholder(old,next,state)?.second
    }
}
internal data class EditorMacroStep(val relativeStart:Int,val relativeEnd:Int,val expected:String,val replacement:String,val nextCaret:Int)
internal fun captureMacroStep(old:TextFieldValue,next:TextFieldValue):EditorMacroStep? {
    val edit=minimalEditorTextEdit(old.text,next.text)?:return null
    return EditorMacroStep(edit.start-old.selection.end,edit.end-old.selection.end,old.text.substring(edit.start,edit.end),
        edit.replacement,next.selection.end-old.selection.end)
}
internal fun replayMacro(value:TextFieldValue,steps:List<EditorMacroStep>):TextFieldValue {
    require(steps.size in 1..32)
    var text=value.text;var caret=value.selection.end
    for(step in steps){
        val start=caret+step.relativeStart;val end=caret+step.relativeEnd
        require(start in 0..text.length && end in start..text.length &&
            !splitsSurrogatePair(text,start)&&!splitsSurrogatePair(text,end)&&text.substring(start,end)==step.expected){"Recorded edit no longer matches source"}
        text=text.replaceRange(start,end,step.replacement)
        require(text.length<=160000)
        caret+=step.nextCaret;require(caret in 0..text.length&&!splitsSurrogatePair(text,caret))
    }
    return TextFieldValue(text,TextRange(caret))
}
internal class AdvancedEditorSession {
    var multi by mutableStateOf<EditorMultiCursor?>(null);private set
    var placeholders by mutableStateOf<EditorPlaceholderSession?>(null);private set
    var palette by mutableStateOf(false)
    var recording by mutableStateOf(false);private set
    var macro by mutableStateOf<List<EditorMacroStep>>(emptyList());private set
    private var recordingExpected:TextFieldValue?=null
    fun resetSelections(){multi=null;placeholders=null}
    fun begin(value:TextFieldValue,columns:Boolean,commit:(TextFieldValue)->Boolean){
        val next=if(columns)MultiCursorEditing.column(value) else MultiCursorEditing.occurrences(value)
        if(commit(value.copy(selection=next.ranges[next.primary].selection(),composition=null))){
            placeholders=null;multi=next
        }
    }
    fun insertTemplate(value:TextFieldValue,path:String,commit:(TextFieldValue)->Boolean){
        val next=EditorAdvancedText.template(value,path)
        if(commit(next.value)){multi=null;placeholders=next.session}
    }
    fun insertReusableSnippet(value:TextFieldValue,snippet:com.astracode.connectors.Snippet,commit:(TextFieldValue)->Boolean):Boolean{
        val next=EditorAdvancedText.fromSnippet(value,snippet)
        val accepted=commit(next.value)
        if(accepted){multi=null;placeholders=next.session}
        return accepted
    }
    fun wrapBlock(value:TextFieldValue,path:String,kind:String,commit:(TextFieldValue)->Boolean){
        val next=EditorAdvancedText.surroundBlock(value,path,kind)
        if(commit(next.value)){multi=null;placeholders=next.session}
    }
    fun nextPlaceholder(value:TextFieldValue,commit:(TextFieldValue)->Boolean):Boolean{
        val state=placeholders?:return false
        if(state.source!=value.text||state.active>=state.ranges.lastIndex){placeholders=null;return false}
        val next=state.copy(active=state.active+1)
        if(commit(value.copy(selection=next.ranges[next.active].selection(),composition=null)))placeholders=next
        return true
    }
    fun reconcile(value:TextFieldValue){
        if(recording&&recordingExpected?.let{it.text!=value.text||it.selection!=value.selection}!=false){
            recording=false;recordingExpected=null
        }
        val m=multi
        if(m!=null && (m.source!=value.text || value.selection.min!=m.ranges[m.primary].start ||
            value.selection.max!=m.ranges[m.primary].end))multi=null
        val p=placeholders
        if(p!=null && (p.source!=value.text || value.selection.min<p.ranges[p.active].start ||
            value.selection.max>p.ranges[p.active].end))placeholders=null
    }
    fun input(old:TextFieldValue,next:TextFieldValue,commit:(TextFieldValue)->Boolean,message:(String)->Unit):Boolean{
        if(recording&&recordingExpected?.let{it.text!=old.text||it.selection!=old.selection}!=false){
            recording=false;recordingExpected=null;message("Macro stopped after an external edit or cursor move.")
        }
        val session=multi
        val mirror=try{session?.let{MultiCursorEditing.mirror(old,next,it)}}catch(error:IllegalArgumentException){
            message(error.message?:"Multi-cursor edit refused");return false
        }
        // If the IME needs composition or the selection moves, leave multi-mode
        // before handling an ordinary primary edit.
        if(session!=null && mirror==null && next!=old){multi=null;message("Multi-cursor mode ended; normal editing continues.")}
        val initial=mirror?.value?:next
        val placeholder=placeholders
        val linked=try{if(placeholder!=null&&initial.text!=old.text)EditorAdvancedText.mirrorPlaceholder(old,initial,placeholder) else null}
            catch(error:IllegalArgumentException){message(error.message?:"Linked snippet edit refused");return false}
        val value=linked?.first?:initial
        val updated=linked?.second?:placeholder?.let{EditorAdvancedText.updatePlaceholder(old,value,it)}
        if(recording && old.text==value.text && old.selection!=value.selection){
            recording=false;recordingExpected=null;message("Macro recording stopped at a manual cursor move.")
        }
        val step=if(recording&&old.text!=value.text)captureMacroStep(old,value) else null
        if(!commit(value))return false
        multi=mirror?.session?:multi
        placeholders=updated
        if(step!=null){
            if(macro.size>=32 || macro.sumOf{it.expected.length+it.replacement.length}+step.expected.length+step.replacement.length>8192){
                recording=false;recordingExpected=null;message("Macro stopped at safety limit.")
            }else macro=macro+step
        }
        if(recording)recordingExpected=value
        return true
    }
    fun toggleRecord(value:TextFieldValue){
        if(recording){recording=false;recordingExpected=null}
        else{macro=emptyList();recordingExpected=value;recording=true}
    }
    fun playback(value:TextFieldValue,commit:(TextFieldValue)->Boolean){
        require(!recording){"Stop recording first"}
        val next=replayMacro(value,macro)
        if(commit(next))resetSelections()
    }
}
