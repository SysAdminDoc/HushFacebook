/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.navigation;

import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Feed behind the status bar (discussion #674), HushGram's GlassReach (#462) for Facebook 588. On
 * Android 15 and newer 588 lays its main screen out below the status bar and fills the gap with a
 * plain strip of the top bar's color, so Home's posts stopped at that strip.
 *
 * <p>Home's list sits in its page of the tab pager, in the view the top bar is drawn over. The view
 * holding the list inside Home's page, or the one under the top bar when there's no pager, is
 * pulled up by the status bar's height, the list is padded by it and its posts are moved down by it
 * in the same frame, so the first post starts where it did under the top bar (D#674), and every
 * parent from the pulled view's up to the content view at the window's top stops clipping its
 * children. Each of those parents is clipped to its own box opened
 * that far up instead, and every other child of theirs to its own box cut off at the parent's top,
 * so nothing else draws anywhere it didn't: the top bar sliding away on scroll still goes out of
 * sight at the top of the screen, not behind the clock. The strip over the posts is {@link
 * TranslucentBars}' to make clear or frosted.
 *
 * <p>Nothing moves unless the main screen starts exactly the status bar's height below the window's
 * top, and only for Home's list on screen. Another tab, Reels, the status bar hidden, the switch off
 * or a paused Facebook puts everything back on the next frame, and so does Facebook changing the
 * margin or the padding this set, after which the feed is left as Facebook has it for {@link
 * #REST_MS}. Main thread only.
 */
final class FeedReach {
    /** How many parents up from the top bar's the content view at the window's top is looked for. */
    static final int DEPTH = 16;
    /** How deep under the top bar Home's list is looked for: through the tab pager, its page and the page's wrappers. */
    static final int LIST_DEPTH = 8;
    /** How long a feed Facebook put back is left as Facebook has it, in ms. */
    static final long REST_MS = 3000;

    private static final int HOLDS = 0;
    private static final int LET_GO = 1;
    private static final int UNDONE = 2;
    private static final int LIGHT = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;

    /** The parents told not to clip, with whether each clipped its children and its padding before. */
    private final Map<ViewGroup, boolean[]> unclipped = new WeakHashMap<>();
    /** Each view this gave a clip box, with the box, so a box Facebook sets meanwhile is left alone. */
    private final Map<View, Rect> boxed = new WeakHashMap<>();
    private WeakReference<View> pulled = new WeakReference<>(null);
    private WeakReference<View> list = new WeakReference<>(null);
    private WeakReference<View> panel = new WeakReference<>(null);
    /** The pulled view's own top margin, and the list's own top padding and whether it clipped to it. */
    private int margin;
    private int padding;
    private boolean listClips;
    /** Where the panel holding the top bar sat in the window: just below the status bar. */
    int panelTop;
    /** How far the feed runs up behind the status bar, 0 while it doesn't. */
    int gap;
    /** Until when, in uptime ms, a feed Facebook put back is left alone. */
    long restsUntil;
    /** Facebook's light status bar flag before this set one, and the one this set, or -1. */
    private int facebooksIcons = -1;
    private int iconsSet = -1;
    private WeakReference<View> iconsOn = new WeakReference<>(null);
    private boolean describedNoPull;
    private final int[] at = new int[2];
    private final Rect box = new Rect();
    private final Rect read = new Rect();
    private final List<View> path = new ArrayList<>();

    /** Whether the switch is on, nothing paused and the settings ready. */
    static boolean on() {
        return Utils.settingsReady() && !Setting.isPaused() && Settings.FEED_BEHIND_STATUS_BAR.get();
    }

    /**
     * Runs Home's feed under [bar], the top bar, on up behind the status bar [inset] tall, or keeps
     * it there with every clip as this left it. Says how far the feed runs up, 0 while it doesn't.
     * Once the feed runs up, [bar] can be null: the top bar out of sight doesn't let it go.
     */
    int reach(@Nullable View bar, int inset, long now) {
        if (gap > 0) {
            int held = holds(inset);
            if (held == HOLDS) {
                // A parent can get its clip back from Facebook, and a child can move or change size.
                keepClips();
                return gap;
            }
            if (held == UNDONE) restsUntil = now + REST_MS;
            // Laid out as it was pulled until the next frame, so Home is looked for again then.
            retreat();
            return 0;
        }
        if (now < restsUntil || bar == null || inset <= 0 || !bar.isShown()) return 0;
        ViewParent up = bar.getParent();
        if (!(up instanceof ViewGroup)) return 0;
        ViewGroup source = (ViewGroup) up;
        View top = frameOf(source, inset);
        if (top == null) return 0;
        for (int i = 0, n = source.indexOfChild(bar); i < n; i++) {
            View feed = source.getChildAt(i);
            if (feed.getVisibility() != View.VISIBLE || feed.getTop() != 0 || feed.getHeight() <= 0) continue;
            path.clear();
            View home = homeIn(feed, path);
            if (home == null || !across(home)) {
                path.clear();
                continue;
            }
            View pull = pulledIn(path);
            boolean opens = pull != null && opens(pull, top);
            if (!opens && !describedNoPull) {
                describedNoPull = true;
                String parents = describe(path);
                Logger.printDebug(() -> "Feed behind the status bar: Home's list found, nothing to pull up in " + parents);
            }
            path.clear();
            if (!opens) continue;
            take(source, pull, home, top, inset);
            return gap;
        }
        return 0;
    }

    /**
     * Pulls [pull] up by [inset] and pads [home], the list in it, by the same, with every parent from
     * [pull]'s up to [top] kept from clipping.
     */
    private void take(ViewGroup source, View pull, View home, View top, int inset) {
        for (View view = (View) pull.getParent(); ; view = (View) view.getParent()) {
            stopClipping((ViewGroup) view);
            if (view == top) break;
        }
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) pull.getLayoutParams();
        margin = params.topMargin;
        params.topMargin -= inset;
        pull.setLayoutParams(params);
        pull.offsetTopAndBottom(-inset);
        padding = home.getPaddingTop();
        listClips = !(home instanceof ViewGroup) || ((ViewGroup) home).getClipToPadding();
        home.setPadding(home.getPaddingLeft(), padding + inset, home.getPaddingRight(), home.getPaddingBottom());
        if (home instanceof ViewGroup) ((ViewGroup) home).setClipToPadding(false);
        shiftRows(home, inset);
        source.getLocationInWindow(at);
        panelTop = at[1];
        pulled = new WeakReference<>(pull);
        list = new WeakReference<>(home);
        panel = new WeakReference<>(source);
        gap = inset;
        keepClips();
    }

    /**
     * Whether the feed still runs up: the same inset, Home's list showing across the screen, the
     * panel where it was, and the margin and padding as this set them, or else whether Facebook
     * changed those ({@link #UNDONE}) or Home went ({@link #LET_GO}).
     */
    private int holds(int inset) {
        View pull = pulled.get();
        View home = list.get();
        View source = panel.get();
        if (pull == null || home == null || source == null || inset != gap || !home.isShown()) return LET_GO;
        ViewGroup.LayoutParams params = pull.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams) || ((ViewGroup.MarginLayoutParams) params).topMargin != margin - gap
                || home.getPaddingTop() != padding + gap) return UNDONE;
        source.getLocationInWindow(at);
        return at[1] == panelTop && across(home) ? HOLDS : LET_GO;
    }

    /** Whether [view] sits across the screen, and not off to one side as a page beside the one showing. */
    private boolean across(View view) {
        view.getLocationInWindow(at);
        return Math.abs(at[0]) < Math.max(1, view.getWidth() / 2);
    }

    /**
     * The parent of [source] at the window's top, the content view, when [source] starts exactly
     * [inset] below it and every view between them does too. Null otherwise.
     */
    @Nullable
    static View frameOf(ViewGroup source, int inset) {
        int[] at = new int[2];
        source.getLocationInWindow(at);
        if (at[1] != inset) return null;
        View view = source;
        for (int depth = 0; depth < DEPTH; depth++) {
            ViewParent up = view.getParent();
            if (!(up instanceof ViewGroup)) return null;
            view = (View) up;
            view.getLocationInWindow(at);
            if (at[1] == 0) return view;
            if (at[1] != inset) return null;
        }
        return null;
    }

    /**
     * Home's list in [feed], with every view down to it added to [path], [feed] first: down through
     * the views filling their parent from its top corner to its bottom padding, so through the tab
     * pager only into the page on screen. Null when another tab's page is on screen. Home's list may
     * have no posts in it yet.
     */
    @Nullable
    static View homeIn(View feed, List<View> path) {
        View at = feed;
        for (int depth = 0; depth <= LIST_DEPTH && at != null; depth++) {
            path.add(at);
            if (TranslucentBars.isList(at)) return at;
            if (!(at instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) at;
            View next = null;
            for (int i = 0, n = group.getChildCount(); i < n && next == null; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && child.getLeft() - group.getScrollX() == 0
                        && child.getTop() == 0 && child.getWidth() == group.getWidth() && child.getHeight() > 0
                        && child.getHeight() >= group.getHeight() - group.getPaddingBottom()) next = child;
            }
            at = next;
        }
        return null;
    }

    /**
     * The view in [path] to pull up: the first below the last tab pager, so no other tab's page
     * moves, that a FrameLayout lays out from its top margin as tall as itself.
     */
    @Nullable
    static View pulledIn(List<View> path) {
        int from = 0;
        for (int i = 0; i < path.size(); i++) {
            if (TranslucentBars.isPager(path.get(i))) from = i + 1;
        }
        for (int i = from; i < path.size(); i++) {
            View view = path.get(i);
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (view.getParent() instanceof FrameLayout && params instanceof FrameLayout.LayoutParams
                    && params.height == ViewGroup.LayoutParams.MATCH_PARENT) return view;
        }
        return null;
    }

    /** Whether every view from [pull] up to [top] can be opened up: none has a clip box of Facebook's own. */
    private boolean opens(View pull, View top) {
        for (View view = pull; view != top; view = (View) view.getParent()) {
            if (view.getClipBounds(read)) return false;
        }
        return true;
    }

    /** Tells [group] not to clip its children, nor its padding when it has some at the top. */
    private void stopClipping(ViewGroup group) {
        if (!unclipped.containsKey(group)) unclipped.put(group, new boolean[] {group.getClipChildren(), group.getClipToPadding()});
        group.setClipChildren(false);
        if (group.getPaddingTop() > 0) group.setClipToPadding(false);
    }

    /**
     * Each parent kept from clipping, and each of their children kept to its own box: opened up by
     * the gap for a parent on the way up, and cut off at its parent's top for every other child, the
     * top bar sliding away included. The pulled view's own box already reaches up.
     */
    private void keepClips() {
        View pull = pulled.get();
        for (ViewGroup group : unclipped.keySet()) {
            if (group.getClipChildren()) group.setClipChildren(false);
            if (group.getPaddingTop() > 0 && group.getClipToPadding()) group.setClipToPadding(false);
            for (int i = 0, n = group.getChildCount(); i < n; i++) {
                View child = group.getChildAt(i);
                int top;
                if (unclipped.containsKey(child)) {
                    top = -gap;
                } else if (child == pull) {
                    top = 0;
                } else {
                    float parentTop = group.getScrollY() - child.getTop() - child.getTranslationY();
                    top = Math.max(0, Math.min(child.getHeight(), (int) Math.ceil(parentTop)));
                }
                boxTo(child, top);
            }
        }
    }

    /** Clips [view] to its own box from [top] down, unless Facebook gave it a clip box of its own. */
    private void boxTo(View view, int top) {
        Rect mine = boxed.get(view);
        boolean clipped = view.getClipBounds(read);
        if (mine == null ? clipped : !clipped || !read.equals(mine)) return;
        box.set(0, top, view.getWidth(), view.getHeight());
        if (box.equals(mine)) return;
        if (mine == null) {
            mine = new Rect();
            boxed.put(view, mine);
        }
        mine.set(box);
        view.setClipBounds(mine);
    }

    /**
     * Status bar icons that read over [colour], what shows behind them: dark ones over a light color.
     * Set once each time the icons wanted change, so Facebook setting its own afterwards stands.
     */
    void icons(View window, int colour) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        WindowInsetsController bars = window.getWindowInsetsController();
        if (bars == null) return;
        int wanted = darkIcons(colour) ? LIGHT : 0;
        if (wanted == iconsSet) return;
        int now = bars.getSystemBarsAppearance() & LIGHT;
        if (iconsSet < 0) facebooksIcons = now;
        iconsSet = wanted;
        iconsOn = new WeakReference<>(window);
        if (now != wanted) bars.setSystemBarsAppearance(wanted, LIGHT);
    }

    /** Whether status bar icons over [colour] are dark: it's a light color. */
    static boolean darkIcons(int colour) {
        return Color.luminance(colour | 0xFF000000) > 0.5f;
    }

    /** Facebook's own status bar icons back, unless Facebook set others since. */
    private void iconsBack() {
        View window = iconsOn.get();
        if (iconsSet >= 0 && facebooksIcons != iconsSet && window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController bars = window.getWindowInsetsController();
            if (bars != null && (bars.getSystemBarsAppearance() & LIGHT) == iconsSet) bars.setSystemBarsAppearance(facebooksIcons, LIGHT);
        }
        iconsSet = -1;
        facebooksIcons = -1;
        iconsOn = new WeakReference<>(null);
    }

    /** Each view in [path], its class and height, for the debug log. */
    private static String describe(List<View> path) {
        StringBuilder found = new StringBuilder();
        for (View view : path) {
            found.append(view.getClass().getSimpleName()).append(' ').append(view.getHeight())
                    .append(view.getParent() instanceof FrameLayout ? " in a frame, " : ", ");
        }
        return found.toString();
    }

    /** Puts everything back as Facebook had it, leaving alone whatever Facebook changed since. */
    void retreat() {
        iconsBack();
        if (gap == 0 && unclipped.isEmpty() && boxed.isEmpty()) return;
        View pull = pulled.get();
        if (pull != null && pull.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) pull.getLayoutParams();
            if (params.topMargin == margin - gap) {
                params.topMargin = margin;
                pull.setLayoutParams(params);
                pull.offsetTopAndBottom(gap);
            }
        }
        View home = list.get();
        if (home != null) {
            shiftRows(home, -gap);
            if (home.getPaddingTop() == padding + gap) {
                home.setPadding(home.getPaddingLeft(), padding, home.getPaddingRight(), home.getPaddingBottom());
            }
            if (home instanceof ViewGroup) ((ViewGroup) home).setClipToPadding(listClips);
        }
        for (Map.Entry<View, Rect> entry : boxed.entrySet()) {
            View view = entry.getKey();
            if (view.getClipBounds(read) && read.equals(entry.getValue())) view.setClipBounds(null);
        }
        boxed.clear();
        for (Map.Entry<ViewGroup, boolean[]> entry : unclipped.entrySet()) {
            entry.getKey().setClipChildren(entry.getValue()[0]);
            entry.getKey().setClipToPadding(entry.getValue()[1]);
        }
        unclipped.clear();
        pulled = new WeakReference<>(null);
        list = new WeakReference<>(null);
        panel = new WeakReference<>(null);
        gap = 0;
    }

    /**
     * Moves every post in [home] by [dy], in the frame its padding changes. A list keeps its first
     * post where it is when its padding changes (AndroidX's layout managers anchor on it), so the
     * padding alone left the first post, Home's composer, up under the top bar (D#674). Moved with
     * the padding, the posts stay where they were on screen, at the top or scrolled down.
     */
    private static void shiftRows(View home, int dy) {
        if (!(home instanceof ViewGroup) || dy == 0) return;
        ViewGroup rows = (ViewGroup) home;
        for (int i = 0, n = rows.getChildCount(); i < n; i++) rows.getChildAt(i).offsetTopAndBottom(dy);
    }

    /** Home's list while the feed runs up behind the status bar, null otherwise. */
    @Nullable
    View home() {
        return gap > 0 ? list.get() : null;
    }
}
