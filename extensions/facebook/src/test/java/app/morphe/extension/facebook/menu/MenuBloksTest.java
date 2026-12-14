/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.util.SparseArray;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The Menu's Bloks hook (#445), on a stand-in of the Menu's Bloks view as 586 builds it: a column
 * holding the profile section and the Your shortcuts section, the profile section holding the
 * switcher, and the switcher holding the profile row and the Create Facebook Page card.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MenuBloksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for the Bloks node class: its attributes in a SparseArray, keyed the way Bloks keys them. */
    static final class Node {
        private final SparseArray<Object> attributes = new SparseArray<>();

        Node with(int key, Object value) {
            attributes.put(key, value);
            return this;
        }

        @SuppressWarnings("unchecked")
        List<Object> children() {
            return (List<Object>) attributes.get(32);
        }
    }

    private static Node column(Object... children) {
        return new Node().with(32, Arrays.asList(children));
    }

    private Node profileRow;
    private Node profileContainer;
    private Node createCard;
    private Node cardBody;
    private Node switcher;
    private Node wrapper;
    private Node profileSection;
    private Node shortcutsSection;
    private Node root;

    @Before
    public void startClean() {
        MenuBloks.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
        profileRow = new Node().with(36, MenuBloks.PROFILE_ROW);
        profileContainer = column(profileRow).with(59, "profile");
        cardBody = column(
                new Node().with(36, MenuBloks.CREATE_PAGE).with(38, "Create Facebook Page")
                        .with(41, Collections.singletonList(new Node().with(36, "(bk.action.Tap)"))),
                new Node().with(36, "impression").with(38, "{\"content_type\":\"profile\",\"lever_type\":\"plaza\"}"));
        createCard = column(cardBody).with(57, "border");
        switcher = column(profileContainer, createCard).with(36, "condensed_switcher_test_key");
        wrapper = column(switcher, new Node().with(59, "spacer"));
        profileSection = column(column(wrapper)).with(33, "b4nrsn:2");
        Node placeholder = new Node().with(33, "b4nrsn:75").with(41, Collections.singletonList(
                column(new Node().with(36, "(bk.action.Async)")
                        .with(45, "/product_engagement/load_shortcuts_v2?plaza_section_id=1"))));
        shortcutsSection = column(new Node().with(43, "Your shortcuts").with(44, "HEADER"), placeholder)
                .with(33, "b4nrsn:4");
        root = column(profileSection, shortcutsSection).with(41, Collections.singletonList(
                new Node().with(36, "/gk/log_exposure?gk=pe_plaza_your_shortcuts_longterm_holdout")));
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_MENU_CREATE_PAGE.resetToDefault();
        Settings.HIDE_MENU_SHORTCUTS.resetToDefault();
        Settings.HIDE_MENU_TAB_BADGE.resetToDefault();
        MenuBloks.forgetForTests();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MenuBloks.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.MENU_PROMOTIONS + ":")) return line;
        }
        return null;
    }

    /** Every list of the view, asked about the way the patched getters ask. */
    private List<List<Object>> lists() {
        return Arrays.asList(root.children(), profileSection.children(), wrapper.children(),
                switcher.children(), createCard.children(), cardBody.children(), shortcutsSection.children());
    }

    @Test
    public void bothSwitchesStartOffAndLeaveEveryListAsItIs() {
        for (List<Object> list : lists()) assertSame(list, MenuBloks.children(list));
        assertNull(counterLine());
    }

    /**
     * S22 pass 30: the getters ran about 600 times a second while the Menu scrolled, and this hook
     * counted itself run on every one of them. With every switch off a list only goes past the name
     * read and the hook isn't counted; each of its three switches turned on reaches it again.
     */
    @Test
    public void withEverySwitchOffTheHookIsntCountedAsRun() {
        for (int pass = 0; pass < 3; pass++) {
            for (List<Object> list : lists()) assertSame(list, MenuBloks.children(list));
        }
        assertNull("a hook with every switch off counted itself run", statusLine());

        for (BooleanSetting setting : Arrays.asList(Settings.HIDE_MENU_TAB_BADGE, Settings.HIDE_MENU_CREATE_PAGE,
                Settings.HIDE_MENU_SHORTCUTS)) {
            setting.save(true);
            MenuBloks.children(switcher.children());
            assertNotNull(setting.key + " on didn't reach the hook", statusLine());
            setting.save(false);
            HookStatus.clear();
            MenuBloks.children(switcher.children());
            assertNull(setting.key + " off still ran the hook", statusLine());
        }
    }

    /** S22 pass 30: the same lists come on every layout pass, so a part left out on each is counted once. */
    @Test
    public void createPageLeftOutOnEveryLayoutPassIsCountedOnce() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        for (int pass = 0; pass < 3; pass++) {
            assertEquals("pass " + pass, Collections.singletonList(profileContainer), MenuBloks.children(switcher.children()));
        }
        assertEquals(MenuBloks.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Create Facebook Page. Removed: "
                + "Create Facebook Page 1", counterLine());
    }

    @Test
    public void createPageLeavesTheSwitcherAndTheProfileRowStays() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        assertEquals(Collections.singletonList(profileContainer), MenuBloks.children(switcher.children()));
        for (List<Object> list : lists()) {
            if (list != switcher.children()) assertSame("only the switcher changes", list, MenuBloks.children(list));
        }
        assertEquals(MenuBloks.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Create Facebook Page. Removed: "
                + "Create Facebook Page 1", counterLine());
        assertTrue(statusLine(), statusLine().startsWith(FamilyNames.MENU_PROMOTIONS + ": invoked"));
    }

    @Test
    public void yourShortcutsLeavesTheColumnAndTheProfileSectionStays() {
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertEquals(Collections.singletonList(profileSection), MenuBloks.children(root.children()));
        for (List<Object> list : lists()) {
            if (list != root.children()) assertSame("only the column changes", list, MenuBloks.children(list));
        }
        assertEquals(MenuBloks.ROUTE + ": 0 lists, 0 items, 1 removed. Last reason: Your shortcuts. Removed: "
                + "Your shortcuts 1", counterLine());
    }

    /** Once Facebook loads the tiles, the section holds them in place of the placeholder, and still goes. */
    @Test
    public void yourShortcutsWithItsTilesLoadedGoesToo() {
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        Node tile = new Node().with(36, "tile").with(117, Collections.singletonList(
                new Node().with(36, "/product_engagement/shortcuts_bottom_sheet_v2?content_id=1")));
        Node loaded = column(new Node().with(43, "Your shortcuts"), column(tile, new Node().with(36, "tile")));
        List<Node> list = Arrays.asList(profileSection, loaded);
        assertEquals(Collections.singletonList(profileSection), MenuBloks.children(list));
    }

    /** 586's renderer reaches the column and the switcher through a node's attribute walk, never the getters. */
    @Test
    public void theAttributeWalkLeavesThePartsOutToo() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertEquals(Collections.singletonList(profileSection), MenuBloks.visited(root.children()));
        assertEquals(Collections.singletonList(profileContainer), MenuBloks.visited(switcher.children()));
        assertSame(wrapper.children(), MenuBloks.visited(wrapper.children()));
    }

    /** The walk reads every attribute, so whatever isn't a list goes to the visitor untouched. */
    @Test
    public void theAttributeWalkHandsOnWhatIsntAList() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertNull(MenuBloks.visited(null));
        Object text = MenuBloks.CREATE_PAGE;
        assertSame(text, MenuBloks.visited(text));
        assertSame(shortcutsSection, MenuBloks.visited(shortcutsSection));
        Object number = 7;
        assertSame(number, MenuBloks.visited(number));
        assertNull(counterLine());
    }

    @Test
    public void bothOnLeaveOnlyTheProfile() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertEquals(Collections.singletonList(profileSection), MenuBloks.children(root.children()));
        assertEquals(Collections.singletonList(profileContainer), MenuBloks.children(switcher.children()));
        assertSame(wrapper.children(), MenuBloks.children(wrapper.children()));
    }

    /** Negative control: the column sits in a list of its own, beside a node with neither part, and stays. */
    @Test
    public void aListAboveTheColumnStaysWhole() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        List<Node> above = Arrays.asList(new Node().with(36, "header"), root, new Node().with(36, "footer"));
        assertSame(above, MenuBloks.children(above));
    }

    /** With no profile row beside it, Create Facebook Page stays wherever else it shows. */
    @Test
    public void createPageWithNoProfileRowBesideItStays() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        List<Node> list = Arrays.asList(new Node().with(36, "row"), createCard);
        assertSame(list, MenuBloks.children(list));
    }

    /** Only the whole test key counts, and the column's own shortcuts experiment log isn't a shortcut. */
    @Test
    public void stringsThatOnlyMentionThePartsDont() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        Node mention = new Node().with(36, MenuBloks.CREATE_PAGE + "_v2").with(38, "Your shortcuts")
                .with(41, Collections.singletonList(new Node().with(36, "/gk/log_exposure?gk=your_shortcuts")));
        List<Node> list = Arrays.asList(profileContainer, mention);
        assertSame(list, MenuBloks.children(list));
    }

    @Test
    public void pausedEveryListStays() {
        Settings.HIDE_MENU_CREATE_PAGE.save(true);
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        for (List<Object> list : lists()) assertSame(list, MenuBloks.children(list));
    }

    @Test
    public void shortEmptyAndMissingListsPassThrough() {
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertNull(MenuBloks.children(null));
        List<Object> empty = Collections.emptyList();
        assertSame(empty, MenuBloks.children(empty));
        List<Node> one = Collections.singletonList(shortcutsSection);
        assertSame(one, MenuBloks.children(one));
        List<Object> notNodes = Arrays.asList("text", 7, null);
        assertSame(notNodes, MenuBloks.children(notNodes));
    }

    /** A list that throws is recorded and handed back: the hook fails open. */
    @Test
    public void aFailureHandsTheListBack() {
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        List<Object> broken = new AbstractList<Object>() {
            @Override
            public Object get(int index) {
                throw new IllegalStateException("no child " + index);
            }

            @Override
            public int size() {
                return 2;
            }
        };
        assertSame(broken, MenuBloks.children(broken));
        assertTrue(statusLine(), statusLine().contains("threw"));
    }

    /**
     * The number by your name at the top of the Menu as 588 draws it (#605): a native template
     * holding its value, beside the two nodes that log it as it shows.
     */
    private static Node profileBadge(String position, int count) {
        return column(badgeValue(count), badgeEvent(position, "menu", count), switcherBadgeCount(count));
    }

    private static Node badgeValue(int count) {
        return new Node().with(38, "y0nq9h:17").with(40, "{\"__ntvalue__\":\"" + count + "\"}");
    }

    /** The node logging a badge as it shows, for the badge's [position] on [surface]. */
    private static Node badgeEvent(String position, String surface, int count) {
        return new Node().with(36, "fb_badging_event").with(38, "{\"badge_display_style\":\"numbered\","
                + "\"badge_position\":\"" + position + "\",\"event_type\":\"impression\",\"surface\":\"" + surface
                + "\",\"use_case_id\":\"profile\",\"badge_value\":" + count + "}");
    }

    /** The node logging the count on the account switcher's way in. */
    private static Node switcherBadgeCount(int count) {
        return new Node().with(36, "mini_switcher_ep_badge_count")
                .with(38, "{\"entry_point_badge_count\":" + count + ",\"initiator_account_type\":0}");
    }

    @Test
    public void theNumberByYourNameGoesWithTheMenuTabBadgeSwitch() {
        Node badge = profileBadge("menu_profile", 3);
        Node holder = column(badge);
        Node name = new Node().with(38, "Matt Parker");
        Node row = column(name, holder);
        List<Object> only = holder.children();
        assertSame("off, the number stays", only, MenuBloks.children(only));

        Settings.HIDE_MENU_TAB_BADGE.save(true);
        assertTrue("the number leaves its list, though it's the only child", MenuBloks.children(only).isEmpty());
        assertSame("the row with your name stays", row.children(), MenuBloks.children(row.children()));
        assertSame("the nodes logging the number stay", badge.children(), MenuBloks.children(badge.children()));
        for (List<Object> list : lists()) assertSame("the rest of the Menu stays", list, MenuBloks.children(list));
        List<Object> beside = Arrays.asList(name, badge);
        assertEquals(Collections.singletonList(name), MenuBloks.children(beside));
        // One number left out of two lists is still one number left out.
        String line = counterLine();
        assertTrue(line, line != null && line.contains(MenuBloks.PROFILE_BADGE_HIDDEN + " 1"));
    }

    /**
     * The dot on the switcher arrow by your name at the top of your own profile (#605), which the
     * profile page logs for its own spot. With the switch on the dot leaves and the arrow stays.
     */
    @Test
    public void theDotOnYourProfilesArrowGoesWithTheSameSwitch() {
        Node arrow = new Node().with(36, "Open profile switcher").with(45, "button");
        Node dot = column(badgeValue(1), badgeEvent("profile_page", "profile", 1));
        Node name = new Node().with(38, "Matt Parker");
        Node header = column(name, arrow, dot);
        List<Object> row = header.children();
        assertSame("off, the dot stays", row, MenuBloks.children(row));

        Settings.HIDE_MENU_TAB_BADGE.save(true);
        assertEquals("the dot leaves, your name and the arrow stay", Arrays.asList(name, arrow), MenuBloks.children(row));
        assertSame("the nodes logging the dot stay", dot.children(), MenuBloks.children(dot.children()));
        String line = counterLine();
        assertTrue(line, line != null && line.contains(MenuBloks.PROFILE_BADGE_HIDDEN + " 1"));
    }

    /** A count on the switcher's way in that only the switcher's own count logger names goes too. */
    @Test
    public void aCountOnlyTheSwitcherLogsGoesToo() {
        Settings.HIDE_MENU_TAB_BADGE.save(true);
        Node arrow = new Node().with(36, "Open profile switcher");
        Node count = column(badgeValue(4), switcherBadgeCount(4));
        assertEquals(Collections.singletonList(arrow), MenuBloks.children(Arrays.asList(arrow, count)));
    }

    /**
     * A badge logged for another spot, such as a Menu shortcut or a row in the switcher's sheet,
     * isn't on the arrow by your name, and stays.
     */
    @Test
    public void aBadgeForAnotherSpotStays() {
        Settings.HIDE_MENU_TAB_BADGE.save(true);
        for (Node badge : new Node[] {
                column(badgeValue(3), badgeEvent("menu_bookmark", "menu", 3)),
                column(badgeValue(3), badgeEvent("bottom_sheet_vertical", "bottom_sheet", 3)),
                column(badgeValue(3), new Node().with(36, "impression").with(38, "{\"badge_position\":\"profile_page\"}"))}) {
            List<Object> other = column(badge).children();
            assertSame(other, MenuBloks.children(other));
        }
        assertNull(counterLine());
    }

    /** A node's answer is kept, so a layout pass over the same node doesn't read it again. */
    @Test
    public void aNodesAnswerIsKept() {
        Settings.HIDE_MENU_SHORTCUTS.save(true);
        assertEquals(Collections.singletonList(profileSection), MenuBloks.children(root.children()));
        shortcutsSection.with(33, "changed").with(32, Collections.emptyList());
        assertEquals("the first answer stands", Collections.singletonList(profileSection),
                MenuBloks.children(root.children()));
    }
}
