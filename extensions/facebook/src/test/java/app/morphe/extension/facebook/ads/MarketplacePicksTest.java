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

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide made-up prices, Hide free listings and Hide listings with your words, all under Marketplace: a
 * listing leaves search results, the home feed and the home's own units by its price or its title.
 * The answers are shaped as Facebook sent them to the S22 (590, 2026-12-22): a tile's
 * {@code listing_price} is {@code {amount_with_offset, currency}}, both strings. A search that asks for
 * free things keeps them. Off, paused or without the patch, every answer goes on as it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplacePicksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String HEAD = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String FEED = "MarketplaceHomeFeedQueryRendererQuery";
    private static final String HOME = "MarketplacePlainHomeAppQuery";
    private static final String HOME_KEY = "_SKIP_QUERY_PARAMS_MarketplacePlainHomeAppQuery";
    private static final String SAVED_HOME = "marketplace_unified_home_cache_v1_100012345678901";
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
        Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.resetToDefault();
        Settings.HIDE_FREE_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.MARKETPLACE_WORDS.resetToDefault();
        Settings.HIDDEN_WORDS.resetToDefault();
        Settings.KEPT_WORDS.resetToDefault();
        Settings.HIDE_POSTS_WITH_WORDS.resetToDefault();
        Settings.HIDE_EBAY_MARKETPLACE_LISTINGS.resetToDefault();
        Settings.HIDE_MARKETPLACE_FEED.resetToDefault();
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    private static String listing(int id, String title, String amount, String currency) {
        return "{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\",\"marketplace_listing_title\":\""
                + title + "\",\"listing_price\":{\"amount_with_offset\":\"" + amount + "\",\"currency\":\"" + currency
                + "\"},\"is_listing_within_user_radius\":true}";
    }

    /** A search result or a tile of the home feed. */
    private static String result(int id, String title, String amount) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_key\":\"" + id
                + "\",\"listing\":" + listing(id, title, amount, "USD") + "},\"cursor\":\"c" + id + "\"}";
    }

    private static String search(String... edges) {
        return "{\"data\":{\"marketplace_search\":{\"feed_units\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":true}},\"__typename\":\"MarketplaceSearch\"}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    private static String streamed(int index, String edge) {
        return "{\"label\":\"MarketplaceSearchFeed$stream$edges\",\"path\":[\"marketplace_search\",\"feed_units\",\"edges\","
                + index + "],\"data\":" + edge + ",\"extensions\":{\"is_final\":false}}";
    }

    private static String feed(String... edges) {
        return "{\"data\":{\"viewer\":{\"marketplace_feed_stories\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":true}}}},\"extensions\":{\"is_final\":false}}";
    }

    /** The home's own answer with its picks, one node listing several product items bare. */
    private static String home(String... items) {
        return "{\"data\":{\"viewer\":{\"marketplace_top_picks\":{\"edges\":[{\"node\":{\"__typename\":\"MarketplaceTopPicks\","
                + "\"id\":\"p\",\"marketplace_listings\":[" + String.join(",", items) + "]}}]}}},"
                + "\"extensions\":{\"is_final\":true}}";
    }

    private static String asks(String variables) {
        try {
            return "doc_id=5&variables=" + URLEncoder.encode(variables, "UTF-8") + "&server_timestamps=true";
        } catch (UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MarketplaceSearchAds.ROUTE + ":")) return line;
        }
        return null;
    }

    private static void prices(MarketplacePrices.Kind kind, String currency, String... amounts) {
        for (String amount : amounts) {
            assertEquals(amount + " " + currency, kind, MarketplacePrices.kind(amount, currency));
        }
    }

    @Test
    public void theyStartOffAndEveryListingStays() {
        assertEquals(Boolean.FALSE, Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.get());
        assertEquals(Boolean.FALSE, Settings.HIDE_FREE_MARKETPLACE_LISTINGS.get());
        assertEquals(Boolean.FALSE, Settings.MARKETPLACE_WORDS.get());
        Settings.HIDDEN_WORDS.save("lamp");
        String answer = search(result(1, "Lamp", "100"), result(2, "Lamp", "0"));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        String home = feed(result(1, "Lamp", "123400"));
        assertSame(home, MarketplaceAdFilterForTests.responseWhole(FEED, home));
        assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
    }

    @Test
    public void onlyNumbersNobodyAsksForAreMadeUp() {
        prices(MarketplacePrices.Kind.STAND_IN, "USD", "100", "12300", "123400", "1234500", "123456700", "11100",
                "111100", "1111100", "99999900", "999999900");
        prices(MarketplacePrices.Kind.REAL, "USD", "1000", "1100", "1200", "2000", "12000", "12500", "99900", "999900",
                "9999900", "123", "1234", "22200", "432100", "124", "2500000");
        prices(MarketplacePrices.Kind.FREE, "USD", "0", "00", "000");
        prices(MarketplacePrices.Kind.REAL, "USD", "", "-100", "1.00", "1,234", "FREE", "1234567890123456789");
    }

    /** Yen and won have no smaller unit, so 1234 is the whole price and 100 is a hundred yen. */
    @Test
    public void aPriceIsReadInItsOwnCurrency() {
        prices(MarketplacePrices.Kind.STAND_IN, "JPY", "1", "123", "1234", "1111", "99999999");
        prices(MarketplacePrices.Kind.REAL, "JPY", "100", "12300", "999999");
        prices(MarketplacePrices.Kind.STAND_IN, "krw", "12345");
        prices(MarketplacePrices.Kind.STAND_IN, "TND", "1000", "123000");
        prices(MarketplacePrices.Kind.REAL, "TND", "100", "12300");
        prices(MarketplacePrices.Kind.STAND_IN, "EUR", "100");
    }

    @Test
    public void onMadeUpPricesLeaveSearchResultsAndFreeOnesStay() {
        Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(true);
        String real = result(1, "Lamp", "2000");
        String free = result(4, "Couch", "0");
        assertEquals(search(real, free), MarketplaceAdFilterForTests.responseWhole(HEAD,
                search(real, result(2, "Truck", "100"), result(3, "Boat", "123400"), free)));
        String counters = counterLine();
        assertNotNull(counters);
        assertTrue(counters, counters.contains(MarketplacePicks.STAND_IN_PRICE + " 2"));
    }

    /** A price without its amount or its currency says nothing, nor does a listing without one. */
    @Test
    public void aListingWhosePriceIsntThereStays() {
        Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(true);
        Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(true);
        String answer = search(
                result(1, "Lamp", "100").replace("\"currency\":\"USD\"", "\"formatted_amount\":\"$1\""),
                result(2, "Lamp", "0").replace("\"amount_with_offset\":\"0\",", ""),
                result(3, "Lamp", "0").replace("\"amount_with_offset\":\"0\"", "\"amount_with_offset\":null"),
                result(4, "Lamp", "0").replace("\"listing_price\":{\"amount_with_offset\":\"0\",\"currency\":\"USD\"}",
                        "\"listing_price\":null"));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
    }

    @Test
    public void onFreeListingsLeaveTheHomeAndSearches() {
        Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(true);
        String sold = result(1, "Lamp", "2000");
        String dollar = result(3, "Truck", "100");
        assertEquals(feed(sold, dollar), MarketplaceAdFilterForTests.responseWhole(FEED,
                feed(sold, result(2, "Couch", "0"), dollar)));
        String kept = listing(1, "Lamp", "2000", "USD");
        assertEquals(home(kept), MarketplaceAdFilterForTests.responseWhole(HOME,
                home(kept, listing(2, "Couch", "0", "USD"))));
        MarketplaceAdFilterForTests.requestBody(HEAD, asks("{\"count\":8,\"params\":{\"bqf\":{\"query\":\"couch\"}}}"));
        assertEquals(search(sold), MarketplaceAdFilterForTests.responseWhole(HEAD, search(result(2, "Couch", "0"), sold)));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplacePicks.FREE + " 3"));
    }

    /**
     * A search for free things shows them with the switch on, and the next one that doesn't ask loses
     * them again. The home feed loses its free listings either way.
     */
    @Test
    public void aSearchThatAsksForFreeThingsKeepsThem() {
        Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(true);
        String answer = search(result(1, "Couch", "0"), result(2, "Lamp", "2000"));
        String[] asking = {
                "{\"params\":{\"bqf\":{\"query\":\"free couch\"}}}",
                "{\"params\":{\"bqf\":{\"query\":\"canapé gratuit\"}}}",
                "{\"params\":{\"bqf\":{\"query\":\"\"},\"browse_request_params\":{\"filter_price_upper_bound\":0}}}",
                "{\"maxPrice\":\"0\",\"query\":\"couch\"}",
                "{\"query\":\"\",\"seo_url\":\"free\"}",
                "{\"query\":\"\",\"category_url\":\"\\/marketplace\\/category\\/free\"}",
                "not json",
        };
        for (String variables : asking) {
            MarketplaceAdFilterForTests.requestBody(HEAD, asks(variables));
            assertSame(variables, answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
            assertEquals(variables, feed(result(2, "Lamp", "2000")), MarketplaceAdFilterForTests.responseWhole(FEED,
                    feed(result(1, "Couch", "0"), result(2, "Lamp", "2000"))));
        }
        String[] others = {
                "{\"params\":{\"bqf\":{\"query\":\"couch\"},\"browse_request_params\":{\"filter_price_lower_bound\":0,"
                        + "\"filter_price_upper_bound\":5000}}}",
                "{\"query\":\"freezer\",\"seo_url\":null}",
                "{\"query\":\"\",\"seo_url\":\"vehicles\",\"minPrice\":0,\"maxPrice\":null}",
        };
        for (String variables : others) {
            MarketplaceAdFilterForTests.requestBody(HEAD, asks(asking[0]));
            MarketplaceAdFilterForTests.requestBody(HEAD, asks(variables));
            assertEquals(variables, search(result(2, "Lamp", "2000")),
                    MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        }
    }

    @Test
    public void freeIsKnownInEveryLanguageTheSettingsSpeak() {
        for (String text : new String[]{"free", "Free stuff", "couch FREE", "sofa gratis", "meuble gratuit", "sofá grátis",
                "zu verschenken", "ücretsiz koltuk", "диван бесплатно", "диван безплатно", "أريكة مجانا", "무료나눔",
                "ของฟรี", "ghế miễn phí", "免费沙发", "免費沙發"}) {
            assertTrue(text, MarketplacePrices.saysFree(text));
        }
        for (String text : new String[]{"", "couch", "freezer", "freedom", "smoke-free home", "gratitude"}) {
            assertFalse(text, MarketplacePrices.saysFree(text));
        }
    }

    /** The log names the members that settled it and what kind of value they hold, never what was searched. */
    @Test
    public void whatASearchAsksForIsLoggedWithoutItsWords() {
        String said = MarketplacePrices.searched("{\"query\":\"red couch\",\"maxPrice\":45000,\"seo_url\":\"vehicles\"}", true);
        assertEquals("it doesn't ask for free listings (maxprice=a price, seo_url=something)", said);
        assertFalse(MarketplacePrices.freeAsked());
        assertEquals("it asks for free listings (seo_url=free)",
                MarketplacePrices.searched("{\"query\":\"\",\"seo_url\":\"free\"}", true));
        // The queries beside a page of results, its filters and suggestions, don't unsay it.
        MarketplacePrices.searched("{\"query\":\"\"}", false);
        assertTrue(MarketplacePrices.freeAsked());
    }

    @Test
    public void onListingsWithYourWordsInTheirTitleLeave() {
        Settings.MARKETPLACE_WORDS.save(true);
        Settings.HIDDEN_WORDS.save("replica\nbroken");
        Settings.KEPT_WORDS.save("vintage");
        String kept = result(1, "Desk lamp", "2000");
        String saved = result(4, "Vintage clock, broken", "4000");
        assertEquals(search(kept, saved), MarketplaceAdFilterForTests.responseWhole(HEAD,
                search(kept, result(2, "Replica watch", "9000"), result(3, "Broken phone", "3000"), saved)));
        String counters = counterLine();
        assertTrue(counters, counters.contains(MarketplacePicks.WORDS + " 2"));
        String item = listing(1, "Desk lamp", "2000", "USD");
        assertEquals(home(item), MarketplaceAdFilterForTests.responseWhole(HOME,
                home(listing(2, "Broken phone", "3000", "USD"), item)));
    }

    /** With no words to hide the switch does nothing, the saved home included. */
    @Test
    public void withoutWordsTheSwitchDoesNothing() {
        Settings.MARKETPLACE_WORDS.save(true);
        Settings.HIDDEN_WORDS.save(" \n");
        String answer = search(result(1, "Desk lamp", "2000"));
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertSame(SAVED_HOME, MarketplaceAdFilter.storedKey(SAVED_HOME));
    }

    @Test
    public void aStreamedListingGivesWayAndTheNextMovesUp() {
        Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(true);
        String first = search(result(0, "Lamp", "2000"));
        Object request = new Object();
        StringBuilder out = new StringBuilder();
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, first + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(1, result(1, "Truck", "100")) + "\r\n", request));
        out.append(MarketplaceAdFilterForTests.responsePiece(HEAD, streamed(2, result(2, "Chair", "1500")) + "\r\n", request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(first + "\r\n" + NO_DATA + "\r\n" + streamed(1, result(2, "Chair", "1500")) + "\r\n", out.toString());
    }

    /** Each switch alone passes the saved and prefetched home over, so the first tiles are read too. */
    @Test
    public void theSavedHomeIsPassedOverWhileOneIsOn() {
        Settings.HIDDEN_WORDS.save("replica");
        Runnable[] on = {
                () -> Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(true),
                () -> Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(true),
                () -> Settings.MARKETPLACE_WORDS.save(true),
        };
        for (Runnable each : on) {
            assertFalse(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
            each.run();
            assertTrue(MarketplaceAdFilter.holdsPrefetch(HOME_KEY));
            assertFalse(SAVED_HOME.equals(MarketplaceAdFilter.storedKey(SAVED_HOME)));
            Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(false);
            Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(false);
            Settings.MARKETPLACE_WORDS.save(false);
        }
    }

    @Test
    public void pausedOrWithoutThePatchEveryAnswerGoesOnAsItCame() {
        Settings.HIDE_SPONSORED_MARKETPLACE_LISTINGS.save(false);
        Settings.HIDE_MADE_UP_MARKETPLACE_PRICES.save(true);
        Settings.HIDE_FREE_MARKETPLACE_LISTINGS.save(true);
        Settings.MARKETPLACE_WORDS.save(true);
        Settings.HIDDEN_WORDS.save("lamp");
        String answer = search(result(1, "Lamp", "100"), result(2, "Couch", "0"));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertSame(SAVED_HOME, MarketplaceAdFilter.storedKey(SAVED_HOME));
        PauseForTests.resume();
        MarketplaceAdFilterForTests.inBuild(Boolean.FALSE);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
    }
}
