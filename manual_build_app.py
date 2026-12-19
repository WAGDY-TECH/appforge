#!/usr/bin/env python3
"""Manual (non-Gradle) build of the AppForge app itself, stage 5.

Same environmental constraint as stage 4: Gradle's daemon cannot run in
this sandbox (localhost TCP interception), so this script proves the app
sources compile, pass unit tests, and package into a signed APK using the
same pinned versions and official toolchain pieces:
Python POM resolver -> KSP (Room + Hilt) -> aapt2 -> kotlinc
(+ Compose + serialization compiler plugins) -> JUnit -> d8 -> sign.
The Gradle build files in the repo root are the real build for CI/devices.
"""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from pipeline import ensure_signing  # noqa: E402
from resolver import Resolver  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "tools"
SDK = TOOLS / "android-sdk"
JAVA = TOOLS / "jdk17/bin/java"
V = {
    "kotlin": "2.5.0", "ksp": "2.3.15", "composeBom": "2026.12.00",
    "activityCompose": "1.13.0", "lifecycle": "2.11.1", "room": "2.8.5",
    "coroutines": "1.11.0", "hilt": "2.61", "androidxHilt": "1.4.0",
    "retrofit": "3.0.0", "serialization": "1.13.0", "datastore": "1.3.0",
    "navigation": "2.10.2", "coreKtx": "1.20.0", "zxing": "3.5.4",
    "compileSdk": 37, "targetSdk": 37, "minSdk": 26,
}


def roots():
    def r(group, artifact, version=None, typ="jar"):
        d = {"group": group, "artifact": artifact, "type": typ}
        if version:
            d["version"] = version
        return d
    return [
        r("androidx.core", "core-ktx", V["coreKtx"], "aar"),
        r("androidx.activity", "activity-compose", V["activityCompose"], "aar"),
        r("androidx.compose.ui", "ui", typ="aar"),
        r("androidx.compose.ui", "ui-graphics", typ="aar"),
        r("androidx.compose.material3", "material3", typ="aar"),
        r("androidx.lifecycle", "lifecycle-viewmodel-compose", V["lifecycle"], "aar"),
        r("androidx.lifecycle", "lifecycle-runtime-compose", V["lifecycle"], "aar"),
        r("androidx.navigation", "navigation-compose", V["navigation"], "aar"),
        r("com.google.dagger", "hilt-android", V["hilt"], "aar"),
        r("com.google.dagger", "hilt-compiler", V["hilt"]),
        r("androidx.hilt", "hilt-lifecycle-viewmodel-compose", V["androidxHilt"], "aar"),
        r("androidx.room", "room-runtime", V["room"], "aar"),
        r("androidx.room", "room-ktx", V["room"], "aar"),
        r("androidx.room", "room-compiler", V["room"]),
        r("com.squareup.retrofit2", "retrofit", V["retrofit"]),
        r("com.squareup.retrofit2", "converter-kotlinx-serialization", V["retrofit"]),
        r("org.jetbrains.kotlinx", "kotlinx-serialization-json", V["serialization"]),
        r("org.jetbrains.kotlinx", "kotlinx-coroutines-android", V["coroutines"]),
        r("org.jetbrains.kotlinx", "kotlinx-coroutines-test", V["coroutines"]),
        r("androidx.datastore", "datastore-preferences", V["datastore"], "aar"),
        r("com.google.zxing", "core", V["zxing"]),
        r("org.jetbrains.kotlin", "kotlin-stdlib", V["kotlin"]),
        r("org.jetbrains.kotlin", "kotlin-reflect", V["kotlin"]),
        r("org.jetbrains.kotlin", "kotlin-compiler-embeddable", V["kotlin"]),
        r("org.jetbrains.kotlin", "kotlin-compose-compiler-plugin-embeddable", V["kotlin"]),
        r("org.jetbrains.kotlin", "kotlin-serialization-compiler-plugin-embeddable", V["kotlin"]),
        r("com.google.devtools.ksp", "symbol-processing-aa-embeddable", V["ksp"]),
        r("com.google.devtools.ksp", "symbol-processing-api", V["ksp"]),
        r("junit", "junit", "4.13.2"),
    ]


def run(cmd, env=None, log_name=None, logs=None):
    shown = [re.sub(r"pass:.*", "pass:***", str(c)) for c in cmd]
    print("+", " ".join(c[:160] for c in shown))
    proc = subprocess.run([str(c) for c in cmd], env=env,
                          capture_output=True, text=True)
    out = proc.stdout + proc.stderr
    if logs is not None and log_name:
        (logs / log_name).write_text(out, encoding="utf-8")
    if proc.returncode != 0:
        print(out[-6000:])
        raise SystemExit(f"فشلت الخطوة ({log_name or cmd[0]}): exit={proc.returncode}")
    return out


def build(work_dir):
    work = Path(work_dir).resolve()
    if work.exists():
        shutil.rmtree(work)
    (work / "logs").mkdir(parents=True)
    logs = work / "logs"
    env = dict(os.environ)
    env["JAVA_HOME"] = str(TOOLS / "jdk17")
    env["PATH"] = str(TOOLS / "jdk17/bin") + os.pathsep + env.get("PATH", "")
    ensure_signing(env)

    resolver = Resolver(TOOLS / "m2-repo")
    managed = resolver.bom_managed("androidx.compose", "compose-bom", V["composeBom"])
    dep_files = resolver.resolve(roots(), managed)
    (logs / "01-resolve.log").write_text(
        "\n".join(str(p) for p in dep_files), encoding="utf-8")
    print(f"dependencies resolved: {len(dep_files)} files")

    classes_jars, res_dirs, lib_packages = [], [], []
    extract = work / "aar"
    for dep in dep_files:
        if dep.suffix == ".aar":
            dest = extract / dep.stem
            with zipfile.ZipFile(dep) as zf:
                zf.extractall(dest)
            if (dest / "classes.jar").exists():
                classes_jars.append(dest / "classes.jar")
            if (dest / "res").is_dir() and any((dest / "res").rglob("*")):
                res_dirs.append(dest / "res")
            manifest = dest / "AndroidManifest.xml"
            if manifest.exists():
                m = re.search(r'package="([^"]+)"', manifest.read_text(errors="ignore"))
                if m:
                    lib_packages.append(m.group(1))
        elif dep.suffix == ".jar":
            classes_jars.append(dep)
    tool_markers = ("kotlin-compiler-embeddable",
                    "kotlin-compose-compiler-plugin-embeddable",
                    "kotlin-serialization-compiler-plugin-embeddable",
                    "symbol-processing")
    tool_jars = [d for d in dep_files if any(k in d.name for k in tool_markers)]
    runtime_jars = [j for j in classes_jars if j not in tool_jars]
    android_jar = SDK / f"platforms/android-{V['compileSdk']}/android.jar"
    compile_cp = [android_jar] + runtime_jars
    cp = os.pathsep.join(str(p) for p in compile_cp)
    print(f"runtime jars: {len(runtime_jars)}, res dirs: {len(res_dirs)}, "
          f"lib packages: {len(set(lib_packages))}")

    # The Hilt Gradle plugin normally rewrites @HiltAndroidApp/@AndroidEntryPoint
    # to carry their base class and makes the app classes extend the generated
    # Hilt_* classes. Without Gradle we apply exactly that transform to a copy
    # of the sources; the repo sources stay canonical for the Gradle build.
    patched = work / "src"
    shutil.copytree(ROOT / "app/src/main/java", patched / "app")
    shutil.copytree(ROOT / "spec-engine/src/main/kotlin", patched / "spec")
    app_kt = patched / "app/com/appforge/AppForgeApp.kt"
    app_kt.write_text(
        "package com.appforge\n\n"
        "import android.app.Application\n"
        "import dagger.hilt.android.HiltAndroidApp\n\n"
        "@HiltAndroidApp(Application::class)\n"
        "class AppForgeApp : Hilt_AppForgeApp()\n", encoding="utf-8")
    main_kt = patched / "app/com/appforge/MainActivity.kt"
    main_text = main_kt.read_text(encoding="utf-8")
    main_text = main_text.replace(
        "@AndroidEntryPoint\nclass MainActivity : ComponentActivity()",
        "@AndroidEntryPoint(ComponentActivity::class)\n"
        "class MainActivity : Hilt_MainActivity()")
    main_kt.write_text(main_text, encoding="utf-8")
    src_roots = [patched / "app", patched / "spec"]
    kotlin_sources = sorted(p for root in src_roots for p in root.rglob("*.kt"))
    print(f"app kotlin sources: {len(kotlin_sources)}")

    # KSP: Room + Hilt code generation (processors discovered on classpath).
    ksp_out = work / "ksp"
    for sub in ("classes", "kotlin", "java", "resources", "caches"):
        (ksp_out / sub).mkdir(parents=True, exist_ok=True)
    ksp_cp = os.pathsep.join(str(p) for p in tool_jars + runtime_jars)
    run([JAVA, "-Xmx768m", "-cp", ksp_cp,
         "com.google.devtools.ksp.cmdline.KSPJvmMain",
         "-module-name=app",
         "-source-roots=" + os.pathsep.join(str(r) for r in src_roots),
         f"-libraries={cp}",
         f"-output-base-dir={ksp_out}",
         f"-caches-dir={ksp_out / 'caches'}",
         f"-class-output-dir={ksp_out / 'classes'}",
         f"-kotlin-output-dir={ksp_out / 'kotlin'}",
         f"-java-output-dir={ksp_out / 'java'}",
         f"-resource-output-dir={ksp_out / 'resources'}",
         f"-project-base-dir={ROOT}",
         "-language-version=2.5", "-api-version=2.5",
         "-jvm-target=17", "-jdk-home=" + str(TOOLS / "jdk17"),
         "-incremental=false",
         "-processor-options=room.schemaLocation=" + str(work / "room-schemas")],
        env=env, log_name="02-ksp.log", logs=logs)
    generated_sources = sorted((ksp_out / "kotlin").rglob("*.kt")) + \
        sorted((ksp_out / "java").rglob("*.java"))
    print(f"KSP generated: {[p.name for p in generated_sources]}")
    if not generated_sources:
        raise SystemExit("KSP لم يولّد أي مصدر")

    # aapt2 resources + link (with assets for templates).
    build_tools = SDK / "build-tools/37.0.0"
    aapt2 = build_tools / "aapt2"
    compiled = work / "res-compiled"
    compiled.mkdir()
    all_res = [ROOT / "app/src/main/res"] + res_dirs
    for i, res in enumerate(all_res):
        run([aapt2, "compile", "--dir", res, "-o", compiled / f"res-{i}.zip"],
            env=env, log_name="03-aapt2-compile.log", logs=logs)
    gen_dir = work / "gen"
    gen_dir.mkdir()
    resources_apk = work / "resources.apk"
    manifest_text = (ROOT / "app/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
    manifest_text = manifest_text.replace(
        "<manifest ", '<manifest package="com.appforge" ', 1)
    merged_manifest = work / "AndroidManifest.xml"
    merged_manifest.write_text(manifest_text, encoding="utf-8")
    link_cmd = [aapt2, "link", "-I", android_jar,
                "--manifest", merged_manifest,
                "--java", gen_dir,
                "-A", ROOT / "app/src/main/assets",
                "--min-sdk-version", str(V["minSdk"]),
                "--target-sdk-version", str(V["targetSdk"]),
                "--version-code", "1", "--version-name", "1.0",
                "-o", resources_apk]
    if lib_packages:
        link_cmd += ["--extra-packages", ":".join(sorted(set(lib_packages)))]
    link_cmd += [str(p) for p in sorted(compiled.glob("*.zip"))]
    run(link_cmd, env=env, log_name="04-aapt2-link.log", logs=logs)
    r_sources = sorted(gen_dir.rglob("*.java"))
    print(f"R.java files: {len(r_sources)}")

    # kotlinc with Compose + serialization plugins.
    classes_dir = work / "classes"
    classes_dir.mkdir()
    compiler_jar = next(d for d in dep_files if "kotlin-compiler-embeddable" in d.name)
    compose_plugin = next(d for d in dep_files
                          if "kotlin-compose-compiler-plugin-embeddable" in d.name)
    serialization_plugin = next(
        d for d in dep_files
        if "kotlin-serialization-compiler-plugin-embeddable" in d.name)
    compiler_cp = os.pathsep.join([str(compiler_jar)] + [str(j) for j in runtime_jars])
    sources = kotlin_sources + generated_sources + r_sources
    run([JAVA, "-Xmx1024m", "-cp", compiler_cp,
         "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
         "-classpath", cp, "-d", classes_dir,
         "-jvm-target", "17", "-no-stdlib", "-no-reflect",
         f"-Xplugin={compose_plugin}",
         f"-Xplugin={serialization_plugin}",
         *[str(s) for s in sources]],
        env=env, log_name="05-kotlinc.log", logs=logs)
    if r_sources:
        run([TOOLS / "jdk17/bin/javac", "-cp",
             os.pathsep.join([str(classes_dir), cp]),
             "-d", classes_dir, *[str(s) for s in r_sources]],
            env=env, log_name="05b-javac.log", logs=logs)
    # KSP may also emit compiled classes (Hilt aggregates); include them.
    ksp_classes = list((ksp_out / "classes").rglob("*.class"))
    for class_file in ksp_classes:
        dest = classes_dir / class_file.relative_to(ksp_out / "classes")
        if not dest.exists():
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy(class_file, dest)
    class_files = list(classes_dir.rglob("*.class"))
    print(f"compiled classes: {len(class_files)} (ksp classes: {len(ksp_classes)})")

    # Unit tests on the JVM.
    test_sources = sorted((ROOT / "app/src/test").rglob("*.kt"))
    unit_test_result = None
    if test_sources:
        test_classes = work / "test-classes"
        test_classes.mkdir()
        junit_jars = [d for d in dep_files
                      if d.name.startswith(("junit-", "hamcrest"))]
        test_cp = os.pathsep.join([str(classes_dir), cp] +
                                  [str(j) for j in junit_jars])
        run([JAVA, "-Xmx640m", "-cp", compiler_cp,
             "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
             "-classpath", test_cp, "-d", test_classes,
             "-jvm-target", "17", "-no-stdlib", "-no-reflect",
             f"-Xplugin={serialization_plugin}",
             *[str(s) for s in test_sources]],
            env=env, log_name="05c-test-compile.log", logs=logs)
        unit_test_result = run(
            [JAVA, "-cp", os.pathsep.join([str(test_classes), test_cp]),
             "org.junit.runner.JUnitCore",
             "com.appforge.SpecValidatorTest", "com.appforge.ChatViewModelTest"],
            env=env, log_name="05d-unit-test.log", logs=logs).strip()
        print(f"unit tests: {unit_test_result.splitlines()[-1]}")

    app_jar = work / "app-classes.jar"
    with zipfile.ZipFile(app_jar, "w", zipfile.ZIP_DEFLATED) as zf:
        for class_file in class_files:
            zf.write(class_file, class_file.relative_to(classes_dir))
        # Service registrations generated by KSP/Hilt, if any.
        for res_file in (ksp_out / "resources").rglob("*"):
            if res_file.is_file():
                zf.write(res_file, res_file.relative_to(ksp_out / "resources"))

    # d8 with duplicate-class merge (KMP common vs android variants).
    dex_dir = work / "dex"
    dex_dir.mkdir()
    dex_exclude = ("room-compiler", "hilt-compiler", "kotlin-compiler",
                   "kotlin-reflect", "daemon-embeddable", "kotlinpoet",
                   "javapoet", "guava", "sqlite-jdbc", "antlr", "auto-common",
                   "auto-value", "commons-codec", "kotlin-metadata",
                   "build-tools-api", "symbol-processing", "error_prone",
                   "checker-qual", "failureaccess", "listenablefuture",
                   "jsr305", "j2objc", "annotations-1", "room-external",
                   "junit", "hamcrest", "coroutines-test", "dagger-compiler",
                   "dagger-spi", "google-java-format", "incap", "turbine")
    dex_inputs = [j for j in runtime_jars
                  if not any(k in j.name for k in dex_exclude)]
    dex_inputs.sort(key=lambda p: (0 if "aar" in p.parts else 1, p.name))
    merged_jar = work / "merged-deps.jar"
    seen, kept, dropped = set(), 0, 0
    with zipfile.ZipFile(merged_jar, "w", zipfile.ZIP_DEFLATED) as out:
        for jar in dex_inputs:
            with zipfile.ZipFile(jar) as zf:
                for info in zf.infolist():
                    name = info.filename
                    if name.endswith(".class"):
                        if name in seen:
                            dropped += 1
                            continue
                        seen.add(name)
                        out.writestr(name, zf.read(name))
                        kept += 1
                    elif name.startswith("META-INF/services/") and name not in seen:
                        seen.add(name)
                        out.writestr(name, zf.read(name))
    print(f"merged dex input: {kept} classes kept, {dropped} duplicates dropped")
    run([JAVA, "-Xmx768m", "-cp", build_tools / "lib/d8.jar",
         "com.android.tools.r8.D8",
         "--release", "--min-api", str(V["minSdk"]),
         "--lib", android_jar, "--output", dex_dir,
         app_jar, merged_jar],
        env=env, log_name="06-d8.log", logs=logs)
    dex_files = sorted(dex_dir.glob("*.dex"))
    print(f"dex files: {[(d.name, d.stat().st_size) for d in dex_files]}")
    if not dex_files:
        raise SystemExit("d8 لم ينتج dex")

    unsigned = work / "app-unsigned.apk"
    shutil.copy(resources_apk, unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as zf:
        for dex in dex_files:
            zf.write(dex, dex.name)
    aligned = work / "app-aligned.apk"
    run([build_tools / "zipalign", "-f", "4", unsigned, aligned],
        env=env, log_name="07-zipalign.log", logs=logs)
    signed = ROOT / "app/build/outputs/apk/release/app-release.apk"
    signed.parent.mkdir(parents=True, exist_ok=True)
    run([build_tools / "apksigner", "sign",
         "--ks", env["APPFORGE_KEYSTORE_PATH"],
         "--ks-pass", f"pass:{env['APPFORGE_KEYSTORE_PASSWORD']}",
         "--ks-key-alias", env["APPFORGE_KEY_ALIAS"],
         "--key-pass", f"pass:{env['APPFORGE_KEY_PASSWORD']}",
         "--out", signed, aligned],
        env=env, log_name="08-apksigner.log", logs=logs)
    verify = run([build_tools / "apksigner", "verify", "--verbose", signed],
                 env=env, log_name="09-verify.log", logs=logs)
    badging = run([aapt2, "dump", "badging", signed],
                  env=env, log_name="10-badging.log", logs=logs)
    result = {
        "ok": True,
        "apk": str(signed),
        "apkSizeBytes": signed.stat().st_size,
        "apkSha256": hashlib.sha256(signed.read_bytes()).hexdigest(),
        "dependencies": len(dep_files),
        "compiledClasses": len(class_files),
        "dexFiles": [d.name for d in dex_files],
        "signerVerified": "Verified using" in verify,
        "unitTests": unit_test_result,
        "badgingFirstLines": badging.splitlines()[:5],
    }
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return result


def main(argv):
    if len(argv) != 2:
        print("الاستخدام: manual_build_app.py <work-dir>", file=sys.stderr)
        return 2
    build(argv[1])
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
