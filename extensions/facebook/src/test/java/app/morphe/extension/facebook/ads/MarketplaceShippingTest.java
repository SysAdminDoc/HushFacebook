/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide listings that only ship (D#31): a listing whose delivery types are all shipping, the one
 * Marketplace shows "Ships for" under the price of, leaves search results, the home feed and the
 * home's own units, whole or streamed. A listing that also offers pickup or a meetup stays, as does
 * one that names no delivery type. The home Facebook saved or fetched ahead is passed over while
 * the switch is on, so the first tiles drawn after a cold start come through the hooks too. Off,
 * paused or without the patch, every answer goes on as it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceShippingTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String HEAD = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String FEED = "MarketplaceHomeFeedQueryRendererQuery";
    private static final String HOME = "MarketplacePlainHomeAppQuery";
    private static final String SEARCH_EDGES = "\"marketplace_search\",\"feed_units\",\"edges\"";

    /** What takes a streamed listing's place: no data, and the listing's own extensions. */
    private static final String NO_DATA = "{\"data\":null,\"extensions\":{\"is_final\":false}}";

    /** The key 588's RelayPrefetcher keeps the home's answer under, fetched ahead. */
    private static final String HOME_KEY = "_SKIP_QUERY_PARAMS_MarketplacePlainHomeAppQuery";

    /** A key Facebook saves the home under in React Native's storage. */
    private static final String SAVED_HOME = "marketplace_unified_home_cache_v1_100012345678901";

    private static final String PICKUP = "IN_PERSON";
    private static final String ONSITE = "SHIPPING_ONSITE";
    private static final String OFFSITE = "SHIPPING_OFFSITE";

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
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.HIDE_MARKETPLACE_FEED.resetToDefault();
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    /** Facebook's delivery types, as the JSON list a listing carries. */
    private static String types(String... types) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < types.length; i++) {
            if (i > 0) out.append(',');
            out.append('"').append(types[i]).append('"');
        }
        return out.append(']').toString();
    }

    /** A search result, its listing carrying [delivery] as its delivery types, or none when null. */
    private static String result(int id, String delivery) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_type\":\"POST\",\"story_key\":\""
                + id + "\",\"listing\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id
                + "\",\"marketplace_listing_title\":\"Lamp " + id + "\",\"listing_price\":{\"formatted_amount\":\"$20\"},"
                + (delivery == null ? "" : "\"delivery_types\":" + delivery + ",")
                + "\"location_text\":{\"text\":\"Venice, FL\"}},\"story\":{\"sponsored_data\":null}},"
                + "\"cursor\":\"c" + id + "\",\"__typename\":\"MarketplaceSearchFeedStoriesEdge\"}";
    }

    /** The first payload of a search answer, holding [edges]. */
    private static String search(String... edges) {
        return "{\"data\":{\"marketplace_search\":{\"feed_units\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":true}},\"__typename\":\"MarketplaceSearch\"}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    /** A search result Relay streams on its own, at [index] of the list. */
    private static String streamed(int index, String edge) {
        return "{\"label\":\"MarketplaceSearchFeed$stream$edges\",\"path\":[" + SEARCH_EDGES + "," + index + "],\"data\":"
                + edge + ",\"extensions\":{\"is_final\":false}}";
    }

    /** The home feed's first payload, holding [edges], saying whether there's a next page. */
    private static String feed(boolean next, String... edges) {
        return "{\"data\":{\"viewer\":{\"marketplace_feed_stories\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":" + next + "}}}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    /** The home's own answer, a list of units beside its categories (#643's shape). */
    private static String home(String... units) {
        return "{\"data\":{\"viewer\":{\"marketplace_home\":{\"id\":\"h\","
                + "\"marketplace_categories\":[{\"__typename\":\"MarketplaceCategory\",\"id\":\"c1\",\"name\":\"Vehicles\"}],"
                + "\"home_units\":{\"edges\":[" + String.join(",", units) + "]}}}},"
                + "\"extensions\":{\"is_final\":true}}";
    }

    /** A unit of the home: its heading, and the product items under it. */
    private static String unit(String title, String... items) {
        return "{\"node\":{\"__typename\":\"MarketplaceHomeFeedUnit\",\"id\":\"" + title + "\",\"title\":\"" + title
                + "\",\"items\":[" + String.join(",", items) + "]}}";
    }

    /** A product item the way a home unit lists it, bare, carrying [delivery] as its delivery types. */
    private static String product(int id, String delivery) {
        return "{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\",\"marketplace_listing_title\":\"Lamp "
                + id + "\",\"delivery_types\":" + delivery + ","
                + "\"marketplace_listing_seller\":{\"__typename\":\"User\",\"id\":\"u" + id + "\"}}";
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MarketplaceSearchAds.ROUTE + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndAListingThatOnlyShipsStays() {
        assertEquals(Boolean.FALSE, Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.get());
        String answer = search(result(1, types(ONSITE)), result(2, types(PICKUP)));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String home = feed(true, result(1, types(ONSITE)));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(FEED, home));
        Object request = new Object();
        assertSame(home, MarketplaceAdFilterForTests.responsePiece(FEED, home, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
    }

    /**
     * Only a listing whose every delivery type is shipping comes out, onsite and offsite alike. One
     * that also offers pickup stays, and so does one with no delivery types, an empty list or a
     * type that isn't a string. The list keeps its next page.
     */
    @Test
    public void onOnlyTheListingsThatOnlyShipLeaveSearchResults() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String pickup = result(1, types(PICKUP));
        String both = result(4, types(PICKUP, ONSITE));
        String none = result(5, null);
        String empty = result(6, "[]");
        String odd = result(7, "[null]");
        String answer = search(pickup, result(2, types(ONSITE)), result(3, types(OFFSITE, ONSITE)), both, none, empty, odd);
        assertEquals(search(pickup, both, none, empty, odd), MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String counters = counterLine();
        assertNotNull(counters);
        assertTrue(counters, counters.contains(MarketplaceSearchAds.SHIPS_ONLY + " 2"));
    }

    /** The rule reads the delivery types only: a "Ships for" price in a listing's text is never parsed. */
    @Test
    public void aShippingPriceInTheTextDecidesNothing() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String local = result(1, types(PICKUP)).replace("Lamp 1", "Ships for $5.99 + taxes");
        String answer = search(local);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
    }

    /** Ads still come out beside it, and each is counted for its own reason. */
    @Test
    public void adsAndListingsThatOnlyShipComeOutTogether() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String pickup = result(1, types(PICKUP));
        String answer = search(MarketplaceSearchAdsTest.adStory(9), result(2, types(ONSITE)), pickup);
        assertEquals(search(pickup), MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.REMOVED + " 1"));
        assertTrue(counters, counters.contains(MarketplaceSearchAds.SHIPS_ONLY + " 1"));
    }

    /** A streamed listing that only ships gives way to no data, and the next one moves up into its place. */
    @Test
    public void aStreamedListingThatOnlyShipsGivesWayAndTheNextMovesUp() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String first = search(result(0, types(PICKUP)));
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, first + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(1, result(1, types(ONSITE))) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(2, result(2, types(PICKUP))) + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(first + "\r\n" + NO_DATA + "\r\n" + streamed(1, result(2, types(PICKUP))) + "\r\n", out.toString());
    }

    /** The home feed loses only its listings that only ship, and keeps its next page. */
    @Test
    public void theHomeFeedLosesOnlyItsListingsThatOnlyShip() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String pickup = result(2, types(PICKUP));
        assertEquals(feed(true, pickup), MarketplaceAdFilterForTests.responseWhole(FEED,
                feed(true, result(1, types(ONSITE)), pickup, result(3, types(OFFSITE)))));
    }

    /**
     * The home's units list their product items bare. A unit keeps its other listings, and a unit
     * whose every listing only ships goes, so no heading stands over nothing.
     */
    @Test
    public void theHomesUnitsLoseTheirListingsThatOnlyShip() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String kept = product(2, types(PICKUP, OFFSITE));
        String whole = home(unit("Today's picks", product(1, types(ONSITE)), kept, product(3, types(OFFSITE))),
                unit("Shipped to you", product(4, types(ONSITE)), product(5, types(ONSITE))));
        assertEquals(home(unit("Today's picks", kept)), MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        String local = home(unit("Near you", product(6, types(PICKUP))));
        assertEquals(local, MarketplaceAdFilterForTests.responseWhole(HOME, local));
    }

    /**
     * Facebook draws Today's picks within 3 s of a cold start from the home it saved or fetched
     * ahead, which never passes the response hooks (#643). With the switch on, both are passed over,
     * so those tiles come from an answer the hooks read.
     */
    @Test
    public void theSavedAndPrefetchedHomeArePassedOverOnlyWhileOn() {
        assertSame(SAVED_HOME, MarketplaceAdFilter.storedKey(SAVED_HOME));
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertSame(HOME_KEY, MarketplaceAdFilter.prefetchedId(HOME_KEY));
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String asked = MarketplaceAdFilter.storedKey(SAVED_HOME);
        assertTrue(asked, asked != null && !asked.equals(SAVED_HOME));
        assertTrue(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertFalse(HOME_KEY.equals(MarketplaceAdFilter.prefetchedId(HOME_KEY)));
    }

    /** With the feed hidden as well, the feed's own rule wins: every listing goes, and its next page. */
    @Test
    public void withTheFeedHiddenEveryFeedListingStillGoes() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        assertEquals(feed(false), MarketplaceAdFilterForTests.responseWhole(FEED,
                feed(true, result(1, types(ONSITE)), result(2, types(PICKUP)))));
    }

    @Test
    public void pausedOrWithoutThePatchEveryAnswerGoesOnAsItCame() {
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.save(false);
        String answer = search(result(1, types(ONSITE)));
        String home = feed(true, result(1, types(ONSITE)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(FEED, home));
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertSame(SAVED_HOME, MarketplaceAdFilter.storedKey(SAVED_HOME));
        PauseForTests.resume();
        MarketplaceAdFilterForTests.inBuild(Boolean.FALSE);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(FEED, home));
    }
}
