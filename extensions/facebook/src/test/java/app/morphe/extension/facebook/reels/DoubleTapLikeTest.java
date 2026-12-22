/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.os.Looper;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;

import java.util.concurrent.TimeUnit;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The hooks that keep a double tap on a reel or a video from liking it: while the switch is on,
 * the player's double-tap handler reads as absent, the heart has no handler to play for, the reel
 * like's lookup key comes back empty, a like whose source is a double tap isn't sent and a feed
 * attachment's own double tap is left unhandled. A photo on Home reports no double tap and the
 * feed's double-tap like isn't sent. Everything else, and everything while the switch is off or
 * Hushfacebook is paused, goes through as Facebook handed it over.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class DoubleTapLikeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The patch is in Morphe Manager's default selection with its switch off; these tests turn it on. */
    @Before
    public void turnTheSwitchOn() {
        // Other classes in the sandbox (PausedHooksTest) leave counts under this family.
        HookStatus.clear();
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.DOUBLE_TAP_LIKE + ":")) return line;
        }
        return null;
    }

    /** The status line after [invoked] hook calls, [held] of them held back. */
    private static String status(int invoked, int held) {
        String line = FamilyNames.DOUBLE_TAP_LIKE + ": invoked " + invoked + ", 0 found, 0 missing";
        return held == 0 ? line : line + ". Counted: " + DoubleTapLike.HELD_BACK + " " + held;
    }

    @Test
    public void theSwitchStartsOffAndOnEveryHookHoldsTheDoubleTapBack() {
        assertFalse("the switch starts off", Settings.TURN_OFF_DOUBLE_TAP_LIKE.defaultValue);
        assertNull("the player's double-tap handler was handed over", DoubleTapLike.handler(new Object()));
        assertNull("the heart found its handler", DoubleTapLike.heart(new Object()));
        assertTrue("the reel like helper's double-tap like went ahead", DoubleTapLike.holdBackReelLike());
        assertTrue("a like from a double tap was sent", DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
        assertTrue("a feed attachment's double tap went ahead", DoubleTapLike.holdBackTap());
        // The heart's read comes before the handler's in the same double tap, so only the
        // handler's counts it.
        assertEquals(status(5, 4), statusLine());
    }

    @Test
    public void offEveryHookHandsBackWhatFacebookHandedIt() {
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(false);
        Object handler = new Object();
        assertSame(handler, DoubleTapLike.handler(handler));
        assertSame(handler, DoubleTapLike.heart(handler));
        assertFalse(DoubleTapLike.holdBackReelLike());
        assertFalse(DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
        assertFalse(DoubleTapLike.holdBackTap());
        assertEquals(status(5, 0), statusLine());
    }

    @Test
    public void pausedADoubleTapLikesAgain() {
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            Object handler = new Object();
            assertSame(reason.name(), handler, DoubleTapLike.handler(handler));
            assertSame(reason.name(), handler, DoubleTapLike.heart(handler));
            assertFalse(reason.name(), DoubleTapLike.holdBackReelLike());
            assertFalse(reason.name(), DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
            assertFalse(reason.name(), DoubleTapLike.holdBackTap());
        }
        PauseForTests.resume();
        assertNull(DoubleTapLike.handler(new Object()));
        assertTrue(DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
    }

    /** Double tap opens comments keeps the like from being sent, but leaves the handler to the gesture patch. */
    @Test
    public void opensCommentsAloneStopsTheLikeButNotTheHandler() {
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(false);
        Settings.DOUBLE_TAP_OPENS_COMMENTS.save(true);
        try {
            Object handler = new Object();
            assertSame(handler, DoubleTapLike.handler(handler));
            assertFalse("the gesture patch never got the double tap", DoubleTapLike.holdBackReelLike());
            assertNull("the heart played", DoubleTapLike.heart(new Object()));
            assertTrue(DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
            assertFalse("a reaction was held back", DoubleTapLike.holdBackLike("REACT_BUTTON"));
            assertTrue(DoubleTapLike.holdBackTap());
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse(DoubleTapLike.holdBackLike(DoubleTapLike.DOUBLE_TAP));
            assertFalse(DoubleTapLike.holdBackTap());
            Object paused = new Object();
            assertSame(paused, DoubleTapLike.heart(paused));
        } finally {
            PauseForTests.resume();
            Settings.DOUBLE_TAP_OPENS_COMMENTS.resetToDefault();
        }
    }

    /** The Like button, a reaction and every other source go to Facebook whatever the switch says. */
    @Test
    public void onlyALikeFromADoubleTapIsHeldBack() {
        for (String source : new String[] {"REACT_BUTTON", "Like", "double_tap", "DOUBLE_TAP_TO_LIKE", "", null}) {
            assertFalse(String.valueOf(source), DoubleTapLike.holdBackLike(source));
        }
        assertEquals(status(6, 0), statusLine());
        assertTrue(DoubleTapLike.holdBackLike(new String(DoubleTapLike.DOUBLE_TAP.toCharArray())));
        assertEquals(status(7, 1), statusLine());
    }

    /** No handler is Facebook's own nothing-to-do, not a double tap held back. */
    @Test
    public void nothingToHandOverIsNotCounted() {
        assertNull(DoubleTapLike.handler(null));
        assertNull(DoubleTapLike.heart(null));
        assertEquals(status(2, 0), statusLine());
    }

    private static MotionEvent event(long down, long at, int action) {
        return MotionEvent.obtain(down, at, action, 40f, 40f, 0);
    }

    /**
     * #220: Home's photo listener, the way the patch leaves it. The hook first, then Facebook's own
     * answer, true on the second tap's lift. Its detector answering true is what plays the heart and
     * sends the like.
     */
    private static final class FeedPhotoListener extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDoubleTapEvent(MotionEvent event) {
            if (DoubleTapLike.holdBackFeedTap(event)) return false;
            return event.getAction() == MotionEvent.ACTION_UP;
        }
    }

    /** Whether a real GestureDetector with [listener] answers true to any event of a double tap. */
    private static boolean reportsADoubleTap(GestureDetector.SimpleOnGestureListener listener) {
        GestureDetector detector = new GestureDetector(RuntimeEnvironment.getApplication(), listener);
        long start = SystemClock.uptimeMillis();
        boolean reported = false;
        MotionEvent[] taps = {
            event(start, start, MotionEvent.ACTION_DOWN),
            event(start, start + 50, MotionEvent.ACTION_UP),
            event(start + 150, start + 150, MotionEvent.ACTION_DOWN),
            event(start + 150, start + 200, MotionEvent.ACTION_UP),
        };
        for (MotionEvent tap : taps) {
            reported |= detector.onTouchEvent(tap);
            tap.recycle();
        }
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        return reported;
    }

    @Test
    public void onAFeedPhotoDetectorNeverReportsADoubleTapAndCountsItOnceOnTheLift() {
        assertFalse("the photo's double-tap detector reported a double tap", reportsADoubleTap(new FeedPhotoListener()));
        // The second tap's press and lift reach the listener; only the lift counts.
        assertEquals(status(2, 1), statusLine());
        assertTrue("the feed's double-tap like went out", DoubleTapLike.holdBackFeedLike());
        assertEquals(status(3, 2), statusLine());
        assertTrue("no event left the double tap to like", DoubleTapLike.holdBackFeedTap(null));
        assertEquals(status(4, 2), statusLine());
    }

    @Test
    public void offOrPausedAFeedPhotoDoubleTapLikesAsFacebookBuiltIt() {
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(false);
        assertTrue("off, the photo's detector lost its double tap", reportsADoubleTap(new FeedPhotoListener()));
        assertFalse(DoubleTapLike.holdBackFeedLike());
        assertEquals(status(3, 0), statusLine());
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertTrue(reason.name(), reportsADoubleTap(new FeedPhotoListener()));
            assertFalse(reason.name(), DoubleTapLike.holdBackFeedLike());
        }
        PauseForTests.resume();
        assertFalse(reportsADoubleTap(new FeedPhotoListener()));
    }

    /** A single tap, which opens the photo through a detector of its own, never reaches the hook. */
    @Test
    public void aSingleTapOnAFeedPhotoNeverAsksTheHook() {
        GestureDetector detector = new GestureDetector(RuntimeEnvironment.getApplication(), new FeedPhotoListener());
        long start = SystemClock.uptimeMillis();
        MotionEvent down = event(start, start, MotionEvent.ACTION_DOWN);
        MotionEvent up = event(start, start + 50, MotionEvent.ACTION_UP);
        assertFalse(detector.onTouchEvent(down));
        assertFalse(detector.onTouchEvent(up));
        down.recycle();
        up.recycle();
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS);
        assertNull("a single tap asked the hook", statusLine());
    }

    /** Double tap opens comments is a Reels gesture; alone it leaves a photo's double tap on Home to like. */
    @Test
    public void opensCommentsAloneLeavesAFeedPhotoDoubleTapToLike() {
        Settings.TURN_OFF_DOUBLE_TAP_LIKE.save(false);
        Settings.DOUBLE_TAP_OPENS_COMMENTS.save(true);
        try {
            assertTrue(reportsADoubleTap(new FeedPhotoListener()));
            assertFalse(DoubleTapLike.holdBackFeedLike());
            assertEquals(status(3, 0), statusLine());
        } finally {
            Settings.DOUBLE_TAP_OPENS_COMMENTS.resetToDefault();
        }
    }

    /** Each double tap is counted, however many come, and a diagnostic clear starts over. */
    @Test
    public void everyDoubleTapIsCountedAndAClearStartsOver() {
        for (int i = 0; i < 3; i++) {
            DoubleTapLike.heart(new Object());
            DoubleTapLike.handler(new Object());
        }
        assertEquals(status(6, 3), statusLine());
        HookStatus.clear();
        DoubleTapLike.holdBackReelLike();
        assertEquals(status(1, 1), statusLine());
    }
}
