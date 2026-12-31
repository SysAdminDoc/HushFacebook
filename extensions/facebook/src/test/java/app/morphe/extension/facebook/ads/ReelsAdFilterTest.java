/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphql.model.GraphQLStory;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.reels.FollowedReels;
import app.morphe.extension.facebook.reels.FollowedReelsForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/** The two page filters that take server-inlined ads out of Reels. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelsAdFilterTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for the obfuscated ad item base class; the patch passes its binary name. */
    public static class AdBase {
    }

    public static final class VideoAd extends AdBase {
    }

    public static final class Reel {
    }

    /** A section wrapper: the screen reads the list it holds. */
    public static final class Section {
        List<Object> items;

        Section(List<Object> items) {
            this.items = items;
        }
    }

    private static final String AD = AdBase.class.getName();

    /** A Reels item the way the stand-in reader sees one: an ordinary reel around the story it holds. */
    public static final class StoryReel {
        final GraphQLStory story;

        StoryReel(GraphQLStory story) {
            this.story = story;
        }
    }

    /** A story Facebook delivered as an ad: the stand-in reader finds sponsored data on it. */
    public static final class SponsoredStory extends GraphQLStory {
    }

    /** Reads the stand-in items the way the stubs the patch fills in read Facebook's. */
    private static final ReelsAdFilter.Items ITEMS = new ReelsAdFilter.Items() {
        @Override
        public boolean isItem(Object item) {
            return item instanceof StoryReel;
        }

        @Override
        public Object story(Object item) {
            return ((StoryReel) item).story;
        }

        @Override
        public Object sponsoredData(Object story) {
            return story instanceof SponsoredStory ? new Object() : null;
        }
    };

    private static String counterLine(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ":")) return line;
        }
        return null;
    }

    @After
    public void restoreSwitch() {
        Settings.HIDE_SPONSORED_REELS.resetToDefault();
        FeedFilterCounters.clear();
        FollowedReelsForTests.forgetOpenings();
    }

    /**
     * #710: a link opens the viewer on the reel it names, which the controller hands the collection as
     * its launch list. A Page that boosts that reel has it arrive as an ad, or around a story with
     * sponsored data, and the filter took it, so the viewer started on the next reel. Paused, the
     * right one opened. The reel the viewer was launched with stays now, on the insert, the one-item
     * insert and the listener walk, as a post a link opens on Home does (#306). Every other ad on
     * the page still goes, and so does the same ad when it comes again in a page of its own.
     */
    @Test
    public void theReelAViewerWasLaunchedWithStaysEvenAsAnAd() {
        VideoAd linked = new VideoAd();
        List<Object> launch = Collections.singletonList(linked);
        FollowedReels.injectedVideo(launch);

        assertSame(launch, ReelsAdFilter.withoutAds(launch, AD, ITEMS));
        assertSame(launch, ReelsAdFilter.withoutAnnouncedAds(launch, AD));
        Reel reel = new Reel();
        assertEquals(Arrays.asList(linked, reel),
                new ArrayList<>(ReelsAdFilter.withoutAds(Arrays.asList(linked, new VideoAd(), reel), AD, ITEMS)));

        StoryReel boosted = new StoryReel(new SponsoredStory());
        List<Object> shared = Collections.singletonList(boosted);
        FollowedReels.injectedVideo(shared);
        assertSame(shared, ReelsAdFilter.withoutAds(shared, AD, ITEMS));
        assertTrue("another boosted reel still goes",
                ReelsAdFilter.withoutAds(Collections.singletonList(new StoryReel(new SponsoredStory())), AD, ITEMS).isEmpty());

        String pages = counterLine(ReelsAdFilter.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains("reel a viewer opened on 3"));
    }

    /** A page of several items is no launch list, so its ad goes even when it's the first item. */
    @Test
    public void aLaunchListOfMoreThanOneItemKeepsNoAd() {
        VideoAd first = new VideoAd();
        Reel reel = new Reel();
        FollowedReels.injectedVideo(Arrays.asList(first, reel));

        assertEquals(Collections.singletonList(reel),
                new ArrayList<>(ReelsAdFilter.withoutAds(Arrays.asList(first, reel), AD, ITEMS)));
    }

    @Test
    public void aPageLosesItsAdsAndKeepsItsReels() {
        Reel first = new Reel();
        Reel second = new Reel();
        Collection<?> kept = ReelsAdFilter.withoutAds(Arrays.asList(first, new VideoAd(), second), AD);

        assertEquals(Arrays.asList(first, second), new ArrayList<>(kept));
    }

    /** The mutation control: a page with no ad comes back as the very same object. */
    @Test
    public void aPageWithoutAdsIsHandedBackUntouched() {
        List<Object> page = Collections.unmodifiableList(Arrays.asList(new Reel(), new Reel()));

        assertSame(page, ReelsAdFilter.withoutAds(page, AD));
    }

    /**
     * 581's client-side Reels loader puts a reel in on its own (#47). The patch hands that item over
     * as a one-item page and skips the insert when the answer is empty, so an ad comes back empty and
     * a reel comes back as the same list.
     */
    @Test
    public void aOneItemInsertOfAnAdComesBackEmptyAndOfAReelUntouched() {
        assertTrue(ReelsAdFilter.withoutAds(Collections.singletonList(new VideoAd()), AD).isEmpty());

        List<Object> reel = Collections.singletonList(new Reel());
        assertSame(reel, ReelsAdFilter.withoutAds(reel, AD));
    }

    /**
     * The listener walk after an insert is handed the page as Facebook passed it in, so it sees an ad
     * the insert already dropped. It still takes the ad out, but counts on its own route, and the
     * pages route counts the page once.
     */
    @Test
    public void theListenerWalkCountsApartFromTheInsert() {
        List<Object> page = Arrays.asList(new Reel(), new VideoAd());

        assertEquals(1, ReelsAdFilter.withoutAds(page, AD).size());
        assertEquals(1, ReelsAdFilter.withoutAnnouncedAds(page, AD).size());

        assertEquals(ReelsAdFilter.PAGES_ROUTE + ": 1 lists, 2 items, 1 removed. Last reason: ad item. "
                + "Removed: ad item 1. Kinds: ad item 1, not a reel item 1", counterLine(ReelsAdFilter.PAGES_ROUTE));
        assertEquals(ReelsAdFilter.ANNOUNCED_ROUTE + ": 1 lists, 2 items, 1 removed. Last reason: ad item. "
                + "Removed: ad item 1. Kinds: ad item 1, not a reel item 1", counterLine(ReelsAdFilter.ANNOUNCED_ROUTE));
    }

    @Test
    public void aSectionLosesItsAdsAndAnEmptiedSectionGoes() {
        Reel reel = new Reel();
        Section mixed = new Section(new ArrayList<>(Arrays.asList(reel, new VideoAd())));
        Section adsOnly = new Section(Collections.unmodifiableList(Collections.singletonList(new VideoAd())));

        List<?> kept = ReelsAdFilter.withoutAdSections(Arrays.asList(mixed, adsOnly), AD);

        assertEquals(1, kept.size());
        assertSame(mixed, kept.get(0));
        assertEquals(Collections.singletonList(reel), mixed.items);
        assertTrue("an immutable list is replaced rather than edited", adsOnly.items.isEmpty());
    }

    /**
     * Facebook builds an ad's own item only when the unit's ad details pass a check, and a unit that
     * fails it can come as an ordinary reel around the ad's story (issues #47 and #35). The story's
     * sponsored data gives it away, at both levels, and the report counts it apart.
     */
    @Test
    public void anOrdinaryReelAroundASponsoredStoryComesOffAtBothLevels() {
        StoryReel first = new StoryReel(new GraphQLStory());
        StoryReel second = new StoryReel(new GraphQLStory());
        Collection<?> kept = ReelsAdFilter.withoutAds(Arrays.asList(first, new StoryReel(new SponsoredStory()), second),
                AD, ITEMS);
        assertEquals(Arrays.asList(first, second), new ArrayList<>(kept));

        Section section = new Section(new ArrayList<>(Arrays.asList(first, new StoryReel(new SponsoredStory()))));
        assertSame(section, ReelsAdFilter.withoutAdSections(Collections.singletonList(section), AD, ITEMS).get(0));
        assertEquals(Collections.singletonList(first), section.items);

        assertEquals(ReelsAdFilter.PAGES_ROUTE + ": 1 lists, 3 items, 1 removed. Last reason: sponsored story. "
                + "Removed: sponsored story 1. Kinds: story 2, sponsored story 1", counterLine(ReelsAdFilter.PAGES_ROUTE));
        assertEquals(ReelsAdFilter.SECTIONS_ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: sponsored story in a section. "
                + "Removed: sponsored story in a section 1. Kinds: sponsored story 1, story 1",
                counterLine(ReelsAdFilter.SECTIONS_ROUTE));
    }

    /**
     * The mutation control for the story rule: a reel whose story has no sponsored data, a reel with
     * no story and something that isn't an item all stay, and the page comes back as the same object.
     */
    @Test
    public void reelsWithoutSponsoredDataStay() {
        List<Object> page = Collections.unmodifiableList(Arrays.asList(
                new StoryReel(new GraphQLStory()), new StoryReel(null), new Reel()));

        assertSame(page, ReelsAdFilter.withoutAds(page, AD, ITEMS));
        assertEquals(ReelsAdFilter.PAGES_ROUTE + ": 1 lists, 3 items, 0 removed. Kinds: no story 1, not a reel item 1, story 1",
                counterLine(ReelsAdFilter.PAGES_ROUTE));
    }

    @Test
    public void theSwitchKeepsAReelAroundASponsoredStory() {
        Settings.HIDE_SPONSORED_REELS.save(false);
        List<Object> page = Arrays.asList(new StoryReel(new GraphQLStory()), new StoryReel(new SponsoredStory()));
        Section section = new Section(new ArrayList<>(page));
        List<Object> sections = Collections.singletonList(section);

        assertSame(page, ReelsAdFilter.withoutAds(page, AD, ITEMS));
        assertSame(sections, ReelsAdFilter.withoutAdSections(sections, AD, ITEMS));
        assertEquals(page, section.items);
    }

    /**
     * Until the patch fills the stubs in, every reel stays: the item check answers no, and a reader
     * whose story getter or sponsored data accessor isn't filled in is named in Hook status.
     */
    @Test
    public void unfilledStubsKeepTheReelsAndSaySo() {
        HookStatus.clear();
        try {
            List<Object> page = Collections.singletonList(new StoryReel(new SponsoredStory()));
            assertSame(page, ReelsAdFilter.withoutAds(page, AD));
            assertEquals("the unfilled item check named something missing", "[]",
                    HookStatus.missing("Hide sponsored reels").toString());

            ReelsAdFilter.Items noStory = new ReelsAdFilter.Items() {
                @Override
                public boolean isItem(Object item) {
                    return true;
                }

                @Override
                public Object story(Object item) {
                    return ReelsAdFilter.UNPATCHED;
                }

                @Override
                public Object sponsoredData(Object story) {
                    return new Object();
                }
            };
            ReelsAdFilter.Items noData = new ReelsAdFilter.Items() {
                @Override
                public boolean isItem(Object item) {
                    return true;
                }

                @Override
                public Object story(Object item) {
                    return ((StoryReel) item).story;
                }

                @Override
                public Object sponsoredData(Object story) {
                    return ReelsAdFilter.UNPATCHED;
                }
            };
            assertSame(page, ReelsAdFilter.withoutAds(page, AD, noStory));
            assertSame(page, ReelsAdFilter.withoutAds(page, AD, noData));

            String missing = HookStatus.missing("Hide sponsored reels").toString();
            assertTrue(missing, missing.contains("method reel item#story"));
            assertTrue(missing, missing.contains("method GraphQLStory#sponsored_data"));
        } finally {
            HookStatus.clear();
        }
    }

    /** A story the reader can't get keeps its reel, and the report says which read threw. */
    @Test
    public void aStoryThatCantBeReadKeepsItsReel() {
        HookStatus.clear();
        try {
            ReelsAdFilter.Items failing = new ReelsAdFilter.Items() {
                @Override
                public boolean isItem(Object item) {
                    return true;
                }

                @Override
                public Object story(Object item) {
                    throw new IllegalStateException("story read under the filter");
                }

                @Override
                public Object sponsoredData(Object story) {
                    return new Object();
                }
            };
            List<Object> page = Collections.singletonList(new StoryReel(new SponsoredStory()));

            assertSame(page, ReelsAdFilter.withoutAds(page, AD, failing));
            String missing = HookStatus.missing("Hide sponsored reels").toString();
            assertTrue(missing, missing.contains("a working 'item story' hook (it threw java.lang.IllegalStateException)"));
        } finally {
            HookStatus.clear();
        }
    }

    @Test
    public void theSwitchLetsThePageThroughAsSent() {
        Settings.HIDE_SPONSORED_REELS.save(false);
        List<Object> page = Arrays.asList(new Reel(), new VideoAd());

        assertSame(page, ReelsAdFilter.withoutAds(page, AD));
    }

    /**
     * Both levels report what they were handed and what they took out, switched on or off, so a
     * diagnostic report says whether the hook ran without debug logging having been on.
     */
    @Test
    public void bothLevelsCountWhatTheySawAndWhatTheyDropped() {
        FeedFilterCounters.clear();
        ReelsAdFilter.withoutAds(Arrays.asList(new Reel(), new VideoAd(), new Reel()), AD);
        ReelsAdFilter.withoutAdSections(Collections.singletonList(
                new Section(new ArrayList<>(Arrays.asList(new Reel(), new VideoAd())))), AD);
        Settings.HIDE_SPONSORED_REELS.save(false);
        ReelsAdFilter.withoutAds(Arrays.asList(new Reel(), new VideoAd()), AD);

        String report = String.join("\n", FeedFilterCounters.report());
        assertTrue(report, report.contains(ReelsAdFilter.PAGES_ROUTE + ": 2 lists, 5 items, 1 removed"));
        assertTrue(report, report.contains(ReelsAdFilter.SECTIONS_ROUTE + ": 1 lists, 1 items, 1 removed"));
    }

    /**
     * The ad pool's vends ask before handing an ad out. On, each ask is held to no ad and counted;
     * off, the pool works as Facebook wrote it. A report from a 581 phone (#47) showed the page
     * filter dropping an ad the pool had already handed out and logged.
     */
    @Test
    public void theAdPoolIsHeldToNoAdOnlyWhileTheSwitchIsOn() {
        HookStatus.clear();
        try {
            assertTrue(ReelsAdFilter.holdPoolAd());
            assertTrue(ReelsAdFilter.holdPoolAd());
            Settings.HIDE_SPONSORED_REELS.save(false);
            assertFalse(ReelsAdFilter.holdPoolAd());

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains("invoked 3"));
            assertTrue(line, line.contains(ReelsAdFilter.POOL_HELD + " 2"));
        } finally {
            HookStatus.clear();
        }
    }

    /** Promotions between reels need both switches, and are counted apart from the ad pools. */
    @Test
    public void thePromotionPoolIsHeldWhilePromotedPostsAreHiddenToo() {
        HookStatus.clear();
        try {
            assertTrue(ReelsAdFilter.holdPromotion());
            Settings.HIDE_PROMOTED_POSTS.save(false);
            assertFalse(ReelsAdFilter.holdPromotion());
            Settings.HIDE_PROMOTED_POSTS.save(true);
            Settings.HIDE_SPONSORED_REELS.save(false);
            assertFalse(ReelsAdFilter.holdPromotion());

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains("invoked 3"));
            assertTrue(line, line.contains(ReelsAdFilter.PROMOTIONS_HELD + " 1"));
            assertFalse(line, line.contains(ReelsAdFilter.POOL_HELD + " "));
        } finally {
            HookStatus.clear();
        }
    }

    /**
     * The feed's Reels row draws its ad tiles from a second pool (#216). Its vends ask on the same
     * switch, counted apart, so a report tells which pool was asked.
     */
    @Test
    public void theFeedRowPoolIsHeldOnTheSameSwitchAndCountedApart() {
        HookStatus.clear();
        try {
            assertTrue(ReelsAdFilter.holdRowAd());
            Settings.HIDE_SPONSORED_REELS.save(false);
            assertFalse(ReelsAdFilter.holdRowAd());

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains("invoked 2"));
            assertTrue(line, line.contains(ReelsAdFilter.ROW_POOL_HELD + " 1"));
            assertFalse(line, line.contains(ReelsAdFilter.POOL_HELD + " "));
        } finally {
            HookStatus.clear();
        }
    }

    /**
     * A profile's Reels tab asks before it sends the query for its own ads. On, each ask is held and
     * counted; off, the query goes out as Facebook wrote it.
     */
    @Test
    public void aProfilesReelsTabSendsNoAdQueryOnlyWhileTheSwitchIsOn() {
        HookStatus.clear();
        try {
            assertTrue(ReelsAdFilter.holdProfileReelAds());
            Settings.HIDE_SPONSORED_REELS.save(false);
            assertFalse(ReelsAdFilter.holdProfileReelAds());

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains("invoked 2"));
            assertTrue(line, line.contains(ReelsAdFilter.PROFILE_ADS_HELD + " 1"));
        } finally {
            HookStatus.clear();
        }
    }

    /**
     * A reel, Watch or in-stream ad's floating button stays off its comments while the switch is on.
     * The pill's other plugins, and every plugin with the switch off, are Facebook's call.
     */
    @Test
    public void anAdsFloatingButtonStaysOffItsCommentsOnlyWhileTheSwitchIsOn() {
        String pills = "com.facebook.feedback.comments.plugins.indicatorpill.";
        HookStatus.clear();
        try {
            for (String plugin : ReelsAdFilter.AD_PILLS) {
                assertTrue(plugin, ReelsAdFilter.holdsAdPill(plugin));
            }
            assertFalse(ReelsAdFilter.holdsAdPill(pills + "organicmessagefloatingcta.OrganicMessageFloatingCtaPlugin"));
            assertFalse(ReelsAdFilter.holdsAdPill(pills + "permalinkadsfloatingcta.PermalinkAdsFloatingCtaPlugin"));
            assertFalse(ReelsAdFilter.holdsAdPill(null));
            Settings.HIDE_SPONSORED_REELS.save(false);
            assertFalse(ReelsAdFilter.holdsAdPill(pills + "reelsadsfloatingcta.ReelsAdsFloatingCtaPlugin"));

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains(ReelsAdFilter.AD_PILL_HELD + " 3"));
        } finally {
            HookStatus.clear();
        }
    }

    /** Each ad-break fetch the patch fails is counted, switch on or off, since it stays held either way. */
    @Test
    public void eachHeldAdBreakFetchIsCounted() {
        HookStatus.clear();
        try {
            ReelsAdFilter.heldAdBreakFetch();
            Settings.HIDE_SPONSORED_REELS.save(false);
            ReelsAdFilter.heldAdBreakFetch();

            String line = null;
            for (String candidate : HookStatus.report()) {
                if (candidate.startsWith("Hide sponsored reels:")) line = candidate;
            }
            assertNotNull(String.join("\n", HookStatus.report()), line);
            assertTrue(line, line.contains(ReelsAdFilter.AD_BREAK_FETCH_HELD + " 2"));
        } finally {
            HookStatus.clear();
        }
    }

    /** A page whose iteration fails, the way a list changed on another thread would. */
    private static List<Object> failingPage() {
        return new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new java.util.ConcurrentModificationException("changed under the filter");
            }

            @Override
            public int size() {
                return 2;
            }
        };
    }

    /**
     * A page the filter can't walk goes to Facebook as it came, and the report says which level
     * threw. Before, the exception went on into Facebook's Reels page insert.
     */
    @Test
    public void aPageTheFilterCantWalkPassesThroughAndReachesTheReport() {
        HookStatus.clear();
        try {
            List<Object> page = failingPage();
            assertSame(page, ReelsAdFilter.withoutAds(page, AD));
            assertSame(page, ReelsAdFilter.withoutAdSections(page, AD));
            String missing = HookStatus.missing("Hide sponsored reels").toString();
            assertTrue(missing, missing.contains("a working 'page filter' hook (it threw java.util.ConcurrentModificationException)"));
            assertTrue(missing, missing.contains("a working 'section page' hook (it threw java.util.ConcurrentModificationException)"));
        } finally {
            HookStatus.clear();
        }
    }

    /** A section wrapper whose class also holds a list of its own, shared by every section. */
    public static final class WithStaticList {
        static final List<Object> SHARED = Collections.unmodifiableList(Collections.singletonList(new VideoAd()));
        List<Object> items;

        WithStaticList(List<Object> items) {
            this.items = items;
        }
    }

    /**
     * A static list is the class's, not the section's items. The filter read it as items, and
     * the unmodifiable one sent it to write a new list into the static final field, which Java
     * refuses, as Android does from 17 on, so the section's own ad stayed and the hook threw.
     */
    @Test
    public void aStaticListInASectionClassIsLeftAlone() {
        HookStatus.clear();
        try {
            Reel reel = new Reel();
            WithStaticList section = new WithStaticList(new ArrayList<>(Arrays.asList(reel, new VideoAd())));

            List<?> kept = ReelsAdFilter.withoutAdSections(Collections.singletonList(section), AD);

            assertEquals(1, kept.size());
            assertEquals(Collections.singletonList(reel), section.items);
            assertEquals("the class's list is untouched", 1, WithStaticList.SHARED.size());
            assertFalse(HookStatus.missing("Hide sponsored reels").toString(),
                    HookStatus.missing("Hide sponsored reels").toString().contains("threw"));
        } finally {
            HookStatus.clear();
        }
    }

    /** A section wrapper with no list in it at all, so the filter can't see its items. */
    public static final class Opaque {
        Object item = new VideoAd();
    }

    /** A section whose list fails when read, the way one Facebook swapped under the filter can. */
    public static final class Unreadable {
        List<Object> items = new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new IllegalStateException("read under the filter");
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }

    /**
     * A section the filter can't read leaves the page as Facebook sent it, and says so in the
     * report: the ads in it reach the screen, and nothing else would tell anyone why.
     */
    @Test
    public void aSectionTheFilterCantReadReachesTheReport() {
        LogBufferManager.clearLogBuffer();
        try {
            List<Object> page = Arrays.asList(new Opaque(), new Unreadable());
            assertSame(page, ReelsAdFilter.withoutAdSections(page, AD));

            String report = LogBufferManager.buildExportText();
            assertTrue(report, report.contains("Hide sponsored reels: invoked 1, 0 found, 2 missing. First missing: "
                    + "item list " + Opaque.class.getName() + "#List field"));
            assertTrue(report, report.contains(
                    "The 'section filter' hook for Hide sponsored reels threw java.lang.IllegalStateException"));
            assertTrue(report, report.contains("| ReelsAdFilter | ERROR | could not filter a section"));
            assertTrue(HookStatus.missing("Hide sponsored reels").toString(), HookStatus.missing("Hide sponsored reels")
                    .contains("a working 'section filter' hook (it threw java.lang.IllegalStateException)"));
        } finally {
            LogBufferManager.clearLogBuffer();
        }
    }
}
