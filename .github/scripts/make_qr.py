#!/usr/bin/env python3
"""Generate a QR code PNG for a URL taken from the environment.

Usage: QR_URL=https://... python3 make_qr.py <output.png>
The URL comes from the environment, never from shell interpolation.
Requires: segno (pure Python, no Pillow needed).
"""
import os
import sys
from pathlib import Path

import segno


def main() -> int:
    if len(sys.argv) != 2:
        print("usage: make_qr.py <output.png>", file=sys.stderr)
        return 2
    url = os.environ.get("QR_URL", "").strip()
    if not url.startswith("https://"):
        print("::error::QR_URL must be an https:// URL", file=sys.stderr)
        return 1
    out = Path(sys.argv[1])
    out.parent.mkdir(parents=True, exist_ok=True)
    segno.make(url, error="m").save(str(out), scale=10, border=2)
    print(f"QR written: {out} ({out.stat().st_size} bytes) -> {url}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
