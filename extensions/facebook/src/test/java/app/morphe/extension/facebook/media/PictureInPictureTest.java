/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.widget.FrameLayout;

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
 * Picture-in-picture: with the switch on, the Reels viewer's gate says yes on Android 12 or later,
 * and ReelsPipUtil's check says yes there where the phone has the feature. Both count it. Off, the
 * check says no, even to the window Facebook turns on by itself. Paused, on Android 11, without the
 * feature or with no activity, Facebook's own code decides.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PictureInPictureTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        // The patch is in Morphe Manager's default selection with its switch off; these tests run with it on.
        Settings.PICTURE_IN_PICTURE.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.PICTURE_IN_PICTURE.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void ordinaryFeedAndStoryVideosCanFloatWithoutAReelOpeningFirst() {
        int prior = PictureInPicture.apiLevel;
        try {
            PictureInPicture.apiLevel = Build.VERSION_CODES.S;
            for (String origin : new String[]{"newsfeed::feed_story", "group", "fb_stories_video_view",
                    "newsfeed::fb_stories_video_view", "fb_stories::fb_stories_viewer"}) {
                assertTrue(origin, PictureInPicture.inlineCandidate(origin, true, false, true));
                assertFalse("ad, GIF or audio", PictureInPicture.inlineCandidate(origin, false, false, true));
                assertFalse("live", PictureInPicture.inlineCandidate(origin, true, true, true));
                assertFalse("paused", PictureInPicture.inlineCandidate(origin, true, false, false));
            }
            for (String other : new String[]{null, "", "newsfeed::fb_shorts_viewer", "profile::fb_shorts_profile_viewer",
                    "background_playback", "newsfeed::live_ring", "fb_stories::fb_stories_ads",
                    "fb_stories::fb_stories_tray", "fb_stories::live_ring", "fb_stories::fb_shorts_viewer",
                    "newsfeed::fb_shorts_native_in_feed_unit", "search", "unknown"}) {
                assertFalse(other, PictureInPicture.inlineCandidate(other, true, false, true));
            }
            Settings.PICTURE_IN_PICTURE_FROM_MENU.save(true);
            assertFalse(PictureInPicture.inlineCandidate("newsfeed", true, false, true));
            Settings.PICTURE_IN_PICTURE_FROM_MENU.save(false);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse(PictureInPicture.inlineCandidate("newsfeed", true, false, true));
            PauseForTests.resume();
            PictureInPicture.apiLevel = Build.VERSION_CODES.R;
            assertFalse(PictureInPicture.inlineCandidate("newsfeed", true, false, true));
            PictureInPicture.apiLevel = Build.VERSION_CODES.S;
            Settings.PICTURE_IN_PICTURE.save(false);
            assertFalse(PictureInPicture.inlineCandidate("newsfeed", true, false, true));
        } finally {
            Settings.PICTURE_IN_PICTURE_FROM_MENU.resetToDefault();
            PictureInPicture.apiLevel = prior;
        }
    }

    @Test
    public void onlyAnOpenedStoryGetsAWindowWhenItWasStartedFromTheTray() {
        int prior = PictureInPicture.apiLevel;
        try {
            PictureInPicture.apiLevel = Build.VERSION_CODES.S;
            for (String from : new String[]{"fb_stories", "fb_stories::search", "fb_stories::search_result", "search::fb_stories",
                    "fb_stories::fb_stories", "fb_stories_video_view::fb_stories_tray",
                    "newsfeed::fb_stories_viewer", "fb_stories_video_view::fb_stories_viewer"}) {
                assertTrue(from, PictureInPicture.inlineCandidate(from, true, false, true));
            }
            assertFalse(PictureInPicture.storyScreen("com.facebook.katana.LoginActivity"));
            assertTrue(PictureInPicture.storyScreen("com.facebook.stories.viewer.activity.StoryViewerActivity"));
            assertTrue(PictureInPicture.storyFrame(1080, 1080, 1080));
            assertTrue(PictureInPicture.storyFrame(1079, 1080, 680));
            assertFalse("Home preview", PictureInPicture.storyFrame(1080, 1080, 312));
            assertFalse("still swiping", PictureInPicture.storyFrame(550, 1080, 550));
            assertFalse("has not loaded", PictureInPicture.storyFrame(0, 0, 0));
        } finally {
            PictureInPicture.apiLevel = prior;
        }
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PICTURE_IN_PICTURE + ":")) return line;
        }
        return null;
    }

    @Test
    public void onBothSayYesWhereThePhoneHasTheFeature() {
        assertFalse("the switch starts off", Settings.PICTURE_IN_PICTURE.defaultValue);
        assertTrue(PictureInPictureForTests.allowsWithTheFeature());
        assertTrue(PictureInPictureForTests.allows(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, true));
        assertTrue(PictureInPictureForTests.surfaceAllows());
        assertEquals(FamilyNames.PICTURE_IN_PICTURE + ": invoked 3, 2 found, 0 missing. Counted: "
                + PictureInPicture.ALLOWED + " 2, " + PictureInPicture.SURFACE + " 1", statusLine());
    }

    @Test
    public void withoutTheFeatureOrBeforeAndroid12FacebookDecides() {
        assertFalse("a phone without the feature got a yes", PictureInPictureForTests.allows(Build.VERSION_CODES.S, false));
        assertFalse("Android 11 got a yes", PictureInPictureForTests.allows(Build.VERSION_CODES.R, true));
        assertFalse("Android 11's gate said yes", PictureInPictureForTests.surfaceAllows(Build.VERSION_CODES.R));
        assertFalse("no activity got a yes", PictureInPicture.allowed(null));
    }

    @Test
    public void offOrPausedFacebookDecides() {
        Settings.PICTURE_IN_PICTURE.save(false);
        assertFalse(PictureInPictureForTests.allowsWithTheFeature());
        assertFalse(PictureInPictureForTests.surfaceAllows());
        Settings.PICTURE_IN_PICTURE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " said yes", PictureInPictureForTests.allowsWithTheFeature());
            assertFalse("a Hushfacebook paused by " + reason + " let the gate say yes", PictureInPictureForTests.surfaceAllows());
            PauseForTests.resume();
        }
    }

    /** #252, #256: Facebook turns its own window on for some accounts, and the switch off keeps it off. */
    @Test
    public void offTheCheckSaysNoToFacebooksOwnWindow() {
        assertFalse("the switch on refused the window", PictureInPicture.refused());
        Settings.PICTURE_IN_PICTURE.save(false);
        assertTrue("the switch off left Facebook's own window on", PictureInPicture.refused());
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " refused Facebook's window", PictureInPicture.refused());
            PauseForTests.resume();
        }
        String line = statusLine();
        assertTrue("the refusal wasn't counted: " + line, line != null && line.contains(PictureInPicture.REFUSED + " 1"));
    }

    /** #715: a reel the Reels viewer has no data for, like one shared in a group, is armed by the video id its step was asked for. */
    @Test
    public void aReelWithNoDataIsArmedByTheVideoIdTheStepWasAskedFor() {
        assertEquals("a reel with no data wasn't armed by its id", "2041", PictureInPictureForTests.armingVideo("2041", null));
        assertEquals("Facebook's own read changed", "1960", PictureInPictureForTests.armingVideo("2041", "1960"));
        assertNull("no id asked for armed something", PictureInPictureForTests.armingVideo(null, null));
        assertNull("an empty id armed something", PictureInPictureForTests.armingVideo("", null));
        int was = PictureInPicture.apiLevel;
        PictureInPicture.apiLevel = Build.VERSION_CODES.S;
        try {
            PictureInPicture.armingFor("2041");
            assertEquals("2041", PictureInPicture.armingVideo(null));
            assertNull("the id asked for was used twice", PictureInPicture.armingVideo(null));
        } finally {
            PictureInPicture.apiLevel = was;
        }
        String line = statusLine();
        assertTrue("the arming wasn't counted twice: " + line, line != null && line.contains(PictureInPicture.NO_REEL_DATA + " 2"));
    }

    @Test
    public void offPausedOrBeforeAndroid12AReelWithNoDataStaysFacebooks() {
        assertNull("Android 11 armed a reel with no data", PictureInPictureForTests.armingVideo(Build.VERSION_CODES.R, "2041", null));
        Settings.PICTURE_IN_PICTURE.save(false);
        assertNull("the switch off armed a reel with no data", PictureInPictureForTests.armingVideo("2041", null));
        Settings.PICTURE_IN_PICTURE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertNull("a Hushfacebook paused by " + reason + " armed a reel with no data",
                    PictureInPictureForTests.armingVideo("2041", null));
            PauseForTests.resume();
        }
    }

    @Test
    public void onTheWatchViewerFlagOpensAndCountsOnlyAFlip() {
        assertTrue("a no stayed a no with the switch on", PictureInPictureForTests.immersiveAllows());
        assertTrue("a yes turned into a no", PictureInPictureForTests.immersiveAllows(Build.VERSION_CODES.S, true));
        assertEquals(FamilyNames.PICTURE_IN_PICTURE + ": invoked 2, 1 found, 0 missing. Counted: "
                + PictureInPicture.IMMERSIVE + " 1", statusLine());
    }

    @Test
    public void offPausedOrBeforeAndroid12TheWatchViewerFlagIsFacebooks() {
        assertFalse("Android 11 changed a no", PictureInPictureForTests.immersiveAllows(Build.VERSION_CODES.R, false));
        assertTrue("Android 11 changed a yes", PictureInPictureForTests.immersiveAllows(Build.VERSION_CODES.R, true));
        Settings.PICTURE_IN_PICTURE.save(false);
        assertFalse("the switch off changed a no", PictureInPictureForTests.immersiveAllows());
        assertTrue("the switch off changed a yes", PictureInPictureForTests.immersiveAllows(Build.VERSION_CODES.S, true));
        Settings.PICTURE_IN_PICTURE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " changed a no", PictureInPictureForTests.immersiveAllows());
            assertTrue("a Hushfacebook paused by " + reason + " changed a yes",
                    PictureInPictureForTests.immersiveAllows(Build.VERSION_CODES.S, true));
            PauseForTests.resume();
        }
        String line = statusLine();
        assertFalse("a flag left alone was counted", line != null && line.contains(PictureInPicture.IMMERSIVE));
    }

    @Test
    public void onTheVideoTabsGateAndFlagOpenAndCountOnlyAFlip() {
        assertTrue("the gate's no stayed a no with the switch on", PictureInPictureForTests.homeGateAllows());
        assertTrue("the gate's yes turned into a no", PictureInPictureForTests.homeGateAllows(Build.VERSION_CODES.S, true));
        assertTrue("the flag's no stayed a no with the switch on", PictureInPictureForTests.homeFlagAllows());
        assertTrue("the flag's yes turned into a no", PictureInPictureForTests.homeFlagAllows(Build.VERSION_CODES.S, true));
        assertEquals(FamilyNames.PICTURE_IN_PICTURE + ": invoked 4, 2 found, 0 missing. Counted: "
                + PictureInPicture.HOME_GATE + " 1, " + PictureInPicture.HOME_FLAG + " 1", statusLine());
    }

    @Test
    public void offPausedOrBeforeAndroid12TheVideoTabsAnswersAreFacebooks() {
        for (boolean answer : new boolean[] {false, true}) {
            assertEquals("Android 11 changed the gate's answer", answer,
                    PictureInPictureForTests.homeGateAllows(Build.VERSION_CODES.R, answer));
            assertEquals("Android 11 changed the flag's answer", answer,
                    PictureInPictureForTests.homeFlagAllows(Build.VERSION_CODES.R, answer));
            Settings.PICTURE_IN_PICTURE.save(false);
            assertEquals("the switch off changed the gate's answer", answer,
                    PictureInPictureForTests.homeGateAllows(Build.VERSION_CODES.S, answer));
            assertEquals("the switch off changed the flag's answer", answer,
                    PictureInPictureForTests.homeFlagAllows(Build.VERSION_CODES.S, answer));
            Settings.PICTURE_IN_PICTURE.save(true);
            for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                    HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
                PauseForTests.pause(reason);
                assertEquals("a Hushfacebook paused by " + reason + " changed the gate's answer", answer,
                        PictureInPictureForTests.homeGateAllows(Build.VERSION_CODES.S, answer));
                assertEquals("a Hushfacebook paused by " + reason + " changed the flag's answer", answer,
                        PictureInPictureForTests.homeFlagAllows(Build.VERSION_CODES.S, answer));
                PauseForTests.resume();
            }
        }
        String line = statusLine();
        assertFalse("an answer left alone was counted", line != null
                && (line.contains(PictureInPicture.HOME_GATE) || line.contains(PictureInPicture.HOME_FLAG)));
    }

    /** A screen like the reel viewer's: a view shown, one hidden, one invisible, and the spot for a view never built. */
    private static FrameLayout screen() {
        Context context = RuntimeEnvironment.getApplication();
        FrameLayout screen = new FrameLayout(context);
        View hidden = new View(context);
        hidden.setVisibility(View.GONE);
        View invisible = new View(context);
        invisible.setVisibility(View.INVISIBLE);
        screen.addView(new View(context));
        screen.addView(hidden);
        screen.addView(invisible);
        screen.addView(new ViewStub(context, android.R.layout.simple_list_item_1));
        return screen;
    }

    private static View[] children(ViewGroup screen) {
        View[] children = new View[screen.getChildCount()];
        for (int at = 0; at < children.length; at++) children[at] = screen.getChildAt(at);
        return children;
    }

    private static void assertAsBefore(FrameLayout screen) {
        assertEquals("a view was built or lost", 4, screen.getChildCount());
        assertEquals("the shown view", View.VISIBLE, screen.getChildAt(0).getVisibility());
        assertEquals("the hidden view", View.GONE, screen.getChildAt(1).getVisibility());
        assertEquals("the invisible view", View.INVISIBLE, screen.getChildAt(2).getVisibility());
        assertTrue("the spot was built", screen.getChildAt(3) instanceof ViewStub);
        assertEquals("the spot", View.GONE, screen.getChildAt(3).getVisibility());
    }

    /** #126: back from the window, Facebook showed every view of the screen and built the reel viewer's unbuilt ones. */
    @Test
    public void onTheScreenComesBackFromTheWindowAsItWas() {
        FrameLayout screen = screen();
        PictureInPictureForTests.throughTheWindow(Build.VERSION_CODES.S, 1, children(screen));
        assertAsBefore(screen);
        assertEquals(FamilyNames.PICTURE_IN_PICTURE + ": invoked 8, 2 found, 0 missing. Counted: "
                + PictureInPicture.AS_BEFORE + " 3", statusLine());
    }

    @Test
    public void aViewerOpenedTwiceOnTheWayInKeepsHowTheScreenFirstShowed() {
        FrameLayout screen = screen();
        PictureInPictureForTests.throughTheWindow(Build.VERSION_CODES.UPSIDE_DOWN_CAKE, 2, children(screen));
        assertAsBefore(screen);
    }

    @Test
    public void aViewTheViewerDidntHideIsShownButASpotStaysUnbuilt() {
        FrameLayout screen = screen();
        PictureInPictureForTests.throughTheWindow(Build.VERSION_CODES.S, 0, children(screen));
        assertEquals("a view was built or lost", 4, screen.getChildCount());
        for (int at = 0; at < 3; at++) assertEquals("view " + at, View.VISIBLE, screen.getChildAt(at).getVisibility());
        assertTrue("the spot was built", screen.getChildAt(3) instanceof ViewStub);
    }

    @Test
    public void offPausedOrBeforeAndroid12FacebookShowsEveryViewAndBuildsTheSpot() {
        assertFacebooksWayBack(Build.VERSION_CODES.R);
        Settings.PICTURE_IN_PICTURE.save(false);
        assertFacebooksWayBack(Build.VERSION_CODES.S);
        Settings.PICTURE_IN_PICTURE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFacebooksWayBack(Build.VERSION_CODES.S);
            PauseForTests.resume();
        }
        String line = statusLine();
        assertFalse("a view left to Facebook was counted", line != null && line.contains(PictureInPicture.AS_BEFORE));
    }

    private static void assertFacebooksWayBack(int apiLevel) {
        FrameLayout screen = screen();
        PictureInPictureForTests.throughTheWindow(apiLevel, 1, children(screen));
        for (int at = 0; at < screen.getChildCount(); at++) {
            assertEquals("view " + at + " on " + apiLevel, View.VISIBLE, screen.getChildAt(at).getVisibility());
        }
        assertFalse("the spot stayed unbuilt on " + apiLevel, screen.getChildAt(3) instanceof ViewStub);
    }
}
