// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Always-available live boot log viewer for diagnosing a guest that never reaches Home. */
final class BootLogOverlay {
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aurora-log-reader");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean reading = new AtomicBoolean();
    private final Button open;
    private Dialog dialog;
    private TextView output;
    private ScrollView scroll;
    private String lastSnapshot = "";

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (dialog == null || !dialog.isShowing() || !reading.compareAndSet(false, true)) return;
            reader.execute(() -> {
                String text = snapshot();
                handler.post(() -> {
                    reading.set(false);
                    if (dialog == null || !dialog.isShowing() || output == null || scroll == null) return;
                    if (!text.equals(lastSnapshot)) {
                        int oldY = scroll.getScrollY();
                        output.setText(text);
                        lastSnapshot = text;
                        scroll.post(() -> scroll.scrollTo(0, oldY));
                    }
                });
            });
            handler.postDelayed(this, 2500);
        }
    };

    BootLogOverlay(Activity activity) {
        this.activity = activity;
        open = new Button(activity);
        open.setText("LIVE BOOT LOGS");
        open.setAllCaps(false);
        open.setTextSize(11);
        open.setTextColor(Color.WHITE);
        open.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xCC202A38));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        int margin = Math.round(10 * activity.getResources().getDisplayMetrics().density);
        p.setMargins(margin, margin, margin, margin);
        activity.addContentView(open, p);
        open.setOnClickListener(v -> show());
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (dialog != null && dialog.isShowing()) return;
        dialog = new Dialog(activity);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(12, 12, 12, 12);
        root.setBackgroundColor(0xE6101722);

        LinearLayout bar = new LinearLayout(activity);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText("Aurora • live boot diagnostics");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button close = new Button(activity);
        close.setText("CLOSE");
        close.setAllCaps(false);
        close.setOnClickListener(v -> dialog.dismiss());
        bar.addView(close);
        root.addView(bar);

        scroll = new ScrollView(activity);
        output = new TextView(activity);
        output.setTextColor(0xFFE2EAF4);
        output.setTextSize(11);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setPadding(8, 12, 8, 24);
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        Button refreshNow = new Button(activity);
        refreshNow.setText("REFRESH NOW");
        refreshNow.setAllCaps(false);
        refreshNow.setOnClickListener(v -> refresh.run());
        root.addView(refreshNow);
        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.MATCH_PARENT;
            lp.dimAmount = 0.18f;
            w.setAttributes(lp);
        }
        dialog.setOnDismissListener(d -> handler.removeCallbacks(refresh));
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, -1);
        refresh.run();
    }

    private String snapshot() {
        StringBuilder b = new StringBuilder();
        BootStats s = Kernel.stats;
        b.append("STATE: ");
        if (s == null) b.append("No boot stats available");
        else {
            synchronized (s) {
                b.append(s.failed ? "FAILED" : s.child != null && !s.child.isAlive() ? "PROCESS EXITED" : "BOOTING / WAITING");
                b.append("\nElapsed: ").append((android.os.SystemClock.elapsedRealtime() - s.start) / 1000).append("s");
                b.append("\nProcess launched: ").append(s.launched >= 0);
                b.append("\nPanel connected: ").append(s.connected >= 0);
                b.append("\nFirst frame: ").append(s.first >= 0);
                b.append("\nHome ready: ").append(s.ready >= 0);
                b.append("\nGPU requested: ").append(s.gpu).append("; GPU-only: ").append(s.serviceGpu);
                if (s.child != null) b.append("\nProcess alive: ").append(s.child.isAlive());
            }
        }
        File home = Kernel.home(activity);
        b.append("\n\n=== AURORA BOOT TRACE ===\n").append(tail(new File(home, "aurora-boot.log"), 24000));
        b.append("\n\n=== IKERNEL LOG ===\n").append(tail(new File(home, "ikernel.log"), 48000));
        b.append("\n\n=== GPU HOST LOG ===\n").append(tail(new File(home, "gpu-host.log"), 18000));
        b.append("\n\n=== GPU PROBE LOG ===\n").append(tail(new File(home, "gpu-probe.log"), 12000));
        return b.toString();
    }

    private static String tail(File file, int max) {
        if (!file.isFile()) return "(not created yet) " + file.getName();
        try (RandomAccessFile r = new RandomAccessFile(file, "r")) {
            long start = Math.max(0, r.length() - max);
            r.seek(start);
            byte[] bytes = new byte[(int)(r.length() - start)];
            r.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception e) { return "(cannot read " + file.getName() + ": " + e + ")"; }
    }
}
