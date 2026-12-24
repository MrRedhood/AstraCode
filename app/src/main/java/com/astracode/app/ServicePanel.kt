package com.astracode.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.astracode.filesystem.FileManagementSystem
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray

@Composable
internal fun Bench.servicesPage(initial:String="Backend",allowed:List<String> = listOf("Backend","Firebase","Supabase","API workflow","API explorer","SQLite migrations","Production feedback","Deployment pipeline","Render backend","Local data","Local servers","Node / Python")) {
    require(initial in allowed)
    var tab by remember(initial,allowed) { mutableStateOf(initial) }
    choices(allowed,tab) { tab=it; report=""; set("apiKey",""); set("pass",""); set("bearer","") }
    when(tab) {
        "Local data" -> offlineDataPage()
        "Local servers" -> offlineServerPage { tab="Node / Python" }
        "Node / Python" -> Column(Modifier.testTag("pocket-runtime-content")){pocketRuntimePage()}
        "SQLite migrations" -> databaseMigrationPage()
        "Production feedback" -> productionFeedbackPage()
        "Deployment pipeline" -> deploymentPipelinePage()
        "Render backend" -> renderBackendPage()
        "Backend" -> {
            Note("Generate a Flask REST API with SQLite, registration, expiring sessions, private CRUD endpoints, tests and a sample deployment file. Review the included README before deployment.")
            LaunchedEffect(Unit) { set("folder","backend");set("resource","items") }
            input("folder","New backend directory")
            input("resource","Resource name · plural")
            task("Generate service",get("folder").isNotBlank()) {
                val resource=get("resource")
                require(resource.matches(Regex("[a-z][a-z0-9_]{1,39}")) && resource !in setOf("register","login","logout","sessions","users","user","table","select","order","values","group","index")) { "Use a simple resource name such as orders" }
                val files=backend(get("folder")).mapValues { (_,v) -> v.replace("items",resource) }
                makeFiles(files)
                "Created "+files.keys.joinToString("\n")+"\nOpen the README for setup and tests."
            }
        }
        "Firebase","Supabase" -> {
            val cloud=CloudService.valueOf(tab)
            val firebase=cloud==CloudService.Firebase
            Note(if (firebase) "Read top-level keys under a Firebase Realtime Database collection." else "Read up to 10 rows under your Supabase database policies.")
            Note("Credentials stay in this form until used or closed. No data is sent to a model. Leave both sign-in fields empty for a public read.")
            input(tab+"base",if(firebase) "Realtime Database HTTPS URL" else "Supabase project URL")
            input("apiKey",if (firebase) "Web API key" else "Publishable key",2048,true)
            input(tab+"table",if(firebase) "Collection" else "Table")
            input("email","Email · optional")
            input("pass","Password · optional",500,true)
            task("Connect and read") {
                val origin=cloudOrigin(cloud,get(tab+"base"))
                check(gate.review("Connect to $tab?",origin+"\n"+get(tab+"table")+"\n"+(if(get("email").isBlank()) "Anonymous read" else "Sign in with the entered account"),"Connect"))
                try {
                    cloudRead(cloud,origin,get("apiKey"),get("email"),get("pass"),get(tab+"table"))
                } catch (e:CancellationException) { throw e }
                catch (e:Exception) { error(e.message?.takeIf { it.startsWith("Read failed") || it.startsWith("Sign-in failed") } ?: "Check the project URL, network, credentials and resource name") }
                finally { set("pass","");set("apiKey","") }
            }
        }
        "API explorer" -> apiExplorer()
        else -> apiFlow()
    }
}

@Composable
private fun Bench.apiFlow() {
    var list by remember { mutableStateOf(emptyList<RequestStep>()) }
    val verbs=listOf("GET","POST","PUT","PATCH","DELETE")
    LaunchedEffect(Unit) {
        set("url",cfg["apiOrigin"].orEmpty())
        set("status","200")
        set("method","GET")
        list=parseRequests(cfg["requests"] ?: "[]")
    }
    Note("Requests run in order against one public HTTPS origin. Use {{previous.id}} for an ID from the last JSON object. Each resolved destination and payload is reviewed before sending; stops on decline or unexpected status. Only save test data.")
    input("url","HTTPS origin")
    input("bearer","Session bearer · never saved",6000,true)
    list.forEachIndexed { i,step ->
        Surface(shape=MaterialTheme.shapes.medium,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                Text("${i+1} · ${step.method} ${step.path}")
                Note("Expect ${step.expected} · "+step.body.take(300))
                Row {
                    TextButton({
                        list=list.toMutableList().apply { add(i-1,removeAt(i)) }
                    },enabled=idle && i>0) { Text("Move up") }
                    TextButton({list=list.filterIndexed { n,_ -> n!=i }},enabled=idle) { Text("Remove") }
                }
            }
        }
    }
    choices(verbs,get("method")) { set("method",it);set("body","") }
    input("path","Relative path starting with /")
    if (get("method") !in listOf("GET","DELETE")) input("body","JSON body",12000,lines=5)
    input("status","Expected HTTP status",3)
    button("Add request",list.size<12) {
        val step=RequestStep(get("method"),get("path"),get("body"),get("status").toIntOrNull() ?: 0)
        if (runCatching { step.validate() }.isSuccess) { list=list+step;set("body","");set("path","") }
        else report="Check the request method, relative path and expected status"
    }
    task("Save sequence") {
        val encoded=JSONArray(list.map { it.json() }).toString()
        require(!Regex("(?i)(password|access_token|api[_-]?key|authorization|secret)").containsMatchIn(encoded)) { "Remove credentials from steps before saving" }
        configureBench(mapOf("apiOrigin" to httpsRoot(get("url")),"requests" to encoded))
        "Saved sequence"
    }
    task("Run requests",list.isNotEmpty()) {
        val origin=httpsRoot(get("url"))
        try {
            requestSequence(origin,list,get("bearer"),review={ resolved ->
                gate.review("Send request ${resolved.index}/${list.size}?",resolved.details(),"Send exact request")
            })
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { error(e.message?.takeIf { it.endsWith("Stopped.") } ?: "Request failed. Check the URL, variables and credentials.") }
        finally { set("bearer","") }
    }
}

@Composable
internal fun Bench.qualityPage() {
    var source by remember { mutableStateOf(emptyMap<String,String>()) }
    var candidates by remember { mutableStateOf(emptyList<StringCandidate>()) }
    var missing by remember { mutableStateOf(emptyList<String>()) }
    var extracted by remember { mutableStateOf<StringCandidate?>(null) }
    SectionHeading("Accessibility")
    Note("Find likely missing image labels, small touch targets, focus exclusions and low literal XML color contrast. Review flags with a screen reader.")
    task("Inspect layouts and Compose") {
        val files=readSources()
        withContext(Dispatchers.Default) { accessibility(files).joinToString("\n").ifBlank { "No matching issues in supported layouts" } }
    }
    SectionHeading("Android translations")
    LaunchedEffect(Unit) { set("module","app");set("language","hi") }
    val module=get("module")
    val language=get("language")
    input("module","Application module")
    input("language","Locale · hi or pt-rBR")
    LaunchedEffect(module,language) { missing=emptyList();candidates=emptyList();extracted=null;source=emptyMap() }
    task("Find missing strings",language.isNotBlank()) {
        val files=readSources()
        val base=files[localeFile(module,"")]?.let(::stringTable).orEmpty()
        val other=files[localeFile(module,language)]?.let(::stringTable).orEmpty()
        source=base
        missing=(base.keys-other.keys).sorted()
        candidates=literals(files,module)
        "${missing.size} untranslated of ${base.size} strings · ${candidates.size} layout literals\n"+missing.joinToString()
    }
    if (candidates.isNotEmpty()) {
        Note("Extract a literal into the default strings file")
        val options=candidates.mapIndexed { i,c -> "${i+1} · "+c.value }
        choices(options,options.getOrNull(candidates.indexOf(extracted)).orEmpty()) { option ->
            extracted=candidates[options.indexOf(option)]
            set("stringKey","")
        }
        extracted?.let { hit -> Note(hit.path) }
    }
    if (missing.isNotEmpty()) choices(missing.take(100),get("stringKey")) { extracted=null;set("stringKey",it);set("translation","") }
    input("stringKey","String key")
    val keyName=get("stringKey")
    source[keyName]?.let { Note("Original · $it") }
    val hit=extracted
    if (hit!=null) {
        task("Extract and replace literal",keyName.isNotBlank()) {
            val basePath=localeFile(module,"")
            val old=projectText(storage,basePath)
            require(old==null || keyName !in stringTable(old)) { "Choose a new key" }
            val original=requireNotNull(projectText(storage,hit.path))
            require(hit.match in original) { "Layout changed. Scan again." }
            val replace=hit.match.substringBefore('=')+"=\"@string/$keyName\""
            checkpoint()
            applyBatch(listOf(Revision(basePath,old,updateString(old,keyName,hit.value)),
                Revision(hit.path,original,original.replaceFirst(hit.match,replace))),true)
            extracted=null
            candidates=candidates-hit
            source=source+(keyName to hit.value)
            "Extracted $keyName"
        }
        button("Cancel extraction") {extracted=null}
    } else {
        input("translation","Translation",1500,lines=4)
        task("Save translation",keyName in source && language.isNotBlank()) {
            val current=stringTable(requireNotNull(projectText(storage,localeFile(module,""))))
            require(current[keyName]==source[keyName]) { "Original changed. Rescan first." }
            val file=localeFile(module,language)
            val before=projectText(storage,file)
            val updated=updateString(before,keyName,get("translation"),source[keyName])
            if (before!=null && keyName in stringTable(before)) check(gate.review("Replace existing translation?",keyName+"\n"+get("translation"),"Replace"))
            checkpoint()
            applyBatch(listOf(Revision(file,before,updated)),true)
            missing=missing-keyName
            set("translation","")
            "Updated $file"
        }
    }
}
