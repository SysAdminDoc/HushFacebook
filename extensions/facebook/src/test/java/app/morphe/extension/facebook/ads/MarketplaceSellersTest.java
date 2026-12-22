/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Sellers to hide: whose listings were opened is read from the listing's page, in the shape 591's
 * MarketplacePDPSurfaceQuery answers it, and the listings of the picked ones leave the home feed,
 * the home's own picks and search.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceSellersTest {
    private static final String PAGE = "MarketplacePDPSurfaceQuery";
    private static final String HEAD = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";

    @Rule
    public final SettingsContextRule context = new SettingsContextRule();

    @Before
    public void inBuild() {
        MarketplaceAdFilterForTests.inBuild(Boolean.TRUE);
        MarketplaceAdFilterForTests.forget();
        HookStatus.clear();
        FeedFilterCounters.clear();
        LogBufferManager.clearLogBuffer();
    }

    @After
    public void restore() {
        MarketplaceAdFilterForTests.inBuild(null);
        MarketplaceAdFilter.failNextForTests = null;
        MarketplaceAdFilterForTests.forget();
        MarketplaceListingAge.forgetPricesForTests();
        PauseForTests.resume();
        Settings.HIDDEN_MARKETPLACE_SELLERS.resetToDefault();
        Settings.MARKETPLACE_LISTING_DATE.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    /** A listing's page: the listing by [seller], then two more listings by others in lists. */
    private static String page(String seller) {
        return "{\"data\":{\"viewer\":{\"actor\":{\"__typename\":\"User\",\"id\":\"900\",\"name\":\"Me Myself\"},"
                + "\"marketplace_pdp\":{\"listing\":{\"primary_mp_ent\":{\"__typename\":\"GroupCommerceProductItem\","
                + "\"id\":\"1234\",\"marketplace_listing_title\":\"Polaroid Camera\",\"if_viewer_is_buyer\":{"
                + "\"marketplace_listing_seller\":{\"__typename\":\"User\",\"id\":\"555\"}},"
                + "\"marketplace_listing_seller\":" + seller + "}}},"
                + "\"more\":{\"edges\":[{\"node\":{\"marketplace_listing_seller\":{\"id\":\"777\",\"name\":\"Someone Else\"}}}]}}},"
                + "\"extensions\":{\"is_final\":true}}";
    }

    private static String seller(String id, String name) {
        return "{\"__typename\":\"User\",\"id\":\"" + id + "\",\"is_viewer\":false,\"name\":\"" + name + "\"}";
    }

    private static List<String> offered() {
        List<String> offered = new ArrayList<>();
        for (MarketplaceSellers.Seller seller : MarketplaceSellers.choices()) offered.add(seller.id + "=" + seller.name);
        return offered;
    }

    private static MarketplaceSellers.Seller pick(int index) {
        return MarketplaceSellers.choices().get(index);
    }

    /** A tile of the home feed, whose seller only its signals name. */
    private static String tile(int id, String seller) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_key\":\"" + id
                + "\",\"csr_signals\":{\"category_id\":\"5\",\"seller_id\":\"" + seller + "\"},\"listing\":{"
                + "\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\"}},\"cursor\":\"c" + id + "\"}";
    }

    /** A search result, which names its seller itself. */
    private static String result(int id, String seller) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_key\":\"" + id + "\",\"listing\":{"
                + "\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id
                + "\",\"marketplace_listing_seller\":{\"__typename\":\"User\",\"id\":\"" + seller + "\"}}},\"cursor\":\"c" + id + "\"}";
    }

    /** A search result that names its seller only inside what it's reported by. */
    private static String reported(int id, String reportable) {
        return "{\"node\":{\"__typename\":\"MarketplaceFeedListingStoryObject\",\"story_key\":\"" + id
                + "\",\"reportable_id\":\"" + reportable + "\",\"listing\":{\"__typename\":\"GroupCommerceProductItem\",\"id\":\""
                + id + "\"}},\"cursor\":\"c" + id + "\"}";
    }

    private static String coded(String id) {
        return Base64.getEncoder().encodeToString(id.getBytes(StandardCharsets.ISO_8859_1));
    }

    private static String search(String... edges) {
        return "{\"data\":{\"marketplace_search\":{\"feed_units\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":true}},\"__typename\":\"MarketplaceSearch\"}},"
                + "\"extensions\":{\"is_final\":false}}";
    }

    private static String feed(String... edges) {
        return "{\"data\":{\"viewer\":{\"marketplace_feed_stories\":{\"edges\":[" + String.join(",", edges)
                + "],\"page_info\":{\"end_cursor\":\"e\",\"has_next_page\":true}}}},\"extensions\":{\"is_final\":false}}";
    }

    private static String home(String... items) {
        return "{\"data\":{\"viewer\":{\"marketplace_top_picks\":{\"edges\":[{\"node\":{\"__typename\":\"MarketplaceTopPicks\","
                + "\"id\":\"p\",\"marketplace_listings\":[" + String.join(",", items) + "]}}]}}},"
                + "\"extensions\":{\"is_final\":true}}";
    }

    private static String item(int id, String seller) {
        return "{\"__typename\":\"GroupCommerceProductItem\",\"id\":\"" + id + "\",\"csr_signals\":{\"seller_id\":\""
                + seller + "\"}}";
    }

    /** The opened listing's own seller is offered, by name. Its reader and the other listings' sellers aren't. */
    @Test
    public void anOpenedListingOffersItsSeller() {
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("555", "Pat Lee")));
        assertEquals(Arrays.asList("555=Pat Lee"), offered());
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("666", "Caf\\u00e9 \\\"Nord\\\"\\n  Bikes")));
        assertEquals(Arrays.asList("666=Caf" + (char) 0xE9 + " \"Nord\" Bikes", "555=Pat Lee"), offered());
        // Opened again, it's the newest again, under the name it has now.
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("555", "Pat L.")));
        assertEquals("555=Pat L.", offered().get(0));
        assertEquals(2, offered().size());
    }

    /** With the listing date off the answer is only read: every piece goes on as it came, at once. */
    @Test
    public void withoutTheListingDateThePageIsReadAndNothingWaits() {
        Settings.MARKETPLACE_LISTING_DATE.save(false);
        String answer = page(seller("555", "Pat Lee"));
        int cut = answer.indexOf("Pat Lee");
        Object request = new Object();
        String first = answer.substring(0, cut);
        String second = answer.substring(cut) + "\r\n";
        assertSame(first, MarketplaceAdFilterForTests.responsePiece(PAGE, first, request));
        assertEquals(new ArrayList<>(), offered());
        assertSame(second, MarketplaceAdFilterForTests.responsePiece(PAGE, second, request));
        assertNull(MarketplaceAdFilter.responseEnd(request));
        assertEquals(Arrays.asList("555=Pat Lee"), offered());

        Object cutShort = new Object();
        assertSame(first, MarketplaceAdFilterForTests.responsePiece(PAGE, first, cutShort));
        assertNull("text was handed on twice", MarketplaceAdFilter.responseEnd(cutShort));
    }

    @Test
    public void aSellerWithoutANumberOrANameIsntOffered() {
        for (String seller : new String[]{"null", "{\"id\":\"555\"}", "{\"name\":\"Pat\"}", "{\"id\":\"u55\",\"name\":\"Pat\"}",
                "{\"id\":\"555\",\"name\":\" \"}", "{\"id\":555,\"name\":\"Pat\"}"}) {
            MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller));
            assertEquals(seller, new ArrayList<>(), offered());
        }
    }

    @Test
    public void theOldestOfTheOpenedSellersLeavesFirst() {
        for (int i = 1; i <= MarketplaceSellers.MAX_SEEN + 1; i++) {
            MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("" + i, "Seller " + i)));
        }
        List<String> offered = offered();
        assertEquals(MarketplaceSellers.MAX_SEEN, offered.size());
        assertEquals("2=Seller 2", offered.get(offered.size() - 1));
    }

    @Test
    public void aPickedSellersListingsLeaveTheFeedTheHomeAndSearch() {
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("555", "Pat Lee")));
        String answer = search(result(1, "555"), result(2, "666"));
        assertSame("nobody is picked yet", answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertFalse(MarketplaceAdFilter.readsHome());

        assertEquals(MarketplaceSellers.Saved.SAVED, MarketplaceSellers.hide(Arrays.asList(pick(0))));
        assertEquals(search(result(2, "666")), MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        assertTrue("the saved home would show their listings", MarketplaceAdFilter.readsHome());
        assertEquals(feed(tile(2, "666")), MarketplaceAdFilterForTests.responseWhole("MarketplaceHomeFeedQueryRendererQuery",
                feed(tile(1, "555"), tile(2, "666"))));
        assertEquals(home(item(2, "666")), MarketplaceAdFilterForTests.responseWhole("MarketplacePlainHomeAppQuery",
                home(item(1, "555"), item(2, "666"))));
        boolean counted = false;
        for (String line : FeedFilterCounters.report()) counted |= line.contains(MarketplacePicks.SELLERS + " 3");
        assertTrue(FeedFilterCounters.report().toString(), counted);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
    }

    /** Some search answers name a seller only in the coded id a result is reported by. */
    @Test
    public void aPickedSellerIsFoundInTheIdAResultIsReportedBy() {
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("555", "Pat Lee")));
        assertEquals(MarketplaceSellers.Saved.SAVED, MarketplaceSellers.hide(Arrays.asList(pick(0))));
        String kept = reported(1, coded("S:_I666:VK:9"));
        for (String theirs : new String[]{coded("S:_I555:VK:9"), coded("S:_I555:VK:9").replace("=", ""), coded("555"),
                coded("S:_I9:VK:555"), coded("" + (char) 0xFB + (char) 0xFF + ":555:").replace('+', '-').replace('/', '_'),
                coded("" + (char) 0xFB + (char) 0xFF + ":555:").replace("/", "\\/")}) {
            assertEquals(theirs, search(kept), MarketplaceAdFilterForTests.responseWhole(HEAD,
                    search(kept, reported(2, theirs))));
        }
        // A longer number that holds theirs, their number uncoded, and what isn't base64 at all.
        for (String other : new String[]{coded("S:_I5551:VK:9"), coded("S:_I1555:VK:9"), "555", "S:_I555:VK:9", ""}) {
            String answer = search(kept, reported(2, other));
            assertSame(other, answer, MarketplaceAdFilterForTests.responseWhole(HEAD, answer));
        }
    }

    /** Neither the log nor a report says who sells or who was picked. */
    @Test
    public void nobodysNameOrNumberIsLogged() {
        BaseSettings.DEBUG.save(true);
        MarketplaceAdFilterForTests.responseWhole(PAGE, page(seller("555000111", "Pat Lee")));
        MarketplaceSellers.hide(Arrays.asList(pick(0)));
        MarketplaceAdFilterForTests.responseWhole(HEAD, search(result(1, "555000111"), result(2, "666")));
        String log = LogBufferManager.buildExportText();
        assertTrue(log, log.contains("Listing page: reading its answer whole"));
        assertFalse(log, log.contains("Pat Lee") || log.contains("555000111"));
    }

    @Test
    public void theListKeepsWholeLinesWithinItsRoom() {
        assertEquals("12 Pat Lee\n13 Kim", MarketplaceSellers.clean("12 Pat  Lee \nnobody\n13 Kim\n12 Again\n14\n\n"));
        assertTrue(MarketplaceSellers.isClean(""));
        assertEquals(0, MarketplaceSellers.count(null));

        List<MarketplaceSellers.Seller> many = new ArrayList<>();
        for (int i = 1; i <= MarketplaceSellers.MAX_HIDDEN; i++) many.add(new MarketplaceSellers.Seller("" + i, "Seller " + i));
        assertEquals(MarketplaceSellers.Saved.SAVED, MarketplaceSellers.hide(many));
        String saved = Settings.HIDDEN_MARKETPLACE_SELLERS.savedValue();
        assertEquals(MarketplaceSellers.MAX_HIDDEN, MarketplaceSellers.count(saved));
        many.add(new MarketplaceSellers.Seller("9999", "One more"));
        assertEquals(MarketplaceSellers.Saved.NO_ROOM, MarketplaceSellers.hide(many));
        assertEquals("a list with no room was saved", saved, Settings.HIDDEN_MARKETPLACE_SELLERS.savedValue());
    }
}
