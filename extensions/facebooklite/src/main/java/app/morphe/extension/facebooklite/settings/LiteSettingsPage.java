/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.util.Log;
import android.util.TypedValue;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Lite's Hushfacebook settings page: one row per {@link LiteSettings.Toggle} this Lite was patched
 * with, each a switch that saves as it's flipped. It's a dialog over Lite in the phone's dark
 * style, built from Android's own widgets, since Lite carries no layout or theme of Hushfacebook's.
 */
public final class LiteSettingsPage {
    private static final String TAG = "morphe: LiteSettings";

    static final String TITLE = "Hushfacebook for Lite";
    static final String SAVED = "Saved. Lite uses it from the next post, video or link it opens.";
    static final String NONE = "This Lite has no Hushfacebook patch with a switch.";

    private LiteSettingsPage() {
    }

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            Context context = activity;
            int padding = dp(context, 20);
            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(padding, dp(context, 8), padding, 0);
            for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
                if (toggle.patched()) list.addView(row(context, toggle));
            }
            if (list.getChildCount() == 0) {
                TextView none = new TextView(context);
                none.setText(NONE);
                list.addView(none);
            }
            ScrollView scroll = new ScrollView(context);
            scroll.addView(list);
            new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(TITLE)
                    .setView(scroll)
                    .setPositiveButton("Done", null)
                    .show();
        } catch (WindowManager.BadTokenException | IllegalStateException closed) {
            // The screen went away between the request and the page.
            Log.w(TAG, "The settings page didn't open (" + closed.getClass().getSimpleName() + ")");
        }
    }

    private static LinearLayout row(Context context, LiteSettings.Toggle toggle) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(context, 10), 0, dp(context, 10));
        Switch control = new Switch(context);
        control.setText(toggle.title);
        control.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        control.setChecked(LiteSettings.get(toggle));
        TextView summary = new TextView(context);
        summary.setText(toggle.summary);
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        summary.setAlpha(0.75f);
        control.setOnCheckedChangeListener((view, on) -> {
            LiteSettings.set(toggle, on);
            Toast.makeText(context.getApplicationContext(), SAVED, Toast.LENGTH_SHORT).show();
        });
        row.addView(control);
        row.addView(summary);
        return row;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
