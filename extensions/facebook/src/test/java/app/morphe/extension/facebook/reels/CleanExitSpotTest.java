/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import com.facebook.litho.ComponentHost;
import com.facebook.litho.LithoView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;

import app.morphe.extension.facebook.navigation.ViewLift;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Facebook's way out of Clean mode lands where the sidebar's Clean mode button was (#391). The
 * pages copy the S22's Reels tab on 588 as dumpsys has it (2026-11-19): pages 1080x2041 in the list,
 * the sidebar button at 945,1519-1080,1691 of its page, and in Clean mode the way out at
 * 939,1726-1063,1850 under the page's top host, 183px lower in the same column.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
public class CleanExitSpotTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<Activity> controller;
    private Activity activity;
    private FrameLayout list;
    private LithoView page;
    private ComponentHost top;
    private ComponentHost sidebar;
    private ComponentHost column;
    private ComponentHost button;
    /** Facebook's Clean mode store, held here: ReelCleanMode keeps it weakly, and a GC lost a bare one. */
    private final Object store = new Object();

    @Before
    public void setUp() {
        CleanExitSpot.reset();
        HookStatus.clear();
        ReelCleanMode.keepStore(store);
        Settings.REEL_CLEAN_BUTTON.save(true);
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        FrameLayout root = new FrameLayout(activity);
        list = new FrameLayout(activity);
        place(root, list, 0, 0, 1080, 2241);
        page = new LithoView(activity);
        place(list, page, 0, 1, 1080, 2042);
        top = clickable(new ComponentHost(activity));
        place(page, top, 0, 0, 1080, 2047);
        place(top, new ComponentHost(activity), 0, 0, 1080, 2041);
        // The sidebar: overlay, its row, the column, the column's list, the button's slot, the button.
        sidebar = new ComponentHost(activity);
        place(top, sidebar, 0, 651, 1080, 2041);
        ComponentHost row = new ComponentHost(activity);
        place(sidebar, row, 0, 0, 1080, 1263);
        column = new ComponentHost(activity);
        place(row, column, 945, 0, 1080, 1229);
        ComponentHost buttons = new ComponentHost(activity);
        place(column, buttons, 0, 0, 135, 1229);
        for (int at = 0; at < 868; at += 174) place(buttons, clickable(new ComponentHost(activity)), 0, at, 135, at + 174);
        ComponentHost slot = new ComponentHost(activity);
        place(buttons, slot, 0, 868, 135, 1040);
        button = clickable(new ComponentHost(activity));
        place(slot, button, 0, 0, 135, 172);
        place(buttons, clickable(new ComponentHost(activity)), 6, 1035, 130, 1159);
        activity.setContentView(root);
        layOut();
    }

    @After
    public void tearDown() {
        BurnInGuard.resetForTests();
        PauseForTests.resume();
        Settings.REEL_CLEAN_BUTTON.resetToDefault();
        setButtons(false, false);
        Settings.REEL_CLEAN_EXIT_FAINT.resetToDefault();
        Settings.BURN_IN_GUARD.resetToDefault();
        ReelCleanMode.store = null;
        CleanExitSpot.reset();
        HookStatus.clear();
    }

    private void setButtons(boolean row, boolean color) {
        Settings.REEL_BUTTON_ROW.save(row);
        Settings.REEL_BUTTON_ACCENT.save(color);
    }

    private float[] center(View child) {
        float[] point = {child.getWidth() / 2f, child.getHeight() / 2f};
        for (View part = child; part != page; part = (View) part.getParent()) {
            part.getMatrix().mapPoints(point);
            point[0] += part.getLeft();
            point[1] += part.getTop();
        }
        return point;
    }

    /** #735: the existing controls and counts move above the caption as a row, still tappable. */
    @Test
    public void reelButtonsInARowKeepTheirActionsAndStayClearOfTheCaption() {
        ComponentHost row = (ComponentHost) column.getParent();
        place(row, new ComponentHost(activity), 0, 920, 945, 1229);
        ViewGroup actions = (ViewGroup) column.getChildAt(0);
        View first = actions.getChildAt(0);
        int[] taps = {0};
        button.setOnClickListener(view -> taps[0]++);
        layOut();
        setButtons(true, false);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        float[] at = center(button);
        assertTrue("the native controls are in order", center(first)[0] + 400 < at[0]);
        assertEquals("one horizontal row", center(first)[1], at[1], 2f);
        assertTrue("just above the caption", at[1] > 1300 && at[1] + 86 <= 651 + 920);
        assertEquals(View.LAYER_TYPE_NONE, column.getLayerType());
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent tap = MotionEvent.obtain(100, 100 + action, action, at[0], at[1], 0);
            try {
                assertTrue(page.dispatchTouchEvent(tap));
            } finally {
                tap.recycle();
            }
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the same nested button got the tap", 1, taps[0]);
        setButtons(false, false);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(1012.5f, center(button)[0], 1f);
        assertEquals(1605f, center(button)[1], 1f);
    }

    /** The 590 More options slot is much shorter than its width on the S22. */
    @Test
    public void compactMenuStillTurnsWithTheRowAndKeepsItsTapArea() {
        ViewGroup actions = (ViewGroup) column.getChildAt(0);
        actions.removeAllViews();
        column.getLayoutParams().height = actions.getLayoutParams().height = 944;
        for (int i = 0; i < 5; i++) {
            place(actions, clickable(new ComponentHost(activity)), 0, i * 174, 135, Math.min(868, (i + 1) * 174));
        }
        View menu = clickable(new ComponentHost(activity));
        place(actions, menu, 0, 868, 135, 944);
        place((ViewGroup) column.getParent(), new ComponentHost(activity), 0, 680, 945, 944);
        int[] taps = {0};
        menu.setOnClickListener(v -> taps[0]++);
        layOut();
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
        float[] at = center(menu);
        assertEquals(center(actions.getChildAt(0))[1], at[1], 2f);
        assertTrue("keep More options clear of Download", at[0] - center(actions.getChildAt(4))[0] >= 135f);
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent tap = MotionEvent.obtain(100, 100 + action, action, at[0] + 50, at[1], 0);
            try {
                assertTrue(page.dispatchTouchEvent(tap));
            } finally {
                tap.recycle();
            }
        }
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(1, taps[0]);
        // Facebook can size the button again before the next frame or a pause.
        menu.layout(0, 868, 135, 968);
        setButtons(false, false);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0, menu.getTranslationY(), 0f);
        assertEquals(1, menu.getScaleX(), 0f);
        assertEquals(1012.5f, center(menu)[0], 1f);
    }

    @Test
    public void theAccentWorksAloneAndPauseRestoresTheOriginalColumn() {
        setButtons(false, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
        assertEquals(1012.5f, center(button)[0], 1f);
        setButtons(true, true);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertTrue(center(button)[0] < 960);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.LAYER_TYPE_NONE, column.getLayerType());
        assertEquals(1012.5f, center(button)[0], 1f);
        assertEquals(1605f, center(button)[1], 1f);
    }

    @Test
    public void smallTouchTargetsKeepTheTintOnTheSide() {
        ViewGroup actions = (ViewGroup) column.getChildAt(0);
        View menu = actions.getChildAt(actions.getChildCount() - 1);
        FrameLayout.LayoutParams size = (FrameLayout.LayoutParams) menu.getLayoutParams();
        size.leftMargin = 15;
        size.width = 105; // 35 dp on the side, under 32 dp when scaled to fit in the row.
        menu.setLayoutParams(size);
        layOut();
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0f, column.getRotation(), 0f);
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
        setButtons(true, false);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(View.LAYER_TYPE_NONE, column.getLayerType());
    }

    @Test
    public void aCaptionPositionedByTranslationAloneKeepsTheButtonsAboveIt() {
        ComponentHost caption = new ComponentHost(activity);
        place((ViewGroup) column.getParent(), caption, 0, 0, 945, 309);
        caption.setTranslationY(920f);
        layOut();
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        float y = center(button)[1];
        caption.setTranslationY(860f);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(y - 60f, center(button)[1], 1f);
    }

    @Test
    public void theRowFollowsTheCaptionOnTheSameDrawAndKeepsItsColorOnTheSide() {
        ComponentHost caption = new ComponentHost(activity);
        place((ViewGroup) column.getParent(), caption, 0, 920, 945, 1229);
        layOut();
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        float y = center(button)[1];
        caption.setTranslationY(-65);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(y - 65, center(button)[1], 1f);
        caption.setTranslationY(-810);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0f, column.getRotation(), 0f);
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
        caption.setTranslationY(0);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(y, center(button)[1], 1f);
        assertEquals(-90f, column.getRotation(), 0f);
    }

    @Test
    public void aHighCaptionKeepsTheAccentAndLoweringItFreesTheRow() {
        ComponentHost holder = new ComponentHost(activity);
        place((ViewGroup) column.getParent(), holder, 0, 0, 945, 1229);
        ComponentHost caption = new ComponentHost(activity);
        place(holder, caption, 0, 110, 945, 1229);
        layOut();
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0f, column.getRotation(), 0f);
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
        caption.setTranslationY(600);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(-90f, column.getRotation(), 0f);
        float y = center(button)[1];
        holder.setTranslationY(-80);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(y - 80, center(button)[1], 1f);
        assertEquals(View.LAYER_TYPE_HARDWARE, column.getLayerType());
    }

    @Test
    public void theWayOutLandsOnTheCleanButtonInTheRow() {
        setButtons(true, false);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        float[] at = center(button);
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);
        assertEquals(at[0], center(exit)[0], 1f);
        assertEquals(at[1], center(exit)[1], 1f);
    }

    @Test
    public void recyclingAnActionIntoAnUnknownLayoutLeavesTheNativeSidebar() {
        setButtons(true, true);
        CleanExitSpot.sawPage(page);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(-90f, column.getRotation(), 0f);
        ViewGroup actions = (ViewGroup) column.getChildAt(0);
        View removed = actions.getChildAt(0);
        actions.removeView(removed);
        actions.getChildAt(0).setClickable(false);
        page.getViewTreeObserver().dispatchOnPreDraw();
        assertEquals(0f, removed.getRotation(), 0f);
        assertEquals(0f, column.getRotation(), 0f);
        assertEquals(View.LAYER_TYPE_NONE, column.getLayerType());
        assertEquals(1012.5f, center(button)[0], 1f);
    }

    @Test
    public void theWayOutLandsWhereTheSidebarButtonWas() {
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);

        assertEquals(11f, exit.getTranslationX(), 0f);
        assertEquals(-183f, exit.getTranslationY(), 0f);
        assertTrue(reported(CleanExitSpot.MOVED + " 1"));

        // The next reel down the list is the same size, so its way out goes to the same spot.
        LithoView next = new LithoView(activity);
        place(list, next, 0, 2042, 1080, 4083);
        ComponentHost nextTop = clickable(new ComponentHost(activity));
        place(next, nextTop, 0, 0, 1080, 2047);
        View nextExit = goClean(next, nextTop);
        assertEquals(11f, nextExit.getTranslationX(), 0f);
        assertEquals(-183f, nextExit.getTranslationY(), 0f);
    }

    /**
     * #606: a way out held in a strip along the page's foot. The whole move would take it out of the
     * strip, which clips it, so nothing would show. It goes as far up as the strip lets it, and all the
     * way once the strip stops clipping.
     */
    @Test
    public void theWayOutStaysInsideAStripThatClipsIt() {
        ReelCleanMode.enterClean(button);
        sidebar.setVisibility(View.GONE);
        ComponentHost strip = new ComponentHost(activity);
        place(top, strip, 0, 1700, 1080, 1880);
        ComponentHost exit = clickable(new ComponentHost(activity));
        place(strip, exit, 939, 26, 1063, 150);
        layOut();

        assertTrue("the strip doesn't clip", strip.getClipChildren());
        assertEquals(11f, exit.getTranslationX(), 0f);
        assertEquals("the way out left the strip that clips it", -26f, exit.getTranslationY(), 0f);
        assertTrue(reported(CleanExitSpot.MOVED + " 1"));

        strip.setClipChildren(false);
        layOut();
        assertEquals("a strip that doesn't clip kept the way out from the button's spot", -183f, exit.getTranslationY(), 0f);
    }

    @Test
    public void aPageShowingItsSidebarOrTwoButtonsIsLeftAlone() {
        ReelCleanMode.enterClean(button);
        layOut();
        assertNull("a sidebar page had a way out", CleanExitSpot.exitIn(page));
        assertEquals(0f, button.getTranslationY(), 0f);

        ComponentHost exit = clickable(new ComponentHost(activity));
        place(top, exit, 939, 1726, 1063, 1850);
        ComponentHost other = clickable(new ComponentHost(activity));
        place(top, other, 939, 1500, 1063, 1624);
        layOut();
        assertEquals("one of two buttons in the corner moved", 0f, exit.getTranslationY(), 0f);
        assertEquals("one of two buttons in the corner moved", 0f, other.getTranslationY(), 0f);
    }

    @Test
    public void aPageOfAnotherSizeKeepsFacebooksSpot() {
        ReelCleanMode.enterClean(button);
        LithoView taller = new LithoView(activity);
        place(list, taller, 0, 2042, 1080, 4283);
        ComponentHost tallerTop = clickable(new ComponentHost(activity));
        place(taller, tallerTop, 0, 0, 1080, 2241);
        View exit = goClean(taller, tallerTop);
        assertEquals(0f, exit.getTranslationY(), 0f);
    }

    @Test
    public void offPausedOrGoneTheWayOutGoesBack() {
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);
        assertEquals(-183f, exit.getTranslationY(), 0f);

        Settings.REEL_CLEAN_BUTTON.save(false);
        layOut();
        assertEquals("off, the way out stayed moved", 0f, exit.getTranslationY(), 0f);
        assertEquals(0f, exit.getTranslationX(), 0f);

        Settings.REEL_CLEAN_BUTTON.save(true);
        layOut();
        assertEquals(-183f, exit.getTranslationY(), 0f);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        layOut();
        assertEquals("paused, the way out stayed moved", 0f, exit.getTranslationY(), 0f);
        PauseForTests.resume();
        layOut();
        assertEquals(-183f, exit.getTranslationY(), 0f);

        // Back out of Clean mode the sidebar returns and Litho hands the host on: it goes back.
        sidebar.setVisibility(View.VISIBLE);
        top.removeView(exit);
        layOut();
        assertEquals("a host Litho took off the page stayed moved", 0f, exit.getTranslationY(), 0f);
    }

    @Test
    public void facebooksOwnMoveIsKept() {
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);
        // Facebook sets its own 20px down after the move: that holds, and the move goes on top.
        exit.setTranslationY(20f);
        layOut();
        assertEquals(-163f, exit.getTranslationY(), 0f);
        layOut();
        assertEquals(-163f, exit.getTranslationY(), 0f);
        Settings.REEL_CLEAN_BUTTON.save(false);
        layOut();
        assertEquals("Facebook's own move was lost", 20f, exit.getTranslationY(), 0f);
    }

    /**
     * #606 on the S22 (588, 2026-11-29): the way out moved here is also lifted above the tab bar by
     * Reel details lift, 169px, every frame. Each took the other's move for Facebook's and added its
     * own again, 352px a frame, so within seconds the host sat tens of thousands of pixels up, and
     * once Litho handed it on as a reel's top host the video went with it: a black reel at 0:00. Both
     * moves hold side by side, and each goes back on its own.
     */
    @Test
    public void aLiftAboveTheTabBarAddsToTheMoveOnce() {
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);
        ViewTreeObserver.OnPreDrawListener lift = () -> {
            ViewLift.move(exit, 169);
            return true;
        };
        exit.getViewTreeObserver().addOnPreDrawListener(lift);
        for (int frame = 0; frame < 5; frame++) layOut();
        assertEquals("the two moves ran away", -352f, exit.getTranslationY(), 0f);
        assertEquals(11f, exit.getTranslationX(), 0f);

        Settings.REEL_CLEAN_BUTTON.save(false);
        layOut();
        assertEquals("the lift went back with the way out's move", -169f, exit.getTranslationY(), 0f);
        assertEquals(0f, exit.getTranslationX(), 0f);
        exit.getViewTreeObserver().removeOnPreDrawListener(lift);
        ViewLift.move(exit, 0);
        assertEquals("Facebook's spot", 0f, exit.getTranslationY(), 0f);
    }

    @Test
    public void aTapOffTheSidebarKeepsNoSpot() {
        ComponentHost middle = clickable(new ComponentHost(activity));
        place(top, middle, 450, 931, 630, 1111);
        layOut();
        ReelCleanMode.enterClean(middle);
        ReelCleanMode.enterClean(page);
        ReelCleanMode.enterClean(new View(activity));
        ReelCleanMode.enterClean(null);
        assertTrue("a spot was kept from a view that isn't the sidebar button", CleanExitSpot.spots.isEmpty());
        View exit = goClean(page, top);
        assertEquals(0f, exit.getTranslationY(), 0f);
    }

    @Test
    public void withTheButtonOffTheTapKeepsNothing() {
        Settings.REEL_CLEAN_BUTTON.save(false);
        ReelCleanMode.enterClean(button);
        assertTrue(CleanExitSpot.spots.isEmpty());
        assertTrue(CleanExitSpot.watched.isEmpty());
    }

    @Test
    public void aDetachedListGivesEveryHostBack() {
        ReelCleanMode.enterClean(button);
        View exit = goClean(page, top);
        assertEquals(-183f, exit.getTranslationY(), 0f);
        ((ViewGroup) list.getParent()).removeView(list);
        assertEquals(0f, exit.getTranslationY(), 0f);
        assertNull(CleanExitSpot.moved.get(exit));
    }

    /**
     * Faint Clean mode button (#519): with no sidebar tap at all, as with Always use Clean mode, a
     * page the scrubber mounts in gets its list watched and its way out fades, still clickable and
     * where Facebook put it. Facebook's own alpha change is kept under the fade, and off, paused or
     * taken off the page the way out goes back.
     */
    @Test
    public void faintCleanModeButtonFadesTheWayOut() {
        Settings.REEL_CLEAN_BUTTON.save(false);
        Settings.REEL_CLEAN_EXIT_FAINT.save(true);
        CleanExitSpot.sawPage(page);
        View exit = goClean(page, top);
        assertEquals(CleanExitSpot.FAINT, exit.getAlpha(), 0.001f);
        assertTrue(exit.isClickable());
        assertEquals("a faint way out stays where Facebook put it", 0f, exit.getTranslationY(), 0f);
        assertTrue(reported(CleanExitSpot.FAINTED));

        exit.setAlpha(0.5f);
        layOut();
        assertEquals("Facebook's own alpha, faded", 0.5f * CleanExitSpot.FAINT, exit.getAlpha(), 0.001f);

        Settings.REEL_CLEAN_EXIT_FAINT.save(false);
        layOut();
        assertEquals("off", 0.5f, exit.getAlpha(), 0.001f);
        Settings.REEL_CLEAN_EXIT_FAINT.save(true);
        layOut();
        assertEquals(0.5f * CleanExitSpot.FAINT, exit.getAlpha(), 0.001f);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        layOut();
        assertEquals("paused", 0.5f, exit.getAlpha(), 0.001f);
        PauseForTests.resume();
        layOut();
        top.removeView(exit);
        layOut();
        assertEquals("taken off the page", 0.5f, exit.getAlpha(), 0.001f);
        assertNull(CleanExitSpot.fainted.get(exit));
    }

    /**
     * 588's Reels tab on the S22 (2026-11-23): the scrubber's mount hook never ran there, so nothing
     * handed the page over and the way out stayed solid. Burn-in guard's look runs with its own choice
     * off too, finds the reel playing and hands its page over.
     */
    @Test
    public void theReelPlayingOnTheReelsScreenFadesItsWayOut() {
        Settings.REEL_CLEAN_BUTTON.save(false);
        Settings.REEL_CLEAN_EXIT_FAINT.save(true);
        Settings.BURN_IN_GUARD.save(BurnInMode.OFF);
        controller.windowFocusChanged(true);
        BurnInGuard.resetForTests();
        BurnInGuard.resumed(activity);
        assertTrue("nothing plays yet", CleanExitSpot.watched.isEmpty());

        place(top, new TextureView(activity), 0, 0, 1080, 2041);
        layOut();
        assertFalse("the reel's list is watched", CleanExitSpot.watched.isEmpty());
        View exit = goClean(page, top);
        assertEquals(CleanExitSpot.FAINT, exit.getAlpha(), 0.001f);
        assertTrue(exit.isClickable());
    }

    @Test
    public void withFaintOffAPageWatchesNothing() {
        Settings.REEL_CLEAN_BUTTON.save(false);
        CleanExitSpot.sawPage(page);
        assertTrue(CleanExitSpot.watched.isEmpty());
        View exit = goClean(page, top);
        assertEquals(1f, exit.getAlpha(), 0f);
    }

    /** Hides [into]'s sidebar and puts the way out under its top host, as Clean mode does. */
    private View goClean(LithoView into, ComponentHost intoTop) {
        if (into == page) sidebar.setVisibility(View.GONE);
        ComponentHost exit = clickable(new ComponentHost(activity));
        place(intoTop, exit, 939, 1726, 1063, 1850);
        layOut();
        return exit;
    }

    private boolean reported(String counted) {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(counted)) return true;
        }
        return false;
    }

    private static ComponentHost clickable(ComponentHost host) {
        host.setClickable(true);
        return host;
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layOut() {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }
}
