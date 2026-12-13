/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.res.Resources;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.time.Duration;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;
import app.morphe.extension.shared.settings.BaseSettings;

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

    /**
     * The debug lines give each shape to four places (#581): the exported report blanks a long run
     * of digits as an id, so a reporter's first layout read "video 0.[id omitted]" and its shape was
     * lost, while the 9:16 one a few seconds later read 0.5625.
     */
    @Test
    public void theDebugLinesGiveShapesAReportKeeps() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            Settings.UNCROPPED_FEED_REELS.save(true);
            FeedReelShape.videoShape(FOUR_BY_FIVE, 11d / 14d - 0.2d);
            FeedReelShape.shape(FOUR_BY_FIVE, 11f / 21f);
            boolean video = false;
            boolean reel = false;
            for (ShadowLog.LogItem line : ShadowLog.getLogs()) {
                if (line.msg == null || !line.msg.contains("Feed ")) continue;
                assertFalse("a shape went out as a long run of digits: " + line.msg, line.msg.matches(".*\\d{6,}.*"));
                video |= line.msg.contains("Feed video: Facebook 0.8000, video 0.5857, shown 0.5857");
                reel |= line.msg.contains("Feed reel frame: Facebook 0.8000, video 0.5238, shown ");
            }
            assertTrue("the feed video's line is missing its shapes", video);
            assertTrue("the feed reel's line is missing its shapes", reel);
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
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

    /**
     * A reel opened from the feed (#688): on the S22 Facebook fits a 1920-pixel video in the middle of
     * a 2147-pixel page, 113 pixels down, and the status bar covers 75 of those. The video moves down
     * by half of that, so the black above and below it come out even. A video Facebook didn't center,
     * one nothing covers and a size that's unknown stay where Facebook put them, and a video with
     * little black around it goes no lower than the page's bottom.
     */
    @Test
    public void aCenteredVideoMovesDownByHalfOfWhatTheStatusBarCovers() {
        assertEquals("the S22's opened reel", 150.5f, FeedReelShape.evened(113f, 1920, 2147, 75), 0f);
        assertEquals("a video nothing covers moved", 113f, FeedReelShape.evened(113f, 1920, 2147, 0), 0f);
        assertEquals("a video that fills its page moved", 0f, FeedReelShape.evened(0f, 2147, 2147, 75), 0f);
        assertEquals("a video Facebook didn't center moved", 40f, FeedReelShape.evened(40f, 1920, 2147, 75), 0f);
        assertEquals("a video moved past its page's bottom", 47f, FeedReelShape.evened(23.5f, 2100, 2147, 75), 0f);
        assertEquals("a video of unknown height moved", 113f, FeedReelShape.evened(113f, 0, 2147, 75), 0f);
        assertEquals("a video in a page of unknown height moved", 113f, FeedReelShape.evened(113f, 1920, 0, 75), 0f);
    }

    /**
     * What the status bar covers is read from the viewer's pager, not from where a page sits right
     * now: a page laid out ahead or halfway through a swipe counts as the page at rest does. A pager
     * that starts below the status bar, the way the Reels tab's does, has nothing covered, and so do a
     * feed row shorter than its list, a small player and a player in no list.
     */
    @Test
    public void theStatusBarCoversTheTopOfAViewersPage() {
        int height = Resources.getSystem().getDisplayMetrics().heightPixels - 100;
        View video = viewer(0, 0, height, 0);
        int pagerTop = topInWindow((View) video.getParent().getParent().getParent());
        assertEquals("the page on screen", 75, FeedReelShape.coveredAbove(video, pagerTop + 75));
        assertEquals("no status bar", 0, FeedReelShape.coveredAbove(video, 0));
        assertEquals("a page laid out ahead", 75, coveredAbove(viewer(0, height, height, 0), 75));
        assertEquals("a page halfway through a swipe", 75, coveredAbove(viewer(0, -500, height, 0), 75));
        assertEquals("a player 30 down its page", 45, coveredAbove(viewer(0, 0, height + 30, 30), 75));
        assertEquals("a pager below the status bar", 0, coveredAbove(viewer(75, 0, height, 0), 75));
        assertEquals("a feed row shorter than its list", 0, coveredAbove(viewer(0, 0, height - 400, 0), 75));

        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        FrameLayout small = new FrameLayout(activity);
        put(root, small, 0, 1080, 1350);
        View inSmall = new View(activity);
        put(small, inSmall, 0, 1080, 600);
        FrameLayout loose = new FrameLayout(activity);
        put(root, loose, 0, Resources.getSystem().getDisplayMetrics().widthPixels, height);
        View inLoose = new View(activity);
        put(loose, inLoose, 0, 1080, 1920);
        activity.setContentView(root);
        layOut(activity);
        assertEquals("a small player", 0, coveredAbove(inSmall, 75));
        assertEquals("a player in no list", 0, coveredAbove(inLoose, 75));
    }

    /** The viewer hook keeps Facebook's distance with the switch off and for a player it can't place. */
    @Test
    public void theViewerHookKeepsFacebooksDistanceWhenItCantPlaceThePlayer() {
        View video = viewer(0, 0, Resources.getSystem().getDisplayMetrics().heightPixels - 100, 0);
        assertEquals("moved with the switch off", 113f, FeedReelShape.viewerTop(video, 113f, 1920), 0f);
        Settings.UNCROPPED_FEED_REELS.save(true);
        assertEquals("moved with no player", 113f, FeedReelShape.viewerTop(null, 113f, 1920), 0f);
        assertEquals("moved a player in no window", 113f,
                FeedReelShape.viewerTop(new View(video.getContext()), 113f, 1920), 0f);
        assertEquals("moved a video of unknown height", 113f, FeedReelShape.viewerTop(video, 113f, 0), 0f);
    }

    /** {@link FeedReelShape#coveredAbove} with the status bar {@code shown} pixels below the window's top. */
    private static int coveredAbove(View video, int shown) {
        View pager = (View) video.getParent().getParent().getParent();
        return FeedReelShape.coveredAbove(video, topInWindow(pager) - pager.getTop() + shown);
    }

    /**
     * A viewer whose pager sits {@code pagerTop} down the window and as tall as the screen less 100
     * pixels, with a page {@code pageTop} down the pager and {@code pageHeight} high, holding a player
     * {@code playerTop} down the page that fills the rest of it, with a 1920-pixel video in it.
     */
    private static View viewer(int pagerTop, int pageTop, int pageHeight, int playerTop) {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        int width = screen.widthPixels;
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        RecyclerView pager = new RecyclerView(activity, true);
        put(root, pager, pagerTop, width, screen.heightPixels - 100);
        FrameLayout page = new FrameLayout(activity);
        put(pager, page, pageTop, width, pageHeight);
        FrameLayout player = new FrameLayout(activity);
        put(page, player, playerTop, width, pageHeight - playerTop);
        View video = new View(activity);
        put(player, video, 113, width, 1920);
        activity.setContentView(root);
        layOut(activity);
        return video;
    }

    private static void put(ViewGroup parent, View child, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.LEFT | Gravity.TOP);
        params.topMargin = top;
        parent.addView(child, params);
    }

    private static void layOut(Activity activity) {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }

    private static int topInWindow(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1];
    }
}
