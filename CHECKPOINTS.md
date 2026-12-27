# JARVIS Autonomous Engineering Checkpoints

Branch: `vision-jarvis-custom` (branched from `master` at `855bdd0`)
Remote: `origin` (`https://github.com/kolekarappasaheb80-afk/jarvis.git`)
Target Device: Samsung Galaxy Tab A 8.0 (2019), SM-T295 — Android 11 (API 30), 2 GB RAM, 32 GB storage, ARM 32-bit (`armeabi-v7a`)

## Recovery Protocol

1. Never discard uncommitted changes.
2. Inspect `git status`, `git branch -vv`, and `git log --oneline -n 10`.
3. Confirm `origin/vision-jarvis-custom` matches the latest verified checkpoint.
4. Resume from the first incomplete phase below.
5. Never commit secrets, signing keys, API keys, APKs, build caches, or private screen contents.
6. Quota check: `agy` CLI is not installed in this cloud workspace; quota/reset time cannot be inspected. Treat every phase as potentially final and commit + push immediately after each phase.

## Phase 3 Recovery & Audit Findings (2026-12-27)

- **Workspace state before clone**: Fresh workspace (`/home/antigravity`) containing only `.android` and `.gradle` caches (~252 KB). No repository checkout, no uncommitted edits, and none of the previously reported 34 modified files were present locally or on GitHub.
- **Repository recovery**: Cloned `kolekarappasaheb80-afk/jarvis` on branch `vision-jarvis-custom` into `/home/antigravity/jarvis`. Verified remote `origin/vision-jarvis-custom` HEAD matched expected commit `c69a14fb6d1a0fd31907547917c4258e85190cb5`.
- **Diff vs `origin/master` (`855bdd0`)**: Only `CHECKPOINTS.md` (25 lines added). No custom source modifications were committed prior to Phase 3. Previously reported 34-file changes are **not recovered**.
- **Build environment verified**:
  - JDK 21 (`JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`)
  - Android SDK (`ANDROID_HOME=/opt/android-sdk`): platforms `android-34`, `android-35`, `android-36`; build-tools `33.0.2`, `34.0.0`, `35.0.0`
  - Gradle Wrapper `8.11.1`, AGP `8.7.3`, Kotlin `2.0.21`
  - `app/libs/sherpa-onnx-1.13.8.aar` is gitignored and fetched automatically by `fetchSherpaOnnx` (with SHA-256 verification) during build
- **Codebase inventory**:
  - 94 Kotlin files in `app/src/main/java`; 56 Kotlin test files in `app/src/test/java`
  - `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35` (Android 11 / API 30 supported)
  - ABI splits: `arm64-v8a`, `armeabi-v7a`, `x86_64`, plus `isUniversalApk = true`; `x86` excluded; `useLegacyPackaging = true`
  - `AndroidManifest.xml` already declares `<queries>` for `android.intent.action.TTS_SERVICE`, `android.speech.RecognitionService`, and launcher intents (required for Android 11+ package visibility)
  - Note: `.github` is listed in `.gitignore` (existing workflows remain tracked from upstream `master`)
- **Architectural & gap audit for remaining phases**:
  - **HUD / UI (Phases 4–7)**: Monochrome dark palette (`#0F0F10` bg, `#F2F2F2` accent in `values/colors.xml`), minimal plain-disc `ArcReactorView` (80 lines), no `layout-land/` or `layout-sw600dp/` tablet layouts, no circular diagnostic gauges or live waveform view.
  - **Voice / TTS (Phases 8–11)**: `SystemVoice.kt` uses only default `TextToSpeech(context)` with no engine/voice discovery or selection UI. Default `voiceEngine` in `Settings.kt` is `"kokoro"`. Wake prompt in `JarvisService.kt:462` is `"Yes?"` rather than `"Yes, sir?"`. No HayaiTTS integration or references exist yet.
  - **Low-RAM & ARM (Phases 12–13)**: Only `Kokoro.kt:225` checks `isLowRamDevice || totalMem in 1..4_500_000_000L` (4 GB threshold, shrinks piece length to 90 chars). No broader device profiler or 2 GB RAM safeguards/download guards.
  - **Automation & privacy (Phase 14)**: `ScreenReader.kt` skips password fields and `isAccessibilityDataSensitive` (API 34+), and `SensitiveActions.kt` flags sensitive labels. `accessibility_service_config.xml` enables `flagIncludeNotImportantViews` and `canTakeScreenshot="true"`; review cancellation, limits, and confirmations.
  - **Duplicate upstream modules noted**: Both `agent/FastCommandRouter.kt` and `router/FastCommandRouter.kt` exist; both `agent/LocalServerManager.kt` and `ai/LocalServerManager.kt` exist (pre-existing from `master`; audit carefully before touching).
  - **Upstream artifacts**: `claude-delivery/` directory is committed on `master`; preserved untouched.
  - **Build/test status**: No build or test run performed in Phase 3 (audit only). Phase 2 recorded baseline 4-ABI debug APKs built and verified (`armeabi-v7a` 26M, `arm64-v8a` 28M, `x86_64` 30M, `universal` 53M); APKs are not committed.

## Phases

| Phase | Description | Status |
|---|---|---|
| Phase 1 | Repository inspection, `vision-jarvis-custom` branch, checkpoint system | Completed & pushed (`85027b3`) |
| Phase 2 | Reproducible cloud build verification (Android SDK + Gradle + baseline APK/tests) | Completed & pushed (`c69a14f`) |
| Phase 3 | Workspace recovery and project audit | Completed & pushed (`0fde72c`) |
| Phase 4 | HUD design system | Completed & pushed (`e9617a5`) — `aapt2 compile` + XML cross-ref passed; Gradle tests pending (Maven Central 429) |
| Phase 5 | Central Arc Reactor | Completed & pushed (`c0cb61a`) — structural check passed; Gradle pending (Maven Central 429) |
| Phase 6 | Diagnostic gauges and waveform | Completed & pushed (`2867f20`) — structural check passed; Gradle pending (Maven Central 429) |
| Phase 7 | Home screen and tablet layout | Completed & pushed (`9ecac55`) — 23/23 ID parity + `aapt2 compile` passed; Gradle pending (Maven Central 429) |
| Phase 8 | Voice architecture audit | Completed & pushed (`3f6be0f`) |
| Phase 9 | System TTS discovery and selection | Completed & pushed (`bb49847`) — `aapt2 compile` + structural checks passed; Gradle pending (Maven Central 429) |
| Phase 10 | HayaiTTS compatibility | Completed & pushed (`757aa73`) — `aapt2 compile` + structural checks passed; on-device SM-T295 test still required |
| Phase 11 | Greeting and voice playback | Completed & pushed (`91d5dde`) — structural checks passed; Gradle pending (Maven Central 429) |
| Phase 12 | Low-RAM optimisation | Completed & pushed (`4185b43`) — structural checks passed; Gradle pending (Maven Central 429) |
| Phase 13 | ARM compatibility and model safeguards | Completed (`EmbeddedRuntime` 2 GB LLM guard, `ModelDownloader` storage margin + timeouts + temp cleanup, `docs/ARM_COMPATIBILITY.md`) |
| Phase 14 | Automation reliability and privacy | Pending |
| Phase 15 | Unit tests and code verification | Pending |
| Phase 16 | APK builds and compatibility verification | Pending |
| Phase 17 | Final delivery and handover | Pending |
