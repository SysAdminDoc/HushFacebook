/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.TextView;

import androidx.annotation.Nullable;

/**
 * A text button in the look's accent, 48 dp tall, that a screen reader calls a button: Got it and
 * the other actions on the notice, and Undo (HushGram's PageHero.link()).
 */
final class TextLink {
    private TextLink() {
    }

    /** A new link reading [text], tagged [tag]. {@link #paint} gives it the look's colors. */
    static TextView create(Context context, CharSequence text, @Nullable String tag) {
        TextView link = new TextView(context);
        link.setTag(tag);
        link.setText(text);
        link.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        link.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        link.setGravity(Gravity.CENTER);
        link.setMinHeight(dp(context, 48));
        link.setMinimumHeight(dp(context, 48));
        link.setPaddingRelative(dp(context, 16), 0, dp(context, 16), 0);
        link.setFocusable(true);
        link.setClickable(true);
        // A screen reader calls it a button, which is what a tap on it does.
        link.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        return link;
    }

    /** [link] in [colors]: the accent, a ripple and a focus outline. */
    static void paint(TextView link, ScreenColors colors) {
        link.setTextColor(ScreenColors.dimmedWhenDisabled(colors.heading));
        GradientDrawable focus = new GradientDrawable();
        focus.setCornerRadius(dp(link.getContext(), ScreenColors.ELEMENT_RADIUS));
        focus.setColor(Color.TRANSPARENT);
        focus.setStroke(dp(link.getContext(), 2), colors.interactionOutline(Color.TRANSPARENT));
        link.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.heading), focus, null).mutate());
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
