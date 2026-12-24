package com.astracode.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.StatFs
import com.astracode.connectors.AstraOfflineNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONObject

internal data class AdvancedLogLine(val level:String,val text:String)
internal fun advancedLogLines(raw:String,level:String,query:String):List<AdvancedLogLine>{
    require(raw.length<=200_000&&query.length<=120&&level in setOf("All","V","D","I","W","E","F","A"))
    val row=Regex("""^\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+\s+\d+\s+\d+\s+([VDIWEFA])\s+.*$""")
    return raw.lineSequence().mapNotNull{line->
        val match=row.matchEntire(line)?:return@mapNotNull null
        val severity=match.groupValues[1]
        val safe=cleaned(line.filter{it=='\t'||!it.isISOControl()}).take(3200)
        if((level=="All"||severity==level)&&safe.contains(query,true))AdvancedLogLine(severity,safe)else null
    }.take(200).toList()
}

/** Only an explicitly selected authorized ADB serial and validated package may be read. */
internal fun advancedLogCommand(serial:String,pkg:String):String{
    val adb=adbPrefix(serial);val id=checkedPackage(pkg);require(id.length<=180)
    return """set -e
pid=$($adb shell pidof -s $id | tr -d '\r')
case "${'$'}pid" in ''|*[!0-9]*) echo 'Selected app is not running';exit 1;; esac
$adb logcat -d -v threadtime --pid="${'$'}pid" -t 200
now=$($adb shell pidof -s $id | tr -d '\r')
[ "${'$'}now" = "${'$'}pid" ] || { echo 'Selected process changed; refresh'; exit 1; }"""
}

internal fun advancedAdbAddress(raw:String):String{
    val host=raw.substringBefore(':')
    val parts=host.split('.').map{it.toIntOrNull()?:-1}
    require(parts.size==4&&parts.all{it in 0..255}&&parts.joinToString(".")==host)
    require(parts[0]==10||parts[0]==127||parts[0]==192&&parts[1]==168||
        parts[0]==172&&parts[1] in 16..31||parts[0]==169&&parts[1]==254){"Use a private, link-local or loopback IPv4 address."}
    adbAction(raw,"Connect","")
    return raw
}

internal data class DevicePermissionLine(val name:String,val granted:Boolean?)
internal data class DevicePackageCard(
    val packageName:String,val version:String,val versionCode:Long,val targetSdk:Int,val minSdk:Int,
    val debuggable:Boolean,val permissions:List<DevicePermissionLine>,val components:List<String>
)
internal fun safeDeviceDisplay(value:String,limit:Int=240):String=
    if(value.length>4096)"[oversized metadata label]" else cleaned(value).filterNot{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'}.take(limit)

@Suppress("DEPRECATION")
internal fun devicePackageCard(info:PackageInfo,installed:Boolean):DevicePackageCard{
    val application=info.applicationInfo ?: error("No application metadata returned")
    require(info.requestedPermissions.orEmpty().size<=1000&&
        info.activities.orEmpty().size.toLong()+info.services.orEmpty().size+info.receivers.orEmpty().size+info.providers.orEmpty().size<=2000L){"Package metadata exceeds preview limit."}
    val perms=info.requestedPermissions.orEmpty().mapIndexed{index,name->
        val granted=info.requestedPermissionsFlags?.getOrNull(index)?.let{it and PackageInfo.REQUESTED_PERMISSION_GRANTED!=0}
        DevicePermissionLine(safeDeviceDisplay(name),if(installed)granted else null)
    }.distinctBy{it.name}.sortedBy{it.name}.take(1000)
    val components=(info.activities.orEmpty().map{"Activity · "+it.name}+
        info.services.orEmpty().map{"Service · "+it.name}+
        info.receivers.orEmpty().map{"Receiver · "+it.name}+
        info.providers.orEmpty().map{"Provider · "+it.name}).take(2000).map{safeDeviceDisplay(it,300)}.sorted()
    return DevicePackageCard(safeDeviceDisplay(info.packageName,180),safeDeviceDisplay(info.versionName.orEmpty()),
        if(Build.VERSION.SDK_INT>=28)info.longVersionCode else info.versionCode.toLong(),
        application.targetSdkVersion,application.minSdkVersion,
        application.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE !=0,perms,components)
}
internal val devicePackageQueryFlags = PackageManager.GET_PERMISSIONS or PackageManager.GET_ACTIVITIES or
    PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS

@Suppress("DEPRECATION")
internal fun inspectVisibleBuild(context:Context,pkg:String):DevicePackageCard{
    checkedPackage(pkg);require(pkg.length<=180)
    return devicePackageCard(context.packageManager.getPackageInfo(pkg,devicePackageQueryFlags),true)
}

internal data class DeviceLocalFacts(
    val model:String,val api:Int,val abis:List<String>,val cores:Int,val ram:Long,val available:Long,
    val storage:Long,val free:Long,val features:Map<String,Boolean>,
    val widthPx:Int,val heightPx:Int,val widthDp:Int,val heightDp:Int,val dpi:Int,val fontScale:Float,val orientation:String
)
internal fun currentDeviceLocalFacts(context:Context):DeviceLocalFacts{
    val manager=context.getSystemService(ActivityManager::class.java)
    val memory=ActivityManager.MemoryInfo().also{manager?.getMemoryInfo(it)}
    val disk=StatFs(context.filesDir.path);val dm=context.resources.displayMetrics;val cfg=context.resources.configuration
    val pm=context.packageManager
    val caps=linkedMapOf("Camera" to PackageManager.FEATURE_CAMERA_ANY,"Microphone" to PackageManager.FEATURE_MICROPHONE,
        "Bluetooth LE" to PackageManager.FEATURE_BLUETOOTH_LE,"Wi-Fi" to PackageManager.FEATURE_WIFI,
        "NFC" to PackageManager.FEATURE_NFC,"GPS" to PackageManager.FEATURE_LOCATION_GPS,
        "USB host" to PackageManager.FEATURE_USB_HOST,"Touch" to PackageManager.FEATURE_TOUCHSCREEN)
    return DeviceLocalFacts(Build.MANUFACTURER+" "+Build.MODEL,Build.VERSION.SDK_INT,Build.SUPPORTED_ABIS.toList(),
        Runtime.getRuntime().availableProcessors(),memory.totalMem,memory.availMem,disk.totalBytes,disk.availableBytes,
        caps.mapValues{pm.hasSystemFeature(it.value)},dm.widthPixels,dm.heightPixels,cfg.screenWidthDp,cfg.screenHeightDp,
        dm.densityDpi,cfg.fontScale,when(cfg.orientation){Configuration.ORIENTATION_LANDSCAPE->"Landscape";Configuration.ORIENTATION_PORTRAIT->"Portrait";else->"Undefined"})
}

internal data class OwnedStorageTotal(val label:String,val count:Int,val bytes:Long,val limited:Boolean)
internal suspend fun measureOwnedTree(label:String,root:File):OwnedStorageTotal{
    val base=root.canonicalFile;require(!Files.isSymbolicLink(root.toPath()))
    var count=0;var visited=0;var total=0L;var limited=false
    val queue=ArrayDeque<Pair<File,Int>>();queue.addLast(base to 0)
    while(queue.isNotEmpty()){
        currentCoroutineContext().ensureActive()
        if(visited>=10_000){limited=true;break}
        val (file,depth)=queue.removeFirst();visited++
        if(Files.isSymbolicLink(file.toPath())){limited=true;continue}
        val resolved=file.canonicalFile
        if(resolved!=base&&!resolved.path.startsWith(base.path+File.separator)){limited=true;continue}
        if(resolved.isDirectory){
            if(depth>=24){limited=true;continue}
            try{
                Files.newDirectoryStream(resolved.toPath()).use{children->
                    for(child in children){
                        if(queue.size+visited>=10_000){limited=true;break}
                        queue.addLast(child.toFile() to depth+1)
                    }
                }
            }catch(_:java.io.IOException){limited=true}catch(_:SecurityException){limited=true}
        }else if(resolved.isFile){
            count++;total=(total+resolved.length()).coerceAtLeast(total)
        }
    }
    return OwnedStorageTotal(label,count,total,limited)
}

internal fun developmentIntent(pkg:String,raw:String):Intent{
    checkedPackage(pkg);require(pkg.length<=180)
    require(raw.length in 1..1800&&raw.none{it.isWhitespace()||it.isISOControl()}&&raw==cleaned(raw))
    val uri=Uri.parse(raw)
    val scheme=uri.scheme.orEmpty()
    require(scheme.matches(Regex("[a-zA-Z][a-zA-Z0-9+.-]{1,40}"))&&
        scheme.lowercase() !in setOf("file","content","intent","android.resource","javascript","data","tel","mailto","sms","smsto")&&
        uri.userInfo==null){"Use an app-specific or HTTP(S) test link without credentials."}
    if(scheme.equals("http",true)||scheme.equals("https",true))require(!uri.host.isNullOrBlank())
    return Intent(Intent.ACTION_VIEW,uri).setPackage(pkg).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** Recognized Android local document authorities only; unknown providers may use cloud I/O. */
internal fun localDevelopmentDocumentAuthority(authority:String?):Boolean=authority in setOf(
    "com.android.externalstorage.documents","com.android.providers.downloads.documents","com.android.providers.media.documents"
)

internal fun safeDeviceApkEntryName(name:String):Boolean{
    if(name.isEmpty()||name.length>1024||name.startsWith('/')||'\\' in name||
        name.any{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})return false
    val parts=name.removeSuffix("/").split('/')
    return parts.none{it.isBlank()||it=="."||it==".."}
}

internal data class DeviceApkInventory(val card:DevicePackageCard,val bytes:Long,val resourceEntries:Map<String,String>,val manifestStamp:String,val complete:Boolean)
@Suppress("DEPRECATION")
internal suspend fun deviceApkInventory(context:Context,file:File):DeviceApkInventory{
    preflightLocalZip(file,60000,16L*1024*1024)
    val rows=linkedMapOf<String,String>();var manifest="";var complete=true
    ZipFile(file).use{zip->
        val iter=zip.entries();var count=0
        val indexedNames=HashSet<String>()
        while(iter.hasMoreElements()){
            currentCoroutineContext().ensureActive()
            val entry=iter.nextElement()
            require(++count<=60_000&&safeDeviceApkEntryName(entry.name)&&indexedNames.add(entry.name)){"Ambiguous or unsafe APK entry name"}
            require(entry.size>=0&&entry.crc>=0){"Unknown ZIP inventory fields"}
            if(entry.name=="AndroidManifest.xml"){
                require(!entry.isDirectory&&entry.size in 1..2_097_152)
                val bytes=ByteArray(entry.size.toInt())
                java.io.DataInputStream(zip.getInputStream(entry)).use{input->
                    input.readFully(bytes);require(input.read()==-1){"Manifest decompressed beyond declared size"}
                }
                verifyLocalZipCrc(entry,bytes);manifest=contentId(bytes)
            }
            if(entry.name=="resources.arsc"){
                // The package parser may need the resource table. Bound and validate actual
                // decompressed bytes before giving Android the untrusted archive.
                require(!entry.isDirectory&&entry.size in 1..32L*1024*1024){"APK resource table exceeds inspection limit"}
                val checksum=java.util.zip.CRC32()
                val buffer=ByteArray(32768);var total=0L
                zip.getInputStream(entry).use{input->
                    while(true){
                        currentCoroutineContext().ensureActive()
                        val count=input.read(buffer);if(count<0)break
                        total+=count;require(total<=entry.size){"Resource table decompressed beyond declared size"}
                        checksum.update(buffer,0,count)
                    }
                }
                require(total==entry.size&&checksum.value==entry.crc){"Resource table CRC mismatch"}
            }
            if(!entry.isDirectory&&(entry.name.startsWith("res/")||entry.name=="resources.arsc"||entry.name.startsWith("assets/"))){
                // Inventory comparison uses ZIP CRC/size, not a cryptographic identity claim.
                if(rows.size>=8000){complete=false;continue}
                require(entry.name !in rows)
                rows[entry.name]="${entry.size}:${entry.crc}"
            }
        }
    }
    require(manifest.isNotBlank())
    // Invoke Android's native package parser only after bounding and verifying the manifest.
    val pkg=context.packageManager.getPackageArchiveInfo(file.absolutePath,devicePackageQueryFlags)?:error("Select an Android APK")
    return DeviceApkInventory(devicePackageCard(pkg,false),file.length(),rows,manifest,complete)
}

internal data class WorkspaceDiffRow(val path:String,val kind:String)
internal fun workspaceDigestDiff(before:Map<String,String>,after:Map<String,String>):List<WorkspaceDiffRow>{
    require(before.size<=2000&&after.size<=2000)
    return (before.keys+after.keys).sorted().mapNotNull{path->
        when{
            path !in before->WorkspaceDiffRow(path,"Only comparison")
            path !in after->WorkspaceDiffRow(path,"Only current")
            before[path]!=after[path]->WorkspaceDiffRow(path,"Changed")
            else->null
        }
    }
}
internal fun deviceResourceDiff(before:DeviceApkInventory,after:DeviceApkInventory):List<WorkspaceDiffRow>{
    val a=before.resourceEntries;val b=after.resourceEntries
    return (a.keys+b.keys).sorted().mapNotNull{path->
        when{
            path !in a->if(before.complete)WorkspaceDiffRow(path,"Added")else null
            path !in b->if(after.complete)WorkspaceDiffRow(path,"Removed")else null
            a[path]!=b[path]->WorkspaceDiffRow(path,"Changed")
            else->null
        }
    }
}

private fun advancedLabel(s:String,max:Int):String{
    require(s.isNotBlank()&&s.length<=max&&s==cleaned(s)&&s.none{it.isISOControl()||it in '\u202a'..'\u202e'||it in '\u2066'..'\u2069'})
    return s
}
internal data class DeviceDevelopmentProfile(val id:String,val title:String,val packageName:String,val serial:String,val endpoint:String){
    init{
        require(id.matches(Regex("[a-f0-9-]{36}")));advancedLabel(title,64);checkedPackage(packageName);require(packageName.length<=180)
        if(serial.isNotBlank())adbPrefix(serial)
        if(endpoint.isNotBlank())advancedAdbAddress(endpoint)
    }
    fun json()=JSONObject().put("id",id).put("title",title).put("package",packageName).put("serial",serial).put("endpoint",endpoint).toString()
    companion object{
        fun create(title:String,pkg:String,serial:String,endpoint:String)=DeviceDevelopmentProfile(UUID.randomUUID().toString(),title.trim(),pkg,serial,endpoint)
        fun parse(raw:String)=JSONObject(raw).let{DeviceDevelopmentProfile(it.getString("id"),it.getString("title"),it.getString("package"),it.getString("serial"),it.getString("endpoint"))}
    }
}
internal enum class WorkspaceBoardColumn(val label:String){TODO("To do"),DOING("In progress"),DONE("Done")}
internal data class WorkspaceBoardTask(val id:String,val title:String,val column:WorkspaceBoardColumn){
    init{require(id.matches(Regex("[a-f0-9-]{36}")));advancedLabel(title,160)}
    fun json()=JSONObject().put("id",id).put("title",title).put("column",column.name).toString()
    companion object{
        fun create(title:String)=WorkspaceBoardTask(UUID.randomUUID().toString(),title.trim(),WorkspaceBoardColumn.TODO)
        fun parse(raw:String)=JSONObject(raw).let{WorkspaceBoardTask(it.getString("id"),it.getString("title"),WorkspaceBoardColumn.valueOf(it.getString("column")))}
    }
}
internal data class WorkspaceNotebookCell(val id:String,val source:String){
    init{require(id.matches(Regex("[a-f0-9-]{36}"))&&source.length<=6000&&'\u0000' !in source)}
    fun json()=JSONObject().put("id",id).put("source",source).toString()
    companion object{
        fun create(source:String="")=WorkspaceNotebookCell(UUID.randomUUID().toString(),source)
        fun parse(raw:String)=JSONObject(raw).let{WorkspaceNotebookCell(it.getString("id"),it.getString("source"))}
    }
}
internal data class WorkspaceTimeEntry(val id:String,val task:String,val at:Long,val durationMs:Long){
    init{require(id.matches(Regex("[a-f0-9-]{36}")));advancedLabel(task,120);require(at>0&&durationMs in 1..86_400_000)}
    fun json()=JSONObject().put("id",id).put("task",task).put("at",at).put("duration",durationMs).toString()
    companion object{
        fun record(task:String,at:Long,duration:Long)=WorkspaceTimeEntry(UUID.randomUUID().toString(),task.trim(),at,duration)
        fun parse(raw:String)=JSONObject(raw).let{WorkspaceTimeEntry(it.getString("id"),it.getString("task"),it.getLong("at"),it.getLong("duration"))}
    }
}

internal data class WorkspaceDashboardState(val order:List<String>,val hidden:Set<String>){
    init{require(order.size==workspaceWidgets.size&&order.toSet()==workspaceWidgets.toSet()&&hidden.all{it in order})}
    fun move(widget:String,offset:Int):WorkspaceDashboardState{
        require(widget in order&&offset in -1..1)
        val list=order.toMutableList();val from=list.indexOf(widget);val to=(from+offset).coerceIn(list.indices)
        list.add(to,list.removeAt(from));return copy(order=list)
    }
    fun visible(widget:String,enabled:Boolean)=copy(hidden=if(enabled)hidden-widget else hidden+widget)
    fun json()=JSONObject().put("order",JSONArray(order)).put("hidden",JSONArray(hidden.sorted())).toString()
    companion object{
        fun initial()=WorkspaceDashboardState(workspaceWidgets,emptySet())
        fun parse(raw:String)=JSONObject(raw).let{o->
            fun values(key:String)=o.getJSONArray(key).let{rows->List(rows.length()){rows.getString(it)}}
            WorkspaceDashboardState(values("order"),values("hidden").toSet())
        }
    }
}
internal val workspaceWidgets=listOf("Files","Tasks","Recent activity","Tracked time")

internal fun dayBuckets(timestamps:List<Long>,now:Long,days:Int=28,zone:java.time.ZoneId=java.time.ZoneId.systemDefault()):List<Pair<java.time.LocalDate,Int>>{
    require(days in 1..60&&timestamps.size<=1000&&now>0)
    val today=java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val counts=timestamps.filter{it in 1..now}.groupingBy{
        java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
    }.eachCount()
    return List(days){i->val day=today.minusDays((days-1-i).toLong());day to (counts[day]?:0)}
}

/** Exact identity state for a single static preview. Renderer loss never creates another view. */
internal class StaticPreviewRendererState<T:Any>{
    private var current:T?=null
    var failed:Boolean=false
        private set
    fun attach(view:T){
        check(current==null&&!failed){"A preview must be explicitly restarted before attaching a replacement."}
        current=view
    }
    fun lose(view:T):Boolean{
        if(current!==view||failed)return false
        failed=true
        return true
    }
    fun release(view:T){
        if(current===view)current=null
    }
    fun restart():Boolean{
        if(!failed||current!=null)return false
        failed=false
        return true
    }
}

/**
 * ADB is not a harmless localhost request: a client may auto-start a long-lived
 * server which discovers/reconnects wireless devices. Hold the external-session
 * gate from any explicitly reviewed managed daemon operation until closure is
 * confirmed. An endpoint lease can be released after exact disconnect, but the
 * daemon lease remains while discovery or other unknown sessions may continue.
 */
internal data class ManagedAdbSessionSnapshot(val daemonUnconfirmed:Boolean,val endpoints:Set<String>,val activeLease:Boolean)
internal class ManagedAdbLeaseRegistry(private val acquire:()->Closeable,private val writeDaemonMarker:(Boolean)->Unit){
    private var daemon:Closeable?=null
    private val endpointLeases=linkedMapOf<String,Closeable>()
    @Synchronized fun ensureDaemon(){
        if(daemon!=null)return
        val next=acquire()
        try{
            // Persist before running ADB. A process death cannot silently erase
            // the warning that a child daemon might still be active.
            writeDaemonMarker(true)
            daemon=next
        }catch(error:Throwable){next.close();throw error}
    }
    @Synchronized fun restoreDaemonMarker(){
        if(daemon==null)daemon=acquire()
    }
    @Synchronized fun addEndpoint(endpoint:String){
        advancedAdbAddress(endpoint)
        ensureDaemon()
        if(endpoint !in endpointLeases){
            require(endpointLeases.size<12){"Review and disconnect an existing endpoint first."}
            endpointLeases[endpoint]=acquire()
        }
    }
    @Synchronized fun confirmedEndpointDisconnected(endpoint:String){
        endpointLeases.remove(endpoint)?.close()
    }
    @Synchronized fun confirmedDaemonClosed(){
        // If persisting the resolution fails, retain the lease and marker.
        writeDaemonMarker(false)
        endpointLeases.values.forEach{it.close()}
        endpointLeases.clear()
        daemon?.close();daemon=null
    }
    @Synchronized fun snapshot(marker:Boolean)=ManagedAdbSessionSnapshot(marker||daemon!=null,endpointLeases.keys.toSet(),daemon!=null)
}
internal object ManagedAdbDevelopmentSessions{
    private const val PREFS="astra-managed-adb-daemon-v1"
    private const val MARKER="managed-daemon-unconfirmed"
    private var preferences:android.content.SharedPreferences?=null
    private var registry:ManagedAdbLeaseRegistry?=null

    /** Invoke after AstraOfflineNetwork.initialize on app startup, and before
     * every managed ADB operation. Only a nonsensitive daemon-uncertainty bit
     * is retained; private endpoints and pairing codes are never persisted here. */
    @Synchronized fun initialize(context:Context){
        if(registry!=null)return
        val prefs=context.applicationContext.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
        val session=ManagedAdbLeaseRegistry(AstraOfflineNetwork::beginExternal){value->
            check(prefs.edit().putBoolean(MARKER,value).commit()){"Could not persist managed ADB daemon state."}
        }
        preferences=prefs
        registry=session
        // A server may outlive the app process. Reclaim a watchdog lease before
        // showing settings when the previous process left an uncertain daemon.
        // A persisted strict-offline state is not silently changed; Device can
        // passively verify closure or the user can explicitly leave offline mode.
        if(prefs.getBoolean(MARKER,false)&&!AstraOfflineNetwork.enabled){
            try{session.restoreDaemonMarker()}catch(_:com.astracode.connectors.AstraOfflineException){/* strict mode was selected concurrently; retain the marker */}
        }
    }
    @Synchronized private fun checked(context:Context):ManagedAdbLeaseRegistry{
        initialize(context)
        return requireNotNull(registry)
    }
    @Synchronized fun ensureDaemon(context:Context){
        AstraOfflineNetwork.requireOnline()
        checked(context).ensureDaemon()
    }
    @Synchronized fun addEndpoint(context:Context,endpoint:String){
        AstraOfflineNetwork.requireOnline()
        checked(context).addEndpoint(endpoint)
    }
    @Synchronized fun confirmedEndpointDisconnected(context:Context,endpoint:String){
        checked(context).confirmedEndpointDisconnected(endpoint)
    }
    @Synchronized fun confirmedDaemonClosed(context:Context){
        checked(context).confirmedDaemonClosed()
    }
    @Synchronized fun snapshot(context:Context):ManagedAdbSessionSnapshot=
        checked(context).snapshot(requireNotNull(preferences).getBoolean(MARKER,false))
}

/** Keep commands on the standard local ADB daemon even if a project or shell
 * profile has supplied a different adb server environment. No arbitrary
 * preexisting daemon ownership is inferred; its stop action needs consent. */
internal fun managedAdbLocalScript(script:String):String =
    "set -e\nunset ADB_SERVER_SOCKET ANDROID_ADB_SERVER_ADDRESS ANDROID_ADB_SERVER_PORT ADB_SERVER_PORT\n"+
        "export ADB_SERVER_SOCKET=tcp:127.0.0.1:5037\n"+script

internal fun exactAdbDisconnectReceipt(output:String,endpoint:String):Boolean{
    advancedAdbAddress(endpoint)
    return output.lineSequence().any{line->
        val observed=line.trim()
        observed.equals("disconnected "+endpoint,true)||observed.equals("disconnected from "+endpoint,true)
    }
}
internal fun exactAdbEndpointListed(output:String,endpoint:String):Boolean{
    advancedAdbAddress(endpoint)
    return output.lineSequence().any{line->line.trim().split(Regex("\\s+"),limit=2).firstOrNull()==endpoint}
}

/** Observe the standard localhost server port without invoking adb or starting
 * a daemon. Timeout, denied socket or unexpected failure are not proof of closure. */
internal fun managedAdbPortRefused():Boolean{
    val address=InetAddress.getByAddress(byteArrayOf(127,0,0,1))
    return try{
        Socket(java.net.Proxy.NO_PROXY).use{it.connect(InetSocketAddress(address,5037),180)}
        false
    }catch(error:ConnectException){
        val message=error.message.orEmpty().lowercase()
        message.contains("refused")||message.contains("econnrefused")
    }catch(_:Exception){false}
}
internal suspend fun confirmManagedAdbPortClosed(probe:()->Boolean=::managedAdbPortRefused):Boolean{
    repeat(3){index->
        if(!withContext(Dispatchers.IO){probe()})return false
        if(index!=2)delay(120)
    }
    return true
}
