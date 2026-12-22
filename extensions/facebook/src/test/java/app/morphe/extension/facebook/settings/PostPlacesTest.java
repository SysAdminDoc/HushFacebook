/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.app.AlertDialog;
import android.preference.Preference;
import android.view.View;
import android.widget.ListView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * Where a post filter works is one row with a list of places to tick, for the words, link posts and
 * AI posts filters alike (#769). The places keep the settings the switches before them had, so what
 * someone already picked still holds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class PostPlacesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static List<BooleanSetting> filters() {
        return Arrays.asList(Settings.HIDE_POSTS_WITH_WORDS, Settings.HIDE_LINK_POSTS,
                Settings.HIDE_AI_DETECTED_POSTS, Settings.HIDE_AI_LABELLED_POSTS);
    }

    @Before
    public void build() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.POST_WORDS, PatchFamily.AI_DETECTED_POSTS);
        ShadowAlertDialog.reset();
    }

    @After
    public void restore() {
        PatchFamily.inBuildForTests = null;
        for (BooleanSetting filter : filters()) filter.resetToDefault();
        for (PostPlaces list : PostPlaces.values()) {
            for (BooleanSetting place : list.places) place.resetToDefault();
        }
    }

    private static HushfacebookPreferenceFragment open(Activity activity) {
        HushfacebookPreferenceFragment page = new HushfacebookPreferenceFragment();
        activity.getFragmentManager().beginTransaction().add(android.R.id.content, page).commitNow();
        ShadowLooper.idleMainLooper();
        return page;
    }

    private static AlertDialog tap(Preference row) {
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        ShadowLooper.idleMainLooper();
        AlertDialog list = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("the row opened nothing", list);
        // Android ticks a row as it draws it.
        View shown = list.getWindow().getDecorView();
        shown.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2340, View.MeasureSpec.EXACTLY));
        shown.layout(0, 0, 1080, 2340);
        return list;
    }

    private static boolean[] ticks(AlertDialog list) {
        boolean[] ticks = new boolean[list.getListView().getAdapter().getCount()];
        for (int i = 0; i < ticks.length; i++) ticks[i] = list.getListView().isItemChecked(i);
        return ticks;
    }

    private static void press(AlertDialog list, int button) {
        list.getButton(button).performClick();
        ShadowLooper.idleMainLooper();
    }

    private static boolean[] saved(PostPlaces list) {
        boolean[] saved = new boolean[list.places.size()];
        for (int i = 0; i < saved.length; i++) saved[i] = list.places.get(i).savedValue();
        return saved;
    }

    /**
     * The AI switches worked in the News feed alone, so that's the one place that starts ticked. The
     * words and link places start as their switches did, with search results off (#458).
     */
    @Test
    public void eachListStartsWhereItsFilterAlreadyWorked() {
        assertArrayEquals(new boolean[]{true, false, false, false, false}, defaults(PostPlaces.AI));
        assertArrayEquals(new boolean[]{true, true, true, true, false}, defaults(PostPlaces.WORDS));
        assertArrayEquals(new boolean[]{true, true, true, true, false}, defaults(PostPlaces.LINKS));
    }

    private static boolean[] defaults(PostPlaces list) {
        boolean[] defaults = new boolean[list.places.size()];
        for (int i = 0; i < defaults.length; i++) defaults[i] = list.places.get(i).defaultValue;
        return defaults;
    }

    /** One tap opens the places, and Save keeps every tick at once and says so on the row. */
    @Test
    public void theAiListSavesItsTicksTogether() {
        Settings.HIDE_AI_DETECTED_POSTS.save(true);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = open(controller.get());
            Preference row = page.findPreference(PostPlaces.AI.rowKey);
            assertEquals("Where AI posts are hidden", String.valueOf(row.getTitle()));
            assertTrue(row.isEnabled());
            assertTrue(row.getSummary().toString(), row.getSummary().toString().startsWith("Hides them in: News feed. "));

            AlertDialog list = tap(row);
            String[] names = new String[list.getListView().getAdapter().getCount()];
            for (int i = 0; i < names.length; i++) names[i] = String.valueOf(list.getListView().getAdapter().getItem(i));
            assertArrayEquals(new String[]{"News feed", "Reels and Watch", "Groups", "Profiles and Pages",
                    "Search results"}, names);
            assertArrayEquals(new boolean[]{true, false, false, false, false}, ticks(list));
            for (int place : new int[]{1, 2, 3}) Shadows.shadowOf(list).clickOnItem(place);
            assertFalse("a tick saved before Save", Settings.AI_POSTS_IN_GROUPS.savedValue());
            press(list, AlertDialog.BUTTON_POSITIVE);

            assertFalse(list.isShowing());
            assertArrayEquals(new boolean[]{true, true, true, true, false}, saved(PostPlaces.AI));
            assertTrue("the reels row on its own page didn't follow",
                    ((android.preference.SwitchPreference) page.findPreference(Settings.HIDE_AI_DETECTED_REELS.key)).isChecked());
            String summary = row.getSummary().toString();
            for (String name : new String[]{"News feed", "Reels and Watch", "Groups", "Profiles and Pages"}) {
                assertTrue(summary, summary.contains(name));
            }
            assertFalse(summary, summary.contains("Search results"));
        }
    }

    /** Cancel keeps what was saved, and a list with nothing ticked says that nothing is hidden. */
    @Test
    public void cancelKeepsThePlacesAndNoPlaceSaysSo() {
        Settings.HIDE_POSTS_WITH_WORDS.save(true);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Preference row = open(controller.get()).findPreference(PostPlaces.WORDS.rowKey);
            AlertDialog list = tap(row);
            Shadows.shadowOf(list).clickOnItem(0);
            press(list, AlertDialog.BUTTON_NEGATIVE);
            assertArrayEquals(new boolean[]{true, true, true, true, false}, saved(PostPlaces.WORDS));

            AlertDialog again = tap(row);
            assertArrayEquals(new boolean[]{true, true, true, true, false}, ticks(again));
            for (int place = 0; place < 4; place++) Shadows.shadowOf(again).clickOnItem(place);
            press(again, AlertDialog.BUTTON_POSITIVE);
            assertArrayEquals(new boolean[5], saved(PostPlaces.WORDS));
            assertTrue(row.getSummary().toString(),
                    row.getSummary().toString().startsWith("No place picked, so nothing is hidden. "));
            assertArrayEquals("the link posts list moved too", new boolean[]{true, true, true, true, false},
                    saved(PostPlaces.LINKS));
        }
    }

    /** While its filter is off a row is greyed out and names the switch. Either AI switch is enough. */
    @Test
    public void eachRowWaitsForItsFilter() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = open(controller.get());
            for (PostPlaces list : PostPlaces.values()) {
                Preference row = page.findPreference(list.rowKey);
                assertFalse(list + " is on with its filter off", row.isEnabled());
                assertTrue(row.getSummary().toString(), row.getSummary().toString().contains("Turn on "));
            }
            Settings.HIDE_AI_LABELLED_POSTS.save(true);
            Settings.HIDE_LINK_POSTS.save(true);
            page.refreshSwitches();
            assertTrue(page.findPreference(PostPlaces.AI.rowKey).isEnabled());
            assertTrue(page.findPreference(PostPlaces.LINKS.rowKey).isEnabled());
            assertFalse(page.findPreference(PostPlaces.WORDS.rowKey).isEnabled());
            assertFalse(page.findPreference(PostPlaces.LINKS.rowKey).getSummary().toString().contains("Turn on "));
        }
    }

    /**
     * The places have no row each any more. Search still finds the list by a switch's old name, and
     * a link to one opens the list's row. The AI list's Reels place keeps its own row under Reels.
     */
    @Test
    public void theOldSwitchesLeadToTheirList() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = open(controller.get());
            for (PostPlaces list : PostPlaces.values()) {
                Preference row = page.findPreference(list.rowKey);
                assertNotNull(list.rowKey, row);
                for (BooleanSetting place : list.places) {
                    assertTrue(place.key, Arrays.asList(SettingsRows.aliases(row)).contains(SwitchLabels.title(place)));
                    if (place == Settings.HIDE_AI_DETECTED_REELS) {
                        assertNotNull(page.findPreference(place.key));
                        assertNull(PostPlaces.forKey(place.key));
                    } else {
                        assertNull(place.key + " kept a row of its own", page.findPreference(place.key));
                        assertEquals(list, PostPlaces.forKey(place.key));
                    }
                }
            }
            assertNull(PostPlaces.forKey(Settings.HIDE_LINK_POSTS.key));
        }
    }

    /** Reset to defaults on News feed puts each list's places back, which have no rows of their own. */
    @Test
    public void resetToDefaultsPutsThePlacesBack() {
        Settings.HIDE_LINK_POSTS.save(true);
        Settings.LINK_POSTS_ON_FEED.save(false);
        Settings.LINK_POSTS_IN_SEARCH.save(true);
        Settings.POST_WORDS_IN_GROUPS.save(false);
        Settings.AI_POSTS_ON_TIMELINES.save(true);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            SettingsDialog dialog = SettingsL10nTest.show(controller.get());
            HushfacebookPreferenceFragment page = SettingsL10nTest.pageOf(dialog);
            page.navigation.navigate("News feed");
            ShadowLooper.idleMainLooper();
            tapKey(dialog.getView().findViewById(android.R.id.list), SettingsNavigation.RESET);
            for (PostPlaces list : PostPlaces.values()) {
                assertArrayEquals(list.rowKey, defaults(list), saved(list));
                assertEquals(list.summary(), String.valueOf(page.findPreference(list.rowKey).getSummary()));
            }
        }
    }

    private static void tapKey(ListView list, String key) {
        for (int at = 0; at < list.getCount(); at++) {
            if (!key.equals(((Preference) list.getItemAtPosition(at)).getKey())) continue;
            View row = list.getAdapter().getView(at, null, list);
            assertTrue(list.performItemClick(row, at, list.getAdapter().getItemId(at)));
            ShadowLooper.idleMainLooper();
            return;
        }
        fail("no row " + key);
    }

    /** With one of the two patches in, only its own lists are on the page. */
    @Test
    public void aBuildShowsOnlyTheListsOfItsPatches() {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.AI_DETECTED_POSTS);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = open(controller.get());
            assertNotNull(page.findPreference(PostPlaces.AI.rowKey));
            assertNull(page.findPreference(PostPlaces.WORDS.rowKey));
            assertNull(page.findPreference(PostPlaces.LINKS.rowKey));
        }
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.POST_WORDS);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            HushfacebookPreferenceFragment page = open(controller.get());
            assertNull(page.findPreference(PostPlaces.AI.rowKey));
            assertNotNull(page.findPreference(PostPlaces.WORDS.rowKey));
            assertNotNull(page.findPreference(PostPlaces.LINKS.rowKey));
        }
    }
}
