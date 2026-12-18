package com.astracode.connectors

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Control admission of new worker batches. Active requests keep their own cancellation path. */
class AiTaskGate {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var paused = false

    fun setPaused(value: Boolean): Unit = lock.withLock {
        paused = value
        if (!value) changed.signalAll()
    }

    fun awaitReady(cancelled: () -> Boolean): Boolean = lock.withLock {
        while (paused && !cancelled()) changed.await(250, TimeUnit.MILLISECONDS)
        !cancelled()
    }
}
