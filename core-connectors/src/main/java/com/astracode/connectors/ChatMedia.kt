package com.astracode.connectors

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

class ChatMedia internal constructor(val type: String, val mime: String, internal val data: String,
    internal val remoteName: String? = null)

internal fun mediaContent(provider: AiProvider, text: String, media: List<ChatMedia>): Any {
    if (media.isEmpty() && provider != AiProvider.OPENAI) return text
    val parts = JSONArray().put(JSONObject().put("type", if (provider == AiProvider.OPENAI) "input_text" else "text").put("text",text))
    for (part in media) {
        val uri = "data:${part.mime};base64,${part.data}"
        if (provider != AiProvider.GOOGLE_GEMINI) require(part.type == "image" && part.remoteName == null)
        parts.put(when (provider) {
            AiProvider.GOOGLE_GEMINI -> JSONObject().put("type",part.type).put("uri",part.data).put("mime_type",part.mime)
            AiProvider.OPENAI -> JSONObject().put("type","input_image").put("image_url",uri)
            AiProvider.ANTHROPIC -> JSONObject().put("type","image").put("source",JSONObject()
                .put("type","base64").put("media_type",part.mime).put("data",part.data))
            else -> JSONObject().put("type","image_url").put("image_url",JSONObject().put("url",uri))
        })
    }
    return parts
}

internal class GeminiUpload(private val apiKey: String, val cancelled: () -> Boolean) {
    private val base = "https://generativelanguage.googleapis.com"
    private fun checkActive() { if (cancelled()) throw CancellationException("Upload stopped") }
    private fun open(url: String, method: String, authenticate: Boolean = true): HttpURLConnection {
        val target = URL(url)
        require(target.protocol == "https" && target.host == "generativelanguage.googleapis.com" &&
            target.userInfo == null && target.port in setOf(-1,443))
        val connection=AstraOfflineNetwork.openHttp(target)
        try{
            return connection.apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = 15000
                readTimeout = 60000
                if (authenticate) setRequestProperty("x-goog-api-key",apiKey)
            }
        }catch(error:Throwable){AstraOfflineNetwork.closeHttp(connection);throw error}
    }
    private fun response(connection: HttpURLConnection): JSONObject {
        check(connection.responseCode in 200..299) { "Gemini file transfer failed (HTTP ${connection.responseCode}). Check file type and quota." }
        return connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
    }
    fun remove(name: String) {
        require(name.matches(Regex("files/[a-zA-Z0-9_-]+")))
        val request = open("$base/v1beta/$name","DELETE")
        try { request.responseCode } finally { AstraOfflineNetwork.closeHttp(request) }
    }
    fun send(type: String, mime: String, bytes: Long?, input: () -> InputStream): ChatMedia {
        checkActive()
        val length = bytes ?: input().use { stream ->
            val buffer = ByteArray(65536)
            var total = 0L
            while (true) {
                checkActive()
                val n = stream.read(buffer)
                if (n < 0) break
                total += n
            }
            total
        }
        require(length > 0)
        val start = open("$base/upload/v1beta/files","POST")
        val location = try {
            start.doOutput = true
            start.setRequestProperty("Content-Type","application/json")
            start.setRequestProperty("X-Goog-Upload-Protocol","resumable")
            start.setRequestProperty("X-Goog-Upload-Command","start")
            start.setRequestProperty("X-Goog-Upload-Header-Content-Length",length.toString())
            start.setRequestProperty("X-Goog-Upload-Header-Content-Type",mime)
            start.outputStream.use { it.write("""{"file":{"display_name":"AstraCode attachment"}}""".toByteArray()) }
            check(start.responseCode in 200..299) { "Gemini declined this upload (HTTP ${start.responseCode})." }
            requireNotNull(start.getHeaderField("X-Goog-Upload-URL"))
        } finally { AstraOfflineNetwork.closeHttp(start) }
        val upload = open(location,"POST",false)
        var file = try {
            upload.doOutput = true
            upload.setFixedLengthStreamingMode(length)
            upload.setRequestProperty("Content-Type",mime)
            upload.setRequestProperty("X-Goog-Upload-Offset","0")
            upload.setRequestProperty("X-Goog-Upload-Command","upload, finalize")
            input().use { stream ->
                upload.outputStream.use { out ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        checkActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        out.write(buffer,0,count)
                    }
                }
            }
            response(upload).getJSONObject("file")
        } finally { AstraOfflineNetwork.closeHttp(upload) }
        val name = file.getString("name")
        require(name.matches(Regex("files/[a-zA-Z0-9_-]+")))
        try {
            repeat(100) {
                checkActive()
                when (file.optString("state")) {
                    "ACTIVE" -> return ChatMedia(type,mime,file.getString("uri"),name)
                    "PROCESSING" -> Thread.sleep(1800)
                    else -> error("Gemini could not process this media.")
                }
                val poll = open("$base/v1beta/$name","GET")
                try { file = response(poll) } finally { AstraOfflineNetwork.closeHttp(poll) }
            }
            error("Media processing timed out.")
        } catch (e: Exception) {
            runCatching { remove(name) }
            throw e
        }
    }
}
