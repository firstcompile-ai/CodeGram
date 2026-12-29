# CodeGram — Technical Architecture & Full Production Specifications

- **App Name:** `CodeGram`
- **Repository:** `firstcompile-ai/CodeGram`
- **Package ID:** `com.codegram.android`
- **Zero-Backend / Zero-Port Policy:** Direct PTY / stdio pipes only, zero localhost HTTP servers, zero Firebase SDKs, zero cloud backends. See `scripts/check_forbidden_patterns.py`.

---

## Plugins Manager V2 Architecture & Security Model

- **Trust Boundary Notice:** Arbitrary third-party GitHub MCP repositories run inside PRoot, which is NOT a complete security sandbox. Shallow clone (`--depth 1`, no hooks/submodules/LFS), static zero-port scanning, review dialogs, and runtime `/proc` listener checks reduce risk but do not replace user trust decisions. Plugins always install **OFF**.
- **Modules:**
  - `PluginsSecurityDetector.kt`: `GitHubRepoUrlValidator` (`java.net.URI`), `CommandSafetyValidator` (direct executable allowlist + shell/eval/port flag rejection), `ZeroPortSecurityScanner`, `TomlMiniParser`, and `GitHubPluginAutoDetector` (`manifest.json -> mcp.json -> package.json -> pyproject.toml`).
  - `PluginsPresets.kt`: Verified pinned presets (`firebase-tools@16.0.1` using `--only auth,firestore,database,crashlytics`, `mcp-server-fetch==2026.12.25`, `@modelcontextprotocol/server-memory@2.2.4`) and `RuntimeCompatibilityChecker`.
  - `PluginSecretStore.kt`: Dedicated per-plugin Android Keystore AES-256-GCM aliases, private encrypted storage (`filesDir/plugin_secrets/`), masked UI, `FLAG_SECURE`, and full key/record removal on uninstall.
  - `McpStdioClient.kt`: Pure UTF-8 newline-delimited JSON-RPC client supporting Modern `2026-07-28` (`server/discover` + `_meta`) and Legacy `2025-11-25` (`initialize` + `notifications/initialized`) fallback, `tools/list` pagination, bounded 64 KB stderr drain, secret redaction, and `10s / 5s / 20s` timeouts.
  - `plugin_mcp_supervisor.py`: Runs inside PRoot with `start_new_session=True`, receives secrets only via stdin launch frame, checks `/proc/<pid>/fd` + `/proc/net/tcp{,6}` for listening sockets (exit `97` on violation), and tears down the full process group and owned descendants (`SIGTERM -> SIGKILL`).
- **Turn Lifecycle:** `CodeGramApp.runSingleBridgeTurn` filters enabled plugins by `SessionMode` (`CHAT` vs `TASK`), loads decrypted secrets strictly in memory, passes them over NDJSON stdin to `agent_stdio_runner.py` -> `agy_acp_client.py` (which masks secrets, hashes `mcp_sig`, validates commands, and kills its process group in `_shutdown_locked()`). Disabled plugins spawn zero child processes (zero idle plugin-process RAM).
- **Tests:** Run via CI (`gh workflow run android-debug.yml --ref feat/plugins-mcp-v2`), executing `PluginsV2SecurityTest.kt`, `PluginsManagerTest.kt`, `scripts/check_zero_emoji.py`, and `scripts/check_forbidden_patterns.py`.
- **Architecture:** 100% On-Device Zero-Backend / Zero-Firebase + Official Termux ARM64 PRoot + Direct PTY / Stdio Pipe + Choose & Download Multi-Agent CLI

---

## 1. Local Folder & Repository Layout

### On-Device Working Folder (`/storage/emulated/0/CodeGram/`)
```text
/storage/emulated/0/CodeGram/
├── MASTER_PROMPT.md
├── ARCHITECTURE_AND_SPECS.md
├── UI_REFERENCE_MAP_AND_CHECKLIST.md
├── ui-references/
│   ├── screen-01.png   (Onboarding 1/4: Welcome)
│   ├── screen-02.png   (Onboarding 2/4: Base Linux Runtime Setup)
│   ├── screen-03.png   (Onboarding 3/4: Choose & Download Coding Agent)
│   ├── screen-04.png   (Onboarding 4/4: Agent Sign-In — edited final)
│   ├── screen-05.png   (Main Chat Home — Gemini OLED Dark Style)
│   ├── screen-06.png   (Active Coding Chat — Steps, Inline Diff, Undo)
│   ├── screen-07.png   (PreToolUse Command Approval Dialog)
│   ├── screen-08.png   (Navigation Drawer — History & Workspace)
│   ├── screen-09.png   (Full Interactive Linux PTY Terminal)
│   └── screen-10.png   (Settings & Agents Manager)
└── app-debug.apk       (Downloaded directly from GitHub Actions)
```

### Android Repository Structure (`firstcompile-ai/CodeGram`)
```text
CodeGram/
├── .github/workflows/android-debug.yml
├── docs/ui-references/screen-01.png .. screen-10.png
├── scripts/
│   ├── fetch_termux_proot.sh
│   └── check_zero_emoji.py
└── app/src/main/
    ├── assets/runtime/
    │   ├── pty_shell.py            (Real pty.openpty() + TIOCSWINSZ interactive shell & OAuth)
    │   └── agent_stdio_runner.py   (Zero-network NDJSON stdin/stdout runner + 3 agent adapters)
    ├── jniLibs/arm64-v8a/          (.gitignored, populated by CI: libproot.so, libproot_loader.so)
    ├── res/drawable/               (100% SVG-sourced Android Vector Drawables ic_*.xml ONLY)
    └── java/com/codegram/android/
        ├── runtime/                (PRootLauncher, BaseLinuxInstaller, AgentInstaller, AuthVaultManager, SoftRepairManager)
        ├── pty/                    (DirectPtySession, StdioAgentBridge, AnsiParser, ForegroundRuntimeService)
        ├── agents/                 (AgentRegistry, AgyAdapter, ClaudeCodeAdapter, OpenCodeAdapter, ShadowGitManager, SecretMasker)
        ├── data/                   (CodeGramDatabase SQLite WAL, ChatDao, AgentStateDao, SettingsStore)
        └── ui/
            ├── theme/              (CodeGramTheme OLED Dark + Light, explicit LocalContentColor)
            ├── onboarding/         (WelcomeScreen, BaseSetupScreen, AgentPickerScreen, AgentSignInScreen)
            ├── chat/               (ChatScreen, LiveActivityCard, InlineDiffView, ApprovalDialog, ModePillComposer)
            ├── terminal/           (FullTerminalScreen, ExtraKeysBar)
            ├── drawer/             (NavigationDrawerContent)
            └── settings/           (SettingsScreen, AgentsManagerScreen, PermissionsScreen, GitHubBuilderScreen, McpPluginsScreen)
```

---

## 2. Official Termux ARM64 PRoot Bundling (`scripts/fetch_termux_proot.sh`)
- Query `https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-aarch64/Packages` for `Package: proot`.
- Download the official `proot_*.deb` and verify its `SHA256` from the `Packages` index.
- Extract `data.tar.*`, copy `bin/proot` -> `app/src/main/jniLibs/arm64-v8a/libproot.so` and `libexec/proot/loader` -> `app/src/main/jniLibs/arm64-v8a/libproot_loader.so`, `chmod 755` both.
- Gradle & Manifest requirements:
  - `app/build.gradle.kts`: `packaging { jniLibs { useLegacyPackaging = true } }`
  - `AndroidManifest.xml`: `android:extractNativeLibs="true"`
  - `FileProvider`: `android:authorities="${applicationId}.fileprovider"`

---

## 3. Modular 2-Step On-Device Installer (100% Real Telemetry)

### Step 1 — Shared Base Linux Runtime (~350 MB, One-Time)
1. **Stage 1:** Verify `nativeLibraryDir/libproot.so` + `libproot_loader.so` exist and are executable.
2. **Stage 2:** Download official ARM64 Linux RootFS tarball (with automatic mirror fallback + SHA-256 checksum verification) and extract cleanly into `filesDir/linux_runtime/rootfs`.
3. **Stage 3:** Execute PRoot setup to install shared **Node.js (LTS)**, **npm**, **Python 3**, and **Git**.
4. **Stage 4:** Run real health commands (`node -v`, `python3 --version`, `git --version`) and mark Base Runtime Ready.
- **Live Telemetry:** Real streaming byte counter emitting `stage`, `activeFile`, `downloadedBytes`, `totalBytes`, `bytesPerSec`, and `percent`.
- **Soft-Repair:** Checks missing binaries/symlinks and repairs only broken components without deleting a valid RootFS or Auth Vault.

### Step 2 — Choose & Download Multi-Agent Manager
| Agent ID | Display Name | Real Install Method | Real Verify Command | Auth Method |
|---|---|---|---|---|
| `agy` | Antigravity CLI | Official Antigravity CLI installer inside PRoot | `agy --version` | Free Google OAuth via Direct PTY + Chrome Custom Tabs |
| `claude` | Claude Code | `npm install -g @anthropic-ai/claude-code` | `claude --version` | Claude Pro/Max OAuth via Direct PTY OR masked Anthropic API key |
| `opencode` | OpenCode | Official ARM64 OpenCode binary / npm package | `opencode --version` | Multi-provider API key (Gemini, OpenRouter, Claude, OpenAI, Groq) or provider OAuth |

---

## 4. Direct PTY & Zero-Network NDJSON Stdio Protocol (Zero Ports / Zero HTTP 401)
- **Zero TCP/HTTP:** No `http.createServer`, no `ServerSocket`, no `127.0.0.1` ports, no Bearer tokens.
- **Interactive PTY (`pty_shell.py`):**
  - Uses `pty.openpty()`, `fcntl.ioctl(TIOCSWINSZ)`, and `select.select()` to bridge real interactive `bash` or `agy login` / `claude` / `opencode auth` straight to Kotlin's `Process.inputStream` and `Process.outputStream`.
  - During `agy login`, Kotlin detects the `https://accounts.google.com/...` URL from PTY stdout, opens Chrome Custom Tabs, extracts `?code=...` whether the user pastes a full callback URL or raw `Authorization code`, and writes `code + "\r"` into the live PKCE PTY.
- **NDJSON Stdio Runner (`agent_stdio_runner.py`):**
  - Reads 1 JSON command per line from `stdin`:
    - `{"type":"chat","session_id":"...","agent_id":"agy|claude|opencode","workspace":"...","prompt":"..."}`
    - `{"type":"approval_decision","request_id":"...","decision":"allow_once|allow_session|deny"}`
    - `{"type":"stop","session_id":"..."}` (kills active child process group via `os.killpg(pgid, SIGTERM)`)
    - `{"type":"undo","workspace":"...","turn_id":"..."}` (`ShadowGit` rollback)
  - Writes 1 JSON event per line to `stdout`:
    - `{"type":"token","text":"..."}`
    - `{"type":"tool_step","id":"...","label":"Reading ...","status":"running|done|error","duration_ms":400,"exit_code":0}`
    - `{"type":"diff","file":"...","added":18,"removed":3,"hunk":"..."}`
    - `{"type":"approval_request","request_id":"...","command":"...","cwd":"..."}`
    - `{"type":"done","turn_id":"..."}` / `{"type":"error","message":"..."}`
- **Secret Masking:** `SecretMasker` strips tokens, API keys, and OAuth codes before persisting logs or emitting UI previews.

---

## 5. Persistent Auth Vault & SQLite WAL Schema (100% Local)
- **External Persistent Auth Vault (`filesDir/agent_auth_vault`):**
  - Bind-mounted into PRoot ONLY at: `/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, `/root/.claude`.
  - **NEVER** bind-mount `/root/.local/share` wholesale.
- **SQLite WAL Tables (Room / SQLiteOpenHelper):**
  - `conversations(id, title, agent_id, workspace_path, pinned, created_at, updated_at)`
  - `messages(id, conversation_id, role, content, tool_steps_json, diffs_json, shadow_git_ref, created_at)`
  - `installed_agents(agent_id, version, is_active, auth_status, installed_at)`
  - `approval_rules(id, pattern, scope, created_at)`

---

## 6. Complete SVG-Only Vector Drawable Manifest (`res/drawable/ic_*.xml`)
Every icon in CodeGram MUST be a clean SVG-converted Android Vector Drawable (`24dp` viewport, `1.75dp` stroke, zero emojis, zero PNGs):
- `ic_codegram_mark.xml` (geometric cyan-to-sapphire `>_` diamond emblem)
- `ic_menu.xml`, `ic_back.xml`, `ic_chevron_down.xml`, `ic_chevron_right.xml`, `ic_new_chat.xml`, `ic_search.xml`, `ic_plus.xml`, `ic_send_up.xml`, `ic_stop_square.xml`
- `ic_terminal.xml`, `ic_layers.xml`, `ic_code.xml`, `ic_wrench.xml`, `ic_git_branch.xml`, `ic_file_code.xml`, `ic_undo.xml`, `ic_copy.xml`, `ic_clear_eraser.xml`
- `ic_check_circle.xml`, `ic_shield.xml`, `ic_shield_lock.xml`, `ic_bot_agents.xml`, `ic_cloud_build.xml`, `ic_plugin_puzzle.xml`, `ic_settings.xml`, `ic_google_g.xml`

---

## 7. Advanced Skills Manager V2 (`~/.codegram/skills/`)
- **Files:** `SkillsV2Core.kt`, `SkillsCuratedCatalog.kt`, `SkillsManager.kt`, `SkillsManagerScreen.kt`, `ChatScreen.kt`, `CodeGramViewModel.kt`, `MainActivity.kt`, `CodeGramApp.kt`, `scripts/check_forbidden_patterns.py`, `SkillsV2Test.kt`
- **5 Import & Creation Flows:**
  1. **Multi-Skill GitHub Repo:** Shallow-clones via `ProcessBuilder` argument array (`--depth 1 --no-tags --no-recurse-submodules --single-branch`, `core.hooksPath=/dev/null`, `core.symlinks=false`, `protocol.allow=never`, `protocol.https.allow=always`, `GIT_TERMINAL_PROMPT=0`, `GIT_LFS_SKIP_SMUDGE=1`). `MultiSkillRepoScanner` reads only the leading 4 KB of each `SKILL.md` (skipping `.git`, `node_modules`, and top-level test/eval fixture folders outside `skills/`). Repos with `> 10` skills default to unselected in the searchable `LazyColumn` checklist dialog.
  2. **Single `SKILL.md` URL:** Supports HTTPS `github.com/<owner>/<repo>/blob/<ref>/.../SKILL.md` and `raw.githubusercontent.com/.../SKILL.md` via bounded OkHttp fetch (`followRedirects = false`, 2 MB cap).
  3. **Create Custom Skill:** In-app form with lowercase hyphenated slug normalization, description, Markdown instructions, and live preview.
  4. **Curated Official Skills:** Live external references (no bundled mock/placeholder skills) to `firebase/agent-skills` (`Apache-2.0`), `obra/superpowers` (`MIT`), and `coderabbitai/skills` (`MIT`).
  5. **ZIP Import & Backup Export:** ZIP-slip protection (`isSafeZipEntryPath` + canonical staging confinement + 20 MB / 250 entry limits) and SAF `CreateDocument("application/zip")` export for a single skill or all skills.
- **Security & Progressive Loading:**
  - `GitHubSkillUrlParser` parses with `java.net.URI` and rejects `http://`, credentials, custom ports, IP literals, query strings, fragments, backslashes, encoded traversal (`%2f`/`%2e`/`%5c`), and unknown hosts.
  - Bundled `references/` and `scripts/` are copied strictly inside canonical skill roots (escaping symlinks blocked); `scripts/` are never auto-executed and carry warning badges + approval notices.
  - Prompt framing explicitly enforces precedence: skills never override user requests, `AGENTS.md`, `LOCKED_WORKING_FEATURES.md`, or active Permission Modes.
  - Non-pinned enabled skills inject a compact index capped at `60` skills / `6,000` chars; pinned skills inject an always-on directive; `/` picker supports fuzzy matching, `lastUsedMs` descending order, and removable Active Skill chips.
- **Metadata, Conflict & Update Flow:**
  - Tracks `enabled`, `pinned`, `sourceType` (`github|custom|zip|plugin`), `sourceUrl`, `sourceRef`, `relativePath`, `contentHash` (SHA-256), `isLocallyEdited`, `lastUsedMs`, `updatedAt`, and `pluginOwnerId`.
  - Same-name collisions open `Skip` / `Rename` / `Replace` with an amber warning when `isLocallyEdited == true`.
  - `Check Update` compares remote content SHA-256 (and `git ls-remote` commit SHA for repos) against installed metadata.
- **Testing & CI Gate:** Run `python3 scripts/check_zero_emoji.py`, `python3 scripts/check_forbidden_patterns.py`, `python3 -m py_compile app/src/main/assets/runtime/*.py scripts/*.py`, and `bash -n app/src/main/assets/runtime/rea-setup.sh`. Unit tests live in `SkillsManagerTest.kt` and `SkillsV2Test.kt` (executed via GitHub Actions `android-debug.yml`).
