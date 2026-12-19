#!/usr/bin/env python3
"""Positive + negative tests for the AppForge spec engine."""
import copy
import json
import sys
import tempfile
import unittest
from pathlib import Path

ENGINE = Path(__file__).resolve().parent.parent / "engine"
sys.path.insert(0, str(ENGINE))
from validate import validate_spec  # noqa: E402
from generate import generate, UnsupportedSpec  # noqa: E402

EXAMPLE = Path(__file__).resolve().parent.parent / "examples" / "notes.spec.json"


def load():
    return json.loads(EXAMPLE.read_text(encoding="utf-8"))


class ValidateTest(unittest.TestCase):
    def test_notes_example_is_valid(self):
        self.assertEqual(validate_spec(load()), [])

    def test_unknown_field_rejected(self):
        spec = load(); spec["surprise"] = True
        self.assertTrue(validate_spec(spec))

    def test_disallowed_permission_rejected(self):
        spec = load(); spec["permissions"] = ["android.permission.READ_SMS"]
        self.assertTrue(any("READ_SMS" in e or "Schema" in e for e in validate_spec(spec)))

    def test_bad_package_id_rejected(self):
        spec = load(); spec["app"]["packageId"] = "Com.Bad Package"
        self.assertTrue(validate_spec(spec))

    def test_reserved_package_segment_rejected(self):
        spec = load(); spec["app"]["packageId"] = "com.class.notes"
        self.assertTrue(any("محجوزة" in e for e in validate_spec(spec)))

    def test_missing_start_screen_rejected(self):
        spec = load(); spec["navigation"]["startScreen"] = "ghost"
        self.assertTrue(any("البداية" in e for e in validate_spec(spec)))

    def test_navigation_to_missing_screen_rejected(self):
        spec = load(); spec["navigation"]["routes"][0]["to"] = "ghost"
        self.assertTrue(validate_spec(spec))

    def test_duplicate_screen_id_rejected(self):
        spec = load(); spec["screens"][1]["id"] = spec["screens"][0]["id"]
        self.assertTrue(validate_spec(spec))

    def test_component_unknown_field_rejected(self):
        spec = load(); spec["screens"][1]["components"][0]["field"] = "ghost"
        self.assertTrue(any("حقل غير موجود" in e for e in validate_spec(spec)))

    def test_two_primary_keys_rejected(self):
        spec = load(); spec["data"]["entities"][0]["fields"][1]["primaryKey"] = True
        self.assertTrue(any("مفتاحًا أساسيًا" in e for e in validate_spec(spec)))

    def test_bad_color_rejected(self):
        spec = load(); spec["app"]["theme"]["primaryColor"] = "orange"
        self.assertTrue(validate_spec(spec))


class GenerateTest(unittest.TestCase):
    def test_generates_complete_project(self):
        with tempfile.TemporaryDirectory() as tmp:
            written = generate(load(), Path(tmp) / "notes-app")
            for expected in [
                "settings.gradle.kts", "app/build.gradle.kts",
                "app/src/main/AndroidManifest.xml",
                "app/src/main/java/com/appforge/generated/notes/MainActivity.kt",
                "app/src/main/java/com/appforge/generated/notes/Data.kt",
                "app/src/main/java/com/appforge/generated/notes/MainViewModel.kt",
            ]:
                self.assertIn(expected, written)
            manifest = (Path(tmp) / "notes-app/app/src/main/AndroidManifest.xml").read_text()
            self.assertNotIn("uses-permission", manifest)
            build = (Path(tmp) / "notes-app/app/build.gradle.kts").read_text()
            self.assertIn("APPFORGE_KEYSTORE_PATH", build)
            self.assertNotIn("storePassword = \"", build)

    def test_invalid_spec_not_generated(self):
        spec = load(); spec["navigation"]["startScreen"] = "ghost"
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(UnsupportedSpec):
                generate(spec, Path(tmp) / "x")


if __name__ == "__main__":
    unittest.main(verbosity=2)
