/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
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

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Double tap to skip on Facebook 591, which has no double-tap skip of its own: the double tap comes to
 * the extension from the gesture view over the reel, and the player under it is skipped here.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class DoubleTapSkipOwnTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private ActivityController<Activity> window;
    /** The gesture view, as big as the reel's page. */
    private FrameLayout over;
    private final Player reel = new Player();
    private final List<String> seeks = new ArrayList<>();

    private static final class Player {
        ViewGroup view;
        boolean ordinary = true;
        int position = 20_000, length = 90_000;
    }

    @Before public void setUp() {
        FeedVideoControls.reset();
        // Without the Tap to play patch: the skip needs nothing but the player.
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.access = new FeedVideoControls.Players() {
            public ViewGroup view(Object of) { return ((Player) of).view; }
            public Object params(Object of) { return of; }
            public Object origin(Object of) { return "fb_shorts_tab"; }
            public String videoId(Object params) { return "video"; }
            public boolean eligible(Object params) { return ((Player) params).ordinary; }
            public boolean live(Object params) { return false; }
            public boolean playing(Object of) { return true; }
            public void command(Object of, boolean play) { }
            public void cast(View from, String videoId) { }
            public void open(View from, String videoId, boolean wide) { }
            public int position(Object of) { return ((Player) of).position; }
            public int length(Object of, Object params) { return ((Player) of).length; }
            public void seek(Object of, int positionMs) { seeks.add((of == reel ? "reel " : "other ") + positionMs); }
            public void rewind(Object of, boolean rewound) { }
            public float speed(Object of) { return 1f; }
            public void speed(Object of, float speed) { }
        };
        Settings.DOUBLE_TAP_SKIP.save(true);
        window = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = window.get();
        FrameLayout page = new FrameLayout(activity);
        // A wide video sits in the middle of the page, with room above and below it.
        reel.view = new FrameLayout(activity);
        place(page, reel.view, 0, 800, 1080, 600);
        over = new FrameLayout(activity);
        place(page, over, 0, 0, 1080, 2000);
        activity.setContentView(page);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        attach(reel);
    }

    @After public void restore() {
        SkipLabel.clear();
        FeedVideoControls.reset();
        PauseForTests.resume();
        Settings.DOUBLE_TAP_SKIP.resetToDefault();
        Settings.HIDE_SKIP_SECONDS.resetToDefault();
        HookStatus.clear();
        window.pause().stop().destroy();
    }

    private static void place(ViewGroup parent, View child, int left, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private static void attach(Player player) {
        FeedVideoControls.attached(player.view, player);
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** A double tap [across] of the way along the page, near its top, clear of the video. */
    private boolean doubleTap(float across) {
        int[] at = new int[2];
        over.getLocationOnScreen(at);
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, at[0] + 1080 * across, at[1] + 200, 0);
        try {
            return DoubleTapSkip.takes(over, event);
        } finally {
            event.recycle();
        }
    }

    /** Whether a lone tap [after] ms from now, [across] of the way along the page, does nothing. */
    private boolean heldTap(long after, float across) {
        int[] at = new int[2];
        over.getLocationOnScreen(at);
        long down = SystemClock.uptimeMillis() + after;
        // Facebook hears of a lone tap once no second one can follow it.
        MotionEvent event = MotionEvent.obtain(down, down + 300, MotionEvent.ACTION_UP, at[0] + 1080 * across, at[1] + 200, 0);
        try {
            return DoubleTapSkip.holds(over, event);
        } finally {
            event.recycle();
        }
    }

    /** A third quick tap paused the reel: Facebook's own check forgot the skip, or put the tap outside its side. */
    @Test public void aTapRightAfterASkipDoesNothing() {
        assertFalse("nothing skipped yet", heldTap(0, 0.9f));
        assertTrue(doubleTap(0.7f));
        assertTrue("further in than the outer quarter Facebook counts", heldTap(150, 0.7f));
        assertTrue(heldTap(150, 0.9f));
        assertTrue("the other side", heldTap(150, 0.1f));
        assertTrue("told by the tap's own time", heldTap(900, 0.7f));
        assertFalse("the middle still pauses", heldTap(150, 0.5f));
        assertFalse("later on the sides pause again", heldTap(1_100, 0.9f));
        assertEquals("the taps skip nothing", List.of("reel 30000"), seeks);
        assertTrue(String.join("\n", HookStatus.report()).contains(DoubleTapSkip.TAP_HELD));
    }

    @Test public void aTapOnAnotherReelRightAfterASkipIsFacebooks() {
        assertTrue(doubleTap(0.9f));
        Player next = new Player();
        next.view = new FrameLayout(window.get());
        ViewGroup page = (ViewGroup) over.getParent();
        place(page, next.view, 0, 0, 1080, 2000);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50));
        attach(next);
        assertFalse(heldTap(150, 0.9f));
    }

    @Test public void theRightSideSkipsAheadAndTheLeftBack() {
        assertTrue(doubleTap(0.7f));
        assertEquals(List.of("reel 30000"), seeks);
        assertEquals(1, SkipLabel.showing().side());
        assertEquals("+10s", SkipLabel.showing().text());
        assertTrue("shown over the page, where the finger is", SkipLabel.showing().host() == over);
        reel.position = 30_000;
        assertTrue(doubleTap(0.3f));
        assertEquals(List.of("reel 30000", "reel 20000"), seeks);
        assertEquals(-1, SkipLabel.showing().side());
        assertTrue(String.join("\n", HookStatus.report()).contains(DoubleTapSkip.SKIPPED));
    }

    @Test public void theMiddleStaysFacebooks() {
        assertFalse(doubleTap(0.4f));
        assertFalse(doubleTap(0.6f));
        assertTrue(seeks.isEmpty());
        assertNull(SkipLabel.showing());
    }

    @Test public void aVideoUnderThirtySecondsSkipsFive() {
        reel.length = 29_000;
        assertTrue(doubleTap(0.9f));
        assertEquals(List.of("reel 25000"), seeks);
        assertEquals("+5s", SkipLabel.showing().text());
    }

    @Test public void aSkipStaysInsideTheVideo() {
        reel.position = 85_000;
        assertTrue(doubleTap(0.9f));
        reel.position = 90_000;
        assertTrue("two in a row count from where the last one landed", doubleTap(0.9f));
        assertEquals(List.of("reel 90000", "reel 90000"), seeks);
    }

    @Test public void hiddenSecondsStillSkip() {
        Settings.HIDE_SKIP_SECONDS.save(true);
        assertTrue(doubleTap(0.9f));
        assertEquals(List.of("reel 30000"), seeks);
        assertNull(SkipLabel.showing());
        assertTrue(String.join("\n", HookStatus.report()).contains(DoubleTapSkip.SECONDS_HIDDEN));
    }

    @Test public void offOrPausedLeavesTheTapToFacebook() {
        Settings.DOUBLE_TAP_SKIP.save(false);
        assertFalse(doubleTap(0.9f));
        Settings.DOUBLE_TAP_SKIP.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(doubleTap(0.9f));
        assertTrue(seeks.isEmpty());
    }

    @Test public void anAdOrAPlayerWithNoLengthLeavesTheTapToFacebook() {
        reel.ordinary = false;
        assertFalse(doubleTap(0.9f));
        reel.ordinary = true;
        reel.length = 0;
        assertFalse(doubleTap(0.9f));
        assertFalse(DoubleTapSkip.takes(null, null));
        assertFalse(DoubleTapSkip.takes(over, null));
        assertTrue(seeks.isEmpty());
    }

    /** The next reel's page is only peeking in while the list settles, and another player is off the screen. */
    @Test public void theReelUnderTheTapIsTheOneSkipped() {
        ViewGroup page = (ViewGroup) over.getParent();
        Player next = new Player();
        next.view = new FrameLayout(page.getContext());
        place(page, next.view, 0, 1900, 1080, 500);
        Player hidden = new Player();
        hidden.view = new FrameLayout(page.getContext());
        place(page, hidden.view, 0, 0, 1080, 2000);
        hidden.view.setVisibility(View.GONE);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        attach(next);
        attach(hidden);
        assertTrue(doubleTap(0.9f));
        assertEquals(List.of("reel 30000"), seeks);
        assertNotNull(SkipLabel.showing());
    }
}
