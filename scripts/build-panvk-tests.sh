#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds an Android-arm64 Vulkan smoke probe on Linux. No Xcode, iOS SDK, or Metal compiler.
set -eu
cd "$(dirname "$0")/.."

SDK=$ANDROID_HOME
[ -n "$SDK" ] || SDK=$ANDROID_SDK_ROOT
[ -n "$SDK" ] || SDK="$HOME/Android/Sdk"
NDK=$ANDROID_NDK
[ -n "$NDK" ] || NDK="$SDK/ndk/29.0.14206865"
HOST_TAG=$(find "$NDK/toolchains/llvm/prebuilt" -mindepth 1 -maxdepth 1 -type d -printf '%f\n' | head -n 1)
CC="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin/aarch64-linux-android29-clang"
OUT=$PANVK_TEST_OUT
[ -n "$OUT" ] || OUT=build/panvk-tests
SHADERS=$OUT/shaders

command -v glslangValidator >/dev/null 2>&1 || {
    echo "glslangValidator missing; install Ubuntu package glslang-tools" >&2
    exit 1
}
[ -x "$CC" ] || { echo "Android NDK compiler not found: $CC" >&2; exit 1; }

mkdir -p "$SHADERS"
"$CC" -std=c11 -O2 -Wall -Wextra -Werror \
    -I "$NDK/toolchains/llvm/prebuilt/$HOST_TAG/sysroot/usr/include" \
    tools/panvk-tests/panvk-vk-probe.c -ldl -o "$OUT/panvk-vk-probe"

glslangValidator -V --target-env vulkan1.1 \
    -o "$SHADERS/triangle.vert.spv" tools/panvk-tests/triangle.vert
glslangValidator -V --target-env vulkan1.1 \
    -o "$SHADERS/triangle.frag.spv" tools/panvk-tests/triangle.frag

file "$OUT/panvk-vk-probe" "$SHADERS/triangle.vert.spv" "$SHADERS/triangle.frag.spv"
