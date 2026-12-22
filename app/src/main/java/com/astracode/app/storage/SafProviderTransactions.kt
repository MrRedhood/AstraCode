package com.astracode.app.storage

import java.io.IOException

/** A cross-provider move cannot roll back a partially removed source directory. Keep the verified copy. */
internal fun finishProviderMove(
    source: String, destination: String, copy: () -> Unit, verifyCopy: () -> Unit,
    removeSource: () -> Unit, refreshPartial: () -> Unit,
) {
    copy()
    var startedRemoval = false
    try {
        verifyCopy()
        startedRemoval = true
        removeSource()
    } catch (problem: Exception) {
        runCatching { refreshPartial() }.exceptionOrNull()?.let(problem::addSuppressed)
        val sourceStatus = if (startedRemoval) "could not be fully removed" else "was not removed because the copy could not be reverified"
        throw IOException("Move incomplete: the copy at '$destination' was kept. '$source' $sourceStatus.",problem)
    }
}

/** SAF has no compare-and-set write. Refuse a known external edit before any write attempt. */
internal fun requireUnchangedProviderBytes(previous: ByteArray, live: ByteArray) {
    if (!previous.contentEquals(live)) throw IOException("The document changed outside AstraCode after its recovery copy was made.")
}
