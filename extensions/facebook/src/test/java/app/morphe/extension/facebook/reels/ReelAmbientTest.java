/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Ambient mode behind reels (#799): a reel whose video leaves bars gets a soft, dimmed copy of the
 * picture as its background, and its own background back when the switch goes off or the screen
 * leaves. A reel that fills the screen, or leaves a sliver too thin to see, keeps its own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelAmbientTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        ReelAmbient.resetForTests();
        Settings.REEL_AMBIENT.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void onlyAVideoThatLeavesBarsIsFilledAround() {
        Rect screen = new Rect(0, 0, 1080, 2340);
        assertTrue("a 16:9 video in a tall reel has bars above and below",
                ReelAmbient.bars(new Rect(0, 866, 1080, 1474), screen));
        assertTrue("a 9:16 video on a turned screen has bars at the sides",
                ReelAmbient.bars(new Rect(912, 0, 1428, 1080), new Rect(0, 0, 2340, 1080)));
        assertFalse("a reel that fills the screen got a background", ReelAmbient.bars(screen, screen));
        assertFalse("a 1% sliver got a background", ReelAmbient.bars(new Rect(0, 12, 1080, 2328), screen));
        assertFalse("an unmeasured reel got a background", ReelAmbient.bars(screen, new Rect()));
    }

    @Test
    public void theCopyIsTinyAndKeepsTheVideosShape() {
        assertArrayEquals(new int[]{16, 9}, ReelAmbient.tinySize(1920, 1080));
        assertArrayEquals(new int[]{16, 28}, ReelAmbient.tinySize(1080, 1920));
        assertArrayEquals("a very tall video is capped", new int[]{16, 48}, ReelAmbient.tinySize(100, 5000));
        assertArrayEquals("an unmeasured video gets a square", new int[]{16, 16}, ReelAmbient.tinySize(0, 0));
    }

    @Test
    public void softeningSpreadsABrightSpotAndLeavesFlatColorAlone() {
        int[] spot = new int[25];
        java.util.Arrays.fill(spot, Color.BLACK);
        spot[12] = Color.WHITE;
        ReelAmbient.soften(spot, 5, 5);
        assertTrue("the middle stayed full white", Color.red(spot[12]) < 255);
        assertTrue("the next pixel stayed black", Color.red(spot[11]) > 0);
        assertTrue("the corner got light from two pixels away", Color.red(spot[0]) > 0);
        assertEquals("alpha changed", 255, Color.alpha(spot[0]));

        int[] flat = new int[12];
        java.util.Arrays.fill(flat, 0xFF336699);
        ReelAmbient.soften(flat, 4, 3);
        for (int pixel : flat) assertEquals(0xFF336699, pixel);
    }

    @Test
    public void theReelGetsItsOwnBackgroundBackWhenTheSwitchGoesOffOrTheScreenLeaves() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout reel = new FrameLayout(activity);
        Drawable own = new ColorDrawable(Color.BLACK);
        reel.setBackground(own);
        activity.setContentView(reel);

        Settings.REEL_AMBIENT.save(true);
        ReelAmbient.show(reel, Bitmap.createBitmap(16, 28, Bitmap.Config.ARGB_8888));
        assertTrue("the picture didn't go behind the reel", reel.getBackground() instanceof LayerDrawable);
        assertTrue(ReelAmbient.showing(reel));
        ReelAmbient.show(reel, Bitmap.createBitmap(16, 28, Bitmap.Config.ARGB_8888));

        Settings.REEL_AMBIENT.save(false);
        ReelAmbient.lookAt(activity);
        assertSame("the switch went off and the reel kept the picture", own, reel.getBackground());
        assertFalse(ReelAmbient.showing(reel));

        Settings.REEL_AMBIENT.save(true);
        ReelAmbient.front(activity);
        ReelAmbient.show(reel, Bitmap.createBitmap(16, 28, Bitmap.Config.ARGB_8888));
        ReelAmbient.left(activity);
        assertSame("the screen left and the reel kept the picture", own, reel.getBackground());
    }
}
