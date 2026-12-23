package com.astracode.app

import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A wall deadline, not merely a socket idle timeout; close also interrupts a slow trickle or blocked write. */
internal fun privateTransferDeadline(resource:Closeable,seconds:Int):Closeable{
    require(seconds in 1..300)
    val timer=Executors.newSingleThreadScheduledExecutor{r->Thread(r,"astra-private-transfer-deadline").apply{isDaemon=true}}
    timer.schedule({runCatching{resource.close()}},seconds.toLong(),TimeUnit.SECONDS)
    return Closeable{timer.shutdownNow()}
}
