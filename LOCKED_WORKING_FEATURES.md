# CodeGram — Locked Working Features

> **CRITICAL RULE:** Every contract listed below has been verified on real Android devices and GitHub Actions CI. **NEVER modify, weaken, or remove any of these locked contracts without explicit user approval.**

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

## 2. Unified Permanent Release Keystore Signing
- **Files:** `app/build.gradle.kts`, `.github/workflows/android-debug.yml`, `.github/workflows/release.yml`, `.gitignore`
- **Locked Invariants:**
  - BOTH `buildTypes.debug` and `buildTypes.release` sign with the exact same permanent `codegram-release.jks` keystore (`37:23:00:84:CA:3B:82:9D:9C:68:1B:0C:E6:89:BE:A6:2A:2F:19:E7:B7:D0:33:ED:43:10:DE:77:9E:F4:38:8C`).
  - Both CI workflows verify the exact SHA-256 fingerprint via `apksigner verify --print-certs` and remove the temp keystore with `if: always()`.
  - `.gitignore` blocks `*.jks`, `*.keystore`, and `keystore.properties` — NEVER commit keystores or passwords.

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

## 4. Zero-Backend, Zero-Firebase, Zero-Port Direct PTY / Stdio Architecture
- **Locked Invariants:**
  - ZERO Firebase, ZERO cloud backend, ZERO MongoDB/Supabase/Render, ZERO GitHub MCP, ZERO localhost HTTP ports (`8787`/`8797`), ZERO emojis (`check_zero_emoji.py = 0`), SVG Vector Drawables ONLY, ZERO `moveTaskToBack(`.
  - Notifications remain strictly `IMPORTANCE_LOW`, `setSilent(true)`, `setOnlyAlertOnce(true)`, ZERO `fullScreenIntent`, ZERO `startActivity` from service.
