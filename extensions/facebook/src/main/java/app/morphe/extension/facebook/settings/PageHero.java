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
import android.preference.Preference;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The top of a category's own page (HushGram's PageHero.java): the category's tile and its name
 * beside it, one compact row like the main page's {@link SettingsHeader}, centered under the chips.
 * It names the page, so the bar over it shows only Back. The category's one-line purpose stays on
 * its row on the main page and in search, never here.
 */
@SuppressWarnings("deprecation")
final class PageHero extends Preference {
    /**
     * Tags of its parts, for the tests. The row itself carries none: the list tags each row with
     * its item, which is how a rebuild finds its place.
     */
    static final String TILE = "hushfacebook_page_hero_tile";
    static final String TITLE = "hushfacebook_page_hero_title";
    /** The room over and under the row: with the chips' 8 dp over it and the card's 6 under it, the same on both sides. */
    static final int TOP_DP = 6;
    static final int BOTTOM_DP = 8;

    private String icon = SettingsIcons.SETTINGS;

    PageHero(Context context) {
        super(context);
        setPersistent(false);
        setSelectable(false);
    }

    /** Shows [title] beside the tile of the category drawn with [icon]. */
    void show(CharSequence title, String icon) {
        this.icon = icon;
        setTitle(title);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        return create(getContext());
    }

    @Override
    protected void onBindView(View view) {
        bind(view, getTitle(), icon);
    }

    /** A new, empty hero row. */
    static View create(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        // The tile and the name together, in the middle of the page (Matt, 2026-12-03).
        row.setGravity(Gravity.CENTER);
        row.setPaddingRelative(0, dp(context, TOP_DP), 0, dp(context, BOTTOM_DP));

        ImageView tile = new ImageView(context);
        tile.setTag(TILE);
        tile.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int inset = dp(context, CategoryTiles.HERO_INSET_DP);
        tile.setPadding(inset, inset, inset, inset);
        // The name beside it says the same.
        tile.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = dp(context, CategoryTiles.HERO_TILE_DP);
        LinearLayout.LayoutParams tileSpace = new LinearLayout.LayoutParams(size, size);
        tileSpace.setMarginEnd(dp(context, SettingsHeader.LOGO_GAP_DP));
        row.addView(tile, tileSpace);

        TextView title = new TextView(context);
        title.setTag(TITLE);
        // As the main page's name: bold on one line, its own width so the pair centers, and a name
        // too long for the room left ends in an ellipsis.
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        title.setAccessibilityHeading(true);
        row.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Fills [hero] in for the category named [name] and drawn with [icon], in the colors on show. */
    static void bind(View hero, CharSequence name, String icon) {
        Context context = hero.getContext();
        ScreenColors colors = ScreenColors.current();
        ImageView tile = hero.findViewWithTag(TILE);
        tile.setImageDrawable(SettingsIcons.icon(context, icon, Color.WHITE));
        tile.setBackground(CategoryTiles.tile(context, CategoryTiles.forCategory(icon), CategoryTiles.HERO_RADIUS_DP));
        TextView title = hero.findViewWithTag(TITLE);
        title.setText(name);
        title.setTextColor(colors.title);
        // The main page's sides, so a long name stops where its name would.
        int side = dp(context, SettingsHeader.sideDp());
        hero.setPaddingRelative(side, hero.getPaddingTop(), side, hero.getPaddingBottom());
        hero.setBackgroundColor(colors.background);
        hero.setMinimumHeight(0);
    }

    /**
     * A text button in the look's accent, 48 dp tall, that a screen reader calls a button: Got it
     * on the notice. {@link #paintLink} gives it the look's colors.
     */
    static TextView link(Context context, CharSequence text, String tag) {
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
    static void paintLink(TextView link, ScreenColors colors) {
        link.setTextColor(ScreenColors.dimmedWhenDisabled(colors.heading));
        GradientDrawable focus = new GradientDrawable();
        focus.setCornerRadius(dp(link.getContext(), 12));
        focus.setColor(Color.TRANSPARENT);
        focus.setStroke(dp(link.getContext(), 2), colors.interactionOutline(Color.TRANSPARENT));
        link.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.heading), focus, null).mutate());
    }

    private static int dp(Context context, int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }
}
