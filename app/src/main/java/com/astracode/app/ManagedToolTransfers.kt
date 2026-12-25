package com.astracode.app

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.astracode.connectors.AstraOfflineNetwork
import com.astracode.connectors.AiSecretRedactor
import kotlinx.coroutines.*
import java.io.File
import java.net.URL
import java.util.concurrent.atomic.AtomicReference

internal enum class ToolTransferPhase(val label:String){
    DOWNLOADING("Downloading"), INSTALLING("Installing verified packages"),
    STOPPING("Stopping download"), PAUSED("Paused"), FAILED("Needs attention"),
    CANCELLED("Cancelled"), COMPLETE("Completed")
}
internal data class ToolTransferProgress(val percent:Double?,val currentBytes:Long?=null,val totalBytes:Long?=null)

// Debian APT's documented Status-Fd protocol. Only bounded numeric fields are trusted.
internal fun aptTransferProgress(line:String,installing:Boolean):ToolTransferProgress?{
    if(line.length>4096)return null
    val pieces=line.split(':',limit=5)
    if(pieces.size<4||pieces[0]!=(if(installing)"pmstatus" else "dlstatus"))return null
    val token=pieces[1]
    val amountField=if(installing){
        if(!token.matches(Regex("[A-Za-z0-9.+_-]{1,100}")))return null
        // dpkg can identify packages as name:architecture. The free-text message may also
        // contain colons, so distinguish the numeric progress field before parsing it.
        if(pieces[2].toDoubleOrNull()!=null)pieces[2]
        else if(pieces.size==5&&pieces[2].matches(Regex("[a-z0-9][a-z0-9-]{0,30}")))pieces[3]
        else return null
    }else{
        if(token.toLongOrNull()?.let{it in 0..1_000_000L}!=true)return null
        pieces[2]
    }
    val amount=amountField.toDoubleOrNull()?:return null
    return amount.takeIf{it.isFinite()&&it in 0.0..100.0}?.let{ToolTransferProgress(it)}
}

internal data class ToolTransferSpec private constructor(
    val id:String,val label:String,val packages:List<String>,val sdk:PocketSdkComponent?
){
    companion object{
        fun validPackage(name:String)=name.matches(Regex("[a-z0-9][a-z0-9+.-]{0,65}"))
        fun apt(names:List<String>):ToolTransferSpec{
            require(names.size in 1..12&&names.distinct().size==names.size&&names.all{validPackage(it)})
            val group=PhoneRuntime.packages.firstOrNull{it.packages.split(' ')==names}
            return ToolTransferSpec("apt:"+names.joinToString(" "),group?.label?:names.joinToString(" · "),names.toList(),null)
        }
        fun sdk(component:PocketSdkComponent):ToolTransferSpec{
            require(component in pocketSdkComponents)
            return ToolTransferSpec("sdk:"+component.archiveName,"Android SDK "+component.destination,emptyList(),component)
        }
        fun restore(id:String):ToolTransferSpec?=runCatching{
            when{
                id.startsWith("apt:")->apt(id.removePrefix("apt:").split(' '))
                id.startsWith("sdk:")->sdk(pocketSdkComponents.single{it.archiveName==id.removePrefix("sdk:")})
                else->null
            }
        }.getOrNull()
    }
}

/** APT downloads authenticated packages into its own ordinary partial/archive cache.
 * We never suspend dpkg: cancellation only exists before the no-download installation phase.
 */
internal fun aptToolDownloadScript(packages:List<String>):String{
    val spec=ToolTransferSpec.apt(packages)
    val names=spec.packages.joinToString(" ")
    // A fresh signed index is required for the requested tool. A previous successful
    // install can have added a repository (e.g. TUR) or left an obsolete package index.
    // Update is part of the reviewed acquisition only, never the cached installation.
    return "set -eo pipefail\nexport LC_ALL=C\n_astra_apt update 1>&2\n_astra_apt install -y --download-only --no-remove -o APT::Status-Fd=3 "+names+" 3>&1 1>&2"
}
internal fun aptToolInstallScript(packages:List<String>):String{
    val spec=ToolTransferSpec.apt(packages)
    val names=spec.packages.joinToString(" ")
    val check=spec.packages.joinToString("\n"){name->
        val compiler=if(name in setOf("openjdk-17","openjdk-21"))
            " && \"\$PREFIX/lib/jvm/java-"+name.substringAfter('-')+"-openjdk/bin/javac\" -version" else ""
        "dpkg -s "+name+" | grep -qx 'Status: install ok installed' || exit 1\ndpkg-query -W "+name+compiler+" || exit 1"
    }
    // Call the activated binary directly. Do not refresh or download between review and cached install.
    return "set -eo pipefail\nexport LC_ALL=C\n_astra_bootstrap && _astra_activate || exit 1\n\"\$PREFIX/bin/apt-get\" install -y --no-download --no-remove -o APT::Status-Fd=3 "+names+" 3>&1 1>&2\n"+check
}

internal data class ToolTransferState(
    val spec:ToolTransferSpec,val phase:ToolTransferPhase,val elapsedMillis:Long,
    val startedAt:Long=0,val message:String="",val resumeAllowed:Boolean=false
){
    val active get()=phase in setOf(ToolTransferPhase.DOWNLOADING,ToolTransferPhase.INSTALLING,ToolTransferPhase.STOPPING)
    val elapsedNow get()=elapsedMillis+if(startedAt>0)(SystemClock.elapsedRealtime()-startedAt).coerceAtLeast(0) else 0
}

internal data class ToolJournalEntry(val target:String,val phase:ToolTransferPhase,val elapsedMillis:Long,val at:Long,val detail:String=""){
    init{require(ToolTransferSpec.restore(target)!=null&&elapsedMillis>=0&&at>0&&detail.length<=300)}
    val label get()=ToolTransferSpec.restore(target)?.label.orEmpty()
    fun encode()=org.json.JSONObject().put("target",target).put("phase",phase.name).put("elapsed",elapsedMillis).put("at",at).put("detail",detail)
    companion object{
        fun decode(value:org.json.JSONObject)=ToolJournalEntry(value.getString("target"),ToolTransferPhase.valueOf(value.getString("phase")),value.getLong("elapsed"),value.getLong("at"),value.optString("detail").take(300))
    }
}
internal fun readToolJournal(raw:String):List<ToolJournalEntry>{
    require(raw.length<=50000)
    val entries=org.json.JSONArray(raw);require(entries.length()<=40)
    return (0 until entries.length()).map{ToolJournalEntry.decode(entries.getJSONObject(it))}
}
internal fun writeToolJournal(entries:List<ToolJournalEntry>)=org.json.JSONArray().apply{entries.take(40).forEach{put(it.encode())}}.toString()

/** One app-managed tool transfer; the same state is visible again when returning from Chat.
 * Recovery metadata never starts network work automatically. A process lost in installation must be inspected.
 */
internal object ToolTransfers{
    private const val STORE="astra-managed-tool-download"
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var prefs:SharedPreferences?=null
    private var journalPrefs:SharedPreferences?=null
    var journal by mutableStateOf<List<ToolJournalEntry>>(emptyList())
        private set
    private var job:Job?=null
    private var pauseRequested=false
    var state by mutableStateOf<ToolTransferState?>(null)
        private set
    val progress=AtomicReference<ToolTransferProgress?>(null)

    fun initialize(context:Context){
        if(prefs!=null)return
        val saved=context.applicationContext.getSharedPreferences(STORE,Context.MODE_PRIVATE)
        prefs=saved
        journalPrefs=context.applicationContext.getSharedPreferences("astra-managed-tool-journal",Context.MODE_PRIVATE)
        journal=runCatching{readToolJournal(journalPrefs?.getString("entries","[]").orEmpty())}.getOrDefault(emptyList())
        val spec=ToolTransferSpec.restore(saved.getString("target","").orEmpty())?:return
        val phase=runCatching{ToolTransferPhase.valueOf(saved.getString("phase","").orEmpty())}.getOrNull()?:return
        val previous=saved.getLong("elapsed",0).coerceAtLeast(0)
        state=when(phase){
            ToolTransferPhase.DOWNLOADING,ToolTransferPhase.PAUSED->
                ToolTransferState(spec,ToolTransferPhase.PAUSED,previous,message="Previous download can be resumed. Its verified partial cache is rechecked; no new work started automatically.",resumeAllowed=true)
            ToolTransferPhase.STOPPING->if(saved.getBoolean("pause",false))
                ToolTransferState(spec,ToolTransferPhase.PAUSED,previous,message="Previous download was paused. Resume rechecks the local cache.",resumeAllowed=true) else null
            ToolTransferPhase.FAILED->if(saved.getBoolean("resumable",false))
                ToolTransferState(spec,ToolTransferPhase.PAUSED,previous,message="Previous acquisition failed. Resume rechecks the local cache.",resumeAllowed=true)
                else ToolTransferState(spec,phase,previous,message="An earlier installation was not verified. Inspect package-manager status before retrying.")
            ToolTransferPhase.INSTALLING->
                ToolTransferState(spec,ToolTransferPhase.FAILED,previous,message="An installation was interrupted; inspect installed package status in Terminal before retrying.")
            else->null
        }
        state?.let{current->
            if(journal.firstOrNull()?.let{it.target==current.spec.id&&it.phase==current.phase}!=true)record(current)
        }
    }
    private fun record(current:ToolTransferState){
        journal=(listOf(ToolJournalEntry(current.spec.id,current.phase,current.elapsedNow,System.currentTimeMillis(),
            when(current.phase){
                ToolTransferPhase.FAILED->if(current.resumeAllowed)"Acquisition not verified; inspect or resume." else "Installation not verified; inspect package status."
                ToolTransferPhase.PAUSED->"Acquisition paused; safe resume may be available."
                ToolTransferPhase.CANCELLED->"Acquisition cancelled."
                ToolTransferPhase.COMPLETE->if(current.spec.sdk!=null)"Pinned archive checksum verified." else "Installed package status verified."
                ToolTransferPhase.INSTALLING->"Authenticated APT cache installation began."
                else->"Managed acquisition started."
            }))+journal).take(40)
        journalPrefs?.edit()?.putString("entries",writeToolJournal(journal))?.apply()
    }
    private fun save(sync:Boolean=false){
        val value=state
        val editor=prefs?.edit()?:return
        if(value==null||value.phase in setOf(ToolTransferPhase.CANCELLED,ToolTransferPhase.COMPLETE))editor.clear()
        else editor.putString("target",value.spec.id).putString("phase",value.phase.name).putLong("elapsed",value.elapsedNow).putBoolean("resumable",value.resumeAllowed).putBoolean("pause",pauseRequested)
        if(sync)check(editor.commit()){"Could not save installer recovery state."} else editor.apply()
    }
    fun checkpoint(){if(state?.active==true)save()}
    fun canStart()=job==null&&state?.active!=true&&state?.phase!=ToolTransferPhase.PAUSED
    fun start(context:Context,spec:ToolTransferSpec):Boolean{
        initialize(context)
        if(!canStart()||AstraOfflineNetwork.enabled)return false
        run(context.applicationContext,spec,0L)
        return true
    }
    fun pause(){
        val current=state?:return
        if(current.phase!=ToolTransferPhase.DOWNLOADING||job?.isActive!=true)return
        pauseRequested=true
        state=current.copy(phase=ToolTransferPhase.STOPPING,message="Waiting for the downloader to stop safely…")
        save()
        job?.cancel()
    }
    fun cancel(){
        val current=state?:return
        if(current.phase==ToolTransferPhase.PAUSED || current.phase==ToolTransferPhase.FAILED&&current.resumeAllowed){
            state=current.copy(phase=ToolTransferPhase.CANCELLED,startedAt=0,message="Request cancelled. Shared partial/cache files were left for safe reuse.",resumeAllowed=false)
            progress.set(null);state?.let(::record);save();return
        }
        if(current.phase!=ToolTransferPhase.DOWNLOADING||job?.isActive!=true)return
        pauseRequested=false
        state=current.copy(phase=ToolTransferPhase.STOPPING,message="Waiting for the downloader to stop safely…")
        save()
        job?.cancel()
    }
    fun resume(context:Context):Boolean{
        initialize(context)
        val current=state?:return false
        if(AstraOfflineNetwork.enabled||job!=null||!current.resumeAllowed||current.phase !in setOf(ToolTransferPhase.PAUSED,ToolTransferPhase.FAILED))return false
        run(context.applicationContext,current.spec,current.elapsedMillis)
        return true
    }
    private fun run(context:Context,spec:ToolTransferSpec,elapsed:Long){
        if(job!=null)return
        pauseRequested=false
        progress.set(null)
        state=ToolTransferState(spec,ToolTransferPhase.DOWNLOADING,elapsed,SystemClock.elapsedRealtime(),
            "Checking the repository and existing local cache…")
        state?.let(::record)
        save()
        val next=scope.launch(start=CoroutineStart.LAZY){
            var installing=false
            try{
                // Keep one explicit external-session lease through acquisition and the approved package transaction.
                AstraOfflineNetwork.beginExternal().use{
                    if(spec.sdk!=null){
                        runInterruptible(Dispatchers.IO){
                            val home=pocketPrivateDirectory(context.filesDir.canonicalFile,"terminal/home",true)
                            val cache=pocketPrivateDirectory(home,".cache/astra-sdk",true)
                            val component=spec.sdk
                            downloadPinnedToolArchive(File(cache,component.archiveName),component.sha,
                                URL("https://dl.google.com/android/repository/"+component.archiveName),
                                AstraOfflineNetwork::openHttp,AstraOfflineNetwork::closeHttp){progress.set(it)}
                        }
                        ensureActive()
                    }else{
                        val shell=withContext(Dispatchers.IO){TermuxShell.get(context).also{check(it.developer){"Online APT requires the direct release in the primary Android profile."}}}
                        val result=runInterruptible(Dispatchers.IO){
                            shell.runner(shell.tmp).execute(aptToolDownloadScript(spec.packages),timeoutMillis=900_000L,
                                onOutputLine={line->aptTransferProgress(line,false)?.let(progress::set)})
                        }
                        check(result.succeeded){transferError(result.standardError,result.standardOutput,"Package download did not complete")}
                        ensureActive()
                        // No yield between the active check, phase change and disabling pause/cancel.
                        installing=true
                        state=state!!.copy(phase=ToolTransferPhase.INSTALLING,message="Installing from the authenticated APT cache. Please let this transaction finish.")
                        progress.set(null)
                        state?.let(::record)
                        save(sync=true)
                        val verified=runInterruptible(Dispatchers.IO){
                            shell.runner(shell.tmp).execute(aptToolInstallScript(spec.packages),timeoutMillis=900_000L,
                                onOutputLine={line->aptTransferProgress(line,true)?.let(progress::set)})
                        }
                        check(!verified.timedOut){"Package-manager transaction timed out. Check installed package status; installation may have changed the runtime."}
                        check(verified.succeeded){transferError(verified.standardError,verified.standardOutput,"Installation not verified; inspect package-manager status")}
                    }
                }
                finish(ToolTransferPhase.COMPLETE,if(spec.sdk!=null)
                    "Pinned archive verified and cached. Restore it with the SDK manager when ready."
                    else "Installed and verified package status.",false)
            }catch(cancelled:CancellationException){
                finish(if(pauseRequested)ToolTransferPhase.PAUSED else ToolTransferPhase.CANCELLED,
                    if(pauseRequested)"Paused safely. Resume rechecks native partial files and resumes if the server supports it; otherwise it downloads again."
                    else "Request cancelled. Shared partial/cache files were left for safe reuse.",pauseRequested)
                throw cancelled
            }catch(failure:Exception){
                finish(ToolTransferPhase.FAILED,AiSecretRedactor.redact(failure.message.orEmpty()).content.takeLast(1600)
                    .ifBlank{"Could not complete the tool operation"},!installing)
            }finally{
                try{
                    if(state?.active==true)finish(ToolTransferPhase.FAILED,
                        if(installing)"Installation outcome unavailable. Inspect package-manager status before retrying." else "Download interrupted; resume rechecks the cache.",!installing)
                }finally{progress.set(null);job=null}
            }
        }
        job=next
        // A cancelled LAZY job may never enter its body/finally. Keep the controller recoverable
        // even if the cancel tap races dispatch before the first instruction.
        next.invokeOnCompletion{
            scope.launch{
                if(job===next){
                    if(state?.active==true){
                        finish(if(pauseRequested)ToolTransferPhase.PAUSED else ToolTransferPhase.CANCELLED,
                            if(pauseRequested)"Download paused before starting." else "Download cancelled before starting.",pauseRequested)
                    }
                    progress.set(null)
                    job=null
                }
            }
        }
        next.start()
    }
    private fun finish(phase:ToolTransferPhase,message:String,resume:Boolean){
        val current=state?:return
        state=current.copy(phase=phase,elapsedMillis=current.elapsedNow,startedAt=0,message=message,resumeAllowed=resume)
        state?.let(::record)
        save()
    }
    private fun transferError(error:String,output:String,fallback:String)=AiSecretRedactor.redact(
        (error.ifBlank{output}).trim().takeLast(1800).ifBlank{fallback}).content
}
