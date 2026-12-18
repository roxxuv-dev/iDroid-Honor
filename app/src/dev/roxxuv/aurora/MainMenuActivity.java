// SPDX-License-Identifier: GPL-3.0-or-later

package dev.roxxuv.aurora;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The app's launcher: start the guest system or open its settings without booting it. */
public final class MainMenuActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowBrightness.apply(this);

        Ui ui = new Ui(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        root.setFitsSystemWindows(true);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int side = ui.dp(22);
        body.setPadding(side, ui.dp(34), side, ui.dp(36));
        scroll.addView(body, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        ui.column(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);

        TextView eyebrow = ui.label(body, "YOUR DEVICE, REIMAGINED", 11, ui.accent);
        eyebrow.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        eyebrow.setLetterSpacing(0.13f);
        eyebrow.setPadding(ui.dp(2), 0, 0, ui.dp(10));

        TextView title = ui.label(body, getString(R.string.menu_title), 38, ui.textPrimary);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setLetterSpacing(-0.035f);
        TextView subtitle = ui.label(body, getString(R.string.menu_subtitle), 15, ui.textSecondary);
        subtitle.setPadding(0, ui.dp(6), 0, ui.dp(22));

        boolean installed = Kernel.hasFirmware(this);
        LinearLayout system = ui.card(body, getString(R.string.menu_system_heading));
        system.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
        ui.check(system, getString(R.string.menu_firmware_label),
                getString(installed ? R.string.menu_firmware_ready : R.string.menu_firmware_missing),
                installed ? ui.ok : ui.warn);

        LinearLayout actions = ui.card(body, getString(R.string.menu_actions));
        actions.setPadding(0, ui.dp(4), 0, ui.dp(4));
        ui.row(actions,
                getString(installed ? R.string.menu_start : R.string.menu_setup),
                getString(R.string.menu_start_detail),
                v -> startIos());
        ui.row(actions, getString(R.string.menu_settings),
                getString(R.string.menu_settings_detail), v ->
                        startActivity(new Intent(this, SettingsActivity.class)));

        ui.paragraph(body, getString(R.string.menu_footer));
        body.setAlpha(0f);
        body.setTranslationY(ui.dp(8));
        body.animate().alpha(1f).translationY(0f).setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        UpdateCheck.onLaunch(this);
    }

    private void startIos() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }
}
