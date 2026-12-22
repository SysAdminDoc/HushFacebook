/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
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
 * See-through bars (#124): each background that spans a bar gets its alpha scaled, small ones and
 * touch ripples keep theirs, Facebook setting a fill again is scaled again, and off, paused or a
 * hidden bar gives Facebook's own alpha back. With the tab bar at the top both stacked rows count
 * (#171). Android 11 here, so no frost: where it may go is checked on its own, and its nodes on
 * Android 14 (#250).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class TranslucentBarsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int SEE_THROUGH = TranslucentBars.seeThrough(255, TranslucentBars.PLAIN_ALPHA);

    @Before
    public void start() {
        HookStatus.clear();
        Settings.TRANSLUCENT_BARS.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.ROUNDED_TAB_BAR.resetToDefault();
        Settings.SEE_THROUGH_OPACITY.resetToDefault();
        Settings.SEE_THROUGH_BLUR.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndBelongsToTheTabBarFamily() {
        Settings.TRANSLUCENT_BARS.resetToDefault();
        assertFalse(Settings.TRANSLUCENT_BARS.get());
        assertFalse("a change shows on the next frame, without a restart", Settings.TRANSLUCENT_BARS.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.TRANSLUCENT_BARS));
        assertFalse(TranslucentBars.on());
    }

    @Test
    public void eachBarIsItsHighestBarSizedViewAndTheFeedsPageIsUnderIt() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        assertSame(screen.topHolder, TranslucentBars.barOf(screen.topBar, 1600));
        assertSame(screen.tabHolder, TranslucentBars.barOf(screen.tabBar, 1600));
        assertSame(screen.page, TranslucentBars.under(screen.topHolder));
        assertSame(screen.page, TranslucentBars.under(screen.tabHolder));
        assertNull("nothing is drawn before the page", TranslucentBars.under(screen.page));
    }

    /** Rows from [top] to [bottom] of the screen, in the window, which starts the screen's own view lower down. */
    private static Rect onScreen(TranslucentBarsForTests screen, int top, int bottom) {
        int[] at = new int[2];
        screen.window.getLocationInWindow(at);
        return new Rect(at[0], at[1] + top, at[0] + 720, at[1] + bottom);
    }

    @Test
    public void aPageThatOnlyHoldsTheRowsOnScreenIsStillUnderTheBar() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        int[] origin = new int[2];
        // The tab holder ends at 1600, past the page, on a phone where it reaches under the navigation bar.
        screen.page.layout(0, 0, 720, 1560);
        assertNull(TranslucentBars.under(screen.tabHolder));
        assertSame(screen.page, TranslucentBars.reachingUnder(screen.tabHolder, onScreen(screen, 1440, 1552), origin));
        assertNull("rows past the page have nothing under them",
                TranslucentBars.reachingUnder(screen.tabHolder, onScreen(screen, 1440, 1600), origin));
        assertNull("no rows on screen", TranslucentBars.reachingUnder(screen.tabHolder, new Rect(), origin));

        screen.page.setVisibility(View.INVISIBLE);
        assertNull("a hidden page", TranslucentBars.reachingUnder(screen.tabHolder, onScreen(screen, 1440, 1552), origin));
    }

    /**
     * #250: Marketplace's React Native page sits in a FrameLayout whose bottom padding stops it at
     * the tab bar's top, so nothing showed through the bar. While the bars are see-through the gap
     * goes and the page runs under the bar. Switching them off gives the gap back. The display is
     * tall enough to show the whole screen, so the tab bar's rows are on it.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aPageThatStopsAtTheTabBarRunsUnderIt() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout holder = new FrameLayout(screen.activity);
        holder.setPadding(0, 0, 0, 160);
        View market = new View(screen.activity);
        holder.addView(market, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        screen.page.addView(holder, new FrameLayout.LayoutParams(720, 1600));
        View banner = new View(screen.activity);
        screen.page.addView(banner, new FrameLayout.LayoutParams(720, 200));
        screen.layOut();
        assertEquals("stops at the tab bar", 1440, market.getBottom());

        screen.bars.update();
        screen.layOut();
        assertEquals("under the tab bar", 1600, market.getBottom());
        assertEquals("a short view nearby", 200, banner.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 1"));

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        screen.layOut();
        assertEquals("the gap back", 160, holder.getPaddingBottom());
        assertEquals(1440, market.getBottom());
    }

    /**
     * #412: with Rounded tab bar on and the bars not see-through, a page that stops at the tab bar's
     * top showed black around the pill. It runs under the pill now, every fill stays Facebook's, and
     * the gap comes back once the pill goes too. The pill draws the bar 90% of its size, so the edge
     * is where the row is laid out, not where it's drawn.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aPageRunsUnderARoundedTabBarToo() {
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RoundedTabBar.Shaper shaper = new RoundedTabBar.Shaper(screen.window, TranslucentBarsForTests.TabBar.class.getName());
        FrameLayout holder = new FrameLayout(screen.activity);
        holder.setPadding(0, 0, 0, 160);
        View market = new View(screen.activity);
        holder.addView(market, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        screen.page.addView(holder, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        shaper.update();
        View pill = TranslucentBars.barOf(screen.tabBar, screen.window.getHeight());
        assertEquals("the bar is a pill", RoundedTabBar.SCALE, pill.getScaleY(), 0f);
        int[] at = new int[2];
        market.getLocationInWindow(at);
        assertEquals("the page's edge is the row's laid-out top", at[1] + market.getHeight(),
                TranslucentBars.laidOutTop(screen.tabBar));

        screen.bars.update();
        screen.layOut();
        assertEquals("under the pill", 1600, market.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 1"));
        assertFalse(statusLine(), statusLine().contains(TranslucentBars.MADE_SEE_THROUGH));
        assertEquals("the tab bar's fill is Facebook's", TranslucentBarsForTests.TAB_COLOUR,
                ((ColorDrawable) screen.tabBar.getBackground()).getColor());

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.bars.update();
        screen.layOut();
        assertEquals("the gap back", 160, holder.getPaddingBottom());
        assertEquals(1440, market.getBottom());
    }

    /**
     * #412: Marketplace lays out its gap inside the stretch's one-second wait and then draws nothing
     * more, so the black strip stayed around the pill until a touch, five seconds or more on a
     * phone. A frame that comes too soon books one more for when the wait ends, that frame
     * stretches the page, and it books none of its own.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aGapLaidOutDuringTheWaitIsTakenWithoutATouch() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout holder = new FrameLayout(screen.activity);
        View market = new View(screen.activity);
        holder.addView(market, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        screen.page.addView(holder, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        screen.bars.update();
        assertEquals("nothing stops at the tab bar yet", 1600, market.getBottom());

        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS);
        holder.setPadding(0, 0, 0, 160);
        screen.layOut();
        screen.bars.update();
        assertEquals("that frame came too soon to stretch", 1440, market.getBottom());

        shadowOf(screen.window).clearWasInvalidated();
        ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS, TimeUnit.MILLISECONDS);
        assertTrue("a frame is booked for when the wait ends", shadowOf(screen.window).wasInvalidated());
        screen.bars.update();
        screen.layOut();
        assertEquals("under the tab bar", 1600, market.getBottom());

        shadowOf(screen.window).clearWasInvalidated();
        ShadowLooper.idleMainLooper(3 * TranslucentBars.RESCAN_MS, TimeUnit.MILLISECONDS);
        assertFalse("the booked frame books none", shadowOf(screen.window).wasInvalidated());
    }

    /**
     * #503: the stretch looks once a second, so a tab opened just after a look kept its page
     * stopping at the tab bar for up to a second. The first reel on the Reels tab had its name,
     * caption and buttons cut off by the bar, then jumped up (S22: 0.8 s after the tap). A tab shown
     * has the next frames look until one takes the page, and then the wait is back, so Facebook
     * putting the gap back is still counted a look a second.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aTabShownHasItsPageRunUnderTheBarOnTheNextFrame() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout holder = new FrameLayout(screen.activity);
        View reels = new View(screen.activity);
        holder.addView(reels, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        screen.page.addView(holder, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        screen.bars.update();
        assertEquals("nothing stops at the tab bar on the tab before", 1600, reels.getBottom());

        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS);
        TranslucentBars.tabShown();
        screen.bars.update();
        assertEquals("the new tab's page isn't laid out yet", 1600, reels.getBottom());
        holder.setPadding(0, 0, 0, 160);
        screen.layOut();
        assertEquals("it stops at the tab bar", 1440, reels.getBottom());
        screen.bars.update();
        screen.layOut();
        assertEquals("under the tab bar on the next frame", 1600, reels.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 1"));

        ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS);
        holder.setPadding(0, 0, 0, 160);
        screen.layOut();
        screen.bars.update();
        assertEquals("a gap put back waits for the next look", 1440, reels.getBottom());
        nextLook(screen);
        assertEquals("under the tab bar again", 1600, reels.getBottom());
    }

    /** A page held off the tab bar by its own bottom margin, which Facebook keeps putting back, is left alone. */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aGapFacebookKeepsPuttingBackIsLeftAlone() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View market = new View(screen.activity);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT);
        params.bottomMargin = 160;
        screen.page.addView(market, params);
        screen.layOut();
        for (int stretch = 1; stretch <= TranslucentBars.MAX_PUT_BACKS; stretch++) {
            screen.bars.update();
            screen.layOut();
            assertEquals("stretch " + stretch, 1600, market.getBottom());
            params.bottomMargin = 160;
            market.setLayoutParams(params);
            screen.layOut();
            ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        }
        screen.bars.update();
        screen.layOut();
        assertEquals("Facebook's gap kept", 1440, market.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.LEFT_SHORT + " 1"));
    }

    /**
     * #468: Marketplace's React page lays its gap out again a few times while it loads after a
     * swipe from Home. That left it alone for good, and the black bar stayed under the pill, even
     * while scrolling, until Facebook restarted. It's tried again {@link
     * TranslucentBars#LEFT_ALONE_MS} later on a frame booked for then, and stays under the bar.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aPageLeftAloneIsTriedAgainLater() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View market = new View(screen.activity);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT);
        params.bottomMargin = 160;
        screen.page.addView(market, params);
        screen.layOut();
        for (int stretch = 1; stretch <= TranslucentBars.MAX_PUT_BACKS; stretch++) {
            screen.bars.update();
            screen.layOut();
            params.bottomMargin = 160;
            market.setLayoutParams(params);
            screen.layOut();
            ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        }
        screen.bars.update();
        screen.layOut();
        assertEquals("left alone while it loads", 1440, market.getBottom());
        assertTrue("a list in it isn't about to grow", TranslucentBars.LEFT_ALONE.contains(market));

        nextLook(screen);
        assertEquals("still left alone a second later", 1440, market.getBottom());

        shadowOf(screen.window).clearWasInvalidated();
        ShadowLooper.idleMainLooper(TranslucentBars.LEFT_ALONE_MS, TimeUnit.MILLISECONDS);
        assertTrue("a frame is booked for the next try", shadowOf(screen.window).wasInvalidated());
        screen.bars.update();
        assertFalse("it's about to again", TranslucentBars.LEFT_ALONE.contains(market));
        screen.layOut();
        assertEquals("under the tab bar again", 1600, market.getBottom());

        nextLook(screen);
        nextLook(screen);
        assertEquals("and it stays there", 1600, market.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 4"));
    }

    /** A FrameLayout as tall as the screen whose bottom padding stops [page] at the tab bar. */
    private static FrameLayout holding(TranslucentBarsForTests screen, View page) {
        FrameLayout holder = new FrameLayout(screen.activity);
        holder.setPadding(0, 0, 0, 160);
        holder.addView(page, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        screen.page.addView(holder, new FrameLayout.LayoutParams(720, 1600));
        return holder;
    }

    private static void nextLook(TranslucentBarsForTests screen) {
        ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        screen.bars.update();
        screen.layOut();
    }

    /**
     * #412: a tab's page waiting beside the screen stops at the tab bar too. Every page found runs
     * under it, and one Facebook keeps putting its gap back on doesn't keep the next from running
     * under it: Marketplace kept a black strip after a trip to Home and back.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void everyPageAtTheTabBarRunsUnderItEvenPastOneLeftAlone() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View waiting = new View(screen.activity);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT);
        params.bottomMargin = 160;
        screen.page.addView(waiting, params);
        View market = new View(screen.activity);
        holding(screen, market);
        screen.layOut();

        screen.bars.update();
        screen.layOut();
        assertEquals("the first page under the bar", 1600, waiting.getBottom());
        assertEquals("and the second, in the same look", 1600, market.getBottom());

        // Facebook puts the first page's gap back each time until it's left alone.
        for (int stretch = 2; stretch <= TranslucentBars.MAX_PUT_BACKS + 1; stretch++) {
            params.bottomMargin = 160;
            waiting.setLayoutParams(params);
            screen.layOut();
            nextLook(screen);
        }
        assertEquals("Facebook's gap kept on the first", 1440, waiting.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.LEFT_SHORT + " 1"));

        // Marketplace comes back with its gap, behind the page left alone.
        View back = new View(screen.activity);
        holding(screen, back);
        screen.layOut();
        assertEquals(1440, back.getBottom());
        nextLook(screen);
        assertEquals("the page past the one left alone runs under the bar", 1600, back.getBottom());
        assertEquals("the first still left alone", 1440, waiting.getBottom());
    }

    /** A list of [count] rows [tall] pixels each, the first row 1 pixel tall when [header]. */
    private static RecyclerView listOf(TranslucentBarsForTests screen, int count, int tall, boolean header) {
        RecyclerView list = new RecyclerView(screen.activity, true);
        for (int i = 0; i < count; i++) {
            list.addView(new View(screen.activity), new FrameLayout.LayoutParams(720, header && i == 0 ? 1 : tall));
        }
        return list;
    }

    /**
     * #412: the Reels viewer is a list that pages, each reel as tall as the list. Stretched, its
     * reels kept their height and the next one showed under the tab bar, and Facebook's gap showed
     * the window's grey before that. It keeps its gap with black under it, and gets neither once
     * both switches are off.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aListThatPagesKeepsItsGapWithBlackUnderIt() {
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView reels = listOf(screen, 3, 1440, true);
        FrameLayout holder = holding(screen, reels);
        screen.layOut();

        screen.bars.update();
        screen.layOut();
        assertEquals("the list keeps Facebook's gap", 1440, reels.getBottom());
        assertEquals(160, holder.getPaddingBottom());
        assertFalse(statusLine(), statusLine().contains(TranslucentBars.STRETCHED));
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.BACKED + " 1"));
        TranslucentBars.Backdrop backdrop = screen.bars.backdrops.get(reels);
        assertNotNull(backdrop);
        assertNotNull("it's in the holder's overlay", backdrop.getCallback());
        Rect black = new Rect();
        assertTrue(backdrop.paints(black));
        assertEquals("black from the list's bottom to the holder's", new Rect(0, 1440, 720, 1600), black);
        assertEquals(new Rect(0, 0, 720, 1600), backdrop.getBounds());

        nextLook(screen);
        assertTrue("given once", statusLine().contains(TranslucentBars.BACKED + " 1"));

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.bars.update();
        assertTrue(screen.bars.backdrops.isEmpty());
        assertNull("out of the overlay", backdrop.getCallback());
        assertEquals(1440, reels.getBottom());
    }

    /**
     * #412: a feed's rows are shorter than the list, so it still runs under the bar. A list with
     * no rows yet waits for them, and one stretched before its rows showed it pages gets its gap
     * back and the black instead.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aFeedListRunsUnderTheBarAndAListFoundToPageLaterGetsItsGapBack() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = listOf(screen, 4, 300, false);
        holding(screen, feed);
        RecyclerView empty = new RecyclerView(screen.activity, true);
        FrameLayout emptyHolder = holding(screen, empty);
        screen.layOut();

        screen.bars.update();
        screen.layOut();
        assertEquals("the feed runs under the bar", 1600, feed.getBottom());
        assertEquals("a list with no rows waits", 1440, empty.getBottom());
        assertTrue(screen.bars.backdrops.isEmpty());

        // The empty list gets one short row and is stretched, then its rows turn out to be pages.
        View first = new View(screen.activity);
        empty.addView(first, new FrameLayout.LayoutParams(720, 300));
        screen.layOut();
        nextLook(screen);
        assertEquals("stretched", 1600, empty.getBottom());
        first.setLayoutParams(new FrameLayout.LayoutParams(720, 1440));
        empty.addView(new View(screen.activity), new FrameLayout.LayoutParams(720, 1440));
        screen.layOut();
        nextLook(screen);
        assertEquals("its gap back", 160, emptyHolder.getPaddingBottom());
        assertEquals(1440, empty.getBottom());
        nextLook(screen);
        assertNotNull("and black under it", screen.bars.backdrops.get(empty));
        assertEquals("the feed stays under the bar", 1600, feed.getBottom());
    }

    /**
     * #412: Facebook keeps every tab's page in one holder, which stops at the tab bar, so it's
     * stretched on Home and the Reels viewer inside it grows with it. Its reels keep their height
     * and the next one showed under the pill. The holder stays stretched for the other tabs, and
     * the viewer gets black over the part its reel doesn't fill, only while its reels page short.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aListThatPagesInsideAStretchedPageGetsBlackUnderItsReel() {
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout tabs = new FrameLayout(screen.activity);
        FrameLayout reelsPage = new FrameLayout(screen.activity);
        RecyclerView reels = listOf(screen, 3, 1440, false);
        reelsPage.addView(reels, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        tabs.addView(reelsPage, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        FrameLayout holder = holding(screen, tabs);
        screen.layOut();

        screen.bars.update();
        screen.layOut();
        assertEquals("the tabs' holder runs under the bar", 0, holder.getPaddingBottom());
        assertEquals("and the viewer with it", 1600, reels.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 1"));

        nextLook(screen);
        TranslucentBars.Backdrop backdrop = screen.bars.backdrops.get(reels);
        assertNotNull("black under the reel", backdrop);
        assertNotNull("in the viewer's holder's overlay", backdrop.getCallback());
        Rect black = new Rect();
        assertTrue(backdrop.paints(black));
        assertEquals("over the next reel, the gap the stretch took", new Rect(0, 1440, 720, 1600), black);
        assertEquals("the holder stays stretched for the other tabs", 0, holder.getPaddingBottom());

        nextLook(screen);
        assertTrue("given once", statusLine().contains(TranslucentBars.BACKED + " 1"));

        // Reels sized to the taller viewer leave nothing of the next one showing, so no black.
        for (int i = 0; i < reels.getChildCount(); i++) {
            reels.getChildAt(i).setLayoutParams(new FrameLayout.LayoutParams(720, 1600));
        }
        screen.layOut();
        assertFalse("reels that fill the viewer", backdrop.paints(black));

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.bars.update();
        screen.layOut();
        assertTrue(screen.bars.backdrops.isEmpty());
        assertNull("out of the overlay", backdrop.getCallback());
        assertEquals("the gap back", 160, holder.getPaddingBottom());
    }

    /**
     * #471: where the tab bar stays put, Facebook pads the tabs' pager up to the bar instead of a
     * holder, so every tab's page stopped there and the window's light grey showed around the pill.
     * It pads the pager before the gesture bar's space goes under the tabs, so the bar grows after
     * the stretch, and the Reels viewer sizes its reels to stop at the grown bar. Every page runs
     * under the pill, the Reels page found after Home's gets black from the bar's top down, not the
     * next reel, and the pager gets its padding back once the pill goes.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void tabPagesInAPaddedPagerRunUnderARoundedTabBar() {
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        barTall(screen, 120);
        ViewPager pager = new ViewPager(screen.activity);
        pager.setPadding(0, 0, 0, 120);
        View home = new View(screen.activity);
        pager.addView(home);
        FrameLayout reelsPage = new FrameLayout(screen.activity);
        RecyclerView reels = listOf(screen, 3, 1440, false);
        reelsPage.addView(reels, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        pager.addView(reelsPage);
        screen.page.addView(pager, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        assertEquals("both pages stop at the bar", 1480, home.getBottom());
        assertEquals(1480, reelsPage.getBottom());

        screen.bars.update();
        screen.layOut();
        assertEquals("the pager's padding taken", 0, pager.getPaddingBottom());
        assertEquals("Home under the pill", 1600, home.getBottom());
        assertEquals("and Reels beside it", 1600, reels.getBottom());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.STRETCHED + " 2"));

        // The gesture bar's space goes under the tabs, and the reels stop at the taller bar.
        barTall(screen, 160);
        screen.layOut();
        nextLook(screen);
        TranslucentBars.Backdrop backdrop = screen.bars.backdrops.get(reels);
        assertNotNull("black under the reel on the page found second", backdrop);
        Rect black = new Rect();
        assertTrue(backdrop.paints(black));
        assertEquals("from the bar's top down, over the next reel", new Rect(0, 1440, 720, 1600), black);

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.bars.update();
        screen.layOut();
        assertEquals("the pager's padding back", 120, pager.getPaddingBottom());
        assertEquals(1480, home.getBottom());
        assertTrue(screen.bars.backdrops.isEmpty());
    }

    /** The tab bar and its holder [height] pixels tall, at the bottom of the screen. */
    private static void barTall(TranslucentBarsForTests screen, int height) {
        screen.tabBar.setLayoutParams(new FrameLayout.LayoutParams(720, height));
        screen.tabHolder.setLayoutParams(new FrameLayout.LayoutParams(720, height, Gravity.BOTTOM));
    }

    /** #412: a feed inside a stretched page scrolls rows shorter than itself, so it gets no black. */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aFeedInsideAStretchedPageGetsNoBlack() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout tabs = new FrameLayout(screen.activity);
        RecyclerView feed = listOf(screen, 4, 300, false);
        tabs.addView(feed, new FrameLayout.LayoutParams(720, FrameLayout.LayoutParams.MATCH_PARENT));
        holding(screen, tabs);
        screen.layOut();

        screen.bars.update();
        screen.layOut();
        nextLook(screen);
        assertEquals("the feed runs under the bar", 1600, feed.getBottom());
        assertTrue(screen.bars.backdrops.isEmpty());
        assertFalse(statusLine(), statusLine().contains(TranslucentBars.BACKED));
    }

    @Test
    public void aPageALevelUpIsStillUnderTheBar() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout wrapper = new FrameLayout(screen.activity);
        screen.window.removeView(screen.tabHolder);
        wrapper.addView(screen.tabHolder, new FrameLayout.LayoutParams(720, 160));
        screen.window.addView(wrapper, new FrameLayout.LayoutParams(720, 160, android.view.Gravity.BOTTOM));
        screen.layOut();

        assertNull("its parent draws nothing before it", TranslucentBars.under(screen.tabHolder));
        assertSame(screen.page, TranslucentBars.reachingUnder(screen.tabHolder, onScreen(screen, 1440, 1552), new int[2]));
    }

    @Test
    public void theReportSaysWhenABarLosesTheViewUnderIt() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        HookStatus.invoked(FamilyNames.BOTTOM_TAB_BAR);
        Rect rows = onScreen(screen, 1440, 1552);
        assertSame(screen.page, screen.bars.underNow(screen.tabHolder, rows));
        assertFalse("a page holding the box isn't news", statusLine().contains("Counted"));

        screen.page.layout(0, 0, 720, 1560);
        assertSame(screen.page, screen.bars.underNow(screen.tabHolder, rows));
        assertSame(screen.page, screen.bars.underNow(screen.tabHolder, rows));
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.UNDER_ITS_ROWS + " 1"));

        screen.page.layout(0, 0, 720, 1500);
        assertNull(screen.bars.underNow(screen.tabHolder, rows));
        assertNull(screen.bars.underNow(screen.tabHolder, rows));
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.NOTHING_UNDER + " 1"));
        assertTrue(statusLine(), statusLine().contains("No view under bar 0,1440-720,1600 rows " + rows.toShortString() + " before 0,0-720,88 before 0,0-720,1500 1"));

        screen.page.layout(0, 0, 720, 1600);
        assertSame(screen.page, screen.bars.underNow(screen.tabHolder, rows));
        screen.page.layout(0, 0, 720, 1500);
        assertNull(screen.bars.underNow(screen.tabHolder, rows));
        assertTrue("losing it again counts again", statusLine().contains(TranslucentBars.NOTHING_UNDER + " 2"));
    }

    @Test
    public void onTheFillsGoSeeThroughAndTheIconsBadgesAndRipplesStay() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable ripple = screen.tab.getBackground();
        int rippleAlpha = ripple.getAlpha();

        screen.bars.update();

        assertEquals(SEE_THROUGH, screen.topHolder.getBackground().getAlpha());
        assertEquals("the theme's colour stays, with less of it", TranslucentBarsForTests.TOP_COLOUR & 0xFFFFFF,
                ((ColorDrawable) screen.topHolder.getBackground()).getColor() & 0xFFFFFF);
        assertEquals(SEE_THROUGH, screen.tabBar.getBackground().getAlpha());
        assertEquals("a round button keeps its background", 255, screen.searchButton.getBackground().getAlpha());
        assertEquals("a badge keeps its dot", 255, screen.badge.getBackground().getAlpha());
        assertEquals("a tab's ripple is left alone", rippleAlpha, ripple.getAlpha());
        assertEquals("the page under the bars is left alone", 255, screen.page.getBackground().getAlpha());
        assertEquals(2, screen.bars.fills.size());

        String line = statusLine();
        assertNotNull(line);
        assertTrue(line, line.contains(TranslucentBars.MADE_SEE_THROUGH + " 2"));

        // A second frame changes nothing and counts nothing.
        screen.bars.update();
        assertEquals(SEE_THROUGH, screen.topHolder.getBackground().getAlpha());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.MADE_SEE_THROUGH + " 2"));
    }

    /**
     * #588: at the top of the feed only the list's empty padding sits under the top bar, so the
     * page's background showed through it as a plain strip. The top bar's fill keeps Facebook's own
     * alpha there and goes see-through in proportion to how far the list's highest row reaches
     * under the bar; the tab bar keeps the usual. A row of stories or reels passing under the bar
     * isn't the feed, and with no list under it the bar is as before.
     */
    @Test
    public void atTheTopOfTheFeedTheTopBarKeepsItsColorUntilRowsSlideUnderIt() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = new RecyclerView(screen.activity, true);
        View first = new View(screen.activity);
        FrameLayout.LayoutParams firstRow = new FrameLayout.LayoutParams(720, 400);
        firstRow.topMargin = 88;
        feed.addView(first, firstRow);
        screen.page.addView(feed, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();

        screen.bars.update();
        assertEquals("over the list's padding the top bar keeps Facebook's own alpha", 255,
                screen.topHolder.getBackground().getAlpha());
        assertEquals("the tab bar keeps its tint", SEE_THROUGH, screen.tabBar.getBackground().getAlpha());

        firstRow.topMargin = 44;
        first.setLayoutParams(firstRow);
        screen.layOut();
        screen.bars.update();
        Rect rows = new Rect();
        screen.topBar.getGlobalVisibleRect(rows);
        int[] rowTop = new int[2];
        first.getLocationInWindow(rowTop);
        float under = (rows.bottom - rowTop[1]) / (float) rows.height();
        assertTrue("the first row reaches partway under the bar: " + under, under > 0.3f && under < 0.7f);
        int partway = screen.topHolder.getBackground().getAlpha();
        int plain = TranslucentBars.PLAIN_ALPHA;
        int expected = TranslucentBars.seeThrough(255, Math.round(plain + (255 - plain) * (1f - under)));
        assertTrue("the bar goes see-through as far as the first row reaches under it: " + partway + " for " + expected,
                Math.abs(partway - expected) <= 2 && partway > SEE_THROUGH && partway < 255);

        firstRow.topMargin = -200;
        first.setLayoutParams(firstRow);
        screen.layOut();
        screen.bars.update();
        assertEquals("scrolled, the whole tint", SEE_THROUGH, screen.topHolder.getBackground().getAlpha());

        // A row of reels passing under the bar isn't the feed: the tint stays whole.
        screen.page.removeView(feed);
        RecyclerView reelsRow = new RecyclerView(screen.activity, false);
        View tile = new View(screen.activity);
        FrameLayout.LayoutParams tileRow = new FrameLayout.LayoutParams(720, 400);
        tileRow.topMargin = 88;
        reelsRow.addView(tile, tileRow);
        screen.page.addView(reelsRow, new FrameLayout.LayoutParams(720, 1200));
        screen.layOut();
        ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        screen.bars.update();
        assertEquals("a row of reels isn't the feed", SEE_THROUGH, screen.topHolder.getBackground().getAlpha());
    }

    /**
     * #588: as the main screen starts, the bar can draw before the feed is laid out under it. The
     * look then finds no feed and the bar is see-through over what becomes the feed's padding, a
     * strip, so the next look comes a tenth of a second later instead of a second.
     */
    @Test
    public void aFeedLaidOutJustAfterTheFirstLookIsFoundWithinATenthOfASecond() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        assertEquals("with no feed yet the bar is see-through", SEE_THROUGH, screen.topHolder.getBackground().getAlpha());

        RecyclerView feed = new RecyclerView(screen.activity, true);
        View first = new View(screen.activity);
        FrameLayout.LayoutParams firstRow = new FrameLayout.LayoutParams(720, 400);
        firstRow.topMargin = 88;
        feed.addView(first, firstRow);
        screen.page.addView(feed, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        ShadowLooper.idleMainLooper(TranslucentBars.FEED_RETRY_MS + 1, TimeUnit.MILLISECONDS);
        screen.bars.update();
        assertEquals("the feed's padding under the bar keeps Facebook's own alpha", 255,
                screen.topHolder.getBackground().getAlpha());
    }

    /**
     * #588: on a pull to refresh the feed goes without rows for a moment before its new ones come
     * in, and a list with no rows can't scroll, so it was no longer taken for the feed and the top
     * bar went see-through over its empty top: the band flashed. The feed found before stays the
     * feed while it's still under the bar, and with no rows only its empty top is there. Facebook
     * laying it out lower for a moment is the same. Gone from under the bar, it's no longer the feed.
     */
    @Test
    public void aPullToRefreshKeepsTheTopBarsColorWhileTheFeedWaitsForItsNewRows() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        // As on Android, a list with no rows can't scroll.
        RecyclerView feed = new RecyclerView(screen.activity, true) {
            @Override
            public boolean canScrollVertically(int direction) {
                return getChildCount() > 0 && super.canScrollVertically(direction);
            }
        };
        FrameLayout.LayoutParams firstRow = new FrameLayout.LayoutParams(720, 400);
        firstRow.topMargin = 88;
        feed.addView(new View(screen.activity), firstRow);
        screen.page.addView(feed, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        screen.bars.update();
        assertEquals("at the top of the feed the bar keeps its color", 255, screen.topHolder.getBackground().getAlpha());

        // The refresh: the old rows go before the new ones come in.
        feed.removeAllViews();
        screen.layOut();
        screen.bars.update();
        assertEquals("with no rows only the feed's empty top is under the bar", 255,
                screen.topHolder.getBackground().getAlpha());
        ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        screen.bars.update();
        assertEquals("and the next look keeps it", 255, screen.topHolder.getBackground().getAlpha());

        // The new rows come in with the feed laid out lower for a moment.
        FrameLayout.LayoutParams newRow = new FrameLayout.LayoutParams(720, 400);
        newRow.topMargin = 88;
        View row = new View(screen.activity);
        feed.addView(row, newRow);
        feed.setTranslationY(120);
        screen.layOut();
        screen.bars.update();
        assertEquals("a feed laid out lower is still the feed", 255, screen.topHolder.getBackground().getAlpha());

        feed.setTranslationY(0);
        newRow.topMargin = -200;
        row.setLayoutParams(newRow);
        screen.layOut();
        screen.bars.update();
        assertEquals("scrolled, the whole tint", SEE_THROUGH, screen.topHolder.getBackground().getAlpha());

        screen.page.removeView(feed);
        screen.layOut();
        ShadowLooper.idleMainLooper(TranslucentBars.RESCAN_MS + 1, TimeUnit.MILLISECONDS);
        screen.bars.update();
        assertEquals("with the feed gone the bar is as before", SEE_THROUGH, screen.topHolder.getBackground().getAlpha());
    }

    @Test
    public void withTheTabBarAtTheTopBothRowsOfTheOneHolderGoSeeThrough() {
        TranslucentBarsForTests.TabBarOnTop screen = new TranslucentBarsForTests.TabBarOnTop();
        assertSame("one holder for both rows", screen.header, TranslucentBars.barOf(screen.topBar, 1600));
        assertSame(screen.header, TranslucentBars.barOf(screen.tabBar, 1600));

        screen.bars.update();

        assertEquals(SEE_THROUGH, screen.topRow.getBackground().getAlpha());
        assertEquals(SEE_THROUGH, screen.tabBar.getBackground().getAlpha());
        assertEquals("the line under the rows keeps its colour", 255, screen.line.getBackground().getAlpha());
        assertEquals("the page under the header is left alone", 255, screen.page.getBackground().getAlpha());
        assertEquals(2, screen.bars.fills.size());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.MADE_SEE_THROUGH + " 2"));
    }

    @Test
    public void theFrostStaysInsideTheRowsOnTheFeedsSide() {
        // A tab bar at the bottom whose holder reaches 100 pixels above its tabs.
        Rect area = new Rect(0, 1340, 720, 1600);
        TranslucentBars.keepInside(area, new Rect(0, 1440, 720, 1600), 1600);
        assertEquals(new Rect(0, 1440, 720, 1600), area);

        // A header at the top: the status bar above its rows stays frosted, nothing below them.
        area = new Rect(0, 0, 720, 260);
        TranslucentBars.keepInside(area, new Rect(0, 48, 720, 226), 1600);
        assertEquals(new Rect(0, 0, 720, 226), area);

        area = new Rect(0, 1340, 720, 1600);
        TranslucentBars.keepInside(area, new Rect(), 1600);
        assertEquals("no rows on screen leaves it as it was", new Rect(0, 1340, 720, 1600), area);
    }

    @Test
    @Config(sdk = 34) // not 33: ColdStartHooksTest needs that sandbox to itself
    public void aFadingFrostIsClippedToItsBoxOutsideTheBlur() {
        // #250: a blurred node drawn half faded spread its clamped edge above a tab bar sliding away.
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        int[] origin = new int[2];
        screen.page.getLocationInWindow(origin);
        TranslucentBars.Frost frost = new TranslucentBars.Frost(screen.page, 47f);
        frost.update(new Rect(0, 1440, 720, 1600), 0.5f, 1, 0f);
        assertEquals("the fade is on the clipping node", 0.5f, frost.node.getAlpha(), 0f);
        assertEquals(1440 - origin[1], frost.node.getTop());
        assertEquals(1600 - origin[1], frost.node.getBottom());
        assertEquals("the blur itself is drawn whole", 1f, frost.blur.getAlpha(), 0f);
        assertEquals(0, frost.blur.getTop());
        // #461: blurred a quarter the size, a sixteenth of the pixels, and drawn back over the whole box.
        assertEquals(40, frost.blur.getBottom());
        assertEquals(180, frost.blur.getRight());
        assertEquals(160, frost.node.getHeight());
        assertEquals(720, frost.node.getWidth());
        assertFalse("a square bar's frost is its box", frost.node.getClipToOutline());

        // #344: a rounded tab bar's frost gets the pill's round ends, and loses them with the pill.
        frost.update(new Rect(36, 1429, 684, 1530), 1f, 2, 50.5f);
        assertTrue(frost.node.getClipToOutline());
        frost.update(new Rect(0, 1440, 720, 1600), 1f, 3, 0f);
        assertFalse(frost.node.getClipToOutline());
        frost.remove();
    }

    @Test
    @Config(sdk = 34)
    public void theSmallCopyStillCoversTheWholeBar() {
        // #461: a size that isn't a multiple of the scale rounds up, so no row or column of the bar
        // is left out of the frost, and a sliver of a bar still gets one pixel.
        assertEquals(4, TranslucentBars.FROST_SCALE);
        assertEquals(40, TranslucentBars.Frost.small(160));
        assertEquals(41, TranslucentBars.Frost.small(161));
        assertEquals(1, TranslucentBars.Frost.small(1));
        for (int size = 1; size <= 2400; size++) {
            int small = TranslucentBars.Frost.small(size);
            assertTrue(size + " px", small * TranslucentBars.FROST_SCALE >= size);
            assertTrue(size + " px", (small - 1) * TranslucentBars.FROST_SCALE < size);
        }
    }

    @Test
    @Config(sdk = 34)
    public void theFrostOfAScrolledHostIsDrawnWhereTheHostShows() {
        // A host's overlay draws in its scrolled content, so a scrolled host put the frost off by
        // its scroll and left the bar plain over a sharp feed (#250).
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        int[] origin = new int[2];
        screen.page.getLocationInWindow(origin);
        screen.page.scrollTo(720, 0);
        TranslucentBars.Frost frost = new TranslucentBars.Frost(screen.page, 47f);
        frost.update(new Rect(0, 1440, 720, 1600), 1f, 1, 0f);
        Tracking canvas = new Tracking();
        canvas.hardware = true;
        // The host's own drawing: its overlay comes after the scroll is applied.
        canvas.translate(-720, 0);

        frost.draw(canvas);

        assertEquals(1, canvas.nodes.size());
        assertEquals("on screen, over the bar", new Rect(0, 1440 - origin[1], 720, 1600 - origin[1]), canvas.nodes.get(0));
        frost.remove();
    }

    @Test
    public void aPageHoldingASurfaceViewIsSeenAnywhereInIt() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Rect box = new Rect();
        assertFalse(TranslucentBars.holdsSurface(screen.page, box));
        FrameLayout reel = new FrameLayout(screen.activity);
        reel.addView(new SurfaceView(screen.activity));
        FrameLayout pageOfReels = new FrameLayout(screen.activity);
        pageOfReels.addView(new View(screen.activity));
        pageOfReels.addView(reel);
        screen.page.addView(pageOfReels);
        screen.layOut();
        assertTrue(TranslucentBars.holdsSurface(screen.page, box));
        assertTrue(TranslucentBars.holdsSurface(new SurfaceView(screen.activity), box));
    }

    @Test
    public void theFrostIsCopiedAroundAFeedVideoAndClearedWhereItIs() {
        // #250: a feed video anywhere on Home kept both bars plain, which read as the frost turning
        // into a dark strip each time one scrolled into view. The copy now leaves the video out.
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawn far = new Drawn(screen.activity);
        FrameLayout post = new FrameLayout(screen.activity);
        Drawn title = new Drawn(screen.activity);
        Video video = new Video(screen.activity);
        post.addView(title, new FrameLayout.LayoutParams(720, 100));
        FrameLayout.LayoutParams below = new FrameLayout.LayoutParams(720, 200);
        below.topMargin = 100;
        post.addView(video, below);
        screen.page.addView(far, new FrameLayout.LayoutParams(720, 600));
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(720, 300);
        low.topMargin = 1350;
        screen.page.addView(post, low);
        screen.layOut();
        Rect tabBar = new Rect(0, 1400, 720, 1600);
        Tracking canvas = new Tracking();

        TranslucentBars.record(screen.page, canvas, tabBar, new Rect());

        assertEquals("the post's title under the bar is copied", 1, title.draws);
        assertEquals("the video itself never is", 0, video.draws);
        assertEquals("a post nowhere near the bar isn't drawn", 0, far.draws);
        assertEquals("the copy is cleared where the video is", 1, canvas.cleared.size());
        assertEquals(new Rect(0, 1450, 720, 1650), canvas.cleared.get(0));
        assertEquals("the area is given back as it was", new Rect(0, 1400, 720, 1600), tabBar);

        post.removeView(video);
        screen.layOut();
        canvas = new Tracking();
        TranslucentBars.record(screen.page, canvas, tabBar, new Rect());
        assertEquals("with no video the page is drawn whole", 1, far.draws);
        assertTrue(canvas.cleared.isEmpty());
    }

    /** A view that counts its draws. */
    private static final class Drawn extends View {
        int draws;

        Drawn(Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            draws++;
        }
    }

    /** A video's SurfaceView that counts its draws. */
    private static final class Video extends SurfaceView {
        int draws;

        Video(Context context) {
            super(context);
        }

        @Override
        public void draw(Canvas canvas) {
            draws++;
            super.draw(canvas);
        }
    }

    /**
     * A canvas that keeps its translation and scale, each cleared box, each node drawn, in its
     * starting coordinates, whether it was drawn upside down, and each colour drawn over it all.
     */
    private static final class Tracking extends Canvas {
        final List<Rect> cleared = new ArrayList<>();
        final List<Rect> nodes = new ArrayList<>();
        final List<Boolean> turned = new ArrayList<>();
        final List<Integer> colours = new ArrayList<>();
        boolean hardware;
        private final Deque<float[]> stack = new ArrayDeque<>();
        private float x;
        private float y;
        private float scaleX = 1f;
        private float scaleY = 1f;

        @Override
        public int save() {
            stack.push(new float[]{x, y, scaleX, scaleY});
            return stack.size();
        }

        @Override
        public void restore() {
            float[] top = stack.pop();
            x = top[0];
            y = top[1];
            scaleX = top[2];
            scaleY = top[3];
        }

        @Override
        public void restoreToCount(int count) {
            while (stack.size() >= count) restore();
        }

        @Override
        public void translate(float dx, float dy) {
            x += dx * scaleX;
            y += dy * scaleY;
        }

        @Override
        public void scale(float sx, float sy) {
            scaleX *= sx;
            scaleY *= sy;
        }

        @Override
        public void drawColor(int colour) {
            colours.add(colour);
        }

        @Override
        public void drawRect(float left, float top, float right, float bottom, Paint paint) {
            if (paint.getXfermode() instanceof PorterDuffXfermode) {
                cleared.add(new Rect(Math.round(left + x), Math.round(top + y), Math.round(right + x), Math.round(bottom + y)));
            }
        }

        @Override
        public boolean isHardwareAccelerated() {
            return hardware;
        }

        @Override
        public void drawRenderNode(RenderNode node) {
            float left = x + node.getLeft() * scaleX;
            float right = x + node.getRight() * scaleX;
            float top = y + node.getTop() * scaleY;
            float bottom = y + node.getBottom() * scaleY;
            nodes.add(new Rect(Math.round(Math.min(left, right)), Math.round(Math.min(top, bottom)),
                    Math.round(Math.max(left, right)), Math.round(Math.max(top, bottom))));
            turned.add(scaleY < 0f);
        }
    }

    @Test
    public void theStripBehindTheStatusBarIsFoundByItsShape() {
        // #507: on Android 15 Facebook 588 paints its own strip behind the status bar, a plain view
        // along the top of the content view as tall as the status bar, and lays its screen out below.
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        assertSame(strip, TranslucentBars.stripOf(screen.window, 75));
        assertNull("not as tall as the status bar", TranslucentBars.stripOf(screen.window, 80));
        assertNull("no status bar to sit behind", TranslucentBars.stripOf(screen.window, 0));
        strip.setVisibility(View.INVISIBLE);
        assertNull(TranslucentBars.stripOf(screen.window, 75));
        strip.setVisibility(View.VISIBLE);
        strip.setBackground(new ColorDrawable(0));
        assertNull("a clear strip shows what's under it already", TranslucentBars.stripOf(screen.window, 75));
        strip.setBackground(new GradientDrawable());
        assertNull("only a plain colour", TranslucentBars.stripOf(screen.window, 75));
    }

    @Test
    @Config(sdk = 34)
    public void theStripIsFrostedWithTheBandUnderItTurnedOver() {
        // #507: nothing of the feed runs behind the strip, so it gets the band of the top bar's host
        // just under it, blurred the way the bar's frost is and drawn turned over, so the two blurs
        // meet at the strip's bottom edge, under the strip's colour as see-through as a frosted bar's.
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        screen.bars.frostStrip(screen.window, screen.page, 75);
        TranslucentBars.StripFrost frost = (TranslucentBars.StripFrost) screen.bars.strip;
        assertNotNull("the strip got its frost", frost);
        assertSame(strip, frost.strip);
        assertEquals("the page's band just under the strip", new Rect(0, 0, 720, 75), frost.band);
        assertEquals(new Rect(0, 0, 720, 75),
                new Rect(frost.node.getLeft(), frost.node.getTop(), frost.node.getRight(), frost.node.getBottom()));
        assertEquals("blurred at a quarter of the size", 180, frost.blur.getRight());
        assertEquals(19, frost.blur.getBottom());
        int kept = TranslucentBars.seeThrough(255, true);
        assertEquals((kept << 24) | 0x242526, frost.tint);
        assertEquals("Facebook's own colour is clear under it, which the frost draws (#671)", 0,
                Color.alpha(((ColorDrawable) strip.getBackground()).getColor()));
        assertSame("and the strip is still found", strip, screen.bars.stripNow(screen.window, 75));

        Tracking turned = new Tracking();
        TranslucentBars.StripFrost.turnOver(turned, frost.blur, 720, 75, 0x80123456, null, new Paint(), new Rect());
        assertEquals("drawn back over the whole strip", new Rect(0, -1, 720, 75), turned.nodes.get(0));
        assertTrue("upside down, the band's top row along the strip's bottom", turned.turned.get(0));
        assertEquals("then the tint over it", 1, turned.colours.size());
        assertEquals(0x80123456, (int) turned.colours.get(0));

        Tracking drawn = new Tracking();
        drawn.hardware = true;
        frost.draw(drawn);
        assertEquals(new Rect(0, 0, 720, 75), drawn.nodes.get(0));

        screen.bars.frostStrip(screen.window, null, 75);
        assertNull("no top bar over a page, the strip as Facebook paints it", screen.bars.strip);
        assertEquals("its own colour back", TranslucentBarsForTests.TOP_COLOUR,
                ((ColorDrawable) strip.getBackground()).getColor());
        screen.bars.frostStrip(screen.window, screen.page, 75);
        assertNotNull(screen.bars.strip);
        screen.bars.giveBack();
        assertNull("the switch going off takes it away", screen.bars.strip);
    }

    @Test
    @Config(sdk = 34)
    public void withNoBlurTheStripKeepsItsColorInsteadOfAReflection() {
        // Discussion #674: at Blur strength 0 the band under the strip was still drawn turned over,
        // a sharp mirror of the posts under the top bar, which read as a reflection over the bar.
        // Nothing of the feed runs behind the strip, so with no blur it keeps Facebook's own color.
        Settings.SEE_THROUGH_BLUR.save("0");
        Settings.SEE_THROUGH_OPACITY.save("0");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        screen.bars.frostStrip(screen.window, screen.page, 75);
        assertNull("no copy of the posts turned over", screen.bars.strip);
        assertEquals("Facebook's own color", TranslucentBarsForTests.TOP_COLOUR,
                ((ColorDrawable) strip.getBackground()).getColor());

        Settings.SEE_THROUGH_BLUR.save("100");
        screen.bars.frostStrip(screen.window, screen.page, 75);
        assertNotNull("a blur brings the frost back", screen.bars.strip);
        Settings.SEE_THROUGH_BLUR.save("0");
        screen.bars.frostStrip(screen.window, screen.page, 75);
        assertNull("and no blur takes it away again", screen.bars.strip);
        assertEquals(TranslucentBarsForTests.TOP_COLOUR, ((ColorDrawable) strip.getBackground()).getColor());
    }

    @Test
    @Config(sdk = 34)
    public void noFrostDrawsIntoAFrostsCopy() {
        // #507: the strip copies the page, whose overlay holds the top bar's frost, and a frost drawn
        // into another's copy would be blurred twice.
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        TranslucentBars.Frost frost = new TranslucentBars.Frost(screen.page, 47f);
        frost.update(new Rect(0, 75, 720, 163), 1f, 1, 0f);
        TranslucentBars.StripFrost stripFrost = new TranslucentBars.StripFrost(strip, screen.page, 47f);
        stripFrost.update(0x80242526, 1, null, false);
        Tracking canvas = new Tracking();
        canvas.hardware = true;
        // #553: a view the copy draws rebuilds its own drawing on a canvas of its own, and a frost
        // in its overlay, the tab bar's under the top bar's host, has to stay in that drawing, or the
        // frame after shows the tab bar with no frost.
        Tracking rebuilt = new Tracking();
        rebuilt.hardware = true;
        TranslucentBars.copy = canvas;
        try {
            frost.draw(canvas);
            stripFrost.draw(canvas);
            assertTrue("a frost drew itself into a copy", canvas.nodes.isEmpty());
            frost.draw(rebuilt);
            stripFrost.draw(rebuilt);
            assertEquals("a frost left itself out of a view's drawing rebuilt during a copy", 2, rebuilt.nodes.size());
        } finally {
            TranslucentBars.copy = null;
        }
        frost.draw(canvas);
        stripFrost.draw(canvas);
        assertEquals(2, canvas.nodes.size());
        frost.remove();
        stripFrost.remove();
    }

    @Test
    public void aHiddenPageHoldingASurfaceViewDoesntCount() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        FrameLayout reels = new FrameLayout(screen.activity);
        reels.addView(new SurfaceView(screen.activity));
        screen.page.addView(reels);
        screen.layOut();
        Rect box = new Rect();
        assertTrue(TranslucentBars.holdsSurface(screen.page, box));
        reels.setVisibility(View.GONE);
        assertFalse("a gone page", TranslucentBars.holdsSurface(screen.page, box));
        reels.setVisibility(View.INVISIBLE);
        assertFalse("an invisible page", TranslucentBars.holdsSurface(screen.page, box));
    }

    @Test
    public void anotherTabsPageWaitingBesideTheScreenDoesntCount() {
        // Facebook 583 lays each opened tab's page beside the next in one pager and scrolls it to
        // the one shown, so Reels waits beside Home with its video once it's been opened (#188).
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        LinearLayout pager = new LinearLayout(screen.activity);
        FrameLayout home = new FrameLayout(screen.activity);
        FrameLayout reels = new FrameLayout(screen.activity);
        reels.addView(new SurfaceView(screen.activity));
        pager.addView(home, new LinearLayout.LayoutParams(720, 1600));
        pager.addView(reels, new LinearLayout.LayoutParams(720, 1600));
        screen.page.addView(pager, new FrameLayout.LayoutParams(1440, 1600));
        screen.layOut();
        Rect box = new Rect();
        assertFalse("Home shown, Reels beside it", TranslucentBars.holdsSurface(screen.page, box));
        pager.scrollTo(720, 0);
        assertTrue("Reels shown", TranslucentBars.holdsSurface(screen.page, box));
        pager.scrollTo(360, 0);
        assertTrue("halfway between them", TranslucentBars.holdsSurface(screen.page, box));
        pager.scrollTo(0, 0);
        reels.setTranslationX(-720);
        assertTrue("slid over Home", TranslucentBars.holdsSurface(screen.page, box));
        reels.setTranslationX(0);
        assertFalse(TranslucentBars.holdsSurface(screen.page, box));
        assertEquals("the scratch box is the page's", new Rect(0, 0, 720, 1600), box);
    }

    @Test
    public void aColourFacebookSetsAgainIsMadeSeeThroughAgain() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        // A theme change: Facebook's own setBackgroundColor reuses the ColorDrawable, fully drawn.
        screen.topHolder.setBackgroundColor(0xFFFFFFFF);
        assertEquals(255, screen.topHolder.getBackground().getAlpha());
        screen.bars.update();
        assertEquals(SEE_THROUGH, screen.topHolder.getBackground().getAlpha());
        assertEquals(0xFFFFFF, ((ColorDrawable) screen.topHolder.getBackground()).getColor() & 0xFFFFFF);

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals("the new colour comes back whole", 0xFFFFFFFF, ((ColorDrawable) screen.topHolder.getBackground()).getColor());
    }

    @Test
    public void facebooksOwnFadeIsScaledAndItsAlphaIsWhatComesBack() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        GradientDrawable header = new GradientDrawable();
        header.setColor(0xFF1877F2);
        screen.topHolder.setBackground(header);
        screen.bars.update();
        assertEquals(SEE_THROUGH, header.getAlpha());

        // Facebook fades its header's drawable as it scrolls.
        header.setAlpha(0x80);
        screen.bars.update();
        assertEquals(TranslucentBars.seeThrough(0x80, false), header.getAlpha());

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals("Facebook's own fade comes back, not full", 0x80, header.getAlpha());
        assertTrue(screen.bars.fills.isEmpty());
    }

    @Test
    public void offOrPausedEveryFillGetsFacebooksAlphaBackAndOnAgainItGoesAgain() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        assertEquals(SEE_THROUGH, screen.tabBar.getBackground().getAlpha());

        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(why);
            screen.bars.update();
            assertEquals("paused by " + why, 255, screen.topHolder.getBackground().getAlpha());
            assertEquals("paused by " + why, 255, screen.tabBar.getBackground().getAlpha());
            assertTrue(screen.bars.fills.isEmpty());
            PauseForTests.resume();
            screen.bars.update();
            assertEquals("running again after " + why, SEE_THROUGH, screen.tabBar.getBackground().getAlpha());
        }

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals(255, screen.topHolder.getBackground().getAlpha());
        assertEquals(255, screen.tabBar.getBackground().getAlpha());
        assertEquals(TranslucentBarsForTests.TOP_COLOUR, ((ColorDrawable) screen.topHolder.getBackground()).getColor());
        assertTrue(statusLine(), statusLine().contains(TranslucentBars.GIVEN_BACK));
        // Off, frames leave Facebook's alpha alone.
        screen.topHolder.getBackground().setAlpha(0x40);
        int facebooks = screen.topHolder.getBackground().getAlpha();
        screen.bars.update();
        assertEquals(facebooks, screen.topHolder.getBackground().getAlpha());
    }

    @Test
    public void aDrawableFacebookTakesOutOrHidesGetsItsAlphaBack() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        Drawable old = screen.topHolder.getBackground();
        ColorDrawable replacement = new ColorDrawable(0xFF101010);
        screen.topHolder.setBackground(replacement);
        screen.bars.update();
        assertEquals("one Facebook took out may go somewhere else", 255, old.getAlpha());
        assertEquals(SEE_THROUGH, replacement.getAlpha());

        screen.tabHolder.setVisibility(View.GONE);
        screen.layOut();
        screen.bars.update();
        assertEquals("a hidden bar's fill comes back", 255, screen.tabBar.getBackground().getAlpha());
        assertEquals(SEE_THROUGH, replacement.getAlpha());
    }

    @Test
    public void aStoppedWindowGivesEverythingBackAndStopsAsking() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        screen.bars.stop();
        assertEquals(255, screen.topHolder.getBackground().getAlpha());
        screen.bars.update();
        assertEquals(255, screen.topHolder.getBackground().getAlpha());
    }

    @Test
    public void onlyTheMainScreenGetsBars() {
        Activity other = Robolectric.buildActivity(Activity.class).setup().get();
        new TranslucentBars.Screens().onActivityResumed(other);
        synchronized (TranslucentBars.WINDOWS) {
            assertFalse(TranslucentBars.WINDOWS.containsKey(other.getWindow().getDecorView()));
        }
        assertEquals("Facebook's main screen", "com.facebook.katana.activity.FbMainTabActivity", TranslucentBars.MAIN_SCREEN);
    }

    @Test
    public void theAlphaKeepsMostOfTheBarsColour() {
        assertEquals(0xC0, TranslucentBars.seeThrough(255, false));
        assertEquals(0xA6, TranslucentBars.seeThrough(255, true));
        assertEquals(0, TranslucentBars.seeThrough(0, true));
        assertTrue("frost lets more through", TranslucentBars.seeThrough(255, true) < TranslucentBars.seeThrough(255, false));
    }

    /** #425: Bar opacity picks how much of the bars' color stays, frost or not, and a new pick shows on the next frame. */
    @Test
    public void barOpacityPicksWhatStaysAndANewPickShowsOnTheNextFrame() {
        assertEquals("blank is the stock amount", 0xC0, TranslucentBars.keptAlpha(false));
        assertEquals(0xA6, TranslucentBars.keptAlpha(true));
        assertEquals(75, TranslucentBars.PLAIN_PERCENT);
        assertEquals(65, TranslucentBars.FROSTED_PERCENT);

        Settings.SEE_THROUGH_OPACITY.save("30");
        assertEquals(77, TranslucentBars.keptAlpha(false));
        assertEquals("the same over frost", 77, TranslucentBars.keptAlpha(true));
        assertEquals(77, TranslucentBars.seeThrough(255, true));
        Settings.SEE_THROUGH_OPACITY.save("0");
        assertEquals("nothing of the color", 0, TranslucentBars.keptAlpha(true));
        Settings.SEE_THROUGH_OPACITY.save("100");
        assertEquals("as solid as Facebook draws it", 255, TranslucentBars.keptAlpha(true));
        assertEquals(100, TranslucentBars.opacityPercent("250"));
        assertEquals(-1, TranslucentBars.opacityPercent("abc"));
        assertEquals(-1, TranslucentBars.opacityPercent(" "));
        assertEquals(-1, TranslucentBars.opacityPercent(null));

        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        GradientDrawable header = new GradientDrawable();
        header.setColor(0xFF1877F2);
        screen.topHolder.setBackground(header);
        Settings.SEE_THROUGH_OPACITY.save("");
        screen.bars.update();
        assertEquals(0xC0, header.getAlpha());

        Settings.SEE_THROUGH_OPACITY.save("40");
        screen.bars.update();
        assertEquals("a new pick shows on the next frame", 102, header.getAlpha());

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals("Facebook's own alpha comes back", 255, header.getAlpha());
    }

    @Test
    public void blurStrengthScalesTheFrostFromNoneToThreeTimes() {
        // #596: the blur behind the see-through bars was one fixed amount.
        assertEquals("blank is the stock blur", 100, TranslucentBars.blurPercent(""));
        assertEquals(100, TranslucentBars.blurPercent(null));
        assertEquals(100, TranslucentBars.blurPercent("abc"));
        assertEquals(0, TranslucentBars.blurPercent("0"));
        assertEquals(300, TranslucentBars.blurPercent("350"));
        assertEquals(50, TranslucentBars.blurPercent(" 50 "));

        assertEquals("the stock radius", 36f, TranslucentBars.frostRadius(2f), 0f);
        Settings.SEE_THROUGH_BLUR.save("50");
        assertEquals(18f, TranslucentBars.frostRadius(2f), 0f);
        Settings.SEE_THROUGH_BLUR.save("0");
        assertEquals("no blur at all", 0f, TranslucentBars.frostRadius(2f), 0f);
        Settings.SEE_THROUGH_BLUR.save("300");
        assertEquals(108f, TranslucentBars.frostRadius(2f), 0f);
    }

    @Test
    @Config(sdk = 34)
    public void aNewBlurStrengthReachesAFrostAlreadyDrawn() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        TranslucentBars.Frost frost = new TranslucentBars.Frost(screen.page, 36f);
        assertEquals(36f, frost.radius, 0f);
        frost.radius(0f);
        assertEquals("a sharp feed behind the bar", 0f, frost.radius, 0f);
        frost.radius(72f);
        assertEquals(72f, frost.radius, 0f);
        frost.update(new Rect(0, 1440, 720, 1600), 1f, 1, 0f);
        assertEquals("the box is the same at any blur", 160, frost.node.getHeight());
        frost.remove();
    }
}
