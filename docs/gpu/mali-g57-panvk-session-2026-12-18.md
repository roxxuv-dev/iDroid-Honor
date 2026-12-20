# Mali-G57 PanVK session — 2026-12-18

Device: HONOR CRT-NX1 / HNCRT-M2, MediaTek MT6833, Android 15, Mali-G57 MC2, 8 GiB RAM.
Capture: 2026-12-18 16:14 GMT+02, from the uploaded Saved Searches.zip.
Source branch: panvk.

This note records measured host diagnostics and the mitigation chosen from them. It is not a benchmark or proof that every visible glitch has the same cause.

Update (2026-12-20): this 2026-12-18 note documents the temporary CPU-compositor experiment. The default has since been restored to full GPU composition (`backboardd` on the GPU, upstream iDroid's `EXPERIMENTAL` path) after the Liquid Glass visual-quality report; CPU screen composition remains an opt-in switch in Settings. See [mali-panvk.md](mali-panvk.md).

## Confirmed renderer state

The normal PanVK attempt is refused because this GPU lacks shaderOutputLayer and reports 512-thread compute workgroup limits where the normal runtime floor expects 1024. The subsequent small-floor attempt succeeds:

- PanVK is loaded from libvulkan_panfrost.so.
- The host creates its device and listens on @dev.roxxuv.aurora.gpu.
- In-place cached surfaces are active, with 64-byte linear texture row alignment.
- CPU placement reports no P-core affinity because the P set is only 2 of 8 CPUs. The host still attempts to raise render-thread priority; the four-core minimum is intentional, so this patch does not force affinity to two CPUs.

The initial no-graphics-device line belongs to the ordinary-floor attempt; it is followed by a successful small-floor start. It is not evidence that the final host failed.

## Strong performance lead: compositor GPU load

In one heavily loaded interval:

- backboardd submitted 8 command buffers in 1.15 s, containing 82 render passes, 485 draws, 16 compute encoders and 72 dispatches.
- The host attributed 1,232.0 ms of GPU execution to those command buffers over the 1.15 s window.
- The frame-hint sample reported 7 frames over 1.12 s with 305.9 ms median swap-to-picture time and 346.1 ms longest.
- The display relayed 7 presents, with 0 dropped and 0 acquire-fence timeouts, but PanVK acquire-fence waits averaged 161.6 ms and reached 173 ms.

A following interval reported 14 frames in 1.15 s, 26.4 ms median and 343.1 ms longest, with acquire-fence waits averaging 50.5 ms and reaching 169 ms.

These measurements point to heavy GPU contention, not a broken fence that should be bypassed. In the same capture, WebKit's own GPU work was much smaller in the sampled intervals. The host's compositor work is therefore a high-value place to reduce pressure.

### Mitigation applied

For a phone that reaches the small-floor PanVK attempt, Aurora now selects the existing APPS mode:

- App processes continue to use PanVK.
- backboardd is excluded from GPU service and composites on the CPU.
- Full-floor PanVK and other device classes keep their existing selection behavior.
- The existing acquire/release fence handling remains unchanged.

This is a measured-workload-based experiment. It may reduce GPU queue pressure, but moves compositor work to the CPU; the result must be checked on the phone under the same interactive scene. If CPU compositing becomes the bottleneck, this split may not help.

## Shader and pipeline cache

The capture reports 478 pipelines created, 437 finished (16,950.2 ms total), 43 first-use waits (3,406.8 ms total; longest 1,393.1 ms), and 363 pipeline-create replies longer than 16 ms. These are pipeline-creation diagnostics, not 478 graphical bugs.

Aurora now gives Mesa's persistent shader cache a 1 GiB limit (the default documented by the exact pinned Mesa revision), selects the Mesa-DB cache backend, and asks Mesa to print cache hit/miss statistics when the host exits. The first boot using the new database starts cold because it does not reuse the old multi-file cache; later boots can reuse entries written into the new cache. Cache hit statistics in a later log will tell us whether this helps.

## Other findings kept safe

- 47 region imports were refused and copied; the capture also counts 146 alignment over-copies (about 4.55 MiB). These require a separate import-path investigation; this change does not alter memory import or copy semantics.
- The PanVK acquire fence still waits for the producer. Do not publish an unsignalled buffer, drop the timeout, or remove synchronization to hide long waits.
- The Android logcat.txt in this capture is empty. The several guest processes that ended with signal 9 cannot be attributed to memory pressure or another cause from this bundle alone.
- The various metal2vulkan-degrade-* counters are translation/precision diagnostics, not a direct count of visual defects. No feature support was fabricated to pass the normal floor.
- The existing no-overlay linear display path and 64-byte surface alignment remain unchanged.

## Validation still needed

The branch CI build and Android unit test must pass. Then compare the same Home Screen/app scrolling workload before and after the small-floor compositor split. Record the next host's Mesa shader-cache hit/miss stats and frame/fence intervals. A successful APK build alone does not prove the phone's workload improved.
