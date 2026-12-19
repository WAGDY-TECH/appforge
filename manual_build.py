#!/usr/bin/env python3
"""Fallback APK build without Gradle.

Why this exists: Gradle 9 always forks a daemon and talks to it over a
localhost TCP socket. This sandbox intercepts inter-process TCP
("Other TCP connections is turned off for this assistant"), so every
Gradle invocation fails with "Could not dispatch a message to the
daemon" — even `gradle help` in an empty project (documented in
docs/04-spec-engine.md). The generated project is a normal Gradle
project and is expected to build in CI (stage 6); this script proves
the generated sources compile and package into a signed APK here using
the same pinned versions and the official toolchain pieces:
Maven (dependency resolution, in-process) -> KSP (Room) -> kotlinc
(+ Compose compiler plugin) -> aapt2 -> d8 -> zipalign -> apksigner.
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
from generate import VERSIONS  # noqa: E402
from pipeline import ensure_signing  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "tools"
SDK = TOOLS / "android-sdk"
JAVA = TOOLS / "jdk17/bin/java"
V = VERSIONS


def run(cmd, cwd=None, env=None, log_name=None, logs=None):
    shown = [re.sub(r"pass:.*", "pass:***", str(c)) for c in cmd]
    print("+", " ".join(c[:160] for c in shown))
    proc = subprocess.run([str(c) for c in cmd], cwd=cwd, env=env,
                          capture_output=True, text=True)
    out = proc.stdout + proc.stderr
    if logs is not None and log_name:
        (logs / log_name).write_text(out, encoding="utf-8")
    if proc.returncode != 0:
        print(out[-4000:])
        raise SystemExit(f"فشلت الخطوة ({log_name or cmd[0]}): exit={proc.returncode}")
    return out


def write_pom(work):
    pom = f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>appforge</groupId><artifactId>manual-build</artifactId><version>1</version>
  <packaging>jar</packaging>
  <repositories>
    <repository><id>google</id><url>https://dl.google.com/dl/android/maven2</url></repository>
    <repository><id>central</id><url>https://repo.maven.apache.org/maven2</url></repository>
  </repositories>
  <dependencyManagement><dependencies>
    <dependency><groupId>androidx.compose</groupId><artifactId>compose-bom</artifactId>
      <version>{V['composeBom']}</version><type>pom</type><scope>import</scope></dependency>
  </dependencies></dependencyManagement>
  <dependencies>
    <dependency><groupId>androidx.activity</groupId><artifactId>activity-compose</artifactId><version>{V['activityCompose']}</version><type>aar</type></dependency>
    <dependency><groupId>androidx.compose.ui</groupId><artifactId>ui</artifactId><type>aar</type></dependency>
    <dependency><groupId>androidx.compose.material3</groupId><artifactId>material3</artifactId><type>aar</type></dependency>
    <dependency><groupId>androidx.lifecycle</groupId><artifactId>lifecycle-viewmodel-compose</artifactId><version>{V['lifecycle']}</version><type>aar</type></dependency>
    <dependency><groupId>androidx.room</groupId><artifactId>room-runtime</artifactId><version>{V['room']}</version><type>aar</type></dependency>
    <dependency><groupId>androidx.room</groupId><artifactId>room-ktx</artifactId><version>{V['room']}</version><type>aar</type></dependency>
    <dependency><groupId>androidx.room</groupId><artifactId>room-compiler</artifactId><version>{V['room']}</version></dependency>
    <dependency><groupId>org.jetbrains.kotlinx</groupId><artifactId>kotlinx-coroutines-android</artifactId><version>{V['coroutines']}</version></dependency>
    <dependency><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-stdlib</artifactId><version>{V['kotlin']}</version></dependency>
    <dependency><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-compiler-embeddable</artifactId><version>{V['kotlin']}</version></dependency>
    <dependency><groupId>org.jetbrains.kotlin</groupId><artifactId>kotlin-compose-compiler-plugin-embeddable</artifactId><version>{V['kotlin']}</version></dependency>
    <dependency><groupId>com.google.devtools.ksp</groupId><artifactId>symbol-processing-aa-embeddable</artifactId><version>{V['ksp']}</version></dependency>
    <dependency><groupId>com.google.devtools.ksp</groupId><artifactId>symbol-processing-api</artifactId><version>{V['ksp']}</version></dependency>
  </dependencies>
</project>
"""
    (work / "pom.xml").write_text(pom, encoding="utf-8")
    settings = """<settings><proxies>
  <proxy><id>egress</id><active>true</active><protocol>http</protocol>
    <host>hatch-egress-proxy</host><port>3128</port></proxy>
  <proxy><id>egress-https</id><active>true</active><protocol>https</protocol>
    <host>hatch-egress-proxy</host><port>3128</port></proxy>
</proxies></settings>
"""
    (work / "settings.xml").write_text(settings, encoding="utf-8")


def manual_build(project_dir, work_dir):
    project = Path(project_dir).resolve()
    work = Path(work_dir).resolve()
    if work.exists():
        shutil.rmtree(work)
    (work / "logs").mkdir(parents=True)
    logs = work / "logs"
    env = dict(os.environ)
    env["JAVA_HOME"] = str(TOOLS / "jdk17")
    env["PATH"] = str(TOOLS / "jdk17/bin") + os.pathsep + env.get("PATH", "")
    env["MAVEN_OPTS"] = "-Xmx384m"
    ensure_signing(env)

    # 1) Resolve dependencies with the Python POM resolver (Java cannot
    # tunnel HTTPS through this sandbox's egress proxy; see resolver.py).
    from resolver import Resolver, default_roots
    resolver = Resolver(TOOLS / "m2-repo")
    managed = resolver.bom_managed("androidx.compose", "compose-bom",
                                   V["composeBom"])
    dep_files = resolver.resolve(default_roots(), managed)
    (logs / "01-resolve.log").write_text(
        "\n".join(str(p) for p in dep_files), encoding="utf-8")
    print(f"dependencies resolved: {len(dep_files)} files")

    # 2) Extract AAR classes.jar + res + manifest package names.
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
    tool_jars = [d for d in dep_files if any(
        k in d.name for k in ("kotlin-compiler-embeddable",
                              "kotlin-compose-compiler-plugin-embeddable",
                              "symbol-processing"))]
    runtime_jars = [j for j in classes_jars if j not in tool_jars]
    android_jar = SDK / f"platforms/android-{V['compileSdk']}/android.jar"
    compile_cp = [android_jar] + runtime_jars
    cp = os.pathsep.join(str(p) for p in compile_cp)
    print(f"runtime jars: {len(runtime_jars)}, res dirs: {len(res_dirs)}, "
          f"lib packages: {len(lib_packages)}")

    src_root = project / "app/src/main/java"
    kotlin_sources = sorted(src_root.rglob("*.kt"))

    # 3) KSP: Room code generation.
    ksp_out = work / "ksp"
    for sub in ("classes", "kotlin", "java", "resources", "caches"):
        (ksp_out / sub).mkdir(parents=True, exist_ok=True)
    ksp_cp = os.pathsep.join(str(p) for p in tool_jars + runtime_jars)
    run([JAVA, "-Xmx640m", "-cp", ksp_cp,
         "com.google.devtools.ksp.cmdline.KSPJvmMain",
         "-module-name=app",
         f"-source-roots={src_root}",
         f"-libraries={cp}",
         f"-output-base-dir={ksp_out}",
         f"-caches-dir={ksp_out / 'caches'}",
         f"-class-output-dir={ksp_out / 'classes'}",
         f"-kotlin-output-dir={ksp_out / 'kotlin'}",
         f"-java-output-dir={ksp_out / 'java'}",
         f"-resource-output-dir={ksp_out / 'resources'}",
         f"-project-base-dir={project}",
         "-language-version=2.5", "-api-version=2.5",
         "-jvm-target=17", "-jdk-home=" + str(TOOLS / "jdk17"),
         "-incremental=false"],
        env=env, log_name="02-ksp.log", logs=logs)
    generated_sources = sorted((ksp_out / "kotlin").rglob("*.kt")) + \
        sorted((ksp_out / "java").rglob("*.java"))
    print(f"KSP generated sources: {[str(p.relative_to(ksp_out)) for p in generated_sources]}")
    if not generated_sources:
        raise SystemExit("KSP لم يولّد أي مصدر — راجع logs/02-ksp.log")

    # 4) aapt2: compile resources (app + libraries) and link.
    build_tools = SDK / "build-tools/37.0.0"
    aapt2 = build_tools / "aapt2"
    compiled = work / "res-compiled"
    compiled.mkdir()
    all_res = [project / "app/src/main/res"] + res_dirs
    for i, res in enumerate(all_res):
        out_zip = compiled / f"res-{i}.zip"
        run([aapt2, "compile", "--dir", res, "-o", out_zip],
            env=env, log_name="03-aapt2-compile.log", logs=logs)
    gen_dir = work / "gen"
    gen_dir.mkdir()
    resources_apk = work / "resources.apk"
    # AGP injects the package from the Gradle namespace; aapt2 alone needs
    # it in the manifest, so link against a temporary copy.
    spec = json.loads((project / "app-spec.json").read_text(encoding="utf-8"))
    manifest_text = (project / "app/src/main/AndroidManifest.xml").read_text(
        encoding="utf-8")
    manifest_text = manifest_text.replace(
        "<manifest ", f'<manifest package="{spec["app"]["packageId"]}" ', 1)
    merged_manifest = work / "AndroidManifest.xml"
    merged_manifest.write_text(manifest_text, encoding="utf-8")
    link_cmd = [aapt2, "link", "-I", android_jar,
                "--manifest", merged_manifest,
                "--java", gen_dir,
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

    # 5) kotlinc with Compose compiler plugin (mixed Kotlin/Java).
    classes_dir = work / "classes"
    classes_dir.mkdir()
    compiler_jar = next(d for d in dep_files if "kotlin-compiler-embeddable" in d.name)
    compose_plugin = next(d for d in dep_files
                          if "kotlin-compose-compiler-plugin-embeddable" in d.name)
    sources = kotlin_sources + generated_sources + r_sources
    # The embeddable compiler needs stdlib/reflect/coroutines on its own
    # classpath; giving it every resolved jar is simplest and harmless.
    run([JAVA, "-Xmx768m", "-cp", os.pathsep.join(
             [str(compiler_jar)] + [str(j) for j in runtime_jars]),
         "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
         "-classpath", cp, "-d", classes_dir,
         "-jvm-target", "17", "-no-stdlib", "-no-reflect",
         f"-Xplugin={compose_plugin}",
         *[str(s) for s in sources]],
        env=env, log_name="05-kotlinc.log", logs=logs)
    # kotlinc uses Java sources for symbols only; compile R.java with javac.
    if r_sources:
        run([TOOLS / "jdk17/bin/javac", "-cp",
             os.pathsep.join([str(classes_dir), cp]),
             "-d", classes_dir, *[str(s) for s in r_sources]],
            env=env, log_name="05b-javac.log", logs=logs)
    class_files = list(classes_dir.rglob("*.class"))
    print(f"compiled classes: {len(class_files)}")

    # 5b) Compile and run the generated unit test on the JVM.
    test_sources = sorted((project / "app/src/test").rglob("*.kt"))
    unit_test_result = None
    if test_sources:
        test_classes = work / "test-classes"
        test_classes.mkdir()
        junit_jars = [d for d in dep_files
                      if d.name.startswith(("junit-", "hamcrest"))]
        test_cp = os.pathsep.join([str(classes_dir), cp] +
                                  [str(j) for j in junit_jars])
        run([JAVA, "-Xmx512m", "-cp", os.pathsep.join(
                 [str(compiler_jar)] + [str(j) for j in runtime_jars]),
             "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
             "-classpath", test_cp, "-d", test_classes,
             "-jvm-target", "17", "-no-stdlib", "-no-reflect",
             *[str(s) for s in test_sources]],
            env=env, log_name="05c-test-compile.log", logs=logs)
        test_class = ".".join(
            test_sources[0].relative_to(project / "app/src/test/java")
            .with_suffix("").parts)
        unit_test_result = run(
            [JAVA, "-cp", os.pathsep.join([str(test_classes), test_cp]),
             "org.junit.runner.JUnitCore", test_class],
            env=env, log_name="05d-unit-test.log", logs=logs).strip()
        print(f"unit test: {unit_test_result.splitlines()[-1]}")
    app_jar = work / "app-classes.jar"
    with zipfile.ZipFile(app_jar, "w", zipfile.ZIP_DEFLATED) as zf:
        for class_file in class_files:
            zf.write(class_file, class_file.relative_to(classes_dir))

    # 6) d8: dex app classes + runtime dependency jars.
    dex_dir = work / "dex"
    dex_dir.mkdir()
    # The POM graph contains both KMP common jars and their -android AAR
    # variants, so classes repeat. Merge keeping the first occurrence
    # (AAR-extracted classes first), like Gradle variant selection would.
    dex_exclude = ("room-compiler", "kotlin-compiler", "kotlin-reflect",
                   "daemon-embeddable", "kotlinpoet", "javapoet", "guava",
                   "sqlite-jdbc", "antlr", "auto-common", "auto-value",
                   "commons-codec", "kotlin-metadata", "build-tools-api",
                   "symbol-processing", "error_prone", "checker-qual",
                   "failureaccess", "listenablefuture", "jsr305", "j2objc",
                   "annotations-1", "room-external", "junit", "hamcrest")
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
                    if not name.endswith(".class") or name in seen:
                        if name.endswith(".class"):
                            dropped += 1
                        continue
                    seen.add(name)
                    out.writestr(name, zf.read(name))
                    kept += 1
    print(f"merged dex input: {kept} classes kept, {dropped} duplicates dropped")
    d8_jar = build_tools / "lib/d8.jar"
    run([JAVA, "-Xmx640m", "-cp", d8_jar, "com.android.tools.r8.D8",
         "--release", "--min-api", str(V["minSdk"]),
         "--lib", android_jar, "--output", dex_dir,
         app_jar, merged_jar],
        env=env, log_name="06-d8.log", logs=logs)
    dex_files = sorted(dex_dir.glob("*.dex"))
    print(f"dex files: {[(d.name, d.stat().st_size) for d in dex_files]}")
    if not dex_files:
        raise SystemExit("d8 لم ينتج dex")

    # 7) Package, align, sign, verify.
    unsigned = work / "app-unsigned.apk"
    shutil.copy(resources_apk, unsigned)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED) as zf:
        for dex in dex_files:
            zf.write(dex, dex.name)
    aligned = work / "app-aligned.apk"
    run([build_tools / "zipalign", "-f", "4", unsigned, aligned],
        env=env, log_name="07-zipalign.log", logs=logs)
    signed = project / "app/build/outputs/apk/release/app-release.apk"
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
        "unitTest": unit_test_result,
        "badgingFirstLines": badging.splitlines()[:4],
    }
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return result


def main(argv):
    if len(argv) != 3:
        print("الاستخدام: manual_build.py <project-dir> <work-dir>", file=sys.stderr)
        return 2
    manual_build(argv[1], argv[2])
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
