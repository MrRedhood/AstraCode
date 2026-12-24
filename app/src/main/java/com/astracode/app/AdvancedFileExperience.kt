package com.astracode.app

import android.content.SharedPreferences
import androidx.compose.runtime.*
import com.astracode.app.storage.WorkspaceSafety
import com.astracode.filesystem.FileEntry
import com.astracode.filesystem.FileEntryType
import com.astracode.filesystem.WorkspaceStorage
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import org.json.JSONObject

internal enum class LocalFileAssociation { DEFAULT, TEXT, PROPERTIES, ARCHIVE, PREVIEW }
internal fun localAssociationKey(name:String)=if(name.endsWith(".tar.gz",true))"tar.gz" else name.substringAfterLast('.',"").lowercase()
internal fun isVirtualArchiveName(name:String)=localAssociationKey(name) in setOf("zip","apk","aab","jar","aar","tar","tar.gz","tgz")
internal fun allowedFileAssociations(name:String)=buildList{
    add(LocalFileAssociation.DEFAULT)
    if(isAiWorkspaceTextFile(name)&&!isSigningMaterial(name))add(LocalFileAssociation.TEXT)
    if(OfflineDocumentPreview.supports(name)&&isAiWorkspaceTextFile(name)&&!isSigningMaterial(name))add(LocalFileAssociation.PREVIEW)
    add(LocalFileAssociation.PROPERTIES)
    if(isVirtualArchiveName(name))add(LocalFileAssociation.ARCHIVE)
}
internal class WorkspaceFileAssociations(private val prefs:SharedPreferences,workspace:String){
    private val key="local-file-associations-"+contentId(workspace.toByteArray()).take(36)
    var choices by mutableStateOf(read())
        private set
    private fun read():Map<String,LocalFileAssociation> =runCatching{
        val text=prefs.getString(key,null)?:return emptyMap()
        require(text.length<=16000)
        val obj=JSONObject(text);require(obj.length()<=80)
        obj.keys().asSequence().associateWith{ext->
            require(ext.matches(Regex("[a-z0-9][a-z0-9.]{0,20}")))
            val action=LocalFileAssociation.valueOf(obj.getString(ext))
            require(action in allowedFileAssociations("sample."+ext))
            action
        }
    }.getOrDefault(emptyMap())
    fun get(name:String):LocalFileAssociation=
        choices[localAssociationKey(name)]?.takeIf{it in allowedFileAssociations(name)}?:LocalFileAssociation.DEFAULT
    fun set(name:String,association:LocalFileAssociation){
        val ext=localAssociationKey(name)
        require(ext.matches(Regex("[a-z0-9][a-z0-9.]{0,20}"))&&association in allowedFileAssociations(name))
        val next=if(association==LocalFileAssociation.DEFAULT)choices-ext else choices+(ext to association)
        require(next.size<=80)
        check(prefs.edit().putString(key,JSONObject(next.mapValues{it.value.name}).toString()).commit()){"Could not save association"}
        choices=next
    }
}
internal data class LocalFileNest(val parent:FileEntry,val companions:List<FileEntry>)
/** Visual grouping only. No filesystem mutation, no hiding without explicit expanded listing. */
internal fun localFileNests(entries:List<FileEntry>):List<LocalFileNest>{
    val files=entries.filter{it.type==FileEntryType.FILE}.associateBy{it.name}
    val assignments=linkedMapOf<String,String>()
    files.keys.sorted().forEach{name->
        val candidates=buildList{
            if(name.endsWith(".map"))add(name.removeSuffix(".map"))
            for(marker in listOf(".test.",".spec.",".min.",".d.")){
                val index=name.lastIndexOf(marker)
                if(index>0)add(name.substring(0,index)+"."+name.substring(index+marker.length))
            }
            if(name.endsWith("Test.kt"))add(name.removeSuffix("Test.kt")+".kt")
            if(name.endsWith(".designer.cs",true))add(name.substring(0,name.length-12)+".cs")
            if(name.endsWith(".js"))add(name.removeSuffix(".js")+".ts")
        }
        candidates.firstOrNull{it!=name&&it in files&&it.length<=name.length+2}?.let{assignments[name]=it}
    }
    // Group only one level; retain any uncertain nested chain as independently visible.
    val safe=assignments.filter{(child,parent)->parent !in assignments&&child !in assignments.values}
    return entries.filter{it.name !in safe}.map{entry->
        LocalFileNest(entry,entries.filter{safe[it.name]==entry.name})
    }
}
internal fun reviewAdvancedBatch(paths:Set<String>,destination:String,kind:String):List<Pair<String,String?>>{
    require(paths.size in 1..24&&kind in setOf("copy","move","delete"))
    val ordered=paths.sorted()
    ordered.forEach{path->
        require(path.isNotBlank()&&WorkspaceSafety.validatePath(path)==path&&!WorkspaceSafety.isReservedPath(path))
        require(ordered.none{other->other!=path&&path.startsWith(other+"/")}){"Select a folder or its children, not both"}
    }
    if(kind=="delete")return ordered.map{it to null}
    require(destination.isBlank()||WorkspaceSafety.validatePath(destination)==destination&&!WorkspaceSafety.isReservedPath(destination))
    val targets=ordered.map{path->
        val dest=if(destination.isBlank())path.substringAfterLast('/') else destination+"/"+path.substringAfterLast('/')
        require(dest!=path&&!dest.startsWith(path+"/")){"Destination overlaps selected path"}
        path to dest
    }
    require(targets.map{it.second!!.lowercase()}.distinct().size==targets.size){"Selected filenames collide in destination"}
    return targets
}

internal data class VirtualArchiveItem(val path:String,val directory:Boolean,val size:Long)
internal data class VirtualArchiveChild(val path:String,val directory:Boolean,val size:Long)
private fun virtualArchivePath(raw:String):String{
    val path=raw.trimEnd('/')
    require(path.length in 1..1024&&!path.startsWith('/')&&'\\' !in path&&path.none(Char::isISOControl)&&':' !in path&&
        path.split('/').size<=64&&path.split('/').none{it.isEmpty()||it=="."||it==".."}&&!WorkspaceSafety.isReservedPath(path)){"Unsafe virtual archive path"}
    return path
}
private fun checkedArchiveItems(items:List<VirtualArchiveItem>):List<VirtualArchiveItem>{
    require(items.size<=10000)
    val index=items.associateBy{it.path}
    require(index.size==items.size){"Duplicate virtual archive path"}
    items.forEach{item->
        val parts=item.path.split('/')
        for(i in 1 until parts.size){
            require(index[parts.take(i).joinToString("/")]?.directory!=false){"Archive path conflicts with a file"}
        }
    }
    return items.sortedBy{it.path}
}
internal fun virtualArchiveChildren(items:List<VirtualArchiveItem>,folder:String):List<VirtualArchiveChild>{
    if(folder.isNotBlank())virtualArchivePath(folder)
    val prefix=if(folder.isBlank())"" else "$folder/"
    return items.filter{it.path.startsWith(prefix)&&it.path!=folder}.map{item->
        val rest=item.path.removePrefix(prefix)
        val first=rest.substringBefore('/')
        val child=prefix+first
        VirtualArchiveChild(child,'/' in rest||item.directory,if('/' in rest||item.directory)0L else item.size)
    }.groupBy{it.path}.values.map{group->group.firstOrNull{it.directory}?:group.first()}.sortedWith(compareByDescending<VirtualArchiveChild>{it.directory}.thenBy{it.path})
}
private fun zipArchiveInventory(file:File,selected:String?=null):Pair<List<VirtualArchiveItem>,ByteArray?> {
    preflightLocalZip(file,10000,8L*1024*1024)
    val items=ArrayList<VirtualArchiveItem>();var bytes:ByteArray?=null
    ZipFile(file).use{zip->
        val entries=zip.entries()
        while(entries.hasMoreElements()){
            val entry=entries.nextElement()
            require(items.size<10000&&entry.size>=0){"Invalid or oversized archive inventory"}
            val path=virtualArchivePath(entry.name)
            items+=VirtualArchiveItem(path,entry.isDirectory,entry.size)
            if(path==selected&&!entry.isDirectory){
                require(bytes==null&&entry.size<=65536){"Text preview exceeds 64 KiB"}
                bytes=ByteArray(entry.size.toInt())
                DataInputStream(zip.getInputStream(entry)).use{input->input.readFully(bytes!!);require(input.read()==-1){"ZIP length mismatch"}}
                verifyLocalZipCrc(entry,requireNotNull(bytes))
            }
        }
    }
    return checkedArchiveItems(items) to bytes
}
private fun tarOctal(bytes:ByteArray,start:Int,length:Int):Long{
    val value=bytes.copyOfRange(start,start+length).toString(Charsets.US_ASCII).trim('\u0000',' ')
    require(value.isNotBlank()&&value.matches(Regex("[0-7]{1,12}"))){"Unsupported TAR numeric field"}
    return value.toLong(8)
}
private fun tarString(bytes:ByteArray,start:Int,length:Int):String {
    val end=(start until start+length).firstOrNull{bytes[it].toInt()==0}?:start+length
    return Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes,start,end-start)).toString()
}
private class VirtualTarInput(private val input:InputStream){
    private val limit=64L*1024*1024
    var total=0L;private set
    private val scratch=ByteArray(8192)
    fun exact(n:Int):ByteArray{
        val result=ByteArray(n);var at=0
        while(at<n){val k=input.read(result,at,n-at);require(k>0){"Truncated TAR"};at+=k;total+=k;require(total<=limit){"Expanded TAR exceeds 64 MiB"}}
        return result
    }
    fun skip(n:Long){require(n>=0&&n<=limit-total){"Expanded TAR exceeds 64 MiB"}
        var left=n;while(left>0){val k=input.read(scratch,0,minOf(left,scratch.size.toLong()).toInt());require(k>0){"Truncated TAR"};left-=k;total+=k}
    }
}
private fun tarArchiveInventory(input:InputStream,selected:String?=null):Pair<List<VirtualArchiveItem>,ByteArray?>{
    val r=VirtualTarInput(input)
    val items=ArrayList<VirtualArchiveItem>();var bytes:ByteArray?=null
    while(true){
        val header=r.exact(512)
        if(header.all{it==0.toByte()}){
            require(r.exact(512).all{it==0.toByte()}){"Invalid TAR terminator"}
            break
        }
        require(items.size<10000)
        val checksum=tarOctal(header,148,8)
        val actual=header.indices.sumOf{if(it in 148..155)32 else header[it].toInt() and 255}
        require(checksum==actual.toLong()){"Invalid TAR checksum"}
        val marker=tarString(header,257,6)
        require(marker.isBlank()||marker.startsWith("ustar")){"Unsupported TAR format"}
        val name=tarString(header,0,100)
        val prefix=if(marker.startsWith("ustar"))tarString(header,345,155)else ""
        val path=virtualArchivePath(if(prefix.isBlank())name else "$prefix/$name")
        val type=header[156].toInt().toChar()
        val size=tarOctal(header,124,12)
        require(type in setOf('\u0000','0','5')){"TAR links, PAX, long names and special entries are unsupported"}
        val directory=type=='5'
        require(!directory||size==0L)
        items+=VirtualArchiveItem(path,directory,size)
        if(path==selected&&!directory){
            require(bytes==null&&size<=65536){"Text preview exceeds 64 KiB"}
            bytes=r.exact(size.toInt())
        }else r.skip(size)
        r.skip((512-size%512)%512)
    }
    return checkedArchiveItems(items) to bytes
}
internal fun inspectVirtualArchive(bytes:ByteArray,name:String,cache:File,selected:String?=null):Pair<List<VirtualArchiveItem>,String?>{
    require(bytes.size in 1..32*1024*1024&&isVirtualArchiveName(name)){"Choose a supported archive up to 32 MiB"}
    if(selected!=null){virtualArchivePath(selected);require(isAiWorkspaceTextFile(selected)&&!isSigningMaterial(selected)){"Only safe text entry preview supported"}}
    val result=when(localAssociationKey(name)){
        "tar"->ByteArrayInputStream(bytes).use{tarArchiveInventory(it,selected)}
        "tgz","tar.gz"->GZIPInputStream(ByteArrayInputStream(bytes)).use{tarArchiveInventory(it,selected)}
        else->{
            val tmp=File.createTempFile("virtual-archive-",".zip",cache)
            try{tmp.writeBytes(bytes);zipArchiveInventory(tmp,selected)}finally{tmp.delete()}
        }
    }
    return result.first to result.second?.let{
        require(!it.any{b->b==0.toByte()}){"Binary entry is not a text preview"}
        cleaned(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(it)).toString())
    }
}
internal data class VirtualArchiveSnapshot(val items:List<VirtualArchiveItem>,val preview:String?,val digest:String)
internal fun readVirtualArchive(storage:WorkspaceStorage,path:String,cache:File,selected:String?=null,expectedDigest:String?=null):VirtualArchiveSnapshot {
    require(WorkspaceSafety.validatePath(path)==path&&!WorkspaceSafety.isReservedPath(path))
    val entry=requireNotNull(findWorkspaceEntry(storage,path)){"Archive no longer exists"}
    require(entry.type==FileEntryType.FILE&&entry.sizeBytes in 1..32L*1024*1024){"Choose a regular archive up to 32 MiB"}
    val data=storage.readBytes(path);require(data.size.toLong()==entry.sizeBytes){"Archive changed during read"}
    val digest=contentId(data)
    require(expectedDigest==null||digest==expectedDigest){"Archive changed; reopen before selecting an entry"}
    val result=inspectVirtualArchive(data,entry.name,cache,selected)
    return VirtualArchiveSnapshot(result.first,result.second,digest)
}
