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

import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.facebook.stories.viewer.activity.StoryViewerActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowToast;

import java.time.Duration;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hold a video story for 2x (#700): in the story viewer a hold on the right third of a video story
 * plays it at 2x, sends Facebook a cancel so its own hold's pause ends, and the lift puts the speed
 * back; a pull down before the lift locks it until a tap on the story, which changes nothing else. A
 * tap on the right third, a hold anywhere else, a photo story, a reel opened from a story, and
 * everything with the switch off, paused or without the patch stay Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class StoryHoldTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String STORY_ORIGIN = "fb_stories_video_view";

    private final Map<Object, ViewGroup> views = new IdentityHashMap<>();
    private final Map<Object, Float> speeds = new IdentityHashMap<>();
    private final Map<Object, String> origins = new IdentityHashMap<>();
    /** Every speed set, in order. */
    private final List<Float> sets = new ArrayList<>();
    /** What the story's own gesture view heard, as Facebook's story viewer would. */
    private final List<Integer> facebook = new ArrayList<>();
    private ActivityController<StoryViewerActivity> window;
    private Activity activity;
    private FrameLayout root;
    private FrameLayout story;
    private final Object player = new Object();

    @Before
    public void setUp() {
        FeedVideoHold.reset();
        FeedVideoHold.inBuildForTests = true;
        FeedVideoHold.access = new FeedVideoHold.Players() {
            @Override
            public ViewGroup view(Object of) {
                return views.get(of);
            }

            @Override
            public Object origin(Object of) {
                return origins.get(of);
            }

            @Override
            public float speed(Object of) {
                Float speed = speeds.get(of);
                return speed == null ? Float.NaN : speed;
            }

            @Override
            public void speed(Object of, float speed) {
                speeds.put(of, speed);
                sets.add(speed);
            }
        };
        Settings.HOLD_STORY_FOR_2X.save(true);
        window = Robolectric.buildActivity(StoryViewerActivity.class).setup();
        activity = window.get();
        root = new FrameLayout(activity);
        story = new FrameLayout(activity);
        // The story viewer's own gesture view: it takes every touch, the way Facebook's pauses and pages.
        story.setOnTouchListener((view, event) -> {
            facebook.add(event.getActionMasked());
            return true;
        });
        place(root, story, 0, 0, 1080, 2400);
        origins.put(player, STORY_ORIGIN);
        speeds.put(player, 1f);
        views.put(player, story);
        FeedVideoHold.attached(story, player);
        activity.setContentView(root);
        activity.getWindow().getDecorView().requestLayout();
        waitFor(100);
        window.windowFocusChanged(true);
        waitFor(0);
    }

    @After
    public void restore() {
        FeedVideoHold.reset();
        PauseForTests.resume();
        Settings.HOLD_STORY_FOR_2X.resetToDefault();
        Settings.HOLD_FEED_VIDEO_FOR_2X.resetToDefault();
        HookStatus.clear();
    }

    private static void place(ViewGroup parent, android.view.View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private static MotionEvent event(int action, int[] at) {
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, at[0], at[1], 0);
    }

    /** Sends [event] the way the hook does, this one's first, then on through the window, and hands it back. */
    private MotionEvent deliver(MotionEvent event) {
        FeedVideoHold.touch(activity, event);
        activity.getWindow().getDecorView().dispatchTouchEvent(event);
        return event;
    }

    private static void waitFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static void holdLongEnough() {
        waitFor(ViewConfiguration.getLongPressTimeout() + 50L);
    }

    private static String statusLine(String family) {
        for (String line : HookStatus.report()) {
            if (line.startsWith(family + ":")) return line;
        }
        return "";
    }

    private static final int[] RIGHT = {900, 1200};
    private static final int[] MIDDLE = {540, 1200};
    private static final int[] LEFT = {100, 1200};

    @Test
    public void aHoldOnTheRightThirdPlaysTheStoryAt2xAndTheLiftPutsItsSpeedBack() {
        assertSame("the window finds the story", player,
                FeedVideoHold.storyAt(activity.getWindow().getDecorView(), RIGHT[0], RIGHT[1]));
        assertEquals(MotionEvent.ACTION_DOWN, deliver(event(MotionEvent.ACTION_DOWN, RIGHT)).getActionMasked());
        holdLongEnough();
        assertEquals(List.of(2f), sets);
        assertEquals("Facebook heard a cancel, which ends the pause its own hold put the story in",
                List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), facebook);
        assertEquals("a move during the hold went on as a cancel", MotionEvent.ACTION_CANCEL,
                deliver(event(MotionEvent.ACTION_MOVE, RIGHT)).getActionMasked());
        assertEquals("the lift went on as a cancel, so the story doesn't move on", MotionEvent.ACTION_CANCEL,
                deliver(event(MotionEvent.ACTION_UP, RIGHT)).getActionMasked());
        assertEquals("the lift put back the speed it had", List.of(2f, 1f), sets);
        String status = statusLine(FamilyNames.HOLD_REEL_FOR_2X);
        assertTrue(status, status.contains(FeedVideoHold.STORY_HELD + " 1"));
        assertFalse(status, status.contains(FeedVideoHold.HELD + " "));
    }

    /** The debug lines a hold wrote, story or feed video, in order. */
    private static List<String> holdLines() {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem line : ShadowLog.getLogs()) {
            if (line.msg != null && (line.msg.contains("Story hold:") || line.msg.contains("Feed video hold:"))) lines.add(line.msg);
        }
        return lines;
    }

    @Test
    public void theLiftAndTheTapEndingALockSayTheStorysSpeedWentBack() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
            holdLongEnough();
            deliver(event(MotionEvent.ACTION_UP, RIGHT));
            // A lock, then the tap on the left that ends it.
            deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
            holdLongEnough();
            int[] below = {RIGHT[0], RIGHT[1] + FeedVideoHold.PULL_TO_KEEP_DP + 10};
            deliver(event(MotionEvent.ACTION_MOVE, below));
            deliver(event(MotionEvent.ACTION_UP, below));
            deliver(event(MotionEvent.ACTION_DOWN, LEFT));
            deliver(event(MotionEvent.ACTION_UP, LEFT));
            assertEquals(List.of(2f, 1f, 2f, 1f), sets);
            List<String> lines = holdLines();
            assertEquals("each speed going back is the story's: " + lines, 2,
                    lines.stream().filter(line -> line.contains("Story hold: back to 1.0x")).count());
            assertTrue("no line names a feed video: " + lines, lines.stream().noneMatch(line -> line.contains("Feed video hold:")));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    @Test
    public void aTapOnTheRightThirdStillGoesToTheNextStory() {
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        assertEquals("the tap's lift is Facebook's", MotionEvent.ACTION_UP,
                deliver(event(MotionEvent.ACTION_UP, RIGHT)).getActionMasked());
        holdLongEnough();
        assertTrue("a tap sets nothing: " + sets, sets.isEmpty());
        assertEquals(List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), facebook);
    }

    @Test
    public void aHoldOnTheLeftOrTheMiddleKeepsFacebooksPause() {
        for (int[] at : new int[][] {LEFT, MIDDLE}) {
            facebook.clear();
            deliver(event(MotionEvent.ACTION_DOWN, at));
            assertFalse("nothing is timed", FeedVideoHold.timingForTests());
            holdLongEnough();
            assertEquals(MotionEvent.ACTION_UP, deliver(event(MotionEvent.ACTION_UP, at)).getActionMasked());
            assertEquals("Facebook heard the whole hold", List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), facebook);
        }
        assertTrue("a speed was set: " + sets, sets.isEmpty());
    }

    @Test
    public void aPullDownLocksTheStoryAt2xAndATapPutsItsSpeedBackWithoutChangingStories() {
        speeds.put(player, 1.25f);
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        int[] below = {RIGHT[0], RIGHT[1] + FeedVideoHold.PULL_TO_KEEP_DP + 10};
        assertEquals(MotionEvent.ACTION_CANCEL, deliver(event(MotionEvent.ACTION_MOVE, below)).getActionMasked());
        assertEquals("the pull's lift never reaches Facebook, so the viewer stays open", MotionEvent.ACTION_CANCEL,
                deliver(event(MotionEvent.ACTION_UP, below)).getActionMasked());
        assertEquals("the lift left it fast", List.of(2f), sets);
        waitFor(100);
        assertEquals("Locked at 2x. Tap the video to go back.", ShadowToast.getTextOfLatestToast());
        String status = statusLine(FamilyNames.HOLD_REEL_FOR_2X);
        assertTrue(status, status.contains(FeedVideoHold.STORY_KEPT + " 1"));

        // A tap anywhere on the locked story, the left side included, puts its speed back and goes nowhere.
        assertEquals(MotionEvent.ACTION_DOWN, deliver(event(MotionEvent.ACTION_DOWN, LEFT)).getActionMasked());
        assertEquals("the tap never goes back a story", MotionEvent.ACTION_CANCEL,
                deliver(event(MotionEvent.ACTION_UP, LEFT)).getActionMasked());
        assertEquals("the tap put back the speed it had", List.of(2f, 1.25f), sets);

        // The next tap is Facebook's again.
        deliver(event(MotionEvent.ACTION_DOWN, LEFT));
        assertEquals(MotionEvent.ACTION_UP, deliver(event(MotionEvent.ACTION_UP, LEFT)).getActionMasked());
        assertEquals(2, sets.size());
    }

    @Test
    public void theLockEndsWhenTheStoryLeavesTheWindow() {
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        int[] below = {RIGHT[0], RIGHT[1] + FeedVideoHold.PULL_TO_KEEP_DP + 10};
        deliver(event(MotionEvent.ACTION_MOVE, below));
        deliver(event(MotionEvent.ACTION_UP, below));
        root.removeView(story);
        assertEquals(List.of(2f, 1f), sets);
    }

    @Test
    public void aPhotoStoryAndAReelOpenedFromAStoryAreLeftAlone() {
        // A photo story: the video's container went with the last video story.
        story.setVisibility(android.view.View.INVISIBLE);
        FrameLayout photo = new FrameLayout(activity);
        photo.setOnTouchListener((view, event) -> {
            facebook.add(event.getActionMasked());
            return true;
        });
        place(root, photo, 0, 0, 1080, 2400);
        activity.getWindow().getDecorView().requestLayout();
        waitFor(100);
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        assertEquals(MotionEvent.ACTION_UP, deliver(event(MotionEvent.ACTION_UP, RIGHT)).getActionMasked());
        assertEquals("Facebook's pause held the whole time", List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), facebook);

        // The full reel a story opens plays under the reel viewer's origin: Hold a reel for 2x's.
        root.removeView(photo);
        story.setVisibility(android.view.View.VISIBLE);
        origins.put(player, "fb_stories_video_view::fb_shorts_viewer");
        activity.getWindow().getDecorView().requestLayout();
        waitFor(100);
        facebook.clear();
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        assertEquals(MotionEvent.ACTION_UP, deliver(event(MotionEvent.ACTION_UP, RIGHT)).getActionMasked());
        assertTrue("a speed was set: " + sets, sets.isEmpty());
    }

    @Test
    public void offPausedWithoutThePatchOrOnlyTheFeedSwitchOnEveryTouchIsFacebooks() {
        Settings.HOLD_STORY_FOR_2X.save(false);
        Settings.HOLD_FEED_VIDEO_FOR_2X.save(true);
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        assertEquals(MotionEvent.ACTION_UP, deliver(event(MotionEvent.ACTION_UP, RIGHT)).getActionMasked());
        Settings.HOLD_STORY_FOR_2X.save(true);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        deliver(event(MotionEvent.ACTION_UP, RIGHT));
        PauseForTests.resume();

        FeedVideoHold.inBuildForTests = false;
        deliver(event(MotionEvent.ACTION_DOWN, RIGHT));
        holdLongEnough();
        deliver(event(MotionEvent.ACTION_UP, RIGHT));
        assertTrue("a speed was set: " + sets, sets.isEmpty());
        assertNull(ShadowToast.getLatestToast());
        assertFalse(statusLine(FamilyNames.HOLD_REEL_FOR_2X).contains(FeedVideoHold.STORY_HELD));
    }
}
