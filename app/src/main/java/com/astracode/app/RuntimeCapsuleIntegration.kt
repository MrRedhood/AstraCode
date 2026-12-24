package com.astracode.app

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun checkedRuntimePacketHome(context:Context):File{
    val selected=TermuxShell.get(context).home.absoluteFile
    val expected=File(context.filesDir,"terminal/home").absoluteFile
    require(selected==expected&&selected.canonicalFile==selected&&selected.isDirectory){"Runtime home redirects or is unavailable."}
    return selected
}
internal data class RuntimePacketSource(val manifest:RuntimePacketManifest,val files:List<File>)
internal fun prepareRuntimePacket(context:Context,records:ProjectRecords,home:File,abi:String,kind:RuntimePacketKind,
    id:String,version:String,sha:String,checkActive:()->Unit={}):RuntimePacketSource{
    val (receipt,files)=when(kind){
        RuntimePacketKind.APT->{
            val raw=records.read("offline-runtime-packs")[id]?:error("Choose an existing verified APT pack ID")
            val pack=OfflineRuntimePack.decode(raw);require(pack.id==id)
            val root=pocketPrivateDirectory(home,".astracode-offline-packs/"+pack.id,false)
            require(root.isDirectory)
            raw to root.listFiles().orEmpty().toList()
        }
        RuntimePacketKind.WHEEL->{
            val raw=ProjectRecords(context,"astracode-shared-wheel-pool").read("receipts")[id]?:error("Choose an existing verified wheel pool key")
            val pool=WheelPoolReceipt.decode(raw);require(pool.identity.key==id)
            val root=pocketPrivateDirectory(home,".astracode-wheel-pool/"+id,false)
            require(root.isDirectory)
            raw to root.listFiles().orEmpty().toList()
        }
        RuntimePacketKind.GRADLE->{
            val raw=JSONObject().put("version",version).put("sha",sha).toString()
            val exact=runtimeGradleIdentity(raw)
            val dir=pocketPrivateDirectory(home,".astra-gradle/archives",false)
            raw to listOf(File(dir,exact.second+".zip"))
        }
        RuntimePacketKind.SDK->{
            val component=pocketSdkComponents.singleOrNull{it.archiveName==id}?:error("Choose a supported pinned SDK component")
            JSONObject().put("name",component.archiveName).put("sha",component.sha).toString() to listOf(cachedPocketSdkArchive(home,component))
        }
    }
    val manifest=RuntimePacketManifest(kind,abi,receipt,files.sortedBy{it.name}.map{runtimePacketDigest(it,checkActive)})
    verifyRuntimePacketFiles(manifest,files,checkActive)
    return RuntimePacketSource(manifest,files)
}

private fun copyRuntimeFile(source:File,target:File,entry:RuntimePacketEntry,checkActive:()->Unit={}){
    require(target.canonicalFile==target.absoluteFile&&!target.exists()&&!Files.isSymbolicLink(target.toPath()))
    require(source.name==entry.name&&runtimePacketDigest(source,checkActive)==entry)
    Files.newInputStream(source.toPath(),LinkOption.NOFOLLOW_LINKS).use{input->
        Files.newOutputStream(target.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS).use{out->
            val buffer=ByteArray(65536);var count=0L
            while(true){checkActive();val n=input.read(buffer);if(n<0)break;require(n>0&&n<=entry.bytes-count);out.write(buffer,0,n);count+=n}
            require(count==entry.bytes)
        }
    }
    require(runtimePacketDigest(target)==entry)
}
private fun adoptRuntimeDirectory(source:File,target:File,manifest:RuntimePacketManifest,checkActive:()->Unit={}){
    require(target.parentFile!!.isDirectory&&target.canonicalFile==target.absoluteFile)
    if(target.exists()){
        verifyRuntimePacketFiles(manifest,target.listFiles().orEmpty().toList())
        return // identical verified cache, never overwrite an existing one
    }
    require(target.mkdir()){"Cache destination already exists; nothing overwritten."}
    // A failed or interrupted copy stays unregistered. Existing cache paths
    // are never removed here; user can retry only if the complete directory
    // exactly matches the verified manifest.
    for(entry in manifest.files)copyRuntimeFile(File(source,entry.name),File(target,entry.name),entry,checkActive)
    verifyRuntimePacketFiles(manifest,target.listFiles().orEmpty().toList())
}
private fun adoptRuntimeArchive(source:File,target:File,entry:RuntimePacketEntry,checkActive:()->Unit={}){
    require(target.parentFile!!.isDirectory&&target.canonicalFile==target.absoluteFile)
    if(target.exists()){require(runtimePacketDigest(target)==entry){"Different cached archive already occupies this name"};return}
    // Exclusive creation, then SHA read-back; no overwrite or auto-execution.
    copyRuntimeFile(source,target,entry,checkActive)
}

internal suspend fun DevelopmentRun.adoptRuntimePacket(stage:File,manifest:RuntimePacketManifest):String{
    check(!dirty()&&!pending&&latest?.invoke()?.privateProject==true)
    val shell=TermuxShell.get(app);val home=checkedRuntimePacketHome(app)
    require(shell.abi==manifest.abi){"Packet runtime ABI differs from this device. No cache files adopted."}
    withContext(Dispatchers.IO){verifyRuntimePacketFiles(manifest,stage.listFiles().orEmpty().toList())}
    check(gate.review("Adopt authenticated local cache packet?",
        manifest.kind.name+" · "+manifest.abi+" · "+manifest.files.size+" files · "+manifest.total+" bytes\n"+
        "Exact authenticated file hashes and receipt will be checked. APT/Wheel also validate local package-manager or Python compatibility. Cache adoption does not install or run package code. Password authentication proves the packet, not the upstream publisher; trust the source before future installation.","Adopt cache"))
    when(manifest.kind){
        RuntimePacketKind.APT->{
            require(ChatTool.TERMINAL in enabled())
            val pack=OfflineRuntimePack.decode(manifest.receipt)
            val old=withContext(Dispatchers.IO){records.read("offline-runtime-packs")}
            require((old.size<20||pack.id in old)&&(old[pack.id]==null||old[pack.id]==pack.encode())){"Existing pack receipt differs or limit reached."}
            // Reuse the existing exact runtime baseline check and approved
            // no-download simulation after immutable cache files are present.
            val target=withContext(Dispatchers.IO){
                val parent=pocketPrivateDirectory(home,".astracode-offline-packs",true)
                val operation=currentCoroutineContext()
                File(parent,pack.id).also{adoptRuntimeDirectory(stage,it,manifest){operation.ensureActive()}}
            }
            val result=command(offlineInstall(pack,true),privateOutput=true)
            require(result.ok&&parseAptRecipePlan(pack.packages,result.text)==pack.packages){"Cache copied but left inactive: receiving APT baseline/solver differs. No package installed."}
            withContext(Dispatchers.IO){
                verifyRuntimePacketFiles(manifest,target.listFiles().orEmpty().toList())
                val current=records.read("offline-runtime-packs")
                require((current.size<20||pack.id in current)&&(current[pack.id]==null||current[pack.id]==pack.encode()))
                records.save("offline-runtime-packs",current+(pack.id to pack.encode()))
            }
            return "Compatible APT receipt stored. Existing offline pack UI can separately review installation. No package installed."
        }
        RuntimePacketKind.WHEEL->{
            require(ChatTool.TERMINAL in enabled()&&ChatTool.READ in enabled())
            val pool=WheelPoolReceipt.decode(manifest.receipt)
            val lock=withContext(Dispatchers.IO){projectText(storage,"requirements.txt")}?:error("Restore matching requirements.txt first")
            validateWheelRequirements(lock)
            require(contentId(lock.toByteArray())==pool.identity.lock)
            val probe=command(wheelPoolProbe(),privateOutput=true)
            require(probe.ok&&parseWheelPoolIdentity(probe.text)==pool.identity){"Current Python runtime/lock differs; nothing adopted."}
            val global=ProjectRecords(app,"astracode-shared-wheel-pool")
            withContext(Dispatchers.IO){
                val old=global.read("receipts")
                require((old.size<20||pool.identity.key in old)&&(old[pool.identity.key]==null||old[pool.identity.key]==pool.encode()))
                val parent=pocketPrivateDirectory(home,".astracode-wheel-pool",true)
                val target=File(parent,pool.identity.key)
                val operation=currentCoroutineContext()
                adoptRuntimeDirectory(stage,target,manifest){operation.ensureActive()}
                global.save("receipts",old+(pool.identity.key to pool.encode()))
            }
            return "Matching Python runtime/lock cache registered. Existing verified shared-wheel panel can separately review offline environment creation. Nothing installed."
        }
        RuntimePacketKind.GRADLE->{
            val identity=runtimeGradleIdentity(manifest.receipt)
            withContext(Dispatchers.IO){
                val parent=pocketPrivateDirectory(home,".astra-gradle/archives",true)
                val entry=manifest.files.single()
                val operation=currentCoroutineContext()
                adoptRuntimeArchive(File(stage,entry.name),File(parent,entry.name),entry){operation.ensureActive()}
                val map=records.read("runtime-packet-gradle")
                require(map.size<12||identity.second in map)
                records.save("runtime-packet-gradle",map+(identity.second to identity.first))
            }
            return "Verified Gradle "+identity.first+" archive cached locally. Install from this packet only after separate review."
        }
        RuntimePacketKind.SDK->{
            val component=runtimeSdkIdentity(manifest.receipt)
            withContext(Dispatchers.IO){
                val parent=pocketPrivateDirectory(home,".cache/astra-sdk",true)
                val entry=manifest.files.single()
                val operation=currentCoroutineContext()
                adoptRuntimeArchive(File(stage,entry.name),File(parent,component.archiveName),entry){operation.ensureActive()}
            }
            return "Pinned SDK component archive cached. Existing local SDK manager can review its offline installation. Native Android executable compatibility is separate."
        }
    }
}
