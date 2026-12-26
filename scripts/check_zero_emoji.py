#!/usr/bin/env python3
"""Fail if any emoji characters appear in source, resource, or script files."""

from __future__ import annotations

import pathlib
import sys

SCAN_ROOTS = ("app", "scripts", ".github")
ALLOWED_EXTENSIONS = {
    ".kt",
    ".java",
    ".xml",
    ".py",
    ".sh",
    ".kts",
    ".gradle",
    ".properties",
    ".json",
    ".yml",
    ".yaml",
    ".txt",
}

# Unicode ranges covering pictographs, emoticons, symbols, flags, and variation selectors
EMOJI_RANGES = (
    (0x1F000, 0x1FAFF),
    (0x2600, 0x26FF),
    (0x2700, 0x27BF),
    (0xFE00, 0xFE0F),
    (0x200D, 0x200D),
    (0x2B50, 0x2B55),
    (0x231A, 0x231B),
    (0x23E9, 0x23F3),
    (0x23F8, 0x23FA),
    (0x25AA, 0x25AB),
    (0x25B6, 0x25B6),
    (0x25C0, 0x25C0),
    (0x25FB, 0x25FE),
    (0x3030, 0x3030),
    (0x303D, 0x303D),
    (0x3297, 0x3297),
    (0x3299, 0x3299),
)


def is_emoji(ch: str) -> bool:
    cp = ord(ch)
    for lo, hi in EMOJI_RANGES:
        if lo <= cp <= hi:
            return True
    return False


def main() -> int:
    repo_root = pathlib.Path(__file__).resolve().parent.parent
    violations: list[str] = []

    for root_name in SCAN_ROOTS:
        root_dir = repo_root / root_name
        if not root_dir.exists():
            continue
        for path in sorted(root_dir.rglob("*")):
            if not path.is_file():
                continue
            if "build" in path.parts or ".gradle" in path.parts:
                continue
            if path.suffix.lower() not in ALLOWED_EXTENSIONS:
                continue
            try:
                text = path.read_text(encoding="utf-8")
            except UnicodeDecodeError:
                continue
            for line_no, line in enumerate(text.splitlines(), start=1):
                for col_no, ch in enumerate(line, start=1):
                    if is_emoji(ch):
                        rel = path.relative_to(repo_root)
                        violations.append(f"{rel}:{line_no}:{col_no}: U+{ord(ch):04X}")

    if violations:
        print("ZERO-EMOJI CHECK FAILED:", file=sys.stderr)
        for v in violations:
            print(f"  {v}", file=sys.stderr)
        return 1

    print("ZERO-EMOJI CHECK PASSED: 0 emojis found.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
