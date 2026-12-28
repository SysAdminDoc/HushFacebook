/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.L10n;

/**
 * What a "?" opens: a sheet from the bottom of the screen with a title, a picture of what the setting
 * changes for a row that has one, the text, and Got it across its width. A tap outside it or Back closes
 * it too. An AlertDialog with a view of its own, shown through the settings page, so it takes the screen's
 * colors and closes with the page like every other dialog there.
 */
final class HelpSheet {
    /** Tags of its parts, for the tests. */
    static final String TITLE = "hushfacebook_help_title";
    static final String TEXT = "hushfacebook_help_text";
    static final String GOT_IT = "hushfacebook_help_got_it";

    private HelpSheet() {
    }

    /**
     * The sheet for the row whose setting is [key]: its picture of what the setting changes, when it has one,
     * between the title and the text. A row of choices has no text of its own, so its sheet is the picture.
     * Null when the page is gone.
     */
    @Nullable
    static AlertDialog show(DescriptionInfo.Shower shower, Context context, CharSequence title,
            @Nullable CharSequence text, @Nullable String key) {
        Context themed = HushfacebookPreferenceFragment.themed(context);
        ScreenColors colors = ScreenColors.current();
        LinearLayout column = new LinearLayout(themed);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPaddingRelative(dp(themed, 24), dp(themed, 10), dp(themed, 24), dp(themed, 20));
        column.setAccessibilityPaneTitle(title);

        // The grip that says it's a sheet. Decoration only.
        View grip = new View(themed);
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(colors.outline);
        bar.setCornerRadius(dp(themed, 2));
        grip.setBackground(bar);
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams gripSize = new LinearLayout.LayoutParams(dp(themed, 36), dp(themed, 4));
        gripSize.gravity = Gravity.CENTER_HORIZONTAL;
        gripSize.bottomMargin = dp(themed, 18);
        column.addView(grip, gripSize);

        TextView heading = new TextView(themed);
        heading.setTag(TITLE);
        heading.setText(title);
        heading.setTextColor(colors.title);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setAccessibilityHeading(true);
        column.addView(heading, wide());

        View picture = SettingPictures.view(themed, key, title);
        if (picture != null) {
            LinearLayout.LayoutParams pictureSpace = wide();
            pictureSpace.gravity = Gravity.CENTER_HORIZONTAL;
            pictureSpace.topMargin = dp(themed, 16);
            pictureSpace.bottomMargin = dp(themed, 6);
            column.addView(picture, pictureSpace);
        }

        TextView body = new TextView(themed);
        body.setTag(TEXT);
        body.setText(text);
        if (TextUtils.isEmpty(text)) body.setVisibility(View.GONE);
        body.setTextColor(colors.summary);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        body.setLineSpacing(dp(themed, 3), 1);
        LinearLayout.LayoutParams bodySpace = wide();
        bodySpace.topMargin = dp(themed, 10);
        column.addView(body, bodySpace);

        TextView gotIt = new TextView(themed);
        gotIt.setTag(GOT_IT);
        gotIt.setText(L10n.t("Got it"));
        gotIt.setTextColor(colors.title);
        gotIt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        gotIt.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        gotIt.setGravity(Gravity.CENTER);
        gotIt.setMinHeight(dp(themed, 48));
        gotIt.setMinimumHeight(dp(themed, 48));
        gotIt.setPaddingRelative(dp(themed, 16), dp(themed, 12), dp(themed, 16), dp(themed, 12));
        // A plain filled button, the title's colour faintly over the sheet: closing the sheet is
        // the only thing to do here, so it needs no accent to stand out.
        int fill = tint(colors.card, colors.title, 0.12f);
        GradientDrawable button = new GradientDrawable();
        button.setColor(fill);
        button.setCornerRadius(dp(themed, 10));
        button.setStroke(dp(themed, 2), colors.interactionOutline(fill));
        gotIt.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.title), button, null).mutate());
        gotIt.setFocusable(true);
        gotIt.setClickable(true);
        gotIt.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName(Button.class.getName());
            }
        });
        LinearLayout.LayoutParams gotItSpace = wide();
        gotItSpace.topMargin = dp(themed, 24);
        column.addView(gotIt, gotItSpace);

        // A long text, or the largest font, scrolls rather than running off the screen.
        ScrollView scroll = new ScrollView(themed);
        scroll.addView(column);
        AlertDialog dialog = shower.show(new AlertDialog.Builder(themed).setView(scroll));
        if (dialog == null) return null;
        gotIt.setOnClickListener(tapped -> dialog.dismiss());
        dialog.setCanceledOnTouchOutside(true);
        // The page painted it like every dialog; then the sheet's own shape.
        Window window = dialog.getWindow();
        if (window != null) {
            GradientDrawable sheet = new GradientDrawable();
            sheet.setColor(colors.card);
            float round = dp(themed, ScreenColors.CONTAINER_RADIUS);
            sheet.setCornerRadii(new float[]{round, round, round, round, 0, 0, 0, 0});
            window.setBackgroundDrawable(sheet);
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setWindowAnimations(android.R.style.Animation_InputMethod);
        }
        // The dialog's own frame keeps a margin round a custom view; the sheet's text has its own.
        if (scroll.getParent() instanceof ViewGroup) {
            ViewGroup frame = (ViewGroup) scroll.getParent();
            frame.setPadding(0, 0, 0, 0);
        }
        body.setTextColor(colors.summary);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        return dialog;
    }

    /** The title [dialog] shows, for the tests. */
    @Nullable
    static TextView title(Dialog dialog) {
        return part(dialog, TITLE);
    }

    /** The text [dialog] shows, for the tests. */
    @Nullable
    static TextView text(Dialog dialog) {
        return part(dialog, TEXT);
    }

    /** [top] at [amount] over the opaque [base]. */
    private static int tint(int base, int top, float amount) {
        int red = Math.round(android.graphics.Color.red(base) * (1 - amount) + android.graphics.Color.red(top) * amount);
        int green = Math.round(android.graphics.Color.green(base) * (1 - amount) + android.graphics.Color.green(top) * amount);
        int blue = Math.round(android.graphics.Color.blue(base) * (1 - amount) + android.graphics.Color.blue(top) * amount);
        return android.graphics.Color.rgb(red, green, blue);
    }

    /** Got it, for the tests. */
    @Nullable
    static TextView gotIt(Dialog dialog) {
        return part(dialog, GOT_IT);
    }

    /** The picture [dialog] shows, or null with none, for the tests. */
    @Nullable
    static View picture(Dialog dialog) {
        Window window = dialog.getWindow();
        return window == null ? null : window.getDecorView().findViewWithTag(SettingPictures.TAG);
    }

    @Nullable
    private static TextView part(Dialog dialog, String tag) {
        Window window = dialog.getWindow();
        View found = window == null ? null : window.getDecorView().findViewWithTag(tag);
        return found instanceof TextView ? (TextView) found : null;
    }

    private static LinearLayout.LayoutParams wide() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
