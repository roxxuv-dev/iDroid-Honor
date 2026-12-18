# Reading Mali-G57 PanVK diagnostics

This is the collection and reading guide for the next Honor 90 Lite
(Mali-G57 MC2, PanVK) boot log, starting from the verified baseline in
[mali-g57-panvk-baseline-2026-12-18.md](mali-g57-panvk-baseline-2026-12-18.md).
The goal is to account for the slow pipeline and allocation work with the
counters that already exist before adding instrumentation or testing r11.

## What to capture

Use the normal app with the baseline APK. Reproduce the same interactive
workload as before: boot, wait for the Home Screen to settle, then scroll the
Home Screen and open and scroll an app long enough for several one-second
display intervals.

The first boot after installing the baseline starts the new Mesa-DB cache cold.
A later boot with the same APK and cache directory is the warm-cache comparison.
If possible capture both, one log each, and label them:

- first boot after install (cold Mesa-DB cache);
- second boot (warm Mesa-DB cache) with the same scrolling workload.

Export the log with Aurora's Share Logs, which includes `files/gpu-host.log`
and, since commit `b86d956`, the boot trace `files/aurora-boot.log`, the state
files `files/gpu-driver` and `files/display-mode`, and the setup logs. Earlier
builds listed those files in `device.txt` but omitted them from the ZIP.
The app clears `gpu-host.log` the next time it starts the host, so take the log
before restarting the app or rebooting.

The first baseline capture is read in
[mali-g57-panvk-boot-2026-12-18.md](mali-g57-panvk-boot-2026-12-18.md): its
62–72 s boot was dominated by guest-side gaps, while boot-side host pipeline
and allocation work stayed in the hundreds of milliseconds.

For a targeted decomposition run only, `files/gpu-host.args` can add the
compile line's render-parts breakdown (one argument per line, replacing the
default `-v`):

```
-v
--env
REIMS_VGPU_LOG=warn,reims_vgpu::graphics::compile=debug
```

That adds a debug line per compile and costs frame rate; do not use it for the
headline before/after measurement. Without it, `gpu-host.log` still gets the
degradation counts and `rt-diag` lines at host exit, reset, or `SIGUSR1`.

## Lines to read in `gpu-host.log`

All `reims-vgpu:` lines carry a UTC timestamp prefix; search by substring.

### 1. Mesa cache state

With `MESA_SHADER_CACHE_SHOW_STATS=true`, Mesa prints cache statistics when the
host process exits. Check whether they are present in the log and whether it
was a cold or warm run. The exact wording/prefix from this Mesa revision has
not been verified locally, so search near the end of the log for Mesa cache
statistics rather than a fixed prefix.

On the `reims-vgpu: degradation counts:` line, these codes describe the same
cache from rt's side (absent codes are zero):

- `rt-pipeline-cache-bytes-most` — largest pipeline-cache blob seen; starts at
  the seeded blob size. A value stuck at the seed size while work repeats can
  mean writes were skipped.
- `rt-creations-before-seed` — Vulkan pipelines created before the blob was
  loaded; those bypass the cache and recompile on a later run.
- `rt-pipeline-caches-replaced` — the reaper replaced the cache with an empty
  one after it passed the 256 MiB bound; old entries can compile again.
- `rt-pipeline-cache-writes-skipped` — writes of cache data over the blob
  skipped because the data was past the bound; the on-disk blob keeps older
  contents.
- `rt-pipeline-cache-looks-skipped` — reaper looks skipped while creations were
  active.
- `rt-cache-writes-dropped`, `rt-cache-bytes-written` — cache persistence
  writes dropped or written.

A cold first boot is expected to show more compile work than a warm second
boot; compare like workloads.

### 2. Pipeline creates and where the time went

Guest-visible create waits on the counts line:

- `pipeline-create-replies` — replies posted for render, mesh render, and
  compute creates.
- `pipeline-create-reply-ns`, `pipeline-create-reply-max-ns` — summed and
  longest wait from the host taking a create to posting its reply.
- `pipeline-create-replies-over-16ms` — replies that took 16 ms or more.
- `pipeline-create-waiting-ns` — wall time during which at least one create
  was waiting (the union of the waits, not their sum).

Compile-pool pipeline line:

```
reims-vgpu: rt-diag pipelines: N created; finished N (X ms); first-use waits N (X ms, longest Y ms),
of a compute variant ...; of lines ...; of an unfinished main pipeline ...; made ahead N (X ms)
```

This separates driver pipelines created on the compile thread after the reply
(`finished ...`) from first-use waits (a draw or dispatch needing a pipeline
that was not ready), including waits for a compute variant, line pipelines, and
an unfinished main pipeline. "made ahead" is speculative work.

rt counters on the counts line:

| Area | Codes |
| --- | --- |
| Driver create call only | `rt-pipeline-creation-ns`, `rt-pipelines-created`, `rt-pipelines-linked`, `rt-libraries-made` |
| Render make breakdown | `rt-render-content-makes`, `rt-render-content-make-ns`, `rt-render-content-make-max-ns`, `rt-front-libraries-made`, `rt-front-libraries-found`, `rt-front-library-ns`, `rt-front-library-max-ns`, `rt-back-libraries-made`, `rt-back-libraries-found`, `rt-back-library-ns`, `rt-back-library-max-ns`, `rt-pipeline-link-ns`, `rt-pipeline-link-max-ns` |
| Translation | `rt-translations`, `rt-translations-loaded`, `rt-translation-ns`, `rt-render-translation-ns`, `rt-fragment-lowerings`, `rt-fragment-lowering-ns` |
| Deferred finish and first-use | `rt-finished-pipelines`, `rt-finished-pipeline-ns`, `rt-first-use-variant-waits`, `rt-first-use-variant-wait-ns`, `rt-first-use-variant-wait-max-ns`, `rt-first-use-unfinished-waits`, `rt-first-use-unfinished-wait-ns`, `rt-first-use-unfinished-wait-max-ns` |

How to decompose without new instrumentation:

1. `rt-pipeline-creation-ns` is the time inside the Vulkan pipeline-create
   calls, measured after access to the pipeline cache is acquired. It excludes
   the wait for the cache lock.
2. Front-library, back-library, and link totals come from those same create
   paths and include the cache-lock wait where they waited. The reaper holds
   the cache's exclusive lock while calling `vkGetPipelineCacheData`; creations
   wait for it before starting their create timer.
3. `rt-render-content-make-ns` covers everything before a render content's
   first `VkPipeline`, including translation/module setup; the front/back/link
   totals explain the driver-create portion inside it.
4. Guest reply waits (`pipeline-create-reply-ns`) measure take-to-reply on the
   compile pool. `rt-finished-pipeline-ns` and first-use waits measure work that
   lands after the reply (the main pipeline's deferred finish and command
   buffer use). If first-use waits are large, the guest is stalling at draw or
   dispatch time even if creates reply quickly.
5. If front/back/link totals are much larger than `rt-pipeline-creation-ns`
   plus translation time, suspect cache-lock contention; the per-compile debug
   line reports `pipeline cache lock waits X.X ms` and how many other compiles
   ran beside it, so use it only for attribution when the aggregate points
   there. If `rt-pipeline-creation-ns` dominates inside create calls, the cost
   is Mesa's pipeline compilation itself. If translation/`rt-render-translation-ns`
   dominates, it is runtime translation instead.

### 3. Allocation and take costs

These lines appear in the `rt-diag` block:

```
reims-vgpu: rt-diag consumer allocations: N calls, X ms in all, longest Y ms; block-maker waits N, longest Y ms
reims-vgpu: rt-diag allocation sites, longest call first: texture ..., texture-block ..., ring-block ..., staging-region ..., zero-source ..., shared-take ..., private-take ...
reims-vgpu: rt-diag timed take parts: takes ..., take-lock-waits ..., take-makes ..., take-maps ..., maker-makes ..., zero-writes ..., long-take-zero-writes ...; maker allocations X ms, maker yields X ms; queue-routes ...; doorbells ...
reims-vgpu: rt-diag exported-block makes: N calls, N over 5 ms, longest X ms of N bytes
```

`consumer allocations` counts `vkAllocateMemory` calls made on the host's
threads through rt (blocking the caller) and waits on rt's block maker.
`allocation sites` splits the memory calls by site and shows each site's call
count, bytes, longest call, and whether the longest call was made or already
ahead. `timed take parts` separates lock waits, map/create work, maker work,
and zero-writes for rings/staging/zero source. The host's display interval
lines (section 5) are where the same waits show up as late frames.

### 4. Imports and over-copies

From the counts line and `rt-diag`:

- `rt-imports-refused`, `rt-over-copies`, `rt-over-copy-bytes`,
  `rt-over-copies-imported`, `rt-over-copy-bytes-imported`,
  `rt-over-copy-bytes-shared`, `rt-over-copy-bytes-private`, and
  `rt-over-copies-<cause>` / `rt-over-copy-bytes-<cause>` (for example
  `alignment`, `pitch`, `spilled`, `linear`, `surface`, `dedicated`).
- `reims-vgpu: rt-diag imports: ...` lists imported blocks by origin.
- `reims-vgpu: rt-diag over-texture: ...` lists textures kept over an imported
  block with their use counts.
- `reims-vgpu: rt-diag frames: ...` reports over-copies per presented frame
  (mean, worst, and the distribution).

The 2026-12-18 capture counted 47 refused/copied imports and 146 alignment
over-copies (~4.55 MiB). Treat that as a separate import-path question unless
the next log shows it consuming meaningful frame time.

### 5. Frame delivery and fences

The host prints these at most once per second while frames flow or drop:

```
gpu-host: the display: N frames to the app in X s (P presents asked, R released, D dropped: T acquire-fence timeouts, S send failures; H held; A acquires failed; W waits for release avg X ms max Y ms; F fence waits avg X ms max Y ms)
gpu-host: the frame hint: N frames in X s took Y ms from swap to picture at the median (longest Z) against T ms; N threads
```

and per-event warnings:

```
gpu-host: the display: PanVK acquire fence did not signal after N ms (poll=..., revents=...)
gpu-host: the display: PanVK acquire fence waited N ms
```

(The second warning is printed for fence waits of 4 ms or more.)

Use intervals from the interactive scrolling workload, not idle or disconnect
periods. A long acquire-fence wait means PanVK's GPU work had not finished;
timeouts count dropped frames. Release waits mean the reader's held images
were not yet returned. A growing held/release wait points at the display relay
or SurfaceFlinger rather than shader compilation; large fence waits with low
pipeline work point at GPU execution. Keep the fence waits and timeouts intact:
they are the evidence, not the bug.

### 6. Refusals and degradations

`reims-vgpu: rt-diag gaps:`, `refusals:`, and `refusal-keys:` group runtime
refusals and limits. `metal2vulkan-degrade-*` counters are translation/precision
diagnostics, not a count of visual defects. Refused imports or translation
fallbacks do not by themselves explain a slow frame; correlate them with the
costs above.

## Decision order after the log arrives

1. Compare cold and warm boots: did the Mesa-DB cache reduce
   `rt-pipelines-created`, `pipeline-create-reply-ns`, and translation or
   render-make time? Check `rt-creations-before-seed`,
   `rt-pipeline-caches-replaced`, and `rt-pipeline-cache-writes-skipped`.
2. Split the remaining pipeline cost into translation, front/back compile,
   link, cache-lock wait, compile-pool queueing, and first-use/finish stalls
   using the counters in section 2.
3. Split allocation/take time with `rt-diag` sections 3 and 4; check whether
   the longest calls line up with frame stalls in the display intervals.
4. Check display/fence intervals to see whether frames are late in the GPU
   queue or in the relay/reader.
5. Only if the existing counters cannot separate the dominant bucket, add the
   smallest targeted instrumentation. Only if the evidence points at a Mesa
   compiler/cache change covered by r11 should an isolated r11 APK be built
   and compared, with the verified baseline APK kept available and signing
   re-checked.

Never weaken fences, remove waits, publish an unsignalled buffer, fabricate
frame support, or swap GPU libraries as a substitute for this evidence.
