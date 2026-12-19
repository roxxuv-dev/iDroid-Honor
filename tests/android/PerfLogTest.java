// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

public class PerfLogTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void checkStage(PerfLog.Stage s, long count, long avgNanos, long maxNanos, String what) {
        check(s.count == count, what + " count " + s.count);
        check(s.avgNanos() == avgNanos, what + " avg " + s.avgNanos());
        check(s.maxNanos == maxNanos, what + " max " + s.maxNanos);
    }

    public static void main(String[] args) {
        PerfLog.resetForTest();
        check(!PerfLog.latest().hasActivity(), "fresh log has no activity");
        PerfLog.addRead(2_000_000L);
        PerfLog.addRead(4_000_000L);
        PerfLog.addCopy(6_000_000L);
        PerfLog.addDrawTotal(20_000_000L);
        PerfLog.addDrawTotal(10_000_000L);
        PerfLog.addDrawWait(-5L);
        PerfLog.addDrawWait(1_000_000L);
        PerfLog.addDrawLock(3_000_000L);
        PerfLog.addDrawRender(10_000_000L);
        PerfLog.addDrawRender(4_000_000L);
        PerfLog.addDrawPost(5_000_000L);
        PerfLog.addGenerated();
        PerfLog.addGenerated();

        PerfLog.Snapshot drained = PerfLog.drain();
        check(drained.hasActivity(), "drained window has activity");
        check(drained.generated == 2, "generated draw count " + drained.generated);
        check(drained.elapsedMs >= 1, "drained window has an elapsed time");
        checkStage(drained.read, 2, 3_000_000L, 4_000_000L, "read");
        checkStage(drained.copy, 1, 6_000_000L, 6_000_000L, "copy");
        checkStage(drained.drawTotal, 2, 15_000_000L, 20_000_000L, "draw");
        checkStage(drained.drawWait, 2, 500_000L, 1_000_000L, "wait");
        checkStage(drained.drawLock, 1, 3_000_000L, 3_000_000L, "lock");
        checkStage(drained.drawRender, 2, 7_000_000L, 10_000_000L, "render");
        checkStage(drained.drawPost, 1, 5_000_000L, 5_000_000L, "post");
        check(PerfLog.latest() == drained, "latest is the drained window");

        PerfLog.Snapshot idle = PerfLog.drain();
        check(!idle.hasActivity(), "idle window has no activity");
        check(PerfLog.latest() == drained, "idle window keeps the last active snapshot");
        PerfLog.resetForTest();
        check(!PerfLog.latest().hasActivity(), "reset clears activity");
        PerfLog.addGenerated();
        PerfLog.Snapshot generatedOnly = PerfLog.drain();
        check(generatedOnly.hasActivity() && generatedOnly.generated == 1, "generated-only window has activity");
        PerfLog.resetForTest();

        PerfLog.Stage read = new PerfLog.Stage(20, 60_000_000L, 12_000_000L);
        PerfLog.Stage copy = new PerfLog.Stage(20, 80_000_000L, 10_000_000L);
        PerfLog.Stage draw = new PerfLog.Stage(20, 320_000_000L, 40_000_000L);
        PerfLog.Stage wait = new PerfLog.Stage(20, 0L, 0L);
        PerfLog.Stage lock = new PerfLog.Stage(20, 20_000_000L, 4_000_000L);
        PerfLog.Stage render = new PerfLog.Stage(20, 120_000_000L, 20_000_000L);
        PerfLog.Stage post = new PerfLog.Stage(20, 50_000_000L, 8_000_000L);
        PerfLog.Snapshot s = new PerfLog.Snapshot(1000, read, copy, draw, wait, lock, render, post, 2);
        check(s.hasActivity(), "sample snapshot has activity");
        check(s.overlayLine().equals("ms: Rd 3.0 Cp 4.0 Dr 16.0 | lk 1.0 rn 6.0 pst 2.5 | fake 2"),
                "overlay line: " + s.overlayLine());
        check(s.logLine("2026-12-18 20:45:01").equals(
                "2026-12-18 20:45:01  perf 1000 ms: frames 20 (20.0 fps) draws 20 (2 fake)"
                        + " | read avg 3.0 max 12.0 ms; copy avg 4.0 max 10.0 ms"
                        + "; draw avg 16.0 max 40.0 ms (wait avg 0.0 max 0.0"
                        + "; lock avg 1.0 max 4.0; render avg 6.0 max 20.0"
                        + "; post avg 2.5 max 8.0 ms)"),
                "log line: " + s.logLine("2026-12-18 20:45:01"));
        PerfLog.Snapshot empty = new PerfLog.Snapshot(1000, PerfLog.Stage.ZERO, PerfLog.Stage.ZERO,
                PerfLog.Stage.ZERO, PerfLog.Stage.ZERO, PerfLog.Stage.ZERO, PerfLog.Stage.ZERO,
                PerfLog.Stage.ZERO, 0);
        check(!empty.hasActivity(), "empty snapshot has no activity");
        check(empty.logLine("t").contains("frames 0 (0.0 fps) draws 0 (0 fake)"), "empty fps");
        System.out.println("PerfLogTest passed");
    }
}
