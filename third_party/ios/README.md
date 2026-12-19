# iOS- and macOS-side binaries

Copied unchanged from the assets of iDroid's official v0.11.0 APK
(https://github.com/tiann/iDroid/releases/tag/v0.11.0, commit
4dd8a9ade0fcb81839612122e55c1730877cf5cc, GPL-3.0-or-later, source there).
APK SHA-256: 27369108944b10dbbcd2ed744eb497fe0f6a691b36a92b3a4f38b01d12616e7c

The directories mirror what `scripts/build-apk.sh` reads from `build/`: `assets/camera` as
`camera`, `assets/gpu` as `gpu/bundle`, `assets/gpu-watch` as `gpu/bundle-watch`,
`assets/gpu-mac` as `gpu/bundle-mac`, `assets/audio` as `guest-audio`, `assets/audio-mac` as
`guest-audio-mac`, `assets/gamepad` as `guest-gamepad`, `assets/daemons` across
`guest-installer`, `guest-dns` and `guest-location`, `assets/daemons-mac` as
`guest-installer/idroid-mac-input` and `guest-dns/idroid-dns-mac`, and `assets/share` as
`guest-installer/share`. They stand in for the macOS build job, which needs Xcode.
