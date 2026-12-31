/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.navigation.GroupTabBar;
import app.morphe.extension.shared.L10n;

/**
 * Show today's time: a small line on Home, Feeds, Video and Reels with the time browsed today, as
 * {@link BreakTimer} counts it for Daily total. It sits in the middle of the screen's own window:
 * under the status bar on Reels, whose header leaves the middle free, and just above the tabs on
 * Home and Feeds, where the top holds the logo and the composer. It takes no touches, and TalkBack
 * reads it in full words. Main thread only.
 */
final class TodayReadout {
    /** The line on each screen that has one. */
    private static final Map<Activity, TextView> lines = new WeakHashMap<>();

    /** Facebook's tab bar as last found, and how many more times a screen is searched for one. */
    private static WeakReference<View> tabs = new WeakReference<>(null);
    private static int searches;
    private static final int SEARCHES = 20;

    private TodayReadout() {
    }

    /** "12 min", and from an hour "1 h 5 min", for [usedMs] of browsing, in whole minutes. */
    static String duration(long usedMs) {
        long minutes = Math.max(0, usedMs) / 60_000L;
        if (minutes < 60) return L10n.f("%1$d min", minutes);
        return L10n.f("%1$d h %2$d min", minutes / 60, minutes % 60);
    }

    /** The line's text, "12 min today". */
    static String text(long usedMs) {
        return L10n.f("%1$s today", duration(usedMs));
    }

    /** Puts the line up on [activity], low down on a feed ([onFeed]), or brings it to [usedMs], and takes it off every other screen. */
    static void show(Activity activity, long usedMs, boolean onFeed) {
        for (Activity other : new ArrayList<>(lines.keySet())) {
            if (other != activity) clear(other);
        }
        View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup)) return;
        TextView line = lines.get(activity);
        if (line == null || line.getParent() == null) {
            line = line(activity);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            ((ViewGroup) decor).addView(line, params);
            lines.put(activity, line);
            searches = SEARCHES;
        }
        String text = text(usedMs);
        if (!text.contentEquals(line.getText())) {
            line.setText(text);
            line.setContentDescription(L10n.f("Time on Facebook today, %1$s", duration(usedMs)));
        }
        if (!(line.getLayoutParams() instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) line.getLayoutParams();
        int gravity = (onFeed ? Gravity.BOTTOM : Gravity.TOP) | Gravity.CENTER_HORIZONTAL;
        int top = onFeed ? 0 : statusBarTop(activity) + dp(activity, 4);
        int bottom = onFeed ? aboveTabs(activity, (ViewGroup) decor) : 0;
        if (params.gravity == gravity && params.topMargin == top && params.bottomMargin == bottom) return;
        params.gravity = gravity;
        params.topMargin = top;
        params.bottomMargin = bottom;
        line.setLayoutParams(params);
    }

    /**
     * How far up from the bottom of [activity]'s window the line sits on a feed: over the tabs' place
     * at the bottom, which it keeps while they're scrolled away, or over the phone's own bar with the
     * tabs at the top, down the side or not found.
     */
    @SuppressWarnings("deprecation")
    private static int aboveTabs(Activity activity, ViewGroup decor) {
        View bar = tabs.get();
        if (bar == null || !bar.isAttachedToWindow() || bar.getRootView() != decor.getRootView()) {
            bar = searches-- > 0 ? GroupTabBar.tabBarOn(decor) : null;
            tabs = new WeakReference<>(bar);
        }
        if (bar != null && bar.getHeight() > 0) {
            // Where it's laid out, without the shift that scrolls it away.
            int top = 0;
            for (View each = bar; each != decor && each.getParent() instanceof View; each = (View) each.getParent()) {
                top += each.getTop() - ((View) each.getParent()).getScrollY();
            }
            if (top > decor.getHeight() / 2) return Math.max(0, decor.getHeight() - top) + dp(activity, 6);
        }
        WindowInsets insets = decor.getRootWindowInsets();
        return (insets == null ? 0 : Math.max(0, insets.getStableInsetBottom())) + dp(activity, 8);
    }

    /** Takes the line off every screen. */
    static void clearAll() {
        for (Activity activity : new ArrayList<>(lines.keySet())) clear(activity);
        lines.clear();
        tabs = new WeakReference<>(null);
    }

    /** The text the line on [activity] shows, or null with none up. */
    @Nullable
    static String shown(Activity activity) {
        TextView line = lines.get(activity);
        return line == null || line.getParent() == null ? null : line.getText().toString();
    }

    /** What TalkBack reads for the line on [activity], or null with none up. */
    @Nullable
    static CharSequence spoken(Activity activity) {
        TextView line = lines.get(activity);
        return line == null || line.getParent() == null ? null : line.getContentDescription();
    }

    /** Takes the line off [activity], and lets go of a screen that closed: the line would hold it. */
    static void clear(Activity activity) {
        TextView line = lines.remove(activity);
        if (line != null && line.getParent() instanceof ViewGroup) ((ViewGroup) line.getParent()).removeView(line);
    }

    private static TextView line(Activity activity) {
        TextView line = new TextView(activity);
        line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        line.setTextColor(Color.WHITE);
        int across = dp(activity, 8);
        int down = dp(activity, 3);
        line.setPadding(across, down, across, down);
        GradientDrawable back = new GradientDrawable();
        back.setColor(0xB3000000);
        back.setCornerRadius(dp(activity, 6));
        // An edge, so it reads as one piece over a black page.
        back.setStroke(Math.max(1, dp(activity, 1) / 2), 0x4DFFFFFF);
        line.setBackground(back);
        // Touches go to Facebook under it, and TalkBack still reads it.
        line.setClickable(false);
        line.setLongClickable(false);
        line.setFocusable(false);
        line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return line;
    }

    /** How far the status bar reaches down [activity]'s window, or 0 where it can't be read. */
    @SuppressWarnings("deprecation")
    private static int statusBarTop(Activity activity) {
        WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
        return insets == null ? 0 : Math.max(0, insets.getSystemWindowInsetTop());
    }

    private static int dp(Activity activity, int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }
}
