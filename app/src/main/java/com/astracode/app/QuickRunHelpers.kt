package com.astracode.app

import com.astracode.terminal.TerminalOutputStream
import java.io.File

internal const val QUICK_CONSOLE_LIMIT=96*1024

/** UI/history caps use UTF-16 units; retain a complete-code-point prefix or
 * suffix rather than creating a broken character at a truncation boundary. */
internal fun String.terminalTextHead(limit:Int):String{
    require(limit>=0)
    if(length<=limit)return this
    val end=if(limit>0&&this[limit-1].isHighSurrogate()&&this[limit].isLowSurrogate())limit-1 else limit
    return substring(0,end)
}
private fun terminalTailStart(text:CharSequence,limit:Int):Int{
    require(limit>=0)
    val start=(text.length-limit).coerceAtLeast(0)
    return if(start in 1 until text.length&&text[start-1].isHighSurrogate()&&text[start].isLowSurrogate())start+1 else start
}
internal fun String.terminalTextTail(limit:Int):String=substring(terminalTailStart(this,limit))

/** One bounded live output buffer shared by the two actual process-reader threads.
 * Capture order is observed arrival, not a claim of an OS-wide stdout/stderr order.
 * Closing also rejects any late callbacks after the owning command has settled.
 */
internal data class QuickRunOutputDrain(val text:String,val stdoutChars:Long,val stderrChars:Long,val trimmed:Boolean)

internal class QuickRunOutputBuffer(private val limit:Int=QUICK_CONSOLE_LIMIT){
    init{require(limit in 1..QUICK_CONSOLE_LIMIT)}
    private val pending=StringBuilder()
    private var closed=false
    private var stdout=0L
    private var stderr=0L
    private var trimmed=false
    @Synchronized fun append(stream:TerminalOutputStream,text:String){
        if(closed||text.isEmpty())return
        if(stream==TerminalOutputStream.STDOUT)stdout+=text.length else stderr+=text.length
        if(text.length>=limit){
            if(pending.isNotEmpty()||text.length>limit)trimmed=true
            pending.setLength(0)
            pending.append(text.terminalTextTail(limit))
        }else{
            val excess=(pending.length+text.length-limit).coerceAtLeast(0)
            if(excess>0){pending.delete(0,terminalTailStart(pending,pending.length-excess));trimmed=true}
            pending.append(text)
        }
    }
    @Synchronized fun drain():String=pending.toString().also{pending.setLength(0)}
    @Synchronized fun finish():QuickRunOutputDrain{
        closed=true
        return QuickRunOutputDrain(drain(),stdout,stderr,trimmed)
    }
}

/** Only a literal standalone cd can change the next one-shot command's cwd.
 * Shell substitutions, options and compound commands keep normal Bash semantics
 * through the ordinary reviewed runner, and cannot change the app's saved cwd.
 */
internal data class PersistentQuickCd(val path:String,val fromRoot:Boolean=false)

internal fun parsePersistentQuickCd(command:String):PersistentQuickCd?{
    val input=command.trim()
    if(input=="cd")return PersistentQuickCd("",true)
    if(!input.startsWith("cd ")&&!input.startsWith("cd\t"))return null
    var argument=input.substring(2).trim()
    if(argument.any(Char::isISOControl))return null
    var endOfOptions=false
    if(argument=="--")return PersistentQuickCd("",true)
    if(argument.startsWith("-- ")){endOfOptions=true;argument=argument.substring(3).trim()}
    if(argument.isEmpty())return PersistentQuickCd("",true)
    if(argument.first()=='\''||argument.first()=='"'){
        val quote=argument.first()
        if(argument.length<2||argument.last()!=quote)return null
        val literal=argument.substring(1,argument.length-1)
        if(literal.isEmpty()||quote in literal)return null
        // Single quotes are completely literal. Double quotes may invoke shell
        // interpolation/escape rules, so only accept an ordinary literal.
        if(quote=='"'&&literal.any{it=='\\'||it=='$'||it=='`'})return null
        if(!endOfOptions&&literal.startsWith("-"))return null
        return PersistentQuickCd(literal)
    }
    if(!endOfOptions&&argument.startsWith('-'))return null
    val shellSyntax=setOf('\\','$','`','"','\'',';','&','|','<','>','(',')','*','?','[',']','{','}','!','#')
    if(argument.any{it.isWhitespace()||it in shellSyntax})return null
    if(argument=="~")return PersistentQuickCd("",true)
    if(argument.startsWith("~/"))return PersistentQuickCd(argument.substring(2),true)
    if(argument.startsWith("~"))return null
    return PersistentQuickCd(argument)
}

internal fun resolvePersistentQuickCd(root:File,current:File,request:PersistentQuickCd):File?=runCatching{
    val base=root.canonicalFile
    if(!base.isDirectory)return@runCatching null
    fun within(path:File)=path==base||path.path.startsWith(base.path+File.separator)
    val target=when{
        request.fromRoot->File(base,request.path)
        File(request.path).isAbsolute->File(request.path)
        else->{
            val cwd=current.canonicalFile
            if(!cwd.isDirectory||!within(cwd))return@runCatching null
            File(cwd,request.path)
        }
    }.canonicalFile
    target.takeIf{it.isDirectory&&within(it)}
}.getOrNull()
