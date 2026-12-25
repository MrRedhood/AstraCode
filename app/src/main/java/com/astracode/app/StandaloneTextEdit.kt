package com.astracode.app

internal const val MAX_STANDALONE_DOCUMENT_BYTES = 8L * 1024L * 1024L

/** Bound the actual on-disk UTF-8 before an editor edit is accepted. The
 * standalone writer turns unpaired UTF-16 surrogates into U+FFFD, so count
 * three bytes for malformed units, not Java's default one-byte replacement.
 * Scan the three segments as one logical string: a valid surrogate pair can
 * span from a retained segment into the insertion (or across a deletion).
 * No merged string or encoded byte array is allocated for a rejected edit. */
internal fun standaloneEditFits(
    source: String,
    start: Int,
    end: Int,
    replacement: String,
    maximumBytes: Long = MAX_STANDALONE_DOCUMENT_BYTES,
): Boolean {
    if (maximumBytes < 0 || start !in 0..source.length || end !in start..source.length) return false
    val units = source.length.toLong() - (end - start) + replacement.length
    // Normalized UTF-8 consumes at least one and at most three bytes per
    // UTF-16 unit. The common small-document edit requires no full scan.
    if (units > maximumBytes) return false
    if (units <= maximumBytes / 3) return true

    var bytes = 0L
    var pendingHigh = false
    fun scan(text: String, from: Int, endExclusive: Int): Boolean {
        for (i in from until endExclusive) {
            val ch = text[i]
            if (pendingHigh) {
                pendingHigh = false
                if (Character.isLowSurrogate(ch)) {
                    bytes += 4
                    if (bytes > maximumBytes) return false
                    continue
                }
                // The previous high surrogate is malformed and persisted as U+FFFD.
                bytes += 3
            }
            when {
                Character.isHighSurrogate(ch) -> pendingHigh = true
                Character.isLowSurrogate(ch) -> bytes += 3
                ch.code <= 0x7f -> bytes++
                ch.code <= 0x7ff -> bytes += 2
                else -> bytes += 3
            }
            if (bytes > maximumBytes) return false
        }
        return true
    }
    if (!scan(source,0,start) || !scan(replacement,0,replacement.length) ||
        !scan(source,end,source.length)) return false
    return bytes + (if (pendingHigh) 3 else 0) <= maximumBytes
}

internal fun standaloneTextFits(text: String,maximumBytes: Long = MAX_STANDALONE_DOCUMENT_BYTES): Boolean =
    standaloneEditFits(text,0,0,"",maximumBytes)

internal fun standaloneEditWithinLimit(
    source: String,start: Int,end: Int,replacement: String,
    maximumBytes: Long = MAX_STANDALONE_DOCUMENT_BYTES,
): String? = if (standaloneEditFits(source,start,end,replacement,maximumBytes))
    source.replaceRange(start,end,replacement) else null
