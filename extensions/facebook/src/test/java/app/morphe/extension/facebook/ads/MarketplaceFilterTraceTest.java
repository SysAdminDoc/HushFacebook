/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * The debug lines on how a Marketplace search opens and what it asks for (#805): names, the
 * surface, the request type and which filters are picked, never what was searched for or where.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceFilterTraceTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String ADDRESS = "/marketplace_search?query=plum%20sofa&referralSurface=search_typeahead"
            + "&latitude=34.123456&longitude=-82.654321&location_radius=65&min_price=5000&max_price=214748364700"
            + "&sort_by=best_match&item_condition=new%3Bused_good&query_type=keyword&seller_id=424242424242"
            + "&hasPreloaded=true";
    private static final String VARIABLES = "{\"count\":10,\"cursor\":\"SensitiveCursor\",\"params\":{"
            + "\"bqf\":{\"callsite\":\"COMMERCE_MKTPLACE_SEARCH\",\"query\":\"plum sofa\"},"
            + "\"browse_request_params\":{\"commerce_search_and_rp_available\":true,"
            + "\"commerce_search_and_rp_condition\":[\"new\",\"used_good\"],\"commerce_search_and_rp_ctime_days\":\"\","
            + "\"commerce_search_sort_by\":\"BEST_MATCH\",\"filter_location_latitude\":34.123456,"
            + "\"filter_location_longitude\":-82.654321,\"filter_price_lower_bound\":5000,"
            + "\"filter_price_upper_bound\":214748364700},"
            + "\"custom_request_params\":{\"referral_surface\":\"search_typeahead\",\"request_type\":\"keyword\","
            + "\"seller\":\"424242424242\"}}}";
    private static final String[] PRIVATE = {
            "plum", "sofa", "34.123456", "82.654321", "424242424242", "5000", "214748364700", "used_good", "Sensitive",
    };

    @Before
    public void prepare() {
        MarketplaceAdFilterForTests.inBuild(Boolean.TRUE);
        MarketplaceAdFilterForTests.forget();
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
    }

    @After
    public void restore() {
        MarketplaceAdFilterForTests.inBuild(null);
        MarketplaceAdFilterForTests.forget();
        BaseSettings.DEBUG.resetToDefault();
        LogBufferManager.clearLogBuffer();
    }

    private static String body(String variables) throws Exception {
        return "doc_id=1&variables=" + URLEncoder.encode(variables, "UTF-8") + "&fb_api_req_friendly_name=x";
    }

    /** What the report holds of this trace, each line from its prefix on. */
    private static List<String> lines() {
        List<String> found = new ArrayList<>();
        for (String line : LogBufferManager.buildExportText().split("\n")) {
            int at = line.indexOf(MarketplaceFilterTrace.PREFIX);
            if (at >= 0) found.add(line.substring(at + MarketplaceFilterTrace.PREFIX.length()).trim());
        }
        return found;
    }

    private static String onlyLine() {
        List<String> lines = lines();
        assertEquals(lines.toString(), 1, lines.size());
        return lines.get(0);
    }

    @Test
    public void anOpenedSearchIsNamedWithoutWhatWasSearchedFor() {
        MarketplaceFilterTrace.routeOpened(ADDRESS);
        String line = onlyLine();
        assertEquals("opened /marketplace_search surface=search_typeahead type=keyword filters=min_price,item_condition"
                + " names=query,referralSurface,latitude,longitude,location_radius,min_price,max_price,sort_by,"
                + "item_condition,query_type,seller_id,hasPreloaded", line);
        for (String text : PRIVATE) assertFalse(text + " is in " + line, line.contains(text));
    }

    @Test
    public void aSearchQueryIsNamedWithoutWhatWasSearchedFor() throws Exception {
        for (String query : new String[] {"MarketplaceSearchAppQuery", "MarketplaceSearchAppParallelFetchQuery",
                "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery", "MarketplaceSearchFeedPaginationQuery"}) {
            LogBufferManager.clearLogBuffer();
            MarketplaceAdFilterForTests.requestBody(query, body(VARIABLES));
            String line = onlyLine();
            assertEquals("asked " + query + " surface=search_typeahead type=keyword"
                    + " filters=filter_price_lower_bound,commerce_search_and_rp_condition names=count,cursor,params"
                    + " browse=commerce_search_and_rp_available,commerce_search_and_rp_condition,"
                    + "commerce_search_and_rp_ctime_days,commerce_search_sort_by,filter_location_latitude,"
                    + "filter_location_longitude,filter_price_lower_bound,filter_price_upper_bound"
                    + " custom=referral_surface,request_type,seller", line);
            for (String text : PRIVATE) assertFalse(text + " is in " + line, line.contains(text));
        }
    }

    /** A text nobody encoded can hold the marks an address is split at, and a field can hold anything. */
    @Test
    public void textInAnOddPlaceStaysOut() throws Exception {
        MarketplaceFilterTrace.routeOpened("/marketplace_search?query=plum&sofa&referralSurface=plum sofa&red%20sofa=1&123456=2");
        assertEquals("opened /marketplace_search surface=? type=none filters=none names=query,?,referralSurface,?,?", onlyLine());

        LogBufferManager.clearLogBuffer();
        MarketplaceAdFilterForTests.requestBody("MarketplaceSearchAppQuery",
                body("{\"plum sofa\":1,\"params\":{\"custom_request_params\":{\"referral_surface\":{\"plum\":\"sofa\"}}}}"));
        assertEquals("asked MarketplaceSearchAppQuery surface=? type=none filters=none names=?,params browse=none"
                + " custom=referral_surface", onlyLine());
    }

    @Test
    public void aSearchWithNothingPickedSaysSo() {
        MarketplaceFilterTrace.routeOpened("fb://marketplace_search_bottom_composer?query=plum&referralSurface=search&max_price=");
        assertEquals("opened /marketplace_search_bottom_composer surface=search type=none filters=none"
                + " names=query,referralSurface,max_price", onlyLine());
    }

    @Test
    public void otherPagesAndQueriesAreLeftOut() throws Exception {
        for (String url : new String[] {null, "", "/", "fb:/", "/marketplace_item?listing_id=1", "/groups/1?query=plum",
                "https://m.facebook.com/marketplace_search?query=plum"}) {
            MarketplaceFilterTrace.routeOpened(url);
        }
        MarketplaceAdFilterForTests.requestBody("MarketplacePlainHomeAppQuery", body(VARIABLES));
        MarketplaceAdFilterForTests.requestBody("MarketplaceSearchTypeaheadQuery", body(VARIABLES));
        assertEquals(Collections.emptyList(), lines());
    }

    @Test
    public void nothingIsWrittenWithDebugLoggingOffAndNoRequestChanges() throws Exception {
        String on = MarketplaceAdFilterForTests.requestBody("MarketplaceSearchAppQuery", body(VARIABLES));
        BaseSettings.DEBUG.save(false);
        LogBufferManager.clearLogBuffer();
        assertEquals(on, MarketplaceAdFilterForTests.requestBody("MarketplaceSearchAppQuery", body(VARIABLES)));
        MarketplaceFilterTrace.routeOpened(ADDRESS);
        assertEquals(Collections.emptyList(), lines());
    }

    @Test
    public void whatCantBeReadIsSaidAndGoesOutAsItWas() {
        for (String broken : new String[] {"doc_id=1", "doc_id=1&variables=%zz", "variables=%7B%22params%22%3A",
                "variables=1&variables=2", "variables=%5B1%5D%5D"}) {
            LogBufferManager.clearLogBuffer();
            assertEquals(broken, MarketplaceAdFilterForTests.requestBody("MarketplaceSearchFeedPaginationQuery", broken));
            assertTrue(broken + ": " + lines(), onlyLine().startsWith("asked MarketplaceSearchFeedPaginationQuery unread, "));
        }
        for (String odd : new String[] {"/marketplace_search", "/marketplace_search?", "/marketplace_search?&&=x&query"}) {
            LogBufferManager.clearLogBuffer();
            MarketplaceFilterTrace.routeOpened(odd);
            assertTrue(odd, onlyLine().startsWith("opened /marketplace_search surface=none type=none filters=none names="));
        }
    }
}
