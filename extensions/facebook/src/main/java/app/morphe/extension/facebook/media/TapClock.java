/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import app.morphe.extension.facebook.comments.FullHeightComments;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * When the last tap on a Facebook screen ended.
 *
 * <p>Every touch on a Facebook activity passes through {@code FbFragmentActivity.dispatchTouchEvent},
 * and the patch hands each one here before Facebook sees it. A tap is a finger that went down and
 * came up again without moving further than the touch slop, however long it stayed: a quick tap and
 * a long press both count, a scroll, a fling or a second finger don't. Only the time the finger came
 * up is kept, on the clock {@link MotionEvent#getEventTime()} uses. A later non-tap gesture
 * invalidates that tap, so swiping to another video can't borrow it.
 *
 * <p>The clock only reads the event, never consumes or recycles one, and the hook returns nothing.
 * It hands each touch on to {@link FullHeightComments#touchAboveSheet}, which may turn the
 * lift of a tap on the reel above a part-height comment sheet into a cancel once it has played or
 * paused that reel, and the rest of a swipe there into cancels so the reel stays with its comments
 * (#731); every other event reaches Facebook exactly as it was.
 */
public final class TapClock {
    static final long NO_TAP = Long.MIN_VALUE;

    /** The slop a test asks for, or -1 for the activity's own. */
    static volatile int slopForTests = -1;

    private static volatile long lastTapUp = NO_TAP;
    private static int slop = -1;
    private static boolean tracking;
    private static boolean moved;
    private static float downX;
    private static float downY;

    private TapClock() { }

    /** The hook, first thing in FbFragmentActivity.dispatchTouchEvent. */
    public static void touch(Activity activity, MotionEvent event) {
        try {
            if (event == null) return;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) HookStatus.bound(FamilyNames.TAP_TO_PLAY, "tap clock");
            record(action, event.getX(), event.getY(), event.getEventTime(), slop(activity));
            FullHeightComments.touchAboveSheet(activity, event);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "tap clock", failure);
        }
    }

    static synchronized void record(int action, float x, float y, long time, int touchSlop) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                tracking = true;
                moved = false;
                downX = x;
                downY = y;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                // A second finger makes a pinch or a zoom, not a tap.
                invalidateTap();
                break;
            case MotionEvent.ACTION_MOVE:
                if (tracking && beyond(x, y, touchSlop)) invalidateTap();
                break;
            case MotionEvent.ACTION_UP:
                if (tracking && !moved && !beyond(x, y, touchSlop)) lastTapUp = time;
                else if (tracking) invalidateTap();
                tracking = false;
                break;
            case MotionEvent.ACTION_CANCEL:
                invalidateTap();
                tracking = false;
                break;
            default:
                break;
        }
    }

    private static void invalidateTap() {
        lastTapUp = NO_TAP;
        if (!moved) TapToPlay.nonTapGesture();
        moved = true;
    }

    private static boolean beyond(float x, float y, int touchSlop) {
        float dx = x - downX;
        float dy = y - downY;
        return dx * dx + dy * dy > (float) touchSlop * touchSlop;
    }

    /** The touch slop in pixels, read once from the first activity that asks. */
    private static int slop(Activity activity) {
        int forTests = slopForTests;
        if (forTests >= 0) return forTests;
        if (slop < 0 && activity != null) slop = ViewConfiguration.get(activity).getScaledTouchSlop();
        return Math.max(slop, 0);
    }

    /**
     * A long press on a reel that went to the speed-up, Hold a reel for 2x's or Facebook's own: it
     * counts as a tap from that moment, not from its lift. Facebook asks the reel's player to start
     * right then, with the finger still down, so a reel waiting for Tap to play had that start held
     * for want of a tap that had ended, and sat on its first frame with its play button gone.
     */
    public static synchronized void reelHeld() {
        try {
            lastTapUp = SystemClock.uptimeMillis();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "tap clock", failure);
        }
    }

    /** How long ago the last tap ended, or -1 when none has, or the clock reads earlier than it. */
    static long msSinceTap(long now) {
        long at = lastTapUp;
        if (at == NO_TAP || now < at) return -1;
        return now - at;
    }

    static synchronized void forget() {
        lastTapUp = NO_TAP;
        tracking = false;
        moved = false;
        slop = -1;
    }
}
