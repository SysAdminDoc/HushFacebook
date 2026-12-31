/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;

import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.feed.FeedFilter;
import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Hide seen stories and Hide stories you scrolled past reach the Stories between posts in the feed
 * (#737), which come as feed units of their own. A unit holds its people as the edges of its
 * story_buckets, as Facebook 590 sends one person's Stories in a viewer between posts, and leaves only
 * when every person in it would leave the tray. A unit on screen counts as scrolled past from your
 * next visit. Switches off, Show only watched stories on, a bucket that can't be read and a post keep
 * every unit. A row of several people that stays loses the ones who'd leave the tray as it's drawn,
 * and each of its tiles counts as scrolled past on its own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FeedStoriesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String VIEWER = "StoriesSingleBucketInlineViewerFeedUnit";
    private static final String ROW = "DiscoverFeedUnit";
    private static final long HOUR_MS = 60L * 60 * 1000;

    /** Stands in for GraphQLFeedStoryCategory: only the constant names matter to the guard. */
    enum Category { ORGANIC }

    /** One of Facebook's screens. */
    public static final class Screen extends Activity {
    }

    private Screen home;

    @Before
    public void start() {
        RuntimeEnvironment.getApplication().getSharedPreferences(PassedStories.FILE, Context.MODE_PRIVATE).edit().clear().commit();
        PassedStories.resetForTests();
        StoriesTrayPaging.reset();
        SuggestedStories.resetViewersForTests();
        FeedStories.inBuildForTests = true;
        FeedStories.refreshed();
        FeedFilterCounters.clear();
        HookStatus.clear();
        home = Robolectric.buildActivity(Screen.class).get();
        SuggestedStories.activityStarted(home);
    }

    @After
    public void restore() {
        FeedStories.inBuildForTests = null;
        FeedStories.refreshed();
        PassedStories.resetForTests();
        StoriesTrayPaging.reset();
        SuggestedStories.resetViewersForTests();
        Settings.HIDE_SEEN_STORIES.resetToDefault();
        Settings.SHOW_ONLY_WATCHED_STORIES.resetToDefault();
        Settings.HIDE_PASSED_STORIES.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** A person's bucket whose newest story was posted [hoursAgo] hours ago, so it expires a day after that. */
    private static TreeJNI bucket(String id, double hoursAgo, boolean watched) {
        long posted = System.currentTimeMillis() - (long) (hoursAgo * HOUR_MS);
        return new TreeJNI("StoryBucket").with("id", id)
                .with("expiration_time", (posted + StorySeen.STORY_LIFE_MS) / 1000)
                .holding("is_bucket_seen_by_viewer", watched);
    }

    /** A unit between posts of [type] holding [buckets] as the edges of its story_buckets. */
    private static TreeJNI unit(String type, TreeJNI... buckets) {
        List<TreeJNI> edges = new ArrayList<>();
        for (TreeJNI bucket : buckets) edges.add(new TreeJNI("StoryBucketsEdge").with("node", bucket));
        return new TreeJNI(type).with("story_buckets", new TreeJNI("StoryBucketsConnection").with("edges", edges));
    }

    /**
     * The key 591's item data reads its person's StoryBucket under, with
     * getCachedNullableAbstractReinterpret (the GraphQL name isn't in the app).
     */
    private static final int ITEM_BUCKET = 0xfa79bec6;

    /** An item of a 591 row holding [bucket] in its data, or no person when [bucket] is null. */
    private static TreeJNI item(TreeJNI bucket) {
        TreeJNI data = new TreeJNI("DiscoverFeedUnitItemData");
        if (bucket != null) data.with(ITEM_BUCKET, bucket);
        return new TreeJNI("DiscoverFeedUnitItem").with("data", data);
    }

    /**
     * A row of Stories between posts as 591's own DiscoverFeedUnit model holds it: its people in
     * content's item_objects, each the StoryBucket in an item's data (#737).
     */
    private static TreeJNI row591(TreeJNI... items) {
        return new TreeJNI(ROW).with("content", new TreeJNI("DiscoverFeedUnitContent")
                .with("item_objects", Arrays.asList(items)));
    }

    /** The names of a fetch the person asked for, as Facebook's own cause enum has them, and one they didn't. */
    enum Cause { PULL_TO_REFRESH, SCROLLING }

    /** Reads a row's trees as a patched app does, and builds its list the way the patch's ImmutableList stub would. */
    private static final SuggestedStories.Buckets ROWS = new SuggestedStories.Buckets() {
        @Override public boolean isBucket(Object item) { return FeedStories.TREES.isBucket(item); }
        @Override public Object type(Object bucket) { return FeedStories.TREES.type(bucket); }
        @Override public Object suggested(Object bucket) { return FeedStories.TREES.suggested(bucket); }
        @Override public Object label(Object bucket) { return FeedStories.TREES.label(bucket); }
        @Override public Object copy(List<Object> kept) { return Collections.unmodifiableList(new ArrayList<>(kept)); }
        @Override public Object seen(Object bucket) { return FeedStories.TREES.seen(bucket); }
        @Override public Object id(Object bucket) { return FeedStories.TREES.id(bucket); }
        @Override public Object expires(Object bucket) { return FeedStories.TREES.expires(bucket); }
    };

    /** The items a row of [items] is drawn with. */
    private static Object drawn(List<?> items) {
        return FeedStories.keptInRow(items, ROWS);
    }

    private static boolean hidden(Object unit) {
        return FeedFilter.hideEdge(Category.ORGANIC, unit);
    }

    /** You leave Facebook from its last screen and open it again later. */
    private void nextVisit() {
        SuggestedStories.activityStopped(home);
        SuggestedStories.activityStarted(home);
    }

    @Test
    public void aStoryBetweenPostsYouWatchedLeavesWithHideSeenStories() {
        TreeJNI watched = unit(VIEWER, bucket("b1", 3, true));
        TreeJNI unwatched = unit(VIEWER, bucket("b2", 3, false));
        assertFalse("the switch is off", hidden(watched));

        Settings.HIDE_SEEN_STORIES.save(true);
        assertTrue("a story you watched stays between posts", hidden(watched));
        assertFalse(hidden(unwatched));
        assertTrue("a row of people you all watched stays",
                hidden(unit(ROW, bucket("b3", 2, true), bucket("b4", 5, true))));
        assertFalse("one person you haven't watched keeps the row",
                hidden(unit(ROW, bucket("b3", 2, true), bucket("b5", 5, false))));
        TreeJNI unreadable = new TreeJNI(ROW).with("story_buckets", new TreeJNI("StoryBucketsConnection")
                .with("edges", Arrays.asList(new TreeJNI("StoryBucketsEdge").with("node", bucket("b3", 2, true)),
                        new TreeJNI("StoryBucketsEdge"))));
        assertFalse("a person who can't be read keeps the row", hidden(unreadable));
        assertTrue("one bucket on its own", hidden(new TreeJNI(VIEWER).with("story_bucket", bucket("b6", 1, true))));
        TreeJNI post = new TreeJNI("Story").with("story_buckets", new TreeJNI("StoryBucketsConnection")
                .with("edges", Arrays.asList(new TreeJNI("StoryBucketsEdge").with("node", bucket("b7", 1, true)))));
        assertFalse("a post isn't Stories between posts", hidden(post));

        String report = String.join("\n", FeedFilterCounters.report());
        assertTrue(report, report.contains(FeedStories.ROUTE + ": 6 lists"));
        assertTrue(report, report.contains(VIEWER + ":" + SuggestedStories.SEEN));

        Settings.SHOW_ONLY_WATCHED_STORIES.save(true);
        assertFalse("Hide seen stories waits while Show only watched stories is on", hidden(watched));
        Settings.SHOW_ONLY_WATCHED_STORIES.save(false);
        FeedStories.inBuildForTests = false;
        assertFalse("without the patch in the build", hidden(watched));
    }

    /**
     * 591 gives the rows of Stories between posts a model of their own, which holds its people in
     * content's item_objects rather than in story_buckets (#737), so both switches read them there.
     */
    @Test
    public void a591RowIsJudgedByThePeopleInItsItems() {
        Settings.HIDE_SEEN_STORIES.save(true);
        assertTrue("a row of people you all watched", hidden(row591(item(bucket("d1", 2, true)), item(bucket("d2", 5, true)))));
        assertFalse("one you haven't watched keeps the row",
                hidden(row591(item(bucket("d1", 2, true)), item(bucket("d3", 5, false)))));
        assertFalse("an item with no person keeps the row", hidden(row591(item(bucket("d1", 2, true)), item(null))));
        assertFalse("no items", hidden(row591()));
        Settings.HIDE_SEEN_STORIES.save(false);

        Settings.HIDE_PASSED_STORIES.save(true);
        TreeJNI friend = bucket("d4", 3, false);
        TreeJNI one = row591(item(friend));
        assertFalse(hidden(one));
        SeenPosts.seen(one);
        nextVisit();
        assertTrue("one person's row you scrolled past leaves on your next visit", hidden(one));
        assertTrue(PassedStories.listed("d4", (Long) FeedStories.TREES.expires(friend)));
    }

    @Test
    public void dwellingOnARowDoesNotCountOffscreenStoriesAsPassed() {
        Settings.HIDE_PASSED_STORIES.save(true);
        TreeJNI first = bucket("left", 2, false);
        TreeJNI offscreen = bucket("right", 1, false);
        SeenPosts.seen(unit(ROW, first, offscreen));
        nextVisit();
        assertFalse(hidden(unit(VIEWER, offscreen)));
        assertFalse(PassedStories.listed("right", (Long) FeedStories.TREES.expires(offscreen)));
        String report = String.join("\n", FeedFilterCounters.report());
        assertTrue("the report says such a row came by (#737)", report.contains(FeedStories.SEVERAL_PEOPLE));
    }

    /** The people you've watched leave a row that mixes them with others, which the feed guard keeps (#737). */
    @Test
    public void aRowLosesThePeopleYouWatchedAndKeepsTheOthers() {
        TreeJNI watched = item(bucket("m1", 2, true));
        TreeJNI first = item(bucket("m2", 5, false));
        TreeJNI second = item(bucket("m3", 1, false));
        TreeJNI unread = item(null);
        List<Object> row = Arrays.asList(first, watched, unread, second);
        assertSame("the switch is off", row, drawn(row));

        Settings.HIDE_SEEN_STORIES.save(true);
        assertFalse("the guard keeps the row", hidden(row591(first, watched, second)));
        assertEquals("the one you watched left, and an item with no person stays",
                Arrays.asList(first, unread, second), drawn(row));
        List<Object> unwatched = Arrays.asList(first, second);
        assertSame("nobody to take out: Facebook's own list", unwatched, drawn(unwatched));
        List<Object> all = Collections.singletonList(watched);
        assertSame("a row that would lose everyone is drawn whole", all, drawn(all));
        assertNull(drawn(null));
        assertSame("no ImmutableList to hand back", row, FeedStories.keptInRow(row));

        Settings.SHOW_ONLY_WATCHED_STORIES.save(true);
        assertSame("Show only watched stories outranks it", row, drawn(row));
        Settings.SHOW_ONLY_WATCHED_STORIES.save(false);
        FeedStories.inBuildForTests = false;
        assertSame("not in this build", row, drawn(row));

        String report = String.join("\n", FeedFilterCounters.report());
        assertTrue(report, report.contains(FeedStories.ROW_ROUTE));
        assertTrue(report, report.contains(FeedStories.WHOLE_ROW));
    }

    /** A row is drawn again each time it comes back on screen, and it never loses a tile until you refresh Home. */
    @Test
    public void aRowYouAreLookingAtKeepsItsPeopleUntilARefresh() {
        Settings.HIDE_SEEN_STORIES.save(true);
        TreeJNI other = item(bucket("n2", 5, false));
        List<Object> before = Arrays.asList(item(bucket("n1", 2, false)), other);
        assertSame(before, drawn(before));

        // You watch n1 from the row, and Facebook hands the row's next drawing a fresh tree.
        List<Object> after = Arrays.asList(item(bucket("n1", 2, true)), other);
        assertSame("the tile you just watched stays put", after, drawn(after));
        SuggestedStories.feedRequested(Cause.SCROLLING);
        assertSame("loading more posts isn't a refresh", after, drawn(after));
        SuggestedStories.feedRequested(Cause.PULL_TO_REFRESH);
        assertEquals("it leaves once you refresh", Collections.singletonList(other), drawn(after));
    }

    /** Only the tiles that came into view count, however long the row itself was on screen (#737). */
    @Test
    public void aRowsTileCountsAsScrolledPastOnItsOwn() {
        Settings.HIDE_PASSED_STORIES.save(true);
        TreeJNI near = bucket("left", 2, false);
        TreeJNI far = bucket("right", 1, false);
        TreeJNI nearItem = item(near);
        TreeJNI farItem = item(far);
        List<Object> row = Arrays.asList(nearItem, farItem);
        assertSame(row, drawn(row));
        SeenPosts.seen(row591(nearItem, farItem));
        FeedStories.tileInView(near);
        FeedStories.refreshed();
        assertSame("it stays for this visit, a refresh included", row, drawn(row));

        nextVisit();
        FeedStories.refreshed();
        assertEquals("the tile you saw left, the one off screen stays", Collections.singletonList(farItem), drawn(row));
        assertTrue("and its tray tile leaves with it", PassedStories.listed("left", (Long) FeedStories.TREES.expires(near)));
        assertFalse(PassedStories.listed("right", (Long) FeedStories.TREES.expires(far)));
        List<Object> newer = Arrays.asList(item(bucket("left", 0.25, false)), farItem);
        FeedStories.refreshed();
        assertSame("a new story brings the person back", newer, drawn(newer));
    }

    @Test
    public void aTileIsOnlyKeptWithTheSwitchOnAndABucketToRead() {
        TreeJNI friend = bucket("t1", 2, false);
        FeedStories.tileInView(friend);
        Settings.HIDE_PASSED_STORIES.save(true);
        FeedStories.tileInView(null);
        FeedStories.tileInView("not a tree");
        nextVisit();
        assertFalse(PassedStories.listed("t1", (Long) FeedStories.TREES.expires(friend)));
    }

    @Test
    public void aStoryBetweenPostsYouScrolledPastLeavesFromTheNextVisit() {
        Settings.HIDE_PASSED_STORIES.save(true);
        TreeJNI friend = bucket("b1", 3, false);
        TreeJNI viewer = unit(VIEWER, friend);
        assertFalse("nothing came into view yet", hidden(viewer));

        SeenPosts.seen(viewer);
        assertFalse("it stays in the feed you're scrolling", hidden(viewer));
        nextVisit();
        assertTrue("scrolled past, it leaves on your next visit", hidden(viewer));
        assertTrue("and its tray tile leaves with it",
                PassedStories.listed("b1", (Long) FeedStories.TREES.expires(friend)));

        assertFalse("a new story brings the person back", hidden(unit(VIEWER, bucket("b1", 0.25, false))));
        assertFalse("someone you didn't scroll past stays", hidden(unit(VIEWER, bucket("b2", 3, false))));

        Settings.HIDE_PASSED_STORIES.save(false);
        assertFalse("the switch is off", hidden(viewer));
        String report = String.join("\n", FeedFilterCounters.report());
        assertTrue(report, report.contains(VIEWER + ":" + PassedStories.PASSED));
    }
}
