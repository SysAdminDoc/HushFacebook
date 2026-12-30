/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.os.Looper;

import com.facebook.feed.tab.FeedTab;
import com.facebook.graphql.model.GraphQLStory;
import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.video.videohome.tab.WatchTab;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.reels.FollowedReelsForTests.FollowStatus;
import app.morphe.extension.facebook.reels.FollowedReelsForTests.Item;
import app.morphe.extension.facebook.reels.FollowedReelsForTests.Model;
import app.morphe.extension.facebook.reels.ReelMidCardsForTests.Section;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Only reels from accounts I follow, in Clean up Reels (#349): on, a reel whose author Facebook
 * would offer to follow comes off its page, while a followed author's reel, one that can't be
 * followed, a card between reels and anything unreadable stay, each counted under why. Off, paused,
 * unpatched or failing, the page goes on as Facebook sent it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FollowedReelsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A holder pairing a reel's model with its story, the way some Reels items keep the model. */
    public static final class Holder {
        final Model model;
        final GraphQLStory story = new GraphQLStory();

        public Holder(Model model) {
            this.model = model;
        }
    }

    @Before
    public void start() {
        // A player another test opened would keep the next page's first reel.
        FollowedReels.forgetViewers();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.FOLLOWED_REELS_ONLY.resetToDefault();
        FollowedReels.forgetViewers();
        FeedVideoAlone.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static List<?> viewerPage(Object controller, Section... sections) {
        return FollowedReels.followedSections(controller, Arrays.asList(sections), FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, ReelLanguages.PATCHED);
    }

    /**
     * A viewer whose first page holds only reels from authors you don't follow keeps its first reel,
     * since Facebook can't show an empty viewer (0.21.0 release walk), and every route keeps that reel.
     * The next page of the same viewer is filtered as usual, and a new viewer gets its own first reel.
     */
    @Test
    public void aNewViewerKeepsItsFirstReelAndOnlyThatOne() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Object viewer = new Object();
        Object card = new Object();
        Item first = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Section opening = new Section(new ArrayList<>(Arrays.asList(card, first,
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));

        assertEquals(Collections.singletonList(opening), viewerPage(viewer, opening));
        assertEquals(Arrays.asList(card, first), opening.items);
        List<Object> itemLevel = page(first);
        assertSame(itemLevel, FollowedReelsForTests.followedOnly(itemLevel));
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), sections);
        assertTrue(sections, sections.contains(FollowedReels.FIRST_REEL + " 1"));
        assertTrue(sections, sections.contains("1 removed"));

        Section next = new Section(new ArrayList<>(Collections.singletonList(
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));
        assertTrue(viewerPage(viewer, next).isEmpty());

        Item another = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Section otherViewer = new Section(new ArrayList<>(Collections.singletonList(another)));
        assertEquals(Collections.singletonList(otherViewer), viewerPage(new Object(), otherViewer));
        assertEquals(Collections.singletonList(another), otherViewer.items);
    }

    /**
     * A viewer whose pages lose every reel {@link FollowedReels#EMPTIED_PAGES_LIMIT} times in a row
     * stops being filtered and says so once, since Facebook ends such a viewer on "Something went
     * wrong" even with its first reel kept (0.21.0 release walk). Its later pages go on as they came,
     * every route keeps their reels, and a new viewer is filtered again.
     */
    @Test
    public void aViewerWhosePagesKeepComingBackEmptyStopsBeingFiltered() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        ShadowToast.reset();
        Object viewer = new Object();
        viewerPage(viewer, notFollowedSection());
        for (int i = 1; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            assertTrue("page " + i, viewerPage(viewer, notFollowedSection()).isEmpty());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("a toast before the limit", ShadowToast.getLatestToast());

        assertTrue(viewerPage(viewer, notFollowedSection()).isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Filters ran out of reels, so these aren't filtered.",
                ShadowToast.getTextOfLatestToast());
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertTrue(sections, sections.contains(FollowedReels.SHOWING_ALL + " 1"));

        Item later = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        List<?> page = Collections.singletonList(new Section(new ArrayList<>(Collections.singletonList(later))));
        assertSame(page, FollowedReels.followedSections(viewer, page, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, ReelLanguages.PATCHED));
        List<Object> itemLevel = page(later);
        assertSame(itemLevel, FollowedReelsForTests.followedOnly(itemLevel));

        ShadowToast.reset();
        viewerPage(viewer, notFollowedSection());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("the toast came twice", ShadowToast.getLatestToast());
        assertTrue(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL + " 1"));

        Object next = new Object();
        viewerPage(next, notFollowedSection());
        assertTrue(viewerPage(next, notFollowedSection()).isEmpty());
    }

    /**
     * Facebook fills the feed's own reels on Home too, and ten pages of those emptied in a burst
     * raised the toast over the feed with no viewer open (S22 2026-12-29). With the main screen on
     * Home and no viewer open, the run keeps that viewer filtered and says nothing. Once the Reels
     * tab shows, the next emptied page of the same run stops the filtering with the toast. A Warion
     * viewer open over Home is on screen too, with Open feed videos on their own off.
     */
    @Test
    public void aRunWithNoViewerOnScreenKeepsFilteringAndSaysNothing() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        ShadowToast.reset();
        FbMainTabActivity main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        main.currentTab = new FeedTab();
        FeedVideoAlone.inFront(main);
        Object homeReels = new Object();
        viewerPage(homeReels, notFollowedSection());
        for (int i = 1; i <= 2 * FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            assertTrue("page " + i, viewerPage(homeReels, notFollowedSection()).isEmpty());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("a toast over Home", ShadowToast.getLatestToast());
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertFalse(sections, sections.contains(FollowedReels.SHOWING_ALL));
        assertTrue(sections, sections.contains(FollowedReels.HELD_OFF_SCREEN + " 1"));

        main.currentTab = new WatchTab();
        assertTrue(viewerPage(homeReels, notFollowedSection()).isEmpty());
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Filters ran out of reels, so these aren't filtered.", ShadowToast.getTextOfLatestToast());
        assertTrue(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL + " 1"));

        ShadowToast.reset();
        main.currentTab = new FeedTab();
        Object fragment = new Object();
        FeedVideoAlone.warionOpening(fragment, true);
        Object overHome = new Object();
        viewerPage(overHome, notFollowedSection());
        for (int i = 0; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            viewerPage(overHome, notFollowedSection());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("a Warion viewer over Home kept the viewer filtered",
                "Filters ran out of reels, so these aren't filtered.", ShadowToast.getTextOfLatestToast());
        assertTrue(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL + " 2"));
        FeedVideoAlone.warionClosed(fragment);
    }

    /**
     * #769: on 591 the Reels tab is handed one reel per page as you swipe, about three seconds apart
     * (S22 2026-12-22), so ten filtered reels in a row stopped all filtering for the viewer and every
     * reel came back mid-scroll. Pages that far apart are swipes, not Facebook fetching page after
     * empty page: the viewer stays filtered and says nothing. A burst of emptied pages, each within
     * milliseconds of the last, still stops it.
     */
    @Test
    public void aRunAtThePaceOfSwipesKeepsTheViewerFiltered() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        ShadowToast.reset();
        long[] clock = {5_000L};
        FollowedReels.clockForTests = () -> clock[0];
        Object viewer = new Object();
        viewerPage(viewer, notFollowedSection());
        for (int i = 1; i <= 3 * FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            clock[0] += 2_800;
            assertTrue("page " + i, viewerPage(viewer, notFollowedSection()).isEmpty());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull("a toast for a run of swipes", ShadowToast.getLatestToast());
        assertFalse(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL));

        for (int i = 0; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            clock[0] += 40;
            viewerPage(viewer, notFollowedSection());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("Filters ran out of reels, so these aren't filtered.", ShadowToast.getTextOfLatestToast());
        assertTrue(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL + " 1"));
    }

    /** A page that keeps a followed reel ends the run, so a viewer that finds some keeps filtering. */
    @Test
    public void aKeptReelEndsTheRunOfEmptiedPages() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        ShadowToast.reset();
        Object viewer = new Object();
        viewerPage(viewer, notFollowedSection());
        for (int i = 1; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) viewerPage(viewer, notFollowedSection());
        Item followed = FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED);
        Section mixed = new Section(new ArrayList<>(Arrays.asList(followed,
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));
        viewerPage(viewer, mixed);
        assertEquals(Collections.singletonList(followed), mixed.items);

        for (int i = 1; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            assertTrue("page " + i, viewerPage(viewer, notFollowedSection()).isEmpty());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertNull(ShadowToast.getLatestToast());
        assertFalse(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL));
    }

    /** A page of cards alone, with nothing dropped, doesn't add to the run. */
    @Test
    public void cardsAloneDontCountAsAnEmptiedPage() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Object viewer = new Object();
        viewerPage(viewer, notFollowedSection());
        for (int i = 1; i < FollowedReels.EMPTIED_PAGES_LIMIT; i++) {
            viewerPage(viewer, new Section(new ArrayList<>(Collections.singletonList(new Object()))));
            viewerPage(viewer, notFollowedSection());
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertFalse(line(FollowedReels.SECTIONS_ROUTE).contains(FollowedReels.SHOWING_ALL));
    }

    private static Section notFollowedSection() {
        return new Section(new ArrayList<>(Collections.singletonList(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));
    }

    /** A first page of cards alone leaves the viewer waiting for its first reel. */
    @Test
    public void cardsAloneLeaveTheViewerWaitingForItsFirstReel() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Object viewer = new Object();
        viewerPage(viewer, new Section(new ArrayList<>(Collections.singletonList(new Object()))));
        Item first = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Section reels = new Section(new ArrayList<>(Arrays.asList(first,
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));

        viewerPage(viewer, reels);

        assertEquals(Collections.singletonList(first), reels.items);
    }

    /** Off, the first page goes on as Facebook sent it and uses up nothing. */
    @Test
    public void offTheViewerKeepsItsFirstReelForLater() {
        Object viewer = new Object();
        List<?> page = Collections.singletonList(new Section(new ArrayList<>(Collections.singletonList(
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE)))));
        assertSame(page, FollowedReels.followedSections(viewer, page, FollowedReelsForTests.MODEL,
                FollowedReelsForTests.STATUSES, ReelLanguages.PATCHED));

        Settings.FOLLOWED_REELS_ONLY.save(true);
        Item first = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Section reels = new Section(new ArrayList<>(Collections.singletonList(first)));
        viewerPage(viewer, reels);

        assertEquals(Collections.singletonList(first), reels.items);
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    private static List<Object> page(Object... items) {
        return Arrays.asList(items);
    }

    /**
     * A video tapped in the feed opens a player whose first page is that video alone. With the switch
     * on, a video from someone you don't follow came off that page, so the player showed another
     * video, or stayed black with Open feed videos on their own (#565). The first reel after a player
     * opens stays, from a link as from the feed, and only that one: the reels after it are filtered.
     */
    @Test
    public void theVideoAPlayerOpensOnStays() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        FeedVideoAlone.feedVideoTapped();
        Item tapped = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        List<Object> opening = page(tapped);
        assertSame(opening, FollowedReelsForTests.followedOnly(opening));
        assertTrue(FollowedReelsForTests.followedOnly(page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))).isEmpty());

        FeedVideoAlone.reelsViewerOpening("external_deeplink::fb_shorts_viewer");
        Object card = new Object();
        Item shared = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        List<?> sharedPage = new ArrayList<>(FollowedReelsForTests.followedOnly(
                page(card, shared, FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));
        assertEquals(Arrays.asList(card, shared), sharedPage);
    }

    /**
     * Facebook hands the reel a player opened on again in a new item a moment later. That item came
     * off, so a reel tapped in search or on a Page opened on another reel, or on nothing (#565, S22
     * 2026-11-26). The reel stays in whatever item it comes, on either route, and the reels beside
     * it are filtered as usual.
     */
    @Test
    public void theVideoAPlayerOpensOnStaysInANewItem() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Object viewer = new Object();
        Section followed = new Section(new ArrayList<>(Collections.singletonList(
                FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED))));
        assertEquals(Collections.singletonList(followed), viewerPage(viewer, followed));

        FeedVideoAlone.reelsViewerOpening("search::fb_shorts_viewer");
        Model tapped = new Model(FollowStatus.CAN_SUBSCRIBE);
        List<Object> opening = page(new Item(tapped));
        assertSame(opening, FollowedReelsForTests.followedOnly(opening));

        List<Object> again = page(new Item(tapped));
        assertSame(again, FollowedReelsForTests.followedOnly(again));
        Item held = new Item(new Holder(tapped));
        Section handedOn = new Section(new ArrayList<>(Arrays.asList(
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE), held)));
        assertEquals(Collections.singletonList(handedOn), viewerPage(viewer, handedOn));
        assertEquals(Collections.singletonList(held), handedOn.items);
        assertTrue(FollowedReelsForTests.followedOnly(page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))).isEmpty());
    }

    /** A reel opened once was known for the whole run, so every later page kept it whatever the rules said. */
    @Test
    public void aReelOpenedOnceIsJudgedAgainOnceItsOpeningIsLongPast() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        long[] clock = {1_000L};
        FollowedReels.clockForTests = () -> clock[0];
        FeedVideoAlone.feedVideoTapped();
        Model tapped = new Model(FollowStatus.CAN_SUBSCRIBE);
        Item opened = new Item(tapped);
        assertEquals(page(opened), new ArrayList<>(FollowedReelsForTests.followedOnly(page(opened))));
        Item soon = new Item(new Holder(tapped));
        assertEquals("handed on moments later, it stays", page(soon),
                new ArrayList<>(FollowedReelsForTests.followedOnly(page(soon))));
        clock[0] += FollowedReels.OPENED_KEEP_MS + 1;
        Item later = new Item(new Holder(tapped));
        assertTrue("long after, the rules judge it", FollowedReelsForTests.followedOnly(page(later)).isEmpty());
    }

    /** A slow player can get its first section after the tap expired, then a fresh item for that reel (#565). */
    @Test
    public void theFirstReelOfALateViewerSurvivesRewrapping() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        long[] clock = {1_000L};
        FollowedReels.clockForTests = () -> clock[0];
        FeedVideoAlone.feedVideoTapped();
        clock[0] += FollowedReels.OPENING_WINDOW_MS + 1;
        Model tapped = new Model(FollowStatus.CAN_SUBSCRIBE);
        Section first = new Section(new ArrayList<>(page(new Item(tapped))));
        assertEquals(Collections.singletonList(first), viewerPage(new Object(), first));

        Item wrapped = new Item(new Holder(tapped));
        List<Object> next = page(wrapped, FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));
        assertEquals(Collections.singletonList(wrapped), new ArrayList<>(FollowedReelsForTests.followedOnly(next)));
        assertTrue(FollowedReels.isOpenedReel(wrapped, FollowedReelsForTests.MODEL));
    }

    /**
     * The video tapped in the feed comes in the viewer's launch list, which keeps that item. When
     * another page took the opening first, or no opening was heard at all, the reel wasn't known by its
     * model, so Facebook handing it on again in a new item lost it: another video, or a black screen
     * with Open feed videos on their own (#565). The launch list's reel is known by its model too now,
     * and the reels after it are still filtered.
     */
    @Test
    public void theLaunchListsReelSurvivesRewrappingWithoutTheOpening() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        FeedVideoAlone.feedVideoTapped();
        // Another viewer's page comes first and takes the opening.
        Item early = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Item afterEarly = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        assertEquals(Collections.singletonList(early), new ArrayList<>(FollowedReelsForTests.followedOnly(page(early, afterEarly))));

        Model tapped = new Model(FollowStatus.CAN_SUBSCRIBE);
        List<Object> launch = Collections.singletonList(new Item(tapped));
        FollowedReels.injectedVideo(launch);
        assertEquals(launch, new ArrayList<>(FollowedReelsForTests.followedOnly(launch)));
        Item wrapped = new Item(new Holder(tapped));
        Item next = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        assertEquals("the tapped reel came off when Facebook handed it on again", Collections.singletonList(wrapped),
                new ArrayList<>(FollowedReelsForTests.followedOnly(page(wrapped, next))));

        // With no opening heard at all, as on a route neither hook sees.
        FollowedReels.forgetViewers();
        Model linked = new Model(FollowStatus.CAN_SUBSCRIBE);
        List<Object> alone = Collections.singletonList(new Item(linked));
        FollowedReels.injectedVideo(alone);
        assertEquals(alone, new ArrayList<>(FollowedReelsForTests.followedOnly(alone)));
        Item again = new Item(new Holder(linked));
        assertEquals(Collections.singletonList(again),
                new ArrayList<>(FollowedReelsForTests.followedOnly(page(again, FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE)))));
        assertTrue(FollowedReels.isOpenedReel(again, FollowedReelsForTests.MODEL));
    }

    /**
     * Only a page soon after a player opens brings the reel it opened on, so a page long after is
     * filtered as usual, and a page of cards alone leaves the opening waiting for its reel.
     */
    @Test
    public void onlyTheFirstReelSoonAfterAPlayerOpensStays() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        long[] clock = {1_000L};
        FollowedReels.clockForTests = () -> clock[0];
        FeedVideoAlone.feedVideoTapped();
        clock[0] += FollowedReels.OPENING_WINDOW_MS + 1;
        assertTrue(FollowedReelsForTests.followedOnly(page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))).isEmpty());

        FeedVideoAlone.feedVideoTapped();
        Object card = new Object();
        assertEquals(page(card), new ArrayList<>(FollowedReelsForTests.followedOnly(page(card))));
        Item tapped = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        assertEquals(page(tapped), new ArrayList<>(FollowedReelsForTests.followedOnly(page(tapped))));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertTrue(pages, pages != null && pages.contains(FollowedReels.OPENING_REEL + " 1"));
    }

    /** The Reels tab fills slower with it on, so it waits to be asked for. */
    @Test
    public void theSwitchStartsOffAndOffEveryReelStays() {
        assertFalse(Settings.FOLLOWED_REELS_ONLY.defaultValue);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));

        assertSame(page, FollowedReelsForTests.followedOnly(page));
    }

    /** On, only the reel Facebook would offer to follow goes, the rest keep their order, and each read is counted. */
    @Test
    public void onOnlyAReelYouCouldFollowComesOff() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Item followed = FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED);
        Item notFollowed = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Item cantFollow = FollowedReelsForTests.reel(FollowStatus.CANNOT_SUBSCRIBE);
        Item unset = FollowedReelsForTests.reel(FollowStatus.UNSET_OR_UNRECOGNIZED_ENUM_VALUE);
        Item noStatus = FollowedReelsForTests.reel(null);
        Object card = new Object();

        Collection<?> kept = FollowedReelsForTests.followedOnly(page(followed, notFollowed, cantFollow, unset, noStatus, card));

        assertEquals(page(followed, cantFollow, unset, noStatus, card), new ArrayList<>(kept));
        String items = line(FollowedReels.ITEMS_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), items);
        assertTrue(items, items.contains("Removed: " + FollowedReels.NOT_FOLLOWED + " 1"));
        assertTrue(items, items.contains(FollowedReels.FOLLOWED + " 1"));
        assertTrue(items, items.contains(FollowedReels.CANT_FOLLOW + " 1"));
        assertTrue(items, items.contains(FollowedReels.OTHER_STATUS + "UNSET_OR_UNRECOGNIZED_ENUM_VALUE 1"));
        assertTrue(items, items.contains(FollowedReels.NO_STATUS + " 1"));
        assertTrue(items, items.contains(FollowedReels.NO_MODEL + " 1"));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains("1 removed"));
    }

    /** A page with nothing to drop goes on as the very same collection. */
    @Test
    public void aPageWithNothingToDropIsTheSamePage() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED), new Object());

        assertSame(page, FollowedReelsForTests.followedOnly(page));
    }

    /** The model is found when the item keeps it in a holder next to its story, as the AI filter finds it. */
    @Test
    public void aModelInAHolderIsRead() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Item held = new Item(new Holder(new Model(FollowStatus.CAN_SUBSCRIBE)));

        assertTrue(FollowedReelsForTests.followedOnly(page(held)).isEmpty());
    }

    /** Sections lose the reels of authors you don't follow, and a section left empty leaves the page. */
    @Test
    public void sectionsLoseTheirNotFollowedReels() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Item followed = FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED);
        Item notFollowed = FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE);
        Section mixed = new Section(new ArrayList<>(Arrays.asList(followed, notFollowed)));
        Section onlyNotFollowed = new Section(new ArrayList<>(Collections.singletonList(
                FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE))));

        List<?> kept = FollowedReelsForTests.followedSections(Arrays.asList(mixed, onlyNotFollowed));

        assertEquals(Collections.singletonList(mixed), kept);
        assertEquals(Collections.singletonList(followed), mixed.items);
        String sections = line(FollowedReels.SECTIONS_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), sections);
        assertTrue(sections, sections.contains("2 removed"));
    }

    /** The listener walk's copy of an insert is filtered the same, but its items aren't counted a second time. */
    @Test
    public void anAnnouncementIsFilteredWithoutCountingItsItemsAgain() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        Item followed = FollowedReelsForTests.reel(FollowStatus.IS_SUBSCRIBED);

        Collection<?> kept = FollowedReels.followedOnly(page(followed, FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE)),
                FollowedReelsForTests.MODEL, FollowedReelsForTests.STATUSES, FollowedReels.ANNOUNCED_ROUTE);

        assertEquals(Collections.singletonList(followed), new ArrayList<>(kept));
        assertNull("an announcement doesn't count items", line(FollowedReels.ITEMS_ROUTE));
        String announced = line(FollowedReels.ANNOUNCED_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), announced);
        assertTrue(announced, announced.contains("1 removed"));
    }

    /** Paused, the page is Facebook's own whatever is saved. */
    @Test
    public void pausedEveryReelStays() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));

        assertSame(page, FollowedReelsForTests.followedOnly(page));
    }

    /** Until the patch fills the stub in, no status can be read, and every reel stays. */
    @Test
    public void anUnpatchedStatusReaderKeepsEveryReel() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));

        assertSame(page, FollowedReels.followedOnly(page, FollowedReelsForTests.MODEL));
        String items = line(FollowedReels.ITEMS_ROUTE);
        assertTrue(items, items.contains(FollowedReels.NOT_PATCHED + " 1"));
    }

    /** A status read that throws keeps the reel, and the page goes on. */
    @Test
    public void aReadThatThrowsKeepsTheReel() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));

        assertSame(page, FollowedReels.followedOnly(page, FollowedReelsForTests.MODEL, model -> {
            throw new IllegalStateException("released tree");
        }, FollowedReels.PAGES_ROUTE));
        String items = line(FollowedReels.ITEMS_ROUTE);
        assertTrue(items, items.contains(FollowedReels.READ_FAILED + " 1"));
    }

    /** A model class this build doesn't have leaves every item without a model, and every item stays. */
    @Test
    public void aMissingModelClassKeepsEveryReel() {
        Settings.FOLLOWED_REELS_ONLY.save(true);
        List<Object> page = page(FollowedReelsForTests.reel(FollowStatus.CAN_SUBSCRIBE));

        assertSame(page, FollowedReels.followedOnly(page, "no.such.ReelModel",
                FollowedReelsForTests.STATUSES, FollowedReels.PAGES_ROUTE));
        String items = line(FollowedReels.ITEMS_ROUTE);
        assertTrue(items, items.contains(FollowedReels.NO_MODEL + " 1"));
    }
}
