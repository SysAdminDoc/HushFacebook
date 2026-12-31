/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphql.model.GraphQLStory;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.ads.ProfileAdFilterForTests.SponsoredData;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The page a tapped notification opens (#163): the ads between friends' posts aren't drawn while
 * Hide sponsored posts is on. The friends' posts, the title between them, the notification's own
 * post and an ad's own list of ads are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class NotificationFeedAdsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Object row = new Object();

    @Before
    public void startClean() {
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_SPONSORED_POSTS.resetToDefault();
        Settings.ONLY_FRIENDS_POSTS.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    /** A carousel of ads as Facebook's generated model answers for one. */
    public static final class AdCarousel {
        public String getTypeName() {
            return "FBMultiAdsFeedUnit";
        }
    }

    /** What the patched readers answer for one row. */
    private static NotificationFeedAds.Access reads(Object data, int position, Object surface) {
        return new NotificationFeedAds.Access() {
            @Override
            public Object sponsoredData(Object story) {
                return data;
            }

            @Override
            public int position(Object row) {
                return position;
            }

            @Override
            public Object surface(Object row) {
                return surface;
            }
        };
    }

    private boolean hides(Object data, int position, Object surface) {
        return NotificationFeedAds.hide(row, new GraphQLStory(), reads(data, position, surface));
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(NotificationFeedAds.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SPONSORED_POSTS + ":")) return line;
        }
        return null;
    }

    /** The two pictures in #163: a friend's post, an ad right after it, and the next friend's post. */
    @Test
    public void theAdBetweenTwoFriendsPostsGoesAndThePostsStay() {
        assertFalse(hides(null, 2, null));
        assertTrue(hides(new SponsoredData(), 3, null));
        assertFalse(hides(null, 4, null));
        assertEquals(NotificationFeedAds.ROUTE + ": 3 lists, 3 items, 1 removed. Last reason: sponsored_data. Removed: "
                + "sponsored_data 1. Kinds: story 2, sponsored story 1", counterLine());
    }

    /** A page of nothing but ads: every row is asked about by itself, so none waits for another. */
    @Test
    public void everyAdOfAPageOfAdsGoes() {
        for (int position = 1; position <= 10; position++) assertTrue(hides(new SponsoredData(), position, null));
        assertTrue(counterLine(), counterLine().contains("10 removed"));
    }

    /** The feed guard's own carousel of ads isn't a story, and goes by its type name here too. */
    @Test
    public void aCarouselOfAdsGoes() {
        assertTrue(NotificationFeedAds.hide(row, new AdCarousel(), reads(null, 2, null)));
        assertTrue(counterLine(), counterLine().contains("Last reason: FBMultiAdsFeedUnit"));
    }

    /** The title "More from your friends" is a unit of its own, and a row can come with none at all. */
    @Test
    public void aRowThatIsntAStoryStays() {
        NotificationFeedAds.Access access = reads(new SponsoredData(), 1, null);
        assertFalse(NotificationFeedAds.hide(row, new Object(), access));
        assertFalse(NotificationFeedAds.hide(row, null, access));
    }

    /** The post the notification was about is the page's first, and it can be a boosted one. */
    @Test
    public void theNotificationsOwnPostStaysEvenBoosted() {
        assertFalse(hides(new SponsoredData(), 0, null));
        assertTrue(statusLine(), statusLine().contains(NotificationFeedAds.FIRST_KEPT));
    }

    /** The list under an ad's own page is all ads. Emptied, it would keep loading pages of nothing. */
    @Test
    public void anAdsOwnListOfAdsStays() {
        assertFalse(hides(new SponsoredData(), 3, "permalink_ads_subfeed"));
        assertTrue(statusLine(), statusLine().contains(NotificationFeedAds.ADS_LIST_KEPT));
        assertTrue("another surface is no reason to keep an ad", hides(new SponsoredData(), 3, "notifications"));
    }

    @Test
    public void offTheAdIsDrawnUnlessOnlyFriendsPostsIsOn() {
        Settings.HIDE_SPONSORED_POSTS.save(false);
        assertFalse(hides(new SponsoredData(), 3, null));
        Settings.ONLY_FRIENDS_POSTS.save(true);
        assertTrue(hides(new SponsoredData(), 3, null));
    }

    @Test
    public void pausedTheAdIsDrawn() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(hides(new SponsoredData(), 3, null));
    }

    /** Unpatched, each reader leaves the row alone and is reported missing by name. */
    @Test
    public void anUnpatchedReaderLeavesTheRow() {
        assertSame(ProfileAdFilter.UNPATCHED, NotificationFeedAds.sponsoredData(new GraphQLStory()));
        assertEquals(NotificationFeedAds.NO_POSITION, NotificationFeedAds.position(row));
        assertSame(ProfileAdFilter.UNPATCHED, NotificationFeedAds.surface(row));
        assertFalse(NotificationFeedAds.hide(row, new GraphQLStory()));
        assertFalse(hides(new SponsoredData(), NotificationFeedAds.NO_POSITION, null));
        assertFalse(hides(new SponsoredData(), 3, ProfileAdFilter.UNPATCHED));
        assertTrue(statusLine(), statusLine().contains("3 missing"));
        assertTrue(counterLine(), counterLine().contains("0 removed"));
    }

    /** A reader that throws leaves the row drawn, whichever one it is. */
    @Test
    public void aThrowingReaderDrawsTheRow() {
        NotificationFeedAds.Access throwing = new NotificationFeedAds.Access() {
            @Override
            public Object sponsoredData(Object story) {
                return new SponsoredData();
            }

            @Override
            public int position(Object row) {
                throw new IllegalStateException("moved");
            }

            @Override
            public Object surface(Object row) {
                return null;
            }
        };
        assertFalse(NotificationFeedAds.hide(row, new GraphQLStory(), throwing));
        assertTrue(statusLine(), statusLine().contains("IllegalStateException"));
    }

    /** Hide sponsored profile posts has its own switch and its own line in a report. */
    @Test
    public void theProfileRuleKeepsItsOwnLine() {
        assertTrue(hides(new SponsoredData(), 3, null));
        for (String line : HookStatus.report()) {
            assertFalse(line, line.startsWith(FamilyNames.SPONSORED_PROFILE_POSTS + ":"));
        }
    }
}
