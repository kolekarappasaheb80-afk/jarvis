package com.jarvis.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HayaiTtsCompatTest {

    @Test
    fun findsHayaiEngineCaseInsensitively() {
        val engines = listOf(
            TtsEngineInfo("com.google.android.tts", "Speech Services by Google", isDefault = true),
            TtsEngineInfo("com.hayaiapp.hayaitts", "HayaiTTS", isDefault = false),
        )
        val found = HayaiTtsCompat.findEngine(engines)
        assertNotNull(found)
        assertEquals("com.hayaiapp.hayaitts", found?.packageName)
    }

    @Test
    fun returnsNullWhenHayaiNotInstalled() {
        val engines = listOf(
            TtsEngineInfo("com.google.android.tts", "Speech Services by Google", isDefault = true),
            TtsEngineInfo("com.samsung.SMT", "Samsung TTS", isDefault = false),
        )
        assertNull(HayaiTtsCompat.findEngine(engines))
    }

    @Test
    fun prefersOfflineNorthernOrBritishMalePiperVoice() {
        val voices = listOf(
            TtsVoiceInfo("en-us-female", "en-us-female · en-US", "en-US", isNetworkRequired = false, quality = 300),
            TtsVoiceInfo("en-gb-online", "en-gb-online · en-GB (online)", "en-GB", isNetworkRequired = true, quality = 500),
            TtsVoiceInfo(
                "vits-piper-en_GB-northern_english_male-medium#0#northern",
                "northern · en-GB",
                "en-GB",
                isNetworkRequired = false,
                quality = 400,
            ),
            TtsVoiceInfo("vits-piper-en_GB-jenny_dioco-female", "jenny · en-GB", "en-GB", isNetworkRequired = false, quality = 400),
        )
        val picked = HayaiTtsCompat.pickPreferredVoice(voices)
        assertEquals("vits-piper-en_GB-northern_english_male-medium#0#northern", picked?.name)
    }

    @Test
    fun returnsNullWhenNoEnglishVoiceAvailable() {
        val voices = listOf(
            TtsVoiceInfo("hi-in-local", "hi-in-local · hi-IN", "hi-IN", isNetworkRequired = false, quality = 300),
        )
        assertNull(HayaiTtsCompat.pickPreferredVoice(voices))
    }
}
