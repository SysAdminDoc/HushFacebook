/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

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

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * D#763: with Default group order on, a group with no order of its own opens in the chosen one,
 * and a group where another was picked keeps it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class DefaultGroupOrderTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** What Facebook's memory answers for a group with an order of its own. */
    private static final Object PICKED = new Object();

    @Before
    public void switchOn() {
        HookStatus.clear();
        Settings.DEFAULT_GROUP_ORDER.save(true);
        Settings.GROUP_ORDER.save(GroupOrder.NEW_POSTS);
    }

    @After
    public void restore() {
        Settings.DEFAULT_GROUP_ORDER.resetToDefault();
        Settings.GROUP_ORDER.resetToDefault();
        PauseForTests.resume();
        HookStatus.clear();
    }

    @Test
    public void startsOffOnFacebooksChoice() {
        assertFalse(Settings.DEFAULT_GROUP_ORDER.defaultValue);
        assertFalse(Settings.DEFAULT_GROUP_ORDER.rebootApp);
        assertEquals(GroupOrder.FACEBOOK, Settings.GROUP_ORDER.defaultValue);
    }

    @Test
    public void aGroupWithNothingRememberedOpensInTheChosenOrder() {
        assertTrue(DefaultGroupOrder.remembers());
        assertEquals("CHRONOLOGICAL", DefaultGroupOrder.orderFor(null));
        Settings.GROUP_ORDER.save(GroupOrder.RECENT_ACTIVITY);
        assertEquals("RECENT_ACTIVITY", DefaultGroupOrder.orderFor(null));
        Settings.GROUP_ORDER.save(GroupOrder.MOST_RELEVANT);
        assertEquals("TOP_POSTS", DefaultGroupOrder.orderFor(null));
        assertTrue(String.join("\n", HookStatus.report()),
                String.join("\n", HookStatus.report()).contains(DefaultGroupOrder.GIVEN + " 3"));
    }

    @Test
    public void aGroupWithAnOrderOfItsOwnKeepsIt() {
        assertTrue("Facebook has to remember it", DefaultGroupOrder.remembers());
        assertNull(DefaultGroupOrder.orderFor(PICKED));
        assertTrue(String.join("\n", HookStatus.report()),
                String.join("\n", HookStatus.report()).contains(DefaultGroupOrder.KEPT + " 1"));
    }

    @Test
    public void offPausedOrOnFacebooksChoiceBothAnswersAreFacebooks() {
        Settings.DEFAULT_GROUP_ORDER.save(false);
        assertFacebooksOwn("switched off");
        Settings.DEFAULT_GROUP_ORDER.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFacebooksOwn("paused");
        PauseForTests.resume();
        Settings.GROUP_ORDER.save(GroupOrder.FACEBOOK);
        assertFacebooksOwn("Facebook's choice");
        Settings.GROUP_ORDER.save(GroupOrder.NEW_POSTS);
        assertEquals("CHRONOLOGICAL", DefaultGroupOrder.orderFor(null));
    }

    private static void assertFacebooksOwn(String when) {
        assertFalse(when, DefaultGroupOrder.remembers());
        assertNull(when, DefaultGroupOrder.orderFor(null));
        assertNull(when, DefaultGroupOrder.orderFor(PICKED));
    }

    @Test
    public void aSettingsFileNamesEachOrderByItsOwnWord() {
        for (GroupOrder order : GroupOrder.values()) assertEquals(order, GroupOrder.fromFile(order.fileValue));
        assertNull(GroupOrder.fromFile("CHRONOLOGICAL"));
        assertNull(GroupOrder.fromFile(2));
        assertNull(GroupOrder.fromFile(null));
    }
}
