package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*
import java.io.File

@Composable
internal fun PlayApiPanel(run:DevelopmentRun,owner:CoroutineScope,signedBundle:File?,certificate:ByteArray?) {
    key(run.workspace) {
        var open by remember { mutableStateOf(false) }
        var token by remember { mutableStateOf("") }
        var pkg by remember { mutableStateOf("") }
        var version by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("AstraCode internal draft") }
        var record by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
        var ready by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        LaunchedEffect(run.loaded) {
            ready=false
            if(run.loaded) {
                try { record=withContext(Dispatchers.IO){run.records.read("play-internal-edit")};ready=true }
                catch(cancelled:CancellationException){throw cancelled}
                catch(_:Exception){message="Cannot read pending edit record. New remote edit disabled."}
            }
        }
        val idle=ready && run.loaded && !run.active && !run.pending
        OutlinedButton({open=!open;if(!open)token=""},Modifier.fillMaxWidth()){Text(if(open)"Close Play API draft" else "Google Play internal draft")}
        if(open) {
            Note("Optional authenticated Google Play internal-testing draft workflow. Use an authorized short-lived OAuth access token with androidpublisher scope and matching Play Console app permissions. Only the signed AAB made by this signing screen can be uploaded. No production rollout, no completed release, no auto-commit. Existing internal completed releases are preserved; active draft/staged/halted tracks are refused.")
            OutlinedTextField(token,{token=it.take(4096)},label={Text("Short-lived Google Play access token")},singleLine=true,
                visualTransformation=PasswordVisualTransformation(),enabled=idle)
            if(record.isEmpty()) {
                OutlinedTextField(pkg,{pkg=it.take(150)},label={Text("Existing Play application package")},singleLine=true,enabled=idle)
                OutlinedTextField(version,{version=it.filter(Char::isDigit).take(10)},label={Text("Expected AAB version code")},singleLine=true,enabled=idle)
                OutlinedTextField(name,{name=it.take(50)},label={Text("Draft release name")},singleLine=true,enabled=idle)
                Note(if(signedBundle==null)"Sign and verify an AAB above to prepare a draft." else "Signed bundle selected · "+signedBundle.length()+" bytes.")
                Button({
                    val file=signedBundle ?:return@Button
                    val packageName=pkg;val expected=version.toLongOrNull() ?:return@Button;val releaseName=name
                    val key=token;token="";message=""
                    run.launch(owner,"Prepare reviewed Play internal draft") {
                        require(ChatTool.WEB in enabled())
                        checkedPackage(packageName);require(expected in 1..2100000000L)
                        require(file.extension=="aab" && file.isFile && file.length() in 1..(150L*1024*1024))
                        require(releaseName.isNotBlank() && releaseName.length<=50 && cleaned(releaseName)==releaseName)
                        val hash=withContext(Dispatchers.IO){verifyReturnedBuildArchive(file,"aab");file.inputStream().use{digestStream(it)}}
                        val signing=certificate?.let{contentId(it)} ?:error("No current verified signing certificate.")
                        check(gate.review("Create Google Play edit and prepare draft?",
                            "Existing application: "+packageName+"\nExpected version "+expected+" · signed AAB SHA-256 "+hash+
                                "\nUpload certificate SHA-256 "+signing+"\nHost: androidpublisher.googleapis.com. Token hidden. Creating a new edit may invalidate other uncommitted edits owned by this account. No public release or commit. Review current internal track separately before uploading.","Create edit"))
                        var state=mapOf("package" to packageName,"version" to expected.toString(),"sha" to hash,"phase" to "createPending")
                        suspend fun save(next:Map<String,String>) {record=next;withContext(Dispatchers.IO){records.save("play-internal-edit",next)}}
                        save(state)
                        val api=PlayInternalDraftApi(packageName,key)
                        val edit=api.create()
                        state=state+mapOf("id" to edit.id,"expiry" to edit.expiry,"phase" to "created");save(state)
                        val prior=api.track(edit.id)
                        val desired=prior.draft(expected,releaseName)
                        check(gate.review("Upload exact signed AAB and stage internal draft?",
                            "Edit "+edit.id+"\nSHA-256 "+hash+"\nExisting internal releases (preserved):\n"+prior.canonical()+
                                "\nExact desired draft track:\n"+desired+"\nNo edit commit or release.","Upload and stage"))
                        require(withContext(Dispatchers.IO){file.inputStream().use{digestStream(it)}}==hash) {"Signed AAB changed; no upload."}
                        state=state+("phase" to "uploadPending");save(state)
                        val uploaded=api.upload(edit.id,file)
                        require(uploaded.sha256==hash && uploaded.version==expected) {"Uploaded bundle identity mismatch. Abandon the edit; never commit."}
                        require(withContext(Dispatchers.IO){file.inputStream().use{digestStream(it)}}==hash)
                        state=state+("phase" to "trackPending");save(state)
                        val draft=api.stage(edit.id,prior,expected,releaseName)
                        api.validate(edit.id)
                        state=state+mapOf("phase" to "validated","track" to draft.canonical());save(state)
                        message="Play validated internal draft. Nothing committed or released. Review separately before committing draft."
                    }
                },enabled=idle && token.isNotBlank() && signedBundle!=null && pkg.isNotBlank() && version.isNotBlank()){Text("Review and prepare internal draft")}
            } else {
                val phase=record["phase"].orEmpty()
                val packageName=record["package"].orEmpty()
                val id=record["id"].orEmpty()
                SelectionContainer{Note("Saved edit record · "+packageName+" · "+phase+"\nEdit "+id.ifBlank{"creation outcome uncertain"}+" · version "+record["version"]+"\nBundle SHA-256 "+record["sha"])}
                record["track"]?.let{Note("Validated internal draft track:\n"+it.take(10000))}
                if(phase=="validated") {
                    Button({
                        val key=token;token="";val exact=record.toMap();message=""
                        run.launch(owner,"Commit validated internal draft only") {
                            require(ChatTool.WEB in enabled())
                            val code=requireNotNull(exact["version"]?.toLongOrNull())
                            val expected=parsePlayTrack(exact.getValue("track"))
                            val api=PlayInternalDraftApi(exact.getValue("package"),key)
                            check(gate.review("Commit validated internal-testing DRAFT?",
                                "Application "+exact["package"]+" · edit "+exact["id"]+" · version "+code+
                                    ". Commits a draft to Play Console, not a completed release. Request explicitly blocks canceling other in-review changes and asks not to submit for review. No production track touched. Exact internal track:\n"+expected.canonical(),"Commit draft only"))
                            val pending=exact+("phase" to "commitPending")
                            record=pending;withContext(Dispatchers.IO){records.save("play-internal-edit",pending)}
                            api.commitDraft(exact.getValue("id"),expected,code)
                            val committed=exact+("phase" to "committed")
                            record=committed;withContext(Dispatchers.IO){records.save("play-internal-edit",committed)}
                            message="Play acknowledged committed internal draft. Not a completed release; inspect Play Console."
                        }
                    },enabled=idle && token.isNotBlank()){Text("Review and commit draft only")}
                }
                if(id.isNotBlank() && phase!="committed") {
                    TextButton({
                        val key=token;token="";val exact=record.toMap()
                        run.launch(owner,"Abandon exact Play edit") {
                            require(ChatTool.WEB in enabled())
                            check(gate.review("Abandon uncommitted Play edit?",
                                exact["package"]+" · edit "+exact["id"]+". Deletes only this temporary edit and uncommitted uploads. If commit outcome was uncertain, first inspect Play Console; a missing edit does not prove whether commit happened.","Delete edit"))
                            PlayInternalDraftApi(exact.getValue("package"),key).abandon(exact.getValue("id"))
                            withContext(Dispatchers.IO){records.save("play-internal-edit",emptyMap())};record=emptyMap()
                            message="Play acknowledged edit deletion."
                        }
                    },enabled=idle && token.isNotBlank()){Text("Review abandon specific edit")}
                }
                TextButton({
                    run.launch(owner,"Clear local Play edit record") {
                        check(gate.review("Clear local edit record?","Only local tracking is removed. This does not delete or release anything on Google Play. Check Play Console first if any prior request outcome is uncertain.","Clear local record"))
                        withContext(Dispatchers.IO){records.save("play-internal-edit",emptyMap())};record=emptyMap()
                        message="Local record cleared; no remote action."
                    }
                },enabled=idle){Text("Clear record after checking console")}
            }
            if(message.isNotBlank())Note(message)
        }
    }
}
