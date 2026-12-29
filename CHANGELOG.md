# Changelog

## 2.12.0 (versionCode 23) — Background Survival & GitHub OAuth Recovery Integration (`fix/background-survival-oauth-resume`)
- Upgraded `CodeGramWorkspaceService` to a single main-process `specialUse` foreground service (`FOREGROUND_SERVICE_SPECIAL_USE`, `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, `START_STICKY`) started on app open, keeping PTY, `agy`, MCP, and OAuth polling alive until explicit `Exit`.
- Default-ON `PARTIAL_WAKE_LOCK` (NO Wi-Fi lock) with Settings `Switch`, live silent notification state (`WakeLock: ON/OFF`), and idempotent direct `Exit` (7-step cleanup + `finishAndRemoveTask()`).
- Application-scoped `GitHubOAuthSessionManager` persisting encrypted `OAuthPendingTransaction` via `TokenCipher` AES-256-GCM + synchronous `.commit()` before launching `Intent.ACTION_VIEW`, with single shared idempotent recovery in `onCreate()`, `onNewIntent()`, and `onResume()`.
- `ResumeRoutingResolver` (alive/pending -> exact active route; genuine OS process death with no live work -> Home `MAIN_CHAT`).
- One-time dismissible `BackgroundSetupDialog` covering Notifications, Unrestricted Battery (safe Settings/App Details fallbacks), WakeLock info, and 1-line OEM hints (`Xiaomi`, `Realme`, `Vivo`, `Oppo`, `OnePlus`, `Samsung`).
- Simple `Notifications`, `Battery Optimization`, and `CPU WakeLock` controls in `Settings`.
- Expanded `MainActivity` `configChanges` (`orientation|screenSize|screenLayout|smallestScreenSize|keyboard|keyboardHidden|uiMode|density|locale|layoutDirection`).
- Preserved `zero-terminal-cli-auth` `/usr/local/bin/codegram-open-url` primary bridge and `ExternalUrlDispatcher` alongside atomic `/tmp/codegram-open-url` fallback.
- Added unit tests in `BackgroundSurvivalOAuthTest.kt` and `BugFixRegressionTest.kt`.

## Unreleased (`feat/skills-manager-v2`)

### Added
- **Advanced Skills Manager V2** extending `~/.codegram/skills/`:
  - Multi-skill GitHub repository scanner (`MultiSkillRepoScanner`) fixing the first-skill-only import bug, with 4 KB header-only streaming indexing and default-unselected checklist dialog for repos with `> 10` skills.
  - Single-file GitHub `SKILL.md` import supporting both `/blob/<ref>/.../SKILL.md` and `raw.githubusercontent.com` URLs with strict `java.net.URI` HTTPS validation and bounded 2 MB fetch.
  - In-app **Create Custom Skill** dialog with slug validation and live Markdown preview.
  - Expandable **Curated Official Skills** catalog referencing real upstream GitHub `SKILL.md` sources and SPDX licenses (zero bundled placeholder skills).
  - **Export / Backup ZIP** (single skill or all skills via Storage Access Framework) alongside strict ZIP-slip-protected ZIP import.
  - **Skill Detail Screen** with Preview / Edit `SKILL.md` / read-only bounded Bundle viewer (`references/` & `scripts/`), multiline YAML frontmatter validator, `~N tokens` estimate (`> 5,000` token warning), `Check Update` / `Replace`, Export, and Delete (with plugin-ownership warning).
  - **Conflict Resolution Dialog** (`Skip` / `Rename` / `Replace`) with local-edit overwrite warning.
  - Search bar, filter chips (`All | Enabled | Pinned | GitHub | Custom`), clean single-line card subtitles, `Pin` always-on toggle, and untrusted `scripts/` / validation warning badges.
  - Upgraded `/` skill picker in composer with fuzzy matching, `lastUsedMs` recency sorting, and removable Active Skill chips.
  - Progressive-disclosure index capped at `60` skills / `6,000` chars (sorted by `lastUsedMs` descending) with explicit prompt-injection precedence framing.
  - Narrow `firebase/agent-skills` allowlist in `scripts/check_forbidden_patterns.py` for `SkillsCuratedCatalog.kt` and `SkillsV2Test.kt` while keeping SDKs, cloud backends, and localhost HTTP listeners strictly blocked.
  - Unit test suite `app/src/test/java/com/codegram/android/SkillsV2Test.kt`.

### Security
- Shallow non-interactive `git clone` argument arrays (`--depth 1`, `--no-tags`, `--no-recurse-submodules`, `core.hooksPath=/dev/null`, `core.symlinks=false`, `protocol.allow=never`, `protocol.https.allow=always`, `GIT_TERMINAL_PROMPT=0`, `GIT_LFS_SKIP_SMUDGE=1`).
- Canonical path confinement rejecting path traversal and escaping symlinks during scanning, copying, ZIP extraction, and bundle reads.
- Bundled `scripts/` files are never auto-executed.

## 2.6.0 (versionCode 14) — Zero-Terminal Universal CLI Auth Phase 3 (`feat/zero-terminal-cli-auth`)
- Added `CliAuthBridge.kt` (`CliAuthPromptParser`, `CliAuthSessionState`, `CliAuthPhase`) with ANSI/spinner stripping, login URL/device-code/code-prompt/success detection, secret redaction (zero token echo), and non-secret metadata serialization.
- Added Application-scoped `CliAuthSessionController.kt` keeping waiting CLI login PTY sessions alive across minimize/Chrome switches, auto-opening detected URLs once per attempt via `ExternalUrlDispatcher.openAuto`, persisting encrypted non-secret metadata in `SettingsStore.pendingCliAuthJson` (`TokenCipher` + `.commit()`), submitting pasted codes straight to PTY stdin via `sendInputAndFlush`, and closing cleanly on `Cancel`.
- Added minimal `InlineCliAuthCard.kt` in Chat & Task (`Copy` device code, masked auth-code input + `Verify`, `Open Browser`, `Cancel`, `Run Login Here`, verified `Signed in` state with account/email).
- Wired live `CommandStart` / `CommandOutput` / `CommandDone` hooks in `CodeGramApp.kt` and resume restoration in `MainActivity.kt` / `CodeGramViewModel.kt`.
- Added unit tests in `CliAuthBridgeTest.kt`.

## 2.2.0 (versionCode 8) — Plugins Manager V2 & Terminal Polish

### Plugins Manager V2 (`feat/plugins-mcp-v2`)
- **UI Redesign:** Replaced the large ZIP-only install hero with GitHub Auto-Install (`https://github.com/owner/repo`), genuine multi-stage progress, security review dialog, One-Tap Official Presets, and per-plugin cards with Master ON/OFF, Chat/Task scope toggles, real Test/Health Check, masked Secrets editor (`FLAG_SECURE`), and Uninstall confirmation. Preserved `stdio Plugins | CLI Tools` tabs.
- **Verified Official Presets (checked against live npm/PyPI registries on 2026-12-28):**
  - **Firebase MCP:** `firebase-tools@16.0.1` (`--only auth,firestore,database,crashlytics`; note: in `firebase-tools@16.0.1` `package/lib/mcp/types.js`, `database` is the exact `SERVER_FEATURES` token — `realtimedatabase` is only the tool-name prefix and is silently filtered out by `--only`). Login hint: `npx -y firebase-tools@16.0.1 login --no-localhost`. Node 22+ compatible.
  - **Fetch MCP:** `mcp-server-fetch==2026.12.25` via `uvx` (Python 3.11.5+, strict stdio, never `--allow-private-ips` or HTTP transport). Shows clear install hint if `uvx` is missing.
  - **Memory MCP:** `@modelcontextprotocol/server-memory@2.2.4` using persistent `MEMORY_FILE_PATH=/root/.codegram/plugin-data/memory/memory.jsonl`. Shows clear `Node 24+ required` warning/block on Node 22.
- **Security & Auto-Detection:** `java.net.URI` HTTPS-only GitHub validator, shallow `--depth 1` non-interactive `git clone` via direct argument array (no hooks/submodules/LFS), canonical path and symlink escape rejection, entrypoint priority `manifest.json -> mcp.json -> package.json -> pyproject.toml` (`TomlMiniParser`), zero-port static scanner, command-array injection blocking, `npm install --ignore-scripts`, and Python build-backend manual review warnings. Bundled `skills/**/SKILL.md` never override existing skills and track ownership strictly for uninstall cleanup.
- **Genuine MCP Health Check & Process Isolation:** UTF-8 newline-delimited JSON-RPC client supporting both `2026-07-28` (`server/discover` + `_meta`) and `2025-11-25` (`initialize` + `notifications/initialized`) fallback, `tools/list` pagination, bounded 64 KB stderr drain, strict timeouts (`10s` startup / `5s` response / `20s` total), and `plugin_mcp_supervisor.py` isolated process group with runtime `/proc` listening-port detection and `SIGTERM -> SIGKILL` descendant teardown.
- **Per-Plugin Android Keystore Secrets:** `PluginSecretStore` uses dedicated non-exportable AES-256-GCM aliases per plugin, private encrypted records (no plaintext on disk/CLI/logs), secret redaction across errors/stderr, screenshot protection in the Secrets dialog, and full alias/file wipe on uninstall.
- **Turn Scope & Lifecycle:** Disabled plugins keep zero child processes; active Chat/Task turns inject only matching-scope plugins and in-memory secrets via NDJSON stdin to `agy_acp_client.py`, which terminates its full process group on turn end/failure/cancellation/timeout.
- **CI Security Gate:** Replaced broad substring grep with `scripts/check_forbidden_patterns.py` using a narrow allowlist solely for the official `firebase-tools` stdio MCP preset metadata and static zero-port detector literals while keeping Firebase SDKs, cloud backends, and localhost HTTP listeners strictly blocked.

### Terminal Polish (merged to `main` in `457de37`)
- OLED-black cyberpunk `CODEGRAM` wordmark banner + gradient divider and clean `~ $` prompt.
- Headerless edge-to-edge terminal canvas, sharp solid non-blinking inverted block cursor (wide-char, DECTCEM, scrollback, selection, alt-screen), blue teardrop handles, position-based `[1]`, `[2]`, `[3]` drawer rows, `<=200dp` left-edge swipe with predictive back priority, 80ms debounced `SIGWINCH`, idempotent shell exit auto-close with `signaled` reaping, and centered `[n]` pill toast.
