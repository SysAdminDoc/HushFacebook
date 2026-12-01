/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import static org.junit.Assert.assertEquals;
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
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide the Marketplace feed (#643): Marketplace's home feed answers, whole or in pieces, reach
 * React Native with every listing taken out and no next page to ask for, while search, the other
 * Marketplace queries, the switch off and a pause leave the text as the server wrote it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MarketplaceFeedTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String FEED = "MarketplaceHomeFeedQueryRendererQuery";
    private static final String NEXT_PAGE = "MarketplaceHomeFeedPaginationQuery";
    private static final String SEARCH = "MarketplaceSearchApp_MarketplaceSearchFeedHeadQuery";
    private static final String EDGES = "\"viewer\",\"marketplace_feed_stories\",\"edges\"";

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
        assertSame(other, MarketplaceAdFilterForTests.responseWhole("MarketplacePlainHomeAppQuery", other));
        assertSame(other, MarketplaceAdFilterForTests.responseWhole("MarketplaceRecentSearchStoreQuery", other));
    }

    @Test
    public void pausedTheFeedStays() {
        Settings.HIDE_MARKETPLACE_FEED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        String whole = feed(true, MarketplaceSearchAdsTest.listing(1));
        assertSame(whole, MarketplaceAdFilterForTests.responseWhole(FEED, whole));
    }
}
