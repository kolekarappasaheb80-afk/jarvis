package com.jarvis.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Android [TextToSpeech] wrapper supporting explicit engine selection (including HayaiTTS when
 * installed), framework voice selection, speech rate, init timeout protection, and safe fallback
 * when an engine or voice fails to load. Completion callbacks always run on the main thread.
 */
class SystemVoice(context: Context) : VoiceEngine {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, () -> Unit>()

    private var tts: TextToSpeech? = null
    private var boundEngine: String = ""
    private var initDone = false
    private var ready = false
    private var generation = 0
    private var initToken = 0
    private var initTimeoutRunnable: Runnable? = null

    var playbackFailed = false
        private set
    @Volatile var lastError: String? = null
        private set

    private val queued = mutableListOf<Pair<String, () -> Unit>>()

    /** Desired Android TTS engine package name (blank = device default). */
    @Volatile var enginePackage: String = ""

    /** Desired framework [android.speech.tts.Voice.getName] (blank = engine default). */
    @Volatile var voiceName: String = ""

    /** Speech rate multiplier, clamped safely to Android TTS norms (0.7x..1.5x). */
    @Volatile var speechRate: Float = 1.0f

    /** Fallback language when [voiceName] is blank or missing from the active engine. */
    @Volatile var locale: Locale? = null
    private var appliedLocale: Locale? = null
    private var appliedVoice: String = ""
    private var appliedRate: Float = -1f

    private fun ensureEngine(wantedEngine: String) {
        val clean = wantedEngine.trim()
        if (tts != null && boundEngine == clean) return
        shutdownEngineOnly()
        boundEngine = clean
        initDone = false
        ready = false
        lastError = null
        appliedLocale = null
        appliedVoice = ""
        appliedRate = -1f

        val myToken = ++initToken
        val timeout = Runnable {
            if (myToken != initToken || initDone) return@Runnable
            initDone = true
            ready = false
            lastError = "TTS engine timed out during startup."
            flushQueuedFailure()
        }
        initTimeoutRunnable = timeout
        main.postDelayed(timeout, INIT_TIMEOUT_MS)

        val listener = TextToSpeech.OnInitListener { status ->
            main.post {
                if (myToken != initToken) return@post
                initTimeoutRunnable?.let { main.removeCallbacks(it) }
                initTimeoutRunnable = null
                initDone = true
                ready = status == TextToSpeech.SUCCESS
                if (!ready) {
                    lastError = if (clean.isNotEmpty()) {
                        "Engine $clean failed to initialize (status $status)."
                    } else {
                        "System TTS failed to initialize (status $status)."
                    }
                    // Safe fallback: if a custom engine failed to bind, retry once on device default.
                    if (clean.isNotEmpty() && queued.isNotEmpty()) {
                        val pendingCopy = queued.toList()
                        queued.clear()
                        ensureEngine("")
                        queued += pendingCopy
                        return@post
                    }
                    flushQueuedFailure()
                    return@post
                }
                val copy = queued.toList()
                queued.clear()
                copy.forEach { (t, cb) -> speakNow(t, cb) }
            }
        }

        runCatching {
            val instance = if (clean.isEmpty()) {
                TextToSpeech(app, listener)
            } else {
                TextToSpeech(app, listener, clean)
            }
            instance.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = finish(utteranceId)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finish(utteranceId, failed = true, reason = "TTS playback error.")
                override fun onError(utteranceId: String?, errorCode: Int) =
                    finish(utteranceId, failed = true, reason = "TTS playback error (code $errorCode).")
            })
            tts = instance
        }.onFailure { err ->
            initTimeoutRunnable?.let { main.removeCallbacks(it) }
            initTimeoutRunnable = null
            initDone = true
            ready = false
            lastError = "Could not start TTS engine: ${err.message ?: "unavailable"}"
            flushQueuedFailure()
        }
    }

    private fun flushQueuedFailure() {
        val copy = queued.toList()
        queued.clear()
        copy.forEach { (_, cb) ->
            playbackFailed = true
            cb()
        }
    }

    private fun finish(id: String?, failed: Boolean = false, reason: String? = null) {
        val cb = id?.let { pending.remove(it) } ?: return
        main.post {
            playbackFailed = failed
            if (failed && reason != null) lastError = reason
            cb()
        }
    }

    /** Pre-binds the configured TTS engine on the main thread so the first greeting responds faster. */
    fun warmUp() {
        main.post { ensureEngine(enginePackage) }
    }

    override fun speak(text: String, onDone: () -> Unit) {
        val ticket = generation
        main.post {
            if (generation != ticket) return@post
            playbackFailed = false
            lastError = null
            ensureEngine(enginePackage)
            if (!initDone) {
                queued += text to onDone
                return@post
            }
            if (!ready) {
                playbackFailed = true
                onDone()
                return@post
            }
            speakNow(text, onDone)
        }
    }

    private fun speakNow(text: String, onDone: () -> Unit) {
        val engine = tts ?: run {
            playbackFailed = true
            lastError = "TTS engine unavailable."
            onDone()
            return
        }

        // Apply speech rate
        val rate = speechRate.coerceIn(0.7f, 1.5f)
        if (rate != appliedRate) {
            runCatching { engine.setSpeechRate(rate) }
            appliedRate = rate
        }

        // Apply explicit voice if selected and exposed by this engine; otherwise fall back to locale.
        val wantedVoice = voiceName.trim()
        if (wantedVoice.isNotEmpty() && wantedVoice != appliedVoice) {
            val match = runCatching { engine.voices?.firstOrNull { it.name == wantedVoice } }.getOrNull()
            if (match != null) {
                runCatching { engine.voice = match }
                appliedVoice = wantedVoice
                appliedLocale = match.locale
            } else {
                appliedVoice = ""
                lastError = "Selected voice '$wantedVoice' is unavailable; using fallback locale."
            }
        } else if (wantedVoice.isEmpty()) {
            appliedVoice = ""
        }

        if (appliedVoice.isEmpty()) {
            locale?.takeIf { it != appliedLocale }?.let { wanted ->
                appliedLocale = wanted
                runCatching {
                    if (engine.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) {
                        engine.language = wanted
                    }
                }
            }
        }

        val id = UUID.randomUUID().toString()
        pending[id] = onDone
        val result = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result == TextToSpeech.ERROR) {
            finish(id, failed = true, reason = "TTS engine rejected speech request.")
        }
    }

    /** Stops speaking. Callbacks for interrupted speech are dropped. */
    fun stop() {
        generation++
        pending.clear()
        queued.clear()
        runCatching { tts?.stop() }
    }

    private fun shutdownEngineOnly() {
        initToken++
        initTimeoutRunnable?.let { main.removeCallbacks(it) }
        initTimeoutRunnable = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        initDone = false
        ready = false
    }

    override fun shutdown() {
        stop()
        main.post { shutdownEngineOnly() }
    }

    private companion object {
        const val INIT_TIMEOUT_MS = 5_000L
    }
}
