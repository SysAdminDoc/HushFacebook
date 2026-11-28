/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;

import com.facebook.graphql.model.GraphQLStory;
import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide posts older than (#627): a post Home shows that went up longer ago than the age picked goes,
 * read from the story's own creation time against the phone's clock. A post with no time stays, so
 * does one whose time is after the phone's, and so does an ad, which is the ad switches' to hide.
 * Off reads nothing, the rule needs Hide posts by words in the build, paused is stock, and the
 * post a link opened stays whatever its age.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PostAgeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    enum Category { ORGANIC, SPONSORED, PROMOTION }

    private static final long HOUR = 60L * 60;
    private static final long DAY = 24 * HOUR;

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_POSTS_OLDER_THAN.resetToDefault();
        Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        Settings.HIDE_PROMOTED_POSTS.resetToDefault();
        LinkedPost.clearForTests();
        HiddenTally.clearForTests();
        PostText.cachedMembers = null;
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    /** The guard with Hide posts by words in, or left out when [patched] is false. */
    private static boolean guard(Object category, Object unit, boolean patched) {
        return FeedFilter.hideEdge(category, unit, true, true, story -> null, false, GenAiLabel.PATCHED, false,
                ShowcaseType.PATCHED, patched, story -> null, story -> null);
    }

    private static boolean guard(Object unit) {
        return guard(Category.ORGANIC, unit, true);
    }

    private static long nowSeconds() {
        return System.currentTimeMillis() / 1000L;
    }

    /** A story that went up [secondsAgo] before now by its own creation time. */
    private static GraphQLStory postedAgo(long secondsAgo) {
        GraphQLStory story = new GraphQLStory();
        story.with("creation_time", nowSeconds() - secondsAgo);
        return story;
    }

    /** The line a route wrote, or null when nothing counted on it. */
    private static String line(String route) {
        for (String reported : FeedFilterCounters.report()) {
            if (reported.startsWith(route + ": ")) return reported;
        }
        return null;
    }

    /** The field is the one Facebook's own time-span check reads off a GraphQLStory on 588. */
    @Test
    public void theTimeIsTheStorysCreationTime() {
        assertEquals(0x732d102d, "creation_time".hashCode());
        assertEquals(0L, app.morphe.extension.facebook.download.PostDetails.createdSecondsOf(new GraphQLStory()));
        assertEquals(1_700_000_000L, app.morphe.extension.facebook.download.PostDetails.createdSecondsOf(
                new GraphQLStory().with("creation_time", 1_700_000_000L)));
        assertEquals(0L, app.morphe.extension.facebook.download.PostDetails.createdSecondsOf(new Object()));
    }

    @Test
    public void theChoicesAreTheAgesTheListOffers() {
        assertEquals(PostAge.OFF, Settings.HIDE_POSTS_OLDER_THAN.defaultValue);
        long now = 2_000_000_000_000L;
        long nowSeconds = now / 1000L;
        assertFalse(PostAge.OFF.hides(1, now));
        assertTrue(PostAge.TWELVE_HOURS.hides(nowSeconds - 12 * HOUR - 1, now));
        assertFalse("exactly the age stays", PostAge.TWELVE_HOURS.hides(nowSeconds - 12 * HOUR, now));
        assertTrue(PostAge.ONE_DAY.hides(nowSeconds - DAY - 1, now));
        assertFalse(PostAge.ONE_DAY.hides(nowSeconds - DAY, now));
        assertTrue(PostAge.THREE_DAYS.hides(nowSeconds - 3 * DAY - 1, now));
        assertFalse(PostAge.THREE_DAYS.hides(nowSeconds - 3 * DAY, now));
        assertTrue(PostAge.ONE_WEEK.hides(nowSeconds - 7 * DAY - 1, now));
        assertFalse(PostAge.ONE_WEEK.hides(nowSeconds - 7 * DAY, now));
        assertFalse("no time", PostAge.TWELVE_HOURS.hides(0, now));
        assertFalse("a time before the epoch reads as none", PostAge.TWELVE_HOURS.hides(-5, now));
        assertFalse("a time after the phone's counts as new", PostAge.TWELVE_HOURS.hides(nowSeconds + DAY, now));
        for (PostAge age : PostAge.values()) {
            assertEquals(age, PostAge.fromFile(age.fileValue));
            if (age != PostAge.OFF) assertNotNull(age.reason);
        }
        assertEquals("older than 12 hours", PostAge.TWELVE_HOURS.reason);
        assertEquals("older than 1 day", PostAge.ONE_DAY.reason);
        assertEquals("older than 3 days", PostAge.THREE_DAYS.reason);
        assertEquals("older than 1 week", PostAge.ONE_WEEK.reason);
        assertNull(PostAge.fromFile("ONE_DAY"));
        assertNull(PostAge.fromFile("1 day"));
        assertNull(PostAge.fromFile(null));
        assertNull(PostAge.fromFile(1));
    }

    @Test
    public void offReadsNothingAndHidesNothing() {
        GraphQLStory old = postedAgo(400 * DAY);
        old.releasedTree();
        assertFalse(guard(old));
        assertFalse("a tree was asked with the age off", old.readAfterRelease);
        assertNull(line(FeedFilter.AGE_ROUTE));
    }

    @Test
    public void eachChoiceHidesOnlyWhatsOlderThanIt() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        assertTrue(guard(postedAgo(13 * HOUR)));
        assertFalse(guard(postedAgo(11 * HOUR)));

        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_DAY);
        assertTrue(guard(postedAgo(25 * HOUR)));
        assertFalse(guard(postedAgo(23 * HOUR)));
        assertFalse("12 hours old is new enough for a day", guard(postedAgo(13 * HOUR)));

        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.THREE_DAYS);
        assertTrue(guard(postedAgo(3 * DAY + HOUR)));
        assertFalse(guard(postedAgo(3 * DAY - HOUR)));

        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_WEEK);
        assertTrue(guard(postedAgo(7 * DAY + HOUR)));
        assertFalse(guard(postedAgo(7 * DAY - HOUR)));
        assertFalse(guard(postedAgo(0)));
    }

    @Test
    public void aPostWithNoTimeOrATimeAheadOfThePhoneStays() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        assertFalse("no creation time", guard(new GraphQLStory()));
        assertFalse("a time after the phone's", guard(postedAgo(-3 * DAY)));
        GraphQLStory gone = postedAgo(30 * DAY);
        gone.releasedTree();
        assertFalse("a released tree", guard(gone));
        assertFalse("a released tree was read", gone.readAfterRelease);

        String route = line(FeedFilter.AGE_ROUTE);
        assertNotNull(route);
        assertTrue(route, route.contains("3 lists, 3 items, 0 removed"));
        assertTrue(route, route.contains(FeedFilter.AGE_NO_TIME + " 2"));
        assertTrue(route, route.contains(FeedFilter.AGE_AHEAD + " 1"));
    }

    /** Only a post goes by its age, so a row of cards between posts stays even with an old time. */
    @Test
    public void aUnitThatIsntAPostStays() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        TreeJNI card = new TreeJNI().with("creation_time", nowSeconds() - 30 * DAY);
        assertFalse("a tree that isn't a story", guard(card));
        assertFalse("not a tree", guard(new Object()));
        assertTrue("the control: an old post", guard(postedAgo(30 * DAY)));

        String route = line(FeedFilter.AGE_ROUTE);
        assertNotNull(route);
        assertTrue(route, route.contains("3 lists, 3 items, 1 removed"));
        assertTrue(route, route.contains(FeedFilter.AGE_NOT_A_POST + " 2"));
    }

    /** An ad is the ad switches' to hide, so with them off an old ad stays, whatever its kind. */
    @Test
    public void anAdIsNeverHiddenForItsAge() {
        Settings.HIDE_SPONSORED_POSTS.save(false);
        Settings.HIDE_PROMOTED_POSTS.save(false);
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        assertFalse("sponsored", guard(Category.SPONSORED, postedAgo(30 * DAY), true));
        assertFalse("promoted", guard(Category.PROMOTION, postedAgo(30 * DAY), true));
        TreeJNI carousel = new TreeJNI(FeedFilter.MULTI_ADS_TYPE).with("creation_time", nowSeconds() - 30 * DAY);
        assertFalse("a carousel of ads", guard(Category.ORGANIC, carousel, true));
        assertTrue("the control: an old post", guard(postedAgo(30 * DAY)));

        String route = line(FeedFilter.AGE_ROUTE);
        assertNotNull(route);
        assertTrue(route, route.contains("4 lists, 4 items, 1 removed"));
        assertTrue(route, route.contains(FeedFilter.AGE_AD + " 3"));
    }

    @Test
    public void withoutHidePostsByWordsInTheBuildNothingIsRead() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        GraphQLStory old = postedAgo(30 * DAY);
        assertFalse(guard(Category.ORGANIC, old, false));
        assertNull(line(FeedFilter.AGE_ROUTE));
        assertTrue("the control: with the patch", guard(Category.ORGANIC, postedAgo(30 * DAY), true));
    }

    @Test
    public void pausedFacebookKeepsEveryPost() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.TWELVE_HOURS);
        assertTrue(guard(postedAgo(30 * DAY)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("the saved age stays", PostAge.TWELVE_HOURS, Settings.HIDE_POSTS_OLDER_THAN.savedValue());
        assertFalse(guard(postedAgo(30 * DAY)));
    }

    /** The post a link opened is that post, so it stays however old it is, and the one after it doesn't. */
    @Test
    public void thePostALinkOpenedStaysWhateverItsAge() {
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_DAY);
        assertTrue(LinkedPost.screenCreated(LinkedPost.LANDING_SCREEN, SystemClock.uptimeMillis()));
        assertFalse("the post the link opened was hidden for its age", guard(postedAgo(30 * DAY)));
        assertTrue("one link kept a second post", guard(postedAgo(30 * DAY)));
        String counters = String.join("\n", FeedFilterCounters.report());
        assertTrue(counters, counters.contains(LinkedPost.KEPT_KIND + " 1"));
    }

    /** The report counts a post the age hid under the age, beside the other rules, never the post. */
    @Test
    public void theReportCountsEachPostUnderWhatItsTimeSaid() {
        HiddenTally.clearForTests();
        Settings.HIDE_POSTS_OLDER_THAN.save(PostAge.ONE_DAY);
        assertTrue(guard(postedAgo(2 * DAY)));
        assertTrue(guard(postedAgo(5 * DAY)));
        assertFalse(guard(postedAgo(HOUR)));

        String route = line(FeedFilter.AGE_ROUTE);
        assertNotNull(route);
        assertTrue(route, route.contains("3 lists, 3 items, 2 removed"));
        assertTrue(route, route.contains("Removed: older than 1 day 2"));
        assertTrue(route, route.contains(FeedFilter.AGE_KEPT + " 1"));
        String feed = line(FeedFilter.FEED_ROUTE);
        assertNotNull(feed);
        assertTrue(feed, feed.contains("Removed: older than 1 day 2"));
        assertEquals("counted under your filters", 2, HiddenTally.counts()[HiddenTally.Kind.YOUR_FILTERS.ordinal()]);
    }
}
