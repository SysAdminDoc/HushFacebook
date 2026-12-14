/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.content.res.Resources;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.media.TapClock;
import app.morphe.extension.facebook.menu.MenuLayoutDump;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hold a reel for 2x: a reel you hold plays at double speed until you let go.
 *
 * <p>Facebook's Reels controls already have this, behind server flags most accounts don't get: a
 * long press on a reel's left or right edge speeds it up, and the reel's touch listener puts the
 * speed back when the finger lifts. Without the flags, a long press opens Facebook's long-press
 * menu instead. The patch hands this class Facebook's answers where the controls decide:
 *
 * <ul>
 *   <li>{@link #longPress}: the speed-up flag, where a long press on a reel chooses between the
 *       speed-up and the menu. Yes while the switch is on, so the hold speeds the reel up instead
 *       of opening the menu. The menu is still one tap away on the reel's more button. Ads open
 *       the menu whatever the flag says.</li>
 *   <li>{@link #held}: the handler has taken the speed-up path, past the flag, the ad check and
 *       the edge check. That's a hold.</li>
 *   <li>{@link #anywhere}: the check of whether the press landed on an edge. Yes while the switch
 *       is on, so a hold anywhere on the reel counts. With Only on the right edge on too, yes only
 *       where {@link #edgeTouch}, first in that check, found the press on the reel's right third,
 *       and no anywhere else, so the press opens Facebook's long-press menu.</li>
 *   <li>{@link #holdSpeed}: the speed a hold plays at, which the speed-up, the speed the lift puts
 *       back and the 2x label all read. Outside the Video tab Facebook answers a fixed 2x, and where
 *       an account's Reels live in the Video tab it answers a server value, which may say normal
 *       speed where the server never gave the feature. While on, anything not faster than normal
 *       is 2x. 588's speed-up sets a fixed 2x and reads no such value, so nothing calls this there.</li>
 *   <li>{@link #speedUp}: the speed-up flag where the controls decide whether to give a reel its
 *       release listener. Yes while the switch is on, so every reel has one.</li>
 *   <li>{@link #release}: both flags the release listener asks before it puts the speed back.
 *       Yes from a hold until a lift the listener hears, since it hears every touch and would
 *       otherwise put back the speed the reel had before its last hold, undoing a speed picked in
 *       the menu since then. It puts the speed back on a lift or a cancel, so once one reaches it
 *       during a hold, the hold is over from the next gesture on. A lift it doesn't hear before the
 *       speed-up set the speed leaves the hold for the next one: the listener is drawn with the reel,
 *       and a lift before the speed-up has it drawn again can reach one that lets it go by, or none.
 *       After the speed-up, the hold's own end puts the speed back ({@link #holdGestureOver}).
 *       {@link #touch} sees each gesture start and end first.</li>
 *   <li>{@link #speedSet}: every speed FbGrootPlayer's speed setter gets. A hold's speed-up has the
 *       player's speed read through its getter first, and the hold's lift puts that speed back in
 *       place of the one Facebook noted, which is normal speed on a reel Keep the reel speed started
 *       at a kept 2x, and on one a listener drawn before a pick puts back.</li>
 * </ul>
 *
 * <p>Pull down to lock a reel at 2x (D#712) is a lock of Hushfacebook's own, since Facebook's pull
 * down lock is a server test most accounts aren't in. With its switch on, once a hold has sped a reel
 * up, {@link #touch} keeps every later event of that gesture at the spot the finger went down, so
 * nothing under it scrolls or slides, and notes how far the finger went down, the long-press buzz
 * marking the line, as far as a feed video's pull ({@link FeedVideoHold#PULL_TO_KEEP_DP}). A lift
 * past it is a lock: {@link #release} says yes to that lift as to any hold's, so Facebook's own hold
 * ends (its pill with the pull down hint goes and the Reels list swipes again), and {@link #speedSet}
 * keeps the hold's speed where the lift puts the old one back, so the reel stays at 2x with no finger
 * on it. While locked, the Reels pill shows no pull down hint ({@link LockHint#reelPill}). The next
 * touch ends the lock, and the lock puts the speed back once that gesture is over; a tap that only
 * ends the lock reaches Facebook as a cancel, so it doesn't pause the reel, and a swipe goes on to
 * the next reel (D#712, S22 pass 30: the lift used to get no, so Facebook's hold stayed on and the
 * first swipe only ended the lock). A reel that moves off the screen or leaves the window, the window
 * losing its focus, and Facebook setting the reel another speed end the lock as well.
 *
 * <p>Every hold ends with the speed back, whatever way its gesture ends: when the speed-up set the
 * reel's speed and no release listener heard the gesture's lift or cancel, as when the Reels list
 * takes a pull with the lock's switch off, the hold is put back once the gesture is over
 * ({@link #holdGestureOver}).
 *
 * <p>With Debug logging on, {@link #speedSet} logs the speed a hold speeds a reel up to and the one
 * its lift puts back, which tells what a muted reel plays at. A tap still plays or pauses, a double
 * tap and the side buttons work as before, and reels that are ads keep Facebook's long-press menu.
 * Off, paused, before the settings are ready, or when anything here fails, every answer is
 * Facebook's own.
 *
 * <p>Keep the reel speed brings {@link #touch}, {@link #held}, {@link #speedSet} and
 * {@link #release} along too, for the accounts Facebook gives its own hold. There the release
 * listener is on every reel, hears every lift, and puts back the speed the reel was drawn at, so a
 * tap or the start of a swipe took a reel picked at 1.5x back to normal speed (issue #25). With Keep
 * the reel speed on and this switch off or not in the build, Facebook's flags keep their answers
 * during Facebook's own hold, its lift gets the speed from before the hold, and outside a hold the
 * listener is told no, so it leaves the speed alone.
 */
public final class ReelHold {
    /** Counted under the patch's name for each long press on a reel that went to the speed-up while the switch is on. */
    static final String HELD = "hold on a reel";

    /** Counted for each hold Only on the right edge leaves to Facebook because it landed outside the right third. */
    static final String OFF_THE_RIGHT_EDGE = "hold outside the right third";

    /** Where the edge check's press landed: in the reel's right third, outside it, or not measured. */
    private static final int UNMEASURED = -1;
    private static final int OUTSIDE = 0;
    private static final int RIGHT_THIRD = 1;

    /** What {@link #edgeTouch} measured for the edge check running now, until its answer goes out. */
    private static volatile int pressedAt = UNMEASURED;

    /** The hold speed while on, where Facebook's isn't faster than normal. */
    static final double DOUBLE_SPEED = 2.0;

    private static final String FAMILY = FamilyNames.HOLD_REEL_FOR_2X;

    /** Whether the build carries each patch, when a test says so instead of {@link SettingsStatus}. */
    @Nullable
    static volatile Boolean holdInBuildForTests;
    @Nullable
    static volatile Boolean keepInBuildForTests;

    /** Whether a hold sped a reel up and the speed hasn't gone back since. */
    private static volatile boolean holding;

    /** Whether the gesture going on now has lifted or been cancelled. */
    private static volatile boolean lifted;

    /** Whether the release listener heard a lift during a hold, so the speed went back. The next gesture ends the hold. */
    private static volatile boolean restored;

    /** Whether the next speed the setter gets is a hold's speed-up, or its lift's. */
    private static volatile boolean speedUpNext;
    private static volatile boolean backNext;

    /** Whether the hold going on began before the last one's speed went back. */
    private static volatile boolean again;

    /** The player a hold sped up, weakly, and the speed it played at before, NaN when unread. */
    @Nullable
    private static volatile WeakReference<Object> heldPlayer;
    private static volatile float before = Float.NaN;

    /** Two speeds this close are the same one, as Facebook's player compares them. */
    static final float SAME = 0.01f;

    /**
     * How long after the release listener's questions its lift may still set the held reel's speed.
     * It sets it straight after asking, so a set later than this is something else: a next reel
     * Facebook moved on to on the same pooled player, say.
     */
    static final long BACK_WINDOW_MS = 1_000;

    /** When the release listener last asked, for {@link #BACK_WINDOW_MS}. */
    private static volatile long backSince;

    /** Counted under the patch's name for each reel a pull down kept at 2x. */
    static final String LOCKED = "reel locked at 2x";

    /** The speed the last hold's speed-up set, NaN when unread: the speed a lock keeps. */
    private static volatile float heldSpeed = Float.NaN;

    /** Where the gesture going on went down, in the window's terms and on the screen. */
    private static volatile float downX;
    private static volatile float downY;
    private static volatile float downRawX;
    private static volatile float downRawY;

    /** A hold sped a reel up in the gesture going on with the lock's switch on, so its events stay put. */
    private static volatile boolean lockable;
    /** The finger of that hold is past the pull, so its lift locks the reel at 2x. */
    private static volatile boolean pulled;
    /** That hold's lift locked the reel: the speed its release listener puts back stays the hold's. */
    private static volatile boolean keepLift;
    /** A lock keeps {@link #heldPlayer} at 2x with no finger on it. */
    private static volatile boolean locked;
    /** The gesture going on ends a lock, and has stayed a tap so far. */
    private static volatile boolean unlocking;
    private static volatile boolean tapping;
    /** A gesture that ended a lock is over, and the speed still needs a look. */
    private static volatile boolean unlockDue;

    /** A hold's speed-up set the held reel's speed in the gesture going on. */
    private static volatile boolean spedThisGesture;
    /** A gesture whose hold sped a reel up is over, and whether its lift put the speed back still needs a look. */
    private static volatile boolean liftDue;

    private static final Runnable LIFTED = ReelHold::holdGestureOver;

    /** The locked reel's view and its window's top view, weakly, while the lock watches them. */
    private static WeakReference<View> lockedView = new WeakReference<>(null);
    private static WeakReference<View> lockedRoot = new WeakReference<>(null);

    @Nullable
    private static Handler main;

    private static final Runnable UNLOCKED = ReelHold::unlocked;

    private static final ViewTreeObserver.OnWindowFocusChangeListener FOCUS = focused -> {
        if (!focused) endLock("the window lost its focus");
    };

    private static final ViewTreeObserver.OnScrollChangedListener SCROLL = () -> {
        if (locked && !onScreen(lockedView.get(), lockedRoot.get())) endLock("the reel moved off the screen");
    };

    private static final View.OnAttachStateChangeListener DETACH = new View.OnAttachStateChangeListener() {
        @Override
        public void onViewAttachedToWindow(View view) {
        }

        @Override
        public void onViewDetachedFromWindow(View view) {
            endLock("the reel left the window");
        }
    };

    /** Reads a player's speed. {@link #PATCHED} is the patch's getter; tests stand in. */
    interface Speeds {
        float of(Object player);
    }

    static final Speeds PATCHED = ReelHold::playerSpeed;

    static volatile Speeds speeds = PATCHED;

    private ReelHold() {
    }

    /**
     * The hook, first thing in FbFragmentActivity.dispatchTouchEvent, before any view hears the
     * event: a finger landing starts a gesture, and ends a hold whose speed went back; the last
     * finger lifting or a cancel ends the gesture.
     */
    public static void touch(MotionEvent event) {
        try {
            if (event == null) return;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                // A gesture that ended a lock whose look hasn't run yet gets it before this one starts,
                // and so does a hold's gesture whose lift no listener heard.
                if (unlockDue) unlocked();
                if (liftDue) holdGestureOver();
                spedThisGesture = false;
                if (restored) holding = false;
                restored = false;
                lifted = false;
                speedUpNext = false;
                backNext = false;
                lockable = false;
                pulled = false;
                keepLift = false;
                unlocking = false;
                tapping = false;
                downX = event.getX();
                downY = event.getY();
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                if (locked) startUnlock();
                return;
            }
            boolean end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (end) lifted = true;
            if (lockable) {
                lockGesture(event, action);
            } else if (unlocking) {
                unlockGesture(event, action);
            }
            if (end && spedThisGesture) {
                // Runs once the release listener has had the lift or the cancel, if it gets one.
                spedThisGesture = false;
                liftDue = true;
                main().removeCallbacks(LIFTED);
                main().post(LIFTED);
            }
        } catch (Throwable failure) {
            threwShared("touch", failure);
        }
    }

    /**
     * An event of a gesture a hold sped a reel up in, with the lock's switch on: notes whether the
     * finger is past the pull, locks the reel on a lift past it, and keeps the event at the spot the
     * finger went down, so the Reels list under it doesn't scroll to the reel before.
     */
    private static void lockGesture(MotionEvent event, int action) {
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP) {
            boolean past = event.getRawY() - downRawY > pullPixels();
            if (past && !pulled) buzz();
            pulled = past;
        }
        if (action == MotionEvent.ACTION_UP && pulled) lock();
        event.offsetLocation(downX - event.getX(), downY - event.getY());
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            lockable = false;
            pulled = false;
        }
    }

    /**
     * An event of the gesture that ends a lock: a move past the touch slop or a second finger makes it
     * more than a tap; its lift, as a tap's, goes on as a cancel, so ending the lock doesn't also pause
     * the reel. Once it's over, {@link #unlocked} looks at the speed.
     */
    private static void unlockGesture(MotionEvent event, int action) {
        if (action == MotionEvent.ACTION_POINTER_DOWN
                || (action == MotionEvent.ACTION_MOVE
                && Math.hypot(event.getRawX() - downRawX, event.getRawY() - downRawY) > slopPixels())) {
            tapping = false;
        }
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) return;
        boolean tap = tapping && action == MotionEvent.ACTION_UP;
        unlocking = false;
        tapping = false;
        if (tap) event.setAction(MotionEvent.ACTION_CANCEL);
        unlockDue = true;
        // Runs once the release listener has had the lift or the cancel.
        main().removeCallbacks(UNLOCKED);
        main().post(UNLOCKED);
    }

    /**
     * After the long-press handler asks Facebook's speed-up flag. Yes while on. With Debug logging
     * on, the windows are read a moment later for the long-press menu's Muse share target.
     */
    public static boolean longPress(boolean facebooks) {
        HookStatus.invoked(FAMILY);
        MenuLayoutDump.reelLongPressed();
        return on("long press") || facebooks;
    }

    /**
     * The hook, straight after the long-press handler loads its "speed_up" log name, which it does
     * only on its way to the speed-up: past the flag, the ad check and the edge check. A hold.
     */
    public static void held() {
        invokedShared();
        // The speed-up starts the reel next, before the finger lifts, so the hold is the tap Tap to
        // play waits for. Without it a waiting reel's start was held and it froze on its first frame.
        TapClock.reelHeld();
        boolean hold = on("hold");
        if (!hold && !keeping("hold")) return;
        // A lock's lift went back through Facebook's listener with the speed kept, so a hold in the
        // gesture that ends the lock finds the reel at 2x too and keeps the speed from before both.
        again = (holding && !restored) || unlocking;
        holding = true;
        restored = false;
        speedUpNext = true;
        // A hold in the gesture that ended a lock is a hold like any other, which may lock again.
        unlocking = false;
        tapping = false;
        pulled = false;
        lockable = hold && lockOn();
        if (hold) HookStatus.counted(FAMILY, HELD);
        Logger.printDebug(() -> hold ? "Reel hold: a long press on a reel went to the speed-up"
                : "Reel hold: Facebook's own hold sped a reel up");
    }

    /**
     * The hook, first thing in FbGrootPlayer's speed setter, whoever calls it: the speed the setter
     * goes on with. When a hold's speed-up sets [player]'s speed, it notes the speed the player plays
     * at, unless the hold began before the last one's speed went back on the same player, whose noted
     * speed stays. When the hold's lift then sets that player to another speed, the noted one goes on
     * instead: the speed-up takes a reel already at the hold speed for one at normal speed, and the
     * listener puts back the speed it had when the reel was drawn, so a kept speed or one picked
     * since would come back as normal speed. Every other speed goes on as Facebook set it, and so
     * does the lift's where the player's speed couldn't be read.
     */
    public static float speedSet(Object player, float speed) {
        try {
            invokedShared();
            boolean hold = on("speed set");
            if (!hold && !keeping("speed set")) return speed;
            if (locked && !speedUpNext && !backNext) {
                WeakReference<Object> held = heldPlayer;
                if (held != null && held.get() == player && Math.abs(speed - heldSpeed) >= SAME) {
                    // Facebook moved the locked player on, to the next reel say: that speed is its own.
                    dropLock();
                    Logger.printDebug(() -> "Reel hold: the locked reel was set to " + speed + "x, the lock is over");
                }
                return speed;
            }
            if (speedUpNext) {
                speedUpNext = false;
                WeakReference<Object> last = heldPlayer;
                if (!again || last == null || last.get() != player) {
                    heldPlayer = null;
                    before = speeds.of(player);
                    heldPlayer = new WeakReference<>(player);
                }
                heldSpeed = speed;
                if (hold) spedThisGesture = true;
                float was = before;
                Logger.printDebug(() -> "Reel hold: speed " + speed + "x, the reel was at " + was + "x");
            } else if (backNext) {
                if (SystemClock.uptimeMillis() - backSince > BACK_WINDOW_MS) {
                    // The lift this waited for never set a speed. Whatever sets one now goes on as set.
                    backNext = false;
                    return speed;
                }
                WeakReference<Object> held = heldPlayer;
                Object heldNow = held == null ? null : held.get();
                // Only the held reel's own lift ends the wait. Another player's speed set meanwhile,
                // a next reel Facebook readies say, goes on as Facebook set it; the next finger down
                // ends the wait anyway (touch).
                if (heldNow != null && heldNow != player) return speed;
                backNext = false;
                float fast = heldSpeed;
                if (keepLift && !Float.isNaN(fast)) {
                    // The lift that locked the reel: Facebook's hold ends as after any lift, so its
                    // pill goes and the Reels list swipes again, and the reel stays fast.
                    keepLift = false;
                    Logger.printDebug(() -> "Reel hold: the lock keeps the reel at " + fast + "x");
                    return fast;
                }
                float back = before;
                if (heldNow != null && !Float.isNaN(back) && Math.abs(speed - back) >= SAME) {
                    Logger.printDebug(() -> "Reel hold: back to " + back + "x (the speed before the hold)");
                    return back;
                }
                Logger.printDebug(() -> "Reel hold: back to " + speed + "x");
            }
        } catch (Throwable failure) {
            threwShared("speed set", failure);
        }
        return speed;
    }

    /** Filled in by the patch: FbGrootPlayer's speed getter, which the release listener reads. Only a player may be passed. */
    public static float playerSpeed(Object player) {
        return Float.NaN;
    }

    /** Before Facebook's hold speed goes out. While on, one that isn't faster than normal is 2x. */
    public static double holdSpeed(double facebooks) {
        HookStatus.invoked(FAMILY);
        if (!on("hold speed") || facebooks > 1.0) return facebooks;
        Logger.printDebug(() -> "Reel hold: Facebook's hold speed is " + facebooks + "x, holding at " + DOUBLE_SPEED + "x");
        return DOUBLE_SPEED;
    }

    /**
     * The hook, first thing in Facebook's check of whether a long press landed on a reel's edge, the
     * press and the reel's view it measures against. Notes whether the press landed on the view's
     * right third, as wide as the view is at the press, for {@link #anywhere} to answer from. Reads no
     * setting, so it's safe whenever Facebook calls it.
     */
    public static void edgeTouch(MotionEvent event, View view) {
        try {
            pressedAt = UNMEASURED;
            if (event == null || view == null || view.getWidth() <= 0) return;
            pressedAt = event.getX() >= view.getWidth() * 2f / 3f ? RIGHT_THIRD : OUTSIDE;
        } catch (Throwable failure) {
            pressedAt = UNMEASURED;
            HookStatus.threw(FAMILY, "right edge", failure);
        }
    }

    /**
     * After Facebook's check of whether a long press landed on a reel's edge. Yes while on. With Only
     * on the right edge on too, yes on the reel's right third and no anywhere else, so the press opens
     * Facebook's long-press menu. That holds where Facebook gives the account its own hold as well,
     * whose check says yes on the left edge too: the switch promises the right third only. A press
     * {@link #edgeTouch} couldn't measure counts wherever it landed.
     */
    public static boolean anywhere(boolean facebooks) {
        HookStatus.invoked(FAMILY);
        int pressed = pressedAt;
        pressedAt = UNMEASURED;
        if (!on("edge check")) return facebooks;
        if (pressed != OUTSIDE || !rightEdgeOnly()) return true;
        HookStatus.counted(FAMILY, OFF_THE_RIGHT_EDGE);
        Logger.printDebug(() -> "Reel hold: a long press outside the right third goes to the menu, Facebook's answer "
                + facebooks);
        return false;
    }

    /** Whether Only on the right edge is on. Read only once {@link #on} said yes. A failure reads off. */
    private static boolean rightEdgeOnly() {
        try {
            return Settings.HOLD_REEL_RIGHT_EDGE.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "right edge", failure);
            return false;
        }
    }

    /** After the controls ask the speed-up flag to decide on a reel's release listener. Yes while on. */
    public static boolean speedUp(boolean facebooks) {
        HookStatus.invoked(FAMILY);
        return on("release listener") || facebooks;
    }

    /**
     * After the release listener asks either flag. While on, yes from a hold until a lift the listener
     * hears, whose two questions both get yes; the gesture after it starts with the hold over. With
     * Keep the reel speed guarding instead, Facebook's answer during a hold of Facebook's own and no
     * outside one, so a lift that ended no hold puts back nothing.
     */
    public static boolean release(boolean facebooks) {
        invokedShared();
        boolean hold = on("release");
        if (!hold && !keeping("release")) return facebooks;
        // The lift that locked the reel gets yes too, as any hold's lift: Facebook's own hold ends
        // there, its pill with the lock hint goes and its Reels list swipes again, while the speed it
        // puts back stays the lock's (speedSet).
        boolean yes = hold ? holding : facebooks && holding;
        if (yes && lifted && !restored) {
            restored = true;
            backSince = SystemClock.uptimeMillis();
            backNext = true;
        }
        // The listener asks on every touch event of a gesture, so only its lift, the one that used to
        // reset the speed, is logged.
        if (!hold && facebooks && !holding && lifted) {
            Logger.printDebug(() -> "Reel hold: a lift outside a hold, the reel keeps its speed");
        }
        return yes;
    }

    /**
     * The lift of a pulled hold: the reel stays at 2x, and the lock watches the reel's view for the
     * reel moving off the screen or leaving the window, and its window for losing its focus. A reel
     * whose view can't be found isn't locked, so the lift puts its speed back as any other.
     */
    private static void lock() {
        WeakReference<Object> held = heldPlayer;
        Object player = held == null ? null : held.get();
        View view = player == null ? null : FeedVideoHold.access.view(player);
        if (view == null || !view.isAttachedToWindow()) {
            Logger.printDebug(() -> "Reel hold: no view for the pulled reel, so its lift puts the speed back");
            return;
        }
        keepLift = true;
        locked = true;
        watch(view);
        HookStatus.counted(FAMILY, LOCKED);
        float speed = heldSpeed;
        Logger.printDebug(() -> "Reel hold: locked at " + speed + "x");
        if (!popupsHidden()) Utils.showToastShort(L10n.t("Locked at 2x. Tap the video to go back."));
    }

    /** The first finger after a lock: the lock is over, and this gesture's end puts the speed back. */
    private static void startUnlock() {
        locked = false;
        unwatch();
        unlocking = true;
        tapping = true;
    }

    /**
     * Once a gesture that ended a lock is over: the held reel still at the lock's speed, which the
     * release listener puts back unless it never heard the gesture, goes back to the speed it had
     * before the hold. Then the hold is over. Never throws.
     */
    private static void unlocked() {
        if (!unlockDue) return;
        unlockDue = false;
        putBack("a touch ended the lock");
    }

    /**
     * Once a gesture whose hold sped a reel up is over: when no release listener heard its end and
     * no lock keeps the reel fast, the hold ends here and the reel goes back to the speed from before
     * it. A pull with the lock's switch off is one such gesture: the Reels list takes it, so the
     * reel's listener never gets the lift, and the reel stayed at 2x (D#712, S22 pass 30). A hold
     * whose speed-up hasn't set the speed yet isn't one, so its lift is still left to the next
     * gesture as before. Never throws.
     */
    private static void holdGestureOver() {
        if (!liftDue) return;
        liftDue = false;
        if (locked || restored || !holding) return;
        putBack("the hold ended without the reel's listener hearing it");
    }

    /** Ends a lock that's on, [why] going to the log, and puts the speed back. Never throws. */
    static void endLock(String why) {
        if (!locked) return;
        locked = false;
        unwatch();
        putBack(why);
    }

    /**
     * [player] attached its view to [container], as FbGrootPlayer tells {@link FeedVideoHold#attached}:
     * the locked reel's player moving to another view is playing another reel, so the lock ends.
     */
    static void attached(@Nullable View container, Object player) {
        if (!locked) return;
        WeakReference<Object> held = heldPlayer;
        if (held != null && held.get() == player && container != lockedView.get()) endLock("the reel's player moved on");
    }

    /** Forgets a lock whose reel Facebook set another speed, leaving that speed alone. */
    private static void dropLock() {
        locked = false;
        unwatch();
        holding = false;
        restored = false;
        backNext = false;
    }

    /**
     * The hold is over: the held reel, when it still plays at the speed the hold set, goes back to the
     * one it had before, or to normal speed where that wasn't read. A speed set since stays. Never throws.
     */
    private static void putBack(String why) {
        holding = false;
        restored = false;
        backNext = false;
        speedUpNext = false;
        keepLift = false;
        WeakReference<Object> held = heldPlayer;
        Object player = held == null ? null : held.get();
        if (player == null) return;
        try {
            float now = speeds.of(player);
            float fast = heldSpeed;
            if (Float.isNaN(fast) || (!Float.isNaN(now) && Math.abs(now - fast) >= SAME)) return;
            float back = Float.isNaN(before) || before <= 0f ? 1f : before;
            FeedVideoHold.access.speed(player, back);
            Logger.printDebug(() -> "Reel hold: " + why + ", back to " + back + "x");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "lock", failure);
        }
    }

    /** Watches the locked reel's [view] and its window. */
    private static void watch(View view) {
        unwatch();
        View root = view.getRootView();
        lockedView = new WeakReference<>(view);
        lockedRoot = new WeakReference<>(root);
        ViewTreeObserver observer = root.getViewTreeObserver();
        observer.addOnWindowFocusChangeListener(FOCUS);
        observer.addOnScrollChangedListener(SCROLL);
        view.addOnAttachStateChangeListener(DETACH);
    }

    /** Stops watching the locked reel. */
    private static void unwatch() {
        View root = lockedRoot.get();
        lockedRoot = new WeakReference<>(null);
        if (root != null) {
            ViewTreeObserver observer = root.getViewTreeObserver();
            if (observer.isAlive()) {
                observer.removeOnWindowFocusChangeListener(FOCUS);
                observer.removeOnScrollChangedListener(SCROLL);
            }
        }
        View view = lockedView.get();
        lockedView = new WeakReference<>(null);
        if (view != null) view.removeOnAttachStateChangeListener(DETACH);
    }

    /** Whether the middle of [view] is on [root]'s part of the screen, as a reel's is while it's the one showing. */
    static boolean onScreen(@Nullable View view, @Nullable View root) {
        if (view == null || root == null || !view.isAttachedToWindow() || !view.isShown()) return false;
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        int x = at[0] + view.getWidth() / 2;
        int y = at[1] + view.getHeight() / 2;
        root.getLocationOnScreen(at);
        return x >= at[0] && x < at[0] + root.getWidth() && y >= at[1] && y < at[1] + root.getHeight();
    }

    /** How far down a hold's finger goes before its lift locks the reel, in pixels. */
    private static float pullPixels() {
        return FeedVideoHold.PULL_TO_KEEP_DP * Resources.getSystem().getDisplayMetrics().density;
    }

    /** How far a finger moves before it's more than a tap, in pixels: the system's touch slop. */
    private static float slopPixels() {
        View view = lockedView.get();
        if (view == null) view = lockedRoot.get();
        if (view != null) return ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        return TOUCH_SLOP_DP * Resources.getSystem().getDisplayMetrics().density;
    }

    /** Android's touch slop in dp, for when no view is at hand to read it from. */
    private static final int TOUCH_SLOP_DP = 8;

    /** The long-press buzz as the pull crosses its line, on the held reel's view. */
    private static void buzz() {
        WeakReference<Object> held = heldPlayer;
        Object player = held == null ? null : held.get();
        View view = player == null ? null : FeedVideoHold.access.view(player);
        if (view != null) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    /** Whether Pull down to lock a reel at 2x is on. Read only once {@link #on} said yes. A failure reads off. */
    private static boolean lockOn() {
        try {
            return Settings.HOLD_REEL_LOCK.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "lock", failure);
            return false;
        }
    }

    /** Whether Hide the 2x popups is on, which keeps the lock's toast off. A failure reads off. */
    private static boolean popupsHidden() {
        try {
            return Settings.HIDE_2X_POPUPS.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "lock", failure);
            return false;
        }
    }

    private static Handler main() {
        Handler handler = main;
        if (handler == null) {
            handler = new Handler(Looper.getMainLooper());
            main = handler;
        }
        return handler;
    }

    /** For tests: whether a lock keeps a reel at 2x now. */
    static boolean lockedForTests() {
        return locked;
    }

    /** Whether a lock keeps a reel at 2x now, for the Reels 2x pill, which then shows no pull down hint. */
    static boolean locked() {
        return locked;
    }

    /** Whether the switch is on, with [where] bound. Never throws: a failure is reported and reads off. */
    private static boolean on(String where) {
        try {
            if (!holdInBuild() || !Utils.settingsReady() || !Settings.HOLD_REEL_FOR_2X.get()) return false;
            HookStatus.bound(FAMILY, where);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, where, failure);
            return false;
        }
    }

    /**
     * Whether Keep the reel speed guards the release listener, with [where] bound under its name: it's
     * in the build and on. Never throws: a failure is reported and reads off.
     */
    private static boolean keeping(String where) {
        try {
            if (!keepInBuild() || !Utils.settingsReady() || !Settings.KEEP_REEL_SPEED.get()) return false;
            HookStatus.bound(FamilyNames.KEEP_REEL_SPEED, where);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.KEEP_REEL_SPEED, where, failure);
            return false;
        }
    }

    /**
     * Whether Hold a reel for 2x is in this build: its own patch applied. These hooks come with it or
     * with Keep the reel speed, and the guard goes in before either patch does its own part, so when
     * Keep the reel speed's part refuses and Hold a reel for 2x wasn't picked, the hooks are there
     * with neither status on. They leave every answer to Facebook then, whatever Hold's switch says.
     */
    static boolean holdInBuild() {
        Boolean forced = holdInBuildForTests;
        return forced != null ? forced : SettingsStatus.reelHold();
    }

    static boolean keepInBuild() {
        Boolean forced = keepInBuildForTests;
        return forced != null ? forced : SettingsStatus.keepReelSpeed();
    }

    /**
     * The family the shared hooks count under: this patch's when it's in the build, else Keep the
     * reel speed's when that one is, else none, so a build carrying only the guard reports no
     * family's hooks as run.
     */
    @Nullable
    private static String family() {
        if (holdInBuild()) return FAMILY;
        return keepInBuild() ? FamilyNames.KEEP_REEL_SPEED : null;
    }

    /** One more run of a shared hook, under {@link #family()} when there is one. */
    private static void invokedShared() {
        String family = family();
        if (family != null) HookStatus.invoked(family);
    }

    /** A shared hook's throw, under {@link #family()}, or in the log when neither patch is in the build. */
    private static void threwShared(String where, Throwable failure) {
        String family = family();
        if (family != null) {
            HookStatus.threw(family, where, failure);
        } else {
            Logger.printException(() -> "Reel hold: the '" + where + "' hook threw with neither reel patch in the build", failure);
        }
    }

    /** Forgets the hold, the gesture and the speed before the hold, and reads speeds through the patch's getter. For tests. */
    static void forget() {
        holding = false;
        lifted = false;
        restored = false;
        speedUpNext = false;
        backNext = false;
        backSince = 0;
        again = false;
        heldPlayer = null;
        before = Float.NaN;
        pressedAt = UNMEASURED;
        speeds = PATCHED;
        holdInBuildForTests = null;
        keepInBuildForTests = null;
        if (main != null) {
            main.removeCallbacks(UNLOCKED);
            main.removeCallbacks(LIFTED);
        }
        spedThisGesture = false;
        liftDue = false;
        unwatch();
        heldSpeed = Float.NaN;
        lockable = false;
        pulled = false;
        keepLift = false;
        locked = false;
        unlocking = false;
        tapping = false;
        unlockDue = false;
    }
}
