# Mali-G57 PanVK boot timeline — 2026-12-18

Device: HONOR CRT-NX1 / HNCRT-M2, MediaTek MT6833, Android 15, Mali-G57 MC2,
8 GiB RAM. Capture: `logs.zip` exported through Settings → Share logs at
20:43 GMT+2 from build `b86d956` (installed in place over #93); its four GPU
native libraries are byte-identical to #93.

The bundle contains the boot from 20:10:40 to 20:14:35 GMT+2. `aurora-boot.log`
and `device.txt` use local time (GMT+2, so UTC+2); `gpu-host.log` uses UTC.
`gpu-driver` records `panvk` and the Android fingerprint; `display-mode` records
`1170x2586@3`. `logcat.txt` is empty, and `ikernel.log` / `ikernel.previous.log`
are shutdown dumps without timestamps.

## Aligned boot timeline

`BOOT requested` is 20:10:40 local / 18:10:40 UTC.

| Local (GMT+2) | UTC | After `BOOT requested` | Event |
| --- | --- | --- | --- |
| 20:10:40 | 18:10:40 | 0 s | `aurora-boot.log`: `BOOT requested; safe=false; renderer=GPU` |
| 20:10:41 | 18:10:41 | ~1–2 s | Preparing guest command. The full-floor PanVK attempt is refused at 18:10:41.903Z (`no graphics device (status 5)`). |
| 20:10:42 | 18:10:42 | ~2.4 s | Small-floor PanVK host comes up at 18:10:42.364Z in APPS mode; `ikernel` starts as pid 26306. |
| 20:10:52–53 | 18:10:52–53 | ~12–13 s | `panel.sock`, `audio.sock`, and `volume.sock` are created (`device.txt` mtimes); no GPU client calls have arrived yet. |
| ~20:11:17 | 18:11:17.714–18.238 | ~37.7–38.2 s | First GPU work: 13 new render/compute pipelines (174 pipeline precision notes) in 0.52 s; SpringBoard's first call window is 68 calls in 1.29 s (407.5 ms host time); GeneralMapsWidg opens and does its initial ~3.6 s of calls/blits. |
| 20:11:40 | 18:11:40 | ~60 s | `orientation-lock`, `orientation-lock.synced`, and `quick-actions.fifo` mtimes. |
| 20:11:42.478–.856 | 18:11:42.478–.856 | ~62.5–62.9 s | Main SpringBoard UI pipeline wave: 12 render pipelines (`Clear`, `Grid`, `Icon`, `GlyphWithNormalHalo`, `Polygon*`, `Ribbon*`, `ImageCopy`), 167 pipeline precision notes. This aligns with the reported 62 s mark. |
| 20:11:50.549 | 18:11:50.549 | ~70.5 s | MercuryPosterEx opens; `celosia` (wallpaper) pipeline is compiled (19 notes); surfaces 12–15 (12 MiB each) appear and MercuryPosterEx starts its initial render passes. The 72 s "fully open" mark falls in this initial UI work. |
| 20:13:26–20:13:47 | 18:13:26.446–18:13:47.203 | ~166–187 s | After a quiet span, WebKit (client 5, opened after the 18:12:42 count line) compiles 8 render pipelines (90 precision notes); MobileSafari opens near the end. This is later app use, not boot. |
| 20:14:35 | 18:14:35 | ~235 s | `ikernel` exits with status 72, `rebootMarker=halt`; guest requested shutdown (the same normal exit status as the earlier sessions in the boot trace). |
| 20:14:36 | 18:14:36.179 | ~236 s | `gpu-host` writes its final `rt-diag` and count report. |

## Where the 62–72 s went on the host

The GPU host is idle, not busy, during the long silent intervals:

- Host up at 18:10:42.364Z to the first precision note at 18:11:17.714Z is
  35.35 s with no GPU client calls.
- After the first burst ends at 18:11:18.238Z, no timestamped pipeline work
  appears until 18:11:42.478Z (24.24 s). The untimestamped GeneralMapsWidg
  block in between reports only 2.19 s + 1.38 s of calls (the latter includes
  3 completion waits totaling 2.98 s), and SpringBoard's next call batch spans
  a 28.01 s window. The host's longest pipeline-create reply by then was
  57.9 ms and its longest render-content make was 41.0 ms, so this gap is not
  host-side compile or allocation work.

Host counters confirm the small boot-side cost:

- At the 60 s host report (18:11:42.381Z, just before the main UI wave):
  14 pipeline-create replies totaling 140.9 ms (longest 57.9 ms, one over
  16 ms); 6 driver pipelines created and finished (10.8 ms); 6 render-content
  makes totaling 76.7 ms (longest 41.0 ms); 42 passes with 13.2 ms of GPU time.
- At the 120 s report (covering the 62.5 s UI wave and the 70.5 s wallpaper
  wave): 51 replies cumulative (326.1 ms total, longest still 57.9 ms);
  25 pipelines created and finished (21.1 ms finished); 25 render-content
  makes totaling 233.9 ms.
- Whole 3 m 55 s session at exit: 73 replies / 656.1 ms (longest 57.9 ms,
  8 over 16 ms); 52 pipelines created, 47 finished (46.6 ms); 47 render-content
  makes (512.8 ms, longest 41.0 ms); first-use waits 5 calls / 7.0 ms (longest
  6.0 ms); 15 consumer allocations / 299.9 ms (longest 191.5 ms); maker makes
  32 calls / 625.1 ms (longest 147.3 ms). These are session totals, not
  boot-only, and none can cover a 24 s silence.

No Mesa shader-cache hit/miss statistics were printed in `gpu-host.log`.
`rt-pipeline-cache-bytes-most` is 7,647,568 bytes at the first report and does
not change afterwards; the capture cannot establish cache effectiveness.

## Conclusion

The 62–72 s boot is dominated by guest-side work or waits, not by GPU host
pipeline compilation, memory allocation, or fenced presentation. The APPS-mode
capture has no display-interval or fence lines, as expected. The first unexplained
span is ikernel/guest startup after `ikernel` starts (~35 s); the second is the
~24 s gap after the first SpringBoard/widget GPU activity before the main UI
wave. Neither is attributable from the current logs.

Do not swap to r11 or change GPU waits/fences on account of this capture: the
evidence does not point at the GPU host. Chasing the remaining delay needs
guest-side boot milestones (for example timestamps around SpringBoard startup and
`home-ready`) or a repeat capture with the same APK to see whether the two gaps
recur.
