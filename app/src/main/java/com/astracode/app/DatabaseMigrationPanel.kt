package com.astracode.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream

@Composable
internal fun Bench.databaseMigrationPage() {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var source by remember(run.workspace) { mutableStateOf<ByteArray?>(null) }
    var sourceUri by remember(run.workspace) { mutableStateOf<Uri?>(null) }
    var sourceSha by remember(run.workspace) { mutableStateOf("") }
    var sql by remember(run.workspace) { mutableStateOf("") }
    var version by remember(run.workspace) { mutableStateOf("") }
    var result by remember(run.workspace) { mutableStateOf<DatabaseMigrationResult?>(null) }
    var choosing by remember(run.workspace) { mutableStateOf(false) }
    var exporting by remember(run.workspace) { mutableStateOf<DatabaseMigrationResult?>(null) }
    var busyFile by remember(run.workspace) { mutableStateOf(false) }
    val allowed=idle && !choosing && exporting==null && !busyFile
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        choosing=false
        if(uri!=null)scope.launch {
            busyFile=true
            try {
                val data=withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val out=ByteArrayOutputStream();val buffer=ByteArray(32768)
                        while(true) {
                            val count=input.read(buffer)
                            if(count<0)break
                            check(out.size()+count<=DB_MIGRATION_LIMIT) { "Database exceeds 16 MiB." }
                            out.write(buffer,0,count)
                        }
                        out.toByteArray().also(::requireStandaloneSqlite)
                    }
                }
                source=data;sourceUri=uri;sourceSha=withContext(Dispatchers.Default){contentId(data)};result=null
                report="Selected standalone SQLite snapshot. Original URI is read-only for this workflow."
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){report="Cannot read standalone SQLite database. Use a closed checkpointed rollback-journal export under 16 MiB."}
            finally { busyFile=false }
        }
    }
    val exporter=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri ->
        val candidate=exporting;exporting=null
        if(uri!=null && candidate!=null)scope.launch {
            busyFile=true
            try {
                require(uri!=sourceUri) { "Choose a different file." }
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri,"w")).use { it.write(candidate.output);it.flush() }
                }
                report="Migrated SQLite copy exported. SHA: "+candidate.outputSha+". Original unchanged."
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){report="Export failed or selected original file. Original is not written by this workflow."}
            finally { busyFile=false }
        }
    }
    SectionHeading("SQLite migration manager")
    Note("Offline migration of one selected, closed standalone SQLite snapshot. Review and apply supported SQL inside a transaction on a private temporary copy; verify integrity and foreign keys before and after commit. Export a different file only; original and any production database remain unchanged. Retain original to roll back. No WAL, views, virtual tables, triggers, attached databases, arbitrary expressions or shell execution.")
    OutlinedButton({choosing=true;picker.launch(arrayOf("*/*"))},enabled=allowed){Text("Choose SQLite snapshot")}
    if(source!=null)Note("Selected "+source!!.size+" bytes · SHA "+sourceSha)
    OutlinedTextField(sql,{sql=it.take(16000)},label={Text("Migration SQL (semicolon separated)")},modifier=Modifier.fillMaxWidth(),enabled=allowed)
    OutlinedTextField(version,{version=it.filter(Char::isDigit).take(10)},label={Text("New user_version (integer)")},singleLine=true,enabled=allowed)
    Note("Supports simple CREATE TABLE/INDEX, ALTER TABLE ADD/RENAME, DROP TABLE/INDEX and literal INSERT/UPDATE/DELETE. Example: ALTER TABLE items ADD COLUMN archived INTEGER DEFAULT 0;")
    Button({
        val original=source ?:return@Button
        val exactSql=sql;val exactVersion=version.toIntOrNull() ?:return@Button;val exactSha=sourceSha
        actionFor(AstraSystem.DEPLOY,"Run reviewed SQLite migration on copy") {
            val statements=checkedMigrationStatements(exactSql)
            check(gate.review("Migrate private SQLite copy?",
                "Source SHA: "+exactSha+"\nTarget user_version: "+exactVersion+"\n"+statements.joinToString(";\n")+
                    "\nDROP, UPDATE and DELETE can remove data from the exported copy. The original will not be modified.","Run on copy"))
            result=null
            val migrated=try {
                withContext(Dispatchers.IO){migrateSqliteCopy(context.cacheDir,original,exactSql,exactVersion)}
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){error("Migration failed validation or SQL execution. Transaction discarded; original unchanged.")}
            result=migrated
            "Migration verified on isolated copy. Version "+migrated.fromVersion+" → "+migrated.toVersion+
                "; tables "+migrated.tablesBefore+" → "+migrated.tablesAfter+". Integrity and foreign-key checks passed. Original unchanged."
        }
    },enabled=allowed && source!=null && sql.isNotBlank() && (version.toIntOrNull() ?: 0)>0){Text("Review and migrate copy")}
    result?.let { candidate->
        val fresh=candidate.originalSha==sourceSha && candidate.migrationSha==contentId(sql.toByteArray()) && candidate.toVersion==version.toIntOrNull()
        Note("Verified candidate SHA "+candidate.outputSha+" · "+candidate.output.size+" bytes"+(if(fresh)"" else " · old draft; rerun before export"))
        OutlinedButton({exporting=candidate;exporter.launch("astra-migrated-v"+candidate.toVersion+".db")},enabled=allowed && fresh){Text("Export verified migrated copy")}
        TextButton({result=null;report="Candidate discarded; original unchanged."},enabled=allowed){Text("Discard candidate")}
    }
    TextButton({source=null;sourceUri=null;sourceSha="";result=null;sql="";version="";report="In-memory migration data cleared."},enabled=allowed && source!=null){Text("Clear database snapshot")}
}
