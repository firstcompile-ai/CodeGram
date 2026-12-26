# CodeGram — Locked Working Features

> **CRITICAL RULE:** Every contract listed below has been verified on real Android devices and GitHub Actions CI. **NEVER modify, weaken, or remove any of these locked contracts without explicit user approval.**

## Verified & Locked Features Checklist (Updated: 2026-12-26)

- [x] **Stage 3 PRoot `apt-get` pipeline** — zero `stdbuf`, `Acquire::ForceIPv4=true`, `resolv.conf` (`1.1.1.1` / `8.8.8.8`), 2-batch install (no `python3-pip`), `300_000L` activity-aware watchdog, 8-binary Stage 4 verify.
- [x] **Unified permanent release keystore signing & Forced Update** — Debug & Release both signed with permanent certificate (`37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`), zero-backend GitHub Releases forced updater via `DownloadManager` + `FileProvider`.
- [x] **Live Application-scoped PTY OAuth & API-key auth** — `Antigravity CLI` (`agy`), `Claude Code` (`claude`), and `OpenCode` (`opencode`) using persistent `CodeGramApp.ptyAuthManager`, synchronous CRLF flush, 45s verify poll, `TokenCipher` AES-256-GCM encryption, and collapsible auth log.
- [x] **Real dynamic CLI model discovery & per-provider real usage** — `discover_models` in `agent_stdio_runner.py`, `--model` forwarding, circular Refresh button, short model label in composer pill, and `DB_VERSION = 2` SQLite `agent_usage` table backing dedicated `Antigravity` / `Claude` / `OpenCode` Usage tabs.
- [x] **Clean flagship Chat Shell & Drawer** — 2-row composer (zero permission/shield icon), flush full-width `+` `ModalBottomSheet`, zero fake `CG` badge, zero dummy suggestion chips, and clean Navigation Drawer without the inline `AGENTS` block (featuring polished `PINNED` & `RECENT` OLED conversation cards).
- [x] **Multi-Turn Chat History Persistence (Turn 1..N never wiped on follow-up)** — `upsertConversation` & `upsertMessage` perform non-destructive `UPDATE`-then-`INSERT` (NEVER `CONFLICT_REPLACE`, preventing SQLite `FOREIGN KEY ON DELETE CASCADE` from deleting Turn 1 messages), `touchConversation` preserves original title/`created_at`, `listMessages` orders by `created_at ASC, rowid ASC`, and `sendCodingPrompt` uses append-only UUID state updates sharing one persistent `activeConversationId`.
- [x] **17-Item Master Upgrade (Provider Switcher, Back Arrow, Muted Send, Real Attachments, System Engine Prompt, Auth Sync, GitHub Repo Creation, Real MCP Servers)** — Interactive header provider switcher, active chat Back arrow -> Home/New Chat, muted empty Send button, real `ImageBitmap` attachment thumbnails & zoom preview, hardcoded `CodingAgentSystemPromptEngine`, unbuffered `PYTHONUNBUFFERED=1` + safe ANSI stripping, Auth Vault-synced green `Signed in` on Usage, honest `"Not reported by CLI"` quota state, auth-gated `POST /user/repos` GitHub project creation, real `stdio`/`http`/`sse` MCP Servers sheet with `probe_mcp` tool test, and clean Settings without Account/Backup/Crash Log clutter.
- [x] **Midnight Sapphire Glass Shimmer & Bouncy Spring Motion System** — Single shared root shimmer clock (`LocalCodeGramShimmerProgress`, `1250ms` `LinearEasing` `-0.5f..1.5f`) inside `CodeGramTheme` with OS Reduce Motion fallback (`ANIMATOR_DURATION_SCALE == 0f` freezes at `0.42f`), GPU draw-phase modifiers (`sapphireCardShimmer`, `sapphireSkeletonShimmer`, `sapphireTextShimmer`, `sapphireComposerPulseBorder`, `bouncyPressScale`), real loading skeletons in Model/Repo/Branch/Usage sheets, bouncy entrance on newly appended chat bubbles, and ZERO extra Settings toggle.
- [x] **Real Multimodal Image & File Upload + Full-Screen Zoom Preview** — Persistent `<rootfs>/root/.codegram_uploads/<id>_<name>` staging with EXIF rotation & >2048px downscaling, `DB_VERSION = 3` non-destructive `attachments_json` column on `messages`, `72dp × 72dp` `Dispatchers.IO` composer thumbnails, sent image card / 2-column grid with empty UI caption (never leaks `"Inspect the attached image(s)."`), pinch/double-tap/pan/share full-screen zoom viewer, verified PRoot paths passed to CLI (never `content://`), and Light Mode dark status/navigation bar icon sync.
- [x] **Real Multimodal Image Vision & Full Coding-IDE Tool Execution Engine** — Verified `agy 1.6.4` `stream-json` schema (`init`, `step_update`, `text_delta`, `thinking_delta`, `tool_name`/`tool_info`, `result`), `--no-server`, `--dangerously-skip-permissions` (Turbo) / `--mode accept-edits` (Request review), `--add-dir` + workspace `.codegram_uploads/` mirror (`chmod 644`, excluded from `ShadowGit` diffs), guarded `claude` (`--permission-mode`, `--add-dir`, `--resume`) & `opencode` (`-f`/`--file`, `--session`) flags, `DB_VERSION = 4` `cli_session_id` multi-turn session persistence, automatic single retry on unsupported flags/stale sessions, and ZERO silent empty replies (emits honest `AgentEvent.Error` with exit code, stderr, and sanitized command preview).
- [ ] **Phase 1: Workspace Switcher + Multi-Tab Termux VT100/xterm-256color Terminal (pending real-device verification)** — Compact `WorkspaceTabBar` showing only implemented tabs (`Chat` & `Terminal`), Apache-2.0 `com.github.termux.termux-app:terminal-emulator:v0.118.3` wrapped by `PtyTerminalEmulatorController` (256-color, truecolor, alt-screen `vim`/`top`, cursor movement, clear, resize, 2000-row capped scrollback, bracketed paste), 60fps `Canvas` renderer, `pty_shell.py` `JAVA_HOME`/`ANDROID_HOME` detection & `SIGTERM`->`SIGKILL` process-group cleanup, SVG arrow keys, and `DECCKM` app-cursor handling.
- [ ] **Agent Engine Step 1: Real `agy acp --stdio` + Real Permissions + `/root/.gemini` Vault Migration (pending real-device verification)** — `AuthVaultManager` bind-mounts `/root/.gemini` with verified non-destructive migration (`migrateLegacyGeminiDir`); `agy_acp_client.py` runs long-lived `agy acp --stdio` (`initialize`, `session/new`, `session/load`, `session/set_config_option`, `session/prompt` with native base64 image blocks & zero `[Internal System Engine]` wrapper, `session/update`, `session/cancel`, real `usage_update` with no `128000` guess); inline `InlinePermissionCard` renders server-sent options (`ASK` auto-allows only realpath-verified reads/edits inside workspace and asks for commands/deletes/outside paths; `AUTO` answers allow without `--dangerously-skip-permissions`); redacted `"Copy agent diagnostics"` in Settings; `500ms` debounced SQLite token saves.
- [ ] **Part 1: Strict ASK Mode, Diagnostics Permission Log, Live Thinking & Rich Tool Steps (pending real-device verification)** — Explicitly enforces `mode = "default"` on ACP session, logs `active_policy`/`active_acp_mode`/redacted `agy` `settings.json` permissions/last 40 `permission_events` in diagnostics, visible `Ask`/`Turbo` chip outside composer, real `agent_thought_chunk` collapsible `"Thinking..."`/`"Thought for Xs"` block, live `plan` event parsing, non-destructive `ToolStep` merge by `toolCallId` capturing `command`/`cwd`/`output`/`exit_code`/`diff_text` persisted in SQLite `tool_steps_json`.
- [ ] **Termux-Grade Workspace + On-Device ARM64 Android App Builder (pending real-device verification)** — Unified 5-tab `WorkspaceTabBar` (`Chat | Files | Terminal | Git | Preview`) wired via `AppScreen` & Drawer without losing state; multi-tab Termux VT100/xterm-256color PTY terminal with live agent shell activity strip; `WorkspaceFileManager` + `FilesEditorScreen` (real CRUD, `rg` search jumping to file+line, editable syntax-highlighted code editor covering Kotlin/Java/XML/Python/JS/TS/HTML/CSS/JSON/Markdown/Bash/Gradle, line numbers, Undo/Redo, dirty dot, disk Save, Ask Agent); `GitWorkspaceManager` + `GitControlScreen` (real `git status --porcelain`, unified diff, stage/unstage, commit, push, pull, branch switch/create, init); zero-port `WebPreviewScreen` (`WebView` direct file loading, JS console bar, Mobile/Desktop viewport, Reload); on-demand idempotent `/usr/local/bin/codegram-install-android-sdk` + `AndroidBuildHelper` (`aapt2FromMavenOverride`, `daemon=false`, `-Xmx1536m`, `detectBuiltApks`, `FileProvider` 1-Tap `Install APK` card); `CodingAgentSystemPromptEngine` v2.0 with Auto Error-Fix Loop (up to 4 attempts); and `CodeGramWorkspaceService` (`foregroundServiceType="dataSync"`, `IMPORTANCE_LOW`, silent, Stop action, auto-stop when idle).

## 1. Stage 3 PRoot `apt-get` Pipeline (Zero `stdbuf`, ForceIPv4, 2-Batch Install)
- **Files:** `BaseLinuxInstaller.kt`, `SoftRepairManager.kt`, `PRootLauncher.kt`
- **Locked Invariants:**
  - `ZERO` occurrences of `stdbuf` anywhere under `app/src/main/` (`stdbuf -oL -eL DEBIAN_FRONTEND=...` breaks execution and `LD_PRELOAD=libstdbuf.so` is unsafe in PRoot).
  - Clean `export DEBIAN_FRONTEND=noninteractive APT_LISTCHANGES_FRONTEND=none NEEDRESTART_MODE=a LANG=C.UTF-8;` at start of shell commands.
  - `PROOT_NO_SECCOMP=1`, writable `PROOT_TMP_DIR`, and `--link2symlink` always set.
  - `ensureResolvConf(forceWrite = true)` writes `nameserver 1.1.1.1` / `nameserver 8.8.8.8` before every `apt-get` run.
  - `Acquire::ForceIPv4=true`, `Acquire::http::Timeout=20`, `Acquire::https::Timeout=20`, `Acquire::Retries=3`, `Acquire::Languages=none`, `Dpkg::Use-Pty=0`, `Dpkg::Progress-Fancy=0`, `APT::Status-Fd=1`, `--force-unsafe-io`, and `/etc/dpkg/dpkg.cfg.d/01_nodoc`.
  - `python3-pip` excluded; packages split into 2 lean idempotent batches (`BATCH_1_PACKAGES` and `BATCH_2_PACKAGES`).
  - `300_000L` (5-minute) activity-aware watchdog checking `/var/lib/dpkg/status` mtime/size and apt directories every 15s.
  - Stage 4 verifies all 8 binaries: `node`, `npm`, `git`, `python3`, `rg`, `jq`, `curl`, `ssh`.

## 2. Unified Permanent Release Keystore Signing & Forced Self-Update
- **Files:** `app/build.gradle.kts`, `.github/workflows/android-debug.yml`, `.github/workflows/release.yml`, `.gitignore`, `UpdateManager.kt`, `ForcedUpdateScreen.kt`
- **Locked Invariants:**
  - BOTH `buildTypes.debug` and `buildTypes.release` sign with the exact same permanent `codegram-release.jks` keystore (`37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`).
  - Both CI workflows verify the exact SHA-256 fingerprint via `apksigner verify --print-certs` and remove the temp keystore with `if: always()`.
  - `.gitignore` blocks `*.jks`, `*.keystore`, and `keystore.properties` — NEVER commit keystores or passwords.
  - Forced update checks GitHub Releases API, downloads via Android `DownloadManager`, and installs via `FileProvider` (`${applicationId}.fileprovider`).

## 3. Application-Scoped Live PTY OAuth & API-Key Auth (`agy`, `claude`, `opencode`)
- **Files:** `PtyAuthManager.kt`, `DirectPtySession.kt`, `StdioAgentBridge.kt`, `CodeGramApp.kt`, `CodeGramViewModel.kt`, `AgentSignInScreen.kt`, `SettingsStore.kt`
- **Locked Invariants:**
  - The live OAuth PTY process is owned by `CodeGramApp.ptyAuthManager` (NEVER tied to a Composable or `ViewModel.onCleared()`), surviving browser switches cleanly.
  - `DirectPtySession.isRunning` checks live `process?.isAlive == true`, and `sendInputAndFlush` flushes `<cleaned_code>\r\n` synchronously under lock (returning `false` immediately on broken pipe).
  - `StdioAgentBridge.restart(extraEnv)` uses atomic generation guards and auto-restarts whenever `extraEnv` changes so fresh API keys reach `agent_stdio_runner.py` immediately.
  - Authorization codes extract `?code=...` from redirect URLs, trim whitespace/newlines, and flush `<cleaned_code>\r\n` directly into live PTY stdin.
  - `Verify` checks whether the live PTY is still running first (honest `"Auth session closed..."` message if exited) and polls up to `45_000L` for real completion output or real Auth Vault credential changes.
  - API keys (`sk-ant-...`, `AIza...`, `sk-or-...`, `sk-...`, `gsk_...`) are encrypted with Android Keystore AES-256-GCM (`TokenCipher`) and mapped to their real provider env var (`ANTHROPIC_API_KEY`, `GEMINI_API_KEY`, `OPENROUTER_API_KEY`, `OPENAI_API_KEY`, `GROQ_API_KEY`).
  - Real sanitized CLI errors and a collapsible `"Show auth log"` toggle are always exposed.

## 4. Real Dynamic CLI Model Discovery & Per-Provider Real Usage
- **Files:** `agent_stdio_runner.py`, `Models.kt`, `CodeGramDatabase.kt`, `ComposerSheets.kt`, `Phase4SettingsScreens.kt`
- **Locked Invariants:**
  - `discover_models` probes the real installed `agy`, `claude`, and `opencode` CLIs + local config dirs; `--model` (and `--effort` when supported) are forwarded via `cli_supports_flag`.
  - `SelectModelBottomSheet` exposes a circular Refresh button and displays real short model labels in the composer pill.
  - `CodeGramDatabase` (`DB_VERSION = 2`) persists per-agent usage rows in `agent_usage` powering isolated `Antigravity` / `Claude` / `OpenCode` tabs on `UsageScreen` (ZERO fake `60%` quotas).

## 5. Clean Chat Shell, Navigation Drawer & Multi-Turn Persistence
- **Files:** `ChatScreen.kt`, `ComposerSheets.kt`, `NavigationDrawerContent.kt`, `CodeGramDatabase.kt`, `CodeGramApp.kt`
- **Locked Invariants:**
  - 2-row composer with ZERO permission/shield icon and flush full-width `+` `ModalBottomSheet`.
  - ZERO fake `CG` monogram badge and ZERO dummy suggestion chips anywhere.
  - Clean Navigation Drawer without the inline `AGENTS` block; features `PINNED` & `RECENT` tactile OLED cards (`#141B2D`/`#263B6B` selected, `#101218`/`#1A1E2A` inactive) with agent badge, repo folder metadata, pin SVG, timestamp, and long-press actions.
  - `CodeGramDatabase.upsertConversation` and `upsertMessage` MUST use `UPDATE`-first non-destructive writes (NEVER `CONFLICT_REPLACE` on `conversations` — SQLite `REPLACE` triggers `ON DELETE CASCADE` and wipes all messages!).
  - `listMessages` and `listMessagesPage` MUST order by `ORDER BY created_at ASC, rowid ASC`.
  - `CodeGramApp.sendCodingPrompt` reuses `activeConversationId`, assigns unique UUIDs to every user & assistant message, uses `getConversation(convId)` + `touchConversation(...)` (preserving original title), and appends new turns without overwriting prior messages.

## 6. Zero-Backend, Zero-Firebase, Zero-Port Direct PTY / Stdio Architecture
- **Locked Invariants:**
  - ZERO Firebase, ZERO cloud backend, ZERO MongoDB/Supabase/Render, ZERO GitHub MCP, ZERO localhost HTTP ports (`8787`/`8797`), ZERO emojis (`check_zero_emoji.py = 0`), SVG Vector Drawables ONLY, ZERO `moveTaskToBack(`.
  - Notifications remain strictly `IMPORTANCE_LOW`, `setSilent(true)`, `setOnlyAlertOnce(true)`, ZERO `fullScreenIntent`, ZERO `startActivity` from service.
