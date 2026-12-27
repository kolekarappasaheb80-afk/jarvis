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

## New Account Recovery & Audit Findings (2026-12-27)

- **Workspace state before clone**: Fresh workspace (`/home/antigravity`) containing only `.android` and `.gradle`. No prior repository checkout, no uncommitted modifications, and no partial local work.
- **Repository recovery**: Cloned `kolekarappasaheb80-afk/jarvis` into `/home/antigravity/kolekarappasaheb80-afk/jarvis` and checked out `vision-jarvis-custom` tracking `origin/vision-jarvis-custom`.
- **Remote verification**: `origin/vision-jarvis-custom` HEAD verified at `9bd75b7423d596b96ebe7313170876298056802c` (`fix(runtime): phase 13 - ARM compatibility and low-RAM/storage model safeguards`).
- **Working tree**: Clean (`git status` reports nothing to commit, working tree clean).
- **Phases 1–13 inspection (`855bdd0..9bd75b7`)**: 37 files changed (2,493 insertions, 223 deletions). All 13 prior phase commits are present on `origin/vision-jarvis-custom`:
  - Phase 1 (`85027b3`), Phase 2 (`c69a14f`), Phase 3 (`0fde72c`)
  - Phase 4 (`e9617a5`), Phase 5 (`c0cb61a`), Phase 6 (`2867f20`), Phase 7 (`9ecac55`)
  - Phase 8 (`3f6be0f`), Phase 9 (`bb49847`), Phase 10 (`757aa73`), Phase 11 (`91d5dde`)
  - Phase 12 (`4185b43`), Phase 13 (`9bd75b7`)
- **Verification caveat**: Phases 4–13 recorded structural / `aapt2 compile` checks only; Gradle compilation and unit tests were previously blocked by Maven Central HTTP 429. No feature has been physically verified on the SM-T295 tablet.
- **Build environment**: OpenJDK 21 (`21.0.13.0.3`), `ANDROID_HOME=/opt/android-sdk` (`android-34`, `android-35`, `android-36`; build-tools `33.0.2`, `34.0.0`, `35.0.0`), `gh` authenticated as `kolekarappasaheb80-afk`. `agy` CLI not installed; quota cannot be queried.
- **Exact starting point**: Phase 14 — Accessibility automation reliability.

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
| Phase 13 | ARM compatibility and model safeguards | Completed & pushed (`9bd75b7`) — `EmbeddedRuntime` 2 GB LLM guard, `ModelDownloader` storage margin + timeouts + temp cleanup, `docs/ARM_COMPATIBILITY.md` |
| Phase 14 | Accessibility automation reliability | Completed & pushed (`e0d3b5c`) — `:app:compileDebugKotlin` & unit-test compile passed; 31/31 non-Robolectric tests passed; 19 Robolectric tests blocked by Maven Central HTTP 429; physical SM-T295 test pending |
| Phase 15 | Automation safety and privacy | Completed (pending push below) — `AutomationSafety` step/duration caps, loop guard, cloud redaction, password input block, `cancelPendingReview`, `long_press` confirmation, Hindi regex fix; 36/36 JVM tests passed |
| Phase 16 | Unit tests and compilation | In progress |
| Phase 17 | Regression and feature verification | Pending |
| Phase 18 | APK build and ABI packaging | Pending |
| Phase 19 | APK compatibility and final technical inspection | Pending |
| Phase 20 | Final APK packaging and GitHub verification | Pending |
| Phase 21 | Final documentation and handover | Pending |

## Phase 14 Notes — Accessibility Automation Reliability (2026-12-27)

- **Changes**:
  - `ScreenReader.kt`: fallback to `rootInActiveWindow` when `service.windows` is empty/throws; safe node reads; skip empty (`bounds.isEmpty`) nodes; bound total visited nodes (`MAX_INSPECTED`) during `walk()`; fail closed on `SecurityException` in `containsSensitiveContent()`; added `capturedAtMs` to `ScreenSnapshot`.
  - `JarvisAccessibilityService.kt`: clear stale `snapshot`/`review` on `ACTION_SCREEN_OFF` and `onDestroy()`; guard `onAccessibilityEvent`, `requireUnlocked`, `element`, `labelOf`, `labelAt`, `tapByText`, `waitForForeground`, `tapVideoResult`, and `openApp`; recycle `hw`/`full`/`scaled` bitmaps + `try/finally` close `hardwareBuffer` in `screenshot()`; cap ancestor traversal (`MAX_PARENT_HOPS = 20`); clamp gesture coordinates and validate finite coords/duration/scroll directions; retry `ACTION_SET_TEXT` once after `ACTION_CLICK` for unfocused fields; handle `InterruptedException` cleanly across waits.
  - `GuideOverlay.kt` & `SettingsGuide.kt`: guard detached window `addView`/`removeViewImmediate`, stale node reads, `rangeInfo?.current`, and `InterruptedException`.
  - `PhoneAgent.kt`: verify live `JarvisAccessibilityService.instance` per action; validate JSON coords/text; classify failed tool outputs with `isError = true`; record only successful non-blocked actions in `actionLog`; use `sleepCancellable` and `safeObserve` in error recovery.
  - `router/FastActionExecutor.kt`: fix `FastCommand.Scroll` success check (`Scrolled`/`Swiped` instead of `!contains("failed")` which missed `"Scroll unavailable."`); pass `canAct` and guard stale reads in `waitForResult`.
  - `agent/FastCommandRouter.kt`: check actual return values of `pressKey`/`scroll` instead of assuming success; delegate screenshot to `pressKey("screenshot")` (API 28+).
  - Added `app/src/test/java/com/jarvis/assistant/accessibility/ScreenReaderReliabilityTest.kt` (5 Robolectric tests).
- **Compilation**:
  - `./gradlew :app:compileDebugKotlin --no-daemon --stacktrace`: **BUILD SUCCESSFUL** (19 actionable tasks; `sherpa-onnx-1.13.8.aar` downloaded and SHA-256 verified; Phases 4–13 + Phase 14 sources compiled cleanly).
  - Unit test Kotlin compilation (`:app:compileDebugUnitTestKotlin`): **succeeded**.
- **Tests executed** (`:app:testDebugUnitTest`):
  - `agent.SensitiveActionsTest`: 5/5 passed
  - `apps.YouTubeActionTest`: 5/5 passed
  - `router.FastCommandRouterTest`: 21/21 passed
  - `accessibility.ScreenReaderReliabilityTest`: 0/5 executed (blocked by Maven Central HTTP 429 fetching `org.robolectric:android-all-instrumented:15-robolectric-12650502-i7`)
  - `agent.FastCommandRouterTest`: 0/7 executed (same Maven Central HTTP 429)
  - `PrivacyBoundaryTest`: 0/7 executed (same Maven Central HTTP 429)
- **Not yet verified**: Robolectric tests (blocked by external Maven Central 429) and physical-device testing on SM-T295.

## Phase 15 Notes — Automation Safety and Privacy (2026-12-27)

- **Changes**:
  - `agent/AutomationSafety.kt` (new): hard step clamp (`5..80`), 5-minute run deadline (`MAX_RUN_DURATION_MS`), `RepeatedActionGuard` (blocks >2 identical consecutive calls, aborts after 4 repeat blocks or 5 consecutive failures), `redactForOnlineAi` (masks Bearer tokens, known API keys, labeled OTP/PIN/CVV/password values, and 13–19 digit card/account numbers while preserving `+`-prefixed phone numbers and normal UI text), and pure-JVM `signature(name, Map)`.
  - `agent/SensitiveActions.kt`: added destructive/financial/Hindi confirmation labels (`uninstall`, `factory reset`, `erase`, `purchase`, `checkout`, `confirm order`, `clear data`, `clear all`, `remove account`, `भेजें`, `भुगतान`, `हटाएं`, `खरीदें`) and fixed Devanagari boundary bug (replaced trailing `\b` with `(?=\s|$|[.,!?;:])` after `AutomationSafetyTest` caught `भुगतान` mismatch).
  - `Settings.kt`: clamped `maxSteps` getter/setter via `AutomationSafety.clampMaxSteps`.
  - `agent/PhoneAgent.kt`: enforced clamped step limit, wall-clock deadline, `RepeatedActionGuard`, post-`send` cancellation check, confirmation check on `long_press`, `redactForOnlineAi` for non-local/cloud models, and capped exception messages (`take(160)`).
  - `accessibility/JarvisAccessibilityService.kt`: added `cancelPendingReview()` and defense-in-depth refusal to type into `isPassword` nodes.
  - `service/JarvisService.kt`: called `JarvisAccessibilityService.instance?.cancelPendingReview()` in `cancelForeground()`.
  - `agent/OpenAiCompatibleSession.kt`: reduced cloud full text history to 2 screens (1 on-phone) and screenshot retention to 1 image; removed raw HTTP error body logging from `Log.e`.
  - `agent/AutomationSafetyTest.kt` (new): 5 pure-JVM unit tests.
- **Compilation**: `:app:compileDebugKotlin` and `:app:compileDebugUnitTestKotlin` passed cleanly.
- **Tests executed**: `AutomationSafetyTest` (5/5), `SensitiveActionsTest` (5/5), `AppTipsTest` (5/5), `router.FastCommandRouterTest` (21/21) — **36/36 passed**. (`AnthropicTransportTest` and `RateLimitTest` were blocked by Maven Central HTTP 429 downloading Robolectric's `android-all-instrumented` jar.)


