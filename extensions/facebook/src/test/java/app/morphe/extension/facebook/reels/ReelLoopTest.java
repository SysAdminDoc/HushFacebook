/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Clean up Reels' Play reels once switch: on, a reel whose settings ask for a loop at its end is
 * told no, so it stops there; anything that isn't a reel, and every answer while the switch is off,
 * paused or before the settings are ready, stays Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelLoopTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for a reel's VideoPlayerParams. */
    private static final Object REEL = new Object();
    /** Stands in for a feed video's or a story's. */
    private static final Object VIDEO = new Object();

    @Before
    public void reelCheck() {
        ReelLoop.reelForTests = params -> params == REEL;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.PLAY_REELS_ONCE.resetToDefault();
        ReelLoop.forgetForTests();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":")) return line;
        }
        return "";
    }

    @Test
    public void theSwitchStartsOffAndOffReelsLoop() {
        assertFalse(Settings.PLAY_REELS_ONCE.defaultValue);
        assertTrue(PatchFamily.REEL_DECLUTTER.switches.contains(Settings.PLAY_REELS_ONCE));
        assertTrue(ReelLoop.loops(true, REEL));
        assertFalse(statusLine().contains(ReelLoop.PLAYED_ONCE));
    }

    @Test
    public void onAReelStopsAtItsEnd() {
        Settings.PLAY_REELS_ONCE.save(true);
        assertFalse(ReelLoop.loops(true, REEL));
        String line = statusLine();
        assertTrue(line, line.contains(ReelLoop.PLAYED_ONCE + " 1"));
        assertTrue(line, line.contains("invoked 1, 1 found, 0 missing"));
    }

    @Test
    public void onEverythingElseKeepsFacebooksAnswer() {
        Settings.PLAY_REELS_ONCE.save(true);
        assertTrue("a feed video or a story that loops stopped looping", ReelLoop.loops(true, VIDEO));
        assertFalse("a video that doesn't loop started looping", ReelLoop.loops(false, VIDEO));
        assertFalse("a reel that doesn't loop started looping", ReelLoop.loops(false, REEL));
        assertTrue("no params, no reel", ReelLoop.loops(true, null));
        assertFalse(statusLine().contains(ReelLoop.PLAYED_ONCE));
    }

    /** Stands in for a player, whose origin {@link #origins} names. */
    private static final class Player {
        final String origin;
        Player(String origin) { this.origin = origin; }
    }

    private static void origins() {
        ReelLoop.originForTests = player -> ((Player) player).origin;
    }

    /**
     * #136: a reel opened from a Page's All tab plays in the Reels viewer with params that don't mark
     * it a reel (589, 2026-12-21: user_timeline::fb_shorts_viewer started over and over), so it
     * looped until Facebook's own limit on loops stopped it, or for good. In the Reels viewer it's a
     * reel whatever its params say.
     */
    @Test
    public void aVideoInTheReelsViewerStopsAtItsEndEvenWhenItsParamsDontSayReel() {
        origins();
        Settings.PLAY_REELS_ONCE.save(true);
        for (String viewer : new String[] {"user_timeline::fb_shorts_viewer", "page_timeline::fb_shorts_viewer",
                "newsfeed::fb_shorts_viewer"}) {
            assertFalse(viewer + " started over", ReelLoop.loops(true, VIDEO, new Player(viewer)));
        }
        String line = statusLine();
        assertTrue(line, line.contains(ReelLoop.PLAYED_ONCE + " 3"));
        assertTrue(line, line.contains(ReelLoop.VIEWER_PLAYED_ONCE + " 3"));
        assertFalse("one that doesn't loop started looping",
                ReelLoop.loops(false, VIDEO, new Player("user_timeline::fb_shorts_viewer")));
        Settings.PLAY_REELS_ONCE.save(false);
        assertTrue("off, it's Facebook's", ReelLoop.loops(true, VIDEO, new Player("user_timeline::fb_shorts_viewer")));
    }

    /** #136: outside the Reels viewer a video the params don't mark a reel keeps Facebook's answer. */
    @Test
    public void aVideoOutsideTheReelsViewerKeepsFacebooksAnswer() {
        origins();
        Settings.PLAY_REELS_ONCE.save(true);
        for (String other : new String[] {"user_timeline::feed_story", "newsfeed", "fb_stories_video_view::fb_stories_viewer",
                "fb_shorts_viewer", "unknown::fb_shorts_viewer_x"}) {
            assertTrue(other + " stopped looping", ReelLoop.loops(true, VIDEO, new Player(other)));
        }
        assertTrue("no player, as an older hook hands over", ReelLoop.loops(true, VIDEO, null));
        ReelLoop.originForTests = player -> null;
        assertTrue("no origin", ReelLoop.loops(true, VIDEO, new Player("user_timeline::fb_shorts_viewer")));
        ReelLoop.originForTests = player -> {
            throw new IllegalStateException("for this test");
        };
        assertTrue("an origin that can't be read", ReelLoop.loops(true, VIDEO, new Player("user_timeline::fb_shorts_viewer")));
        assertFalse("a reel still stops", ReelLoop.loops(true, REEL, new Player("user_timeline::fb_shorts_viewer")));
        assertFalse(statusLine().contains(ReelLoop.VIEWER_PLAYED_ONCE));
    }

    @Test
    public void pausedReelsLoopAgain() {
        Settings.PLAY_REELS_ONCE.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue(ReelLoop.loops(true, REEL));
        PauseForTests.resume();
        assertFalse(ReelLoop.loops(true, REEL));
    }

    @Test
    public void beforeTheSettingsAreReadyReelsLoop() {
        Settings.PLAY_REELS_ONCE.save(true);
        SettingsContextRule.withoutContext(() -> assertTrue(ReelLoop.loops(true, REEL)));
    }

    @Test
    public void aFailingReelCheckKeepsFacebooksAnswer() {
        Settings.PLAY_REELS_ONCE.save(true);
        ReelLoop.reelForTests = params -> {
            throw new IllegalStateException("for this test");
        };
        assertTrue(ReelLoop.loops(true, REEL));
        String line = statusLine();
        assertTrue(line, line.contains("'reel loop' hook (it threw java.lang.IllegalStateException)"));
    }

    @Test
    public void theAnswerAVideoEndGotIsKeptForTheWindow() {
        // #626: a reel that ends in the picture-in-picture window plays again only when its end loops.
        long now = SystemClock.uptimeMillis();
        assertNull("an answer before any end", ReelLoop.answeredAround(now, 1000));
        Settings.PLAY_REELS_ONCE.save(true);
        assertFalse(ReelLoop.loops(true, REEL));
        assertEquals("Play reels once's no", Boolean.FALSE, ReelLoop.answeredAround(now, 1000));
        Settings.PLAY_REELS_ONCE.save(false);
        assertTrue(ReelLoop.loops(true, REEL));
        assertEquals("Facebook's yes", Boolean.TRUE, ReelLoop.answeredAround(now + 400, 1000));
        assertFalse(ReelLoop.loops(false, VIDEO));
        assertEquals("Facebook's no", Boolean.FALSE, ReelLoop.answeredAround(now, 1000));
        assertNull("an end long before", ReelLoop.answeredAround(now + 5000, 1000));
        ReelLoop.forgetForTests();
        assertNull(ReelLoop.answeredAround(now, 1000));
    }

    /** Unpatched, the stub knows no reels, so nothing changes. */
    @Test
    public void theUnfilledStubKnowsNoReels() {
        ReelLoop.forgetForTests();
        Settings.PLAY_REELS_ONCE.save(true);
        assertFalse(ReelLoop.fbShorts(REEL));
        assertTrue(ReelLoop.loops(true, REEL));
    }
}
