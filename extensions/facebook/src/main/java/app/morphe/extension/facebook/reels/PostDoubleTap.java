/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.media.PinchZoom;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Double tap a post's photo for comments (#721): a double tap on a feed post's photo or video opens
 * the post's comments, as its Comment button does.
 *
 * <p>Facebook opens a feed photo or video on one tap, so a double tap would open it before the second
 * tap came. Every touch comes here first, from {@link PostLongPress#touch}. While the switch is on, a
 * quick tap on a post's photo, the one long-press view on the way to a feed row that {@link
 * PostLongPress#rowAt} takes for the photo, or on a feed video, above the post's footer, is held back
 * for the double tap timeout: its lift reaches Facebook as a cancel. A second tap on the same post in
 * that time, within the double tap slop, has its lift cancelled too and clicks Comment ({@link
 * PostLongPress#openComments}). A lone tap goes on to Facebook as a fresh tap at the same spot once the
 * time is up, so it still opens the photo or video, a moment late. A press that drags, lasts to the
 * long-press time or stops a moving feed is Facebook's at once, and so is any press off the photo or
 * video. A feed video's taps stay Double tap to skip's and Tap shows a pause button's while either is
 * on ({@link FeedVideoDoubleTap}). Off, paused or on a failure every touch goes through untouched.
 */
public final class PostDoubleTap {
    private static final String FAMILY = FamilyNames.REEL_GESTURES;
    private static final String WHERE = "feed double tap";

    /** Counted each time a double tap on a post's photo or video clicks its Comment button. */
    static final String OPENED = "Feed double tap opened comments";
    /** Counted each time a lone tap held back for a second one goes on to Facebook. */
    static final String HANDED_ON = "Feed tap handed on after the double tap wait";
    /** Counted for a press on a post's photo or video that stopped a moving feed, which is left alone. */
    static final String MOVING = "Feed double tap passed: feed still moving";

    private static final Runnable REPLAY = PostDoubleTap::replay;
    private static final ViewTreeObserver.OnScrollChangedListener SCROLLED =
            () -> lastScroll = SystemClock.uptimeMillis();
    private static final Set<ViewTreeObserver> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private static Handler main;
    private static volatile long lastScroll = Long.MIN_VALUE / 2;

    /** A finger down on a post's photo or video, and whether it follows a tap held back on that post. */
    private static boolean pressing, second;
    private static WeakReference<View> pressedRow = new WeakReference<>(null);
    private static float pressX, pressY, pressRawX, pressRawY;
    private static long pressTime;
    private static int slop;

    /** A lone tap held back, which goes on to Facebook at the same point in its window when its time is up. */
    private static boolean waiting;
    private static WeakReference<Activity> waitingIn = new WeakReference<>(null);
    private static WeakReference<View> waitingRow = new WeakReference<>(null);
    private static float waitX, waitY, waitRawX, waitRawY;
    private static long waitUp;
    /** True while the held tap is handed on, so this lets it through. */
    private static boolean replaying;

    private PostDoubleTap() {
    }

    /** One touch on [activity]'s window, whose top view is [root], before the long press sees it. Never throws. */
    static void touch(@Nullable Activity activity, @Nullable View root, MotionEvent event) {
        if (replaying || activity == null) return;
        try {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                down(activity, root, event);
                return;
            }
            if (!pressing) return;
            boolean moved = Math.hypot(event.getRawX() - pressRawX, event.getRawY() - pressRawY) > slop;
            if (action == MotionEvent.ACTION_MOVE) {
                if (moved) pressing = false;
                return;
            }
            pressing = false;
            // A second finger, a cancel, a drag or a long press stays Facebook's.
            if (action != MotionEvent.ACTION_UP || moved
                    || event.getEventTime() - pressTime >= ViewConfiguration.getLongPressTimeout()) return;
            View row = pressedRow.get();
            pressedRow = new WeakReference<>(null);
            if (row == null || !row.isAttachedToWindow()) return;
            event.setAction(MotionEvent.ACTION_CANCEL);
            if (second) {
                if (PostLongPress.openComments(row)) {
                    HookStatus.counted(FAMILY, OPENED);
                    Logger.printDebug(() -> "Feed double tap: " + OPENED);
                }
                return;
            }
            waiting = true;
            waitingIn = new WeakReference<>(activity);
            waitingRow = new WeakReference<>(row);
            waitX = pressX;
            waitY = pressY;
            waitRawX = pressRawX;
            waitRawY = pressRawY;
            waitUp = event.getEventTime();
            main().postDelayed(REPLAY, ViewConfiguration.getDoubleTapTimeout());
        } catch (Throwable failure) {
            drop();
            HookStatus.threw(FAMILY, WHERE, failure);
        }
    }

    private static void down(Activity activity, @Nullable View root, MotionEvent event) {
        pressing = false;
        pressedRow = new WeakReference<>(null);
        long at = event.getEventTime();
        // Only a press near the held tap and in time follows it. Any press drops a tap still held back.
        View before = null;
        if (waiting) {
            int near = root == null ? 0 : ViewConfiguration.get(root.getContext()).getScaledDoubleTapSlop();
            if (at - waitUp <= ViewConfiguration.getDoubleTapTimeout()
                    && Math.hypot(event.getRawX() - waitRawX, event.getRawY() - waitRawY) <= near) {
                before = waitingRow.get();
            }
            stopWaiting();
        }
        if (root == null || !on()) return;
        if (!root.hasWindowFocus() || PinchZoom.covers(root)) return;
        watchScrolls(root);
        int x = Math.round(event.getRawX());
        int y = Math.round(event.getRawY());
        View row = target(root, x, y);
        if (row == null) return;
        boolean again = row == before;
        if (!again && SystemClock.uptimeMillis() - lastScroll <= FeedVideoDoubleTap.SCROLLED_WITHIN_MS) {
            HookStatus.counted(FAMILY, MOVING);
            return;
        }
        pressing = true;
        second = again;
        pressedRow = new WeakReference<>(row);
        pressX = event.getX();
        pressY = event.getY();
        pressRawX = event.getRawX();
        pressRawY = event.getRawY();
        pressTime = at;
        slop = ViewConfiguration.get(activity).getScaledTouchSlop();
    }

    /**
     * The feed row whose photo or video is at the screen point ([x], [y]) inside [root], above the
     * row's footer, or null. A feed video is left alone while its own taps have a switch on.
     */
    @Nullable
    private static View target(View root, int x, int y) {
        View row = PostLongPress.rowAt(root, x, y);
        if (row == null) return null;
        boolean video = FeedVideoHold.videoUnder(root, x, y);
        if (video && (Settings.FEED_VIDEO_DOUBLE_TAP_SKIP.get() || FeedVideoControls.tapShowsPause())) return null;
        if (!video && !PostLongPress.onPicture) return null;
        // The footer's buttons and anything under them are Facebook's.
        View comment = PostLongPress.commentButton(row);
        if (comment != null) {
            int[] at = new int[2];
            comment.getLocationOnScreen(at);
            if (y >= at[1]) return null;
        }
        return row;
    }

    /** The held tap's time is up with no second tap: Facebook gets it now, as a tap at the same spot. */
    private static void replay() {
        if (!waiting) return;
        waiting = false;
        Activity activity = waitingIn.get();
        waitingIn = new WeakReference<>(null);
        waitingRow = new WeakReference<>(null);
        // A dialog or another screen that came up since gets nothing.
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || !activity.hasWindowFocus()) return;
        long now = SystemClock.uptimeMillis();
        MotionEvent down = tap(now, MotionEvent.ACTION_DOWN);
        MotionEvent up = tap(now, MotionEvent.ACTION_UP);
        replaying = true;
        try {
            activity.dispatchTouchEvent(down);
            activity.dispatchTouchEvent(up);
            HookStatus.counted(FAMILY, HANDED_ON);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, WHERE, failure);
        } finally {
            replaying = false;
            down.recycle();
            up.recycle();
        }
    }

    /** A finger's touch at the held tap's point, as the screen sends one. */
    private static MotionEvent tap(long time, int action) {
        MotionEvent.PointerProperties finger = new MotionEvent.PointerProperties();
        finger.id = 0;
        finger.toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords point = new MotionEvent.PointerCoords();
        point.x = waitX;
        point.y = waitY;
        point.pressure = 1f;
        point.size = 1f;
        return MotionEvent.obtain(time, time, action, 1, new MotionEvent.PointerProperties[]{finger},
                new MotionEvent.PointerCoords[]{point}, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    /** Whether the switch is on. Never throws: a failure is reported and reads off. */
    private static boolean on() {
        try {
            if (!Utils.settingsReady() || !Settings.DOUBLE_TAP_FEED_COMMENTS.get()) return false;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, WHERE);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, WHERE, failure);
            return false;
        }
    }

    /** Notes each scroll in [root]'s window, once per window, so a press on a moving feed is known. */
    private static void watchScrolls(View root) {
        ViewTreeObserver observer = root.getViewTreeObserver();
        synchronized (watched) {
            if (!observer.isAlive() || watched.contains(observer)) return;
            observer.addOnScrollChangedListener(SCROLLED);
            watched.add(observer);
        }
    }

    private static Handler main() {
        if (main == null) main = new Handler(Looper.getMainLooper());
        return main;
    }

    private static void stopWaiting() {
        waiting = false;
        waitingIn = new WeakReference<>(null);
        waitingRow = new WeakReference<>(null);
        if (main != null) main.removeCallbacks(REPLAY);
    }

    /** Drops the press and a tap still held back. */
    private static void drop() {
        pressing = false;
        second = false;
        pressedRow = new WeakReference<>(null);
        replaying = false;
        stopWaiting();
    }

    /** For tests: forgets a tap held back and the one before it, and the windows watched for scrolls. */
    static void forget() {
        drop();
        synchronized (watched) {
            for (ViewTreeObserver observer : watched) {
                if (observer.isAlive()) observer.removeOnScrollChangedListener(SCROLLED);
            }
            watched.clear();
        }
        lastScroll = Long.MIN_VALUE / 2;
        waitUp = 0;
    }
}
