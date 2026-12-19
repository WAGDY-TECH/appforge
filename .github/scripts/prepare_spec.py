#!/usr/bin/env python3
"""Prepare a spec file for the build-generated-app workflow.

Inputs arrive ONLY via environment variables (never interpolated into shell
commands), which prevents command injection through workflow_dispatch inputs:
  SPEC_JSON   - inline AppSpec JSON (takes precedence when non-empty)
  SPEC_PATH   - repo-relative path to a spec file (default example)
  BUILD_NAME  - human build name; sanitized to [A-Za-z0-9._-]

Writes ci/spec.json and exposes build_name as a step output when running
under GitHub Actions (GITHUB_OUTPUT). Exits non-zero on any invalid input.
"""
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path.cwd().resolve()
OUT_DIR = ROOT / "ci"
OUT_SPEC = OUT_DIR / "spec.json"


def fail(message: str) -> int:
    print(f"::error::{message}", file=sys.stderr)
    return 1


def main() -> int:
    spec_json = os.environ.get("SPEC_JSON", "").strip()
    spec_path = os.environ.get("SPEC_PATH", "").strip() or "spec-engine/examples/notes.spec.json"
    raw_name = os.environ.get("BUILD_NAME", "").strip() or "generated-app"

    # Sanitize build name: it ends up in artifact names and file paths.
    build_name = re.sub(r"[^A-Za-z0-9._-]+", "-", raw_name).strip("-.")[:64]
    if not build_name:
        return fail("build_name became empty after sanitization")

    OUT_DIR.mkdir(parents=True, exist_ok=True)

    if spec_json:
        try:
            spec = json.loads(spec_json)
        except json.JSONDecodeError as exc:
            return fail(f"spec_json input is not valid JSON: {exc}")
        if not isinstance(spec, dict):
            return fail("spec_json input must be a JSON object")
        OUT_SPEC.write_text(json.dumps(spec, ensure_ascii=False, indent=2), encoding="utf-8")
        source = "workflow input (spec_json)"
    else:
        # Path must stay inside the checked-out repository.
        candidate = (ROOT / spec_path).resolve()
        if ROOT not in candidate.parents and candidate != ROOT:
            return fail(f"spec_path escapes the repository: {spec_path}")
        if not candidate.is_file():
            return fail(f"spec_path not found: {spec_path}")
        try:
            json.loads(candidate.read_text(encoding="utf-8"))
        except json.JSONDecodeError as exc:
            return fail(f"spec file is not valid JSON: {exc}")
        OUT_SPEC.write_text(candidate.read_text(encoding="utf-8"), encoding="utf-8")
        source = f"repository file ({spec_path})"

    print(f"Spec prepared from {source} -> {OUT_SPEC.relative_to(ROOT)}")
    print(f"Build name: {build_name}")

    github_output = os.environ.get("GITHUB_OUTPUT")
    if github_output:
        with open(github_output, "a", encoding="utf-8") as fh:
            fh.write(f"build_name={build_name}\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
