/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.tabs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.morphe.extension.facebooklite.settings.LiteSettings;
import app.morphe.extension.facebooklite.settings.LiteSettingsForTests;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

/** Robolectric for org.json, which android.jar's stand-in answers 0 for. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class LiteTabsTest {
    private static final String REELS = "2392950137";
    private static final String HOME_TAB = tab("4748854339", "Home");
    private static final String REELS_TAB = tab(REELS, "Reels");
    private static final String CHATS_TAB = tab("217974574879787", "Chats");

    @Before
    public void aLiteThatJustStarted() {
        LiteTabs.startOverForTests();
    }

    @After
    public void switchesBackToDefaults() {
        LiteTabs.startOverForTests();
        LiteSettingsForTests.reset();
    }

    @Test
    public void bothSwitchesStartOffAndLeaveTheTabBarAlone() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_SPONSORED, true);
        String[] tabs = {HOME_TAB, REELS_TAB, CHATS_TAB};
        assertSame("the first bar, which is also logged", tabs, LiteTabs.shown(tabs, REELS));
        assertSame(tabs, LiteTabs.shown(tabs, REELS));
        Map<Long, Integer> counts = counts();
        assertSame(counts, LiteTabs.badges(counts));
    }

    @Test
    public void theReelsTabGoesAndTheOthersKeepTheirOrder() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_REELS_TAB, true);
        String[] tabs = {HOME_TAB, REELS_TAB, CHATS_TAB};
        assertArrayEquals(new String[] {HOME_TAB, CHATS_TAB}, LiteTabs.shown(tabs, REELS));
        assertArrayEquals("every time, not just the first", new String[] {HOME_TAB, CHATS_TAB}, LiteTabs.shown(tabs, REELS));
        assertArrayEquals("Lite's own list is left as it was", new String[] {HOME_TAB, REELS_TAB, CHATS_TAB}, tabs);
        // Lite reads the id with getLong, which takes a number written as text too.
        String asText = "{\"surfaceId\":\"" + REELS + "\",\"tabName\":\"Reels\"}";
        assertArrayEquals(new String[] {HOME_TAB}, LiteTabs.shown(new String[] {HOME_TAB, asText}, REELS));
    }

    @Test
    public void theBarIsNeverLeftEmptyAndAListLiteCantReadIsLeftToLite() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_REELS_TAB, true);
        String[] reelsAlone = {REELS_TAB};
        assertSame(reelsAlone, LiteTabs.shown(reelsAlone, REELS));
        String[] broken = {HOME_TAB, "not json", REELS_TAB};
        assertSame(broken, LiteTabs.shown(broken, REELS));
        String[] hole = {HOME_TAB, null};
        assertSame(hole, LiteTabs.shown(hole, REELS));
        assertNull(LiteTabs.shown(null, REELS));
        String[] none = {};
        assertSame(none, LiteTabs.shown(none, REELS));
        String[] noId = {HOME_TAB, "{\"tabName\":\"Reels\"}"};
        assertSame(noId, LiteTabs.shown(noId, REELS));
    }

    @Test
    public void anUnpatchedStubMatchesNoTab() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_REELS_TAB, true);
        String[] tabs = {HOME_TAB, REELS_TAB};
        assertArrayEquals(tabs, LiteTabs.shown(tabs));
    }

    @Test
    public void theCountsGoButLitesOwnStay() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_TAB_BADGES, true);
        Map<Long, Integer> counts = counts();
        assertTrue("no tab has a count", LiteTabs.badges(counts).isEmpty());
        assertEquals("the counts Lite keeps are left as they were", counts(), counts);
        String[] tabs = {HOME_TAB, REELS_TAB};
        assertSame("the tabs stay", tabs, LiteTabs.shown(tabs, REELS));
    }

    @Test
    public void aBarLiteBuiltIsRememberedInItsNextRun() {
        LiteSettingsForTests.set(LiteSettings.Toggle.HIDE_REELS_TAB, false);
        assertFalse(LiteTabs.built());
        LiteTabs.badges(counts());
        LiteTabs.shown(null, REELS);
        assertFalse("no list yet, so no bar from it", LiteTabs.built());
        LiteTabs.shown(new String[] {HOME_TAB}, REELS);
        assertTrue(LiteTabs.built());
        LiteTabs.startOverForTests();
        assertTrue("kept in Lite's Hushfacebook file", LiteTabs.built());
    }

    private static Map<Long, Integer> counts() {
        Map<Long, Integer> counts = new HashMap<>();
        counts.put(4748854339L, 3);
        counts.put(217974574879787L, 12);
        return counts;
    }

    private static String tab(String id, String name) {
        return "{\"surfaceId\":" + id + ",\"tabName\":\"" + name + "\",\"tabIconUrl\":\"https://static.xx.fbcdn.net/a.png\","
                + "\"selectedTabIconUrl\":\"https://static.xx.fbcdn.net/b.png\",\"useDotJewel\":false}";
    }
}
