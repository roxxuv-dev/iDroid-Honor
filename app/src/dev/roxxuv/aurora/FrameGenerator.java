// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

/**
 * Timing for app-side fake frames made by cross-fading the previous CPU picture into the
 * latest one. It has no Android types: PanelView owns the bitmaps, threads and canvas and
 * asks this when to draw and how much of the new picture to show.
 *
 * Each new real frame starts a blend only when the last real interval was longer than the
 * chosen fake-frame interval. The blend is capped at {@link #MAX_BLEND_NANOS} so latency
 * stays bounded when real frames are very slow; after it completes, the latest picture is
 * held until another real frame arrives. Not thread-safe: PanelView guards it with its lock.
 */
final class FrameGenerator {
    static final int MAX_FPS = 30;
    /** Longest time a new picture takes to blend in, so fake frames cannot delay it further. */
    static final long MAX_BLEND_NANOS = 250_000_000L;

    private int maxFps;
    private long fakeIntervalNanos = Long.MAX_VALUE;
    private boolean haveLastReal;
    private long lastRealAtNanos;
    private boolean blending;
    private long blendStartNanos, blendEndNanos, nextFakeAtNanos;

    static int clampFps(int fps) {
        return fps < 0 ? 0 : Math.min(fps, MAX_FPS);
    }

    int maxFps() {
        return maxFps;
    }

    boolean blending() {
        return blending;
    }

    /** Sets the maximum fake-frame rate (0 off); changing it cancels any blend under way. */
    void setMaxFps(int fps) {
        fps = clampFps(fps);
        if (fps == maxFps) return;
        boolean wasOff = maxFps == 0;
        maxFps = fps;
        fakeIntervalNanos = fps == 0 ? Long.MAX_VALUE
                : (1_000_000_000L + fps - 1) / fps;
        if (fps == 0 || wasOff) reset();
        else blending = false;  // keep the last real time so the next real frame blends by its interval
    }

    /** Forgets the previous real frame and stops any blend (the next real frame starts a new timeline). */
    void reset() {
        blending = false;
        haveLastReal = false;
        lastRealAtNanos = blendStartNanos = blendEndNanos = nextFakeAtNanos = 0;
    }

    /**
     * A real frame was copied at {@code nowNanos}. {@code hasPrevious} is true only when the
     * bitmap of the preceding real frame is still available to blend from. Starts a blend when
     * the interval since the last real frame allows at least one intermediate fake frame.
     */
    void onRealFrame(long nowNanos, boolean hasPrevious) {
        blending = false;
        if (maxFps == 0 || !hasPrevious) {
            haveLastReal = true;
            lastRealAtNanos = nowNanos;
            return;
        }
        long interval = haveLastReal ? nowNanos - lastRealAtNanos : 0;
        haveLastReal = true;
        lastRealAtNanos = nowNanos;
        if (interval <= 0 || interval <= fakeIntervalNanos) return;
        long duration = Math.min(interval, MAX_BLEND_NANOS);
        if (duration <= fakeIntervalNanos) return;
        blendStartNanos = nowNanos;
        blendEndNanos = nowNanos + duration;
        nextFakeAtNanos = nowNanos + fakeIntervalNanos;
        blending = true;
    }

    /** When the next generated draw is due, or {@link Long#MAX_VALUE} while not blending. */
    long dueAtNanos() {
        return blending ? Math.min(nextFakeAtNanos, blendEndNanos) : Long.MAX_VALUE;
    }

    boolean due(long nowNanos) {
        return blending && nowNanos >= dueAtNanos();
    }

    /**
     * Advances the schedule after a generated draw is due. Returns true while another fake
     * draw remains; false when the latest picture is fully shown and the blend has ended.
     * Missed ticks are skipped instead of drawn in a burst.
     */
    boolean advance(long nowNanos) {
        if (!blending) return false;
        if (nowNanos >= blendEndNanos) {
            blending = false;
            return false;
        }
        long next = nextFakeAtNanos + fakeIntervalNanos;
        if (next <= nowNanos) {
            long behind = nowNanos - next;
            next += (behind / fakeIntervalNanos + 1) * fakeIntervalNanos;
        }
        nextFakeAtNanos = next;
        return true;
    }

    /** How far the cross-fade from the previous picture to the latest one has progressed. */
    float alpha(long nowNanos) {
        if (!blending || nowNanos <= blendStartNanos) return blending ? 0f : 1f;
        if (nowNanos >= blendEndNanos) return 1f;
        return (float) ((double) (nowNanos - blendStartNanos)
                / (double) (blendEndNanos - blendStartNanos));
    }
}
