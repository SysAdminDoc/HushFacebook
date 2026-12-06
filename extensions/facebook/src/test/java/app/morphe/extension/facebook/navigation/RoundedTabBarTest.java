/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.animation.ValueAnimator;
import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Rounded tab bar (#344): the tab bar at the bottom is clipped to a pill around its row of tabs and
 * drawn 90% of its size with the pill's bottom 8 dp over the row's, and off, paused, before the
 * settings or with the bar at the top it's Facebook's own shape. The screen is a 720 by 1600 phone
 * at mdpi with a 176 pixel holder at the bottom: a 2 pixel line, the 112 pixel row of tabs and the
 * 62 pixels it keeps over the navigation bar.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RoundedTabBarTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        Settings.ROUNDED_TAB_BAR.save(true);
    }

    @After
    public void restore() {
        RoundedTabBar.insetsForTests = null;
        PauseForTests.resume();
        Settings.ROUNDED_TAB_BAR.resetToDefault();
        Settings.GLASS_TAB_BAR.resetToDefault();
        Settings.TAB_COLOR.resetToDefault();
        Settings.TAB_BAR_WIDTH.resetToDefault();
        Settings.TAB_BAR_HEIGHT.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    private static Rect outlineOf(RoundedTabBarForTests screen, float[] radius) {
        Outline outline = new Outline();
        screen.holder.getOutlineProvider().getOutline(screen.holder, outline);
        Rect box = new Rect();
        assertTrue("the outline is a rounded box", outline.getRect(box));
        radius[0] = outline.getRadius();
        return box;
    }

    @Test
    public void theSwitchStartsOffShowsWithoutARestartAndBelongsToTheTabBarFamily() {
        Settings.ROUNDED_TAB_BAR.resetToDefault();
        assertFalse(Settings.ROUNDED_TAB_BAR.get());
        assertFalse("a change shows on the next frame", Settings.ROUNDED_TAB_BAR.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.ROUNDED_TAB_BAR));
        assertFalse(RoundedTabBar.on());
    }

    @Test
    public void theBarAtTheBottomBecomesAPillAroundItsRowAndGetsItsShapeBack() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        ViewOutlineProvider facebooks = screen.holder.getOutlineProvider();
        screen.shaper.update();

        assertTrue("the holder is clipped", screen.holder.getClipToOutline());
        float[] radius = new float[1];
        assertEquals("the pill is the row of tabs, not the line or the strip under it",
                new Rect(0, 2, 720, 114), outlineOf(screen, radius));
        assertEquals("its ends are half its height", 56f, radius[0], 0.01f);
        assertEquals(RoundedTabBar.SCALE, screen.holder.getScaleX(), 0f);
        assertEquals(RoundedTabBar.SCALE, screen.holder.getScaleY(), 0f);
        assertEquals("scaled about the row's middle", 360f, screen.holder.getPivotX(), 0.01f);
        // 114 - 8 / 0.1: the row's bottom, 114, lands at 106, 8 dp over it.
        assertEquals(34f, screen.holder.getPivotY(), 0.01f);
        float bottom = screen.holder.getPivotY() + RoundedTabBar.SCALE * (114 - screen.holder.getPivotY());
        assertEquals(106f, bottom, 0.01f);
        assertEquals("the row of tabs itself keeps its size", 1f, screen.tabBar.getScaleX(), 0f);
        assertEquals("a line above the row is clipped away, not faded", 1f, screen.line.getAlpha(), 0f);

        Rect pill = new Rect();
        assertEquals(50.5f, RoundedTabBar.pillInWindow(screen.holder, pill), 0.6f);
        Rect expected = new Rect(36, 1429, 684, 1530);
        expected.offset(0, screen.windowTop());
        assertEquals("648 of the row's 720 pixels, in the middle", expected, pill);
        assertTrue(statusLine(), statusLine().contains(RoundedTabBar.ROUNDED + " 1"));

        // More frames keep it, counted once.
        screen.shaper.update();
        screen.shaper.update();
        assertTrue(statusLine(), statusLine().contains(RoundedTabBar.ROUNDED + " 1"));

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.shaper.update();
        assertFalse(screen.holder.getClipToOutline());
        assertSame(facebooks, screen.holder.getOutlineProvider());
        assertEquals(1f, screen.holder.getScaleX(), 0f);
        assertEquals(1f, screen.holder.getScaleY(), 0f);
        assertFalse("the pivot is the middle again", screen.holder.isPivotSet());
        assertEquals(0f, RoundedTabBar.pillInWindow(screen.holder, pill), 0f);
        assertTrue(statusLine(), statusLine().contains(RoundedTabBar.GIVEN_BACK + " 1"));

        Settings.ROUNDED_TAB_BAR.save(true);
        screen.shaper.update();
        assertTrue("on again, it's a pill again", screen.holder.getClipToOutline());
    }

    /** #425: Tab bar width scales the whole pill evenly, and Tab bar height trims it around the icons. */
    @Test
    public void widthScalesThePillEvenlyAndHeightTrimsIt() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        Settings.TAB_BAR_WIDTH.save("80");
        Settings.TAB_BAR_HEIGHT.save("70");
        screen.shaper.update();

        assertEquals(0.8f, screen.holder.getScaleX(), 0f);
        assertEquals("both ways, so the icons keep their shape", 0.8f, screen.holder.getScaleY(), 0f);
        float[] radius = new float[1];
        // 30% of the row's 112 pixels, 17 off its top and 17 off its bottom.
        assertEquals(new Rect(0, 19, 720, 97), outlineOf(screen, radius));
        assertEquals("its ends are still half its height", 39f, radius[0], 0.01f);
        float rowBottom = screen.holder.getPivotY() + 0.8f * (114 - screen.holder.getPivotY());
        assertEquals("the row's bottom still lands 8 dp over it", 106f, rowBottom, 0.01f);
        assertEquals("the row of tabs itself keeps its size", 1f, screen.tabBar.getScaleX(), 0f);
        Rect pill = new Rect();
        RoundedTabBar.pillInWindow(screen.holder, pill);
        Rect expected = new Rect(72, 1454, 648, 1516);
        expected.offset(0, screen.windowTop());
        assertEquals("the frost follows the trimmed pill, 576 of 720 pixels wide", expected, pill);

        // Full width: nothing scaled, so nothing lifted, and the whole row.
        Settings.TAB_BAR_WIDTH.save("100");
        Settings.TAB_BAR_HEIGHT.save("");
        screen.shaper.update();
        assertEquals(1f, screen.holder.getScaleX(), 0f);
        assertEquals(1f, screen.holder.getScaleY(), 0f);
        assertEquals(new Rect(0, 2, 720, 114), outlineOf(screen, radius));

        // A number past either end is held to it, and blank is the stock pill again.
        assertEquals(RoundedTabBar.MIN_WIDTH, RoundedTabBar.widthPercent("20"));
        assertEquals(130, RoundedTabBar.MAX_HEIGHT);
        assertEquals(RoundedTabBar.MAX_HEIGHT, RoundedTabBar.heightPercent("150"));
        assertEquals(RoundedTabBar.MIN_HEIGHT, RoundedTabBar.heightPercent("0"));
        assertEquals(RoundedTabBar.DEFAULT_WIDTH, RoundedTabBar.widthPercent("x"));
        Settings.TAB_BAR_WIDTH.save("");
        screen.shaper.update();
        assertEquals(RoundedTabBar.SCALE, screen.holder.getScaleX(), 0f);
        assertEquals(34f, screen.holder.getPivotY(), 0.01f);
    }

    /**
     * #425: a Tab bar height past 100 grows the pill. The row has 2 pixels over it, the line, and
     * the 62 pixel strip under it, so it takes those 2 above, fades the line it now covers, and
     * puts the rest below. The icons stay where they were.
     */
    @Test
    public void heightPastAHundredGrowsThePillIntoTheBarsRoom() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        screen.shaper.update();
        float pivot = screen.holder.getPivotY();
        float[] radius = new float[1];

        Settings.TAB_BAR_HEIGHT.save("120");
        screen.shaper.update();
        // 20% of 112 is 22: 2 above, where the line was, and 20 into the strip.
        assertEquals(new Rect(0, 0, 720, 134), outlineOf(screen, radius));
        assertEquals("its ends are half its new height", 67f, radius[0], 0.01f);
        assertEquals("the line the pill now covers is faded", 0f, screen.line.getAlpha(), 0f);
        assertEquals("scaled about the same point, so the icons don't move", pivot, screen.holder.getPivotY(), 0f);
        assertEquals("the row of tabs itself keeps its size", 1f, screen.tabBar.getScaleX(), 0f);
        Rect pill = new Rect();
        RoundedTabBar.pillInWindow(screen.holder, pill);
        assertEquals("the frost follows the taller pill, 120.6 pixels tall", 121, pill.height());

        Settings.TAB_BAR_HEIGHT.save("130");
        screen.shaper.update();
        assertEquals(new Rect(0, 0, 720, 146), outlineOf(screen, radius));

        // Room on both sides: half each.
        Rect row = new Rect(0, 40, 100, 140);
        RoundedTabBar.grow(row, 120, 0, 200);
        assertEquals(new Rect(0, 30, 100, 150), row);
        // No room under it: all above, as far as there's room.
        row.set(0, 10, 100, 110);
        RoundedTabBar.grow(row, 130, 0, 110);
        assertEquals(new Rect(0, 0, 100, 110), row);
        // 100 and under leave it to the trim.
        row.set(0, 10, 100, 110);
        RoundedTabBar.grow(row, 100, 0, 200);
        assertEquals(new Rect(0, 10, 100, 110), row);
    }

    /** #383: the selected tab gets a spot behind it that follows the selection and goes with the pill. */
    @Test
    public void theSelectedTabGetsASpotThatFollowsItAndGoesWithThePill() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        screen.tabBar.removeAllViews();
        FrameLayout[] tabs = new FrameLayout[6];
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = new FrameLayout(screen.activity);
            tabs[i].addView(new View(screen.activity), new FrameLayout.LayoutParams(48, 48, Gravity.CENTER));
            screen.tabBar.addView(tabs[i], new LinearLayout.LayoutParams(120, 112));
        }
        Drawable ripple = new ColorDrawable(0x00000000);
        tabs[0].setBackground(ripple);
        tabs[0].setSelected(true);
        screen.layOut();
        screen.shaper.update();

        assertTrue("selecting the tab selected its icon too", tabs[0].getChildAt(0).isSelected());
        assertTrue("a layer over the tab's own background", tabs[0].getBackground() instanceof LayerDrawable);
        LayerDrawable layers = (LayerDrawable) tabs[0].getBackground();
        assertSame(ripple, layers.getDrawable(0));
        RoundedTabBar.Spot spot = (RoundedTabBar.Spot) layers.getDrawable(1);
        assertEquals("4 px in at each side, 7 px in above and below, at mdpi", new Rect(4, 7, 116, 105), spot.area);
        assertNull("the icon keeps its own", tabs[0].getChildAt(0).getBackground());
        assertTrue("the other tabs wear a spot too", tabs[1].getBackground() instanceof RoundedTabBar.Spot);
        assertTrue("an empty one", ((RoundedTabBar.Spot) tabs[1].getBackground()).area.isEmpty());

        tabs[0].setSelected(false);
        tabs[3].setSelected(true);
        screen.shaper.update();
        assertSame("the tab left behind keeps its layers", layers, tabs[0].getBackground());
        assertTrue("with its spot emptied", spot.area.isEmpty());
        assertTrue("a tab with none gets the spot alone", tabs[3].getBackground() instanceof RoundedTabBar.Spot);
        assertFalse(((RoundedTabBar.Spot) tabs[3].getBackground()).area.isEmpty());

        tabs[3].setSelected(false);
        screen.shaper.update();
        assertTrue("nothing selected, no spot", ((RoundedTabBar.Spot) tabs[3].getBackground()).area.isEmpty());

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.shaper.update();
        assertSame("off, each tab is Facebook's again", ripple, tabs[0].getBackground());
        assertNull(tabs[3].getBackground());
        assertFalse(screen.holder.getClipToOutline());
    }

    /**
     * #412: the tab's own background is Facebook's press ripple. Putting the layers on the tab makes
     * the view let go of the background they replace, which is that same ripple, so it has to be
     * hooked back into the layers or its fade can't redraw the tab and it freezes as a grey square.
     */
    @Test
    public void theTabsOwnRippleStillRedrawsTheTabUnderTheSpot() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        screen.tabBar.removeAllViews();
        FrameLayout[] tabs = new FrameLayout[5];
        Drawable[] ripples = new Drawable[tabs.length];
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = new FrameLayout(screen.activity);
            ripples[i] = new ColorDrawable(0x22000000);
            tabs[i].setBackground(ripples[i]);
            screen.tabBar.addView(tabs[i], new LinearLayout.LayoutParams(144, 112));
        }
        tabs[1].setSelected(true);
        screen.layOut();
        screen.shaper.update();

        LayerDrawable layers = (LayerDrawable) tabs[1].getBackground();
        assertSame(ripples[1], layers.getDrawable(0));
        assertSame("the ripple under the spot redraws through the layers", layers, ripples[1].getCallback());
        assertSame("and the layers through the tab", tabs[1], layers.getCallback());
        assertEquals("the ripple shows whenever the layers holding it do", layers.isVisible(), ripples[1].isVisible());

        // Every tab got its layers at once. Going along the row and back swaps none of them, since a
        // swap as a tap selects a tab left its press highlight behind as a grey square.
        Drawable[] worn = new Drawable[tabs.length];
        for (int i = 0; i < tabs.length; i++) {
            worn[i] = tabs[i].getBackground();
            assertTrue("tab " + i + " wears the layers", worn[i] instanceof LayerDrawable);
            assertSame("tab " + i + "'s ripple redraws through them", worn[i], ripples[i].getCallback());
        }
        for (int next : new int[]{2, 3, 4, 0, 1}) {
            for (FrameLayout tab : tabs) tab.setSelected(false);
            tabs[next].setSelected(true);
            screen.shaper.update();
            for (int i = 0; i < tabs.length; i++) {
                assertSame("after selecting tab " + next + ", tab " + i + " keeps its layers", worn[i], tabs[i].getBackground());
                assertSame("and its ripple redraws through them", worn[i], ripples[i].getCallback());
                RoundedTabBar.Spot spot = (RoundedTabBar.Spot) ((LayerDrawable) worn[i]).getDrawable(1);
                assertEquals("tab " + i + "'s spot shows only while it's selected", i == next, !spot.area.isEmpty());
            }
        }

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.shaper.update();
        for (int i = 0; i < tabs.length; i++) {
            assertSame("off, tab " + i + " has its ripple back", ripples[i], tabs[i].getBackground());
            assertSame("and it redraws the tab", tabs[i], ripples[i].getCallback());
        }
    }

    /**
     * #383: 585 draws its 2 pixel line over the top of the row of tabs, inside the pill, as a hard
     * edge. The pill fades it, a frame that puts it back fades it again, and off it's Facebook's.
     */
    @Test
    public void theLineFacebookDrawsOverTheRowFadesWithThePillAndComesBack() {
        RoundedTabBarForTests screen = RoundedTabBarForTests.lineOverTheRow();
        screen.line.setAlpha(0.8f);
        screen.shaper.update();

        float[] radius = new float[1];
        assertEquals("the pill is the row, with the line inside it", new Rect(0, 0, 720, 112), outlineOf(screen, radius));
        assertEquals("the line is faded", 0f, screen.line.getAlpha(), 0f);
        assertEquals("the strip under the row isn't a line", 1f, screen.strip.getAlpha(), 0f);

        screen.line.setAlpha(0.8f);
        screen.shaper.update();
        assertEquals("a frame after Facebook set it again fades it again", 0f, screen.line.getAlpha(), 0f);

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.shaper.update();
        assertFalse(screen.holder.getClipToOutline());
        assertEquals("off, the line has Facebook's alpha back", 0.8f, screen.line.getAlpha(), 0f);
    }

    /** #383: the spot takes a picked Selected tab color over the theme's blue, at the spot's own alpha. */
    @Test
    public void theSpotTakesThePickedSelectedTabColor() {
        int themed = 0x3300897B;
        assertEquals("nothing picked, the theme's blue", themed, RoundedTabBar.spotColor(themed, true));
        Settings.TAB_COLOR.save("#FF8800");
        assertEquals("picked, its colour at the spot's alpha", 0x33FF8800, RoundedTabBar.spotColor(themed, true));
        assertEquals("without Badge and logo colors in the build, the pick is ignored", themed,
                RoundedTabBar.spotColor(themed, false));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, the theme's blue", themed, RoundedTabBar.spotColor(themed, true));
        PauseForTests.resume();

        RoundedTabBar.Spot spot = new RoundedTabBar.Spot();
        spot.area.set(0, 0, 40, 20);
        spot.draw(new Canvas(Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)));
        assertEquals("a build with neither theme nor marks draws Facebook's faint blue", RoundedTabBar.SPOT_COLOR, spot.paintColor());
    }

    @Test
    public void aRowThatMovesInItsHolderMovesThePill() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        screen.shaper.update();
        screen.line.getLayoutParams().height = 10;
        screen.line.requestLayout();
        screen.layOut();
        screen.shaper.update();
        float[] radius = new float[1];
        assertEquals(new Rect(0, 10, 720, 122), outlineOf(screen, radius));
        assertEquals(122f - 80f, screen.holder.getPivotY(), 0.01f);
    }

    private static WindowInsets navigationBar(int height) {
        return new WindowInsets.Builder().setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, height)).build();
    }

    @Test
    public void aRowLaidOutOverTheNavigationBarEndsAboveIt() {
        RoundedTabBar.insetsForTests = navigationBar(62);
        RoundedTabBarForTests screen = new RoundedTabBarForTests(true);
        screen.shaper.update();
        float[] radius = new float[1];
        assertEquals("the pill ends where the navigation bar starts, the feed shows around the handle",
                new Rect(0, 2, 720, 114), outlineOf(screen, radius));
        assertEquals(56f, radius[0], 0.01f);
        assertEquals("8 dp over the end of the tabs, not the end of the row", 34f, screen.holder.getPivotY(), 0.01f);

        screen.holder.setTranslationY(120);
        screen.shaper.update();
        assertEquals("scroll-away sliding the bar down keeps the pill's size",
                new Rect(0, 2, 720, 114), outlineOf(screen, radius));

        RoundedTabBar.insetsForTests = navigationBar(0);
        screen.shaper.update();
        assertEquals("no navigation bar, the whole row", new Rect(0, 2, 720, 176), outlineOf(screen, radius));
    }

    @Test
    public void seeThroughFrostStaysInsideThePill() {
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        int top = screen.windowTop();
        Rect pill = new Rect();
        Rect area = new Rect(0, top + 1424, 720, top + 1600);
        assertEquals("not a pill yet, the frost keeps its box", 0f,
                TranslucentBars.keepInPill(area, screen.holder, pill), 0f);
        assertEquals(new Rect(0, top + 1424, 720, top + 1600), area);

        screen.shaper.update();
        assertEquals("the frost's corners are the pill's", 50.5f,
                TranslucentBars.keepInPill(area, screen.holder, pill), 0.6f);
        assertEquals(new Rect(36, top + 1429, 684, top + 1530), area);

        Rect above = new Rect(0, top, 720, top + 100);
        TranslucentBars.keepInPill(above, screen.holder, pill);
        assertTrue("frost away from the pill draws nothing", above.isEmpty());
    }

    @Test
    public void pausedBeforeTheSettingsOrAtTheTopTheBarIsFacebooks() {
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            RoundedTabBarForTests screen = new RoundedTabBarForTests();
            screen.shaper.update();
            PauseForTests.pause(why);
            screen.shaper.update();
            assertFalse("paused by " + why, screen.holder.getClipToOutline());
            assertEquals("paused by " + why, 1f, screen.holder.getScaleX(), 0f);
            PauseForTests.resume();
        }

        RoundedTabBarForTests early = new RoundedTabBarForTests();
        SettingsContextRule.withoutContext(early.shaper::update);
        assertFalse(early.holder.getClipToOutline());
        assertEquals(1f, early.holder.getScaleX(), 0f);

        HookStatus.clear();
        TranslucentBarsForTests.TabBarOnTop top = new TranslucentBarsForTests.TabBarOnTop();
        RoundedTabBar.Shaper shaper = new RoundedTabBar.Shaper(top.window, TranslucentBarsForTests.TabBar.class.getName());
        shaper.update();
        assertFalse("a tab bar at the top stays Facebook's", top.header.getClipToOutline());
        assertEquals(1f, top.header.getScaleX(), 0f);
        assertFalse(statusLine(), statusLine().contains(RoundedTabBar.ROUNDED));
    }

    /** A row of six 120 pixel tabs in [screen], the [selected] one picked, laid out and drawn once. */
    private static FrameLayout[] sixTabs(RoundedTabBarForTests screen, int selected) {
        screen.tabBar.removeAllViews();
        FrameLayout[] tabs = new FrameLayout[6];
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = new LensTab(screen.activity);
            tabs[i].addView(new View(screen.activity), new FrameLayout.LayoutParams(48, 48, Gravity.CENTER));
            screen.tabBar.addView(tabs[i], new LinearLayout.LayoutParams(120, 112));
        }
        tabs[selected].setSelected(true);
        screen.layOut();
        screen.shaper.update();
        return tabs;
    }

    private static RoundedTabBar.Spot spotOf(View tab) {
        return RoundedTabBar.SPOTTED.get(tab).spot;
    }

    /** One frame [ms] after the last: the clock moves on, then the bubble draws. */
    private static void frame(long ms, Canvas canvas, GlassLook.Bubble bubble) {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
        bubble.draw(canvas);
    }

    /** One whole frame [ms] after the last, as the screen runs it: the clock moves on, [screen]'s pre-draw, then the bubble draws. */
    private static void frame(long ms, RoundedTabBarForTests screen, Canvas canvas, GlassLook.Bubble bubble) {
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS);
        screen.shaper.update();
        bubble.draw(canvas);
    }

    /** Facebook moving the selection from [tabs] [from] to [to], and the next frame's pre-draw. */
    private static void pick(RoundedTabBarForTests screen, View[] tabs, int from, int to) {
        tabs[from].setSelected(false);
        tabs[to].setSelected(true);
        screen.shaper.update();
    }

    /**
     * A tab that keeps the last animation matrix it was given, since Robolectric's render nodes
     * keep none, the way the glass bubble magnifies the tabs under it (#640).
     */
    static final class LensTab extends FrameLayout {
        /** The last matrix given, null for none. */
        Matrix lens;

        LensTab(Context context) {
            super(context);
        }

        @Override
        public void setAnimationMatrix(Matrix matrix) {
            super.setAnimationMatrix(matrix);
            lens = matrix == null ? null : new Matrix(matrix);
        }
    }

    /** How much larger [tab] draws under the glass bubble's lens: 1 with no lens on it. */
    private static float zoomOf(View tab) {
        Matrix lens = ((LensTab) tab).lens;
        if (lens == null) return 1f;
        float[] values = new float[9];
        lens.getValues(values);
        assertEquals("as much down as across", values[Matrix.MSCALE_X], values[Matrix.MSCALE_Y], 1e-6f);
        // About the tab's middle, so it grows in place.
        float[] middle = {tab.getWidth() / 2f, tab.getHeight() / 2f};
        lens.mapPoints(middle);
        assertEquals(tab.getWidth() / 2f, middle[0], 0.01f);
        assertEquals(tab.getHeight() / 2f, middle[1], 0.01f);
        return values[Matrix.MSCALE_X];
    }

    private static void assertBox(String what, RectF expected, RectF actual) {
        assertEquals(what + " left", expected.left, actual.left, 0.01f);
        assertEquals(what + " top", expected.top, actual.top, 0.01f);
        assertEquals(what + " right", expected.right, actual.right, 0.01f);
        assertEquals(what + " bottom", expected.bottom, actual.bottom, 0.01f);
    }

    @Test
    public void glassGivesThePillARimAndAShadowAroundItThatFollowTheBar() {
        // #596: the bar asked for a glass look, a light edge and a soft shadow.
        assertFalse("it starts off", Settings.GLASS_TAB_BAR.get());
        assertFalse("a change shows on the next frame", Settings.GLASS_TAB_BAR.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.GLASS_TAB_BAR));
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        screen.shaper.update();
        GlassLook glass = screen.shaper.glass;
        assertFalse("off, the pill has neither", glass.isOn(screen.holder));

        Settings.GLASS_TAB_BAR.save(true);
        screen.shaper.update();
        assertTrue(glass.isOn(screen.holder));
        float[] radius = new float[1];
        Rect pill = outlineOf(screen, radius);
        assertEquals("the rim runs along the pill's edge", pill, glass.rim.pill);
        // Where the pill shows in the window: 90% of its size about the bar's pivot, from the bar's place.
        float scale = 0.9f;
        float pivotX = screen.holder.getPivotX();
        float pivotY = screen.holder.getPivotY();
        RectF shown = new RectF(pivotX + (pill.left - pivotX) * scale, pivotY + (pill.top - pivotY) * scale,
                pivotX + (pill.right - pivotX) * scale, pivotY + (pill.bottom - pivotY) * scale);
        shown.offset(0, 1600 - 176);
        assertBox("the shadow goes round the pill where it shows", shown, glass.shadow.box);
        assertEquals("with round ends", shown.height() / 2f, glass.shadow.radius, 0.01f);
        assertEquals(255, glass.shadow.shown);

        screen.holder.setTranslationY(80f);
        screen.holder.setAlpha(0.5f);
        screen.shaper.update();
        shown.offset(0, 80f);
        assertBox("it slides away with the bar", shown, glass.shadow.box);
        assertEquals("and fades with it", 128, glass.shadow.shown);

        // The pill is clipped out of the shadow, so a see-through bar doesn't show it through itself,
        // and the shadow falls a little below the pill.
        List<String> calls = new ArrayList<>();
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 1600, Bitmap.Config.ARGB_8888)) {
            @Override
            public boolean clipOutPath(Path path) {
                calls.add("clip");
                return true;
            }

            @Override
            public void drawRoundRect(RectF rect, float rx, float ry, Paint paint) {
                calls.add("shadow at " + Math.round(rect.top));
            }
        };
        glass.shadow.draw(canvas);
        assertEquals(Arrays.asList("clip", "shadow at " + Math.round(shown.top + 3f)), calls);
        glass.rim.draw(new Canvas(Bitmap.createBitmap(720, 176, Bitmap.Config.ARGB_8888)));

        Settings.GLASS_TAB_BAR.save(false);
        screen.shaper.update();
        assertFalse("off, both go", glass.isOn(screen.holder));
        assertNull(glass.rim.getCallback());
        assertNull(glass.shadow.getCallback());
        Settings.GLASS_TAB_BAR.save(true);
        screen.shaper.update();
        assertTrue(glass.isOn(screen.holder));
        Settings.ROUNDED_TAB_BAR.save(false);
        screen.shaper.update();
        assertFalse("and they go with the pill", glass.isOn(screen.holder));
    }

    @Test
    public void withGlassTheSpotIsABubbleThatSlidesToTheTabYouPick() {
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook glass = screen.shaper.glass;
        GlassLook.Bubble bubble = glass.bubble;
        assertTrue("the bubble is over the row of tabs", glass.bubbleIn(screen.tabBar));
        // The second tab starts 120 px in, and its spot is 4 px in at each side and 7 above and below.
        assertBox("over the tab picked", new RectF(124, 7, 236, 105), bubble.to);
        assertFalse("the first one just shows", bubble.sliding);
        assertTrue("the tab's own spot makes way", spotOf(tabs[1]).area.isEmpty());

        tabs[1].setSelected(false);
        tabs[3].setSelected(true);
        screen.shaper.update();
        assertTrue(bubble.sliding);
        assertBox("from where it was", new RectF(124, 7, 236, 105), bubble.from);
        assertBox("to the tab picked", new RectF(364, 7, 476, 105), bubble.to);
        assertTrue(spotOf(tabs[3]).area.isEmpty());
        long started = bubble.started;
        screen.shaper.update();
        assertEquals("the next frame doesn't start it again", started, bubble.started);

        // Frames are drawn here, not by the screen.
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));
        for (int i = 0; i < 6; i++) frame(10, canvas, bubble);
        assertTrue("on its way", bubble.drawn.centerX() > 180f && bubble.drawn.centerX() < 420f);
        assertTrue("the end in front has gone further than the end behind",
                bubble.drawn.right - 236f > bubble.drawn.left - 124f);
        assertTrue("so it stretches toward the new tab", bubble.drawn.width() > 112f);

        // A frame long in coming carries the slide one frame on, not to its end.
        float before = bubble.drawn.right;
        frame(2 * GlassLook.SLIDE_MS, canvas, bubble);
        assertTrue("one frame on", bubble.drawn.right > before);
        assertTrue("not done", bubble.sliding);

        for (int i = 0; i < 30; i++) frame(10, canvas, bubble);
        assertFalse(bubble.sliding);
        assertBox("done, it sits over the new tab", new RectF(364, 7, 476, 105), bubble.drawn);

        tabs[3].setSelected(false);
        tabs[0].setSelected(true);
        screen.shaper.update();
        for (int i = 0; i < 3; i++) frame(10, canvas, bubble);
        assertTrue("going left, the left end is the one in front",
                364f - bubble.drawn.left > 476f - bubble.drawn.right);
        assertTrue(bubble.drawn.left < 364f);

        float left = bubble.drawn.left;
        tabs[0].setSelected(false);
        tabs[5].setSelected(true);
        screen.shaper.update();
        assertEquals("picked again part way, it turns from where it is", left, bubble.from.left, 0.01f);
        assertBox("to the last tab", new RectF(604, 7, 716, 105), bubble.to);
    }

    @Test
    public void theBubbleMovesAtOnceWithAnimationsOffAndGoesWithGlass() throws Exception {
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook.Bubble bubble = screen.shaper.glass.bubble;
        Method scale = ValueAnimator.class.getMethod("setDurationScale", float.class);
        scale.invoke(null, 0f);
        try {
            tabs[1].setSelected(false);
            tabs[4].setSelected(true);
            screen.shaper.update();
            assertFalse("animations off, no slide", bubble.sliding);
            assertBox("it's there at once", new RectF(484, 7, 596, 105), bubble.drawn);
        } finally {
            scale.invoke(null, 1f);
        }

        Settings.GLASS_TAB_BAR.save(false);
        screen.shaper.update();
        assertFalse("off, the bubble goes", screen.shaper.glass.bubbleIn(screen.tabBar));
        assertNull(bubble.getCallback());
        assertEquals("and the tab's own spot is back", new Rect(4, 7, 116, 105), spotOf(tabs[4]).area);

        Settings.GLASS_TAB_BAR.save(true);
        screen.shaper.update();
        assertTrue(screen.shaper.glass.bubbleIn(screen.tabBar));
        tabs[4].setSelected(false);
        screen.shaper.update();
        assertFalse("nothing picked, no bubble", screen.shaper.glass.bubbleIn(screen.tabBar));
    }

    @Test
    public void theBubbleTakesAQuarterSecondSlowingAsItLandsAtThePhonesAnimationSpeed() {
        // #640: about 250 ms, eased out with nothing past the tab, and as much longer or shorter as
        // the phone's animator duration scale makes every animation. Before Android 13 that's the
        // setting Developer options writes.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook.Bubble bubble = screen.shaper.glass.bubble;
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));

        pick(screen, tabs, 1, 2);
        float middle = 180f;
        float step = Float.MAX_VALUE;
        for (int i = 0; i < 24; i++) {
            frame(10, canvas, bubble);
            float moved = bubble.drawn.centerX() - middle;
            assertTrue("each frame it goes on toward the tab", moved > 0f);
            assertTrue("a little less far than the frame before", moved <= step + 0.01f);
            assertTrue("and never past the tab", bubble.drawn.centerX() <= 300f + 0.01f);
            step = moved;
            middle = bubble.drawn.centerX();
        }
        assertTrue("240 ms in, still landing", bubble.sliding);
        frame(10, canvas, bubble);
        frame(10, canvas, bubble);
        assertFalse("260 ms in, landed", bubble.sliding);
        assertBox("over the tab picked", new RectF(244, 7, 356, 105), bubble.drawn);

        ContentResolver resolver = screen.activity.getContentResolver();
        String scale = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE;
        android.provider.Settings.Global.putFloat(resolver, scale, 2f);
        try {
            pick(screen, tabs, 2, 4);
            for (int i = 0; i < 49; i++) frame(10, canvas, bubble);
            assertTrue("animations at 2x, it takes twice as long", bubble.sliding);
            frame(10, canvas, bubble);
            frame(10, canvas, bubble);
            assertFalse(bubble.sliding);

            android.provider.Settings.Global.putFloat(resolver, scale, 0.5f);
            pick(screen, tabs, 4, 1);
            for (int i = 0; i < 12; i++) frame(10, canvas, bubble);
            assertTrue("at 0.5x, half as long", bubble.sliding);
            frame(10, canvas, bubble);
            frame(10, canvas, bubble);
            assertFalse(bubble.sliding);
            assertBox("back over the second tab", new RectF(124, 7, 236, 105), bubble.drawn);
        } finally {
            android.provider.Settings.Global.putFloat(resolver, scale, 1f);
        }
    }

    @Test
    @Config(sdk = 34)
    public void fromAndroid13TheBubbleTakesTheAnimationSpeedAndroidGivesItsAnimators() throws Exception {
        // #640: Android 13 made the scale every animator runs at readable, so that's the one used.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook.Bubble bubble = screen.shaper.glass.bubble;
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));
        Method scale = ValueAnimator.class.getMethod("setDurationScale", float.class);
        scale.invoke(null, 2f);
        try {
            pick(screen, tabs, 1, 3);
            for (int i = 0; i < 49; i++) frame(10, canvas, bubble);
            assertTrue("animations at 2x, it takes twice as long", bubble.sliding);
            frame(10, canvas, bubble);
            frame(10, canvas, bubble);
            assertFalse(bubble.sliding);
        } finally {
            scale.invoke(null, 1f);
        }
    }

    @Test
    public void theBubbleDrawsOutLikeALensOnTheWayAndSettlesBackRound() {
        // #640, the way Instagram's glass tab bar does it: the bubble stretches along the way it
        // goes and thins a little, then pulls back into its own shape as it lands. It's 112 by 98
        // over a tab at rest.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 0);
        GlassLook.Bubble bubble = screen.shaper.glass.bubble;
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));

        // From the first tab to the last, 600 px.
        pick(screen, tabs, 0, 5);
        float widest = 0f;
        float thinnest = Float.MAX_VALUE;
        float middle = 60f;
        for (int i = 0; i < 30; i++) {
            frame(10, canvas, bubble);
            RectF at = bubble.drawn;
            widest = Math.max(widest, at.width());
            thinnest = Math.min(thinnest, at.height());
            assertTrue("its middle only goes on toward the tab", at.centerX() >= middle - 0.01f);
            assertTrue("never past the tab it goes to", at.right <= 716f + 0.01f);
            assertTrue("nor back past the one it left", at.left >= 4f - 0.01f);
            assertEquals("it keeps to the middle of the row's height", 56f, at.centerY(), 0.01f);
            middle = at.centerX();
        }
        assertTrue("drawn out along the way it goes: " + widest, widest > 112f * 1.3f);
        assertTrue("only so far, however far the tab: " + widest, widest <= 112f * 1.5f + 0.01f);
        assertTrue("a little thinner while drawn out: " + thinnest, thinnest < 98f * 0.95f && thinnest >= 98f * 0.85f);
        assertFalse(bubble.sliding);
        assertBox("landed, it's round again over the tab", new RectF(604, 7, 716, 105), bubble.drawn);
    }

    @Test
    public void theTabsUnderTheBubbleDrawALittleLargerWhileItSlides() {
        // #640: like Instagram's glass, the bubble magnifies the tabs it passes over a little, and
        // they're back to their own size once it lands or the glass goes.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook.Bubble bubble = screen.shaper.glass.bubble;
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));
        for (View tab : tabs) assertEquals("at rest nothing is magnified", 1f, zoomOf(tab), 0f);

        pick(screen, tabs, 1, 3);
        float passed = 1f;
        for (int i = 0; i < 6; i++) {
            frame(10, screen, canvas, bubble);
            passed = Math.max(passed, zoomOf(tabs[2]));
            assertEquals("tabs it doesn't reach stay their size", 1f, zoomOf(tabs[0]), 0f);
            assertEquals(1f, zoomOf(tabs[4]), 0f);
            assertEquals(1f, zoomOf(tabs[5]), 0f);
            for (View tab : tabs) assertTrue("a tenth larger at most", zoomOf(tab) <= 1.1f + 1e-4f);
        }
        assertTrue("the tab it passes over grows: " + passed, passed > 1.05f);
        for (int i = 0; i < 30; i++) frame(10, screen, canvas, bubble);
        assertFalse(bubble.sliding);
        for (View tab : tabs) assertNull("landed, every tab is its own size again", ((LensTab) tab).lens);

        pick(screen, tabs, 3, 0);
        float most = 1f;
        for (int i = 0; i < 5; i++) {
            frame(10, screen, canvas, bubble);
            for (View tab : tabs) most = Math.max(most, zoomOf(tab));
        }
        assertTrue(most > 1.05f);
        Settings.GLASS_TAB_BAR.save(false);
        screen.shaper.update();
        for (View tab : tabs) assertNull("glass off on the way, every tab is its own size at once", ((LensTab) tab).lens);
    }

    @Test
    public void aFrameWithNothingPickedDoesntCostTheSlide() {
        // #640: a frame between two tabs with none of them selected dropped the bubble, so on the
        // next tab it only showed up there. It slides from where it was now, unless nothing was
        // picked for a while.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        FrameLayout[] tabs = sixTabs(screen, 1);
        GlassLook glass = screen.shaper.glass;
        GlassLook.Bubble bubble = glass.bubble;
        bubble.setCallback(null);
        Canvas canvas = new Canvas(Bitmap.createBitmap(720, 112, Bitmap.Config.ARGB_8888));

        tabs[1].setSelected(false);
        screen.shaper.update();
        assertFalse("nothing picked, no bubble", glass.bubbleIn(screen.tabBar));
        ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS);
        tabs[3].setSelected(true);
        screen.shaper.update();
        assertTrue(glass.bubbleIn(screen.tabBar));
        assertTrue("a frame later, it slides to the tab picked", bubble.sliding);
        assertBox("from the one it left", new RectF(124, 7, 236, 105), bubble.from);
        assertBox("to the tab picked", new RectF(364, 7, 476, 105), bubble.to);
        for (int i = 0; i < 30; i++) frame(10, screen, canvas, bubble);
        assertFalse(bubble.sliding);

        tabs[3].setSelected(false);
        screen.shaper.update();
        ShadowLooper.idleMainLooper(1000, TimeUnit.MILLISECONDS);
        screen.shaper.update();
        tabs[0].setSelected(true);
        screen.shaper.update();
        assertFalse("a second with nothing picked, it just shows on the tab", bubble.sliding);
        assertBox("there", new RectF(4, 7, 116, 105), bubble.drawn);
    }

    @Test
    public void aRowOfTabsHiddenOnTheReelsTabTakesTheGlassWithIt() {
        // #646, #640: Hide the tab bar on the Reels tab hides Facebook's row of tabs, not the holder
        // the pill is cut from, so the light edge and the shadow stayed over the reel on their own.
        Settings.GLASS_TAB_BAR.save(true);
        RoundedTabBarForTests screen = new RoundedTabBarForTests();
        sixTabs(screen, 1);
        GlassLook glass = screen.shaper.glass;
        assertTrue(glass.isOn(screen.holder));
        assertTrue(glass.bubbleIn(screen.tabBar));

        screen.tabBar.setVisibility(View.GONE);
        screen.layOut();
        screen.shaper.update();
        assertFalse("the rim and the shadow go with the row", glass.isOn(screen.holder));
        assertNull(glass.rim.getCallback());
        assertNull(glass.shadow.getCallback());
        assertFalse("and so does the bubble", glass.bubbleIn(screen.tabBar));

        screen.tabBar.setVisibility(View.VISIBLE);
        screen.layOut();
        screen.shaper.update();
        assertTrue("on the next tab they're back", glass.isOn(screen.holder));
        assertTrue(glass.bubbleIn(screen.tabBar));
    }
}
