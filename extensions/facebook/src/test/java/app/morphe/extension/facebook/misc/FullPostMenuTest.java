/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Open the full post menu (#629). On a post Facebook sorts for two steps, its sheet shows only Save
 * post (and Report or the AI info row) with a More options row that opens the rest. The holder's
 * flag for that, the one the sorting method writes, answers no with the switch on, so Facebook draws
 * the More options rows on the first sheet under the first page, the way it does when its own
 * presenter gate is off. Off, paused, with Post menu items out of the build, with no flag named or
 * with a holder of another shape, the sheet stays Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FullPostMenuTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for the enum that tags each row with a kind. */
    enum Kind { SEE_MORE, SEE_LESS, SAVE, REPORT, EDIT_POST, CAST }

    /** A row's metadata, whose A01 is the kind. */
    static final class Meta {
        Kind A01;

        Meta(Kind kind) {
            A01 = kind;
        }
    }

    /** A row of the menu, whose A07 holds its metadata. */
    static final class Row {
        final String title;
        Meta A07;

        Row(String title, Kind kind) {
            this.title = title;
            A07 = new Meta(kind);
        }

        @Override
        public String toString() {
            return title;
        }
    }

    /** The sorted sheet: rows of their own, the flags, then the third section, More options and the first page. */
    static final class Sheet {
        public Row A00;
        public Row A01;
        public boolean A04;
        public boolean A05;
        public final List<Row> A06 = new ArrayList<>();
        public final List<Row> A07 = new ArrayList<>();
        public final List<Row> A08 = new ArrayList<>();
    }

    /** A holder whose two step flag became a list, as a build that changed it would hand over. */
    static final class Changed {
        public final List<Row> A05 = new ArrayList<>();
        public final List<Row> A07 = new ArrayList<>();
        public final List<Row> A08 = new ArrayList<>();
    }

    private static final String META = Meta.class.getName();

    private final Row interested = new Row("Interested", Kind.SEE_MORE);
    private final Row notInterested = new Row("Not interested", Kind.SEE_LESS);
    private final Row save = new Row("Save post", Kind.SAVE);
    private final Row edit = new Row("Edit post", Kind.EDIT_POST);
    private final Row cast = new Row("Cast", Kind.CAST);

    /** Your own post's sheet as Facebook sorts it for two steps: Save post, then More options. */
    private Sheet twoSteps() {
        Sheet sheet = new Sheet();
        sheet.A00 = notInterested;
        sheet.A01 = interested;
        sheet.A05 = true;
        sheet.A08.add(save);
        sheet.A07.addAll(Arrays.asList(edit, cast));
        return sheet;
    }

    private static void arrange(Object holder) {
        PostMenuItems.arrange(holder, META, "A01", "A08", "A05");
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.POST_MENU_ITEMS + ":")) return line;
        }
        return null;
    }

    /** The sheet's rows stay where Facebook put them, whatever the flag says. */
    private void assertRowsKept(Sheet sheet) {
        assertSame(notInterested, sheet.A00);
        assertSame(interested, sheet.A01);
        assertEquals(Collections.singletonList(save), sheet.A08);
        assertEquals(Arrays.asList(edit, cast), sheet.A07);
        assertTrue(sheet.A06.isEmpty());
    }

    @After
    public void restore() {
        PatchFamilyForTests.reset();
        PauseForTests.resume();
        Settings.FULL_POST_MENU.resetToDefault();
        Settings.HIDDEN_POST_MENU_ITEMS.resetToDefault();
        Settings.SEEN_POST_MENU_ITEMS.resetToDefault();
        PostMenuItems.forgetForTests();
        HookStatus.clear();
    }

    @Test
    public void theSwitchStartsOff() {
        assertFalse(Settings.FULL_POST_MENU.defaultValue);
    }

    @Test
    public void onASheetInTwoStepsOpensWhole() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.FULL_POST_MENU.save(true);
        Sheet sheet = twoSteps();
        arrange(sheet);
        assertFalse("the sheet still opens in two steps", sheet.A05);
        // Facebook draws More options under the first page itself, so no row moves.
        assertRowsKept(sheet);
        String line = statusLine();
        assertNotNull(String.join("\n", HookStatus.report()), line);
        assertTrue(line, line.contains(PostMenuItems.FULL_MENU + " 1"));
    }

    @Test
    public void offTheSheetStaysInTwoSteps() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Sheet sheet = twoSteps();
        arrange(sheet);
        assertTrue(sheet.A05);
        assertRowsKept(sheet);
    }

    @Test
    public void aSheetInOneStepIsLeftAlone() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.FULL_POST_MENU.save(true);
        Sheet sheet = twoSteps();
        sheet.A05 = false;
        arrange(sheet);
        assertFalse(sheet.A05);
        assertRowsKept(sheet);
        String line = statusLine();
        assertTrue(String.valueOf(line), line == null || !line.contains(PostMenuItems.FULL_MENU));
    }

    @Test
    public void pausedTheSheetStaysInTwoSteps() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.FULL_POST_MENU.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        Sheet sheet = twoSteps();
        arrange(sheet);
        assertTrue(sheet.A05);
        assertRowsKept(sheet);
        assertTrue("the switch lost its saved value", Settings.FULL_POST_MENU.savedValue());
    }

    @Test
    public void withoutPostMenuItemsInTheBuildTheSheetStaysInTwoSteps() {
        PatchFamilyForTests.carry();
        Settings.FULL_POST_MENU.save(true);
        Sheet sheet = twoSteps();
        arrange(sheet);
        assertTrue(sheet.A05);
    }

    @Test
    public void noFlagNamedOrAnotherShapeLeavesTheSheetAndStillHides() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.FULL_POST_MENU.save(true);
        PostMenuItems.hide(Collections.singletonList("CAST"));

        // A build where the patch found no flag hands over none.
        Sheet sheet = twoSteps();
        PostMenuItems.arrange(sheet, META, "A01", "A08", null);
        assertTrue(sheet.A05);
        assertEquals("hiding stopped", Collections.singletonList(edit), sheet.A07);

        // A name the holder has no field of, or a field that isn't a flag.
        sheet = twoSteps();
        PostMenuItems.arrange(sheet, META, "A01", "A08", "A09");
        assertTrue(sheet.A05);
        assertEquals("hiding stopped", Collections.singletonList(edit), sheet.A07);
        sheet = twoSteps();
        PostMenuItems.arrange(sheet, META, "A01", "A08", "A06");
        assertTrue(sheet.A05);
        assertTrue(sheet.A06.isEmpty());

        Changed other = new Changed();
        other.A07.add(edit);
        PostMenuItems.arrange(other, META, "A01", "A08", "A05");
        assertTrue(other.A05.isEmpty());
        assertEquals(Collections.singletonList(edit), other.A07);
    }

    @Test
    public void withRowsPickedTheyStillLeaveTheWholeSheet() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.FULL_POST_MENU.save(true);
        PostMenuItems.hide(Arrays.asList("CAST", "SEE_LESS"));
        Sheet sheet = twoSteps();
        arrange(sheet);
        assertFalse(sheet.A05);
        assertNull("Not interested stayed", sheet.A00);
        assertNull("Interested stayed in its card", sheet.A01);
        // Interested alone goes on top of the first page, and More options keeps the rest.
        assertEquals(Arrays.asList(interested, save), sheet.A08);
        assertEquals(Collections.singletonList(edit), sheet.A07);
    }
}
