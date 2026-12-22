/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The Hushfacebook row in the Menu's Settings and privacy group: added once after Facebook's rows,
 * looking like the first of them, known by its id; a tap on it opens the settings and a tap on any
 * other row is Facebook's; it stays while paused, like the settings entry's other ways in.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MenuSettingsRowTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A stand-in for Facebook's row item, with the two helpers the patch adds to it. */
    public static final class Row {
        final CharSequence title;
        final int icon;
        final String address;
        final long id;

        Row(CharSequence title, int icon, String address, long id) {
            this.title = title;
            this.icon = icon;
            this.address = address;
            this.id = id;
        }

        public static Object hushfacebookRow(Object template, CharSequence title, long id) {
            return new Row(title, ((Row) template).icon, null, id);
        }

        public static long hushfacebookRowId(Object row) {
            return ((Row) row).id;
        }
    }

    /** A row item from a build the patch didn't reach: no helpers. */
    public static final class Unpatched {
    }

    private final Row settings = new Row("Settings", 17, "fb://settings", 1_188_298_679_798_386L);
    private final Row language = new Row("Language", 23, "fb://language", 239_655_269_434_058L);

    @Before
    public void startClean() {
        MenuSettingsRow.forget();
        HookStatus.clear();
        ShadowToast.reset();
    }

    @After
    public void restore() {
        Settings.SAVED_SHORTCUT.resetToDefault();
        Settings.SETTINGS_SHORTCUT.resetToDefault();
        Settings.SETTINGS_LOGO_PRESS.resetToDefault();
        Settings.SETTINGS_MENU_ROW.resetToDefault();
        PauseForTests.resume();
        MenuSettingsRow.forget();
        HookStatus.clear();
    }

    /** PausedHooksTest's probe: a list from Facebook comes back with the Hushfacebook row in it. */
    public static boolean aListGetsTheRow() {
        MenuSettingsRow.forget();
        for (Object row : MenuSettingsRow.withRow(Collections.singletonList(new Row("Settings", 17, null, 1L)))) {
            if (((Row) row).id == MenuSettingsRow.ROW_ID) return true;
        }
        return false;
    }

    private static boolean hasOurRow(List<?> rows) {
        for (Object row : rows) {
            if (((Row) row).id == MenuSettingsRow.ROW_ID) return true;
        }
        return false;
    }

    /** Switched off, the row isn't added. Facebook's rows come back as they were (#146). */
    @Test
    public void withTheSwitchOffTheRowIsNotAdded() {
        Settings.SETTINGS_MENU_ROW.save(false);
        List<Object> facebooks = Arrays.asList(settings, language);
        List<?> rows = MenuSettingsRow.withRow(facebooks);
        assertSame(facebooks, rows);
        assertFalse(hasOurRow(rows));
    }

    /** A list Facebook hands back with the row still in it, once the switch is off, loses the row. */
    @Test
    public void withTheSwitchOffTheRowLeavesAListThatHasIt() {
        List<?> withRow = MenuSettingsRow.withRow(Arrays.asList(settings, language));
        assertTrue(hasOurRow(withRow));
        Settings.SETTINGS_MENU_ROW.save(false);
        List<?> rows = MenuSettingsRow.withRow(withRow);
        assertFalse(hasOurRow(rows));
        assertEquals(2, rows.size());
        assertSame(settings, rows.get(0));
        Settings.SETTINGS_MENU_ROW.save(true);
        assertTrue("on again didn't bring the row back", hasOurRow(MenuSettingsRow.withRow(rows)));
    }

    /** The Saved row doesn't depend on the settings row's switch. */
    @Test
    public void withTheSwitchOffTheSavedRowStillComes() {
        addSavedRoute(RuntimeEnvironment.getApplication());
        Settings.SAVED_SHORTCUT.save(true);
        Settings.SETTINGS_MENU_ROW.save(false);
        List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
        assertEquals(3, rows.size());
        assertEquals(MenuSettingsRow.SAVED_ROW_ID, ((Row) rows.get(2)).id);
        assertFalse(hasOurRow(rows));
    }

    /** Every way in stored off, as a backup could leave it: the row still goes in. */
    @Test
    public void withEveryWayInStoredOffTheRowStillGoesIn() {
        Settings.SETTINGS_SHORTCUT.save(false);
        Settings.SETTINGS_LOGO_PRESS.save(false);
        Settings.SETTINGS_MENU_ROW.save(false);
        assertTrue("no way in was left", hasOurRow(MenuSettingsRow.withRow(Arrays.asList(settings, language))));
    }

    /** The row keeps its switch while paused: off stays off, on stays on. */
    @Test
    public void aPauseLeavesTheRowAsItsSwitchSays() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("a pause took the row out", aListGetsTheRow());
        Settings.SETTINGS_MENU_ROW.save(false);
        assertFalse("a pause brought a switched-off row back", aListGetsTheRow());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.MENU_SETTINGS_ROW + ":")) return line;
        }
        return null;
    }

    @Test
    public void theRowComesOnceAfterFacebooksRowsWithTheFirstRowsIcon() {
        List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
        assertEquals(3, rows.size());
        assertSame(settings, rows.get(0));
        assertSame(language, rows.get(1));
        Row ours = (Row) rows.get(2);
        assertEquals("Hushfacebook settings", ours.title.toString());
        assertEquals(MenuSettingsRow.ROW_ID, ours.id);
        assertEquals("the row has the first row's icon", 17, ours.icon);
        assertNull("the row has an address Facebook would open", ours.address);
        // Facebook hands the same list back on the next pass, or the one with the row in it.
        assertEquals(3, MenuSettingsRow.withRow(rows).size());
        assertSame(rows, MenuSettingsRow.withRow(rows));
    }

    /** The row's id is its own: negative, where every id of Facebook's is a positive object id. */
    @Test
    public void theRowIsKnownByAnIdFacebookNeverUses() {
        assertTrue(MenuSettingsRow.ROW_ID < 0);
        assertTrue(MenuSettingsRow.isRow(MenuSettingsRow.ROW_ID));
        assertFalse(MenuSettingsRow.isRow(settings.id));
        assertFalse(MenuSettingsRow.isRow(0));
    }

    @Test
    public void anEmptyGroupStaysEmptyAndNothingIsNeverNull() {
        List<Object> empty = Collections.emptyList();
        assertSame(empty, MenuSettingsRow.withRow(empty));
        assertNotNull("the builder's ImmutableList.copyOf would throw on null", MenuSettingsRow.withRow(null));
        assertTrue(MenuSettingsRow.withRow(null).isEmpty());
    }

    /** Rows the patch didn't give its helpers are left as they are, and the report says so. */
    @Test
    public void rowsWithoutTheHelpersAreLeftAndReported() {
        List<Object> rows = Collections.singletonList(new Unpatched());
        assertSame(rows, MenuSettingsRow.withRow(rows));
        List<String> missing = HookStatus.missing(FamilyNames.MENU_SETTINGS_ROW);
        assertEquals(missing.toString(), 1, missing.size());
        assertTrue(missing.get(0), missing.get(0).contains(Unpatched.class.getName() + "#hushfacebookRow"));
    }

    /** Until Hushfacebook has a context, the Menu builds without the row, and the next pass adds it. */
    @Test
    public void beforeTheContextTheListIsFacebooks() {
        List<Row> rows = Arrays.asList(settings, language);
        Object[] seen = new Object[1];
        SettingsContextRule.withoutContext(() -> seen[0] = MenuSettingsRow.withRow(rows));
        assertSame(rows, seen[0]);
        assertEquals(3, MenuSettingsRow.withRow(rows).size());
    }

    /** Pause doesn't reach the row: the settings screen is where a pause is lifted. */
    @Test
    public void pausedTheRowStays() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        PauseForTests.pause(HushfacebookPause.Reason.CRASH_LOOP);
        assertEquals(3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
    }

    @Test
    public void aTapOnTheRowOpensTheSettings() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            View row = new View(activity);
            assertTrue(MenuSettingsRow.onTap(row, MenuSettingsRow.ROW_ID));
            ShadowLooper.idleMainLooper();
            assertNotNull("the settings didn't open", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    /** A tap on any of Facebook's rows is Facebook's, and costs nothing here. */
    @Test
    public void aTapOnAnyOtherRowIsFacebooks() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertFalse(MenuSettingsRow.onTap(new View(activity), settings.id));
            assertFalse(MenuSettingsRow.onTap(null, 0));
            ShadowLooper.idleMainLooper();
            assertNull(activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
        }
        assertNull("another row's tap was counted", statusLine());
    }

    /** With nowhere to open over, the row still answers the tap and says where the settings are. */
    @Test
    public void aTapWithNoScreenBehindItSaysWhereTheSettingsAre() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Can't open here. Long-press the Facebook logo instead.",
                ShadowToast.getTextOfLatestToast());
    }

    /** Facebook's public Saved route, taken by an activity of the app's own package. */
    private static void addSavedRoute(Context context) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(Intent.ACTION_VIEW, Uri.parse("fb://saved")).setPackage(context.getPackageName()), info);
    }

    @Test
    public void withTheSavedShortcutOnASavedRowComesBeforeTheSettingsRow() {
        addSavedRoute(RuntimeEnvironment.getApplication());
        Settings.SAVED_SHORTCUT.save(true);
        List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
        assertEquals(4, rows.size());
        assertSame(settings, rows.get(0));
        assertSame(language, rows.get(1));
        Row saved = (Row) rows.get(2);
        assertEquals("Saved", saved.title.toString());
        assertEquals(MenuSettingsRow.SAVED_ROW_ID, saved.id);
        assertEquals("the row has the first row's icon", 17, saved.icon);
        assertNull("the row has an address Facebook would open", saved.address);
        assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(3)).id);
        assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));
    }

    /** Its id is negative like the settings row's, so the loggers skip it and Facebook never matches it. */
    @Test
    public void theSavedRowIsKnownByAnIdFacebookNeverUses() {
        assertTrue(MenuSettingsRow.SAVED_ROW_ID < 0);
        assertTrue(MenuSettingsRow.SAVED_ROW_ID != MenuSettingsRow.ROW_ID);
        assertTrue(MenuSettingsRow.isRow(MenuSettingsRow.SAVED_ROW_ID));
    }

    /** No row without the switch, without a Saved route in this build, or while paused. */
    @Test
    public void theSavedRowNeedsTheSwitchTheRouteAndNoPause() {
        Settings.SAVED_SHORTCUT.save(true);
        assertEquals("no Saved route", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        addSavedRoute(RuntimeEnvironment.getApplication());
        Settings.SAVED_SHORTCUT.save(false);
        assertEquals("switch off", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        Settings.SAVED_SHORTCUT.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        PauseForTests.resume();
        assertEquals(4, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
    }

    @Test
    public void aTapOnTheSavedRowOpensSavedInsideTheTask() {
        addSavedRoute(RuntimeEnvironment.getApplication());
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.SAVED_ROW_ID));
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull("Saved didn't open", started);
            assertEquals(Uri.parse("fb://saved"), started.getData());
            assertEquals(activity.getPackageName(), started.getComponent().getPackageName());
            assertEquals("Saved opened in a new task", 0, started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            ShadowLooper.idleMainLooper();
            assertNull("the settings opened instead", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    @Test
    public void aSavedTapWithNoRouteSaysSoAndStaysOurs() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.SAVED_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Saved isn't available in this build.", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void theReportCountsTheListAndTheTap() {
        MenuSettingsRow.withRow(Arrays.asList(settings, language));
        MenuSettingsRow.onTap(null, MenuSettingsRow.ROW_ID);
        MenuSettingsRow.onTap(null, settings.id);
        assertEquals(FamilyNames.MENU_SETTINGS_ROW + ": invoked 2, 2 found, 0 missing", statusLine());
        assertEquals("Hushfacebook in the Menu", FamilyNames.MENU_SETTINGS_ROW);
    }

    /** Facebook's Activity log route to the videos you've watched, taken by an activity of the app's own package. */
    private static void addWatchHistoryRoute(Context context) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_VIEW,
                Uri.parse("fb://activitylog?category_key=VIDEOWATCH")).setPackage(context.getPackageName()), info);
    }

    @Test
    public void withBothShortcutsOnWatchHistoryComesAfterSavedAndBeforeTheSettingsRow() {
        addSavedRoute(RuntimeEnvironment.getApplication());
        addWatchHistoryRoute(RuntimeEnvironment.getApplication());
        Settings.SAVED_SHORTCUT.save(true);
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        try {
            List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(5, rows.size());
            assertEquals(MenuSettingsRow.SAVED_ROW_ID, ((Row) rows.get(2)).id);
            Row watched = (Row) rows.get(3);
            assertEquals("Watch history", watched.title.toString());
            assertEquals(MenuSettingsRow.WATCH_HISTORY_ROW_ID, watched.id);
            assertEquals("the row has the first row's icon", 17, watched.icon);
            assertNull("the row has an address Facebook would open", watched.address);
            assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(4)).id);
            assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));

            Settings.SAVED_SHORTCUT.save(false);
            List<?> alone = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(4, alone.size());
            assertEquals(MenuSettingsRow.WATCH_HISTORY_ROW_ID, ((Row) alone.get(2)).id);
        } finally {
            Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void theWatchHistoryRowIsKnownByAnIdFacebookNeverUses() {
        assertTrue(MenuSettingsRow.WATCH_HISTORY_ROW_ID < 0);
        assertTrue(MenuSettingsRow.WATCH_HISTORY_ROW_ID != MenuSettingsRow.ROW_ID);
        assertTrue(MenuSettingsRow.WATCH_HISTORY_ROW_ID != MenuSettingsRow.SAVED_ROW_ID);
        assertTrue(MenuSettingsRow.isRow(MenuSettingsRow.WATCH_HISTORY_ROW_ID));
    }

    @Test
    public void theWatchHistoryRowNeedsTheSwitchTheRouteAndNoPause() {
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        try {
            assertEquals("no route", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            addWatchHistoryRoute(RuntimeEnvironment.getApplication());
            Settings.WATCH_HISTORY_SHORTCUT.save(false);
            assertEquals("switch off", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            Settings.WATCH_HISTORY_SHORTCUT.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            PauseForTests.resume();
            assertEquals(4, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void aTapOnTheWatchHistoryRowOpensTheVideosYouWatchedInsideTheTask() {
        addWatchHistoryRoute(RuntimeEnvironment.getApplication());
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.WATCH_HISTORY_ROW_ID));
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull("Watch history didn't open", started);
            assertEquals(Uri.parse("fb://activitylog?category_key=VIDEOWATCH"), started.getData());
            assertEquals(activity.getPackageName(), started.getComponent().getPackageName());
            assertEquals("Watch history opened in a new task", 0, started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            ShadowLooper.idleMainLooper();
            assertNull("the settings opened instead", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    @Test
    public void aWatchHistoryTapWithNoRouteSaysSoAndStaysOurs() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.WATCH_HISTORY_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Watch history isn't available in this build.", ShadowToast.getTextOfLatestToast());
    }

    /** The web's Free Stuff category link, taken by an activity of the app's own package (Discussion #52). */
    private static void addFreeStuffRoute(Context context) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.facebook.com/marketplace/category/free")).setPackage(context.getPackageName()), info);
    }

    @Test
    public void theFreeStuffRowComesAfterWatchHistoryAndBeforeTheSettingsRow() {
        addWatchHistoryRoute(RuntimeEnvironment.getApplication());
        addFreeStuffRoute(RuntimeEnvironment.getApplication());
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        Settings.FREE_STUFF_SHORTCUT.save(true);
        try {
            List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(5, rows.size());
            assertEquals(MenuSettingsRow.WATCH_HISTORY_ROW_ID, ((Row) rows.get(2)).id);
            Row free = (Row) rows.get(3);
            assertEquals("Free stuff", free.title.toString());
            assertEquals(MenuSettingsRow.FREE_STUFF_ROW_ID, free.id);
            assertEquals("the row has the first row's icon", 17, free.icon);
            assertNull("the row has an address Facebook would open", free.address);
            assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(4)).id);
            assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));

            Settings.FREE_STUFF_SHORTCUT.save(false);
            assertEquals(4, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            Settings.FREE_STUFF_SHORTCUT.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, only the settings row stays", 3,
                    MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
            Settings.FREE_STUFF_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void theFreeStuffRowIsKnownByAnIdFacebookNeverUses() {
        assertTrue(MenuSettingsRow.FREE_STUFF_ROW_ID < 0);
        assertTrue(MenuSettingsRow.FREE_STUFF_ROW_ID != MenuSettingsRow.ROW_ID);
        assertTrue(MenuSettingsRow.FREE_STUFF_ROW_ID != MenuSettingsRow.SAVED_ROW_ID);
        assertTrue(MenuSettingsRow.FREE_STUFF_ROW_ID != MenuSettingsRow.WATCH_HISTORY_ROW_ID);
        assertTrue(MenuSettingsRow.isRow(MenuSettingsRow.FREE_STUFF_ROW_ID));
    }

    @Test
    public void aTapOnTheFreeStuffRowOpensMarketplacesFreeListingsInsideTheTask() {
        addFreeStuffRoute(RuntimeEnvironment.getApplication());
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.FREE_STUFF_ROW_ID));
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull("Free stuff didn't open", started);
            assertEquals(Uri.parse("https://www.facebook.com/marketplace/category/free"), started.getData());
            assertEquals("the link went to the browser", activity.getPackageName(), started.getComponent().getPackageName());
            assertEquals("Free stuff opened in a new task", 0, started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            ShadowLooper.idleMainLooper();
            assertNull("the settings opened instead", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    @Test
    public void aFreeStuffTapWithNoRouteSaysSoAndStaysOurs() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.FREE_STUFF_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Free stuff isn't available in this build.", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void theRecentlyWatchedRowComesAfterWatchHistoryWhileItsSwitchIsOn() {
        PatchFamilyForTests.carry(PatchFamily.RESUME_LONG_VIDEOS);
        addWatchHistoryRoute(RuntimeEnvironment.getApplication());
        addFreeStuffRoute(RuntimeEnvironment.getApplication());
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        Settings.FREE_STUFF_SHORTCUT.save(true);
        try {
            assertEquals("it starts off", 5, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            Settings.RECENTLY_WATCHED_MENU_ROW.save(true);
            List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(6, rows.size());
            assertEquals(MenuSettingsRow.WATCH_HISTORY_ROW_ID, ((Row) rows.get(2)).id);
            Row recent = (Row) rows.get(3);
            assertEquals("Recently watched", recent.title.toString());
            assertEquals(MenuSettingsRow.RECENTLY_WATCHED_ROW_ID, recent.id);
            assertEquals("the row has the first row's icon", 17, recent.icon);
            assertNull("the row has an address Facebook would open", recent.address);
            assertEquals(MenuSettingsRow.FREE_STUFF_ROW_ID, ((Row) rows.get(4)).id);
            assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(5)).id);
            assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));

            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, only the settings row stays", 3,
                    MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            PauseForTests.resume();
            PatchFamilyForTests.carry();
            assertEquals("Resume long videos isn't in the build", 5,
                    MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            PatchFamilyForTests.reset();
            Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
            Settings.FREE_STUFF_SHORTCUT.resetToDefault();
            Settings.RECENTLY_WATCHED_MENU_ROW.resetToDefault();
        }
    }

    @Test
    public void theRecentlyWatchedRowIsKnownByAnIdFacebookNeverUses() {
        long id = MenuSettingsRow.RECENTLY_WATCHED_ROW_ID;
        assertTrue(id < 0);
        for (long other : new long[] {MenuSettingsRow.ROW_ID, MenuSettingsRow.SAVED_ROW_ID,
                MenuSettingsRow.WATCH_HISTORY_ROW_ID, MenuSettingsRow.FREE_STUFF_ROW_ID}) {
            assertTrue(id != other);
        }
        assertTrue(MenuSettingsRow.isRow(id));
    }

    @Test
    public void aTapOnTheRecentlyWatchedRowShowsTheListOverTheMenu() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            ShadowAlertDialog.reset();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.RECENTLY_WATCHED_ROW_ID));
            AlertDialog list = ShadowAlertDialog.getLatestAlertDialog();
            assertNotNull("the list didn't show", list);
            assertTrue(list.isShowing());
            assertEquals("Recently watched", String.valueOf(shadowOf(list).getTitle()));
            ShadowLooper.idleMainLooper();
            assertNull("the settings opened instead", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    @Test
    public void aRecentlyWatchedTapWithNoScreenSaysSoAndStaysOurs() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.RECENTLY_WATCHED_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Recently watched can't open here.", ShadowToast.getTextOfLatestToast());
    }

    /** The Activity log's Likes and reactions route, taken by an activity of the app's own package (#677). */
    private static void addLikesRoute(Context context) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(new Intent(Intent.ACTION_VIEW,
                Uri.parse("fb://activitylog?category_key=LIKEDPOSTS")).setPackage(context.getPackageName()), info);
    }

    @Test
    public void theLikesRowComesRightAfterWatchHistoryAndBeforeFreeStuff() {
        addWatchHistoryRoute(RuntimeEnvironment.getApplication());
        addLikesRoute(RuntimeEnvironment.getApplication());
        addFreeStuffRoute(RuntimeEnvironment.getApplication());
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        Settings.FREE_STUFF_SHORTCUT.save(true);
        try {
            assertEquals("it starts off", 5, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            Settings.LIKES_SHORTCUT.save(true);
            List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(6, rows.size());
            assertEquals(MenuSettingsRow.WATCH_HISTORY_ROW_ID, ((Row) rows.get(2)).id);
            Row likes = (Row) rows.get(3);
            assertEquals("Likes and reactions", likes.title.toString());
            assertEquals(MenuSettingsRow.LIKES_ROW_ID, likes.id);
            assertEquals("the row has the first row's icon", 17, likes.icon);
            assertNull("the row has an address Facebook would open", likes.address);
            assertEquals(MenuSettingsRow.FREE_STUFF_ROW_ID, ((Row) rows.get(4)).id);
            assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(5)).id);
            assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));

            Settings.WATCH_HISTORY_SHORTCUT.save(false);
            Settings.FREE_STUFF_SHORTCUT.save(false);
            List<?> alone = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(4, alone.size());
            assertEquals(MenuSettingsRow.LIKES_ROW_ID, ((Row) alone.get(2)).id);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, only the settings row stays", 3,
                    MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
            Settings.FREE_STUFF_SHORTCUT.resetToDefault();
            Settings.LIKES_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void theLikesRowNeedsItsRoute() {
        Settings.LIKES_SHORTCUT.save(true);
        try {
            assertEquals("no route", 3, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            Settings.LIKES_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void theLikesRowIsKnownByAnIdFacebookNeverUses() {
        long id = MenuSettingsRow.LIKES_ROW_ID;
        assertTrue(id < 0);
        for (long other : new long[] {MenuSettingsRow.ROW_ID, MenuSettingsRow.SAVED_ROW_ID,
                MenuSettingsRow.WATCH_HISTORY_ROW_ID, MenuSettingsRow.FREE_STUFF_ROW_ID,
                MenuSettingsRow.RECENTLY_WATCHED_ROW_ID}) {
            assertTrue(id != other);
        }
        assertTrue(MenuSettingsRow.isRow(id));
    }

    @Test
    public void aTapOnTheLikesRowOpensYourLikesAndReactionsInsideTheTask() {
        addLikesRoute(RuntimeEnvironment.getApplication());
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.LIKES_ROW_ID));
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull("Likes and reactions didn't open", started);
            assertEquals(Uri.parse("fb://activitylog?category_key=LIKEDPOSTS"), started.getData());
            assertEquals(activity.getPackageName(), started.getComponent().getPackageName());
            assertEquals("Likes and reactions opened in a new task", 0, started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            ShadowLooper.idleMainLooper();
            assertNull("the settings opened instead", activity.getFragmentManager().findFragmentByTag("hushfacebook_settings"));
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }

    @Test
    public void aLikesTapWithNoRouteSaysSoAndStaysOurs() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.LIKES_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Likes and reactions isn't available in this build.", ShadowToast.getTextOfLatestToast());
    }

    /** Facebook's page with only stories, which the request names by its class (#764). */
    private static final String STORIES_PAGE = "com.facebook.audience.snacks.storysurface.activity.StoriesSurfaceActivity";

    private static void addStoriesPage(Context context) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = STORIES_PAGE;
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(
                new Intent(Intent.ACTION_VIEW).setClassName(context.getPackageName(), STORIES_PAGE), info);
    }

    @Test
    public void theStoriesRowComesAfterLikesAndReactionsAndNeedsItsPage() {
        addLikesRoute(RuntimeEnvironment.getApplication());
        Settings.LIKES_SHORTCUT.save(true);
        try {
            assertEquals("it starts off", 4, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            Settings.STORIES_SHORTCUT.save(true);
            assertEquals("no page in this build", 4, MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
            addStoriesPage(RuntimeEnvironment.getApplication());
            List<?> rows = MenuSettingsRow.withRow(Arrays.asList(settings, language));
            assertEquals(5, rows.size());
            assertEquals(MenuSettingsRow.LIKES_ROW_ID, ((Row) rows.get(2)).id);
            Row stories = (Row) rows.get(3);
            assertEquals("Stories", stories.title.toString());
            assertEquals(MenuSettingsRow.STORIES_ROW_ID, stories.id);
            assertNull("the row has an address Facebook would open", stories.address);
            assertEquals(MenuSettingsRow.ROW_ID, ((Row) rows.get(4)).id);
            assertSame("a list holding our rows is handed back as it is", rows, MenuSettingsRow.withRow(rows));
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, only the settings row stays", 3,
                    MenuSettingsRow.withRow(Arrays.asList(settings, language)).size());
        } finally {
            Settings.LIKES_SHORTCUT.resetToDefault();
            Settings.STORIES_SHORTCUT.resetToDefault();
        }
    }

    @Test
    public void theStoriesRowIsKnownByAnIdFacebookNeverUses() {
        long id = MenuSettingsRow.STORIES_ROW_ID;
        assertTrue(id < 0);
        for (long other : new long[] {MenuSettingsRow.ROW_ID, MenuSettingsRow.SAVED_ROW_ID,
                MenuSettingsRow.WATCH_HISTORY_ROW_ID, MenuSettingsRow.FREE_STUFF_ROW_ID,
                MenuSettingsRow.RECENTLY_WATCHED_ROW_ID, MenuSettingsRow.LIKES_ROW_ID}) {
            assertTrue(id != other);
        }
        assertTrue(MenuSettingsRow.isRow(id));
    }

    @Test
    public void aTapOnTheStoriesRowOpensThePageInsideTheTaskAndOneWithNoPageSaysSo() {
        assertTrue(MenuSettingsRow.onTap(null, MenuSettingsRow.STORIES_ROW_ID));
        ShadowLooper.idleMainLooper();
        assertEquals("Stories isn't available in this build.", ShadowToast.getTextOfLatestToast());
        ShadowToast.reset();

        addStoriesPage(RuntimeEnvironment.getApplication());
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            assertTrue(MenuSettingsRow.onTap(new View(activity), MenuSettingsRow.STORIES_ROW_ID));
            Intent started = shadowOf(activity).getNextStartedActivity();
            assertNotNull("the stories page didn't open", started);
            assertEquals(STORIES_PAGE, started.getComponent().getClassName());
            assertNotNull("Facebook's screen ends on a request without extras", started.getExtras());
            assertEquals("the page opened in a new task", 0, started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            ShadowLooper.idleMainLooper();
            assertNull("a toast said it couldn't open", ShadowToast.getTextOfLatestToast());
        }
    }
}
