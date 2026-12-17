# Mali-G57 PanVK rendering investigation — 2026-12-17

Device: HONOR CRT-NX1 / HNCRT-M2, MediaTek MT6833, Android 15, Mali-G57 MC2, 8 GiB RAM.
Tested renderer: `libvulkan_panfrost.so` (PanVK).
Source branch: `panvk`.

This note records observations from the user's uploaded Aurora log bundle (`logs.zip`). It is diagnostic evidence, not a confirmed root-cause analysis.

## Confirmed: PanVK is actually selected and runs

The log begins with:

```
gpu-host: Vulkan through the driver .../libvulkan_panfrost.so
WARNING: panvk is not a conformant Vulkan implementation, testing use only.
```

The runtime initially refuses the device because it does not expose `shaderOutputLayer` and its compute workgroup limits are 512 rather than 1024. The configured small-floor path then proceeds far enough to create the graphics device:

```
gpu-host: wire 3, region 1024 MiB, ...
gpu-host: surfaces: in place, cached (surface RAM 1024 MiB, linear textures' rows aligned to 64 bytes)
gpu-host: listening on @dev.roxxuv.aurora.gpu
gpu-host: the display: the app shows it
```

Therefore this capture is not merely the earlier no-device failure. PanVK is selected and the guest is submitting graphics work.

## Display-path observations

The log contains:

- 882 presents recorded by the runtime.
- 881 frames reported as presented after the first in the final diagnostic summary.
- One explicit `PanVK acquire fence did not signal (0)` warning.
- One reporting interval with 13 presents asked, 12 released, and 1 dropped.
- A later interval reports 3 frames over 717.53 seconds; the app was mostly idle/disconnected during that interval, so this must not be treated as a sustained FPS benchmark.
- The relay later exited with status 0x9 and frames fell back to the panel link.

The host display code currently waits up to 200 ms for PanVK acquire fences, then drops that frame if the fence does not signal. This is a correctness-preserving policy, but the timeout and fence behavior deserve targeted testing on MediaTek/SurfaceFlinger. Do not remove synchronization or publish an unsignalled buffer to hide the warning.

Relevant code:
- `gpu/host/display_out.hpp`: AImageReader creation, acquire-fence handling, buffer forwarding, release tracking.
- `app/jni/display.c`: SurfaceControl transactions, release fences, frame pacing.
- `app/src/dev/roxxuv/aurora/PanelView.java`: panel refresh-rate request and UI scheduling.

## Runtime degradation and possible corruption leads

The final reims-vgpu diagnostic line reports substantial translation/degradation activity, including:

- `metal2vulkan-degrade-device-color-conversion`: 2,212
- `metal2vulkan-degrade-device-interpolation`: 434
- `metal2vulkan-degrade-device-sampling`: 313
- `metal2vulkan-degrade-srgb-texel-decode`: 316
- `metal2vulkan-degrade-half-texel-conversion`: 294
- `metal2vulkan-degrade-device-denormals`: 475
- `metal2vulkan-degrade-native-half-quantize`: 466
- `pipeline-create-replies-over-16ms`: 168
- `rt-imports-refused`: 33 (all 33 fell back to copies in this capture)
- `rt-over-copies-alignment`: 101
- `rt-over-copies-pitch`: 6
- `rt-presents`: 882

These counters are not proof that any one feature causes black rectangles. They identify high-value test areas.

The existing PanVK display workaround deliberately avoids composer-overlay usage and requests linear RGBA_8888 buffers, because vendor AFBC/tiled layouts have previously appeared black on Mali/MediaTek. Preserve that workaround unless a controlled test demonstrates otherwise.

## Performance interpretation

The log shows long GPU command-buffer durations in some intervals (examples include individual command buffers around 160–200 ms) and pipeline creation replies taking over 16 ms frequently. It also shows a large amount of render translation and shader/pipeline work.

This suggests that shader/pipeline translation and long GPU submissions may contribute to poor frame delivery. A proper benchmark must be taken during a known interactive scene; idle intervals and boot-time compilation must be separated.

Do not infer a stable FPS from the final 717-second idle interval.

## Frame generation feasibility

Aurora's current display path forwards completed AHardwareBuffers from AImageReader to a SurfaceControl layer. It does not currently expose motion vectors or a guest-rendered intermediate-frame API.

True motion-compensated frame generation would require either:
1. Motion vectors/depth from the guest renderer, or
2. A separate optical-flow/interpolation pass over consecutive completed frames.

The second option adds memory bandwidth, GPU work, buffering, and latency. On a Mali-G57 already showing low frame delivery and long command-buffer durations, enabling it unconditionally could make performance worse.

First implement and benchmark a lightweight frame-repeat/pacing mode as a distinct feature (clearly labelled frame duplication, not interpolation). Only prototype optical-flow interpolation behind an experimental toggle after measuring headroom. Never claim duplicated frames are generated/interpolated frames.

## Recommended next experiments

1. Add counters for AImageReader acquire-fence wait duration, timeout count, image acquisition failures, buffer-send failures, and dropped frames. Keep waits off the UI thread.
2. Add per-interval timing for guest present -> AImageReader callback -> relay send -> SurfaceControl transaction -> release fence.
3. Correlate visible black/missing UI with the exact frame and the reims-vgpu degradation counters.
4. Build small graphics regression scenes that exercise RGBA/BGRA, sRGB, half-float, alpha blending, texture sampling, render-to-texture, and partial updates.
5. Investigate shader pipeline cache hit rate and first-use pipeline stalls before changing shader semantics.
6. Investigate the 33 refused imports and 107 over-copies (101 alignment, 6 pitch) to determine whether the fallback-copy path is correct and whether it contributes to corruption or stalls.
7. Keep the existing 64-byte linear-row alignment and no-overlay PanVK path as the baseline until evidence supports changing it.
8. Add frame-rate controls only as an explicit guest target/display request distinction; requested refresh is not the same as delivered FPS.

## Safety / correctness constraints

- Do not fabricate Vulkan feature support to pass the runtime floor.
- Do not remove acquire/release synchronization to chase FPS.
- Do not silently drop the last known-good displayed frame.
- Keep PanVK experimental and preserve a working CPU/system-renderer fallback.
- Keep the user's restorable backup untouched during device testing.
