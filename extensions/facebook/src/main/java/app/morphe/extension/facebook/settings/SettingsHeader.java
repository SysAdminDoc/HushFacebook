/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * The top of the settings page, one row to save room (HushGram's SettingsHeader.java): Hushfacebook's
 * logo at the start, and beside it its name in Facebook's blues over the version line. The logo
 * lines up with the cards' text. Nothing on it can be tapped. HushGram's is a row of its list; this
 * list's rows are counted and placed by position, so the row goes straight into the page's
 * {@link HeaderColumn}, which slides it up under the bar as the list scrolls.
 */
final class SettingsHeader {
    /** Tags of its parts, for the tests. */
    static final String ROW = "hushfacebook-header";
    static final String ICON = "hushfacebook-header-icon";
    static final String NAME = "hushfacebook-header-name";
    static final String VERSION = "hushfacebook-header-version";
    /** The logo's size and the room between it and the name. */
    static final int LOGO_DP = 44;
    static final int LOGO_GAP_DP = 12;
    /** The drawable the settings patch adds for the icon, as SettingsLogo.kt names it. */
    static final String LOGO = "hushfacebook_settings_logo";

    private SettingsHeader() {
    }

    /** The row's side padding: the cards' inset plus their text's, so the logo lines up with that text. */
    static int sideDp() {
        return ScreenColors.CARD_SIDE_DP + 14;
    }

    /** Adds the row of the logo, the name and the version line to [column], in [colors]. Returns the name. */
    static TextView addTo(LinearLayout column, ScreenColors colors) {
        Context context = column.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int side = Math.round(sideDp() * density);

        LinearLayout row = new LinearLayout(context);
        row.setTag(ROW);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // Start and end, so a right-to-left language puts the logo on the right.
        row.setPaddingRelative(side, Math.round(12 * density), side, Math.round(8 * density));

        ImageView icon = new ImageView(context);
        icon.setTag(ICON);
        icon.setImageDrawable(icon(context, colors));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // The name beside it says the same.
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = Math.round(LOGO_DP * density);
        LinearLayout.LayoutParams iconSpace = new LinearLayout.LayoutParams(size, size);
        iconSpace.setMarginEnd(Math.round(LOGO_GAP_DP * density));
        row.addView(icon, iconSpace);

        LinearLayout text = new LinearLayout(context);
        text.setOrientation(LinearLayout.VERTICAL);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView name = new TextView(context);
        name.setTag(NAME);
        name.setText("Hushfacebook");
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        name.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // At large text sizes the name gets smaller to stay whole on its line, rather than ending
        // in an ellipsis. Shrinking needs the line's full width.
        name.setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, TypedValue.COMPLEX_UNIT_SP);
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        name.setIncludeFontPadding(false);
        name.setAccessibilityHeading(true);
        ShimmerTitle.wear(name, colors.background);
        text.addView(name, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView version = new TextView(context);
        version.setTag(VERSION);
        version.setText(L10n.f("Version %1$s for Facebook %2$s",
                L10n.isolate(Utils.getPatchesReleaseVersion()), L10n.isolate(Utils.getAppVersionName())));
        version.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        version.setTextColor(colors.summary);
        version.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        LinearLayout.LayoutParams versionSpace = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        versionSpace.topMargin = Math.round(2 * density);
        text.addView(version, versionSpace);
        column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return name;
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
