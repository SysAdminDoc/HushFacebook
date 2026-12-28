/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;
import org.robolectric.shadows.ShadowSystemClock;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.facebook.comments.OpenSheets;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Keep the progress bar: with the switch on, the Reels viewer's bar is kept full size each time
 * Facebook would shrink it, and a full-screen video's fade timer isn't set, each counted. Off,
 * paused, or before the settings are ready, both answer no, so Facebook shrinks the bar and fades
 * the controls as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProgressBarTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.TAP_TO_PLAY.resetToDefault();
        ProgressBar.footerLiftForTests = null;
        ProgressBar.updateAgainForTests = null;
        ProgressBar.endScrollForTests = null;
        ProgressBar.handOverAgainForTests = null;
        ProgressBar.liveRewoundForTests = null;
        ProgressBar.liveStreamForTests = null;
        ProgressBar.forgetWatchesForTests();
        ProgressBar.forgetFootersForTests();
        ProgressBar.forgetHandOversForTests();
        ProgressBar.forgetLiveSeeksForTests();
        ProgressBar.forgetSheetsForTests();
        ReelBarRedraw.forgetForTests();
        OpenSheets.reset();
        BackgroundPlayForTests.forget();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PROGRESS_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void onTheBarAndTheControlsAreKeptEachTimeAndCounted() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        // A reel's controls hide, then it plays on: Facebook shrinks the bar twice.
        assertTrue("the reel's bar shrank with the switch on", ProgressBar.keepsReelBar());
        assertTrue("the reel's bar shrank with the switch on", ProgressBar.keepsReelBar());
        // A full-screen video's controls show once and are touched once.
        assertTrue("a fade timer was set with the switch on", ProgressBar.keepsControls());
        assertTrue("a fade timer was set with the switch on", ProgressBar.keepsControls());
        assertTrue("a fade timer was set with the switch on", ProgressBar.keepsControls());
        assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 5, 2 found, 0 missing. Counted: "
                + ProgressBar.REEL_BAR_KEPT + " 2, " + ProgressBar.CONTROLS_KEPT + " 3", statusLine());
    }

    /**
     * The newer player's controls hide goes through the extension in place of Facebook's post: off,
     * the hide is posted with Facebook's delay and runs; on, nothing is posted and the post counts as
     * kept controls (#447).
     */
    @Test
    public void theNewerPlayersHideIsPostedOnlyWhileTheControlsAreNotKept() {
        android.os.Handler handler = new android.os.Handler(Looper.getMainLooper());
        AtomicBoolean hidden = new AtomicBoolean();
        Runnable hide = () -> hidden.set(true);

        assertTrue("off, the hide wasn't posted", ProgressBar.postsControlsHide(handler, hide, 3000));
        assertTrue("off, the hide wasn't waiting on the handler", handler.hasCallbacks(hide));
        shadowOf(Looper.getMainLooper()).idleFor(2999, TimeUnit.MILLISECONDS);
        assertFalse("the hide ran before Facebook's delay", hidden.get());
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MILLISECONDS);
        assertTrue("off, the controls weren't hidden after Facebook's delay", hidden.get());

        hidden.set(false);
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertFalse("on, the hide was posted", ProgressBar.postsControlsHide(handler, hide, 3000));
        assertFalse("on, a hide was left waiting on the handler", handler.hasCallbacks(hide));
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS);
        assertFalse("on, the controls were hidden", hidden.get());
        assertTrue("the kept controls weren't counted: " + statusLine(),
                statusLine().endsWith(ProgressBar.CONTROLS_KEPT + " 1"));
    }

    @Test
    public void offOrPausedFacebookShrinksAndFades() {
        assertFalse("the switch doesn't start off", Settings.KEEP_PROGRESS_BAR.get());
        assertFalse("off, the reel's bar was kept", ProgressBar.keepsReelBar());
        assertFalse("off, the controls were kept", ProgressBar.keepsControls());

        Settings.KEEP_PROGRESS_BAR.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " kept the reel's bar", ProgressBar.keepsReelBar());
            assertFalse("a Hushfacebook paused by " + reason + " kept the controls", ProgressBar.keepsControls());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertFalse("the reel's bar was kept before the settings were ready", ProgressBar.keepsReelBar());
            assertFalse("the controls were kept before the settings were ready", ProgressBar.keepsControls());
        });

        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the reel's bar wasn't kept", ProgressBar.keepsReelBar());
        assertTrue("on again after the pause, the controls weren't kept", ProgressBar.keepsControls());
    }

    @Test
    public void whileKeptAReelFacebookGaveNoBarGetsOneOnceItsLengthIsKnown() {
        // Off: Facebook's answer stands either way.
        assertFalse("off, a reel without a bar got one", ProgressBar.hasBar(false, 30_000));
        assertTrue("off, a reel with a bar lost it", ProgressBar.hasBar(true, 30_000));

        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook gave a reel a bar", ProgressBar.hasBar(false, 30_000));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("a reel got a bar before the settings were ready", ProgressBar.hasBar(false, 30_000)));
        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));

        assertTrue("a reel Facebook had a bar for lost it", ProgressBar.hasBar(true, 30_000));
        assertTrue("a reel Facebook gave no bar didn't get one", ProgressBar.hasBar(false, 30_000));
        // A length not known yet (or a live video's) leaves Facebook's no, as the bar would have nothing to show.
        assertFalse("a reel of unknown length got a bar", ProgressBar.hasBar(false, 0));
        assertFalse("a reel of unknown length got a bar", ProgressBar.hasBar(false, -1));
        line = statusLine();
        assertTrue("only the reel given a bar was counted: " + line,
                line != null && line.endsWith("Counted: " + ProgressBar.NO_BAR_REEL + " 1"));
    }

    @Test
    public void theSwitchNeedsNoRestartAndTravelsWithItsFamily() {
        assertFalse("each shrink and timer asks again, so no restart is needed", Settings.KEEP_PROGRESS_BAR.rebootApp);
        assertNull("nothing asks before the switch changes", Settings.KEEP_PROGRESS_BAR.userDialogMessage);
        assertTrue("Pause and the report don't know the switch",
                PatchFamily.PROGRESS_BAR.switches.contains(Settings.KEEP_PROGRESS_BAR));
    }

    @Test
    public void theTimeLabelIsHiddenAfterTheActiveLookAndCountedOnce() {
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        label.setVisibility(View.VISIBLE);
        ProgressBar.hideTimeLabel(label);
        assertEquals("the label stayed on screen", View.INVISIBLE, label.getVisibility());
        // Already hidden: nothing to do, nothing counted again.
        ProgressBar.hideTimeLabel(label);
        assertEquals(View.INVISIBLE, label.getVisibility());
        assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 0, 0 found, 0 missing. Counted: "
                + ProgressBar.TIME_LABEL_HIDDEN + " 1", statusLine());
    }

    @Test
    public void aMissingTimeLabelIsLeftAlone() {
        ProgressBar.hideTimeLabel(null);
        assertNull("a missing label was reported", statusLine());
    }

    @Test
    public void onShortReelsKeepTheBarTheCaptionStaysAboveItAndTheBarMovesEveryFrame() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("a short reel was left without a bar", ProgressBar.barsEveryReel());
        assertTrue("a short reel was given the faded bar", ProgressBar.noFadedBar());
        assertTrue("a playing reel's caption went back down onto the bar", ProgressBar.liftsFooter());
        assertTrue("the bar kept Facebook's 100 ms wait", ProgressBar.smoothsBar());
        assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 4, 4 found, 0 missing. Counted: "
                + ProgressBar.SHORT_REEL_BAR + " 1, " + ProgressBar.FADED_LOOK_SKIPPED + " 1, "
                + ProgressBar.FOOTER_LIFTED + " 1, " + ProgressBar.BAR_SMOOTHED + " 1", statusLine());
    }

    /**
     * #649: with Show a reel's time off, the kept paused layout left an empty row where the time
     * goes, between the caption and the bar (S22: caption ending at 1914, bar at 2016). A playing
     * reel's footer now drops as Facebook has it, by the bar, and a tap that pauses lifts it with
     * the time. With the time on it stays lifted over the time.
     */
    @Test
    public void withTheTimeOffAPlayingReelsCaptionSitsDownByTheBar() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            assertFalse("with the time off, a playing reel's caption kept the empty time row under it",
                    ProgressBar.liftsFooter());
            assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 1, 1 found, 0 missing. Counted: "
                    + ProgressBar.FOOTER_LEFT_DOWN + " 1", statusLine());
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
        assertTrue("with the time on, a playing reel's caption went down onto the time", ProgressBar.liftsFooter());

        // The bar not kept, the time switch alone lifts nothing and counts nothing more.
        Settings.KEEP_PROGRESS_BAR.save(false);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            assertFalse(ProgressBar.liftsFooter());
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
        String line = statusLine();
        assertTrue(line, line.endsWith(ProgressBar.FOOTER_LEFT_DOWN + " 1, " + ProgressBar.FOOTER_LIFTED + " 1"));
    }

    /**
     * #729: with the time beside the bar a playing reel's caption sits down by the bar, as with the
     * time off, once a time sits beside its bar (SeekPreviewRoomTest). With no time moved there yet
     * the time is still above the bar, where Facebook put it, so the caption keeps the time's row.
     */
    @Test
    public void withTheTimeBesideTheBarACaptionKeepsTheTimesRowUntilTheTimeMoves() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        try {
            assertTrue(ProgressBar.timeBeside());
            assertTrue("the time still above the bar lost its row", ProgressBar.liftsFooter());
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("the caption sat under the time still above the bar", 45f, ProgressBar.playingRoom(45f), 0f);
            Settings.KEEP_PROGRESS_BAR_TIME.save(false);
            assertFalse("with the time off the time sat beside the bar", ProgressBar.timeBeside());
            assertFalse("with the time off the caption kept a row for it", ProgressBar.liftsFooter());
            Settings.KEEP_PROGRESS_BAR_TIME.save(true);
            Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(false);
            assertFalse(ProgressBar.timeBeside());
            assertTrue("the time above the bar lost its row", ProgressBar.liftsFooter());
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.resetToDefault();
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
    }

    /** Stands in for Facebook's footer status enum: the hook goes by the value's name. */
    private enum FooterStatus { HIDDEN, VISIBLE, DRAGGING }

    /**
     * #649: with the time off a playing reel's footer stays HIDDEN, where Facebook adds no lift
     * under the caption, so its last line and the reel's date sat on the kept bar (emulator, 1080 by
     * 2400: caption to 2158 over the bar from 2101). Each column's zero asks for room: Facebook's
     * paused lift less the time's row, never under the bar's own room, and only for a playing reel.
     */
    @Test
    public void withTheTimeOffAPlayingReelsCaptionGetsRoomAboveTheBar() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("a playing reel's caption was left on the bar", 24f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("a taller paused lift keeps the gap the time leaves", 34f, ProgressBar.playingRoom(55f), 0f);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("a short one still clears the bar", 24f, ProgressBar.playingRoom(35f), 0f);
            assertEquals("a zero the status hook didn't see first is Facebook's", 0f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.VISIBLE);
            assertEquals("a paused reel's footer that Facebook doesn't lift was lifted", 0f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.DRAGGING);
            assertEquals("a dragged bar's footer, which shows the time, sat under it", 45f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            ProgressBar.footerStatus(null);
            assertEquals("a status after a playing one that isn't playing was lifted", 0f, ProgressBar.playingRoom(45f), 0f);
            String line = statusLine();
            assertTrue(line, line.contains("1 found") && line.contains(ProgressBar.FOOTER_BAR_ROOM + " 3")
                    && line.contains(ProgressBar.FOOTER_TIME_ROOM + " 1"));
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }

        Settings.KEEP_PROGRESS_BAR.save(false);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("the bar not kept, Facebook's playing layout", 0f, ProgressBar.playingRoom(45f), 0f);
            Settings.KEEP_PROGRESS_BAR.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("paused, Facebook's playing layout", 0f, ProgressBar.playingRoom(45f), 0f);
            PauseForTests.resume();
            SettingsContextRule.withoutContext(() -> {
                ProgressBar.footerStatus(FooterStatus.HIDDEN);
                assertEquals("before the settings were ready, Facebook's", 0f, ProgressBar.playingRoom(45f), 0f);
            });
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
        assertTrue(statusLine(), statusLine().contains(ProgressBar.FOOTER_BAR_ROOM + " 3,"));
    }

    /**
     * #646: with the time shown, a long reel's footer stays VISIBLE ({@link ProgressBar#liftsFooter}),
     * where Facebook lifts the caption over the bar and its time, but a short one's (30 s or less on
     * the S22) never turns VISIBLE, so its caption kept Facebook's playing layout and the kept time
     * drew over its last line (S22, 1080 by 2316: caption to 2155, the time from 2143). Any status but
     * VISIBLE or DRAGGING, a null one too, gets Facebook's whole paused lift while the bar and its
     * time are kept.
     */
    @Test
    public void withTheTimeOnAShortReelsCaptionGetsThePausedLift() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        try {
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("a short reel's caption sat under the time", 45f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("a taller paused lift is the one", 55f, ProgressBar.playingRoom(55f), 0f);
            ProgressBar.footerStatus(null);
            assertEquals("a footer with no status yet sat under the time", 45f, ProgressBar.playingRoom(45f), 0f);
            assertEquals("a zero the status hook didn't see first is Facebook's", 0f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.DRAGGING);
            assertEquals("a dragged bar's footer sat under its time", 45f, ProgressBar.playingRoom(45f), 0f);
            ProgressBar.footerStatus(FooterStatus.VISIBLE);
            assertEquals("a footer Facebook lifts itself was lifted again", 0f, ProgressBar.playingRoom(45f), 0f);
            String line = statusLine();
            assertTrue(line, line.endsWith(ProgressBar.FOOTER_TIME_ROOM + " 4"));

            Settings.KEEP_PROGRESS_BAR.save(false);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("the bar not kept, Facebook's playing layout", 0f, ProgressBar.playingRoom(45f), 0f);
            Settings.KEEP_PROGRESS_BAR.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            ProgressBar.footerStatus(FooterStatus.HIDDEN);
            assertEquals("paused, Facebook's playing layout", 0f, ProgressBar.playingRoom(45f), 0f);
            PauseForTests.resume();
            SettingsContextRule.withoutContext(() -> {
                ProgressBar.footerStatus(FooterStatus.HIDDEN);
                assertEquals("before the settings were ready, Facebook's", 0f, ProgressBar.playingRoom(45f), 0f);
            });
            assertTrue(statusLine(), statusLine().endsWith(ProgressBar.FOOTER_TIME_ROOM + " 4"));
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
    }

    /**
     * #690: let go of a dragged bar and the footer comes back in its DRAGGING layout for a frame or two
     * before it settles HIDDEN, and with no lift there the time drew over the caption's last line (S22
     * pass 27, 1080 by 2316: log "footer DRAGGING, gets 0.0 dp" of the paused lift of 45 dp, "0:00 /
     * 1:06" over the caption, then the HIDDEN layout's 45 dp a frame later). A drag shows the time
     * with Show a reel's time on or off, so the dragged footer gets the whole paused lift either way.
     */
    @Test
    public void aFooterBackFromADragKeepsItsCaptionAboveTheTime() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        for (boolean time : new boolean[] {true, false}) {
            Settings.KEEP_PROGRESS_BAR_TIME.save(time);
            try {
                ProgressBar.footerStatus(FooterStatus.DRAGGING);
                assertEquals("time " + time + ": the dragged footer's caption sat under the time", 45f,
                        ProgressBar.playingRoom(45f), 0f);
                ProgressBar.footerStatus(FooterStatus.DRAGGING);
                assertEquals("time " + time + ": a taller paused lift is the one", 55f, ProgressBar.playingRoom(55f), 0f);
            } finally {
                Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
            }
        }
        assertTrue(statusLine(), statusLine().endsWith(ProgressBar.FOOTER_TIME_ROOM + " 4"));
    }

    /**
     * The kept bar moves a pixel at a time and no more than 30 times a second, so a playing reel
     * doesn't redraw the Reels window every frame (#364): a 1080 px wide bar on a 15 s or 30 s reel
     * waits 33 ms, a minute-long reel 55 ms, and from 108 s on Facebook's own 100 ms.
     */
    @Test
    public void theKeptBarWaitsAboutAPixelOfTheReelButNoLessThanTwoFrames() {
        assertEquals(33, ProgressBar.barWaitMs(15_000, 1080));
        assertEquals(33, ProgressBar.barWaitMs(30_000, 1080));
        assertEquals(55, ProgressBar.barWaitMs(60_000, 1080));
        assertEquals(100, ProgressBar.barWaitMs(108_000, 1080));
        assertEquals(100, ProgressBar.barWaitMs(600_000, 1080));
        assertEquals("an unknown length still waits two frames", 33, ProgressBar.barWaitMs(0, 1080));
        assertEquals(33, ProgressBar.barWaitMs(60_000, 0));
    }

    /** The wait follows the reel Facebook last built bar info for, which the time's start doesn't use up. */
    @Test
    public void theKeptBarsWaitFollowsTheReelsLength() {
        ProgressBar.forgetHandOversForTests();
        int width = android.content.res.Resources.getSystem().getDisplayMetrics().widthPixels;
        assertEquals("no reel yet", ProgressBar.BAR_WAIT_MIN_MS, ProgressBar.barWaitMs());
        ProgressBar.hasBar(true, 200 * width);
        assertEquals("a long reel waits Facebook's own 100 ms", ProgressBar.BAR_WAIT_MAX_MS, ProgressBar.barWaitMs());
        ProgressBar.hasBar(true, 40 * width);
        assertEquals(40, ProgressBar.barWaitMs());
    }

    /**
     * While the bar is kept, the scrubber takes the reel's video data from another player until the
     * viewer's own has it, so it draws as the reel starts playing (#359). Off, paused, before the
     * settings are ready or with no video id, the render stays as Facebook wrote it.
     */
    @Test
    public void theScrubberBorrowsTheReelsVideoOnlyWhileTheBarIsKept() {
        assertFalse("off, the scrubber borrowed the video", ProgressBar.borrowsVideo("1"));
        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the scrubber borrowed the video", ProgressBar.borrowsVideo("1"));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("the scrubber borrowed the video before the settings were ready", ProgressBar.borrowsVideo("1")));
        assertFalse("with no video id, the scrubber looked for one", ProgressBar.borrowsVideo(null));
        assertFalse("with an empty video id, the scrubber looked for one", ProgressBar.borrowsVideo(""));
        assertTrue("kept, the scrubber waited for the viewer's own player", ProgressBar.borrowsVideo("1"));
        String line = statusLine();
        assertTrue("the kept answer wasn't counted once: " + line, line != null && line.contains(ProgressBar.BORROWED_VIDEO + " 1"));
    }

    @Test
    public void onlyTheKeptBarOnAnOrdinaryReelWaitsForReleaseToSeek() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertFalse(ProgressBar.seekOnRelease(false));
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue(ProgressBar.seekOnRelease(false));
        assertFalse("live offset and rewind still belong to the player", ProgressBar.seekOnRelease(true));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(ProgressBar.seekOnRelease(false));
        PauseForTests.resume();
        assertTrue(ProgressBar.seekOnRelease(false));
    }

    /**
     * A bar drawn on video data lent from another player gets a key of its own, and the one drawn
     * on the viewer's own data next keeps Facebook's, so Litho mounts it afresh on the viewer's
     * player rather than leaving it at 0:00 on the stopped one (#359).
     */
    @Test
    public void aBarOnLentVideoIsKeyedApartFromTheViewersOwn() {
        ProgressBar.forgetLentForTests();
        Object feeds = new Object();
        Object viewers = new Object();
        assertNull("nothing was lent, yet a bar was keyed", ProgressBar.scrubberKey(viewers));
        assertNull("a bar with no data was keyed", ProgressBar.scrubberKey(null));
        ProgressBar.lent(feeds);
        ProgressBar.lent(feeds);
        assertEquals("a bar on lent data kept Facebook's key", ProgressBar.LENT_REEL_KEY, ProgressBar.scrubberKey(feeds));
        assertEquals("a second render on lent data lost its key", ProgressBar.LENT_REEL_KEY, ProgressBar.scrubberKey(feeds));
        assertNull("the viewer's own data was keyed as lent", ProgressBar.scrubberKey(viewers));
        assertNull("lent data stayed lent after the viewer's own came", ProgressBar.scrubberKey(feeds));
        for (int i = 0; i < 6; i++) ProgressBar.lent(new Object());
        ProgressBar.lent(feeds);
        assertEquals("the newest lent data was dropped first", ProgressBar.LENT_REEL_KEY, ProgressBar.scrubberKey(feeds));
        String line = statusLine();
        assertTrue("the keyed bars weren't counted: " + line, line != null && line.contains(ProgressBar.LENT_KEYED + " 3"));
        assertTrue("the bar back on its own data wasn't counted once: " + line,
                line.contains(ProgressBar.OWN_AFTER_LENT + " 1"));
    }

    /** The next reel starts without the last one's graph and chapter marks only while the bar is kept. */
    @Test
    public void theNextReelIsClearedOnlyWhileTheBarIsKept() {
        assertFalse("off, the last reel's graph was cleared", ProgressBar.clearsLastReel());
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("kept, the last reel's graph stayed for the next", ProgressBar.clearsLastReel());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the last reel's graph was cleared", ProgressBar.clearsLastReel());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("cleared before the settings were ready", ProgressBar.clearsLastReel()));
        String line = statusLine();
        assertTrue("only the kept reel was counted: " + line, line.endsWith(", 1 found, 0 missing. Counted: "
                + ProgressBar.NEXT_REEL_CLEARED + " 1"));
    }

    /**
     * The scrubber takes the next reel with the last one's bar position and time (#90, #120). While
     * the bar is kept or Tap to play is on, the bar starts over and a time label that stays up hides
     * until the reel's own time is written.
     */
    /**
     * #535: a comment sheet's window can end above a three-button navigation bar, and the kept bar
     * showed in the strip between the two, moving as the reel played. While a sheet shows, the bar
     * and its time step aside, and both come back once it's gone. A reel paused under its comments
     * has no progress updates, so the sheet's window taking the reel window's focus does it too.
     */
    @Test
    public void theKeptBarStepsAsideWhileACommentSheetShows() {
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            FrameLayout root = new FrameLayout(activity);
            LinearLayout reel = new LinearLayout(activity);
            reel.setOrientation(LinearLayout.VERTICAL);
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            reel.addView(label, new LinearLayout.LayoutParams(1080, 60));
            reel.addView(bar, new LinearLayout.LayoutParams(1080, 40));
            root.addView(reel, new FrameLayout.LayoutParams(1080, 2000));
            FrameLayout sheet = new FrameLayout(activity);
            sheet.setVisibility(View.GONE);
            root.addView(sheet, new FrameLayout.LayoutParams(1080, 1200));
            activity.setContentView(root);
            window.windowFocusChanged(true);
            idle(1000);
            OpenSheets.opened(sheet);
            sheet.setVisibility(View.VISIBLE);
            idle(1000);

            // Off: Facebook's bar stays Facebook's.
            ProgressBar.refreshesTime(label, bar);
            assertEquals("off, the bar hid under the sheet", View.VISIBLE, bar.getVisibility());

            Settings.KEEP_PROGRESS_BAR.save(true);
            assertFalse("the time was written under the sheet", ProgressBar.refreshesTime(label, bar));
            assertEquals("the kept bar showed under the sheet", View.INVISIBLE, bar.getVisibility());
            assertEquals("the time showed under the sheet", View.INVISIBLE, label.getVisibility());
            // A look of Facebook's shows the bar again: the next update hides it again.
            bar.setVisibility(View.VISIBLE);
            ProgressBar.refreshesTime(label, bar);
            assertEquals("a look brought the bar back under the sheet", View.INVISIBLE, bar.getVisibility());

            sheet.setVisibility(View.GONE);
            idle(1000);
            assertTrue("the time wasn't refreshed with the sheet gone", ProgressBar.refreshesTime(label, bar));
            assertEquals("the bar stayed hidden with the sheet gone", View.VISIBLE, bar.getVisibility());
            assertEquals("the time stayed hidden with the sheet gone", View.VISIBLE, label.getVisibility());

            // Paused under its comments: no updates, only the window's focus going to the sheet and back.
            sheet.setVisibility(View.VISIBLE);
            window.windowFocusChanged(false);
            idle(1000);
            assertEquals("a paused reel's bar showed under the sheet", View.INVISIBLE, bar.getVisibility());
            sheet.setVisibility(View.GONE);
            window.windowFocusChanged(true);
            idle(1000);
            assertEquals("a paused reel's bar stayed hidden after the sheet closed", View.VISIBLE, bar.getVisibility());
            assertEquals(View.VISIBLE, label.getVisibility());
            assertTrue(statusLine().contains(ProgressBar.BAR_UNDER_SHEET));
        } finally {
            window.pause().stop().destroy();
        }
    }

    @Test
    public void theNextReelStartsWithoutTheLastOnesPositionOrTime() {
        LinearLayout reel = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        reel.addView(label);
        reel.addView(bar);

        // Off: the last reel's position and time stay, as Facebook leaves them.
        bar.setProgress(47);
        ProgressBar.nextReel(label, bar);
        assertEquals("off, the bar started over", 47, bar.getProgress());
        assertEquals("off, the time label hid", View.VISIBLE, label.getVisibility());

        // Tap to play alone holds reels on Facebook's thin line, which has no time label up.
        Settings.TAP_TO_PLAY.save(true);
        ProgressBar.nextReel(label, bar);
        assertEquals("a held reel showed the last reel's position", 0, bar.getProgress());
        assertEquals("the time label hid with the bar not kept", View.VISIBLE, label.getVisibility());
        Settings.TAP_TO_PLAY.save(false);

        Settings.KEEP_PROGRESS_BAR.save(true);
        bar.setProgress(47);
        assertTrue(ProgressBar.refreshesTime(label, bar));
        ProgressBar.nextReel(label, bar);
        assertEquals("the kept bar showed the last reel's position", 0, bar.getProgress());
        assertEquals("the last reel's time stayed up", View.INVISIBLE, label.getVisibility());
        // Already at the start: nothing to do, nothing counted again.
        ProgressBar.nextReel(label, bar);
        assertEquals(0, bar.getProgress());
        // The reel plays: its first update brings the label back with its own time, without the
        // last reel's refresh holding it back.
        assertTrue("the next reel's time waited on the last reel's refresh", ProgressBar.refreshesTime(label, bar));
        assertEquals(View.VISIBLE, label.getVisibility());

        // Without the time switch the label isn't the patch's to hide.
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            ProgressBar.nextReel(label, bar);
            assertEquals("the label hid with the time switch off", View.VISIBLE, label.getVisibility());
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }

        // A missing label or bar is left alone.
        ProgressBar.nextReel(null, null);
        String line = statusLine();
        assertTrue("two start-overs weren't counted: " + line,
                line.contains(ProgressBar.NEXT_REEL_STARTED_OVER + " 2"));
        assertFalse("the hook threw: " + line, line.contains("threw"));
    }

    /**
     * Facebook builds the next reel's bar info right before the scrubber takes it (S22, #120), so
     * the time label shows 0:00 and that reel's length at once, as Facebook's writer puts them,
     * instead of hiding until the reel plays. A bar info that's old, taken already or from another
     * thread isn't the next reel's, and the label hides as before.
     */
    @Test
    public void theNextReelShowsItsStartAndLengthRightAway() throws InterruptedException {
        LinearLayout reel = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        TextView elapsed = new TextView(RuntimeEnvironment.getApplication());
        TextView slash = new TextView(RuntimeEnvironment.getApplication());
        TextView total = new TextView(RuntimeEnvironment.getApplication());
        label.addView(elapsed);
        label.addView(slash);
        label.addView(total);
        elapsed.setText("0:41");
        slash.setText("/");
        total.setText("0:44");
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        reel.addView(label);
        reel.addView(bar);
        Locale was = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            Settings.KEEP_PROGRESS_BAR.save(true);
            bar.setProgress(47);
            assertTrue(ProgressBar.refreshesTime(label, bar));
            assertTrue("the bar info's answer changed", ProgressBar.hasBar(true, 808_320));
            ProgressBar.nextReel(label, bar);
            assertEquals(0, bar.getProgress());
            assertEquals("the time hid until the reel plays", View.VISIBLE, label.getVisibility());
            assertEquals("0:00", elapsed.getText().toString());
            assertEquals("/", slash.getText().toString());
            assertEquals("the length isn't written as Facebook writes it", "13:28", total.getText().toString());
            assertTrue("the reel's first update waited on the last reel's refresh", ProgressBar.refreshesTime(label, bar));

            // Taken once: the next reel without a new bar info hides its time as before.
            ProgressBar.nextReel(label, bar);
            assertEquals(View.INVISIBLE, label.getVisibility());

            // Built too long ago to be the next reel's.
            label.setVisibility(View.VISIBLE);
            ProgressBar.hasBar(true, 10_016);
            ShadowSystemClock.advanceBy(ProgressBar.BAR_INFO_FRESH_MS + 1, TimeUnit.MILLISECONDS);
            ProgressBar.nextReel(label, bar);
            assertEquals(View.INVISIBLE, label.getVisibility());
            assertEquals("an old bar info's length was shown", "13:28", total.getText().toString());

            // A label hidden before comes back with the bar up, and an hour long reel reads h:mm:ss.
            ProgressBar.hasBar(false, 10_892_365);
            ProgressBar.nextReel(label, bar);
            assertEquals(View.VISIBLE, label.getVisibility());
            assertEquals("3:01:32", total.getText().toString());

            // A label Facebook took out of the layout isn't the patch's to show.
            label.setVisibility(View.GONE);
            ProgressBar.hasBar(true, 22_000);
            ProgressBar.nextReel(label, bar);
            assertTrue("a gone label came back", label.getVisibility() != View.VISIBLE);
            label.setVisibility(View.VISIBLE);
            total.setText("3:01:32");

            // Built on another thread: some other player's.
            Thread other = new Thread(() -> ProgressBar.hasBar(true, 22_000));
            other.start();
            other.join();
            ProgressBar.nextReel(label, bar);
            assertEquals(View.INVISIBLE, label.getVisibility());
            assertEquals("another thread's bar info was shown", "3:01:32", total.getText().toString());

            // A label without its two times hides as before.
            LinearLayout bare = new LinearLayout(RuntimeEnvironment.getApplication());
            reel.addView(bare);
            ProgressBar.hasBar(true, 22_000);
            ProgressBar.nextReel(bare, bar);
            assertEquals(View.INVISIBLE, bare.getVisibility());

            assertEquals("0:00", ProgressBar.time(999));
            assertEquals("59:59", ProgressBar.time(3_599_999));
            assertEquals("1:00:00", ProgressBar.time(3_600_000));
            String line = statusLine();
            assertTrue("two shown times weren't counted: " + line,
                    line.contains(ProgressBar.NEXT_REEL_TIME_SHOWN + " 2"));
            assertFalse("the hook threw: " + line, line.contains("threw"));
        } finally {
            Locale.setDefault(was);
        }
    }

    @Test
    public void pausedOrNotReadyTheNextReelIsFacebooks() {
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.TAP_TO_PLAY.save(true);
        bar.setProgress(47);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            ProgressBar.nextReel(label, bar);
            assertEquals("a Hushfacebook paused by " + reason + " moved the bar", 47, bar.getProgress());
            assertEquals("a Hushfacebook paused by " + reason + " hid the time", View.VISIBLE, label.getVisibility());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            ProgressBar.nextReel(label, bar);
            assertEquals("the bar moved before the settings were ready", 47, bar.getProgress());
        });
        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    /** The looks that leave no bar are counted while it's kept, and the others aren't. */
    @Test
    public void theLooksThatLeaveNoBarAreCountedWhileItsKept() {
        ProgressBar.look(ProgressBar.FADED);
        assertEquals("off, a look was counted", FamilyNames.PROGRESS_BAR + ": invoked 1, 0 found, 0 missing", statusLine());
        Settings.KEEP_PROGRESS_BAR.save(true);
        for (Integer look : new Integer[]{0, 1, 3, null}) ProgressBar.look(look);
        assertEquals("a look that shows the bar was counted",
                FamilyNames.PROGRESS_BAR + ": invoked 1, 0 found, 0 missing", statusLine());
        ProgressBar.look(ProgressBar.FADED);
        ProgressBar.look(ProgressBar.INVISIBLE);
        ProgressBar.look(ProgressBar.INVISIBLE);
        assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 4, 1 found, 0 missing. Counted: "
                + ProgressBar.FADED_LOOK + " 1, " + ProgressBar.INVISIBLE_LOOK + " 2", statusLine());
    }

    /** A look that shows the bar takes the place of a hide Facebook parked, only while the bar is kept (#73). */
    @Test
    public void aLookThatShowsTheBarTakesAParkedHidesPlaceWhileKept() {
        assertFalse("off, a parked hide was replaced", ProgressBar.replacesParkedLook(0, ProgressBar.INVISIBLE));
        Settings.KEEP_PROGRESS_BAR.save(true);
        for (Integer look : new Integer[]{0, 1, 3}) {
            assertTrue("look " + look + " left a parked hide", ProgressBar.replacesParkedLook(look, ProgressBar.INVISIBLE));
            assertTrue("look " + look + " left a parked fade", ProgressBar.replacesParkedLook(look, ProgressBar.FADED));
        }
        assertFalse("a hide took a parked fade's place", ProgressBar.replacesParkedLook(ProgressBar.INVISIBLE, ProgressBar.FADED));
        assertFalse("a fade took a parked hide's place", ProgressBar.replacesParkedLook(ProgressBar.FADED, ProgressBar.INVISIBLE));
        assertFalse("a parked look that shows the bar was replaced", ProgressBar.replacesParkedLook(0, 1));
        assertFalse("with nothing parked the skip was passed", ProgressBar.replacesParkedLook(0, null));
        assertFalse(ProgressBar.replacesParkedLook(null, ProgressBar.INVISIBLE));
        String line = statusLine();
        assertFalse("a request was counted before the selector accepted it: " + line,
                line != null && line.contains(ProgressBar.PARKED_HIDE_REPLACED));
    }

    @Test
    public void onlyAnAcceptedSameLookCountsAsReplacingAParkedHide() {
        ProgressBar.parkedLookWritten(0, 0, ProgressBar.INVISIBLE);
        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ProgressBar.parkedLookWritten(0, 0, ProgressBar.INVISIBLE);
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> ProgressBar.parkedLookWritten(0, 0, ProgressBar.INVISIBLE));
        ProgressBar.parkedLookWritten(0, 1, ProgressBar.INVISIBLE);
        ProgressBar.parkedLookWritten(0, 0, null);
        ProgressBar.parkedLookWritten(0, 0, 3);
        ProgressBar.parkedLookWritten(ProgressBar.FADED, ProgressBar.FADED, ProgressBar.INVISIBLE);
        for (Integer look : new Integer[]{0, 1, 3}) {
            ProgressBar.parkedLookWritten(look, look, ProgressBar.INVISIBLE);
            ProgressBar.parkedLookWritten(look, look, ProgressBar.FADED);
        }
        String line = statusLine();
        assertTrue("the six replaced hides weren't counted: " + line, line.contains(ProgressBar.PARKED_HIDE_REPLACED + " 6"));
    }

    @Test
    public void offOrPausedShortReelsAndTheBarStayFacebooks() {
        assertFalse("off, a short reel was given a bar", ProgressBar.barsEveryReel());
        assertFalse("off, a short reel's faded bar was skipped", ProgressBar.noFadedBar());
        assertFalse("off, a playing reel's caption was lifted", ProgressBar.liftsFooter());
        assertFalse("off, the bar's wait was changed", ProgressBar.smoothsBar());

        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, a short reel was given a bar", ProgressBar.barsEveryReel());
        assertFalse("paused, a short reel's faded bar was skipped", ProgressBar.noFadedBar());
        assertFalse("paused, a playing reel's caption was lifted", ProgressBar.liftsFooter());
        assertFalse("paused, the bar's wait was changed", ProgressBar.smoothsBar());
        assertFalse("paused, a parked hide was replaced", ProgressBar.replacesParkedLook(0, ProgressBar.INVISIBLE));
        ProgressBar.look(ProgressBar.FADED);
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertFalse("a short reel was given a bar before the settings were ready", ProgressBar.barsEveryReel());
            assertFalse(ProgressBar.noFadedBar());
            assertFalse(ProgressBar.liftsFooter());
            assertFalse(ProgressBar.smoothsBar());
            assertFalse(ProgressBar.replacesParkedLook(0, ProgressBar.INVISIBLE));
            ProgressBar.look(ProgressBar.INVISIBLE);
        });
        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void withTheTimeSwitchTheLabelStaysAndRefreshesAFewTimesASecond() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("the time switch doesn't start on", Settings.KEEP_PROGRESS_BAR_TIME.get());
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        label.setVisibility(View.INVISIBLE);
        ProgressBar.hideTimeLabel(label);
        assertEquals("the time label was hidden with the time switch on", View.VISIBLE, label.getVisibility());

        assertTrue("a shown label wasn't refreshed", ProgressBar.refreshesTime(label, null));
        assertFalse("the label was refreshed again within " + ProgressBar.TIME_REFRESH_MS + " ms",
                ProgressBar.refreshesTime(label, null));
        ShadowSystemClock.advanceBy(ProgressBar.TIME_REFRESH_MS, TimeUnit.MILLISECONDS);
        assertTrue("the label wasn't refreshed after " + ProgressBar.TIME_REFRESH_MS + " ms",
                ProgressBar.refreshesTime(label, null));

        LinearLayout next = new LinearLayout(RuntimeEnvironment.getApplication());
        next.setVisibility(View.VISIBLE);
        assertTrue("the next reel's label waited on the last one's refresh", ProgressBar.refreshesTime(next, null));
        next.setVisibility(View.INVISIBLE);
        ShadowSystemClock.advanceBy(ProgressBar.TIME_REFRESH_MS, TimeUnit.MILLISECONDS);
        assertFalse("a label off screen was refreshed", ProgressBar.refreshesTime(next, null));
        assertFalse("a missing label was refreshed", ProgressBar.refreshesTime(null, null));
    }

    @Test
    public void twoReelsUpdatingTogetherEachRefreshAFewTimesASecond() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout shown = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout readied = new LinearLayout(RuntimeEnvironment.getApplication());
        assertTrue(ProgressBar.refreshesTime(shown, null));
        assertTrue(ProgressBar.refreshesTime(readied, null));
        assertFalse("the first label was refreshed again because a second one updated in between",
                ProgressBar.refreshesTime(shown, null));
        assertFalse(ProgressBar.refreshesTime(readied, null));
        ShadowSystemClock.advanceBy(ProgressBar.TIME_REFRESH_MS, TimeUnit.MILLISECONDS);
        assertTrue(ProgressBar.refreshesTime(shown, null));
        assertTrue(ProgressBar.refreshesTime(readied, null));
    }

    @Test
    public void aLabelInsideAHiddenReelIsNotRefreshed() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout reel = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        reel.addView(label);
        reel.setVisibility(View.GONE);
        assertFalse("a label whose reel is hidden was refreshed", ProgressBar.refreshesTime(label, null));
        reel.setVisibility(View.VISIBLE);
        assertTrue(ProgressBar.refreshesTime(label, null));
    }

    @Test
    public void aTimeLabelFacebookLeftHiddenComesBackOnlyWhileTheBarShowsUndragged() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout reel = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        reel.addView(label);
        reel.addView(bar);
        // #73: the reel ended, or a drag showed preview frames, and Facebook left the label hidden.
        label.setVisibility(View.INVISIBLE);
        bar.setPressed(true);
        assertFalse("the label came back mid-drag", ProgressBar.refreshesTime(label, bar));
        assertEquals(View.INVISIBLE, label.getVisibility());
        bar.setPressed(false);
        bar.setVisibility(View.INVISIBLE);
        assertFalse("the label came back with no bar on screen", ProgressBar.refreshesTime(label, bar));
        assertEquals(View.INVISIBLE, label.getVisibility());
        assertFalse("the label came back without its bar", ProgressBar.refreshesTime(label, null));
        bar.setVisibility(View.VISIBLE);
        reel.setVisibility(View.GONE);
        assertFalse("the label came back in a hidden reel", ProgressBar.refreshesTime(label, bar));
        assertEquals(View.INVISIBLE, label.getVisibility());

        reel.setVisibility(View.VISIBLE);
        assertTrue("a hidden label wasn't put back and refreshed while the bar showed",
                ProgressBar.refreshesTime(label, bar));
        assertEquals(View.VISIBLE, label.getVisibility());
        // Shown: nothing to put back, nothing counted again.
        ShadowSystemClock.advanceBy(ProgressBar.TIME_REFRESH_MS, TimeUnit.MILLISECONDS);
        assertTrue(ProgressBar.refreshesTime(label, bar));
        // Gone is Facebook taking the label out of the layout, not a look leaving it hidden.
        label.setVisibility(View.GONE);
        ShadowSystemClock.advanceBy(ProgressBar.TIME_REFRESH_MS, TimeUnit.MILLISECONDS);
        assertFalse("a gone label was refreshed", ProgressBar.refreshesTime(label, bar));
        assertEquals("a gone label came back", View.GONE, label.getVisibility());
        assertEquals(FamilyNames.PROGRESS_BAR + ": invoked 0, 0 found, 0 missing. Counted: "
                + ProgressBar.TIME_LABEL_BACK + " 1", statusLine());
    }

    @Test
    public void withoutTheTimeSwitchAHiddenLabelStaysHidden() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
            SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
            label.setVisibility(View.INVISIBLE);
            assertFalse(ProgressBar.refreshesTime(label, bar));
            assertEquals("the label came back with the time switch off", View.INVISIBLE, label.getVisibility());
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
        Settings.KEEP_PROGRESS_BAR.save(false);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        label.setVisibility(View.INVISIBLE);
        assertFalse(ProgressBar.refreshesTime(label, new SeekBar(RuntimeEnvironment.getApplication())));
        assertEquals("the label came back with the bar not kept", View.INVISIBLE, label.getVisibility());
    }

    @Test
    public void withoutTheTimeSwitchTheLabelHidesAndIsNeverRefreshed() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
            label.setVisibility(View.VISIBLE);
            ProgressBar.hideTimeLabel(label);
            assertEquals("the label stayed with the time switch off", View.INVISIBLE, label.getVisibility());
            label.setVisibility(View.VISIBLE);
            assertFalse("the label was refreshed with the time switch off", ProgressBar.refreshesTime(label, null));
        } finally {
            Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        }
        Settings.KEEP_PROGRESS_BAR.save(false);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        label.setVisibility(View.VISIBLE);
        assertFalse("the label was refreshed with the bar not kept", ProgressBar.refreshesTime(label, null));
    }

    /** A reel's scrubber views: the bar and its time label in one parent, both on screen. */
    private static LinearLayout scrubberViews(LinearLayout label, SeekBar bar) {
        LinearLayout reel = new LinearLayout(RuntimeEnvironment.getApplication());
        reel.addView(label);
        reel.addView(bar);
        return reel;
    }

    @Test
    public void aHandOverFacebookLeavesOnTheLastReelHidesTheBarAndItsTimeUntilAReelTakesIt() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        bar.setProgress(62);
        // #120: Up next plays reel b, and Facebook returns before it gives the scrubber b's player.
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        assertEquals("the last reel's bar stayed on screen", View.INVISIBLE, bar.getVisibility());
        assertEquals("the last reel's time stayed on screen", View.INVISIBLE, label.getVisibility());
        // The last reel's update, a player event or a touch path asks for a look that shows the bar.
        assertFalse("the last reel's time was written", ProgressBar.refreshesTime(label, bar));
        assertEquals("the time label came back over the last reel", View.INVISIBLE, label.getVisibility());
        for (int look : new int[] {0, 1, 3}) {
            assertNull("look " + look + " could show the last reel's bar", ProgressBar.lookFor(label, look));
        }
        assertEquals(View.INVISIBLE, bar.getVisibility());

        // Facebook hands the scrubber a reel at last: its light mount runs.
        ProgressBar.mounts(label, null);
        assertEquals("the bar didn't come back once a reel took it", View.VISIBLE, bar.getVisibility());
        Integer passive = 0;
        assertSame("a look was held back once a reel took the bar", passive, ProgressBar.lookFor(label, passive));
        assertTrue("the time didn't come back with the reel's update", ProgressBar.refreshesTime(label, bar));
        assertEquals(View.VISIBLE, label.getVisibility());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LAST_REEL_HIDDEN + " 1"));
        assertTrue(line, line.contains(ProgressBar.LAST_REEL_LOOK + " 3"));
        assertTrue(line, line.contains(ProgressBar.LAST_REEL_BACK + " 1"));
    }

    @Test
    public void aHandOverFacebookFinishesLeavesTheBarAlone() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        // A swipe: Facebook gives the scrubber the next reel's player, which runs the light mount.
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.mounts(label, null);
        ProgressBar.leftOnLastReel();
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertEquals(View.VISIBLE, label.getVisibility());
        Integer active = 1;
        assertSame(active, ProgressBar.lookFor(label, active));
        // The reel the bar already holds: Facebook skips the hand-over, and so does the extension.
        ProgressBar.handsOver(label, bar, "b", "b");
        ProgressBar.leftOnLastReel();
        assertEquals(View.VISIBLE, bar.getVisibility());
        String line = statusLine();
        assertFalse("a finished hand-over hid the bar: " + line, line != null && line.contains(ProgressBar.LAST_REEL_HIDDEN));
    }

    @Test
    public void aReelTheRegistryHasNoScrubberForHidesTheLastReelsBarUntilItsReelIsBack() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        // Reel a is handed the scrubber and plays to 18%.
        ProgressBar.registryAsks(false, 1);
        ProgressBar.handsOver(label, bar, null, "a");
        ProgressBar.mounts(label, null);
        ProgressBar.leftOnLastReel();
        bar.setProgress(18);
        assertEquals(View.VISIBLE, bar.getVisibility());
        // #120: the registry has no scrubber for the next reel and returns before any hand-over.
        ProgressBar.registryAsks(false, 2);
        ProgressBar.noScrubber();
        assertEquals("the last reel's bar stayed on screen", View.INVISIBLE, bar.getVisibility());
        assertEquals("the last reel's time stayed on screen", View.INVISIBLE, label.getVisibility());
        assertNull("a look could show the last reel's bar", ProgressBar.lookFor(label, 1));
        // Back to a: the registry picks the scrubber, which still holds a.
        ProgressBar.registryAsks(false, 1);
        ProgressBar.handsOver(label, bar, "a", "a");
        assertEquals("the bar didn't come back with its own reel", View.VISIBLE, bar.getVisibility());
        Integer active = 1;
        assertSame("a look was held back with the bar's own reel back", active, ProgressBar.lookFor(label, active));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.NO_SCRUBBER_HIDDEN + " 1"));
        assertTrue(line, line.contains(ProgressBar.LAST_REEL_BACK + " 1"));
        assertFalse(line, line.contains(ProgressBar.REGISTRY_HID_EVERY_BAR));

        // Hidden again, then another reel takes the scrubber: its light mount brings the bar back.
        ProgressBar.noScrubber();
        assertEquals(View.INVISIBLE, bar.getVisibility());
        ProgressBar.handsOver(label, bar, "a", "c");
        ProgressBar.mounts(label, null);
        assertEquals("the bar didn't come back once a reel took it", View.VISIBLE, bar.getVisibility());
    }

    @Test
    public void openingAPageReelDoesNotHideTheReelsTabsBarOnReturn() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Object tab = new Object();
        Object page = new Object();
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.asksHandOver(tab, null, null, null, null, null, null, 1, 0);
        ProgressBar.handsOver(label, bar, "a", "a");
        ProgressBar.leftOnLastReel();

        // The Page viewer asks before its scrubber loads. Back resumes the tab with just a passive look.
        ProgressBar.asksHandOver(page, null, null, null, null, null, null, 2, 0);
        ProgressBar.noScrubber();
        LinearLayout pageLabel = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar pageBar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(pageLabel, pageBar);
        ProgressBar.asksHandOver(page, null, null, null, null, null, null, 2, 0);
        ProgressBar.handsOver(pageLabel, pageBar, null, "b");
        ProgressBar.mounts(pageLabel, null);
        ProgressBar.leftOnLastReel();
        assertEquals("the tab's passive look was suppressed", Integer.valueOf(0), ProgressBar.lookFor(label, 0));
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertEquals(View.VISIBLE, label.getVisibility());

        // A card with no scrubber in the tab must still hide the tab's bar, never the Page's.
        ProgressBar.asksHandOver(tab, null, null, null, null, null, null, 3, 1);
        ProgressBar.noScrubber();
        assertEquals(View.INVISIBLE, bar.getVisibility());
        assertEquals(View.INVISIBLE, label.getVisibility());
        assertEquals(View.VISIBLE, pageBar.getVisibility());
        assertEquals(View.VISIBLE, pageLabel.getVisibility());
    }

    @Test
    public void aScrubberLoadingAReelEndsTheHoldOnItsBar() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.registryAsks(false, 1);
        ProgressBar.handsOver(label, bar, null, "a");
        ProgressBar.mounts(label, null);
        ProgressBar.leftOnLastReel();
        // #120: after a refresh the registry has nothing for the reel, then a scrubber loads it directly.
        ProgressBar.noScrubber();
        assertEquals(View.INVISIBLE, bar.getVisibility());
        assertNull("a look could show the last reel's bar", ProgressBar.lookFor(label, 1));
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        Object scrubber = new Object();
        ProgressBar.loads(label, scrubber, "b");
        assertEquals("the hold outlived the load", View.VISIBLE, bar.getVisibility());
        Integer active = 1;
        assertSame("a look was held back after the load", active, ProgressBar.lookFor(label, active));
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the loaded reel's update wasn't run again", 1, runs.size());
        assertSame(scrubber, runs.get(0));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LAST_REEL_BACK + " 1"));
    }

    /** Facebook's side of a hand-over run again: the scrubber's bar info, and every call made. */
    private static final class FakeRegistry implements ProgressBar.HandOverAgain {
        final List<Object[]> handOvers = new ArrayList<>();
        Object info;
        Object builds;

        @Override
        public Object swapBarInfo(Object scrubber, Object next) {
            Object was = info;
            info = next;
            return was;
        }

        @Override
        public void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                             Object origin, Integer key, int index) {
            handOvers.add(new Object[] {registry, context, session, reel, host, surface, origin, key, index});
            assertNull("the registry would skip the reel the bar info holds", info);
            if (builds != null) info = builds;
        }
    }

    private static final Object[] HAND_OVER = {"registry", "context", "session", "reel", "host", "surface", "origin", 7, 3};

    private static void missesHandOver() {
        ProgressBar.missesHandOver(HAND_OVER[0], HAND_OVER[1], HAND_OVER[2], HAND_OVER[3], HAND_OVER[4], HAND_OVER[5],
                HAND_OVER[6], (Integer) HAND_OVER[7], (Integer) HAND_OVER[8]);
    }

    @Test
    public void anUploadKeepsItsBarOnlyForTheSameAttachmentIncludingTheLoadRetry() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Object model = new Object();
        Object other = new Object();
        Object owner = new Object();
        Object scrubber = new Object();
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        Object[] info = {"local video"};
        ProgressBar.handOverAgainForTests = new ProgressBar.HandOverAgain() {
            public Object swapBarInfo(Object target, Object next) {
                assertSame(scrubber, target);
                Object old = info[0];
                info[0] = next;
                return old;
            }

            public String uploadVideoId(Object requested) {
                return requested == model ? "local video" : requested == other ? "other" : null;
            }

            public void handOver(Object registry, Object context, Object session, Object reel, Object host,
                                 Object surface, Object origin, Integer key, int index) {
                assertNull(info[0]);
                ProgressBar.asksHandOver(registry, context, session, reel, host, surface, origin, key, index);
                ProgressBar.handsOver(label, bar, null, null);
                ProgressBar.registryNoId();
                ProgressBar.leftOnLastReel();
            }
        };
        for (boolean retry : new boolean[] {false, true}) {
            for (Object request : new Object[] {model, other, new Object(), null}) {
                if (retry) ProgressBar.missesHandOver(owner, this, this, request, this, this, this, 1, 0);
                ProgressBar.loads(label, scrubber, "local video");
                if (retry) {
                    idle(0);
                } else {
                    ProgressBar.asksHandOver(owner, this, this, request, this, this, this, 1, 0);
                    ProgressBar.handsOver(label, bar, "local video", null);
                    ProgressBar.registryNoId();
                    ProgressBar.leftOnLastReel();
                }
                assertEquals("local video", info[0]);
                boolean same = request == model;
                assertEquals("same=" + same + ", retry=" + retry, same ? View.VISIBLE : View.INVISIBLE, bar.getVisibility());
                assertEquals(same ? Integer.valueOf(0) : null, ProgressBar.lookFor(label, 0));
            }
        }
    }

    @Test
    public void emptyIdsAloneNeverIdentifyAnUpload() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, "", "");
        ProgressBar.registryNoId();
        ProgressBar.leftOnLastReel();
        assertEquals(View.INVISIBLE, bar.getVisibility());
    }

    @Test
    public void aHandOverWithNoScrubberRunsAgainOnceOneLoads() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        FakeRegistry registry = new FakeRegistry();
        registry.info = "loaded";
        registry.builds = "built";
        ProgressBar.handOverAgainForTests = registry;
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        assertTrue("the hand-over ran inside the load", registry.handOvers.isEmpty());
        idle(0);
        assertEquals("the hand-over didn't run again once", 1, registry.handOvers.size());
        assertArrayEquals("the hand-over's arguments changed", HAND_OVER, registry.handOvers.get(0));
        assertEquals("the bar info the hand-over built was lost", "built", registry.info);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.HAND_OVER_AGAIN + " 1"));

        ProgressBar.loads(label, new Object(), "c");
        idle(0);
        assertEquals("a load with nothing missed handed over", 1, registry.handOvers.size());
    }

    @Test
    public void aHandOverThatStopsShortOrThrowsLeavesTheBarInfoTheLoadBuilt() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        FakeRegistry registry = new FakeRegistry();
        registry.info = "loaded";
        ProgressBar.handOverAgainForTests = registry;
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertEquals(1, registry.handOvers.size());
        assertEquals("the load's bar info didn't come back", "loaded", registry.info);

        ProgressBar.handOverAgainForTests = new ProgressBar.HandOverAgain() {
            @Override
            public Object swapBarInfo(Object scrubber, Object next) {
                return registry.swapBarInfo(scrubber, next);
            }

            @Override
            public void handOver(Object r, Object c, Object s, Object u, Object h, Object f, Object o, Integer k, int i) {
                throw new IllegalStateException("Facebook threw");
            }
        };
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertEquals("the load's bar info didn't come back after a throw", "loaded", registry.info);
    }

    @Test
    public void aQueuedRetryCannotBorrowAnotherLoadsBarInfo() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        FakeRegistry registry = new FakeRegistry();
        registry.builds = "stale";
        ProgressBar.handOverAgainForTests = registry;
        Object scrubber = new Object();
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        LinearLayout other = new LinearLayout(RuntimeEnvironment.getApplication());

        for (int change = 0; change < 5; change++) {
            missesHandOver();
            ProgressBar.loads(label, scrubber, "first");
            registry.info = "second";
            if (change == 0) ProgressBar.loads(label, scrubber, "second");
            if (change == 1) ProgressBar.loads(other, scrubber, "second");
            if (change == 2) ProgressBar.loads(label, new Object(), "second");
            if (change == 3) ProgressBar.mounts(label, scrubber);
            if (change == 4) ProgressBar.mounts(label, null);
            idle(0);
            assertTrue("the old request ran after change " + change, registry.handOvers.isEmpty());
            assertEquals("second", registry.info);
        }

        missesHandOver();
        ProgressBar.loads(label, scrubber, "first");
        ProgressBar.loads(other, new Object(), "second");
        idle(0);
        assertEquals("an independent player cancelled the retry", 1, registry.handOvers.size());

        missesHandOver();
        ProgressBar.loads(label, new String("player"), "first");
        ProgressBar.loads(other, new String("player"), "second");
        idle(0);
        assertEquals("equal players still own separate views", 2, registry.handOvers.size());
    }

    @Test
    public void aMissedHandOverWaitsOnlySoLongAndEndsWithARealOne() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        FakeRegistry registry = new FakeRegistry();
        ProgressBar.handOverAgainForTests = registry;
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);

        missesHandOver();
        idle(ProgressBar.MISSED_HAND_OVER_MS);
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertTrue("a late load ran a hand-over that went stale", registry.handOvers.isEmpty());

        missesHandOver();
        ProgressBar.handsOver(label, bar, null, "b");
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertTrue("a hand-over that found a scrubber ran again", registry.handOvers.isEmpty());

        // A newer miss replaces the older one, and its wait isn't cut short by the older one's.
        missesHandOver();
        idle(ProgressBar.MISSED_HAND_OVER_MS - 1);
        missesHandOver();
        idle(1);
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertEquals("the newer miss was dropped with the older", 1, registry.handOvers.size());
    }

    @Test
    public void theFirstReelDoesNotDeferItsBarWhileKept() {
        assertTrue("off, Facebook defers the first reel", ProgressBar.deferFirstReelBar(true));
        assertFalse("later reels never defer", ProgressBar.deferFirstReelBar(false));

        Settings.KEEP_PROGRESS_BAR.save(true);
        assertFalse("kept, the first reel renders its bar right away", ProgressBar.deferFirstReelBar(true));
        assertFalse("later reels stay false and are not counted", ProgressBar.deferFirstReelBar(false));
        assertTrue(statusLine(), statusLine().contains(ProgressBar.FIRST_REEL_SHOWN + " 1"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("paused, Facebook defers again", ProgressBar.deferFirstReelBar(true));
        PauseForTests.resume();

        SettingsContextRule.withoutContext(() ->
                assertTrue("cold before settings, Facebook defers", ProgressBar.deferFirstReelBar(true)));
    }

    private static void asksHandOver() {
        ProgressBar.asksHandOver(HAND_OVER[0], HAND_OVER[1], HAND_OVER[2], HAND_OVER[3], HAND_OVER[4], HAND_OVER[5],
                HAND_OVER[6], (Integer) HAND_OVER[7], (Integer) HAND_OVER[8]);
    }

    /** Facebook's registry run again, which asks first and stops short for want of the player [short] times. */
    private static final class PlayerLater implements ProgressBar.HandOverAgain {
        final List<Object[]> handOvers = new ArrayList<>();
        final int shortTimes;

        PlayerLater(int shortTimes) {
            this.shortTimes = shortTimes;
        }

        @Override
        public Object swapBarInfo(Object scrubber, Object next) {
            return null;
        }

        @Override
        public void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                             Object origin, Integer key, int index) {
            handOvers.add(new Object[] {registry, context, session, reel, host, surface, origin, key, index});
            asksHandOver();
            ProgressBar.registryAsks(false, key);
            if (handOvers.size() <= shortTimes) ProgressBar.registryNoPlayer();
            ProgressBar.leftOnLastReel();
        }
    }

    /** The registry as Facebook runs it for a reel whose player isn't made yet: ask, stop short, end. */
    private static void stopsForThePlayer() {
        asksHandOver();
        ProgressBar.registryAsks(false, (Integer) HAND_OVER[7]);
        ProgressBar.registryNoPlayer();
        ProgressBar.leftOnLastReel();
    }

    @Test
    public void aHandOverStoppedForThePlayerRunsAgainUntilThePlayerIsThere() {
        // #505: the second video's player wasn't made when the registry was asked, nothing asked
        // again, and the bar stayed on the first video.
        Settings.KEEP_PROGRESS_BAR.save(true);
        PlayerLater registry = new PlayerLater(2);
        ProgressBar.handOverAgainForTests = registry;
        stopsForThePlayer();
        idle(ProgressBar.NO_PLAYER_MS - 1);
        assertTrue("the hand-over ran again before its wait", registry.handOvers.isEmpty());
        idle(1);
        assertEquals("the hand-over didn't run again", 1, registry.handOvers.size());
        assertArrayEquals("the hand-over's arguments changed", HAND_OVER, registry.handOvers.get(0));
        idle(ProgressBar.NO_PLAYER_MS * 2);
        assertEquals("the hand-over didn't go on until the player was there", 3, registry.handOvers.size());
        idle(ProgressBar.NO_PLAYER_MS * ProgressBar.NO_PLAYER_TRIES);
        assertEquals("a hand-over that went on ran again", 3, registry.handOvers.size());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.NO_PLAYER_AGAIN + " 3"));
        assertTrue(line, line.contains(ProgressBar.REGISTRY_NO_PLAYER + " 3"));
    }

    @Test
    public void aHandOverStoppedForThePlayerGivesUpAfterItsTries() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        PlayerLater registry = new PlayerLater(Integer.MAX_VALUE);
        ProgressBar.handOverAgainForTests = registry;
        stopsForThePlayer();
        idle(ProgressBar.NO_PLAYER_MS * (ProgressBar.NO_PLAYER_TRIES + 4));
        assertEquals("the hand-over ran again more than its tries", ProgressBar.NO_PLAYER_TRIES, registry.handOvers.size());
    }

    @Test
    public void aHandOverStoppedForThePlayerIsDroppedForAnythingFacebookAsksNext() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        PlayerLater registry = new PlayerLater(0);
        ProgressBar.handOverAgainForTests = registry;
        stopsForThePlayer();
        // The next video swiped to: Facebook asks the registry itself, and that call goes on.
        asksHandOver();
        ProgressBar.registryAsks(false, 8);
        ProgressBar.leftOnLastReel();
        idle(ProgressBar.NO_PLAYER_MS * 4);
        assertTrue("an older hand-over ran over a newer ask", registry.handOvers.isEmpty());

        // A call that hid every bar, found no scrubber, or ended keeps nothing a later stop could run.
        for (int way = 0; way < 3; way++) {
            asksHandOver();
            if (way == 0) ProgressBar.registryAsks(true, 7);
            else if (way == 1) ProgressBar.noScrubber();
            else ProgressBar.leftOnLastReel();
            ProgressBar.registryNoPlayer();
            idle(ProgressBar.NO_PLAYER_MS * 2);
            assertTrue("a stop with no ask running ran a hand-over (" + way + ")", registry.handOvers.isEmpty());
        }
    }

    @Test
    public void aHandOverStoppedForThePlayerRunsAgainOnlyWhileTheBarIsKept() {
        PlayerLater registry = new PlayerLater(0);
        ProgressBar.handOverAgainForTests = registry;
        Settings.KEEP_PROGRESS_BAR.save(false);
        stopsForThePlayer();
        idle(ProgressBar.NO_PLAYER_MS * 2);
        assertTrue("the hand-over ran again with the switch off", registry.handOvers.isEmpty());

        // The switch going off while a run waits drops it too.
        Settings.KEEP_PROGRESS_BAR.save(true);
        stopsForThePlayer();
        Settings.KEEP_PROGRESS_BAR.save(false);
        idle(ProgressBar.NO_PLAYER_MS * 2);
        assertTrue("a waiting hand-over ran after the switch went off", registry.handOvers.isEmpty());
    }

    @Test
    public void aReelWithNoIdIsCountedWhileTheBarIsKept() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ProgressBar.registryNoId();
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.REGISTRY_NO_ID + " 1"));
    }

    @Test
    public void aMissedHandOverIsLeftToFacebookOffOrPaused() {
        FakeRegistry registry = new FakeRegistry();
        ProgressBar.handOverAgainForTests = registry;
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        Settings.KEEP_PROGRESS_BAR.save(false);
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertTrue("the switch is off", registry.handOvers.isEmpty());

        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        idle(0);
        assertTrue("paused", registry.handOvers.isEmpty());
        PauseForTests.resume();

        // Paused between the load and its run: the hand-over stays Facebook's.
        missesHandOver();
        ProgressBar.loads(label, new Object(), "b");
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        idle(0);
        assertTrue("paused before it ran", registry.handOvers.isEmpty());
    }

    @Test
    public void aLoadWithoutAHoldLeavesTheBarAlone() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        bar.setVisibility(View.GONE);
        ProgressBar.loads(label, new Object(), "b");
        assertEquals("a load changed a bar nothing hid", View.GONE, bar.getVisibility());
        ProgressBar.loads(null, new Object(), "b");
    }

    @Test
    public void anOlderScrubbersUnloadLeavesTheNewerHolder() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Object older = new Object();
        Object newer = new Object();
        assertTrue("the older unload took the newer holder", ProgressBar.keepsDefaultHolder(newer, older));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.DEFAULT_HOLDER_KEPT + " 1"));
        assertFalse("a scrubber's own holder stayed past its unload", ProgressBar.keepsDefaultHolder(newer, newer));
        assertFalse("nothing to keep", ProgressBar.keepsDefaultHolder(null, older));
        assertFalse(ProgressBar.keepsDefaultHolder(null, null));
    }

    @Test
    public void facebookClearsTheHolderWithTheSwitchOffOrPaused() {
        Object older = new Object();
        Object newer = new Object();
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertFalse("the switch is off", ProgressBar.keepsDefaultHolder(newer, older));
        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused", ProgressBar.keepsDefaultHolder(newer, older));
    }

    @Test
    public void theRegistrysHideIsCountedAndNothingChangesOffOrPaused() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ProgressBar.registryAsks(true, 3);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.REGISTRY_HID_EVERY_BAR + " 1"));
        // Before any hand-over there's no scrubber to hide.
        ProgressBar.noScrubber();
        assertFalse(statusLine().contains(ProgressBar.NO_SCRUBBER_HIDDEN));

        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, null, "a");
        ProgressBar.mounts(label, null);
        HookStatus.clear();
        Settings.KEEP_PROGRESS_BAR.save(false);
        ProgressBar.registryAsks(true, 3);
        ProgressBar.noScrubber();
        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ProgressBar.registryAsks(true, 3);
        ProgressBar.noScrubber();
        PauseForTests.resume();
        assertEquals("the bar was hidden with the switch off or paused", View.VISIBLE, bar.getVisibility());
        assertEquals(View.VISIBLE, label.getVisibility());
        line = statusLine();
        assertFalse("counted with the switch off or paused: " + line, line != null
                && (line.contains(ProgressBar.REGISTRY_HID_EVERY_BAR) || line.contains(ProgressBar.NO_SCRUBBER_HIDDEN)));
    }

    private static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS);
    }

    /** #120: a press stops the bar's update, and a tap that doesn't seek never started it again. */
    @Test
    public void lettingGoOfAKeptBarRunsItsUpdateAgain() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        Object scrubber = new Object();
        ProgressBar.barReleased(scrubber, bar);
        assertTrue("the update ran before a seek could land", runs.isEmpty());
        idle(ProgressBar.BAR_RELEASE_MS);
        assertEquals(1, runs.size());
        assertSame(scrubber, runs.get(0));
        idle(10 * ProgressBar.BAR_RELEASE_MS);
        assertEquals("one release runs it once, and the update goes on by itself", 1, runs.size());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.BAR_RELEASE + " 1"));
    }

    @Test
    public void aNewPressOnTheBarTakesOverFromALastRelease() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        ProgressBar.barReleased(new Object(), bar);
        bar.setPressed(true);
        idle(ProgressBar.BAR_RELEASE_MS);
        assertTrue("the update ran under a new press", runs.isEmpty());
        bar.setPressed(false);
        Object scrubber = new Object();
        ProgressBar.barReleased(scrubber, bar);
        idle(ProgressBar.BAR_RELEASE_MS);
        assertEquals(1, runs.size());
        assertSame(scrubber, runs.get(0));
    }

    @Test
    public void lettingGoOfTheBarIsLeftToFacebookOffOrPaused() {
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        Settings.KEEP_PROGRESS_BAR.save(false);
        ProgressBar.barReleased(new Object(), bar);
        idle(ProgressBar.BAR_RELEASE_MS);
        assertTrue("the update ran with the switch off", runs.isEmpty());
        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ProgressBar.barReleased(new Object(), bar);
        idle(ProgressBar.BAR_RELEASE_MS);
        assertTrue("the update ran under Pause", runs.isEmpty());
    }

    @Test
    public void aThrowingUpdateAfterAReleaseStaysOutOfFacebook() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ProgressBar.updateAgainForTests = scrubber -> {
            throw new IllegalStateException("Facebook moved");
        };
        ProgressBar.barReleased(new Object(), new SeekBar(RuntimeEnvironment.getApplication()));
        idle(ProgressBar.BAR_RELEASE_MS);
    }

    /**
     * #575: a press stops the bar's update, and the one run after the release can come while the seek
     * is still landing or the scrubber is still marked as scrolling. It draws nothing, the update stops
     * for good, and the time sat at 0:00 with the bar still. A release on a scrubber seen loading with a
     * time label is watched like a load until its update draws, the stuck scroll ended from the second run.
     */
    @Test
    public void aReleaseWhoseUpdateDrawsNothingRunsItAgainUntilItDraws() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        List<Object> runs = new ArrayList<>();
        List<Object> ended = new ArrayList<>();
        boolean[] draws = {true};
        ProgressBar.updateAgainForTests = ran -> {
            runs.add(ran);
            if (draws[0]) ProgressBar.refreshesTime(label, bar);
        };
        ProgressBar.endScrollForTests = ran -> {
            ended.add(ran);
            return false;
        };
        ProgressBar.loads(label, scrubber, "a");
        idle(ProgressBar.UPDATE_CHECK_MS + 10);
        assertEquals("the load's update didn't draw at its first run", 1, runs.size());

        draws[0] = false;
        ProgressBar.barReleased(scrubber, bar);
        idle(ProgressBar.BAR_RELEASE_MS + 10);
        assertEquals(2, runs.size());
        idle(2 * ProgressBar.UPDATE_CHECK_MS + 10);
        assertEquals("an update that drew nothing after the release didn't run again", 4, runs.size());
        assertEquals("the scroll wasn't ended for the release's second run", Collections.singletonList(scrubber), ended);

        draws[0] = true;
        idle(ProgressBar.UPDATE_CHECK_MS + 10);
        int drew = runs.size();
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran on after it drew", drew, runs.size());
        for (Object ran : runs) assertSame(scrubber, ran);
    }

    @Test
    public void anAlreadyPlayingReelCanKeepMovingWhenThePlayerFlagStaysOffAfterASeek() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        ProgressBar.updateAgainForTests = ignored -> { };
        ProgressBar.loads(label, scrubber, "a");
        assertFalse(ProgressBar.checkReleasedBar(scrubber));

        ProgressBar.barReleased(scrubber, bar);
        assertFalse("the seek is still landing", ProgressBar.checkReleasedBar(scrubber));
        idle(ProgressBar.BAR_RELEASE_MS + 10);
        assertTrue(ProgressBar.checkReleasedBar(scrubber));
        assertFalse("no player", ProgressBar.movingAfterRelease(-1));
        assertFalse("a single position may be paused", ProgressBar.movingAfterRelease(4633));
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertTrue(ProgressBar.checkReleasedBar(scrubber));
        assertTrue(ProgressBar.movingAfterRelease(5055));
        ProgressBar.refreshesTime(label, bar);
        assertFalse(ProgressBar.checkReleasedBar(new Object()));
        assertTrue(ProgressBar.checkReleasedBar(scrubber));
        assertTrue("two ticks can read the same frame", ProgressBar.movingAfterRelease(5055));
        idle(1100);
        assertFalse("a paused video stops scheduling", ProgressBar.movingAfterRelease(5055));
        assertFalse("a backward jump alone is no evidence of playback", ProgressBar.movingAfterRelease(2200));
        bar.setPressed(true);
        assertFalse(ProgressBar.checkReleasedBar(scrubber));
        bar.setPressed(false);
        ProgressBar.barPressed(bar);
        assertFalse(ProgressBar.checkReleasedBar(scrubber));
        ProgressBar.barReleased(scrubber, bar);
        idle(ProgressBar.BAR_RELEASE_MS + 10);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(ProgressBar.checkReleasedBar(scrubber));
        PauseForTests.resume();
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertFalse(ProgressBar.checkReleasedBar(scrubber));
        Settings.KEEP_PROGRESS_BAR.save(true);
        ProgressBar.barReleased(scrubber, bar);
        ProgressBar.loads(label, scrubber, "b");
        idle(ProgressBar.BAR_RELEASE_MS + 10);
        assertTrue(ProgressBar.checkReleasedBar(scrubber));
        assertFalse("a new reel took the same bar", ProgressBar.movingAfterRelease(9000));
    }

    /** A reel only swiped to, whose player says not ready while it plays on (#575). */
    @Test
    public void aReelThatDrewOnlyItsStartKeepsGoingUntilItsBarMoves() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(0);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        int[] at = {0};
        int[] runs = {0};
        // Facebook's update as patched: the player is never ready, so only a moving position draws.
        ProgressBar.updateAgainForTests = ran -> {
            runs[0]++;
            if (!ProgressBar.checkReleasedBar(ran) || !ProgressBar.movingAfterRelease(at[0])) return;
            bar.setProgress(at[0] / 100);
            ProgressBar.refreshesTime(label, bar);
        };
        ProgressBar.loads(label, scrubber, "a");
        ProgressBar.refreshesTime(label, bar);
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
        assertTrue("the watch ended on a draw at 0:00", runs[0] >= 2);
        assertEquals("a reel that isn't playing moved", 0, bar.getProgress());

        at[0] = 900;
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the bar didn't follow the playing reel", 9, bar.getProgress());
        int drew = runs[0];
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran on after the bar moved", drew, runs[0]);
    }

    private static SeekBar barAt(int progress) {
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        bar.setMax(1000);
        bar.setProgress(progress);
        return bar;
    }

    /** The seek request the reel bar's release makes, let go at [progress] of 1000. */
    private static Object releasedAt(int progress) {
        ProgressBar.barReleased(new Object(), barAt(progress));
        Object request = new Object();
        ProgressBar.scrubberSeek(request, progress);
        return request;
    }

    private static List<String> recordLiveRewinds() {
        List<String> calls = new ArrayList<>();
        ProgressBar.liveRewoundForTests = (player, rewound) -> calls.add(player + " " + rewound);
        return calls;
    }

    /** #482: the reel bar's seek on a live video goes through, the video marked rewound first, with the switch either way. */
    @Test
    public void aLiveSeekFromTheReelBarIsLetThroughRewound() {
        List<String> calls = recordLiveRewinds();
        for (boolean kept : new boolean[] {false, true}) {
            Settings.KEEP_PROGRESS_BAR.save(kept);
            calls.clear();
            Object request = releasedAt(400);
            assertFalse("the seek was still skipped, kept " + kept, ProgressBar.liveSeekRefused(1, request, "player"));
            assertEquals(Collections.singletonList("player true"), calls);
            assertTrue("asked again, the request is Facebook's to answer", ProgressBar.liveSeekRefused(1, request, "player"));
            assertEquals(1, calls.size());
        }
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_SEEK + " 2"));
    }

    /** #482: let go at the bar's end, the video is marked live again and the skip stands, which takes it back to live. */
    @Test
    public void aLiveBarLetGoAtItsEndGoesBackToLive() {
        List<String> calls = recordLiveRewinds();
        Object request = releasedAt(1000);
        assertTrue("a seek to the end went through", ProgressBar.liveSeekRefused(1, request, "player"));
        assertEquals(Collections.singletonList("player false"), calls);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_EDGE + " 1"));
    }

    @Test
    public void theEndOfOneReleaseIsntCarriedToTheNextRequest() {
        List<String> calls = recordLiveRewinds();
        releasedAt(1000);
        Object next = new Object();
        ProgressBar.scrubberSeek(next, 100);
        assertFalse(ProgressBar.liveSeekRefused(1, next, "player"));
        assertEquals(Collections.singletonList("player true"), calls);
    }

    /** A video that isn't live, and any seek the reel bar's release didn't make, keep Facebook's answer untouched. */
    @Test
    public void aSeekThatIsntLiveOrTheReelBarsIsLeftToFacebook() {
        List<String> calls = recordLiveRewinds();
        Object request = releasedAt(400);
        assertFalse(ProgressBar.liveSeekRefused(0, request, "player"));
        assertTrue("the request kept its mark past an answer", ProgressBar.liveSeekRefused(1, request, "player"));
        assertTrue(ProgressBar.liveSeekRefused(1, new Object(), "player"));
        assertTrue(ProgressBar.liveSeekRefused(1, releasedAt(400), null));
        assertTrue(calls.isEmpty());
    }

    @Test
    public void aLiveSeekUnderPauseKeepsFacebooksSkip() {
        List<String> calls = recordLiveRewinds();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue(ProgressBar.liveSeekRefused(1, releasedAt(400), "player"));
        assertTrue(calls.isEmpty());
    }

    @Test
    public void aThrowingLiveRewindKeepsFacebooksSkip() {
        ProgressBar.liveRewoundForTests = (player, rewound) -> {
            throw new IllegalStateException("Facebook moved");
        };
        assertTrue(ProgressBar.liveSeekRefused(1, releasedAt(400), "player"));
    }

    /** The player's engine in its place: [offset] is the live offset it reports, and the flag returned the player's own for it. */
    private static AtomicBoolean liveStream(long offset) {
        AtomicBoolean shift = new AtomicBoolean();
        ProgressBar.liveStreamForTests = new ProgressBar.LiveStream() {
            @Override
            public long offset(Object player) {
                return offset;
            }

            @Override
            public AtomicBoolean shift(Object player) {
                return shift;
            }
        };
        return shift;
    }

    /**
     * #482: search results open some live videos with settings that say they aren't live, so the
     * handler lets the reel bar's seek through and the player stayed at the live edge. One whose
     * engine reports a live offset is marked rewound first, and the seek adds the offset, as the
     * full player's does, with the switch either way.
     */
    @Test
    public void aLiveStreamTheHandlerCallsNotLiveSeeksRewound() {
        List<String> calls = recordLiveRewinds();
        for (boolean kept : new boolean[] {false, true}) {
            Settings.KEEP_PROGRESS_BAR.save(kept);
            calls.clear();
            AtomicBoolean shift = liveStream(112_066);
            assertFalse("the seek was skipped, kept " + kept, ProgressBar.liveSeekRefused(0, releasedAt(400), "player"));
            assertEquals(Collections.singletonList("player true"), calls);
            assertTrue("the seek doesn't add the live offset, kept " + kept, shift.get());
        }
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_STREAM_SEEK + " 2"));
    }

    /** #482: let go at the bar's end, that live video is marked live again, and its seek still goes through. */
    @Test
    public void aLiveStreamLetGoAtItsEndGoesBackToLive() {
        List<String> calls = recordLiveRewinds();
        AtomicBoolean shift = liveStream(112_066);
        assertFalse(ProgressBar.liveSeekRefused(0, releasedAt(1000), "player"));
        assertEquals(Collections.singletonList("player false"), calls);
        assertTrue(shift.get());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_EDGE + " 1"));
    }

    /** A reel with no live offset, a seek the reel bar didn't make, no player and Pause leave the seek as Facebook made it. */
    @Test
    public void aSeekWithNoLiveOffsetIsLeftToFacebook() {
        List<String> calls = recordLiveRewinds();
        AtomicBoolean none = liveStream(0);
        assertFalse(ProgressBar.liveSeekRefused(0, releasedAt(400), "player"));
        assertFalse(none.get());
        AtomicBoolean shift = liveStream(112_066);
        assertFalse(ProgressBar.liveSeekRefused(0, new Object(), "player"));
        assertFalse(ProgressBar.liveSeekRefused(0, releasedAt(400), null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(ProgressBar.liveSeekRefused(0, releasedAt(400), "player"));
        assertTrue(calls.isEmpty());
        assertFalse(shift.get());
    }

    @Test
    public void aThrowingLiveOffsetLeavesTheSeekAlone() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.liveStreamForTests = new ProgressBar.LiveStream() {
            @Override
            public long offset(Object player) {
                throw new IllegalStateException("Facebook moved");
            }

            @Override
            public AtomicBoolean shift(Object player) {
                return null;
            }
        };
        assertFalse(ProgressBar.liveSeekRefused(0, releasedAt(400), "player"));
        assertTrue(calls.isEmpty());
    }

    /**
     * #482: the scrubber search results open a live video with sends its bar's seek straight to the
     * player, past the seek handler, and the player marks the video rewound first so the seek goes through.
     */
    @Test
    public void theScrubbersBarSeekOnALiveVideoIsLetThroughRewound() {
        List<String> calls = recordLiveRewinds();
        for (boolean kept : new boolean[] {false, true}) {
            Settings.KEEP_PROGRESS_BAR.save(kept);
            calls.clear();
            ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
            assertEquals("kept " + kept, Collections.singletonList("player true"), calls);
        }
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_BAR_SEEK + " 2"));
    }

    /** Any other seek on a live video, and one with no player, stay Facebook's to skip. */
    @Test
    public void anotherSeekOnALiveVideoIsLeftToFacebook() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_USER, "player");
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_PLAYER, "player");
        ProgressBar.liveBarSeek("BY_SEEKBAR_CONTROLLER", "player");
        ProgressBar.liveBarSeek(null, "player");
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, null);
        assertTrue(calls.toString(), calls.isEmpty());
    }

    /** The reel bar's seek the handler let through reaches the player already rewound, so it isn't marked twice. */
    @Test
    public void aSeekTheHandlerLetThroughIsntRewoundAgain() {
        List<String> calls = recordLiveRewinds();
        assertFalse(ProgressBar.liveSeekRefused(1, releasedAt(400), "player"));
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Collections.singletonList("player true"), calls);
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals("the next bar seek is the scrubber's own", Arrays.asList("player true", "player true"), calls);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_SEEK + " 1"));
        assertTrue(line, line.contains(ProgressBar.LIVE_BAR_SEEK + " 1"));
    }

    @Test
    public void theScrubbersBarSeekUnderPauseKeepsFacebooksSkip() {
        List<String> calls = recordLiveRewinds();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertTrue(calls.isEmpty());
    }

    @Test
    public void aThrowingRewindForTheScrubbersBarStaysOutOfFacebook() {
        ProgressBar.liveRewoundForTests = (player, rewound) -> {
            throw new IllegalStateException("Facebook moved");
        };
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
    }

    /** #482: the scrubber's bar let go at its end marks the video live again, so the player skips the seek and stays live. */
    @Test
    public void theScrubbersBarLetGoAtItsEndGoesBackToLive() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.barReleased(new Object(), barAt(1000));
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Collections.singletonList("player false"), calls);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.LIVE_EDGE + " 1"));
        assertFalse(line, line.contains(ProgressBar.LIVE_BAR_SEEK));
    }

    @Test
    public void theScrubbersBarLetGoShortOfItsEndIsLetThroughRewound() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.barReleased(new Object(), barAt(400));
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Collections.singletonList("player true"), calls);
    }

    /** One release at the end goes back to live once, and the next bar seek is the scrubber's own again. */
    @Test
    public void theEndOfOneBarReleaseIsntCarriedToTheNextBarSeek() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.barReleased(new Object(), barAt(1000));
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Arrays.asList("player false", "player true"), calls);
    }

    /** A bar seek long after the bar was let go at its end isn't that release's, so it's let through rewound. */
    @Test
    public void aBarSeekLongAfterTheReleaseAtTheEndIsLetThroughRewound() {
        List<String> calls = recordLiveRewinds();
        ProgressBar.barReleased(new Object(), barAt(1000));
        ShadowSystemClock.advanceBy(ProgressBar.BAR_SEEK_AFTER_RELEASE_MS + 1, TimeUnit.MILLISECONDS);
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Collections.singletonList("player true"), calls);
    }

    /**
     * A release at the end goes through the seek handler and, with seeks still in flight, the scrubber's
     * own bar seek later too. The handler leaves it live, and the bar seek after it mustn't rewind it.
     */
    @Test
    public void aBarLetGoAtItsEndStaysLiveThroughBothOfItsSeeks() {
        List<String> calls = recordLiveRewinds();
        assertTrue(ProgressBar.liveSeekRefused(1, releasedAt(1000), "player"));
        ProgressBar.liveBarSeek(FrameStepForTests.Trigger.BY_SEEKBAR_CONTROLLER, "player");
        assertEquals(Arrays.asList("player false", "player false"), calls);
    }

    @Test
    public void aReelNothingDrewSinceItsMountHasItsUpdateRunAgainUntilItDraws() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        // #120: a double swipe hands the scrubber reel c, and its update stops before it draws c.
        ProgressBar.handsOver(label, bar, "b", "c");
        ProgressBar.mounts(label, scrubber);
        idle(ProgressBar.UPDATE_CHECK_MS - 1);
        assertTrue("the update ran again before the first check", runs.isEmpty());
        idle(1);
        assertEquals("the stopped update didn't run again", Collections.singletonList(scrubber), runs);
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran once per check until c drew", 2, runs.size());
        // The update finds c's position at last and moves the bar.
        ProgressBar.refreshesTime(label, bar);
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran again after c drew", 2, runs.size());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.UPDATE_AGAIN + " 2"));
    }

    /**
     * Facebook's registry for #575: each reel that shows has it pick the one scrubber, hand that the
     * reel unless it holds it already, and mount it. A hand-over the extension runs again goes the
     * same way. Not marked as an override, so it compiles against an extension without it.
     */
    private static final class SwipeRegistry implements ProgressBar.HandOverAgain {
        final LinearLayout label;
        final SeekBar bar;
        final Object scrubber = new Object();
        /** The reel the scrubber holds. */
        String held;
        /** The reels the extension had the registry hand over again. */
        final List<Object> again = new ArrayList<>();

        SwipeRegistry(LinearLayout label, SeekBar bar) {
            this.label = label;
            this.bar = bar;
        }

        /** [reel] shows, and Facebook asks its registry to hand the scrubber that reel. */
        void shows(String reel) {
            ProgressBar.asksHandOver("registry", "context", "session", reel, "host", "surface", "origin", 7, 3);
            ProgressBar.registryAsks(false, null);
            ProgressBar.handsOver(label, bar, held, reel);
            if (!reel.equals(held)) {
                held = reel;
                ProgressBar.mounts(label, scrubber);
            }
            ProgressBar.leftOnLastReel();
        }

        @Override
        public Object swapBarInfo(Object scrubber, Object info) {
            return null;
        }

        @Override
        public void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                             Object origin, Integer key, int index) {
            assertEquals("the hand-over ran on other arguments than Facebook's",
                    Arrays.asList("registry", "context", "session", "host", "surface", "origin", 7, 3),
                    Arrays.asList(registry, context, session, host, surface, origin, key, index));
            again.add(reel);
            shows((String) reel);
        }
    }

    /** The registry for [label] and [bar], with reel players read as the stand-ins in the Reels viewer. */
    private static SwipeRegistry swipeRegistry(LinearLayout label, SeekBar bar) {
        SwipeRegistry registry = new SwipeRegistry(label, bar);
        ProgressBar.handOverAgainForTests = registry;
        ProgressBar.updateAgainForTests = scrubber -> { };
        BackgroundPlay.reader = BackgroundPlayForTests.READER;
        TapToPlay.origins = player -> "newsfeed::fb_shorts_viewer";
        return registry;
    }

    /** A playing player of the reel with id [video]. */
    private static BackgroundPlayForTests.Player reelPlayer(String video) {
        BackgroundPlayForTests.Player player = new BackgroundPlayForTests.Player();
        player.video = video;
        return player;
    }

    /**
     * #575 (591, 2026-12-24): a reel's bar was dragged, then the viewer went back a reel and on again,
     * and Facebook never asked its registry for the reel swiped back to. The scrubber stayed on the
     * reel swiped away from, its time and length over the reel playing, standing still once that reel
     * paused. Once the reel plays, the hand-over Facebook asked for it the first time runs again, and
     * a bar hidden for holding the reel swiped away from comes back with it (#738).
     */
    @Test
    public void aReelSwipedBackToWithNoHandOverIsHandedTheBarOnceItPlays() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            activity.setContentView(scrubberViews(label, bar));
            idle(1000);
            SwipeRegistry registry = swipeRegistry(label, bar);
            BackgroundPlayForTests.Player baby = reelPlayer("baby");
            BackgroundPlayForTests.Player body = reelPlayer("body");
            // baby plays, the viewer goes back to body, and body's bar is dragged.
            registry.shows("baby");
            ProgressBar.reelPlays(baby);
            idle(ProgressBar.PLAY_LOOK_MS);
            baby.playing = false;
            registry.shows("body");
            ProgressBar.reelPlays(body);
            idle(ProgressBar.PLAY_LOOK_MS);
            ProgressBar.barReleased(registry.scrubber, bar);
            idle(1000);
            assertEquals("a reel Facebook handed the bar was handed it again", Collections.emptyList(), registry.again);
            // On to baby again, and the registry isn't asked: the scrubber still holds body.
            body.playing = false;
            baby.playing = true;
            // Tap to play's start hook sees every start.
            assertTrue(TapToPlay.allowStart(baby, TapToPlayForTests.Trigger.BY_SHORT_FORM_VIDEO_FULLY_VISIBLE));
            assertTrue("the bar left on body wasn't hidden", ProgressBar.strandedOn(label, bar));
            idle(ProgressBar.PLAY_LOOK_MS - 1);
            assertEquals("the bar went to baby before Facebook's own hand-over had its time", Collections.emptyList(), registry.again);
            idle(1);
            assertEquals("the bar stayed with the reel swiped away from", Collections.singletonList("baby"), registry.again);
            assertEquals("baby", registry.held);
            assertEquals("the bar hidden for holding body stayed hidden", View.VISIBLE, bar.getVisibility());
            String line = statusLine();
            assertTrue(line, line.contains(ProgressBar.PLAYING_HANDED + " 1"));
            // It holds baby now, so baby playing on asks for nothing more.
            ProgressBar.reelPlays(baby);
            idle(ProgressBar.PLAY_LOOK_MS);
            assertEquals(Collections.singletonList("baby"), registry.again);
        } finally {
            window.pause().stop().destroy();
        }
    }

    /** What happens after baby and then body showed, with the registry's pick left on body and baby playing. */
    private interface Swipe {
        void run(SwipeRegistry registry, BackgroundPlayForTests.Player baby);
    }

    /** The reels handed over again by the time every look after [swipe] ran, with the bar on screen when [shown]. */
    private static List<Object> handedOnPlay(boolean shown, Swipe swipe) {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            LinearLayout views = scrubberViews(label, bar);
            if (shown) activity.setContentView(views);
            idle(1000);
            SwipeRegistry registry = swipeRegistry(label, bar);
            BackgroundPlayForTests.Player baby = reelPlayer("baby");
            registry.shows("baby");
            registry.shows("body");
            swipe.run(registry, baby);
            idle(2 * ProgressBar.PLAY_LOOK_MS);
            return registry.again;
        } finally {
            PauseForTests.resume();
            ProgressBar.forgetWatchesForTests();
            ProgressBar.forgetHandOversForTests();
            window.pause().stop().destroy();
        }
    }

    @Test
    public void onlyAReelPlayingOnScreenWhileTheBarHoldsAnotherIsHandedItAgain() {
        assertEquals("the reel playing wasn't handed the bar", Collections.singletonList("baby"),
                handedOnPlay(true, (registry, baby) -> ProgressBar.reelPlays(baby)));
        assertEquals("a reel swiped past was handed the bar", Collections.emptyList(), handedOnPlay(true, (registry, baby) -> {
            ProgressBar.reelPlays(baby);
            baby.playing = false;
        }));
        assertEquals("a reel the registry was never asked for was handed the bar", Collections.emptyList(),
                handedOnPlay(true, (registry, baby) -> ProgressBar.reelPlays(reelPlayer("never shown"))));
        assertEquals("a reel Facebook handed the bar itself was handed it again", Collections.emptyList(),
                handedOnPlay(true, (registry, baby) -> {
                    ProgressBar.reelPlays(baby);
                    registry.shows("baby");
                }));
        assertEquals("a video outside Reels was handed the bar", Collections.emptyList(), handedOnPlay(true, (registry, baby) -> {
            TapToPlay.origins = player -> "newsfeed::newsfeed";
            ProgressBar.reelPlays(baby);
        }));
        assertEquals("a bar off screen was handed to a reel", Collections.emptyList(),
                handedOnPlay(false, (registry, baby) -> ProgressBar.reelPlays(baby)));
        assertEquals("a reel was handed the bar with the switch off", Collections.emptyList(), handedOnPlay(true, (registry, baby) -> {
            Settings.KEEP_PROGRESS_BAR.save(false);
            ProgressBar.reelPlays(baby);
        }));
        assertEquals("a reel was handed the bar while paused", Collections.emptyList(), handedOnPlay(true, (registry, baby) -> {
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            ProgressBar.reelPlays(baby);
        }));
    }

    /**
     * Facebook's registry for #632: its hand-over of the reel a scrubber holds, as a swipe back runs
     * it, with the bar info taken away so it doesn't skip, and every call of the hand-over kept
     * before. It reaches the light mount, or with {@code mounts} false stops short for a player that
     * isn't made yet. Not marked as an override, so it compiles against an extension without it.
     */
    private static final class HeldRegistry implements ProgressBar.HandOverAgain {
        final LinearLayout label;
        final SeekBar bar;
        final boolean mounts;
        final List<Object> held = new ArrayList<>();
        final List<Object[]> asked = new ArrayList<>();
        /** The bar info the scrubber's load built. */
        Object info = "loaded";

        HeldRegistry(LinearLayout label, SeekBar bar, boolean mounts) {
            this.label = label;
            this.bar = bar;
            this.mounts = mounts;
        }

        @Override
        public Object swapBarInfo(Object scrubber, Object next) {
            Object was = info;
            info = next;
            return was;
        }

        @Override
        public void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                             Object origin, Integer key, int index) {
            asked.add(new Object[] {registry, context, session, reel, host, surface, origin, key, index});
        }

        public void handOverHeld(Object scrubber) {
            held.add(scrubber);
            assertNull("the registry would skip the reel the bar info holds", info);
            ProgressBar.asksHandOver(HAND_OVER[0], HAND_OVER[1], HAND_OVER[2], HAND_OVER[3], HAND_OVER[4], HAND_OVER[5],
                    HAND_OVER[6], null, 0);
            ProgressBar.registryAsks(false, null);
            ProgressBar.handsOver(label, bar, null, "a");
            if (mounts) {
                ProgressBar.mounts(label, scrubber);
            } else {
                ProgressBar.registryNoPlayer();
            }
            ProgressBar.leftOnLastReel();
            if (mounts) info = "built";
        }
    }

    /** What to do to a scrubber's views, attached to a window, before the watch's checks run. */
    private interface OnViews {
        void run(LinearLayout label, SeekBar bar);
    }

    /**
     * The scrubbers [registry]'s hand-over was asked for after [onViews] on a time label and bar,
     * attached to an activity's window when [shown], once every check of the watch has run.
     */
    private static List<Object> handedAgain(boolean shown, OnViews onViews) {
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            LinearLayout views = scrubberViews(label, bar);
            if (shown) activity.setContentView(views);
            idle(1000);
            HeldRegistry registry = new HeldRegistry(label, bar, true);
            ProgressBar.handOverAgainForTests = registry;
            ProgressBar.updateAgainForTests = scrubber -> { };
            onViews.run(label, bar);
            idle((ProgressBar.UPDATE_CHECKS + 2) * ProgressBar.UPDATE_CHECK_MS);
            return registry.held;
        } finally {
            ProgressBar.forgetWatchesForTests();
            ProgressBar.forgetHandOversForTests();
            window.pause().stop().destroy();
        }
    }

    /**
     * #632: a feed video opened full screen binds its scrubber with no hand-over, and Facebook then
     * moved the player to another view, reloading the scrubber on the same reel with a bus that has no
     * player. The bar never drew, the time stayed at 0:00 and a drag seeked nothing, until a swipe to
     * another video and back had the registry hand the reel over again. A reload on screen that still
     * drew nothing at the watch's second check now has the registry hand the scrubber its reel again,
     * once, and the bar info the hand-over built stays.
     */
    @Test
    public void aReloadOnScreenThatDrawsNothingIsHandedItsReelAgain() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            activity.setContentView(scrubberViews(label, bar));
            idle(1000);
            HeldRegistry registry = new HeldRegistry(label, bar, true);
            ProgressBar.handOverAgainForTests = registry;
            List<Object> runs = new ArrayList<>();
            ProgressBar.updateAgainForTests = runs::add;
            Object scrubber = new Object();
            // The viewer loads the video, then Facebook moves its player twice, reloading the scrubber.
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
            idle(ProgressBar.UPDATE_CHECK_MS);
            assertTrue("the registry was asked before the reload's update had its chance", registry.held.isEmpty());
            assertEquals(1, runs.size());
            idle(ProgressBar.UPDATE_CHECK_MS);
            assertEquals("the reload that drew nothing wasn't handed its reel again", Collections.singletonList(scrubber), registry.held);
            assertEquals("the bar info the hand-over built didn't stay", "built", registry.info);
            assertTrue("a hand-over the extension asked for was kept to run again", registry.asked.isEmpty());
            assertEquals(View.VISIBLE, bar.getVisibility());
            assertEquals(View.VISIBLE, label.getVisibility());
            // The hand-over's mount watches the scrubber from here, and asks for nothing more.
            idle((ProgressBar.UPDATE_CHECKS + 2) * ProgressBar.UPDATE_CHECK_MS);
            assertEquals("the reel was handed over again more than once", 1, registry.held.size());
            assertTrue("the mount's watch stopped running the update", runs.size() > 2);
        } finally {
            window.pause().stop().destroy();
        }
    }

    @Test
    public void onlyAReloadOnScreenThatDrawsNothingIsHandedItsReelAgain() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Object scrubber = new Object();
        assertEquals("a first load was handed its reel again", Collections.emptyList(),
                handedAgain(true, (label, bar) -> ProgressBar.loads(label, scrubber, "a")));
        assertEquals("a load of another reel was handed its reel again", Collections.emptyList(), handedAgain(true, (label, bar) -> {
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "b");
        }));
        assertEquals("another scrubber's load was handed its reel again", Collections.emptyList(), handedAgain(true, (label, bar) -> {
            ProgressBar.loads(label, new Object(), "a");
            ProgressBar.loads(label, scrubber, "a");
        }));
        assertEquals("a load after a hand-over's mount was handed its reel again", Collections.emptyList(), handedAgain(true, (label, bar) -> {
            ProgressBar.handsOver(label, bar, null, "a");
            ProgressBar.mounts(label, scrubber);
            ProgressBar.loads(label, scrubber, "a");
        }));
        assertEquals("a reload that drew was handed its reel again", Collections.emptyList(), handedAgain(true, (label, bar) -> {
            ProgressBar.updateAgainForTests = ran -> ProgressBar.refreshesTime(label, bar);
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
        }));
        assertEquals("a reload off screen was handed its reel again", Collections.emptyList(), handedAgain(false, (label, bar) -> {
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
        }));
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertEquals("off, a reload was handed its reel again", Collections.emptyList(), handedAgain(true, (label, bar) -> {
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
        }));
    }

    /**
     * #632: the registry's hand-over the extension asked for stops short when the reel's player isn't
     * made yet. That hand-over was of the reel the scrubber still holds, so the bar isn't hidden as
     * one left on the last reel, the bar info the load built comes back, and nothing is kept to run
     * the hand-over again.
     */
    @Test
    public void aHandOverAgainThatStopsShortLeavesTheBarAsItWas() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
        try {
            Activity activity = window.get();
            LinearLayout label = new LinearLayout(activity);
            SeekBar bar = new SeekBar(activity);
            activity.setContentView(scrubberViews(label, bar));
            idle(1000);
            HeldRegistry registry = new HeldRegistry(label, bar, false);
            ProgressBar.handOverAgainForTests = registry;
            ProgressBar.updateAgainForTests = ran -> { };
            Object scrubber = new Object();
            ProgressBar.loads(label, scrubber, "a");
            ProgressBar.loads(label, scrubber, "a");
            idle(2 * ProgressBar.UPDATE_CHECK_MS);
            assertEquals("the reload that drew nothing wasn't handed its reel again", 1, registry.held.size());
            assertEquals("the load's bar info didn't come back", "loaded", registry.info);
            assertEquals("the bar was hidden as left on the last reel", View.VISIBLE, bar.getVisibility());
            assertEquals("the time was hidden as left on the last reel", View.VISIBLE, label.getVisibility());
            Integer active = 1;
            assertSame("a look was held back", active, ProgressBar.lookFor(label, active));
            idle(ProgressBar.NO_PLAYER_MS * (ProgressBar.NO_PLAYER_TRIES + 2));
            assertTrue("the hand-over asked for was run again for its player", registry.asked.isEmpty());
            assertEquals("the reel was handed over again more than once", 1, registry.held.size());
        } finally {
            window.pause().stop().destroy();
        }
    }

    /**
     * #426: a feed reel tapped and swiped away quickly left one list counted as scrolling, and the
     * next reel's scrubber, loaded meanwhile, stayed marked as hidden for that scroll, so its time
     * sat at 0:00. From the watch's second check the scroll is ended for a scrubber still marked,
     * before its update runs.
     */
    @Test
    public void aReelStillMarkedAsScrollingHasTheScrollEndedFromTheSecondCheck() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        List<String> calls = new ArrayList<>();
        boolean[] marked = {true};
        ProgressBar.endScrollForTests = asked -> {
            assertSame(scrubber, asked);
            calls.add("end " + marked[0]);
            boolean was = marked[0];
            marked[0] = false;
            return was;
        };
        ProgressBar.updateAgainForTests = asked -> calls.add("update");
        ProgressBar.mounts(label, scrubber);
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the first check, right after a swipe, asked about the scroll", Collections.singletonList("update"), calls);
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the scroll wasn't ended before the update ran", Arrays.asList("update", "end true", "update"), calls);
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.SCROLL_ENDED + " 1"));
        // The update didn't draw yet: later checks ask again and find nothing marked.
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals(Arrays.asList("update", "end true", "update", "end false", "update"), calls);
        line = statusLine();
        assertTrue("an unmarked scrubber was counted: " + line, line.contains(ProgressBar.SCROLL_ENDED + " 1"));
        // The reel draws, and the watch ends.
        ProgressBar.refreshesTime(label, bar);
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals(5, calls.size());

        // Off, nothing of Facebook's is touched.
        calls.clear();
        marked[0] = true;
        Settings.KEEP_PROGRESS_BAR.save(false);
        ProgressBar.mounts(label, scrubber);
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertTrue("off, the scroll was ended: " + calls, calls.isEmpty());
    }

    @Test
    public void aThrowingScrollEndStaysOutOfFacebook() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.endScrollForTests = asked -> {
            throw new IllegalStateException("Facebook moved");
        };
        ProgressBar.updateAgainForTests = asked -> {
        };
        ProgressBar.mounts(label, new Object());
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
    }

    @Test
    public void theReelBarsDebugLinesPairReelsWithoutTheirFacebookIds() {
        String held = "1134540631592283";
        String shown = "1316146539584337463";
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            Settings.KEEP_PROGRESS_BAR.save(true);
            LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
            SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
            scrubberViews(label, bar);
            ProgressBar.updateAgainForTests = ran -> { };
            // Every line that names a reel: a hand-over left on the last reel, a held look, the
            // mount, a watch that runs the update again and the draw that ends it, then the reel
            // the scrubber holds coming back.
            ProgressBar.handsOver(label, bar, held, shown);
            ProgressBar.leftOnLastReel();
            ProgressBar.lookFor(label, 1);
            ProgressBar.noScrubber();
            ProgressBar.mounts(label, new Object());
            idle(ProgressBar.UPDATE_CHECK_MS);
            ProgressBar.refreshesTime(label, bar);
            ProgressBar.handsOver(label, bar, held, shown);
            ProgressBar.leftOnLastReel();
            ProgressBar.handsOver(label, bar, held, held);

            List<String> lines = new ArrayList<>();
            for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
                if (item.msg != null && item.msg.contains("Reel bar:")) lines.add(item.msg);
            }
            assertTrue("no reel bar line was logged", lines.size() >= 8);
            String joined = String.join("\n", lines);
            assertFalse("a reel's Facebook id reached logcat:\n" + joined, joined.contains(held) || joined.contains(shown));
            assertTrue(joined, joined.contains(ProgressBar.reelName(held)));
            assertTrue(joined, joined.contains(ProgressBar.reelName(shown)));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
        assertNotEquals("two reels got one name", ProgressBar.reelName(held), ProgressBar.reelName(shown));
        assertEquals("the same reel got two names", ProgressBar.reelName(held), ProgressBar.reelName(held));
        assertTrue(ProgressBar.reelName(held), ProgressBar.reelName(held).matches("reel [0-9a-f]{6}"));
        assertEquals("no reel", ProgressBar.reelName(null));
        assertEquals("no reel", ProgressBar.reelName(""));
    }

    /**
     * #505 (OnePlus 13, videos opened over Home, 0.26.0): the registry showed a reel and then nothing,
     * no hand-over, no short stop, no reel left on the last one. Past its id test the registry leaves
     * without a word in two ways: the scrubber it picked has no time label, or that scrubber's bar
     * info already holds the reel on screen, and Facebook skips the hand-over. Each says so now, with
     * the scrubber and whether it's on screen, so the next report shows which way it went.
     */
    @Test
    public void aHandOverThatLeavesSilentlySaysWhichWay() {
        BaseSettings.DEBUG.save(true);
        try {
            LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
            SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
            scrubberViews(label, bar);
            Object scrubber = new Object();
            String scrubberName = Integer.toHexString(System.identityHashCode(scrubber));

            ShadowLog.clear();
            ProgressBar.handsOver(null, bar, "a", "b");
            ProgressBar.handsOver(label, bar, "b", "b");
            assertEquals("with the bar not kept, a silent hand-over was logged", "", reelBarLines());

            Settings.KEEP_PROGRESS_BAR.save(true);
            ProgressBar.loads(label, scrubber, "b");
            ShadowLog.clear();
            ProgressBar.handsOver(null, bar, "a", "b");
            String noLabel = reelBarLines();
            assertTrue("a scrubber with no time label went by without a word: " + noLabel,
                    noLabel.contains("no time label") && noLabel.contains(ProgressBar.reelName("b")));

            ShadowLog.clear();
            ProgressBar.handsOver(label, bar, "b", "b");
            String holds = reelBarLines();
            assertTrue("a scrubber already holding the reel on screen went by without a word: " + holds,
                    holds.contains("already holds " + ProgressBar.reelName("b")));
            assertTrue("the line didn't name the scrubber: " + holds, holds.contains("scrubber " + scrubberName));
            assertTrue("the line didn't say the scrubber is off screen: " + holds, holds.contains("off screen"));

            ShadowLog.clear();
            ProgressBar.handsOver(label, bar, "b", "c");
            String handing = reelBarLines();
            assertTrue("a hand-over didn't name its scrubber: " + handing,
                    handing.contains("handing the bar from") && handing.contains("scrubber " + scrubberName));

            // A scrubber with no time label that loads or takes a reel makes itself the registry's
            // pick, so the next pick with no label needs to say where that scrubber came from (#505).
            Object unseen = new Object();
            String unseenName = Integer.toHexString(System.identityHashCode(unseen));
            ShadowLog.clear();
            ProgressBar.loads(null, unseen, "d");
            String loaded = reelBarLines();
            assertTrue("a scrubber with no time label loaded a reel without a word: " + loaded,
                    loaded.contains("scrubber " + unseenName) && loaded.contains(ProgressBar.reelName("d"))
                            && loaded.contains("no time label"));
            ShadowLog.clear();
            ProgressBar.mounts(null, unseen);
            String mounted = reelBarLines();
            assertTrue("a scrubber with no time label took a reel without a word: " + mounted,
                    mounted.contains("scrubber " + unseenName) && mounted.contains("no time label"));

            Settings.KEEP_PROGRESS_BAR.save(false);
            ShadowLog.clear();
            ProgressBar.loads(null, unseen, "d");
            ProgressBar.mounts(null, unseen);
            assertEquals("with the bar not kept, a scrubber with no time label was logged", "", reelBarLines());
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    /** Every "Reel bar:" line logged since the last ShadowLog.clear(), one per line. */
    private static String reelBarLines() {
        List<String> lines = new ArrayList<>();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.msg != null && item.msg.contains("Reel bar:")) lines.add(item.msg);
        }
        return String.join("\n", lines);
    }

    @Test
    public void aRunThatDrawsEndsTheWatchAndAReelThatNeverDrawsIsLeftAfterTheLastCheck() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        List<Object> runs = new ArrayList<>();
        // The first run finds the reel's position, so Facebook's update moves the bar there and then.
        ProgressBar.updateAgainForTests = ran -> {
            runs.add(ran);
            ProgressBar.refreshesTime(label, bar);
        };
        ProgressBar.mounts(label, scrubber);
        idle(10 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran again after it drew", 1, runs.size());

        // A reel whose player never starts: the update runs at each check, then the watch gives up.
        runs.clear();
        ProgressBar.updateAgainForTests = runs::add;
        ProgressBar.mounts(label, scrubber);
        idle((ProgressBar.UPDATE_CHECKS + 10) * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the watch didn't stop after its last check", ProgressBar.UPDATE_CHECKS, runs.size());
    }

    @Test
    public void aReelThatDrawsOnItsOwnOrAMountWhileOffRunsNothingAgain() {
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = barAt(182);
        scrubberViews(label, bar);
        Object scrubber = new Object();
        List<Object> runs = new ArrayList<>();
        ProgressBar.updateAgainForTests = runs::add;
        // Off, Facebook's bar is left to Facebook.
        ProgressBar.mounts(label, scrubber);
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
        assertTrue("off, the update ran again", runs.isEmpty());

        Settings.KEEP_PROGRESS_BAR.save(true);
        // A swipe that goes as it should: the update draws the reel before the first check.
        ProgressBar.mounts(label, scrubber);
        ProgressBar.refreshesTime(label, bar);
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
        assertTrue("a reel that drew had its update run again", runs.isEmpty());
        // A mount with no scrubber, then the next mount replaces the watch rather than adding one.
        ProgressBar.mounts(label, null);
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
        assertTrue("a mount without its scrubber ran an update", runs.isEmpty());
        ProgressBar.mounts(label, scrubber);
        idle(ProgressBar.UPDATE_CHECK_MS / 2);
        ProgressBar.mounts(label, scrubber);
        idle(ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the first mount's watch ran on past the second mount", 1, runs.size());
        // The switch goes off while the reel waits.
        Settings.KEEP_PROGRESS_BAR.save(false);
        idle(4 * ProgressBar.UPDATE_CHECK_MS);
        assertEquals("the update ran again with the switch off", 1, runs.size());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.UPDATE_AGAIN + " 1"));
    }

    @Test
    public void turnedOnWithReelsOpenTheThinBarTakesTheKeptLookOnce() {
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        // Off: Facebook's passive look ran, and the bar is its thin line.
        assertFalse("off, a thin bar was given the kept look", ProgressBar.looksAgain(label));
        assertFalse("off, Facebook's look was kept", ProgressBar.keepsReelBar());

        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("on, the thin bar stayed until a touch", ProgressBar.looksAgain(label));
        // The patch runs the passive look, whose hook runs the active one and then this.
        ProgressBar.hideTimeLabel(label);
        assertFalse("the kept look was asked for again on the next update", ProgressBar.looksAgain(label));
        assertFalse("the kept look was asked for again", ProgressBar.looksAgain(label));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.KEPT_LOOK_AGAIN + " 1"));
        assertFalse(line, line.contains(ProgressBar.FACEBOOK_LOOK_AGAIN));
    }

    /**
     * #73: the reel on screen as the switch goes on kept its playing footer, with the caption where
     * the kept bar and its time now go. The update that gives the bar the kept look lifts every
     * footer Facebook still holds, once, and the patch's lift changes only a playing one.
     */
    @Test
    public void turnedOnWithReelsOpenThePlayingReelsFooterIsLiftedOnce() {
        Object playing = new Object();
        Object paused = new Object();
        List<Object> asked = new ArrayList<>();
        ProgressBar.footerLiftForTests = footer -> {
            asked.add(footer);
            return footer == playing;
        };
        ProgressBar.footerMade(playing);
        ProgressBar.footerMade(paused);
        ProgressBar.footerMade(null);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());

        assertFalse(ProgressBar.looksAgain(label));
        assertTrue("off, a footer was lifted: " + asked, asked.isEmpty());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertFalse(ProgressBar.looksAgain(label));
        assertTrue("paused, a footer was lifted: " + asked, asked.isEmpty());
        PauseForTests.resume();

        assertTrue("on, the thin bar stayed until a touch", ProgressBar.looksAgain(label));
        assertEquals("every footer Facebook holds is asked, once each", 2, asked.size());
        assertTrue(asked.contains(playing) && asked.contains(paused));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.FOOTER_LIFTED_AGAIN + " 1"));

        // The patch runs the passive look, whose hook runs the active one; later updates lift nothing.
        ProgressBar.hideTimeLabel(label);
        assertFalse(ProgressBar.looksAgain(label));
        assertEquals("a footer was asked again", 2, asked.size());

        // Off again: Facebook's look comes back and its next player event sets the footer.
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertTrue(ProgressBar.looksAgain(label));
        assertEquals("off, a footer was lifted", 2, asked.size());
    }

    /**
     * #73 on the S22 and the emulator: the switch went on in the settings opened over Reels, and as
     * the reel played on or looped after Back, Facebook's own look ran first, so the bar had the kept
     * look before its next progress update and that update lifted nothing. The footer stayed HIDDEN
     * and a play event changed nothing. Facebook's look giving a bar the kept look lifts the footers too.
     */
    @Test
    public void turnedOnUnderTheSettingsTheFooterLiftsWhenFacebooksLookGetsThereFirst() {
        Object playing = new Object();
        List<Object> asked = new ArrayList<>();
        ProgressBar.footerLiftForTests = footer -> {
            asked.add(footer);
            return footer == playing;
        };
        ProgressBar.footerMade(playing);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        // Off: Facebook's passive look ran, so no bar has the kept look.
        assertFalse(ProgressBar.keepsReelBar());

        Settings.KEEP_PROGRESS_BAR.save(true);
        // The reel plays on: Facebook asks for its passive look, whose hook runs the active one and this.
        assertTrue(ProgressBar.keepsReelBar());
        ProgressBar.hideTimeLabel(label);
        assertEquals("the playing footer wasn't lifted", Collections.singletonList(playing), asked);
        // The next progress update finds the look kept and lifts nothing more, nor does the next look.
        assertFalse(ProgressBar.looksAgain(label));
        ProgressBar.hideTimeLabel(label);
        assertEquals("a footer was asked again", 1, asked.size());
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.FOOTER_LIFTED_AGAIN + " 1"));
    }

    @Test
    public void aFooterLiftThatFailsIsReportedAndTheOthersStillLift() {
        Object first = new Object();
        Object second = new Object();
        ProgressBar.footerLiftForTests = footer -> {
            if (footer == first) throw new IllegalStateException("the lift failed");
            return true;
        };
        ProgressBar.footerMade(first);
        ProgressBar.footerMade(second);
        assertEquals(1, ProgressBar.liftFooters());
        assertTrue(HookStatus.missing(FamilyNames.PROGRESS_BAR).toString(),
                HookStatus.missing(FamilyNames.PROGRESS_BAR).get(0).contains("reel caption lift"));

        // Unpatched, the stub lifts nothing.
        ProgressBar.footerLiftForTests = null;
        assertFalse(ProgressBar.liftFooter(new Object()));
        assertEquals(0, ProgressBar.liftFooters());
    }

    @Test
    public void aBarThatGotTheKeptLookFromFacebooksOwnLookIsLeftAlone() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        // A cold start: Facebook's passive look runs and its hook gives the bar the kept look.
        assertTrue(ProgressBar.keepsReelBar());
        ProgressBar.hideTimeLabel(label);
        assertFalse("a bar that has the kept look was given it again", ProgressBar.looksAgain(label));
        String line = statusLine();
        assertFalse(line, line.contains(ProgressBar.KEPT_LOOK_AGAIN));
    }

    @Test
    public void turnedOffWithReelsOpenTheKeptBarGoesBackToFacebookOnce() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        ProgressBar.hideTimeLabel(label);
        Settings.KEEP_PROGRESS_BAR.save(false);
        // Off with the full size bar and its stopped time still up: Facebook's passive look runs, as the
        // hook in it now answers no.
        assertTrue("off, the kept bar stayed with its time stopped", ProgressBar.looksAgain(label));
        assertFalse("Facebook's look ran with the switch off", ProgressBar.keepsReelBar());
        assertFalse("Facebook's look was asked for again", ProgressBar.looksAgain(label));
        String line = statusLine();
        assertTrue(line, line.contains(ProgressBar.FACEBOOK_LOOK_AGAIN + " 1"));

        // On again: the bar Facebook's look shrank takes the kept look again.
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("on again, the thin bar stayed", ProgressBar.looksAgain(label));
    }

    @Test
    public void facebooksOwnLookWhileOffMeansTheKeptLookIsGone() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        ProgressBar.hideTimeLabel(label);
        // Off, then a touch: Facebook's own passive look runs and shrinks the bar, before any update asks.
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertFalse(ProgressBar.keepsReelBar());
        assertFalse("a bar Facebook's look already shrank was given it again", ProgressBar.looksAgain(label));
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("on again, the bar Facebook shrank stayed thin", ProgressBar.looksAgain(label));
    }

    @Test
    public void pausedBeforeTheSettingsOrWhileTheBarHoldsTheLastReelTheLookStays() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertFalse("no label, a look was run", ProgressBar.looksAgain(null));
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook gave the bar the kept look", ProgressBar.looksAgain(label));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("the bar got the kept look before the settings were ready", ProgressBar.looksAgain(label)));

        // #120: the scrubber still holds the last reel, so its bar and time stay hidden whatever the look.
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        assertFalse("a bar hidden for the last reel was given a look", ProgressBar.looksAgain(label));
        ProgressBar.mounts(label, null);
        assertTrue("once a reel took the bar, it still had Facebook's look", ProgressBar.looksAgain(label));
    }

    @Test
    public void theReelTheBarHoldsComingBackOnScreenShowsTheBarAgain() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        // A reel with no id is no better: the scrubber still holds a.
        ProgressBar.handsOver(label, bar, "a", null);
        ProgressBar.leftOnLastReel();
        assertEquals(View.INVISIBLE, bar.getVisibility());
        // Swiping back to a: Facebook skips the hand-over, as the scrubber holds a.
        ProgressBar.handsOver(label, bar, "a", "a");
        ProgressBar.leftOnLastReel();
        assertEquals("the bar of the reel on screen stayed hidden", View.VISIBLE, bar.getVisibility());
        Integer passive = 0;
        assertSame(passive, ProgressBar.lookFor(label, passive));
    }

    @Test
    public void aLookThatHidesTheBarGoesThroughAndFacebookKeepsTheBarAfterwards() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        Integer invisible = ProgressBar.INVISIBLE;
        Integer faded = ProgressBar.FADED;
        assertSame(invisible, ProgressBar.lookFor(label, invisible));
        assertSame(faded, ProgressBar.lookFor(label, faded));
        // Facebook's own looks own the bar now, so the mount leaves it to them.
        ProgressBar.mounts(label, null);
        assertEquals("the bar Facebook hid came back", View.INVISIBLE, bar.getVisibility());
    }

    @Test
    public void offOrWithoutViewsAHandOverChangesNothing() {
        LinearLayout label = new LinearLayout(RuntimeEnvironment.getApplication());
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        scrubberViews(label, bar);
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        assertEquals("off, the bar was hidden", View.VISIBLE, bar.getVisibility());
        Integer active = 1;
        assertSame(active, ProgressBar.lookFor(label, active));
        assertNull(ProgressBar.lookFor(label, null));
        assertSame(active, ProgressBar.lookFor(null, active));

        Settings.KEEP_PROGRESS_BAR.save(true);
        ProgressBar.handsOver(null, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        ProgressBar.mounts(null, null);
        assertEquals("a scrubber without its label lost its bar", View.VISIBLE, bar.getVisibility());

        // Hidden, then the switch goes off: the next look puts the bar back and goes through.
        ProgressBar.handsOver(label, bar, "a", "b");
        ProgressBar.leftOnLastReel();
        assertEquals(View.INVISIBLE, bar.getVisibility());
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertSame(active, ProgressBar.lookFor(label, active));
        assertEquals("the bar stayed hidden with the switch off", View.VISIBLE, bar.getVisibility());
    }

    @Test
    public void aPressOfTheBarKeepsTheOverlayOnlyWithItsSwitchOnAndNotPaused() {
        assertFalse("the overlay switch doesn't start off", Settings.KEEP_REEL_OVERLAY.get());
        assertFalse("Facebook's seek look went missing with the switch off", ProgressBar.keepsOverlayWhileSeeking());
        Settings.KEEP_REEL_OVERLAY.save(true);
        try {
            assertTrue("a press still clears the name and buttons", ProgressBar.keepsOverlayWhileSeeking());
            String line = statusLine();
            assertTrue("the kept press wasn't counted: " + line,
                    line != null && line.endsWith("Counted: " + ProgressBar.OVERLAY_KEPT + " 1"));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse("Pause doesn't give the press back to Facebook", ProgressBar.keepsOverlayWhileSeeking());
        } finally {
            PauseForTests.resume();
            Settings.KEEP_REEL_OVERLAY.resetToDefault();
        }
    }

    @Test
    public void theOverlaySwitchNeedsNoRestartAndTravelsWithItsFamily() {
        assertFalse(Settings.KEEP_REEL_OVERLAY.rebootApp);
        assertNull(Settings.KEEP_REEL_OVERLAY.userDialogMessage);
        assertTrue("Pause and the report don't know the overlay switch",
                PatchFamily.PROGRESS_BAR.switches.contains(Settings.KEEP_REEL_OVERLAY));
    }

    @Test
    public void theTimeSwitchNeedsNoRestartAndTravelsWithItsFamily() {
        assertFalse(Settings.KEEP_PROGRESS_BAR_TIME.rebootApp);
        assertNull(Settings.KEEP_PROGRESS_BAR_TIME.userDialogMessage);
        assertTrue("Pause and the report don't know the time switch",
                PatchFamily.PROGRESS_BAR.switches.contains(Settings.KEEP_PROGRESS_BAR_TIME));
    }

    @Test
    public void tapTheBarToSeekNeedsNoRestartAndTravelsWithItsFamily() {
        assertFalse(Settings.TAP_TO_SEEK.rebootApp);
        assertNull(Settings.TAP_TO_SEEK.userDialogMessage);
        assertTrue("Pause and the report don't know Tap the bar to seek",
                PatchFamily.PROGRESS_BAR.switches.contains(Settings.TAP_TO_SEEK));
    }
}
