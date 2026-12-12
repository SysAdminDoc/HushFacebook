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

import java.util.Arrays;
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
}
