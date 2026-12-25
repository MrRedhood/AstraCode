package com.astracode.app

import com.astracode.connectors.AI_UPLOAD_BYTES
import com.astracode.connectors.AiSecretRedactor
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.CharacterCodingException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale

private val attachmentTextExtensions = setOf(
    "kt","kts","rs","go","py","js","jsx","ts","tsx","css","sql","md","java","c","cpp","cc","h","sh",
    "dart","gradle","json","txt","csv","html","yaml","yml","xml","log","toml",
)

/** Classify before redaction/clipping. Retain only a Boolean, never the raw name. */
internal fun attachmentNameHasTextExtension(name: String): Boolean =
    cleanAttachmentLabel(name).substringAfterLast('.', "").lowercase(Locale.ROOT) in attachmentTextExtensions

/** Remove recognized credential material before clipping metadata, not after.
 * The same bounded label is used by the visible draft, the message and the
 * attachment reference. A secret crossing the display cutoff must not leak its prefix. */
internal fun cleanAttachmentLabel(name: String): String =
    name.filterNot { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

internal fun attachmentLabel(name: String): String {
    if (name.length > 4096) return "attachment"
    val safe = AiSecretRedactor.redact(cleanAttachmentLabel(name)).content.take(150)
    return safe.removeSuffixIfUnpairedHighSurrogate().ifBlank { "attachment" }
}

private fun String.removeSuffixIfUnpairedHighSurrogate(): String =
    if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this

/** All callers use the same short, redacted name in the actual model payload. */
internal fun textAttachmentReference(name: String, excerpt: String): String =
    "\nReference file " + attachmentLabel(name) + "\n" + excerpt

/**
 * Reject malformed UTF-8 rather than presenting replacement characters as the
 * user's source. A deliberate byte-prefix excerpt may finish part way through
 * one code point; underflow in that case leaves the incomplete bytes unsent.
 */
private fun decodeAttachmentText(bytes: ByteArray, count: Int, truncated: Boolean): String {
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val output = CharBuffer.allocate(count)
    val result = decoder.decode(ByteBuffer.wrap(bytes, 0, count), output, !truncated)
    require(result.isUnderflow) { "Choose a nonempty UTF-8 file." }
    output.flip()
    return redactAttachmentText(output.toString())
}

private fun redactAttachmentText(text: String): String {
    require('\u0000' !in text && text.isNotBlank()) { "Choose a nonempty UTF-8 file." }
    val safe = AiSecretRedactor.redact(text).content
    // A complete key is redacted by the shared redactor. A private-key block
    // cut off at the deliberate prefix limit cannot be safely represented.
    require(!Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----").containsMatchIn(safe)) {
        "Remove private-key material before attaching this file."
    }
    return safe
}

internal fun readExcerpt(input: InputStream, limit: Int): String {
    require(limit in 1..AI_UPLOAD_BYTES)
    val bytes = ByteArray(limit + 1)
    var pos = 0
    while (pos < bytes.size) {
        val size = input.read(bytes, pos, bytes.size - pos)
        if (size < 0) break
        require(size in 1..bytes.size - pos) { "Could not read the attachment." }
        pos += size
    }
    val truncated = pos > limit
    val text = decodeAttachmentText(bytes, minOf(pos, limit), truncated)
    return text + if (truncated) "\n[Excerpt ends here]" else ""
}

/** Bound combined actual bytes; document metadata can be missing or dishonest. */
internal class TextUploadBudget(limit: Int = AI_UPLOAD_BYTES) {
    private var remaining = limit.also { require(it in 0..AI_UPLOAD_BYTES) }

    fun read(input: InputStream): String {
        // Decode incrementally. Do not hold a second complete byte array for
        // each potentially large 25 MiB source on a low-memory phone.
        val bounded = object : InputStream() {
            override fun read(): Int {
                val value = input.read()
                if (value >= 0) consume(1)
                return value
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                val requested = minOf(length, remaining + 1)
                val count = input.read(buffer, offset, requested)
                if (count < 0) return -1
                require(count in 1..requested) { "Could not read the attachment." }
                consume(count)
                return count
            }

            private fun consume(count: Int) {
                require(count <= remaining) { "Choose text files totaling 25 MiB or less." }
                remaining -= count
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        // The caller owns the InputStream; it is closed even if decoding fails.
        val reader = InputStreamReader(bounded, decoder)
        val text = StringBuilder()
        val chars = CharArray(8192)
        try {
            while (true) {
                val count = reader.read(chars)
                if (count < 0) break
                require(count > 0) { "Could not read the attachment." }
                text.append(chars, 0, count)
            }
        } catch (_: CharacterCodingException) {
            throw IllegalArgumentException("Choose a nonempty UTF-8 file.")
        }
        return redactAttachmentText(text.toString())
    }
}
