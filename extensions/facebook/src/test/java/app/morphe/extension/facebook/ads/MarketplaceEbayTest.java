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
 * Hide eBay listings in Marketplace (#699): a listing Facebook brings in from eBay, known by eBay's
 * name, the "Partner listing" label, a partner flag or a link to an eBay site, leaves search results,
 * the home feed and the home's own units, whole or streamed. A listing people post on Facebook stays,
 * even one that mentions eBay in its title. The home Facebook saved or fetched ahead is passed over
 * while the switch is on, so the first tiles drawn after a cold start come through the hooks too.
 * Off, paused or without the patch, every answer goes on as it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceEbayTest {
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

    /** A listing person on Facebook sells, nothing of eBay about it. */
    private static final String LOCAL = "\"marketplace_listing_seller\":{\"__typename\":\"User\",\"name\":\"Pat Lee\"}";

    /** eBay as the seller. */
    private static final String SELLER = "\"marketplace_listing_seller\":{\"__typename\":\"MarketplacePartner\",\"name\":\"eBay\"}";

    /** The web's label on eBay's listings. */
    private static final String LABEL = "\"badge\":{\"text\":\"Partner listing\"}";

    /** A partner flag that says true. */
    private static final String FLAG = "\"is_partner_listing\":true";

    /** A link to the listing on eBay, slashes escaped the way JSON may send them. */
    private static final String LINK = "\"external_url\":\"https:\\/\\/www.ebay.com\\/itm\\/1234\"";

    /** A link through Facebook's link shim on to eBay's UK site. */
    private static final String SHIM =
            "\"url\":\"https://l.facebook.com/l.php?u=https%3A%2F%2Fwww.ebay.co.uk%2Fitm%2F99&h=AT0x\"";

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
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.HIDE_MARKETPLACE_FEED.resetToDefault();
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    /** A search result, its listing carrying [extra], one or more JSON members. */
    private static String result(int id, String extra) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_type\":\"POST\",\"story_key\":\""
                + id + "\",\"listing\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id
                + "\",\"marketplace_listing_title\":\"Lamp " + id + "\",\"listing_price\":{\"formatted_amount\":\"$20\"},"
                + extra + ",\"location_text\":{\"text\":\"Venice, FL\"}},\"story\":{\"sponsored_data\":null}},"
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

    /** A product item the way a home unit lists it, bare, carrying [extra]. */
    private static String product(int id, String extra) {
        return "{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\",\"marketplace_listing_title\":\"Lamp "
                + id + "\"," + extra + "}";
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MarketplaceSearchAds.ROUTE + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndAnEbayListingStays() {
        assertEquals(Boolean.FALSE, Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.get());
        String answer = search(result(1, SELLER), result(2, LOCAL));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String home = feed(true, result(1, LINK));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(FEED, home));
        Object request = new Object();
        assertSame(home, MarketplaceAdFilterForTests.responsePiece(FEED, home, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
    }

    /**
     * Each sign of eBay takes its listing out: eBay as the seller, the partner label, the partner
     * flag, a link to eBay and one through the link shim. Listings people post stay, and the list
     * keeps its next page.
     */
    @Test
    public void onEveryEbayListingLeavesSearchResults() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String local = result(1, LOCAL);
        String other = result(7, "\"seller_name\":\"Ebay Hardware Store\"");
        String answer = search(local, result(2, SELLER), result(3, LABEL), result(4, FLAG), result(5, LINK),
                result(6, SHIM), other);
        assertEquals(search(local, other), MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String counters = counterLine();
        assertNotNull(counters);
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FROM_EBAY + " 5"));
    }

    /**
     * What only looks like eBay keeps its listing: eBay in a title, a partner flag that's false, an
     * eBay member that holds nothing, and links to sites that only have ebay in their name.
     */
    @Test
    public void lookalikesStay() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String answer = search(
                result(1, LOCAL).replace("Lamp 1", "Lamp I bought on eBay"),
                result(2, "\"is_partner_listing\":false"),
                result(3, "\"ebay_item_id\":null,\"ebay_url\":\"\""),
                result(4, "\"external_url\":\"https://www.ebay.example.org/x\""),
                result(5, "\"external_url\":\"https://notebay.com/itm/1\""),
                result(6, "\"external_url\":\"https://l.facebook.com/l.php?u=https%3A%2F%2Fshop.example.com&h=A\""));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
    }

    @Test
    public void ebaySitesAreKnownByTheirHost() {
        assertTrue(MarketplaceSearchAds.ebayHost("ebay.com"));
        assertTrue(MarketplaceSearchAds.ebayHost("www.ebay.co.uk"));
        assertTrue(MarketplaceSearchAds.ebayHost("ebay.com.au"));
        assertTrue(MarketplaceSearchAds.ebayHost("i.ebayimg.com"));
        assertTrue(MarketplaceSearchAds.ebayHost("ebay.us"));
        assertFalse(MarketplaceSearchAds.ebayHost("ebay.example.com"));
        assertFalse(MarketplaceSearchAds.ebayHost("notebay.com"));
        assertFalse(MarketplaceSearchAds.ebayHost("ebay"));
        assertTrue(MarketplaceSearchAds.ebayLink("HTTPS://WWW.EBAY.COM:443/itm/1", true));
        assertFalse(MarketplaceSearchAds.ebayLink("https://ebay.com@evil.example.org/", true));
        assertFalse(MarketplaceSearchAds.ebayLink("ftp://ebay.com/x", true));
        assertTrue(MarketplaceSearchAds.ebayLink("https://lm.facebook.com/l.php?h=x&u=https%3A%2F%2Febay.de%2Fitm%2F1", true));
        assertFalse(MarketplaceSearchAds.ebayLink(
                "https://l.facebook.com/l.php?u=https%3A%2F%2Fl.facebook.com%2Fl.php%3Fu%3Dhttps%253A%252F%252Febay.com", true));
    }

    /** Ads and listings that only ship still come out beside them, each counted for its own reason. */
    @Test
    public void adsListingsThatOnlyShipAndEbayListingsComeOutTogether() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        Settings.HIDE_SHIPPED_MARKETPLACE_LISTINGS.save(true);
        String local = result(1, LOCAL + ",\"delivery_types\":[\"IN_PERSON\"]");
        String answer = search(MarketplaceSearchAdsTest.adStory(9), result(2, SELLER),
                result(3, "\"delivery_types\":[\"SHIPPING_OFFSITE\"]"), local);
        assertEquals(search(local), MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplaceSearchAds.REMOVED + " 1"));
        assertTrue(counters, counters.contains(MarketplaceSearchAds.FROM_EBAY + " 1"));
        assertTrue(counters, counters.contains(MarketplaceSearchAds.SHIPS_ONLY + " 1"));
    }

    /** A streamed eBay listing gives way to no data, and the next one moves up into its place. */
    @Test
    public void aStreamedEbayListingGivesWayAndTheNextMovesUp() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String first = search(result(0, LOCAL));
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, first + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(1, result(1, LABEL)) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(2, result(2, LOCAL)) + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(first + "\r\n" + NO_DATA + "\r\n" + streamed(1, result(2, LOCAL)) + "\r\n", out.toString());
    }

    /** The home feed loses only its eBay listings, and keeps its next page. */
    @Test
    public void theHomeFeedLosesOnlyItsEbayListings() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String local = result(2, LOCAL);
        assertEquals(feed(true, local), MarketplaceAdFilterForTests.responseWhole(FEED,
                feed(true, result(1, SELLER), local, result(3, SHIM))));
    }

    /**
     * The home's units list their product items bare. A unit keeps its other listings, and a unit
     * of nothing but eBay's goes, so no heading stands over nothing. A unit is never judged by the
     * listings in it.
     */
    @Test
    public void theHomesUnitsLoseTheirEbayListings() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String kept = product(2, LOCAL);
        String whole = home(unit("Today's picks", product(1, SELLER), kept, product(3, LINK)),
                unit("From eBay", product(4, LABEL), product(5, FLAG)));
        assertEquals(home(unit("Today's picks", kept)), MarketplaceAdFilterForTests.responseWhole(HOME, whole));
        String local = home(unit("Near you", product(6, LOCAL)));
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
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        String asked = MarketplaceAdFilter.storedKey(SAVED_HOME);
        assertTrue(asked, asked != null && !asked.equals(SAVED_HOME));
        assertTrue(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
        assertFalse(HOME_KEY.equals(MarketplaceAdFilter.prefetchedId(HOME_KEY)));
    }

    @Test
    public void pausedOrWithoutThePatchEveryAnswerGoesOnAsItCame() {
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.save(true);
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.save(false);
        String answer = search(result(1, SELLER));
        String home = feed(true, result(1, LINK));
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
