#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build the small set of iOS-side Metal tests used by gpu/tests/panvk-regress.sh.
# Requires Xcode's iPhoneOS SDK and Metal compiler.

set -eu
cd "$(dirname "$0")/.."

OUT=${PANVK_TEST_OUT:-build/panvk-tests}
SHADERS=$OUT/shaders
mkdir -p "$SHADERS" "$OUT"

xcrun -sdk iphoneos metal -mios-version-min=27.0 -c tests/guest/metaltri.metal \
  -o "$SHADERS/metaltri.air"
xcrun -sdk iphoneos metallib "$SHADERS/metaltri.air" -o "$SHADERS/metaltri.metallib"

for name in metaltri metalsurf metalfetch; do
  xcrun -sdk iphoneos clang -arch arm64e -miphoneos-version-min=27.0 -O1 -g \
    -fobjc-arc -framework Foundation -framework IOKit -framework Metal -framework IOSurface \
    -Wl,-sectcreate,__DATA,__metallib,"$SHADERS/metaltri.metallib" \
    -lsqlite3 "tests/guest/$name.m" -o "$OUT/$name"
done

file "$OUT/metaltri" "$OUT/metalsurf" "$OUT/metalfetch"
