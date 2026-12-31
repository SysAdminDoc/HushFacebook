/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Default playback quality as Facebook's DASH format evaluator asks it: once as the evaluator is
 * built, which leaves the chosen quality where Facebook keeps a preselected label, and again in the
 * evaluator's custom-quality setter, which its first choice of a track calls with that label and
 * Facebook's own quality menu calls with a pick.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class QualityChoiceTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The rungs of a reel's manifest as Facebook labels them (meta-public-dash.mpd). */
    private static final String[] REEL = {"240p", "270p", "360p", "480p", "540p", "640p", "720p", "1080p"};

    /** Facebook's evaluator as far as the hooks see it: the label it waits to apply and its tracks. */
    private static final class Evaluator {
        String preselected;
        final Object[] formats;
        /** The player origin and sub-origin its configuration's playback preferences carry. */
        String origin;
        String subOrigin;

        Evaluator(String... labels) {
            formats = new Object[labels.length];
            for (int i = 0; i < labels.length; i++) formats[i] = new Format(labels[i]);
        }
    }

    private static final class Format {
        final String label;

        Format(String label) {
            this.label = label;
        }
    }

    /** Reads the fakes above the way the patch's stubs read Facebook's evaluator and tracks. */
    private static final class FakeAccess implements QualityChoice.Evaluator {
        RuntimeException failure;

        @Override
        public String preselected(Object evaluator) {
            if (failure != null) throw failure;
            return ((Evaluator) evaluator).preselected;
        }

        @Override
        public void preselect(Object evaluator, String label) {
            ((Evaluator) evaluator).preselected = label;
        }

        @Override
        public Object[] formats(Object evaluator) {
            if (failure != null) throw failure;
            return ((Evaluator) evaluator).formats;
        }

        @Override
        public String label(Object format) {
            return ((Format) format).label;
        }

        @Override
        public String origin(Object evaluator) {
            return ((Evaluator) evaluator).origin;
        }

        @Override
        public String subOrigin(Object evaluator) {
            return ((Evaluator) evaluator).subOrigin;
        }
    }

    private FakeAccess access;

    @Before
    public void inBuild() {
        access = new FakeAccess();
        QualityChoice.access = access;
        QualityChoice.inBuildForTests = Boolean.TRUE;
        HookStatus.clear();
        // The patch is in Morphe Manager's default selection with its switch off; these tests run with it on.
        Settings.DEFAULT_PLAYBACK_QUALITY.save(true);
    }

    @After
    public void restore() {
        QualityChoice.access = QualityChoice.PATCHED;
        QualityChoice.inBuildForTests = null;
        QualityChoice.qualityForTests = null;
        QualityChoice.mobileData = QualityChoice::onMobileData;
        QualityChoice.forget();
        PauseForTests.resume();
        Settings.DEFAULT_PLAYBACK_QUALITY.resetToDefault();
        Settings.PLAYBACK_QUALITY.resetToDefault();
        Settings.REELS_PLAYBACK_QUALITY.resetToDefault();
        Settings.STORIES_PLAYBACK_QUALITY.resetToDefault();
        Settings.MOBILE_DATA_PLAYBACK_QUALITY.resetToDefault();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PLAYBACK_QUALITY + ":")) return line;
        }
        return null;
    }

    /**
     * What a new video plays first: the evaluator is built, then its first choice hands whatever
     * label waits in it to the custom-quality setter. Null is Facebook's own choice as it plays.
     */
    private static String firstChoice(Evaluator evaluator) {
        QualityChoice.evaluatorBuilt(evaluator);
        String waiting = evaluator.preselected;
        return waiting == null ? null : QualityChoice.customQuality(evaluator, waiting);
    }

    @Test
    public void eachChoicePicksItsRung() {
        assertNull(PlaybackQuality.AUTO.pick(Arrays.asList(REEL)));
        assertEquals("240p", PlaybackQuality.DATA_SAVER.pick(Arrays.asList(REEL)));
        assertEquals("480p", PlaybackQuality.P480.pick(Arrays.asList(REEL)));
        assertEquals("720p", PlaybackQuality.P720.pick(Arrays.asList(REEL)));
        assertEquals("1080p", PlaybackQuality.HIGHEST.pick(Arrays.asList(REEL)));

        // A ceiling takes the closest rung above when a video has nothing that low.
        assertEquals("720p", PlaybackQuality.P480.pick(Arrays.asList("1080p", "720p")));
        assertEquals("360p", PlaybackQuality.P720.pick(Arrays.asList("240p", "360p")));
        // Labels are Facebook's, whatever order its tracks come in, and one it doesn't write as a
        // quality is skipped rather than guessed.
        assertEquals("406p", PlaybackQuality.P480.pick(Arrays.asList("HD", null, "", "1080p", "406p", "720P")));
        assertEquals("720P", PlaybackQuality.HIGHEST.pick(Arrays.asList("HD", "406p", "720P")));
        assertNull(PlaybackQuality.HIGHEST.pick(Arrays.asList(null, "HD", "p", "10000p")));
        assertNull(PlaybackQuality.DATA_SAVER.pick(Collections.emptyList()));
        assertNull(PlaybackQuality.DATA_SAVER.pick(null));

        for (PlaybackQuality quality : PlaybackQuality.values()) {
            assertSame(quality, PlaybackQuality.fromFile(quality.fileValue));
        }
        assertNull(PlaybackQuality.fromFile("P720"));
        assertNull(PlaybackQuality.fromFile(720));
    }

    /** The switch starts off, and turned on with the quality still Facebook's, nothing changes. */
    @Test
    public void onItsDefaultsFacebookPicksTheQuality() {
        assertFalse("the switch starts off", Settings.DEFAULT_PLAYBACK_QUALITY.defaultValue);
        assertSame(PlaybackQuality.AUTO, Settings.PLAYBACK_QUALITY.get());
        Evaluator video = new Evaluator(REEL);
        assertNull(firstChoice(video));
        assertNull("the evaluator was given a label to wait with", video.preselected);
        assertEquals(FamilyNames.PLAYBACK_QUALITY + ": invoked 1, 0 found, 0 missing", statusLine());
    }

    /** The acceptance: a chosen quality is what a new video plays first, where the video offers it. */
    @Test
    public void aNewVideoStartsAtTheChosenQuality() {
        String[][] expected = {
                {PlaybackQuality.DATA_SAVER.name(), "240p"},
                {PlaybackQuality.P480.name(), "480p"},
                {PlaybackQuality.P720.name(), "720p"},
                {PlaybackQuality.HIGHEST.name(), "1080p"},
        };
        for (String[] row : expected) {
            Settings.PLAYBACK_QUALITY.save(PlaybackQuality.valueOf(row[0]));
            assertEquals(row[0], row[1], firstChoice(new Evaluator(REEL)));
        }
        // A video whose lowest rung is above the ceiling plays that rung.
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P480);
        assertEquals("720p", firstChoice(new Evaluator("1080p", "720p")));
        assertEquals(FamilyNames.PLAYBACK_QUALITY + ": invoked 10, 1 found, 0 missing. Counted: "
                + QualityChoice.APPLIED + " 5", statusLine());
    }

    @Test
    public void aLowFrameRateStillNamesAnAvailableResolution() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.HIGHEST);
        assertEquals("720p5", firstChoice(new Evaluator(new String[]{"360p", "720p5", "1080p0", "1440p05"})));
    }

    @Test
    public void aBroadcastCanOfferFrameRatesOnItsHigherQualityTracks() {
        String[] labels = {"360p", "720p60", "1080p30", "Audio", "2160p60fps", "1440p0"};
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.HIGHEST);
        Evaluator live = new Evaluator(labels);
        live.origin = "live";
        assertEquals("1080p30", firstChoice(live));
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P720);
        assertEquals("720p60", firstChoice(new Evaluator(labels)));
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.DATA_SAVER);
        assertEquals("360p", firstChoice(new Evaluator(labels)));
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.AUTO);
        assertNull(firstChoice(new Evaluator(labels)));
    }

    /** A video built under [origin] and [subOrigin], as its configuration names its player. */
    private static Evaluator playing(String origin, String subOrigin) {
        Evaluator evaluator = new Evaluator(REEL);
        evaluator.origin = origin;
        evaluator.subOrigin = subOrigin;
        return evaluator;
    }

    /** Facebook's own names sort a player the way its configuration does, and a little wider. */
    @Test
    public void playersSortByWhereFacebookSaysTheyPlay() {
        assertSame(QualityChoice.Surface.STORY, QualityChoice.surfaceOf("fb_stories", "fb_stories_viewer"));
        assertSame(QualityChoice.Surface.STORY, QualityChoice.surfaceOf("FB_STORIES", null));
        // A reel shared into a story plays in the story viewer.
        assertSame(QualityChoice.Surface.STORY, QualityChoice.surfaceOf("fb_stories", "fb_shorts_in_stories_reshare_sticker"));
        // The full reel opened from that story plays in the reel viewer, under the story's origin (#563).
        assertSame(QualityChoice.Surface.REEL, QualityChoice.surfaceOf("fb_stories_video_view", "fb_shorts_viewer"));
        assertSame(QualityChoice.Surface.REEL, QualityChoice.surfaceOf("FB_STORIES", "FB_SHORTS_VIEWER"));
        assertSame(QualityChoice.Surface.STORY, QualityChoice.surfaceOf("fb_stories_video_view", "fb_stories_viewer"));
        assertSame(QualityChoice.Surface.REEL, QualityChoice.surfaceOf("fb_shorts_tab", "fb_shorts_viewer"));
        assertSame(QualityChoice.Surface.REEL, QualityChoice.surfaceOf("feed", "fb_shorts_native_in_feed_unit"));
        assertSame(QualityChoice.Surface.REEL, QualityChoice.surfaceOf(null, "FB_SHORTS_VIEWER"));
        assertSame(QualityChoice.Surface.STORY, QualityChoice.surfaceOf("unknown", "fb_stories_tray"));
        assertSame(QualityChoice.Surface.VIDEO, QualityChoice.surfaceOf("feed", "feed_story"));
        assertSame(QualityChoice.Surface.VIDEO, QualityChoice.surfaceOf("reel_feed_timeline", null));
        assertSame(QualityChoice.Surface.VIDEO, QualityChoice.surfaceOf(null, null));

        for (SurfaceQuality choice : SurfaceQuality.values()) {
            assertSame(choice, SurfaceQuality.fromFile(choice.fileValue));
        }
        assertNull(SurfaceQuality.fromFile("SAME"));
        assertSame(PlaybackQuality.P480, SurfaceQuality.SAME.or(PlaybackQuality.P480));
        assertSame(PlaybackQuality.HIGHEST, SurfaceQuality.HIGHEST.or(PlaybackQuality.P480));
    }

    /** Left as they come, reels and stories play at the one quality every video does. */
    @Test
    public void reelsAndStoriesFollowTheVideosUntilTheyHaveTheirOwn() {
        assertSame(SurfaceQuality.SAME, Settings.REELS_PLAYBACK_QUALITY.get());
        assertSame(SurfaceQuality.SAME, Settings.STORIES_PLAYBACK_QUALITY.get());
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P480);
        assertEquals("480p", firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        assertEquals("480p", firstChoice(playing("fb_stories", "fb_stories_viewer")));
        assertEquals("480p", firstChoice(playing("feed", "feed_story")));
        assertEquals(FamilyNames.PLAYBACK_QUALITY + ": invoked 6, 1 found, 0 missing. Counted: "
                + QualityChoice.APPLIED + " 3", statusLine());
    }

    /** The acceptance: set, reels and stories each start at their own choice, and other videos keep theirs. */
    @Test
    public void onMobileDataVideosStartAtTheMobileDataQualityAndReelsKeepTheirOwn() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P720);
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.HIGHEST);
        boolean[] cellular = {true};
        int[] asked = {0};
        QualityChoice.mobileData = () -> {
            asked[0]++;
            return cellular[0];
        };
        assertSame("the mobile data quality starts as the default's", SurfaceQuality.SAME,
                Settings.MOBILE_DATA_PLAYBACK_QUALITY.get());
        assertEquals("720p", firstChoice(playing("feed", "feed_story")));
        assertEquals("the network was asked with no mobile data quality picked", 0, asked[0]);

        Settings.MOBILE_DATA_PLAYBACK_QUALITY.save(SurfaceQuality.DATA_SAVER);
        assertEquals("240p", firstChoice(playing("feed", "feed_story")));
        assertEquals("a reel's own quality lost to mobile data", "1080p",
                firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        cellular[0] = false;
        assertEquals("Wi-Fi took the mobile data quality", "720p", firstChoice(playing("feed", "feed_story")));
        assertTrue(statusLine(), statusLine().contains(QualityChoice.MOBILE_OWN + " 1"));

        // Auto on mobile data hands the choice back to Facebook there.
        cellular[0] = true;
        Settings.MOBILE_DATA_PLAYBACK_QUALITY.save(SurfaceQuality.AUTO);
        assertNull(firstChoice(playing("feed", "feed_story")));
    }

    @Test
    public void reelsAndStoriesStartAtTheirOwnQuality() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P720);
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.DATA_SAVER);
        Settings.STORIES_PLAYBACK_QUALITY.save(SurfaceQuality.HIGHEST);
        assertEquals("240p", firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        assertEquals("240p", firstChoice(playing("feed", "fb_shorts_native_in_feed_unit")));
        assertEquals("1080p", firstChoice(playing("fb_stories", "fb_stories_viewer")));
        assertEquals("720p", firstChoice(playing("feed", "feed_story")));
        assertEquals("720p", firstChoice(new Evaluator(REEL)));
        assertEquals(FamilyNames.PLAYBACK_QUALITY + ": invoked 10, 1 found, 0 missing. Counted: "
                + QualityChoice.REEL_OWN + " 2, " + QualityChoice.APPLIED + " 5, " + QualityChoice.STORY_OWN + " 1",
                statusLine());

        // Auto of their own leaves reels to Facebook even with a quality for every other video.
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.AUTO);
        assertNull(firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        // And a quality of their own works with Facebook's Auto for the rest.
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.AUTO);
        Settings.STORIES_PLAYBACK_QUALITY.save(SurfaceQuality.P480);
        assertEquals("480p", firstChoice(playing("fb_stories", null)));
        assertNull(firstChoice(playing("feed", "feed_story")));
    }

    /** Off, paused or out of the build, a reel's own quality changes nothing either. */
    @Test
    public void aReelsOwnQualityIsOffWhenTheSwitchIs() {
        Settings.REELS_PLAYBACK_QUALITY.save(SurfaceQuality.DATA_SAVER);
        Settings.DEFAULT_PLAYBACK_QUALITY.save(false);
        assertNull(firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        Settings.DEFAULT_PLAYBACK_QUALITY.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull(firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        PauseForTests.resume();
        QualityChoice.inBuildForTests = Boolean.FALSE;
        assertNull(firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
        QualityChoice.inBuildForTests = Boolean.TRUE;
        assertEquals("240p", firstChoice(playing("fb_shorts_tab", "fb_shorts_viewer")));
    }

    /** A track group with no quality labels, such as a video's sound, is left to Facebook. */
    @Test
    public void tracksWithoutQualitiesAreLeftToFacebook() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.DATA_SAVER);
        assertNull(firstChoice(new Evaluator(null, null)));
        assertNull(firstChoice(new Evaluator()));
        assertEquals(FamilyNames.PLAYBACK_QUALITY + ": invoked 4, 0 found, 0 missing", statusLine());
    }

    /** Facebook's own preselected label and a pick in its quality menu go through untouched. */
    @Test
    public void facebooksOwnChoicesWin() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.HIGHEST);
        Evaluator preselected = new Evaluator(REEL);
        preselected.preselected = "540p";
        assertEquals("540p", firstChoice(preselected));

        Evaluator playing = new Evaluator(REEL);
        assertEquals("1080p", firstChoice(playing));
        assertEquals("AUTO", QualityChoice.customQuality(playing, "AUTO"));
        assertEquals("360p", QualityChoice.customQuality(playing, "360p"));
        assertNull(QualityChoice.customQuality(playing, null));
    }

    @Test
    public void offPausedOrNotInTheBuildFacebookPicks() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.DATA_SAVER);
        Settings.DEFAULT_PLAYBACK_QUALITY.save(false);
        assertNull(firstChoice(new Evaluator(REEL)));
        Settings.DEFAULT_PLAYBACK_QUALITY.save(true);

        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertNull(reason.name(), firstChoice(new Evaluator(REEL)));
        }
        PauseForTests.resume();

        QualityChoice.inBuildForTests = Boolean.FALSE;
        assertNull(firstChoice(new Evaluator(REEL)));
        QualityChoice.inBuildForTests = Boolean.TRUE;
        assertEquals("240p", firstChoice(new Evaluator(REEL)));
    }

    /** A label left by a build of this patch with a quality this one doesn't know is Facebook's to choose. */
    @Test
    public void aLabelNoTrackHasIsFacebooksToChoose() {
        assertNull(QualityChoice.customQuality(new Evaluator(REEL), QualityChoice.TOKEN + "4k"));
        assertNull(QualityChoice.customQuality(new Evaluator(REEL), QualityChoice.TOKEN));
    }

    @Test
    public void aFailureIsReportedAndFacebookPicks() {
        Settings.PLAYBACK_QUALITY.save(PlaybackQuality.P720);
        Evaluator video = new Evaluator(REEL);
        access.failure = new IllegalStateException("the stub failed");
        assertNull(firstChoice(video));
        assertNull(video.preselected);
        access.failure = null;
        QualityChoice.evaluatorBuilt(video);
        String waiting = video.preselected;
        access.failure = new IllegalStateException("the stub failed");
        assertNull("a failure left the evaluator a label no track has", QualityChoice.customQuality(video, waiting));
        assertTrue(HookStatus.missing(FamilyNames.PLAYBACK_QUALITY).get(0)
                .startsWith("a working 'evaluator built' hook (it threw "));
        assertFalse(HookStatus.missing(FamilyNames.PLAYBACK_QUALITY).isEmpty());
    }

    /** Until the patch fills the stubs in, no evaluator gets a label and every track has none. */
    @Test
    public void theStubsAnswerNothing() {
        assertNull(QualityChoice.preselectedLabel(new Object()));
        assertNull(QualityChoice.trackFormats(new Object()));
        assertNull(QualityChoice.formatLabel(new Object()));
        assertNull(QualityChoice.playOrigin(new Object()));
        assertNull(QualityChoice.playSubOrigin(new Object()));
    }
}
