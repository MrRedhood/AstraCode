package com.astracode.app

import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.astracode.connectors.ActivityKind
import kotlinx.coroutines.*
import java.io.File

private const val cacheSlot="verified-artifact-cache"
@Composable
internal fun Bench.verifiedBuildCachePanel(settings:Map<String,String>){
    var opened by remember{mutableStateOf(false)}
    OutlinedButton({opened=!opened},enabled=idle){Text(if(opened)"Close verified build cache" else "Smart verified build accelerator")}
    if(!opened)return
    Note("Opt-in reusable local artifact cache for trusted reproducible builds with recognized dependency locks. Hash all bounded regular project inputs outside known generated/cache directories (including binary assets), exact build/test scripts, observed toolchain and device platform. A cache miss must execute real build and tests, produce fresh output and keep checked inputs unchanged. A match restores only digest-verified bytes to a new output path; it is a prior successful build, not a new test run. Hidden/external/ignored generated dependencies and mutable network state cannot be proven hermetic. Debug/non-signing artifacts only; no overwrite.")
    task("Review build or reuse verified artifact",listOf("compile","verify","output").all{settings[it]?.isNotBlank()==true}){
        require(ChatTool.READ in enabled() && ChatTool.TERMINAL in enabled())
        check(!dirty() && !pending)
        val root=projectRoot().canonicalFile
        val configured=settings+benchSettings.filterKeys{it in setOf(ENV_PROFILE_KEY,ENV_ACTIVE_KEY)}
        val script=envScript(configured)+"set -e\n"+settings.getValue("compile")+"\n"+settings.getValue("verify")
        val output=checkedOutput(settings.getValue("output"))
        require(output.split('/').any{it in setOf("build","dist","target")}){"Use a generated output directory."}
        require(!output.contains("release",ignoreCase=true)){"Use non-signing/debug artifacts only."}
        val sources=withContext(Dispatchers.IO){projectSources(storage)}
        require(cacheHasRecognizedLock(sources.keys)){"A recognized dependency lock or verification manifest is required."}
        val before=withContext(Dispatchers.IO){artifactInputFingerprint(root)}
        val tools=command(envScript(configured)+VERSION_CHECK,privateOutput=true)
        check(tools.ok)
        val platform=android.os.Build.SUPPORTED_ABIS.joinToString()+"/"+android.os.Build.VERSION.SDK_INT
        val key=artifactCacheKey(before,script,tools.text,output,platform)
        val cacheRoot=File(app.filesDir.canonicalFile,"verified-artifacts/"+contentId(workspace.toByteArray()).take(32))
        val stored=withContext(Dispatchers.IO){records.read(cacheSlot)}
        val prior=stored[key]?.let{VerifiedArtifactCacheReceipt.decode(it)}
        if(prior!=null){
            require(prior.key==key && prior.input==before.digest && prior.output==output)
            withContext(Dispatchers.IO){verifiedCacheArtifact(cacheRoot,prior)}
            check(gate.review("Reuse verified prior build artifact?",
                "Exact observed input SHA "+before.digest+" · "+before.files+" files\nArtifact SHA "+prior.hash+" · "+prior.size+" bytes. Previous build/test command succeeded. Restore a new artifact copy under build/astracode; no fresh build/test claim.","Restore cache"))
            require(ChatTool.CREATE in enabled())
            require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==before){"Input changed before restore."}
            withContext(Dispatchers.IO){ProjectAiRuleMemory(app,workspace).read().checkMutation(listOf(artifactCacheDestination(prior)))}
            val copied=withContext(Dispatchers.IO){restoreVerifiedArtifact(cacheRoot,root,prior)}
            refresh(mapOf(copied to ActivityKind.CREATED))
            "Cache hit: restored verified prior artifact "+copied+". No new build/test run."
        }else{
            require(stored.size<12){"This workspace already has 12 recorded artifacts; use a normal build or manage local cache."}
            check(gate.review("Build and cache verified output?",
                "Observed "+before.files+" regular inputs · SHA "+before.digest+"\nTrusted reproducible commands:\n"+script+"\nOutput "+output+". Copies up to 96 MiB of fresh non-signing artifact to private local cache only after successful build/test and unchanged checked inputs.","Build and cache"))
            require(withContext(Dispatchers.IO){artifactInputFingerprint(root)}==before){"Inputs changed before build."}
            val previous=withContext(Dispatchers.IO){
                val file=File(root,output)
                if(file.exists()){
                    require(file.canonicalFile==file.absoluteFile && file.isFile && file.length()<=cacheArtifactLimit)
                    file.lastModified() to file.inputStream().use{digestStream(it)}
                }else null
            }
            val start=System.currentTimeMillis()
            val built=command(script);check(built.ok){"Build/test command failed. No cache saved."}
            val afterTools=command(envScript(configured)+VERSION_CHECK,privateOutput=true)
            check(afterTools.ok && afterTools.text==tools.text){"Observed toolchain changed during build."}
            val receipt=withContext(Dispatchers.IO){
                require(artifactInputFingerprint(root)==before){"Checked inputs changed during build."}
                val file=freshFile(root,output,start)
                require(file.length() in 1..cacheArtifactLimit)
                val hash=file.inputStream().use{digestStream(it)}
                require(previous==null || previous.first!=file.lastModified() || previous.second!=hash){"Build left the previous output untouched; cache not saved."}
                if(output.endsWith(".apk",true))verifyReturnedBuildArchive(file,"apk")
                else if(output.endsWith(".aab",true))verifyReturnedBuildArchive(file,"aab")
                VerifiedArtifactCacheReceipt(key,before.digest,output,hash,file.length(),System.currentTimeMillis()).also{
                    saveVerifiedArtifact(cacheRoot,file,it)
                    records.save(cacheSlot,stored+(key to it.encode()))
                }
            }
            "Cache miss: built and tested actual output, saved verified artifact SHA "+receipt.hash+". Matching future inputs can reuse the prior output."
        }
    }
}
