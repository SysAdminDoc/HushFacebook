/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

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

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The buttons under a held reel (D#763): the hook gets Facebook's own list of them, leaves out only
 * the ones ticked as a long press button, and puts the rest in the order 3-dot menu order for reels
 * lists. A Save or Report ticked for the 3-dot menus leaves these alone, and untouched, paused or out
 * of the build the list is Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LongPressRowsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The buttons, named as 591's 0VBr and 589's 0VYR name them. */
    enum Button {
        SAVE, HIDE, REPORT, SHOW_MORE, SHOW_LESS, CLEAR_MODE, PLAYBACK, QUALITY, CAPTIONS, REELS_SOUND_SETTING, COPY_TEXT
    }

    private static List<Button> held() {
        return Collections.unmodifiableList(Arrays.asList(Button.SHOW_MORE, Button.SHOW_LESS, Button.SAVE,
                Button.CLEAR_MODE, Button.PLAYBACK, Button.REELS_SOUND_SETTING, Button.REPORT));
    }

    @Before
    @After
    public void restore() {
        PauseForTests.resume();
        PatchFamilyForTests.reset();
        Settings.HIDDEN_POST_MENU_ITEMS.resetToDefault();
        Settings.SEEN_POST_MENU_ITEMS.resetToDefault();
        Settings.MENU_ORDER.resetToDefault();
        PostMenuItems.forgetForTests();
        HookStatus.clear();
    }

    private static void inBuild() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
    }

    private static void reelOrder(String... kinds) {
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Arrays.asList(kinds)));
    }

    @Test
    public void untouchedTheListIsFacebooksAndItsButtonsAreRemembered() {
        inBuild();
        List<Button> buttons = held();
        assertSame(buttons, PostMenuItems.longPressRows(buttons));
        assertEquals("HOLD_SHOW_MORE,HOLD_SHOW_LESS,HOLD_SAVE,HOLD_CLEAR_MODE,HOLD_PLAYBACK,HOLD_REELS_SOUND_SETTING,"
                + "HOLD_REPORT", Settings.SEEN_POST_MENU_ITEMS.savedValue());
        String report = HookStatus.report().toString();
        assertFalse(report, report.contains(PostMenuItems.HOLD_HIDDEN) || report.contains(PostMenuItems.HOLD_ORDERED));
    }

    @Test
    public void onlyATickedLongPressButtonGoes() {
        inBuild();
        assertEquals(PostMenuItems.Hidden.SAVED,
                PostMenuItems.hide(Arrays.asList("HOLD_REPORT", "HOLD_SHOW_MORE")));
        assertEquals(Arrays.asList(Button.SHOW_LESS, Button.SAVE, Button.CLEAR_MODE, Button.PLAYBACK,
                Button.REELS_SOUND_SETTING), PostMenuItems.longPressRows(held()));
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(PostMenuItems.HOLD_HIDDEN + " 2"));
        assertTrue("a button kept out isn't offered any more, so it can't come back",
                PostMenuItems.choices().containsAll(Arrays.asList("HOLD_REPORT", "HOLD_SHOW_MORE")));
    }

    /** Someone who ticked these for the 3-dot menus before the long press had a list of its own. */
    @Test
    public void aRowTickedForTheMenusLeavesTheLongPressAlone() {
        inBuild();
        PostMenuItems.hide(Arrays.asList("SAVE", "REPORT", "SEE_LESS", "SEE_MORE", "CLEAR_MODE", "STORY_REPORT_1"));
        List<Button> buttons = held();
        assertSame(buttons, PostMenuItems.longPressRows(buttons));
    }

    @Test
    public void theReelOrderPutsItsButtonsFirst() {
        inBuild();
        reelOrder("REPORT", "PLAYBACK_SPEED", "SEE_LESS");
        // Interested isn't listed, so it stays among the rest, in Facebook's order.
        assertEquals(Arrays.asList(Button.REPORT, Button.PLAYBACK, Button.SHOW_LESS, Button.SHOW_MORE, Button.SAVE,
                Button.CLEAR_MODE, Button.REELS_SOUND_SETTING), PostMenuItems.longPressRows(held()));
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(PostMenuItems.HOLD_ORDERED + " 1"));
    }

    @Test
    public void hidingAndOrderingWorkTogether() {
        inBuild();
        reelOrder("SAVE", "CLEAR_MODE");
        PostMenuItems.hide(Collections.singletonList("HOLD_SAVE"));
        assertEquals(Arrays.asList(Button.CLEAR_MODE, Button.SHOW_MORE, Button.SHOW_LESS, Button.PLAYBACK,
                Button.REELS_SOUND_SETTING, Button.REPORT), PostMenuItems.longPressRows(held()));
    }

    @Test
    public void thePostMenusOrderLeavesTheLongPressAlone() {
        inBuild();
        Settings.MENU_ORDER.save(MenuOrder.stored(Arrays.asList("REPORT", "SAVE"), Collections.emptyList()));
        List<Button> buttons = held();
        assertSame(buttons, PostMenuItems.longPressRows(buttons));
    }

    /** Every button with a row in the reel menu follows that row's place; Reels sound has none. */
    @Test
    public void eachButtonHasTheReelMenusKind() {
        String[] places = {"SAVE", "HIDE", "REPORT", PostMenuItems.SEE_MORE, PostMenuItems.SEE_LESS, "CLEAR_MODE",
                MenuOrder.PLAYBACK_SPEED, PostMenuItems.QUALITY, "CAPTIONS_AND_TRANSLATIONS", null, MenuOrder.COPY_CAPTION};
        for (Button button : Button.values()) {
            assertEquals(button.name(), places[button.ordinal()], PostMenuItems.holdPlace(button.name()));
        }
        assertNull(PostMenuItems.holdPlace(null));
    }

    @Test
    public void pausedOrOutOfTheBuildTheListIsFacebooks() {
        PostMenuItems.hide(Collections.singletonList("HOLD_SAVE"));
        reelOrder("REPORT");
        List<Button> buttons = held();
        PatchFamilyForTests.carry();
        assertSame(buttons, PostMenuItems.longPressRows(buttons));
        assertEquals("a build without the patch wrote buttons down", "", Settings.SEEN_POST_MENU_ITEMS.savedValue());

        inBuild();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the list changed", buttons, PostMenuItems.longPressRows(buttons));
        PauseForTests.resume();
        assertEquals("the control: running, Save goes and Report leads", Button.REPORT,
                PostMenuItems.longPressRows(buttons).get(0));
        assertFalse(PostMenuItems.longPressRows(buttons).contains(Button.SAVE));
    }

    @Test
    public void aListOfOtherThingsOrNoneComesBackAsItIs() {
        inBuild();
        PostMenuItems.hide(Collections.singletonList("HOLD_SAVE"));
        List<Object> none = Collections.emptyList();
        assertSame(none, PostMenuItems.longPressRows(none));
        assertNull(PostMenuItems.longPressRows(null));
        List<Object> odd = Arrays.asList("SAVE", 5, null);
        assertSame(odd, PostMenuItems.longPressRows(odd));
        assertEquals("", Settings.SEEN_POST_MENU_ITEMS.savedValue());
    }

    @Test
    public void theLabelsSayWhereTheButtonIs() {
        assertEquals("Long press: Save", PostMenuItems.label("HOLD_SAVE"));
        assertEquals("Long press: Hide", PostMenuItems.label("HOLD_HIDE"));
        assertEquals("Long press: Interested", PostMenuItems.label("HOLD_SHOW_MORE"));
        assertEquals("Long press: Not interested", PostMenuItems.label("HOLD_SHOW_LESS"));
        assertEquals("Long press: Reels sound", PostMenuItems.label("HOLD_REELS_SOUND_SETTING"));
        assertEquals("a button Facebook adds later reads its name", "Long press: Send to tv",
                PostMenuItems.label("HOLD_SEND_TO_TV"));
        assertEquals("the menus' own row keeps its words", "Report", PostMenuItems.label("REPORT"));
    }

    /** The hide list offers a button once a reel was held, and the order lists, which it follows, don't. */
    @Test
    public void theHideListOffersTheButtonsAndTheOrderListsDont() {
        inBuild();
        assertFalse(PostMenuItems.choices().contains("HOLD_SAVE"));
        PostMenuItems.longPressRows(held());
        assertTrue(PostMenuItems.choices().contains("HOLD_SAVE"));
        for (boolean reel : new boolean[]{false, true}) {
            for (String kind : MenuOrder.choices(reel)) assertFalse(reel + ": " + kind, PostMenuItems.isHoldKind(kind));
        }
    }
}
