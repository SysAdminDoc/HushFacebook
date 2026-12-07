/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.AlertDialog;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.view.View;
import android.view.ViewGroup;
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
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Switches Meta can see (#691): one row on the main page opens a list of every switch with the red
 * "!", each with the page it sits on, and each one turns on or off right there.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class MetaSeesScreenTest {
    /** The row's key. No setting is behind it. */
    private static final String ROW = "action_meta_sees_switches";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PauseForTests.resume();
        ShadowAlertDialog.reset();
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        Settings.VIEW_STORIES_ANONYMOUSLY.resetToDefault();
        PauseForTests.resume();
    }

    @Test
    public void theListHoldsEveryMarkedSwitchOnceWithThePageItSitsOn() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            ListView list = listOf(open(page));
            Set<String> listed = new TreeSet<>();
            for (int i = 0; i < list.getAdapter().getCount(); i++) {
                Preference row = item(list, i);
                assertTrue(row.getKey() + " is listed but isn't a switch", row instanceof SwitchPreference);
                assertTrue(row.getKey() + " is listed twice", listed.add(row.getKey()));
                Preference own = rowWithKey(page, row.getKey());
                assertNotNull(row.getKey() + " is listed but isn't on the page", own);
                assertEquals(row.getKey() + "'s title", String.valueOf(own.getTitle()), String.valueOf(row.getTitle()));
                assertEquals(row.getKey() + " doesn't name its page", String.valueOf(pageOf(page, own).getTitle()),
                        String.valueOf(row.getSummary()));
                assertNotNull(list.getAdapter().getView(i, null, list));
            }
            assertEquals(new TreeSet<>(MetaSees.KEYS), listed);
            assertEquals(MetaSees.KEYS.size(), list.getAdapter().getCount());
            int stories = positionOf(list, Settings.VIEW_STORIES_ANONYMOUSLY.key);
            assertEquals("Stories", String.valueOf(item(list, stories).getSummary()));
        }
    }

    @Test
    public void aSwitchTurnedOnThereIsOnEverywhereAndTheRowFollows() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            assertFalse(Settings.VIEW_STORIES_ANONYMOUSLY.savedValue());
            ListView list = listOf(open(page));
            int position = positionOf(list, Settings.VIEW_STORIES_ANONYMOUSLY.key);
            assertTrue("View stories anonymously isn't listed", position >= 0);
            assertFalse(((SwitchPreference) item(list, position)).isChecked());

            tap(list, position);
            assertTrue(Settings.VIEW_STORIES_ANONYMOUSLY.savedValue());
            assertTrue(((SwitchPreference) item(list, position)).isChecked());
            assertTrue("the page's row stayed off",
                    ((SwitchPreference) rowWithKey(page, Settings.VIEW_STORIES_ANONYMOUSLY.key)).isChecked());

            tap(list, position);
            assertFalse(Settings.VIEW_STORIES_ANONYMOUSLY.savedValue());
            assertFalse("the page's row stayed on",
                    ((SwitchPreference) rowWithKey(page, Settings.VIEW_STORIES_ANONYMOUSLY.key)).isChecked());
        }
    }

    @Test
    public void aBuildWithNoMarkedSwitchHasNoRow() {
        PatchFamily.inBuildForTests = EnumSet.noneOf(PatchFamily.class);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = page(controller);
            for (String key : MetaSees.KEYS) assertNull(key + " is on a page with no patch", rowWithKey(page, key));
            assertNull("a row for a list with nothing in it", rowWithKey(page, ROW));
        }
    }

    private static HushfacebookPreferenceFragment page(ActivityController<Activity> controller) {
        HushfacebookPreferenceFragment page = new HushfacebookPreferenceFragment();
        controller.get().getFragmentManager().beginTransaction().add(android.R.id.content, page).commitNow();
        return page;
    }

    private static void collect(PreferenceGroup group, List<Preference> rows) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference row = group.getPreference(i);
            if (row instanceof PreferenceGroup) collect((PreferenceGroup) row, rows);
            else rows.add(row);
        }
    }

    private static Preference rowWithKey(HushfacebookPreferenceFragment page, String key) {
        List<Preference> rows = new ArrayList<>();
        collect(page.getPreferenceScreen(), rows);
        for (Preference row : rows) if (key.equals(row.getKey())) return row;
        return null;
    }

    /** The section [row] sits in on the main page: the group right under the screen. */
    private static PreferenceGroup pageOf(HushfacebookPreferenceFragment page, Preference row) {
        PreferenceScreen screen = page.getPreferenceScreen();
        PreferenceGroup group = row.getParent();
        while (group != null && group.getParent() != screen) group = group.getParent();
        assertNotNull(row.getKey() + " sits in no section", group);
        return group;
    }

    private static AlertDialog open(HushfacebookPreferenceFragment page) {
        Preference row = rowWithKey(page, ROW);
        assertNotNull("the page has no Switches Meta can see row", row);
        assertEquals("Switches Meta can see", String.valueOf(row.getTitle()));
        ShadowAlertDialog.reset();
        row.getOnPreferenceClickListener().onPreferenceClick(row);
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("the row opened nothing", dialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }

    private static ListView findList(View root) {
        if (root instanceof ListView && ((ListView) root).getAdapter() != null
                && ((ListView) root).getAdapter().getCount() > 0
                && ((ListView) root).getAdapter().getItem(0) instanceof Preference) return (ListView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                ListView found = findList(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ListView listOf(AlertDialog dialog) {
        ListView list = findList(dialog.getWindow().getDecorView());
        assertNotNull("the dialog holds no list of switches", list);
        return list;
    }

    private static Preference item(ListView list, int position) {
        return (Preference) list.getAdapter().getItem(position);
    }

    private static int positionOf(ListView list, String key) {
        for (int i = 0; i < list.getAdapter().getCount(); i++) {
            if (key.equals(item(list, i).getKey())) return i;
        }
        return -1;
    }

    private static void tap(ListView list, int position) {
        list.performItemClick(null, position, 0);
        ShadowLooper.idleMainLooper();
    }
}
