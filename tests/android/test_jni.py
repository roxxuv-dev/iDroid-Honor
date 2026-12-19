#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Check that every Java native method has its JNI export in the app's package.

The app's package is renamed from upstream (dev.roxxuv.aurora), while the JNI
functions in app/jni/ are plain C symbols. A merge that adds a native method with
the upstream package name compiles and packages, then crashes with
UnsatisfiedLinkError the first time the method is called.
"""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src"
JNI = ROOT / "app/jni"


def strip_java(text):
    """Remove comments and string/char literals so declarations are matched, not prose."""
    out = []
    i, n = 0, len(text)
    while i < n:
        c = text[i]
        if c == "/" and i + 1 < n and text[i + 1] == "/":
            end = text.find("\n", i)
            i = n if end < 0 else end
        elif c == "/" and i + 1 < n and text[i + 1] == "*":
            end = text.find("*/", i + 2)
            i = n if end < 0 else end + 2
            out.append(" ")
        elif c in ("'", '"'):
            quote = c
            i += 1
            while i < n and text[i] != quote:
                i += 2 if text[i] == "\\" else 1
            i += 1
            out.append(" ")
        else:
            out.append(c)
            i += 1
    return "".join(out)


def java_natives():
    expected = {}
    for path in sorted(SRC.rglob("*.java")):
        text = strip_java(path.read_text(encoding="utf-8"))
        package = re.search(r"\bpackage\s+([\w.]+)\s*;", text)
        if not package:
            continue
        for name in re.findall(r"\bnative\s+[^;{}()]+?\b(\w+)\s*\(", text):
            symbol = "Java_" + package.group(1).replace(".", "_") + "_" + path.stem + "_" + name
            expected[symbol] = f"{path.relative_to(ROOT)}: {name}"
    return expected


def c_exports():
    exports = {}
    for path in sorted(JNI.glob("*.c")):
        text = path.read_text(encoding="utf-8")
        for match in re.finditer(r"\bJNIEXPORT\b[^;{]*?\bJNICALL\s+(Java_\w+)\s*\(", text, re.S):
            exports[match.group(1)] = str(path.relative_to(ROOT))
    return exports


def main():
    expected = java_natives()
    exports = c_exports()
    missing = sorted(set(expected) - set(exports))
    extra = sorted(set(exports) - set(expected))
    if missing or extra:
        for symbol in missing:
            print(f"missing JNI export {symbol} (declared by {expected[symbol]})", file=sys.stderr)
        for symbol in extra:
            print(f"no Java native method for {symbol} ({exports[symbol]})", file=sys.stderr)
        return 1
    print(f"JNI exports OK ({len(expected)} native methods)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
