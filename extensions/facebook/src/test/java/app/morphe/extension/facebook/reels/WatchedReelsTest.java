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

import com.facebook.graphql.model.GraphQLMedia;
import com.facebook.graphql.model.GraphQLStoryAttachment;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.feed.SeenPostsForTests;
import app.morphe.extension.facebook.media.RecentlyWatchedForTests;
import app.morphe.extension.facebook.media.ResumePlayback;
import app.morphe.extension.facebook.media.ResumePlaybackForTests;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Params;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Player;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Trigger;
import app.morphe.extension.facebook.reels.FollowedReelsForTests.FollowStatus;
import app.morphe.extension.facebook.reels.ReelLanguagesTest.Reel;
import app.morphe.extension.facebook.reels.ReelMidCardsForTests.Section;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #783: reels already watched came back in the Reels viewer. The reporter watched a reel, went back
 * to Home, closed Facebook, and later met the same reel again among the random reels that follow one
 * opened from Home, with `Don't send reel watch history` and `Hide posts you've already seen` on.
 * Hide seen posts remembered the played reel, but only Home's posts and its Reels row asked about it.
 * With `Hide reels you've already watched` on as well, a reel played before comes off the viewer's
 * later pages, at the section, the item insert and the listener walk. The reel a viewer opened on and
 * the one playing stay, and off, under Hide seen posts off, or paused, the pages are as Facebook sent them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class WatchedReelsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Every other page rule is off, so the only rule that may read a reel is the played one. */
    private final ReelWords.Readers readers = new ReelWords.Readers(
            story -> { throw new AssertionError("the language rule is off"); },
            story -> { throw new AssertionError("the words rule is off"); },
            story -> { throw new AssertionError("the link rule is off"); },
            story -> { throw new AssertionError("the likes rule is off"); },
            story -> { throw new AssertionError("the photo rule is off"); });

    private File file;

    @Before
    public void start() throws IOException {
        FollowedReels.forgetViewers();
        file = File.createTempFile("seen-posts", ".txt");
        SeenPostsForTests.useStore(file);
        Settings.HIDE_SEEN_POSTS.save(true);
        Settings.SEEN_POSTS_IN_REELS.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SEEN_POSTS_SWIPED_REELS.resetToDefault();
        Settings.SEEN_POSTS_IN_REELS.resetToDefault();
        Settings.SEEN_POSTS_COME_BACK_ONCE.resetToDefault();
        Settings.HIDE_SEEN_POSTS.resetToDefault();
        Settings.RECENTLY_WATCHED.resetToDefault();
        RecentlyWatchedForTests.forget();
        ResumePlaybackForTests.forget();
        SeenPostsForTests.forgetStore();
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        FollowedReels.forgetViewers();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** A Reels item whose story holds the video [videoId], as a 591 Reels tab item does (S22 2026-12-22). */
    private static Reel reel(String videoId) {
        Reel reel = new Reel(FollowStatus.IS_SUBSCRIBED);
        GraphQLMedia video = new GraphQLMedia("Video");
        video.with("id", videoId);
        reel.story.with("attachments", Collections.singletonList(new GraphQLStoryAttachment(video).with("media", video)));
        return reel;
    }

    /** The player played [videoId] on past the check, as Hide seen posts counts a watch. */
    private static void played(String videoId) {
        SeenPosts.watched(videoId, SeenPosts.videoGeneration());
    }

    private List<?> sections(Object viewer, Section... sections) {
        return FollowedReels.followedSections(viewer, Arrays.asList(sections), FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers);
    }

    private Collection<?> page(Object... items) {
        return FollowedReels.followedOnly(Arrays.asList(items), FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.PAGES_ROUTE);
    }

    private Collection<?> announced(Object... items) {
        return FollowedReels.followedOnly(Arrays.asList(items), FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.ANNOUNCED_ROUTE);
    }

    private static Section section(Object... items) {
        return new Section(new ArrayList<>(Arrays.asList(items)));
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    /**
     * The report's shape: a reel played, Facebook closed, and the same reel back among the next
     * random reels. It comes off the section, the item insert and the listener walk, and the reel
     * beside it stays.
     */
    @Test
    public void aReelPlayedBeforeComesOffTheViewersLaterPagesAfterARestart() {
        played("1001");
        SeenPostsForTests.restart(file);
        Object viewer = new Object();
        Reel first = reel("2001");
        assertEquals(1, ((Section) sections(viewer, section(first)).get(0)).items.size());

        Reel watched = reel("1001");
        Reel fresh = reel("1002");
        Section next = section(watched, fresh);
        List<?> kept = sections(viewer, next);
        assertEquals(Collections.singletonList(next), kept);
        assertEquals(Collections.singletonList(fresh), next.items);
        assertEquals(Collections.singletonList(fresh), new ArrayList<>(page(watched, fresh)));
        assertEquals(Collections.singletonList(fresh), new ArrayList<>(announced(watched, fresh)));

        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains(FollowedReels.PLAYED_REASON + " 1"));
        String sectionLine = line(FollowedReels.SECTIONS_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), sectionLine);
        assertTrue(sectionLine, sectionLine.contains(FollowedReels.PLAYED_REASON + " 1"));
    }

    /**
     * The reel a viewer opened on stays, played or not: the reel tapped in Home's row, a link's or a
     * chat's, handed over in the controller's launch list (#710, #565), and the Reels tab's first reel.
     * The next page's played reel still goes.
     */
    @Test
    public void theReelAViewerOpenedOnStaysWhenItWasPlayedBefore() {
        played("1001");
        played("1003");
        Reel tapped = reel("1001");
        FollowedReels.playerOpening();
        FollowedReels.injectedVideo(Collections.singletonList(tapped));
        assertEquals(1, page(tapped).size());
        assertEquals(1, announced(tapped).size());
        Object viewer = new Object();
        Section opening = section(tapped);
        assertEquals(Collections.singletonList(tapped), ((Section) sections(viewer, opening).get(0)).items);

        Reel later = reel("1003");
        assertTrue(page(later).isEmpty());

        // The Reels tab, opened on a reel played before: a new viewer's first reel stays.
        FollowedReels.forgetViewers();
        Object tab = new Object();
        Reel firstOnTheTab = reel("1003");
        Section tabOpening = section(firstOnTheTab);
        assertEquals(Collections.singletonList(firstOnTheTab), ((Section) sections(tab, tabOpening).get(0)).items);
        Reel again = reel("1001");
        Section tabNext = section(again);
        assertTrue(sections(tab, tabNext).isEmpty());
    }

    /**
     * The reel playing now stays when a page brings it again, as a refresh can: it counts as played
     * a few seconds in, and taking it would pull it from under the viewer. Once another reel starts,
     * the first one goes from later pages.
     */
    @Test
    public void theReelPlayingNowStaysUntilAnotherStarts() {
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        Settings.RECENTLY_WATCHED.save(false);
        Params params = new Params("1001", 30_000);
        params.reel = true;
        Player player = new Player(params);
        ResumePlayback.started(player, Trigger.BY_USER);
        player.position = 3_000;
        RecentlyWatchedForTests.runChecks();

        Reel playing = reel("1001");
        assertEquals(1, page(playing).size());

        Params next = new Params("1002", 30_000);
        next.reel = true;
        ResumePlayback.started(new Player(next), Trigger.BY_USER);
        Reel back = reel("1001");
        assertTrue(page(back).isEmpty());
    }

    /** A reel player starts [videoId] and has played [playedMs] of it when the checks run. */
    private static void onScreen(String videoId, int playedMs) {
        Params params = new Params(videoId, 30_000);
        params.reel = true;
        Player player = new Player(params);
        ResumePlayback.started(player, Trigger.BY_USER);
        player.position = playedMs;
        RecentlyWatchedForTests.runChecks();
    }

    /**
     * The reporter's other case: reels only looked at and swiped past came back too. With `Count reels
     * you swipe past` on, a reel that played on screen about a second goes on the list and comes off
     * later pages, while one flicked straight past doesn't. Off, which is how it ships, only a reel
     * played past the few-second check counts.
     */
    @Test
    public void aReelSwipedPastAfterASecondCountsWithItsSwitchOn() {
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        Settings.RECENTLY_WATCHED.save(false);
        assertFalse(Settings.SEEN_POSTS_SWIPED_REELS.defaultValue);

        onScreen("1001", 1_200);
        onScreen("1009", 0);
        assertEquals("off, a reel swiped past after a second stays", 1, page(reel("1001")).size());

        Settings.SEEN_POSTS_SWIPED_REELS.save(true);
        onScreen("1002", 1_200);
        onScreen("1003", 200);
        onScreen("1009", 0);
        assertTrue("a reel on screen a second counts", page(reel("1002")).isEmpty());
        assertEquals("a reel flicked straight past doesn't", 1, page(reel("1003")).size());
    }

    /** Off, which is how it ships, a played reel stays, and so it does with Hide seen posts off or paused. */
    @Test
    public void offOrPausedThePagesAreAsFacebookSentThem() {
        assertFalse(Settings.SEEN_POSTS_IN_REELS.defaultValue);
        played("1001");
        List<Object> items = Arrays.asList(reel("1001"), reel("1002"));

        Settings.SEEN_POSTS_IN_REELS.save(false);
        assertSame(items, FollowedReels.followedOnly(items, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.PAGES_ROUTE));

        Settings.SEEN_POSTS_IN_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(items, FollowedReels.followedOnly(items, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.PAGES_ROUTE));
        PauseForTests.resume();
        assertEquals(1, page(items.toArray()).size());

        Settings.HIDE_SEEN_POSTS.save(false);
        assertSame(items, FollowedReels.followedOnly(items, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, readers, FollowedReels.PAGES_ROUTE));
        assertEquals("Hide seen posts off forgot the list", 0, SeenPostsForTests.size());
        Settings.HIDE_SEEN_POSTS.save(true);
        assertEquals("a forgotten reel came off", 2, page(items.toArray()).size());
    }

    /**
     * With Let each post come back once on, a played reel shows once more on a later page and goes
     * once it has been played again, as posts and Home's Reels row do. A reel not played isn't read
     * as played, and Forget seen posts brings every played reel back.
     */
    @Test
    public void comeBackOnceAndForgetWorkOnReelsToo() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        played("1001");
        assertEquals(1, page(reel("1001")).size());
        assertEquals(1, page(reel("1001")).size());
        played("1001");
        assertTrue(page(reel("1001")).isEmpty());
        assertEquals(1, page(reel("1009")).size());

        SeenPosts.clear();
        assertEquals(1, page(reel("1001")).size());
    }
}
