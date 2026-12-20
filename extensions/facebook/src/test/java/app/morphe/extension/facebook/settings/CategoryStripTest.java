/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.preference.Preference;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;

/**
 * The home page's groups and the chips over its sections: every section in one group, a group's
 * chip showing that group alone, a section's chip opening it in place of the open one, and the
 * copy of the chips that stays over the list once the row has scrolled off.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class CategoryStripTest {
    static final String STRIP = "hushfacebook_category_strip";
    private static final String CHIP = "hushfacebook_category_chip";
    private static final String PINNED = "hushfacebook_category_strip_pinned";
    private static final String LABEL = "hushfacebook_category_group_";
    private static final List<String> GROUPS = Arrays.asList("Privacy", "Content", "Media and storage", "Look", "App");

    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PauseForTests.resume();
        // The main page's chips belong to sections opening in place; with own pages they move to a section's page.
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

    @Test public void everySectionIsInExactlyOneGroupAndEachGroupIsNamedOverItsFirstSection() {
        List<String> all = sectionKeys();
        assertEquals(21, all.size());
        List<String> names = new ArrayList<>(GROUPS);
        names.add(0, "All");
        assertEquals(names, chipNames(stripView()));
        assertEquals("All", selected(stripView()));
        for (int group = 0; group < GROUPS.size(); group++) {
            int at = position(LABEL + group);
            assertTrue("no name over group " + group, at >= 0);
            assertEquals(GROUPS.get(group), String.valueOf(item(at).getTitle()));
            assertTrue("group " + group + "'s name isn't over a section", item(at + 1).getKey().startsWith("section_"));
        }
        // The chips sit over the sections, and Report a problem starts the rows that end the page.
        // Switches that are on leads Pause, backup and diagnostics instead.
        assertEquals(LABEL + 0, item(position(STRIP) + 1).getKey());
        assertTrue(position(SettingsNavigation.REPORT) > position("section_About"));
        assertEquals(-1, position(FavoriteSwitchesScreen.ROW));

        Map<String, String> owner = new HashMap<>();
        for (String group : GROUPS) {
            tapChip(group);
            assertEquals(group, selected(stripView()));
            List<String> shown = sectionKeys();
            assertFalse(group + " shows no section", shown.isEmpty());
            for (String key : shown) assertNull(key + " is in two groups", owner.put(key, group));
            for (int each = 0; each < GROUPS.size(); each++) {
                assertFalse("a picked group still shows the groups' names", contains(LABEL + each));
            }
            // The rows that end the page close the last group, and only that one.
            assertEquals(group, group.equals("App"), contains(HushfacebookPages.SUPPORT));
        }
        assertEquals(new HashSet<>(all), owner.keySet());

        tapChip("Media and storage");
        assertEquals(Arrays.asList("section_Playback", "section_Downloads"), sectionKeys());
        tapChip("All");
        assertEquals(all, sectionKeys());
        assertTrue(contains(HushfacebookPages.SUPPORT));
    }

    @Test public void categoryButtonsHaveNamesEvenWhenTheLabelScrollsOutOfView() {
        checkButtonNames();
        tap("section_Stories");
        checkButtonNames();
    }

    private void checkButtonNames() {
        List<View> buttons = chips(stripView());
        assertFalse(buttons.isEmpty());
        for (View chip : buttons) {
            TextView label = chip.findViewById(CategoryStrip.NAME_ID);
            CharSequence expected = label.getContentDescription();
            if (expected == null) expected = label.getText();
            assertEquals(expected.toString(),
                    String.valueOf(chip.createAccessibilityNodeInfo().getContentDescription()));
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO, label.getImportantForAccessibility());
        }
    }

    @Test public void anOpenSectionsChipsSwapItForAnother() {
        tap("section_Stories");
        View strip = stripView();
        assertEquals(21, chipNames(strip).size());
        assertEquals("Stories", selected(strip));

        tapChip("Downloads");
        assertTrue(page.navigation.isExpanded("Downloads"));
        assertFalse(page.navigation.isExpanded("Stories"));
        assertEquals("Downloads", selected(stripView()));
        EditText search = findSearch(dialog.getView());
        assertFalse("a chip put the cursor in the search box", search.hasFocus());

        // Folded again, the chips are the groups. A section's chip outside the picked group shows its group.
        page.navigation.navigate("");
        assertEquals("All", selected(stripView()));
        tapChip("Content");
        tap("section_Stories");
        tapChip("Privacy");
        assertTrue(page.navigation.isExpanded("Privacy"));
        assertTrue(contains("section_Privacy"));
        assertFalse(contains("section_Stories"));
        page.navigation.navigate("");
        assertEquals("Privacy", selected(stripView()));
    }

    @Test public void theChipsCopyStaysOverTheListOnceTheStripScrollsOff() {
        layout(dialog.getView(), 1200);
        View pinned = tagged(dialog.getView(), PINNED);
        assertNotNull("no copy of the chips over the list", pinned);
        assertEquals("the copy shows with the chips in sight", View.INVISIBLE, pinned.getVisibility());

        tap("section_News feed");
        layout(dialog.getView(), 1200);
        list().setSelectionFromTop(position("section_News feed") + 6, 0);
        layout(dialog.getView(), 1200);
        assertTrue(list().getFirstVisiblePosition() > position(STRIP));
        assertEquals("the copy didn't come with the strip off the top", View.VISIBLE, pinned.getVisibility());
        assertEquals("News feed", selected(pinned));

        // Scrolled back, the way a finger does. Outside touch mode a selection skips the strip, which
        // isn't selectable, and would leave it just off the top.
        for (int step = 0; step < 50 && list().canScrollList(-1); step++) list().scrollListBy(-1000);
        layout(dialog.getView(), 1200);
        assertEquals(0, list().getFirstVisiblePosition());
        assertEquals(View.INVISIBLE, pinned.getVisibility());

        // A jump leaves the copy room, so the section it went to isn't under it.
        page.navigation.navigate("About");
        layout(dialog.getView(), 1200);
        assertEquals(View.VISIBLE, pinned.getVisibility());
        View about = list().getChildAt(position("section_About") - list().getFirstVisiblePosition());
        assertNotNull(about);
        assertTrue("About's row is under the chips", about.getTop() >= pinned.getBottom());
    }

    @Test public void theListViewAndSearchShowNoChips() {
        page.navigation.showAsList(true);
        try {
            assertFalse(contains(STRIP));
            for (int group = 0; group < GROUPS.size(); group++) assertFalse(contains(LABEL + group));
        } finally {
            page.navigation.showAsList(false);
        }
        assertTrue(contains(STRIP));
        EditText search = findSearch(dialog.getView());
        search.setText("download");
        ShadowLooper.idleMainLooper();
        assertFalse(contains(STRIP));
        assertFalse(contains(LABEL + 0));
        search.setText("");
        ShadowLooper.idleMainLooper();
        assertTrue(contains(STRIP));
    }

    /** Opening the screen or a section never puts the cursor in the search box and raises the keyboard. */
    @Test public void openingTheScreenOrASectionLeavesTheSearchBoxAlone() {
        EditText search = findSearch(dialog.getView());
        assertFalse("the opened screen put the cursor in the search box", search.hasFocus());
        tap("section_News feed");
        assertFalse("an opened section put the cursor in the search box", search.hasFocus());
        page.navigation.navigate("Downloads");
        assertFalse("a jump put the cursor in the search box", search.hasFocus());
    }

    private View stripView() {
        int at = position(STRIP);
        assertTrue("no chips over the sections", at >= 0);
        return list().getAdapter().getView(at, null, list());
    }

    private static List<String> chipNames(View root) {
        List<String> names = new ArrayList<>();
        for (View chip : chips(root)) names.add(name(chip));
        return names;
    }

    private static String selected(View root) {
        for (View chip : chips(root)) if (chip.isSelected()) return name(chip);
        return null;
    }

    private void tapChip(String name) {
        for (View chip : chips(stripView())) {
            if (!name.equals(name(chip))) continue;
            chip.performClick();
            ShadowLooper.idleMainLooper();
            return;
        }
        fail("no chip " + name + " in " + chipNames(stripView()));
    }

    private static List<View> chips(View root) {
        List<View> found = new ArrayList<>();
        collect(root, CHIP, found);
        return found;
    }

    private static void collect(View view, String tag, List<View> into) {
        if (tag.equals(view.getTag())) into.add(view);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), tag, into);
    }

    private static View tagged(View root, String tag) {
        List<View> found = new ArrayList<>();
        collect(root, tag, found);
        return found.isEmpty() ? null : found.get(0);
    }

    private static String name(View chip) {
        if (chip instanceof TextView) return String.valueOf(((TextView) chip).getText());
        if (chip instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) chip;
            for (int i = 0; i < group.getChildCount(); i++) {
                String found = name(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private List<String> sectionKeys() {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) {
            String key = item(i).getKey();
            if (key != null && key.startsWith("section_")) keys.add(key);
        }
        return keys;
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

    private static void layout(View root, int height) {
        for (int pass = 0; pass < 2; pass++) {
            root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, 780, height);
            ShadowLooper.idleMainLooper();
        }
    }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findSearch(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
