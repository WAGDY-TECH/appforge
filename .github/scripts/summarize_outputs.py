#!/usr/bin/env python3
"""Append a size + SHA-256 table for build outputs to the job summary.

Usage: summarize_outputs.py <title> <file-or-glob> [...]
Writes Markdown to $GITHUB_STEP_SUMMARY when set, otherwise to stdout.
Missing patterns are reported in the table instead of failing silently;
exit code is non-zero only when NO file matched at all.
"""
import glob
import hashlib
import os
import sys
from pathlib import Path


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> int:
    if len(sys.argv) < 3:
        print("usage: summarize_outputs.py <title> <pattern> [...]", file=sys.stderr)
        return 2
    title, patterns = sys.argv[1], sys.argv[2:]

    files: list[Path] = []
    missing: list[str] = []
    for pattern in patterns:
        matched = sorted(Path(p) for p in glob.glob(pattern, recursive=True) if Path(p).is_file())
        if matched:
            files.extend(matched)
        else:
            missing.append(pattern)

    lines = [f"## {title}", "", "| File | Size (bytes) | SHA-256 |", "|---|---:|---|"]
    for path in files:
        lines.append(f"| `{path}` | {path.stat().st_size:,} | `{sha256(path)}` |")
    for pattern in missing:
        lines.append(f"| `{pattern}` | — | not produced |")
    lines.append("")

    text = "\n".join(lines)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as fh:
            fh.write(text + "\n")
    print(text)
    return 0 if files else 1


if __name__ == "__main__":
    raise SystemExit(main())
