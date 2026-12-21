package com.astracode.app

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.connectors.*
import java.io.InputStream

/** The draft retains document references only. No file body is placed into Compose state. */
internal data class ChatFile(val uri: Uri, val name: String, val mime: String, val size: Long?) {
    val kind: String get() = when {
        mime.startsWith("image/") -> "image"
        mime.startsWith("video/") -> "video"
        mime.startsWith("audio/") -> "audio"
        mime == "application/pdf" -> "document"
        mime.startsWith("text/") || mime in setOf("application/json","application/xml","application/yaml","application/javascript") ||
            name.substringAfterLast('.').lowercase() in setOf("kt","kts","rs","go","py","js","jsx","ts","tsx","css",
                "sql","md","java","c","cpp","cc","h","sh","dart","gradle","json","txt","csv","html","yaml","yml","xml","log","toml") -> "text"
        else -> "binary"
    }
    fun label(context: Context) = "$name · " + (size?.let { Formatter.formatFileSize(context,it) } ?: "unknown size")
    fun warning(context: Context, textLimit: Int) = label(context) + "\n" + when (kind) {
        "text" -> if (textLimit == AI_UPLOAD_BYTES) "Text and code share a 25 MiB budget. Model context limits apply."
            else "CLI requests include up to $textLimit UTF-8 bytes from the start of this file."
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
            require(!isSigningMaterial(label)) { "Keep signing keys and backups outside chat" }
            val mime = resolver.getType(uri)?.substringBefore(';')?.lowercase() ?: "application/octet-stream"
            return ChatFile(uri,label.filterNot { it.isISOControl() }.take(150),mime,bytes)
        }
    }
}

internal fun readExcerpt(input: InputStream, limit: Int): String {
    val bytes = ByteArray(limit + 1)
    var pos = 0
    while (pos < bytes.size) {
        val size = input.read(bytes,pos,bytes.size - pos)
        if (size <= 0) break
        pos += size
    }
    val text = String(bytes,0,minOf(pos,limit),Charsets.UTF_8)
    require('\u0000' !in text && text.isNotBlank()) { "Choose a nonempty UTF-8 file." }
    return AiSecretRedactor.redact(text).content + if (pos > limit) "\n[Excerpt ends here]" else ""
}

internal fun fileProblem(files: List<ChatFile>, route: ChatRoute, comparing: Boolean): String? {
    val text = files.filter { it.kind == "text" }
    if (text.any { (it.size ?: 0L) > AI_UPLOAD_BYTES } || text.sumOf { it.size ?: 0L } > AI_UPLOAD_BYTES)
        return "Choose text files totaling 25 MiB or less."
    val media = files.filter { it.kind != "text" }
    if (media.isEmpty()) return null
    if (media.any { it.kind == "binary" }) return "Remove unsupported binary files before sending."
    if (comparing || route.cli != null || route.web != null || route.provider.onDevice) return "Choose a single API model for media."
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

/** Bound actual bytes too. A document provider can omit or misreport its size. */
internal class TextUploadBudget {
    private var remaining = AI_UPLOAD_BYTES
    fun read(input: InputStream): String {
        val bytes = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
            if (count < 0) break
            require(count in 1..remaining) { "Choose text files totaling 25 MiB or less." }
            bytes.write(buffer, 0, count)
            remaining -= count
        }
        val text = bytes.toString("UTF-8")
        require('\u0000' !in text && text.isNotBlank()) { "Choose a nonempty UTF-8 file." }
        return AiSecretRedactor.redact(text).content
    }
}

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
    val limit = excerptLimit(files,if (team.isEmpty()) route.cli != null || route.web != null || route.provider.onDevice else team.any { it.route.cli != null })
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
