// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Per-second stage timings for the panel path on the app side: the link payload read, the
 * bitmap copy and the hardware-canvas draw (wait for the draw lock, canvas lock, drawing and
 * unlock), with how many of the draws were generated fake frames. The once-a-second line
 * written to perf.log and the compact PerformanceOverlay line are meant to sit beside
 * kernel/hostlink.cpp's panel-link line in ikernel.log.
 *
 * The app's reader and main threads feed it; a daemon thread drains the window once a second.
 */
final class PerfLog {
    static final class Stage {
        static final Stage ZERO = new Stage(0, 0, 0);
        final long count;
        final long totalNanos;
        final long maxNanos;

        Stage(long count, long totalNanos, long maxNanos) {
            this.count = count;
            this.totalNanos = totalNanos;
            this.maxNanos = maxNanos;
        }

        long avgNanos() {
            return count == 0 ? 0 : (totalNanos + count / 2) / count;
        }
    }

    static final class Snapshot {
        static final Snapshot EMPTY = new Snapshot(0, Stage.ZERO, Stage.ZERO, Stage.ZERO,
                Stage.ZERO, Stage.ZERO, Stage.ZERO, Stage.ZERO, 0);

        final long elapsedMs;
        final Stage read, copy, drawTotal, drawWait, drawLock, drawRender, drawPost;
        /** Draws made by frame generation this window, also counted in {@link #drawTotal}. */
        final long generated;

        Snapshot(long elapsedMs, Stage read, Stage copy, Stage drawTotal, Stage drawWait,
                Stage drawLock, Stage drawRender, Stage drawPost, long generated) {
            this.elapsedMs = elapsedMs;
            this.read = read;
            this.copy = copy;
            this.drawTotal = drawTotal;
            this.drawWait = drawWait;
            this.drawLock = drawLock;
            this.drawRender = drawRender;
            this.drawPost = drawPost;
            this.generated = generated;
        }

        boolean hasActivity() {
            return read.count > 0 || copy.count > 0 || drawTotal.count > 0 || generated > 0;
        }

        String overlayLine() {
            return "ms: Rd " + ms(read.avgNanos()) + " Cp " + ms(copy.avgNanos())
                    + " Dr " + ms(drawTotal.avgNanos()) + " | lk " + ms(drawLock.avgNanos())
                    + " rn " + ms(drawRender.avgNanos()) + " pst " + ms(drawPost.avgNanos())
                    + " | fake " + generated;
        }

        String logLine(String timestamp) {
            long fpsTenths = elapsedMs > 0 ? (read.count * 10000L + elapsedMs / 2) / elapsedMs : 0;
            return timestamp + "  perf " + elapsedMs + " ms: frames " + read.count
                    + " (" + (fpsTenths / 10) + "." + (fpsTenths % 10) + " fps) draws "
                    + drawTotal.count + " (" + generated + " fake)"
                    + " | read avg " + ms(read.avgNanos()) + " max " + ms(read.maxNanos)
                    + " ms; copy avg " + ms(copy.avgNanos()) + " max " + ms(copy.maxNanos)
                    + " ms; draw avg " + ms(drawTotal.avgNanos()) + " max " + ms(drawTotal.maxNanos)
                    + " ms (wait avg " + ms(drawWait.avgNanos()) + " max " + ms(drawWait.maxNanos)
                    + "; lock avg " + ms(drawLock.avgNanos()) + " max " + ms(drawLock.maxNanos)
                    + "; render avg " + ms(drawRender.avgNanos()) + " max " + ms(drawRender.maxNanos)
                    + "; post avg " + ms(drawPost.avgNanos()) + " max " + ms(drawPost.maxNanos)
                    + " ms)";
        }
    }

    private static final class Counter {
        long count, totalNanos, maxNanos;

        void add(long nanos) {
            if (nanos < 0) nanos = 0;
            count++;
            totalNanos += nanos;
            if (nanos > maxNanos) maxNanos = nanos;
        }

        Stage take() {
            Stage s = new Stage(count, totalNanos, maxNanos);
            count = totalNanos = maxNanos = 0;
            return s;
        }
    }

    private static final Object LOCK = new Object();
    private static final Counter read = new Counter(), copy = new Counter();
    private static final Counter drawTotal = new Counter(), drawWait = new Counter();
    private static final Counter drawLock = new Counter(), drawRender = new Counter();
    private static final Counter drawPost = new Counter();
    private static long generated;
    private static long windowStart = System.nanoTime();
    private static volatile Snapshot latest = Snapshot.EMPTY;
    private static boolean started;
    private static File logFile;

    private PerfLog() {}

    static void addRead(long nanos) { synchronized (LOCK) { read.add(nanos); } }

    static void addCopy(long nanos) { synchronized (LOCK) { copy.add(nanos); } }

    static void addDrawTotal(long nanos) { synchronized (LOCK) { drawTotal.add(nanos); } }

    static void addDrawWait(long nanos) { synchronized (LOCK) { drawWait.add(nanos); } }

    static void addDrawLock(long nanos) { synchronized (LOCK) { drawLock.add(nanos); } }

    static void addDrawRender(long nanos) { synchronized (LOCK) { drawRender.add(nanos); } }

    static void addDrawPost(long nanos) { synchronized (LOCK) { drawPost.add(nanos); } }

    /** One draw made by frame generation (the draw's own timings go through the draw counters too). */
    static void addGenerated() { synchronized (LOCK) { generated++; } }

    static Snapshot latest() { return latest; }

    /** The window's totals since the previous drain; internal, also used by PerfLogTest. */
    static Snapshot drain() {
        synchronized (LOCK) {
            long now = System.nanoTime();
            long elapsedNs = Math.max(0L, now - windowStart);
            long elapsedMs = elapsedNs / 1_000_000L;
            long generatedCount = generated;
            generated = 0;
            Snapshot s = new Snapshot(elapsedMs, read.take(), copy.take(), drawTotal.take(),
                    drawWait.take(), drawLock.take(), drawRender.take(), drawPost.take(), generatedCount);
            if (elapsedMs == 0 && s.hasActivity()) {
                s = new Snapshot(1, s.read, s.copy, s.drawTotal, s.drawWait, s.drawLock,
                        s.drawRender, s.drawPost, s.generated);
            }
            if (s.hasActivity()) latest = s;
            windowStart = now;
            return s;
        }
    }

    static void resetForTest() {
        synchronized (LOCK) {
            read.take();
            copy.take();
            drawTotal.take();
            drawWait.take();
            drawLock.take();
            drawRender.take();
            drawPost.take();
            generated = 0;
            windowStart = System.nanoTime();
            latest = Snapshot.EMPTY;
        }
    }

    /** Starts the once-a-second writer to `file` (files/perf.log): one daemon thread per process. */
    static void start(File file) {
        synchronized (LOCK) {
            if (started || file == null) return;
            started = true;
            logFile = file;
            windowStart = System.nanoTime();
        }
        Thread writer = new Thread(PerfLog::writerLoop, "perf-log");
        writer.setDaemon(true);
        writer.start();
    }

    private static void writerLoop() {
        SimpleDateFormat stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        while (true) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
            Snapshot s = drain();
            if (!s.hasActivity()) continue;
            File file = logFile;
            if (file == null) continue;
            String line = s.logLine(stamp.format(new Date())) + "\n";
            try (FileWriter w = new FileWriter(file, true)) {
                w.write(line);
            } catch (IOException ignored) {
                // A missing directory or full disk must not disturb the panel.
            }
        }
    }

    private static String ms(long nanos) {
        long tenths = (nanos + 50_000L) / 100_000L;
        return (tenths / 10) + "." + (tenths % 10);
    }
}
