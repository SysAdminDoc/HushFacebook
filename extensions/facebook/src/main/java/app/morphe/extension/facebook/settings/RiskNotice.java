/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import app.morphe.extension.shared.L10n;

/**
 * The card under the main page's header that says, in plain words, what using a changed Facebook
 * means for an account (HushGram's RiskNotice and riskNotice()). It claims only what's been seen:
 * no reports of Facebook accounts banned for these patches so far, and the switches with a red !
 * are ones Meta can see. Got it at its end takes it away at once, until Show About your account at
 * the end of the main page brings it back. Only the main page ever shows it.
 */
final class RiskNotice {
    static final String TAG = "hushfacebook_risk_notice";
    static final String GOT_IT = "hushfacebook_risk_notice_got_it";
    static final String SHOW_THEM = "hushfacebook_risk_notice_show_them";
    static final String TURN_OFF = "hushfacebook_risk_notice_turn_off";
    /** Kept with the screen's other looks, so no settings file carries it. */
    static final String DISMISSED = "hushfacebook_risk_notice_dismissed";

    private RiskNotice() {
    }

    static boolean dismissed(Context context) {
        return context.getSharedPreferences(SettingsNavigation.VIEW_STORE, Context.MODE_PRIVATE)
                .getBoolean(DISMISSED, false);
    }

    /** Forgets Got it, so the main page shows the card again (#691: nothing brought it back). */
    static void bringBack(Context context) {
        context.getSharedPreferences(SettingsNavigation.VIEW_STORE, Context.MODE_PRIVATE).edit()
                .remove(DISMISSED).apply();
    }

    // Install source identifies the installer, not who built the APK.
    private static boolean installedByManager(Context context) {
        String manager = "app.morphe.manager";
        PackageManager packages = context.getPackageManager();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo source = packages.getInstallSourceInfo(context.getPackageName());
                return source != null && (manager.equals(source.getInitiatingPackageName())
                        || manager.equals(source.getInstallingPackageName()));
            }
            return manager.equals(packages.getInstallerPackageName(context.getPackageName()));
        } catch (PackageManager.NameNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    static String title() {
        return L10n.t("About your account");
    }

    static String text() {
        return L10n.t("Facebook doesn't allow changed versions of its app. So far we haven't seen any reports of "
                + "Facebook accounts being banned for using these patches. Switches with a red ! change what the "
                + "app tells Meta, so Meta can see when they're on. Leave those off if you'd rather keep that private.");
    }

    /**
     * The notice for [column], in [colors]: gone already when Got it was tapped before. A tap on
     * Got it saves that, hides the card and runs [gone]. Under the words, Show them runs [show], the
     * list of Switches Meta can see, and Turn them all off runs [turnOff] (#691).
     */
    static View create(Context context, ScreenColors colors, Runnable gone, Runnable show, Runnable turnOff) {
        LinearLayout card = new LinearLayout(context);
        card.setTag(TAG);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPaddingRelative(dp(context, 16), dp(context, 14), dp(context, 8), dp(context, 2));

        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        card.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        ImageView mark = new ImageView(context);
        // Its title says what the card is; the "!" only matches the switches it names.
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = dp(context, 24);
        mark.setImageDrawable(new MetaSees.Bang(MetaSees.red(colors), size));
        LinearLayout.LayoutParams markSpace = new LinearLayout.LayoutParams(size, size);
        markSpace.setMarginEnd(dp(context, 14));
        top.addView(mark, markSpace);

        LinearLayout words = new LinearLayout(context);
        words.setOrientation(LinearLayout.VERTICAL);
        top.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView title = new TextView(context);
        title.setText(title());
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(colors.title);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setAccessibilityHeading(true);
        words.addView(title);
        TextView summary = new TextView(context);
        summary.setText(text());
        summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        summary.setTextColor(colors.summary);
        summary.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        LinearLayout.LayoutParams summarySpace = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        summarySpace.topMargin = dp(context, 4);
        summarySpace.setMarginEnd(dp(context, 8));
        words.addView(summary, summarySpace);
        if (!installedByManager(context)) {
            TextView reminder = new TextView(context);
            reminder.setTag("hushfacebook_apk_reminder");
            reminder.setText(L10n.t("If someone sent you a ready-made APK, patch Facebook yourself with Morphe Manager before signing in."));
            reminder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            reminder.setTextColor(colors.summary);
            reminder.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            words.addView(reminder, new LinearLayout.LayoutParams(summarySpace));
        }

        // Act on the red ! switches from here, so nobody has to scroll to the end of the page first.
        LinearLayout actions = new Links(context);
        TextView showThem = PageHero.link(context, L10n.t("Show them"), SHOW_THEM);
        TextView turnThemOff = PageHero.link(context, L10n.t("Turn them all off"), TURN_OFF);
        for (TextView action : new TextView[] {showThem, turnThemOff}) {
            PageHero.paintLink(action, colors);
            // Lined up with the words above: the first one's text starts where the summary does.
            action.setPaddingRelative(action == showThem ? 0 : dp(context, Links.GAP_DP), 0, dp(context, 12), 0);
            actions.addView(action, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        showThem.setOnClickListener(tapped -> show.run());
        turnThemOff.setOnClickListener(tapped -> turnOff.run());
        words.addView(actions, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView gotIt = PageHero.link(context, L10n.t("Got it"), GOT_IT);
        PageHero.paintLink(gotIt, colors);
        LinearLayout.LayoutParams gotItSpace = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        gotItSpace.gravity = Gravity.END;
        card.addView(gotIt, gotItSpace);
        gotIt.setOnClickListener(tapped -> {
            context.getSharedPreferences(SettingsNavigation.VIEW_STORE, Context.MODE_PRIVATE).edit()
                    .putBoolean(DISMISSED, true).apply();
            card.setVisibility(View.GONE);
            gone.run();
        });

        GradientDrawable surface = new GradientDrawable();
        surface.setColor(colors.card);
        surface.setCornerRadius(dp(context, ScreenColors.CARD_RADIUS_DP));
        // No edge, like HushGram's notice and the cards under it.
        card.setBackground(surface);
        if (dismissed(context)) card.setVisibility(View.GONE);
        return card;
    }

    /** Where the card sits: on the cards' 18 dp line, under the header and over Search. */
    static LinearLayout.LayoutParams space(Context context) {
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        int side = dp(context, ScreenColors.CARD_SIDE_DP);
        space.setMargins(side, dp(context, 4), side, dp(context, 12));
        return space;
    }

    /**
     * The card's two links: side by side while both fit on one line, one under the other when they
     * don't (large text, a narrow screen, a longer language). Side by side at any width squeezed the
     * second into three lines and cut the last one off.
     */
    private static final class Links extends LinearLayout {
        /** The second link's start padding beside the first. Under it, both start on the words' line. */
        static final int GAP_DP = 12;

        Links(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int room = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
                    : MeasureSpec.getSize(widthSpec);
            int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
            // The gap is counted the same whichever way they sit now, so a second pass can't flip them back.
            int wanted = dp(getContext(), GAP_DP);
            for (int i = 0; i < getChildCount(); i++) {
                View link = getChildAt(i);
                link.measure(free, free);
                wanted += link.getMeasuredWidth() - (i == 0 ? 0 : link.getPaddingStart());
            }
            int way = wanted > room ? VERTICAL : HORIZONTAL;
            if (way != getOrientation()) {
                setOrientation(way);
                for (int i = 1; i < getChildCount(); i++) {
                    View link = getChildAt(i);
                    link.setPaddingRelative(way == VERTICAL ? 0 : dp(getContext(), GAP_DP), link.getPaddingTop(),
                            link.getPaddingEnd(), link.getPaddingBottom());
                }
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
