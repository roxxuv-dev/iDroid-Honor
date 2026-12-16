// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/** What the panel shows while iOS starts: a blue arc sweeps in around a letter A. */
final class BootAnimation {
    static final float INTRO = 4.3f;
    static final float WIDTH = 232, TOP = -150, BOTTOM = 74;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path letter = new Path();

    BootAnimation() {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        letter.moveTo(-48, 46);
        letter.lineTo(0, -76);
        letter.lineTo(48, 46);
        letter.moveTo(-26, 4);
        letter.lineTo(26, 4);
    }

    void draw(Canvas c, float cx, float cy, float unit, float t) {
        c.save();
        c.translate(cx, cy);
        c.scale(unit, unit);
        float sweep = Math.min(1, t / 2f), fade = Math.max(0, Math.min(1, (t - 1f) / 1.2f));
        paint.setColor(0xFF4C9DFF);
        paint.setStrokeWidth(14);
        c.drawArc(-96, -128, 96, 64, 150, 240 * sweep, false, paint);
        paint.setColor(0xFFF5F7FF);
        paint.setAlpha((int) (255 * fade));
        paint.setStrokeWidth(20);
        c.drawPath(letter, paint);
        c.restore();
    }
}
