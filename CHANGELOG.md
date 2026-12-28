# Changelog

## 2.3.0 (versionCode 9) — Background Survival & GitHub OAuth Recovery (`fix/background-survival-oauth-resume`)
- Upgraded `CodeGramWorkspaceService` to a single main-process `specialUse` foreground service (`FOREGROUND_SERVICE_SPECIAL_USE`, `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, `START_STICKY`) started on app open, keeping PTY, `agy`, MCP, and OAuth polling alive until explicit `Exit`.
- Default-ON `PARTIAL_WAKE_LOCK` (NO Wi-Fi lock) with Settings `Switch`, live silent notification state (`WakeLock: ON/OFF`), and idempotent direct `Exit` (7-step cleanup + `finishAndRemoveTask()`).
- Application-scoped `GitHubOAuthSessionManager` persisting encrypted `OAuthPendingTransaction` via `TokenCipher` AES-256-GCM + synchronous `.commit()` before launching `Intent.ACTION_VIEW`, with single shared idempotent recovery in `onCreate()`, `onNewIntent()`, and `onResume()`.
- `ResumeRoutingResolver` (alive/pending -> exact active route; genuine OS process death with no live work -> Home `MAIN_CHAT`).
- One-time dismissible `BackgroundSetupDialog` covering Notifications, Unrestricted Battery (safe Settings/App Details fallbacks), WakeLock info, and 1-line OEM hints (`Xiaomi`, `Realme`, `Vivo`, `Oppo`, `OnePlus`, `Samsung`).
- Simple `Notifications`, `Battery Optimization`, and `CPU WakeLock` controls in `Settings`.
- Expanded `MainActivity` `configChanges` (`orientation|screenSize|screenLayout|smallestScreenSize|keyboard|keyboardHidden|uiMode|density|locale|layoutDirection`).
- Added unit tests in `BackgroundSurvivalOAuthTest.kt`.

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
