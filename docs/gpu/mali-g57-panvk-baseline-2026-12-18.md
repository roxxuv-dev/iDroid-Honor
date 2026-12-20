# Mali-G57 PanVK baseline — 2026-12-18

Device: HONOR CRT-NX1 / HNCRT-M2, MediaTek MT6833, Android 15, Mali-G57 MC2,
8 GiB RAM. Renderer: bundled Mesa PanVK (`libvulkan_panfrost.so`, r10).

This note fixes the known-good build and records why the metadata-corrected
rebuild is safe to install over it. It makes no claim about phone-side
performance of the later compositor/cache changes until a new `files/gpu-host.log`
confirms them.

## Known-good build and current tip

| Build | Run | Commit | APK SHA-256 |
| --- | --- | --- | --- |
| [#90](https://github.com/roxxuv-dev/iDroid-Honor/actions/runs/50332882610) | `50332882610` | `17cbd5d` Keep PanVK compositor setting visible when selected | `250e71f1669b3258faf90fb00018c5022c262fc07304ae966b1665349f6a8fdf` |
| [#93](https://github.com/roxxuv-dev/iDroid-Honor/actions/runs/50352771388) | `50352771388` | `d2e5993` gpu: restore bundled PanVK r10 metadata | `54220844a32368bf0d3484e02da47f599e16fac52444e7bf739968a26db487d4` |

Build #90 is the device-known-good baseline. Build #93 is the signed rebuild
of the current `panvk` tip: it adds the UI visibility change, test-only commit
`b34a023`, and the restored `meta.json`, and its native GPU libraries are
byte-identical to #90. Runs #90, #92 (`b34a023`), and #93 all completed with
conclusion `success` in GitHub Actions. The #93 artifact name is
`Aurora-Honor-d2e5993`, and its downloaded APK matches the published
`.apk.sha256` and the CI log hash.

Keeping both APKs available lets a test boot fall back to the older artifact
without rebuilding. The two files were verified locally under `investigation/`
outside this repository.

## Signing compatibility

Both #90 and #93 report the same v2 and v3 signer certificate:

```
SHA256: 82:7A:D9:E3:B0:51:F3:2D:EE:1C:B6:0E:B7:95:38:2A:10:75:B7:F4:12:4E:C7:68:1B:CA:48:C6:1D:3F:18:9F
subject: CN=Aurora, OU=iDroid, O=Roxxuv, L=Alexandria, C=EG
```

That certificate matches the local `build/debug.keystore` used by the
workflow's `ANDROID_KEYSTORE` secret. #93 is therefore an in-place upgrade over
#90 (Android keeps the app's data on the same-signer update), and switching
back to #90 with the same-key signature is also compatible.

## Byte-identical native libraries

The APKs contain identical native libraries:

| Library | SHA-256 (both #90 and #93) |
| --- | --- |
| `lib/arm64-v8a/libvulkan_panfrost.so` | `80acd461bdf07f5fb99af5c7f516e272103340b6775c22dcd347a6d418c7ac0d` |
| `lib/arm64-v8a/libgpuhost.so` | `87c69b6a1d21a785f5615d54f99154329818e0f03b77fb484d116c0871c2445c` |
| `lib/arm64-v8a/libreims_vgpu.so` | `dc7beae831981f9f98e5d68d45593261a818a7eaeb14160a8503091bf4e13ac7` |
| `lib/arm64-v8a/libreims_vgpu_compile.so` | `eb3c9480c0c4dfeb9f05ce3afb0cadc70528799936272c3e4d72e9f49a79318f` |

Comparing zip entries, the only differences between #90 and #93 are
`AndroidManifest.xml`, `classes.dex`, and `META-INF/{ANDROIDD.RSA,ANDROIDD.SF,MANIFEST.MF}`.
The bundled PanVK blob matches `third_party/panvk/libvulkan_panfrost.so` and has
not changed since `f819ca6`.

The binary identifies itself once as `Mesa 27.0.0-devel (git-58f2c55854)`; the
r11 string `f434375` does not occur. `third_party/panvk/meta.json` now describes
this same binary: name `Mesa 27.0.0-devel-58f2c55`, `packageVersion` `11`,
`driverVersion` `Vulkan 1.3.363`.

## Source pins and CI provenance

`gpu/sources.lock` pins the GPU sources built by CI:

- `reims-vgpu` `35ae0d81e4ed4563c852cbee201f7913cca32817`
- `metal2vulkan` `13d88d6e636b3b8052906604d8ec29a11eb212ec`
- `libadrenotools` `8fae8ce254dfc1344527e05301e43f37dea2df80`
- `mesa` `fe24cbaefe403aad62f8f4705612a68cbf68cc9a`

The #93 log confirms Mesa `fe24cbae...` and libadrenotools `8fae8ce2...`.

### Metadata correction and cache key

Commit `e7973e4` changed `meta.json` to r11 values (`f434375`,
`packageVersion` `14`, `driverVersion` `Vulkan 1.4.370`) for a swap that was
never used on the phone. Commit `4509c70` returned the workflow to the bundled
r10 binary and added the bundled driver name/hash to the driver cache key, but
left `meta.json` wrong. Commit `d2e5993` restored `meta.json` to match the
bundled r10 blob.

The driver cache key in `.github/workflows/apk.yml` hashes
`third_party/panvk/**`, so changing `meta.json` invalidated the driver cache.
Run #93 missed the key
`driver-bundled-panvk-58f2c55-29.0.14206865-a23cf930a2103e7332bf562ca9f0a9f17b0e45aa54b6b47894da3ce74b7d4d90`,
rebuilt the driver from the pinned sources, and saved that key successfully.
`meta.json` is not read by the app/driver build; it is provenance metadata and
part of the cache hash. Because the workflow ignores `**/*.md`, docs-only pushes
do not start a new APK run.

## Configuration carried by the baseline

- The full-floor PanVK attempt is refused on this GPU (no `shaderOutputLayer`,
  512-thread compute workgroup limit); the small-floor attempt with
  `M2V_SMALL_FLOOR=1` is the working path.
- For phones on the small-floor PanVK path, these 2026-12-18 baseline APKs
  defaulted the experimental setting `gpu_panvk_cpu_compositor=true`: app
  processes used PanVK while `backboardd` composited on the CPU. After the
  Liquid Glass quality report, the default was restored to full GPU composition
  (`gpu_panvk_cpu_compositor=false`, upstream iDroid's `EXPERIMENTAL` path,
  with `backboardd` on the GPU); CPU screen composition remains available as
  an opt-in fallback switch in Settings. The switch is shown whenever PanVK is
  selected or carried, and takes effect on the next host start.
- The display path is unchanged: linear RGBA_8888 `AImageReader` buffers
  without `COMPOSER_OVERLAY`, 64-byte linear row alignment, no composer overlay,
  and polling of the PanVK acquire fence; a fence that does not signal within
  200 ms drops that frame without publishing it.
- Mesa-DB persistent shader cache is enabled with a 1 GiB budget
  (`MESA_DISK_CACHE_DATABASE=1`, `MESA_SHADER_CACHE_SHOW_STATS=true`), along
  with `MESA_VK_ENABLE_SUBMIT_THREAD=1` and
  `PAN_I_WANT_A_BROKEN_VULKAN_DRIVER=1`. The small-floor path keeps the request
  at 60 Hz.

The 2026-12-18 host capture (which reported 478 pipelines created, 437
finished, 43 first-use waits, 363 replies over 16 ms, 47 refused/copied
imports, and 146 alignment over-copies) predates the compositor split and the
Mesa-DB cache change. It is evidence for the investigation, not a measurement
of this baseline.

## r11 isolation

r10 → r11 is three Mesa commits (`8f4647a`, `ee0196c`, `f434375`, 118 files).
The upstream r11 PR touches 6 files (+139/−25) over base `58f2c55854`, head
`4a3889ec`; a copy of those patches was kept with the investigation notes.
r11 is not bundled in this tree, has not been built into an APK here, and has
not been measured on the phone. Do not swap the bundled driver or start an r11
candidate until the next device log shows where r10's remaining cost sits
(see [mali-g57-panvk-diagnostics.md](mali-g57-panvk-diagnostics.md)).

## Verified versus outstanding

Verified: #90/#92/#93 GitHub Actions runs succeeded; the #93 APK hash matches
CI; both APKs share the signer certificate and keystore; all four native
libraries are byte-identical; the bundled driver and `meta.json` describe r10;
the local branch was clean at `d2e5993` when this note was written.

Outstanding: the phone-side effect of CPU compositing and the Mesa-DB cache, and the actual
pipeline/allocation/fence breakdown, require a fresh `files/gpu-host.log` from the device. A
green CI build alone proves none of those. The first capture after this note is analyzed in
[mali-g57-panvk-boot-2026-12-18.md](mali-g57-panvk-boot-2026-12-18.md); it attributes the
62–72 s boot to guest-side gaps, not GPU host work.
