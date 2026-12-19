#!/usr/bin/env python3
"""Minimal Maven dependency resolver (POM-based) for the manual build.

Java in this sandbox cannot tunnel HTTPS through the egress proxy
(HttpURLConnection.doTunneling throws NoSuchElementException), so neither
Gradle, sdkmanager, nor Maven can download dependencies. Python/curl can.
This resolver implements the subset of Maven semantics our dependency
graph needs: BOM imports, dependencyManagement, properties, parent POMs,
compile/runtime scopes, optional dependencies, and first-wins conflicts.
Artifacts are cached in a Maven-layout local repository under tools/m2-repo.
"""
import os
import re
import urllib.request
import xml.etree.ElementTree as ET
from pathlib import Path

REPOS = [
    "https://dl.google.com/dl/android/maven2",
    "https://repo.maven.apache.org/maven2",
]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


class Resolver:
    def __init__(self, local_repo):
        self.local = Path(local_repo)
        self.pom_cache = {}
        self.resolved = {}   # (group, artifact) -> dict with version/type/path

    def _fetch(self, rel_path):
        dest = self.local / rel_path
        if dest.exists() and dest.stat().st_size > 0:
            return dest
        dest.parent.mkdir(parents=True, exist_ok=True)
        last_error = None
        for repo in REPOS:
            try:
                req = urllib.request.Request(f"{repo}/{rel_path}",
                                             headers={"User-Agent": "AppForge/1.0"})
                with urllib.request.urlopen(req, timeout=60) as resp:
                    data = resp.read()
                dest.write_bytes(data)
                return dest
            except Exception as exc:  # try next repository
                last_error = exc
        raise RuntimeError(f"تعذر جلب {rel_path}: {last_error}")

    @staticmethod
    def _rel(group, artifact, version, filename):
        return f"{group.replace('.', '/')}/{artifact}/{version}/{filename}"

    def _pom(self, group, artifact, version):
        key = (group, artifact, version)
        if key in self.pom_cache:
            return self.pom_cache[key]
        path = self._fetch(self._rel(group, artifact, version,
                                     f"{artifact}-{version}.pom"))
        root = ET.parse(path).getroot()
        model = self._parse_model(root, group, artifact, version)
        self.pom_cache[key] = model
        return model

    def _text(self, elem, tag):
        child = elem.find(f"m:{tag}", NS)
        return child.text.strip() if child is not None and child.text else None

    def _parse_model(self, root, group, artifact, version):
        props = {"project.groupId": group, "project.artifactId": artifact,
                 "project.version": version, "pom.groupId": group,
                 "pom.version": version}
        parent_model = None
        parent = root.find("m:parent", NS)
        if parent is not None:
            pg = self._text(parent, "groupId")
            pa = self._text(parent, "artifactId")
            pv = self._text(parent, "version")
            parent_model = self._pom(pg, pa, pv)
            props.update(parent_model["properties"])
            props.update({"project.groupId": group, "project.version": version})
        props_elem = root.find("m:properties", NS)
        if props_elem is not None:
            for child in props_elem:
                tag = child.tag.split("}")[-1]
                props[tag] = (child.text or "").strip()

        def subst(value):
            if value is None:
                return None
            for _ in range(5):
                new = re.sub(r"\$\{([^}]+)\}",
                             lambda m: props.get(m.group(1), m.group(0)), value)
                if new == value:
                    break
                value = new
            return value

        managed = {}
        if parent_model:
            managed.update(parent_model["managed"])
        dm = root.find("m:dependencyManagement/m:dependencies", NS)
        if dm is not None:
            for dep in dm.findall("m:dependency", NS):
                d = self._parse_dep(dep, subst)
                if d["scope"] == "import" and d["type"] == "pom":
                    bom = self._pom(d["group"], d["artifact"], d["version"])
                    managed.update(bom["managed"])
                else:
                    managed[(d["group"], d["artifact"])] = d
        deps = []
        if parent_model:
            deps.extend(parent_model["dependencies"])
        deps_elem = root.find("m:dependencies", NS)
        if deps_elem is not None:
            for dep in deps_elem.findall("m:dependency", NS):
                deps.append(self._parse_dep(dep, subst))
        return {"properties": props, "managed": managed, "dependencies": deps}

    def _parse_dep(self, dep, subst):
        return {
            "group": subst(self._text(dep, "groupId")),
            "artifact": subst(self._text(dep, "artifactId")),
            "version": subst(self._text(dep, "version")),
            "type": subst(self._text(dep, "type")) or "jar",
            "scope": subst(self._text(dep, "scope")) or "compile",
            "optional": (self._text(dep, "optional") or "false") == "true",
            "classifier": subst(self._text(dep, "classifier")),
        }

    def resolve(self, roots, managed_roots=None):
        """roots: list of dicts group/artifact/version/type. Returns list of Paths."""
        queue = []
        managed = dict(managed_roots or {})
        for root in roots:
            queue.append((root, managed))
        order = []
        while queue:
            dep, parent_managed = queue.pop(0)
            key = (dep["group"], dep["artifact"])
            if key in self.resolved:
                continue
            version = dep.get("version")
            dep_type = dep.get("type", "jar")
            if not version and key in parent_managed:
                version = parent_managed[key]["version"]
                dep_type = parent_managed[key].get("type", dep_type)
            if not version:
                raise RuntimeError(f"لا إصدار لـ {key} ولا إدارة تبعية له")
            version = self._pick_version(version)
            model = self._pom(dep["group"], dep["artifact"], version)
            ext = "aar" if dep_type == "aar" else "jar"
            classifier = dep.get("classifier")
            filename = f"{dep['artifact']}-{version}" + \
                (f"-{classifier}" if classifier else "") + f".{ext}"
            try:
                path = self._fetch(self._rel(dep["group"], dep["artifact"],
                                             version, filename))
            except RuntimeError:
                # Some AndroidX POMs declare jar while the artifact is an
                # AAR (Gradle module metadata carries the real type).
                alt_ext = "aar" if ext == "jar" else "jar"
                alt = filename[: -len(ext)] + alt_ext
                path = self._fetch(self._rel(dep["group"], dep["artifact"],
                                             version, alt))
                dep_type = alt_ext
            self.resolved[key] = {"version": version, "type": dep_type, "path": path}
            order.append(path)
            child_managed = dict(parent_managed)
            child_managed.update(model["managed"])
            for child in model["dependencies"]:
                if child["optional"]:
                    continue
                if child["scope"] not in ("compile", "runtime"):
                    continue
                if child["type"] == "pom":
                    continue
                queue.append((child, child_managed))
        return order

    @staticmethod
    def _pick_version(version):
        # Simple range support: [x,y] / [x,) -> lower bound.
        m = re.match(r"[\[(]([^,\]]+)[,\]]", version)
        return m.group(1) if m else version

    def bom_managed(self, group, artifact, version):
        return self._pom(group, artifact, version)["managed"]


def default_roots():
    from generate import VERSIONS as V
    roots = [
        {"group": "androidx.activity", "artifact": "activity-compose",
         "version": V["activityCompose"], "type": "aar"},
        {"group": "androidx.compose.ui", "artifact": "ui", "type": "aar"},
        {"group": "androidx.compose.material3", "artifact": "material3", "type": "aar"},
        {"group": "androidx.lifecycle", "artifact": "lifecycle-viewmodel-compose",
         "version": V["lifecycle"], "type": "aar"},
        {"group": "androidx.room", "artifact": "room-runtime",
         "version": V["room"], "type": "aar"},
        {"group": "androidx.room", "artifact": "room-ktx",
         "version": V["room"], "type": "aar"},
        {"group": "androidx.room", "artifact": "room-compiler",
         "version": V["room"], "type": "jar"},
        {"group": "org.jetbrains.kotlinx", "artifact": "kotlinx-coroutines-android",
         "version": V["coroutines"], "type": "jar"},
        {"group": "org.jetbrains.kotlin", "artifact": "kotlin-stdlib",
         "version": V["kotlin"], "type": "jar"},
        {"group": "org.jetbrains.kotlin", "artifact": "kotlin-reflect",
         "version": V["kotlin"], "type": "jar"},
        {"group": "org.jetbrains.kotlin", "artifact": "kotlin-compiler-embeddable",
         "version": V["kotlin"], "type": "jar"},
        {"group": "org.jetbrains.kotlin",
         "artifact": "kotlin-compose-compiler-plugin-embeddable",
         "version": V["kotlin"], "type": "jar"},
        {"group": "com.google.devtools.ksp",
         "artifact": "symbol-processing-aa-embeddable",
         "version": V["ksp"], "type": "jar"},
        {"group": "com.google.devtools.ksp", "artifact": "symbol-processing-api",
         "version": V["ksp"], "type": "jar"},
        {"group": "junit", "artifact": "junit", "version": "4.13.2", "type": "jar"},
    ]
    return roots


if __name__ == "__main__":
    import sys
    from generate import VERSIONS as V
    resolver = Resolver(Path(__file__).resolve().parents[2] / "tools/m2-repo")
    managed = resolver.bom_managed("androidx.compose", "compose-bom", V["composeBom"])
    paths = resolver.resolve(default_roots(), managed)
    for p in paths:
        print(p.name)
    print(f"total: {len(paths)}")
    sys.exit(0)
