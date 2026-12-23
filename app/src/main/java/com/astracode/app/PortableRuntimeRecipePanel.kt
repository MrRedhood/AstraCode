package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

@Composable
internal fun Bench.runtimeRecipePanel(profile:DevProfile,loadDraft:(RuntimeRecipe)->Unit) {
    var open by remember { mutableStateOf(false) }
    var recipe by remember(run.workspace) { mutableStateOf<RuntimeRecipe?>(null) }
    var fileBusy by remember(run.workspace) { mutableStateOf(false) }
    var export by remember(run.workspace) { mutableStateOf<String?>(null) }
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val available=idle && !fileBusy && export==null
    fun localPaths(kind:DevProfile)=listOf("jdk","sdk","gradle","node","python").associateWith{key->
        if(kind==profile)get(key) else cfg[kind.name+"."+key].orEmpty()
    }
    val importer=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri->
        fileBusy=false
        if(uri!=null)scope.launch {
            fileBusy=true
            try {
                val imported=withContext(Dispatchers.IO) {
                    val bytes=requireNotNull(context.contentResolver.openInputStream(uri)).use { input->
                        val output=ByteArrayOutputStream();val buffer=ByteArray(8192)
                        while(true){val size=input.read(buffer);if(size<0)break;require(output.size()+size<=400000);output.write(buffer,0,size)}
                        output.toByteArray()
                    }
                    val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                    RuntimeRecipe.decode(text)
                }
                recipe=imported;report="Imported recipe for "+imported.profile.title+". No command or setting applied."
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){report="Portable environment recipe is invalid or unsupported."}
            finally { fileBusy=false }
        }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri->
        val exact=export;export=null
        if(uri!=null && exact!=null)scope.launch {
            fileBusy=true
            try {
                withContext(Dispatchers.IO){requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use{it.write(exact.toByteArray());it.flush()}}
                report="Portable environment recipe exported."
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){report="Could not export recipe."}
            finally{fileBusy=false}
        }
    }
    OutlinedButton({open=!open},enabled=available){Text(if(open)"Close environment recipe" else "Portable environment recipe")}
    if(!open)return
    Note("Capture an observed compatible runtime, recognized manifest fingerprints, tool/package versions and reviewed build/test commands. Local runtime paths and secret settings are not exported. This is a reproducible recipe, not a filesystem image. On another project/device, compare first, optionally restore exact missing supported Debian/Termux packages by reviewed plan, then stage a verified matching profile.")
    OutlinedButton({
        val compile=get("compile");val verify=get("verify");val output=get("output");val paths=localPaths(profile)
        action("Capture runtime recipe") {
            val files=withContext(Dispatchers.IO){projectSources(storage)}
            val candidate=requireNotNull(detectRuntimeCandidates(files).singleOrNull{it.profile==profile}){"Select a recognized project stack first."}
            val requirements=runtimeRequirements(candidate,files)
            val observed=command(envScript(paths)+recipeProbe(requirements),privateOutput=true)
            check(observed.ok)
            recipe=makeRuntimeRecipe(requirements,files,parseRecipeObservation(observed.text),compile,verify,output)
            "Captured compatible environment recipe. Review before saving/exporting."
        }
    },enabled=available){Text("Capture current observed environment")}
    Row {
        TextButton({fileBusy=true;importer.launch(arrayOf("application/json","text/plain"))},enabled=available){Text("Import file")}
        TextButton({
            action("Load private runtime recipe") {
                val saved=withContext(Dispatchers.IO){records.read("runtime-recipe")["recipe"]}
                recipe=saved?.let{RuntimeRecipe.decode(it)}
                if(recipe==null)"No private runtime recipe saved." else "Private recipe loaded; settings unchanged."
            }
        },enabled=available){Text("Load snapshot")}
    }
    recipe?.let { candidate->
        Note(candidate.profile.title+" · "+candidate.platform+" · "+candidate.manifests.size+" manifest hashes")
        Note(candidate.versions.toSortedMap().entries.joinToString{it.key+" "+it.value})
        Note(candidate.packages.size.toString()+" captured supported packages: "+candidate.packages.keys.sorted().joinToString())
        Note("Build: "+candidate.compile+"\nTest: "+candidate.verify+"\nOutput: "+candidate.output)
        Row {
            TextButton({
                val encoded=candidate.encode()
                action("Save private runtime snapshot") {
                    val exists=withContext(Dispatchers.IO){records.read("runtime-recipe").isNotEmpty()}
                    if(exists)check(gate.review("Replace private runtime recipe snapshot?","Only the saved environment recipe is replaced. No packages or project files modified.","Replace"))
                    withContext(Dispatchers.IO){records.save("runtime-recipe",mapOf("recipe" to encoded))}
                    "Saved encrypted workspace runtime recipe."
                }
            },enabled=available){Text("Save snapshot")}
            TextButton({export=candidate.encode();exporter.launch("astra-runtime-recipe.json")},enabled=available){Text("Export recipe")}
        }
        fun probeAndCompare(restore:Boolean,stage:Boolean) {
            val paths=localPaths(candidate.profile)
            action(if(restore)"Restore exact missing recipe packages" else "Verify portable runtime recipe") {
                val files=withContext(Dispatchers.IO){projectSources(storage)}
                val detected=requireNotNull(detectRuntimeCandidates(files).singleOrNull{it.profile==candidate.profile}){"Matching project stack not found."}
                val requirements=runtimeRequirements(detected,files)
                suspend fun inspect():RecipeObservation {
                    val result=command(envScript(paths)+recipeProbe(requirements),privateOutput=true)
                    check(result.ok);return parseRecipeObservation(result.text)
                }
                var observation=inspect()
                var comparison=compareRuntimeRecipe(candidate,requirements,files,observation)
                if(restore) {
                    require(comparison.sameInputs && observation.apt && comparison.conflictingPackages.isEmpty() && comparison.missingPackages.isNotEmpty()) {
                        "Exact project/platform match and missing supported packages required; installed version conflicts are never changed."
                    }
                    require(candidate.versions.all{(tool,value)->observation.runtime.versions[tool]?.toString().let{it==null || it==value}}) {
                        "Existing tool version differs. Rebind local executable paths; no packages changed."
                    }
                    val requested=comparison.missingPackages
                    val simulation=command(aptRecipeCommand(requested,true),privateOutput=true);check(simulation.ok)
                    val plan=parseAptRecipePlan(requested,simulation.text)
                    check(gate.review("Install exact missing runtime packages?",
                        "This changes the selected local package-manager environment, not just this project. Existing upgrades/removals are rejected. Exact simulated packages (including dependencies):\n"+
                            plan.toSortedMap().entries.joinToString("\n"){it.key+"="+it.value}+"\nNo repository refresh. Downloads may be needed. Package installation is not rolled back automatically.","Install exact plan"))
                    val again=command(aptRecipeCommand(plan,true),privateOutput=true);check(again.ok)
                    require(parseAptRecipePlan(plan,again.text)==plan) { "Package plan changed; nothing installed." }
                    val installed=commandOnline(aptRecipeCommand(plan,false),privateOutput=true)
                    check(installed.ok) { "Package install failed; check the package manager before retrying. Partial external effects may exist." }
                    observation=inspect();comparison=compareRuntimeRecipe(candidate,requirements,files,observation)
                }
                if(stage && comparison.issues.isEmpty()) {
                    check(gate.review("Stage verified runtime recipe?",
                        "Matching observed platform, supported tool/package versions and manifest hashes. Draft only; no build run. Review exact commands:\n"+
                            candidate.compile+"\n"+candidate.verify+"\nOutput: "+candidate.output,"Stage profile draft"))
                    loadDraft(candidate)
                }
                if(comparison.issues.isEmpty())"Recipe matches current observed environment and recognized manifests."+(if(stage)" Draft selected; apply separately." else " No profile changed.")
                else "Recipe does not match:\n"+comparison.issues.joinToString("\n")
            }
        }
        OutlinedButton({probeAndCompare(false,false)},enabled=available){Text("Compare local environment")}
        OutlinedButton({probeAndCompare(true,false)},enabled=available){Text("Review restore missing exact packages")}
        OutlinedButton({probeAndCompare(false,true)},enabled=available){Text("Verify and stage profile draft")}
        TextButton({recipe=null;report="Recipe preview cleared. Saved snapshot and runtime unchanged."},enabled=available){Text("Clear preview")}
    }
}
