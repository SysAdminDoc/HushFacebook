/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.TypedArray;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import app.morphe.extension.facebooklite.ads.ReelAds;
import app.morphe.extension.facebooklite.tabs.LiteTabs;

/**
 * Lite's Hushfacebook settings page: one row per {@link LiteSettings.Toggle} this Lite was patched
 * with, each a switch that saves as it's flipped. It's a dialog over Lite in the phone's dark
 * style, built from Android's own widgets, since Lite carries no layout or theme of Hushfacebook's.
 * Lite's own theme sets android:textColor on the theme itself (black in light mode, white in dark),
 * and a theme's textColor outranks every text appearance, the dialog theme's included, so nothing on
 * the page takes its colors from Lite's activity.
 */
public final class LiteSettingsPage {
    private static final String TAG = "morphe: LiteSettings";

    static final String TITLE = "Hushfacebook for Lite";
    static final String SAVED = "Saved. Lite uses it from the next post, video or link it opens.";
    static final String SAVED_TABS =
            "Saved. If the tab bar doesn't change, swipe Lite away from your recent apps and open it again.";
    /** Under the tab switches until Lite has built its tab bar from the list on this phone. */
    static final String TABS_NOT_BUILT = "Lite hasn't built its tab bar on this phone yet. If you still see this "
            + "after using Lite for a while, Facebook sends you a finished tab bar and the two tab switches can't change it.";
    static final String NONE = "This Lite has no Hushfacebook patch with a switch.";
    static final int THEME = android.R.style.Theme_DeviceDefault_Dialog_Alert;

    private LiteSettingsPage() {
    }

    public static void show(Activity activity) {
        if (activity == null || activity.isFinishing()) return;
        try {
            Context context = pageContext(activity);
            int padding = dp(context, 20);
            LinearLayout list = new LinearLayout(context);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(padding, dp(context, 8), padding, 0);
            for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
                if (toggle.patched()) list.addView(row(context, toggle));
            }
            if (LiteSettings.Toggle.HIDE_TAB_BADGES.patched() && !LiteTabs.built()) {
                list.addView(note(context, TABS_NOT_BUILT));
            }
            int reelAds = ReelAds.count();
            if (reelAds > 0) list.addView(note(context, reelAds(reelAds)));
            if (list.getChildCount() == 0) {
                TextView none = new TextView(context);
                none.setText(NONE);
                list.addView(none);
            }
            ScrollView scroll = new ScrollView(context);
            scroll.addView(list);
            TextView title = new TextView(context);
            title.setText(TITLE);
            title.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_DialogWindowTitle);
            title.setPadding(dp(context, 24), dp(context, 20), dp(context, 24), dp(context, 4));
            AlertDialog dialog = new AlertDialog.Builder(activity, THEME)
                    .setCustomTitle(title)
                    .setView(scroll)
                    .setPositiveButton("Done", null)
                    .show();
            // The button is the dialog's own, made under Lite's theme, so it gets the page's accent.
            Button done = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (done != null) done.setTextColor(accent(context));
        } catch (WindowManager.BadTokenException | IllegalStateException closed) {
            // The screen went away between the request and the page.
            Log.w(TAG, "The settings page didn't open (" + closed.getClass().getSimpleName() + ")");
        }
    }

    /** For someone who reports a sponsored reel: whether Lite marks the reels they saw as ads. */
    static String reelAds(int count) {
        return "For bug reports: Lite marked " + count + (count == 1 ? " reel as an ad" : " reels as ads") + " since it opened.";
    }

    private static LinearLayout row(Context context, LiteSettings.Toggle toggle) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(context, 10), 0, dp(context, 10));
        Switch control = new Switch(context);
        control.setText(toggle.title);
        control.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        control.setChecked(LiteSettings.get(toggle));
        control.setOnCheckedChangeListener((view, on) -> {
            LiteSettings.set(toggle, on);
            boolean tabs = toggle == LiteSettings.Toggle.HIDE_REELS_TAB || toggle == LiteSettings.Toggle.HIDE_TAB_BADGES;
            Toast.makeText(context.getApplicationContext(), tabs ? SAVED_TABS : SAVED,
                    tabs ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
        });
        row.addView(control);
        row.addView(note(context, toggle.summary));
        return row;
    }

    /** The page's small text, under a switch or on its own. */
    private static TextView note(Context context, String words) {
        TextView note = new TextView(context);
        note.setText(words);
        note.setTextAppearance(android.R.style.TextAppearance_DeviceDefault_Medium);
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        return note;
    }

    /**
     * The dialog theme over Android's default theme, with nothing of Lite's: a configuration context
     * starts from the framework's default theme, not the activity's.
     */
    private static Context pageContext(Activity activity) {
        Context plain = activity.createConfigurationContext(activity.getResources().getConfiguration());
        return new ContextThemeWrapper(plain, THEME);
    }

    private static int accent(Context context) {
        TypedArray values = context.obtainStyledAttributes(new int[] {android.R.attr.colorAccent});
        try {
            return values.getColor(0, 0xFF8AB4F8);
        } finally {
            values.recycle();
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
