/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.viewpager.widget.ViewPager;

import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.navigation.tabbar.ui.TabBarContainerLayout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #744: Slide along the tab bar. A finger down on a tab that moves sideways opens each tab as it
 * gets there, through the tab's own click, and the tab it went down on takes no tap; letting go
 * keeps the tab under it, a cancelled slide goes back to the tab it started from, and a tap or a
 * drag up the bar stays Facebook's. Off or paused, the touch is Facebook's whatever it does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w400dp-h800dp-mdpi")
public class TabSlideTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<FbMainTabActivity> controller;
    private Activity main;
    private final List<View> tabs = new ArrayList<>();
    /** The tabs clicked, in order, by index. */
    private final List<Integer> clicked = new ArrayList<>();
    private long downTime;

    @Before
    public void start() {
        HookStatus.clear();
        Settings.SLIDE_TAB_BAR.save(true);
        controller = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        main = controller.get();
        FrameLayout screen = new FrameLayout(main);
        TabBarContainerLayout bar = new TabBarContainerLayout(main);
        LinearLayout row = new LinearLayout(main);
        for (int i = 0; i < 4; i++) {
            View tab = new View(main);
            int index = i;
            tab.setOnClickListener(clickedTab -> {
                clicked.add(index);
                for (View each : tabs) each.setSelected(each == clickedTab);
            });
            tabs.add(tab);
            row.addView(tab, new LinearLayout.LayoutParams(0, 100, 1f));
        }
        tabs.get(0).setSelected(true);
        bar.addView(row, new FrameLayout.LayoutParams(400, 100));
        screen.addView(bar, new FrameLayout.LayoutParams(400, 100, Gravity.BOTTOM));
        main.setContentView(screen);
        shadowOf(Looper.getMainLooper()).idle();
        TabSlide.activityResumed(main);
    }

    @After
    public void restore() {
        if (controller != null) controller.close();
        PauseForTests.resume();
        Settings.SLIDE_TAB_BAR.resetToDefault();
        HookStatus.clear();
    }

    /** The middle of [tab] on screen. */
    private float[] middle(int tab) {
        int[] at = new int[2];
        View view = tabs.get(tab);
        view.getLocationOnScreen(at);
        return new float[] { at[0] + view.getWidth() / 2f, at[1] + view.getHeight() / 2f };
    }

    private boolean touch(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) downTime = now;
        MotionEvent event = MotionEvent.obtain(downTime, now, action, x, y, 0);
        try {
            Window.Callback callback = main.getWindow().getCallback();
            return callback.dispatchTouchEvent(event);
        } finally {
            event.recycle();
            // A tap's click is posted.
            shadowOf(Looper.getMainLooper()).idle();
        }
    }

    @Test
    public void aSlideOpensEachTabAsTheFingerReachesItAndKeepsTheLastOne() {
        float[] first = middle(0);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(1)[0], first[1]);
        assertEquals("the next tab opens as the finger gets there", Arrays.asList(1), clicked);
        touch(MotionEvent.ACTION_MOVE, middle(2)[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(2)[0] + 5, first[1]);
        touch(MotionEvent.ACTION_UP, middle(2)[0] + 5, first[1]);
        assertEquals("one click a tab, and none for the tab the finger went down on", Arrays.asList(1, 2), clicked);
        assertTrue(tabs.get(2).isSelected());
        String line = statusLine();
        assertTrue(String.valueOf(line), line != null && line.contains(TabSlide.OPENED + " 2"));
    }

    @Test
    public void aSlidingHighlightTracksTheFingerBetweenTabCentersAndSnapsBackOnRelease() {
        GlassLook glass = new GlassLook();
        android.graphics.Rect box = new android.graphics.Rect(4, 7, 96, 93);
        float[] first = middle(0);
        float[] next = middle(1);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, next[0] - 24, first[1]);
        assertTrue(glass.bubble(tabs.get(1), box));
        assertEquals(126f, glass.bubble.drawn.centerX(), 0.01f);
        touch(MotionEvent.ACTION_MOVE, next[0] + 19, first[1]);
        assertTrue(glass.bubble(tabs.get(1), box));
        assertEquals(169f, glass.bubble.drawn.centerX(), 0.01f);
        assertEquals(Collections.singletonList(1), clicked);
        touch(MotionEvent.ACTION_UP, next[0] + 19, first[1]);
        assertTrue(glass.bubble(tabs.get(1), box));
        assertEquals(150f, glass.bubble.to.centerX(), 0.01f);
        glass.remove();
    }

    private ViewPager tabPager() {
        ViewPager pager = new ViewPager(main);
        for (int i = 0; i < tabs.size(); i++) pager.addView(new FrameLayout(main));
        View row = (View) tabs.get(0).getParent();
        View bar = (View) row.getParent();
        ((FrameLayout) bar.getParent()).addView(pager, 0, new FrameLayout.LayoutParams(400, 600));
        shadowOf(Looper.getMainLooper()).idle();
        return pager;
    }

    private void scroll(ViewPager pager, int offset) {
        pager.scrollTo(offset, 0);
        // A real window dispatches the scroll before pre-draw. Robolectric's scrollTo doesn't.
        ReflectionHelpers.callInstanceMethod(pager.getViewTreeObserver(), "dispatchOnScrollChanged");
        pager.getViewTreeObserver().dispatchOnPreDraw();
    }

    @Test
    public void aSwipeAcrossThePageFollowsThePagerThroughReleaseWithoutClickingATab() {
        ViewPager pager = tabPager();
        View row = (View) tabs.get(0).getParent();
        GlassLook glass = new GlassLook();
        android.graphics.Rect box = new android.graphics.Rect(4, 7, 96, 93);
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(pager, 100);
        assertTrue(glass.bubble(tabs.get(0), box));
        assertEquals("a quarter page moves the bubble a quarter tab", 75f, glass.bubble.drawn.centerX(), 0.01f);
        scroll(pager, 200);
        assertTrue(glass.bubble(tabs.get(0), box));
        assertEquals(100f, glass.bubble.drawn.centerX(), 0.01f);
        touch(MotionEvent.ACTION_UP, 120, 300);
        // Facebook can select the destination before the page finishes sliding.
        tabs.get(0).setSelected(false);
        tabs.get(1).setSelected(true);
        scroll(pager, 300);
        assertTrue(glass.bubble(tabs.get(1), box));
        assertEquals(125f, glass.bubble.drawn.centerX(), 0.01f);
        scroll(pager, 400);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
        glass.remove();
    }

    private ViewPager settlingPager() {
        ViewPager pager = tabPager();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(pager, 160);
        touch(MotionEvent.ACTION_UP, 120, 300);
        tabs.get(0).setSelected(false);
        tabs.get(1).setSelected(true);
        scroll(pager, 240);
        return pager;
    }

    @Test
    public void reversingAPageStillSettlingKeepsTheOriginalPageBounds() {
        ViewPager pager = settlingPager();
        View row = (View) tabs.get(0).getParent();
        touch(MotionEvent.ACTION_DOWN, 80, 300);
        assertEquals(110, TabSlide.highlight(row).area.centerX());
        touch(MotionEvent.ACTION_MOVE, 230, 300);
        scroll(pager, 120);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800));
        assertEquals("30% of the original page", 80, TabSlide.highlight(row).area.centerX());
        touch(MotionEvent.ACTION_UP, 230, 300);
        tabs.get(1).setSelected(false);
        tabs.get(0).setSelected(true);
        scroll(pager, 0);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void catchingAPageCanContinuePastItsDestination() {
        ViewPager pager = settlingPager();
        View row = (View) tabs.get(0).getParent();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        scroll(pager, 400);
        touch(MotionEvent.ACTION_MOVE, 210, 300);
        scroll(pager, 520);
        assertNotNull(TabSlide.highlight(row));
        assertEquals(180, TabSlide.highlight(row).area.centerX());
        touch(MotionEvent.ACTION_CANCEL, 210, 300);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void aFastSecondSwipeCanSkipTheFrameAtThePageBoundary() {
        ViewPager pager = settlingPager();
        View row = (View) tabs.get(0).getParent();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 210, 300);
        touch(MotionEvent.ACTION_UP, 210, 300);
        scroll(pager, 520);
        assertNotNull(TabSlide.highlight(row));
        assertEquals(180, TabSlide.highlight(row).area.centerX());
        scroll(pager, 680);
        assertEquals(220, TabSlide.highlight(row).area.centerX());
        scroll(pager, 800);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void aSwipeBackOnThePageCanTurnAroundWithoutMovingToAnotherTab() {
        ViewPager pager = tabPager();
        View row = (View) tabs.get(0).getParent();
        tabs.get(0).setSelected(false);
        tabs.get(1).setSelected(true);
        scroll(pager, 400);
        touch(MotionEvent.ACTION_DOWN, 60, 300);
        touch(MotionEvent.ACTION_MOVE, 260, 300);
        scroll(pager, 240);
        RoundedTabBar.Spot spot = TabSlide.highlight(row);
        assertNotNull("a partial swipe back moves the spot on a plain bar too", spot);
        assertEquals(110, spot.area.centerX());
        scroll(pager, 360);
        assertEquals(140, spot.area.centerX());
        touch(MotionEvent.ACTION_CANCEL, 260, 300);
        scroll(pager, 400);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
        assertTrue(tabs.get(1).isSelected());
    }

    @Test
    public void aPagerInsideTheFeedNeverMovesTheTabHighlight() {
        ViewPager pager = tabPager();
        ViewPager carousel = new ViewPager(main);
        carousel.addView(new View(main));
        carousel.addView(new View(main));
        ((FrameLayout) pager.getChildAt(0)).addView(carousel);
        shadowOf(Looper.getMainLooper()).idle();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(carousel, 200);
        assertNull(TabSlide.highlight((View) tabs.get(0).getParent()));
        touch(MotionEvent.ACTION_UP, 120, 300);
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void aMirroredPagerIncludesTheSpaceBetweenPagesOnANarrowBar() {
        ViewPager pager = tabPager();
        pager.setScaleX(-1f);
        View row = (View) tabs.get(0).getParent();
        ((View) row.getParent()).setScaleX(0.8f);
        tabs.get(0).setSelected(false);
        tabs.get(3).setSelected(true);
        pager.getChildAt(1).offsetLeftAndRight(40);
        touch(MotionEvent.ACTION_DOWN, 60, 300);
        touch(MotionEvent.ACTION_MOVE, 280, 300);
        scroll(pager, 220);
        RoundedTabBar.Spot spot = TabSlide.highlight(row);
        assertNotNull(spot);
        assertEquals(300, spot.area.centerX());
        touch(MotionEvent.ACTION_UP, 280, 300);
        scroll(pager, 440);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void aPausedOrDisabledSlideLeavesThePagerAlone() {
        ViewPager pager = tabPager();
        View row = (View) tabs.get(0).getParent();
        Settings.SLIDE_TAB_BAR.save(false);
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(pager, 160);
        assertNull(TabSlide.highlight(row));
        touch(MotionEvent.ACTION_CANCEL, 120, 300);
        scroll(pager, 0);
        Settings.SLIDE_TAB_BAR.save(true);
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(pager, 160);
        assertNotNull(TabSlide.highlight(row));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        scroll(pager, 210);
        assertNull(TabSlide.highlight(row));
        touch(MotionEvent.ACTION_UP, 120, 300);
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void replacingThePagerDuringASwipeDropsItsHighlightRightAway() {
        ViewPager pager = tabPager();
        View row = (View) tabs.get(0).getParent();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        scroll(pager, 160);
        assertNotNull(TabSlide.highlight(row));
        ((FrameLayout) pager.getParent()).removeView(pager);
        assertNull(TabSlide.highlight(row));
        touch(MotionEvent.ACTION_UP, 120, 300);
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void liftingBeforeTheFirstScrollFrameStillFollowsThePage() {
        ViewPager pager = tabPager();
        View row = (View) tabs.get(0).getParent();
        touch(MotionEvent.ACTION_DOWN, 350, 300);
        touch(MotionEvent.ACTION_MOVE, 120, 300);
        pager.scrollTo(100, 0);
        touch(MotionEvent.ACTION_UP, 120, 300);
        scroll(pager, 240);
        assertNotNull(TabSlide.highlight(row));
        assertEquals(110, TabSlide.highlight(row).area.centerX());
        scroll(pager, 400);
        assertNull(TabSlide.highlight(row));
        assertTrue(clicked.isEmpty());
    }

    @Test
    public void slidingInsideTheSameGlassTabSchedulesAnotherFrame() {
        GlassLook glass = new GlassLook();
        View row = (View) tabs.get(0).getParent();
        float[] first = middle(0);
        float[] next = middle(1);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, next[0] - 24, first[1]);
        assertTrue(glass.bubble(tabs.get(1), new android.graphics.Rect(4, 7, 96, 93)));
        shadowOf(row).clearWasInvalidated();
        touch(MotionEvent.ACTION_MOVE, next[0] + 19, first[1]);
        assertTrue(shadowOf(row).wasInvalidated());
        shadowOf(row).clearWasInvalidated();
        touch(MotionEvent.ACTION_UP, next[0] + 19, first[1]);
        assertTrue(shadowOf(row).wasInvalidated());
        glass.remove();
    }

    @Test
    public void slidingAlongAScaledBarUsesTheDisplayedTabWidths() {
        GlassLook glass = new GlassLook();
        View row = (View) tabs.get(0).getParent();
        View bar = (View) row.getParent();
        bar.setPivotX(0f);
        bar.setScaleX(0.8f);
        int[] at = new int[2];
        row.getLocationOnScreen(at);
        touch(MotionEvent.ACTION_DOWN, at[0] + 40, at[1] + 50);
        touch(MotionEvent.ACTION_MOVE, at[0] + 90, at[1] + 50);
        assertEquals(Collections.singletonList(1), clicked);
        assertTrue(glass.bubble(tabs.get(1), new android.graphics.Rect(4, 7, 96, 93)));
        assertEquals(112.5f, glass.bubble.drawn.centerX(), 1f);
        touch(MotionEvent.ACTION_UP, at[0] + 90, at[1] + 50);
        glass.remove();
    }

    @Test
    public void aDragAcrossAMirroredBarTracksTheFingerFromTheRightEdge() {
        View row = (View) tabs.get(0).getParent();
        View bar = (View) row.getParent();
        bar.setPivotX(200f);
        bar.setScaleX(-0.8f);
        int[] origin = new int[2];
        row.getLocationOnScreen(origin);
        touch(MotionEvent.ACTION_DOWN, origin[0] - 40, origin[1] + 50);
        touch(MotionEvent.ACTION_MOVE, origin[0] - 92, origin[1] + 50);
        assertEquals(Collections.singletonList(1), clicked);
        assertNotNull(TabSlide.highlight(row));
        assertEquals(115, TabSlide.highlight(row).area.centerX());
        touch(MotionEvent.ACTION_UP, origin[0] - 92, origin[1] + 50);
        assertNull(TabSlide.highlight(row));
        assertEquals(Collections.singletonList(1), clicked);
    }

    @Test
    public void aSlideFollowsTheNewTabViewsIfOpeningATabRebuildsTheRow() {
        float[] first = middle(0);
        float[] third = middle(2);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(1)[0], first[1]);
        LinearLayout row = (LinearLayout) tabs.get(1).getParent();
        row.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            View replacement = new View(main);
            int index = i;
            replacement.setOnClickListener(v -> clicked.add(index));
            replacement.setSelected(i == 1);
            row.addView(replacement, new LinearLayout.LayoutParams(0, 100, 1f));
        }
        shadowOf(Looper.getMainLooper()).idle();
        touch(MotionEvent.ACTION_MOVE, third[0], third[1]);
        touch(MotionEvent.ACTION_CANCEL, third[0], third[1]);
        assertEquals(Arrays.asList(1, 2, 0), clicked);
    }

    @Test
    public void cancellingWhileTheTabRowIsRebuiltRestoresTheOriginalTabAfterLayout() {
        float[] first = middle(0);
        float[] next = middle(1);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, next[0], first[1]);
        LinearLayout row = (LinearLayout) tabs.get(1).getParent();
        row.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            View replacement = new View(main);
            int index = i;
            replacement.setOnClickListener(v -> clicked.add(index));
            replacement.setSelected(i == 1);
            row.addView(replacement, new LinearLayout.LayoutParams(0, 100, 1f));
        }
        touch(MotionEvent.ACTION_CANCEL, next[0], first[1]);
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50));
        assertEquals(Arrays.asList(1, 0), clicked);
    }

    @Test
    public void liftingWhileTheRowIsEmptyWaitsForTheReplacement() {
        float[] first = middle(0);
        float[] third = middle(2);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(1)[0], first[1]);
        LinearLayout row = (LinearLayout) tabs.get(1).getParent();
        row.removeAllViews();
        touch(MotionEvent.ACTION_UP, third[0], first[1]);
        row.getViewTreeObserver().dispatchOnPreDraw();
        for (int i = 0; i < tabs.size(); i++) {
            View replacement = new View(main);
            int index = i;
            replacement.setOnClickListener(v -> clicked.add(index));
            replacement.setSelected(i == 1);
            row.addView(replacement, new LinearLayout.LayoutParams(0, 100, 1f));
        }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50));
        assertEquals(Arrays.asList(1, 2), clicked);
    }

    @Test
    public void aCancelledSlideGoesBackToTheTabItStartedFrom() {
        float[] first = middle(0);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(3)[0], first[1]);
        touch(MotionEvent.ACTION_CANCEL, middle(3)[0], first[1]);
        assertEquals(Arrays.asList(3, 0), clicked);
        assertTrue(tabs.get(0).isSelected());

        clicked.clear();
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, first[0] + 30, first[1]);
        touch(MotionEvent.ACTION_CANCEL, first[0] + 30, first[1]);
        assertEquals("a second tap on the open tab would scroll Facebook's feed to the top",
                Collections.<Integer>emptyList(), clicked);
    }

    @Test
    public void aTapOrADragUpTheBarStaysFacebooks() {
        float[] second = middle(1);
        touch(MotionEvent.ACTION_DOWN, second[0], second[1]);
        touch(MotionEvent.ACTION_UP, second[0], second[1]);
        assertEquals("a tap still lands on the tab", Arrays.asList(1), clicked);

        clicked.clear();
        touch(MotionEvent.ACTION_DOWN, second[0], second[1]);
        touch(MotionEvent.ACTION_MOVE, second[0] + 2, second[1] - 60);
        touch(MotionEvent.ACTION_MOVE, middle(3)[0], second[1] - 60);
        touch(MotionEvent.ACTION_UP, middle(3)[0], second[1] - 60);
        assertEquals("a drag that went up first is never a slide", Collections.<Integer>emptyList(), clicked);
    }

    @Test
    public void offOrPausedTheTouchIsFacebooks() {
        float[] first = middle(0);
        Settings.SLIDE_TAB_BAR.save(false);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(2)[0], first[1]);
        touch(MotionEvent.ACTION_UP, middle(2)[0], first[1]);
        assertEquals("the finger left the tab, so Facebook clicks nothing", Collections.<Integer>emptyList(), clicked);

        Settings.SLIDE_TAB_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
        touch(MotionEvent.ACTION_MOVE, middle(2)[0], first[1]);
        touch(MotionEvent.ACTION_UP, middle(2)[0], first[1]);
        assertEquals(Collections.<Integer>emptyList(), clicked);
    }

    @Test
    public void onlyTheTabBarsTabsStartASlide() {
        View decor = main.getWindow().getDecorView();
        float[] first = middle(0);
        assertNotNull(TabSlide.tabsAt(decor, Math.round(first[0]), Math.round(first[1])));
        assertNull("above the bar", TabSlide.tabsAt(decor, Math.round(first[0]), Math.round(first[1]) - 200));
        assertEquals(4, TabSlide.tabsAt(decor, Math.round(first[0]), Math.round(first[1])).size());
        assertEquals(3, TabSlide.indexAt(tabs, 10_000));
    }

    /**
     * #744 over the frosted look, See-through bars with Rounded tab bar and no glass: the bars go on
     * drawing their frames through a slide, the finger's spot is then the only one on the bar (the
     * pill's own spot on the selected tab empties while it moves), the bar stays as see-through as
     * it was, and letting go hands the spot back to the pill, on the tab the slide ended on.
     */
    @Test
    public void aSlideOverSeeThroughRoundedBarsKeepsOneSpotAndTheBarSeeThrough() {
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        try {
            View row = (View) tabs.get(0).getParent();
            View bar = (View) row.getParent();
            bar.setBackground(new ColorDrawable(0xFFFFFFFF));
            tabPager();
            View screen = (View) bar.getParent();
            RoundedTabBar.Shaper pill = new RoundedTabBar.Shaper(screen, TranslucentBars.TAB_BAR);
            TranslucentBars.Bars bars = new TranslucentBars.Bars(screen, TranslucentBars.TOP_BAR, TranslucentBars.TAB_BAR);
            pill.update();
            bars.update();
            int fill = Color.alpha(TranslucentBars.reading(bar.getBackground()));
            assertTrue("the bar is see-through before the slide: " + fill, fill < 255);
            assertFalse("the pill spots the selected tab", RoundedTabBar.SPOTTED.get(tabs.get(0)).spot.area.isEmpty());

            float[] first = middle(0);
            touch(MotionEvent.ACTION_DOWN, first[0], first[1]);
            touch(MotionEvent.ACTION_MOVE, middle(1)[0] - 24, first[1]);
            pill.update();
            bars.update();
            assertEquals(Collections.singletonList(1), clicked);
            assertNotNull("the finger's spot", TabSlide.highlight(row));
            assertFalse(TabSlide.highlight(row).area.isEmpty());
            for (View tab : tabs) {
                assertTrue("a second spot stayed on a tab", RoundedTabBar.SPOTTED.get(tab).spot.area.isEmpty());
            }
            assertEquals("the slide changed the see-through fill", fill,
                    Color.alpha(TranslucentBars.reading(bar.getBackground())));

            touch(MotionEvent.ACTION_UP, middle(1)[0] - 24, first[1]);
            pill.update();
            bars.update();
            assertNull(TabSlide.highlight(row));
            assertFalse("the pill spots the tab the slide ended on",
                    RoundedTabBar.SPOTTED.get(tabs.get(1)).spot.area.isEmpty());
            assertEquals(fill, Color.alpha(TranslucentBars.reading(bar.getBackground())));
            assertEquals(Collections.singletonList(1), clicked);
            pill.glass.remove();
        } finally {
            Settings.TRANSLUCENT_BARS.resetToDefault();
            Settings.ROUNDED_TAB_BAR.resetToDefault();
        }
    }

    @Test
    public void theSwitchStartsOffInTheTabBarFamily() {
        Settings.SLIDE_TAB_BAR.resetToDefault();
        assertFalse(Settings.SLIDE_TAB_BAR.get());
        assertFalse("a change shows on the next slide", Settings.SLIDE_TAB_BAR.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.SLIDE_TAB_BAR));
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }
}
