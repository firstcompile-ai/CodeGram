# Live Browser Agent Progress (`feat/live-browser-agent`)

Base branch HEAD: `fa3b657` (`feat/multi-photo-upload` with Style 5 popover + multi-photo upload + `main` merged features).

## Checklist
- [x] **1. Audit**
  - Inspected `LOCKED_WORKING_FEATURES.md`, `ComposerSheets.kt` (`BrowserUrlDialog`), `ChatScreen.kt` (Skill chip, `UnifiedReasoningActivityCard`), `CodeGramViewModel.kt` (`attachBrowserUrl`), `MainActivity.kt` (`onAttachBrowserUrl`, `SettingsScreen`), `CodeGramDatabase.kt` (`DB_VERSION = 6`), `PRootLauncher.kt` (`/run/codegram` bind-mount), `CliBridgeManager.kt`, `scripts/check_forbidden_patterns.py`.
  - Verified installed `agy 1.6.5` in Termux: supports `agy acp --stdio` with `mcpServers` inside `session/new` & `session/load`.
  - Verified Termux Unix domain sockets (`UNIX_FS_SOCK=OK`, `UNIX_ABS_SOCK=OK`). Built hybrid bridge: Android `LocalServerSocket` (abstract namespace, peer UID == `Process.myUid()`, 256-bit session token) with automatic atomic file-queue fallback under `/run/codegram/browser/<sessionId>/`.
  - Note: `agy` has built-in `search_web` naming in ACP events, while our Browser Agent provides real live interactive WebView browsing (`browser_search`, `browser_open`, `browser_read_text`, `browser_click`, `browser_type`, `browser_select`, `browser_scroll`, `browser_screenshot`, `browser_back`, `browser_status`) strictly when per-conversation Browser toggle is ON.
- [x] **2. Toggle UX** — Delete `BrowserUrlDialog` & `attachBrowserUrl`; add per-conversation ON/OFF toggle on Style 5 `Browser` tile + removable `Browser` chip (globe + `x`) in Chat & Task.
- [x] **3. Bridge** — `BrowserBridgeProtocol.kt`, `BrowserBridgeServer.kt`, `codegram_browser_mcp.py`, `PRootLauncher.kt` & `agy_acp_client.py` allowlist (strictly zero TCP/HTTP ports).
- [x] **4. Engine** — `LiveBrowserController.kt` (single recycled WebView, detach-only collapse, destroy on TurnDone/Stop/120s idle, search engine fallback, bounded DOM JS, screenshot temp file, Take Over / Resume AI, Google OAuth honest notice without UA spoofing).
- [x] **5. Safety** — `BrowserSecurityPolicy.kt` (URL allowlist, risk gate `Allow once / Deny` enforced in Kotlin with 60s timeout auto-deny, no `addJavascriptInterface`, secret redaction, untrusted-data framing, persistent cookies + `Settings > Clear Browser Data`).
- [x] **6. Inline UI & SQLite** — `DB_VERSION = 7` safe additive migration (`conversations.browser_enabled`, `messages.browser_trace_json`), `BrowserInlineCard.kt` inside assistant message card only (never creates WebView for old chats).
- [ ] **7. Tests, Self-Review, CI & APK** — `LiveBrowserAgentTest.kt`, static checks (`check_zero_emoji.py`, `check_forbidden_patterns.py`, `py_compile`, `git diff --check`), GitHub Actions `android-debug.yml`, download APK to `/storage/emulated/0/CodeGram Debug/CodeGram-debug.apk`.
