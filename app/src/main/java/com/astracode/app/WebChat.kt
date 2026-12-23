package com.astracode.app

import java.net.URI
import java.net.URLEncoder

internal enum class WebChat(val host: String, val title: String) {
    QWEN("chat.qwen.ai","Qwen Web"),
    DEEPSEEK("chat.deepseek.com","DeepSeek Web");

    val id get() = "web-" + name.lowercase()
    val url get() = "https://$host/"
    fun allowed(url: String): Boolean {
        val address = BrowserAddress.parse(url) ?: return false
        if (address.scheme != "https" || address.port !in listOf(-1,443)) return false
        return when (this) {
            QWEN -> address.host.lowercase() in setOf(host,"qwen.ai","www.qwen.ai","account.qwen.ai","auth.qwen.ai")
            DEEPSEEK -> address.host.lowercase() in setOf(host,"accounts.deepseek.com","auth.deepseek.com")
        }
    }
}

internal object BrowserAddress {
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    fun parse(value: String): URI? {
        if (value.length > 16384 || value.any { it.isISOControl() || it == '\\' ||
            it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return null
        val url = runCatching { URI(value) }.getOrNull() ?: return null
        val host = url.host ?: return null
        if (url.rawUserInfo != null || url.port !in -1..65535 || url.port == 0) return null
        return url.takeIf { it.scheme == "https" ||
            it.scheme == "http" && com.astracode.connectors.AstraOfflineNetwork.literalLoopback(host) && it.port in 1024..65535 }
    }

    fun input(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty() || value.length > 4096 || value.any(Char::isISOControl)) return null
        if (scheme.containsMatchIn(value) && !value.matches(Regex("[a-zA-Z0-9.-]+:[0-9]+(/.*)?"))) {
            return parse(value)?.toASCIIString()
        }
        if (value.none(Char::isWhitespace) && '.' in value.substringBefore('/')) {
            return parse("https://$value")?.toASCIIString()
        }
        return "https://www.google.com/search?q=" + URLEncoder.encode(value,"UTF-8")
    }
}
