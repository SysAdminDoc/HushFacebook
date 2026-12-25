/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import com.facebook.graphql.modelutil.BaseModelWithTree;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide suggested groups on the Groups tab (#347): with the switch on, as it starts, the suggested
 * groups card lays out as nothing; off, paused or before the settings are ready it's Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SuggestedGroupsCardTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_SUGGESTED_GROUPS.resetToDefault();
        Settings.HIDE_GROUPS_DISCOVER.resetToDefault();
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SUGGESTED_POSTS + ":")) return line;
        }
        return "";
    }

    @Test
    public void theSwitchStartsOnAndTakesTheCardOut() {
        assertTrue(Settings.HIDE_SUGGESTED_GROUPS.defaultValue);
        assertTrue(SuggestedGroupsCard.hide());
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.HIDDEN + " 1"));
    }

    @Test
    public void offKeepsTheCard() {
        Settings.HIDE_SUGGESTED_GROUPS.save(false);
        assertFalse(SuggestedGroupsCard.hide());
        assertFalse(statusLine().contains(SuggestedGroupsCard.HIDDEN));
    }

    @Test
    public void pausedKeepsTheCard() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(SuggestedGroupsCard.hide());
        PauseForTests.resume();
        assertTrue(SuggestedGroupsCard.hide());
    }

    @Test
    public void beforeTheSettingsAreReadyKeepsTheCard() {
        SettingsContextRule.withoutContext(() -> assertFalse(SuggestedGroupsCard.hide()));
    }

    @Test
    public void theGroupsTabsOwnRowGoesWithTheSwitchAndCountsApart() {
        assertTrue(SuggestedGroupsCard.hideDiscoverRow());
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.DISCOVER_ROW_HIDDEN + " 1"));
        assertFalse(line, line.contains(SuggestedGroupsCard.HIDDEN));
    }

    @Test
    public void theGroupsTabsOwnRowStaysWhenOffOrPaused() {
        Settings.HIDE_SUGGESTED_GROUPS.save(false);
        assertFalse(SuggestedGroupsCard.hideDiscoverRow());
        Settings.HIDE_SUGGESTED_GROUPS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(SuggestedGroupsCard.hideDiscoverRow());
        PauseForTests.resume();
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_ROW_HIDDEN));
        SettingsContextRule.withoutContext(() -> assertFalse(SuggestedGroupsCard.hideDiscoverRow()));
    }

    /** A server-drawn card in the shape a joined group's feed gets it, naming its quick promotion. */
    private static BaseModelWithTree serverCard(String type, String promotion, String spelledOut) {
        BaseModelWithTree card = new BaseModelWithTree(type) { }
                .with("tracking", "{\"quick_promotion_id\":\"" + promotion + "\",\"qp_log\":{}}");
        card.debugString(spelledOut);
        return card;
    }

    /**
     * A joined group's feed (#347) loses the suggested groups row in each form it can come in, and
     * nothing else: the known unit, Home's promotion by its number, and a card whose own tree names
     * the feature or the page "Discover more groups" opens.
     */
    @Test
    public void aJoinedGroupsFeedLosesSuggestedGroupsAndKeepsPosts() {
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(new BaseModelWithTree("GroupsYouShouldJoinFeedUnit") { }));
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(serverCard("CustomizedStory", FeedFilter.GROUPS_PROMOTION_ID, "")));
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(serverCard("CustomizedStory", "1", "{surface: \"mall_GYSJ\"}")));
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(serverCard("QuickPromotionNativeTemplateFeedUnit", "2",
                "{url: \"https://www.facebook.com/groups/discover/\"}")));
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.GROUP_FEED_HIDDEN + " 4"));

        // A post that talks about finding groups is somebody's post, and other cards say nothing of groups.
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(serverCard("Story", FeedFilter.GROUPS_PROMOTION_ID, "groups/discover")));
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(serverCard("CustomizedStory", "3", "{title: \"Set up your group\"}")));
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(new BaseModelWithTree("GroupsSectionHeaderUnit") { }));
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(null));
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(new Object()));
        assertTrue(statusLine().contains(SuggestedGroupsCard.GROUP_FEED_HIDDEN + " 4"));
    }

    @Test
    public void aJoinedGroupsFeedKeepsTheRowWhenOffPausedOrNotReady() {
        Object card = serverCard("CustomizedStory", FeedFilter.GROUPS_PROMOTION_ID, "gysj");
        Settings.HIDE_SUGGESTED_GROUPS.save(false);
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(card));
        Settings.HIDE_SUGGESTED_GROUPS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(card));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse(SuggestedGroupsCard.hideInGroupFeed(card)));
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(card));
    }

    /** The debug string goes to native code: a released tree is never asked, and an answer is kept for redraws. */
    @Test
    public void aReleasedCardIsKeptAndACheckedOneIsReadOnce() {
        BaseModelWithTree gone = serverCard("CustomizedStory", "4", "gysj").released();
        assertFalse(SuggestedGroupsCard.hideInGroupFeed(gone));
        assertFalse(gone.readAfterRelease);

        BaseModelWithTree card = serverCard("CustomizedStory", "5", "{see_all: \"groups/discover\"}");
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(card));
        assertTrue(SuggestedGroupsCard.hideInGroupFeed(card));
        assertEquals(1, card.debugReads);
    }

    /** The Discover page starts as Facebook's, since people open it to look for groups (#625). */
    @Test
    public void theDiscoverPageStartsAsFacebooksEvenWithSuggestedGroupsHidden() {
        assertFalse(Settings.HIDE_GROUPS_DISCOVER.defaultValue);
        assertTrue(Settings.HIDE_SUGGESTED_GROUPS.get());
        Object page = new Object();
        assertSame(page, SuggestedGroupsCard.discoverPage(page));
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_PAGE_HIDDEN));
    }

    @Test
    public void itsSwitchEmptiesTheDiscoverPageAndCountsIt() {
        Settings.HIDE_GROUPS_DISCOVER.save(true);
        Settings.HIDE_SUGGESTED_GROUPS.save(false);
        assertNull(SuggestedGroupsCard.discoverPage(new Object()));
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.DISCOVER_PAGE_HIDDEN + " 1"));
        assertFalse(line, line.contains(SuggestedGroupsCard.DISCOVER_ROW_HIDDEN));
    }

    @Test
    public void theDiscoverPageStaysWhenPausedOrNotReadyAndNothingStaysNothing() {
        Settings.HIDE_GROUPS_DISCOVER.save(true);
        Object page = new Object();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(page, SuggestedGroupsCard.discoverPage(page));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame(page, SuggestedGroupsCard.discoverPage(page)));
        assertNull(SuggestedGroupsCard.discoverPage(null));
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_PAGE_HIDDEN));
    }

    /**
     * The Discover subtab's grid of groups to join is drawn by its own component, not the landing
     * page's section, so the same switch answers for it and counts it apart (#625).
     */
    @Test
    public void theDiscoverSubtabGoesWithItsSwitchAndCountsApart() {
        assertTrue(Settings.HIDE_SUGGESTED_GROUPS.get());
        assertFalse(SuggestedGroupsCard.hideDiscoverSubtab());
        Settings.HIDE_GROUPS_DISCOVER.save(true);
        Settings.HIDE_SUGGESTED_GROUPS.save(false);
        assertTrue(SuggestedGroupsCard.hideDiscoverSubtab());
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.DISCOVER_SUBTAB_HIDDEN + " 1"));
        assertFalse(line, line.contains(SuggestedGroupsCard.DISCOVER_PAGE_HIDDEN));
    }

    @Test
    public void theDiscoverSubtabStaysWhenPausedOrNotReady() {
        Settings.HIDE_GROUPS_DISCOVER.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(SuggestedGroupsCard.hideDiscoverSubtab());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse(SuggestedGroupsCard.hideDiscoverSubtab()));
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_SUBTAB_HIDDEN));
    }

    /**
     * Facebook's GroupsTabSubtabInfo as 589 lays it out: five public text fields, the bloks root
     * type, the client kind, the label, the legacy sub-tab name and the identifier.
     */
    public static final class Info {
        public final String A00;
        public final String A01;
        public final String A02;
        public final String A03;
        public final String A04;

        Info(String root, String kind, String label, String legacy, String identifier) {
            A00 = root;
            A01 = kind;
            A02 = label;
            A03 = legacy;
            A04 = identifier;
        }
    }

    private static final String IDENTIFIER = "A04";

    private static Info info(String kind, String label, String legacy, String identifier) {
        return new Info("NONE", kind, label, legacy, identifier);
    }

    /** The server's row: For you, Your groups, Discover, Posts. */
    private static List<Info> serverRow() {
        return Arrays.asList(
                info("FOR_YOU", "For you", "FOR_YOU", "for_you"),
                info("YOUR_GROUPS", "Your groups", "YOUR_GROUPS", "your_groups"),
                info("DISCOVER", "Discover", "DISCOVER_MAIN", "discover"),
                info("POSTS", "Posts", "POSTS", "posts"));
    }

    /** The Discover button starts as Facebook's: the switch starts off (#701). */
    @Test
    public void theDiscoverButtonStartsAsFacebooks() {
        assertFalse(Settings.HIDE_GROUPS_DISCOVER_BUTTON.defaultValue);
        List<Info> row = serverRow();
        assertSame(row, SuggestedGroupsCard.groupsSubtabs(row));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", row, IDENTIFIER));
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_BUTTON_HIDDEN));
    }

    @Test
    public void itsSwitchTakesDiscoverOutOfTheServersSubtabsAndCountsIt() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        List<Info> row = serverRow();
        List<?> kept = SuggestedGroupsCard.groupsSubtabs(row);
        assertEquals(Arrays.asList(row.get(0), row.get(1), row.get(3)), kept);
        String line = statusLine();
        assertTrue(line, line.contains(SuggestedGroupsCard.DISCOVER_BUTTON_HIDDEN + " 1"));
        assertFalse(line, line.contains(SuggestedGroupsCard.DISCOVER_SUBTAB_HIDDEN));
    }

    /** Either name marks Discover's entry: its client kind or its legacy sub-tab name. Its label never does. */
    @Test
    public void discoverIsKnownByItsKindOrItsSubtabNameButNotItsLabel() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        Info forYou = info("FOR_YOU", "For you", "FOR_YOU", "for_you");
        Info byKind = info("DISCOVER", "Discover", "GROUPS_DISCOVER", "discover");
        Info byName = info("BLOKS", "Discover", "DISCOVER_MAIN", "discover_bloks");
        Info labelOnly = info("BLOKS", "Discover", "UNKNOWN", "feeds");
        assertEquals(Arrays.asList(forYou), SuggestedGroupsCard.groupsSubtabs(Arrays.asList(forYou, byKind, byName)));
        List<Info> row = Arrays.asList(forYou, labelOnly);
        assertSame(row, SuggestedGroupsCard.groupsSubtabs(row));
    }

    /** The client's own row, when the server sends none, is a list of sub-tab names. */
    @Test
    public void itsSwitchTakesDiscoverOutOfTheClientsOwnRow() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        List<String> names = Arrays.asList("FOR_YOU", "YOUR_GROUPS", "POSTS", "DISCOVER_MAIN");
        assertEquals(Arrays.asList("FOR_YOU", "YOUR_GROUPS", "POSTS"), SuggestedGroupsCard.groupsSubtabs(names));
    }

    @Test
    public void aTabThatOpenedOnDiscoverOpensOnTheFirstButtonLeft() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        List<Info> row = serverRow();
        assertEquals("for_you", SuggestedGroupsCard.groupsLanding("discover", row, IDENTIFIER));
        assertEquals("your_groups", SuggestedGroupsCard.groupsLanding("your_groups", row, IDENTIFIER));
        List<Info> discoverFirst = Arrays.asList(row.get(2), row.get(3), row.get(0));
        assertEquals("posts", SuggestedGroupsCard.groupsLanding("discover", discoverFirst, IDENTIFIER));
    }

    /** A row with no Discover, or only Discover, stays as it is: the tab needs a sub-tab to open on. */
    @Test
    public void aRowWithNothingElseToOpenOnStaysWhole() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        List<Info> onlyDiscover = Collections.singletonList(serverRow().get(2));
        assertSame(onlyDiscover, SuggestedGroupsCard.groupsSubtabs(onlyDiscover));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", onlyDiscover, IDENTIFIER));
        List<Info> noDiscover = Arrays.asList(serverRow().get(0), serverRow().get(3));
        assertSame(noDiscover, SuggestedGroupsCard.groupsSubtabs(noDiscover));
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_BUTTON_HIDDEN));
    }

    @Test
    public void theDiscoverButtonStaysWhenPausedOrNotReady() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        List<Info> row = serverRow();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(row, SuggestedGroupsCard.groupsSubtabs(row));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", row, IDENTIFIER));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertSame(row, SuggestedGroupsCard.groupsSubtabs(row));
            assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", row, IDENTIFIER));
        });
        assertFalse(statusLine().contains(SuggestedGroupsCard.DISCOVER_BUTTON_HIDDEN));
    }

    /** Nothing stays nothing, and a field the entries don't have leaves where the tab opens alone. */
    @Test
    public void missingPiecesLeaveTheTabAsFacebookBuiltIt() {
        Settings.HIDE_GROUPS_DISCOVER_BUTTON.save(true);
        assertNull(SuggestedGroupsCard.groupsSubtabs(null));
        assertNull(SuggestedGroupsCard.groupsLanding(null, serverRow(), IDENTIFIER));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", null, IDENTIFIER));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", serverRow(), null));
        assertEquals("discover", SuggestedGroupsCard.groupsLanding("discover", serverRow(), "A99"));
    }

    /** #701: the Groups tab's sub-tabs this account got, in the words the report uses, with the switch off as well. */
    @Test
    public void theReportSaysWhichGroupsTabThisAccountGot() {
        HookStatus.forgetScreenForms();
        try {
            SuggestedGroupsCard.groupsSubtabs(Collections.emptyList());
            assertEquals("unknown", HookStatus.screenForms(FamilyNames.SCREEN_GROUPS_TAB));
            SuggestedGroupsCard.groupsSubtabs(serverRow());
            assertEquals("server tabs", HookStatus.screenForms(FamilyNames.SCREEN_GROUPS_TAB));
            SuggestedGroupsCard.groupsSubtabs(Arrays.asList("FOR_YOU", "DISCOVER_MAIN"));
            assertEquals("server tabs, built-in tabs", HookStatus.screenForms(FamilyNames.SCREEN_GROUPS_TAB));
        } finally {
            HookStatus.forgetScreenForms();
        }
    }
}
