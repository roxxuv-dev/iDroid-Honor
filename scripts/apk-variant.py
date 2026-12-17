#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Prepare an APK's copied Android sources for an isolated package-ID variant.

The Java namespace stays dev.roxxuv.aurora so the existing source and R references
continue to compile. Only Android's install package, provider/task identities, and
package-scoped runtime actions become unique to the variant.
"""
from __future__ import annotations

import pathlib
import sys
import xml.etree.ElementTree as ET

JAVA_PACKAGE = "dev.roxxuv.aurora"
ANDROID = "{http://schemas.android.com/apk/res/android}"


def rewrite_manifest(path: pathlib.Path, package: str) -> None:
    ET.register_namespace("android", "http://schemas.android.com/apk/res/android")
    tree = ET.parse(path)
    root = tree.getroot()
    root.set("package", package)
    for element in root.iter():
        for key, value in list(element.attrib.items()):
            if key == ANDROID + "name" and value.startswith("."):
                # Manifest component names refer to the source Java package, not app ID.
                element.set(key, JAVA_PACKAGE + value)
            elif key in {
                ANDROID + "authorities",
                ANDROID + "taskAffinity",
                ANDROID + "permission",
                ANDROID + "readPermission",
                ANDROID + "writePermission",
            } and value.startswith(JAVA_PACKAGE + "."):
                element.set(key, package + value[len(JAVA_PACKAGE):])
            elif key == ANDROID + "label" and value == "Aurora Honor Edition":
                element.set(key, "Aurora Honor Edition (PanVK Preview)")
    tree.write(path, encoding="utf-8", xml_declaration=True)


def rewrite_shortcuts(path: pathlib.Path, package: str) -> None:
    if not path.exists():
        return
    ET.register_namespace("android", "http://schemas.android.com/apk/res/android")
    tree = ET.parse(path)
    for element in tree.getroot().iter():
        key = ANDROID + "targetPackage"
        if element.get(key) == JAVA_PACKAGE:
            element.set(key, package)
        # targetClass intentionally remains in the Java package.
    tree.write(path, encoding="utf-8", xml_declaration=True)


def rewrite_java(source: pathlib.Path, package: str) -> None:
    for path in source.rglob("*.java"):
        text = path.read_text(encoding="utf-8")
        text = text.replace('"@' + JAVA_PACKAGE + ".", '"@' + package + ".")
        text = text.replace('"' + JAVA_PACKAGE + ".", '"' + package + ".")
        text = text.replace('"' + JAVA_PACKAGE + '"', '"' + package + '"')
        path.write_text(text, encoding="utf-8")


def main() -> None:
    if len(sys.argv) != 5:
        raise SystemExit("usage: apk-variant.py SRC_DIR RES_DIR MANIFEST APP_PACKAGE")
    source, resources, manifest = map(pathlib.Path, sys.argv[1:4])
    package = sys.argv[4]
    if package == JAVA_PACKAGE:
        # Still fully qualify relative manifest component names and leave the normal build ID.
        pass
    if not package or "." not in package or any(not part.isidentifier() for part in package.split(".")):
        raise SystemExit(f"invalid Android package name: {package!r}")
    rewrite_manifest(manifest, package)
    rewrite_shortcuts(resources / "xml" / "shortcuts.xml", package)
    rewrite_java(source, package)


if __name__ == "__main__":
    main()
