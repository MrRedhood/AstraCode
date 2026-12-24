package com.astracode.app

import com.astracode.app.storage.WorkspaceSafety
import org.json.JSONObject

internal const val protectedWorkspaceSlot="protected-text-workspace-v1"

internal fun protectedWorkspacePath(path:String):String{
    val safe=WorkspaceSafety.validatePath(path)
    require(safe.length<=200 && safe.split('/').all{it.matches(Regex("[A-Za-z0-9_.+-]{1,100}"))})
    require(!safe.split('/').any{it in setOf(".git",".gradle","node_modules","build")})
    return safe
}
internal class ProtectedTextWorkspace(private val records:ProjectRecords){
    private fun validate(files:Map<String,String>){
        require(files.size<=2000)
        var bytes=0L
        files.forEach{(path,text)->
            require(protectedWorkspacePath(path)==path)
            require(wellFormedProtectedText(text)){"Repair invalid Unicode before saving protected text."}
            val size=text.toByteArray(Charsets.UTF_8).size
            require(size<=524288)
            bytes+=size+path.toByteArray().size
            require(bytes<=4L*1024*1024)
        }
        require(JSONObject(files).toString().toByteArray().size<=8*1024*1024)
        val keys=files.keys
        keys.forEach{path->require(path.split('/').dropLast(1).runningReduce{a,b->"$a/$b"}.none{it in keys}){"File path conflicts with another protected document"}}
    }
    private fun data():Map<String,String>{
        val raw=records.read(protectedWorkspaceSlot)
        if(raw.isEmpty())return raw
        require(raw["@format"]=="astra-protected-text-1")
        return (raw-"@format").also{validate(it)}
    }
    fun leaseSnapshot():Map<String,String>{require(exists());return data()}
    fun replaceFromLease(expected:String,files:Map<String,String>){
        require(protectedLeaseRead(records)!=null)
        check(sourceFingerprint(data())==expected){"Protected original changed"}
        validate(files);records.save(protectedWorkspaceSlot,files+("@format" to "astra-protected-text-1"))
        check(data()==files)
    }
    fun exists()=records.read(protectedWorkspaceSlot).isNotEmpty()
    fun paths()=data().keys.sorted()
    fun create(initial:Map<String,String> = emptyMap()){
        require(!exists()){"A protected workspace already exists."}
        validate(initial);records.save(protectedWorkspaceSlot,initial+("@format" to "astra-protected-text-1"))
    }
    fun read(path:String):String?=data()[protectedWorkspacePath(path)]
    fun save(path:String,expected:String?,text:String?){
        require(exists()&&protectedLeaseRead(records)==null){"Relock the working copy before editing protected originals."}
        val key=protectedWorkspacePath(path)
        val before=data();check(before[key]==expected){"Protected document changed; reopen before saving."}
        val next=if(text==null)before-key else before+(key to text)
        validate(next);records.save(protectedWorkspaceSlot,next+("@format" to "astra-protected-text-1"))
    }
    fun plainExport(folder:String):Map<String,String>{
        require(folder.matches(Regex("[A-Za-z0-9_-]{1,60}")))
        val files=data()
        require(files.isNotEmpty())
        // Explicit export to ordinary workspace files is allowed ONLY for
        // supported eligible text without recognized credentials. Protected
        // contents remain sealed and unchanged if export is refused.
        require(files.all{(path,text)->isAiWorkspaceTextFile(path)&&cleaned(text)==text&&!com.astracode.app.storage.EncryptedProjectBackup.sensitiveBackupPath(path)&&!com.astracode.app.storage.EncryptedProjectBackup.sensitiveBackupBytes(path,text.toByteArray(Charsets.UTF_8))})
        return files.mapKeys{"$folder/"+it.key}
    }
}
