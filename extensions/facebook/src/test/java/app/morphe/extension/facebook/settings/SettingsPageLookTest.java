/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.SystemClock;
import android.preference.Preference;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.util.ReflectionHelpers;

/**
 * The two ways the settings page can look: the sections as tiles, off to start, and each switch's
 * description behind a "?" at the end of its name, on to start as HushGram's are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class SettingsPageLookTest {
    private static final String GRID = "hushfacebook_settings_category_grid";
    private static final String INFO = "hushfacebook_settings_descriptions_behind_info";
    private static final String GRID_ROW = "hushfacebook_category_grid";
    private static final String TILE = "hushfacebook_category_tile";

    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // Both looks as they come, whatever an earlier class in this sandbox left, with sections
        // opening in place so the tiles keep the section they open under them.
        for (String key : new String[]{GRID, INFO}) Setting.getSettingFromPath(key).resetToDefault();
        Settings.CATEGORY_OWN_PAGE.save(false);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = SettingsL10nTest.pageOf(dialog);
    }

    @After public void close() {
        controller.close();
        for (String key : new String[]{GRID, INFO}) {
            Setting<?> setting = Setting.getSettingFromPath(key);
            if (setting != null) setting.resetToDefault();
        }
        PatchFamily.inBuildForTests = null;
        Settings.CATEGORY_OWN_PAGE.resetToDefault();
        PauseForTests.resume();
    }

    @Test public void theTilesStartOffTheDescriptionsStartBehindTheMarkAndBothSitInAppearance() {
        for (String key : new String[]{GRID, INFO}) {
            Setting<?> setting = Setting.getSettingFromPath(key);
            assertNotNull("no setting " + key, setting);
            Boolean comes = key.equals(INFO);
            assertEquals(key, comes, setting.defaultValue);
            assertEquals(key, comes, setting.savedValue());
        }
        assertFalse(contains(GRID_ROW));
        assertTrue(contains("section_News feed"));
        tap("section_Appearance");
        assertTrue("the tiles switch isn't in Appearance", contains(GRID));
        assertTrue("the info switch isn't in Appearance", contains(INFO));
    }

    @Test public void tilesShowTheSectionsAndATapOpensOneUnderThem() {
        tap("section_Appearance");
        tap(GRID);
        assertEquals(Boolean.TRUE, Setting.getSettingFromPath(GRID).savedValue());
        page.navigation.navigate("");
        assertTrue("no tiles", contains(GRID_ROW));
        assertFalse("the sections' rows stayed beside the tiles", contains("section_News feed"));
        List<View> tiles = tagged(rowView(GRID_ROW), TILE);
        assertEquals(21, tiles.size());

        tapTile(L10n.t("Downloads"));
        assertTrue(page.navigation.isExpanded("Downloads"));
        int grid = position(GRID_ROW);
        int quality = position(Settings.DOWNLOAD_QUALITY.key);
        assertTrue("the section didn't open under the tiles", quality > grid);
        // The group chips pick tiles too.
        page.navigation.navigate("");
        assertEquals(21, tagged(rowView(GRID_ROW), TILE).size());

        // A tap on the open tile folds it.
        tapTile(L10n.t("Downloads"));
        tapTile(L10n.t("Downloads"));
        assertFalse(page.navigation.isExpanded("Downloads"));
        assertFalse(contains(Settings.DOWNLOAD_QUALITY.key));
    }

    @Test public void aDescriptionGoesBehindTheInfoMarkAndATapOnItShowsIt() {
        page.navigation.navigate("News feed");
        String key = Settings.HIDE_FEED_REELS.key;
        View row = laidOut(rowView(key));
        TextView summary = row.findViewById(android.R.id.summary);
        TextView title = row.findViewById(android.R.id.title);
        assertEquals("the description still shows", View.GONE, summary.getVisibility());
        assertNotNull("no info mark after the name", title.getCompoundDrawablesRelative()[2]);

        touch(title, title.getWidth() - 2);
        AlertDialog shown = (AlertDialog) ShadowDialog.getLatestDialog();
        assertNotNull("the info mark showed nothing", shown);
        // The help sheet from the bottom (HelpSheet), with the description under the title.
        assertEquals(String.valueOf(page.findPreference(key).getTitle()), String.valueOf(HelpSheet.title(shown).getText()));
        assertEquals(String.valueOf(page.findPreference(key).getSummary()), String.valueOf(HelpSheet.text(shown).getText()));
        shown.dismiss();

        // Off, the description is back under the name.
        page.navigation.navigate("Appearance");
        tap(INFO);
        assertEquals(Boolean.FALSE, Setting.getSettingFromPath(INFO).savedValue());
        page.navigation.navigate("News feed");
        row = laidOut(rowView(key));
        assertEquals(View.VISIBLE, row.findViewById(android.R.id.summary).getVisibility());
    }

    /**
     * Opening the screen, a section, a section from its tile or a jump to one never puts the cursor
     * in the search box or raises the keyboard.
     */
    @Test public void openingTheScreenOrATileLeavesTheSearchBoxAndTheKeyboardAlone() {
        EditText search = search(dialog.getView());
        assertNotNull("no search box", search);
        assertCalm("the opened screen", search);
        tap("section_Appearance");
        assertCalm("an opened section", search);
        tap(GRID);
        page.navigation.navigate("");
        tapTile(L10n.t("Downloads"));
        assertCalm("a tile", search);
        page.navigation.navigate("Stories");
        assertCalm("a jump", search);
    }

    /**
     * The screen's root holds the focus while fingers drive it, so opening it leaves the search box
     * and the keyboard alone. Under a hardware keyboard the first Tab leaves it for a button or a row.
     */
    @Test public void tabOnTheOpenedScreenMovesTheFocusOffItsRoot() {
        assertAKeyLeavesTheRoot(KeyEvent.KEYCODE_TAB);
    }

    /**
     * The same for a D-pad or arrow key. Left on the root, an arrow had nowhere to go, since every
     * row sits inside it, and Android's focus highlight covered the whole screen.
     */
    @Test public void anArrowOnTheOpenedScreenMovesTheFocusOffItsRoot() {
        assertAKeyLeavesTheRoot(KeyEvent.KEYCODE_DPAD_DOWN);
    }

    private void assertAKeyLeavesTheRoot(int key) {
        View root = dialog.getView();
        String name = KeyEvent.keyCodeToString(key);
        touchMode(root, true);
        assertTrue("touch can't give the screen's root the focus", root.requestFocus() && root.isFocused());
        press(root, key);
        View focused = root.getRootView().findFocus();
        assertNotNull(name + " left nothing focused", focused);
        assertNotSame(name + " kept the focus on the screen's root", root, focused);
        // Back to touch, the root takes the focus again, so the keyboard stays down.
        touchMode(root, true);
        assertTrue("touch can't give the root the focus back", root.requestFocus() && root.isFocused());
        assertCalm("touch after " + name, search(dialog.getView()));
    }

    /**
     * [key] pressed on a hardware keyboard, as ViewRootImpl takes it: a navigation key first takes
     * the window out of touch mode, and one no view takes moves the focus the key's way.
     */
    private static void press(View root, int key) {
        View window = root.getRootView();
        touchMode(root, false);
        ShadowLooper.idleMainLooper();
        KeyEvent down = new KeyEvent(KeyEvent.ACTION_DOWN, key);
        if (!window.dispatchKeyEvent(down)) {
            View focused = window.findFocus();
            if (focused == null) {
                window.restoreDefaultFocus();
            } else {
                int direction = key == KeyEvent.KEYCODE_TAB ? View.FOCUS_FORWARD : View.FOCUS_DOWN;
                View next = focused.focusSearch(direction);
                if (next != null && next != focused) next.requestFocus(direction);
            }
        }
        window.dispatchKeyEvent(KeyEvent.changeAction(down, KeyEvent.ACTION_UP));
        ShadowLooper.idleMainLooper();
    }

    private static void touchMode(View view, boolean value) {
        Object root = ReflectionHelpers.callInstanceMethod(view, "getViewRootImpl");
        assertNotNull("the screen isn't in a window", root);
        ReflectionHelpers.callInstanceMethod(root, "ensureTouchMode",
                ReflectionHelpers.ClassParameter.from(boolean.class, value));
        assertEquals(value, view.isInTouchMode());
    }

    private void assertCalm(String what, EditText search) {
        ShadowLooper.idleMainLooper();
        assertFalse(what + " put the cursor in the search box", search.hasFocus());
        InputMethodManager keyboard = controller.get().getSystemService(InputMethodManager.class);
        assertFalse(what + " raised the keyboard", Shadows.shadowOf(keyboard).isSoftInputVisible());
    }

    private static EditText search(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                EditText found = search(((ViewGroup) view).getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void tapTile(String name) {
        for (View tile : tagged(rowView(GRID_ROW), TILE)) {
            TextView title = tile.findViewById(android.R.id.title);
            if (title == null || !name.contentEquals(title.getText())) continue;
            tile.performClick();
            ShadowLooper.idleMainLooper();
            return;
        }
        fail("no tile " + name);
    }

    private static void touch(View view, float x) {
        long now = SystemClock.uptimeMillis();
        float y = view.getHeight() / 2f;
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        view.dispatchTouchEvent(down);
        view.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
        ShadowLooper.idleMainLooper();
    }

    private View rowView(String key) {
        int at = position(key);
        assertTrue("no visible row " + key, at >= 0);
        return list().getAdapter().getView(at, null, list());
    }

    private static View laidOut(View row) {
        row.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, 780, row.getMeasuredHeight());
        return row;
    }

    private static List<View> tagged(View root, String tag) {
        List<View> found = new ArrayList<>();
        collect(root, tag, found);
        return found;
    }

    private static void collect(View view, String tag, List<View> into) {
        if (tag.equals(view.getTag())) into.add(view);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), tag, into);
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private Preference item(int position) { return (Preference) list().getItemAtPosition(position); }

    private boolean contains(String key) { return position(key) >= 0; }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) if (key.equals(item(i).getKey())) return i;
        return -1;
    }

    private void tap(String key) {
        int at = position(key);
        assertTrue("no visible row " + key, at >= 0);
        View row = list().getAdapter().getView(at, null, list());
        assertTrue(list().performItemClick(row, at, list().getAdapter().getItemId(at)));
        ShadowLooper.idleMainLooper();
    }
}
