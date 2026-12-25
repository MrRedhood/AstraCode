package com.astracode.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Start a local message transaction only while the request is still active.
 * Once started, keep the returned durable record and its in-memory publication
 * together. Switching directly to NonCancellable + IO would allow the prompt
 * cancellation guarantee on the return dispatcher to lose an already saved row.
 *
 * The caller's publication runs on its original dispatcher. Only the local
 * transaction and synchronous publication are non-cancellable: network calls,
 * history refresh and any other asynchronous work remain outside this boundary.
 */
internal suspend fun <T> commitChatMessage(
    onCommitStarted:()->Unit = {},
    persist:suspend ()->T,
    publish:(T)->Unit,
):T {
    currentCoroutineContext().ensureActive()
    return withContext(NonCancellable) {
        onCommitStarted()
        val saved=withContext(Dispatchers.IO){persist()}
        publish(saved)
        saved
    }
}
