package com.astracode.app

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import java.util.Locale

internal const val OFFLINE_REPLY_VOICE_LIMIT = 3500

internal fun speechReplyText(message: String): String {
    val prose = buildString {
        var code = false
        for (line in ChatProtocol.visible(message, streaming = false).lineSequence()) {
            if (line.trimStart().startsWith("```")) {
                if (!code) append(" Code omitted. ")
                code = !code
            } else if (!code) append(line).append(' ')
        }
    }
    return prose.replace(Regex("\\[([^]\\n]+)]\\([^)\\n]+\\)"), "$1")
        .replace(Regex("[\\s\\p{Cc}\\p{Cf}]+"), " ")
        .trim().take(OFFLINE_REPLY_VOICE_LIMIT)
        .let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
}

internal fun shouldReadVoiceConversation(enabled: Boolean,foreground: Boolean,armedThread: String?,replyThread: String?,dictating: Boolean): Boolean =
    enabled && foreground && !dictating && armedThread != null && armedThread == replyThread

internal data class OfflineVoiceStatus(val reading: Boolean = false, val message: String = "")

/** Calls only installed, local voices and is owned by the visible chat conversation. */
internal class OfflineReplyVoice(
    context: Context,
    private val status: (OfflineVoiceStatus) -> Unit,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var ready = false
    private var closed = false
    private var lastRequest = 0
    private var pending: Pair<String, String>? = null

    fun read(message: String) {
        if (closed) return
        val text = speechReplyText(message)
        if (text.isEmpty()) {
            status(OfflineVoiceStatus(message = "Nothing to read in this reply."))
            return
        }
        engine?.stop()
        val id = "astra-local-reply-" + (++lastRequest)
        pending = id to text
        status(OfflineVoiceStatus(true, "Preparing an offline voice…"))
        if (ready) speakPending()
        else if (engine == null) {
            try {
                engine = TextToSpeech(app) { code ->
                    main.post {
                        if (!closed) {
                            if (code == TextToSpeech.SUCCESS) {
                                ready = true
                                speakPending()
                            } else fail("No offline text-to-speech service is ready.")
                        }
                    }
                }
                engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String) = Unit
                    override fun onDone(utteranceId: String) { main.post { finishIfCurrent(utteranceId, "") } }
                    @Deprecated("Android uses the newer callback on supported devices")
                    override fun onError(utteranceId: String) {
                        main.post { finishIfCurrent(utteranceId, "The offline voice could not read this reply.") }
                    }
                    override fun onError(utteranceId: String, errorCode: Int) { onError(utteranceId) }
                })
            } catch (_: RuntimeException) {
                fail("No offline text-to-speech service is ready.")
            }
        }
    }

    fun stop() {
        pending = null
        engine?.stop()
        if (!closed) status(OfflineVoiceStatus())
    }

    fun close() {
        closed = true
        stop()
        engine?.shutdown()
        engine = null
    }

    private fun speakPending() {
        val (id, text) = pending ?: return
        val selectedEngine = engine ?: return fail("No offline text-to-speech service is ready.")
        try {
            val locale = Locale.getDefault()
            val voice = selectedEngine.voices.orEmpty().filter {
                !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features && it.locale.language == locale.language
            }.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale == locale }
                .thenByDescending { it.quality }).firstOrNull()
            if (voice == null || selectedEngine.setVoice(voice) != TextToSpeech.SUCCESS) {
                fail("Install an offline text-to-speech voice for your device language in Android Settings.")
                return
            }
            status(OfflineVoiceStatus(true, "Reading offline (up to 3,500 characters)."))
            if (selectedEngine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) {
                finishIfCurrent(id, "The offline voice could not read this reply.")
            }
        } catch (_: RuntimeException) {
            finishIfCurrent(id, "The offline voice could not read this reply.")
        }
    }

    private fun finishIfCurrent(id: String, message: String) {
        if (!closed && pending?.first == id) {
            pending = null
            status(OfflineVoiceStatus(message = message))
        }
    }

    private fun fail(message: String) {
        pending = null
        engine?.shutdown()
        engine = null
        ready = false
        if (!closed) status(OfflineVoiceStatus(message = message))
    }
}

internal tailrec fun Context.voiceReplyLifecycle(): Lifecycle? = when (this) {
    is LifecycleOwner -> lifecycle
    is ContextWrapper -> if (baseContext === this) null else baseContext.voiceReplyLifecycle()
    else -> null
}
