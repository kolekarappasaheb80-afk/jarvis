# ARM Compatibility & Model Safeguards (Phase 13)

Target device: **Samsung Galaxy Tab A 8.0 (2019), SM-T295** — Android 11 (API 30), 2 GB RAM, 32 GB storage, 32-bit ARM (`armeabi-v7a`).

## Native Packaging & ABI Splits

Configured in `app/build.gradle.kts`:
- `minSdk = 26` (Android 8.0), `targetSdk = 35`, `compileSdk = 35` — Android 11 (API 30) supported.
- ABI splits enabled: `armeabi-v7a`, `arm64-v8a`, `x86_64`, plus `isUniversalApk = true`.
- `x86` `.so` files excluded (`excludes += "**/x86/*.so"`).
- `useLegacyPackaging = true` compresses native libraries to reduce sideloaded APK size (important on 32 GB storage).
- Native speech dependency: `sherpa-onnx` v`1.13.8` AAR (SHA-256 verified by `fetchSherpaOnnx` task).
- Verification script: `python3 scripts/check-apk-abis.py debug` verifies ELF class/machine headers for `libsherpa-onnx-jni.so`, `libonnxruntime.so`, and (if built) `libllama_server.so` across all 4 APK variants.

## Model & Storage Safeguards

| Model | Approx. Download / Disk | Safeguard |
|---|---|---|
| On-device LLM (GGUF / `llama-server`) | ~1 GB download, >1.2 GB RAM peak | **Blocked** on `CONSTRAINED_2GB` devices (`DeviceProfile.allowLocalLlm(ctx)` returns `false`); `EmbeddedRuntime.isSupported()` and `startDownloadIfNeeded()` refuse download/start cleanly. |
| Wake word (`sherpa-onnx` Zipformer KWS) | 17 MB download (~5 MB pruned) | Storage check (`60 MB + 250 MB` margin), HTTP timeouts, temp file cleanup on failure. |
| Offline ASR (`sherpa-onnx` Zipformer) | 57 MB download | Storage check (`160 MB + 250 MB` margin), HTTP timeouts, temp file cleanup on failure. |
| Kokoro voice (`kokoro-en-v0_19` int8) | 100 MB download (~250–330 MB RAM on 2 GB tier) | Storage check (`320 MB + 250 MB` margin), 60-char chunk cap and 60s idle unload on 2 GB tier, `onTrimMemory`/`onLowMemory` unload hooks, automatic fallback to Android/HayaiTTS if load fails. |

## Important Hardware Caveat

APK build and ELF ABI inspection confirm **packaging compatibility only**. Actual runtime stability, wake-word accuracy, Kokoro RTF/RAM usage, and HayaiTTS playback **must** be verified on the physical SM-T295.
