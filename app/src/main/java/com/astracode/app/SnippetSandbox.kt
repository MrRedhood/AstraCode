package com.astracode.app

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** A fresh sandbox for each snippet. Never fall back to the project shell or a signed-in WebView. */
internal object SnippetSandbox {
    private val lock = Mutex()

    suspend fun evaluate(context: Context, script: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            require(script.length in 1..6000)
            check(JavaScriptSandbox.isSupported()) { "JavaScript sandbox unavailable. Update Android System WebView." }
            val connection = JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext)
            val sandbox = try {
                connection.get(10, TimeUnit.SECONDS)
            } catch (failure: Exception) {
                connection.addListener({ runCatching { connection.get().close() } }, { it.run() })
                throw failure
            }
            sandbox.use {
                check(it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION) &&
                    it.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                    "Sandbox needs a WebView with isolate termination and heap limits"
                }
                val limits = IsolateStartupParameters().apply {
                    setMaxHeapSizeBytes(16L * 1024 * 1024)
                    setMaxEvaluationReturnSizeBytes(24 * 1024)
                }
                it.createIsolate(limits).use { isolate ->
                    try {
                        isolate.evaluateJavaScriptAsync(script).get(5,TimeUnit.SECONDS).take(5200)
                    } catch (_: TimeoutException) {
                        error("JavaScript exceeded five seconds")
                    }
                }
            }
        }
    }
}
