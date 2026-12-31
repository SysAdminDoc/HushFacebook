/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Tap the bar to seek (#125): a tap anywhere on a reel's or video's progress bar jumps there.
 *
 * <p>Facebook's bar (582 {@code LX/9A0}) runs one of two ways, and a server setting picks which
 * per account. Thumb-only turns away a press that misses the thumb. Drag-anywhere hands every
 * touch to Android's SeekBar, but a tap there still doesn't move the video, since Facebook passes
 * it on to the video as a tap. A drag that starts on the thumb seeks either way, so that's what a
 * tap becomes here.
 *
 * <p>The patch asks {@link #takesTouch} first in the bar's touch handler. A press that misses the
 * thumb is held. If it lifts without moving, Facebook's handler is played a drag from the thumb to
 * that spot. If it moves sideways, the handler gets a press on the thumb and then the real moves,
 * so the thumb follows the finger. A vertical swipe is left alone: the reel pager takes it from
 * the bar as it always did. A press on the thumb or on a button under the bar's touch area
 * ({@link #onButtonUnder}), a bar that's off or has no length yet, or the switch off, paused or
 * not ready all leave every touch to Facebook.
 *
 * <p>The played drag's lift waits {@link #LIFT_DELAY_MS}. On 583 the scrubber's listener
 * ({@code LX/9JU;}) can post its start of a scrub to a Handler as the drag starts, and a lift
 * played at once seeked before that start ran, which then put the video back (#120). A press that
 * comes before the lift finishes the drag first.
 *
 * <p>TalkBack seeks without a touch: it sets the bar's progress, or steps it up or down. A step
 * goes through code of Facebook's own (591 {@code LX/0D8s;}) that starts a drag, moves the bar, ends
 * the drag and so moves the video. A set progress has none, so Android's SeekBar moves its thumb and
 * tells the listener, and Facebook only moves the video as a drag ends: the bar moved and the video
 * stayed. {@link #takesAction} runs Facebook's step for it, and {@link #stepTarget} has that step
 * land on the progress asked for. No touch is played, so it works the same for a bar that only takes
 * its thumb, one with no thumb drawn, and one that counts a drag in pixels moved and not in where
 * the finger is.
 */
public final class TapToSeek {
    /** Counted each time a tap is played to the bar as a drag from its thumb. */
    static final String TAPPED = "Seek bar tap played as a drag";
    /** Counted each time a drag that started off the thumb is handed to the bar. */
    static final String DRAGGED = "Seek bar drag started off the thumb";
    /** Counted each time a progress TalkBack set goes to Facebook's own step of the bar. */
    static final String ACTED = "Seek bar moved by an accessibility service";
    /** How long a played drag holds before it lifts, so work Facebook posts as it starts runs first. */
    static final long LIFT_DELAY_MS = 100;

    private static final String FAMILY = FamilyNames.PROGRESS_BAR;

    /** The bar a press is held for. Touches come one gesture at a time on the main thread. */
    @Nullable private static WeakReference<SeekBar> held;
    /** Set once the held press went to Facebook as a drag: the rest of the gesture is Facebook's. */
    private static boolean handedOver;
    /** Set once the held press moved up or down: it isn't a seek, so the rest is swallowed. */
    private static boolean leftAlone;
    /** Set while a touch made here runs through the bar's handler, so the hook stands aside. */
    private static int playingAction = -1;
    /** The lift of the last played drag, until it's played. */
    @Nullable private static Lift lift;
    /** The progress an accessibility service set, until Facebook's step takes it. Main thread only. */
    @Nullable private static Integer actionTarget;
    /** Set while Facebook's step runs with that progress. */
    private static boolean acting;

    private static float downX;
    private static float downY;
    private static float rawOffsetX;
    private static float rawOffsetY;
    private static long downTime;

    private TapToSeek() {
    }

    /**
     * Whether the release running now is a tap's played lift or a progress an accessibility service
     * set, which both name the spot to land on. Facebook's listener runs inside either call.
     */
    static boolean playingLift() {
        return playingAction == MotionEvent.ACTION_UP || acting;
    }

    /**
     * The hook at the top of the bar's touch handler. True means the touch was handled here and
     * the handler answers true without running. False runs Facebook's code on it.
     */
    public static boolean takesTouch(@Nullable SeekBar bar, @Nullable MotionEvent event) {
        try {
            if (bar == null || event == null || playingAction != -1) return false;
            HookStatus.invoked(FAMILY);
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) return holdsPress(bar, event);
            if (held == null || held.get() != bar) return false;
            if (handedOver) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) release();
                return false;
            }
            if (leftAlone) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) release();
                return true;
            }
            switch (action) {
                case MotionEvent.ACTION_MOVE:
                    return follows(bar, event);
                case MotionEvent.ACTION_UP:
                    seeksTo(bar, event);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    release();
                    return true;
                default:
                    return true;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "seek bar touch", failure);
            release();
            return false;
        }
    }

    /**
     * The hook in the bar's accessibility action. True means the action was dealt with here, and the
     * bar answers true. False runs whatever the bar has for it. A step always goes there, since
     * Facebook's own moves the video.
     */
    public static boolean takesAction(@Nullable SeekBar bar, int action, @Nullable Bundle arguments) {
        if (action != android.R.id.accessibilityActionSetProgress) return false;
        try {
            if (bar == null || playingAction != -1 || actionTarget != null || acting) return false;
            Integer target = target(bar, arguments);
            if (target == null) return false;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.TAP_TO_SEEK.get() || !bar.isEnabled()) return false;
            // A finger on the bar is seeking already. Facebook's step does nothing in a drag either.
            if (held != null && held.get() == bar) return true;
            finishLift();
            ProgressBar.barPressed(bar);
            HookStatus.bound(FAMILY, "seek bar accessibility action");
            int before = bar.getProgress();
            boolean answered;
            boolean taken;
            actionTarget = target;
            try {
                answered = bar.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null);
                taken = acting;
            } finally {
                actionTarget = null;
                acting = false;
            }
            if (taken) {
                HookStatus.counted(FAMILY, ACTED);
            } else if (bar.getProgress() != before) {
                // Something else stepped the bar, so Android sets the progress asked for, as in stock.
                return false;
            }
            return answered;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "seek bar accessibility action", failure);
            return false;
        }
    }

    /**
     * The hook in Facebook's step, right after it works out where the step lands, {@code step}. Hands
     * back the progress {@link #takesAction} is running the step for, once, or the step's own spot.
     */
    public static int stepTarget(int step) {
        Integer target = actionTarget;
        if (target == null) return step;
        actionTarget = null;
        acting = true;
        return target;
    }

    /** The progress [arguments] set on the bar, kept within its length, or null when they name none. */
    @Nullable
    private static Integer target(SeekBar bar, @Nullable Bundle arguments) {
        int min = bar.getMin();
        int max = bar.getMax();
        String key = AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE;
        if (max <= min || arguments == null || !arguments.containsKey(key)) return null;
        float target = arguments.getFloat(key);
        return Float.isNaN(target) ? null : Math.max(min, Math.min(max, Math.round(target)));
    }

    /** A press: held when it misses the thumb of a bar that can seek, and the switch is on. */
    private static boolean holdsPress(SeekBar bar, MotionEvent event) {
        finishLift();
        release();
        ProgressBar.barPressed(bar);
        if (!Utils.settingsReady() || !Settings.TAP_TO_SEEK.get()) return false;
        if (!bar.isEnabled() || bar.getMax() <= 0) return false;
        Rect thumb = thumbBounds(bar);
        if (thumb == null) return false;
        float reach = thumb.width() / 2f + slop(bar);
        if (Math.abs(event.getX() - thumb.exactCenterX()) <= reach) return false;
        // The time beside the bar sits past the track's end (#729): a press there isn't on the bar.
        if (ProgressBar.timeBeside() && event.getX() > bar.getWidth() - bar.getPaddingRight() + reach) return false;
        if (onButtonUnder(bar, event)) {
            Logger.printDebug(() -> "Tap the bar to seek: a press on a button under the bar went to the button");
            return false;
        }
        HookStatus.bound(FAMILY, "seek bar touch");
        held = new WeakReference<>(bar);
        downX = event.getX();
        downY = event.getY();
        downTime = event.getDownTime();
        rawOffsetX = event.getRawX() - event.getX();
        rawOffsetY = event.getRawY() - event.getY();
        return true;
    }

    /** A move of the held press. Within the touch slop it's still a tap; past it, one way or the other. */
    private static boolean follows(SeekBar bar, MotionEvent event) {
        float dx = Math.abs(event.getX() - downX);
        float dy = Math.abs(event.getY() - downY);
        int slop = slop(bar);
        if (dx <= slop && dy <= slop) return true;
        if (dy > dx) {
            leftAlone = true;
            return true;
        }
        Rect thumb = thumbBounds(bar);
        if (thumb == null) {
            leftAlone = true;
            return true;
        }
        // Facebook gets a press on its thumb, then this move and the rest as they come.
        play(bar, MotionEvent.ACTION_DOWN, pressOnThumb(bar, thumb), event.getEventTime());
        handedOver = true;
        HookStatus.counted(FAMILY, DRAGGED);
        return false;
    }

    /** The held press lifted where it went down: a drag from the thumb to there, lifting a little later. */
    private static void seeksTo(SeekBar bar, MotionEvent event) {
        Rect thumb = thumbBounds(bar);
        long at = event.getEventTime();
        release();
        if (thumb == null) return;
        dragsTo(bar, thumb, event.getX(), at);
        HookStatus.counted(FAMILY, TAPPED);
    }

    /** Plays a drag from the thumb to [to], and lifts it {@link #LIFT_DELAY_MS} later. */
    private static void dragsTo(SeekBar bar, Rect thumb, float to, long at) {
        float press = pressOnThumb(bar, thumb);
        // The bar moves its thumb by what the drag moves from the press, so a press it takes as off
        // the thumb's spot by a few pixels is made up for at the far end.
        float gap = keptGap(bar, press);
        float x = to + (bar.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? gap : -gap);
        play(bar, MotionEvent.ACTION_DOWN, press, at);
        int slop = slop(bar);
        if (Math.abs(x - press) <= slop) {
            // A spot this close to the press goes further first, or it would read as a tap on the
            // thumb, which Facebook hands to the video.
            play(bar, MotionEvent.ACTION_MOVE, x + (x < bar.getWidth() / 2f ? 3 : -3) * slop, at);
        }
        play(bar, MotionEvent.ACTION_MOVE, x, at);
        lift = new Lift(bar, x);
        Utils.runOnMainThreadDelayed(lift, LIFT_DELAY_MS);
    }

    /**
     * Where a played drag presses the thumb: the thumb's spot on the track, as Android's SeekBar
     * measures a press against it, kept within the thumb's drawable, where Facebook's own check
     * wants a press. The bar keeps the gap between a press on its thumb and that spot for the whole
     * drag, so a drag pressed on the drawable's middle landed the seek that gap off the finger. 590's
     * reel bar draws a wide thumb 6 px in, and its middle sat about 110 px right of the spot, so every
     * tap landed about 10% of the bar short.
     */
    private static float pressOnThumb(SeekBar bar, Rect thumb) {
        return Math.max(thumb.left, Math.min(thumb.right - 1, trackSpot(bar)));
    }

    /** The thumb's spot as the bar measures a press against it: the left padding and the progress's share of the track. */
    private static float trackSpot(SeekBar bar) {
        int track = bar.getWidth() - bar.getPaddingLeft() - bar.getPaddingRight();
        int range = bar.getMax() - bar.getMin();
        float share = range <= 0 ? 0f : (bar.getProgress() - bar.getMin()) / (float) range;
        return bar.getPaddingLeft() + share * track;
    }

    /**
     * The gap the bar keeps between a press at [press] and its thumb's spot for the drag that follows,
     * or 0 when the press is further off than the bar's thumb offset, which it then takes as a press
     * off the thumb and keeps no gap for.
     */
    private static float keptGap(SeekBar bar, float press) {
        float gap = trackSpot(bar) - press;
        return Math.abs(gap) > bar.getThumbOffset() ? 0f : gap;
    }

    /** Plays the waiting lift now, if there is one. */
    private static void finishLift() {
        Lift waiting = lift;
        if (waiting == null) return;
        lift = null;
        SeekBar bar = waiting.bar.get();
        if (bar != null) play(bar, MotionEvent.ACTION_UP, waiting.x, SystemClock.uptimeMillis());
    }

    /** A played drag's lift, at [x] on its bar. Runs once, unless a press finished it first. */
    private static final class Lift implements Runnable {
        final WeakReference<SeekBar> bar;
        final float x;

        Lift(SeekBar bar, float x) {
            this.bar = new WeakReference<>(bar);
            this.x = x;
        }

        @Override
        public void run() {
            if (lift != this) return;
            try {
                finishLift();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "seek bar lift", failure);
            }
        }
    }

    /**
     * Runs a touch at [x] on the held press's height through the bar's handler, with screen
     * coordinates where the real ones were, since Facebook reads those too.
     */
    private static void play(SeekBar bar, int action, float x, long eventTime) {
        MotionEvent touch = MotionEvent.obtain(downTime, eventTime, action, x + rawOffsetX, downY + rawOffsetY, 0);
        touch.offsetLocation(-rawOffsetX, -rawOffsetY);
        playingAction = action;
        try {
            bar.onTouchEvent(touch);
        } finally {
            playingAction = -1;
            touch.recycle();
        }
    }

    /**
     * The thumb's bounds, in the frame Facebook's own thumb check measures a press in, or null for
     * a bar with no thumb drawn. Facebook hides the thumb on a reel's thin bar. 582's check takes the
     * drawable's own bounds, widened by a margin of its own, against the press's {@code getX()},
     * without the padding and thumb offset the bar draws the thumb at, so these are compared the same way.
     */
    @Nullable
    private static Rect thumbBounds(SeekBar bar) {
        Drawable thumb = bar.getThumb();
        if (thumb == null) return null;
        Rect bounds = thumb.getBounds();
        return bounds.isEmpty() ? null : bounds;
    }

    /**
     * Whether [event] lands on a button Facebook drew under the bar's touch area: a view that shows,
     * takes presses and is narrower than the bar. 588's saved video viewer runs the bar's 118 px
     * up over the bottom of the reel's three dots, and with the bar holding every press off its
     * thumb, a tap on the dots seeked. The reel's own press area spans the bar's width, so a press
     * over it still seeks. Facebook's own handler turns such a press away, so the button gets it.
     *
     * <p>The speaker's touch area can end just above or across the kept line (#759). Reserve
     * the track for seeking. A tap farther up the same overlap still goes to the speaker.
     */
    private static boolean onButtonUnder(SeekBar bar, MotionEvent event) {
        int[] at = new int[2];
        bar.getLocationOnScreen(at);
        float y = at[1] + event.getY();
        float line = at[1] + (bar.getHeight() + bar.getPaddingTop() - bar.getPaddingBottom()) / 2f;
        if (Settings.KEEP_PROGRESS_BAR.get() && Math.abs(y - line) <= Math.min(slop(bar), bar.getHeight() / 4f)) {
            return false;
        }
        return buttonAt(bar.getRootView(), bar, at[0] + event.getX(), y, at);
    }

    /** {@link #onButtonUnder} for [view] and what it holds, with [x], [y] on the screen. */
    private static boolean buttonAt(View view, SeekBar bar, float x, float y, int[] at) {
        if (view == bar || view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0f) return false;
        view.getLocationOnScreen(at);
        // A press outside a view never reaches what it holds either.
        if (x < at[0] || x >= at[0] + view.getWidth() || y < at[1] || y >= at[1] + view.getHeight()) return false;
        if ((view.isClickable() || view.isLongClickable()) && view.getWidth() < bar.getWidth()) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (buttonAt(group.getChildAt(i), bar, x, y, at)) return true;
        }
        return false;
    }

    private static int slop(SeekBar bar) {
        return ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
    }

    private static void release() {
        held = null;
        handedOver = false;
        leftAlone = false;
    }
}
