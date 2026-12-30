# CodeGram — Agent Engineering Guidelines

## Fast Testing Rule — Debug APK Only

1. During active testing, EVERY push to `main` builds **ONLY `CodeGram-debug.apk`** (never Release APK).
2. Release APK builds are strictly reserved for explicit `v*` tags or when the user says "build release APK".
3. Always keep `codegram-release.jks` signing on Debug APK for frictionless in-place updates (`SHA-256: 37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`).
4. After CI turns GREEN, download ONLY `CodeGram-debug.apk` into `$HOME/codegram_dl_tmp` first, verify non-empty size, then copy to `/storage/emulated/0/CodeGram Debug/CodeGram-debug.apk` (never `rm -f` existing APK before download succeeds).
5. Never touch or regress any item in `LOCKED_WORKING_FEATURES.md`.

## Permanent Production-Ready Android App Standards

1. **Modern Stack:** 100% Kotlin + Jetpack Compose + Material 3, edge-to-edge system insets (`statusBarsPadding`, `navigationBarsPadding`, `imePadding`), full Dark Mode + Light Mode.
2. **Flagship UI/UX & Animations:** Crisp visual hierarchy, lightweight Compose animations (`AnimatedVisibility`, `AnimatedContent`, `animateContentSize`), zero clipped text or overlapping controls.
3. **Complete Real Resources:** Vector Drawables (`res/drawable/ic_*.xml`), adaptive launcher icons (`mipmap-*`), `themes.xml`, `strings.xml` — zero missing resources, zero Unicode emojis as UI icons (`python3 scripts/check_zero_emoji.py` must report `0`).
4. **100% Real & Functional:** Real end-to-end persistence (SQLite/Room/DataStore), real navigation, validation, loading/empty/error states — zero fake data, zero demo screens, zero dummy buttons, zero `TODO()` stubs.
5. **Mandatory Accurate `README.md`:** Every built/updated Android repository must keep a clean root `README.md` documenting only verified details (Overview, Tech Stack, Real Features, Project Structure, Build/Test/CI instructions), plus unit tests and `.github/workflows/*.yml`.
6. **Zero Backend / Zero Localhost Ports:** Antigravity CLI (`agy`) only, direct PRoot pipes, no `stdbuf`, no `moveTaskToBack(`. Run `python3 scripts/check_forbidden_patterns.py` (narrow allowlist strictly for the pinned `firebase-tools` stdio MCP preset metadata, curated `firebase/agent-skills` source URLs, and zero-port detector patterns in `PluginsSecurityDetector.kt`; all Firebase SDKs, cloud backends, and localhost HTTP listeners remain strictly blocked).
7. **Plugins Manager V2 Safety:** Third-party GitHub MCP repos run inside PRoot, which is NOT a complete security sandbox. Shallow clone (`--depth 1`, no hooks/submodules/LFS), validate command arrays directly (never `sh -c`/`bash -c`), keep disabled plugins at zero child processes, store plugin secrets exclusively in `PluginSecretStore` (per-plugin Android Keystore AES-256-GCM), and inject secrets only in memory per matching Chat/Task turn.
8. **Skills Manager V2 Safety:** Skills under `~/.codegram/skills/` are supplemental guidance only and never override user requests, `AGENTS.md`, `LOCKED_WORKING_FEATURES.md`, or active Permission Modes. Never auto-execute bundled `scripts/` files; keep non-pinned skills progressively indexed (capped for 4 GB RAM phones).
9. **Background Survival & GitHub OAuth Recovery:** `CodeGramWorkspaceService` runs as a single main-process `specialUse` foreground service (`START_STICKY`, `PARTIAL_WAKE_LOCK` default ON, NO Wi-Fi lock, NO `:bg` process), staying alive until explicit `Exit`. GitHub OAuth Device Flow (`GitHubOAuthSessionManager`) is Application-scoped, persists encrypted pending transactions via `TokenCipher` AES-256-GCM + synchronous `.commit()` before launching `Intent.ACTION_VIEW`, and recovers idempotently in `onCreate()`, `onNewIntent()`, and `onResume()`. Build/test exclusively via GitHub Actions (`gh workflow run android-debug.yml --ref <branch>`); never run local Gradle in Termux.

## Jarvis Voice Assistant & Runtime Map

CodeGram includes **Jarvis**, a full-duplex **Gemini Live API** neural voice assistant (zero Android `TextToSpeech`, zero cloud backend):

- [JarvisLiveController.kt](app/src/main/java/com/codegram/android/runtime/JarvisLiveController.kt) — Gemini Live WebSocket (`BidiGenerateContent`) lifecycle, tool dispatch, voice-only confirmation gate (`resolve_pending_confirmation`), direct tool aliases, session resumption, and inline tool chip state.
- [JarvisLiveModels.kt](app/src/main/java/com/codegram/android/runtime/JarvisLiveModels.kt) — Live models (`gemini-live-1`, `gemini-live-duplex-1`, `gemini-4-live`, `gemini-3.8-live`, `gemini-3.1-flash-live-preview`), 30 neural voices, `JarvisLiveUiState`, `JarvisToolChipEvent`, and `JarvisLiveProtocol` (`36` compact tool declarations).
- [JarvisAudioEngine.kt](app/src/main/java/com/codegram/android/runtime/JarvisAudioEngine.kt) — Full-duplex 16 kHz mic / 24 kHz `AudioTrack` (`USAGE_VOICE_COMMUNICATION`, `MODE_IN_COMMUNICATION`, speaker routing, hardware `AEC`/`NS`/`AGC`, `POST_SPEECH_ECHO_TAIL_MS = 350L`, echo-bleed zero-silence guard, pre-roll buffer).
- [JarvisBrainAndMemory.kt](app/src/main/java/com/codegram/android/runtime/JarvisBrainAndMemory.kt) — Persona presets, custom Jarvis display name, strict Hinglish system instruction lock, and Long-Term Memory engine (backed by per-repo SQLite `brain_memories`).
- [JarvisHardwareTools.kt](app/src/main/java/com/codegram/android/runtime/JarvisHardwareTools.kt) — Native Android device controls (`get_time`, `get_battery`, `get_network_info`, `set_torch`, `get_volume`, `set_volume` for `STREAM_MUSIC` + `STREAM_VOICE_CALL`, `mute_vibrate`, `get_brightness`, `set_brightness`, Wi-Fi/Bluetooth/DND status & panels, audio routing).
- [JarvisDeviceTools.kt](app/src/main/java/com/codegram/android/runtime/JarvisDeviceTools.kt) — Native `get_system_stats` (sticky `ACTION_BATTERY_CHANGED`, RAM, swap, storage, thermal, loadavg), APK verification/install/delete, and fuzzy `JarvisAppMatcher` (`open_app` / `launch_app`).
- [JarvisAutomationTools.kt](app/src/main/java/com/codegram/android/runtime/JarvisAutomationTools.kt) — Scoped automation helpers for `whatsapp_message` (contact dedupe, WhatsApp account preference, `+91` default, last-4-digit reporting) and `play_youtube` (non-Ad/non-Shorts real video filter).
- [JarvisAccessibilityService.kt](app/src/main/java/com/codegram/android/voice/JarvisAccessibilityService.kt) — Scoped AccessibilityService (`com.whatsapp`, `com.google.android.youtube` only; **armed-flag-only safety**, zero clicks when disarmed) with `res/xml/jarvis_accessibility_config.xml`.
- [JarvisLiveScreen.kt](app/src/main/java/com/codegram/android/ui/voice/JarvisLiveScreen.kt) — Main Jarvis stage (OLED Dark/Light Aurora Core AND optional **3D Clay** pastel stage), inline Tool Execution Chips, live captions, and vector icon-only dock.
- [JarvisSettingsHub.kt](app/src/main/java/com/codegram/android/ui/voice/JarvisSettingsHub.kt) & [JarvisSettingsExtraSections.kt](app/src/main/java/com/codegram/android/ui/voice/JarvisSettingsExtraSections.kt) — Dedicated Settings sections (Persona & Jarvis Name, Orb & Bubble + 3D Clay toggle, Voices Male/Female, Noise Shield, Owner Voice ID, Language, Memory, Brain, Models & API Key, Tools & Accessibility, Briefings, Diagnostics).
- [SettingsStore.kt](app/src/main/java/com/codegram/android/data/SettingsStore.kt) — SharedPreferences & Android Keystore-encrypted secrets (`gemini_api_key_enc`, owner voiceprint, plan cards, turn journal).
- [MainActivity.kt](app/src/main/java/com/codegram/android/MainActivity.kt) & [CodeGramApp.kt](app/src/main/java/com/codegram/android/CodeGramApp.kt) — Activity bridge, runtime permissions (`RECORD_AUDIO`, `READ_CONTACTS`, `CAMERA`), and `JarvisToolHost` wiring.

## Jarvis Build & Safety Rules
- **CI-only debug build command:** `gh workflow run android-debug.yml --ref <branch> && sleep 5 && gh run watch`
- **CI-only release build command:** `gh workflow run build-release.yml --ref feature/<branch> && sleep 5 && gh run watch`
- **Debug APK copy path:** `/storage/emulated/0/CodeGram Debug/CodeGram-debug.apk`
- **Never** write API keys, OAuth tokens, passwords, or secrets into code, commits, logs, screenshots, or memory.
- **Zero `startActivity(` in `CodeGramApp.kt`** (use `PendingIntent.getActivity(...).send()`), **never touch or commit `.kotlin/`**.
- **Bump `versionName` by one patch point** when preparing a release build (`app/build.gradle.kts`).
- **Honest tool reporting:** say a WhatsApp message was sent or a YouTube video started playing ONLY when the tool response explicitly confirms `sent=true` or `auto_played=true`.
