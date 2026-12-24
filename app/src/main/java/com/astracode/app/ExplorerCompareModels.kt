package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileManagementSystem
import com.astracode.filesystem.WorkspaceStorage
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import org.json.JSONObject

// A local two-file comparison, independent of Git, the current editor buffer,
// and any AI provider. Limit automatic reads and work before constructing a diff.
internal const val EXPLORER_COMPARE_LIMIT=128*1024
internal const val EXPLORER_COMPARE_UNDO_SLOT="explorer-compare-undo-v1"
private const val COMPARE_MAX_LINES=4000
private const val COMPARE_MAX_CELLS=1_500_000
private const val COMPARE_MAX_HUNKS=256
private const val COMPARE_HUNK_LINES=80
private const val COMPARE_LINE_PREVIEW=240

internal enum class ExplorerCompareSide { LEFT, RIGHT }

internal data class ExplorerCompareFile(val path:String,val bytes:ByteArray,val text:String?,val writable:Boolean){
    val hash:String=contentId(bytes)
    init{
        require(explorerSafePath(path)&&bytes.size<=EXPLORER_COMPARE_LIMIT)
        require(!writable||text!=null&&text.toByteArray(Charsets.UTF_8).contentEquals(bytes))
    }
}
internal data class ExplorerLineHunk(
    val id:Int,val leftStart:Int,val rightStart:Int,val left:List<String>,val right:List<String>
){
    val selectable:Boolean get()=left.size+right.size<=COMPARE_HUNK_LINES&&
        (left+right).all{it.length<=COMPARE_LINE_PREVIEW}
}
internal data class ExplorerLineDiff(val left:List<String>,val right:List<String>,val hunks:List<ExplorerLineHunk>,val limited:Boolean)
internal data class ExplorerComparison(val left:ExplorerCompareFile,val right:ExplorerCompareFile,
    val text:ExplorerLineDiff?,val binary:EditorX.BinaryComparison?,val showBinaryBytes:Boolean){
    val identical:Boolean get()=left.bytes.contentEquals(right.bytes)
    fun target(side:ExplorerCompareSide)=if(side==ExplorerCompareSide.LEFT)left else right
    fun source(side:ExplorerCompareSide)=if(side==ExplorerCompareSide.LEFT)right else left
    fun canMerge(side:ExplorerCompareSide)=text!=null&&!text.limited&&!identical&&
        target(side).writable&&source(side).writable
}

/** Refuse redirected paths and read only 128 KiB, even if an external process
 * changes file length between metadata inspection and the read. */
private fun compareBytes(storage:WorkspaceStorage,path:String):ByteArray{
    require(storage is FileManagementSystem){"Compare uses a private file-backed workspace."}
    require(explorerSafePath(path)){"Choose a safe regular workspace file; protected paths are excluded."}
    val root=storage.rootDirectory
    require(root.toFile().canonicalFile==root.toFile().absoluteFile&&!Files.isSymbolicLink(root))
    val target=root.resolve(path).normalize()
    require(target.startsWith(root)&&target!=root)
    fun ensureContained(){
        var resolved=root
        for(part in root.relativize(target)){
            resolved=resolved.resolve(part)
            require(!Files.isSymbolicLink(resolved)){"Linked files are not eligible."}
        }
        require(target.toFile().canonicalFile==target.toFile().absoluteFile)
    }
    fun stat():BasicFileAttributes{
        ensureContained()
        return Files.readAttributes(target,BasicFileAttributes::class.java,LinkOption.NOFOLLOW_LINKS).also{
            require(it.isRegularFile&&it.size() in 0L..EXPLORER_COMPARE_LIMIT.toLong()){"Choose a regular file no larger than 128 KiB."}
        }
    }
    val before=stat()
    val result=java.io.ByteArrayOutputStream(before.size().toInt())
    Files.newInputStream(target,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{stream->
        val chunk=ByteArray(8192)
        while(true){
            if(Thread.currentThread().isInterrupted)throw InterruptedException("Comparison stopped.")
            val count=stream.read(chunk)
            if(count<0)break
            if(count==0)continue
            require(result.size()+count<=EXPLORER_COMPARE_LIMIT){"File grew above comparison budget."}
            result.write(chunk,0,count)
        }
    }
    val after=stat()
    require(before.size()==after.size()&&after.size()==result.size().toLong()&&
        before.lastModifiedTime()==after.lastModifiedTime()&&before.fileKey()==after.fileKey()){"File changed during comparison. Reload."}
    return result.toByteArray()
}

private fun compareSafeText(bytes:ByteArray):String?{
    // Refuse recognized credential strings even in a binary file with embedded
    // printable fields. This is conservative detection, not a security scan.
    require(bytes.toString(Charsets.ISO_8859_1).let{cleaned(it)==it}){"Recognized sensitive content excluded."}
    val decoded=runCatching{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()}.getOrNull()?:return null
    require(cleaned(decoded)==decoded){"Recognized sensitive content excluded."}
    if(decoded.any{(it.isISOControl()&&it!='\n'&&it!='\r'&&it!='\t')||
        it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})return null
    return decoded
}
private fun readCompareFile(storage:WorkspaceStorage,path:String):ExplorerCompareFile{
    val bytes=compareBytes(storage,path)
    val text=compareSafeText(bytes)
    val writable=text!=null&&!text.startsWith('\uFEFF')&&isAiWorkspaceTextFile(path)&&
        runCatching{projectText(storage,path)==text}.getOrDefault(false)
    return ExplorerCompareFile(path,bytes,text,writable)
}

/** Preserve exact line terminators, empty lines, and the absence of a final
 * newline. A selected line replacement never normalizes untouched content. */
internal fun compareLines(text:String):List<String>{
    if(text.isEmpty())return emptyList()
    val result=mutableListOf<String>();var start=0
    for(i in text.indices)if(text[i]=='\n'){result+=text.substring(start,i+1);start=i+1}
    if(start<text.length)result+=text.substring(start)
    return result
}

/** Exact line LCS over the changed middle only. Bound total cells, hunk count,
 * and line counts; on limit no approximate hunk is eligible for mutation. */
internal fun compareLineDiff(leftText:String,rightText:String):ExplorerLineDiff{
    require(leftText.toByteArray(Charsets.UTF_8).size<=EXPLORER_COMPARE_LIMIT&&rightText.toByteArray(Charsets.UTF_8).size<=EXPLORER_COMPARE_LIMIT)
    val left=compareLines(leftText);val right=compareLines(rightText)
    if(left==right)return ExplorerLineDiff(left,right,emptyList(),false)
    if(left.size>COMPARE_MAX_LINES||right.size>COMPARE_MAX_LINES)return ExplorerLineDiff(left,right,emptyList(),true)
    var prefix=0
    while(prefix<minOf(left.size,right.size)&&left[prefix]==right[prefix])prefix++
    var suffix=0
    while(suffix<minOf(left.size,right.size)-prefix&&left[left.lastIndex-suffix]==right[right.lastIndex-suffix])suffix++
    val n=left.size-prefix-suffix;val m=right.size-prefix-suffix
    val width=m+1
    if((n.toLong()+1)*(m.toLong()+1)>COMPARE_MAX_CELLS)return ExplorerLineDiff(left,right,emptyList(),true)
    val lcs=ShortArray((n+1)*width)
    for(i in n-1 downTo 0){
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Comparison stopped.")
        for(j in m-1 downTo 0){
            val length=if(left[prefix+i]==right[prefix+j])1+lcs[(i+1)*width+j+1].toInt()
                else maxOf(lcs[(i+1)*width+j].toInt(),lcs[i*width+j+1].toInt())
            lcs[i*width+j]=length.toShort()
        }
    }
    var i=0;var j=0
    val hunks=mutableListOf<ExplorerLineHunk>()
    while(i<n||j<m){
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Comparison stopped.")
        if(i<n&&j<m&&left[prefix+i]==right[prefix+j]){i++;j++;continue}
        val a=i;val b=j
        while(i<n||j<m){
            if(i<n&&j<m&&left[prefix+i]==right[prefix+j])break
            if(j==m||(i<n&&lcs[(i+1)*width+j]>=lcs[i*width+j+1]))i++ else j++
        }
        if(hunks.size>=COMPARE_MAX_HUNKS)return ExplorerLineDiff(left,right,hunks,true)
        hunks+=ExplorerLineHunk(hunks.size,prefix+a,prefix+b,left.subList(prefix+a,prefix+i).toList(),right.subList(prefix+b,prefix+j).toList())
    }
    return ExplorerLineDiff(left,right,hunks,false)
}

internal fun prepareExplorerComparison(storage:WorkspaceStorage,leftPath:String,rightPath:String):ExplorerComparison{
    require(leftPath!=rightPath){"Choose two different files."}
    val left=readCompareFile(storage,leftPath);val right=readCompareFile(storage,rightPath)
    val text=if(left.text!=null&&right.text!=null)compareLineDiff(left.text,right.text) else null
    val binary=if(text==null)EditorX.compare(left.bytes,right.bytes) else null
    // Actual byte values are shown only for existing eligible asset types;
    // unknown binaries expose size/hash and positional difference count only.
    val showBytes=binary!=null&&listOf(leftPath,rightPath).all{runCatching{EditorX.bytePath(it)}.isSuccess}
    return ExplorerComparison(left,right,text,binary,showBytes)
}
internal fun comparedMergedText(comparison:ExplorerComparison,target:ExplorerCompareSide,selected:Set<Int>):String{
    require(comparison.canMerge(target)&&selected.isNotEmpty()){"Choose reviewed changes from two eligible UTF-8 files."}
    val diff=requireNotNull(comparison.text)
    require(selected.all{id->diff.hunks.any{it.id==id&&it.selectable}}){"A selected hunk is out of review bounds."}
    val original=if(target==ExplorerCompareSide.LEFT)diff.left else diff.right
    var cursor=0
    val result=buildString{
        for(hunk in diff.hunks){
            if(hunk.id !in selected)continue
            val start=if(target==ExplorerCompareSide.LEFT)hunk.leftStart else hunk.rightStart
            val old=if(target==ExplorerCompareSide.LEFT)hunk.left else hunk.right
            val replacement=if(target==ExplorerCompareSide.LEFT)hunk.right else hunk.left
            require(start>=cursor&&original.subList(start,start+old.size)==old)
            original.subList(cursor,start).forEach{append(it)}
            replacement.forEach{append(it)}
            cursor=start+old.size
        }
        original.subList(cursor,original.size).forEach{append(it)}
    }
    require(result.toByteArray(Charsets.UTF_8).size<=EXPLORER_COMPARE_LIMIT&&cleaned(result)==result){"Merged text is above the byte limit or contains recognized sensitive content."}
    return result
}

internal data class ExplorerCompareUndo(val id:String,val path:String,val before:String,val after:String,val committed:Boolean){
    init{
        require(UUID.fromString(id).toString()==id&&explorerSafePath(path)&&isAiWorkspaceTextFile(path)&&before!=after)
        require(before.toByteArray(Charsets.UTF_8).size<=EXPLORER_COMPARE_LIMIT&&after.toByteArray(Charsets.UTF_8).size<=EXPLORER_COMPARE_LIMIT)
        require(cleaned(before)==before&&cleaned(after)==after)
        require(!before.startsWith('\uFEFF')&&!after.startsWith('\uFEFF'))
    }
    fun record()=mapOf("id" to id,"path" to path,"before" to before,"after" to after,"committed" to committed.toString())
    companion object{
        fun read(rows:Map<String,String>):ExplorerCompareUndo?{
            if(rows.isEmpty())return null
            require(rows.keys==setOf("id","path","before","after","committed"))
            val flag=when(rows.getValue("committed")){"true"->true;"false"->false;else->error("Invalid merge receipt")}
            return ExplorerCompareUndo(rows.getValue("id"),rows.getValue("path"),rows.getValue("before"),rows.getValue("after"),flag)
        }
    }
}
internal fun readExplorerCompareUndo(records:ProjectRecords)=ExplorerCompareUndo.read(records.read(EXPLORER_COMPARE_UNDO_SLOT))
internal enum class ExplorerMergeReceiptState { ORIGINAL, MERGED, CONFLICT, PENDING_RECOVERY, UNREADABLE }
internal fun inspectExplorerCompareUndo(storage:WorkspaceStorage,records:ProjectRecords,undo:ExplorerCompareUndo):ExplorerMergeReceiptState{
    if(records.read("pending").isNotEmpty())return ExplorerMergeReceiptState.PENDING_RECOVERY
    return try{
        val current=compareBytes(storage,undo.path)
        when{
            current.contentEquals(undo.before.toByteArray(Charsets.UTF_8))->ExplorerMergeReceiptState.ORIGINAL
            current.contentEquals(undo.after.toByteArray(Charsets.UTF_8))->ExplorerMergeReceiptState.MERGED
            else->ExplorerMergeReceiptState.CONFLICT
        }
    }catch(_:Exception){ExplorerMergeReceiptState.UNREADABLE}
}
private val compareMutationLock=Any()

/** Reuse the project's existing encrypted pending-revision transaction.
 * The extra receipt retains the exact reverse edit for explicit later Undo;
 * it is never used to recover an in-progress project transaction silently. */
internal fun applyExplorerComparison(storage:WorkspaceStorage,records:ProjectRecords,comparison:ExplorerComparison,
    target:ExplorerCompareSide,selected:Set<Int>,guard:(List<String>)->Unit={}):ExplorerCompareUndo=synchronized(compareMutationLock){
    require(storage is FileManagementSystem)
    val file=comparison.target(target);val source=comparison.source(target)
    val newText=comparedMergedText(comparison,target,selected)
    val oldText=requireNotNull(file.text)
    val paths=listOf(file.path,source.path)
    WorkspaceSafety.withPathLocks(storage,paths){
        require(readExplorerCompareUndo(records)==null){"Review or explicitly clear the previous comparison receipt first."}
        require(records.read("pending").isEmpty()){"Recover the pending project transaction first."}
        guard(paths)
        fun checkReview(){
            require(compareBytes(storage,file.path).contentEquals(file.bytes)&&compareBytes(storage,source.path).contentEquals(source.bytes)){"One of the reviewed files changed. Recompare."}
            require(projectText(storage,file.path)==oldText){"Target is no longer eligible for a source transaction."}
        }
        checkReview()
        val receipt=ExplorerCompareUndo(UUID.randomUUID().toString(),file.path,oldText,newText,false)
        records.save(EXPLORER_COMPARE_UNDO_SLOT,receipt.record())
        checkReview();guard(paths)
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Stopped before merge publication; receipt retained.")
        applyRevisions(storage,records,listOf(Revision(file.path,oldText,newText)))
        require(compareBytes(storage,file.path).contentEquals(newText.toByteArray(Charsets.UTF_8))){"Result not verified; inspect the existing receipt."}
        receipt.copy(committed=true).also{records.save(EXPLORER_COMPARE_UNDO_SLOT,it.record())}
    }
}
internal fun undoExplorerComparison(storage:WorkspaceStorage,records:ProjectRecords,expected:ExplorerCompareUndo,
    guard:(List<String>)->Unit={})=synchronized(compareMutationLock){
    require(storage is FileManagementSystem)
    WorkspaceSafety.withPathLocks(storage,listOf(expected.path)){
        require(readExplorerCompareUndo(records)==expected){"Merge receipt changed; inspect again."}
        require(inspectExplorerCompareUndo(storage,records,expected)==ExplorerMergeReceiptState.MERGED){"Current bytes differ or another transaction needs recovery; nothing overwritten."}
        guard(listOf(expected.path))
        require(projectText(storage,expected.path)==expected.after){"Target changed after review."}
        if(Thread.currentThread().isInterrupted)throw InterruptedException("Stopped before undo publication.")
        applyRevisions(storage,records,listOf(Revision(expected.path,expected.after,expected.before)))
        require(compareBytes(storage,expected.path).contentEquals(expected.before.toByteArray(Charsets.UTF_8))){"Undo not verified; receipt retained."}
        records.save(EXPLORER_COMPARE_UNDO_SLOT,emptyMap())
    }
}
internal fun clearExplorerComparisonReceipt(records:ProjectRecords,expected:ExplorerCompareUndo)=synchronized(compareMutationLock){
    require(readExplorerCompareUndo(records)==expected){"Merge receipt changed; inspect again."}
    require(records.read("pending").isEmpty()){"Resolve pending project transaction before clearing undo receipt."}
    records.save(EXPLORER_COMPARE_UNDO_SLOT,emptyMap())
}
