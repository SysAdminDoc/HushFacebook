/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.facebook.navigation.navbar.NavigationBar;
import com.facebook.navigation.tabbar.ui.TabBarContainerLayout;
import com.facebook.navigation.viewpager.TabBarViewPager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Pass 9: Tablet layout's rail down the side of the main screen, laid out the way Facebook 591 has
 * it on the S22 at 1600 x 2400. The bars' column holds the top bar and, under it, a row holding the
 * 72 pixel rail; the tabs' pager sits in its own frame over the whole screen, so the rail covered
 * the start of every post.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RailInsetTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Activity activity;
    private FrameLayout window;
    private FrameLayout pages;
    private TabBarViewPager pager;

    @Before
    public void start() {
        HookStatus.clear();
        Settings.TABLET_LAYOUT_ON_BIG_SCREENS.save(true);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
    }

    @After
    public void restore() {
        Settings.TABLET_LAYOUT_ON_BIG_SCREENS.resetToDefault();
        HookStatus.clear();
    }

    /** The main screen, with the rail at the screen's right when [atRight], and [facebooks] as the pages' own left margin. */
    private void screen(boolean atRight, int facebooks) {
        window = new FrameLayout(activity);
        LinearLayout bars = new LinearLayout(activity);
        bars.setOrientation(LinearLayout.VERTICAL);
        bars.addView(new View(activity), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 66));
        FrameLayout row = new FrameLayout(activity);
        row.addView(new TabBarContainerLayout(activity), new FrameLayout.LayoutParams(72,
                ViewGroup.LayoutParams.MATCH_PARENT, atRight ? Gravity.RIGHT : Gravity.LEFT));
        bars.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        window.addView(bars, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        pages = new FrameLayout(activity);
        pager = new TabBarViewPager(activity);
        pager.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        pages.addView(pager, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams place = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        place.leftMargin = facebooks;
        window.addView(pages, place);
        layOut();
    }

    private void layOut() {
        window.measure(View.MeasureSpec.makeMeasureSpec(1600, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY));
        window.layout(0, 0, 1600, 2400);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    @Test
    public void thePagesStartPastTheRailAndGetTheWholeWidthBackWhenTheSwitchGoesOff() {
        screen(false, 0);
        assertEquals("the rail covered the pages", 0, pager.getLeft() + pages.getLeft());

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertEquals("the pages start where the rail ends", 72, pages.getLeft());
        assertEquals(1528, pager.getWidth());
        assertTrue(statusLine(), statusLine().contains(RailInset.MOVED + " 1"));
        columns.check(300);
        layOut();
        assertEquals(72, pages.getLeft());
        assertTrue("moved once", statusLine().contains(RailInset.MOVED + " 1"));

        Settings.TABLET_LAYOUT_ON_BIG_SCREENS.save(false);
        columns.check(600);
        layOut();
        assertEquals("Facebook's margins back", 0, pages.getLeft());
        assertEquals(1600, pager.getWidth());
        assertTrue(statusLine(), statusLine().contains(RailInset.GIVEN_BACK + " 1"));
    }

    /**
     * Pass 10's tree on the S22 at 1600 x 2400: the rail sits four levels down in a frame laid over
     * the pages (top bar above, then a row holding the rail), and the pages' frame beside it gets
     * its width in pixels instead of matching its parent. The pages still move past the rail.
     */
    @Test
    public void aPagesFrameSizedInPixelsBesideAnOverlaidRailMovesToo() {
        window = new FrameLayout(activity);
        pages = new FrameLayout(activity);
        pager = new TabBarViewPager(activity);
        pager.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        pages.addView(pager, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        window.addView(pages, new FrameLayout.LayoutParams(1600, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout overlay = new FrameLayout(activity);
        FrameLayout bars = new FrameLayout(activity);
        bars.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 66));
        FrameLayout row = new FrameLayout(activity);
        LinearLayout tabs = new LinearLayout(activity);
        tabs.addView(new TabBarContainerLayout(activity), new LinearLayout.LayoutParams(72,
                ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(tabs, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams underTheTopBar = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        underTheTopBar.topMargin = 66;
        bars.addView(row, underTheTopBar);
        overlay.addView(bars, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        window.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layOut();
        assertEquals("the rail covered the pages", 0, pages.getLeft());

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertEquals("the pages start where the rail ends", 72, pages.getLeft());
        assertEquals("and end at the screen's edge", 1600, pages.getRight());
        assertTrue(statusLine(), statusLine().contains(RailInset.MOVED + " 1"));

        Settings.TABLET_LAYOUT_ON_BIG_SCREENS.save(false);
        columns.check(300);
        layOut();
        assertEquals(0, pages.getLeft());
        assertEquals("Facebook's own width back", 1600, pages.getLayoutParams().width);
    }

    /**
     * Pass 11b's tree on the S22 at 1600 x 2400: the bars' column holds Facebook's NavigationBar, 66
     * pixels tall, over the row holding the rail, and this layout pads Home's list by nothing, so the
     * composer sat under the top bar. The pages, sized in pixels, start below the bar as well as past
     * the rail, still end at the screen's bottom, and get Facebook's top and height back when the
     * switch goes off.
     */
    @Test
    public void thePagesStartBelowTheTopBarAsWellAsPastTheRail() {
        window = new FrameLayout(activity);
        pages = new FrameLayout(activity);
        pager = new TabBarViewPager(activity);
        pager.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        pages.addView(pager, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        window.addView(pages, new FrameLayout.LayoutParams(1600, 2400));
        LinearLayout bars = new LinearLayout(activity);
        bars.setOrientation(LinearLayout.VERTICAL);
        FrameLayout topRow = new FrameLayout(activity);
        topRow.addView(new NavigationBar(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 66));
        bars.addView(topRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 66));
        FrameLayout row = new FrameLayout(activity);
        LinearLayout tabs = new LinearLayout(activity);
        tabs.addView(new TabBarContainerLayout(activity), new LinearLayout.LayoutParams(72,
                ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(tabs, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        bars.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        window.addView(bars, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        layOut();
        assertEquals("the top bar covered the pages", 0, pages.getTop());

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertEquals("the pages start where the top bar ends", 66, pages.getTop());
        assertEquals("and end at the screen's bottom", 2400, pages.getBottom());
        assertEquals("past the rail", 72, pages.getLeft());
        assertTrue(statusLine(), statusLine().contains(RailInset.MOVED + " 1"));

        Settings.TABLET_LAYOUT_ON_BIG_SCREENS.save(false);
        columns.check(300);
        layOut();
        assertEquals("Facebook's top back", 0, pages.getTop());
        assertEquals("Facebook's own height back", 2400, pages.getLayoutParams().height);
    }

    /** A rail at the right, as a right-to-left layout has it, moves the pages' right edge; Facebook's own room for the rail stays. */
    @Test
    public void aRailAtTheRightMovesTheRightEdgeAndFacebooksOwnRoomIsLeftAsItIs() {
        screen(true, 0);
        new CenteredFeed.Columns(window).check(0);
        layOut();
        assertEquals(0, pages.getLeft());
        assertEquals("the pages end where the rail starts", 1528, pages.getRight());

        HookStatus.clear();
        screen(false, 72);
        new CenteredFeed.Columns(window).check(0);
        layOut();
        assertEquals(72, pages.getLeft());
        assertFalse(statusLine(), statusLine().contains(RailInset.MOVED));
    }
}
