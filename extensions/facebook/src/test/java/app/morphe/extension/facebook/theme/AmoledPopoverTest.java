/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * #721: the Create (+) button's menu stayed gray on AMOLED. Its window paints its flipper with a
 * shape filled from the theme's popover attribute, #3B3C3E in dark mode, which no resolver answers.
 * The shape takes what route one gives a popover that asks one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AmoledPopoverTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** FDS's dark popover gray, which the Create menu's shape is filled with. */
    private static final int POPOVER_GRAY = 0xFF3B3C3E;

    /** What route one gives that gray as a popover: the near black a raised surface keeps over the page. */
    private static final int NEAR_BLACK = 0xFF1A1B1D;

    @Before
    public void darkMode() {
        DarkMode.answer(true);
    }

    @After
    public void restore() {
        Settings.AMOLED_FLAT_CARDS.resetToDefault();
        DarkMode.answer(true);
    }

    private static View flipper(Drawable background) {
        View view = new View(RuntimeEnvironment.getApplication());
        view.setBackground(background);
        return view;
    }

    private static GradientDrawable shape(int colour) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setStroke(2, colour);
        return shape;
    }

    /** The colour [drawable] paints in its middle, and at its stroke's edge. */
    private static int[] painted(Drawable drawable) {
        Bitmap bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, 20, 20);
        drawable.draw(new Canvas(bitmap));
        return new int[]{bitmap.getPixel(10, 10), bitmap.getPixel(0, 10)};
    }

    @Test
    public void theCreateMenusGrayTurnsNearBlack() {
        View view = flipper(shape(POPOVER_GRAY));
        AmoledTheme.popover(view);
        int[] colours = painted(view.getBackground());
        assertEquals("the fill", NEAR_BLACK, colours[0]);
        assertEquals("and its edge, drawn in the same gray", NEAR_BLACK, colours[1]);
    }

    @Test
    public void blackCardsMakeTheMenuBlack() {
        Settings.AMOLED_FLAT_CARDS.save(true);
        View view = flipper(shape(POPOVER_GRAY));
        AmoledTheme.popover(view);
        assertEquals(0xFF000000, painted(view.getBackground())[0]);
    }

    @Test
    public void lightModeKeepsFacebooksWhite() {
        DarkMode.answer(false);
        View view = flipper(shape(0xFFFFFFFF));
        AmoledTheme.popover(view);
        assertEquals(0xFFFFFFFF, painted(view.getBackground())[0]);
    }

    /** Another popover inflated from the same drawable keeps Facebook's own until its window asks too. */
    @Test
    public void onlyThisWindowsShapeChanges() {
        GradientDrawable first = shape(POPOVER_GRAY);
        Drawable second = first.getConstantState().newDrawable();
        AmoledTheme.popover(flipper(first));
        assertEquals(POPOVER_GRAY, painted(second)[0]);
    }

    @Test
    public void anotherBackgroundIsLeftAlone() {
        ColorDrawable plain = new ColorDrawable(POPOVER_GRAY);
        View view = flipper(plain);
        AmoledTheme.popover(view);
        assertSame(plain, view.getBackground());
        assertEquals(POPOVER_GRAY, painted(plain)[0]);
        AmoledTheme.popover(null);
    }
}
