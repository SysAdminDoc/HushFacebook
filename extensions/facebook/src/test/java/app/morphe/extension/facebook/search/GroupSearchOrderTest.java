/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.search;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import com.facebook.graphservice.tree.TreeJNI;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Issue #683: with Sort group search results on, each page of search results Facebook loads has
 * its group results in member order, biggest first. A group whose line shows no count keeps its
 * place, and so does every module that isn't a group result.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class GroupSearchOrderTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String DOT = " " + (char) 0xB7 + " ";

    /** A group result module standing in for Facebook's: its name and the line under it. */
    private static final class Group {
        final String name;
        final String line;

        Group(String name, String line) {
            this.name = name;
            this.line = line;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static final GroupSearchOrder.Reader READER = module -> module instanceof Group ? ((Group) module).line : null;

    private static Group group(String name, String members) {
        return new Group(name, "Public" + DOT + members + DOT + "10+ posts a day");
    }

    @Before
    public void switchOn() {
        HookStatus.clear();
        Settings.SORT_GROUP_SEARCH.save(true);
    }

    @After
    public void restore() {
        Settings.SORT_GROUP_SEARCH.resetToDefault();
        PauseForTests.resume();
        HookStatus.clear();
    }

    @Test
    public void startsOffAndTakesNoRestart() {
        assertFalse(Settings.SORT_GROUP_SEARCH.defaultValue);
        assertFalse(Settings.SORT_GROUP_SEARCH.rebootApp);
    }

    @Test
    public void theGroupsGoBiggestFirstAndTheRestKeepTheirPlaces() {
        Object filters = "filters";
        Group small = group("small", "120 members");
        Group big = group("big", "1.2M members");
        Group noCount = new Group("no count", "Private" + DOT + "10 posts a day");
        Group middle = group("middle", "45K members");
        Object seeMore = "see more";
        List<Object> page = Arrays.asList(filters, small, big, noCount, middle, seeMore);

        List<Object> sorted = GroupSearchOrder.sortedBy(page, READER);
        assertEquals(Arrays.asList(filters, big, middle, noCount, small, seeMore), sorted);
        assertTrue(String.join("\n", HookStatus.report()), String.join("\n", HookStatus.report())
                .contains(GroupSearchOrder.SORTED + " 1"));
    }

    @Test
    public void groupsWithTheSameCountKeepFacebooksOrder() {
        Group first = group("first", "12K members");
        Group second = group("second", "12K members");
        Group bigger = group("bigger", "13K members");
        assertEquals(Arrays.asList(bigger, first, second),
                GroupSearchOrder.sortedBy(Arrays.asList(first, second, bigger), READER));
    }

    @Test
    public void aPageAlreadyInOrderOrWithOneCountedGroupKeepsFacebooksList() {
        assertNull(GroupSearchOrder.sortedBy(Arrays.asList(group("a", "3K members"), group("b", "2K members")), READER));
        assertNull(GroupSearchOrder.sortedBy(Arrays.asList("person", group("a", "3K members"), "post"), READER));
        assertNull(GroupSearchOrder.sortedBy(Arrays.asList("person", "post"), READER));
        assertNull(GroupSearchOrder.sortedBy(null, READER));
    }

    @Test
    public void switchedOffPausedOrUnpatchedTheOrderIsFacebooks() {
        List<Object> page = Arrays.asList(group("small", "1 member"), group("big", "2K members"));
        Settings.SORT_GROUP_SEARCH.save(false);
        assertNull("switched off", GroupSearchOrder.sortedBy(page, READER));
        Settings.SORT_GROUP_SEARCH.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused", GroupSearchOrder.sortedBy(page, READER));
        PauseForTests.resume();
        assertNull("the stub reads no group until the patch fills it", GroupSearchOrder.sorted(page, "search_results"));
        assertEquals(Arrays.asList(page.get(1), page.get(0)), GroupSearchOrder.sortedBy(page, READER));
    }

    @Test
    public void aReaderThatThrowsKeepsFacebooksList() {
        List<Object> page = Arrays.asList(group("small", "1 member"), group("big", "2K members"));
        assertNull(GroupSearchOrder.sortedBy(page, module -> {
            throw new IllegalStateException("moved");
        }));
    }

    /** Search module roles, as Facebook's role enum names them. */
    private enum Role { ENTITY_GROUPS, GROUPS_MAIN_TAB_ENTITY_GROUPS, EXPLORE_GROUPS_VLIST, ENTITY_USER }

    private static final String BACKSLASH = String.valueOf((char) 92);
    /** The middle dot as the template's JSON writes it, escaped. */
    private static final String ESCAPED_DOT = BACKSLASH + "u00b7";

    /**
     * A group row's template tree as a bundle carries it, in the shape the S22's search screen
     * templates had (585): one-letter keys, the row's words as string values with their non-ASCII
     * letters escaped, and logging data holding JSON of its own.
     */
    private static String groupTemplate(String name, String members) {
        String line = "Public " + ESCAPED_DOT + " " + members + " " + ESCAPED_DOT + " 90+ posts a day";
        return "{\"" + BACKSLASH + "\"\":\"x\",\" \":[{\"p\":[{\"&\":\"" + name + "\",\"*\":\"title\"},{\"&\":\""
                + line + "\",\"8\":\"BODY4\"}],\"logging\":\"{" + BACKSLASH + "\"position_in_module" + BACKSLASH
                + "\":0}\",\"+\":\"FF080809\"}]}";
    }

    /** A module's one template view, its bundle holding [template]. */
    private static List<TreeJNI> views(String template) {
        TreeJNI bundle = new TreeJNI().with("nt_bundle_tree", template);
        return Collections.singletonList(new TreeJNI().with("native_template_bundles", Collections.singletonList(bundle)));
    }

    /** A search module whose group the server drew as a native template, as 590's Groups tab draws each one. */
    private static final class TemplateModule {
        final Object role;
        final List<TreeJNI> views;

        TemplateModule(Object role, List<TreeJNI> views) {
            this.role = role;
            this.views = views;
        }
    }

    /** The patch's stub for a template module: its role and views handed to templateLine, as the stub's end does. */
    private static final GroupSearchOrder.Reader TEMPLATE_READER = module -> module instanceof TemplateModule
            ? GroupSearchOrder.templateLine(((TemplateModule) module).role, ((TemplateModule) module).views) : null;

    private static String report() {
        return String.join("\n", HookStatus.report());
    }

    @Test
    public void aGroupDrawnFromATemplateIsReadFromItsTemplatesText() {
        // #683, device pass 32 (590): every Groups tab row is a template module, and none was read.
        CharSequence lines = GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, views(groupTemplate("Home Gardening", "667K members")));
        assertEquals(667_000L, GroupMembers.count(lines));
        assertEquals("a group's role ending in its kind counts too", 2_600_000L, GroupMembers.count(GroupSearchOrder.templateLine(
                Role.GROUPS_MAIN_TAB_ENTITY_GROUPS, views(groupTemplate("Addicted To Gardening", "2.6M members")))));
        assertTrue(report(), report().contains(GroupSearchOrder.TEMPLATES + " 2"));
    }

    @Test
    public void onlyAModuleHoldingOneGroupIsReadFromItsTemplate() {
        List<TreeJNI> views = views(groupTemplate("Florida Gardening", "24K members"));
        assertNull("a person", GroupSearchOrder.templateLine(Role.ENTITY_USER, views));
        assertNull("a list of groups keeps its place", GroupSearchOrder.templateLine(Role.EXPLORE_GROUPS_VLIST, views));
        assertNull("no role", GroupSearchOrder.templateLine(null, views));
        assertNull("not a role constant", GroupSearchOrder.templateLine("ENTITY_GROUPS", views));
        List<TreeJNI> two = Arrays.asList(views.get(0), views(groupTemplate("Orlando Gardener", "41K members")).get(0));
        assertNull("two views", GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, two));
        assertNull("no views", GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, Collections.emptyList()));
        assertNull("no list", GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, null));
        assertFalse(report(), report().contains(GroupSearchOrder.TEMPLATES));
    }

    @Test
    public void aViewWithNoBundleTextIsReadThroughItsDebugText() {
        String inner = "{\"&\":\"Gardening in SW Florida\",\"p\":\"Private " + ESCAPED_DOT + " 58K members\"}";
        String spelled = "SearchNativeTemplateView {native_template_bundles: [{nt_bundle_tree: \""
                + inner.replace(BACKSLASH, BACKSLASH + BACKSLASH).replace("\"", BACKSLASH + "\"") + "\"}]}";
        TreeJNI view = new TreeJNI().debugString(spelled);
        assertEquals(58_000L, GroupMembers.count(GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, Collections.singletonList(view))));
        // A view that's gone, or that holds nothing at all, reads as no group and says so.
        assertNull(GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, Collections.singletonList(new TreeJNI().releasedTree())));
        assertNull(GroupSearchOrder.templateLine(Role.ENTITY_GROUPS, Collections.singletonList(new Object())));
        assertTrue(report(), report().contains(GroupSearchOrder.NO_TEMPLATE + " 2"));
    }

    @Test
    public void theGroupsTabsTemplateRowsGoBiggestFirst() {
        // The first rows pass 32 saw on the Groups tab, in Facebook's order.
        TemplateModule heat = new TemplateModule(Role.ENTITY_GROUPS, views(groupTemplate("Gardening in the heat", "404K members")));
        TemplateModule florida = new TemplateModule(Role.ENTITY_GROUPS, views(groupTemplate("Florida Gardening", "24K members")));
        TemplateModule addicted = new TemplateModule(Role.ENTITY_GROUPS, views(groupTemplate("Addicted To Gardening", "2.6M members")));
        TemplateModule home = new TemplateModule(Role.ENTITY_GROUPS, views(groupTemplate("Home Gardening", "667K members")));
        TemplateModule person = new TemplateModule(Role.ENTITY_USER, views(groupTemplate("Someone", "12 members")));
        List<Object> page = Arrays.asList(heat, florida, person, addicted, home);
        assertEquals(Arrays.asList(addicted, home, person, heat, florida), GroupSearchOrder.sortedBy(page, TEMPLATE_READER));
        assertTrue(report(), report().contains(GroupSearchOrder.GROUPS + " 4"));
    }

    /**
     * #715: a page Facebook sends as you scroll has its groups put in order among the rows its list
     * hasn't had on screen yet, the end of the page before it included. A row once on screen stays.
     */
    @Test
    public void aLaterPagesGroupsGoInOrderAmongTheRowsNotYetOnScreen() {
        Group big = group("big", "900K members");
        Group large = group("large", "300K members");
        Group small = group("small", "4K members");
        Group tiny = group("tiny", "80 members");
        List<Object> rows = new ArrayList<>(Arrays.asList(big, large, small, tiny));
        // The list has had its first two rows on screen when the next page comes in.
        GroupSearchOrder.shown(rows, 1);
        Group huge = group("huge", "2M members");
        Group middle = group("middle", "50K members");
        rows.addAll(Arrays.asList(huge, middle));
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(big, large, huge, middle, small, tiny), rows);
        assertTrue(report(), report().contains(GroupSearchOrder.ACROSS_PAGES + " 1"));
    }

    @Test
    public void aRowOnceOnScreenStaysAfterScrollingBackUp() {
        Group first = group("first", "100 members");
        Group second = group("second", "50 members");
        Group third = group("third", "10 members");
        List<Object> rows = new ArrayList<>(Arrays.asList(first, second, third));
        GroupSearchOrder.shown(rows, 2);
        GroupSearchOrder.shown(rows, 0);
        Group bigger = group("bigger", "1K members");
        Group biggest = group("biggest", "5K members");
        rows.addAll(Arrays.asList(bigger, biggest));
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(first, second, third, biggest, bigger), rows);
    }

    @Test
    public void beforeTheListSaysWhatItShowsNothingAlreadyThereMoves() {
        Group small = group("small", "10 members");
        Group tiny = group("tiny", "2 members");
        Group huge = group("huge", "2M members");
        List<Object> rows = new ArrayList<>(Arrays.asList(small, tiny, huge));
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(small, tiny, huge), rows);
        assertFalse(report(), report().contains(GroupSearchOrder.ACROSS_PAGES));
    }

    @Test
    public void eachListKeepsWhatItShowedEvenWhenTwoHoldTheSameRows() {
        Group a = group("a", "10 members");
        Group b = group("b", "5 members");
        Group c = group("c", "1 member");
        Group d = group("d", "100 members");
        List<Object> one = new ArrayList<>(Arrays.asList(a, b, c));
        List<Object> two = new ArrayList<>(one);
        GroupSearchOrder.shown(one, 0);
        GroupSearchOrder.shown(two, 2);
        one.add(d);
        two.add(d);
        GroupSearchOrder.mergedBy(one, READER);
        GroupSearchOrder.mergedBy(two, READER);
        assertEquals(Arrays.asList(a, d, b, c), one);
        assertEquals(Arrays.asList(a, b, c, d), two);
    }

    @Test
    public void onlyGroupsMoveAndOnlyIntoPlacesGroupsHeld() {
        Group shown = group("shown", "500 members");
        Group small = group("small", "10 members");
        Group big = group("big", "900 members");
        Group noCount = new Group("no count", "Private" + DOT + "10 posts a day");
        List<Object> rows = new ArrayList<>(Collections.singletonList(shown));
        GroupSearchOrder.shown(rows, 0);
        rows.addAll(Arrays.asList("person", small, "header", noCount, big));
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(shown, "person", big, "header", noCount, small), rows);
    }

    @Test
    public void switchedOffPausedOrUnpatchedTheListKeepsFacebooksOrder() {
        Group shown = group("shown", "10 members");
        Group small = group("small", "1 member");
        Group big = group("big", "100 members");
        List<Object> rows = new ArrayList<>(Arrays.asList(shown, small, big));
        GroupSearchOrder.shown(rows, 0);
        Settings.SORT_GROUP_SEARCH.save(false);
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals("switched off", Arrays.asList(shown, small, big), rows);
        Settings.SORT_GROUP_SEARCH.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals("paused", Arrays.asList(shown, small, big), rows);
        PauseForTests.resume();
        GroupSearchOrder.merged(rows);
        assertEquals("the stub reads no group until the patch fills it", Arrays.asList(shown, small, big), rows);
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(shown, big, small), rows);
    }

    @Test
    public void onlyAnIndexTheListReportsCountsAndAReaderThatThrowsMovesNothing() {
        Group shown = group("shown", "10 members");
        Group small = group("small", "1 member");
        Group big = group("big", "100 members");
        List<Object> rows = new ArrayList<>(Arrays.asList(shown, small, big));
        GroupSearchOrder.shown(rows, "not an index");
        GroupSearchOrder.shown(rows, -1);
        GroupSearchOrder.shown(null, 0);
        GroupSearchOrder.merged(null);
        GroupSearchOrder.mergedBy(rows, READER);
        assertEquals(Arrays.asList(shown, small, big), rows);
        GroupSearchOrder.shown(rows, 0);
        GroupSearchOrder.mergedBy(rows, module -> {
            throw new IllegalStateException("moved");
        });
        assertEquals(Arrays.asList(shown, small, big), rows);
    }
}
