# CodeGram — Agent Engineering Guidelines

## Fast Testing Rule — Debug APK Only

1. During active testing, EVERY push to `main` builds **ONLY `CodeGram-debug.apk`** (never Release APK).
2. Release APK builds are strictly reserved for explicit `v*` tags or when the user says "build release APK".
3. Always keep `codegram-release.jks` signing on Debug APK for frictionless in-place updates (`SHA-256: 37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`).
4. After CI turns GREEN, download ONLY `CodeGram-debug.apk` into `$HOME/codegram_dl_tmp` first, verify non-empty size, then copy to `/storage/emulated/0/CodeGram/CodeGram-debug.apk` (never `rm -f` existing APK before download succeeds).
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
