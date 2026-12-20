/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.media.TapToPlayForTests.Trigger;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #651: a profile picture whose story is a video held by Video stories wait for a tap shows Facebook's
 * prompt on the next tap, instead of opening that story again, and nothing is marked seen.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoryPicturePromptTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String PAGE = "100064";

    @Before
    public void start() {
        SystemClock.sleep(60_000);
        TapToPlayForTests.forget();
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TAP_TO_PLAY_STORIES.resetToDefault();
        TapToPlayForTests.forget();
        HookStatus.clear();
    }

    @Test
    public void aPictureWhoseStoryWasHeldShowsThePrompt() {
        Object player = new Object();
        long now = SystemClock.uptimeMillis();
        StoryPicturePrompt.openedAt(PAGE, now);
        StoryPicturePrompt.held(player, now + 700);
        assertFalse("with the switch off, the picture's tap changed", StoryPicturePrompt.prompt(PAGE));

        Settings.TAP_TO_PLAY_STORIES.save(true);
        StoryPicturePrompt.openedAt(PAGE, now);
        assertFalse("a picture whose story hasn't been held yet showed the prompt", StoryPicturePrompt.prompt(PAGE));
        StoryPicturePrompt.held(player, now + 700);
        assertTrue("the held story opened again instead of the prompt", StoryPicturePrompt.prompt(PAGE));
        assertTrue("the prompt wasn't counted",
                HookStatus.report().toString().contains(StoryPicturePrompt.PROMPTED));
        assertTrue("a second tap opened the story", StoryPicturePrompt.prompt(PAGE));
        assertFalse("another profile's picture showed the prompt", StoryPicturePrompt.prompt("200077"));
        assertFalse("no profile showed the prompt", StoryPicturePrompt.prompt(null));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the picture showed the prompt", StoryPicturePrompt.prompt(PAGE));
        PauseForTests.resume();
        Settings.TAP_TO_PLAY_STORIES.save(false);
        assertFalse("turned off, the picture still showed the prompt", StoryPicturePrompt.prompt(PAGE));
    }

    /** The hook itself: the picture goes by the seen ring, so Facebook shows its prompt. */
    @Test
    public void theHeldStorysPictureGoesByTheSeenRing() {
        Object unseen = new Object();
        Object seen = new Object();
        Object player = new Object();
        Settings.TAP_TO_PLAY_STORIES.save(true);
        long now = SystemClock.uptimeMillis();
        StoryPicturePrompt.openedAt(PAGE, now);
        assertSame("a picture whose story wasn't held changed its ring", unseen,
                StoryPicturePrompt.pictureRing(PAGE, unseen, seen));
        StoryPicturePrompt.held(player, now + 700);
        assertSame("the held story's picture kept its unseen ring", seen,
                StoryPicturePrompt.pictureRing(PAGE, unseen, seen));
        assertSame("another profile's picture changed its ring", unseen,
                StoryPicturePrompt.pictureRing("200077", unseen, seen));
        assertSame("with no seen ring to go by, the ring changed", unseen,
                StoryPicturePrompt.pictureRing(PAGE, unseen, null));
        boolean reported = false;
        for (String line : HookStatus.report()) {
            reported |= line.startsWith(FamilyNames.TAP_TO_PLAY + ": invoked ") && line.contains(", 1 found");
        }
        assertTrue("the hook wasn't reported found: " + HookStatus.report(), reported);
        StoryPicturePrompt.played(player);
        assertSame("the story played and the picture still went by the seen ring", unseen,
                StoryPicturePrompt.pictureRing(PAGE, unseen, seen));
    }

    @Test
    public void onlyAStoryHeldRightAfterThePictureOpensItCounts() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        long now = SystemClock.uptimeMillis();
        StoryPicturePrompt.openedAt(PAGE, now);
        StoryPicturePrompt.held(new Object(), now + StoryPicturePrompt.OPEN_WINDOW_MS + 1);
        assertFalse("a story held long after the picture opened counted as its", StoryPicturePrompt.prompt(PAGE));

        StoryPicturePrompt.openedAt(PAGE, now);
        StoryPicturePrompt.held(new Object(), now + 300);
        StoryPicturePrompt.held(new Object(), now + 900);
        assertTrue(StoryPicturePrompt.prompt(PAGE));
        StoryPicturePrompt.openedAt("200077", now + 5_000);
        assertTrue("another picture's stories took the first one's prompt away", StoryPicturePrompt.prompt(PAGE));
    }

    @Test
    public void playingTheHeldStoryTakesThePromptOff() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        Object player = new Object();
        long now = SystemClock.uptimeMillis();
        StoryPicturePrompt.openedAt(PAGE, now);
        StoryPicturePrompt.held(player, now + 500);
        StoryPicturePrompt.played(player);
        assertFalse("a story that played kept the prompt", StoryPicturePrompt.prompt(PAGE));
        StoryPicturePrompt.held(player, now + 60_000);
        assertTrue("the next video story held on that player didn't put it back", StoryPicturePrompt.prompt(PAGE));
        StoryPicturePrompt.openedAt(PAGE, now + 70_000);
        assertFalse("opening the stories again kept the old hold", StoryPicturePrompt.prompt(PAGE));
    }

    @Test
    public void headerUsesTheBucketItOpensEvenWithMoreStoriesInTheQueue() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        String bucket = "story-bucket-1";
        assertFalse(StoryPicturePrompt.headerPrompt(bucket));
        Object first = new Object();
        long now = SystemClock.uptimeMillis();
        StoryPicturePrompt.held(first, now + 198);
        StoryPicturePrompt.held(new Object(), now + 300);
        assertTrue("the native header opened the held story again", StoryPicturePrompt.headerPrompt(bucket));
        assertFalse(StoryPicturePrompt.headerPrompt("story-bucket-2"));
        assertTrue(StoryPicturePrompt.headerPrompt(bucket));
        StoryPicturePrompt.played(first);
        assertFalse(StoryPicturePrompt.headerPrompt(bucket));
        StoryPicturePrompt.held(first, now + 400);
        Settings.TAP_TO_PLAY_STORIES.save(false);
        assertFalse(StoryPicturePrompt.headerPrompt(bucket));
    }

    @Test
    public void playingAReopenedStoryOnAReplacementPlayerClearsItsPrompt() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        assertFalse(StoryPicturePrompt.headerPrompt(PAGE));
        StoryPicturePrompt.held(new Object(), SystemClock.uptimeMillis());
        assertTrue(StoryPicturePrompt.headerPrompt(PAGE));
        Object next = new Object();
        StoryPicturePrompt.held(next, SystemClock.uptimeMillis());
        StoryPicturePrompt.played(next);
        assertFalse(StoryPicturePrompt.headerPrompt(PAGE));
    }

    @Test
    public void aPageThatSkipsTheNativeHeaderShowsItsOwnMenuOnTheSecondTap() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        long now = SystemClock.uptimeMillis();
        MotionEvent first = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, 150, 200, 0);
        MotionEvent tap = MotionEvent.obtain(now + 500, now + 500, MotionEvent.ACTION_UP, 151, 204, 0);
        MotionEvent viewStory = MotionEvent.obtain(now + 900, now + 900, MotionEvent.ACTION_UP, 130, 600, 0);
        MotionEvent afterPlay = MotionEvent.obtain(now + 1200, now + 1200, MotionEvent.ACTION_UP, 150, 200, 0);
        int[] reads = { 0 };
        StoryPicturePrompt.Actions reentry = (target, key) -> {
            reads[0]++;
            return null;
        };
        Object player = new Object();
        boolean[] shown = { false };
        GestureDetector.OnGestureListener listener = new GestureDetector.SimpleOnGestureListener() {
            @Override public void onLongPress(MotionEvent event) {
                shown[0] = event == tap;
                StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", reentry);
            }
        };
        try {
            StoryPicturePrompt.tapped(listener, first);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", reentry));
            StoryPicturePrompt.tapFinished();
            StoryPicturePrompt.held(player, now + 200);
            assertFalse(shown[0]);
            StoryPicturePrompt.tapped(listener, tap);
            assertTrue(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo",
                    (target, key) -> target == listener && key == 61 ? listener : null));
            assertTrue(shown[0]);
            assertFalse("menu choices are separate from the original tap",
                    StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", reentry));
            assertEquals("menu reentry found a gesture", 0, reads[0]);
            GestureDetector.OnGestureListener choice = new GestureDetector.SimpleOnGestureListener();
            StoryPicturePrompt.tapFinished();
            StoryPicturePrompt.tapped(choice, viewStory);
            assertFalse("a new tap on View story should launch the viewer",
                    StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo",
                            (target, key) -> target == listener ? listener : null));
            StoryPicturePrompt.tapFinished();
            StoryPicturePrompt.played(player);
            StoryPicturePrompt.tapped(listener, afterPlay);
            shown[0] = false;
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo",
                    (target, key) -> listener));
            assertFalse("the menu reopened for a story that played", shown[0]);
        } finally {
            StoryPicturePrompt.tapFinished();
            first.recycle();
            viewStory.recycle();
            afterPlay.recycle();
            tap.recycle();
        }
    }

    @Test
    public void aHeldStoryNeverBorrowsAnotherTapOrSuppressesAPlainLaunch() {
        Settings.TAP_TO_PLAY_STORIES.save(true);
        StoryPicturePrompt.opened(PAGE);
        StoryPicturePrompt.held(new Object(), SystemClock.uptimeMillis());
        MotionEvent tap = MotionEvent.obtain(0, 0, MotionEvent.ACTION_UP, 1, 1, 0);
        GestureDetector.OnGestureListener listener = new GestureDetector.SimpleOnGestureListener() {
            @Override public void onLongPress(MotionEvent event) {
                throw new IllegalStateException("no menu here");
            }
        };
        try {
            assertTrue(StoryPicturePrompt.tapEnabled());
            StoryPicturePrompt.tapped(listener, tap);
            StoryPicturePrompt.tapFinished();
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo"));
            StoryPicturePrompt.tapped(listener, tap);
            int[] calls = { 0 };
            StoryPicturePrompt.Actions failing = (target, key) -> {
                calls[0]++;
                throw new IllegalStateException("lookup failed");
            };
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch("another", "timeline_profile_photo", failing));
            StoryPicturePrompt.tapped(listener, tap);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "search_nullstate", failing));
            assertEquals(0, calls[0]);
            StoryPicturePrompt.tapped(listener, tap);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", failing));
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", failing));
            assertEquals(1, calls[0]);
            StoryPicturePrompt.tapped(listener, tap);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", (target, key) -> null));
            StoryPicturePrompt.tapped(listener, tap);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo", (target, key) -> target));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse(StoryPicturePrompt.tapEnabled());
            StoryPicturePrompt.tapped(listener, tap);
            assertFalse(StoryPicturePrompt.beforeTimelineLaunch(PAGE, "timeline_profile_photo"));
        } finally {
            StoryPicturePrompt.tapFinished();
            tap.recycle();
        }
    }

    /** The rule Video stories wait for a tap runs, holding and playing a story the picture opened. */
    @Test
    public void videoStoriesWaitForATapTellsThePicture() {
        Object story = new Object();
        TapToPlay.origins = player -> player == story ? "fb_stories_video_view::fb_stories_tray" : "newsfeed";
        Settings.TAP_TO_PLAY_STORIES.save(true);
        StoryPicturePrompt.opened(PAGE);
        TapToPlayForTests.tapEnded(100);
        assertFalse("the tap that opened the story played it", TapToPlay.allowStart(story, Trigger.BY_AUTOPLAY));
        assertTrue("the held story will open again from its picture", StoryPicturePrompt.prompt(PAGE));
        SystemClock.sleep(2_000);
        TapToPlayForTests.tapEnded(10);
        assertTrue("a touch on the story didn't play it", TapToPlay.allowStart(story, Trigger.BY_AUTOPLAY));
        assertFalse("the story played and the picture still shows the prompt", StoryPicturePrompt.prompt(PAGE));
    }
}
