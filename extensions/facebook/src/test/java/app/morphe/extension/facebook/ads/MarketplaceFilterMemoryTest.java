/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Remember Marketplace filters (#805), over requests and addresses with the names and the order a
 * phone's log showed on 591: what's asked for ahead of a search page, the page's address, its next
 * pages, and the searches the page runs again when somebody changes its filters.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceFilterMemoryTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String HEAD = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String NEXT_PAGE = "MarketplaceSearchFeedPaginationQuery";
    private static final String TYPED = "search_typeahead";
    private static final String BADGED = "badged_recent_search";
    /** What a request has for filters when nobody picked any: from the search box, and from a page. */
    private static final String PLAIN = "\"filter_price_upper_bound\":214748364700,\"filter_price_lower_bound\":0";
    private static final String PAGE_PLAIN = "\"is_radius_explicitly_set\":false," + PLAIN
            + ",\"commerce_search_sort_by\":\"BEST_MATCH\",\"commerce_search_and_rp_available\":true,"
            + "\"commerce_search_and_rp_in_stock_v2\":\"\",\"exclude_out_of_radius\":false";
    /** From $10 to $400, cheapest first, new or used like new, at most a week old, sold ones. */
    private static final String PAGE_PICKED = "\"is_radius_explicitly_set\":false,"
            + "\"filter_price_upper_bound\":40000,\"filter_price_lower_bound\":1000,"
            + "\"commerce_search_sort_by\":\"PRICE_ASCEND\","
            + "\"commerce_search_and_rp_condition\":[\"new\",\"used_like_new\"],"
            + "\"commerce_search_and_rp_ctime_days\":\"20818;20817;20816;20815;20814;20813;20812;20811\","
            + "\"commerce_search_and_rp_available\":false,\"commerce_search_and_rp_in_stock_v2\":\"\"";
    private static final String KEPT = "min_price=1000&max_price=40000&sort_by=price_ascend"
            + "&item_condition=new;used_like_new&days_since_listed=7&availability=out of stock";

    @Before
    public void prepare() {
        MarketplaceAdFilterForTests.inBuild(Boolean.TRUE);
        MarketplaceAdFilterForTests.forget();
        MarketplaceFilterMemory.inBuildForTests = Boolean.TRUE;
        MarketplaceFilterMemory.forget();
        Settings.REMEMBER_MARKETPLACE_FILTERS.save(true);
    }

    @After
    public void restore() {
        MarketplaceAdFilterForTests.inBuild(null);
        MarketplaceAdFilterForTests.forget();
        MarketplaceFilterMemory.inBuildForTests = null;
        MarketplaceFilterMemory.forget();
        Settings.REMEMBER_MARKETPLACE_FILTERS.resetToDefault();
        Settings.MARKETPLACE_FILTERS_KEPT.resetToDefault();
        Settings.MARKETPLACE_ADVANCED_SEARCH.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        LogBufferManager.clearLogBuffer();
    }

    private static String body(String words, String surface, String kind, String filters) throws Exception {
        String variables = "{\"count\":10,\"params\":{\"bqf\":{\"callsite\":\"COMMERCE_MKTPLACE_SEARCH\",\"query\":"
                + JSONObject.quote(words) + "},\"browse_request_params\":{" + filters
                + ",\"commerce_enable_local_pickup\":true,\"commerce_enable_shipping\":true},\"custom_request_params\":{"
                + "\"surface\":\"SEARCH\",\"request_type\":\"" + kind + "\",\"referral_surface\":\"" + surface + "\"}},\"scale\":3}";
        return "doc_id=1&variables=" + URLEncoder.encode(variables, "UTF-8") + "&fb_api_req_friendly_name=x";
    }

    /** What goes out for [body], through the request hook. */
    private static String sent(String query, String body) {
        return MarketplaceAdFilterForTests.requestBody(query, body);
    }

    /** The filters a request that went out has, by name. */
    private static JSONObject browse(String sent) throws Exception {
        for (String part : sent.split("&")) {
            if (part.startsWith("variables=")) {
                return new JSONObject(URLDecoder.decode(part.substring(10), "UTF-8")).getJSONObject("params")
                        .getJSONObject("browse_request_params");
            }
        }
        throw new AssertionError(sent);
    }

    private static String address(String words, String surface, String kind) throws Exception {
        return "/marketplace_search?commerce_enable_local_pickup=true&commerce_enable_shipping=true&query="
                + URLEncoder.encode(words, "UTF-8").replace("+", "%20") + "&query_type=" + kind + "&referralSurface=" + surface
                + "&vertical=C2C&hasPreloaded=true&max_price=214748364700&min_price=0&searchBarPlaceholder=Search%20Marketplace";
    }

    /** The parameters of the page React Native opens for [url]. */
    private static Map<String, String> opened(String url) throws Exception {
        Map<String, String> parameters = new LinkedHashMap<>();
        String open = MarketplaceFilterMemory.routeOpened(url);
        for (String part : open.substring(open.indexOf('?') + 1).split("&")) {
            String value = part.substring(part.indexOf('=') + 1);
            assertEquals("twice in " + open, null, parameters.put(part.substring(0, part.indexOf('=')), URLDecoder.decode(value, "UTF-8")));
        }
        return parameters;
    }

    private static void assertOpensWithKept(Map<String, String> page) {
        assertEquals("1000", page.get("min_price"));
        assertEquals("40000", page.get("max_price"));
        assertEquals("price_ascend", page.get("sort_by"));
        assertEquals("new;used_like_new", page.get("item_condition"));
        assertEquals("7", page.get("days_since_listed"));
        assertEquals("out of stock", page.get("availability"));
        assertEquals("preload_cache", page.get("query_type"));
    }

    private static void assertOpensPlain(Map<String, String> page) {
        assertEquals("0", page.get("min_price"));
        assertEquals("214748364700", page.get("max_price"));
        for (String name : new String[] {"sort_by", "item_condition", "days_since_listed", "availability"}) {
            assertFalse(name + " in " + page, page.containsKey(name));
        }
    }

    /** Somebody picks filters on the page for [words], which was opened plain. */
    private static void pickOnAPage(String words) throws Exception {
        MarketplaceFilterMemory.routeOpened(address(words, TYPED, "prefetch_typing"));
        String picks = body(words, "search", "prefetch_typing", PAGE_PICKED);
        assertEquals("the page's own search goes out as it came", picks, sent(NEXT_PAGE, picks));
    }

    @Test
    public void filtersPickedOnOneSearchAreOnInTheNext() throws Exception {
        String first = body("desk lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals("nothing is remembered yet", first, sent(HEAD, first));
        pickOnAPage("desk lamp");
        assertEquals(KEPT, Settings.MARKETPLACE_FILTERS_KEPT.savedValue());

        long today = System.currentTimeMillis() / 86_400_000L;
        JSONObject ahead = browse(sent(HEAD, body("floor lamp", TYPED, "prefetch_typing", PLAIN)));
        assertEquals(1000, ahead.getLong("filter_price_lower_bound"));
        assertEquals(40000, ahead.getLong("filter_price_upper_bound"));
        assertEquals("PRICE_ASCEND", ahead.getString("commerce_search_sort_by"));
        assertEquals("[\"new\",\"used_like_new\"]", ahead.getJSONArray("commerce_search_and_rp_condition").toString());
        String days = ahead.getString("commerce_search_and_rp_ctime_days");
        assertEquals("today and the seven days before it", 8, days.split(";").length);
        assertTrue(days + " on day " + today, days.startsWith(today + ";" + (today - 1) + ";"));
        assertFalse(ahead.getBoolean("commerce_search_and_rp_available"));
        assertEquals("", ahead.getString("commerce_search_and_rp_in_stock_v2"));
        assertTrue("what was there stays", ahead.getBoolean("commerce_enable_shipping"));

        assertOpensWithKept(opened(address("floor lamp", TYPED, "prefetch_typing")));
        JSONObject next = browse(sent(NEXT_PAGE, body("floor lamp", TYPED, "prefetch_typing", PLAIN)));
        assertEquals("the next page has them too", ahead.toString(), next.toString());
    }

    /** The answer a page is handed was asked for before the address, so the address says what that had. */
    @Test
    public void anAddressFollowsWhatItsAnswerWentOutWith() throws Exception {
        sent(HEAD, body("desk lamp", TYPED, "prefetch_typing", PLAIN));
        pickOnAPage("desk lamp");
        assertOpensPlain(opened(address("desk lamp", TYPED, "prefetch_typing")));
        String next = body("desk lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals("the page's next one stays plain too", next, sent(NEXT_PAGE, next));

        assertOpensPlain(opened(address("never asked for", TYPED, "prefetch_typing")));

        sent(HEAD, body("floor lamp", TYPED, "prefetch_typing", PLAIN));
        Settings.REMEMBER_MARKETPLACE_FILTERS.save(false);
        assertOpensWithKept(opened(address("floor lamp", TYPED, "prefetch_typing")));
        String off = body("floor lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals("a new answer with the switch off", off, sent(HEAD, off));
        assertOpensPlain(opened(address("floor lamp", TYPED, "prefetch_typing")));
    }

    /** Off, only a page whose answer already went out with filters opens with them. Every other address and search is Facebook's own. */
    @Test
    public void offOnlyAnAnswerAlreadyAskedForWithFiltersKeepsThem() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save("");
        sent(HEAD, body("chair", TYPED, "prefetch_typing", PLAIN));
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        sent(HEAD, body("lamp", TYPED, "prefetch_typing", PLAIN));
        Settings.REMEMBER_MARKETPLACE_FILTERS.save(false);

        for (String words : new String[] {"chair", "a new search"}) {
            String url = address(words, TYPED, "prefetch_typing");
            assertSame(words, url, MarketplaceFilterMemory.routeOpened(url));
        }
        assertOpensWithKept(opened(address("lamp", TYPED, "prefetch_typing")));
        assertTrue("its next page lost them", browse(sent(NEXT_PAGE, body("lamp", TYPED, "prefetch_typing", PLAIN)))
                .has("commerce_search_sort_by"));

        String again = body("lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals(again, sent(HEAD, again));
        String url = address("lamp", TYPED, "prefetch_typing");
        assertSame("asked again without them", url, MarketplaceFilterMemory.routeOpened(url));
    }

    /** A fast Enter asks right before the address opens, and a tapped suggestion as it's pressed. */
    @Test
    public void eachKindOfRequestAheadOfAnAddressIsKeptApart() throws Exception {
        sent(HEAD, body("lamp", TYPED, "prefetch_typing", PLAIN));
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        assertTrue(browse(sent(HEAD, body("lamp", TYPED, "preload", PLAIN))).has("commerce_search_sort_by"));
        assertOpensWithKept(opened(address("lamp", TYPED, "preload")));
        assertOpensPlain(opened(address("lamp", TYPED, "prefetch_typing")));
        assertOpensWithKept(opened(address("lamp", TYPED, "preload_cache")));

        Settings.MARKETPLACE_FILTERS_KEPT.save("");
        sent(HEAD, body("lamp", TYPED, "preload_onpressin", PLAIN));
        assertOpensPlain(opened(address("lamp", TYPED, "preload_cache")));

        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        sent(HEAD, body("lamp", BADGED, "prefetch_typing", PLAIN));
        assertOpensWithKept(opened(address("lamp", BADGED, "prefetch_typing")));
        assertOpensPlain(opened(address("lamp", TYPED, "prefetch_typing")));
    }

    /**
     * A recent search with new listings since the last time. Its page shows no chip and an empty
     * Filters page whatever its address says, so the results come without the filters too.
     */
    @Test
    public void aRecentSearchWithABadgeOpensAsItCame() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        for (String kind : new String[]{"prefetch_nullstate_recentsearch", "preload_onpressin"}) {
            String asked = body("lamp", BADGED, kind, PLAIN);
            assertEquals(asked, sent(HEAD, asked));
            assertOpensPlain(opened(address("lamp", BADGED, kind)));
            assertOpensPlain(opened(address("lamp", BADGED, "preload_cache")));
            String next = body("lamp", BADGED, kind, PLAIN);
            assertEquals(next, sent(NEXT_PAGE, next));
        }
        assertEquals(KEPT, Settings.MARKETPLACE_FILTERS_KEPT.savedValue());
        // The same words typed still get them, and so does a recent search without a badge.
        assertTrue(browse(sent(HEAD, body("lamp", TYPED, "preload", PLAIN))).has("commerce_search_sort_by"));
        assertTrue(browse(sent(HEAD, body("rug", TYPED, "prefetch_nullstate_recentsearch", PLAIN)))
                .has("commerce_search_sort_by"));
    }

    /**
     * A page Android rebuilds after it closed Facebook asks for its results by itself, with the kind
     * its address has and no address opening again. Filled in, it would filter with no chip to show it.
     */
    @Test
    public void aRebuiltPagesOwnSearchGoesOutAsItCame() throws Exception {
        sent(HEAD, body("lamp", TYPED, "prefetch_typing", PLAIN));
        String kind = opened(address("lamp", TYPED, "prefetch_typing")).get("query_type");
        assertEquals("preload_cache", kind);
        MarketplaceFilterMemory.forget();
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        for (String query : new String[] {HEAD, NEXT_PAGE}) {
            String own = body("lamp", TYPED, kind, PLAIN);
            assertEquals(query, own, sent(query, own));
        }
        String picked = body("lamp", TYPED, kind, PAGE_PICKED);
        assertEquals("one that was opened with filters", picked, sent(HEAD, picked));
        String cleared = body("lamp", "search", kind, PAGE_PLAIN);
        assertEquals(cleared, sent(NEXT_PAGE, cleared));
        assertEquals("cleared on that page", "", Settings.MARKETPLACE_FILTERS_KEPT.savedValue());
    }

    @Test
    public void clearingThemOnAPageForgetsThem() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        String plain = body("lamp", "search", "prefetch_typing", PAGE_PLAIN);
        sent(NEXT_PAGE, plain);
        assertEquals("a page that never said what it shows", KEPT, Settings.MARKETPLACE_FILTERS_KEPT.savedValue());

        opened(address("lamp", TYPED, "prefetch_typing"));
        sent(NEXT_PAGE, plain);
        assertEquals("a page without filters searched again", KEPT, Settings.MARKETPLACE_FILTERS_KEPT.savedValue());

        sent(HEAD, body("shade", TYPED, "prefetch_typing", PLAIN));
        opened(address("shade", TYPED, "prefetch_typing"));
        assertEquals("Reset all goes out as it came", plain, sent(NEXT_PAGE, plain));
        assertEquals("", Settings.MARKETPLACE_FILTERS_KEPT.savedValue());
        String next = body("bulb", TYPED, "prefetch_typing", PLAIN);
        assertEquals("the next search is plain", next, sent(HEAD, next));
    }

    @Test
    public void onlyPartOfThemPickedIsAllThatComesBack() throws Exception {
        opened(address("lamp", TYPED, "prefetch_typing"));
        sent(NEXT_PAGE, body("lamp", "search", "prefetch_typing", PAGE_PLAIN.replace("214748364700", "4000")));
        assertEquals("max_price=4000", Settings.MARKETPLACE_FILTERS_KEPT.savedValue());
        JSONObject ahead = browse(sent(HEAD, body("shade", TYPED, "prefetch_ta_suggestion", PLAIN)));
        assertEquals(4000, ahead.getLong("filter_price_upper_bound"));
        assertEquals(0, ahead.getLong("filter_price_lower_bound"));
        assertEquals("only what was there: " + ahead, 4, ahead.length());
        Map<String, String> page = opened("fb:/" + address("shade", TYPED, "prefetch_ta_suggestion"));
        assertEquals("4000", page.get("max_price"));
        assertEquals("0", page.get("min_price"));
        assertFalse(page.containsKey("sort_by"));
    }

    @Test
    public void searchesFromElsewhereAndFilteredOnesAreLeftAlone() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        for (String[] other : new String[][] {{"category_menu", "preload"}, {"SEARCH", "prefetch_typing"}, {TYPED, "normal"}}) {
            String asked = body("lamp", other[0], other[1], PLAIN);
            assertEquals(asked, sent(HEAD, asked));
            String url = address("lamp", other[0], other[1]);
            assertSame(url, MarketplaceFilterMemory.routeOpened(url));
        }
        String filtered = body("lamp", TYPED, "preload", PLAIN.replace(":0", ":500"));
        assertEquals("a saved search with its own price", filtered, sent(HEAD, filtered));
        String url = address("lamp", TYPED, "preload").replace("min_price=0", "min_price=500");
        assertSame(url, MarketplaceFilterMemory.routeOpened(url));
        for (String page : new String[] {null, "", "/", "/marketplace_item?listing_id=1", "/marketplace_search",
                "/marketplace_search_settings?query=lamp&referralSurface=search_typeahead&query_type=preload",
                "https://m.facebook.com/marketplace_search?query=lamp"}) {
            assertSame(page, MarketplaceFilterMemory.routeOpened(page));
        }
        String typeahead = body("lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals("not a query of results", typeahead, sent("MarketplaceSearchTypeaheadQuery", typeahead));
    }

    @Test
    public void nothingChangesWithTheSwitchOffOrTheAddressesNotHooked() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        String asked = body("lamp", TYPED, "prefetch_typing", PLAIN);
        String url = address("lamp", TYPED, "prefetch_typing");
        assertFalse("starts off", Settings.REMEMBER_MARKETPLACE_FILTERS.defaultValue);
        Settings.REMEMBER_MARKETPLACE_FILTERS.save(false);
        assertEquals(asked, sent(HEAD, asked));
        assertSame(url, MarketplaceFilterMemory.routeOpened(url));
        sent(NEXT_PAGE, body("lamp", "search", "prefetch_typing", PAGE_PICKED.replace("40000", "90000")));
        assertEquals("nothing is learned either", KEPT, Settings.MARKETPLACE_FILTERS_KEPT.savedValue());

        Settings.REMEMBER_MARKETPLACE_FILTERS.save(true);
        MarketplaceFilterMemory.inBuildForTests = null;
        assertEquals("a build whose addresses don't come here", asked, sent(HEAD, asked));
        assertSame(url, MarketplaceFilterMemory.routeOpened(url));
    }

    @Test
    public void whatCantBeReadGoesOutAsItCame() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save(KEPT);
        for (String broken : new String[] {"doc_id=1", "doc_id=1&variables=%zz", "variables=%7B%22params%22%3A",
                "variables=%5B1%5D", "variables=%7B%22params%22%3A%7B%22browse_request_params%22%3A1%7D%7D"}) {
            assertEquals(broken, sent(HEAD, broken));
        }
        String url = "/marketplace_search?query=%zz&referralSurface=search_typeahead&query_type=preload";
        assertSame(url, MarketplaceFilterMemory.routeOpened(url));
    }

    /** The setting is a file on the phone, so a value of the wrong shape never reaches a request or an address. */
    @Test
    public void onlyValuesOfFacebooksShapeArePutBack() throws Exception {
        Settings.MARKETPLACE_FILTERS_KEPT.save("min_price=1\",\"x\":2&max_price=-1&sort_by=Price Ascend&item_condition=new;"
                + "&days_since_listed=9999&availability=yes&query=other&&=");
        String asked = body("lamp", TYPED, "prefetch_typing", PLAIN);
        assertEquals(asked, sent(HEAD, asked));
        assertOpensPlain(opened(address("lamp", TYPED, "prefetch_typing")));
    }

    /** The search's own rules are taken out after its text is read, since the address has it as typed. */
    @Test
    public void aSearchWithRulesInItKeepsItsFilters() throws Exception {
        Settings.MARKETPLACE_ADVANCED_SEARCH.save(true);
        Settings.MARKETPLACE_FILTERS_KEPT.save("max_price=4000");
        String words = "lamp -\"floor lamp\" & 50% off";
        assertEquals(4000, browse(sent(HEAD, body(words, TYPED, "prefetch_typing", PLAIN))).getLong("filter_price_upper_bound"));
        assertEquals("4000", opened(address(words, TYPED, "prefetch_typing")).get("max_price"));
    }

    @Test
    public void theLogNamesTheFiltersAndNoValue() throws Exception {
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        pickOnAPage("plum sofa");
        sent(HEAD, body("plum bed", TYPED, "prefetch_typing", PLAIN));
        opened(address("plum bed", TYPED, "prefetch_typing"));
        String log = LogBufferManager.buildExportText();
        String names = "min_price,max_price,sort_by,item_condition,days_since_listed,availability";
        assertTrue(log, log.contains(MarketplaceFilterMemory.PREFIX + NEXT_PAGE + " changed what's remembered to " + names));
        assertTrue(log, log.contains(MarketplaceFilterMemory.PREFIX + HEAD + " went out with " + names));
        assertTrue(log, log.contains(MarketplaceFilterMemory.PREFIX + "opened a search with " + names));
        for (String line : log.split("\n")) {
            if (!line.contains(MarketplaceFilterMemory.PREFIX)) continue;
            for (String text : new String[] {"plum", "1000", "40000", "price_ascend", "like_new"}) {
                assertFalse(text + " is in " + line, line.contains(text));
            }
        }
    }
}
