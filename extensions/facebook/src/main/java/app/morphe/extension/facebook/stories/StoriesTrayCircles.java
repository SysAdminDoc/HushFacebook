/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.content.Context;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.navigation.CenteredFeed;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Home's stories row drawn as round pictures in one row, the way Instagram does (#260).
 *
 * <p>Facebook builds the row as a horizontal list of tiles and has no round tile to switch to, so
 * the look is applied to the views. The patch tells {@link #trayId} which view id the row's list
 * has and hands {@link #container} every pull-to-refresh wrapper around a new list. A tile added to
 * the list that carries that id is clipped to a circle cut from the middle of the tile and scaled
 * to the diameter chosen in settings. Facebook's own tile size is asked of {@link #tileWidth} and
 * {@link #tileHeight} too, so the tiles, and the row with them, come out one circle tall. Every
 * other list is left alone, and so is the row when the switch is off. Any failure here leaves the
 * tile as Facebook drew it.
 */
public final class StoriesTrayCircles {
    /** The diameter used when the setting is blank, in dp. */
    public static final int DEFAULT_DP = 72;
    public static final int MIN_DP = 40;
    public static final int MAX_DP = 120;

    private static volatile int trayId;

    /** Tiles already given a layout listener. */
    private static final Map<View, Boolean> TILES = Collections.synchronizedMap(new WeakHashMap<>());

    /** Lists already watched, so a recycled wrapper is not given a second listener. */
    private static final Map<ViewGroup, Boolean> WATCHED = Collections.synchronizedMap(new WeakHashMap<>());

    /** Views {@link #gray} drew faded and gray, so a recycled tile showing another story gets its color back. */
    private static final Map<View, Boolean> GRAYED = Collections.synchronizedMap(new WeakHashMap<>());

    /** How faded a watched story's tile is drawn (#666). */
    static final float GRAY_ALPHA = 0.5f;

    /** How deep in a tile the view reading its story out sits: one level down on 588. */
    private static final int LABEL_DEPTH = 3;

    @Nullable
    private static Paint gray;

    private StoriesTrayCircles() {
    }

    /** Injection point, in the row's render: the view id its list gets. Never throws. */
    public static void trayId(int id) {
        trayId = id;
    }

    /** Whether [view] is Home's Stories tray list. */
    public static boolean isTray(@Nullable View view) {
        return view != null && trayId != 0 && view.getId() == trayId;
    }

    /**
     * Injection point, before each pull-to-refresh wrapper a list factory returns: watches the lists
     * inside it for tiles. Never throws.
     */
    public static void container(@Nullable View wrapper) {
        try {
            if (!(wrapper instanceof ViewGroup) || !Utils.settingsReady()) return;
            boolean circles = Settings.STORIES_TRAY_CIRCLES.get();
            // Gray out watched stories (#666) draws on the same tiles.
            if (!circles && !SuggestedStories.grayWatched()) return;
            if (circles) HookStatus.invoked(FamilyNames.STORIES_TRAY_CIRCLES);
            ViewGroup group = (ViewGroup) wrapper;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof ViewGroup) watch((ViewGroup) child);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORIES_TRAY_CIRCLES, "tray container", failure);
            Logger.printException(() -> "Round stories tray: could not watch a list", failure);
        }
    }

    private static void watch(ViewGroup list) {
        if (WATCHED.put(list, Boolean.TRUE) != null) return;
        list.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                try {
                    if (parent.getId() != trayId || trayId == 0) return;
                    if (TILES.put(child, Boolean.TRUE) == null) {
                        child.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> tile(view));
                    }
                    tile(child);
                } catch (Throwable failure) {
                    HookStatus.threw(FamilyNames.STORIES_TRAY_CIRCLES, "tray tile", failure);
                }
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });
    }

    /** A tile of the row, as it's added and on each layout after: rounded and grayed by their switches. Never throws. */
    static void tile(View tile) {
        try {
            if (Settings.STORIES_TRAY_CIRCLES.get()) round(tile);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORIES_TRAY_CIRCLES, "tray tile", failure);
        }
        try {
            gray(tile);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, "tray tile gray", failure);
        }
    }

    /**
     * Gray out watched stories (#666): the part of [tile] that reads its story out, such as "Open
     * Kate's story, unseen story", drawn faded and without color when the tray said you watched it,
     * and drawn as Facebook does otherwise, a recycled tile included. The tile itself keeps its alpha,
     * which the list's add animation sets.
     */
    static void gray(View tile) {
        View labelled = labelled(tile, 0);
        boolean on = SuggestedStories.grayWatched();
        Boolean watched = on && labelled != null ? SuggestedStories.watchedTile(labelled.getContentDescription()) : null;
        restoreGrayedInside(tile, Boolean.TRUE.equals(watched) ? labelled : null, 0);
        if (!Boolean.TRUE.equals(watched)) return;
        if (GRAYED.put(labelled, Boolean.TRUE) == null || labelled.getLayerType() != View.LAYER_TYPE_HARDWARE) {
            labelled.setLayerType(View.LAYER_TYPE_HARDWARE, grayPaint());
        }
        if (labelled.getAlpha() != GRAY_ALPHA) labelled.setAlpha(GRAY_ALPHA);
        HookStatus.bound(FamilyNames.SUGGESTED_STORIES, "tray tile gray");
    }

    /** The first view in [view], itself included, a few levels deep, that reads something out. */
    @Nullable
    static View labelled(View view, int depth) {
        CharSequence label = view.getContentDescription();
        if (label != null && label.length() > 0) return view;
        if (depth >= LABEL_DEPTH || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = labelled(group.getChildAt(i), depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    /** Draws every view in [view] this grayed as Facebook does again, all but [keep]. */
    private static void restoreGrayedInside(View view, @Nullable View keep, int depth) {
        if (view != keep && GRAYED.remove(view) != null) {
            view.setLayerType(View.LAYER_TYPE_NONE, null);
            view.setAlpha(1f);
        }
        if (depth >= LABEL_DEPTH || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) restoreGrayedInside(group.getChildAt(i), keep, depth + 1);
    }

    private static Paint grayPaint() {
        Paint paint = gray;
        if (paint == null) {
            ColorMatrix noColor = new ColorMatrix();
            noColor.setSaturation(0f);
            paint = new Paint();
            paint.setColorFilter(new ColorMatrixColorFilter(noColor));
            gray = paint;
        }
        return paint;
    }

    /** Minimum short-side dp to treat a device as a tablet for proportional story tile scaling. */
    private static final int TABLET_MIN_DP = 600;

    /**
     * Injection point, as Facebook works out how wide a story tile is, in pixels: the chosen diameter
     * while Round stories tray is on, or half Facebook's width on tablets when Center the feed on
     * big screens is on (which halves Facebook's derived height in the same proportion). Never throws.
     */
    public static int tileWidth(@Nullable Context context, int width) {
        try {
            if (context == null || !Utils.settingsReady()) return width;
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            if (Settings.STORIES_TRAY_CIRCLES.get()) {
                HookStatus.bound(FamilyNames.STORIES_TRAY_CIRCLES, "tile size");
                return Math.round(diameterDp(Settings.STORIES_TRAY_SIZE.get()) * metrics.density);
            }
            if (CenteredFeed.on() && width > 1 && isTablet(metrics)) {
                return Math.max(1, Math.round(width * 0.5f));
            }
            return width;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORIES_TRAY_CIRCLES, "tile width", failure);
            return width;
        }
    }

    private static boolean isTablet(DisplayMetrics metrics) {
        return Math.min(metrics.widthPixels, metrics.heightPixels) >= TABLET_MIN_DP * metrics.density;
    }

    /**
     * Injection point, as Facebook turns a tile's width into its height: as tall as it is wide while
     * the switch is on. Facebook's tiles are almost twice as tall as wide, so a circle cut from one
     * left a blank band under the row. Never throws.
     */
    public static int tileHeight(int width, int height) {
        try {
            if (width <= 0 || !Utils.settingsReady() || !Settings.STORIES_TRAY_CIRCLES.get()) return height;
            return width;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.STORIES_TRAY_CIRCLES, "tile height", failure);
            return height;
        }
    }

    /** The diameter in dp a setting value means: its digits kept inside the allowed range, the default if blank. */
    public static int diameterDp(@Nullable String saved) {
        if (saved == null || saved.trim().isEmpty() || saved.trim().length() > 4) return DEFAULT_DP;
        try {
            int dp = Integer.parseInt(saved.trim());
            return Math.max(MIN_DP, Math.min(MAX_DP, dp));
        } catch (NumberFormatException notANumber) {
            return DEFAULT_DP;
        }
    }

    /** How far a square of [side] pixels is scaled to be [diameter] pixels across, never above full size. */
    public static float scale(int diameter, int side) {
        if (side <= 0) return 1f;
        return Math.min(1f, diameter / (float) side);
    }

    /**
     * Where the story's card sits inside [tile], as left, top, right, bottom. Facebook wraps the card
     * in a tile a few pixels wider and taller than it, so a circle cut from the tile ran past the
     * card's sides and came out with flat edges on a phone. A tile holding one laid out view is cut
     * from that view, any other from inside its padding.
     */
    static int[] card(View tile) {
        if (tile instanceof ViewGroup && ((ViewGroup) tile).getChildCount() == 1) {
            View card = ((ViewGroup) tile).getChildAt(0);
            if (card.getWidth() > 0 && card.getHeight() > 0) {
                return new int[] {card.getLeft(), card.getTop(), card.getRight(), card.getBottom()};
            }
        }
        return new int[] {tile.getPaddingLeft(), tile.getPaddingTop(),
            tile.getWidth() - tile.getPaddingRight(), tile.getHeight() - tile.getPaddingBottom()};
    }

    /** Clips [tile] to a circle cut from the middle of its card and scales it to the chosen diameter. */
    static void round(View tile) {
        if (tile.getWidth() <= 0 || tile.getHeight() <= 0) return;
        int[] card = card(tile);
        int width = card[2] - card[0];
        int height = card[3] - card[1];
        if (width <= 0 || height <= 0) return;
        final int side = Math.min(width, height);
        final int left = card[0] + (width - side) / 2;
        final int top = card[1] + (height - side) / 2;
        float density = tile.getResources().getDisplayMetrics().density;
        int diameter = Math.round(diameterDp(Settings.STORIES_TRAY_SIZE.get()) * density);
        float scale = scale(diameter, side);
        tile.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(left, top, left + side, top + side);
            }
        });
        tile.setClipToOutline(true);
        tile.setPivotX(left + side / 2f);
        tile.setPivotY(top + side / 2f);
        if (tile.getScaleX() != scale) {
            tile.setScaleX(scale);
            tile.setScaleY(scale);
        }
        HookStatus.bound(FamilyNames.STORIES_TRAY_CIRCLES, "tray tile");
    }

    /** For tests: forgets the watched lists, the grayed views and the row's id. */
    static void forgetForTests() {
        WATCHED.clear();
        TILES.clear();
        GRAYED.clear();
        trayId = 0;
    }
}
