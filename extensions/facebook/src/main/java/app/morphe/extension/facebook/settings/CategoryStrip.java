/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.L10n;

/**
 * A row of chips over the sections that scrolls sideways. With no section open it holds All and
 * the groups, and a tap shows that group's sections alone. With a section open it holds every
 * section with its icon and name, and a tap opens that one in its place. The chip that's showing
 * reads as selected and is scrolled into view. A copy of the row stays over the top of the list
 * once the row itself has scrolled off it.
 */
final class CategoryStrip extends Preference {
    static final String KEY = "hushfacebook_category_strip";
    /** Marks a chip's view, so a test can find it. */
    static final String CHIP_TAG = "hushfacebook_category_chip";
    /** Marks the copy that stays over the top of the list. */
    static final String PINNED_TAG = "hushfacebook_category_strip_pinned";
    /**
     * A chip's name. Not Android's title id, so a row's own title lookup (the new-row dot, the
     * screen's title handling) never lands on a chip.
     */
    static final int NAME_ID = View.generateViewId();
    /** How far in from a screen edge a cut-off tab fades. */
    static final int FADE_DP = 24;

    /** A section's chip: its route id, name and icon, and whether it holds a new row. */
    static final class Chip {
        final String id;
        final CharSequence title;
        final String icon;
        final boolean fresh;

        Chip(String id, CharSequence title, String icon, boolean fresh) {
            this.id = id;
            this.title = title;
            this.icon = icon;
            this.fresh = fresh;
        }
    }

    /** What a tap on a section's chip does. */
    interface Opener {
        void open(String id);
    }

    /** What a tap on a group's chip does: that group, or -1 for All. */
    interface GroupPicker {
        void pick(int group);
    }

    private final Opener opener;
    private final GroupPicker picker;
    private List<Chip> chips = Collections.emptyList();
    @Nullable private String selected;
    private List<Integer> groups = Collections.emptyList();
    private int group = -1;
    private String shown = "";
    @Nullable private HorizontalScrollView pinned;

    CategoryStrip(Context context, Opener opener, GroupPicker picker) {
        super(context);
        this.opener = opener;
        this.picker = picker;
        setKey(KEY);
        setPersistent(false);
        setSelectable(false);
    }

    /** The sections to offer, in page order, and the open one. Redraws only when that changed. */
    void show(List<Chip> next, String open) {
        StringBuilder signature = new StringBuilder(open).append('\n');
        for (Chip each : next) {
            signature.append(each.id).append('|').append(each.title).append('|').append(each.icon)
                    .append('|').append(each.fresh).append('\n');
        }
        chips = new ArrayList<>(next);
        selected = open;
        groups = Collections.emptyList();
        redraw(signature.toString());
    }

    /** The groups to offer, in order, and the one picked, or -1 for All. Redraws only when that changed. */
    void showGroups(List<Integer> next, int picked) {
        StringBuilder signature = new StringBuilder("groups ").append(picked).append('\n');
        for (int each : next) signature.append(each).append('|').append(CategoryGroups.title(each)).append('\n');
        groups = new ArrayList<>(next);
        group = picked;
        chips = Collections.emptyList();
        selected = null;
        redraw(signature.toString());
    }

    /** The copy for over the top of the list, made for [context] the first time. Starts hidden. */
    View pinned(Context context) {
        if (pinned == null || pinned.getContext() != context) {
            pinned = scroller(context);
            pinned.setTag(PINNED_TAG);
            // The page's background, ending in a half-dp hairline in the divider's color, so rows
            // scrolling under the copy have an edge (HushGram's pinnedSurface()).
            pinned.setBackground(surface(context));
            pinned.setVisibility(View.INVISIBLE);
            center(pinned, fill(pinned));
        }
        return pinned;
    }

    /**
     * The page's background ending in a half-dp hairline in the divider's color: the line the tabs
     * sit on, and the edge rows scrolling under the pinned copy stop at (HushGram's pinnedSurface()).
     */
    private static android.graphics.drawable.Drawable surface(Context context) {
        ScreenColors colors = ScreenColors.current();
        android.graphics.drawable.LayerDrawable surface = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{
                        new android.graphics.drawable.ColorDrawable(colors.background),
                        new android.graphics.drawable.ColorDrawable(colors.outline)});
        surface.setLayerGravity(1, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        surface.setLayerHeight(1, Math.max(1, Math.round(context.getResources().getDisplayMetrics().density / 2)));
        return surface;
    }

    @Nullable View pinnedIfMade() {
        return pinned;
    }

    private void redraw(String signature) {
        if (signature.equals(shown)) return;
        shown = signature;
        if (pinned != null) center(pinned, fill(pinned));
        notifyChanged();
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        return scroller(getContext());
    }

    @Override
    protected void onBindView(View view) {
        HorizontalScrollView scroll = (HorizontalScrollView) view;
        center(scroll, fill(scroll));
    }

    private static HorizontalScrollView scroller(Context context) {
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        // A tab cut off at a screen edge fades out there, so it reads as "more this way" rather than
        // a stray piece of a word. Only an edge with more tabs past it fades (HushGram's
        // CategoryStrip.java, 2026-12-28).
        scroll.setHorizontalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength(Math.round(FADE_DP * context.getResources().getDisplayMetrics().density));
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        scroll.addView(row, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    /** Puts the chips in [scroll]'s row and answers the selected one's view. */
    @Nullable
    private View fill(HorizontalScrollView scroll) {
        LinearLayout row = (LinearLayout) scroll.getChildAt(0);
        row.removeAllViews();
        Context context = row.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        row.setPaddingRelative(Math.round(8 * density), 0, Math.round(8 * density), 0);
        // The page's colour behind the strip. The copy keeps its own, the same colour ending in the
        // hairline, which covers the rows scrolling under it.
        if (!PINNED_TAG.equals(scroll.getTag())) scroll.setBackground(surface(context));
        View current = null;
        if (groups.isEmpty()) {
            for (Chip section : chips) {
                boolean open = section.id.equals(selected);
                View chip = chip(context, section.title, section.icon, section.fresh, open, () -> opener.open(section.id));
                if (open) current = chip;
                add(row, chip, density);
            }
        } else {
            View all = chip(context, L10n.t("All"), null, false, group < 0, () -> picker.pick(-1));
            if (group < 0) current = all;
            add(row, all, density);
            for (int each : groups) {
                boolean open = each == group;
                View chip = chip(context, CategoryGroups.title(each), null, false, open, () -> picker.pick(each));
                if (open) current = chip;
                add(row, chip, density);
            }
        }
        return current;
    }

    private static void add(LinearLayout row, View chip, float density) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        row.addView(chip, params);
    }

    private static void center(HorizontalScrollView scroll, @Nullable View current) {
        if (current != null) scroll.post(() -> {
            // Centered where it can be, so the chips on both sides of it show.
            int x = current.getLeft() - (scroll.getWidth() - current.getWidth()) / 2;
            scroll.scrollTo(Math.max(0, x), 0);
        });
    }

    /**
     * A tab: the name alone, no box and no icon. The one showing is medium weight in the title colour
     * over a 2 dp accent bar on the strip's hairline; the rest are regular weight in the summary grey.
     * The icon code is kept for the section's glyph elsewhere and not drawn here.
     */
    private static View chip(Context context, CharSequence name, @Nullable String iconCode, boolean fresh,
                             boolean open, Runnable action) {
        ScreenColors colors = ScreenColors.current();
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout chip = new LinearLayout(context);
        chip.setTag(CHIP_TAG);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        int side = Math.round(12 * density);
        chip.setPaddingRelative(side, 0, side, 0);
        chip.setMinimumHeight(Math.round(48 * density));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setSelected(open);
        GradientDrawable bar = new GradientDrawable();
        bar.setColor(open ? colors.accent : Color.TRANSPARENT);
        bar.setCornerRadius(Math.round(2 * density));
        android.graphics.drawable.LayerDrawable underline = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{bar});
        underline.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        underline.setLayerHeight(0, Math.round(2 * density));
        underline.setLayerInsetRelative(0, side, 0, side, 0);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(Math.round(ScreenColors.ELEMENT_RADIUS * density));
        chip.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.heading), underline, mask));

        TextView title = new TextView(context);
        title.setId(NAME_ID);
        title.setText(name);
        title.setSingleLine(true);
        title.setTextColor(open ? colors.title : colors.summary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(android.graphics.Typeface.create(open ? "sans-serif-medium" : "sans-serif",
                android.graphics.Typeface.NORMAL));
        chip.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        NewRowDots.paintTitle(title, fresh, colors.accent);
        // A chip can still receive focus when the label has scrolled beyond the edge.
        CharSequence announcement = title.getContentDescription();
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.setOnClickListener(tapped -> {
            if (!open) action.run();
        });
        chip.setAccessibilityDelegate(new ChipSemantics(action, open, announcement == null ? name : announcement));
        return chip;
    }

    /** A chip is a button named by what it shows, and the one showing says it's selected. */
    private static final class ChipSemantics extends View.AccessibilityDelegate {
        private final Runnable action;
        private final boolean open;

        private final CharSequence label;

        ChipSemantics(Runnable action, boolean open, CharSequence label) {
            this.label = label;
            this.action = action;
            this.open = open;
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
            info.setContentDescription(label);
            info.setSelected(open);
        }

        @Override
        public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                if (!open) this.action.run();
                return true;
            }
            return super.performAccessibilityAction(host, action, arguments);
        }
    }
}
