# CodeGram

100% on-device Android Linux coding workspace powered by official Termux ARM64 PRoot, direct PTY / NDJSON stdio pipes, and **Antigravity CLI (`agy`)** (Claude Code & OpenCode permanently removed).

## Key Principles

- **Zero backend, zero cloud database, zero ports:** Runs locally inside an Ubuntu 24.04 ARM64 PRoot environment over native OS `stdin`/`stdout`/`stderr` pipes.
- **Official Termux PRoot packaging:** `scripts/fetch_termux_proot.sh` downloads and SHA-256 verifies official `proot`, `libtalloc`, and `libandroid-shmem` packages directly from `packages.termux.dev` during CI builds.
- **Antigravity CLI (`agy`) Only:** Install, verify, update, or remove `agy` on demand with Google OAuth sign-in.
- **SVG Vector Icons Only:** Every icon is an Android Vector Drawable (`res/drawable/ic_*.xml`).
- **Local Persistence:** SQLite WAL database plus scoped persistent auth vault bind-mounting only `/root/.config`, `/root/.local/state`, `/root/.antigravity`, `/root/.agy`, and `/root/.gemini`.

## Building

```bash
bash scripts/fetch_termux_proot.sh
python3 scripts/check_zero_emoji.py
python3 -m py_compile app/src/main/assets/runtime/*.py
./gradlew testDebugUnitTest assembleDebug --build-cache --parallel -x lintDebug
```

## License

MIT — see [LICENSE](LICENSE).
