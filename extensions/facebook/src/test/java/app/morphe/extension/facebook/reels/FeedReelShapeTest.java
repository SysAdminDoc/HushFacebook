/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.res.Resources;
import android.util.DisplayMetrics;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;

/**
 * Show feed reels uncropped (#581): right before Facebook's feed reel frame helper returns, the hook
 * gets the frame's shape and the video's own. Once the switch is on, a 9:16 reel Facebook framed at
 * 4:5 gets a 9:16 frame, a reel taller than the screen's room gets the room's shape, and an unknown
 * shape keeps Facebook's. A switch that's off, a paused Hushfacebook, settings that aren't ready and a
 * switch that can't be read all keep Facebook's frame.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w411dp-h914dp-port-xxhdpi")
public class FeedReelShapeTest {
    /** A 9:16 reel. */
    private static final float REEL = 9f / 16f;

    /** The 4:5 frame the reporter's feed cut reels down to. */
    private static final float FOUR_BY_FIVE = 0.8f;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.UNCROPPED_FEED_REELS.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void facebooksFrameUntilTheSwitchIsOn() {
        assertFalse("the switch starts on", Settings.UNCROPPED_FEED_REELS.defaultValue);
        assertFalse("asked as each frame is shaped, so no restart", Settings.UNCROPPED_FEED_REELS.rebootApp);
        assertEquals("a reel was reshaped with the switch off", FOUR_BY_FIVE, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals("a 4:5 frame kept cutting a 9:16 reel with the switch on", REEL, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
        Settings.UNCROPPED_FEED_REELS.save(false);
        assertEquals("turning the switch off kept reshaping", FOUR_BY_FIVE, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
    }

    /** The frame takes the video's shape, but never taller than the screen's room for the feed. */
    @Test
    public void theFrameTakesTheVideosShapeWithinTheScreensRoom() {
        float width = 1080f;
        float room = 2100f;
        assertEquals("a 9:16 reel", REEL, FeedReelShape.whole(FOUR_BY_FIVE, REEL, width, room), 0f);
        assertEquals("a reel taller than the room", width / room, FeedReelShape.whole(FOUR_BY_FIVE, 0.4f, width, room), 1e-6f);
        assertEquals("a landscape video Facebook framed taller", 16f / 9f,
                FeedReelShape.whole(1f, 16f / 9f, width, room), 0f);
        assertEquals("a video already in its own frame", REEL, FeedReelShape.whole(REEL, REEL, width, room), 0f);
        assertEquals("an unknown video shape", FOUR_BY_FIVE, FeedReelShape.whole(FOUR_BY_FIVE, 0f, width, room), 0f);
        assertEquals("an endless video shape", FOUR_BY_FIVE, FeedReelShape.whole(FOUR_BY_FIVE, Float.NaN, width, room), 0f);
        assertEquals("an unknown frame", 0f, FeedReelShape.whole(0f, REEL, width, room), 0f);
        assertEquals("no room", FOUR_BY_FIVE, FeedReelShape.whole(FOUR_BY_FIVE, REEL, width, 0f), 0f);
    }

    /** On a 411 by 914 dp phone, the room under the status bar and the top bar fits a 9:16 reel whole. */
    @Test
    public void aPhoneScreenHasRoomForANineBySixteenReel() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals(REEL, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
        float tallest = FeedReelShape.shape(FOUR_BY_FIVE, 0.1f);
        assertTrue("a very tall video's frame went past the screen: " + tallest, tallest > 0.45f && tallest < REEL);
    }

    @Test
    public void facebooksFrameWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a reel was reshaped while paused", FOUR_BY_FIVE, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertEquals("a reel was reshaped before the settings were ready",
                FOUR_BY_FIVE, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f));
    }

    @Test
    public void eachReshapedFrameIsCounted() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        FeedReelShape.shape(FOUR_BY_FIVE, REEL);
        FeedReelShape.shape(FOUR_BY_FIVE, REEL);
        FeedReelShape.shape(REEL, REEL);
        String counted = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(FeedReelShape.SHOWN_WHOLE + " 2")) counted = line;
        }
        assertNotNull("no " + FamilyNames.REEL_DECLUTTER + " line counting 2: " + HookStatus.report(), counted);
    }

    /**
     * A tall video posted as a plain feed video (#581): Facebook's shape clamp widens it to a server
     * minimum and its frame sizer caps the frame below the video's height. With the switch on the
     * rich video component keeps the video's own shape after the clamp and the frame keeps the
     * video's height, both within the screen's room. Wide videos and frames that already fit keep
     * Facebook's answer.
     */
    @Test
    public void aTallFeedVideoKeepsItsShapeAndHeight() {
        assertEquals("a feed video was reshaped with the switch off", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
        assertEquals("a feed video's frame grew with the switch off", 1080, FeedReelShape.frameHeight(1080, 1920));
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals("the clamp kept widening a 9:16 video", REEL, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 1e-6d);
        assertEquals("the frame kept cutting a 9:16 video", 1920, FeedReelShape.frameHeight(1080, 1920));
        assertEquals("a wide video Facebook narrowed to 16:9 changed", 16d / 9d, FeedReelShape.videoShape(16d / 9d, 2.4d), 0d);
        assertEquals("a frame that fits the video changed", 1920, FeedReelShape.frameHeight(1920, 1920));
        Settings.UNCROPPED_FEED_REELS.save(false);
        assertEquals("turning the switch off kept reshaping", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
    }

    @Test
    public void theClampAndFrameStayWithinTheScreensRoom() {
        double width = 1080;
        double room = 2100;
        assertEquals("a 9:16 video", REEL, FeedReelShape.taller(FOUR_BY_FIVE, REEL, width, room), 1e-6d);
        assertEquals("a video taller than the room", width / room, FeedReelShape.taller(FOUR_BY_FIVE, 0.4d, width, room), 1e-9d);
        assertEquals("a room wider than Facebook's frame", FOUR_BY_FIVE, FeedReelShape.taller(FOUR_BY_FIVE, REEL, width, 900), 1e-6d);
        assertEquals("an unknown video shape", FOUR_BY_FIVE, FeedReelShape.taller(FOUR_BY_FIVE, 0d, width, room), 0d);
        assertEquals("an endless video shape", FOUR_BY_FIVE, FeedReelShape.taller(FOUR_BY_FIVE, Double.NaN, width, room), 0d);
        assertEquals("no room", FOUR_BY_FIVE, FeedReelShape.taller(FOUR_BY_FIVE, REEL, width, 0d), 0d);
        assertEquals("a frame up to the room", 2100, FeedReelShape.tallerFrame(1080, 3000, 2100f));
        assertEquals("a video of endless height", 2100, FeedReelShape.tallerFrame(1080, Integer.MAX_VALUE, 2100f));
        assertEquals("a frame already taller than the room", 2400, FeedReelShape.tallerFrame(2400, 3000, 2100f));
        assertEquals("an unknown frame", 0, FeedReelShape.tallerFrame(0, 1920, 2100f));
        assertEquals("no room", 1080, FeedReelShape.tallerFrame(1080, 1920, 0f));
    }

    /** On a 411 by 914 dp phone a 9:16 frame fits, and a much taller video stops at the room. */
    @Test
    public void aPhoneScreenHasRoomForANineBySixteenFeedVideo() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals(REEL, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 1e-6d);
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int nineBySixteen = Math.round(screen.widthPixels * 16f / 9f);
        assertEquals("a 9:16 frame was cut on a phone", nineBySixteen, FeedReelShape.frameHeight(screen.widthPixels, nineBySixteen));
        int tallest = FeedReelShape.frameHeight(screen.widthPixels, screen.heightPixels * 3);
        assertTrue("a very tall video's frame went past the screen: " + tallest,
                tallest > nineBySixteen && tallest < screen.heightPixels);
    }

    @Test
    public void facebooksFeedVideoWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a feed video was reshaped while paused", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
        assertEquals("a feed video's frame grew while paused", 1080, FeedReelShape.frameHeight(1080, 1920));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertEquals("a feed video was reshaped before the settings were ready",
                    FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
            assertEquals("a feed video's frame grew before the settings were ready",
                    1080, FeedReelShape.frameHeight(1080, 1920));
        });
    }

    @Test
    public void eachKeptFeedVideoIsCounted() {
        Settings.UNCROPPED_FEED_REELS.save(true);
        FeedReelShape.videoShape(FOUR_BY_FIVE, REEL);
        FeedReelShape.videoShape(REEL, REEL);
        FeedReelShape.frameHeight(1080, 1920);
        FeedReelShape.frameHeight(1080, 1920);
        FeedReelShape.frameHeight(1920, 1920);
        String counted = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(FeedReelShape.VIDEO_KEPT + " 1")
                    && line.contains(FeedReelShape.FRAME_KEPT + " 2")) counted = line;
        }
        assertNotNull("no " + FamilyNames.REEL_DECLUTTER + " line counting both: " + HookStatus.report(), counted);
    }

    @Test
    public void aSwitchThatCantBeReadKeepsFacebooksFeedVideo() {
        SettingReadsForTests.breakReads(Settings.UNCROPPED_FEED_REELS);
        try {
            assertEquals(FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
            assertEquals(1080, FeedReelShape.frameHeight(1080, 1920));
        } finally {
            SettingReadsForTests.mend(Settings.UNCROPPED_FEED_REELS);
        }
        String missing = HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString();
        assertTrue(missing, missing.contains("a working '" + FeedReelShape.VIDEO_HOOK + "' hook"));
        assertTrue(missing, missing.contains("a working '" + FeedReelShape.FRAME_HOOK + "' hook"));
    }

    /**
     * The rich video component (#581, still cut down on 0.27.0): its clamp was handed a shape Facebook
     * had already settled at 4:5 for a 9:16 video, so the answer and the value matched. Given the
     * media's own shape after the clamp, the frame takes it, within the screen's room, and counts it.
     */
    @Test
    public void aFeedVideoAlreadySettledAtFourByFiveTakesTheMediasShape() {
        assertEquals("a feed video was reshaped with the switch off", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals("a 4:5 answer kept cutting a 9:16 video", REEL, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 1e-6d);
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double shown = FeedReelShape.videoShape(FOUR_BY_FIVE, 0.2d);
        assertTrue("a very tall video went past the screen's room: " + shown,
                shown > 0.2d && shown < FOUR_BY_FIVE && shown > (double) screen.widthPixels / screen.heightPixels);
        assertEquals("a wide video changed", 16d / 9d, FeedReelShape.videoShape(16d / 9d, 2.4d), 0d);
        assertEquals("a video with no shape changed", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, 0d), 0d);
        assertEquals("a video in its own frame changed", REEL, FeedReelShape.videoShape(REEL, REEL), 0d);
        String counted = null;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(FeedReelShape.VIDEO_KEPT + " 2")) counted = line;
        }
        assertNotNull("no " + FamilyNames.REEL_DECLUTTER + " line counting both: " + HookStatus.report(), counted);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a feed video was reshaped while paused", FOUR_BY_FIVE, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 0d);
    }

    /**
     * Facebook's shape clamp is shared by every screen that sizes a video through its feed video
     * sizer, the viewer a feed reel opens in among them (#688). A hook in it filled that viewer and
     * then shrank the reel to fit, so the extension keeps no hook there: the feed's own render hands
     * each clamp answer it takes to {@link FeedReelShape#videoShape} instead, which keeps a 9:16
     * video whole when Facebook clamped it to 4:5.
     */
    @Test
    public void theSharedShapeClampHasNoHook() {
        for (java.lang.reflect.Method method : FeedReelShape.class.getDeclaredMethods()) {
            assertFalse("the shared shape clamp still has a hook: " + method, method.getName().equals("clamp"));
        }
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals("the feed's render kept a 9:16 video clamped to 4:5", REEL, FeedReelShape.videoShape(FOUR_BY_FIVE, REEL), 1e-6d);
    }

    /** A switch that can't be read keeps Facebook's frame, and the report names the hook. */
    @Test
    public void aSwitchThatCantBeReadKeepsFacebooksFrame() {
        SettingReadsForTests.breakReads(Settings.UNCROPPED_FEED_REELS);
        try {
            assertEquals(FOUR_BY_FIVE, FeedReelShape.shape(FOUR_BY_FIVE, REEL), 0f);
        } finally {
            SettingReadsForTests.mend(Settings.UNCROPPED_FEED_REELS);
        }
        String missing = HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString();
        assertTrue(missing, missing.contains("a working '" + FeedReelShape.HOOK + "' hook (it threw "
                + NullPointerException.class.getName() + ")"));
    }
}
