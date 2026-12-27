package com.jarvis.assistant.voice

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

data class TtsEngineInfo(
    val packageName: String,
    val label: String,
    val isDefault: Boolean,
)

data class TtsVoiceInfo(
    val name: String,
    val displayName: String,
    val localeTag: String,
    val isNetworkRequired: Boolean,
    val quality: Int,
    val features: Set<String> = emptySet(),
)

/**
 * Discovers installed Android TTS engines and their exposed voices through the standard
 * [TextToSpeech] API, handling missing engines, unsupported devices, and slow engine binding safely.
 */
object SystemTtsCatalog {
    private const val DISCOVERY_TIMEOUT_MS = 4_000L

    /** Returns all installed engines handling [TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE]. */
    fun discoverEngines(context: Context): List<TtsEngineInfo> {
        val pm = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val defaultPkg = runCatching {
            android.provider.Settings.Secure.getString(
                context.contentResolver,
                android.provider.Settings.Secure.TTS_DEFAULT_SYNTH,
            )
        }.getOrNull()

        val services = runCatching {
            pm.queryIntentServices(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .ifEmpty { pm.queryIntentServices(intent, 0) }
        }.getOrDefault(emptyList())

        return services.mapNotNull { info ->
            val pkg = info.serviceInfo?.packageName ?: return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString() }.getOrDefault(pkg).ifBlank { pkg }
            TtsEngineInfo(
                packageName = pkg,
                label = label,
                isDefault = pkg == defaultPkg,
            )
        }.distinctBy { it.packageName }
            .sortedWith(compareByDescending<TtsEngineInfo> { it.isDefault }.thenBy { it.label.lowercase(Locale.ROOT) })
    }

    /**
     * Queries voices exposed by [enginePackage] (or the system default engine when blank/null).
     * Always invokes [onResult] once on the main thread and releases its temporary [TextToSpeech] handle.
     */
    fun discoverVoices(
        context: Context,
        enginePackage: String?,
        onResult: (voices: List<TtsVoiceInfo>, error: String?) -> Unit,
    ) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        var finished = false
        var tts: TextToSpeech? = null

        val finish: (List<TtsVoiceInfo>, String?) -> Unit = { voices, err ->
            main.post {
                if (finished) return@post
                finished = true
                runCatching { tts?.shutdown() }
                tts = null
                onResult(voices, err)
            }
        }

        val timeout = Runnable {
            finish(emptyList(), "TTS engine timed out while listing voices.")
        }
        main.postDelayed(timeout, DISCOVERY_TIMEOUT_MS)

        val listener = TextToSpeech.OnInitListener { status ->
            main.removeCallbacks(timeout)
            if (status != TextToSpeech.SUCCESS) {
                finish(emptyList(), "TTS engine could not initialize (status $status).")
                return@OnInitListener
            }
            val list = runCatching {
                val raw: Set<Voice> = tts?.voices.orEmpty()
                sortVoices(raw.map { v -> toVoiceInfo(v) })
            }.getOrElse { err ->
                finish(emptyList(), "Could not read voices: ${err.message ?: "unknown error"}")
                return@OnInitListener
            }
            finish(list, null)
        }

        runCatching {
            tts = if (enginePackage.isNullOrBlank()) {
                TextToSpeech(app, listener)
            } else {
                TextToSpeech(app, listener, enginePackage)
            }
        }.onFailure { err ->
            main.removeCallbacks(timeout)
            finish(emptyList(), "Could not bind to TTS engine: ${err.message ?: "unavailable"}")
        }
    }

    private fun toVoiceInfo(v: Voice): TtsVoiceInfo {
        val tag = v.locale?.toLanguageTag().orEmpty()
        return TtsVoiceInfo(
            name = v.name,
            displayName = formatVoiceLabel(v.name, tag, v.isNetworkConnectionRequired),
            localeTag = tag,
            isNetworkRequired = v.isNetworkConnectionRequired,
            quality = v.quality,
            features = v.features?.toSet().orEmpty(),
        )
    }

    /** Formats framework voice IDs (including `voiceId#speakerId#name` patterns) into readable chip labels. */
    fun formatVoiceLabel(name: String, localeTag: String, isNetworkRequired: Boolean): String {
        val shortName = if ('#' in name) {
            name.split('#').lastOrNull { it.isNotBlank() } ?: name
        } else {
            name
        }
        val tagPart = if (localeTag.isNotBlank()) " · $localeTag" else ""
        val netPart = if (isNetworkRequired) " (online)" else ""
        return "$shortName$tagPart$netPart"
    }

    /** Sorts offline English voices first, preferring British English, then higher quality, then name. */
    fun sortVoices(voices: List<TtsVoiceInfo>): List<TtsVoiceInfo> = voices.sortedWith(
        compareBy<TtsVoiceInfo> { it.isNetworkRequired }
            .thenByDescending { it.localeTag.startsWith("en-GB", ignoreCase = true) }
            .thenByDescending { it.localeTag.startsWith("en", ignoreCase = true) }
            .thenByDescending { it.quality }
            .thenBy { it.displayName.lowercase(Locale.ROOT) },
    )

    /** Opens Android's system Text-to-speech settings screen if available. */
    fun openTtsSettings(context: Context): Boolean = runCatching {
        val intent = Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}
