<div align="center">

<img src="docs/assets/codegram-banner.svg" alt="CodeGram v2.0.0 — Autonomous Android Linux Coding Workspace" width="100%" />

<br />

### Build, debug, preview, and ship real Android apps &amp; software straight from your phone.

<p>
  <a href="https://github.com/firstcompile-ai/CodeGram/releases/tag/v2.0.0"><img src="https://img.shields.io/badge/Release-v2.0.0-4285F4?style=flat-square&amp;labelColor=0A163D" alt="Release v2.0.0" /></a>
  <img src="https://img.shields.io/badge/Kotlin-2.0.21-7F52FF?style=flat-square&amp;labelColor=0A163D" alt="Kotlin 2.0.21" />
  <img src="https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square&amp;labelColor=0A163D" alt="Jetpack Compose Material 3" />
  <img src="https://img.shields.io/badge/Android-API_26%2B_(arm64--v8a)-34A853?style=flat-square&amp;labelColor=0A163D" alt="Android API 26+ arm64-v8a" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-1E3A8A?style=flat-square&amp;labelColor=0A163D" alt="MIT License" /></a>
</p>

<p>
  <a href="https://github.com/firstcompile-ai/CodeGram/releases/latest">
    <img src="https://img.shields.io/badge/DOWNLOAD_LATEST_APK-v2.0.0_(ARM64)-1E3A8A?style=for-the-badge&amp;labelColor=0A163D" alt="Download Latest APK v2.0.0" />
  </a>
</p>

<p>
  <a href="#features">Features</a> &middot;
  <a href="#architecture">Architecture</a> &middot;
  <a href="#quick-start">Quick Start</a> &middot;
  <a href="#build-from-source">Build</a> &middot;
  <a href="#security--privacy">Security</a> &middot;
  <a href="#credits--license">License</a>
</p>

</div>

---

**CodeGram** is a 100% on-device Android Linux coding workspace powered exclusively by **Antigravity CLI (`agy`)**, official Termux ARM64 PRoot, direct PTY / NDJSON stdio pipes, and zero-backend GitHub integration. No cloud proxy, no localhost HTTP ports, no monthly backend bill.

Designed OLED-first (`#000000` canvas with Deep Midnight Sapphire `#0A163D` to `#0D1D52` accents) plus a matched Light Mode, using Android Vector Drawables exclusively and zero Unicode emojis in the app UI.

---

## Features

### Dual-Mode AI Workflow (`Chat` &amp; `Task`)

| Capability | What It Ships |
| --- | --- |
| **Chat vs. Task Isolation** | Clean segmented pill switcher on Home. `Chat` stays distraction-free with zero repo or CI clutter; `Task` binds strictly to its own repository, branch, and workspace directory. |
| **Antigravity CLI (`agy`) Only** | Speaks natively over OS `stdin`/`stdout`/`stderr` pipes (`agy acp --stdio` via `agy_acp_client.py` and `agent_stdio_runner.py`). Zero wrapper servers, zero localhost ports. |
| **Borderless Execution Tree &amp; Plan Checklist** | Live `TaskExecutionTreeHud` renders real `Thought`, `Explored`, `Ran`, `Edited`, and indented `X/Y steps` checklists directly on the OLED canvas with no heavy card border. |
| **Real-Time Live Thoughts** | Streams unbuffered `agy` thought deltas into a sleek 2-line preview that auto-collapses (`Thought for Xs`) when output begins. Zero fake placeholder thoughts. |
| **Adaptive Interview Bottom Sheet** | Minimal editorial 1-question-at-a-time wizard (`STEP X OF Y`, `Skip all`, Back with preserved answers) triggered when key project requirements are missing. |
| **Parallel Background Execution** | Application-scoped `SessionExecutionManager` runs unlimited concurrent chats/tasks alongside a silent `IMPORTANCE_MIN` `START_STICKY` foreground service (`CodeGramWorkspaceService`) and SQLite checkpoints. |
| **Instant Stop &amp; Cancellation** | Pre-queue `StopIntentDetector` intercepts natural-language stop/cancel commands in English, Hindi, and Hinglish, and `turn_done` resets the Stop button immediately. |
| **Zero-Loss Drafts &amp; Long Prompts** | SQLite `composer_drafts` persists text and collapsible pasted prompt cards per mode and per thread across restarts. |

### Autonomous CI/CD &amp; Builds

| Capability | What It Ships |
| --- | --- |
| **GitHub OAuth Device Flow** | Zero-backend `github.com/login/device` authentication using a public OAuth App Client ID only (`repo delete_repo workflow read:user`), syncing credentials into PRoot automatically. |
| **Live Build Status Monitor** | Context-aware `Build Status` chip polls GitHub Actions `/runs` and `/jobs` every 3 seconds. Full-screen monitor displays run summary, expandable `Jobs & Steps` with durations, `Re-run All`, and `Open Full Job Logs`. |
| **Auto-Fix Loop &amp; APK Delivery** | Inspects failed CI logs, triggers `Fix with agy` to patch, commit, and push updates on the same locked repo, and delivers 1-tap APK artifact cards (`Download` &rarr; live `%` &rarr; `Install` &rarr; `Open App` / `Update`) to `Downloads/CodeGram/apks/`. |
| **On-Demand On-Device ARM64 Builds** | Optional `/usr/local/bin/codegram-install-android-sdk` installs OpenJDK 17, ARM64 `aapt2`, Android command-line tools, `android-34`, and build-tools `34.0.0` into `/opt/android-sdk`. Local `./gradlew` APKs auto-detect right in chat. |

### Workspace, Canvas &amp; Native Experience

| Capability | What It Ships |
| --- | --- |
| **Termux-Grade PRoot Terminal** | Ubuntu 24.04 ARM64 PRoot paired with `com.github.termux.termux-app:terminal-emulator:v0.118.3`, multi-session PTY shell (`pty_shell.py`), 3-line Menu Extra-Key, and CodeGram-themed left session drawer. |
| **Files, Editor, Git &amp; Web Preview** | Built-in `FilesEditorScreen` (off-main-thread IO with binary / large-file guard and image viewer), `GitControlScreen`, zero-port `WebPreviewScreen`, and interactive 1:1 push navigation drawer. |
| **Canvas Viewer (`Code \| Preview`)** | In-chat artifact cards open `.html`, `.pdf`, `.md`, and `.txt` deliverables in a full-screen viewer with A4 PDF pagination (`PdfRenderer` + `LruCache`), `1x`&ndash;`5x` pinch zoom, double-tap `2.5x` toggle, and 4-way panning. |
| **Editorial Markdown &amp; Native Selection** | Clean H1&ndash;H6 typography, syntax-highlighted fenced code blocks with block-level Copy, clickable filename links, tables, and per-bubble `SelectionContainer` drag handles. |
| **Offline Vosk Voice-to-Text** | Silent `AudioRecord` (16 kHz PCM) powered by `vosk-android:0.3.75` (`en-IN` ~36 MB and `hi-IN` ~42 MB models downloaded once on demand). Zero system beep, zero API cost. |
| **On-Device SQLite Brain** | Local `codegram.db` (SQLite WAL) with `brain_memories` and `FTS5` search (with automatic `FTS4` fallback) scoped globally or per repository. |
| **Biometric Guard &amp; Encryption** | Hard-gated root `BiometricGuardController` lock screen (re-locks on background, unlocks only on `onAuthenticationSucceeded()`), plus Android Keystore AES-256-GCM encryption (`TokenCipher`). |
| **In-App APK Updater** | Checks `releases/latest` directly from GitHub (`AppUpdateChecker`, `AppUpdateManager`, `AppUpdateDownloadService`), compares semantic/build versions, and downloads signed upgrades in-app. |

---

## Architecture

```mermaid
flowchart TB
    subgraph UI["Android Native UI (Kotlin + Jetpack Compose M3)"]
        HOME["Chat / Task Dual Mode<br/>Home & Thread Screens"]
        HUD["Execution Tree HUD &<br/>Adaptive Interview Sheet"]
        CANVAS["Canvas Viewer<br/>HTML / PDF / MD / TXT"]
        TERM["Termux PTY Terminal &<br/>Files / Git / Preview"]
        SECUI["Biometric Lock Screen &<br/>In-App Updater"]
    end

    subgraph CORE["Application Layer"]
        SEM["SessionExecutionManager<br/>(Parallel chatId Runs)"]
        SVC["CodeGramWorkspaceService<br/>(START_STICKY Keep-Alive)"]
        BRIDGE["StdioAgentBridge &<br/>DirectPtySession"]
        MON["GitHubLiveBuildMonitor<br/>(3s Actions Polling)"]
        VOICE["LiveVoiceTranscriber<br/>(Offline Vosk 16 kHz PCM)"]
    end

    subgraph STORE["On-Device Storage & Security"]
        DB["codegram.db (SQLite WAL)<br/>Chats, Drafts, Checkpoints & FTS5 Brain"]
        KEY["Android Keystore<br/>AES-256-GCM TokenCipher"]
        VAULT["Scoped AuthVaultManager<br/>Persistent CLI Credentials"]
    end

    subgraph PROOT["Ubuntu 24.04 ARM64 PRoot Runtime"]
        RUNNER["agent_stdio_runner.py &<br/>agy_acp_client.py"]
        AGY["Antigravity CLI (agy)<br/>acp --stdio"]
        PTY["pty_shell.py & git / gh /<br/>codegram-install-android-sdk"]
    end

    subgraph CLOUD["GitHub Cloud (Zero Custom Backend)"]
        OAUTH["OAuth Device Flow<br/>github.com/login/device"]
        REPOS["Git Repositories &<br/>gh / Actions Workflows"]
        CI["GitHub Actions CI/CD<br/>Logs & Signed APKs"]
        REL["GitHub Releases<br/>releases/latest"]
    end

    HOME --> SEM
    HUD --> SEM
    HOME --> VOICE
    CANVAS --> DB
    TERM --> BRIDGE
    SECUI --> KEY
    SECUI --> REL

    SEM --> SVC
    SEM --> BRIDGE
    SEM --> DB
    SEM --> MON

    BRIDGE <-->|"OS stdin/stdout/stderr pipes"| RUNNER
    RUNNER <--> AGY
    BRIDGE <-->|"PTY"| PTY
    VAULT -.->|"bind-mounted auth dirs"| PROOT
    KEY --> MON

    MON <-->|"REST API"| CI
    OAUTH --> KEY
    PTY <-->|"git / gh"| REPOS
    REPOS --> CI
    CI --> REL
```

### Repository Layout

```text
CodeGram/
├── app/src/main/
│   ├── assets/runtime/     # agy_acp_client.py, agent_stdio_runner.py, pty_shell.py, SDK installer
│   ├── java/com/codegram/android/
│   │   ├── agents/         # System prompt engine, agent registry, secret masker
│   │   ├── data/           # SQLite WAL + FTS5 Brain, drafts, GitHub REST & Device Auth
│   │   ├── navigation/     # Predictive-back priority stack & double-back exit controller
│   │   ├── pty/            # SessionExecutionManager, StdioAgentBridge, workspace service
│   │   ├── runtime/        # PRoot launcher, Vosk STT, PDF converter, auth vault
│   │   ├── security/       # BiometricGuardController
│   │   ├── ui/             # Chat, Task, Canvas, Terminal, Settings, Workspace, Theme
│   │   ├── update/         # In-app APK & agy CLI update managers
│   │   └── workspace/      # File, Git, and contextual workspace coordinators
│   └── res/drawable/       # Android Vector Drawables only (zero raster UI icons)
├── docs/assets/            # Custom SVG hero banner
├── scripts/                # check_zero_emoji.py, fetch_termux_proot.sh
└── .github/workflows/      # android-debug.yml, release.yml
```

---

## Quick Start

1. **Install the APK** — Download [`CodeGram-v2.0.0.apk`](https://github.com/firstcompile-ai/CodeGram/releases/latest) (`arm64-v8a`, Android 8.0 / API 26+) and install it. Releases are permanently signed so future updates install cleanly in place.
2. **Complete Linux &amp; `agy` Setup** — On first launch, CodeGram bootstraps the Ubuntu 24.04 ARM64 PRoot base environment and helps you install and authenticate **Antigravity CLI (`agy`)** via Settings &rarr; Agents Manager.
3. **Optional: Connect GitHub** — Authorize via GitHub Device Flow (`github.com/login/device`) directly in Settings to enable private/public repo creation, Actions CI monitoring, `Re-run All`, job logs, and APK artifact cards.
4. **Build in `Chat` or `Task`** —
   - Use **`Chat`** for instant Q&amp;A, Markdown/HTML/PDF Canvas deliverables, and quick experiments.
   - Switch to **`Task`** to attach or create a repo, run adaptive spec interviews, watch live `X/Y steps` execution, monitor GitHub Actions builds, and install produced APKs.
5. **Optional: Local ARM64 Gradle Builds** — Inside the in-app Terminal, run:
   ```bash
   codegram-install-android-sdk
   ```
   This installs JDK 17, ARM64 `aapt2`, `android-34`, and build-tools `34.0.0` on demand (never forced during onboarding).

---

## Build from Source

Requires JDK 17, Android SDK (`compileSdk = 35`), and Gradle 8.9.

```bash
bash scripts/fetch_termux_proot.sh
python3 scripts/check_zero_emoji.py
python3 -m py_compile app/src/main/assets/runtime/*.py
./gradlew testDebugUnitTest assembleDebug --build-cache --parallel -x lintDebug
```

### Continuous Integration &amp; Signed Releases

- **Debug CI** (`.github/workflows/android-debug.yml`): runs on pushes to `main` with zero-emoji, Python syntax, raster-icon, and zero-backend checks plus unit tests and signed debug APK assembly.
- **Signed Release** (`.github/workflows/release.yml`): runs on `v*` tags (and `workflow_dispatch`), verifies certificate SHA-256 and ARM64 PRoot libraries (`libproot.so`, `libproot_loader.so`, `libtalloc.so`, `libandroid-shmem.so`), and publishes `CodeGram-<tag>.apk` plus its `.sha256` file to GitHub Releases.

| `v2.0.0` Release Asset | Size | SHA-256 |
| --- | --- | --- |
| `CodeGram-v2.0.0.apk` | `14.06 MiB` | `6f7cc6ca6a008000289c1efb5f80ebc334572aa15c00796c51bf69e4fd444ee0` |

See [AGENTS.md](AGENTS.md) for engineering standards and [LOCKED_WORKING_FEATURES.md](LOCKED_WORKING_FEATURES.md) for protected behaviors.

---

## Security &amp; Privacy

- **`$0/month`, Zero Backend Server:** CodeGram runs entirely on-device inside Android + PRoot Linux. No custom relay servers, no telemetry backend, and no localhost HTTP ports (`8787`/`8797` and `ServerSocket` patterns are blocked by CI).
- **Zero Hardcoded Secrets:** GitHub authentication uses the public OAuth App Device Flow Client ID only (zero client secret). Release signing keystores are decoded strictly inside ephemeral CI runner temp storage and removed immediately after signing.
- **Android Keystore Encryption:** Saved tokens and sensitive credentials are encrypted at rest with AES-256-GCM via `TokenCipher`.
- **Biometric Guard:** When enabled, `BiometricGuardController` hard-gates the entire Compose root behind a dedicated Lock Screen and re-locks whenever the app returns from background.
- **Scoped Auth Vault:** Only CLI auth directories (`/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, `/root/.gemini`) are bind-mounted into the persistent vault.
- **Local Voice &amp; Memory:** Vosk STT runs 100% offline on-device after one-time model download, and the SQLite Brain stays strictly inside app-private storage.
- **Automated Hygiene Gates:** CI fails on Unicode emojis (`scripts/check_zero_emoji.py`), raster UI drawables, Python syntax errors, or forbidden backend/port patterns.

---

## Credits &amp; License

Built with open-source tooling including:

- [Termux](https://github.com/termux) — ARM64 PRoot binaries, `libtalloc`, `libandroid-shmem`, and `terminal-emulator` (`v0.118.3`)
- [Ubuntu](https://ubuntu.com/) — ARM64 base userland (`24.04`)
- [Vosk](https://alphacephei.com/vosk/) — offline on-device speech recognition (`vosk-android:0.3.75`)
- [Jetpack Compose &amp; Material 3](https://developer.android.com/compose), [OkHttp](https://square.github.io/okhttp/), [Coil](https://coil-kt.github.io/coil/), [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/), and [XZ for Java](https://tukaani.org/xz/java.html)
- **Antigravity CLI (`agy`)** — exclusive coding agent engine

Released under the **MIT License** — Copyright (c) 2026 `firstcompile-ai / CodeGram Contributors`. See [LICENSE](LICENSE) for full terms.
