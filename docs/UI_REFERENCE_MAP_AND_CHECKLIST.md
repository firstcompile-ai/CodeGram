# CodeGram — 10-Screen UI Reference Map, Design Tokens & Real-Device Checklist

> Place all 10 generated UI reference PNGs inside `/storage/emulated/0/CodeGram/ui-references/` (and copy into `firstcompile-ai/CodeGram/docs/ui-references/`).

---

## 1. Exact Design Tokens (Gemini App OLED Dark + Matched Light)

| Token | OLED Dark (Default) | Matched Light |
|---|---|---|
| Canvas Top / Main | `#000000` | `#F8F9FA` |
| Bottom Ambient Radial Glow | `#0A163D` -> `#0D1D52` | `#E8F0FE` (subtle) |
| Elevated Card / Modal | `#161820` | `#FFFFFF` |
| Floating Full-Pill Composer | `#18191D` (`32dp` radius) | `#FFFFFF` (`32dp` radius) |
| Secondary Chip / User Bubble | `#1B1D26` / `#242733` | `#EEF1F6` |
| Hairline Border | `1dp #2A2D3A` | `1dp #DADCE0` |
| Primary Accent | `#4285F4` / `#1E3A8A` (CTA) | `#1A73E8` |
| Terminal / Diff Canvas | `#06070A` / `#0D0F14` | `#F1F3F4` |
| Primary Text (`LocalContentColor`) | `#F1F3F4` | `#1F1F1F` |
| Muted Secondary Text | `#9AA0A6` | `#5F6368` |
| Success / Danger | `#34A853` / `#E5534B` | `#1E8E3E` / `#D93025` |

---

## 2. Exact 10-Screen Reference Mapping & Functional Wiring

| Reference File | Screen Name | Exact Functional Wiring (100% Real, Zero Dummy Data) |
|---|---|---|
| `ui-references/screen-01.png` | Onboarding 1/4: Welcome | SVG `ic_codegram_mark`, 3 SVG feature rows, `Get Started` -> Step 2 |
| `ui-references/screen-02.png` | Onboarding 2/4: Base Linux Setup | Live `BaseLinuxInstaller` progress (`MB / Total MB`, `MB/s`, `%`, active file, 4 real stages) -> auto-advances on PASS |
| `ui-references/screen-03.png` | Onboarding 3/4: Choose & Download Agent | Real on-demand download/install for `Antigravity CLI`, `Claude Code`, `OpenCode`; `Continue` enables once >= 1 agent is installed |
| `ui-references/screen-04.png` | Onboarding 4/4: Agent Sign-In (User-Edited Final) | Adapts to active agent; Antigravity shows ONE sapphire `Continue with Google`, `Authorization code` input, ONE matching sapphire `Verify` pill, and `Switch agent` |
| `ui-references/screen-05.png` | Main Chat Home | Top bar (`ic_menu`, `CodeGram <Agent> v` switcher, `ic_new_chat`, `CG`), `ic_codegram_mark`, 3 starter rows, `Chat | Terminal` toggle pill, floating `Ask CodeGram` pill composer |
| `ui-references/screen-06.png` | Active Coding Chat | Real NDJSON streaming, collapsible Live Activity card (duration, `+A -R`, exit code), inline monospace Diff view, real `ShadowGit` `Undo` + `Copy`, Stop button while running |
| `ui-references/screen-07.png` | Command Approval Dialog | Triggered by real `PreToolUse` event over stdio; `Allow Once` / `Allow Session` / `Deny` writes real JSON decision back to `stdin` |
| `ui-references/screen-08.png` | Navigation Drawer | Real SQLite WAL search, `+ New Chat`, real `RECENT` chats with `[agy]`/`[claude]`/`[opencode]` badges, `WORKSPACE` links (Agents Manager, Linux Terminal, GitHub Cloud Builder, MCP & Plugins, Permissions, Settings) |
| `ui-references/screen-09.png` | Full Interactive Linux PTY Terminal | Real `pty_shell.py` (`bash · arm64`), ANSI color renderer, `Chat | Terminal` toggle (`Terminal` active), working extra-keys bar (`ESC TAB CTRL ALT ↑ ↓ ← → | /`) |
| `ui-references/screen-10.png` | Settings & Agents Manager | Real Dark/Light toggle, live Coding Agents install/manage/remove, real Base Environment disk size + `Soft-Repair Environment`, real Approval Policy & Sign Out |

---

## 3. Termux Commands (Repo Create + Copy Reference Kit + APK Download)

### 1) Create Repo & Copy Reference Docs + Images From `/storage/emulated/0/CodeGram/`
```bash
gh repo create firstcompile-ai/CodeGram --public --clone && cd CodeGram
mkdir -p docs/ui-references
cp /storage/emulated/0/CodeGram/*.md docs/
cp /storage/emulated/0/CodeGram/ui-references/screen-*.png docs/ui-references/
ls -lh docs/ docs/ui-references/
```

### 2) Download Latest CI Built APK Directly Into `/storage/emulated/0/CodeGram/`
```bash
DIR="/storage/emulated/0/CodeGram" && mkdir -p "$DIR" && RUN_ID=$(gh run list -R firstcompile-ai/CodeGram -L 1 --json databaseId -q '.[0].databaseId') && gh run download "$RUN_ID" -R firstcompile-ai/CodeGram --dir "$DIR/_tmp" && find "$DIR/_tmp" -name "*.apk" -exec mv -f {} "$DIR/" \; && rm -rf "$DIR/_tmp" && ls -lh "$DIR"
```

---

## 4. Real-Device Verification Checklist (After Installing APK)
| # | Test | Kya Karna Hai | Sahi Result (PASS) | FAIL |
|---|---|---|---|---|
| 1 | Side-by-Side Install & Zero Backend | Install `com.codegram.android` on phone | Installs cleanly with zero `FileProvider` clash, zero Firebase/backend prompt | Install conflict or crash |
| 2 | Exact 10-Screen UI & SVG Icons | Inspect Onboarding 1–4, Chat, Terminal, Drawer, Settings | Matches reference OLED black + midnight-blue glow 1:1, 100% crisp SVG icons, zero emojis, zero black-on-dark text | Missing contrast, emojis, or cluttered UI |
| 3 | Real Base Linux Setup | Run Step 2 setup on device | Live `MB / Total MB`, `MB/s`, `%`, real `node`/`python3`/`git` verified | Fake progress bar or 3 MB stub |
| 4 | Choose & Download Agent | Download Antigravity CLI (and optionally Claude Code / OpenCode) | Real download + `--version` PASS; unselected agents stay uninstalled | Hardcoded installed state |
| 5 | Direct PTY OAuth + Chat + Approval + Undo | Sign in via Google OAuth, run a coding prompt, approve a command, tap `Undo` | Zero ports, zero `HTTP 401`, real streaming, real diff, real approval & rollback | `HTTP 401`, connection refused, or fake output |
| 6 | Full PTY Terminal + Persistence | Switch `Chat | Terminal`, run `git status`, force-close & reopen app | Real interactive bash works; chats, installed agents & login persist via SQLite WAL | Frozen shell or wiped state |
