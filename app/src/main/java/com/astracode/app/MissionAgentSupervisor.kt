package com.astracode.app

import kotlinx.coroutines.*

internal data class SupervisedWorkerResult<I,O:Any>(val assignment:I,val output:O?,val failure:String?)

/** Independent assignments in one dependency wave may finish; failed prerequisites never run in later waves. */
internal suspend fun <I,O:Any> superviseMissionWave(items:List<I>,work:suspend (I)->O,
    onFailure:(I,String)->Unit={ _, _ -> }):List<SupervisedWorkerResult<I,O>> = supervisorScope {
    items.map { item ->
        async {
            try { SupervisedWorkerResult(item,work(item),null) }
            catch(cancelled:CancellationException){throw cancelled}
            catch(failure:Exception) {
                val reason=cleaned(failure.message.orEmpty()).take(240).ifBlank { "Worker did not complete." }
                onFailure(item,reason)
                SupervisedWorkerResult<I,O>(item,null,reason)
            }
        }
    }.awaitAll()
}

/** Disconnect blocking provider I/O as soon as the owning coroutine is cancelled, not after a read returns. */
internal suspend fun <T> cancellableProviderRequest(cancel:()->Unit,request:()->T):T=coroutineScope {
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { runCatching(cancel) }
        launch(Dispatchers.IO) {
            continuation.resumeWith(runCatching(request))
        }
    }
}
