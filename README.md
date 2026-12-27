<div align="center">

<img src="docs/assets/codegram-banner.svg" alt="CodeGram v2.1.0 — Autonomous Android Linux Coding Workspace" width="100%" />

<h3>Build, debug, preview, and ship real software straight from your phone.</h3>

<p>
  <a href="https://github.com/firstcompile-ai/CodeGram/releases/tag/v2.1.0"><img src="docs/assets/badge-release.svg" alt="Release v2.1.0" height="28" /></a>
  <img src="docs/assets/badge-kotlin.svg" alt="Kotlin 2.0.21" height="28" />
  <img src="docs/assets/badge-compose.svg" alt="Compose M3" height="28" />
  <img src="docs/assets/badge-android.svg" alt="Android API 26+ arm64" height="28" />
  <a href="LICENSE"><img src="docs/assets/badge-license.svg" alt="MIT License" height="28" /></a>
</p>

<p>
  <a href="https://github.com/firstcompile-ai/CodeGram/releases/latest">
    <img src="docs/assets/cta-download.svg" alt="Download Latest APK v2.1.0" width="320" />
  </a>
</p>

<p>
  <a href="#features">Features</a> &middot;
  <a href="#architecture">Architecture</a> &middot;
  <a href="#quick-start">Quick Start</a> &middot;
  <a href="#security">Security</a> &middot;
  <a href="#license">License</a>
</p>

</div>

---

**CodeGram** is a 100% on-device Android Linux coding workspace powered exclusively by **Antigravity CLI (`agy`)**, Termux ARM64 PRoot, direct PTY / NDJSON stdio pipes, and zero-backend GitHub integration.

No relay server. No localhost HTTP ports. No monthly backend cost. Built OLED-first (`#000000` + Deep Midnight Sapphire `#0A163D` to `#3B82F6`) with a matched Light Mode, Vector Drawable icons only, and zero Unicode emojis in app UI.

---

## Features

<img src="docs/assets/highlights.svg" alt="CodeGram Key Capabilities" width="100%" />

### Dual-Mode AI (`Chat` &amp; `Task`)

- **Strict Mode Isolation** — `Chat` stays clean with zero repo or CI clutter. `Task` locks each thread to its own repo, branch, and workspace directory.
- **Antigravity CLI (`agy`) Only** — Communicates natively over OS `stdin`/`stdout`/`stderr` pipes (`agy acp --stdio` via `agy_acp_client.py` and `agent_stdio_runner.py`).
- **Borderless Execution Tree** — `TaskExecutionTreeHud` displays live `Thought`, `Explored`, `Ran`, `Edited`, and indented `X/Y steps` checklists directly on the OLED canvas.
- **Live Thoughts &amp; Interviews** — Streams unbuffered 2-line thoughts (`Thought for Xs`) with zero fake text, plus a minimal 1-question-at-a-time spec interview sheet when requirements are missing.
- **Termux-Grade Parallel Runs** — Application-scoped `SessionExecutionManager` executes concurrent chats with a silent `IMPORTANCE_MIN` `START_STICKY` service (`CodeGramWorkspaceService`) and SQLite checkpoints.
- **Instant Stop &amp; Zero-Loss Drafts** — `StopIntentDetector` intercepts cancel commands in English, Hindi, and Hinglish. `composer_drafts` persists text and collapsible pasted prompt cards per thread.

### Autonomous CI/CD &amp; Builds

- **GitHub OAuth Device Flow** — Zero-backend `github.com/login/device` login (public Client ID only, scope `repo delete_repo workflow read:user`) with automatic PRoot credential sync.
- **Live Build Status Monitor** — Context-aware chip polls GitHub Actions `/runs` and `/jobs` every 3 seconds. Full-screen view supports expandable `Jobs & Steps`, `Re-run All`, and `Open Full Job Logs`.
- **Auto-Fix &amp; APK Cards** — Inspects failing CI logs, runs `Fix with agy` on the same locked repo, and delivers 1-tap APK install cards (`Download` &rarr; `%` &rarr; `Install` &rarr; `Open App`) to `Downloads/CodeGram/apks/`.
- **On-Device ARM64 Gradle Builds** — Optional `codegram-install-android-sdk` installs OpenJDK 17, ARM64 `aapt2`, `android-34`, and build-tools `34.0.0` into `/opt/android-sdk`. Local `./gradlew` APKs auto-detect in chat.

### Workspace, Canvas &amp; Native Tools

- **PRoot Terminal** — Ubuntu 24.04 ARM64 with `terminal-emulator:v0.118.3`, multi-session `pty_shell.py`, 3-line Menu Extra-Key, and session drawer.
- **Files, Git &amp; Web Preview** — Async `FilesEditorScreen` (with binary / large-file guard and image viewer), `GitControlScreen`, zero-port `WebPreviewScreen`, and 1:1 gesture push drawer.
- **Canvas Viewer (`Code | Preview`)** — Renders `.html`, `.pdf`, `.md`, `.txt`, and image deliverables with A4 pagination (`PdfRenderer` + `LruCache`), `1x`&ndash;`5x` pinch zoom, double-tap `2.5x`, and 4-way pan; HTML/website deliverables show cached sandboxed snapshot thumbnails in chat and open straight into Preview served strictly through `WebViewAssetLoader` (no device file access, no network, no JS bridge).
- **Rich Markdown &amp; Selection** — Clean H1&ndash;H6 headings, syntax-highlighted code blocks with block-level Copy, clickable filename links, and per-bubble native `SelectionContainer` handles.
- **Offline Vosk Voice &amp; Local Brain** — Silent 16 kHz `AudioRecord` + `vosk-android:0.3.75` (`en-IN` ~36 MB / `hi-IN` ~42 MB on demand). `codegram.db` (SQLite WAL + FTS5/FTS4) stores global and per-repo memories.
- **Biometric Guard &amp; Updater** — Hard-gated `BiometricGuardController` lock screen, Keystore AES-256-GCM `TokenCipher`, and in-app updater checking `releases/latest`.

---

## Architecture

<img src="docs/assets/architecture.svg" alt="CodeGram System Architecture Flow" width="100%" />

```text
CodeGram/
├── app/src/main/assets/runtime/     # agy_acp_client, runner, pty_shell, SDK installer
├── app/src/main/java/com/codegram/android/
│   ├── agents/       # Prompt engine, registry, secret masker
│   ├── data/         # SQLite WAL + FTS5 Brain, drafts, GitHub REST & Device Auth
│   ├── navigation/   # Predictive-back priority stack & double-back exit
│   ├── pty/          # SessionExecutionManager, StdioAgentBridge, workspace service
│   ├── runtime/      # PRoot launcher, Vosk STT, PDF converter, auth vault
│   ├── security/     # BiometricGuardController
│   ├── ui/           # Chat, Task, Canvas, Terminal, Settings, Theme
│   ├── update/       # In-app APK & agy CLI updaters
│   └── workspace/    # File, Git & workspace coordinators
├── docs/assets/      # Local SVG banner, badges, CTA, highlights & architecture
└── scripts/          # check_zero_emoji.py, fetch_termux_proot.sh
```

---

## Quick Start

1. **Install APK** — Grab [`CodeGram-v2.1.0.apk`](https://github.com/firstcompile-ai/CodeGram/releases/latest) (`arm64-v8a`, Android 8.0 / API 26+). Permanent signing keeps upgrades in place.
2. **Bootstrap &amp; Sign In** — Let CodeGram set up Ubuntu 24.04 ARM64 PRoot, then install and authenticate **Antigravity CLI (`agy`)** in Settings &rarr; Agents Manager.
3. **Optional: Connect GitHub** — Sign in via Device Flow (`github.com/login/device`) for repo creation, Actions monitoring, `Re-run All`, job logs, and APK cards.
4. **Pick a Mode** — Use **`Chat`** for Q&amp;A and Canvas deliverables, or **`Task`** for repo-locked builds and live CI monitoring.
5. **Optional: Local SDK** — Run `codegram-install-android-sdk` in the in-app Terminal for on-device ARM64 Gradle builds.

### Build from Source

```bash
bash scripts/fetch_termux_proot.sh
python3 scripts/check_zero_emoji.py
python3 -m py_compile app/src/main/assets/runtime/*.py
./gradlew testDebugUnitTest assembleDebug --build-cache --parallel -x lintDebug
```

| Workflow | Trigger | Verified Output |
| --- | --- | --- |
| `android-debug.yml` | Push to `main` | Unit tests + signed debug APK |
| `release.yml` | Tag `v*` / dispatch | `CodeGram-<tag>.apk` + `.sha256` |

**`v2.1.0` checksum (`11.94 MiB`):**
`a85bf187a1bbb872fd30e1c58546c7db417356decb04c9df68f644dd821823a7`

See [AGENTS.md](AGENTS.md) and [LOCKED_WORKING_FEATURES.md](LOCKED_WORKING_FEATURES.md) for engineering guardrails.

---

## Security

- **`$0/month`, Zero Backend** — Everything runs on-device in Android + PRoot. CI blocks `8787`/`8797`, `ServerSocket`, and backend patterns.
- **Zero Hardcoded Secrets** — Public GitHub OAuth Client ID only (no secret). Release keystore exists strictly inside ephemeral CI temp storage.
- **Encrypted &amp; Locked** — AES-256-GCM `TokenCipher` via Android Keystore, hard-gated `BiometricGuardController`, and scoped auth vault mounts (`/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, `/root/.gemini`).
- **Offline Voice &amp; Local Memory** — Vosk STT runs locally after download. SQLite Brain never leaves device storage.
- **CI Hygiene Gates** — Enforces zero Unicode emojis (`check_zero_emoji.py`), SVG Vector Drawables only, and Python syntax checks.

---

## License

Built with [Termux](https://github.com/termux) (`proot`, `terminal-emulator:v0.118.3`), [Ubuntu 24.04 ARM64](https://ubuntu.com/), [Vosk](https://alphacephei.com/vosk/), Jetpack Compose / Material 3, OkHttp, Coil, Apache Commons Compress, XZ for Java, and **Antigravity CLI (`agy`)**.

**MIT License** — Copyright (c) 2026 `firstcompile-ai / CodeGram Contributors`. See [LICENSE](LICENSE).
