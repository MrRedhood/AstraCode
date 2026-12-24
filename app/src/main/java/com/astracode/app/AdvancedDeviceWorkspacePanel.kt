package com.astracode.app

import android.content.Context
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.astracode.app.storage.SafWorkspaceStorage
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.filesystem.WorkspaceStorage
import com.astracode.ui.theme.BlueprintLabel
import com.astracode.ui.theme.glass
import kotlinx.coroutines.*
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.roundToInt

@Composable
private fun AdvancedStationCard(title:String,subtitle:String,icon:ImageVector,content:@Composable ColumnScope.()->Unit){
    Column(Modifier.fillMaxWidth().glass(radius=12).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Icon(icon,null,Modifier.size(26.dp),tint=MaterialTheme.colorScheme.secondary)
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleMedium)
                Text(subtitle,style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        content()
    }
}

@Composable
private fun AdvancedStat(label:String,value:String,modifier:Modifier=Modifier){
    Column(modifier.glass(radius=8).padding(9.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
        Text(value,style=MaterialTheme.typography.titleMedium)
        Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AdvancedPicker(label:String,values:List<String>,selected:String,enabled:Boolean=true,change:(String)->Unit){
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        values.forEachIndexed{i,value->FilterChip(value==selected,{change(value)},{Text(value)},enabled=enabled,
            modifier=Modifier.testTag("advanced-"+label+"-"+i))}
    }
}

private fun memoryLabel(bytes:Long):String="${bytes/(1024L*1024)} MiB"

private suspend fun DevelopmentRun.advancedDeviceCommand(script:String,holdEndpoint:String?=null):ToolOutcome{
    // Even a literal-loopback ADB client can auto-start the shared daemon and
    // trigger discovery of wireless targets. No such command runs in AstraOffline.
    require(ChatTool.TERMINAL in enabled()&&latest?.invoke()?.privateProject==true){"Enable terminal access and open a private project."}
    check(!dirty()){"Save your drafts before running ADB."}
    AstraOfflineNetwork.requireOnline()
    checkResources()
    withContext(Dispatchers.IO){
        if(holdEndpoint!=null)ManagedAdbDevelopmentSessions.addEndpoint(app,holdEndpoint)
        else ManagedAdbDevelopmentSessions.ensureDaemon(app)
    }
    // The daemon and any endpoint lease survive this command, including a
    // failed/interrupted command whose actual daemon state is uncertain.
    return command(managedAdbLocalScript(script),privateOutput=true)
}

private suspend fun <T> withAdvancedDocumentRead(uri:Uri,block:suspend ()->T):T{
    require(uri.scheme=="content"){"Choose an Android document from a content provider."}
    return if(localDevelopmentDocumentAuthority(uri.authority))block()
    else AstraOfflineNetwork.beginExternal().use{block()}
}
private suspend fun <T> withAdvancedStorageRead(storage:WorkspaceStorage,block:suspend ()->T):T =
    if(storage is SafWorkspaceStorage)withAdvancedDocumentRead(storage.treeUri,block)else block()

@Composable
private fun DevicePackageDetails(card:DevicePackageCard){
    BlueprintLabel("PACKAGE METADATA")
    Text(card.packageName,style=MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        AdvancedStat("Version",card.version.ifBlank{"Unknown"},Modifier.weight(1f))
        AdvancedStat("Build code",card.versionCode.toString(),Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
        AdvancedStat("Minimum API",card.minSdk.toString(),Modifier.weight(1f))
        AdvancedStat("Target API",card.targetSdk.toString(),Modifier.weight(1f))
    }
    Note(if(card.debuggable)"Debuggable build" else "Not marked debuggable")
}

@Composable
internal fun Bench.advancedDevicePage(access:ChatAccess){
    val context=LocalContext.current
    var tab by remember(run.workspace){mutableStateOf("Connect")}
    var pkg by remember(run.workspace){mutableStateOf(context.packageName)}
    var endpoint by remember(run.workspace){mutableStateOf("")}
    var serial by remember(run.workspace){mutableStateOf("")}
    var devices by remember(run.workspace){mutableStateOf(emptyList<String>())}
    var connectResult by remember(run.workspace){mutableStateOf("")}
    var managedAdb by remember{mutableStateOf(ManagedAdbSessionSnapshot(false,emptySet(),false))}
    var adbOffline by remember{mutableStateOf(AstraOfflineNetwork.enabled)}
    var adbStateError by remember{mutableStateOf("")}
    var labReady by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        while(isActive){
            try{
                managedAdb=withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.snapshot(context)}
                adbOffline=AstraOfflineNetwork.enabled
                if(!managedAdb.activeLease||adbOffline)labReady=false
                adbStateError=""
            }catch(cancel:CancellationException){throw cancel}catch(_:Exception){adbStateError="Managed ADB state could not be read; use explicit verification before switching offline."}
            delay(600)
        }
    }
    var profiles by remember(run.workspace){mutableStateOf(emptyList<DeviceDevelopmentProfile>())}
    var profilesLoaded by remember(run.workspace){mutableStateOf(false)}
    var profilesError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{
            profiles=withContext(Dispatchers.IO){
                val data=run.records.read("advanced-device-profiles-v1")
                require(data.size<=24);data.values.map{DeviceDevelopmentProfile.parse(it)}.sortedBy{it.title}
            }
            profilesLoaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){profilesError="Could not read encrypted device profiles."}
    }
    val tabs=listOf("Connect","Logs","Builds","APK compare","Permissions","Device","Storage","Intent","Profiles","Testing")
    AdvancedPicker("device-tab",tabs,tab,idle){tab=it;report=""}
    if(tab in setOf("Logs","Builds","Permissions","Intent","Profiles")){
        OutlinedTextField(pkg,{pkg=it.trim().take(180)},label={Text("Development application ID")},singleLine=true,
            enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-device-package"))
        TextButton({pkg=context.packageName},enabled=idle){Text("Use AstraCode itself")}
    }
    when(tab){
        "Connect"->AdvancedStationCard("Wireless debugging","Private, explicitly selected device",Icons.Outlined.PhoneAndroid){
            var pin by remember{mutableStateOf("")}
            Note("Pair on Android’s wireless debugging screen. After pairing, replace the temporary pairing port with the main connection port. Install compatible Android platform-tools first.")
            if(adbOffline)Note("Strict offline mode blocks ADB commands, even local clients can start a daemon that discovers wireless devices. Localhost HTTP remains independent.")
            if(adbStateError.isNotBlank())Note(adbStateError)
            if(managedAdb.daemonUnconfirmed){
                AdvancedStat("Managed daemon",if(managedAdb.activeLease)"Closure unconfirmed · lease held" else "Previous closure unconfirmed",Modifier.fillMaxWidth())
                managedAdb.endpoints.forEach{held->
                    Row(Modifier.fillMaxWidth().glass(radius=5).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){Text(held);Note("Endpoint lease held")}
                        TextButton({endpoint=held},enabled=idle){Text("Select")}
                    }
                }
                Note("Exact successful disconnect releases its endpoint lease only. The shared daemon lease remains until its standard localhost listener is verified stopped.")
            }else Note("No managed daemon uncertainty or endpoint leases recorded by this workstation. Preexisting ADB sessions are not inventoried or controlled.")

            OutlinedTextField(endpoint,{endpoint=it.trim().take(24);connectResult=""},label={Text("Private IPv4 address:port")},singleLine=true,
                enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-address"))
            OutlinedTextField(pin,{pin=it.filter(Char::isDigit).take(6)},label={Text("Pairing code")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),enabled=idle,modifier=Modifier.fillMaxWidth())
            val addressOk=runCatching{advancedAdbAddress(endpoint)}.isSuccess
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                OutlinedButton({
                    val host=advancedAdbAddress(endpoint)
                    val code=pin;pin=""
                    action("Pair selected ADB device"){
                        check(gate.review("Pair with this test device?","Only the authorized pairing endpoint "+host+" receives the explicit request. The one-time code is not saved. ADB can start a shared daemon and discover devices; its network lease remains until verified daemon stop.","Pair"))
                        val result=advancedDeviceCommand(adbAction(host,"Pair",code))
                        connectResult=if(result.ok)"ADB pair command completed. Use the main debugging port to connect." else "ADB pairing failed. Check device, port and code."
                        check(result.ok){connectResult}
                        connectResult
                    }
                },enabled=idle&&access.privateProject&&!adbOffline&&addressOk&&pin.length==6,modifier=Modifier.weight(1f).testTag("advanced-adb-pair")){Text("Pair")}
                OutlinedButton({
                    val host=advancedAdbAddress(endpoint)
                    action("Connect selected ADB device"){
                        check(gate.review("Connect to this test device?",host+" · authorize this connection on Android. A managed endpoint lease remains until reviewed confirmed disconnect; the daemon lease remains until verified stop.","Connect"))
                        val result=advancedDeviceCommand(adbAction(host,"Connect",""),holdEndpoint=host)
                        connectResult=cleaned(result.text).takeLast(1800)
                        check(result.ok){"ADB connection failed"}
                        "Refresh authorized devices to confirm this connection."
                    }
                },enabled=idle&&access.privateProject&&!adbOffline&&addressOk,modifier=Modifier.weight(1f).testTag("advanced-adb-connect")){Text("Connect")}
            }
            Button({
                action("List authorized ADB devices"){
                    check(gate.review("Discover authorized ADB devices?","This local ADB client may start the standard daemon, including wireless discovery and automatic reconnect. Only use your authorized development environment. The network lease remains until verified daemon stop.","Discover"))
                    val result=advancedDeviceCommand("adb devices -l")
                    check(result.ok){"Install compatible ADB first."}
                    devices=pairedDevices(result.text)
                    if(serial !in devices)serial=""
                    "${devices.size} authorized device(s). Select a device explicitly."
                }
            },enabled=idle&&access.privateProject&&!adbOffline,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-refresh")){Text("Refresh authorized devices")}
            AdvancedPicker("authorized-device",devices,serial,idle){serial=it}
            if(serial.isNotBlank())Note("Selected · "+serial)
            else Note("No device selected.")
            OutlinedButton({
                val host=advancedAdbAddress(endpoint)
                action("Disconnect selected ADB device"){
                    check(gate.review("Disconnect this exact endpoint?",host+" · only this exact connection is targeted. Other ADB sessions are not targeted. A daemon may retain discovery state; stop it separately before strict offline.","Disconnect"))
                    val result=advancedDeviceCommand(adbAction(host,"Disconnect",""))
                    check(result.ok&&exactAdbDisconnectReceipt(result.text,host)){"ADB did not confirm this exact disconnect. Lease retained; review daemon stop."}
                    val listing=advancedDeviceCommand("adb devices -l")
                    check(listing.ok&&!exactAdbEndpointListed(listing.text,host)){"Endpoint closure was not confirmed in the refreshed list. Lease retained."}
                    withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.confirmedEndpointDisconnected(app,host)}
                    devices=pairedDevices(listing.text);if(serial !in devices)serial=""
                    connectResult="Exact endpoint disconnected and absent from refreshed list. Daemon lease remains."
                    connectResult
                }
            },enabled=idle&&access.privateProject&&!adbOffline&&addressOk,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-disconnect")){Text("Review exact disconnect")}
            Button({
                action("Stop standard local ADB daemon"){
                    check(gate.review("Stop the standard local ADB server?", "This runs adb kill-server against local port 5037 and can disconnect ALL sessions using that server, including sessions created outside AstraCode and other authorized devices. Save ongoing debugging work before continuing. No device data is deleted.","Stop all sessions on this server"))
                    val result=advancedDeviceCommand("adb kill-server")
                    check(result.ok&&confirmManagedAdbPortClosed()){"Could not confirm the standard local ADB server stopped. Managed leases remain held."}
                    withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.confirmedDaemonClosed(app)}
                    devices=emptyList();serial="";labReady=false
                    connectResult="Standard local ADB listener observed closed. Managed leases released."
                    connectResult
                }
            },enabled=idle&&access.privateProject&&!adbOffline,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-stop-daemon")){Text("Review and stop local ADB server")}
            OutlinedButton({
                action("Verify standard local ADB daemon closed"){
                    check(confirmManagedAdbPortClosed()){"Standard localhost port is listening or closure is uncertain. No lease released."}
                    withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.confirmedDaemonClosed(app)}
                    devices=emptyList();serial="";labReady=false
                    connectResult="Standard localhost port refused three connection probes. Managed unconfirmed state cleared without invoking ADB."
                    connectResult
                }
            },enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-verify-daemon")){Text("Verify stopped server (no ADB command)")}
            if(connectResult.isNotBlank())Note(connectResult)
            Note("The persistent uncertainty marker survives process death; use Stop or Verify stopped before entering strict offline. This tracks the standard localhost daemon and reviewed advanced station requests only, not arbitrary external ADB servers, user shell processes or Android networking.")
        }
        "Logs"->advancedLogPanel(access.privateProject,serial,pkg,adbOffline)
        "Builds"->advancedVisibleBuildPanel(context,pkg,profiles)
        "APK compare"->advancedApkComparePanel()
        "Permissions"->advancedPermissionPanel(context,pkg)
        "Device"->advancedDeviceFactsPanel()
        "Storage"->advancedOwnedStoragePanel()
        "Intent"->advancedIntentPanel(pkg)
        "Profiles"->AdvancedStationCard("Saved test profiles","Encrypted local project records",Icons.Outlined.Assignment){
            var label by remember{mutableStateOf("")}
            OutlinedTextField(label,{label=it.take(64)},label={Text("Profile name")},singleLine=true,enabled=idle,
                modifier=Modifier.fillMaxWidth().testTag("advanced-device-profile-name"))
            Note("A profile stores only package, named test target and endpoint; it never stores pairing codes, shell commands or permission decisions.")
            if(profilesError.isNotBlank())Note(profilesError)
            Button({
                val profile=DeviceDevelopmentProfile.create(label,pkg,serial,endpoint)
                action("Save device test profile"){
                    val next=(profiles+profile)
                    check(next.size<=24)
                    withContext(Dispatchers.IO){records.save("advanced-device-profiles-v1",next.associate{it.id to it.json()})}
                    profiles=next;label=""
                    "Saved test profile."
                }
            },enabled=profilesLoaded&&idle&&profiles.size<24&&runCatching{DeviceDevelopmentProfile.create(label,pkg,serial,endpoint)}.isSuccess,
                modifier=Modifier.fillMaxWidth().testTag("advanced-device-profile-save")){Text("Save current profile")}
            profiles.forEach{p->
                Row(Modifier.fillMaxWidth().glass(radius=8).padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(p.title);Note(p.packageName+" · "+p.serial.ifBlank{"No ADB target"})}
                    TextButton({pkg=p.packageName;endpoint=p.endpoint;serial=p.serial.takeIf{it in devices}.orEmpty();tab="Connect"},enabled=idle){Text("Load")}
                    IconButton({action("Forget device profile"){
                        val next=profiles.filter{it.id!=p.id}
                        withContext(Dispatchers.IO){records.save("advanced-device-profiles-v1",next.associate{it.id to it.json()})}
                        profiles=next;"Profile removed; no device connection changed."
                    }},enabled=idle){Icon(Icons.Outlined.Delete,"Forget profile")}
                }
            }
        }
        "Testing"->{
            Note("AstraLab’s authorized debugger, app-private run-as file browser, accessibility inspection and real screen/test matrix tools remain available here. A separate tool selection never grants access to another app.")
            if(adbOffline)Note("The ADB lab is unavailable in strict offline mode because clients may start a network-discovering daemon.")
            else if(labReady&&managedAdb.activeLease)devicesPage()
            else Button({
                action("Open authorized ADB testing lab"){
                    authorize(ChatTool.TERMINAL,"Open the reviewed local ADB testing lab.")
                    check(gate.review("Open the authorized ADB testing lab?","The existing lab can use the standard shared ADB daemon and authorized debugging sessions. A managed external lease is held until its standard local server closure is verified. Other daemon sessions are not claimed.","Open lab"))
                    withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.ensureDaemon(app)}
                    managedAdb=withContext(Dispatchers.IO){ManagedAdbDevelopmentSessions.snapshot(app)}
                    labReady=true
                    "ADB lab enabled with managed daemon lease."
                }
            },enabled=idle&&access.privateProject,modifier=Modifier.fillMaxWidth().testTag("advanced-adb-open-lab")){Text("Review and open ADB lab")}
        }
    }
}

@Composable
private fun Bench.advancedLogPanel(privateProject:Boolean,serial:String,pkg:String,offline:Boolean){
    var log by remember(serial,pkg){mutableStateOf("")}
    var filter by remember{mutableStateOf("")}
    var level by remember{mutableStateOf("All")}
    var captured by remember(serial,pkg){mutableStateOf(false)}
    AdvancedStationCard("Logcat Studio","Selected application's running process only",Icons.Outlined.BugReport){
        Note(if(serial.isBlank())"Select an authorized device on the Connect tab first." else "Selected · "+serial+" · "+pkg)
        val valid=runCatching{advancedLogCommand(serial,pkg)}.isSuccess
        Button({
            val script=advancedLogCommand(serial,pkg)
            action("Read selected application logcat"){
                check(gate.review("Read application logs?",pkg+" on "+serial+" · up to 200 recent entries from its main running PID. Logs can contain private test data and stay in this local session.","Read logs"))
                log="";captured=false
                val result=advancedDeviceCommand(script)
                check(result.ok){"Could not read the selected running process. Refresh the device and open the target app."}
                log=result.text.takeLast(200_000);captured=true
                "Collected bounded application log excerpt."
            }
        },enabled=idle&&privateProject&&!offline&&valid,modifier=Modifier.fillMaxWidth().testTag("advanced-logcat-capture")){Text("Capture recent logs")}
        AdvancedPicker("log-level",listOf("All","V","D","I","W","E","F","A"),level,idle){level=it}
        OutlinedTextField(filter,{filter=it.take(120)},label={Text("Filter message or tag")},singleLine=true,modifier=Modifier.fillMaxWidth())
            var logs by remember(log,level,filter){mutableStateOf(emptyList<AdvancedLogLine>())}
        LaunchedEffect(log,level,filter){
            logs=withContext(Dispatchers.Default){advancedLogLines(log,level,filter)}
        }
        if(captured)Text("${logs.size} matching entries",style=MaterialTheme.typography.labelMedium)
        if(captured&&logs.isEmpty())Note("No matching threadtime entries were returned.")
        if(logs.isNotEmpty())Column(Modifier.fillMaxWidth().heightIn(max=340.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
            logs.forEach{line->
                Row(Modifier.fillMaxWidth().glass(radius=4).padding(5.dp),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(line.level,color=if(line.level in setOf("E","A","F"))MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,style=MaterialTheme.typography.labelLarge)
                    SelectionContainer(Modifier.weight(1f)){Text(line.text,fontFamily=FontFamily.Monospace,style=MaterialTheme.typography.bodySmall)}
                }
            }
        }
        if(captured)TextButton({log="";captured=false}){Text("Clear private excerpt")}
    }
}

@Composable
private fun Bench.advancedVisibleBuildPanel(context:Context,pkg:String,profiles:List<DeviceDevelopmentProfile>){
    var card by remember(pkg){mutableStateOf<DevicePackageCard?>(null)}
    var visibleBuilds by remember{mutableStateOf(emptyList<DevicePackageCard>())}
    AdvancedStationCard("Installed development builds","Only package IDs you choose and packages visible to Android",Icons.Outlined.Inventory2){
        Button({
            action("Inspect visible installed build"){
                card=null
                val next=withContext(Dispatchers.IO){inspectVisibleBuild(context,pkg)}
                card=next;visibleBuilds=(visibleBuilds.filter{it.packageName!=pkg}+next).takeLast(24)
                "Read package manager metadata."
            }
        },enabled=idle&&runCatching{checkedPackage(pkg)}.isSuccess,modifier=Modifier.fillMaxWidth().testTag("advanced-installed-build-inspect")){Text("Inspect selected build")}
        card?.let{DevicePackageDetails(it)}
        val known=profiles.map{it.packageName}.distinct()
        if(known.isNotEmpty()){
            SectionHeading("Profile package IDs")
            known.forEach{Note(it)}
        }
        if(visibleBuilds.isNotEmpty()){
            SectionHeading("Inspected in this session")
            visibleBuilds.forEach{row->
                Row(Modifier.fillMaxWidth().glass(radius=7).padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(Icons.Outlined.Android,null,Modifier.size(22.dp))
                    Column(Modifier.weight(1f).padding(horizontal=8.dp)){Text(row.packageName);Note(row.version+" · "+row.versionCode)}
                    TextButton({card=row},enabled=idle){Text("Details")}
                }
            }
        }
        Note("Android may hide unrelated applications; not visible does not mean uninstalled. This manager never requests broad package visibility or uninstalls apps. Install/update signed builds through Preview.")
    }
}

@Composable
private fun Bench.advancedPermissionPanel(context:Context,pkg:String){
    var card by remember(pkg){mutableStateOf<DevicePackageCard?>(null)}
    var query by remember{mutableStateOf("")}
    AdvancedStationCard("Application permission inspector","Declared and package-manager-reported flags",Icons.Outlined.Security){
        Button({
            action("Inspect declared and accessible granted permissions"){
                card=null
                card=withContext(Dispatchers.IO){inspectVisibleBuild(context,pkg)}
                "Read requested permissions. Special access and hidden grants are not inferred."
            }
        },enabled=idle&&runCatching{checkedPackage(pkg)}.isSuccess,modifier=Modifier.fillMaxWidth().testTag("advanced-permissions-inspect")){Text("Read permissions")}
        card?.let{c->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Declared",c.permissions.size.toString(),Modifier.weight(1f))
                AdvancedStat("Granted flags",c.permissions.count{it.granted==true}.toString(),Modifier.weight(1f))
            }
            OutlinedTextField(query,{query=it.take(120)},label={Text("Filter permission")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().heightIn(max=320.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
                c.permissions.filter{it.name.contains(query,true)}.take(250).forEach{row->
                    Row(Modifier.fillMaxWidth().glass(radius=5).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Icon(if(row.granted==true)Icons.Outlined.CheckCircle else Icons.Outlined.Info,null,
                            tint=if(row.granted==true)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,modifier=Modifier.size(20.dp))
                        Text(row.name,Modifier.weight(1f).padding(horizontal=6.dp),style=MaterialTheme.typography.bodySmall)
                        Text(when(row.granted){true->"Granted";false->"Not granted";null->"Unknown"},style=MaterialTheme.typography.labelSmall)
                    }
                }
            }
            SectionHeading("Accessible manifest components")
            c.components.take(120).forEach{Note(it)}
        }
        Note("Read-only. A granted flag is not proof that policy, AppOps or foreground restrictions permit an operation.")
    }
}

@Composable
private fun Bench.advancedApkComparePanel(){
    val context=LocalContext.current
    var old by remember{mutableStateOf<DeviceApkInventory?>(null)}
    var current by remember{mutableStateOf<DeviceApkInventory?>(null)}
    var target by remember{mutableStateOf("Before")}
    var filter by remember{mutableStateOf("")}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri:Uri?->
        if(uri!=null){
            val slot=target
            if(slot=="Before")old=null else current=null
            action("Inspect "+slot.lowercase()+" APK"){
                val inventory=withAdvancedDocumentRead(uri){withContext(Dispatchers.IO){readDeviceApkDocument(context,uri)}}
                if(slot=="Before")old=inventory else current=inventory
                "Read APK metadata, manifest digest and resource inventory. Nothing installed."
            }
        }
    }
    AdvancedStationCard("APK version comparator","Read-only local files, no installation",Icons.Outlined.CompareArrows){
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton({target="Before";launcher.launch(arrayOf("*/*"))},enabled=idle,modifier=Modifier.weight(1f).testTag("advanced-apk-before")){Text("Before APK")}
            OutlinedButton({target="After";launcher.launch(arrayOf("*/*"))},enabled=idle,modifier=Modifier.weight(1f).testTag("advanced-apk-after")){Text("After APK")}
        }
        Note("With AstraOffline on, use a file from a recognized local Android document provider; other providers may need connectivity.")
        old?.let{Note("Before · "+it.card.packageName+" "+it.card.version+" ("+it.card.versionCode+")")}
        current?.let{Note("After · "+it.card.packageName+" "+it.card.version+" ("+it.card.versionCode+")")}
        val a=old;val b=current
        if(a!=null&&b!=null){
            if(a.card.packageName!=b.card.packageName)Note("Different package IDs. Treat this as a file comparison, not an update compatibility check.")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Manifest SHA-256",if(a.manifestStamp==b.manifestStamp)"Same" else "Changed",Modifier.weight(1f))
                AdvancedStat("Byte delta",(b.bytes-a.bytes).toString(),Modifier.weight(1f))
            }
            DevicePackageDetails(b.card)
            val oldPerm=a.card.permissions.map{it.name}.toSet();val newPerm=b.card.permissions.map{it.name}.toSet()
            (newPerm-oldPerm).take(100).forEach{Note("+ permission "+it)}
            (oldPerm-newPerm).take(100).forEach{Note("− permission "+it)}
            (b.card.components.toSet()-a.card.components.toSet()).take(100).forEach{Note("+ "+it)}
            (a.card.components.toSet()-b.card.components.toSet()).take(100).forEach{Note("− "+it)}
            val diff=remember(a,b){deviceResourceDiff(a,b)}
            SectionHeading("Resource and asset inventory · ${diff.size} reported changes")
            if(!a.complete||!b.complete)Note("Inventory limit reached. Unobserved additions/removals are not inferred.")
            OutlinedTextField(filter,{filter=it.take(100)},label={Text("Filter resources")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().heightIn(max=280.dp).verticalScroll(rememberScrollState())){
                diff.filter{it.path.contains(filter,true)}.take(250).forEach{row->Note(row.kind+" · "+safeDeviceDisplay(row.path,300))}
            }
            Note("Resource comparison uses ZIP size/CRC metadata, not a signature check. APK identity, signer and install compatibility require separate verification.")
        }
    }
}

private suspend fun readDeviceApkDocument(context:Context,uri:Uri):DeviceApkInventory{
    val folder=File(context.cacheDir,"advanced-apk-comparison")
    val cache=context.cacheDir.canonicalFile
    require((folder.isDirectory||folder.mkdir())&&!java.nio.file.Files.isSymbolicLink(folder.toPath())&&
        folder.canonicalFile.parentFile==cache){"APK comparison cache is unavailable"}
    // Recover private temporary documents abandoned by a process kill. Only this exact
    // namespace, regular no-follow files, and old copies are candidates; never user assets.
    val cutoff=System.currentTimeMillis()-86_400_000L
    java.nio.file.Files.newDirectoryStream(folder.toPath()).use{items->
        for(candidate in items.asSequence().take(64)){
            currentCoroutineContext().ensureActive()
            val name=candidate.fileName.toString()
            if(name.startsWith("device-apk-")&&name.endsWith(".apk")&&
                java.nio.file.Files.isRegularFile(candidate,java.nio.file.LinkOption.NOFOLLOW_LINKS)){
                val modified=java.nio.file.Files.getLastModifiedTime(candidate,java.nio.file.LinkOption.NOFOLLOW_LINKS).toMillis()
                if(modified in 1L..cutoff)java.nio.file.Files.deleteIfExists(candidate)
            }
        }
    }
    val temp=File.createTempFile("device-apk-",".apk",folder)
    try{
        requireNotNull(context.contentResolver.openInputStream(uri)).use{input->
            temp.outputStream().buffered().use{output->
                val buffer=ByteArray(32768);var total=0L
                while(true){
                    currentCoroutineContext().ensureActive()
                    val n=input.read(buffer);if(n<0)break
                    total+=n;require(total<=256L*1024*1024){"Select an APK under 256 MiB."}
                    output.write(buffer,0,n)
                }
            }
        }
        return deviceApkInventory(context,temp)
    }finally{temp.delete()}
}

@Composable
private fun Bench.advancedDeviceFactsPanel(){
    val context=LocalContext.current
    var facts by remember{mutableStateOf<DeviceLocalFacts?>(null)}
    AdvancedStationCard("Device capability & display scanner","Android-reported values for this AstraCode view",Icons.Outlined.Memory){
        Button({action("Read this device capability report"){facts=withContext(Dispatchers.IO){currentDeviceLocalFacts(context)};"Measured current device capabilities."}},
            enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-device-facts")){Text("Refresh measured device")}
        facts?.let{d->
            Text(d.model,style=MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Android API",d.api.toString(),Modifier.weight(1f))
                AdvancedStat("Logical CPUs",d.cores.toString(),Modifier.weight(1f))
            }
            Note("Reported ABIs · "+d.abis.joinToString())
            if(d.ram>0){
                Text("RAM available · "+memoryLabel(d.available)+" / "+memoryLabel(d.ram))
                LinearProgressIndicator(progress={(d.available.toDouble()/d.ram).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            }
            if(d.storage>0){
                Text("Data volume free · "+memoryLabel(d.free))
                LinearProgressIndicator(progress={(d.free.toDouble()/d.storage).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            }
            SectionHeading("Hardware features")
            d.features.forEach{(name,yes)->
                Row(Modifier.fillMaxWidth().glass(radius=5).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                    Icon(if(yes)Icons.Outlined.CheckCircle else Icons.Outlined.Info,null,Modifier.size(21.dp),tint=if(yes)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(name,Modifier.weight(1f).padding(horizontal=6.dp))
                    Text(if(yes)"Reported" else "Not reported",style=MaterialTheme.typography.labelSmall)
                }
            }
            SectionHeading("Display metrics")
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Current resource pixels","${d.widthPx} × ${d.heightPx}",Modifier.weight(1f))
                AdvancedStat("Window DP","${d.widthDp} × ${d.heightDp}",Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Density DPI",d.dpi.toString(),Modifier.weight(1f))
                AdvancedStat("Font scale",d.fontScale.toString(),Modifier.weight(1f))
            }
            Note(d.orientation+" · Resource metrics describe this app configuration; not a hardware refresh-rate or full display measurement.")
        }
    }
}

@Composable
private fun Bench.advancedOwnedStoragePanel(){
    val context=LocalContext.current
    var result by remember{mutableStateOf(emptyList<OwnedStorageTotal>())}
    AdvancedStationCard("App storage inspector","Aggregate AstraCode-owned directories only",Icons.Outlined.Storage){
        Button({action("Measure owned app storage"){
            result=withContext(Dispatchers.IO){
                listOf("App files" to context.filesDir,"Cache" to context.cacheDir,"Protected local records" to context.noBackupFilesDir)
                    .map{(label,file)->measureOwnedTree(label,file)}
            }
            "Measured owned storage without displaying file contents."
        }},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-owned-storage")){Text("Measure accessible storage")}
        val total=result.sumOf{it.bytes}
        result.forEach{row->
            Text(row.label+" · "+memoryLabel(row.bytes))
            if(total>0)LinearProgressIndicator(progress={(row.bytes.toDouble()/total).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
            Note("${row.count} files"+if(row.limited)" · bounded scan; partial result"else "")
        }
        Note("No storage outside AstraCode is scanned. For an explicitly authorized debuggable test app, Testing → Files provides the existing run-as browser; other application sandboxes remain inaccessible.")
    }
}

@Composable
private fun Bench.advancedIntentPanel(pkg:String){
    val context=LocalContext.current
    var raw by remember(pkg){mutableStateOf("")}
    var result by remember(pkg){mutableStateOf("")}
    AdvancedStationCard("Local intent tester","Package-scoped ACTION_VIEW only",Icons.Outlined.Launch){
        OutlinedTextField(raw,{raw=it.take(1800);result=""},label={Text("Test link · app scheme or HTTP(S)")},modifier=Modifier.fillMaxWidth().testTag("advanced-intent-link"),singleLine=true,enabled=idle)
        val allowed=runCatching{developmentIntent(pkg,raw)}.isSuccess
        OutlinedButton({
            val intent=developmentIntent(pkg,raw)
            action("Inspect test intent resolution"){
                val resolved=withContext(Dispatchers.IO){intent.resolveActivity(context.packageManager)}
                result=resolved?.flattenToShortString()?.let{"Visible handler · "+it}?:"No visible matching activity. Android package visibility can limit this result."
                result
            }
        },enabled=idle&&allowed,modifier=Modifier.fillMaxWidth().testTag("advanced-intent-check")){Text("Check visible handler")}
        Button({
            val intent=developmentIntent(pkg,raw)
            action("Launch explicitly selected test link"){
                check(gate.review("Open test deep link?",pkg+"\n"+raw+"\nThe target app can execute its own actions, including network requests. Use a test account and an appropriate local link.","Launch"))
                val uri=intent.data
                try{
                    if(uri?.scheme in setOf("http","https")&&AstraOfflineNetwork.literalLoopback(uri?.host))context.startActivity(intent)
                    else AstraOfflineNetwork.beginExternal().use{context.startActivity(intent)}
                    result="Intent dispatched to the selected application; outcome depends on its handler."
                }catch(_:ActivityNotFoundException){result="No activity accepted this test link.";error(result)}
                result
            }
        },enabled=idle&&allowed,modifier=Modifier.fillMaxWidth().testTag("advanced-intent-launch")){Text("Review and launch")}
        if(result.isNotBlank())Note(result)
        Note("This tool does not send extras, grant URI access, invoke explicit private components or bypass Android permissions. In AstraOffline, only literal loopback HTTP(S) dispatch is available; an external application's own network behavior is not controlled here. Dispatch does not confirm successful handling.")
    }
}

@Composable
internal fun Bench.advancedWorkspacePage(access:ChatAccess){
    var tab by remember(run.workspace){mutableStateOf("Dashboard")}
    AdvancedPicker("workspace-tab",listOf("Dashboard","Panels","Session","Scratchpad","Notebook","Kanban","Time","Heatmap","Compare","Help"),tab,idle){tab=it;report=""}
    when(tab){
        "Dashboard"->advancedDashboardPanel()
        "Panels"->advancedFloatingPanel(access)
        "Session"->advancedSessionPanel(access)
        "Scratchpad"->advancedScratchpadPanel()
        "Notebook"->advancedNotebookPanel()
        "Kanban"->advancedBoardPanel()
        "Time"->advancedTimePanel()
        "Heatmap"->advancedActivityHeatmapPanel()
        "Compare"->advancedWorkspaceComparePanel(access)
        "Help"->advancedWorkspaceHelpPanel()
    }
}

private suspend fun ProjectRecords.loadBoard():List<WorkspaceBoardTask> = withContext(Dispatchers.IO){
    val data=read("advanced-workspace-board-v1");require(data.size<=48)
    data.values.map{WorkspaceBoardTask.parse(it)}.sortedBy{it.title}
}
private suspend fun ProjectRecords.loadTime():List<WorkspaceTimeEntry> = withContext(Dispatchers.IO){
    val data=read("advanced-workspace-time-v1");require(data.size<=160)
    data.values.map{WorkspaceTimeEntry.parse(it)}.sortedByDescending{it.at}
}

@Composable
private fun Bench.advancedDashboardPanel(){
    var state by remember(run.workspace){mutableStateOf(WorkspaceDashboardState.initial())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var error by remember(run.workspace){mutableStateOf("")}
    var sourceCount by remember{mutableStateOf<Int?>(null)}
    var sourceBytes by remember{mutableStateOf<Long?>(null)}
    var board by remember{mutableStateOf<List<WorkspaceBoardTask>?>(null)}
    var times by remember{mutableStateOf<List<WorkspaceTimeEntry>?>(null)}
    var latestRows by remember{mutableStateOf<List<AstraOperation>?>(null)}
    var edit by remember{mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        try{
            val saved=withContext(Dispatchers.IO){run.records.read("advanced-workspace-dashboard-v1")["layout"]}
            state=saved?.let{WorkspaceDashboardState.parse(it)}?:WorkspaceDashboardState.initial()
            loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){error="Could not read saved dashboard layout."}
    }
    AdvancedStationCard("Project Dashboard","Local measured widgets, saved per workspace",Icons.Outlined.Dashboard){
        Text(run.storage.displayName,style=MaterialTheme.typography.titleLarge)
        Button({action("Refresh measured project dashboard"){
            sourceCount=null;sourceBytes=null;board=null;times=null;latestRows=null
            authorize(ChatTool.READ,"Measure eligible saved project text.")
            val files=withAdvancedStorageRead(storage){readSources()};sourceCount=files.size;sourceBytes=files.values.sumOf{it.toByteArray().size.toLong()}
            board=records.loadBoard();times=records.loadTime();latestRows=operationLedger.read()
            "Refreshed eligible saved-text snapshot, local task board, tracked time and retained operation receipts."
        }},enabled=idle&&loaded,modifier=Modifier.fillMaxWidth().testTag("advanced-dashboard-measure")){Text("Refresh actual measurements")}
        if(error.isNotBlank())Note(error)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Arrange dashboard widgets",Modifier.weight(1f));Switch(edit,{edit=it},enabled=loaded&&idle,modifier=Modifier.testTag("advanced-dashboard-edit"))
        }
        state.order.forEach{widget->
            if(edit){
                Row(Modifier.fillMaxWidth().glass(radius=6).padding(5.dp),verticalAlignment=Alignment.CenterVertically){
                    Checkbox(widget !in state.hidden,{state=state.visible(widget,it)},enabled=loaded&&idle)
                    Text(widget,Modifier.weight(1f))
                    TextButton({state=state.move(widget,-1)},enabled=idle&&state.order.indexOf(widget)>0){Text("Up")}
                    TextButton({state=state.move(widget,1)},enabled=idle&&state.order.indexOf(widget)<state.order.lastIndex){Text("Down")}
                }
            }
            if(widget !in state.hidden){
                when(widget){
                    "Files"->AdvancedStat("Eligible saved text (bounded)",sourceCount?.let{it.toString()+" files · "+memoryLabel(sourceBytes?:0)}?:"Not measured",Modifier.fillMaxWidth())
                    "Tasks"->AdvancedStat("Not yet done",board?.count{it.column!=WorkspaceBoardColumn.DONE}?.toString()?:"Not measured",Modifier.fillMaxWidth())
                    "Recent activity"->AdvancedStat("Retained operation records",latestRows?.size?.toString()?:"Not measured",Modifier.fillMaxWidth())
                    "Tracked time"->AdvancedStat("Saved manual timer entries",times?.let{durationLabel(it.sumOf{row->row.durationMs})}?:"Not measured",Modifier.fillMaxWidth())
                }
            }
        }
        if(edit)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton({state=WorkspaceDashboardState.initial()},enabled=idle&&loaded,modifier=Modifier.weight(1f)){Text("Reset")}
            Button({action("Save dashboard arrangement"){
                withContext(Dispatchers.IO){records.save("advanced-workspace-dashboard-v1",mapOf("layout" to state.json()))}
                edit=false;"Saved dashboard layout."
            }},enabled=idle&&loaded,modifier=Modifier.weight(1f).testTag("advanced-dashboard-save")){Text("Save layout")}
        }
        if(!edit&&state.hidden.size==state.order.size)Note("All widgets are hidden. Turn on Arrange to restore them.")
        Note("Eligible source snapshots exclude protected, unsupported or oversized content; this is not a full storage census.")
    }
}

@Composable
private fun Bench.advancedFloatingPanel(access:ChatAccess){
    val context=LocalContext.current
    var mode by remember(run.workspace){mutableStateOf("Terminal")}
    val defaults=remember{mapOf("Terminal" to (0f to 0f),"Preview" to (1f to 0f),"Diagnostics" to (0f to 1f))}
    var positions by remember(run.workspace){mutableStateOf(defaults)}
    var visiblePanels by remember(run.workspace){mutableStateOf(setOf("Terminal"))}
    var layoutLoaded by remember(run.workspace){mutableStateOf(false)}
    var layoutError by remember(run.workspace){mutableStateOf("")}
    var terminalInput by remember{mutableStateOf("pwd")}
    var terminalResult by remember{mutableStateOf("")}
    var previewPath by remember{mutableStateOf("index.html")}
    var previewHtml by remember{mutableStateOf<String?>(null)}
    var diagnostics by remember{mutableStateOf(emptyList<AstraOperation>())}
    LaunchedEffect(run.workspace){
        try{
            val layout=withContext(Dispatchers.IO){run.records.read("advanced-workspace-floating-v1")}
            positions=defaults.mapValues{(name,position)->
                fun coordinate(axis:String,fallback:Float)=layout["$axis.$name"]?.toFloatOrNull()?.takeIf{it.isFinite()&&it in 0f..1f}?:fallback
                coordinate("x",position.first) to coordinate("y",position.second)
            }
            visiblePanels=layout["visible"]?.split(',')?.filter{it in defaults}?.toSet()?:setOf("Terminal")
            mode=layout["panel"].orEmpty().takeIf{it in defaults}?: "Terminal"
            layoutLoaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){layoutError="Could not read saved panel position."}
    }
    AdvancedStationCard("Floating development panels","Drag the title grip or use accessible corner buttons",Icons.Outlined.ViewQuilt){
        AdvancedPicker("floating-mode",listOf("Terminal","Preview","Diagnostics"),mode,idle){mode=it;visiblePanels=visiblePanels+it}
        Row(verticalAlignment=Alignment.CenterVertically){
            Text("Show "+mode+" pane",Modifier.weight(1f))
            Switch(mode in visiblePanels,{enabled->visiblePanels=if(enabled)visiblePanels+mode else visiblePanels-mode},enabled=idle&&layoutLoaded)
        }
        Note("Multiple panes may overlap on a small phone. Choose a pane to bring it to front, hide it, or reposition its saved grip.")
        when(mode){
            "Terminal"->{
                OutlinedTextField(terminalInput,{terminalInput=it.take(512);terminalResult=""},label={Text("One local command")},singleLine=true,enabled=idle,
                    modifier=Modifier.fillMaxWidth().testTag("advanced-floating-command"))
                Button({
                    val script=terminalInput
                    action("Run reviewed floating command"){
                        check(gate.review("Run this reviewed project command?",script+"\nUses the configured terminal permissions and project runtime. A shell command may modify files or attempt network access.","Run"))
                        terminalResult=""
                        val result=command(script,privateOutput=true)
                        terminalResult=cleaned(result.text).takeLast(12_000)
                        check(result.ok){"Command failed. See the private output in its pane."}
                        "Command reported exit success."
                    }
                },enabled=idle&&access.privateProject&&terminalInput.isNotBlank()&&terminalInput==cleaned(terminalInput)&&terminalInput.none{it.isISOControl()},
                    modifier=Modifier.fillMaxWidth().testTag("advanced-floating-run")){Text("Review and run")}
                TextButton(access.openTerminal,enabled=idle){Text("Open full interactive terminal")}
            }
            "Preview"->{
                OutlinedTextField(previewPath,{previewPath=it.take(240);previewHtml=null},label={Text("Saved HTML source path")},singleLine=true,
                    enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-floating-html"))
                Button({
                    val path=previewPath
                    action("Load isolated floating HTML preview"){
                        check(path.endsWith(".html",true)||path.endsWith(".htm",true))
                        authorize(ChatTool.READ,"Read the selected saved static HTML source.")
                        val html=withAdvancedStorageRead(storage){withContext(Dispatchers.IO){requireNotNull(projectText(storage,path)){"Choose a saved eligible HTML file."}}}
                        require(html.length<=160_000){"Choose HTML under 160,000 characters for this pane."}
                        previewHtml=html;"Loaded saved static HTML into a network-isolated viewer."
                    }
                },enabled=idle&&previewPath.isNotBlank(),modifier=Modifier.fillMaxWidth().testTag("advanced-floating-preview")){Text("Load local static HTML")}
                Note("The floating mini-preview is intentionally static. Scripts, external requests, file URLs and navigation are disabled.")
            }
            "Diagnostics"->Button({action("Read local operation diagnostics"){diagnostics=operationLedger.read().take(12);"Updated retained operation receipts."}},
                enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-floating-diagnostics")){Text("Refresh diagnostics")}
        }
        if(layoutError.isNotBlank())Note(layoutError)
        BoxWithConstraints(Modifier.fillMaxWidth().height(300.dp).glass(radius=8).padding(4.dp)){
            val width=(maxWidth*0.84f).coerceAtMost(maxWidth)
            val panelHeight=244.dp
            val horizontal=maxWidth-width;val vertical=maxHeight-panelHeight
            val density=androidx.compose.ui.platform.LocalDensity.current
            val dx=with(density){horizontal.toPx()}.coerceAtLeast(0f)
            val dy=with(density){vertical.toPx()}.coerceAtLeast(0f)
            defaults.keys.filter{it in visiblePanels}.forEach{panel->key(panel){
            val position=positions.getValue(panel)
            Surface(Modifier.offset{IntOffset((dx*position.first).roundToInt(),(dy*position.second).roundToInt())}.width(width).height(panelHeight)
                .zIndex(if(panel==mode)2f else 1f).testTag("advanced-floating-frame-"+panel.lowercase()),shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh,shadowElevation=4.dp){
                Column(Modifier.fillMaxSize().padding(6.dp)){
                    Row(Modifier.fillMaxWidth().height(36.dp).pointerInput(dx,dy,panel){
                        detectDragGestures(onDragStart={mode=panel}){change,amount->
                            change.consume()
                            val prior=positions.getValue(panel)
                            val x=if(dx>0)(prior.first+amount.x/dx).coerceIn(0f,1f)else prior.first
                            val y=if(dy>0)(prior.second+amount.y/dy).coerceIn(0f,1f)else prior.second
                            positions=positions+(panel to (x to y))
                        }
                    }.testTag("advanced-floating-grip-"+panel.lowercase()),verticalAlignment=Alignment.CenterVertically){
                        Icon(Icons.Outlined.DragHandle,null,Modifier.size(20.dp))
                        Text(panel,Modifier.weight(1f).padding(horizontal=6.dp),style=MaterialTheme.typography.titleSmall)
                    }
                    HorizontalDivider()
                    when(panel){
                        "Terminal"->SelectionContainer{
                            Text(terminalResult.ifBlank{"Ready for an explicit local command."},Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(5.dp),
                                style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)
                        }
                        "Preview"->{
                            val html=previewHtml
                            if(html==null)Note("Load a saved HTML file.")
                            else key(html){SafeFloatingHtml(html,Modifier.weight(1f).fillMaxWidth())}
                        }
                        "Diagnostics"->Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Note(run.status)
                            diagnostics.forEach{item->Text(item.phase.name+" · "+item.label,style=MaterialTheme.typography.bodySmall)}
                        }
                    }
                }
            }
            }}
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            listOf("Top left" to (0f to 0f),"Top right" to (1f to 0f),"Bottom left" to (0f to 1f),"Bottom right" to (1f to 1f)).forEach{(label,xy)->
                OutlinedButton({positions=positions+(mode to xy)},enabled=layoutLoaded&&idle&&mode in visiblePanels){Text(label)}
            }
        }
        Button({action("Save floating panel position"){
            val layout=mapOf("panel" to mode,"visible" to visiblePanels.sorted().joinToString(","))+positions.flatMap{(name,xy)->listOf("x.$name" to xy.first.toString(),"y.$name" to xy.second.toString())}.toMap()
            withContext(Dispatchers.IO){records.save("advanced-workspace-floating-v1",layout)}
            "Saved shown panes, active pane and bounded independent normalized positions."
        }},enabled=layoutLoaded&&idle,modifier=Modifier.fillMaxWidth().testTag("advanced-floating-layout-save")){Text("Save panel layout")}
    }
}

@Suppress("SetJavaScriptEnabled")
@Composable
private fun SafeFloatingHtml(html:String,modifier:Modifier){
    val context=LocalContext.current
    val lifecycle=remember{StaticPreviewRendererState<WebView>()}
    var rendererGone by remember{mutableStateOf(false)}
    if(rendererGone){
        Column(modifier.padding(6.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Note("The HTML preview renderer stopped. The workspace and source are unchanged.")
            OutlinedButton({if(lifecycle.restart())rendererGone=false}){Text("Reload static preview")}
        }
        return
    }
    AndroidView(modifier=modifier,factory={
        WebView(context).apply{
            settings.javaScriptEnabled=false
            settings.domStorageEnabled=false
            settings.allowFileAccess=false
            settings.allowContentAccess=false
            settings.blockNetworkLoads=true
            webViewClient=object:WebViewClient(){
                override fun shouldOverrideUrlLoading(view:WebView,request:WebResourceRequest)=true
                override fun shouldInterceptRequest(view:WebView,request:WebResourceRequest):WebResourceResponse?{
                    return if(request.url.scheme=="data")null else WebResourceResponse("text/plain","UTF-8",ByteArrayInputStream(ByteArray(0)))
                }
                override fun onRenderProcessGone(view:WebView,detail:RenderProcessGoneDetail):Boolean{
                    // Returning true prevents Android's default activity/process crash. The
                    // failed view is removed on recomposition and destroyed by onRelease.
                    if(lifecycle.lose(view)){
                        view.visibility=android.view.View.GONE
                        rendererGone=true
                    }
                    return true
                }
            }
            lifecycle.attach(this)
            loadDataWithBaseURL(null,html,"text/html","UTF-8",null)
        }
    },onRelease={released->
        lifecycle.release(released)
        runCatching{released.stopLoading()};runCatching{released.destroy()}
    },update={})
}

private data class WorkspaceCaretReceipt(val path:String,val digest:String,val line:Int,val column:Int){
    init{require(astraValidLink(AstraLink.Source(path,line,column))&&digest.matches(Regex("[a-f0-9]{64}")))}
    fun map()=mapOf("path" to path,"digest" to digest,"line" to line.toString(),"column" to column.toString())
    companion object{
        fun read(raw:Map<String,String>):WorkspaceCaretReceipt?=if(raw.isEmpty())null else WorkspaceCaretReceipt(
            raw.getValue("path"),raw.getValue("digest"),raw.getValue("line").toInt(),raw.getValue("column").toInt())
    }
}

@Composable
private fun Bench.advancedSessionPanel(access:ChatAccess){
    var caret by remember(run.workspace){mutableStateOf<WorkspaceCaretReceipt?>(null)}
    var tabs by remember(run.workspace){mutableStateOf<SmartTabSession?>(null)}
    var stateError by remember(run.workspace){mutableStateOf("")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    LaunchedEffect(run.workspace){
        try{
            val pair=withContext(Dispatchers.IO){SmartTabStore.read(run.records) to WorkspaceCaretReceipt.read(run.records.read("advanced-workspace-caret-v1"))}
            tabs=pair.first;caret=pair.second;loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){stateError="Could not read saved workspace recovery state."}
    }
    AdvancedStationCard("Session layout recovery","Saved tab paths and exact position in eligible saved text",Icons.Outlined.History){
        if(stateError.isNotBlank())Note(stateError)
        val saveTabs=access.saveWorkspaceTabs
        val restoreTabs=access.restoreWorkspaceTabs
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton({saveTabs?.invoke()},enabled=idle&&loaded&&saveTabs!=null,modifier=Modifier.weight(1f).testTag("advanced-session-save-tabs")){Text("Save editor tabs")}
            OutlinedButton({restoreTabs?.invoke()},enabled=idle&&loaded&&restoreTabs!=null,modifier=Modifier.weight(1f).testTag("advanced-session-restore-tabs")){Text("Restore tabs")}
        }
        OutlinedButton({action("Refresh saved editor session"){tabs=withContext(Dispatchers.IO){SmartTabStore.read(records)};"Refreshed saved tab metadata."}},
            enabled=idle&&loaded,modifier=Modifier.fillMaxWidth()){Text("Read saved tab order")}
        tabs?.let{saved->
            saved.paths.forEach{path->Note((if(path==saved.active)"Active · "else "")+saved.metadata.label(path)+path)}
        }
        Note("The editor’s existing tab restore keeps drafts, pins and groups without automatically evicting open buffers. Save panel positions from Panels.")
        Button({action("Capture active saved editor cursor"){
            check(!dirty()){"Save drafts before capturing a cursor checkpoint."}
            val path=latest?.invoke()?.editor?:error("Open a saved editor file first.")
            authorize(ChatTool.READ,"Read current saved editor source and capture its cursor.")
            val source=editorSource?.invoke()?:error("Open an eligible workspace text file.")
            val index=this.caret().coerceIn(0,source.length)
            val stored=withAdvancedStorageRead(storage){withContext(Dispatchers.IO){projectText(storage,path)}}
            check(stored==source){"The editor differs from saved source."}
            val prefix=source.substring(0,index)
            val checkpoint=WorkspaceCaretReceipt(path,contentId(source.toByteArray()),prefix.count{it=='\n'}+1,
                index-(prefix.lastIndexOf('\n')+1)+1)
            withContext(Dispatchers.IO){records.save("advanced-workspace-caret-v1",checkpoint.map())}
            caret=checkpoint;"Saved exact line and column in the current saved file."
        }},enabled=idle&&loaded&&access.editor!=null,modifier=Modifier.fillMaxWidth().testTag("advanced-session-save-caret")){Text("Save active cursor")}
        caret?.let{saved->
            Note(saved.path+" · line "+saved.line+" · column "+saved.column)
            Button({action("Restore verified saved editor cursor"){
                check(!dirty()){"Save drafts before navigating to the saved cursor."}
                authorize(ChatTool.READ,"Verify the unchanged saved cursor source before opening.")
                val found=withAdvancedStorageRead(storage){withContext(Dispatchers.IO){projectText(storage,saved.path)}}
                check(found!=null&&contentId(found.toByteArray())==saved.digest){"Saved source changed; choose a fresh cursor checkpoint."}
                val jump=access.jumpWorkspaceCursor?:error("Exact cursor navigation is unavailable.")
                jump(saved.path,saved.line,saved.column)
                "Opened the unchanged file at its saved line and column."
            }},enabled=idle&&loaded&&access.jumpWorkspaceCursor!=null,modifier=Modifier.fillMaxWidth().testTag("advanced-session-restore-caret")){Text("Open at saved cursor")}
        }
        Note("No old file content overwrites a newer file. A changed file invalidates exact cursor restoration.")
    }
}

@Composable
private fun Bench.advancedScratchpadPanel(){
    var text by remember(run.workspace){mutableStateOf("")}
    var saved by remember(run.workspace){mutableStateOf("")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var stateError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{
            val value=withContext(Dispatchers.IO){run.records.read("advanced-workspace-scratchpad-v1")["text"].orEmpty()}
            require(value.length<=32000&&value==cleaned(value));text=value;saved=value;loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){stateError="Scratchpad read failed; existing data is not overwritten."}
    }
    AdvancedStationCard("Project scratchpad","Private experiments, not project files",Icons.Outlined.Edit){
        if(stateError.isNotBlank())Note(stateError)
        OutlinedTextField(text,{text=it.take(32000)},label={Text("Notes or experimental code")},modifier=Modifier.fillMaxWidth().heightIn(min=180.dp).testTag("advanced-scratchpad-input"),
            maxLines=12,enabled=loaded&&idle)
        Note("${text.length}/32000 characters · "+if(text==saved)"Saved or empty"else "Unsaved scratchpad changes")
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            OutlinedButton({text=saved},enabled=idle&&loaded,modifier=Modifier.weight(1f)){Text("Revert draft")}
            Button({
                val draft=text
                action("Save encrypted scratchpad"){
                    withContext(Dispatchers.IO){
                        require(draft==cleaned(draft)&&'\u0000' !in draft){"Remove sensitive credential-like material before saving."}
                        records.save("advanced-workspace-scratchpad-v1",mapOf("text" to draft))
                    }
                    saved=draft;"Saved independently of project files."
                }
            },enabled=idle&&loaded&&text!=saved,modifier=Modifier.weight(1f).testTag("advanced-scratchpad-save")){Text("Save")}
        }
        Note("Only explicit Save persists this draft. Nothing in the scratchpad is automatically compiled, sent to an AI, or written to source.")
    }
}

@Composable
private fun Bench.advancedNotebookPanel(){
    var cells by remember(run.workspace){mutableStateOf(emptyList<WorkspaceNotebookCell>())}
    var outputs by remember(run.workspace){mutableStateOf(emptyMap<String,String>())}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var stateError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{
            val raw=withContext(Dispatchers.IO){run.records.read("advanced-workspace-notebook-v1")["cells"]}
            cells=raw?.let{value->org.json.JSONArray(value).let{rows->
                require(rows.length()<=12);List(rows.length()){WorkspaceNotebookCell.parse(rows.getString(it))}
            }}?:emptyList()
            require(cells.distinctBy{it.id}.size==cells.size&&cells.all{it.source==cleaned(it.source)});loaded=true
        }catch(cancel:CancellationException){throw cancel}catch(_:Exception){stateError="Notebook read failed. Existing notebook is not overwritten."}
    }
    AdvancedStationCard("Executable code notebook","Fresh bounded JavaScript isolate for each cell",Icons.Outlined.Code){
        if(stateError.isNotBlank())Note(stateError)
        Note("Each cell is independent: no filesystem, DOM, network, shell or shared variables. Requires a compatible Android System WebView sandbox; no privileged fallback.")
        OutlinedButton({cells=cells+WorkspaceNotebookCell.create("'Hello AstraCode'")},enabled=idle&&loaded&&cells.size<12,modifier=Modifier.fillMaxWidth().testTag("advanced-notebook-add")){Text("Add JavaScript cell")}
        cells.forEachIndexed{index,cell->key(cell.id){
            Column(Modifier.fillMaxWidth().glass(radius=8).padding(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Cell "+(index+1),Modifier.weight(1f),style=MaterialTheme.typography.labelLarge)
                    IconButton({cells=cells.filter{it.id!=cell.id};outputs=outputs-cell.id},enabled=idle){Icon(Icons.Outlined.Delete,"Remove cell")}
                }
                OutlinedTextField(cell.source,{source->
                    val edit=source.filter{it!='\u0000'}.take(6000)
                    cells=cells.map{if(it.id==cell.id)it.copy(source=edit)else it};outputs=outputs-cell.id
                },label={Text("JavaScript expression")},modifier=Modifier.fillMaxWidth().testTag("advanced-notebook-cell-"+index),maxLines=6,enabled=idle)
                Button({
                    val id=cell.id;val script=cell.source
                    action("Execute isolated notebook cell"){
                        require(withContext(Dispatchers.Default){script==cleaned(script)}){"Remove sensitive credential-like text first."}
                        authorize(ChatTool.SANDBOX,"Run one reviewed local notebook cell in a compatible isolate.")
                        check(gate.review("Run this isolated JavaScript cell?",script+"\nFresh sandbox with bounded heap and time; no project files or network.","Execute"))
                        outputs=outputs-id
                        val output=SnippetSandbox.evaluate(app,script)
                        outputs=outputs+(id to cleaned(output).take(5200))
                        "Cell evaluation completed."
                    }
                },enabled=idle&&cell.source.isNotBlank(),modifier=Modifier.fillMaxWidth().testTag("advanced-notebook-run-"+index)){Text("Review and execute")}
                outputs[cell.id]?.let{SelectionContainer{Text(it,style=MaterialTheme.typography.bodySmall,fontFamily=FontFamily.Monospace)}}
            }
        }}
        Button({action("Save notebook source cells"){
            withContext(Dispatchers.IO){
                require(cells.all{it.source==cleaned(it.source)}){"Remove sensitive credential-like text before saving."}
                val encoded=org.json.JSONArray(cells.map{it.json()}).toString()
                records.save("advanced-workspace-notebook-v1",mapOf("cells" to encoded))
            }
            "Saved ordered cell sources only. Results and execution consent are not persisted."
        }},enabled=idle&&loaded,modifier=Modifier.fillMaxWidth().testTag("advanced-notebook-save")){Text("Save notebook")}
    }
}

@Composable
private fun Bench.advancedBoardPanel(){
    var tasks by remember(run.workspace){mutableStateOf(emptyList<WorkspaceBoardTask>())}
    var title by remember(run.workspace){mutableStateOf("")}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var stateError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{tasks=run.records.loadBoard();loaded=true}
        catch(cancel:CancellationException){throw cancel}catch(_:Exception){stateError="Could not read local board."}
    }
    fun persist(next:List<WorkspaceBoardTask>,label:String){
        action(label){
            require(next.size<=48&&next.distinctBy{it.id}.size==next.size)
            withContext(Dispatchers.IO){records.save("advanced-workspace-board-v1",next.associate{it.id to it.json()})}
            tasks=next
            "Local board saved."
        }
    }
    AdvancedStationCard("Local Kanban board","Offline, explicit task state",Icons.Outlined.ViewWeek){
        if(stateError.isNotBlank())Note(stateError)
        val columns=WorkspaceBoardColumn.entries
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            columns.forEach{column->AdvancedStat(column.label,tasks.count{it.column==column}.toString(),Modifier.weight(1f))}
        }
        OutlinedTextField(title,{title=it.take(160)},label={Text("New task title")},enabled=loaded&&idle,singleLine=true,
            modifier=Modifier.fillMaxWidth().testTag("advanced-kanban-title"))
        Button({
            val task=WorkspaceBoardTask.create(title);persist(tasks+task,"Add task to project board");title=""
        },enabled=idle&&loaded&&tasks.size<48&&runCatching{WorkspaceBoardTask.create(title)}.isSuccess,modifier=Modifier.fillMaxWidth().testTag("advanced-kanban-add")){Text("Add to To do")}
        // Horizontal columns remain scrollable on a small portrait phone.
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            columns.forEach{column->
                Column(Modifier.width(240.dp).glass(radius=8).padding(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    BlueprintLabel(column.label.uppercase())
                    val rows=tasks.filter{it.column==column}
                    if(rows.isEmpty())Note("No tasks")
                    rows.forEach{task->
                        Column(Modifier.fillMaxWidth().glass(radius=6).padding(8.dp)){
                            Text(task.title)
                            Row(verticalAlignment=Alignment.CenterVertically){
                                TextButton({
                                    val previous=columns.getOrNull(column.ordinal-1)?:column
                                    persist(tasks.map{if(it.id==task.id)it.copy(column=previous)else it},"Move task back")
                                },enabled=idle&&column.ordinal>0){Text("←")}
                                TextButton({
                                    val next=columns.getOrNull(column.ordinal+1)?:column
                                    persist(tasks.map{if(it.id==task.id)it.copy(column=next)else it},"Move task forward")
                                },enabled=idle&&column.ordinal<columns.lastIndex){Text("→")}
                                Spacer(Modifier.weight(1f))
                                IconButton({
                                    action("Review removal of local board task"){
                                        check(gate.review("Remove this board task?",task.title+"\nProject source and execution history are unchanged.","Remove"))
                                        val next=tasks.filter{it.id!=task.id}
                                        withContext(Dispatchers.IO){records.save("advanced-workspace-board-v1",next.associate{it.id to it.json()})}
                                        tasks=next;"Removed selected local task."
                                    }
                                },enabled=idle){Icon(Icons.Outlined.Delete,"Remove task")}
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun durationLabel(ms:Long):String{
    val seconds=ms.coerceAtLeast(0)/1000
    return "${seconds/3600}h ${(seconds%3600)/60}m ${seconds%60}s"
}

@Composable
private fun Bench.advancedTimePanel(){
    var entries by remember(run.workspace){mutableStateOf(emptyList<WorkspaceTimeEntry>())}
    var task by remember(run.workspace){mutableStateOf("")}
    var start by remember(run.workspace){mutableStateOf<Long?>(null)}
    var wallStart by remember(run.workspace){mutableLongStateOf(0L)}
    var elapsed by remember(run.workspace){mutableLongStateOf(0L)}
    var loaded by remember(run.workspace){mutableStateOf(false)}
    var stateError by remember(run.workspace){mutableStateOf("")}
    LaunchedEffect(run.workspace){
        try{entries=run.records.loadTime();loaded=true}
        catch(cancel:CancellationException){throw cancel}catch(_:Exception){stateError="Could not read recorded sessions."}
    }
    LaunchedEffect(start){
        val began=start?:return@LaunchedEffect
        while(isActive){elapsed=(SystemClock.elapsedRealtime()-began).coerceIn(0L,86_400_000L);delay(500)}
    }
    AdvancedStationCard("Development time tracker","Opt-in measured work sessions",Icons.Outlined.Schedule){
        if(stateError.isNotBlank())Note(stateError)
        OutlinedTextField(task,{task=it.take(120)},label={Text("Task or activity")},singleLine=true,enabled=idle&&loaded&&start==null,
            modifier=Modifier.fillMaxWidth().testTag("advanced-time-task"))
        AdvancedStat("Current timer",durationLabel(elapsed),Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Button({wallStart=System.currentTimeMillis();start=SystemClock.elapsedRealtime();elapsed=0L},enabled=idle&&loaded&&start==null&&entries.size<160&&runCatching{
                WorkspaceTimeEntry.record(task,1L,1L)
            }.isSuccess,modifier=Modifier.weight(1f).testTag("advanced-time-start")){Text("Start")}
            Button({
                val began=start?:return@Button
                val elapsedMs=(SystemClock.elapsedRealtime()-began).coerceIn(1L,86_400_000L)
                val saved=WorkspaceTimeEntry.record(task,wallStart,elapsedMs)
                action("Record measured development time"){
                    val next=(listOf(saved)+entries)
                    require(next.size<=160)
                    withContext(Dispatchers.IO){records.save("advanced-workspace-time-v1",next.associate{it.id to it.json()})}
                    entries=next;start=null;elapsed=0L;task=""
                    "Added a measured timer entry."
                }
            },enabled=idle&&loaded&&start!=null,modifier=Modifier.weight(1f).testTag("advanced-time-stop")){Text("Stop & save")}
        }
        if(start!=null)TextButton({start=null;elapsed=0L},enabled=idle){Text("Discard current timer")}
        AdvancedStat("Saved session total",durationLabel(entries.sumOf{it.durationMs}),Modifier.fillMaxWidth())
        entries.take(40).forEach{entry->
            Row(Modifier.fillMaxWidth().glass(radius=5).padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                Text(entry.task,Modifier.weight(1f));Text(durationLabel(entry.durationMs),style=MaterialTheme.typography.labelMedium)
            }
        }
        Note("Explicit stopwatch, measured by monotonic clock. It does not infer active editing. Stop and save before closing this panel; sessions are capped at 24 hours and an interrupted/uncompleted timer is not silently counted.")
    }
}

@Composable
private fun Bench.advancedActivityHeatmapPanel(){
    var buckets by remember(run.workspace){mutableStateOf(emptyList<Pair<java.time.LocalDate,Int>>())}
    var timeBuckets by remember(run.workspace){mutableStateOf(emptyList<Pair<java.time.LocalDate,Int>>())}
    AdvancedStationCard("Project activity heatmap","Calendar from retained operation receipts and recorded sessions",Icons.Outlined.CalendarMonth){
        Button({action("Build local 28-day activity calendar"){
            val rows=operationLedger.read().filter{it.kind=="TASK"}
            val sessions=records.loadTime();val now=System.currentTimeMillis()
            buckets=dayBuckets(rows.map{it.at},now);timeBuckets=dayBuckets(sessions.map{it.at},now)
            "Summarized retained activity and recorded sessions."
        }},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-heatmap-refresh")){Text("Refresh calendar")}
        if(buckets.isNotEmpty()){
            ActivityCalendar("Development operations",buckets)
            ActivityCalendar("Recorded work sessions",timeBuckets)
        }
        Note("Counts include retained task attempts, not successful builds only. Older receipts outside the bounded journal and unsaved timers are not counted.")
    }
}

@Composable
private fun ActivityCalendar(label:String,days:List<Pair<java.time.LocalDate,Int>>){
    SectionHeading(label)
    days.chunked(7).forEach{week->
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
            week.forEach{(date,count)->
                val intensity=(kotlin.math.ln((count+1).toDouble())/kotlin.math.ln(20.0)).toFloat().coerceIn(0f,1f)
                val color=androidx.compose.ui.graphics.lerp(MaterialTheme.colorScheme.surfaceContainerHigh,MaterialTheme.colorScheme.primaryContainer,intensity)
                Column(Modifier.weight(1f).background(color,MaterialTheme.shapes.small).border(1.dp,MaterialTheme.colorScheme.outlineVariant,MaterialTheme.shapes.small).padding(4.dp),
                    horizontalAlignment=Alignment.CenterHorizontally){
                    Text(date.dayOfMonth.toString(),style=MaterialTheme.typography.labelSmall)
                    Text(count.toString(),style=MaterialTheme.typography.titleSmall)
                }
            }
        }
    }
    if(days.isNotEmpty())Note(days.first().first.toString()+" – "+days.last().first.toString())
}

@Composable
private fun Bench.advancedWorkspaceComparePanel(access:ChatAccess){
    val context=LocalContext.current
    var diff by remember(run.workspace){mutableStateOf<List<WorkspaceDiffRow>?>(null)}
    var sourceSizes by remember(run.workspace){mutableStateOf(0 to 0)}
    var filter by remember{mutableStateOf("")}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri:Uri?->
        if(uri!=null)action("Compare selected project folder"){
            check(gate.review("Compare authorized project folder?","Read bounded eligible saved text and configuration from this workspace and the explicitly selected folder. Compare hashes locally; no source edits or external AI.","Compare"))
            authorize(ChatTool.READ,"Read eligible saved text hashes from the selected project trees.")
            diff=null
            val currentText=withAdvancedStorageRead(storage){readSources()}
            val current=withContext(Dispatchers.Default){currentText.mapValues{contentId(it.value.toByteArray())}}
            val other=withAdvancedDocumentRead(uri){withContext(Dispatchers.IO){
                SafWorkspaceStorage(context,uri).use{source->projectSources(source).mapValues{contentId(it.value.toByteArray())}}
            }}
            sourceSizes=current.size to other.size
            diff=withContext(Dispatchers.Default){workspaceDigestDiff(current,other)}
            "Compared eligible text from two project snapshots."
        }
    }
    AdvancedStationCard("Workspace comparison","Read-only comparison of two authorized source trees",Icons.Outlined.CompareArrows){
        Button({launcher.launch(null)},enabled=idle,modifier=Modifier.fillMaxWidth().testTag("advanced-workspace-compare-pick")){Text("Choose comparison folder")}
        Note("Choose a local project folder using Android's folder picker. AstraOffline allows this scan only through recognized local Android providers; other providers may require their own connectivity. Private app folders not exposed by the provider cannot be read through it.")
        diff?.let{rows->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                AdvancedStat("Current eligible",sourceSizes.first.toString(),Modifier.weight(1f))
                AdvancedStat("Comparison eligible",sourceSizes.second.toString(),Modifier.weight(1f))
            }
            SectionHeading("${rows.size} differing eligible paths")
            OutlinedTextField(filter,{filter=it.take(100)},label={Text("Filter paths")},singleLine=true,modifier=Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().heightIn(max=320.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
                rows.filter{it.path.contains(filter,true)}.take(240).forEach{row->
                    Row(Modifier.fillMaxWidth().glass(radius=5).padding(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){Text(safeDeviceDisplay(row.path,300),style=MaterialTheme.typography.bodySmall);Note(row.kind)}
                        if(row.kind!="Only comparison")TextButton({access.openFile?.invoke(row.path)},enabled=access.openFile!=null&&idle&&astraValidLink(AstraLink.File(row.path))){Text("Open current")}
                    }
                }
            }
        }
        Note("Only eligible saved text/configuration is compared, using SHA-256. A path absent from either bounded snapshot is not proof of deletion. Binaries, protected files and unsupported content are excluded.")
    }
}

private val workstationHelp = linkedMapOf(
    "Workspace & Editor" to "Open a project in Explorer. The Editor command palette offers source search, syntax and refactoring. Workstations opens focused tools. AstraWorkspace can save tabs and active cursor, arrange widgets, and store private notes.",
    "Terminal & toolchains" to "Open Terminal for the real shell. Tools downloads install supported packages while connected, with progress when reported. AstraTerminal Pro and AstraToolchain expose command and dependency tools for compatible local runtimes. Review commands; arbitrary project code is not an OS sandbox.",
    "Build & install" to "APK build & release uses compatible local runtimes and cached dependencies. Inspect build readiness, run tests, create a fresh signed artifact with your selected signing key and verify it before installation. A missing dependency cannot be downloaded offline.",
    "Git & recovery" to "AstraGit Pro provides local version-control tools in Git projects. Save a checkpoint before destructive changes. AstraVault stores supported revisions and recovery records; backups and restore are explicitly reviewed.",
    "Testing & Android device" to "AstraLab supports authorized ADB, test runs and real diagnostics. AstraDevice pairs only devices you control, filters selected app logs, inspects visible builds and permissions, and compares local APKs. Android sandbox limits remain.",
    "Network & offline mode" to "AstraNetwork inspects authorized test endpoints. AstraOffline blocks supported app-managed external requests; disconnect Wi-Fi/data for strict isolation. Loopback services and user-reviewed native commands have different scopes.",
    "Preview & assets" to "AstraPreview provides compatible local previews. AstraAssets inspects and creates supported project resources without uploading source. Check generated edits and retain original files.",
    "Architecture & automation" to "AstraArchitect visualizes supported source/module information. AstraAutomation and related execution tools run reviewed local workflows with recorded outcomes, not assumed success.",
    "Workspace productivity" to "AstraWorkspace shows measured dashboard widgets, movable development panels, saved tab and cursor state, independent scratch notes, isolated notebook cells, local Kanban, manual timers, activity calendar and read-only folder comparison.",
    "AI & privacy" to "Online provider AI is optional and requires a configured provider. Standalone greetings omit app-added context; coding tasks may send reviewed context. Local offline features do not require any AI provider or bundled LLM.",
    "Troubleshooting" to "Check tool availability, device architecture, available disk and RAM. Review actual command exit, build/test and artifact evidence. Preserve files and use supported recovery tools rather than uninstalling or clearing app data."
)

@Composable
private fun Bench.advancedWorkspaceHelpPanel(){
    var search by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf<String?>(null)}
    AdvancedStationCard("Global offline help center","Built-in guidance plus your saved documentation",Icons.Outlined.HelpOutline){
        OutlinedTextField(search,{search=it.take(120);selected=null},label={Text("Search AstraCode help")},singleLine=true,
            modifier=Modifier.fillMaxWidth().testTag("advanced-help-search"))
        val rows=workstationHelp.filter{(title,body)->title.contains(search,true)||body.contains(search,true)}
        if(rows.isEmpty())Note("No matching built-in guide.")
        rows.forEach{(title,body)->
            OutlinedButton({selected=if(selected==title)null else title},modifier=Modifier.fillMaxWidth().testTag("advanced-help-topic-"+workstationHelp.keys.indexOf(title))){Text(title)}
            if(selected==title)Text(body,style=MaterialTheme.typography.bodyMedium)
        }
    }
    LocalDocumentationHub(run.records,allowOnline=false)
}
