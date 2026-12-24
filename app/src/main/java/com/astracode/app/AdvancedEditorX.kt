package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale
import java.util.regex.Pattern

internal object EditorX {
    const val MAX_BYTES=512*1024
    private val binaryExtensions=setOf("bin","dat","png","jpg","jpeg","gif","webp","bmp","ico","wav","ogg","ttf","otf")
    val encodings=listOf("UTF-8","UTF-16LE","UTF-16BE","ISO-8859-1","windows-1252")

    fun bytePath(path:String,encoding:Boolean=false):String {
        val safe=WorkspaceSafety.validatePath(path)
        require(safe.length<=300 && safe.none(Char::isISOControl) && safe==cleaned(safe))
        require(safe.split('/').none{it.startsWith('.') || it.lowercase() in setOf("secrets","credentials","node_modules","build","vendor","dist")})
        require(!isSigningMaterial(safe)&& (if(encoding) isAiWorkspaceTextFile(safe) else safe.substringAfterLast('.').lowercase() in binaryExtensions)){
            "Choose an eligible private data/asset file; signing material, executable packages and generated/hidden files are excluded."
        }
        return safe
    }
    fun readBytes(storage:WorkspaceStorage,path:String,encoding:Boolean=false):ByteArray {
        require(storage is FileManagementSystem){"Use a private local project"}
        val safe=bytePath(path,encoding)
        require((findWorkspaceEntry(storage,safe)?.sizeBytes ?: -1L) in 0L..MAX_BYTES.toLong()){"File must exist and be no larger than 512 KiB"}
        return storage.readBytes(safe).also{require(it.size<=MAX_BYTES)}
    }
    fun hex(bytes:ByteArray)=bytes.joinToString(" "){String.format(Locale.ROOT,"%02X",it.toInt() and 255)}
    data class HexRow(val offset:Int,val bytes:ByteArray,val ascii:String)
    fun hexRows(bytes:ByteArray,offset:Int,rows:Int=16):List<HexRow>{
        require(bytes.size<=MAX_BYTES && offset in 0..bytes.size && rows in 1..64)
        val end=minOf(bytes.size,offset+rows*16)
        return (offset until end step 16).map{i->
            val row=bytes.copyOfRange(i,minOf(i+16,end))
            HexRow(i,row,row.map{val n=it.toInt() and 255;if(n in 32..126)n.toChar() else '·'}.joinToString(""))
        }
    }
    fun parseHex(input:String):ByteArray{
        val text=input.filterNot(Char::isWhitespace)
        require(text.length in 2..512&&text.length%2==0&&text.all{it in '0'..'9'||it.lowercaseChar() in 'a'..'f'}){"Enter 1–256 complete hexadecimal bytes"}
        return ByteArray(text.length/2){text.substring(it*2,it*2+2).toInt(16).toByte()}
    }
    fun patch(bytes:ByteArray,start:Int,replacement:ByteArray):ByteArray{
        require(bytes.size<=MAX_BYTES&&start>=0&&replacement.size in 1..256&&start<=bytes.size-replacement.size){"Patch must overwrite an existing byte range"}
        return bytes.copyOf().also{replacement.copyInto(it,start)}
    }
    data class ByteDifference(val offset:Int,val left:Int?,val right:Int?)
    data class BinaryComparison(val count:Int,val firstDifferences:List<ByteDifference>)
    fun compare(left:ByteArray,right:ByteArray):BinaryComparison{
        require(maxOf(left.size,right.size)<=MAX_BYTES)
        var count=0
        val result=mutableListOf<ByteDifference>()
        for(i in 0 until maxOf(left.size,right.size)){
            val a=left.getOrNull(i)?.toInt()?.and(255);val b=right.getOrNull(i)?.toInt()?.and(255)
            if(a!=b){count++;if(result.size<256)result+=ByteDifference(i,a,b)}
        }
        return BinaryComparison(count,result)
    }
    private fun charset(name:String):Charset{
        require(name in encodings);return Charset.forName(name)
    }
    fun decode(bytes:ByteArray,name:String):String{
        require(bytes.size<=MAX_BYTES)
        return charset(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
    }
    fun encode(text:String,name:String):ByteArray{
        require(text.length<=MAX_BYTES)
        val buffer=charset(name).newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .encode(CharBuffer.wrap(text))
        require(buffer.remaining()<=MAX_BYTES)
        return ByteArray(buffer.remaining()).also{buffer.get(it)}
    }
    fun convert(bytes:ByteArray,from:String,to:String):ByteArray{
        val text=decode(bytes,from)
        require(text==cleaned(text)){"Recognized sensitive text is excluded"}
        require(encode(text,from).contentEquals(bytes)){"Original encoding is not exactly reversible"}
        return encode(text,to).also{require(decode(it,to)==text)}
    }
    data class UnicodeIssue(val offset:Int,val codePoint:Int,val name:String,val kind:String)
    fun unicodeIssues(source:String):List<UnicodeIssue>{
        require(source.length<=MAX_BYTES)
        val issues=mutableListOf<UnicodeIssue>()
        var i=0
        while(i<source.length&&issues.size<500){
            val cp=source.codePointAt(i);val type=Character.getType(cp)
            val kind=when{
                cp in 0xD800..0xDFFF->"Unpaired surrogate"
                cp in 0x202A..0x202E || cp in 0x2066..0x2069->"Bidirectional control"
                type==Character.FORMAT.toInt()->"Invisible format character"
                Character.isISOControl(cp)&&cp !in setOf(9,10,13)->"Control"
                cp==0xFFFD->"Replacement character"
                type==Character.SPACE_SEPARATOR.toInt()&&cp!=32->"Non-standard space"
                type==Character.NON_SPACING_MARK.toInt()||type==Character.COMBINING_SPACING_MARK.toInt()->"Combining mark"
                cp>127->"Non-ASCII"
                else->null
            }
            if(kind!=null)issues+=UnicodeIssue(i,cp,runCatching{Character.getName(cp)}.getOrNull()?:"Unknown code point",kind)
            i+=Character.charCount(cp)
        }
        return issues
    }

    data class RegexHit(val start:Int,val end:Int,val match:String)
    // Small, deliberately conservative playground subset. No lookaround,
    // backreferences, alternation or repeated groups; at most two unbounded
    // repetitions. This avoids relying on regex CharSequence callbacks on Android ICU.
    fun regexHits(expression:String,text:String,ignoreCase:Boolean):List<RegexHit>{
        require(expression.length in 1..160&&text.length<=512)
        require(expression.none{it in "|{}"} && !expression.contains("(?") &&
            !Regex("""\\[1-9]""").containsMatchIn(expression) &&
            !Regex("""\)\s*[+*?]""").containsMatchIn(expression) &&
            expression.count{it=='+'||it=='*'}<=2){"Playground supports simple patterns, character classes and unquantified groups; complex or repeated groups are refused"}
        val regex=Pattern.compile(expression,if(ignoreCase)Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0)
        val result=mutableListOf<RegexHit>()
        try{
            val matcher=regex.matcher(text)
            while(matcher.find()&&result.size<512){
                require(!splitsSurrogatePair(text,matcher.start())&&!splitsSurrogatePair(text,matcher.end()))
                result+=RegexHit(matcher.start(),matcher.end(),matcher.group().take(160))
            }
        }catch(_:StackOverflowError){throw IllegalArgumentException("Pattern exceeds local evaluation limits")}
        return result
    }

    data class JsonTreeRow(val path:List<String>,val kind:String,val display:String){
        val label get()=if(path.isEmpty())"root" else path.last()
    }
    fun jsonRows(source:String):List<JsonTreeRow>{
        val rows=mutableListOf<JsonTreeRow>()
        fun visit(path:List<String>,value:Any?){
            if(rows.size>=300)return
            when(value){
                is Map<*,*>->{rows+=JsonTreeRow(path,"object","${value.size} fields");value.forEach{(k,v)->visit(path+ k.toString(),v)}}
                is List<*>->{rows+=JsonTreeRow(path,"array","${value.size} items");value.forEachIndexed{i,v->visit(path+i.toString(),v)}}
                null->rows+=JsonTreeRow(path,"null","null")
                else->rows+=JsonTreeRow(path,if(value is String)"string" else if(value is Boolean)"boolean" else "number",value.toString().take(160))
            }
        }
        visit(emptyList(),ContractJson(source,MAX_BYTES).parse())
        return rows
    }
    private fun jsonWrite(value:Any?,depth:Int=0):String = when(value){
        is Map<*,*> -> if(value.isEmpty())"{}" else value.entries.joinToString(",\n","{\n","\n"+"  ".repeat(depth)+"}"){
            "  ".repeat(depth+1)+org.json.JSONObject.quote(it.key.toString())+": "+jsonWrite(it.value,depth+1)
        }
        is List<*> -> if(value.isEmpty())"[]" else value.joinToString(",\n","[\n","\n"+"  ".repeat(depth)+"]"){
            "  ".repeat(depth+1)+jsonWrite(it,depth+1)
        }
        is String -> org.json.JSONObject.quote(value)
        null -> "null"
        else -> value.toString()
    }
    fun jsonEdit(source:String,path:List<String>,operation:String,key:String,value:String):String{
        val root=ContractJson(source,MAX_BYTES).parse()
        require(operation in setOf("Replace","Remove","Add field","Append item"))
        val next=if(operation=="Remove")null else ContractJson(value,MAX_BYTES).parse()
        require(operation!="Remove"||path.isNotEmpty()){"The root cannot be removed"}
        fun update(current:Any?,depth:Int):Any?{
            if(depth==path.size){
                return when(operation){
                    "Replace"->next
                    "Add field"->{
                        require(current is Map<*,*>&&key.isNotBlank()&&key.length<=240&&key !in current)
                        val map=linkedMapOf<Any?,Any?>();map.putAll(current);map[key]=next;map
                    }
                    "Append item"->{require(current is List<*>);current+listOf(next)}
                    else->error("Invalid remove")
                }
            }
            val part=path[depth]
            val remove=operation=="Remove"&&depth==path.lastIndex
            return when(current){
                is Map<*,*>->{
                    require(current.containsKey(part))
                    val map=linkedMapOf<Any?,Any?>();map.putAll(current)
                    if(remove)map.remove(part)else map[part]=update(current[part],depth+1)
                    map
                }
                is List<*>->{
                    val index=requireNotNull(part.toIntOrNull());require(index in current.indices)
                    current.toMutableList().also{if(remove)it.removeAt(index) else it[index]=update(current[index],depth+1)}
                }
                else->error("Selected JSON node no longer exists")
            }
        }
        return (jsonWrite(update(root,0))+"\n").also{
            require(it.toByteArray().size<=MAX_BYTES&&cleaned(it)==it);ContractJson(it,MAX_BYTES).parse()
        }
    }

    data class ConfigReport(val supported:Boolean,val findings:List<String>,val entries:Int)
    // A strict subset, not a permissive full YAML/TOML parser. Unsupported
    // constructs (anchors, block scalars, flow maps, inline tables, etc.) explicitly return unsupported.
    fun configValidate(kind:String,source:String):ConfigReport{
        require(kind in setOf("YAML","TOML")&&source.length<=65536)
        val findings=mutableListOf<String>()
        val keys=mutableSetOf<String>();val stack=mutableListOf<Pair<Int,String>>()
        var section="";var supported=true;var entries=0
        val declaredSections=mutableSetOf<String>()
        fun invalid(line:Int,message:String){if(findings.size<100)findings+="Line $line · $message"}
        fun unknown(line:Int){supported=false;invalid(line,"Unsupported syntax; use a full parser")}
        for((index,raw) in source.lines().withIndex()){
            val number=index+1
            if(raw.isBlank()||raw.trimStart().startsWith("#"))continue
            if('\t' in raw||raw.length>2000){unknown(number);continue}
            val line=raw.trim()
            if(kind=="TOML"&&line.startsWith("[")){
                if(!line.matches(Regex("""\[[A-Za-z0-9_-]+(?:\.[A-Za-z0-9_-]+)*\]"""))){unknown(number);continue}
                section=line.substring(1,line.length-1)
                if(!declaredSections.add(section)||keys.any{section==it||section.startsWith(it+".")})invalid(number,"Duplicate table or scalar/table conflict")
                continue
            }
            if(kind=="YAML"&&line.startsWith("-")){unknown(number);continue}
            val match=if(kind=="YAML")Regex("""([A-Za-z0-9_-]+):(?: +(.+))?""").matchEntire(line)
                else Regex("""([A-Za-z0-9_-]+)\s*=\s*(.+)""").matchEntire(line)
            if(match==null){unknown(number);continue}
            val key=match.groupValues[1];val value=match.groupValues[2].trim()
            if(kind=="YAML"){
                val indent=raw.indexOfFirst{it!=' '}
                while(stack.isNotEmpty()&&stack.last().first>=indent)stack.removeAt(stack.lastIndex)
                if(indent!=(stack.lastOrNull()?.first?.plus(2)?:0)){invalid(number,"Expected two spaces per nested map level");continue}
                section=stack.joinToString("."){it.second}
                if(value.isEmpty())stack+=indent to key
            }else if(value.isEmpty()) {invalid(number,"Missing value");continue}
            val field=if(section.isBlank())key else "$section.$key"
            if(!keys.add(field)||kind=="TOML"&&declaredSections.any{it==field||it.startsWith(field+".")})invalid(number,"Duplicate key or scalar/table conflict")
            entries++
            if(value.isEmpty())continue
            if(value.startsWith("\"")){
                val scalar=runCatching{ContractJson(value,2048).parse()}.getOrNull()
                if(scalar !is String)unknown(number)
            }else if(kind=="TOML"){
                if(!value.matches(Regex("""(?:true|false|[+-]?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?)(?:\s+#.*)?""")))unknown(number)
            }else if(!value.matches(Regex("""[A-Za-z0-9_ .+/@-]+(?:\s+#.*)?"""))){unknown(number)}
        }
        return ConfigReport(supported,findings,entries)
    }

    data class StructuralChange(val label:String,val state:String,val beforeLine:Int?,val afterLine:Int?)
    fun structuralDiff(path:String,before:String,after:String):List<StructuralChange>{
        fun declarations(source:String):Map<String,Pair<Int,String>>{
            val tree=LocalStructure.parse(path,source);require(tree.valid){"Unbalanced source: ${tree.notice}"}
            val nodes=tree.nodes.filter{it.name.isNotBlank()&&it.kind in setOf("class","interface","enum","object","record","fun","function","var","val","let","const")}
            require(nodes.size<=1000){"Narrow comparison to at most 1,000 declarations"}
            val counts=mutableMapOf<String,Int>()
            var visits=0
            return nodes.associate{node->
                val label=node.kind+" "+node.name
                val index=(counts[label]?:0)+1;counts[label]=index
                val key=label+" #"+index
                val end=if(node.kind in setOf("var","val","let","const") && node.end-node.start<256)
                    maxOf(node.end,source.indexOf('\n',node.start).let{if(it<0)source.length else it})
                    else node.end
                val found=tree.tokens.binarySearchBy(node.start){it.start}
                val start=if(found<0)-found-1 else found
                val body=buildString {
                    for(i in start until tree.tokens.size){
                        val token=tree.tokens[i];if(token.end>end)break
                        require(++visits<=250000){"Structural comparison exceeds token budget"}
                        if(token.kind!="comment"){append(token.text);append('\u0001')}
                    }
                }
                key to (node.line to contentId(body.toByteArray()))
            }
        }
        val left=declarations(before);val right=declarations(after)
        return (left.keys+right.keys).mapNotNull{key->
            val a=left[key];val b=right[key]
            val state=when{a==null->"Added";b==null->"Removed";a.second!=b.second->"Changed";a.first!=b.first->"Moved";else->null}
            state?.let{StructuralChange(key,it,a?.first,b?.first)}
        }.take(200)
    }
}
internal const val editorXByteJournal="editor-x-byte-transaction-v1"
internal data class EditorXByteEdit(val path:String,val before:ByteArray,val after:ByteArray,val encoding:Boolean){
    init{EditorX.bytePath(path,encoding);require(maxOf(before.size,after.size)<=EditorX.MAX_BYTES&&!before.contentEquals(after))}
    fun record()=mapOf("path" to path,"before" to Base64.getEncoder().encodeToString(before),"after" to Base64.getEncoder().encodeToString(after),"encoding" to encoding.toString())
    companion object{
        fun read(record:Map<String,String>):EditorXByteEdit?{
            if(record.isEmpty())return null
            require(record.keys==setOf("path","before","after","encoding"))
            val encoding=when(record.getValue("encoding")){"true"->true;"false"->false;else->error("Invalid recovery record")}
            fun decode(key:String):ByteArray{val value=record.getValue(key);require(value.length<=700000);return Base64.getDecoder().decode(value)}
            return EditorXByteEdit(record.getValue("path"),decode("before"),decode("after"),encoding)
        }
    }
}
internal fun applyEditorXBytes(storage:WorkspaceStorage,records:ProjectRecords,edit:EditorXByteEdit){
    require(records.read(editorXByteJournal).isEmpty()){"Recover the previous byte transaction first"}
    val current=EditorX.readBytes(storage,edit.path,edit.encoding)
    check(current.contentEquals(edit.before)){"File changed after review; reload"}
    records.save(editorXByteJournal,edit.record())
    check(EditorX.readBytes(storage,edit.path,edit.encoding).contentEquals(edit.before)){"File changed before write; inspect recovery"}
    storage.writeBytes(edit.path,edit.after)
    check(EditorX.readBytes(storage,edit.path,edit.encoding).contentEquals(edit.after)){"Write not verified; inspect recovery"}
    records.save(editorXByteJournal,emptyMap())
}
internal fun recoverEditorXBytes(storage:WorkspaceStorage,records:ProjectRecords,expected:Map<String,String>){
    require(records.read(editorXByteJournal)==expected){"Recovery record changed"}
    val edit=requireNotNull(EditorXByteEdit.read(expected))
    val current=EditorX.readBytes(storage,edit.path,edit.encoding)
    require(current.contentEquals(edit.before)||current.contentEquals(edit.after)){"External bytes conflict; resolve manually before recovery"}
    if(!current.contentEquals(edit.before)){
        storage.writeBytes(edit.path,edit.before)
        check(EditorX.readBytes(storage,edit.path,edit.encoding).contentEquals(edit.before))
    }
    records.save(editorXByteJournal,emptyMap())
}
