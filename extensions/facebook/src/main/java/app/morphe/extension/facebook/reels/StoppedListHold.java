/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Ignore holds that stop a scroll (#657): a finger put down to stop the feed while it still moves,
 * or one that drags the feed before it rests, opens no reactions however long it stays down, with
 * the switch on. A hold on a feed already at rest works as it always did.
 *
 * <p>Every touch on a Facebook screen comes through {@link PostLongPress#touch} before any view
 * gets it, so at the finger-down the feed is still moving if it is. A list that scrolls marks its
 * window's views as scrolled, and the window tells its scroll listeners as it draws, frame by
 * frame (RecyclerView's own scroll state keeps no name in 588). Other views scroll too, and a
 * list that lays out again tells the window as well, so a frame only counts when the feed list
 * under the last finger-down shows a different first row or has it somewhere else. A finger that
 * comes down on that list within {@link #MOVING_MS} of its last move stopped it; one whose gesture
 * saw it move after the finger came down dragged it. Both holds that open reactions ask
 * {@link #skipping}: Hold a feed photo or video to react before it long-presses Like, and
 * Facebook's own long press on Like
 * ({@link app.morphe.extension.facebook.comments.CommentSheetOptions#skipReactionPicker}).
 */
public final class StoppedListHold {
    /** How long after the feed last moved, in milliseconds, a finger coming down still stops it: a few frames. */
    static final long MOVING_MS = 60L;
    /** Counted for a feed hold that would react, left to Facebook since its finger stopped or dragged the feed. */
    static final String FEED_HOLD = "feed hold passed: its finger stopped or dragged the feed";
    /** Counted for a long press on Like kept from opening the reactions, its finger having stopped or dragged the feed. */
    public static final String LIKE_HOLD = "Reaction picker kept closed: its finger stopped or dragged the feed";

    /** The windows listened to, so each gets one listener. Main thread only. */
    private static final Set<ViewTreeObserver> WATCHED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final ViewTreeObserver.OnScrollChangedListener SCROLLED = StoppedListHold::scrolled;

    /** The feed list under the last finger-down that found one. */
    private static WeakReference<View> list = new WeakReference<>(null);
    /** Its first row and where that row sat when last looked at. */
    private static WeakReference<View> first = new WeakReference<>(null);
    private static int firstTop;
    /** When, in uptime, that list last moved; -1 before it did. */
    private static long movedAt = -1L;
    /** When, in uptime, the finger of the gesture going on came down. */
    private static long downAt = -1L;
    /** Whether a finger is down. */
    private static boolean down;
    /** Why this gesture's hold doesn't count, or null while it does. */
    @Nullable
    private static String why;

    private StoppedListHold() {
    }

    /** Whether the switch is on. */
    static boolean on() {
        return Utils.settingsReady() && Settings.SKIP_HOLD_THAT_STOPS_SCROLL.get();
    }

    /**
     * Every touch on the window whose top view is [root], first thing: a finger coming down on the
     * feed within {@link #MOVING_MS} of its last move stopped it. Starts listening to the window and
     * to the list under the finger.
     */
    static void touched(@Nullable View root, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            down = true;
            why = null;
            downAt = event.getDownTime();
            if (root == null || !on()) return;
            try {
                watch(root);
                View under = listAt(root, Math.round(event.getRawX()), Math.round(event.getRawY()));
                if (under == null) return;
                long since = downAt - movedAt;
                if (under == list.get() && movedAt >= 0 && since <= MOVING_MS) {
                    long ago = Math.max(0L, since);
                    why = "the finger came down " + ago + " ms after the feed last moved, stopping it";
                }
                list = new WeakReference<>(under);
                note(under);
            } catch (Throwable failure) {
                list = new WeakReference<>(null);
                HookStatus.threw(FamilyNames.REEL_GESTURES, "stopped feed", failure);
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            down = false;
        }
    }

    private static void watch(View root) {
        ViewTreeObserver tree = root.getViewTreeObserver();
        if (tree.isAlive() && WATCHED.add(tree)) tree.addOnScrollChangedListener(SCROLLED);
    }

    /** The vertical feed list holding ([x], [y]) on the screen, or null when the finger is on none. */
    @Nullable
    static View listAt(View root, int x, int y) {
        for (View view = PostLongPress.hit(root, x, y); view != null; ) {
            if (PostLongPress.isNamed(view, PostLongPress.LIST)
                    && (view.canScrollVertically(1) || view.canScrollVertically(-1))) {
                return view;
            }
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /** Notes [list]'s first row and where it sits, and says whether either changed since last noted. */
    private static boolean note(View list) {
        View row = list instanceof ViewGroup && ((ViewGroup) list).getChildCount() > 0
                ? ((ViewGroup) list).getChildAt(0) : null;
        int top = row == null ? 0 : row.getTop() - list.getScrollY();
        boolean moved = row != first.get() || top != firstTop;
        first = new WeakReference<>(row);
        firstTop = top;
        return moved;
    }

    /** A watched window scrolled: notes when the feed moved, and that the gesture going on moved it. */
    private static void scrolled() {
        try {
            View watched = list.get();
            if (watched == null || !note(watched)) return;
            long now = SystemClock.uptimeMillis();
            movedAt = now;
            if (down && why == null && now >= downAt) {
                why = "the feed moved " + (now - downAt) + " ms after the finger came down, dragging it";
            }
        } catch (Throwable failure) {
            list = new WeakReference<>(null);
            HookStatus.threw(FamilyNames.REEL_GESTURES, "stopped feed", failure);
        }
    }

    /**
     * Why the hold going on now opens no reactions, the switch being on: its finger stopped the
     * feed or dragged it. Null when it opens them.
     */
    @Nullable
    public static String skipping() {
        if (!down || !on()) return null;
        return why;
    }

    /** Forgets every gesture, list and window. For tests. */
    static void reset() {
        for (ViewTreeObserver tree : WATCHED) {
            if (tree.isAlive()) tree.removeOnScrollChangedListener(SCROLLED);
        }
        WATCHED.clear();
        list = new WeakReference<>(null);
        first = new WeakReference<>(null);
        firstTop = 0;
        movedAt = -1L;
        downAt = -1L;
        down = false;
        why = null;
    }
}
