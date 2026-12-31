/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Fix dark text in dark mode (#806). The rows are Android's own spinner layouts on its Material
 * Light theme, the way Facebook's adapter inflates them, and the screen answers isDarkMode as
 * Facebook's base Activity does. On a dark screen the picker's row, and a list row in a dialog that
 * is dark itself, come back light. In light mode, off, paused, in a list on Android's light popup,
 * or in a color the JavaScript named, the row keeps the color it came with.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PickerTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Facebook's base Activity, as far as this asks it. */
    public static class Screen extends Activity {
        boolean dark = true;

        public final boolean isDarkMode() {
            return dark;
        }
    }

    /** A screen that isn't Facebook's. */
    public static final class OtherScreen extends Activity {
    }

    private Screen screen;
    private Context facebook;

    @Before
    public void start() {
        HookStatus.clear();
        Settings.READABLE_PICKERS.save(true);
        screen = Robolectric.buildActivity(Screen.class).get();
        facebook = light(screen);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.READABLE_PICKERS.resetToDefault();
        DarkMode.answer(true);
        HookStatus.clear();
    }

    private static Context light(Context base) {
        return new ContextThemeWrapper(base, android.R.style.Theme_Material_Light_NoActionBar);
    }

    /** A row as Facebook's adapter hands one back when the JavaScript named no color: its color is its tag. */
    private static TextView row(Context context, int layout) {
        TextView row = (TextView) LayoutInflater.from(context).inflate(layout, null, false);
        row.setTag(row.getTextColors());
        return row;
    }

    private static TextView closed(Context context) {
        return row(context, android.R.layout.simple_spinner_item);
    }

    private static TextView listed(Context context) {
        return row(context, android.R.layout.simple_spinner_dropdown_item);
    }

    private static String status() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.FORCE_DARK_MODE + ":")) return line;
        }
        return "";
    }

    @Test
    public void thePickersRowIsLightOnADarkScreen() {
        TextView row = closed(facebook);
        assertFalse("Android's row isn't dark, so there's nothing to fix", PickerText.isLight(row.getCurrentTextColor()));
        PickerText.closedRow(row, new Spinner(facebook));
        assertEquals("Facebook's own light text", PickerText.DARK_MODE_TEXT, row.getCurrentTextColor());
        assertTrue(status(), status().contains(PickerText.CLOSED_ROW + " 1"));

        int disabled = row.getTextColors().getColorForState(new int[]{-android.R.attr.state_enabled}, 0);
        assertEquals("a disabled picker is the same light text", PickerText.DARK_MODE_TEXT & 0xFFFFFF, disabled & 0xFFFFFF);
        assertTrue("only fainter", Color.alpha(disabled) < 0xFF);
    }

    /** Most of Facebook's screens name a text color its dark style makes light, and the row takes that one. */
    @Test
    public void aScreenWithALightTextColorOfItsOwnGivesTheRowThatOne() {
        Context themed = new ContextThemeWrapper(screen, android.R.style.Theme_Material_NoActionBar);
        TextView row = new TextView(themed);
        row.setTextColor(ColorStateList.valueOf(0xDE000000));
        row.setTag(row.getTextColors());
        PickerText.closedRow(row, new Spinner(themed));
        assertEquals("the theme's own primary text", Color.WHITE, row.getCurrentTextColor());
    }

    @Test
    public void inLightModeOffOrPausedTheRowKeepsItsColor() {
        assertFalse("the switch starts off", Settings.READABLE_PICKERS.defaultValue);

        screen.dark = false;
        assertUnchanged("light mode");
        screen.dark = true;
        Settings.READABLE_PICKERS.save(false);
        assertUnchanged("off");
        Settings.READABLE_PICKERS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertUnchanged("paused");
    }

    private void assertUnchanged(String when) {
        TextView row = closed(facebook);
        ColorStateList own = row.getTextColors();
        PickerText.closedRow(row, new Spinner(facebook));
        assertEquals(when + ": the picker's row changed", own, row.getTextColors());
        TextView listed = listed(facebook);
        own = listed.getTextColors();
        PickerText.listRow(listed, new ListView(new ContextThemeWrapper(facebook, android.R.style.Theme_Material_Dialog_Alert)));
        assertEquals(when + ": a list row changed", own, listed.getTextColors());
    }

    @Test
    public void aColorTheJavaScriptNamedStays() {
        TextView row = closed(facebook);
        row.setTextColor(0xFF102030);
        PickerText.closedRow(row, new Spinner(facebook));
        assertEquals(0xFF102030, row.getCurrentTextColor());
    }

    /** Facebook puts a row it uses again back in its tag's color, and the hook runs again after that. */
    @Test
    public void aRowUsedAgainTurnsLightAgain() {
        TextView row = closed(facebook);
        PickerText.closedRow(row, new Spinner(facebook));
        row.setTextColor((ColorStateList) row.getTag());
        PickerText.closedRow(row, new Spinner(facebook));
        assertEquals(PickerText.DARK_MODE_TEXT, row.getCurrentTextColor());
    }

    @Test
    public void aListInADarkDialogTakesTheDialogsText() {
        TextView row = listed(facebook);
        assertFalse(PickerText.isLight(row.getCurrentTextColor()));
        PickerText.listRow(row, new ListView(new ContextThemeWrapper(facebook, android.R.style.Theme_Material_Dialog_Alert)));
        assertTrue("the row stayed dark in a dark dialog", PickerText.isLight(row.getCurrentTextColor()));
        assertTrue(status(), status().contains(PickerText.LIST_ROW + " 1"));
    }

    /** Dark text on these is what's readable, so it has to stay. */
    @Test
    public void aListOnALightDialogOrPopupKeepsItsDarkText() {
        TextView inDialog = listed(facebook);
        ColorStateList own = inDialog.getTextColors();
        PickerText.listRow(inDialog,
                new ListView(new ContextThemeWrapper(facebook, android.R.style.Theme_Material_Light_Dialog_Alert)));
        assertEquals("a light dialog", own, inDialog.getTextColors());

        // The popup under a picker is built on the screen's own context, and Android keeps it light.
        TextView inPopup = listed(facebook);
        own = inPopup.getTextColors();
        PickerText.listRow(inPopup, new ListView(facebook));
        assertEquals("a popup", own, inPopup.getTextColors());
    }

    @Test
    public void aScreenThatCantSayStaysAndIsReported() {
        Context other = light(Robolectric.buildActivity(OtherScreen.class).get());
        TextView row = closed(other);
        ColorStateList own = row.getTextColors();
        PickerText.closedRow(row, new Spinner(other));
        assertEquals(own, row.getTextColors());
        assertTrue(status(), HookStatus.missing(FamilyNames.FORCE_DARK_MODE).toString().contains(PickerText.DARK_SCREEN));
    }

    /** React can build a page before there's a screen for it. Then Facebook's answer for the app decides. */
    @Test
    public void withoutAScreenFacebooksAnswerForTheAppDecides() {
        Context app = light(RuntimeEnvironment.getApplication());
        DarkMode.answer(false);
        TextView row = closed(app);
        ColorStateList own = row.getTextColors();
        PickerText.closedRow(row, new Spinner(app));
        assertEquals("light mode", own, row.getTextColors());
        DarkMode.answer(true);
        PickerText.closedRow(row, new Spinner(app));
        assertEquals("dark mode", PickerText.DARK_MODE_TEXT, row.getCurrentTextColor());
    }

    @Test
    public void nothingToColorIsLeftAlone() {
        PickerText.closedRow(null, null);
        PickerText.listRow(null, null);
        TextView untagged = new TextView(facebook);
        ColorStateList own = untagged.getTextColors();
        PickerText.closedRow(untagged, null);
        assertNotNull(own);
        assertEquals(own, untagged.getTextColors());
        assertTrue(status(), HookStatus.missing(FamilyNames.FORCE_DARK_MODE).isEmpty());
    }
}
