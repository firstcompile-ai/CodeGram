# Changelog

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
  - Progressive-disclosure index capped at `60` skills / `6,000` chars with explicit prompt-injection precedence framing.
  - `scripts/check_forbidden_patterns.py` replacing raw CI grep, allowing strictly curated `firebase/agent-skills` references in `SkillsCuratedCatalog.kt` and `SkillsV2Test.kt` while continuing to block SDKs, cloud backends, and localhost HTTP listeners.
  - Unit test suite `app/src/test/java/com/codegram/android/SkillsV2Test.kt`.

### Security
- Shallow non-interactive `git clone` argument arrays (`--depth 1`, `--no-tags`, `--no-recurse-submodules`, `core.hooksPath=/dev/null`, `core.symlinks=false`, `protocol.allow=never`, `protocol.https.allow=always`, `GIT_TERMINAL_PROMPT=0`, `GIT_LFS_SKIP_SMUDGE=1`).
- Canonical path confinement rejecting path traversal and escaping symlinks during scanning, copying, ZIP extraction, and bundle reads.
- Bundled `scripts/` files are never auto-executed.
