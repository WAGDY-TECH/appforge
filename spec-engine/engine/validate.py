#!/usr/bin/env python3
"""AppForge AppSpec validator: JSON Schema + semantic rules.

This is the CI/prototype engine (Python). In stage 5 the same schema and
rules are ported to the planned Kotlin/JVM spec-engine module; the schema
file and this rule list are the shared contract.
"""
import json
import re
import sys
from pathlib import Path

from jsonschema import Draft202012Validator

ENGINE_DIR = Path(__file__).resolve().parent
SCHEMA_PATH = ENGINE_DIR.parent / "schema" / "app-spec.schema.json"

ALLOWED_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.CAMERA",
    "android.permission.READ_MEDIA_IMAGES",
}
# Kotlin/Java reserved words that must not appear as package segments.
RESERVED = {
    "abstract", "actual", "as", "assert", "boolean", "break", "byte", "case",
    "catch", "char", "class", "const", "continue", "data", "default", "do",
    "double", "else", "enum", "expect", "false", "final", "finally", "float",
    "for", "fun", "goto", "if", "implements", "import", "in", "instanceof",
    "int", "interface", "internal", "is", "it", "long", "native", "new",
    "null", "object", "package", "private", "protected", "public", "return",
    "sealed", "short", "static", "super", "switch", "this", "throw", "throws",
    "transient", "true", "try", "typealias", "typeof", "val", "var", "void",
    "volatile", "when", "while",
}
PACKAGE_RE = re.compile(r"^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$")


def _duplicates(values):
    seen, dup = set(), set()
    for v in values:
        (dup if v in seen else seen).add(v)
    return sorted(dup)


def semantic_errors(spec):
    errors = []
    app = spec.get("app", {})

    package_id = app.get("packageId", "")
    if not PACKAGE_RE.match(package_id):
        errors.append(f"packageId غير صالح: {package_id!r}")
    else:
        bad = [s for s in package_id.split(".") if s in RESERVED]
        if bad:
            errors.append(f"packageId يحتوي كلمات محجوزة: {bad}")

    for perm in spec.get("permissions", []):
        if perm not in ALLOWED_PERMISSIONS:
            errors.append(f"صلاحية غير مسموحة: {perm}")

    entities = spec.get("data", {}).get("entities", [])
    entity_ids = [e["id"] for e in entities]
    for d in _duplicates(entity_ids):
        errors.append(f"معرّف كيان مكرر: {d}")
    fields_by_entity = {}
    for entity in entities:
        field_ids = [f["id"] for f in entity["fields"]]
        fields_by_entity[entity["id"]] = set(field_ids)
        for d in _duplicates(field_ids):
            errors.append(f"معرّف حقل مكرر في {entity['id']}: {d}")
        pks = [f for f in entity["fields"] if f["primaryKey"]]
        if len(pks) != 1:
            errors.append(
                f"الكيان {entity['id']} يجب أن يملك مفتاحًا أساسيًا واحدًا بالضبط، وجد {len(pks)}"
            )
        elif pks[0]["type"] != "integer":
            errors.append(f"المفتاح الأساسي في {entity['id']} يجب أن يكون integer")
        for f in entity["fields"]:
            if f["searchable"] and f["type"] != "string":
                errors.append(
                    f"الحقل القابل للبحث {entity['id']}.{f['id']} يجب أن يكون string"
                )

    screens = spec.get("screens", [])
    screen_ids = [s["id"] for s in screens]
    for d in _duplicates(screen_ids):
        errors.append(f"معرّف شاشة مكرر: {d}")
    screen_set = set(screen_ids)

    component_ids = []
    for screen in screens:
        entity_id = screen.get("entity")
        if entity_id is not None and entity_id not in fields_by_entity:
            errors.append(f"الشاشة {screen['id']} تشير إلى كيان غير موجود: {entity_id}")
        for comp in screen["components"]:
            component_ids.append(comp["id"])
            if not comp["label"].strip() or len(comp["label"]) > 80:
                errors.append(f"نص مكوّن غير صالح: {comp['id']}")
            field = comp.get("field")
            if field is not None:
                if entity_id is None:
                    errors.append(
                        f"المكوّن {comp['id']} يشير إلى حقل {field} لكن شاشته بلا كيان"
                    )
                elif field not in fields_by_entity.get(entity_id, set()):
                    errors.append(
                        f"المكوّن {comp['id']} يشير إلى حقل غير موجود: {entity_id}.{field}"
                    )
            action = comp.get("action", {})
            if action.get("type") in ("navigate", "create"):
                target = action.get("target")
                if not target:
                    errors.append(f"المكوّن {comp['id']}: إجراء تنقّل بلا هدف")
                elif target not in screen_set:
                    errors.append(
                        f"المكوّن {comp['id']} يتنقّل إلى شاشة غير موجودة: {target}"
                    )
    for d in _duplicates(component_ids):
        errors.append(f"معرّف مكوّن مكرر: {d}")

    nav = spec.get("navigation", {})
    if nav.get("startScreen") not in screen_set:
        errors.append(f"شاشة البداية غير موجودة: {nav.get('startScreen')}")
    for route in nav.get("routes", []):
        for key in ("from", "to"):
            if route[key] not in screen_set:
                errors.append(f"مسار تنقّل {key} إلى شاشة غير موجودة: {route[key]}")
    return errors


def validate_spec(spec):
    """Return list of error strings; empty means valid."""
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    validator = Draft202012Validator(schema)
    errors = []
    for err in sorted(validator.iter_errors(spec), key=lambda e: list(e.path)):
        path = ".".join(str(p) for p in err.path) or "(الجذر)"
        errors.append(f"Schema [{path}]: {err.message}")
    if errors:
        return errors
    return semantic_errors(spec)


def main(argv):
    if len(argv) != 2:
        print("الاستخدام: validate.py <spec.json>", file=sys.stderr)
        return 2
    spec = json.loads(Path(argv[1]).read_text(encoding="utf-8"))
    errors = validate_spec(spec)
    if errors:
        print(f"مواصفة مرفوضة ({len(errors)} خطأ):")
        for e in errors:
            print(f"  - {e}")
        return 1
    print("مواصفة صالحة ✓ (Schema + قواعد دلالية)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
