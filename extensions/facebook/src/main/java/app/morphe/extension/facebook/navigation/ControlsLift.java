/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.SeekBar;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Facebook's own video controls, kept above the tab bar while pages run under it (#412). The Reels
 * tab on the S22 (585, 2026-11-08) shows a reel's time and seek bar in a host pinned to the bottom
 * of the viewer, beside the list of reels rather than in a reel's page:
 *
 * <pre>
 *   ViewGroup 0,75-1080,2316                the viewer
 *     ViewGroup 0,75-1080,2316              filling it
 *       RecyclerView 0,75-1080,2316         the list of reels
 *     RelativeLayout 0,1261-1080,2316       the controls' host
 *       RelativeLayout 0,1261-1080,2316
 *         LinearLayout 0,2179-291,2316      the time
 *         LinearLayout 0,2245-1080,2316
 *           SeekBar 0,2248-1080,2316
 * </pre>
 *
 * <p>Running the page under the tab bar takes the viewer's bottom, and the host with it, from the
 * tab bar's top down to the window's, so the time, the bar and its gray replay graph sat behind the
 * pill, played or paused. Each frame, every host held is moved up by as much as its bottom is under
 * the top of the tab bar's rows on screen, which is where Facebook had it before the stretch, and
 * it follows the bar as it slides away and back.
 *
 * <p>A host is the SeekBar's ancestor, a few levels up, whose parent is a viewer at least three
 * quarters of the window tall: the host is under two thirds of the viewer's height, doesn't scroll,
 * and sits beside a view that fills the viewer. A video in the feed sits in a player much shorter
 * than that, and the feed's rows don't fill their list, so feed videos keep their controls.
 *
 * <p>From 591 the host is a Litho ComponentHost around the controls, the one {@code ReelBarFollow}
 * moves too. Litho gives it back its own translation as it binds it for each reel, and hands it to
 * another part of a page once the controls leave it. So the move is this one's own in {@link
 * ViewLift}, and a host that no longer holds its SeekBar is let go. Before, a move counted here after
 * Litho had taken it off was given back all the same: a caption's shade and the speaker sat hundreds
 * of pixels up the reel, and an author's row was gone from others (S22, 2026-12-22).
 */
final class ControlsLift {
    static final String LIFTED = "Video controls lifted above the tab bar";
    /** How far above a SeekBar its host may be. Three levels on 585. */
    static final int LEVELS_UP = 6;
    /** How deep under the page a SeekBar is looked for. Ten levels on 585. */
    static final int FIND_DEPTH = 24;
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** A host held: the SeekBar it was found by, and how far this has it moved up. */
    private static final class Held {
        final WeakReference<View> bar;
        int lift;

        Held(View bar) {
            this.bar = new WeakReference<>(bar);
        }
    }

    /** Each host held, by the host. */
    private final Map<View, Held> held = new WeakHashMap<>();
    private final int[] origin = new int[2];

    /**
     * Looks under [page] for a host whose bottom is under [edge], the tab bar's laid-out top, in a
     * window [height] tall, and holds each new one. Answers whether it found one it didn't hold yet.
     */
    boolean find(@Nullable View page, int edge, int height) {
        if (page == null || height <= 0) return false;
        page.getLocationInWindow(origin);
        return search(page, origin[0], origin[1], edge, page.getRootView().getWidth(), height, 0);
    }

    /** [view] at [left], [top] in the window: views wholly above the edge or off the screen's sides are passed by. */
    private boolean search(View view, int left, int top, int edge, int width, int height, int depth) {
        if (view.getVisibility() != View.VISIBLE || view.getHeight() <= 0) return false;
        if (top + view.getHeight() <= edge || left + view.getWidth() <= 0 || left >= width) return false;
        if (view instanceof SeekBar) {
            View host = hostOf(view, height);
            if (host == null || held.containsKey(host)) return false;
            held.put(host, new Held(view));
            Logger.printDebug(() -> "See-through bars: holding video controls above the tab bar, " + host.getClass().getName());
            return true;
        }
        if (depth >= FIND_DEPTH || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        boolean found = false;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            found |= search(child, left + child.getLeft() - group.getScrollX(), top + child.getTop() - group.getScrollY(),
                    edge, width, height, depth + 1);
        }
        return found;
    }

    /** The host [bar] is pinned in, in a window [height] tall, or null when it isn't in a whole-screen viewer. */
    @Nullable
    static View hostOf(View bar, int height) {
        View up = bar;
        for (int level = 0; level < LEVELS_UP; level++) {
            ViewParent above = up.getParent();
            if (!(above instanceof ViewGroup)) return null;
            ViewGroup viewer = (ViewGroup) above;
            if (viewer.getHeight() * 4 >= height * 3) {
                boolean pinned = up.getHeight() * 3 < viewer.getHeight() * 2 && !up.canScrollVertically(1)
                        && !up.canScrollVertically(-1) && besideAFill(viewer, up);
                return pinned ? up : null;
            }
            up = viewer;
        }
        return null;
    }

    private static boolean besideAFill(ViewGroup viewer, View host) {
        for (int i = 0; i < viewer.getChildCount(); i++) {
            View child = viewer.getChildAt(i);
            if (child != host && child.getVisibility() == View.VISIBLE
                    && child.getWidth() == viewer.getWidth() && child.getHeight() == viewer.getHeight()) {
                return true;
            }
        }
        return false;
    }

    /**
     * One frame: each host moved up by as much as its bottom, where it's laid out, is under [cover],
     * the top of the tab bar's rows on screen, or {@link Integer#MAX_VALUE} with no rows there.
     */
    void place(int cover) {
        if (held.isEmpty()) return;
        Iterator<Map.Entry<View, Held>> each = held.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<View, Held> entry = each.next();
            View host = entry.getKey();
            Held its = entry.getValue();
            if (host == null) continue;
            if (!host.isAttachedToWindow() || !holds(host, its.bar.get())) {
                move(host, its, 0);
                each.remove();
                continue;
            }
            long under = (long) TranslucentBars.laidOutTop(host) + host.getHeight() - cover;
            int lift = (int) Math.max(0, under);
            if (lift != 0 && its.lift == 0) HookStatus.counted(FAMILY, LIFTED);
            move(host, its, lift);
        }
    }

    /** Every host back where Facebook has it. */
    void giveBack() {
        if (held.isEmpty()) return;
        for (Map.Entry<View, Held> entry : held.entrySet()) {
            if (entry.getKey() != null) move(entry.getKey(), entry.getValue(), 0);
        }
        held.clear();
    }

    /** Whether [bar] is still inside [host], which Litho can hand to another part of a page. */
    private static boolean holds(View host, @Nullable View bar) {
        View up = bar;
        for (int level = 0; level < LEVELS_UP && up != null; level++) {
            if (up == host) return true;
            ViewParent above = up.getParent();
            up = above instanceof View ? (View) above : null;
        }
        return false;
    }

    /** Moves [host] up by [lift] in all, on top of Facebook's own move and any other owner's. */
    private void move(View host, Held its, int lift) {
        if (lift == its.lift && lift == Math.round(ViewLift.liftBy(host, this))) return;
        ViewLift.shift(host, this, 0f, -lift);
        its.lift = lift;
    }
}
