package com.jarvis.assistant.voice

import android.content.Context
import java.util.Locale

/**
 * Compatibility helper for HayaiTTS (https://github.com/HayaiApp/HayaiTTS) via Android's standard
 * [android.speech.tts.TextToSpeech] interface.
 *
 * HayaiTTS registers as a standard `android.intent.action.TTS_SERVICE` engine and exposes
 * multi-speaker voices through `TextToSpeech.getVoices()`. This helper avoids proprietary IPC or
 * hard-coded assumptions: it detects HayaiTTS dynamically, ranks offline British/Northern English
 * male voices (such as Piper Northern English male), and falls back safely whenever the engine or
 * voice is missing or cannot initialize.
 *
 * Note: actual playback and latency on the target SM-T295 hardware must still be verified on-device.
 */
object HayaiTtsCompat {

    sealed interface ProbeResult {
        data object NotInstalled : ProbeResult
        data class Ready(
            val engine: TtsEngineInfo,
            val voices: List<TtsVoiceInfo>,
            val preferredVoice: TtsVoiceInfo?,
        ) : ProbeResult
        data class Unavailable(
            val engine: TtsEngineInfo,
            val reason: String,
        ) : ProbeResult
    }

    /** Matches an installed TTS engine exposing HayaiTTS by package name or label. */
    fun findEngine(engines: List<TtsEngineInfo>): TtsEngineInfo? =
        engines.firstOrNull { engine ->
            engine.packageName.contains("hayai", ignoreCase = true) ||
                engine.label.contains("hayai", ignoreCase = true)
        }

    /**
     * Scores a voice for a mature, offline British-English assistant profile (preferring Piper's
     * Northern English male voice when available). Higher score wins.
     */
    fun scoreVoice(voice: TtsVoiceInfo): Int {
        val text = "${voice.name} ${voice.displayName}".lowercase(Locale.ROOT)
        val locale = voice.localeTag.lowercase(Locale.ROOT)
        var score = 0

        if (!voice.isNetworkRequired) score += 100
        if (locale.startsWith("en-gb")) score += 80
        else if (locale.startsWith("en")) score += 35

        if ("northern" in text) score += 60
        if ("alan" in text) score += 45 // Piper en_GB-alan-medium (British male)
        if ("cori" in text || "alba" in text || "semaine" in text) score += 10
        if ("piper" in text) score += 25
        if ("male" in text && "female" !in text) score += 25
        if ("medium" in text || "high" in text) score += 10
        if ("female" in text) score -= 20

        score += (voice.quality / 100).coerceIn(0, 5)
        return score
    }

    /** Picks the highest-ranked offline English voice, or null if no English voice is reported. */
    fun pickPreferredVoice(voices: List<TtsVoiceInfo>): TtsVoiceInfo? =
        voices
            .filter { it.localeTag.startsWith("en", ignoreCase = true) }
            .maxByOrNull { scoreVoice(it) }

    /**
     * Probes the installed HayaiTTS engine using Android's standard [TextToSpeech] service.
     * Reports [ProbeResult.NotInstalled] or [ProbeResult.Unavailable] cleanly for safe fallback.
     */
    fun probe(context: Context, onResult: (ProbeResult) -> Unit) {
        val engine = findEngine(SystemTtsCatalog.discoverEngines(context))
        if (engine == null) {
            onResult(ProbeResult.NotInstalled)
            return
        }
        SystemTtsCatalog.discoverVoices(context, engine.packageName) { voices, error ->
            if (error != null) {
                onResult(ProbeResult.Unavailable(engine, error))
            } else {
                onResult(ProbeResult.Ready(engine, voices, pickPreferredVoice(voices)))
            }
        }
    }
}
