/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.EnumSet;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Drawn pixels at the page's edges: the list fills the window on the black page, and a category on
 * the main page and an open section's card both stand on the cards' line with the page showing past
 * them. As in HushGram, a card has no edge of its own, and two of its rows meet at one hairline
 * that starts where the text does and stops at the card's edge. The list keeps room under its
 * last row.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SuppressWarnings("deprecation")
public class SettingsEdgeInsetsTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // A section opens in place under its row here.
        Settings.CATEGORY_OWN_PAGE.save(false);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        Settings.CATEGORY_OWN_PAGE.resetToDefault();
        PauseForTests.resume();
    }

    @Test public void theListFillsTheWindowOnTheBlackPage() {
        ListView list = list();
        assertEquals(0, list.getPaddingLeft());
        assertEquals(0, list.getPaddingRight());
        int[] at = new int[2];
        list.getLocationInWindow(at);
        assertEquals("the list starts in from the window's edge", 0, at[0]);
        assertEquals("the list stops short of the window's edge", list.getRootView().getWidth(), list.getWidth());
        assertTrue(list.getBackground() instanceof ColorDrawable);
        assertEquals(Color.BLACK, ((ColorDrawable) list.getBackground()).getColor());
        assertEquals("the last row can't clear the gesture bar", dp(24), list.getPaddingBottom());
        assertFalse(list.getClipToPadding());
    }

    @Test public void aMainPageCategoryStandsOnTheCardsLineInItsGroupsCard() {
        ScreenColors colors = ScreenColors.current();
        // Comments and writing, in the middle of the Content group's card.
        int at = position("section_Comments");
        assertTrue("Comments isn't in the middle of its card", item(at - 1).getKey().startsWith("section_")
                && item(at + 1).getKey().startsWith("section_"));
        assertMiddleRowOfACard(at, colors);
    }

    @Test public void anOpenSectionsCardStandsOnTheCardsLine() {
        ScreenColors colors = ScreenColors.current();
        Preference section = page.sections().get(1);
        String key = "section_" + page.navigation.sectionId(section);
        tap(key);
        int middle = position(key) + 2;
        while (item(middle - 1) instanceof SettingsRows.Subheading || item(middle) instanceof SettingsRows.Subheading
                || item(middle + 1) instanceof SettingsRows.Subheading) middle++;
        assertTrue("the section has no middle row", item(middle + 1).getParent() == section);
        assertMiddleRowOfACard(middle, colors);
    }

    /**
     * The row at [position], one in the middle of its card: the page past the card's sides, the
     * card's own fill right to its edge (no outline, as in HushGram), and across its top one
     * hairline that starts under the text, not under the icon, and stops at the card's edge.
     */
    private void assertMiddleRowOfACard(int position, ScreenColors colors) {
        View row = laidOut(position);
        Bitmap drawn = draw(row, colors.background);
        int w = drawn.getWidth();
        int h = drawn.getHeight();
        int line = dp(ScreenColors.CARD_SIDE_DP);
        int text = leftIn(row, row.findViewById(android.R.id.title));
        assertTrue("the text starts at the card's edge", text >= line + dp(16));
        assertPixel("the page past the card's start", colors.background, drawn.getPixel(line - 1, h / 2));
        assertPixel("the card's start, with no edge of its own", colors.card, drawn.getPixel(line, h / 2));
        assertPixel("the card's end, with no edge of its own", colors.card, drawn.getPixel(w - line - 1, h / 2));
        assertPixel("the page past the card's end", colors.background, drawn.getPixel(w - line, h / 2));
        assertPixel("no line over the icon's column", colors.card, drawn.getPixel(line + dp(4), 0));
        assertPixel("the line between rows, from the text", colors.outline, drawn.getPixel(text + dp(4), 0));
        assertPixel("the line reaches the card's end", colors.outline, drawn.getPixel(w - line - 1, 0));
        assertPixel("the line stops at the card's edge", colors.background, drawn.getPixel(w - line, 0));
        assertPixel("one line between rows, not two", colors.card, drawn.getPixel(text + dp(4), h - 1));
    }

    /** [view]'s left edge in [row]'s coordinates. */
    private static int leftIn(View row, View view) {
        int x = 0;
        for (View step = view; step != row; step = (View) step.getParent()) x += step.getLeft();
        return x;
    }

    @Test public void theSearchStandsOnTheCardsLineAndTheToggleRunsEdgeToEdge() {
        ScreenColors colors = ScreenColors.current();
        ViewGroup root = (ViewGroup) dialog.getView();
        openSearch(root);
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
        EditText search = findSearch(root);
        assertTrue(search != null);
        View box = (View) search.getParent();
        int start = root.getPaddingLeft();
        int end = root.getWidth() - root.getPaddingRight();
        assertEquals("the search's start", start + dp(ScreenColors.CARD_SIDE_DP), box.getLeft());
        assertEquals("the search's end", end - dp(ScreenColors.CARD_SIDE_DP), box.getRight());
        assertTrue(box.getBackground() instanceof GradientDrawable);
        assertEquals(dp(ScreenColors.CONTAINER_RADIUS), ((GradientDrawable) box.getBackground()).getCornerRadius(), 0.01);
        assertEquals(colors.hint, search.getCurrentHintTextColor());
        assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16,
                controller.get().getResources().getDisplayMetrics()), search.getTextSize(), 0.01f);
        assertTrue("the search is under 48 dp", box.getHeight() >= dp(48));
        // The toggle shows under the search in the list view; the main page offers it near its end.
        page.navigation.showAsList(true);
        ShadowLooper.idleMainLooper();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
        View toggle = root.findViewWithTag(SettingsDialog.VIEW_TOGGLE);
        assertEquals(View.VISIBLE, toggle.getVisibility());
        assertEquals("the toggle's start", start, toggle.getLeft());
        assertEquals("the toggle's end", end, toggle.getRight());
    }

    /**
     * The About your account card and the search are filled like the cards, with no edge of their
     * own, as in HushGram (the S25 showed both with a 3 px outline once the rows had lost theirs).
     */
    @Test public void theNoticeAndTheSearchHaveNoEdgeOfTheirOwn() {
        ScreenColors colors = ScreenColors.current();
        ViewGroup root = (ViewGroup) dialog.getView();
        openSearch(root);
        // At rest: the box takes the heading's ring only while it has the cursor.
        findSearch(root).clearFocus();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
        View notice = root.findViewWithTag(RiskNotice.TAG);
        assertTrue("no About your account card", notice != null && notice.getVisibility() == View.VISIBLE);
        View search = (View) findSearch(root).getParent();
        for (View box : new View[]{notice, search}) {
            Bitmap drawn = draw(box, colors.background);
            int h = drawn.getHeight();
            String name = box == notice ? "the notice" : "the search";
            assertPixel(name + "'s start, with no edge", colors.card, drawn.getPixel(0, h / 2));
            assertPixel(name + "'s end, with no edge", colors.card, drawn.getPixel(drawn.getWidth() - 1, h / 2));
        }
    }

    @Test public void onlyAnInstallOutsideManagerGetsTheApkReminder() {
        Activity activity = controller.get();
        org.robolectric.shadows.ShadowPackageManager packages =
                org.robolectric.Shadows.shadowOf(activity.getPackageManager());
        String manager = "app.morphe.manager";
        String installer = "com.android.packageinstaller";
        packages.setInstallSourceInfo(activity.getPackageName(), installer, installer);
        View outside = notice(activity);
        View reminder = outside.findViewWithTag("hushfacebook_apk_reminder");
        assertTrue("no reminder on a sideload", reminder != null
                && reminder.getVisibility() == View.VISIBLE);
        packages.setInstallSourceInfo(activity.getPackageName(), manager, installer);
        assertTrue(notice(activity).findViewWithTag("hushfacebook_apk_reminder") == null);
        packages.setInstallSourceInfo(activity.getPackageName(), installer, manager);
        assertTrue(notice(activity).findViewWithTag("hushfacebook_apk_reminder") == null);
        packages.setInstallSourceInfo(activity.getPackageName(), null, null);
        assertTrue(notice(activity).findViewWithTag("hushfacebook_apk_reminder") != null);
        assertTrue(outside.findViewWithTag(RiskNotice.GOT_IT).performClick());
        assertEquals(View.GONE, notice(activity).getVisibility());
        RiskNotice.bringBack(activity);
        assertEquals(View.VISIBLE, notice(activity).getVisibility());
    }

    private static View notice(Activity activity) {
        return RiskNotice.create(activity, ScreenColors.current(), () -> {}, () -> {});
    }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            EditText found = findSearch(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    private static void assertPixel(String where, int expected, int actual) {
        boolean close = Math.abs(Color.red(expected) - Color.red(actual)) <= 2
                && Math.abs(Color.green(expected) - Color.green(actual)) <= 2
                && Math.abs(Color.blue(expected) - Color.blue(actual)) <= 2;
        assertTrue(where + ": expected #" + Integer.toHexString(expected) + ", drew #" + Integer.toHexString(actual), close);
    }

    /** The row at [position], made by the page's own list and laid out at the phone's width. */
    private View laidOut(int position) {
        View row = list().getAdapter().getView(position, null, list());
        int width = controller.get().getResources().getDisplayMetrics().widthPixels;
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, width, row.getMeasuredHeight());
        return row;
    }

    /** Opens the search box, which waits behind the bar's button on every page. */
    private static void openSearch(ViewGroup root) {
        View button = searchButton(root);
        assertTrue("no search button in the bar", button != null && button.performClick());
        ShadowLooper.idleMainLooper();
    }

    private static View searchButton(View view) {
        if (view instanceof android.widget.ImageButton
                && "Search settings".contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (!(view instanceof ViewGroup)) return null;
        for (int at = 0; at < ((ViewGroup) view).getChildCount(); at++) {
            View found = searchButton(((ViewGroup) view).getChildAt(at));
            if (found != null) return found;
        }
        return null;
    }

    /** [row] drawn over [page]. */
    private static Bitmap draw(View row, int page) {
        int width = row.getWidth();
        Bitmap bitmap = Bitmap.createBitmap(width, row.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(page);
        row.draw(canvas);
        return bitmap;
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private Preference item(int position) { return (Preference) list().getItemAtPosition(position); }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(item(i).getKey())) return i;
        }
        throw new AssertionError("no visible row " + key);
    }

    private void tap(String key) {
        int at = position(key);
        View row = list().getAdapter().getView(at, null, list());
        assertTrue(list().performItemClick(row, at, list().getAdapter().getItemId(at)));
        ShadowLooper.idleMainLooper();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                controller.get().getResources().getDisplayMetrics()));
    }
}
