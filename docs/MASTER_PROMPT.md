# CODEGRAM — MASTER BUILD PROMPT (FOR ANTIGRAVITY CLI)

> **Save location on device:** `/storage/emulated/0/CodeGram/MASTER_PROMPT.md`
> **Companion docs in same folder:**
> - `/storage/emulated/0/CodeGram/ARCHITECTURE_AND_SPECS.md`
> - `/storage/emulated/0/CodeGram/UI_REFERENCE_MAP_AND_CHECKLIST.md`
> - `/storage/emulated/0/CodeGram/ui-references/screen-01.png` through `screen-10.png`

---

## 0. PROJECT IDENTITY (LOCKED)
- **App Name:** `CodeGram`
- **Public GitHub Repository:** `firstcompile-ai/CodeGram`
- **Application ID / Package Name:** `com.codegram.android`
- **License:** MIT
- **Reference Docs Directory:** `/storage/emulated/0/CodeGram/`
- **Reference Images Directory:** `/storage/emulated/0/CodeGram/ui-references/` (also copy into repo `docs/ui-references/` when initializing)

---

## 1. MANDATORY PRE-CODING GATE (DO NOT SKIP)
Before writing ANY Kotlin, Compose, Python, XML, or Gradle file, you MUST:
1. Read `/storage/emulated/0/CodeGram/ARCHITECTURE_AND_SPECS.md` and `/storage/emulated/0/CodeGram/UI_REFERENCE_MAP_AND_CHECKLIST.md` in full.
2. **Visually open and inspect EVERY SINGLE ONE of the 10 UI reference screenshots** inside `/storage/emulated/0/CodeGram/ui-references/` (or `docs/ui-references/`):
   - `screen-01.png` — Onboarding Step 1/4: Welcome
   - `screen-02.png` — Onboarding Step 2/4: Base Linux Runtime Setup
   - `screen-03.png` — Onboarding Step 3/4: Choose & Download Coding Agent
   - `screen-04.png` — Onboarding Step 4/4: Agent Sign-In (`Authorization code` input + matching sapphire-blue `Continue with Google` & `Verify` pills)
   - `screen-05.png` — Main Chat Home (`CodeGram Antigravity v`, `Chat | Terminal` pill, `Ask CodeGram`)
   - `screen-06.png` — Active Coding Chat (Live Tool Steps, Inline Diff, `Undo` + Copy)
   - `screen-07.png` — `PreToolUse` Command Approval Dialog (`Allow Once` / `Allow Session` / `Deny`)
   - `screen-08.png` — Navigation Drawer (`Search chats...`, `+ New Chat`, `RECENT`, `WORKSPACE`)
   - `screen-09.png` — Full Interactive Linux PTY Terminal (`bash · arm64`, `Chat | Terminal`, Extra-Keys bar)
   - `screen-10.png` — Settings & Agents Manager
3. Match the **exact visual design, OLED black (`#000000`) to deep midnight sapphire-blue bottom radial glow (`#0A163D` -> `#0D1D52`), spacing, card radii, typography, and minimal layout** of all 10 reference images 1:1. Do NOT invent unrequested buttons, banners, bottom nav bars, or cluttered widgets.

---

## 2. NON-NEGOTIABLE PRODUCTION RULES (ZERO VIOLATIONS ALLOWED)

### Rule 1 — 100% REAL & WORKING (NO FAKE, NO DEMO, NO DUMMY DATA, NO STUBS)
- **ZERO dummy/hardcoded data:** Do NOT pre-populate fake chat history (`Dark mode toggle fix`, `Python FastAPI auth`, etc. in the reference images are visual layout examples ONLY — the live app MUST start with real empty SQLite WAL history and real live data!).
- **ZERO fake progress bars:** Base Linux (~350 MB) and Agent downloads MUST stream real byte counts, real MB/s speed, real `%`, real SHA-256 checks, and real `--version` checks.
- **ZERO stubbed buttons:** Every single button, chip, drawer item, agent card, approval dialog action, `Undo`, `Stop`, `Soft-Repair`, `Switch agent`, `Chat | Terminal` toggle, and terminal extra-key MUST be wired to real working logic.

### Rule 2 — STRICT SVG / VECTOR DRAWABLE ICONS ONLY (`Use only SVG ICONS`)
- Every single icon in the entire app MUST be a crisp **SVG-sourced Android Vector Drawable** (`app/src/main/res/drawable/ic_*.xml`, `1.75dp` clean monochrome vector paths or brand SVG mark `ic_codegram_mark.xml` + `ic_google_g.xml`).
- **ZERO emojis** anywhere in Kotlin, XML, Python, Shell, JSON, or strings (enforced by CI script `scripts/check_zero_emoji.py`).
- **ZERO raster PNG/JPG UI icons** anywhere in `res/drawable*` (except launcher adaptive icon fallback if required by Android build tools, using vector foreground/background).

### Rule 3 — STRICT ZERO-BACKEND & ZERO-FIREBASE
- Do **NOT** add Firebase (`google-services.json`, `com.google.firebase:*`, Auth, Firestore, RTDB, Crashlytics, Analytics), Render, MongoDB, Supabase, or any cloud backend server/URL.
- Everything runs **100% locally on the user's Android device** (`$0/month` forever, unlimited public users).

### Rule 4 — DIRECT TERMUX-STYLE PTY / STDIO PIPE (ZERO LOCALHOST SERVER, ZERO PORTS, ZERO HTTP 401)
- Do **NOT** create any localhost HTTP server, `http.createServer`, `ServerSocket`, TCP port (`8787`, `8797`, or any port), or HTTP Bearer token auth.
- Spawn official ARM64 `libproot.so` directly from Kotlin (`ProcessBuilder` inside an Android 14+ `FOREGROUND_SERVICE_TYPE_DATA_SYNC` ForegroundService) over native OS `stdin`/`stdout`/`stderr` pipes:
  - **Interactive PTY Pipe (`pty.openpty()` via RootFS `python3`):** Used for agent OAuth logins (`agy login`, `claude`, `opencode auth`) and the Full Interactive Linux PTY Terminal screen (real ANSI parser + `TIOCSWINSZ` resize + working extra-keys `ESC`, `TAB`, `CTRL`, `ALT`, arrows, `|`, `/`).
  - **Zero-Network NDJSON Stdio Runner (`agent_stdio_runner.py`):** Line-delimited JSON over `stdin`/`stdout` with real pluggable adapters (`AgyAdapter`, `ClaudeCodeAdapter`, `OpenCodeAdapter`) for live token streaming, live tool steps, inline diffs, `PreToolUse` approval requests/decisions, `ShadowGit` 1-tap Undo, and detached process-group (`-pgid`) Stop.

### Rule 5 — OFFICIAL TERMUX NATIVE ARM64 PROOT (ZERO THIRD-PARTY APK EXTRACTION)
- Fetch official `proot` `aarch64` `.deb` directly from `https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages` via `scripts/fetch_termux_proot.sh`.
- Extract `proot` -> `app/src/main/jniLibs/arm64-v8a/libproot.so` and `loader` -> `app/src/main/jniLibs/arm64-v8a/libproot_loader.so` (`chmod 755`).
- Set `packaging.jniLibs.useLegacyPackaging = true` in `app/build.gradle.kts` and `android:extractNativeLibs="true"` in `AndroidManifest.xml`.
- Keep `.so` binaries in `.gitignore`; CI fetches and bundles them automatically on every build.

### Rule 6 — COMPLETE 4-STEP ONBOARDING SETUP + CHOOSE & DOWNLOAD MULTI-AGENT
- **Step 1 (Welcome):** CodeGram SVG mark, 3 feature rows, `Get Started`.
- **Step 2 (Base Linux Runtime, ~350 MB one-time):** Verify `libproot.so` + `libproot_loader.so` -> Download & SHA-256 verify ARM64 Linux RootFS (with mirror fallback) -> Install shared Node.js, npm, Python 3, Git -> Verify `node -v`, `python3 --version`, `git --version`.
- **Step 3 (Choose & Download Coding Agent):** User downloads 1, 2, or all 3 agents on demand (never force-installs unselected agents):
  1. **Antigravity CLI (`agy`)** — Free Google OAuth
  2. **Claude Code (`claude`)** — `npm install -g @anthropic-ai/claude-code` (Claude OAuth or Anthropic API key)
  3. **OpenCode (`opencode`)** — Official ARM64 binary / npm (multi-provider API key or OAuth)
- **Step 4 (Agent Sign-In):** Per-agent real auth (Direct PTY `agy login` -> Chrome Custom Tabs -> auto-extract `?code=...` from pasted `Authorization code` or callback URL -> write `code + "\r"` to live PTY; Claude OAuth / masked API key; OpenCode provider key / OAuth).
- **Persistent Multi-Agent Auth Vault (`filesDir/agent_auth_vault`):** Bind-mount ONLY `/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, `/root/.claude`. **NEVER bind-mount `/root/.local/share` wholesale.**

### Rule 7 — CONTRAST, SIDE-BY-SIDE SAFETY & PERSISTENCE
- Explicitly wrap `CodeGramTheme` AND every custom container/card in `CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground)` — ZERO black-on-dark invisible text.
- Side-by-side safe `FileProvider`: `android:authorities="${applicationId}.fileprovider"` (`com.codegram.android.fileprovider`).
- Local SQLite WAL persistence: Force-closing and reopening CodeGram restores installed agents, auth vault state, active agent, all conversations, and live activity timelines cleanly.
- Zero-redownload **Soft-Repair Environment**: Repairs missing binaries/symlinks without wiping a valid Base RootFS.

---

## 3. MANDATORY CI & VERIFICATION GATES (MUST ALL PASS BEFORE FINISHING)
Configure `.github/workflows/android-debug.yml` (16 GB RAM Ubuntu runner) and verify locally + on GitHub Actions:
1. `python3 scripts/check_zero_emoji.py` -> **0 emojis**.
2. `python3 -m py_compile` on all Python PTY/stdio runner scripts -> **0 syntax errors**.
3. `find app/src/main/res/drawable* -type f \( -name "*.png" -o -name "*.jpg" -o -name "*.webp" \)` -> **0 raster UI icons (SVG Vector Drawables only)**.
4. `grep -rn "8787\|8797\|http\.createServer\|ServerSocket\|firebase\|google-services\|mongodb\|supabase\|venom" app/` -> **0 matches**.
5. `scripts/fetch_termux_proot.sh` bundles `lib/arm64-v8a/libproot.so` + `lib/arm64-v8a/libproot_loader.so` inside `app-debug.apk`.
6. `./gradlew testDebugUnitTest assembleDebug --build-cache --parallel -x lintDebug` -> **100% PASS & GitHub Actions GREEN**.
7. Report exact commit SHA, GitHub Actions Run ID, verified APK binary entries, and confirmation that all 10 UI reference screens were inspected and matched 1:1.
