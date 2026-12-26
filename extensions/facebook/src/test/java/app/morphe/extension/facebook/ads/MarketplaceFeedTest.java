/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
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

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide the Marketplace feed (#643): Marketplace's home feed answers, whole or in pieces, reach
 * React Native with every listing taken out and no next page to ask for, while search, the other
 * Marketplace queries, the switch off and a pause leave the text as the server wrote it. The home's
 * own answers (MarketplacePlainHomeAppQuery and its pull-to-refresh query, 588) lose only their
 * listings and keep everything else, and a home answer Facebook fetched ahead of time is held back
 * so React Native fetches it again through the hooks.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceFeedTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String FEED = "MarketplaceHomeFeedQueryRendererQuery";
    private static final String NEXT_PAGE = "MarketplaceHomeFeedPaginationQuery";
    private static final String SEARCH = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String EDGES = "\"viewer\",\"marketplace_feed_stories\",\"edges\"";
    private static final String HOME = "MarketplacePlainHomeAppQuery";
    private static final String HOME_REFRESH = "MarketplacePlainHomeAppCsbRefetchQuery";
    private static final String CACHE_CHECK = "MarketplaceClientCacheInvalidationQuery";

    /** The key 588's RelayPrefetcher keeps the home's answer under, fetched ahead (S22 log, 2026-12-02). */
    private static final String HOME_KEY = "_SKIP_QUERY_PARAMS_MarketplacePlainHomeAppQuery";

    /** What takes a streamed listing's place: no data, and the listing's own extensions. */
    private static final String NO_DATA = "{\"data\":null,\"extensions\":{\"is_final\":false}}";

    @Before
    public void inBuild() {
        MarketplaceAdFilterForTests.inBuild(Boolean.TRUE);
        MarketplaceAdFilterForTests.forget();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    @After
    public void restore() {
        MarketplaceAdFilterForTests.inBuild(null);
        MarketplaceAdFilterForTests.forget();
        PauseForTests.resume();
        Settings.HIDE_MARKETPLACE_FEED.resetToDefault();
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    /** The home feed's first payload, holding [edges], saying whether there's a next page. */
    private static String feed(boolean next, String... edges) {
        return "{\"data\":{\"viewer\":{\"marketplace_feed_stories\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":" + next + "}},"
                + "\"marketplace_settings\":{\"current_marketplace\":{\"id\":\"venice\"}}}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    /**
     * Marketplace's home answer: its listings as the feed's edges, beside lists that aren't
     * listings. Their real type names aren't in any fixture, so the categories and shortcuts here
     * stand in for anything whose type isn't a listing's. The categories have a next page.
     */
    private static String home(boolean next, String... edges) {
        return "{\"data\":{\"viewer\":{\"marketplace_feed_stories\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":" + next + "}},"
                + "\"marketplace_categories\":{\"edges\":[" + category(1) + "," + category(2)
                + "],\"page_info\":{\"end_cursor\":\"c\",\"has_next_page\":true}},"
                + "\"marketplace_home_shortcuts\":[" + shortcut(1) + "," + shortcut(2) + "]}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    private static String category(int id) {
        return "{\"node\":{\"__typename\":\"MarketplaceCategory\",\"id\":\"c" + id + "\",\"name\":\"Vehicles " + id + "\"}}";
    }

    private static String shortcut(int id) {
        return "{\"node\":{\"__typename\":\"MarketplaceHomeShortcut\",\"id\":\"s" + id + "\",\"label\":\"Sell\"}}";
    }

    /** A listing whose node is the product item itself, with no story around it. */
    private static String bareItem(int id) {
        return "{\"node\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id
                + "\",\"marketplace_listing_title\":\"Lamp " + id + "\"}}";
    }

    /** 588's other listing model. */
    private static String general(int id) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedGeneralListingObject\",\"id\":\"g" + id + "\"}}";
    }

    /** A node of a type no fixture names, carrying a listing. */
    private static String wrapped(int id) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedUnit\",\"listing\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\""
                + id + "\"}}}";
    }

    /** A node of a type no fixture names, carrying no listing: a heading, say. */
    private static String heading() {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedHeader\",\"title\":\"Today's picks\"}}";
    }

    /** A listing Relay streams on its own, at [index] of the feed. */
    private static String streamed(int index, String edge) {
        return "{\"label\":\"MarketplaceHomeFeed$stream$edges\",\"path\":[" + EDGES + "," + index + "],\"data\":" + edge
                + ",\"extensions\":{\"is_final\":false}}";
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MarketplaceSearchAds.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SPONSORED_MARKETPLACE + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndTheFeedGoesOnAsItCame() {
        assertEquals(Boolean.FALSE, Settings.HIDE_MARKETPLACE_FEED.get());
        String whole = feed(true, MarketplaceSearchAdsTest.listing(1), MarketplaceSearchAdsTest.listing(2));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(FEED, whole));
        Object request = new Object();
        String piece = whole + "\r\n";
        assertSame(piece, MarketplaceAdFilterForTests.responsePiece(FEED, piece, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
    }

    @Test
    public void onTheFeedComesWithoutItsListingsOrANextPage() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String whole = feed(true, MarketplaceSearchAdsTest.listing(1), MarketplaceSearchAdsTest.listing(2),
                MarketplaceSearchAdsTest.listing(3));
        assertEquals(feed(false), MarketplaceAdFilterForTests.responseWhole(FEED, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains("3 removed"));
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 3"));
        assertEquals(FamilyNames.SPONSORED_MARKETPLACE + ": invoked 1, 1 found, 0 missing", statusLine());
        // The feed's next pages come empty too, so scrolling has nothing to fill in.
        assertEquals(feed(false), MarketplaceAdFilterForTests.responseWhole(NEXT_PAGE,
                feed(true, MarketplaceSearchAdsTest.listing(4))));
    }

    /** In pieces, a payload cut in two waits for its end, and a streamed listing gives way to no data. */
    @Test
    public void inPiecesEveryListingComesOutStreamedOnesToo() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String first = feed(true, MarketplaceSearchAdsTest.listing(1));
        String second = streamed(1, MarketplaceSearchAdsTest.listing(2));
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(FEED, first.substring(0, 40), request));
        out.append(MarketplaceAdFilterForTests.responsePiece(FEED, first.substring(40) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(FEED, second + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(feed(false) + "\r\n" + NO_DATA + "\r\n", out.toString());
    }

    /** The switch is read once, as an answer starts: one turned on halfway leaves that answer whole. */
    @Test
    public void anAnswerThatStartedWithTheSwitchOffStaysWhole() {
        String first = feed(true, MarketplaceSearchAdsTest.listing(1));
        Object request = new Object();
        String start = first.substring(0, 40);
        assertSame(start, MarketplaceAdFilterForTests.responsePiece(FEED, start, request));
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String rest = first.substring(40) + "\r\n";
        assertSame(rest, MarketplaceAdFilterForTests.responsePiece(FEED, rest, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
    }

    @Test
    public void searchAndMarketplacesOtherQueriesStay() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.save(false);
        String search = MarketplaceSearchAdsTest.answer(MarketplaceSearchAdsTest.listing(1), MarketplaceSearchAdsTest.listing(2));
        assertSame(search, MarketplaceAdFilterForTests.responseWhole(SEARCH, search));
        String other = feed(true, MarketplaceSearchAdsTest.listing(1));
        assertSame(other, MarketplaceAdFilterForTests.responseWhole("MarketplaceRecentSearchStoreQuery", other));
    }

    @Test
    public void pausedTheFeedStays() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        String whole = feed(true, MarketplaceSearchAdsTest.listing(1));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(FEED, whole));
        String home = home(true, MarketplaceSearchAdsTest.listing(1));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(HOME, home));
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
    }

    /**
     * #643 on the S22: the listings under Today's picks came in the home's own answer. With the
     * switch on, every listing comes out of it, whatever model it is, and its list has no next
     * page. The categories and shortcuts beside it stay, their next page too.
     */
    @Test
    public void onTheHomeLosesItsListingsAndKeepsItsCategoriesAndShortcuts() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String whole = home(true, MarketplaceSearchAdsTest.listing(1), bareItem(2), general(3), wrapped(4),
                MarketplaceSearchAdsTest.adStory(5));
        assertEquals(home(false), MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 5"));
    }

    /** The Local tab's query (S22, 590, 2026-12-15), and a stand-in for its next page, whose name no capture holds. */
    private static final String LOCAL = "MarketplaceLocalFeedAdsThemedQuery";
    private static final String LOCAL_NEXT = "MarketplaceLocalFeedAdsThemedPaginationQuery";

    /**
     * #643, pass 32 on the S22 (590): with the switch on, For you came empty, but the Local tab still
     * drew its tiles under "Suggested near you", and its query, MarketplaceLocalFeedAdsThemedQuery,
     * went out and came back as the server wrote it. The Local tab's answers lose their listings the
     * way the home's own do, and keep everything that isn't one. Off, they stay as they came, and
     * search, the Sell tab's listings and a listing's own page are never read for it.
     */
    @Test
    public void theLocalTabLosesItsListingsWithTheSwitchOn() {
        String whole = home(true, heading(), MarketplaceSearchAdsTest.listing(1), bareItem(2), general(3));
        assertSame("off, the Local tab came changed", whole, MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        assertEquals("only shipped listings hidden, the Local tab lost a local listing", whole,
                MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.resetToDefault();

        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertEquals(home(false, heading()), MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 3"));

        // In pieces too, and its next page alike.
        Object request = new Object();
        String piece = home(true, MarketplaceSearchAdsTest.listing(4)) + "\r\n";
        String out = MarketplaceAdFilterForTests.responsePiece(LOCAL_NEXT, piece, request);
        String rest = MarketplaceAdFilter.responseEnd(request);
        assertEquals(home(false) + "\r\n", rest == null ? out : out + rest);

        String search = MarketplaceSearchAdsTest.answer(MarketplaceSearchAdsTest.listing(1));
        assertSame(search, MarketplaceAdFilterForTests.responseWhole(SEARCH, search));
        String selling = home(true, MarketplaceSearchAdsTest.listing(5));
        assertSame(selling, MarketplaceAdFilterForTests.responseWhole("MarketplaceYourListingsQuery", selling));
    }

    /**
     * #787 (591, Galaxy Fold): ads stood among the Local tab's listings. Its one query fills the
     * whole tab, so it still goes out, and while Hide sponsored Marketplace listings is on its
     * answers lose their ads, whole or in pieces, its next page alike, and keep every listing and
     * whatever isn't one, the next page too. Its answer fetched ahead is held back so it passes the
     * hooks as well. Off or paused, it comes as the server wrote it, and the home's own answers are
     * still not read for ads.
     */
    @Test
    public void theLocalTabLosesItsAdsWhileHideSponsoredIsOn() {
        String whole = home(true, heading(), MarketplaceSearchAdsTest.listing(1), MarketplaceSearchAdsTest.adStory(2),
                MarketplaceSearchAdsTest.sponsoredListing(3), general(4));
        assertTrue("on by default", Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.get());
        assertEquals(home(true, heading(), MarketplaceSearchAdsTest.listing(1), general(4)),
                MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.LOCAL_REMOVED + " 2"));
        assertTrue(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_" + LOCAL));
        assertSame("the home's own answer was read for ads", whole, MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));

        // In pieces: a streamed ad gives way to no data, and a listing streamed after it moves down.
        String first = home(true, MarketplaceSearchAdsTest.listing(5), MarketplaceSearchAdsTest.adStory(6));
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(LOCAL_NEXT, first.substring(0, 60), request));
        out.append(MarketplaceAdFilterForTests.responsePiece(LOCAL_NEXT, first.substring(60) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(LOCAL_NEXT, streamed(2, MarketplaceSearchAdsTest.adStory(7)) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(LOCAL_NEXT, streamed(3, MarketplaceSearchAdsTest.listing(8)) + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(home(true, MarketplaceSearchAdsTest.listing(5)) + "\r\n" + NO_DATA + "\r\n"
                + streamed(1, MarketplaceSearchAdsTest.listing(8)) + "\r\n", out.toString());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the Local tab came changed", whole, MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        assertFalse(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_" + LOCAL));
        PauseForTests.resume();
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.save(false);
        assertSame("off, the Local tab came changed", whole, MarketplaceAdFilterForTests.responseWhole(LOCAL, whole));
        assertFalse(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_" + LOCAL));
    }

    /** A result that isn't a listing stays in the feed's list, and a list that lost nothing keeps its next page. */
    @Test
    public void aHomeResultThatIsNoListingStays() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String whole = home(true, heading(), MarketplaceSearchAdsTest.listing(1));
        assertEquals(home(false, heading()), MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        String kept = home(true, heading());
        assertEquals(kept, MarketplaceAdFilterForTests.responseWhole(HOME, kept));
    }

    /**
     * Pull to refresh asks for the home again with MarketplacePlainHomeAppCsbRefetchQuery (S22,
     * 2026-12-02). In pieces, a streamed listing gives way to no data, and a result streamed after
     * it moves down past the listings taken out.
     */
    @Test
    public void pullToRefreshesHomeQueryLosesItsListingsInPieces() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String first = home(true, MarketplaceSearchAdsTest.listing(1));
        String second = streamed(1, MarketplaceSearchAdsTest.listing(2));
        String third = streamed(2, heading());
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, first.substring(0, 60), request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, first.substring(60) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, second + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, third + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(home(false) + "\r\n" + NO_DATA + "\r\n" + streamed(0, heading()) + "\r\n", out.toString());
    }

    /** MarketplaceHomeQuery, the home's other query in 588's assets, is read the same way. */
    @Test
    public void theOtherHomeQueryLosesItsListingsToo() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertEquals(home(false), MarketplaceAdFilterForTests.responseWhole("MarketplaceHomeQuery",
                home(true, MarketplaceSearchAdsTest.listing(1))));
    }

    /**
     * 588's home answer as the S22 read it (#643, 2026-12-02): one list of units, each unit's node
     * of a type no listing has, holding bare product items in an array of its own, beside the
     * place, the categories and the search box. Names the capture left out stand in here.
     */
    private static String plainHome(String... units) {
        return "{\"data\":{\"viewer\":{\"marketplace_home\":{\"id\":\"h\",\"search_placeholder\":\"Search Marketplace\","
                + "\"location\":{\"latitude\":40.1,\"longitude\":-75.2,\"reverse_geocode\":{\"city\":\"Philadelphia\"}},"
                + "\"marketplace_categories\":[{\"__typename\":\"MarketplaceCategory\",\"id\":\"c1\",\"name\":\"Vehicles\"}],"
                + "\"home_units\":{\"edges\":[" + String.join(",", units) + "]}}}},"
                + "\"extensions\":{\"is_final\":true}}";
    }

    /** A unit of the home: its heading, and what's under it. */
    private static String unit(String type, String title, String... items) {
        return "{\"node\":{\"__typename\":\"" + type + "\",\"id\":\"" + title + "\",\"title\":\"" + title
                + "\",\"tracking\":null,\"items\":[" + String.join(",", items) + "]}}";
    }

    /** A product item the way the home's unit lists it, with no node around it and items of its own type inside. */
    private static String product(int id) {
        return "{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\",\"marketplace_listing_title\":\"Lamp "
                + id + "\",\"listing_price\":{\"amount_with_offset\":\"1000\",\"currency\":\"USD\"},"
                + "\"marketplace_listing_seller\":{\"__typename\":\"User\",\"id\":\"u" + id + "\"},"
                + "\"story\":{\"__typename\":\"Story\",\"id\":\"s" + id + "\"},"
                + "\"if_viewer_can_buy\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\"}}";
    }

    /**
     * #643 on the S22, after the prefetch was held back: the home's listings sat in its one unit's
     * own array, so nothing came out ("part 1: 1 listings, no ads"). With the switch on, the
     * product items come out of a unit's array wherever they are, a unit left with nothing goes,
     * and a unit with something else in it stays with that. The categories, the search box and a
     * unit that holds no listing stay as they came, on a pull to refresh too.
     */
    @Test
    public void theHomesListingsComeOutOfItsUnitsAndAnEmptiedUnitGoes() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String seeAll = "{\"__typename\":\"MarketplaceSeeAllButton\",\"id\":\"more\"}";
        String categories = unit("MarketplaceHomeCategoriesUnit", "Shop by category",
                "{\"__typename\":\"MarketplaceCategory\",\"id\":\"c2\",\"name\":\"Free\"}");
        String whole = plainHome(unit("MarketplaceHomeFeedUnit", "Today's picks", product(1), product(2), product(3)),
                categories, unit("MarketplaceHomeFeedUnit", "Near you", product(4), seeAll, product(5)));
        String cleaned = plainHome(categories, unit("MarketplaceHomeFeedUnit", "Near you", seeAll));
        assertEquals(cleaned, MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 5"));
        assertEquals(cleaned, MarketplaceAdFilterForTests.responseWhole(HOME_REFRESH, whole));
        String kept = plainHome(categories);
        assertEquals(kept, MarketplaceAdFilterForTests.responseWhole(HOME, kept));
    }

    /** In pieces, a product item streamed into a unit's array gives way to no data too. */
    @Test
    public void aProductItemStreamedIntoAUnitComesOut() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        String first = plainHome(unit("MarketplaceHomeFeedUnit", "Today's picks", product(1)));
        String second = "{\"label\":\"MarketplacePlainHome$stream$items\",\"path\":[\"viewer\",\"marketplace_home\","
                + "\"home_units\",\"edges\",0,\"node\",\"items\",1],\"data\":" + product(2)
                + ",\"extensions\":{\"is_final\":false}}";
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, first + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, second + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(plainHome() + "\r\n" + NO_DATA + "\r\n", out.toString());
    }

    /**
     * The highlights over the home's feed, as they may come: a row of bare product items under its
     * own heading, and highlight cards, one of them about a listing. Names stand in for what no
     * capture has shown yet.
     */
    private static String highlights(String... items) {
        return "{\"data\":{\"viewer\":{\"marketplace_surface_highlights\":{\"__typename\":\"MarketplaceSurfaceHighlights\","
                + "\"id\":\"sh\",\"title\":\"New for you\",\"highlights\":[" + String.join(",", items) + "],"
                + "\"page_info\":{\"has_next_page\":true}}}},\"extensions\":{\"is_final\":true}}";
    }

    /** A highlight card about [id]'s listing. */
    private static String aboutListing(int id) {
        return "{\"__typename\":\"MarketplaceSurfaceHighlight\",\"id\":\"h" + id + "\",\"title\":\"We thought you'd like this\","
                + "\"listing\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\"}}";
    }

    /** A highlight card about no listing. */
    private static final String SAVED_SEARCH = "{\"__typename\":\"MarketplaceSurfaceHighlight\",\"id\":\"hs\","
            + "\"title\":\"Your saved search has new results\"}";

    /**
     * #643 on the S22, round 2: with the home's unit emptied, six listings still stood over an
     * empty Today's picks, while the highlights' queries (MarketplaceSurfaceHighlightsSurfaceQuery,
     * and MarketplaceSurfaceHighlightsRefetchQuery on a pull to refresh) went unread. With the
     * switch on they lose their listings, bare or carried by a card, whole or in pieces, and keep
     * every other card and their heading.
     */
    @Test
    public void theHighlightsOverTheFeedLoseTheirListings() {
        String whole = highlights(product(1), aboutListing(2), SAVED_SEARCH, product(3));
        String cleaned = "{\"data\":{\"viewer\":{\"marketplace_surface_highlights\":{\"__typename\":\"MarketplaceSurfaceHighlights\","
                + "\"id\":\"sh\",\"title\":\"New for you\",\"highlights\":[" + SAVED_SEARCH + "],"
                + "\"page_info\":{\"has_next_page\":false}}}},\"extensions\":{\"is_final\":true}}";
        for (String query : new String[] {"MarketplaceSurfaceHighlightsSurfaceQuery", "MarketplaceSurfaceHighlightsRefetchQuery"}) {
            assertSame(whole, MarketplaceAdFilterForTests.responseWhole(query, whole));
        }
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertEquals(cleaned, MarketplaceAdFilterForTests.responseWhole("MarketplaceSurfaceHighlightsSurfaceQuery", whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 3"));
        Object request = new Object();
        String piece = MarketplaceAdFilterForTests.responsePiece("MarketplaceSurfaceHighlightsRefetchQuery", whole + "\r\n", request);
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(cleaned + "\r\n", piece);
        String kept = highlights(SAVED_SEARCH);
        assertEquals(kept, MarketplaceAdFilterForTests.responseWhole("MarketplaceSurfaceHighlightsSurfaceQuery", kept));
        assertTrue(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_MarketplaceSurfaceHighlightsSurfaceQuery"));
    }

    /**
     * The feed's themed row (MarketplaceHomeFeedOrganicThemedQuery) said "no listings in it" on the
     * S22 both rounds, since it was read for edges only. Its bare product items come out too, and
     * what isn't a listing stays.
     */
    @Test
    public void aThemedRowsBareListingsComeOut() {
        String more = "{\"__typename\":\"MarketplaceSeeMoreButton\",\"id\":\"m\"}";
        String row = "{\"data\":{\"viewer\":{\"marketplace_themed_feed_unit\":{\"__typename\":\"MarketplaceThemedUnit\","
                + "\"title\":\"Just listed\",\"listings\":[%s]}}},\"extensions\":{\"is_final\":true}}";
        String whole = String.format(row, product(1) + "," + more + "," + product(2));
        String query = "MarketplaceHomeFeedOrganicThemedQuery";
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(query, whole));
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertEquals(String.format(row, more), MarketplaceAdFilterForTests.responseWhole(query, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 2"));
    }

    /**
     * #643 on the S22, round 3: with every home answer emptied, four listings still stood under
     * Today's picks. The one Marketplace answer that reached React Native unread between the
     * emptied home and those tiles was MarketplaceClientCacheInvalidationQuery's, which Facebook
     * sent only with the switch on (the control run never asked for it). With the switch on it
     * loses its listings like the home's own answer, whole or in pieces, keeps what isn't a
     * listing, and is held back when fetched ahead. The log counts its results and says the
     * listings came out, not ads (round 3 read "7 listings, took out 6 ads").
     */
    @Test
    public void theClientCacheCheckLosesItsListingsWhileTheFeedIsHidden() {
        String whole = home(true, heading(), bareItem(1), MarketplaceSearchAdsTest.listing(2), wrapped(3));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(CACHE_CHECK, whole));
        assertFalse(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_" + CACHE_CHECK));
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        assertEquals(home(false, heading()), MarketplaceAdFilterForTests.responseWhole(CACHE_CHECK, whole));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FEED_REMOVED + " 3"));
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("Marketplace ads: " + CACHE_CHECK
                + " answer, part 1: 8 results, took out 3 listings (" + MarketplaceSearchAds.FEED_REMOVED + " 3)."));
        assertFalse(report, report.contains(" ads (" + MarketplaceSearchAds.FEED_REMOVED));
        Object request = new Object();
        String piece = MarketplaceAdFilterForTests.responsePiece(CACHE_CHECK, whole + "\r\n", request);
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(home(false, heading()) + "\r\n", piece);
        String kept = home(true, heading());
        assertEquals(kept, MarketplaceAdFilterForTests.responseWhole(CACHE_CHECK, kept));
        assertTrue(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_" + CACHE_CHECK));
    }

    @Test
    public void offTheHomeAnswersGoOnAsTheyCame() {
        String whole = home(true, MarketplaceSearchAdsTest.listing(1), bareItem(2));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(HOME_REFRESH, whole));
        Object request = new Object();
        String piece = whole + "\r\n";
        assertSame(piece, MarketplaceAdFilterForTests.responsePiece(HOME_REFRESH, piece, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
    }

    /**
     * #643 on the S22: Facebook fetched the home's answer natively before Marketplace opened, and
     * React Native took it from RelayPrefetcher by its key, past the response hooks. With the switch
     * on, a key naming a home query is held back and listed under another name, so Relay finds
     * nothing waiting and fetches the home itself.
     */
    @Test
    public void aHomeFetchedAheadIsHeldBackOnlyWhileTheSwitchIsOn() {
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertSame(HOME_KEY, MarketplaceAdFilter.prefetchedId(HOME_KEY));
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertTrue(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertTrue(MarketplaceAdFilter.holdsPrefetch("_SKIP_QUERY_PARAMS_MarketplaceHomeQuery"));
        assertTrue(MarketplaceAdFilter.holdsPrefetch("MarketplaceHomeFeedQueryRendererQuery__PREFETCHER__1"));
        String listed = MarketplaceAdFilter.prefetchedId(HOME_KEY);
        assertNotEquals(HOME_KEY, listed);
        // Whatever else Facebook fetches ahead still reaches Relay, Marketplace's other queries and
        // keys that name no query included.
        for (String other : new String[] {"_SKIP_QUERY_PARAMS_GemstoneHomeSurfaceQuery", "28943273872040988",
                "_SKIP_QUERY_PARAMS_MarketplaceHomeFeedSeenMutation", "Marketplace", "", null}) {
            assertFalse(other, MarketplaceAdFilter.holdsPrefetch(other));
            assertSame(other, MarketplaceAdFilter.prefetchedId(other));
        }
    }

    @Test
    public void withoutThePatchNothingFetchedAheadIsHeldBack() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        MarketplaceAdFilterForTests.inBuild(Boolean.FALSE);
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertSame(HOME_KEY, MarketplaceAdFilter.prefetchedId(HOME_KEY));
    }

    /** An account id, as Facebook puts it after each saved home key. */
    private static final String ACCOUNT = "100012345678901";

    /**
     * The keys 588 saves Marketplace's home under in React Native's storage (`LX/0BZw;-><init>`). The
     * prefetch copy of the top picks is the one the S22 read six listings from in round 5b (#643).
     */
    private static final String[] SAVED = {
            "marketplace_unified_home_cache_v1_" + ACCOUNT,
            "marketplace_home_top_picks_item_cache_key_" + ACCOUNT,
            "marketplace_home_prefetch_disk_cache_manifest_key_" + ACCOUNT,
            "marketplace_prefetch_home_top_picks_item_cache_key_" + ACCOUNT,
            "marketplace_fnl_home_top_picks_item_cache_key_" + ACCOUNT,
    };

    /**
     * #643 round 5 on the S22: with every home answer emptied, Today's picks still drew six listings
     * within 3 s of a fresh open. Facebook draws them from the home it saved last time in React
     * Native's storage. With the switch on, each saved home key is read as one nothing was saved
     * under, and every other key is read as it came.
     */
    @Test
    public void theSavedHomeIsLeftUnreadOnlyWhileTheSwitchIsOn() {
        for (String key : SAVED) assertSame(key, MarketplaceAdFilter.storedKey(key));
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        for (String key : SAVED) {
            String asked = MarketplaceAdFilter.storedKey(key);
            assertTrue(key, asked != null && !asked.equals(key));
        }
        String line = statusLine();
        assertTrue(line, line != null && line.contains("1 found, 0 missing"));
        for (String other : new String[] {"marketplace_unified_home_cache_v1", "marketplace_search_recents_" + ACCOUNT,
                "marketplace_", "RCTI18nUtil_preferences", "unified_home_cache_v1_" + ACCOUNT, "", null}) {
            assertSame(other, MarketplaceAdFilter.storedKey(other));
        }
    }

    /**
     * #643 round 5b: the home's JavaScript and the gated cache module read the same saved home from
     * Marketplace's own disk cache, each key under "MarketplaceDiskCache:". Those keys are held the
     * same way, and the store's other keys are read as they came.
     */
    @Test
    public void theDiskCachesSavedHomeIsLeftUnreadOnlyWhileTheSwitchIsOn() {
        String store = "MarketplaceDiskCache:";
        for (String key : SAVED) {
            String stored = store + key;
            assertSame(stored, MarketplaceAdFilter.storedKey(stored));
        }
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        for (String key : SAVED) {
            String asked = MarketplaceAdFilter.storedKey(store + key);
            assertTrue(store + key, asked != null && !asked.equals(store + key));
        }
        for (String other : new String[] {store + "marketplace_search_recents_" + ACCOUNT, store,
                store + "marketplace_unified_home_cache_v1", "Other:RCTI18nUtil_preferences",
                store + "unified_home_cache_v1_" + ACCOUNT}) {
            assertSame(other, MarketplaceAdFilter.storedKey(other));
        }
    }

    @Test
    public void withoutThePatchTheSavedHomeIsRead() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        MarketplaceAdFilterForTests.inBuild(Boolean.FALSE);
        for (String key : SAVED) assertSame(key, MarketplaceAdFilter.storedKey(key));
    }
}
