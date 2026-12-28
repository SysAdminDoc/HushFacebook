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

import android.app.Activity;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import com.facebook.stories.viewer.activity.StoryViewerActivity;
import com.facebook.stories.viewer.activity.StoryViewerDefaultNavBarActivity;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Fill the screen with reels (#453): right before Facebook sizes a player view, the hook is asked
 * whether to fill the container instead of fitting the video inside it. Once the switch is on, a
 * portrait video in a portrait container about the screen's size fills when that cuts off a quarter
 * of the picture or less, and so does a full-screen landscape video (#466). Feed-sized players,
 * landscape videos in a portrait player, square and 4:5 posts, Facebook's own
 * fill or keep-size modes, a paused Hushfacebook, settings that aren't ready and a switch that can't
 * be read all keep Facebook's fit.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelFillTest {
    /** A 19.5:9 phone, the reporter's shape. */
    private static final int SCREEN_WIDTH = 1440;
    private static final int SCREEN_HEIGHT = 3120;

    /** A 9:16 reel. */
    private static final double REEL = 9.0 / 16.0;

    /** Facebook's placement that keeps a video against the top of its container. */
    private static final int TOP = 7;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.FILL_REELS.resetToDefault();
        Settings.FILL_EVERY_REEL.resetToDefault();
        Settings.UNCROPPED_FEED_REELS.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void facebookFitsUntilTheSwitchIsOn() {
        assertFalse("the switch starts on", Settings.FILL_REELS.defaultValue);
        assertFalse("a reel filled with the switch off", ReelFillForTests.fillsAFullScreenReel());
        Settings.FILL_REELS.save(true);
        assertTrue("a full-screen reel still fit with the switch on", ReelFillForTests.fillsAFullScreenReel());
        Settings.FILL_REELS.save(false);
        assertFalse("turning the switch off kept filling", ReelFillForTests.fillsAFullScreenReel());
    }

    /** A 9:16 reel on the reporter's 19.5:9 screen fills, whether the bar sits at the top or the bottom. */
    @Test
    public void aNineBySixteenReelFillsATallScreen() {
        assertTrue("a reel in the whole screen didn't fill",
                ReelFill.worthFilling(REEL, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertTrue("a reel above a tab bar didn't fill",
                ReelFill.worthFilling(REEL, SCREEN_WIDTH, SCREEN_HEIGHT - 200, SCREEN_WIDTH, SCREEN_HEIGHT));
        // Taller than the container: filling cuts a little off the top and bottom instead of the sides.
        assertTrue("a reel narrower than its container didn't fill",
                ReelFill.worthFilling(0.42, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
    }

    /**
     * A landscape video in a landscape player about the size of the turned screen fills too (#466),
     * whichever way up the screen reports itself. A 4:3 one would lose too much, and a feed-sized
     * landscape player keeps the whole picture.
     */
    @Test
    public void aFullScreenLandscapeVideoFills() {
        double wide = 16.0 / 9.0;
        assertTrue("a full-screen landscape video didn't fill",
                ReelFill.worthFilling(wide, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH));
        assertTrue("a full-screen landscape video didn't fill while the screen reported itself upright",
                ReelFill.worthFilling(wide, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertTrue("a landscape video beside the navigation bar didn't fill",
                ReelFill.worthFilling(wide, SCREEN_HEIGHT - 150, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH));
        assertFalse("a 4:3 video filled the turned screen",
                ReelFill.worthFilling(4.0 / 3.0, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH));
        assertFalse("a feed-sized landscape player filled",
                ReelFill.worthFilling(wide, SCREEN_WIDTH, SCREEN_WIDTH * 9 / 16, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a portrait reel filled a landscape player",
                ReelFill.worthFilling(REEL, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH));
    }

    /**
     * An unfolded foldable's inner screen, about 5:6 upright (#571). A 9:16 reel there would lose about
     * a third of its width, more than {@link ReelFill#MOST_CUT}, so only Fill every reel fills it, and
     * only while Fill the screen with reels is on. What isn't a full-screen reel still keeps its picture.
     */
    @Test
    @Config(qualifiers = "w906dp-h1088dp-port-mdpi")
    public void fillEveryReelFillsAReelOnAFoldable() {
        assertFalse("Fill every reel starts on", Settings.FILL_EVERY_REEL.defaultValue);
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int width = screen.widthPixels;
        int height = screen.heightPixels;
        assertTrue("not a foldable's screen: " + width + "x" + height, width > 0.75 * height && width < height);
        Settings.FILL_REELS.save(true);
        assertFalse("a reel losing a third of its width filled without Fill every reel",
                ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));

        Settings.FILL_EVERY_REEL.save(true);
        assertTrue("Fill every reel left a foldable's reel fitted", ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
        assertTrue("Fill every reel left a reel above a tab bar fitted",
                ReelFill.fills(REEL, width, height - 120, ReelFill.FIT, 0));
        assertFalse("Fill every reel filled a square video", ReelFill.fills(1.0, width, height, ReelFill.FIT, 0));
        assertFalse("Fill every reel filled a landscape video in an upright player",
                ReelFill.fills(16.0 / 9.0, width, height, ReelFill.FIT, 0));
        assertFalse("Fill every reel filled a feed-sized player", ReelFill.fills(REEL, width, height / 2, ReelFill.FIT, 0));
        assertFalse("Fill every reel filled an endless aspect",
                ReelFill.fills(Double.POSITIVE_INFINITY, height, width, ReelFill.FIT, 0));

        Settings.FILL_REELS.save(false);
        assertFalse("Fill every reel filled with Fill the screen with reels off",
                ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
    }

    /**
     * A nearly square inner screen, like an unfolded HONOR Magic V5's 2172 by 2352 (#583). With the
     * status and tab bars taken off, the Reels container comes out a little wider than tall, and Fill
     * every reel still fills a reel there. A box much wider than that is a landscape player and keeps
     * the reel's whole picture.
     */
    @Test
    @Config(qualifiers = "w1086dp-h1176dp-port-mdpi")
    public void fillEveryReelFillsAReelOnANearlySquareScreen() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int width = screen.widthPixels;
        int height = screen.heightPixels;
        assertTrue("not a nearly square screen: " + width + "x" + height, width > 0.9 * height && width < height);
        int barsOff = height - 160;
        assertTrue("the container isn't wider than tall: " + width + "x" + barsOff, barsOff < width);
        Settings.FILL_REELS.save(true);
        assertFalse("a reel losing half its height filled without Fill every reel",
                ReelFill.fills(REEL, width, barsOff, ReelFill.FIT, 0));

        Settings.FILL_EVERY_REEL.save(true);
        assertTrue("Fill every reel left a reel fitted in a nearly square container",
                ReelFill.fills(REEL, width, barsOff, ReelFill.FIT, 0));
        assertTrue("Fill every reel left a reel fitted in the whole nearly square screen",
                ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
        assertFalse("Fill every reel filled a landscape player",
                ReelFill.fills(REEL, width, (int) (width / 1.3), ReelFill.FIT, 0));
        assertFalse("Fill every reel filled a feed-sized player", ReelFill.fills(REEL, width, height / 2, ReelFill.FIT, 0));
    }

    /**
     * A reel filling a container wider than its own shape comes out taller than the container, and
     * Facebook's placement for it, made for cutting the sides off, can leave it against the top or
     * the bottom (#654). The placement Facebook asks for right after such a fill comes back as the
     * middle, where a pinch scales from, and only once. A fill cutting the sides, Facebook's own fill
     * and a reel left fitted keep Facebook's placement.
     */
    @Test
    @Config(qualifiers = "w1086dp-h1176dp-port-mdpi")
    public void aReelFilledTallerThanItsContainerSitsInTheMiddle() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int width = screen.widthPixels;
        int height = screen.heightPixels;
        Settings.FILL_REELS.save(true);
        Settings.FILL_EVERY_REEL.save(true);
        assertTrue(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
        assertEquals("a reel filled taller than its container kept Facebook's placement at the top",
                ReelFill.CENTER, ReelFill.places(TOP));
        assertEquals("the middle outlived the fill it was for", TOP, ReelFill.places(TOP));

        double wider = 1.05 * width / height;
        assertTrue(ReelFill.fills(wider, width, height, ReelFill.FIT, 0));
        assertEquals("a fill cutting the sides lost Facebook's placement", TOP, ReelFill.places(TOP));

        assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FILL, 0));
        assertEquals("Facebook's own fill lost its placement", TOP, ReelFill.places(TOP));

        assertTrue(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
        Settings.FILL_REELS.save(false);
        assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
        assertEquals("a reel left fitted lost Facebook's placement", TOP, ReelFill.places(TOP));

        String centered = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(ReelFill.CENTERED + " 1")) centered = line;
        }
        assertNotNull("the centered reel wasn't counted once: " + HookStatus.report(), centered);
    }

    /**
     * Run Reels behind the tab bar (#793): with See-through bars or Rounded tab bar on and the tabs
     * at the bottom, a reel's row runs under the tab bar, and Facebook fits a 9:16 reel into that
     * taller row with a black band under it. The placement Facebook asks for right after that fit
     * comes back as the bottom edge, once, so the reel runs on behind the bar. A solid bar, tabs on
     * top, a 4:5 post, a feed-sized player and a reel that fills keep Facebook's placement.
     */
    @Test
    @Config(qualifiers = "w360dp-h780dp-port-xxhdpi")
    public void aFittedReelUnderASeeThroughTabBarSitsOnTheBottomEdge() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int width = screen.widthPixels;
        // The S22's Reels row with the pages running under the tab bar (ReelDetailsLift, 588).
        int height = screen.heightPixels - 99;
        TabBarScrollAway.forgetBuilt();
        try {
            assertFalse("the switch starts on", Settings.REELS_BEHIND_TAB_BAR.defaultValue);
            Settings.TRANSLUCENT_BARS.save(true);
            assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a reel moved with the switch off", TOP, ReelFill.places(TOP));

            Settings.REELS_BEHIND_TAB_BAR.save(true);
            assertFalse("a reel filled with only Run Reels behind the tab bar on",
                    ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a fitted reel under the see-through tab bar kept Facebook's top",
                    ReelFill.BOTTOM, ReelFill.places(TOP));
            assertEquals("the bottom edge outlived the fit it was for", TOP, ReelFill.places(TOP));

            Settings.TRANSLUCENT_BARS.save(false);
            Settings.ROUNDED_TAB_BAR.save(true);
            assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a fitted reel under the rounded tab bar kept Facebook's top",
                    ReelFill.BOTTOM, ReelFill.places(TOP));

            Settings.ROUNDED_TAB_BAR.save(false);
            assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a reel above a solid tab bar moved", TOP, ReelFill.places(TOP));

            Settings.TRANSLUCENT_BARS.save(true);
            Settings.TOP_TAB_BAR.save(true);
            assertFalse(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a reel moved with the tabs on top", TOP, ReelFill.places(TOP));
            Settings.TOP_TAB_BAR.resetToDefault();

            assertFalse(ReelFill.fills(0.8, width, height, ReelFill.FIT, 0));
            assertEquals("a 4:5 post moved to the bottom edge", TOP, ReelFill.places(TOP));
            assertFalse(ReelFill.fills(REEL, width, height / 2, ReelFill.FIT, 0));
            assertEquals("a feed-sized player moved to the bottom edge", TOP, ReelFill.places(TOP));

            Settings.FILL_REELS.save(true);
            assertTrue(ReelFill.fills(REEL, width, height, ReelFill.FIT, 0));
            assertEquals("a reel that fills moved to the bottom edge", TOP, ReelFill.places(TOP));
        } finally {
            Settings.REELS_BEHIND_TAB_BAR.resetToDefault();
            Settings.TRANSLUCENT_BARS.resetToDefault();
            Settings.ROUNDED_TAB_BAR.resetToDefault();
            Settings.TOP_TAB_BAR.resetToDefault();
            TabBarScrollAway.forgetBuilt();
        }

        String onBottom = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(ReelFill.ON_BOTTOM + " 2")) onBottom = line;
        }
        assertNotNull("the reels set on the bottom edge weren't counted: " + HookStatus.report(), onBottom);
    }

    /** What isn't a full-screen portrait reel keeps its whole picture. */
    @Test
    public void everythingElseKeepsItsWholePicture() {
        assertFalse("a 4:5 post filled the screen",
                ReelFill.worthFilling(0.8, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a square video filled the screen",
                ReelFill.worthFilling(1.0, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a landscape video filled the screen",
                ReelFill.worthFilling(16.0 / 9.0, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a feed-sized player filled",
                ReelFill.worthFilling(REEL, SCREEN_WIDTH, SCREEN_HEIGHT / 2, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a narrow player filled",
                ReelFill.worthFilling(REEL, SCREEN_WIDTH / 2, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("a landscape container filled",
                ReelFill.worthFilling(REEL, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH));
        assertFalse("a reel that already fits filled",
                ReelFill.worthFilling((double) SCREEN_WIDTH / SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("an unknown aspect filled", ReelFill.worthFilling(Double.NaN, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT));
        assertFalse("an empty container filled", ReelFill.worthFilling(REEL, 0, 0, SCREEN_WIDTH, SCREEN_HEIGHT));
    }

    /**
     * A video left fitted says why for Debug logging (#654): on a nearly square 1000 by 1100 screen, a
     * 9:16 reel in a 1000 by 1000 player would lose 44% (1 - 0.5625), past the 25% without Fill every
     * reel, and a sideways video in that upright player isn't a full-screen sideways one.
     */
    @Test
    public void aFittedVideoSaysWhy() {
        assertNull("a reel that fills said why it fit",
                ReelFill.whyFit(REEL, SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, false));
        assertEquals("filling would cut off 44%, more than 25% without Fill every reel",
                ReelFill.whyFit(REEL, 1000, 1000, 1000, 1100, false));
        assertNull("Fill every reel's reel said why it fit", ReelFill.whyFit(REEL, 1000, 1000, 1000, 1100, true));
        assertEquals("the player isn't a sideways box about the turned screen's size",
                ReelFill.whyFit(16.0 / 9.0, 1000, 1000, 1000, 1100, true));
        assertEquals("a square video keeps its whole picture", ReelFill.whyFit(1.0, 1000, 1000, 1000, 1100, true));
        assertEquals("the player isn't an upright box about the screen's size",
                ReelFill.whyFit(REEL, SCREEN_WIDTH, SCREEN_HEIGHT / 2, SCREEN_WIDTH, SCREEN_HEIGHT, true));
        assertEquals("the video already fits", ReelFill.whyFit((double) SCREEN_WIDTH / SCREEN_HEIGHT,
                SCREEN_WIDTH, SCREEN_HEIGHT, SCREEN_WIDTH, SCREEN_HEIGHT, true));
        assertEquals("the video has no shape yet", ReelFill.whyFit(Double.NaN, 1000, 1000, 1000, 1100, true));
        assertEquals("the player has no size yet", ReelFill.whyFit(REEL, 0, 0, 1000, 1100, true));
    }

    /** Each video shape and player size is told once, and only {@link ReelFill#MOST_TOLD} of them. */
    @Test
    public void eachFittedShapeIsToldOnce() {
        ReelFill.forgetToldForTests();
        try {
            assertTrue("the first fitted reel wasn't told", ReelFill.firstTold(REEL, 1000, 1000));
            assertFalse("the same reel and player were told twice", ReelFill.firstTold(REEL, 1000, 1000));
            assertTrue("another player size wasn't told", ReelFill.firstTold(REEL, 1000, 900));
            for (int i = 2; i < ReelFill.MOST_TOLD; i++) ReelFill.firstTold(REEL, 1000, 800 - i);
            assertFalse("more than " + ReelFill.MOST_TOLD + " were told", ReelFill.firstTold(REEL, 500, 500));
        } finally {
            ReelFill.forgetToldForTests();
        }
    }

    /** Only Facebook's fit mode turns into fill: its own fill and keep-size modes are left alone. */
    @Test
    public void onlyTheFitModeIsChanged() {
        Settings.FILL_REELS.save(true);
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double aspect = 1.1 * screen.widthPixels / screen.heightPixels;
        assertTrue(ReelFill.fills(aspect, screen.widthPixels, screen.heightPixels, ReelFill.FIT, 0));
        assertFalse("fill mode was answered", ReelFill.fills(aspect, screen.widthPixels, screen.heightPixels, ReelFill.FILL, 0));
        assertFalse("keep-size mode was answered", ReelFill.fills(aspect, screen.widthPixels, screen.heightPixels, 3, 0));
        assertNull("a mode left alone was counted", lineCounting(2));
    }

    @Test
    public void facebookFitsWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.FILL_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a reel filled while paused", ReelFillForTests.fillsAFullScreenReel());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("a reel filled before the settings were ready", ReelFillForTests.fillsAFullScreenReel()));
    }

    @Test
    public void eachFilledReelIsCounted() {
        Settings.FILL_REELS.save(true);
        ReelFillForTests.fillsAFullScreenReel();
        ReelFillForTests.fillsAFullScreenReel();
        String line = lineCounting(2);
        assertNotNull("no " + FamilyNames.REEL_DECLUTTER + " line: " + HookStatus.report(), line);
    }

    /** A switch that can't be read keeps Facebook's fit, and the report names the hook. */
    @Test
    public void aSwitchThatCantBeReadKeepsFacebooksFit() {
        SettingReadsForTests.breakReads(Settings.FILL_REELS);
        try {
            assertFalse(ReelFillForTests.fillsAFullScreenReel());
        } finally {
            SettingReadsForTests.mend(Settings.FILL_REELS);
        }
        String missing = HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString();
        assertTrue(missing, missing.contains("a working '" + ReelFill.HOOK + "' hook (it threw "
                + NullPointerException.class.getName() + ")"));
    }

    /**
     * A story's video keeps Facebook's fit (#563). The story viewer asks the same size helper as the
     * reel viewers, so Fill the screen with reels cut the sides off a Page's story sharing a 2:3 or
     * 3:4 video, and the top and bottom off one taller than the story's frame. The full reel opened
     * from a story plays in a screen of its own and still fills, and so does every reel once the story
     * viewer has closed.
     */
    @Test
    public void aStoryKeepsFacebooksFit() {
        Settings.FILL_REELS.save(true);
        LandscapeFill.Watcher screens = new LandscapeFill.Watcher();
        Activity home = Robolectric.buildActivity(Activity.class).setup().get();
        Activity viewer = Robolectric.buildActivity(StoryViewerActivity.class).setup().get();
        Activity barred = Robolectric.buildActivity(StoryViewerDefaultNavBarActivity.class).setup().get();
        Activity reel = Robolectric.buildActivity(Activity.class).setup().get();
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double frame = (double) screen.widthPixels / screen.heightPixels;
        try {
            screens.onActivityResumed(home);
            assertTrue("a reel on Home's screen stopped filling", ReelFillForTests.fillsAFullScreenReel());
            screens.onActivityPaused(home);

            screens.onActivityResumed(viewer);
            assertFalse("a story's wider video lost its sides", ReelFillForTests.fillsAFullScreenReel());
            assertFalse("a story's taller video lost its top and bottom",
                    ReelFill.fills(frame / 1.1, screen.widthPixels, screen.heightPixels, ReelFill.FIT, 0));
            screens.onActivityPaused(viewer);

            screens.onActivityResumed(reel);
            assertTrue("the full reel opened from a story kept its bars", ReelFillForTests.fillsAFullScreenReel());
            screens.onActivityPaused(reel);

            screens.onActivityResumed(barred);
            assertFalse("the story viewer with its own navigation bar filled", ReelFillForTests.fillsAFullScreenReel());
            screens.onActivityPaused(barred);

            screens.onActivityResumed(home);
            assertTrue("a reel stayed fitted after the story viewer closed", ReelFillForTests.fillsAFullScreenReel());
        } finally {
            screens.onActivityPaused(viewer);
            screens.onActivityPaused(barred);
        }
    }

    /**
     * A reel or video shared into a story plays in a player that asks the size helper to fill its
     * frame itself (#563 again, 0.28.0), so with Fill off a 2:3 to 4:5 one still lost its sides. With
     * Show feed reels uncropped on, a story's video Facebook fills fits inside its frame instead when
     * its shape is far from both the frame's and 9:16, in the story viewer only. A story made at 9:16,
     * or a little taller, keeps Facebook's fill, and so does everything with the switch off. With
     * Debug logging on, the story viewer's ask is logged with its mode, shapes and sizes.
     */
    @Test
    public void aSharedVideoInAStoryShowsWhole() {
        LandscapeFill.Watcher screens = new LandscapeFill.Watcher();
        Activity home = Robolectric.buildActivity(Activity.class).setup().get();
        Activity viewer = Robolectric.buildActivity(StoryViewerActivity.class).setup().get();
        int width = 1080;
        int height = 1920;
        try {
            screens.onActivityResumed(viewer);
            assertEquals("Facebook's fill changed with the switch off", 0,
                    ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FILL, 0));
            Settings.UNCROPPED_FEED_REELS.save(true);
            assertEquals("a 4:5 video lost its sides", ReelFill.FIT, ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FILL, 0));
            assertEquals("a 2:3 video lost its sides", ReelFill.FIT, ReelFill.sizeMode(2.0 / 3, width, height, ReelFill.FILL, 0));
            assertEquals("a 16:9 video lost its sides", ReelFill.FIT, ReelFill.sizeMode(16.0 / 9, width, height, ReelFill.FILL, 0));
            assertEquals("a video taller than the frame lost its top and bottom", ReelFill.FIT,
                    ReelFill.sizeMode(9.0 / 21, width, height, ReelFill.FILL, 0));
            assertNotNull("a video shown whole isn't counted", lineWith(ReelFill.STORY_WHOLE + " 4"));

            assertEquals("a 9:16 story lost Facebook's fill", 0, ReelFill.sizeMode(9.0 / 16, width, height, ReelFill.FILL, 0));
            assertEquals("a story a little taller than 9:16 lost Facebook's fill", 0,
                    ReelFill.sizeMode(9.0 / 18, width, height, ReelFill.FILL, 0));
            assertEquals("a 9:16 story filling a taller frame lost Facebook's fill", 0,
                    ReelFill.sizeMode(9.0 / 16, 1080, 2340, ReelFill.FILL, 0));
            assertEquals("a 4:5 video in a 4:5 frame changed", 0, ReelFill.sizeMode(4.0 / 5, 1080, 1350, ReelFill.FILL, 0));
            assertEquals("a fit Facebook asked for changed", 0, ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FIT, 0));
            assertEquals("a fill with the flag set changed", 0, ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FILL, 1));
            assertEquals("a video with no shape yet changed", 0, ReelFill.sizeMode(0, width, height, ReelFill.FILL, 0));
            assertEquals("a player with no size yet changed", 0, ReelFill.sizeMode(4.0 / 5, 0, 0, ReelFill.FILL, 0));

            BaseSettings.DEBUG.save(true);
            ReelFill.forgetToldForTests();
            ShadowLog.clear();
            ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FILL, 0);
            ReelFill.sizeMode(9.0 / 16, width, height, ReelFill.FILL, 0);
            assertTrue("the story viewer's ask wasn't logged with its mode, shapes and sizes",
                    logged("Story video: Facebook asked to fill a 0.8000 video in a 1080x1920 frame (0.5625), fitted inside instead"));
            assertTrue("a story left as it was wasn't logged",
                    logged("Story video: Facebook asked to fill a 0.5625 video in a 1080x1920 frame (0.5625), left as Facebook has it"));
            screens.onActivityPaused(viewer);

            screens.onActivityResumed(home);
            assertEquals("a video outside the story viewer changed", 0, ReelFill.sizeMode(4.0 / 5, width, height, ReelFill.FILL, 0));
        } finally {
            screens.onActivityPaused(viewer);
            BaseSettings.DEBUG.resetToDefault();
            ReelFill.forgetToldForTests();
        }
    }

    private static boolean logged(String message) {
        for (ShadowLog.LogItem line : ShadowLog.getLogs()) {
            if (line.msg != null && line.msg.contains(message)) return true;
        }
        return false;
    }

    private static String lineWith(String counted) {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(counted)) return line;
        }
        return null;
    }

    private static String lineCounting(int count) {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(ReelFill.FILLED + " " + count)) return line;
        }
        return null;
    }
}
