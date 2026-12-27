/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;

import java.util.ArrayList;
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
