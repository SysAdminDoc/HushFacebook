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

import android.app.Activity;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;

import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.katana.immersiveactivity.ImmersiveActivity;
import com.facebook.katana.immersiveactivity.ImmersivePortraitActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Center the feed on big screens (#531): on a window 1000 dp wide, the feed keeps to a column 666
 * dp wide down the middle, two thirds of the window, with Facebook's top and bottom padding kept,
 * and so does a list whose rows all fit (Menu on a tablet). The column is 600 dp on a window up to
 * 900 dp wide and grows to 920 dp on a wider one (#680). The padding goes on the frame holding the
 * list and nothing else, up to the screen's content frame or a pager, so a title bar beside it and
 * the tabs beside it keep the whole width; a spinner showing beside the list for a moment doesn't
 * move it. A list with no such frame pads itself, and is left wide when its rows ignore the padding.
 * A list that pages (the Reels viewer, known by its id too), a list that scrolls sideways, cards
 * side by side, a list narrower than the column and a list inside the feed are left as they are.
 * Story tiles are sized for a 600 dp screen while it's on (StoriesTrayCirclesTest). Facebook's own
 * wider padding stays, Facebook setting its padding again is
 * followed, and a list it keeps setting it on is left alone for a while. Off, paused or failing,
 * the feed gets Facebook's padding back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1000dp-h1400dp-mdpi")
public class CenteredFeedTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Activity activity;
    private FrameLayout window;

    @Before
    public void start() {
        HookStatus.clear();
        CenteredFeed.WINDOWS.clear();
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        window = new FrameLayout(activity);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        CenteredFeed.WINDOWS.clear();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    /** A list of [count] rows [tall] pixels each, filling the window's width unless [wide] says. */
    private RecyclerView listOf(boolean vertical, int count, int tall, int wide) {
        return fill(new RecyclerView(activity, vertical), count, tall, wide);
    }

    /** [list] with [count] rows [tall] pixels each, in the window, filling its width unless [wide] says. */
    private RecyclerView fill(RecyclerView list, int count, int tall, int wide) {
        for (int i = 0; i < count; i++) {
            list.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tall));
        }
        window.addView(list, new FrameLayout.LayoutParams(wide, ViewGroup.LayoutParams.MATCH_PARENT));
        return list;
    }

    private void layOut() {
        window.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY));
        window.layout(0, 0, 1000, 1400);
    }

    private static void assertPadding(String what, View list, int left, int top, int right, int bottom) {
        assertEquals(what + " left", left, list.getPaddingLeft());
        assertEquals(what + " top", top, list.getPaddingTop());
        assertEquals(what + " right", right, list.getPaddingRight());
        assertEquals(what + " bottom", bottom, list.getPaddingBottom());
    }

    @Test
    public void theSwitchStartsOffInTheTabBarFamilyAndNeedsNoRestart() {
        Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        assertFalse(Settings.CENTER_FEED_ON_BIG_SCREENS.get());
        assertFalse(CenteredFeed.on());
        assertFalse("a change shows when the settings close", Settings.CENTER_FEED_ON_BIG_SCREENS.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.CENTER_FEED_ON_BIG_SCREENS));
        assertEquals("the main screen is the see-through bars' one", TranslucentBars.MAIN_SCREEN, CenteredFeed.MAIN_SCREEN);
    }

    @Test
    public void aWideFeedKeepsToAColumnDownTheMiddleAndOtherListsStayAsTheyAre() {
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        feed.setPadding(8, 50, 8, 120);
        RecyclerView inside = new RecyclerView(activity, true);
        inside.addView(new View(activity), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 100));
        feed.addView(inside, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        RecyclerView sideways = fill(new Sideways(activity), 3, 200, ViewGroup.LayoutParams.MATCH_PARENT);
        RecyclerView narrow = listOf(true, 3, 300, 500);
        RecyclerView reels = listOf(true, 3, 1400, ViewGroup.LayoutParams.MATCH_PARENT);
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the feed", feed, 167, 50, 167, 120);
        assertEquals("its rows are the column's width", 666, feed.getChildAt(0).getWidth());
        assertPadding("a list inside the feed", inside, 0, 0, 0, 0);
        assertPadding("a list that scrolls sideways", sideways, 0, 0, 0, 0);
        assertPadding("a list narrower than the column", narrow, 0, 0, 0, 0);
        assertPadding("the Reels viewer", reels, 0, 0, 0, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.CENTERED + " 1"));

        columns.check(100);
        assertTrue("set once", statusLine().contains(CenteredFeed.CENTERED + " 1"));
        assertPadding("the feed", feed, 167, 50, 167, 120);
    }

    @Test
    public void facebooksOwnWiderPaddingStays() {
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        feed.setPadding(250, 0, 260, 0);
        layOut();
        new CenteredFeed.Columns(window).check(0);
        assertPadding("the feed", feed, 250, 0, 260, 0);
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.CENTERED));
    }

    @Test
    public void offOrPausedTheFeedGetsFacebooksPaddingBack() {
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        feed.setPadding(8, 50, 8, 120);
        layOut();
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("centered", feed, 167, 50, 167, 120);

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        columns.check(100);
        assertPadding("off", feed, 8, 50, 8, 120);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.GIVEN_BACK + " 1"));
        columns.check(200);
        assertTrue("given back once", statusLine().contains(CenteredFeed.GIVEN_BACK + " 1"));

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        columns.check(300);
        assertPadding("on again", feed, 167, 50, 167, 120);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        columns.check(400);
        assertPadding("paused", feed, 8, 50, 8, 120);
    }

    @Test
    public void facebookSettingItsPaddingIsFollowedAndAListItKeepsSettingIsLeftAlone() {
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        layOut();
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("centered", feed, 167, 0, 167, 0);

        // Long after, Facebook pads the feed for something of its own: that's its padding now.
        feed.setPadding(16, 40, 16, 0);
        columns.check(10_000);
        assertPadding("centered again, Facebook's top kept", feed, 167, 40, 167, 0);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        columns.check(10_050);
        assertPadding("Facebook's new padding back", feed, 16, 40, 16, 0);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        columns.check(10_100);

        // Then it puts its padding back right after each centering.
        feed.setPadding(16, 40, 16, 0);
        columns.check(10_200);
        feed.setPadding(16, 40, 16, 0);
        columns.check(10_300);
        assertPadding("still centered after two", feed, 167, 40, 167, 0);
        feed.setPadding(16, 40, 16, 0);
        columns.check(10_400);
        assertPadding("left as Facebook has it", feed, 16, 40, 16, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.LEFT_ALONE + " 1"));
        columns.check(10_500);
        assertPadding("still left alone", feed, 16, 40, 16, 0);

        columns.check(10_400 + CenteredFeed.LEFT_ALONE_MS);
        assertPadding("tried again after a while", feed, 167, 40, 167, 0);
    }

    @Test
    public void aListFoundToPageLaterGetsItsPaddingBack() {
        RecyclerView list = listOf(true, 1, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        layOut();
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("centered", list, 167, 0, 167, 0);

        list.getChildAt(0).setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1400));
        layOut();
        columns.check(100);
        assertPadding("a reel gets the whole width", list, 0, 0, 0, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.GIVEN_BACK + " 1"));
    }

    @Test
    public void aListWhoseRowsAllFitIsCenteredToo() {
        // Menu on a tablet: every row fits, so the list doesn't scroll, but its rows still stretch.
        RecyclerView menu = listOf(false, 6, 60, ViewGroup.LayoutParams.MATCH_PARENT);
        RecyclerView cards = new RecyclerView(activity, false);
        for (int i = 0; i < 3; i++) {
            cards.addView(new View(activity), new FrameLayout.LayoutParams(300, 200));
        }
        window.addView(cards, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200));
        RecyclerView page = listOf(false, 1, 1400, ViewGroup.LayoutParams.MATCH_PARENT);
        RecyclerView empty = listOf(false, 0, 60, ViewGroup.LayoutParams.MATCH_PARENT);
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("Menu", menu, 167, 0, 167, 0);
        assertEquals("its rows are the column's width", 666, menu.getChildAt(0).getWidth());
        assertPadding("cards side by side", cards, 0, 0, 0, 0);
        assertPadding("a single page", page, 0, 0, 0, 0);
        assertPadding("a list with no rows yet", empty, 0, 0, 0, 0);

        columns.check(100);
        assertPadding("still centered once its rows are the column's width", menu, 167, 0, 167, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.CENTERED + " 1"));
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.GIVEN_BACK));
    }

    /** [child] in [parent], filling it unless [tall] says. */
    private <T extends View> T put(ViewGroup parent, T child, int tall) {
        parent.addView(child, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tall));
        return child;
    }

    /** A list of [count] rows [tall] pixels each, in [parent], filling it. */
    private RecyclerView listIn(ViewGroup parent, boolean vertical, int count, int tall) {
        RecyclerView list = put(parent, new RecyclerView(activity, vertical), ViewGroup.LayoutParams.MATCH_PARENT);
        for (int i = 0; i < count; i++) {
            put(list, new View(activity), tall);
        }
        return list;
    }

    /** A FrameLayout with the screen's content frame id, as each of Facebook's tab pages is (588). */
    private FrameLayout contentFrame(ViewGroup parent) {
        FrameLayout page = put(parent, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        page.setId(android.R.id.content);
        return page;
    }

    /** [action] at [x],[y] on the window, as Android hands a screen its touches. */
    private boolean touch(int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, x, y, 0);
        boolean taken = window.dispatchTouchEvent(event);
        event.recycle();
        return taken;
    }

    /**
     * #531: a swipe in the blank side of the centered feed scrolls it. The frame's padding kept the
     * touch, as nothing in the frame takes one there, so the list never moved. Now the list gets it
     * where it came down, left of every row, so a tap there can't press one. A touch in the column
     * is the list's own as before, and with the switch off the sides keep their touches.
     */
    @Test
    public void aSwipeBesideTheCenteredFeedGoesToTheList() {
        FrameLayout page = contentFrame(window);
        java.util.List<String> got = new java.util.ArrayList<>();
        RecyclerView feed = new RecyclerView(activity, true) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent event) {
                got.add(event.getActionMasked() + " at " + Math.round(event.getX()) + "," + Math.round(event.getY()));
                return true;
            }
        };
        put(page, feed, ViewGroup.LayoutParams.MATCH_PARENT);
        for (int i = 0; i < 20; i++) {
            put(feed, new View(activity), 200);
        }
        layOut();
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the frame holding the feed", page, 167, 0, 167, 0);

        assertTrue(touch(MotionEvent.ACTION_DOWN, 50, 900));
        touch(MotionEvent.ACTION_MOVE, 50, 600);
        touch(MotionEvent.ACTION_UP, 50, 600);
        assertEquals("the swipe up the left side, where the feed starts 167 in",
                java.util.Arrays.asList("0 at -117,900", "2 at -117,600", "1 at -117,600"), got);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.GUTTER_TOUCHES + " 1"));

        got.clear();
        touch(MotionEvent.ACTION_DOWN, 950, 900);
        touch(MotionEvent.ACTION_UP, 950, 900);
        assertEquals("the right side", java.util.Arrays.asList("0 at 783,900", "1 at 783,900"), got);

        got.clear();
        touch(MotionEvent.ACTION_DOWN, 500, 900);
        touch(MotionEvent.ACTION_UP, 500, 900);
        assertEquals("a touch in the column", java.util.Arrays.asList("0 at 333,900", "1 at 333,900"), got);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.GUTTER_TOUCHES + " 2"));

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        columns.check(100);
        layOut();
        got.clear();
        touch(MotionEvent.ACTION_DOWN, 50, 900);
        touch(MotionEvent.ACTION_UP, 50, 900);
        assertEquals("off, the feed fills the window and takes the touch itself",
                java.util.Arrays.asList("0 at 50,900", "1 at 50,900"), got);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.GUTTER_TOUCHES + " 2"));
    }

    @Test
    public void theFrameHoldingTheListIsNarrowedAndTheBarBesideItKeepsTheWholeWidth() {
        // Menu on the page screen (588): a title bar beside the frame Facebook shows the page in,
        // which holds a layout that isn't a FrameLayout, which holds the list and an empty view.
        FrameLayout page = contentFrame(window);
        View titleBar = put(page, new View(activity), 55);
        FrameLayout holder = put(page, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        holder.setPadding(0, 55, 0, 0);
        LinearLayout layout = put(holder, new LinearLayout(activity),
                ViewGroup.LayoutParams.MATCH_PARENT);
        layout.setOrientation(LinearLayout.VERTICAL);
        View empty = new View(activity);
        layout.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0));
        RecyclerView menu = new RecyclerView(activity, false);
        for (int i = 0; i < 6; i++) {
            put(menu, new View(activity), 60);
        }
        layout.addView(menu, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1300));
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the frame holding Menu", holder, 167, 55, 167, 0);
        assertPadding("Menu itself", menu, 0, 0, 0, 0);
        assertEquals("Menu is the column's width", 666, menu.getWidth());
        assertEquals("so are its rows", 666, menu.getChildAt(0).getWidth());
        assertPadding("the screen's frame, which holds the title bar too", page, 0, 0, 0, 0);
        assertEquals("the title bar keeps the whole width", 1000, titleBar.getWidth());

        columns.check(100);
        layOut();
        assertPadding("still centered", holder, 167, 55, 167, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.CENTERED + " 1"));
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.GIVEN_BACK));

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        columns.check(200);
        assertPadding("off, Facebook's padding back", holder, 0, 55, 0, 0);
    }

    @Test
    public void theClimbStopsAtTheScreensContentFrameAndAReelsTabKeepsTheWholeWidth() {
        // Two of Facebook's tab pages side by side in the pager: the feed's and the Reels tab's.
        LinearLayout pager = put(window, new LinearLayout(activity),
                ViewGroup.LayoutParams.MATCH_PARENT);
        FrameLayout outer = new FrameLayout(activity);
        pager.addView(outer, new LinearLayout.LayoutParams(1000, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout feedPage = contentFrame(outer);
        RecyclerView feed = listIn(feedPage, true, 4, 300);
        FrameLayout reelsPage = new FrameLayout(activity);
        reelsPage.setId(android.R.id.content);
        pager.addView(reelsPage, new LinearLayout.LayoutParams(1000, ViewGroup.LayoutParams.MATCH_PARENT));
        RecyclerView reels = listIn(reelsPage, true, 3, 1400);
        layOut();

        assertEquals("the feed's frame is its tab page", feedPage, CenteredFeed.hostOf(feed, window));
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the feed's tab page", feedPage, 167, 0, 167, 0);
        assertPadding("the frame above the tab page", outer, 0, 0, 0, 0);
        assertPadding("the feed itself", feed, 0, 0, 0, 0);
        assertEquals("the feed's rows are the column's width", 666, feed.getChildAt(0).getWidth());
        assertPadding("the Reels tab page", reelsPage, 0, 0, 0, 0);
        assertPadding("the Reels viewer", reels, 0, 0, 0, 0);
    }

    @Test
    public void aSpinnerShowingBesideTheListForAMomentDoesNotMoveItsPadding() {
        FrameLayout page = contentFrame(window);
        LinearLayout refresher = put(page, new LinearLayout(activity),
                ViewGroup.LayoutParams.MATCH_PARENT);
        refresher.setOrientation(LinearLayout.VERTICAL);
        View spinner = new View(activity);
        spinner.setVisibility(View.GONE);
        refresher.addView(spinner, new LinearLayout.LayoutParams(40, 40));
        RecyclerView feed = new RecyclerView(activity, true);
        for (int i = 0; i < 4; i++) {
            put(feed, new View(activity), 300);
        }
        refresher.addView(feed, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1300));
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("centered through its page", page, 167, 0, 167, 0);

        // Pulled to refresh: the spinner shows beside the feed, so the climb stops at the feed.
        spinner.setVisibility(View.VISIBLE);
        layOut();
        columns.check(100);
        layOut();
        assertPadding("the page keeps the padding", page, 167, 0, 167, 0);
        assertPadding("the feed isn't padded on top of it", feed, 0, 0, 0, 0);
        spinner.setVisibility(View.GONE);
        layOut();
        columns.check(200);
        assertPadding("still the page's", page, 167, 0, 167, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.CENTERED + " 1"));
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.GIVEN_BACK));
    }

    @Test
    public void aListFirstPaddedItselfMovesItsPaddingUpOnceItsFrameHoldsOnlyIt() {
        FrameLayout page = contentFrame(window);
        LinearLayout refresher = put(page, new LinearLayout(activity),
                ViewGroup.LayoutParams.MATCH_PARENT);
        refresher.setOrientation(LinearLayout.VERTICAL);
        View spinner = new View(activity);
        refresher.addView(spinner, new LinearLayout.LayoutParams(40, 40));
        RecyclerView feed = new RecyclerView(activity, true);
        for (int i = 0; i < 4; i++) {
            put(feed, new View(activity), 300);
        }
        refresher.addView(feed, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1300));
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the spinner showing: the feed pads itself", feed, 167, 0, 167, 0);

        spinner.setVisibility(View.GONE);
        layOut();
        columns.check(100);
        layOut();
        assertPadding("the feed's padding given back", feed, 0, 0, 0, 0);
        assertPadding("its page padded instead", page, 167, 0, 167, 0);
        assertEquals("the feed is the column's width once", 666, feed.getWidth());
    }

    /**
     * #531: a profile opened on a tablet that had turned and back kept the whole width, or was
     * narrowed late with its rows still sized for the whole width. Facebook's list lays its rows out
     * itself once they come, so the screen isn't laid out again and no global layout follows. The
     * list found with no rows is asked again before the next frame, and its tab page narrows then.
     */
    @Test
    public void aListWhoseRowsComeWithoutALayoutOfTheScreenIsCenteredBeforeTheNextFrame() {
        FrameLayout page = contentFrame(window);
        // A profile whose rows all fit, as on a tablet: it doesn't scroll (seen on 591).
        RecyclerView profile = listIn(page, false, 0, 300);
        layOut();
        CenteredFeed.attach(window);
        window.getViewTreeObserver().dispatchOnGlobalLayout();
        assertPadding("no rows yet", page, 0, 0, 0, 0);
        window.getViewTreeObserver().dispatchOnPreDraw();
        assertPadding("still none", page, 0, 0, 0, 0);

        // The rows come and the list lays them out itself: no layout of the screen, no global layout.
        for (int i = 0; i < 4; i++) {
            put(profile, new View(activity), 300);
        }
        profile.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY));
        profile.layout(0, 0, 1000, 1400);
        window.getViewTreeObserver().dispatchOnPreDraw();
        assertPadding("its tab page narrowed before the frame", page, 167, 0, 167, 0);
        layOut();
        assertEquals("its rows are the column's width", 666, profile.getChildAt(0).getWidth());

        window.getViewTreeObserver().dispatchOnPreDraw();
        assertTrue("set once", statusLine().contains(CenteredFeed.CENTERED + " 1"));
        assertFalse(statusLine(), statusLine().contains("threw"));
    }

    /**
     * #531 in the order the S22 showed it at 1600 x 2400 (1 run in 5 with the check above in): Home
     * centered on a cold start, the tablet turned on its side and back, then Profile opened for the
     * first time. Its tab page was laid out while it loaded, with no list in it yet, and Facebook
     * then put the list in with its rows from its own layout, laying them out itself at the size
     * the page already had. Nothing laid the screen out, so no check found the list and it wasn't
     * waiting for rows either: the profile kept the whole width, still so 6 s later. A frame drawn
     * a moment later finds it.
     */
    @Test
    public void aListPutInWithoutALayoutOfTheScreenIsCenteredAsTheScreenDraws() {
        FrameLayout pager = put(window, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        FrameLayout homePage = contentFrame(pager);
        listIn(homePage, true, 4, 300);
        FrameLayout profilePage = contentFrame(pager);
        // The profile's own view, showing only Facebook's loading look so far.
        FrameLayout profileRoot = put(profilePage, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        CenteredFeed.attach(window);
        ViewTreeObserver observer = window.getViewTreeObserver();
        layOut();
        observer.dispatchOnGlobalLayout();
        assertPadding("Home on a cold start", homePage, 167, 0, 167, 0);
        layOut(700, 1000);
        observer.dispatchOnGlobalLayout();
        assertPadding("Home on its side", homePage, 50, 0, 50, 0);
        layOut();
        observer.dispatchOnGlobalLayout();
        assertPadding("Home upright again", homePage, 167, 0, 167, 0);

        // Profile opened: laid out as it loads, with nothing in it yet.
        layOut();
        observer.dispatchOnGlobalLayout();
        observer.dispatchOnPreDraw();
        assertPadding("nothing to center yet", profilePage, 0, 0, 0, 0);

        // The list comes with its rows and is laid out by its holder alone.
        RecyclerView profile = new RecyclerView(activity, false);
        for (int i = 0; i < 5; i++) {
            put(profile, new View(activity), 250);
        }
        profileRoot.addView(profile, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        profile.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1400, View.MeasureSpec.EXACTLY));
        profile.layout(0, 0, 1000, 1400);
        ShadowSystemClock.advanceBy(1, TimeUnit.SECONDS);
        observer.dispatchOnPreDraw();
        assertPadding("the profile's tab page narrowed as the screen draws", profilePage, 167, 0, 167, 0);
        layOut();
        assertEquals("its rows are the column's width", 666, profile.getChildAt(0).getWidth());
        assertPadding("Home keeps its column", homePage, 167, 0, 167, 0);
    }

    @Test
    public void aListWhoseRowsIgnoreItsPaddingIsLeftWide() {
        // A list with no frame of its own whose rows Facebook sized from the list's width (Litho, 588).
        RecyclerView list = new RecyclerView(activity, true);
        for (int i = 0; i < 4; i++) {
            list.addView(new View(activity), new FrameLayout.LayoutParams(1000, 300));
        }
        window.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("tried once", list, 167, 0, 167, 0);
        layOut();
        columns.check(100);
        assertPadding("its rows ran past the padding, so it's left wide", list, 0, 0, 0, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.ROWS_STAY_WIDE + " 1"));
        layOut();
        columns.check(200);
        assertPadding("and stays wide", list, 0, 0, 0, 0);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.CENTERED + " 1"));
    }

    @Test
    public void aFailureGivesThePaddingBackAndStopsThatScreensChecks() {
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        Failing failing = new Failing(activity);
        window.addView(failing, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 300));
        layOut();
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("centered", feed, 167, 0, 167, 0);

        failing.fail = true;
        columns.check(100);
        assertTrue(columns.stopped);
        assertPadding("given back", feed, 0, 0, 0, 0);
        assertTrue(statusLine(), statusLine().contains("threw"));
        failing.fail = false;
        columns.check(200);
        assertPadding("the checks stay stopped", feed, 0, 0, 0, 0);
    }

    @Test
    public void onlyFacebooksMainAndPageScreensGetChecks() {
        Activity other = Robolectric.buildActivity(Activity.class).setup().get();
        new CenteredFeed.Screens().onActivityResumed(other);
        assertNull(CenteredFeed.WINDOWS.get(other.getWindow().getDecorView()));

        Activity main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        new CenteredFeed.Screens().onActivityResumed(main);
        assertNotNull(CenteredFeed.WINDOWS.get(main.getWindow().getDecorView()));

        // Menu, Notifications from a link, profiles, groups and Pages open on this one (seen on 588).
        Activity page = Robolectric.buildActivity(ImmersiveActivity.class).setup().get();
        new CenteredFeed.Screens().onActivityResumed(page);
        assertNotNull(CenteredFeed.WINDOWS.get(page.getWindow().getDecorView()));

        // NASA's Page opened on this one on the S22 set to a tablet's size, and stayed edge to edge (#531).
        Activity upright = Robolectric.buildActivity(ImmersivePortraitActivity.class).setup().get();
        new CenteredFeed.Screens().onActivityResumed(upright);
        assertNotNull(CenteredFeed.WINDOWS.get(upright.getWindow().getDecorView()));
        assertTrue(CenteredFeed.watches("com.facebook.katana.immersiveactivity.ImmersiveDeeplinkingActivity"));
        assertFalse("see-through, over the screen under it",
                CenteredFeed.watches("com.facebook.katana.immersiveactivity.ImmersiveTransparentActivity"));
        assertFalse(statusLine(), statusLine().contains("threw"));
    }

    /** The window laid out [wide] by [tall] pixels. */
    private void layOut(int wide, int tall) {
        window.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.EXACTLY));
        window.layout(0, 0, wide, tall);
    }

    @Test
    public void theColumnGrowsWithABigTabletsWindowAndStays600DpUpTo900() {
        // #680 on a Xiaomi Pad 8: 600 dp left most of a big tablet blank on both sides. The column
        // is two thirds of the window now, from 600 dp to 920 dp.
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        layOut(1500, 1000);
        columns.check(0);
        assertPadding("a big tablet on its side, the widest column", feed, 290, 0, 290, 0);
        layOut(1280, 800);
        columns.check(100);
        assertPadding("a 1280 dp window, two thirds of it", feed, 213, 0, 213, 0);
        layOut(900, 1400);
        columns.check(200);
        assertPadding("a 900 dp window keeps the 600 dp column", feed, 150, 0, 150, 0);
        layOut(823, 380);
        columns.check(300);
        assertPadding("a phone on its side keeps the 600 dp column", feed, 111, 0, 111, 0);
        layOut(1000, 1400);
        columns.check(400);
        assertPadding("back on the 1000 dp window", feed, 167, 0, 167, 0);
        assertFalse(statusLine(), statusLine().contains("threw"));
    }

    @Test
    @Config(qualifiers = "w1068dp-h1600dp-xhdpi")
    public void theColumnIsWorkedOutInDpFromTheWindow() {
        // A 2136 pixel window at density 2: 1068 dp, so a 712 dp column, 1424 pixels.
        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        layOut(2136, 3200);
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        assertPadding("a 1068 dp window", feed, 356, 0, 356, 0);
    }

    @Test
    public void theClimbStopsBelowAPagerSoATabPagesPaddingNeverNarrowsTheTabsBesideIt() {
        // #680: a pager that has laid out one page so far holds nothing else, and the frame above
        // it took the padding, which narrowed every tab in the pager, the Reels tab's among them.
        FrameLayout outer = put(window, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        ViewPager pager = put(outer, new ViewPager(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        FrameLayout tabPage = put(pager, new FrameLayout(activity), ViewGroup.LayoutParams.MATCH_PARENT);
        RecyclerView feed = listIn(tabPage, true, 4, 300);
        layOut();

        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        columns.check(0);
        layOut();
        assertPadding("the frame above the pager", outer, 0, 0, 0, 0);
        assertPadding("the tab's own page", tabPage, 167, 0, 167, 0);
        assertPadding("the feed itself", feed, 0, 0, 0, 0);
        assertEquals("the feed's rows are the column's width", 666, feed.getChildAt(0).getWidth());
    }

    @Test
    public void theReelsViewerKeepsTheWholeWidthWhenItsPagesNoLongerMatchItsHeight() {
        // #680: pages Facebook made before a tablet turned keep their height, so the Reels viewer
        // no longer looked like a list that pages and was narrowed to the column. It's known by
        // its view id as well.
        int before = TabBarScrollAway.listIdForTests;
        try {
            TabBarScrollAway.listIdForTests = 0x7f0a1234;
            RecyclerView reels = listOf(true, 2, 1800, ViewGroup.LayoutParams.MATCH_PARENT);
            reels.setId(0x7f0a1234);
            RecyclerView feed = new RecyclerView(activity, true);
            for (int i = 0; i < 2; i++) {
                put(feed, new View(activity), 1800);
            }
            window.addView(feed, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            layOut();

            CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
            columns.check(0);
            assertPadding("the Reels viewer, its pages taller than it", reels, 0, 0, 0, 0);
            assertPadding("a list with the same rows and another id", feed, 167, 0, 167, 0);
        } finally {
            TabBarScrollAway.listIdForTests = before;
        }
    }

    /** Facebook's main screen at the front, as it is when the feed binds its posts. */
    private void mainScreenInFront() {
        CenteredFeed.watch(activity.getApplication());
        Activity main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        new CenteredFeed.Screens().onActivityResumed(main);
    }

    /**
     * #531: Facebook works a feed photo's box out from the whole window's width, less the post's
     * insets, so on a tablet a photo came out sized for the screen, wider than the column, cut off
     * at its sides and taller than it should be. The width that reaches Facebook's sizer is the
     * column's: what the window is wider than the column comes off it, and the insets stay off.
     */
    @Test
    public void aFeedPhotoIsSizedForTheColumnInsteadOfTheWindow() {
        mainScreenInFront();
        assertEquals("a 1000 dp window's 666 dp column", 666, CenteredFeed.photoWidth(1000));
        assertEquals("Facebook's insets stay off", 642, CenteredFeed.photoWidth(976));
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.PHOTO_IN_COLUMN));
        assertEquals("a width Facebook couldn't work out", 0, CenteredFeed.photoWidth(0));
        assertEquals(1, CenteredFeed.photoWidth(1));

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        assertEquals("off", 1000, CenteredFeed.photoWidth(1000));
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 1000, CenteredFeed.photoWidth(1000));
        PauseForTests.resume();

        // A screen whose lists aren't centered keeps Facebook's photos.
        new CenteredFeed.Screens().onActivityResumed(Robolectric.buildActivity(Activity.class).setup().get());
        assertEquals("another screen", 1000, CenteredFeed.photoWidth(1000));
        new CenteredFeed.Screens().onActivityResumed(Robolectric.buildActivity(ImmersiveActivity.class).setup().get());
        assertEquals("a profile's, a group's or a Page's posts", 666, CenteredFeed.photoWidth(1000));
        assertFalse(statusLine(), statusLine().contains("threw"));
    }

    /** As the tablet turns, a photo Facebook sizes next follows the window's column. */
    @Test
    public void aFeedPhotoFollowsTheColumnAsTheWindowChanges() {
        mainScreenInFront();
        RuntimeEnvironment.setQualifiers("+w1400dp-h1000dp");
        assertEquals("a big tablet on its side, the widest column", 920, CenteredFeed.photoWidth(1400));
        RuntimeEnvironment.setQualifiers("+w1280dp-h800dp");
        assertEquals("two thirds of a 1280 dp window", 853, CenteredFeed.photoWidth(1280));
        RuntimeEnvironment.setQualifiers("+w840dp-h1300dp");
        assertEquals("an 840 dp window keeps the 600 dp column", 600, CenteredFeed.photoWidth(840));
        RuntimeEnvironment.setQualifiers("+w600dp-h960dp");
        assertEquals("a 600 dp window is the column already", 600, CenteredFeed.photoWidth(600));
    }

    /**
     * #531: with the tablet on its side the column is wider than the window is tall, so a 2:3 photo
     * came out taller than the window. Its box keeps the column's width and the window's height. A
     * photo wider than it's tall doesn't use the aspect, so it's left and not counted.
     */
    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    public void aTallFeedPhotoKeepsToTheWindowOnItsSide() {
        mainScreenInFront();
        int width = CenteredFeed.photoWidth(1280);
        assertEquals("a wide photo", 2f / 3, CenteredFeed.photoAspect(2f / 3, width, 1500, 1000), 0f);
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.PHOTO_KEPT_TO_WINDOW));
        assertEquals(853f / 800, CenteredFeed.photoAspect(2f / 3, width, 1000, 1500), 0.0001f);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.PHOTO_KEPT_TO_WINDOW));
        assertEquals("a square one is as tall as it's wide", 853f / 800, CenteredFeed.photoAspect(2f / 3, width, 900, 900), 0.0001f);
        assertEquals("already keeps the box to the window", 1.2f, CenteredFeed.photoAspect(1.2f, width, 1000, 1500), 0f);

        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        assertEquals("off", 2f / 3, CenteredFeed.photoAspect(2f / 3, 1280, 1000, 1500), 0f);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        RuntimeEnvironment.setQualifiers("+w800dp-h1280dp");
        assertEquals("upright", 2f / 3, CenteredFeed.photoAspect(2f / 3, 600, 1000, 1500), 0f);
        assertFalse(statusLine(), statusLine().contains("threw"));
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    public void aPhonesFeedPhotoKeepsFacebooksWidth() {
        mainScreenInFront();
        assertEquals(1233, CenteredFeed.photoWidth(1233));
        RuntimeEnvironment.setQualifiers("+w891dp-h411dp");
        assertEquals("on its side, its window's column", 1800, CenteredFeed.photoWidth(2673));
    }

    /**
     * Discussion #752: on a small tablet the 600 dp column still filled most of the screen and a
     * post took the whole of it. A picked width, a percent of the window, sets the column instead,
     * never under 360 dp, and 100 is the whole width, so nothing's centered. A window no wider than
     * 600 dp stays a phone's whatever's picked, and a blank pick is the two thirds rule. Facebook's
     * photos follow the picked column too.
     */
    @Test
    public void aPickedColumnWidthIsAPercentOfTheWindow() {
        assertEquals("blank", -1, CenteredFeed.pickedPercent(""));
        assertEquals("held to its range", CenteredFeed.MIN_PICKED_PERCENT, CenteredFeed.pickedPercent("30"));
        assertEquals(CenteredFeed.MAX_PICKED_PERCENT, CenteredFeed.pickedPercent("150"));
        assertEquals("not a number", -1, CenteredFeed.pickedPercent("abc"));
        assertEquals(666, CenteredFeed.columnDp(1000, -1));
        assertEquals(500, CenteredFeed.columnDp(1000, 50));
        assertEquals("never under 360 dp", 360, CenteredFeed.columnDp(700, 40));
        assertEquals("a phone keeps its window", 600, CenteredFeed.columnDp(600, 50));
        assertEquals(1000, CenteredFeed.columnDp(1000, 100));

        RecyclerView feed = listOf(true, 4, 300, ViewGroup.LayoutParams.MATCH_PARENT);
        CenteredFeed.Columns columns = new CenteredFeed.Columns(window);
        Settings.CENTER_FEED_WIDTH.save("50");
        try {
            layOut(1000, 1400);
            columns.check(0);
            assertPadding("half the window", feed, 250, 0, 250, 0);
            Settings.CENTER_FEED_WIDTH.save("30");
            columns.check(100);
            assertPadding("held to 40 percent", feed, 300, 0, 300, 0);
            layOut(700, 1000);
            columns.check(200);
            assertPadding("never under 360 dp", feed, 170, 0, 170, 0);
            Settings.CENTER_FEED_WIDTH.save("100");
            layOut(1000, 1400);
            columns.check(300);
            assertPadding("the whole width", feed, 0, 0, 0, 0);
            Settings.CENTER_FEED_WIDTH.save("80");
            layOut(600, 1000);
            columns.check(400);
            assertPadding("a 600 dp window stays a phone's", feed, 0, 0, 0, 0);
            layOut(823, 380);
            columns.check(500);
            assertPadding("a phone on its side", feed, 82, 0, 82, 0);

            mainScreenInFront();
            Settings.CENTER_FEED_WIDTH.save("50");
            assertEquals("a photo in the picked column", 500, CenteredFeed.photoWidth(1000));
            Settings.CENTER_FEED_WIDTH.save("");
            layOut(1000, 1400);
            columns.check(600);
            assertPadding("blank, two thirds", feed, 167, 0, 167, 0);
            assertEquals(666, CenteredFeed.photoWidth(1000));
            assertFalse(statusLine(), statusLine().contains("threw"));
        } finally {
            Settings.CENTER_FEED_WIDTH.resetToDefault();
        }
    }

    @Test
    public void thePickedWidthStartsBlankAndNeedsNoRestart() {
        assertEquals("", Settings.CENTER_FEED_WIDTH.defaultValue);
        assertFalse("a change shows when the settings close", Settings.CENTER_FEED_WIDTH.rebootApp);
    }

    /** A list that scrolls sideways, like a row of cards. */
    static final class Sideways extends RecyclerView {
        Sideways(Context context) {
            super(context, false);
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return true;
        }
    }

    /** A list that fails as it's asked whether it scrolls, once told to. */
    static final class Failing extends RecyclerView {
        boolean fail;

        Failing(Context context) {
            super(context, true);
        }

        @Override
        public boolean canScrollVertically(int direction) {
            if (fail) throw new IllegalStateException("for this test");
            return super.canScrollVertically(direction);
        }
    }
}
