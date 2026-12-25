package com.astracode.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The draft retains document references only. No file body is placed into Compose state. */
internal data class ChatFile(
    val uri: Uri, val name: String, val mime: String, val size: Long?,
    val knownTextExtension: Boolean = attachmentNameHasTextExtension(name),
) {
    val kind: String get() = when {
        mime.startsWith("image/") -> "image"
        mime.startsWith("video/") -> "video"
        mime.startsWith("audio/") -> "audio"
        mime == "application/pdf" -> "document"
        mime.startsWith("text/") || mime in setOf("application/json","application/xml","application/yaml","application/javascript") ||
            knownTextExtension -> "text"
        else -> "binary"
    }
    fun label(context: Context) = "$name · " + (size?.let { Formatter.formatFileSize(context,it) } ?: "unknown size")
    fun warning(context: Context, textLimit: Int) = label(context) + "\n" + when (kind) {
        "text" -> if (textLimit == AI_UPLOAD_BYTES) "UTF-8 text and code share a 25 MiB budget. Model context limits apply."
            else "Requests include up to $textLimit UTF-8 bytes from the start of this file, without partial characters."
        "image" -> "Image usage depends on resolution and model."
        "video" -> "Video consumes quota for frames, duration and audio. A large clip can exhaust your quota."
        "audio" -> "Longer audio uses more model quota."
        "document" -> "PDF pages, images and text consume quota."
        else -> "This binary format is unsupported. Choose text, code, an image, audio, video or PDF."
    }
    companion object {
        fun inspect(context: Context, uri: Uri): ChatFile {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            var label = uri.lastPathSegment?.substringAfterLast('/') ?: "attachment"
            var bytes: Long? = null
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE),null,null,null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    if (!cursor.isNull(0)) label = cursor.getString(0)
                    if (!cursor.isNull(1)) bytes = cursor.getLong(1).takeIf { it >= 0 }
                }
            }
            val safeLabel = attachmentLabel(label)
            require(!isSigningMaterial(label) && !isSigningMaterial(cleanAttachmentLabel(label))) { "Keep signing keys and backups outside chat" }
            val mime = resolver.getType(uri)?.substringBefore(';')?.lowercase() ?: "application/octet-stream"
            return ChatFile(uri,safeLabel,mime,bytes,knownTextExtension=attachmentNameHasTextExtension(label))
        }
    }
}

// Android can return a document result after the Home screen has switched
// projects, and inspecting an external provider can suspend even after the
// result arrives. Bind both stages to the original draft slot and storage
// instance, rather than whichever workspace happens to be rendered.
internal class HomeAttachmentTarget(
    val workspaceId:String,
    val storageIdentity:Any,
    val threadId:String?,
    val drafts:ChatDrafts,
){
    fun matches(other:HomeAttachmentTarget?):Boolean=other!=null&&
        workspaceId==other.workspaceId&&storageIdentity===other.storageIdentity&&
        threadId==other.threadId&&drafts===other.drafts
}

@Composable
internal fun rememberScopedHomeAttachmentPicker(
    currentTarget:()->HomeAttachmentTarget?,
    onAttached:()->Unit,
    notice:(String)->Unit,
    inspect:(suspend (List<Uri>)->List<ChatFile>)?=null,
):()->Unit{
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val latestTarget by rememberUpdatedState(currentTarget)
    val latestAttached by rememberUpdatedState(onAttached)
    val latestNotice by rememberUpdatedState(notice)
    val latestInspect by rememberUpdatedState(inspect)
    var pending by remember{mutableStateOf<HomeAttachmentTarget?>(null)}
    var inspecting by remember{mutableStateOf(false)}
    fun stale(){latestNotice("Project or conversation changed. Attach again from Home.")}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()){uris->
        if(inspecting)return@rememberLauncherForActivityResult
        val ticket=pending
        pending=null
        if(uris.isEmpty())return@rememberLauncherForActivityResult
        if(ticket==null||!ticket.matches(latestTarget())){stale();return@rememberLauncherForActivityResult}
        inspecting=true
        scope.launch{
            try{
                if(!ticket.matches(latestTarget())){stale();return@launch}
                // Only query metadata using the transient picker result grant.
                // Do not acquire a persistable grant for an abandoned draft.
                val selected=latestInspect?.invoke(uris)?:withContext(Dispatchers.IO){uris.map{ChatFile.inspect(context,it)}}
                if(!ticket.matches(latestTarget())){stale();return@launch}
                ticket.drafts.attachments[ticket.threadId]=(ticket.drafts.attachments[ticket.threadId].orEmpty()+selected).distinctBy{it.uri}
                latestAttached()
            }catch(cancelled:CancellationException){throw cancelled}
            catch(_:Exception){
                if(ticket.matches(latestTarget()))latestNotice("Could not open attachment")else stale()
            }finally{inspecting=false}
        }
    }
    return {
        // One outstanding request/inspection at a time prevents a late result
        // from being accidentally attributed to a second picker launch.
        if(pending==null&&!inspecting){
            val target=latestTarget()
            if(target==null)stale()else{
                pending=target
                try{picker.launch(arrayOf("*/*"))}
                catch(_:Exception){pending=null;latestNotice("Could not open attachment picker")}
            }
        }
    }
}

internal fun fileProblem(files: List<ChatFile>, route: ChatRoute, comparing: Boolean): String? {
    val text = files.filter { it.kind == "text" }
    if (text.any { (it.size ?: 0L) > AI_UPLOAD_BYTES } || text.sumOf { it.size ?: 0L } > AI_UPLOAD_BYTES)
        return "Choose text files totaling 25 MiB or less."
    val media = files.filter { it.kind != "text" }
    if (media.isEmpty()) return null
    if (media.any { it.kind == "binary" }) return "Remove unsupported binary files before sending."
    if (comparing || route.cli != null) return "Choose a single API model for media."
    if (route.provider == AiProvider.GOOGLE_GEMINI) return null
    if (media.any { it.kind != "image" }) return "Choose a compatible Gemini model for audio, video or PDF."
    if (media.any { it.mime !in listOf("image/png","image/jpeg","image/webp") ||
            it.size == null || it.size > 3L*1024*1024 } || media.sumOf { it.size ?: 0L } > 3L*1024*1024)
        return "Use Gemini for larger files or choose PNG, JPEG or WebP images totaling up to 3 MiB for inline delivery."
    if (route.provider in setOf(AiProvider.DEEPSEEK,AiProvider.CEREBRAS)) return "Select an image-capable model."
    return null
}

internal fun excerptLimit(files: List<ChatFile>, limited: Boolean): Int =
    if (limited) 26000 / files.count { it.kind == "text" }.coerceAtLeast(1) else AI_UPLOAD_BYTES

@Composable
internal fun AttachmentStrip(files: List<ChatFile>, enabled: Boolean, remove: (ChatFile) -> Unit) {
    val context = LocalContext.current
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
        files.forEach { file ->
            TextButton({ remove(file) },enabled = enabled) {
                Text(file.label(context),Modifier.widthIn(max = 210.dp),maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("  ×")
            }
        }
    }
}

@Composable
internal fun AttachmentConsent(files: List<ChatFile>, route: ChatRoute, team: List<ChatAgent>,
    close: () -> Unit, send: () -> Unit) {
    val context = LocalContext.current
    val problem = fileProblem(files, route, team.isNotEmpty())
    val limit = excerptLimit(files,if (team.isEmpty()) route.cli != null else team.any { it.route.cli != null })
    AlertDialog(onDismissRequest = close,title = { Text("Review model quota") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sending to " + if (team.isEmpty()) route.label + " · " + route.modelLabel else team.joinToString { it.label })
            Note("Each model and follow-up tool request may consume more tokens and incur charges. Provider limits still apply.")
            files.forEach { Text(it.warning(context,limit),style = MaterialTheme.typography.bodySmall) }
            if (files.any { it.kind != "text" }) Note("The provider receives original media, including metadata. Google may retain uploads if cleanup fails.")
            if (problem != null) Text(problem,color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton(send,enabled = problem == null) { Text("Send files") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
