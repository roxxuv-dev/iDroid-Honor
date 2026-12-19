// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

public class FrameGeneratorTest {
    private static final long MS = 1_000_000L;

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void near(float actual, float expected, String what) {
        if (Math.abs(actual - expected) > 1e-5f) {
            throw new AssertionError(what + ": expected " + expected + ", got " + actual);
        }
    }

    public static void main(String[] args) {
        check(FrameGenerator.clampFps(-5) == 0, "negative clamps to off");
        check(FrameGenerator.clampFps(0) == 0, "zero stays off");
        check(FrameGenerator.clampFps(15) == 15, "middle rate kept");
        check(FrameGenerator.clampFps(99) == FrameGenerator.MAX_FPS, "above 30 clamps");

        FrameGenerator off = new FrameGenerator();
        check(off.maxFps() == 0, "default is off");
        off.setMaxFps(-1);
        check(off.maxFps() == 0, "negative setting is off");
        long t0 = 1_000_000_000L;
        off.onRealFrame(t0, true);
        off.onRealFrame(t0 + 500 * MS, true);
        check(!off.blending() && off.dueAtNanos() == Long.MAX_VALUE, "off never blends");
        near(off.alpha(t0 + 600 * MS), 1f, "off shows latest");

        FrameGenerator g = new FrameGenerator();
        g.setMaxFps(30);
        check(g.maxFps() == 30, "set 30");
        long start = t0 + 500 * MS;
        g.onRealFrame(t0, true);
        check(!g.blending(), "first real frame has nothing to blend from");
        g.onRealFrame(start, true);
        check(g.blending(), "second real frame starts blend");
        near(g.alpha(start), 0f, "blend starts at previous picture");
        near(g.alpha(start + 125 * MS), 0.5f, "halfway through blend");
        near(g.alpha(start + 250 * MS), 1f, "blend capped at 250 ms");
        near(g.alpha(start + 900 * MS), 1f, "latest held after blend");
        long interval = (1_000_000_000L + 29) / 30;
        check(g.dueAtNanos() == start + interval, "first fake frame due at interval");
        check(!g.due(start + interval - 1), "not due before interval");
        check(g.due(start + interval), "due at interval");
        check(g.advance(start + interval), "more fake frames remain");
        check(g.dueAtNanos() == start + 2 * interval, "next slot follows interval");
        long end = start + FrameGenerator.MAX_BLEND_NANOS;
        check(g.due(end), "final draw due at blend end");
        check(!g.advance(end), "final draw ends blend");
        check(!g.blending() && g.dueAtNanos() == Long.MAX_VALUE, "blend stops after final draw");
        check(!g.due(end + 100 * MS), "nothing due after blend ends");

        // A ~60 Hz vsync callback checks every display frame: count the generated draws at 30 fps.
        FrameGenerator capped = new FrameGenerator();
        capped.setMaxFps(30);
        long capStart = t0 + 1_000 * MS;
        capped.onRealFrame(t0, true);
        capped.onRealFrame(capStart, true);
        check(capped.blending(), "slow real frame blends");
        int draws = 0;
        long lastDue = 0;
        long vsync = 16 * MS;
        for (long now = capStart; now <= capStart + 400 * MS; now += vsync) {
            if (capped.due(now)) {
                draws++;
                lastDue = now;
                capped.advance(now);
            }
        }
        check(!capped.blending(), "blend finished within capped window");
        check(draws == 8, "7 intermediate + final generated draws, got " + draws);
        // The final draw follows the first vsync at or after the cap.
        check(lastDue >= capStart + FrameGenerator.MAX_BLEND_NANOS
                        && lastDue < capStart + FrameGenerator.MAX_BLEND_NANOS + vsync,
                "last fake draw at first vsync after cap, got " + (lastDue - capStart));

        // A late callback skips missed slots instead of bursting extra frames.
        FrameGenerator late = new FrameGenerator();
        late.setMaxFps(30);
        long lateStart = t0 + 2_000 * MS;
        late.onRealFrame(t0, true);
        late.onRealFrame(lateStart, true);
        long first = lateStart + interval;
        long when = first + 2 * interval;
        check(late.due(when), "late tick is due");
        check(late.advance(when), "still blending after late tick");
        check(late.dueAtNanos() == lateStart + 4 * interval, "missed slots skipped");
        check(!late.due(lateStart + 4 * interval - 1), "next skipped slot not early");

        // A lower setting waits for a gap longer than its fake interval.
        FrameGenerator slow = new FrameGenerator();
        slow.setMaxFps(5); // 200 ms fake interval
        long slowBase = t0 + 3_000 * MS;
        slow.onRealFrame(slowBase, true);
        slow.onRealFrame(slowBase + 150 * MS, true);
        check(!slow.blending(), "real frames faster than fake target are not delayed");
        near(slow.alpha(slowBase + 151 * MS), 1f, "fast real frame shows latest immediately");
        long slowStart = slowBase + 150 * MS + 500 * MS;
        slow.onRealFrame(slowStart, true);
        check(slow.blending(), "slower real frame starts blend");
        check(slow.dueAtNanos() == slowStart + 200 * MS, "first slow-rate tick at 200 ms");
        check(slow.due(slowStart + 200 * MS), "intermediate tick due");
        check(slow.advance(slowStart + 200 * MS), "still blending after intermediate tick");
        check(slow.dueAtNanos() == slowStart + 250 * MS, "final draw at cap");
        check(!slow.advance(slowStart + 250 * MS), "final draw ends slow blend");

        // With the cap shorter than or equal to the fake interval there is no intermediate frame to add.
        FrameGenerator noRoom = new FrameGenerator();
        noRoom.setMaxFps(4); // 250 ms fake interval
        long roomBase = t0 + 4_000 * MS;
        noRoom.onRealFrame(roomBase, true);
        noRoom.onRealFrame(roomBase + 500 * MS, true);
        check(!noRoom.blending(), "no blend when the cap leaves no room for a fake frame");
        near(noRoom.alpha(roomBase + 501 * MS), 1f, "no-room frame shows latest immediately");

        // Changing the rate cancels a running blend but keeps the last frame's time.
        FrameGenerator changed = new FrameGenerator();
        changed.setMaxFps(30);
        long changeBase = t0 + 5_000 * MS;
        changed.onRealFrame(changeBase, true);
        changed.onRealFrame(changeBase + 500 * MS, true);
        check(changed.blending(), "blend before rate change");
        changed.setMaxFps(15);
        check(!changed.blending() && changed.maxFps() == 15, "rate change cancels blend");
        long changeNext = changeBase + 1_000 * MS;
        changed.onRealFrame(changeNext, true);
        check(changed.blending(), "next real frame blends at the new rate");
        near(changed.alpha(changeNext + 125 * MS), 0.5f, "new blend duration stays capped");
        changed.reset();
        check(!changed.blending() && changed.dueAtNanos() == Long.MAX_VALUE, "reset clears blend");

        // Turning frame generation off and on discards the old timeline until two new frames.
        FrameGenerator toggled = new FrameGenerator();
        toggled.setMaxFps(30);
        long toggleBase = t0 + 5_500 * MS;
        toggled.onRealFrame(toggleBase, true);
        toggled.onRealFrame(toggleBase + 500 * MS, true);
        check(toggled.blending(), "blend before disabling");
        toggled.setMaxFps(0);
        check(!toggled.blending() && toggled.dueAtNanos() == Long.MAX_VALUE, "off cancels blend");
        toggled.setMaxFps(30);
        long toggleNext = toggleBase + 1_000 * MS;
        toggled.onRealFrame(toggleNext, true);
        check(!toggled.blending(), "first frame after re-enabling only sets the baseline");
        toggled.onRealFrame(toggleNext + 500 * MS, true);
        check(toggled.blending(), "second frame after re-enabling blends");

        FrameGenerator noPrev = new FrameGenerator();
        noPrev.setMaxFps(30);
        long resizeBase = t0 + 6_000 * MS;
        noPrev.onRealFrame(resizeBase, true);
        noPrev.onRealFrame(resizeBase + 500 * MS, false);
        check(!noPrev.blending(), "resize without previous bitmap does not blend");
        noPrev.onRealFrame(resizeBase + 1_000 * MS, true);
        check(noPrev.blending(), "next real frame blends after resize frame");

        System.out.println("FrameGeneratorTest passed");
    }
}
