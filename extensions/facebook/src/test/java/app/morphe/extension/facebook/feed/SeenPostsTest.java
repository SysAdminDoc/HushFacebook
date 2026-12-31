/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import com.facebook.graphql.model.GraphQLMedia;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.facebook.feed.SeenPostsForTests.Story;
import app.morphe.extension.facebook.media.RecentlyWatchedForTests;
import app.morphe.extension.facebook.media.ResumePlayback;
import app.morphe.extension.facebook.media.ResumePlaybackForTests;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Params;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Player;
import app.morphe.extension.facebook.media.ResumePlaybackForTests.Trigger;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.WorkerPoolForTests;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide seen posts: a post Facebook counts as seen is remembered by its story or cache id, and the feed guard
 * drops it on a later load for the days the setting names. The store is capped, expires on a lookup,
 * a read and a write, clears off the main thread, is forgotten when the switch goes off, survives a
 * restart through its file, and stays out of the way off, paused or before the settings are ready.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SeenPostsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for GraphQLFeedStoryCategory: only the constant names matter to the guard. */
    enum Category { ORGANIC }

    private static final long HOUR = 60L * 60 * 1000;
    private static final long DAY = 24 * HOUR;

    private File file;
    private final AtomicLong now = new AtomicLong(1_000_000_000_000L);

    @Before
    public void start() throws IOException {
        HookStatus.clear();
        FeedFilterCounters.clear();
        file = File.createTempFile("seen-posts", ".txt");
        SeenPosts.resetForTests();
        SeenPosts.inBuildForTests = Boolean.TRUE;
        SeenPosts.fileForTests = file;
        SeenPosts.laterForTests = () -> { };
        SeenPosts.backgroundForTests = Runnable::run;
        SeenPosts.clock = now::get;
        Settings.HIDE_SEEN_POSTS.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_SEEN_POSTS.resetToDefault();
        Settings.SEEN_POSTS_KEEP.resetToDefault();
        Settings.SEEN_POSTS_COME_BACK_ONCE.resetToDefault();
        Settings.SEEN_POSTS_IN_REELS.resetToDefault();
        SeenPosts.resetForTests();
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        HookStatus.clear();
        FeedFilterCounters.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SEEN_POSTS + ":")) return line;
        }
        return null;
    }

    private static Story video(String cacheId, String mediaId) {
        Story story = new Story(cacheId);
        GraphQLMedia video = new GraphQLMedia("Video");
        video.with("id", mediaId);
        GraphQLStory attachment = new GraphQLStory();
        attachment.with("media", video);
        story.with("attachments", List.of(attachment));
        return story;
    }

    /** #790: a post that went by too fast to count as seen can be put on the list from its menu. */
    @Test
    public void markAsReadInAPostsMenuHidesItOnTheNextLoad() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Context context = RuntimeEnvironment.getApplication();
        Story post = new Story("menu-cache");
        post.with("id", "menu-post");
        Menu menu = WhoSharedForTests.facebooksMenu(context);
        SeenPosts.addMenuRow(menu, new View(context), post, WhoSharedForTests.ICON);
        assertEquals(2, menu.size());
        MenuItem row = menu.getItem(1);
        assertEquals("Mark as read", row.getTitle().toString());
        assertNull("never seen, so it shows", SeenPosts.hideReason(post));
        assertTrue(menu.performIdentifierAction(row.getItemId(), 0));
        assertEquals("hidden from the next load, no return even with come back once on",
                SeenPosts.REASON, SeenPosts.hideReason(post));
        assertTrue(statusLine(), statusLine().contains(SeenPosts.MARKED + " 1"));

        Menu bare = WhoSharedForTests.facebooksMenu(context);
        SeenPosts.addMenuRow(bare, new View(context), new Story(null), WhoSharedForTests.ICON);
        assertEquals("a post with no id it can be remembered by gets no row", 1, bare.size());
    }

    /** Show seen posts until Facebook restarts lets a remembered post back while it's on, and keeps the list. */
    @Test
    public void showingSeenPostsForTheVisitLetsThemBackAndKeepsTheList() {
        Story post = new Story("visit-cache");
        String id = SeenPosts.idOf(post);
        SeenPosts.remember(id, now.get());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(post));
        assertTrue(SeenPosts.toggleShowingThisVisit());
        assertNull("shown for the visit", SeenPosts.hideReason(post));
        assertEquals("the list kept it", 1, SeenPosts.size());
        assertFalse(SeenPosts.toggleShowingThisVisit());
        assertEquals("hidden again", SeenPosts.REASON, SeenPosts.hideReason(post));
    }

    /** #754: the row uses its own card models, never the GraphQLStory passed to the feed guard. */
    @Test
    public void watchedReelsLeaveOnlyTheirOwnCardsOutOfTheNextHomeShelf() throws IOException {
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        Settings.RECENTLY_WATCHED.save(false);
        try {
            Params params = new Params("123456782", 30_000);
            params.reel = true;
            Player player = new Player(params);
            ResumePlayback.started(player, Trigger.BY_USER);
            player.position = 3_000;
            RecentlyWatchedForTests.runChecks();
            assertTrue(RecentlyWatchedForTests.entries().isEmpty());
            SeenPosts.writeNow();
            restart();
            assertEquals(SeenPosts.REASON, SeenPosts.hideReason(video("standalone", "123456782")));
            Object create = new Object();
            Object unreadable = new Object();
            List<Object> original = List.of(create, "123456782", "123456783", unreadable, "123456782", "123456784");
            ArrayList<?> cards = new ArrayList<>(original);
            ArrayList<?> shown = SeenPosts.reelCards(cards, card -> {
                if (card == unreadable) throw new IllegalStateException("released");
                return card instanceof String ? (String) card : null;
            });
            assertEquals(List.of(create, "123456783", unreadable, "123456784"), shown);
            assertEquals("the source list stays intact", original, cards);
            shown.clear();
            assertEquals("the renderer can edit its own copy", original, cards);
            SeenPosts.clear();
            assertSame(cards, SeenPosts.reelCards(cards, Object::toString));
        } finally {
            Settings.RECENTLY_WATCHED.resetToDefault();
            RecentlyWatchedForTests.forget();
            ResumePlaybackForTests.forget();
        }
    }

    @Test
    public void theShelfRespectsPauseSecondLookExpiryAndTheSwitch() {
        String video = "123456782";
        ArrayList<?> cards = new ArrayList<>(List.of(video));
        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.ONE_DAY);
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        SeenPosts.watched(video, SeenPosts.videoGeneration());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        AtomicInteger reads = new AtomicInteger();
        assertSame(cards, SeenPosts.reelCards(cards, card -> {
            reads.incrementAndGet();
            return video;
        }));
        assertEquals(0, reads.get());
        PauseForTests.resume();
        assertSame(cards, SeenPosts.reelCards(cards, Object::toString));
        assertSame(cards, SeenPosts.reelCards(cards, Object::toString));
        SeenPosts.watched(video, SeenPosts.videoGeneration());
        assertTrue(SeenPosts.reelCards(cards, Object::toString).isEmpty());
        assertEquals(1, cards.size());
        now.addAndGet(DAY);
        assertSame(cards, SeenPosts.reelCards(cards, Object::toString));
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(false);
        SeenPosts.watched(video, SeenPosts.videoGeneration());
        Settings.HIDE_SEEN_POSTS.save(false);
        assertSame(cards, SeenPosts.reelCards(cards, Object::toString));
        assertEquals(0, SeenPosts.size());
    }

    /** #754: a video watched in the player can return to Home with another post id. */
    @Test
    public void watchedVideosAndReelsStayOutOfHomeWithoutSavingWatchHistory() throws IOException {
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        Settings.RECENTLY_WATCHED.save(false);
        try {
            for (String id : List.of("123456781", "123456782")) {
                Params params = new Params(id, 30_000);
                params.reel = id.endsWith("2");
                Player player = new Player(params);
                ResumePlayback.started(player, Trigger.BY_USER);
                assertNull(SeenPosts.hideReason(video("before", id)));
                player.position = 3_000;
                RecentlyWatchedForTests.runChecks();
                assertEquals(SeenPosts.REASON, SeenPosts.hideReason(video("return", id)));
                assertTrue(RecentlyWatchedForTests.entries().isEmpty());
            }
            assertNull(SeenPosts.hideReason(video("return", "123456783")));
            SeenPosts.writeNow();
            assertFalse(Files.readString(file.toPath()).contains("12345678"));
            restart();
            assertEquals(SeenPosts.REASON, SeenPosts.hideReason(video("after", "123456782")));
            SeenPosts.clear();
            assertNull(SeenPosts.hideReason(video("after", "123456781")));
        } finally {
            Settings.RECENTLY_WATCHED.resetToDefault();
            RecentlyWatchedForTests.forget();
            ResumePlaybackForTests.forget();
        }
    }

    @Test
    public void aPendingWatchCannotRestoreAForgottenVideoOrHideAReelThatNeverPlayed() {
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        try {
            Player player = new Player(new Params("123456789", 30_000));
            ResumePlayback.started(player, Trigger.BY_USER);
            RecentlyWatchedForTests.runChecks();
            assertNull(SeenPosts.hideReason(video("still", "123456789")));
            ResumePlayback.started(player, Trigger.BY_USER);
            SeenPosts.clear();
            player.position = 3_000;
            RecentlyWatchedForTests.runChecks();
            assertNull(SeenPosts.hideReason(video("forgotten", "123456789")));
            Settings.HIDE_SEEN_POSTS.save(false);
            ResumePlayback.started(player, Trigger.BY_USER);
            Settings.HIDE_SEEN_POSTS.save(true);
            player.position = 6_000;
            RecentlyWatchedForTests.runChecks();
            assertNull(SeenPosts.hideReason(video("disabled", "123456789")));
        } finally {
            RecentlyWatchedForTests.forget();
            ResumePlaybackForTests.forget();
        }
    }

    @Test
    public void dwellingOnAPostDoesNotMarkItsVideoPlayedInOtherPosts() {
        Story original = video("original", "123456789");
        original.with("id", "post-a");
        Story repost = video("shared", "123456789");
        repost.with("id", "post-b");
        SeenPosts.seen(original);
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(original));
        assertNull("the repost was never on screen", SeenPosts.hideReason(repost));
        SeenPosts.watched("123456789", SeenPosts.videoGeneration());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(repost));
    }

    @Test
    public void aCacheIdAlsoDistinguishesUnplayedVideosWithoutAStoryId() {
        SeenPosts.seen(video("first", "123456789"));
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(video("first", "123456789")));
        assertNull(SeenPosts.hideReason(video("second", "123456789")));
    }

    @Test
    public void aSeenVideoCanComeBackOnceAcrossDifferentCopiesOfItsPost() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        SeenPosts.seen(video("first", "123456789"));
        assertNull(SeenPosts.hideReason(video("second", "123456789")));
        SeenPosts.seen(video("second", "123456789"));
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(video("third", "123456789")));
        assertNull(SeenPosts.hideReason(video("new", "999999999")));
    }

    @Test
    public void aRankedPostCountsFromTheViewEvenWhenItsCacheIdChanges() {
        long posted = (now.get() - 4 * DAY) / 1000;
        Story first = new Story("initial");
        first.with("id", "same-post").with("creation_time", posted);
        assertFalse("an older post can still be new", FeedFilter.hideEdge(Category.ORGANIC, first));
        SeenPosts.seen(first);
        SeenPosts.writeNow();
        restart();

        Story repeat = new Story("refreshed");
        repeat.with("id", "same-post").with("creation_time", posted);
        Story other = new Story("other");
        other.with("id", "different-post").with("creation_time", posted);
        now.addAndGet(4 * DAY);
        assertFalse("the post date doesn't identify it", FeedFilter.hideEdge(Category.ORGANIC, other));
        assertTrue("the same story came back within seven days of the view", FeedFilter.hideEdge(Category.ORGANIC, repeat));
        now.addAndGet(3 * DAY);
        assertFalse("the view expired", FeedFilter.hideEdge(Category.ORGANIC, repeat));
    }

    @Test
    public void aPostWithoutACacheIdCanStillReturnByItsStoryId() {
        Story first = new Story(null);
        first.with("id", "stable");
        SeenPosts.seen(first);
        Story repeat = new Story("new");
        repeat.with("id", "stable");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(repeat));
    }

    private static Story inThread(String cacheId, String storyId, String threadId) {
        Story story = new Story(cacheId);
        story.with("id", storyId).with("feedback", new TreeJNI().with("id", threadId));
        return story;
    }

    /** #790: a friend's comment brings a seen post back as a story of its own, over the same comments. */
    @Test
    public void aSeenPostBackAsAnotherStoryIsKnownByItsCommentThread() {
        SeenPosts.seen(inThread("first", "story", "feedback:1"));
        Story again = inThread("second", "a friend commented", "feedback:1");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(again));
        assertTrue(statusLine(), statusLine().contains(SeenPosts.OTHER_STORY + " 1"));
        assertNull("another post's thread", SeenPosts.hideReason(inThread("third", "other story", "feedback:2")));
        assertEquals("one post, one entry", 1, SeenPosts.size());
        assertEquals("the same story isn't another one", SeenPosts.REASON, SeenPosts.hideReason(inThread("fourth", "story", "feedback:1")));
        assertTrue(statusLine(), statusLine().contains(SeenPosts.OTHER_STORY + " 1"));

        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        assertNull("its one return", SeenPosts.hideReason(again));
        SeenPosts.seen(again);
        assertEquals("then neither story", SeenPosts.REASON, SeenPosts.hideReason(inThread("fifth", "story", "feedback:1")));
    }

    /** #790: a list from before threads were read keeps hiding its posts, and carries them over. */
    @Test
    public void aPostKeptByItsStoryIdMovesToItsCommentThread() {
        Story before = new Story("earlier");
        before.with("id", "story");
        SeenPosts.seen(before);
        SeenPosts.writeNow();
        restart();
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(inThread("new", "story", "feedback:1")));
        assertEquals("one post, one entry", 1, SeenPosts.size());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(inThread("newer", "a friend commented", "feedback:1")));
    }

    /** #790: a post you reacted to counts as seen when it comes back, though no dwell remembered it. */
    @Test
    public void aPostYouReactedToStaysOutWhenItComesBackButNeverOnASwap() {
        Story liked = new Story("liked");
        liked.with("id", "liked-post").with("feedback", new TreeJNI().holding("does_viewer_like", true));
        Story loved = new Story("loved");
        loved.with("id", "loved-post").with("feedback", new TreeJNI().with("viewer_feedback_reaction_info", new TreeJNI()));
        Story untouched = new Story("untouched");
        untouched.with("id", "other-post").with("feedback", new TreeJNI().holding("does_viewer_like", false));
        Story swapped = new Story("swapped");
        swapped.with("id", "swapped-post").with("feedback", new TreeJNI().holding("does_viewer_like", true));

        assertFalse("a reaction swapped in over the post on screen goes in",
                FeedFilter.hideSwappedEdge(Category.ORGANIC, swapped, false, false));
        assertEquals("and nothing is remembered from it", 0, SeenPosts.size());
        assertTrue("a liked post coming in", FeedFilter.hideEdge(Category.ORGANIC, liked));
        assertTrue("any other reaction too", FeedFilter.hideEdge(Category.ORGANIC, loved));
        assertFalse("a post you didn't react to", FeedFilter.hideEdge(Category.ORGANIC, untouched));
        assertEquals(2, SeenPosts.size());
        assertTrue(statusLine(), statusLine().contains(SeenPosts.REACTED));

        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story later = new Story("later");
        later.with("id", "later-post").with("feedback", new TreeJNI().holding("does_viewer_like", true));
        assertFalse("Let each post come back once gives it its one return", FeedFilter.hideEdge(Category.ORGANIC, later));
        assertTrue("then it stays out", FeedFilter.hideEdge(Category.ORGANIC, later));

        Settings.HIDE_SEEN_POSTS.save(false);
        Story off = new Story("off");
        off.with("id", "off-post").with("feedback", new TreeJNI().holding("does_viewer_like", true));
        assertFalse("switched off, a reaction hides nothing", FeedFilter.hideEdge(Category.ORGANIC, off));
    }

    @Test
    public void aVideoStillMatchesTheCacheIdRememberedBeforeTheUpdate() {
        Story post = video("earlier", "123456789");
        post.with("id", "post-id");
        SeenPosts.remember(SeenPosts.idOf(post), now.get());
        SeenPosts.writeNow();
        restart();
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(post));
        assertNull("a dwell isn't playback", SeenPosts.hideReason(video("other-post", "123456789")));
    }

    /** #783: only a full watch moved a returned reel on, so one swiped past came back every load. */
    @Test
    public void aReelBackForItsOneReturnStaysOutAfterAQuickLook() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        Settings.RECENTLY_WATCHED.save(false);
        try {
            String video = "123456782";
            SeenPosts.watched(video, SeenPosts.videoGeneration());
            ArrayList<?> cards = new ArrayList<>(List.of(video));
            assertSame("its one return", cards, SeenPosts.reelCards(cards, Object::toString));
            Params params = new Params(video, 30_000);
            params.reel = true;
            Player player = new Player(params);
            ResumePlayback.started(player, Trigger.BY_USER);
            player.position = 600;
            RecentlyWatchedForTests.runChecks();
            assertTrue("then it stays out", SeenPosts.reelCards(cards, Object::toString).isEmpty());
        } finally {
            Settings.RECENTLY_WATCHED.resetToDefault();
            RecentlyWatchedForTests.forget();
            ResumePlaybackForTests.forget();
        }
    }

    /** #790: the guard hid it by its cache id, so no dwell came to give it its story id. */
    @Test
    public void aPostSeenBeforeItsStoryIdCouldBeReadStaysHiddenUnderANewCacheId() {
        Story post = new Story("earlier");
        SeenPosts.seen(post);
        post.with("id", "stable");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(post));
        Story copy = new Story("refreshed");
        copy.with("id", "stable");
        assertEquals("a later load under a new cache id", SeenPosts.REASON, SeenPosts.hideReason(copy));
        assertEquals("one post, one entry", 1, SeenPosts.size());
    }

    @Test
    public void beforeTheSettingsAreReadyAReadKeepsWhatTheLongestChoiceWould() throws IOException {
        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.NINETY_DAYS);
        Files.write(file.toPath(), ((now.get() - 45 * DAY) + " oldpost\n").getBytes(StandardCharsets.UTF_8));
        restart();
        SettingsContextRule.beforeThePauseIsDecided(() -> assertEquals("45 days old stays", 1, SeenPosts.size()));
    }

    @Test
    public void anIdIsKeptAsTheFirstEightBytesOfItsSha256() {
        assertEquals("ba7816bf8f01cfea", SeenPosts.hash("abc"));
    }

    /** #790, #783: the write waits 5 seconds, and Facebook can be gone before then. */
    @Test
    public void leavingFacebookWritesWhatTheDelayedWriteHadNotYet() {
        SeenPosts.remember("post", now.get());
        List<Runnable> writes = new ArrayList<>();
        SeenPosts.backgroundForTests = writes::add;
        SeenPosts.flush();
        assertTrue("a close waits for it", SeenPosts.saving());
        writes.forEach(Runnable::run);
        assertFalse(SeenPosts.saving());
        restart();
        assertEquals(1, SeenPosts.size());
        SeenPosts.flush();
        assertFalse("nothing to write, nothing to wait for", SeenPosts.saving());
    }

    @Test
    public void aSecondLookCarriesOverFromTheOldCacheEntryWithoutCountingTwice() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story post = new Story("earlier");
        SeenPosts.remember(SeenPosts.idOf(post), now.get());
        post.putToCache("id".hashCode(), "stable");
        assertNull(SeenPosts.hideReason(post));
        SeenPosts.seen(post);
        assertEquals("one post, one entry", 1, SeenPosts.size());
        SeenPosts.writeNow();
        restart();
        Story copy = new Story("refreshed");
        copy.with("id", "stable");
        assertEquals("the second view was forgotten", SeenPosts.REASON, SeenPosts.hideReason(copy));
    }

    @Test
    public void aFreshCacheEntryCannotOverrideAnEarlierSecondLook() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story old = new Story("earlier");
        SeenPosts.seen(old);
        assertNull(SeenPosts.hideReason(old));
        SeenPosts.seen(old);
        Story copy = new Story("refreshed");
        copy.with("id", "stable");
        SeenPosts.seen(copy);
        old.with("id", "stable");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(old));
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(copy));
    }

    @Test
    public void aDwellMergesBothStagesEvenBeforeTheNextFilterPass() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story old = new Story("earlier");
        SeenPosts.seen(old);
        assertNull(SeenPosts.hideReason(old));
        Story copy = new Story("refreshed");
        copy.with("id", "stable");
        SeenPosts.seen(copy);
        old.with("id", "stable");
        SeenPosts.seen(old);
        assertEquals(1, SeenPosts.size());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(copy));
    }

    @Test
    public void theLaterCacheDwellSurvivesTheOlderStorysExpiry() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.ONE_DAY);
        Story post = new Story("first");
        post.with("id", "stable");
        SeenPosts.seen(post);
        now.addAndGet(HOUR);
        Story copy = new Story("other");
        SeenPosts.seen(copy);
        assertNull(SeenPosts.hideReason(copy));
        SeenPosts.seen(copy);
        copy.with("id", "stable");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(copy));
        SeenPosts.writeNow();
        restart();
        now.addAndGet(23 * HOUR);
        Story next = new Story("new");
        next.with("id", "stable");
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(next));
        now.addAndGet(HOUR);
        assertNull(SeenPosts.hideReason(next));
    }

    @Test
    public void aBuilderCopyCanKeepItsVideoIdInTheModelCache() {
        Story post = new Story("copy");
        GraphQLMedia video = new GraphQLMedia("Video");
        video.putToCache("id".hashCode(), "123456789");
        GraphQLStory attachment = new GraphQLStory();
        attachment.putToCache("media".hashCode(), video);
        post.putToCache("attachments".hashCode(), List.of(attachment));
        assertNull(SeenPosts.hideReason(post));
        SeenPosts.watched("123456789", SeenPosts.videoGeneration());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(post));
        post.putToCache("attachments".hashCode(), List.of(attachment, new GraphQLStory()));
        assertNull("watching one video shouldn't hide an album", SeenPosts.hideReason(post));
    }

    @Test
    public void aSeenPostIsHiddenOnALaterLoadAndAnotherPostIsNot() {
        Story first = new Story("post-one");
        assertNull("a post nobody saw was hidden", SeenPosts.hideReason(first));
        SeenPosts.seen(first);
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(first));
        assertNull("a different post was hidden", SeenPosts.hideReason(new Story("post-two")));
        assertEquals(FamilyNames.SEEN_POSTS + ": invoked 4, 2 found, 0 missing. Counted: " + SeenPosts.REMEMBERED
                + " 1, " + SeenPosts.HIDDEN + " 1", statusLine());
    }

    @Test
    public void theFeedGuardDropsASeenPostAndCountsIt() {
        Story story = new Story("guarded");
        assertFalse(FeedFilter.hideEdge(Category.ORGANIC, story));
        SeenPosts.seen(story);
        assertTrue("a seen post stayed in the feed", FeedFilter.hideEdge(Category.ORGANIC, story));
        assertFalse("a post nobody saw was dropped", FeedFilter.hideEdge(Category.ORGANIC, new Story("fresh")));
        assertTrue(FeedFilterCounters.report().toString(), FeedFilterCounters.report().toString().contains(SeenPosts.REASON));
    }

    /**
     * #186: with Let each post come back once on, a post scrolled past once shows the next time it
     * comes back, stays while it hasn't been scrolled past again, and goes after the second look.
     * The control: with that switch off the first return is hidden, and turning it off hides a post
     * already let back.
     */
    @Test
    public void withComeBackOnceAPostReturnsOnceAndGoesAfterTheSecondLook() {
        Story story = new Story("came back");
        SeenPosts.seen(story);
        assertEquals("the control: off, the first return is hidden", SeenPosts.REASON, SeenPosts.hideReason(story));

        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        assertNull("a post seen once didn't come back", SeenPosts.hideReason(story));
        assertEquals(SeenPosts.BACK, SeenPosts.stageOf(SeenPosts.idOf(story)));
        assertNull("a post back but not scrolled past again was hidden", SeenPosts.hideReason(story));
        SeenPosts.seen(story);
        assertEquals(SeenPosts.AGAIN, SeenPosts.stageOf(SeenPosts.idOf(story)));
        assertEquals("a post scrolled past after its return came back again", SeenPosts.REASON, SeenPosts.hideReason(story));
        assertTrue(statusLine(), statusLine().contains(SeenPosts.LET_BACK + " 1"));

        Story other = new Story("let back, then the switch went off");
        SeenPosts.seen(other);
        assertNull(SeenPosts.hideReason(other));
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(false);
        assertEquals("a post let back stayed with the switch off", SeenPosts.REASON, SeenPosts.hideReason(other));
    }

    @Test
    public void theFeedGuardLetsAPostBackOnceAndThenDropsIt() {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story story = new Story("guarded twice");
        assertFalse(FeedFilter.hideEdge(Category.ORGANIC, story));
        SeenPosts.seen(story);
        assertFalse("the first return was dropped", FeedFilter.hideEdge(Category.ORGANIC, story));
        SeenPosts.seen(story);
        assertTrue("a post seen after its return stayed in the feed", FeedFilter.hideEdge(Category.ORGANIC, story));
    }

    /**
     * Where each post got to is kept in its line, so a restart neither hands out a second return
     * nor forgets the second look. A post seen once keeps the line it always had.
     */
    @Test
    public void aRestartKeepsWhereEachPostGotTo() throws IOException {
        Settings.SEEN_POSTS_COME_BACK_ONCE.save(true);
        Story back = new Story("back before the restart");
        Story once = new Story("seen once before the restart");
        Story again = new Story("seen again before the restart");
        SeenPosts.seen(back);
        SeenPosts.seen(once);
        SeenPosts.seen(again);
        assertNull(SeenPosts.hideReason(back));
        assertNull(SeenPosts.hideReason(again));
        SeenPosts.seen(again);
        SeenPosts.writeNow();
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertTrue(text, text.matches("\\d+ [0-9a-f]{16} 2\\n\\d+ [0-9a-f]{16}\\n\\d+ [0-9a-f]{16} 3\\n"));

        restart();
        assertNull("a post back before the restart was hidden before a second look", SeenPosts.hideReason(back));
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(again));
        assertNull("a post seen once lost its return over a restart", SeenPosts.hideReason(once));
        assertEquals(SeenPosts.BACK, SeenPosts.stageOf(SeenPosts.idOf(once)));
    }

    @Test
    public void aLineWithABadStageIsDroppedAndOneWithoutAStageIsSeenOnce() throws IOException {
        long at = now.get();
        Files.write(file.toPath(), (at + " plain\n" + at + " back 2\n" + at + " odd 9\n" + at + " word x\n")
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(2, SeenPosts.size());
        assertEquals(SeenPosts.ONCE, SeenPosts.stageOf("plain"));
        assertEquals(SeenPosts.BACK, SeenPosts.stageOf("back"));
        assertEquals(0, SeenPosts.stageOf("odd"));
    }

    @Test
    public void offNothingIsRememberedOrHidden() {
        Settings.HIDE_SEEN_POSTS.save(false);
        Story story = new Story("off");
        SeenPosts.seen(story);
        assertEquals("a post was remembered with the switch off", 0, SeenPosts.size());
        SeenPosts.remember(SeenPosts.idOf(story), now.get());
        assertNull("a post was hidden with the switch off", SeenPosts.hideReason(story));
        Settings.HIDE_SEEN_POSTS.save(true);
        SeenPosts.seen(story);
        assertEquals("the control: the same post is hidden with it on", SeenPosts.REASON, SeenPosts.hideReason(story));
    }

    /**
     * A list left from when the switch was on is forgotten once a hook finds it off, as after an
     * import or a reset turned it off, file and all. It isn't emptied again for every post, and
     * turning the switch back on starts from nothing.
     */
    @Test
    public void aHookThatFindsTheSwitchOffForgetsTheListOnce() {
        Story story = new Story("left over");
        SeenPosts.seen(story);
        SeenPosts.writeNow();
        assertTrue("the store wasn't written", file.length() > 0);
        List<Runnable> writes = new ArrayList<>();
        SeenPosts.backgroundForTests = writes::add;

        Settings.HIDE_SEEN_POSTS.save(false);
        assertNull(SeenPosts.hideReason(story));
        assertEquals("the list outlived the switch", 0, SeenPosts.size());
        assertEquals("the file was written on the hook's own thread", 1, writes.size());
        assertTrue("the file went before the background write ran", file.length() > 0);
        writes.get(0).run();
        assertFalse("the file outlived the switch", file.exists());

        SeenPosts.hideReason(new Story("another"));
        SeenPosts.seen(new Story("another"));
        assertEquals("the list was emptied again for every post", 1, writes.size());

        Settings.HIDE_SEEN_POSTS.save(true);
        assertNull("a post from before the switch went off was hidden", SeenPosts.hideReason(story));
    }

    /** A pause keeps the list: only the switch going off forgets it. */
    @Test
    public void aPauseKeepsTheList() {
        Story story = new Story("kept");
        SeenPosts.seen(story);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        SeenPosts.hideReason(story);
        SeenPosts.seen(new Story("while paused"));
        PauseForTests.resume();
        assertEquals(1, SeenPosts.size());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(story));
    }

    @Test
    public void pausedFacebookIsLeftAlone() {
        Story story = new Story("paused");
        SeenPosts.remember(SeenPosts.idOf(story), now.get());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(story));
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertNull("a Hushfacebook paused by " + reason + " hid a post", SeenPosts.hideReason(story));
            SeenPosts.seen(new Story("seen while paused"));
            PauseForTests.resume();
        }
        assertEquals("a post was remembered while paused", 1, SeenPosts.size());
    }

    @Test
    public void aPostIsForgottenAfterTheDaysTheSettingNames() {
        Story story = new Story("expiry");
        SeenPosts.seen(story);
        assertEquals(SeenPosts.Keep.SEVEN_DAYS, Settings.SEEN_POSTS_KEEP.get());
        now.addAndGet(6 * DAY + 23 * HOUR);
        assertEquals("a post was forgotten early", SeenPosts.REASON, SeenPosts.hideReason(story));
        now.addAndGet(2 * HOUR);
        assertNull("a post stayed hidden past its days", SeenPosts.hideReason(story));
        assertEquals("an expired post stayed in the store", 0, SeenPosts.size());

        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.THREE_DAYS);
        SeenPosts.seen(story);
        now.addAndGet(2 * DAY);
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(story));
        now.addAndGet(2 * DAY);
        assertNull("three days didn't expire a post", SeenPosts.hideReason(story));

        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.ONE_DAY);
        SeenPosts.seen(story);
        now.addAndGet(25 * HOUR);
        assertNull(SeenPosts.hideReason(story));

        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.THIRTY_DAYS);
        SeenPosts.seen(story);
        now.addAndGet(29 * DAY);
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(story));

        // The longer choice #317 asked for keeps a post hidden past a month, and lets it go at 90 days.
        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.NINETY_DAYS);
        Story longer = new Story("ninety");
        SeenPosts.seen(longer);
        now.addAndGet(89 * DAY);
        assertEquals("90 days forgot a post early", SeenPosts.REASON, SeenPosts.hideReason(longer));
        now.addAndGet(2 * DAY);
        assertNull("90 days didn't expire a post", SeenPosts.hideReason(longer));
        assertEquals(SeenPosts.Keep.NINETY_DAYS, SeenPosts.Keep.fromFile("90_days"));
    }

    @Test
    public void theStoreKeepsTheNewestAndDropsTheOldest() {
        for (int i = 0; i < SeenPosts.CAP + 5; i++) SeenPosts.remember("id" + i, now.get() + i);
        assertEquals(SeenPosts.CAP, SeenPosts.size());
        // Looked up after the newest was seen: a lookup before it would find a time ahead of the clock.
        long later = now.get() + SeenPosts.CAP + 5;
        assertFalse("the oldest post was kept", SeenPosts.isRemembered("id0", later, DAY));
        assertFalse(SeenPosts.isRemembered("id4", later, DAY));
        assertTrue("the first post past the cut was dropped", SeenPosts.isRemembered("id5", later, DAY));
        assertTrue("the newest post was dropped", SeenPosts.isRemembered("id" + (SeenPosts.CAP + 4), later, DAY));
    }

    /**
     * #783: the Reels viewer reads played reels from this store, so they share its bound. Past
     * {@link SeenPosts#CAP} the oldest watch goes first, the file keeps no more than that after a
     * restart, and only a reel still remembered counts as played.
     */
    @Test
    public void playedReelsShareTheStoresBound() throws IOException {
        Settings.SEEN_POSTS_IN_REELS.save(true);
        for (int i = 0; i <= SeenPosts.CAP; i++) {
            now.incrementAndGet();
            SeenPosts.watched(String.valueOf(5_000_000 + i), SeenPosts.videoGeneration());
        }
        assertEquals(SeenPosts.CAP, SeenPosts.size());
        assertTrue(SeenPosts.reelsOn());
        assertFalse("the oldest watch outlived the bound", SeenPosts.playedReel(video("oldest", "5000000")));
        assertTrue("the newest watch was dropped",
                SeenPosts.playedReel(video("newest", String.valueOf(5_000_000 + SeenPosts.CAP))));
        SeenPosts.writeNow();
        assertEquals(SeenPosts.CAP, Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).size());
        restart();
        assertEquals(SeenPosts.CAP, SeenPosts.size());
        assertTrue(SeenPosts.playedReel(video("after", "5000001")));
    }

    /** #783: the report names the surface, Home's Reels row or the Reels pages, apart from the feed. */
    @Test
    public void eachVideoSurfaceCountsUnderItsOwnName() {
        Settings.SEEN_POSTS_IN_REELS.save(true);
        SeenPosts.watched("5200000", SeenPosts.videoGeneration());
        assertTrue(SeenPosts.playedReel(video("pages", "5200000")));
        ArrayList<?> cards = new ArrayList<>(List.of("5200000"));
        assertTrue(SeenPosts.reelCards(cards, Object::toString).isEmpty());
        SeenPosts.notWatched(SeenPosts.videoGeneration());
        String line = statusLine();
        assertTrue(line, line.contains(SeenPosts.WATCHED + " 1"));
        assertTrue(line, line.contains(SeenPosts.PAGES_HIDDEN + " 1"));
        assertTrue(line, line.contains(SeenPosts.ROW_HIDDEN + " 1"));
        assertTrue(line, line.contains(SeenPosts.NOT_PLAYED_ON + " 1"));
        assertFalse("the feed's count stays the feed's", line.contains(SeenPosts.HIDDEN));
    }

    /** #783: the video started last keeps its pass while it could still be playing, and no longer. */
    @Test
    public void theVideoStartedLastKeepsItsPassOnlyWhileItCouldStillBePlaying() {
        Settings.SEEN_POSTS_IN_REELS.save(true);
        SeenPosts.watched("5100000", SeenPosts.videoGeneration());
        SeenPosts.playing("5100000");
        assertFalse("a page pulled it from under you", SeenPosts.playedReel(video("now", "5100000")));
        now.addAndGet(SeenPosts.PLAYING_KEEP_MS);
        assertTrue("the last one watched came back", SeenPosts.playedReel(video("later", "5100000")));
    }

    @Test
    public void seeingAPostAgainMakesItTheNewest() {
        SeenPosts.remember("a", now.get());
        SeenPosts.remember("b", now.get());
        assertFalse("a post seen again counted as new", SeenPosts.remember("a", now.get() + HOUR));
        assertTrue(SeenPosts.isRemembered("a", now.get() + HOUR, DAY));
    }

    @Test
    public void forgetSeenPostsEmptiesTheStoreAndItsFile() throws IOException {
        Story story = new Story("clear");
        SeenPosts.seen(story);
        SeenPosts.writeNow();
        assertTrue("the store wasn't written", file.length() > 0);
        SeenPosts.clear();
        assertEquals(0, SeenPosts.size());
        assertNull(SeenPosts.hideReason(story));
        assertFalse("the file is still there", file.exists());
    }

    /**
     * Forget seen posts runs on the main thread, so it empties the list at once and hands the file
     * to a background thread. It works with the switch off too.
     */
    @Test
    public void forgetSeenPostsLeavesTheFileToABackgroundThread() {
        SeenPosts.seen(new Story("main thread"));
        SeenPosts.writeNow();
        Settings.HIDE_SEEN_POSTS.save(false);
        List<Runnable> writes = new ArrayList<>();
        SeenPosts.backgroundForTests = writes::add;
        SeenPosts.clear();
        assertEquals(0, SeenPosts.size());
        assertTrue("the file was touched on the caller's thread", file.length() > 0);
        assertEquals(1, writes.size());
        writes.get(0).run();
        assertFalse(file.exists());
    }

    /**
     * Posts past their days go when the file is read, so a list from before a long break doesn't
     * wait for each post to be looked up, and again when it's written. A time more than a day
     * ahead of the clock goes as well.
     */
    @Test
    public void postsPastTheirDaysArePrunedOnReadAndOnWrite() throws IOException {
        long fresh = now.get() - HOUR;
        Files.write(file.toPath(), ((now.get() - 8 * DAY) + " old\n" + fresh + " fresh\n" + (now.get() + 2 * DAY)
                + " ahead\n").getBytes(StandardCharsets.UTF_8));
        assertEquals("the read kept a post past its days or ahead of the clock", 1, SeenPosts.size());
        SeenPosts.writeNow();
        assertEquals(fresh + " fresh\n", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));

        now.addAndGet(7 * DAY);
        SeenPosts.writeNow();
        assertFalse("the write kept a post past its days", file.exists());
        assertEquals(0, SeenPosts.size());
    }

    /**
     * A clock set far back leaves times more than a day ahead of it. Such a post counts as past its
     * days rather than staying hidden until the clock catches up and the whole keep time after that.
     * This test used to set the clock back an hour, which the day of slack now covers.
     */
    @Test
    public void aPostSeenFarAheadOfTheClockIsNotHidden() {
        Story story = new Story("clock set back");
        SeenPosts.seen(story);
        now.addAndGet(-(DAY + HOUR));
        assertNull("a post seen over a day after now stayed hidden", SeenPosts.hideReason(story));
        assertEquals(0, SeenPosts.size());
        assertTrue(SeenPosts.expired(now.get() + DAY + 1, now.get(), DAY));
        assertFalse(SeenPosts.expired(now.get(), now.get(), DAY));
    }

    /**
     * A one-second correction, or a few minutes of drift, must not bring back the post just seen.
     * A time up to a day ahead counts as now, so the post stays hidden for its whole keep time from
     * the corrected clock, and not a moment longer.
     */
    @Test
    public void aSmallClockCorrectionKeepsAJustSeenPostHidden() {
        Settings.SEEN_POSTS_KEEP.save(SeenPosts.Keep.ONE_DAY);
        Story story = new Story("clock nudged");
        long seenAt = now.get();
        SeenPosts.seen(story);
        now.addAndGet(-1_000);
        assertEquals("one second back brought the post back", SeenPosts.REASON, SeenPosts.hideReason(story));
        now.addAndGet(-HOUR);
        assertEquals("an hour back brought the post back", SeenPosts.REASON, SeenPosts.hideReason(story));
        assertEquals(1, SeenPosts.size());
        assertFalse(SeenPosts.expired(now.get() + DAY, now.get(), DAY));
        assertFalse(SeenPosts.expired(now.get() + 1, now.get(), DAY));
        assertFalse(SeenPosts.expired(now.get() + HOUR, now.get() + HOUR + DAY - 1, DAY));
        assertTrue(SeenPosts.expired(now.get() + HOUR, now.get() + HOUR + DAY, DAY));
        now.set(seenAt + DAY - 1);
        assertEquals("the keep time hasn't run out yet", SeenPosts.REASON, SeenPosts.hideReason(story));
        now.set(seenAt + DAY);
        assertNull("a day on, the post is past its day", SeenPosts.hideReason(story));
    }

    /**
     * With debug logging on, the feed guard's line and the seen hook's line name a post by the same
     * short id, with the switch off too, and a post with no cache id gets none. Without debug
     * logging neither line is written.
     */
    @Test
    public void theGuardAndTheSeenHookNameAPostByOneShortId() {
        Settings.HIDE_SEEN_POSTS.save(false);
        Story story = new Story("paired");
        String shortId = SeenPosts.idOf(story).substring(0, 6);
        try {
            BaseSettings.DEBUG.save(true);
            LogBufferManager.clearLogBuffer();
            FeedFilter.hideEdge(Category.ORGANIC, story);
            SeenPosts.seen(story);
            FeedFilter.hideEdge(Category.ORGANIC, new GraphQLStory());
            String log = LogBufferManager.buildExportText();
            List<String> edges = new ArrayList<>();
            List<String> seen = new ArrayList<>();
            for (String line : log.split("\n")) {
                if (line.contains("Feed edge: ")) edges.add(line.trim());
                if (line.contains("Feed row seen: ")) seen.add(line.trim());
            }
            assertEquals(log, 2, edges.size());
            assertTrue(edges.get(0), edges.get(0).endsWith(" id=" + shortId));
            assertFalse(edges.get(1), edges.get(1).contains(" id="));
            assertEquals(log, 1, seen.size());
            assertTrue(seen.get(0), seen.get(0).endsWith(" id=" + shortId));

            BaseSettings.DEBUG.save(false);
            LogBufferManager.clearLogBuffer();
            FeedFilter.hideEdge(Category.ORGANIC, story);
            SeenPosts.seen(story);
            String quiet = LogBufferManager.buildExportText();
            assertFalse(quiet, quiet.contains("Feed row seen"));
            assertFalse(quiet, quiet.contains("Feed edge"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    /** A second post class whose getCacheId() is its own method, so the reader differs from Story's. */
    private static final class OtherStory extends GraphQLStory {
        private final String id;

        OtherStory(String id) {
            this.id = id;
        }

        public String getCacheId() {
            return id;
        }
    }

    /**
     * The reader and the class it was found on are one object, so a thread that sees a class never
     * gets another class's reader. Two classes asked from several threads each answer for their own
     * id, never a miss from a reader invoked on the wrong class.
     */
    @Test
    public void everyThreadGetsTheReaderOfItsOwnClass() throws Exception {
        String expectedStory = SeenPosts.idOf(new Story("one"));
        String expectedOther = SeenPosts.idOf(new OtherStory("two"));
        assertNotNull(expectedStory);
        assertNotNull(expectedOther);
        assertFalse(expectedStory.equals(expectedOther));
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);
        try {
            List<java.util.concurrent.Future<Integer>> runs = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final boolean story = t % 2 == 0;
                runs.add(pool.submit(() -> {
                    int wrong = 0;
                    for (int i = 0; i < 20_000; i++) {
                        String got = story ? SeenPosts.idOf(new Story("one")) : SeenPosts.idOf(new OtherStory("two"));
                        if (!(story ? expectedStory : expectedOther).equals(got)) wrong++;
                    }
                    return wrong;
                }));
            }
            for (java.util.concurrent.Future<Integer> run : runs) assertEquals(0, (int) run.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void theFileHoldsAHashAndTheTimeNeverTheId() throws IOException {
        SeenPosts.seen(new Story("secret-cache-id-12345"));
        SeenPosts.writeNow();
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertFalse("the cache id is in the file", text.contains("secret-cache-id"));
        assertTrue(text, text.matches("\\d+ [0-9a-f]{16}\\n"));
    }

    @Test
    public void aRestartReadsTheStoreBack() {
        Story story = new Story("restart");
        SeenPosts.seen(story);
        SeenPosts.writeNow();
        SeenPosts.resetForTests();
        SeenPosts.inBuildForTests = Boolean.TRUE;
        SeenPosts.fileForTests = file;
        SeenPosts.laterForTests = () -> { };
        SeenPosts.backgroundForTests = Runnable::run;
        SeenPosts.clock = now::get;
        assertEquals("a restart forgot the posts", 1, SeenPosts.size());
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(story));
    }

    @Test
    public void aDamagedFileLosesOnlyItsDamagedLines() throws IOException {
        Files.write(file.toPath(), ("garbage\n" + now.get() + " goodid\nnot-a-number x\n").getBytes(StandardCharsets.UTF_8));
        assertEquals(1, SeenPosts.size());
        assertTrue(SeenPosts.isRemembered("goodid", now.get(), DAY));
    }

    @Test
    public void aUnitWithNoIdOrNotAPostIsLeftAlone() {
        SeenPosts.seen(new Story(null));
        SeenPosts.seen(new Story(""));
        SeenPosts.seen(new Object());
        SeenPosts.seen(new GraphQLStory());
        SeenPosts.seen(new Story("throws") {
            @Override public String getCacheId() {
                throw new IllegalStateException("released");
            }
        });
        assertEquals(0, SeenPosts.size());
        assertNull(SeenPosts.hideReason(new Story(null)));
        assertNull(SeenPosts.hideReason(new Object()));
        assertNull(SeenPosts.hideReason(null));
        assertTrue(statusLine(), statusLine().contains(SeenPosts.NO_ID + " "));
    }

    @Test
    public void aPostNotInTheBuildIsNeverHidden() {
        Story story = new Story("not in build");
        SeenPosts.remember(SeenPosts.idOf(story), now.get());
        SeenPosts.inBuildForTests = Boolean.FALSE;
        assertNull(SeenPosts.hideReason(story));
        assertFalse(FeedFilter.hideEdge(Category.ORGANIC, story));
    }

    /**
     * The delayed write finding every worker busy is tried again. It used to stay marked as
     * scheduled, so no later post scheduled anything and the next start had neither post.
     */
    @Test
    public void aRefusedFlushIsTriedAgainAndBothPostsSurviveARestart() throws Exception {
        AtomicInteger schedules = new AtomicInteger();
        SeenPosts.laterForTests = schedules::incrementAndGet;
        SeenPosts.backgroundForTests = null;
        Story first = new Story("before the refusal");
        Story second = new Story("after the refusal");
        SeenPosts.seen(first);
        assertEquals(1, schedules.get());
        try (WorkerPoolForTests ignored = WorkerPoolForTests.fill()) {
            SeenPosts.startWrite();
        }
        assertEquals("a refused write wasn't tried again", 2, schedules.get());
        SeenPosts.seen(second);
        SeenPosts.startWrite();
        Utils.awaitBackgroundTasksForTests();
        restart();
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(first));
        assertEquals(SeenPosts.REASON, SeenPosts.hideReason(second));
    }

    /**
     * Forget seen posts finding every worker busy still deletes the file once one is free. It used
     * to drop the delete, and the next start read the forgotten posts back.
     */
    @Test
    public void aRefusedForgetIsTriedAgainSoTheFileCantBringThePostsBack() throws Exception {
        Story story = new Story("forget refused");
        SeenPosts.seen(story);
        SeenPosts.writeNow();
        assertTrue("the store wasn't written", file.length() > 0);
        AtomicInteger schedules = new AtomicInteger();
        SeenPosts.laterForTests = schedules::incrementAndGet;
        SeenPosts.backgroundForTests = null;
        try (WorkerPoolForTests ignored = WorkerPoolForTests.fill()) {
            SeenPosts.clear();
        }
        assertEquals(0, SeenPosts.size());
        assertEquals("a refused delete wasn't tried again", 1, schedules.get());
        SeenPosts.startWrite();
        Utils.awaitBackgroundTasksForTests();
        assertFalse("the file outlived Forget seen posts", file.exists());
        restart();
        assertEquals(0, SeenPosts.size());
        assertNull(SeenPosts.hideReason(story));
    }

    /**
     * A write the disk doesn't take leaves the last good file as it was and the store marked for
     * another try, with a post seen in between kept too. It used to count as written, so nothing
     * was tried again until the next post.
     */
    @Test
    public void aWriteTheDiskRefusesKeepsTheLastGoodFileAndIsTriedAgain() throws IOException {
        SeenPosts.seen(new Story("already on disk"));
        SeenPosts.writeNow();
        byte[] good = Files.readAllBytes(file.toPath());
        AtomicInteger schedules = new AtomicInteger();
        SeenPosts.laterForTests = schedules::incrementAndGet;
        File blocked = blockTheWorkFile();
        try {
            SeenPosts.seen(new Story("not on disk yet"));
            SeenPosts.writeNow();
            assertTrue("a failed write changed the last good file", java.util.Arrays.equals(good, Files.readAllBytes(file.toPath())));
            assertEquals("a write that didn't land wasn't tried again", 2, schedules.get());
            SeenPosts.seen(new Story("seen while it was failing"));
        } finally {
            unblock(blocked);
        }
        SeenPosts.writeNow();
        restart();
        assertEquals(3, SeenPosts.size());
    }

    /** Retries stop after {@link SeenPosts#MAX_RETRIES} in a row, and the next post tries again. */
    @Test
    public void retriesStopAtTheLimitAndTheNextPostTriesAgain() throws IOException {
        AtomicInteger schedules = new AtomicInteger();
        SeenPosts.laterForTests = schedules::incrementAndGet;
        File blocked = blockTheWorkFile();
        try {
            SeenPosts.seen(new Story("stuck"));
            for (int i = 0; i <= SeenPosts.MAX_RETRIES; i++) SeenPosts.writeNow();
            assertEquals(1 + SeenPosts.MAX_RETRIES, schedules.get());
            SeenPosts.seen(new Story("next"));
            assertEquals(2 + SeenPosts.MAX_RETRIES, schedules.get());
        } finally {
            unblock(blocked);
        }
        SeenPosts.writeNow();
        restart();
        assertEquals(2, SeenPosts.size());
    }

    /**
     * Forget seen posts still deletes the file when writes before it used up their retries. A
     * refused Forget went through the same count, so it was never tried again, and the next start
     * read the forgotten posts back.
     */
    @Test
    public void aForgetAfterTheRetriesRanOutIsStillTriedAgain() throws Exception {
        Story story = new Story("forget after the limit");
        SeenPosts.seen(story);
        SeenPosts.writeNow();
        assertTrue("the store wasn't written", file.length() > 0);
        AtomicInteger schedules = new AtomicInteger();
        SeenPosts.laterForTests = schedules::incrementAndGet;
        File blocked = blockTheWorkFile();
        try {
            SeenPosts.seen(new Story("stuck"));
            for (int i = 0; i <= SeenPosts.MAX_RETRIES; i++) SeenPosts.writeNow();
            assertEquals(1 + SeenPosts.MAX_RETRIES, schedules.get());
        } finally {
            unblock(blocked);
        }
        SeenPosts.backgroundForTests = null;
        try (WorkerPoolForTests ignored = WorkerPoolForTests.fill()) {
            SeenPosts.clear();
        }
        assertEquals("a refused Forget past the limit wasn't tried again", 2 + SeenPosts.MAX_RETRIES, schedules.get());
        SeenPosts.startWrite();
        Utils.awaitBackgroundTasksForTests();
        assertFalse("the file outlived Forget seen posts", file.exists());
        restart();
        assertEquals(0, SeenPosts.size());
        assertNull(SeenPosts.hideReason(story));
    }

    /** A folder, not empty, where the write's work file goes, so it can't be opened or deleted. */
    private File blockTheWorkFile() throws IOException {
        File blocked = new File(file.getPath() + ".tmp");
        assertTrue(blocked.mkdir());
        assertTrue(new File(blocked, "inside").createNewFile());
        return blocked;
    }

    private static void unblock(File blocked) {
        //noinspection ResultOfMethodCallIgnored
        new File(blocked, "inside").delete();
        //noinspection ResultOfMethodCallIgnored
        blocked.delete();
    }

    /** What a new process finds: the store read back from its file. */
    private void restart() {
        SeenPosts.resetForTests();
        SeenPosts.inBuildForTests = Boolean.TRUE;
        SeenPosts.fileForTests = file;
        SeenPosts.laterForTests = () -> { };
        SeenPosts.backgroundForTests = Runnable::run;
        SeenPosts.clock = now::get;
    }
}
