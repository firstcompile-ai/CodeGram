# CodeGram

100% on-device Android Linux coding workspace powered by official Termux ARM64 PRoot, direct PTY / NDJSON stdio pipes, and **Antigravity CLI (`agy`)** (no backend servers, no localhost ports).

## Tech Stack

- **Language & UI:** 100% Kotlin, Jetpack Compose, Material 3 (OLED-Black / Midnight Sapphire Dark Mode + crisp Light Mode, edge-to-edge insets)
- **Runtime:** Ubuntu 24.04 ARM64 PRoot with official Termux `proot`, `libtalloc`, and `libandroid-shmem`
- **Agent:** Antigravity CLI (`agy`) over native OS `stdin`/`stdout`/`stderr` pipes (`agy acp --stdio`)
- **Storage & Security:** SQLite WAL database, Android Keystore AES-256-GCM encryption (`TokenCipher`), scoped persistent auth vault bind-mounting only `/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, and `/root/.gemini`
- **Icons:** Android Vector Drawables (`res/drawable/ic_*.xml`) only — zero Unicode emojis in UI

## Real Features

- **Parallel Background Execution:** Application-scoped `SessionExecutionManager` with unlimited concurrent `chatId` runs, incremental SQLite persistence, targeted Stop, and silent `IMPORTANCE_MIN` `START_STICKY` keep-alive service (`CodeGramWorkspaceService`)
- **Zero-Backend GitHub OAuth Device Flow:** Public OAuth App Device Flow (`github.com/login/device`), encrypted token/profile storage, automatic PRoot `.git-credentials` sync, and Actions CI monitoring
- **Continuous CI Auto-Fix Loop & In-Chat APK Artifact Card:** Isolated per-chat GitHub repo workspaces (`$HOME/workspaces/<chatId>/<repoName>`), cloud GitHub Actions Debug/Release builds, and user-initiated APK Card (`Download` -> live `%` -> `Install` -> `Open App` / `Update`) saving to `Downloads/CodeGram/apks/`
- **Real-Time Thoughts & Turn Activity:** Streaming `agy` 2-line live thought preview card with auto-collapse (`Thought for Xs`) and live rotating-ring / elapsed-timer `Turn activity` sheet
- **Adaptive Interview Engine & Multi-Format Deliverables:** 1-question-at-a-time bottom-sheet interview wizard, Locked Requirements Summary Card, and deduplicated deliverable CardViews routed to `Downloads/CodeGram/{apks,prompts,docs}/`
- **Editorial Rich Markdown:** Regular-weight typography, clickable Sapphire filename links (zero raw `file:///` leaks), syntax-highlighted code blocks with 1-tap Copy, tables, and blockquotes
- **Built-In Workspace Suite:** Full Files/Code Editor, Git Control, zero-port Web Preview, multi-tab PTY Terminal, real `agy usage --json` Quota screen, and predictive-back navigation with 2s Double-Back-to-Exit

## Build, Test & CI

```bash
bash scripts/fetch_termux_proot.sh
python3 scripts/check_zero_emoji.py
python3 -m py_compile app/src/main/assets/runtime/*.py
./gradlew testDebugUnitTest assembleDebug --build-cache --parallel -x lintDebug
```

Debug builds run automatically on `main` pushes via `.github/workflows/android-debug.yml` (permanently signed for seamless in-place upgrades). See [AGENTS.md](AGENTS.md) for engineering standards and [LOCKED_WORKING_FEATURES.md](LOCKED_WORKING_FEATURES.md) for protected behaviors.

## License

MIT — see [LICENSE](LICENSE).
