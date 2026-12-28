#!/usr/bin/env python3
"""Repository security gate replacing raw forbidden-pattern grep.

Strictly blocks:
  - Localhost HTTP/backend ports and listeners (8787, 8797, http.createServer, ServerSocket)
  - Cloud SDKs / backends (google-services, mongodb, supabase, venom, Firebase SDK/domains)
  - Any lowercase 'firebase' token outside a narrow allowlist for curated
    open-source SKILL.md references in SkillsCuratedCatalog.kt and SkillsV2Test.kt.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP_DIR = ROOT / "app"

ALWAYS_FORBIDDEN = re.compile(
    r"8787|8797|google-services|mongodb|supabase|venom|"
    r"com\.google\.firebase|firebase-bom|firebaseio\.com|"
    r"firebase\.google\.com|FirebaseApp|"
    r"(?:implementation|api|classpath|kapt|ksp)\s*\([^)]*firebase",
    re.IGNORECASE,
)

LISTENER_FORBIDDEN = re.compile(r"http\.createServer|ServerSocket")

# Case-sensitive match preserves legitimate prose like "Zero Firebase" / "no Firebase"
# while still blocking accidental lowercase firebase references anywhere outside the allowlist.
FIREBASE_TOKEN = re.compile(r"firebase")

ALLOWED_FIREBASE_SKILL_FILES = {
    "app/src/main/java/com/codegram/android/data/SkillsCuratedCatalog.kt",
    "app/src/test/java/com/codegram/android/SkillsV2Test.kt",
}

ALLOWED_FIREBASE_SKILL_LINE = re.compile(
    r"firebase/agent-skills|firebase-(?:basics|crashlytics|analytics)"
)

BINARY_SUFFIXES = {
    ".png", ".jpg", ".jpeg", ".webp", ".gif", ".ico",
    ".so", ".jar", ".zip", ".gz", ".xz", ".tar", ".apk", ".jks", ".keystore", ".dex", ".class",
}


def scan() -> list[str]:
    violations: list[str] = []
    if not APP_DIR.is_dir():
        return violations

    for path in sorted(APP_DIR.rglob("*")):
        if not path.is_file():
            continue
        if path.suffix.lower() in BINARY_SUFFIXES:
            continue
        rel = path.relative_to(ROOT).as_posix()
        if "/build/" in rel:
            continue
        try:
            text = path.read_text(encoding="utf-8")
        except (UnicodeDecodeError, OSError):
            continue

        for lineno, line in enumerate(text.splitlines(), start=1):
            if ALWAYS_FORBIDDEN.search(line):
                violations.append(f"{rel}:{lineno}: forbidden backend/SDK pattern: {line.strip()[:140]}")
                continue
            if LISTENER_FORBIDDEN.search(line):
                violations.append(f"{rel}:{lineno}: forbidden listener pattern: {line.strip()[:140]}")
                continue
            if FIREBASE_TOKEN.search(line):
                if rel in ALLOWED_FIREBASE_SKILL_FILES and ALLOWED_FIREBASE_SKILL_LINE.search(line):
                    continue
                violations.append(f"{rel}:{lineno}: forbidden 'firebase' reference outside allowlist: {line.strip()[:140]}")
    return violations


def main() -> int:
    violations = scan()
    if violations:
        print("ERROR: Forbidden pattern(s) detected in app/:", file=sys.stderr)
        for v in violations:
            print(f"  {v}", file=sys.stderr)
        return 1
    print("PASS: 0 forbidden backend/port/SDK matches in app/.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
