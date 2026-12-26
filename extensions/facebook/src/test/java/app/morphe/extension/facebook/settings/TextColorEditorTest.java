/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

import java.util.EnumSet;

import app.morphe.extension.facebook.theme.TextColors;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Text and splash colors' rows (#721): one per part under Appearance, each opening the slider editor,
 * whose Save keeps the code the part reads, and whose Facebook's color saves the row blank.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class TextColorEditorTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.TEXT_COLORS);
        ShadowAlertDialog.reset();
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        for (TextColors.Part part : TextColors.Part.values()) TextColors.setting(part).resetToDefault();
        ShadowToast.reset();
    }

    private static HushfacebookPreferenceFragment page(ActivityController<Activity> controller) {
        HushfacebookPreferenceFragment page = new HushfacebookPreferenceFragment();
        controller.get().getFragmentManager().beginTransaction().add(android.R.id.content, page).commitNow();
        return page;
    }

    private static ValueRows.TextColorRow row(HushfacebookPreferenceFragment page, TextColors.Part part) {
        ValueRows.TextColorRow row = (ValueRows.TextColorRow) page.findPreference(TextColors.setting(part).key);
        assertNotNull("the page has no row for " + part, row);
        return row;
    }

    @Test
    public void eachPartHasItsRowStartingOnFacebooksColor() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            for (TextColors.Part part : TextColors.Part.values()) {
                ValueRows.TextColorRow row = row(page, part);
                assertEquals(HushfacebookPreferenceFragment.textColorTitle(part), String.valueOf(row.getTitle()));
                assertEquals(part, row.part);
                assertEquals("Facebook's color. Tap to pick one.", String.valueOf(row.getSummary()));
                assertNotNull("a tap opens the slider editor", row.editor);
            }
        }
    }

    @Test
    public void saveKeepsTheCodeThePartReads() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            ValueRows.TextColorRow row = row(page, TextColors.Part.SPLASH_LOGO);
            AlertDialog dialog = TextColorEditor.show(page, controller.get(), row);
            assertNotNull(dialog);
            assertEquals("Splash screen logo color", String.valueOf(Shadows.shadowOf(dialog).getTitle()));
            AccentCustomEditor.Picker picker = findPicker(dialog.getWindow().getDecorView());
            assertNotNull(picker);
            assertEquals("the sliders start on Facebook's blue", "#0866FF", picker.code.getText().toString());
            picker.bars[0].setProgress(0x2E);
            picker.bars[1].setProgress(0xCC);
            picker.bars[2].setProgress(0x71);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();

            assertFalse(dialog.isShowing());
            assertEquals("#2ECC71", Settings.SPLASH_LOGO_COLOR.savedValue());
            assertEquals("#2ECC71", row.getText());
            assertTrue(String.valueOf(row.getSummary()), String.valueOf(row.getSummary()).contains("#2ECC71"));
            assertEquals("no other row took it", "", Settings.POST_TEXT_COLOR.savedValue());

            // The next time, the sliders start on the saved color, and Facebook's color saves the row blank.
            AlertDialog again = TextColorEditor.show(page, controller.get(), row);
            assertNotNull(again);
            assertEquals("#2ECC71", findPicker(again.getWindow().getDecorView()).code.getText().toString());
            again.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
            assertFalse(again.isShowing());
            assertEquals("", Settings.SPLASH_LOGO_COLOR.savedValue());
            assertEquals("Facebook's color. Tap to pick one.", String.valueOf(row.getSummary()));
        }
    }

    @Test
    public void aHalfTypedCodeIsNotSaved() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            ValueRows.TextColorRow row = row(page, TextColors.Part.NAME);
            AlertDialog dialog = TextColorEditor.show(page, controller.get(), row);
            assertNotNull(dialog);
            findPicker(dialog.getWindow().getDecorView()).code.setText("#2EC");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue("the editor stays open", dialog.isShowing());
            assertEquals("Type a six-digit color code, like #2ECC71.", ShadowToast.getTextOfLatestToast());
            assertEquals("", Settings.NAME_COLOR.savedValue());
        }
    }

    @Test
    public void withoutThePatchThereAreNoRows() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.MARK_COLORS);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            for (TextColors.Part part : TextColors.Part.values()) {
                assertNull(part + " has a row", page.findPreference(TextColors.setting(part).key));
            }
        }
    }

    private static AccentCustomEditor.Picker findPicker(View root) {
        Object tag = root.getTag();
        if (tag instanceof AccentCustomEditor.Picker) return (AccentCustomEditor.Picker) tag;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                AccentCustomEditor.Picker found = findPicker(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
