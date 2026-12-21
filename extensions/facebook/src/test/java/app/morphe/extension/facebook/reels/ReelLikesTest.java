/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.reels.FollowedReelsForTests.FollowStatus;
import app.morphe.extension.facebook.reels.ReelLanguagesTest.Reel;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.preference.LogBufferManager;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide reels with few likes on the Reels tab (#693): on, a reel whose story has fewer likes than the
 * Fewest likes row comes off its page, 100 when the row is blank. A reel whose story carries no like
 * count, or one with no story, stays, each counted under why. Off or paused, the tab is stock.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelLikesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Each story's like count; a story missing here carries none. */
    private final Map<Object, Long> likes = new IdentityHashMap<>();

    private final ReelWords.Readers readers = new ReelWords.Readers(
            story -> { throw new AssertionError("the language rule is off"); },
            story -> { throw new AssertionError("the words rule is off"); },
            story -> { throw new AssertionError("the link rule is off"); },
            story -> likes.getOrDefault(story, -1L));

    @Before
    public void viewers() {
        // A player another test opened would keep the next page's first reel.
        FollowedReels.forgetViewers();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        FollowedReelsForTests.forgetOpenings();
        Settings.HIDE_FEW_LIKE_REELS.resetToDefault();
        Settings.REEL_LIKE_FLOOR.resetToDefault();
        Settings.REEL_VIEW_FLOOR.resetToDefault();
        Settings.REEL_COMMENT_FLOOR.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        ReelLikes.counts = ReelLikes.PROBED;
        ReelLikes.forgetProbed();
        LogBufferManager.clearLogBuffer();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private Reel reel(long count) {
        Reel reel = new Reel(FollowStatus.CAN_SUBSCRIBE);
        if (count >= 0) likes.put(reel.story, count);
        return reel;
    }

    private Collection<?> filter(Collection<?> page) {
        return FollowedReels.followedOnly(page, FollowedReelsForTests.MODEL, FollowedReelsForTests.STATUSES,
                readers, FollowedReels.PAGES_ROUTE);
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    /** Off, which is how it ships, every reel stays and no like count is read. */
    @Test
    public void offEveryReelStays() {
        assertFalse(Settings.HIDE_FEW_LIKE_REELS.defaultValue);
        List<Object> page = Arrays.asList(reel(3), reel(5000));

        assertSame(page, filter(page));
        assertEquals(null, line(ReelLikes.ROUTE));
    }

    /** On with the row blank, reels under 100 likes go; 100 and more, a reel with no count and a card stay. */
    @Test
    public void onReelsUnderTheFloorComeOff() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        Reel none = reel(0);
        Reel few = reel(99);
        Reel enough = reel(100);
        Reel many = reel(25_000);
        Reel unknown = reel(-1);
        Object card = new Object();

        Collection<?> kept = filter(Arrays.asList(none, few, enough, many, unknown, card));

        assertEquals(Arrays.asList(enough, many, unknown, card), new ArrayList<>(kept));
        String reels = line(ReelLikes.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), reels);
        assertTrue(reels, reels.contains("Removed: " + ReelLikes.FEW + " 2"));
        assertTrue(reels, reels.contains(ReelLikes.ENOUGH + " 2"));
        assertTrue(reels, reels.contains(ReelLikes.NO_COUNT + " 1"));
        assertTrue(reels, reels.contains(ReelLanguages.NO_STORY + " 1"));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains(FollowedReels.FEW_LIKES_REASON + " 2"));
    }

    private Reel counts(int plays, int comments) {
        Reel item = reel(200);
        if (plays >= 0) item.story.with("attachments", List.of(
                new TreeJNI().with("media", new TreeJNI("Video").number("play_count", plays))));
        if (comments >= 0) item.story.with("feedback", new TreeJNI().with("top_level_comments",
                new TreeJNI().number("count", comments)));
        return item;
    }

    private boolean keptOnTab(Object viewer, Reel reel) {
        ReelMidCardsForTests.Section section = new ReelMidCardsForTests.Section(
                new ArrayList<>(List.of(reel)));
        return !FollowedReels.followedSections(viewer, List.of(section), FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers).isEmpty();
    }

    @Test
    public void tenQuietVideosDoNotTurnOffTheMinimumForTheRestOfTheTab() {
        Settings.REEL_COMMENT_FLOOR.save("1000");
        Object tab = new Object();
        assertTrue(keptOnTab(tab, counts(8, 0)));
        for (int r = 0; r < 2; r++) {
            for (int i = 0; i < 16; i++) {
                assertFalse("quiet reel " + (i + 1), keptOnTab(tab, counts(300, 19)));
            }
            assertTrue(keptOnTab(tab, counts(40, 1000)));
        }
        assertFalse(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL));
    }

    @Test
    public void anUnreachableMinimumCanLetOneVideoThroughThenStartsFilteringAgain() {
        Settings.REEL_VIEW_FLOOR.save("999999");
        Object tab = new Object();
        assertTrue(keptOnTab(tab, counts(8, 1000)));
        for (int i = 0; i < 30; i++) assertFalse(keptOnTab(tab, counts(7, 11)));
        Reel visible = counts(8, 18);
        assertTrue(keptOnTab(tab, visible));
        List<Object> insert = List.of(visible);
        assertSame(insert, filter(insert));
        assertFalse(keptOnTab(tab, counts(99, 1000)));
    }

    @Test
    public void viewMinimumUsesActualPlaysAndKeepsMissingCountsAndTheOpenedReel() {
        Reel tapped = counts(0, -1);
        Reel under = counts(49_999, 8);
        Reel at = counts(50_000, 0);
        Reel unknown = counts(-1, 0);
        Object card = new Object();
        List<Object> page = Arrays.asList(tapped, under, at, unknown, card);
        assertSame(page, filter(page));
        Settings.REEL_VIEW_FLOOR.save("1000000");
        assertSame(page, filter(page));
        Settings.REEL_VIEW_FLOOR.save("50000");
        FeedVideoAlone.feedVideoTapped();
        assertEquals(Arrays.asList(tapped, at, unknown, card), new ArrayList<>(filter(page)));
        assertTrue(line(FollowedReels.PAGES_ROUTE).contains("few views 1"));
        FollowedReels.forgetViewers();
        assertEquals(Arrays.asList(at, unknown, card), new ArrayList<>(filter(page)));
        Settings.REEL_VIEW_FLOOR.save("");
        assertSame(page, filter(page));
    }

    /** The opening item and two updates on 590 shared the video, but each had a new story id. */
    @Test
    public void mixedAlbumLaunchKeepsTheSelectedVideoWithoutExemptingLaterPosts() {
        Settings.REEL_VIEW_FLOOR.save("1000");
        Settings.REEL_COMMENT_FLOOR.save("5");
        FeedVideoAlone.feedVideoTapped();
        for (String id : List.of("opening", "refresh", "replacement")) {
            List<?> launch = List.of(albumItem(id, "tapped"));
            FollowedReels.injectedVideo(launch);
            assertSame(id, launch, filter(launch));
            assertSame(id, launch, FollowedReels.followedOnlyAnnounced(launch, FollowedReelsForTests.MODEL));
        }

        // A regular one-item page can even reuse the same video.
        List<?> later = List.of(albumItem("another post", "tapped"));
        assertTrue(filter(later).isEmpty());
        assertTrue(FollowedReels.followedOnlyAnnounced(later, FollowedReelsForTests.MODEL).isEmpty());
        List<?> multiple = List.of(albumItem("first", "one"), albumItem("second", "two"));
        FollowedReels.injectedVideo(multiple);
        assertTrue(filter(multiple).isEmpty());
    }

    private Reel albumItem(String id, String video) {
        Reel reel = counts(-1, 0);
        reel.story.with("id", id);
        reel.story.with("attachments", List.of(new TreeJNI().with("media",
                new TreeJNI("Video").with("id", video).number("play_count", 1))));
        return reel;
    }

    @Test
    public void sidebarCommentTotalWinsAndAnAbsentTotalStillFallsBackOrStaysUnknown() {
        // The comment button reads this feedback field before top_level_comments on 589 and 590.
        int context = -444159457;
        Reel under = reel(200);
        under.story.with("feedback", new TreeJNI().with(context,
                new TreeJNI().with("comments", new TreeJNI().number("total_count", 104))));
        Reel at = counts(500, 4);
        at.story.getTree("feedback".hashCode()).with(context,
                new TreeJNI().with("comments", new TreeJNI().number("total_count", 1000)));
        Reel quiet = counts(500, 2000);
        quiet.story.getTree("feedback".hashCode()).with(context,
                new TreeJNI().with("comments", new TreeJNI().number("total_count", 0)));
        Reel missing = reel(200);
        missing.story.with("feedback", new TreeJNI().with(context,
                new TreeJNI().with("comments", new TreeJNI().number("count", 2))));
        Reel fallback = counts(500, 3);
        fallback.story.getTree("feedback".hashCode()).with(context, new TreeJNI().with("comments", new TreeJNI()));
        assertEquals(104, ReelLikes.PROBED.comments(under.story));
        assertEquals(1000, ReelLikes.PROBED.comments(at.story));
        assertEquals(0, ReelLikes.PROBED.comments(quiet.story));
        assertEquals(-1, ReelLikes.PROBED.comments(missing.story));
        assertEquals(3, ReelLikes.PROBED.comments(fallback.story));
        Settings.REEL_COMMENT_FLOOR.save("1000");
        List<Object> page = Arrays.asList(under, at, quiet, missing, fallback);
        assertEquals(List.of(at, missing), new ArrayList<>(filter(page)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(page, filter(page));
    }

    @Test
    public void commentTotalIncludesRepliesEvenWhenTheTopLevelCountIsMissingOrLower() {
        Reel totalOnly = reel(200);
        totalOnly.story.with("feedback", new TreeJNI().with("top_level_comments",
                new TreeJNI().number("total_count", 4)));
        Reel replies = reel(200);
        replies.story.with("feedback", new TreeJNI().with("top_level_comments",
                new TreeJNI().number("total_count", 5).number("count", 1)));
        assertEquals(4, ReelLikes.PROBED.comments(totalOnly.story));
        assertEquals(5, ReelLikes.PROBED.comments(replies.story));
        Settings.REEL_COMMENT_FLOOR.save("5");
        assertEquals(List.of(replies), new ArrayList<>(filter(Arrays.asList(totalOnly, replies))));
    }

    @Test
    public void aMissingCommentCountIsNotZeroAndTheOtherMinimumStillApplies() {
        Reel quiet = counts(2000, 0);
        Reel at = counts(1000, 5);
        Reel under = counts(999, -1);
        Reel noViews = counts(-1, 4);
        Reel unknown = counts(-1, -1);
        List<Object> page = Arrays.asList(quiet, at, under, noViews, unknown);
        Settings.REEL_COMMENT_FLOOR.save("5");
        assertEquals(Arrays.asList(at, under, unknown), new ArrayList<>(filter(page)));
        Settings.REEL_VIEW_FLOOR.save("1000");
        assertEquals(Arrays.asList(at, unknown), new ArrayList<>(filter(page)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(page, filter(page));
    }

    /** The Fewest likes row sets the floor. */
    @Test
    public void theFewestLikesRowSetsTheFloor() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        Settings.REEL_LIKE_FLOOR.save("1000");
        Reel under = reel(999);
        Reel at = reel(1000);
        Reel over = reel(1200);

        assertEquals(Arrays.asList(at, over), new ArrayList<>(filter(Arrays.asList(under, at, over))));
    }

    /** Blank, zero, too long or not a number reads as 100; anything from 1 to 999,999 is taken as typed. */
    @Test
    public void theFloorReadsDigitsFromOneTo999999() {
        assertEquals(100, ReelLikes.floor(""));
        assertEquals(100, ReelLikes.floor(null));
        assertEquals(100, ReelLikes.floor("0"));
        assertEquals(100, ReelLikes.floor("1000000"));
        assertEquals(100, ReelLikes.floor("5k"));
        assertEquals(1, ReelLikes.floor("1"));
        assertEquals(250, ReelLikes.floor(" 250 "));
        assertEquals(1000, ReelLikes.floor("1000"));
        assertEquals(999_999, ReelLikes.floor("999999"));
    }

    /**
     * With Debug logging on, each Reels tab story read is logged once with its like, comment and
     * play counts, numbers or "none" (#693's probe), however often the tab reads it. Off, nothing.
     */
    @Test
    public void debugLogsEachStorysCountsOnce() {
        Map<Object, long[]> counts = new IdentityHashMap<>();
        ReelLikes.counts = new ReelLikes.Counts() {
            @Override
            public long comments(Object story) {
                return counts.containsKey(story) ? counts.get(story)[0] : -1;
            }

            @Override
            public long plays(Object story) {
                return counts.containsKey(story) ? counts.get(story)[1] : -1;
            }
        };
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        Reel quiet = reel(40);
        Reel busy = reel(2500);
        Reel bare = reel(-1);
        counts.put(quiet.story, new long[]{3, -1});
        counts.put(busy.story, new long[]{0, 81_000});
        List<Object> page = Arrays.asList(quiet, busy, bare);

        filter(page);
        String off = LogBufferManager.buildExportText();
        assertEquals(off, 0, occurrences(off, "a Reels tab story has"));

        BaseSettings.DEBUG.save(true);
        filter(page);
        filter(page);
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, ReelLikes.ROUTE + ": a Reels tab story has likes 40, comments 3, plays none"));
        assertEquals(log, 1, occurrences(log, ReelLikes.ROUTE + ": a Reels tab story has likes 2500, comments 0, plays 81000"));
        assertEquals(log, 1, occurrences(log, ReelLikes.ROUTE + ": a Reels tab story has likes none, comments none, plays none"));
        assertEquals(log, 3, occurrences(log, "a Reels tab story has"));
    }

    private static int occurrences(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) found++;
        return found;
    }

    /** Paused, the switch reads off and the tab is stock. */
    @Test
    public void pausedEveryReelStays() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Object> page = Arrays.asList(reel(1), reel(2));

        assertSame(page, filter(page));
    }
}
