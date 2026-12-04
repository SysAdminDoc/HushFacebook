/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Modified for HushGram (Instagram), 2026.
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
import android.os.Build;
import android.os.Bundle;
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

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Utils;

/**
 * The sections as tiles in two columns (three on a screen 600 dp wide or more), in place of the
 * one row each section has on the settings home ({@link Settings#CATEGORY_GRID}). One row of the
 * list holds the whole grid. A tile shows the section's icon, title and intro. A tap opens that
 * section below the tiles, as a section's row does, and a tap on the open one folds it again.
 */
final class CategoryGrid extends Preference {
    static final String KEY = "hushfacebook_category_grid";
    /** Marks a tile's view, so a test can find it. */
    static final String TILE_TAG = "hushfacebook_category_tile";

    /** What a tap on a tile does. */
    interface Opener {
        void open(String id);
    }

    /** What one tile shows: a section's route id, title, intro and icon, whether it's open and has a new row. */
    static final class Tile {
        final String id;
        final CharSequence title;
        @Nullable final CharSequence intro;
        final String icon;
        final boolean open;
        final boolean fresh;

        Tile(String id, CharSequence title, @Nullable CharSequence intro, String icon, boolean open, boolean fresh) {
            this.id = id;
            this.title = title;
            this.intro = intro;
            this.icon = icon;
            this.open = open;
            this.fresh = fresh;
        }
    }

    private final Opener opener;
    private List<Tile> tiles = Collections.emptyList();

    CategoryGrid(Context context, Opener opener) {
        super(context);
        this.opener = opener;
        setKey(KEY);
        setPersistent(false);
        setSelectable(false);
    }

    /**
     * Whether the home shows its sections as tiles. A look of this screen, so a pause leaves it as
     * it is (Settings keeps it), and nothing is read before the settings are ready.
     */
    static boolean wanted() {
        return Utils.settingsReady() && Settings.CATEGORY_GRID.get();
    }

    /** The sections to show, in page order. The list draws the row anew each time, so no redraw is asked for. */
    void show(List<Tile> next) {
        tiles = new ArrayList<>(next);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        LinearLayout grid = new LinearLayout(getContext());
        grid.setOrientation(LinearLayout.VERTICAL);
        return grid;
    }

    @Override
    protected void onBindView(View view) {
        LinearLayout grid = (LinearLayout) view;
        grid.removeAllViews();
        Context context = grid.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * density);
        int inset = Math.round(12 * density);
        grid.setPaddingRelative(inset, gap, inset, gap);
        grid.setBackgroundColor(ScreenColors.current().background);
        int columns = context.getResources().getConfiguration().screenWidthDp >= 600 ? 3 : 2;
        for (int start = 0; start < tiles.size(); start += columns) {
            LinearLayout line = new LinearLayout(context);
            line.setOrientation(LinearLayout.HORIZONTAL);
            for (int column = 0; column < columns; column++) {
                int at = start + column;
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.MATCH_PARENT, 1);
                params.setMargins(gap, gap, gap, gap);
                if (at < tiles.size()) line.addView(tile(context, tiles.get(at)), params);
                else line.addView(new View(context), params);
            }
            grid.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private View tile(Context context, Tile section) {
        ScreenColors colors = ScreenColors.current();
        float density = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(14 * density);
        LinearLayout tile = new LinearLayout(context);
        tile.setTag(TILE_TAG);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.START);
        tile.setPaddingRelative(pad, pad, pad, pad);
        tile.setMinimumHeight(Math.round(64 * density));
        tile.setClickable(true);
        tile.setFocusable(true);
        GradientDrawable surface = new GradientDrawable();
        // The open section's tile reads as selected: an accent outline over a faint accent fill.
        surface.setColor(section.open ? blend(colors.card, colors.accent) : colors.card);
        surface.setCornerRadius(Math.round(ScreenColors.CONTAINER_RADIUS * density));
        surface.setStroke(Math.round((section.open ? 2 : 1) * density), section.open ? colors.accent : colors.outline);
        tile.setBackground(new RippleDrawable(ScreenColors.interactionRipple(colors.heading), surface, null));

        ImageView icon = new ImageView(context);
        icon.setImageDrawable(SettingsIcons.icon(context, section.icon, colors.heading));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int size = Math.round(24 * density);
        tile.addView(icon, new LinearLayout.LayoutParams(size, size));

        TextView title = new TextView(context);
        title.setId(android.R.id.title);
        title.setText(section.title);
        title.setTextColor(section.open ? colors.heading : colors.title);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = Math.round(8 * density);
        tile.addView(title, titleParams);

        if (!TextUtils.isEmpty(section.intro)) {
            TextView summary = new TextView(context);
            summary.setId(android.R.id.summary);
            summary.setText(section.intro);
            summary.setTextColor(colors.summary);
            summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            summary.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
            LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            summaryParams.topMargin = Math.round(2 * density);
            tile.addView(summary, summaryParams);
        }
        NewRowDots.paintTitle(title, section.fresh, colors.accent);
        tile.setOnClickListener(tapped -> opener.open(section.id));
        tile.setAccessibilityDelegate(new TileSemantics(section, title));
        return tile;
    }

    private static int blend(int base, int accent) {
        return Color.argb(255,
                (Color.red(base) * 85 + Color.red(accent) * 15) / 100,
                (Color.green(base) * 85 + Color.green(accent) * 15) / 100,
                (Color.blue(base) * 85 + Color.blue(accent) * 15) / 100);
    }

    /** A tile is a button that says whether its section is open, and is named by its title and intro. */
    private final class TileSemantics extends View.AccessibilityDelegate {
        private final Tile section;
        private final TextView title;

        TileSemantics(Tile section, TextView title) {
            this.section = section;
            this.title = title;
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setClassName(Button.class.getName());
            CharSequence label = TextUtils.isEmpty(section.intro) ? section.title
                    : TextUtils.concat(section.title, "\n", section.intro);
            if (NewRowDots.TAG.equals(title.getTag())) label = TextUtils.concat(label, ", ", L10n.t("New"));
            CharSequence state = L10n.t(section.open ? "Expanded" : "Collapsed");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                info.setStateDescription(state);
            } else {
                label = TextUtils.concat(label, ", ", state);
            }
            info.setContentDescription(label);
            info.setClickable(true);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
            info.addAction(section.open ? AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE
                    : AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND);
        }

        @Override
        public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_CLICK
                    || action == AccessibilityNodeInfo.ACTION_EXPAND && !section.open
                    || action == AccessibilityNodeInfo.ACTION_COLLAPSE && section.open) {
                opener.open(section.id);
                return true;
            }
            return super.performAccessibilityAction(host, action, arguments);
        }
    }
}
