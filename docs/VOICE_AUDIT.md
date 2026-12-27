# Voice Architecture Audit (Phase 8)

Target device: Samsung Galaxy Tab A 8.0 (2019), SM-T295 — Android 11 (API 30), 2 GB RAM, `armeabi-v7a`.

## Current Architecture

| Component | File | Current Behaviour |
|---|---|---|
| Wake word & offline ASR | `voice/VoiceInput.kt` | Offline `sherpa-onnx` Zipformer KWS + streaming ASR; single mic stream |
| Speaker facade | `voice/Voice.kt` | Routes between cloud TTS, `Kokoro`, and `SystemVoice`; falls back locally on failure |
| On-device neural TTS | `voice/Kokoro.kt` | Uses `kokoro-en-v0_19` (~250–440 MB RAM while generating); caches `STOCK_PHRASES` |
| System TTS wrapper | `voice/SystemVoice.kt` | Always binds to Android's **default** `TextToSpeech(context)` engine; no engine/voice selection, no speech rate passed (`setSpeechRate` never called) |
| Wake greeting | `service/JarvisService.kt:462` | Calls `greeting.takeGreeting() ?: "Yes?"` (daily greeting on first wake; `"Yes?"` thereafter) |
| Manifest visibility | `AndroidManifest.xml:36-38` | Already declares `<queries><intent><action android:name="android.intent.action.TTS_SERVICE" /></intent></queries>` (Android 11+ ready) |

## Key Gaps Identified

1. **No TTS engine discovery or selection (Phase 9):**
   - `Settings.kt` stores only `voiceEngine` (`"kokoro"`, `"system"`, or cloud preset id), `kokoroSpeaker`, and `voiceSpeed`.
   - There are no preferences for `systemTtsEngine` (package name) or `systemTtsVoice` (framework `Voice.name`).
   - `SystemVoice.kt` never queries installed `TTS_SERVICE` engines, never lists `tts.voices`, and never calls `setSpeechRate(speed)` or `setVoice(voice)`.
2. **HayaiTTS compatibility (Phase 10):**
   - Based on the public `HayaiApp/HayaiTTS` repository documentation, HayaiTTS registers as a **standard system-wide Android `TextToSpeech` service** (`android.intent.action.TTS_SERVICE`), synthesizes **offline** via `sherpa-onnx`, supports lightweight Piper models (10–60 MB, well suited to 2 GB RAM compared to Kokoro's 250–440 MB), and exposes multi-speaker voices as distinct `voiceId#speakerId#name` framework `Voice` entries via `TextToSpeech.getVoices()`.
   - **Safest integration approach:** Use Android's standard `TextToSpeech(context, listener, enginePackage)` + `getVoices()` API rather than proprietary IPC or bundling Piper models inside the Jarvis APK. Provide automatic detection for any installed engine matching `"hayai"` (case-insensitive) and British/Northern male voice heuristics (`en-GB`, `"northern"`, `"piper"`, `"male"`), with a clean fallback to Android's default TTS engine / Kokoro if unavailable or failing.
   - **Unverified on hardware:** Actual HayaiTTS package name, voice IDs, latency, and synthesis stability on the SM-T295 **cannot** be verified in this cloud build environment and must be confirmed on the physical tablet.
3. **Greeting & speech settings playback (Phase 11):**
   - `JarvisService.kt:462` returns `"Yes?"` instead of `"Yes, sir?"`.
   - `Kokoro.STOCK_PHRASES` caches `"Yes?"` instead of `"Yes, sir?"`.
   - `Voice.kt` does not pass `settings.voiceSpeed` to `SystemVoice`.
   - `SystemVoice` also misses `onInit` timeout safety if a third-party TTS engine hangs during binding.
   - `Speaker.warmUp()` currently warms up only `Kokoro`, not `SystemVoice`.
4. **Offline/Online separation preserved:**
   - Wake word detection (`sherpa-onnx` KWS) remains untouched.
   - No large model changes or unrelated voice refactors are introduced.

## Implementation Plan (Phases 9–11)

- **Phase 9:** Add `SystemTtsCatalog` (engine & voice discovery via `PackageManager` + `TextToSpeech`), add `systemTtsEngine` and `systemTtsVoice` settings, upgrade `SystemVoice` to accept engine/voice/speed, and add engine + voice selection controls in `SettingsFragment`.
- **Phase 10:** Add `HayaiTtsCompat` helper built purely on standard Android `TextToSpeech` APIs (detects installed HayaiTTS engine, ranks British/Northern English male voices, safe fallback on missing engine/voice/init error).
- **Phase 11:** Change default wake prompt to `"Yes, sir?"`, add `"Yes, sir?"` to `Kokoro.STOCK_PHRASES`, pass `voiceSpeed`, `systemTtsEngine`, and `systemTtsVoice` through `Speaker`, warm up `SystemVoice` when selected, and add unit-testable pure selection/fallback logic.
