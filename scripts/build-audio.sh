#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Builds the guest audio driver (guest/audio: a CoreAudio server plug-in, arm64e) into
# build/guest-audio/iDroidAudio.driver (iOS SDK) and build/guest-audio-mac/iDroidAudio.driver
# (macOS SDK, Contents/MacOS bundle layout), as they go into the root's /Library/Audio/Plug-Ins/HAL.
set -e
cd "$(dirname "$0")/.."
O=build/guest-audio/iDroidAudio.driver
rm -rf "$O" && mkdir -p "$O"
xcrun -sdk iphoneos clang -arch arm64e -miphoneos-version-min=27.0 -O1 -g -Wall -Wno-unused-parameter -bundle \
  -framework CoreFoundation -framework CoreAudio -lobjc guest/audio/idroid_audio.c -o "$O/iDroidAudio"
rm -rf "$O/iDroidAudio.dSYM"
# dyld loads nothing unsigned; any signature does (ad hoc, in the binary).
codesign -f -s - "$O/iDroidAudio" 2>/dev/null
cp guest/audio/Info.plist "$O/Info.plist"
ls -l "$O"
