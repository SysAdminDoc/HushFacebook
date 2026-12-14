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
import app.morphe.extension.shared.Utils;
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
        // The test host has no version name of its own, so the header's line would have none to show.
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
    public void theMainPageOpensOnOneRowOfTheLogoTheNameAndTheVersionLine() {
        HeaderColumn root = root();
        View row = root.findViewWithTag(SettingsHeader.ROW);
        ImageView icon = root.findViewWithTag(SettingsHeader.ICON);
        TextView name = root.findViewWithTag(SettingsHeader.NAME);
        TextView version = root.findViewWithTag(SettingsHeader.VERSION);
        assertNotNull("no header row", row);
        assertNotNull("no header icon", icon);
        assertNotNull("no header name", name);
        assertNotNull("no version line", version);
        View searchBox = (View) search().getParent();
        assertEquals("the header sits right under the bar", root.pinnedBottom(), row.getTop());
        assertTrue("the header comes before the search", root.indexOfChild(row) < root.indexOfChild(searchBox));
        View words = (View) name.getParent();
        assertSame("the logo is on the row", row, icon.getParent());
        assertSame("the name is on the row", row, words.getParent());
        assertSame("the version line sits under the name", words, version.getParent());

        assertEquals(dp(SettingsHeader.LOGO_DP), icon.getWidth());
        assertEquals(dp(SettingsHeader.LOGO_DP), icon.getHeight());
        assertEquals(ImageView.ScaleType.FIT_CENTER, icon.getScaleType());
        assertNotNull("the icon draws nothing", icon.getDrawable());
        assertEquals("a screen reader skips the icon",
                View.IMPORTANT_FOR_ACCESSIBILITY_NO, icon.getImportantForAccessibility());
        assertEquals("the logo lines up with the cards' text", dp(SettingsHeader.sideDp()), icon.getLeft());
        assertEquals("the name sits beside the logo", dp(SettingsHeader.LOGO_GAP_DP), words.getLeft() - icon.getRight());
        assertEquals("the logo and the words share a middle",
                (icon.getTop() + icon.getBottom()) / 2f, (words.getTop() + words.getBottom()) / 2f, 1);

        assertEquals("Hushfacebook", name.getText().toString());
        assertEquals(sp(22), name.getTextSize(), 0.01f);
        assertTrue("the name is a heading", name.isAccessibilityHeading());
        assertTrue("the name wears the gradient", ShimmerTitle.wears(name));
        assertEquals(View.TEXT_ALIGNMENT_VIEW_START, name.getTextAlignment());
        assertEquals("the name stays on one line", 1, name.getMaxLines());

        String text = version.getText().toString();
        assertTrue(text, text.startsWith("Version ") && text.contains(" for Facebook ")
                && text.contains(Utils.getAppVersionName()));
        assertEquals(sp(13), version.getTextSize(), 0.01f);
        assertEquals(ScreenColors.black().summary, version.getCurrentTextColor());
        assertEquals(dp(2), version.getTop() - name.getBottom());

        for (View part : new View[]{row, icon, name, version}) {
            assertFalse("nothing on the header can be tapped", part.isClickable() || part.isLongClickable());
            assertFalse("nothing on the header takes the focus", part.isFocusable());
        }
    }

    @Test public void theBarLeavesTheNameOffUntilTheHeadersNameHasGone() {
        HeaderColumn root = root();
        TextView title = barTitle();
        TextView name = root.findViewWithTag(SettingsHeader.NAME);
        int barHeight = bar().getHeight();
        assertEquals("Hushfacebook", title.getText().toString());
        assertEquals("the bar repeats the name the header shows", View.INVISIBLE, title.getVisibility());
        assertTrue(title.isAccessibilityHeading());

        int nameBottom = bottomInColumn(name);
        root.setOffset(nameBottom - root.pinnedBottom() - 1);
        assertEquals("a sliver of the name still shows", View.INVISIBLE, title.getVisibility());
        root.setOffset(nameBottom - root.pinnedBottom());
        assertEquals("the name has gone under the bar", View.VISIBLE, title.getVisibility());
        assertEquals("Hushfacebook", title.getText().toString());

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
        assertEquals(View.INVISIBLE, title.getVisibility());
    }

    @Test public void aTypedSearchIsWhatTheBarSays() {
        TextView title = barTitle();
        TextView name = root().findViewWithTag(SettingsHeader.NAME);
        search().setText("other apps");
        ShadowLooper.idleMainLooper();
        assertEquals("Search settings", title.getText().toString());
        assertEquals(View.VISIBLE, title.getVisibility());
        assertFalse("the search isn't the page's heading", title.isAccessibilityHeading());
        assertEquals("the header stays while searching", View.VISIBLE,
                root().findViewWithTag(SettingsHeader.ROW).getVisibility());
        assertTrue(name.isAccessibilityHeading());

        search().setText("");
        ShadowLooper.idleMainLooper();
        layout();
        assertEquals("Hushfacebook", title.getText().toString());
        assertEquals(View.INVISIBLE, title.getVisibility());
        assertTrue(title.isAccessibilityHeading());
    }

    /** A section's own page names itself under the chips, so the bar over it shows only Back. */
    @Test public void aPageOtherThanTheMainOneHasNoHeaderAndOnlyBackInTheBar() {
        dialog.showPage("Downloads", false, "");
        layout();
        assertEquals("the header row", View.GONE, root().findViewWithTag(SettingsHeader.ROW).getVisibility());
        for (String part : new String[]{SettingsHeader.ICON, SettingsHeader.NAME, SettingsHeader.VERSION}) {
            assertFalse(part, root().findViewWithTag(part).isShown());
        }
        assertEquals("the bar names the page", View.INVISIBLE, barTitle().getVisibility());
        assertTrue("Back left the bar", bar().getChildAt(0).isShown());
        search().setText("other apps");
        ShadowLooper.idleMainLooper();
        assertEquals("a typed search still says so", View.VISIBLE, barTitle().getVisibility());
        assertEquals("Search settings", barTitle().getText().toString());
        search().setText("");
        ShadowLooper.idleMainLooper();

        dialog.showPage("Hushfacebook", true, "");
        layout();
        assertEquals(View.VISIBLE, root().findViewWithTag(SettingsHeader.ROW).getVisibility());
        assertTrue(root().findViewWithTag(SettingsHeader.NAME).isShown());
        assertEquals(View.INVISIBLE, barTitle().getVisibility());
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
        assertEquals("a tap on the bar reached " + under + " under it",
                listMode, SettingsL10nTest.pageOf(dialog).navigation.listMode());
        assertEquals(root.range(), root.getScrollY());
    }

    /**
     * A spot on the bar's [title] past the name's letters, within the search box's sides: the box
     * stands on the 18 dp line, and the view toggle that ran edge to edge only shows in the list view.
     */
    private int pastTheName(TextView title) {
        View searchBox = (View) search().getParent();
        return Math.min(title.getRight(), searchBox.getRight()) - dp(4);
    }

    /** Where [view]'s bottom sits in the column, through the header row it's inside. */
    private int bottomInColumn(View view) {
        android.graphics.Rect drawn = new android.graphics.Rect();
        view.getDrawingRect(drawn);
        root().offsetDescendantRectToMyCoords(view, drawn);
        return drawn.bottom;
    }

    /**
     * The search or the view toggle, whichever the collapsed header leaves under the bar at
     * [x], [y]. Neither under it would prove nothing.
     */
    private View underTheBar(int x, int y) {
        HeaderColumn root = root();
        View searchBox = (View) search().getParent();
        View toggle = root.findViewWithTag(SettingsDialog.VIEW_TOGGLE);
        for (View candidate : new View[]{searchBox, toggle}) {
            if (candidate != null && candidate.getVisibility() == View.VISIBLE
                    && candidate.getTop() <= y + root.getScrollY() && y + root.getScrollY() < candidate.getBottom()
                    && candidate.getLeft() <= x && x < candidate.getRight()) return candidate;
        }
        throw new AssertionError("neither the search nor the view toggle is under the bar here, so this proves nothing");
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
