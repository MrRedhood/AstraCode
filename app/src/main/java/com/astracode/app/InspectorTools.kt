package com.astracode.app

import android.database.sqlite.SQLiteDatabase
import android.net.Uri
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.*
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal fun adbAction(endpoint: String, action: String, pin: String): String {
    if (action == "Devices") return "adb devices -l"
    val ip = endpoint.substringBefore(':').split('.')
    val port = endpoint.substringAfter(':',"")
    require(ip.size == 4 && ip.all { it.matches(Regex("[0-9]{1,3}")) && it.toInt() <= 255 } &&
        port.matches(Regex("[0-9]{1,5}")) && port.toInt() in 1..65535) { "Enter IPv4 address and port" }
    return when (action) {
        "Pair" -> {
            require(pin.matches(Regex("[0-9]{6}"))) { "Enter six digits" }
            "printf '%s\\n' '$pin' | adb pair $endpoint"
        }
        "Connect" -> "adb connect $endpoint"
        "Disconnect" -> "adb disconnect $endpoint"
        else -> error("Unknown action")
    }
}

@Composable
internal fun WirelessAdb(run: DevelopmentRun, owner: CoroutineScope) {
    var endpoint by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    SectionHeading("Wireless ADB")
    Note("Use Pair device with pairing code in Android wireless debugging. Switch to the main debugging port for Connect. Only use a device you control. Manage persistent local ADB server and offline readiness in Workstations → AstraDevice.")
    OutlinedTextField(endpoint,{ endpoint = it.trim().take(24) },singleLine = true,label = { Text("IP address and port") })
    OutlinedTextField(pin,{ pin = it.filter(Char::isDigit).take(6) },singleLine = true,
        visualTransformation = PasswordVisualTransformation(),label = { Text("Pairing code") })
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        for (action in listOf("Pair","Connect","Devices","Disconnect")) TextButton({
            val target=endpoint
            val script = runCatching {
                if(action!="Devices")advancedAdbAddress(target)
                adbAction(target,action,pin)
            }.getOrElse {
                result = it.message.orEmpty()
                return@TextButton
            }
            pin = ""
            run.launch(owner,"ADB · $action") {
                authorize(ChatTool.TERMINAL,"ADB · $action $target")
                withContext(Dispatchers.IO){
                    ManagedAdbDevelopmentSessions.ensureDaemon(app)
                    if(action=="Pair"||action=="Connect")ManagedAdbDevelopmentSessions.addEndpoint(app,target)
                }
                val response=command(managedAdbLocalScript(script),privateOutput=true)
                if(action=="Disconnect"&&response.ok&&exactAdbDisconnectReceipt(response.text,target)){
                    val list=command(managedAdbLocalScript("adb devices -l"),privateOutput=true)
                    if(list.ok&&!exactAdbEndpointListed(list.text,target))ManagedAdbDevelopmentSessions.confirmedEndpointDisconnected(app,target)
                }
                result=cleaned(response.text).takeLast(2000)
            }
        },enabled = run.loaded && !run.active) { Text(action) }
    }
    Note(if (run.active || run.status.startsWith("Stopped")) run.status else result)
}

@Composable
internal fun ApiTester() {
    var open by remember { mutableStateOf(false) }
    OutlinedButton({ open = !open },Modifier.fillMaxWidth()) { Text("API tester") }
    if (!open) return
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("https://") }
    var body by remember { mutableStateOf("") }
    var auth by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("GET") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        listOf("GET","POST","PUT","PATCH","DELETE").forEach { verb ->
            FilterChip(verb == method,{ method = verb },{ Text(verb) },enabled = !busy)
        }
    }
    OutlinedTextField(url,{ url = it.take(4096); auth = "" },label = { Text("Public HTTPS URL") },singleLine = true,enabled = !busy)
    OutlinedTextField(auth,{ auth = it.take(8192) },label = { Text("Bearer token · optional") },
        visualTransformation = PasswordVisualTransformation(),singleLine = true,enabled = !busy)
    if (method !in listOf("GET","DELETE")) OutlinedTextField(body,{ body = it.take(65536) },
        label = { Text("JSON body") },maxLines = 7,enabled = !busy)
    Button({
        val verb = method
        val target = url
        val token = auth
        val data = body
        busy = true
        scope.launch {
            try {
                result = withContext(Dispatchers.IO) {
                    require(BrowserAddress.parse(target)?.scheme == "https") { "Use an HTTPS URL" }
                    val request = Request.Builder().url(target).method(verb,
                        if (verb in listOf("GET","DELETE")) null else data.toRequestBody("application/json".toMediaType()))
                    if (token.isNotEmpty()) request.header("Authorization","Bearer $token")
                    webClient.newCall(request.build()).execute().use { response ->
                        val text = response.peekBody(65536).string()
                        val formatted = runCatching {
                            when (val json = org.json.JSONTokener(text).nextValue()) {
                                is org.json.JSONObject -> json.toString(2)
                                is org.json.JSONArray -> json.toString(2)
                                else -> text
                            }
                        }.getOrDefault(text)
                        "HTTP ${response.code} · ${response.header("Content-Type").orEmpty()}\n" + formatted.take(65536)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { result = e.message ?: "Request failed" }
            finally { busy = false }
        }
    },enabled = !busy) { Text(if (busy) "Sending…" else "Send $method") }
    SelectionContainer { Text(result,Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) }
}

internal fun sqlOperation(statement: String): String {
    val sql = statement.trim().removeSuffix(";")
    val op = sql.takeWhile { it.isLetter() }.uppercase()
    require(';' !in sql && op in setOf("SELECT","UPDATE","DELETE","INSERT") &&
        !sql.contains("load_extension",true) && !sql.contains("attach",true)) {
        "Use one SELECT, INSERT, UPDATE or DELETE statement"
    }
    return op
}

@Composable
internal fun SqlCopy(source: Uri) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sql by remember { mutableStateOf("SELECT name FROM sqlite_master WHERE type='table'") }
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var copy by remember { mutableStateOf<File?>(null) }
    DisposableEffect(source) { onDispose { copy?.let { SQLiteDatabase.deleteDatabase(it) } } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.sqlite3")) { uri ->
        val file = copy
        if (uri != null && file != null && uri != source) scope.launch {
            busy = true
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(context.contentResolver.openOutputStream(uri,"wt")).use { dest -> file.inputStream().use { it.copyTo(dest) } }
                }
                result = "Exported copy"
            } catch (e: Exception) { result = "Export failed" } finally { busy = false }
        }
    }
    OutlinedTextField(sql,{ sql = it.take(8192) },label = { Text("SQL on editable copy") },enabled = !busy,maxLines = 5)
    Row {
        TextButton({
            busy = true
            val statement = sql
            scope.launch {
                try {
                    val op = sqlOperation(statement)
                    val file = copy ?: File.createTempFile("edit-", ".sqlite", context.cacheDir).also { tmp ->
                        try {
                            withContext(Dispatchers.IO) {
                                requireNotNull(context.contentResolver.openInputStream(source)).use { input ->
                                    tmp.outputStream().use { out ->
                                        val block = ByteArray(16384)
                                        var total = 0
                                        while (true) {
                                            val n = input.read(block)
                                            if (n < 0) break
                                            total += n
                                            require(total <= 32*1024*1024) { "Use a snapshot under 32 MiB" }
                                            out.write(block,0,n)
                                        }
                                    }
                                }
                            }
                            copy = tmp
                        } catch (e: Exception) { tmp.delete(); throw e }
                    }
                    result = withContext(Dispatchers.IO) {
                        SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                            db.disableWriteAheadLogging()
                            db.maximumSize = 40L * 1024 * 1024
                            if (op == "SELECT") db.rawQuery(statement,null).use { c ->
                                buildString {
                                    appendLine(c.columnNames.joinToString(" · "))
                                    while (length < 16000 && c.position < 49 && c.moveToNext()) {
                                        appendLine((0 until c.columnCount).joinToString(" · ") { i ->
                                            if (c.getType(i) == 4) "[blob]" else c.getString(i)?.take(300) ?: "NULL"
                                        })
                                    }
                                }.take(16000)
                            } else db.compileStatement(statement).use { "${it.executeUpdateDelete()} rows changed in copy" }
                        }
                    }
                } catch (e: Exception) { result = e.message ?: "Query failed" }
                finally { busy = false }
            }
        },enabled = !busy) { Text("Run on copy") }
        TextButton({ export.launch("edited.sqlite") },enabled = !busy && copy != null) { Text("Export copy") }
    }
    SelectionContainer { Text(result,Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) }
}
