/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import com.facebook.feed.tab.FeedTab;
import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.video.videohome.tab.WatchTab;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.media.ProgressBar;
import app.morphe.extension.facebook.reels.ReelDeclutter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;

/**
 * The Shorts viewer a feed video opens in (#375): with Hide the video comment box on, the comment
 * bar its root renders is dropped, and only after a pick that came back with no bar, with a full-screen
 * player in front, does the seek bar go down to the bottom, counted. Its list sizes the videos before any root has picked a bar, so with the switch on a video
 * keeps its full height, counted, unless its viewer's root kept a bar, the reply bar under a reel
 * shared in a chat say, which keeps the band for that viewer alone. Off by default, under no other
 * switch, and Facebook's when paused, before the settings are ready, or when the switch can't be read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class VideoCommentBandTest {
    /** The band height Facebook reads on the S22, in dp. */
    private static final int BAND = 60;

    /** A bar a root's pick hands back. */
    private static final Object BAR = new Object();

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A viewer's config, the object its roots and its list are handed with each band height. */
    private final Object viewer = new Object();

    /** The screen the Shorts viewer a reel from Home's shelf opens runs in. */
    private static final String SHORTS_SCREEN = "com.facebook.katana.immersiveactivity.ImmersiveActivity";

    /** The main screen, where the scroller a video tapped in Home opens runs. */
    private static final String MAIN_SCREEN = "com.facebook.katana.LoginActivity";

    @Before
    public void start() {
        HookStatus.clear();
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.inFront(SHORTS_SCREEN);
        // With Up next showing, the band is the pill's (theUpNextPillKeepsTheBand).
        Settings.HIDE_UP_NEXT.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.LIKE_ONLY.resetToDefault();
        Settings.HIDE_UP_NEXT.resetToDefault();
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.resetToDefault();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        Settings.TAP_TO_SEEK.resetToDefault();
        Settings.HIDE_REEL_SOUND_BUTTON.resetToDefault();
        Settings.REEL_SPEAKER_ABOVE_MENU.resetToDefault();
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.resetToDefault();
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.shown(null);
        CommentSheetOptions.UpNextSeen.AT.resetToDefault();
        CommentSheetOptions.upNextPillHookForTests = null;
        CommentSheetOptions.nowForTests = null;
        HookStatus.clear();
        FeedFilterCounters.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.COMMENT_SHEET_OPTIONS + ":")) return line;
        }
        return null;
    }

    private static void assertNothingCounted(String when) {
        String line = statusLine();
        assertFalse("a band left alone " + when + " was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void aDroppedBarLetsFacebookChooseItsNoBarInsetForEachScrubber() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertTrue(render(viewer));
        assertFalse("a dropped bar still bypassed both native no-bar paths", CommentSheetOptions.useShortsBand(true));
        assertFalse(CommentSheetOptions.useShortsBand(false));

        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue("the kept progress bar lost its room", CommentSheetOptions.useShortsBand(true));
        assertFalse("a native no-bar layout acquired a band", CommentSheetOptions.useShortsBand(false));
        Settings.KEEP_PROGRESS_BAR.save(false);
        Settings.HIDE_UP_NEXT.save(false);
        assertTrue("Up next lost its space", CommentSheetOptions.useShortsBand(true));
        Settings.HIDE_UP_NEXT.save(true);

        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertTrue("the Home scroller lost its inset", CommentSheetOptions.useShortsBand(true));
        CommentSheetOptions.inFront(SHORTS_SCREEN);
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.keptShortsBar(BAR, viewer, null);
        assertTrue("a kept reply bar lost its inset", CommentSheetOptions.useShortsBand(true));
    }

    private static int seekBar() {
        return CommentSheetOptions.shortsSeekBarBand(BAND);
    }

    private static int video(Object config) {
        return CommentSheetOptions.shortsVideoBand(BAND, config);
    }

    /** A root render of {@code config}'s viewer whose pick hands back the comment bar, dropped or kept. */
    private static boolean render(Object config) {
        CommentSheetOptions.pickingShortsBar();
        boolean dropped = CommentSheetOptions.dropsShortsCommentBar();
        CommentSheetOptions.keptShortsBar(dropped ? null : BAR, config, null);
        return dropped;
    }

    /** #759: 589 drops the corner speaker with the center controls when the footer goes HIDDEN. */
    @Test
    public void aPostOverHomeKeepsTheCornerSpeakerWhenPlaybackResumesWithoutTheTime() {
        FbMainTabActivity main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        main.currentTab = new FeedTab();
        CommentSheetOptions.shown(main);
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        Settings.TAP_TO_SEEK.save(true);
        assertTrue(render(viewer));
        assertEquals(BAND, video(viewer));
        assertEquals(BAND, seekBar());
        assertTrue("the playing footer lost the speaker when the controls hid", ProgressBar.liftsFooter());

        main.currentTab = new WatchTab();
        assertFalse("the Reels tab kept an empty time row", ProgressBar.liftsFooter());
        main.currentTab = new FeedTab();
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        assertFalse("a hidden speaker kept the footer up", ProgressBar.liftsFooter());
        Settings.HIDE_REEL_SOUND_BUTTON.save(false);
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        assertFalse("the side column's speaker kept the footer up", ProgressBar.liftsFooter());
        Settings.REEL_SPEAKER_ABOVE_MENU.save(false);
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        assertFalse("the controls' speaker kept the footer up", ProgressBar.liftsFooter());
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(false);
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertFalse("a bar left to Facebook kept the footer up", ProgressBar.liftsFooter());
    }

    @Test
    public void theBandGoesWithTheSwitchUnlessTheViewerKeptABar() {
        assertFalse(Settings.HIDE_VIDEO_COMMENT_COMPOSER.defaultValue);
        assertFalse("the Shorts viewer dropped its bar by default", render(viewer));
        assertEquals("the seek bar moved by default", BAND, seekBar());
        assertEquals("the video took its full height by default", BAND, video(viewer));
        Settings.LIKE_ONLY.save(true);
        Settings.HIDE_UP_NEXT.save(true);
        assertFalse("another switch dropped the bar", CommentSheetOptions.dropsShortsCommentBar());
        Object opened = new Object();
        assertEquals("another switch gave the video its full height", BAND, video(opened));

        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertEquals("a new viewer's video, sized before its root picked, kept the band", 0, video(opened));
        assertTrue("the Shorts viewer kept its comment bar", render(opened));
        assertEquals("the seek bar stayed over the caption", CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
        assertEquals("the video got the band back once the bar went", 0, video(opened));
        assertEquals("a viewer whose root kept its bar with the switch off lost its band before rendering again",
                BAND, video(viewer));
        assertTrue(render(viewer));
        assertEquals("a viewer whose bar went at last kept the band", 0, video(viewer));
        assertEquals(FamilyNames.COMMENT_SHEET_OPTIONS + ": invoked 15, 4 found, 0 missing. Counted: "
                + CommentSheetOptions.FULL_HEIGHT + " 3, " + CommentSheetOptions.COMPOSER_HIDDEN + " 2, "
                + CommentSheetOptions.SEEK_BAR_LOWERED + " 1", statusLine());

        // A render whose pick keeps another bar keeps the band, the seek bar's and the video's.
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.keptShortsBar(BAR, viewer, null);
        assertEquals("the seek bar went under another bar", BAND, seekBar());
        assertEquals("another bar lost its band", BAND, video(viewer));
        // A pick of no bar at all gives the video its full height too, but the seek bar keeps
        // Facebook's band: the scroller a video tapped in Home opens has no bar of its own, and on 588
        // its caption stays put, so a lower seek bar went under Up next and the gesture strip (#552).
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.keptShortsBar(null, viewer, null);
        assertEquals("a pick of no bar of its own took the seek bar down", BAND, seekBar());
        assertEquals("a pick of no bar kept the video's band", 0, video(viewer));
        CommentSheetOptions.pickingShortsBar();
        assertEquals("the next render started with the seek bar down", BAND, seekBar());

        assertTrue(render(viewer));
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(false);
        assertEquals("turning the switch off didn't give the band back", BAND, video(viewer));
        assertEquals("turning the switch off left the seek bar down", BAND, seekBar());
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.keptShortsBar(null, viewer, null);
        assertEquals("a pick of no bar with the switch off moved the seek bar", BAND, seekBar());
    }

    @Test
    public void aCachedConfigDoesNotGiveTheNextViewerTheFirstViewersBand() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Object config = new Object();
        Object first = new String("viewer");
        Object second = new String("viewer");

        CommentSheetOptions.keptShortsBar(BAR, config, first);
        assertEquals("a fresh list inherited the reply bar", 0, video(second));
        assertEquals("the speed pill lost the reply bar", BAND, video(config));
        CommentSheetOptions.keptShortsBar(null, config, second);
        assertEquals("the other viewer's pick cleared the first viewer", BAND, video(first));
        assertEquals("the speed pill kept a dropped bar", 0, video(config));

        Object replacement = new Object();
        CommentSheetOptions.keptShortsBar(BAR, replacement, first);
        assertEquals(BAND, video(first));
        assertEquals(BAND, video(replacement));
        CommentSheetOptions.keptShortsBar(null, replacement, first);
        assertEquals("the old mark outlived the bar", 0, video(first));
    }

    /**
     * Each viewer keeps its own answer: one whose root kept another bar keeps the band while another's
     * videos stay full height, and a list handed no config keeps it. A drop on one thread leaves a
     * seek bar placed on another alone.
     */
    @Test
    public void anotherViewerKeepsItsOwnBand() throws InterruptedException {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Object shared = new Object();
        CommentSheetOptions.keptShortsBar(BAR, shared, null);
        assertTrue(render(viewer));
        assertEquals("a viewer that kept another bar lost its band", BAND, video(shared));
        assertEquals("a viewer whose bar went kept the band", 0, video(viewer));
        assertEquals("a list handed no config lost its band", BAND, video(null));
        CommentSheetOptions.keptShortsBar(BAR, null, null);
        assertEquals("a bar kept with no config marked another viewer", 0, video(viewer));

        assertTrue(render(viewer));
        int[] answer = new int[1];
        Thread render = new Thread(() -> answer[0] = seekBar());
        render.start();
        render.join();
        assertEquals("a drop on one thread moved another thread's seek bar", BAND, answer[0]);
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
    }

    /**
     * The scroller a video tapped in Home opens drops a reel's comment bar too, but its seek bar keeps
     * Facebook's band (#552), so its video keeps the band as well: on some phones that scroller's
     * caption and side buttons follow the video's bottom, and a video given the band took them down
     * onto the seek bar (#469, a Pixel, fine from Recently watched). Only with a full-screen player in
     * front does a drop take the seek bar and the video down, and the watcher keeps track of which
     * screen that is.
     */
    @Test
    public void theHomeScrollersSeekBarKeepsItsBandWhenItsBarGoes() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertTrue("the scroller kept its comment bar", render(viewer));
        assertEquals("the scroller's video took the band its seek bar keeps, so its caption went down onto the bar",
                BAND, video(viewer));
        assertEquals("the scroller's seek bar went down under Up next", BAND, seekBar());
        CommentSheetOptions.inFront(null);
        assertEquals("the seek bar went down with no screen known", BAND, seekBar());
        assertEquals("the video took the band with no screen known", BAND, video(viewer));
        CommentSheetOptions.inFront("com.facebook.katana.immersiveactivity.ImmersivePortraitActivity");
        assertEquals("the portrait player's seek bar stayed over the caption",
                CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());

        CommentSheetOptions.watch(RuntimeEnvironment.getApplication());
        Robolectric.buildActivity(Activity.class).setup();
        assertEquals("another screen coming to the front left the seek bar down", BAND, seekBar());
        assertFalse("a plain screen in front was taken for a player", CommentSheetOptions.shortsScreenInFront());
    }

    /**
     * In the Shorts viewer Facebook lays the UP NEXT pill over the comment bar, in its band, so while
     * Hide Up next is off the band stays Facebook's when the bar goes: the video, its caption and its
     * seek bar stay put, and the pill sits where the bar was, not over a lowered seek bar (#552). The
     * scroller's caption never comes down, so its video takes the band there all the same. This is a
     * build that can't see the pill; one that can keeps the band only where it shows
     * (theBandStaysForUpNextOnlyWhereThePillShows).
     */
    @Test
    public void theUpNextPillKeepsTheBand() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.HIDE_UP_NEXT.save(false);
        assertTrue("the bar stayed with Up next showing", render(viewer));
        assertEquals("the video took Up next's band", BAND, video(viewer));
        assertEquals("the seek bar went under Up next", BAND, seekBar());
        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertEquals("the scroller's video took the band", BAND, video(viewer));
        assertEquals(BAND, seekBar());

        CommentSheetOptions.inFront(SHORTS_SCREEN);
        Settings.HIDE_UP_NEXT.save(true);
        assertEquals("with Up next hidden the video kept the band", 0, video(viewer));
        assertEquals("with Up next hidden the seek bar stayed over the caption",
                CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
    }

    /**
     * Not every account gets the UP NEXT pill, and a band kept for one that never shows left the
     * seek bar over an empty strip (#585). With the pill's hook in the build the band stays only once
     * Facebook has shown the pill in the Shorts viewer, for two weeks after the last one, and a pill
     * Hide Up next hides, one shown over another screen, or the 2x speed pill says nothing.
     */
    @Test
    public void theBandStaysForUpNextOnlyWhereThePillShows() {
        final int peek = 1;
        final int next = 2;
        CommentSheetOptions.upNextPillHookForTests = true;
        CommentSheetOptions.nowForTests = 1_000_000L;
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.HIDE_UP_NEXT.save(false);
        assertTrue(render(viewer));
        assertEquals("the video kept a band for a pill that never showed", 0, video(viewer));
        assertEquals("the seek bar stayed over an empty band", CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());

        assertFalse(ReelDeclutter.hideUpNextPill(null, 3, peek, next));
        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertFalse(ReelDeclutter.hideUpNextPill(null, peek, peek, next));
        CommentSheetOptions.inFront(SHORTS_SCREEN);
        assertEquals("the 2x speed pill or an Up next pill over the main screen kept the band", 0, video(viewer));

        assertFalse("Up next was hidden with its switch off", ReelDeclutter.hideUpNextPill(null, next, peek, next));
        assertEquals("the pill shown in the Shorts viewer left the video its band", BAND, video(viewer));
        assertEquals("the seek bar went under the pill", BAND, seekBar());

        CommentSheetOptions.nowForTests = 1_000_000L + CommentSheetOptions.UP_NEXT_REMEMBERED_MS - 1;
        assertEquals("the band went before two weeks were up", BAND, video(viewer));
        CommentSheetOptions.nowForTests = 1_000_000L + CommentSheetOptions.UP_NEXT_REMEMBERED_MS;
        assertEquals("a pill not seen for two weeks kept the band", 0, video(viewer));
        assertFalse(ReelDeclutter.hideUpNextPill(null, peek, peek, next));
        assertEquals("a pill seen again left the video its band", BAND, video(viewer));

        long noted = CommentSheetOptions.UpNextSeen.AT.get();
        CommentSheetOptions.nowForTests = noted + CommentSheetOptions.UP_NEXT_NOTED_EVERY_MS - 1;
        ReelDeclutter.hideUpNextPill(null, peek, peek, next);
        assertEquals("a pill seen again within the minute was written down", noted, (long) CommentSheetOptions.UpNextSeen.AT.get());

        CommentSheetOptions.UpNextSeen.AT.resetToDefault();
        Settings.HIDE_UP_NEXT.save(true);
        assertTrue("Hide Up next showed the pill", ReelDeclutter.hideUpNextPill(null, peek, peek, next));
        Settings.HIDE_UP_NEXT.save(false);
        assertEquals("a hidden pill kept the band", 0, video(viewer));

        CommentSheetOptions.upNextPillHookForTests = false;
        assertEquals("a build that can't see the pill gave its band away", BAND, video(viewer));
        assertEquals(BAND, seekBar());
    }

    @Test
    public void aReelsTimeKeepsPartOfTheBandForTheCaption() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue(render(viewer));
        int kept = BAND - CommentSheetOptions.TIME_ROOM_BAND_TAKEN_DP;
        assertEquals("the video stopped short of the seek bar's band by the gap", kept + CommentSheetOptions.TIME_ROOM_GAP_DP,
                video(viewer));
        assertEquals("the seek bar kept 32 dp, off the gesture handle", 32, seekBar());
        assertEquals("the video never kept more than Facebook's band", 10, CommentSheetOptions.timeRoomVideoBand(10));
        assertTrue(statusLine().contains(CommentSheetOptions.TIME_ROOM));
        assertEquals("a band too small to share went down to the no-bar seek bar",
                CommentSheetOptions.NO_BAR_SEEK_BAR_DP, CommentSheetOptions.timeRoomBand(20));

        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertEquals("the scroller's video took the band its seek bar keeps", BAND, video(viewer));
        CommentSheetOptions.inFront(SHORTS_SCREEN);
        Settings.HIDE_UP_NEXT.save(false);
        assertEquals("Up next kept its band, and the gap over the kept time",
                BAND + CommentSheetOptions.TIME_ROOM_GAP_DP, video(viewer));
    }

    /**
     * #585, S22 589 2026-12-06: with Hide Up next off the UP NEXT pill keeps Facebook's band, and the
     * kept seek bar's time, level with the video's bottom, drew over the caption's second line. The
     * video keeps the gap more than the band, so the caption clears the time, while the seek bar and
     * the pill stay in Facebook's band. With the time off, no bar kept, or the scroller a video tapped
     * in Home opens, the band stays Facebook's.
     */
    @Test
    public void aReelsTimeBesideUpNextLiftsTheCaptionClearOfIt() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.HIDE_UP_NEXT.save(false);
        Settings.KEEP_PROGRESS_BAR.save(true);
        assertTrue(render(viewer));
        assertEquals("the video's edge stayed level with the time", BAND + CommentSheetOptions.TIME_ROOM_GAP_DP, video(viewer));
        assertEquals("the seek bar left the band Up next keeps", BAND, seekBar());
        assertTrue(statusLine().contains(CommentSheetOptions.TIME_OVER_UP_NEXT + " 1"));

        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        assertEquals("with the time off the video left Facebook's band", BAND, video(viewer));
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertEquals("with no bar kept the video left Facebook's band", BAND, video(viewer));
        Settings.KEEP_PROGRESS_BAR.save(true);
        CommentSheetOptions.inFront(MAIN_SCREEN);
        assertEquals("the scroller's video left Facebook's band", BAND, video(viewer));
    }

    /** The full-screen video viewer's own comment bar hook doesn't move the Shorts viewer's seek bar. */
    /**
     * #585, emulator 2026-12-02 (1080x2400, gesture nav): with the time off the video ran to the
     * bottom edge, Facebook rested its details there (caption to y 2306 playing, 2170 to 2214 paused),
     * and the kept bar, 3 dp up and raised by the nav bar's inset, drew its line at y 2205 across
     * them, 48 px higher than with the time on. A kept bar shows over the playing video either way,
     * so it keeps the same room. With no bar kept the video takes the band, as Facebook has it.
     */
    @Test
    public void aKeptBarWithTheTimeOffKeepsTheRoomUnderTheCaption() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        assertTrue(render(viewer));
        int kept = BAND - CommentSheetOptions.TIME_ROOM_BAND_TAKEN_DP;
        assertEquals("with the time off the video ran down over the kept bar", kept + CommentSheetOptions.TIME_ROOM_GAP_DP,
                video(viewer));
        assertEquals("with the time off the kept bar sat higher than with it on", 32, seekBar());

        Settings.KEEP_PROGRESS_BAR.save(false);
        assertEquals("with no bar kept the video kept a band", 0, video(viewer));
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
    }

    @Test
    public void theFullScreenViewersBarLeavesTheShortsSeekBarAlone() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertTrue(CommentSheetOptions.hidesVideoCommentComposer());
        assertEquals("the full-screen viewer's bar moved the Shorts seek bar", BAND, seekBar());
    }

    @Test
    public void theBandStaysFacebooksWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertTrue(render(viewer));
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
        HookStatus.clear();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook gave the video its full height", BAND, video(viewer));
        assertEquals("a paused Hushfacebook moved the seek bar", BAND, seekBar());
        assertFalse("a paused Hushfacebook dropped the bar", CommentSheetOptions.dropsShortsCommentBar());
        assertNothingCounted("while paused");
        PauseForTests.resume();
        assertTrue(render(viewer));
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
        HookStatus.clear();
        SettingsContextRule.withoutContext(() -> {
            assertEquals("the video took its full height before the settings were ready", BAND, video(viewer));
            assertEquals("the seek bar moved before the settings were ready", BAND, seekBar());
            assertFalse("the bar went before the settings were ready", CommentSheetOptions.dropsShortsCommentBar());
        });
        assertNothingCounted("before the settings were ready");
    }

    /** A switch that can't be read keeps Facebook's height, bar and seek bar, and the report names each hook. */
    @Test
    public void aSwitchThatCantBeReadKeepsTheBand() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        assertTrue(render(viewer));
        assertEquals(CommentSheetOptions.NO_BAR_SEEK_BAR_DP, seekBar());
        SettingReadsForTests.breakReads(Settings.HIDE_VIDEO_COMMENT_COMPOSER);
        try {
            assertEquals(BAND, video(viewer));
            assertEquals(BAND, seekBar());
            assertFalse(CommentSheetOptions.dropsShortsCommentBar());
        } finally {
            SettingReadsForTests.mend(Settings.HIDE_VIDEO_COMMENT_COMPOSER);
        }
        String missing = HookStatus.missing(FamilyNames.COMMENT_SHEET_OPTIONS).toString();
        for (String hook : new String[] {CommentSheetOptions.VIDEO_HEIGHT, CommentSheetOptions.SEEK_BAR,
                CommentSheetOptions.SHORTS_BAR}) {
            assertTrue(missing, missing.contains("a working '" + hook + "' hook (it threw "
                    + NullPointerException.class.getName() + ")"));
        }
    }
}
