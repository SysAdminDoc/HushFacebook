/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Pull down to lock a reel at 2x (D#712): with Hold a reel for 2x on, a pull down while a reel is
 * held and the lift after it keep the reel at 2x, the pull never moving the Reels list under it. The
 * next touch ends the lock: a tap puts the speed back without pausing the reel, a swipe still swipes,
 * and a touch the reel's release listener never hears gets the speed back once it's over. The reel
 * leaving the screen or the window, the window losing its focus, and Facebook setting the reel
 * another speed end it too. Off, a pull is an ordinary hold.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class ReelHoldLockTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final float X = 540f;
    private static final float Y = 1200f;
    /** Well past the pull's line. */
    private static final float BELOW = Y + 3 * FeedVideoHold.PULL_TO_KEEP_DP;

    /** Stands in for FbGrootPlayer: the speed it plays at, which only its setter changes, the hook first in it. */
    private final class Reel {
        float speed = 1f;

        void set(float facebooks) {
            speed = ReelHold.speedSet(this, facebooks);
            sets.add(speed);
        }
    }

    /** Every speed the reel's setter went on with, in order. */
    private final List<Float> sets = new ArrayList<>();
    private final Reel reel = new Reel();
    /** The speed Facebook's release listener noted when it was drawn: what it puts back. */
    private float noted = 1f;
    private ActivityController<Activity> window;
    private FrameLayout root;
    private FrameLayout page;

    @Before
    public void setUp() {
        ReelHold.forget();
        FeedVideoHold.reset();
        HookStatus.clear();
        ReelHold.holdInBuildForTests = true;
        ReelHold.speeds = player -> ((Reel) player).speed;
        FeedVideoHold.access = new FeedVideoHold.Players() {
            @Override
            public ViewGroup view(Object of) {
                return of == reel ? page : null;
            }

            @Override
            public Object origin(Object of) {
                return "video_home::fb_shorts_viewer";
            }

            @Override
            public float speed(Object of) {
                return ((Reel) of).speed;
            }

            @Override
            public void speed(Object of, float speed) {
                ((Reel) of).set(speed);
            }
        };
        Settings.HOLD_REEL_FOR_2X.save(true);
        Settings.HOLD_REEL_LOCK.save(true);
        window = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = window.get();
        root = new FrameLayout(activity);
        page = new FrameLayout(activity);
        root.addView(page, new FrameLayout.LayoutParams(1080, 2400, Gravity.LEFT | Gravity.TOP));
        activity.setContentView(root);
        activity.getWindow().getDecorView().requestLayout();
        idle(100);
        window.windowFocusChanged(true);
        idle(0);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HOLD_REEL_FOR_2X.resetToDefault();
        Settings.HOLD_REEL_LOCK.resetToDefault();
        Settings.HIDE_2X_POPUPS.resetToDefault();
        Settings.HIDE_2X_LOCK_HINT.resetToDefault();
        ReelHold.forget();
        FeedVideoHold.reset();
        HookStatus.clear();
    }

    private static void idle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** [action] at ([x], [y]) through the touch hook only, as the window starts it: the event as the views get it. */
    private static MotionEvent finger(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
        ReelHold.touch(event);
        return event;
    }

    /**
     * [action] through the touch hook, then the reel's release listener as Facebook's 589 has it: it
     * asks both flags on every event, and on a lift or a cancel with both yes puts back the speed it
     * noted. The event as the views got it.
     */
    private MotionEvent touch(int action, float x, float y) {
        MotionEvent event = finger(action, x, y);
        boolean release = ReelHold.release(false);
        boolean speedUp = ReelHold.release(false);
        int heard = event.getActionMasked();
        boolean end = heard == MotionEvent.ACTION_UP || heard == MotionEvent.ACTION_CANCEL;
        if (end) released = release && speedUp;
        if (end && release && speedUp) reel.set(noted);
        return event;
    }

    /**
     * Whether the release listener's last lift or cancel got yes to both flags, which is what ends
     * Facebook's own hold: its 2x pill and the hold on the Reels list go with it.
     */
    private boolean released;

    /** The long-press handler taking the speed-up path: its flag, the hold, and 2x through the setter. */
    private void hold() {
        ReelHold.longPress(false);
        ReelHold.held();
        reel.set(2f);
    }

    /** A hold at the middle, a pull past the line and the lift: the lock. */
    private void lockAt2x() {
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        touch(MotionEvent.ACTION_MOVE, X, BELOW);
        touch(MotionEvent.ACTION_UP, X, BELOW);
        idle(100);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.HOLD_REEL_FOR_2X + ":")) return line;
        }
        return "";
    }

    private void scrolled() throws Exception {
        Method dispatch = ViewTreeObserver.class.getDeclaredMethod("dispatchOnScrollChanged");
        dispatch.setAccessible(true);
        dispatch.invoke(window.get().getWindow().getDecorView().getViewTreeObserver());
    }

    @Test
    public void aPullDownWhileHeldAndTheLiftKeepTheReelAt2xWithoutMovingTheList() {
        assertFalse("the switch starts off", Settings.HOLD_REEL_LOCK.defaultValue);
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        MotionEvent move = touch(MotionEvent.ACTION_MOVE, X + 15, BELOW);
        assertEquals("the pull reached the views where the finger went down", Y, move.getY(), 0f);
        assertEquals(X, move.getX(), 0f);
        MotionEvent lift = touch(MotionEvent.ACTION_UP, X + 15, BELOW);
        assertEquals("the lift is a lift", MotionEvent.ACTION_UP, lift.getActionMasked());
        assertEquals(Y, lift.getY(), 0f);
        assertTrue("the lock's lift didn't end Facebook's own hold, so its pull down hint stayed and "
                + "the first swipe only ended the lock (D#712, S22 pass 30)", released);
        assertEquals("the lift left the reel fast", List.of(2f, 2f), sets);
        assertTrue(ReelHold.lockedForTests());
        idle(100);
        assertEquals("Locked at 2x. Tap the video to go back.", ShadowToast.getTextOfLatestToast());
        String status = statusLine();
        assertTrue(status, status.contains(ReelHold.LOCKED + " 1"));
        idle(5_000);
        assertEquals("with no finger on it the reel stays at 2x", 2f, reel.speed, 0f);
    }

    @Test
    public void aTapEndsTheLockWithoutPausingTheReelAndPutsBackTheSpeedFromBeforeTheHold() {
        reel.set(1.25f);
        sets.clear();
        lockAt2x();
        touch(MotionEvent.ACTION_DOWN, 300f, 600f);
        MotionEvent lift = touch(MotionEvent.ACTION_UP, 300f, 600f);
        assertEquals("the tap reached Facebook as a cancel, so it doesn't pause", MotionEvent.ACTION_CANCEL,
                lift.getActionMasked());
        idle(100);
        assertEquals("the tap's end put back the speed from before the hold", 1.25f, reel.speed, 0f);
        assertEquals(List.of(2f, 2f, 1.25f), sets);
        assertFalse(ReelHold.lockedForTests());

        // The next tap is Facebook's own again.
        touch(MotionEvent.ACTION_DOWN, 300f, 600f);
        assertEquals(MotionEvent.ACTION_UP, touch(MotionEvent.ACTION_UP, 300f, 600f).getActionMasked());
        idle(100);
        assertEquals(List.of(2f, 2f, 1.25f), sets);
    }

    @Test
    public void aTouchTheReelsListenerNeverHearsStillPutsTheSpeedBack() {
        lockAt2x();
        // On a button over the reel, say: the reel's own listener hears none of it.
        finger(MotionEvent.ACTION_DOWN, 900f, 2000f);
        finger(MotionEvent.ACTION_UP, 900f, 2000f);
        assertEquals("nothing set the speed during the gesture", List.of(2f, 2f), sets);
        idle(0);
        assertEquals("the gesture's end put the speed back", List.of(2f, 2f, 1f), sets);
        finger(MotionEvent.ACTION_DOWN, 900f, 2000f);
        finger(MotionEvent.ACTION_UP, 900f, 2000f);
        idle(100);
        assertEquals(List.of(2f, 2f, 1f), sets);
    }

    /**
     * D#712, S22 pass 30: a swipe up while locked ended the lock and the same reel stayed, since
     * Facebook's hold still held the Reels list; a second swipe moved on. The lock's lift ends that
     * hold now, so the reel's listener hears the swipe as an ordinary one, says nothing about a hold,
     * and the swipe goes on to the next reel while the lock puts the speed back.
     */
    @Test
    public void aSwipeEndsTheLockAndStillSwipes() {
        lockAt2x();
        assertTrue("Facebook's own hold outlived the lock's lift", released);
        touch(MotionEvent.ACTION_DOWN, X, Y);
        MotionEvent move = touch(MotionEvent.ACTION_MOVE, X, Y - 400);
        assertEquals("the swipe moved as it went", Y - 400, move.getY(), 0f);
        // The list took the swipe, so the reel's listener got a cancel the window never saw.
        boolean release = ReelHold.release(false);
        assertFalse("the swipe's cancel was taken for a hold's", release);
        assertEquals("the swipe's lift is a lift", MotionEvent.ACTION_UP,
                finger(MotionEvent.ACTION_UP, X, Y - 900).getActionMasked());
        idle(0);
        assertEquals(1f, reel.speed, 0f);
        assertEquals(List.of(2f, 2f, 1f), sets);
    }

    /**
     * D#712, S22 pass 30, lock switch off: a hold pulled down about 200 px and lifted left the reel at
     * 2x. The Reels list takes the pull, so the reel's listener never hears the lift; the hold's own
     * end puts the speed back, and the next hold speeds up and goes back as usual.
     */
    @Test
    public void withTheSwitchOffAPullTheListTakesStillEndsAtTheSpeedBefore() {
        Settings.HOLD_REEL_LOCK.save(false);
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        touch(MotionEvent.ACTION_MOVE, X, Y + 40);
        // The list takes the pull: the reel's listener hears nothing more, the window the rest.
        finger(MotionEvent.ACTION_MOVE, X, BELOW);
        finger(MotionEvent.ACTION_UP, X, BELOW);
        idle(0);
        assertEquals("the pull's lift left the reel at 2x", 1f, reel.speed, 0f);
        assertEquals(List.of(2f, 1f), sets);

        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        assertEquals("the next hold didn't speed the reel up", 2f, reel.speed, 0f);
        touch(MotionEvent.ACTION_UP, X, Y);
        idle(100);
        assertEquals(1f, reel.speed, 0f);
        assertEquals(List.of(2f, 1f, 2f, 1f), sets);
    }

    /** D#712, S22 pass 30: while locked, the Reels pill no longer asks for the pull down that locked it. */
    @Test
    public void whileLockedTheReelsPillShowsNoPullDownHint() {
        Settings.HIDE_2X_LOCK_HINT.save(false);
        assertTrue(LockHint.reelPill(ReelHoldForTests.ReelPill.UNLOCKED_2X_SPEED, true));
        lockAt2x();
        assertFalse("the locked reel's pill still said pull down to lock",
                LockHint.reelPill(ReelHoldForTests.ReelPill.UNLOCKED_2X_SPEED, true));
        touch(MotionEvent.ACTION_DOWN, 300f, 600f);
        touch(MotionEvent.ACTION_UP, 300f, 600f);
        idle(100);
        assertTrue("the hint stayed off after the lock", LockHint.reelPill(ReelHoldForTests.ReelPill.UNLOCKED_2X_SPEED, true));
    }

    @Test
    public void theLockEndsWhenTheReelMovesOffTheScreenOrLeavesTheWindow() throws Exception {
        lockAt2x();
        scrolled();
        assertEquals("a scroll that leaves the reel showing changes nothing", List.of(2f, 2f), sets);
        // Facebook moved on to the next reel with no finger on it.
        page.setTranslationY(-2400f);
        scrolled();
        assertEquals(List.of(2f, 2f, 1f), sets);
        assertFalse(ReelHold.lockedForTests());

        page.setTranslationY(0f);
        lockAt2x();
        root.removeView(page);
        assertEquals(List.of(2f, 2f, 1f, 2f, 2f, 1f), sets);
    }

    @Test
    public void theLockEndsWhenTheWindowLosesItsFocus() {
        lockAt2x();
        window.windowFocusChanged(false);
        idle(100);
        assertEquals(List.of(2f, 2f, 1f), sets);
    }

    @Test
    public void theLockEndsWhenTheReelsPlayerMovesToAnotherView() {
        lockAt2x();
        FeedVideoHold.attached(page, reel);
        assertEquals("the same view again is the same reel", List.of(2f, 2f), sets);
        FeedVideoHold.attached(new FrameLayout(window.get()), reel);
        assertEquals(List.of(2f, 2f, 1f), sets);
    }

    @Test
    public void facebookSettingTheLockedReelAnotherSpeedEndsTheLockAndKeepsThatSpeed() {
        lockAt2x();
        // The next reel on the same player, at the speed Facebook gives it.
        reel.set(1.5f);
        assertFalse(ReelHold.lockedForTests());
        touch(MotionEvent.ACTION_DOWN, X, Y);
        assertEquals("a tap after it is Facebook's", MotionEvent.ACTION_UP,
                touch(MotionEvent.ACTION_UP, X, Y).getActionMasked());
        idle(100);
        assertEquals(List.of(2f, 2f, 1.5f), sets);
    }

    @Test
    public void aHoldInTheTouchThatEndsALockIsAHoldAgain() {
        lockAt2x();
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        MotionEvent lift = touch(MotionEvent.ACTION_UP, X, Y);
        assertEquals("the hold's lift is no tap", MotionEvent.ACTION_UP, lift.getActionMasked());
        idle(100);
        assertEquals(1f, reel.speed, 0f);
        assertFalse(ReelHold.lockedForTests());

        // And it can lock again.
        lockAt2x();
        assertTrue(ReelHold.lockedForTests());
        assertEquals(2f, reel.speed, 0f);
    }

    @Test
    public void aPullBackUpBeforeTheLiftIsAnOrdinaryHold() {
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        touch(MotionEvent.ACTION_MOVE, X, BELOW);
        touch(MotionEvent.ACTION_MOVE, X, Y + 10);
        touch(MotionEvent.ACTION_UP, X, Y + 10);
        idle(100);
        assertFalse(ReelHold.lockedForTests());
        assertEquals(List.of(2f, 1f), sets);
        assertNull(ShadowToast.getLatestToast());
    }

    @Test
    public void hideThe2xPopupsLocksWithoutTheToast() {
        Settings.HIDE_2X_POPUPS.save(true);
        lockAt2x();
        assertTrue(ReelHold.lockedForTests());
        assertNull(ShadowToast.getLatestToast());
    }

    @Test
    public void withTheSwitchOffAPullIsAnOrdinaryHoldAndMovesAsItWent() {
        Settings.HOLD_REEL_LOCK.save(false);
        touch(MotionEvent.ACTION_DOWN, X, Y);
        hold();
        MotionEvent move = touch(MotionEvent.ACTION_MOVE, X, BELOW);
        assertEquals("nothing kept the pull in place", BELOW, move.getY(), 0f);
        touch(MotionEvent.ACTION_UP, X, BELOW);
        idle(100);
        assertFalse(ReelHold.lockedForTests());
        assertEquals(List.of(2f, 1f), sets);

        // Hold a reel for 2x off: the lock's switch alone does nothing.
        Settings.HOLD_REEL_LOCK.save(true);
        Settings.HOLD_REEL_FOR_2X.save(false);
        sets.clear();
        touch(MotionEvent.ACTION_DOWN, X, Y);
        ReelHold.held();
        move = touch(MotionEvent.ACTION_MOVE, X, BELOW);
        assertEquals(BELOW, move.getY(), 0f);
        touch(MotionEvent.ACTION_UP, X, BELOW);
        assertFalse(ReelHold.lockedForTests());
        assertFalse(statusLine().contains(ReelHold.LOCKED));
    }
}
