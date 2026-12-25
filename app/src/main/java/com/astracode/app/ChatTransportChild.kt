package com.astracode.app

import com.astracode.connectors.AiRequestCancelledException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive

/**
 * A provider's blocking transport is a structured child, not the UI operation that
 * owns the draft, observed tool receipts, and durable message transaction. A user
 * Stop cancels this child and the actual HTTP call; lifecycle cancellation still
 * cancels the whole operation and its child.
 *
 * Returning ordinary provider failures as Result prevents a failed async child from
 * cancelling its parent while that parent is still closing the UI channel.
 */
internal suspend fun <T> CoroutineScope.awaitChatTransportChild(
    register:(Job)->Unit,
    stopped:()->Boolean,
    request:suspend CoroutineScope.()->T,
):T {
    currentCoroutineContext().ensureActive()
    if(stopped())throw AiRequestCancelledException()
    val child=async(Dispatchers.IO){
        try{
            Result.success(request())
        }catch(cancelled:CancellationException){
            throw cancelled
        }catch(error:Exception){
            Result.failure(error)
        }
    }
    register(child)
    return try{
        val answer=child.await().getOrThrow()
        if(stopped())throw AiRequestCancelledException()
        answer
    }catch(cancelled:CancellationException){
        // A user-cancelled transport child is expected. Keep the owning UI
        // operation active long enough to retain the real interrupted receipts.
        // Do not translate a lifecycle/parent cancellation into success.
        if(stopped()&&currentCoroutineContext().isActive)
            throw AiRequestCancelledException(cause=cancelled)
        throw cancelled
    }
}
