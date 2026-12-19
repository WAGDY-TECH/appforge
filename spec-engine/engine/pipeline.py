#!/usr/bin/env python3
"""AppForge verification loop: validate -> generate -> build -> auto-fix -> APK.

Auto-fix rules are pattern-based on the real Gradle log. At most 3 build
attempts; every attempt log is kept under <out>/../build-logs/.
An APK is reported only when the build actually produced one.
"""
import hashlib
import json
import os
import re
import secrets
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from validate import validate_spec  # noqa: E402
from generate import generate, UnsupportedSpec  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]          # ~/workspace/appforge
TOOLS = ROOT / "tools"
MAX_ATTEMPTS = 3


def ensure_signing(env):
    """Create a prototype release keystore outside the generated code."""
    signing_dir = TOOLS / "signing"
    signing_dir.mkdir(parents=True, exist_ok=True)
    env_file = signing_dir / "signing.env"
    keystore = signing_dir / "appforge-release.keystore"
    if not env_file.exists():
        password = secrets.token_urlsafe(24)
        env_file.write_text(
            f"APPFORGE_KEYSTORE_PATH={keystore}\n"
            f"APPFORGE_KEYSTORE_PASSWORD={password}\n"
            f"APPFORGE_KEY_ALIAS=appforge\n"
            f"APPFORGE_KEY_PASSWORD={password}\n",
            encoding="utf-8",
        )
        env_file.chmod(0o600)
    values = dict(
        line.split("=", 1)
        for line in env_file.read_text(encoding="utf-8").splitlines() if "=" in line
    )
    if not keystore.exists():
        keytool = TOOLS / "jdk17/bin/keytool"
        subprocess.run(
            [str(keytool), "-genkeypair", "-v", "-keystore", str(keystore),
             "-alias", values["APPFORGE_KEY_ALIAS"], "-keyalg", "RSA",
             "-keysize", "2048", "-validity", "10000",
             "-storepass", values["APPFORGE_KEYSTORE_PASSWORD"],
             "-keypass", values["APPFORGE_KEY_PASSWORD"],
             "-dname", "CN=AppForge Prototype, O=AppForge, C=SA"],
            check=True, capture_output=True, text=True,
        )
        keystore.chmod(0o600)
    env.update(values)


def analyze_and_fix(log, project_dir):
    """Return description of applied fix, or None if no known fix."""
    if "SDK location not found" in log:
        sdk = TOOLS / "android-sdk"
        (project_dir / "local.properties").write_text(
            f"sdk.dir={sdk}\n", encoding="utf-8")
        return "كتبت local.properties بمسار SDK"
    if "license" in log.lower() and ("not accepted" in log or "Failed to install" in log):
        licenses = TOOLS / "android-sdk/licenses"
        licenses.mkdir(parents=True, exist_ok=True)
        (licenses / "android-sdk-license").write_text(
            "\n8933bad161af4178b1185d1a37fbf41ea5269c55\n"
            "d56f5187479451eabf01fb78af6dfcb131a6481e\n"
            "24333f8a63b6825ea9c5514f83c2829b004d1fee\n", encoding="utf-8")
        return "كتبت ملفات قبول تراخيص SDK"
    if "OutOfMemoryError" in log or "GC overhead limit exceeded" in log:
        props = project_dir / "gradle.properties"
        text = props.read_text(encoding="utf-8")
        text = re.sub(r"-Xmx\d+m", "-Xmx512m", text)
        if "kotlin.daemon.jvm.options" not in text:
            text += "kotlin.daemon.jvm.options=-Xmx384m\n"
        props.write_text(text, encoding="utf-8")
        return "خفّضت ذاكرة Gradle/Kotlin بعد OutOfMemoryError"
    if re.search(r"Could not (resolve|GET|HEAD)|Connection (reset|timed out)|Read timed out", log):
        return "فشل شبكة عابر محتمل — إعادة المحاولة دون تغيير"
    if "Could not dispatch a message to the daemon" in log or \
            "Could not receive a message from the daemon" in log:
        # Sandbox intercepts inter-process localhost TCP; Gradle 9 always
        # forks a daemon, so Gradle cannot run here at all. Fall back to
        # the manual toolchain build with the same pinned versions.
        return "FALLBACK_MANUAL"
    return None


def run_pipeline(spec_path, out_dir, tasks=("assembleRelease", "testReleaseUnitTest")):
    spec = json.loads(Path(spec_path).read_text(encoding="utf-8"))
    errors = validate_spec(spec)
    if errors:
        return {"ok": False, "stage": "validate", "errors": errors}
    try:
        written = generate(spec, out_dir)
    except UnsupportedSpec as exc:
        return {"ok": False, "stage": "generate", "errors": [str(exc)]}
    project = Path(out_dir)
    (project / "local.properties").write_text(
        f"sdk.dir={TOOLS / 'android-sdk'}\n", encoding="utf-8")

    env = dict(os.environ)
    env["JAVA_HOME"] = str(TOOLS / "jdk17")
    env["ANDROID_HOME"] = str(TOOLS / "android-sdk")
    env["ANDROID_SDK_ROOT"] = str(TOOLS / "android-sdk")
    env["GRADLE_USER_HOME"] = str(TOOLS / "gradle-home")
    ensure_signing(env)

    gradle_home = TOOLS / "gradle-home"
    gradle_home.mkdir(parents=True, exist_ok=True)
    proxy_props = gradle_home / "gradle.properties"
    if not proxy_props.exists() and os.environ.get("https_proxy"):
        proxy_props.write_text(
            "systemProp.http.proxyHost=hatch-egress-proxy\n"
            "systemProp.http.proxyPort=3128\n"
            "systemProp.https.proxyHost=hatch-egress-proxy\n"
            "systemProp.https.proxyPort=3128\n", encoding="utf-8")

    gradle = TOOLS / "gradle-9.6.0/bin/gradle"
    # Materialize the wrapper so the generated project builds standalone.
    subprocess.run([str(gradle), "wrapper", "--gradle-version", "9.6.0",
                    "--no-daemon", "-q"], cwd=project, env=env,
                   capture_output=True, text=True)

    logs_dir = project.parent / "build-logs"
    logs_dir.mkdir(parents=True, exist_ok=True)
    attempts = []
    for attempt in range(1, MAX_ATTEMPTS + 1):
        proc = subprocess.run(
            [str(gradle), *tasks, "--no-daemon", "--max-workers=1",
             "--console=plain"],
            cwd=project, env=env, capture_output=True, text=True)
        log = proc.stdout + "\n" + proc.stderr
        (logs_dir / f"attempt-{attempt}.log").write_text(log, encoding="utf-8")
        record = {"attempt": attempt, "exitCode": proc.returncode}
        attempts.append(record)
        if proc.returncode == 0:
            apk = project / "app/build/outputs/apk/release/app-release.apk"
            result = {"ok": apk.exists(), "stage": "build",
                      "filesGenerated": len(written), "attempts": attempts}
            if apk.exists():
                result["apk"] = str(apk)
                result["apkSizeBytes"] = apk.stat().st_size
                result["apkSha256"] = hashlib.sha256(apk.read_bytes()).hexdigest()
            return result
        fix = analyze_and_fix(log, project)
        record["autoFix"] = fix
        if fix == "FALLBACK_MANUAL":
            record["autoFix"] = ("Gradle daemon محجوب في هذه البيئة "
                                 "(TCP محلي معترض) — بناء يدوي بنفس الإصدارات")
            from manual_build import manual_build
            result = manual_build(project, project.parent / "manual-build")
            result["stage"] = "build-manual-fallback"
            result["filesGenerated"] = len(written)
            result["attempts"] = attempts
            return result
        if fix is None:
            record["autoFix"] = "لا إصلاح معروف لهذا الخطأ"
            break
    return {"ok": False, "stage": "build", "attempts": attempts,
            "logsDir": str(logs_dir)}


def main(argv):
    if len(argv) != 3:
        print("الاستخدام: pipeline.py <spec.json> <output-dir>", file=sys.stderr)
        return 2
    result = run_pipeline(argv[1], argv[2])
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
