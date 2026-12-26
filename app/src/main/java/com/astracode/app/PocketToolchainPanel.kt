package com.astracode.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.astracode.ui.theme.glass
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import com.astracode.connectors.AstraOfflineNetwork
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

@Composable
internal fun Bench.pocketToolchainPanel(settings:Map<String,String>,stageGradle:(String)->Unit,stageSdk:(String)->Unit,includeSdk:Boolean=true){
    val context=androidx.compose.ui.platform.LocalContext.current
    var opened by remember{mutableStateOf(false)}
    var archive by remember(run.workspace){mutableStateOf<Uri?>(null)}
    var version by remember{mutableStateOf("")}
    var sha by remember{mutableStateOf("")}
    var known by remember(run.workspace){mutableStateOf<List<PocketGradleDistribution>>(emptyList())}
    val pick=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){archive=it}
    OutlinedButton({opened=!opened},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)
        .semantics{ stateDescription=if(opened)"Expanded" else "Collapsed" },enabled=idle,
        shape=MaterialTheme.shapes.large){
        Icon(Icons.Outlined.Build,null,Modifier.size(20.dp))
        Text(if(opened)"Hide local compiler & SDK manager" else "Local compiler & SDK manager",
            Modifier.weight(1f).padding(horizontal=10.dp),style=MaterialTheme.typography.titleSmall)
        Icon(if(opened)Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
    }
    if(!opened)return
    Note("Inspect supported installed compilers and cached tools locally. The existing Offline development packs and Shared verified dependency pool manage APT and Python package closure. In AstraOffline, choose an archive from a known built-in local document provider; other providers may need internet. This manager adds verified local Gradle distribution ZIP import, wrapper-cache reuse and reviewed pinned Android SDK downloads/cache restore.")
    task("Probe installed compiler versions"){
        val script=envScript(settings.filterKeys{it in pocketToolKeys})+pocketToolchainProbe()
        check(gate.review("Review local compiler probes",script+"\nInstalled executables only, no package installation or update. Output is evidence of the probe, not project compatibility.","Probe"))
        val result=command(script)
        check(result.ok){"Compiler probe did not finish."}
        result.text.take(18000)
    }
    task("Inspect local Gradle distribution registry"){
        val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
        known=withContext(Dispatchers.IO){pocketGradleDistributions(home)}
        val cache=withContext(Dispatchers.IO){
            pocketPrivateDirectory(home,".astra-gradle/archives",false).listFiles().orEmpty().filter{
                it.name.matches(Regex("[a-f0-9]{64}\\.zip"))&&it.isFile&&it.canonicalFile==it.absoluteFile
            }.take(101).map{it.name+" · "+it.length()+" bytes"}
        }
        known.size.toString()+" available Gradle home candidates (actual version checked before offline execution).\nVerified import archive filenames / sizes:\n"+
            cache.take(100).joinToString("\n")+(if(cache.size>100)"\nAdditional entries omitted." else "")
    }
    known.forEach{distribution->
        Note(distribution.version+" · "+distribution.source)
        button("Stage Gradle "+distribution.version+" · "+distribution.home.parentFile!!.name){
            stageGradle(distribution.home.absolutePath)
            report="Gradle home draft selected. Verify exact project version in offline readiness before use."
        }
    }
    Note("Import a local Gradle ZIP with a SHA-256 obtained independently from a trusted source or the project's verified wrapper properties. Matching checksum detects changed bytes, not publisher identity. A compatible JDK and dependency cache are still required.")
    OutlinedTextField(version,{version=it.take(24)},label={Text("Gradle version (example 8.14.3)")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    OutlinedTextField(sha,{sha=it.lowercase().trim().take(64)},label={Text("Expected SHA-256 (64 hex)")},enabled=idle,singleLine=true,modifier=Modifier.fillMaxWidth())
    button(if(archive==null)"Choose cached Gradle ZIP" else "Change selected ZIP"){pick.launch(arrayOf("application/zip","application/octet-stream","*/*"))}
    task("Review & install selected Gradle ZIP",archive!=null&&sha.matches(Regex("[a-f0-9]{64}"))&&version.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}"))){
        val uri=requireNotNull(archive);val requestedVersion=version;val digest=sha
        val staged=withContext(Dispatchers.IO){Files.createTempFile(app.cacheDir.canonicalFile.toPath(),"astra-gradle-import-",".zip").toFile()}
        try{
            val bytes=guardedDevelopmentArchiveRead(uri){withContext(Dispatchers.IO){
                val count=requireNotNull(app.contentResolver.openInputStream(uri)).use{copyPocketToolArchive(it,staged)}
                require(staged.inputStream().use{cacheDigest(it)}==digest){"Selected archive differs from expected checksum."};count
            }}
            check(gate.review("Install verified local Gradle distribution?","Gradle "+requestedVersion+"\n"+bytes+" bytes · SHA-256 "+digest+
                "\nExtract bounded archive into a new private tool home only. Existing version never overwritten; no compiler or network run.","Install locally"))
            val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
            val installed=withContext(Dispatchers.IO){installPocketGradleArchive(home,staged,requestedVersion,digest)}
            known=withContext(Dispatchers.IO){pocketGradleDistributions(home)}
            stageGradle(installed.home.absolutePath)
            archive=null
            "Local archive verified and installed; selected as Gradle profile draft. Exact local version and actual build still need a readiness check."
        }finally{withContext(Dispatchers.IO){staged.delete()}}
    }
    if(includeSdk)pocketSdkPanel(stageSdk)
}

/** Shared SDK archive manager, exposed directly on Toolchains in both release variants. */
@Composable
internal fun Bench.pocketSdkPanel(stageSdk:(String)->Unit,showTransfer:Boolean=true){
    val context=androidx.compose.ui.platform.LocalContext.current
    SectionHeading("Android SDK 36 downloads & cache")
    Note("Download each pinned Google SDK component, then choose Restore cached component to install it. Standard and Direct APKs can restore these archives after explicit SDK license approval. Linux host binaries inside build-tools may not run on Android: install compatible Android-native JDK and AAPT2 packages in Direct, or use an explicitly authorized compatible runtime.")
    LaunchedEffect(context){ToolTransfers.initialize(context)}
    if(showTransfer)ManagedToolTransferPanel()
    var download by remember{mutableStateOf<PocketSdkComponent?>(null)}
    var downloadNotice by remember{mutableStateOf("")}
    if(AstraOfflineNetwork.enabled)Note("AstraOffline is on. Cached SDK components can still be restored; reconnect explicitly before downloading.")
    else if(ToolTransfers.state?.recoveryRequired==true)Note("Inspect the previous native package state above before starting another transfer. Cached SDK components can still be restored.")
    else if(!ToolTransfers.canStart())Note("Finish, resume or cancel the previous transfer before downloading another component.")
    if(downloadNotice.isNotBlank())Note(downloadNotice)
    pocketSdkComponents.forEach{component->
        Column(Modifier.fillMaxWidth().glass(radius=18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                ToolIcon("Android SDK")
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(component.destination,style=MaterialTheme.typography.titleSmall)
                    Note("Google repository · SHA-256 pinned")
                }
            }
            OutlinedButton({download=component},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("sdk-download-"+component.destination),
                enabled=idle&&!AstraOfflineNetwork.enabled&&ToolTransfers.canStart()){Text("Download "+component.destination)}
        }
    }
    download?.let{component->
        AlertDialog(onDismissRequest={download=null},title={Text("Download "+component.destination+"?")},
            text={Column{
                Note("Downloads only "+component.archiveName+" from dl.google.com. It may require substantial storage and bandwidth. Resume requires a matching strong HTTP validator and range; a changed resource restarts. A pinned checksum must match before the archive is available to restore.")
                TextButton({ runCatching { context.openBrowser("https://developer.android.com/studio#downloads") } }){Text("Review Android SDK license")}
                Note("Confirm only if you accept the applicable Android SDK license.")
            }},confirmButton={TextButton({
                download=null
                downloadNotice=if(idle&&ToolTransfers.start(context,ToolTransferSpec.sdk(component)))""
                    else "Download not started. Check AstraOffline and any earlier operation before accepting again."
            }){Text("Accept and download")}},
            dismissButton={TextButton({download=null}){Text("Cancel")}})
    }
    task("Inspect cached SDK 36 components"){
        val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
        withContext(Dispatchers.IO){
            pocketSdkComponents.joinToString("\n"){component->
                val source=runCatching{cachedPocketSdkArchive(home,component)}.getOrNull()
                val sdk=File(home,"android-sdk/"+component.destination)
                val proof=File(sdk,component.proof)
                component.destination+" · "+(if(proof.isFile&&proof.canonicalFile==proof.absoluteFile)"installed component file visible" else "not installed")+
                    " · "+(if(source==null)"cached ZIP unavailable" else if(source.inputStream().use{cacheDigest(it)}==component.sha)"cached ZIP exact SHA verified" else "cached ZIP checksum differs")
            }
        }
    }
    pocketSdkComponents.forEach{component->
        task("Restore cached "+component.destination,allowed=ToolTransfers.state?.active!=true){
            val home=withContext(Dispatchers.IO){pocketPrivateDirectory(app.filesDir.canonicalFile,"terminal/home",true)}
            val source=withContext(Dispatchers.IO){cachedPocketSdkArchive(home,component).also{require(it.inputStream().use{cacheDigest(it)}==component.sha){"Cached SDK ZIP checksum mismatch."}}}
            check(gate.review("Restore verified cached Android SDK component?",component.destination+"\n"+source.length()+" bytes · SHA-256 "+component.sha+
                "\nConfirm you accept the applicable Android SDK license. Restore the exact local cached archive to a new component directory; no network or overwrite.","Accept and restore locally"))
            withContext(Dispatchers.IO){installPocketSdkArchive(home,component)}
            stageSdk(File(home,"android-sdk").absolutePath)
            "Restored local "+component.destination+". Android SDK home staged. Check real compiler compatibility and build before use."
        }
    }
}
