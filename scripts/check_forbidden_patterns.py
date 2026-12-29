#!/usr/bin/env python3
"""Strict zero-backend / zero-port / zero-Firebase-SDK scanner for app/.

Allows ONLY narrowly scoped references to:
  1. Official pinned `firebase-tools` stdio MCP CLI preset metadata (never Firebase SDKs/backends).
  2. Static zero-port detector patterns in PluginsSecurityDetector.kt (and its unit test).
"""

from __future__ import annotations

import pathlib
import re
import sys

ALWAYS_FORBIDDEN = re.compile(
    r"8787|8797|google-services|mongodb|supabase|venom|"
    r"com\.google\.firebase|firebase-bom|firebase-analytics|firebase-auth|"
    r"firebase-firestore|firebase-database|firebase-storage|firebase-messaging|"
    r"firebase-crashlytics|firebaseio\.com|firebase\.google\.com|FirebaseApp",
    re.IGNORECASE,
)

DETECTOR_ALLOWLIST = {
    "app/src/main/java/com/codegram/android/data/PluginsSecurityDetector.kt",
    "app/src/test/java/com/codegram/android/PluginsV2SecurityTest.kt",
}
LOCAL_UNIX_SOCKET_ALLOWLIST = {
    "app/src/main/java/com/codegram/android/runtime/BrowserBridgeServer.kt",
}
LISTENER_PATTERN = re.compile(r"http\.createServer|ServerSocket")
LOCAL_UNIX_SOCKET_LINE = re.compile(r"android\.net\.LocalServerSocket|LocalServerSocket\b")

FIREBASE_PRESET_ALLOWLIST = {
    "app/src/main/java/com/codegram/android/data/PluginsPresets.kt",
    "app/src/main/java/com/codegram/android/data/IsolatedRuntimeInstaller.kt",
    "app/src/main/java/com/codegram/android/data/PluginsManager.kt",
    "app/src/main/java/com/codegram/android/CodeGramViewModel.kt",
    "app/src/main/java/com/codegram/android/MainActivity.kt",
    "app/src/main/java/com/codegram/android/ui/settings/PluginsManagerScreen.kt",
    "app/src/main/assets/runtime/plugin_mcp_supervisor.py",
    "app/src/test/java/com/codegram/android/PluginsV2SecurityTest.kt",
}
SKILLS_CURATED_ALLOWLIST = {
    "app/src/main/java/com/codegram/android/data/SkillsCuratedCatalog.kt",
    "app/src/test/java/com/codegram/android/SkillsV2Test.kt",
}
ALLOWED_SKILLS_CURATED_LINE = re.compile(
    r"firebase/agent-skills|id\s*=\s*\"firebase-(?:basics|crashlytics|analytics)\"|"
    r"sourceRepo\s*=\s*\"firebase/agent-skills\"|Firebase (?:Basics|Crashlytics|Analytics)",
)
FIREBASE_TOKEN = re.compile(r"firebase")
ALLOWED_FIREBASE_PRESET_LINE = re.compile(
    r"firebase-tools|firebase-mcp|Firebase MCP|Firebase CLI|firebase login --no-localhost|"
    r"FIREBASE_TOOLS_VERSION|\"firebase-tools\"|runtimes/firebase|RUNTIMES_GUEST_ROOT/firebase|"
    r"firebase\.js|_find_cached_firebase_js|has_firebase_cached|firebase_cached_js|"
    r"hasFirebaseCached|firebaseCachedJs|findCachedFirebaseJs|buildFirebaseLoginCommand|"
    r"launchFirebaseLogin|onSignInFirebase|Sign in to Firebase|"
    r"/usr/local/bin/firebase|FIREBASE_WRAPPER_GUEST_PATH|buildFirebaseWrapperScript|"
    r"writeFirebaseWrapper|firebase --version|listOf\(\"firebase\", \"--version\"\)",
    re.IGNORECASE,
)

TEXT_SUFFIXES = {
    ".kt", ".java", ".xml", ".py", ".sh", ".kts", ".gradle", ".properties", ".json", ".txt", ".md"
}


def main() -> int:
    repo = pathlib.Path(__file__).resolve().parent.parent
    app_dir = repo / "app"
    violations: list[str] = []

    for path in sorted(app_dir.rglob("*")):
        if not path.is_file():
            continue
        if "build" in path.parts or ".gradle" in path.parts or "__pycache__" in path.parts:
            continue
        if path.suffix.lower() not in TEXT_SUFFIXES:
            continue
        rel = path.relative_to(repo).as_posix()
        try:
            text = path.read_text(encoding="utf-8")
        except UnicodeDecodeError:
            continue
        for lineno, line in enumerate(text.splitlines(), start=1):
            if ALWAYS_FORBIDDEN.search(line):
                if (
                    rel in SKILLS_CURATED_ALLOWLIST
                    and re.match(
                        r'^\s*(?:id\s*=\s*"firebase-(?:crashlytics|analytics)",|'
                        r'url\s*=\s*"https://github\.com/firebase/agent-skills/blob/main/skills/firebase-(?:crashlytics|analytics)/SKILL\.md")\s*$',
                        line,
                    )
                ):
                    continue
                violations.append(f"{rel}:{lineno}: forbidden backend/SDK/port token: {line.strip()[:120]}")
                continue
            if LISTENER_PATTERN.search(line) and rel not in DETECTOR_ALLOWLIST:
                if rel in LOCAL_UNIX_SOCKET_ALLOWLIST and LOCAL_UNIX_SOCKET_LINE.search(line) and "java.net" not in line:
                    continue
                violations.append(f"{rel}:{lineno}: forbidden listener pattern outside detector: {line.strip()[:120]}")
                continue
            if FIREBASE_TOKEN.search(line):
                if rel in FIREBASE_PRESET_ALLOWLIST and ALLOWED_FIREBASE_PRESET_LINE.search(line):
                    continue
                if rel in SKILLS_CURATED_ALLOWLIST and ALLOWED_SKILLS_CURATED_LINE.search(line):
                    continue
                violations.append(f"{rel}:{lineno}: forbidden firebase reference: {line.strip()[:120]}")

    if violations:
        print("FORBIDDEN PATTERN CHECK FAILED:", file=sys.stderr)
        for v in violations:
            print(f"  {v}", file=sys.stderr)
        return 1

    print("PASS: 0 forbidden backend/SDK/port matches in app/ (narrow stdio preset & detector allowlist verified).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
