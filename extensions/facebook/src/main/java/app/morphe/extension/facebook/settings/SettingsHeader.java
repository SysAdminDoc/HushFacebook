/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;

/**
 * Hushfacebook's logo for the settings page's bar, where it sits between Back and the name on the
 * main page (HushGram's SettingsHeader.java held the logo, name and version in a row of their own;
 * the version now stands at the bottom of the page). Nothing on it can be tapped.
 */
final class SettingsHeader {
    /** Tags of the logo and the bar's name, for the tests. */
    static final String ICON = "hushfacebook-header-icon";
    static final String NAME = "hushfacebook-header-name";
    /** The logo's size in the bar. */
    static final int LOGO_DP = 26;
    /** The drawable the settings patch adds for the icon, as SettingsLogo.kt names it. */
    static final String LOGO = "hushfacebook_settings_logo";

    private SettingsHeader() {
    }

    /** The logo for the bar, in [colors] where it falls back to a drawn mark. */
    static ImageView logo(Context context, ScreenColors colors) {
        ImageView icon = new ImageView(context);
        icon.setTag(ICON);
        icon.setImageDrawable(icon(context, colors));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // The name beside it says the same.
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    /**
     * Hushfacebook's logo, which the settings patch writes into res/drawable-nodpi so it ships with
     * every patched build. Without it, the app's own launcher icon, which Icon style may have redrawn,
     * or the patched mark the Built-in changes section wears when the package has none to give.
     */
    static Drawable icon(Context context, ScreenColors colors) {
        Drawable own = bundledLogo(context);
        if (own == null) own = launcherIcon(context);
        return own != null ? own : SettingsIcons.icon(context, SettingsIcons.PATCHED, colors.heading);
    }

    @Nullable
    private static Drawable bundledLogo(Context context) {
        try {
            int id = context.getResources().getIdentifier(LOGO, "drawable", context.getPackageName());
            return id == 0 ? null : context.getResources().getDrawable(id, context.getTheme());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not load the settings logo", ex);
            return null;
        }
    }

    @Nullable
    private static Drawable launcherIcon(Context context) {
        try {
            int id = context.getApplicationInfo().icon;
            if (id == 0) return null;
            return context.getPackageManager().getApplicationIcon(context.getApplicationInfo());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not load the launcher icon", ex);
            return null;
        }
    }
}
