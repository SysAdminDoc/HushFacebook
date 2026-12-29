/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.EnumSet;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;

/**
 * The main page opens on one row (HushGram's header): the logo, and beside it the name in the
 * gradient over the version line, with the bar over them leaving the name off. As the rows scroll,
 * the row slides up under the bar, which
 * names the page again once the header's name has gone, and says "Search settings" while a search
 * is typed, as HushGram's does. The bar stays where it is with no line under it, and nothing that
 * slides under it shows through or takes a tap meant for the bar.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class SettingsTitleBarTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // The test host has no version name of its own, so the page's version row would have none to show.
        android.content.Context app = org.robolectric.RuntimeEnvironment.getApplication();
        org.robolectric.Shadows.shadowOf(app.getPackageManager())
                .getInternalMutablePackageInfo(app.getPackageName()).versionName = "584.0.0.51.56";
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        SettingsL10nTest.pageOf(dialog);
        layout();
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        PauseForTests.resume();
    }

    /** On a dark phone, whose page is the black one; a light phone gets the light page (#559). */
    @Test @Config(qualifiers = "night")
    public void theMainPageOpensWithTheLogoAndTheNameInTheBarAndSearchUnderIt() {
        HeaderColumn root = root();
        ImageView icon = root.findViewWithTag(SettingsHeader.ICON);
        TextView name = root.findViewWithTag(SettingsHeader.NAME);
        assertNotNull("no logo", icon);
        assertSame("the bar's title is the name", barTitle(), name);
        assertSame("the logo is in the bar", bar(), icon.getParent());
        assertTrue("the logo isn't between Back and the name",
                bar().indexOfChild(icon) == 1 && bar().indexOfChild(name) > 1);
        View searchBox = (View) search().getParent();
        assertEquals("the search box takes room on the main page", View.GONE, searchBox.getVisibility());
        assertEquals("the search button isn't at the bar's end",
                bar().getChildCount() - 1, bar().indexOfChild(searchButton()));
        assertEquals(View.VISIBLE, searchButton().getVisibility());
        assertTrue(searchButton().performClick());
        ShadowLooper.idleMainLooper();
        layout();
        assertEquals("the search sits right under the bar", root.pinnedBottom() + dp(4), searchBox.getTop());

        assertEquals(dp(SettingsHeader.LOGO_DP), icon.getWidth());
        assertEquals(dp(SettingsHeader.LOGO_DP), icon.getHeight());
        assertEquals(ImageView.ScaleType.FIT_CENTER, icon.getScaleType());
        assertNotNull("the icon draws nothing", icon.getDrawable());
        assertEquals("a screen reader skips the icon",
                View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.getImportantForAccessibility());
        assertEquals("the logo and the name share a middle",
                (icon.getTop() + icon.getBottom()) / 2f, (name.getTop() + name.getBottom()) / 2f, 1);

        assertEquals("Hushfacebook", name.getText().toString());
        assertEquals(View.VISIBLE, name.getVisibility());
        assertEquals(sp(SettingsDialog.TITLE_SP), name.getTextSize(), 0.01f);
        assertTrue("the name is a heading", name.isAccessibilityHeading());
        assertFalse("the name wears the gradient", ShimmerTitle.wears(name));
        assertEquals(ScreenColors.black().title, name.getCurrentTextColor());
        assertEquals(View.TEXT_ALIGNMENT_VIEW_START, name.getTextAlignment());
        assertEquals("the name stays on one line", 1, name.getMaxLines());

        for (View part : new View[]{icon, name}) {
            assertFalse("the logo and the name can be tapped", part.isClickable() || part.isLongClickable());
            assertFalse("the logo and the name take the focus", part.isFocusable());
        }
    }

    @Test public void theBarKeepsTheNameWhileTheTopSlidesAway() {
        HeaderColumn root = root();
        TextView title = barTitle();
        int barHeight = bar().getHeight();
        assertEquals("Hushfacebook", title.getText().toString());
        assertEquals(View.VISIBLE, title.getVisibility());
        assertTrue(title.isAccessibilityHeading());

        root.collapse();
        layout();
        assertEquals(View.VISIBLE, title.getVisibility());
        assertEquals("the bar keeps its height", barHeight, bar().getHeight());
        assertEquals("the bar stays where it was", root.getPaddingTop(),
                Math.round(bar().getTop() + bar().getTranslationY()) - root.getScrollY());
        View list = root.getChildAt(root.getChildCount() - 1);
        assertEquals("the rows start under the bar", root.pinnedBottom(), list.getTop() - root.getScrollY());

        root.expand();
        assertEquals(0, root.getScrollY());
        assertEquals(View.VISIBLE, title.getVisibility());
    }

    @Test public void aTypedSearchIsWhatTheBarSays() {
        TextView title = barTitle();
        assertTrue(searchButton().performClick());
        search().setText("other apps");
        ShadowLooper.idleMainLooper();
        assertEquals("Search settings", title.getText().toString());
        assertEquals(View.VISIBLE, title.getVisibility());
        assertFalse("the search isn't the page's heading", title.isAccessibilityHeading());
        assertEquals("the logo stays while searching", View.VISIBLE,
                root().findViewWithTag(SettingsHeader.ICON).getVisibility());

        search().setText("");
        ShadowLooper.idleMainLooper();
        layout();
        assertEquals("Hushfacebook", title.getText().toString());
        assertEquals(View.VISIBLE, title.getVisibility());
        assertTrue(title.isAccessibilityHeading());
    }

    /**
     * A search typed on the main page lists its results under the count: the notice sat between
     * them, a third of the screen down. The box stays where it was as the notice goes.
     */
    @Test public void theNoticeStepsAsideWhileASearchIsTyped() {
        View notice = root().findViewWithTag(RiskNotice.TAG);
        assertEquals(View.VISIBLE, notice.getVisibility());
        assertTrue(searchButton().performClick());
        ShadowLooper.idleMainLooper();
        layout();
        assertEquals("an open box with nothing typed keeps the notice", View.VISIBLE, notice.getVisibility());
        View searchBox = (View) search().getParent();
        int boxTop = searchBox.getTop();

        search().setText("zoom");
        ShadowLooper.idleMainLooper();
        layout();
        assertEquals("the notice stood between the count and the results", View.GONE, notice.getVisibility());
        assertEquals("the box moved as the first letter went in", boxTop, searchBox.getTop());

        search().setText("");
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, notice.getVisibility());
    }

    /** A section's own page: the bar names it, with no logo, and its search waits behind a button. */
    @Test public void aSectionsPageIsNamedInTheBarWithItsSearchBehindAButton() {
        dialog.showPage("Downloads", false, "");
        layout();
        View searchBox = (View) search().getParent();
        View button = searchButton();
        assertEquals(View.GONE, root().findViewWithTag(SettingsHeader.ICON).getVisibility());
        assertEquals("Downloads", barTitle().getText().toString());
        assertEquals(View.VISIBLE, barTitle().getVisibility());
        assertTrue(barTitle().isAccessibilityHeading());
        assertTrue("Back left the bar", bar().getChildAt(0).isShown());
        assertEquals("the search box takes room on the page", View.GONE, searchBox.getVisibility());
        assertEquals(View.VISIBLE, button.getVisibility());
        assertTrue(button.getWidth() >= dp(48) && button.getHeight() >= dp(48));

        assertTrue(button.performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(View.VISIBLE, searchBox.getVisibility());
        assertEquals(View.GONE, button.getVisibility());
        assertTrue("the box didn't take the cursor", search().hasFocus());
        search().setText("other apps");
        ShadowLooper.idleMainLooper();
        assertEquals("Search settings", barTitle().getText().toString());
        search().setText("");
        ShadowLooper.idleMainLooper();

        dialog.showPage("Hushfacebook", true, "");
        layout();
        assertEquals(View.VISIBLE, root().findViewWithTag(SettingsHeader.ICON).getVisibility());
        assertEquals("Hushfacebook", barTitle().getText().toString());
        assertEquals("the main page keeps its search behind the button too", View.GONE, searchBox.getVisibility());
        assertEquals(View.VISIBLE, button.getVisibility());

        dialog.showPage("Downloads", false, "");
        layout();
        assertEquals("a page opened again starts with its search put away", View.GONE, searchBox.getVisibility());
    }

    /**
     * One Back ends a search and folds the box, and the next Back leaves (HushGram's 2026-12-28
     * settings); Back with the box open and nothing typed folds it too. Both Backs, the bar's and the
     * phone's.
     */
    @Test public void backEndsASearchAndFoldsTheBoxThenTheNextBackLeaves() {
        for (boolean bar : new boolean[]{true, false}) {
            dialog.showPage("Hushfacebook", true, "");
            layout();
            android.app.Dialog shown = dialog.getDialog();
            View searchBox = (View) search().getParent();
            assertTrue(searchButton().performClick());
            ShadowLooper.idleMainLooper();
            search().setText("other apps");
            ShadowLooper.idleMainLooper();
            assertEquals(View.VISIBLE, searchBox.getVisibility());

            if (bar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertTrue("one Back left with a search typed", shown.isShowing());
            assertEquals("", search().getText().toString());
            assertEquals("Back left the box open", View.GONE, searchBox.getVisibility());
            assertEquals(View.VISIBLE, searchButton().getVisibility());

            assertTrue(searchButton().performClick());
            ShadowLooper.idleMainLooper();
            if (bar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertTrue("Back on an empty open box left", shown.isShowing());
            assertEquals("Back left the empty box open", View.GONE, searchBox.getVisibility());

            if (bar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertFalse("the next Back kept the settings open", shown.isShowing());
            dialog = SettingsL10nTest.show(controller.get());
            SettingsL10nTest.pageOf(dialog);
            layout();
        }
    }

    @Test public void rowsMovingUpTakeTheTopWithThemFirstAndAPullAtTheFirstRowBringsItBack() {
        HeaderColumn root = root();
        ListView list = list();
        assertTrue("the list doesn't pass its drags on", list.isNestedScrollingEnabled());
        assertTrue(root.onStartNestedScroll(list, list, View.SCROLL_AXIS_VERTICAL));
        assertFalse(root.onStartNestedScroll(list, list, View.SCROLL_AXIS_HORIZONTAL));
        int range = root.range();
        assertTrue("nothing to slide away: " + range, range > dp(100));

        int[] consumed = new int[2];
        root.onNestedPreScroll(list, 0, 40, consumed);
        assertEquals(40, consumed[1]);
        assertEquals(40, root.getScrollY());
        consumed = new int[2];
        root.onNestedPreScroll(list, 0, 100000, consumed);
        assertEquals("the top only goes as far as it is tall", range - 40, consumed[1]);
        assertEquals(range, root.getScrollY());
        consumed = new int[2];
        root.onNestedPreScroll(list, 0, 50, consumed);
        assertEquals("with the top gone the rows scroll", 0, consumed[1]);

        consumed = new int[2];
        root.onNestedPreScroll(list, 0, -50, consumed);
        assertEquals("rows moving down scroll the list first", 0, consumed[1]);
        assertEquals(range, root.getScrollY());
        root.onNestedScroll(list, 0, 0, 0, -30);
        assertEquals(range - 30, root.getScrollY());
        root.onNestedScroll(list, 0, 0, 0, -100000);
        assertEquals(0, root.getScrollY());
        assertFalse("a fling stays the list's", root.onNestedPreFling(list, 0, 5000));
    }

    @Test public void aJumpThatMovesTheListOnTakesTheTopUp() {
        assertEquals(0, root().getScrollY());
        list().setSelection(20);
        layout();
        assertTrue("the list didn't move", list().getFirstVisiblePosition() > 0);
        assertEquals(root().range(), root().getScrollY());
        assertEquals(View.VISIBLE, barTitle().getVisibility());
        layout();
        assertEquals("a new layout keeps the top up", root().range(), root().getScrollY());
    }

    @Test public void aTapOnTheBarThatNoButtonTakesStaysOnTheBar() {
        HeaderColumn root = root();
        root.collapse();
        layout();
        TextView title = barTitle();
        int x = pastTheName(title);
        int y = bar().getHeight() / 2;
        View under = underTheBar(x, y);
        boolean listMode = SettingsL10nTest.pageOf(dialog).navigation.listMode();
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        root.dispatchTouchEvent(down);
        root.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        ShadowLooper.idleMainLooper();
        assertFalse("a tap on the bar reached the search under it", search().hasFocus());
        View notice = root.findViewWithTag(RiskNotice.TAG);
        assertTrue("a tap on the bar reached the notice under it", notice == null || notice.getVisibility() == View.VISIBLE);
        assertEquals("a tap on the bar reached " + under + " under it",
                listMode, SettingsL10nTest.pageOf(dialog).navigation.listMode());
        assertEquals(root.range(), root.getScrollY());
    }

    /**
     * A spot on the bar's [title] past the name's letters, within the sides of what slides under the
     * bar: the search box while it's open, the notice while the search waits behind the bar's button.
     * Both stand on the cards' line, and the view toggle that ran edge to edge only shows in the list view.
     */
    private int pastTheName(TextView title) {
        View searchBox = (View) search().getParent();
        View under = searchBox.getVisibility() == View.VISIBLE ? searchBox : root().findViewWithTag(RiskNotice.TAG);
        return Math.min(title.getRight(), under.getRight()) - dp(4);
    }

    /**
     * The search, the view toggle or the risk notice, whichever the collapsed top leaves under the
     * bar at [x], [y]. None under it would prove nothing.
     */
    private View underTheBar(int x, int y) {
        HeaderColumn root = root();
        View searchBox = (View) search().getParent();
        View toggle = root.findViewWithTag(SettingsDialog.VIEW_TOGGLE);
        View notice = root.findViewWithTag(RiskNotice.TAG);
        for (View candidate : new View[]{searchBox, toggle, notice}) {
            if (candidate != null && candidate.getVisibility() == View.VISIBLE
                    && candidate.getTop() <= y + root.getScrollY() && y + root.getScrollY() < candidate.getBottom()
                    && candidate.getLeft() <= x && x < candidate.getRight()) return candidate;
        }
        throw new AssertionError("nothing that slides is under the bar here, so this proves nothing");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "night")
    public void nothingThatSlidesUnderTheBarShowsThroughIt() {
        HeaderColumn root = root();
        root.collapse();
        layout();
        int x = pastTheName(barTitle());
        int y = bar().getHeight() / 2;
        View under = underTheBar(x, y);
        Bitmap shot = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(shot);
        // Where the window draws it: the column's own scroll moves what it holds up.
        canvas.translate(-root.getScrollX(), -root.getScrollY());
        root.draw(canvas);
        ScreenColors colors = ScreenColors.black();
        assertEquals(under + " shows through the bar", hex(colors.background), hex(shot.getPixel(x, y)));
        // HushGram's bar has no line under it: the page's own color runs to the bar's bottom edge.
        assertEquals("the bar ends in a line", hex(colors.background), hex(shot.getPixel(x, root.pinnedBottom() - 1)));
        assertEquals("something is pinned under the bar", bar().getBottom(), root.pinnedBottom());
        shot.recycle();
    }

    private HeaderColumn root() {
        return (HeaderColumn) dialog.getView();
    }

    private ViewGroup bar() {
        return (ViewGroup) root().getChildAt(0);
    }

    private TextView barTitle() {
        ViewGroup bar = bar();
        for (int index = 0; index < bar.getChildCount(); index++) {
            View child = bar.getChildAt(index);
            if (child instanceof TextView && !(child instanceof android.widget.Button)) return (TextView) child;
        }
        throw new AssertionError("the bar has no title");
    }

    private View searchButton() {
        ViewGroup bar = bar();
        for (int index = 0; index < bar.getChildCount(); index++) {
            View child = bar.getChildAt(index);
            if ("Search settings".contentEquals(String.valueOf(child.getContentDescription()))) return child;
        }
        throw new AssertionError("the bar has no search button");
    }

    private EditText search() {
        HeaderColumn root = root();
        for (int index = 0; index < root.getChildCount() - 1; index++) {
            View child = root.getChildAt(index);
            if (!(child instanceof ViewGroup) || child == bar()) continue;
            ViewGroup group = (ViewGroup) child;
            for (int inner = 0; inner < group.getChildCount(); inner++) {
                if (group.getChildAt(inner) instanceof EditText) return (EditText) group.getChildAt(inner);
            }
        }
        throw new AssertionError("no search box");
    }

    private ListView list() {
        return dialog.getView().findViewById(android.R.id.list);
    }

    private void layout() {
        View root = dialog.getView();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
        ShadowLooper.idleMainLooper();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                dialog.getView().getResources().getDisplayMetrics()));
    }

    private float sp(int value) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value,
                dialog.getView().getResources().getDisplayMetrics());
    }

    private static String hex(int color) {
        return String.format("#%08X", color);
    }
}
