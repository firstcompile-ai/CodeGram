#!/usr/bin/env python3
"""Safely update CodeGram release version labels in README.md and docs/assets/*.svg.

Only replaces explicit CodeGram version slots (never third-party versions such as
terminal-emulator:v0.118.3), validates XML well-formedness for every touched SVG,
and fails if any Unicode emoji characters are present.
"""

from __future__ import annotations

import argparse
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

TAG_RE = re.compile(r"^v\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?$")
SEMVER_PAT = r"v\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?"

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import check_zero_emoji  # noqa: E402


def apply_slot_replacements(
    text: str,
    rules: list[tuple[re.Pattern[str], str]],
) -> tuple[str, int]:
    total = 0
    out = text
    for pattern, repl in rules:
        out, count = pattern.subn(repl, out)
        total += count
    return out, total


def assert_zero_emoji(path: pathlib.Path, text: str) -> None:
    for ln, line in enumerate(text.splitlines(), start=1):
        for cn, ch in enumerate(line, start=1):
            if check_zero_emoji.is_emoji(ch):
                raise ValueError(f"Emoji detected in {path}:{ln}:{cn}: U+{ord(ch):04X}")


def sync_docs(
    repo_root: pathlib.Path,
    tag: str,
    sha256: str | None = None,
    size_bytes: int | None = None,
) -> list[str]:
    if not TAG_RE.match(tag):
        raise ValueError(f"Invalid release tag format: {tag!r} (expected e.g. v2.0.1)")

    svg_targets: list[tuple[str, list[tuple[re.Pattern[str], str]]]] = [
        (
            "docs/assets/codegram-banner.svg",
            [
                (re.compile(rf'(aria-label="CodeGram ){SEMVER_PAT}'), rf"\g<1>{tag}"),
                (re.compile(rf"(>CodeGram-){SEMVER_PAT}(\.apk</text>)"), rf"\g<1>{tag}\g<2>"),
                (re.compile(rf"(>){SEMVER_PAT}(</text>)"), rf"\g<1>{tag}\g<2>"),
            ],
        ),
        (
            "docs/assets/hero.svg",
            [
                (re.compile(rf'(aria-label="CodeGram ){SEMVER_PAT}'), rf"\g<1>{tag}"),
                (re.compile(rf"(>CodeGram-){SEMVER_PAT}(\.apk</text>)"), rf"\g<1>{tag}\g<2>"),
                (re.compile(rf"(>){SEMVER_PAT}(</text>)"), rf"\g<1>{tag}\g<2>"),
            ],
        ),
        (
            "docs/assets/badge-release.svg",
            [
                (re.compile(rf'(aria-label="Release ){SEMVER_PAT}(")'), rf"\g<1>{tag}\g<2>"),
                (re.compile(rf"(>){SEMVER_PAT}(</text>)"), rf"\g<1>{tag}\g<2>"),
            ],
        ),
        (
            "docs/assets/cta-download.svg",
            [
                (re.compile(rf'(aria-label="Download Latest APK ){SEMVER_PAT}(")'), rf"\g<1>{tag}\g<2>"),
                (re.compile(rf"(>){SEMVER_PAT}(</text>)"), rf"\g<1>{tag}\g<2>"),
            ],
        ),
        (
            "docs/assets/highlights.svg",
            [
                (re.compile(rf"(>){SEMVER_PAT}(  ARM64</text>)"), rf"\g<1>{tag}\g<2>"),
            ],
        ),
    ]

    readme_rules: list[tuple[re.Pattern[str], str]] = [
        (re.compile(rf'(alt="CodeGram ){SEMVER_PAT}'), rf"\g<1>{tag}"),
        (re.compile(rf"(/releases/tag/){SEMVER_PAT}"), rf"\g<1>{tag}"),
        (re.compile(rf'(alt="Release ){SEMVER_PAT}(")'), rf"\g<1>{tag}\g<2>"),
        (re.compile(rf'(alt="Download Latest APK ){SEMVER_PAT}(")'), rf"\g<1>{tag}\g<2>"),
        (re.compile(rf"(`CodeGram-){SEMVER_PAT}(\.apk`)"), rf"\g<1>{tag}\g<2>"),
        (re.compile(rf"(\*\*`){SEMVER_PAT}(` checksum)"), rf"\g<1>{tag}\g<2>"),
    ]
    if size_bytes is not None and size_bytes > 0:
        size_mib = f"{size_bytes / (1024 * 1024):.2f} MiB"
        readme_rules.append(
            (re.compile(r"(checksum \(`)\d+\.\d+ MiB(`\):\*\*)"), rf"\g<1>{size_mib}\g<2>")
        )
    if sha256:
        if not re.fullmatch(r"[0-9a-fA-F]{64}", sha256):
            raise ValueError(f"Invalid SHA-256 hex digest: {sha256!r}")
        readme_rules.append(
            (
                re.compile(r"(\*\*`v\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?` checksum \(`[^`]+`\):\*\*\n`)[0-9a-fA-F]{64}(`)"),
                rf"\g<1>{sha256.lower()}\g<2>",
            )
        )

    changed: list[str] = []

    for rel, rules in svg_targets:
        path = repo_root / rel
        if not path.is_file():
            continue
        original = path.read_text(encoding="utf-8")
        updated, count = apply_slot_replacements(original, rules)
        assert_zero_emoji(path, updated)
        ET.fromstring(updated)
        if count > 0 and updated != original:
            path.write_text(updated, encoding="utf-8")
            changed.append(rel)

    readme_path = repo_root / "README.md"
    if readme_path.is_file():
        original = readme_path.read_text(encoding="utf-8")
        updated, count = apply_slot_replacements(original, readme_rules)
        assert_zero_emoji(readme_path, updated)
        if count > 0 and updated != original:
            readme_path.write_text(updated, encoding="utf-8")
            changed.append("README.md")

    return changed


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync CodeGram release tag into README and local SVGs.")
    parser.add_argument("tag", help="Release tag, e.g. v2.0.1")
    parser.add_argument("--repo-root", default=str(pathlib.Path(__file__).resolve().parent.parent))
    parser.add_argument("--sha256", default=None, help="Optional 64-char SHA-256 hex digest for README.")
    parser.add_argument("--size-bytes", type=int, default=None, help="Optional APK size in bytes for README.")
    args = parser.parse_args()

    changed = sync_docs(
        repo_root=pathlib.Path(args.repo_root),
        tag=args.tag.strip(),
        sha256=args.sha256.strip() if args.sha256 else None,
        size_bytes=args.size_bytes,
    )
    if changed:
        print("UPDATED:", ", ".join(changed))
    else:
        print("NO CHANGES NEEDED")
    return 0


if __name__ == "__main__":
    sys.exit(main())
