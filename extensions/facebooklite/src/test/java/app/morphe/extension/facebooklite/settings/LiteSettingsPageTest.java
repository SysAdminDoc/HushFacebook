/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;

import app.morphe.extension.facebooklite.ads.ReelAds;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class LiteSettingsPageTest {
    @After
    public void tearDown() {
        LiteSettings.patchAllForTests(false);
        LiteSettings.useForTests(null);
        ReelAds.startOverForTests();
    }

    /**
     * Lite's light theme sets android:textColor on the theme itself (FBLiteThemeBaseLight: black), and a
     * theme's textColor outranks every text appearance, so the page drew black words on its dark dialog
     * (seen on an Android 12L emulator in light mode, 2026-12-27). A dark activity theme with a framework
     * text appearance applied to it puts a theme-level textColor in the same place, dark in the activity
     * and in the dialog theme alike.
     */
    @Test
    public void everyWordOnThePageReadsOverAThemeWithItsOwnDarkTextColor() {
        LiteSettings.patchAllForTests(true);
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class);
        controller.get().setTheme(android.R.style.Theme_DeviceDefault);
        Activity activity = controller.setup().get();
        activity.getTheme().applyStyle(android.R.style.TextAppearance_Material_Inverse, true);
        assertTrue("the stand-in theme gives plain text a dark color, as Lite's light theme does",
                Color.luminance(new TextView(activity).getCurrentTextColor()) < 0.2f);

        LiteSettingsPage.show(activity);

        AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
        Map<String, Integer> shown = new LinkedHashMap<>();
        for (TextView text : texts(dialog.getWindow().getDecorView(), new ArrayList<>())) {
            shown.put(text.getText().toString(), text.getCurrentTextColor());
        }
        List<String> expected = new ArrayList<>();
        expected.add(LiteSettingsPage.TITLE);
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
            expected.add(toggle.title);
            expected.add(toggle.summary);
        }
        expected.add("Done");
        int background = background();
        for (String words : expected) {
            assertTrue("the page shows \"" + words + "\": " + shown.keySet(), shown.containsKey(words));
            double contrast = contrast(shown.get(words), background);
            assertTrue("\"" + words + "\" reads on the page's #" + Integer.toHexString(background) + ": #"
                    + Integer.toHexString(shown.get(words)) + " is " + contrast + ":1; all " + hex(shown), contrast >= 4.5);
        }
    }

    /** TalkBack reads a switch by its own text, and the note under the tab switches goes once they work. */
    @Test
    public void eachSwitchCarriesItsNameAndTheTabNoteGoesOnceLiteBuildsItsBar() {
        LiteSettings.patchAllForTests(true);
        Map<String, Boolean> values = new HashMap<>();
        LiteSettings.useForTests(values);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();

        LiteSettingsPage.show(activity);
        List<TextView> shown = texts(ShadowDialog.getLatestDialog().getWindow().getDecorView(), new ArrayList<>());
        Map<String, Boolean> switches = new LinkedHashMap<>();
        boolean noted = false;
        for (TextView text : shown) {
            if (text instanceof Switch) switches.put(text.getText().toString(), ((Switch) text).isChecked());
            noted |= LiteSettingsPage.TABS_NOT_BUILT.contentEquals(text.getText());
        }
        Map<String, Boolean> expected = new LinkedHashMap<>();
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) expected.put(toggle.title, toggle.defaultValue);
        assertEquals("a switch per patch, at its default", expected, switches);
        assertTrue("the note shows until Lite builds its tab bar here", noted);

        values.put("hushfacebook_lite_tabs_built", true);
        LiteSettingsPage.show(activity);
        for (TextView text : texts(ShadowDialog.getLatestDialog().getWindow().getDecorView(), new ArrayList<>())) {
            assertFalse("the note is gone", LiteSettingsPage.TABS_NOT_BUILT.contentEquals(text.getText()));
        }
    }

    @Test
    public void theReelAdCountShowsOnlyOnceLiteMarkedOne() {
        LiteSettings.patchAllForTests(true);
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        assertFalse(shows(activity, "For bug reports"));
        ReelAds.reported(new Object[] {null, "first", "", ""});
        assertTrue(shows(activity, "For bug reports: Lite marked 1 reel as an ad since it opened."));
        ReelAds.reported(new Object[] {null, "second", "", ""});
        assertTrue(shows(activity, "For bug reports: Lite marked 2 reels as ads since it opened."));
        assertFalse("the ad's own key stays off the page", shows(activity, "second"));
    }

    private static boolean shows(Activity activity, String words) {
        LiteSettingsPage.show(activity);
        for (TextView text : texts(ShadowDialog.getLatestDialog().getWindow().getDecorView(), new ArrayList<>())) {
            if (text.getText().toString().contains(words)) return true;
        }
        return false;
    }

    @Test
    public void aTabSwitchSaysWhenTheBarChanges() {
        LiteSettings.patchAllForTests(true);
        LiteSettings.useForTests(new HashMap<>());
        LiteSettingsPage.show(Robolectric.buildActivity(Activity.class).setup().get());
        for (TextView text : texts(ShadowDialog.getLatestDialog().getWindow().getDecorView(), new ArrayList<>())) {
            if (!(text instanceof Switch)) continue;
            String title = text.getText().toString();
            boolean tabs = title.equals(LiteSettings.Toggle.HIDE_REELS_TAB.title) || title.equals(LiteSettings.Toggle.HIDE_TAB_BADGES.title);
            ((Switch) text).toggle();
            assertEquals(title, tabs ? LiteSettingsPage.SAVED_TABS : LiteSettingsPage.SAVED, ShadowToast.getTextOfLatestToast());
        }
        assertTrue(LiteSettings.get(LiteSettings.Toggle.HIDE_REELS_TAB));
        assertTrue(LiteSettings.get(LiteSettings.Toggle.HIDE_TAB_BADGES));
        assertFalse(LiteSettings.get(LiteSettings.Toggle.VIDEO_CONTROLS));
    }

    /** The dialog theme's background color, which its window draws behind the page. */
    private static int background() {
        ContextThemeWrapper dialogTheme = new ContextThemeWrapper(
                Robolectric.buildActivity(Activity.class).get(), LiteSettingsPage.THEME);
        TypedArray values = dialogTheme.obtainStyledAttributes(new int[] {android.R.attr.colorBackground});
        try {
            return values.getColor(0, 0);
        } finally {
            values.recycle();
        }
    }

    /** WCAG's contrast ratio between two opaque colors. */
    private static double contrast(int first, int second) {
        double a = Color.luminance(first) + 0.05;
        double b = Color.luminance(second) + 0.05;
        return Math.max(a, b) / Math.min(a, b);
    }

    private static String hex(Map<String, Integer> shown) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, Integer> entry : shown.entrySet()) {
            String words = entry.getKey();
            out.append(words, 0, Math.min(12, words.length())).append("=#").append(Integer.toHexString(entry.getValue())).append(' ');
        }
        return out.toString().trim();
    }

    private static List<TextView> texts(View view, List<TextView> found) {
        if (view.getVisibility() != View.VISIBLE) return found;
        if (view instanceof TextView && ((TextView) view).getText().length() > 0) found.add((TextView) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) texts(group.getChildAt(i), found);
        }
        return found;
    }
}
