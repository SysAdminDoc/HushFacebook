/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.reflect.Method;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Fix dark text in dark mode (#806): the pickers on Facebook's React Native screens, such as the age
 * range in Dating's filters and a range in Marketplace's, show light text while Facebook is dark.
 *
 * <p>Those pickers are Android spinners whose rows Facebook inflates from Android's own spinner
 * layouts, and Android draws those in the theme's {@code textColorPrimaryDisableOnly}. Facebook's
 * dark mode lays a style of its own attributes over each screen's light theme and never sets that
 * one, so the rows keep the light theme's near black. The JavaScript does hand over a color for dark
 * mode, but as the {@code itemStyle} only iOS reads.
 *
 * <p>Facebook keeps the color a row was inflated with as the row's tag, and gives the row another
 * one only when the JavaScript named it, so a row still in its tag's color is one nobody colored.
 * Only those change, and only on a screen Facebook itself laid its dark style on, which its base
 * Activity answers. Off, paused, in light mode or when anything here fails, the row keeps the color
 * Facebook gave it.
 */
public final class PickerText {
    /** Counted under the patch's name each time a picker's row gets its light text. */
    static final String CLOSED_ROW = "picker made readable";
    static final String LIST_ROW = "picker list row made readable";

    /** Facebook's text in dark mode, its PRIMARY_TEXT token: for a screen whose own theme names a fixed dark one. */
    static final int DARK_MODE_TEXT = 0xFFF2F4F7;

    /** Facebook's base Activity keeps this name, and answers whether it laid its dark style on this screen. */
    static final String DARK_SCREEN = "isDarkMode";

    private static final String FAMILY = FamilyNames.FORCE_DARK_MODE;
    private static final String HOOK = "picker text";

    /** Between Facebook's dark gray text and its light text, and far from both. */
    private static final double LIGHT = 0.4;

    private static final int MAX_WRAPPERS = 12;

    private PickerText() {
    }

    /**
     * The picker's own row, showing the value picked, right before Facebook's adapter hands it back.
     * It sits on the page. Never throws.
     */
    public static void closedRow(@Nullable View row, @Nullable ViewGroup picker) {
        try {
            if (!on()) return;
            TextView text = uncolored(row);
            if (text == null || !onDarkScreen(text, picker)) return;
            Integer own = primaryText(text.getContext());
            color(text, own != null && isLight(own) ? own : DARK_MODE_TEXT, CLOSED_ROW);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * A row of the picker's open list, right before Facebook's adapter hands it back. A list in a
     * dialog of its own takes the dialog's text color, which Facebook's dark style makes light where
     * it makes the dialog dark. A list that drops down from the picker keeps Android's light popup in
     * dark mode too, so its dark text stays. Never throws.
     */
    public static void listRow(@Nullable View row, @Nullable ViewGroup list) {
        try {
            if (!on()) return;
            TextView text = uncolored(row);
            if (text == null || list == null || !inOwnDialog(text, list) || !onDarkScreen(text, list)) return;
            Integer dialogs = primaryText(list.getContext());
            if (dialogs != null && isLight(dialogs)) color(text, dialogs, LIST_ROW);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    private static boolean on() {
        HookStatus.invoked(FAMILY);
        return Utils.settingsReady() && Settings.READABLE_PICKERS.get();
    }

    /** [row] when it's still in the dark color its layout gave it, with nothing Facebook set over it. */
    @Nullable
    private static TextView uncolored(@Nullable View row) {
        if (!(row instanceof TextView)) return null;
        TextView text = (TextView) row;
        ColorStateList colors = text.getTextColors();
        return colors != null && colors == text.getTag() && !isLight(colors.getDefaultColor()) ? text : null;
    }

    /** Colors [text], a disabled one as faint as its own color made it. */
    private static void color(TextView text, int color, String counted) {
        ColorStateList own = text.getTextColors();
        int disabled = own.getColorForState(new int[]{-android.R.attr.state_enabled}, own.getDefaultColor());
        int faint = Color.alpha(own.getDefaultColor()) == 0 ? 0xFF
                : Math.min(0xFF, 0xFF * Color.alpha(disabled) / Color.alpha(own.getDefaultColor()));
        text.setTextColor(new ColorStateList(
                new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{(faint << 24) | (color & 0xFFFFFF), 0xFF000000 | color}));
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, counted);
    }

    static boolean isLight(int color) {
        return TonePalette.luminance(color) > LIGHT;
    }

    /** Whether [list] belongs to a dialog the picker opened, and not to the screen [row] is themed for. */
    private static boolean inOwnDialog(View row, View list) {
        return floating(list.getContext()) && !floating(row.getContext());
    }

    private static boolean floating(Context context) {
        TypedArray values = context.getTheme().obtainStyledAttributes(new int[]{android.R.attr.windowIsFloating});
        try {
            return values.getBoolean(0, false);
        } finally {
            values.recycle();
        }
    }

    /** The primary text color of [context]'s theme, or null when it has none. */
    @Nullable
    private static Integer primaryText(Context context) {
        TypedArray values = context.getTheme().obtainStyledAttributes(new int[]{android.R.attr.textColorPrimary});
        try {
            ColorStateList colors = values.getColorStateList(0);
            return colors == null ? null : colors.getDefaultColor();
        } finally {
            values.recycle();
        }
    }

    /**
     * Whether Facebook laid its dark style on the screen [row] is for. Without a screen to ask, as
     * for a page React built ahead of one, Facebook's answer for the whole app decides.
     */
    private static boolean onDarkScreen(View row, @Nullable View parent) throws ReflectiveOperationException {
        Activity screen = activityOf(row.getContext());
        for (Object above = parent; screen == null && above instanceof View; above = ((View) above).getParent()) {
            screen = activityOf(((View) above).getContext());
        }
        if (screen == null) return DarkMode.saidOn();
        Method dark;
        try {
            dark = screen.getClass().getMethod(DARK_SCREEN);
        } catch (NoSuchMethodException absent) {
            HookStatus.missingMember(FAMILY, "method", "screen", DARK_SCREEN);
            return false;
        }
        return Boolean.TRUE.equals(dark.invoke(screen));
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < MAX_WRAPPERS; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
