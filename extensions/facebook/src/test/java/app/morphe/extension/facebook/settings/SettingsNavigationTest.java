/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Process;
import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.view.View;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import app.morphe.extension.facebook.misc.FacebookSignature;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.FailingStore;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.Setting;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowSigningInfo;
import org.robolectric.shadows.ShadowToast;

/**
 * Exercises the actual dialog host and its filtered view of the original preference model, on
 * Android 11 and on Android 17 (sdk 37).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = {30, 37}, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class SettingsNavigationTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    /** Morphe MicroG, the MicroG a build with GmsCore support talks to by default. */
    private static final String MICROG = "app.morphe.android.gms";
    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushfacebookPreferenceFragment page;
    /** The main page's rows with nothing open or waiting. */
    private int home;

    @Before public void open() {
        // Retained outcomes belong to one process. Give each capture a fresh launch.
        org.robolectric.util.ReflectionHelpers.setStaticField(
                app.morphe.extension.facebook.download.SaveControl.class, "lastOutcome", null);
        Class<?> export = app.morphe.extension.shared.settings.preference.ExportDiagnosticReportPreference.class;
        Object exportState = org.robolectric.util.ReflectionHelpers.getStaticField(export, "state");
        org.robolectric.util.ReflectionHelpers.setStaticField(export, "state",
                exportState.getClass().getEnumConstants()[0]);
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        // A build with GmsCore support runs beside its MicroG; without it a line joins the card (#782).
        PackageInfo microG = new PackageInfo();
        microG.packageName = MICROG;
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(microG);
        PauseForTests.resume();
        // Sections opening in place under their headers, as they do with own pages off.
        Settings.CATEGORY_OWN_PAGE.save(false);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        home = list().getCount();
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).removePackage(MICROG);
        Settings.CATEGORY_OWN_PAGE.resetToDefault();
        Settings.TAP_TO_PLAY.resetToDefault();
        Settings.DOWNLOAD_COMPATIBLE.resetToDefault();
        BaseSettings.PAUSED.resetToDefault();
        app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart.setRestarterForTests(null);
        PauseForTests.resume();
        app.morphe.extension.facebook.theme.MaterialYouForTests.forget();
    }

    /**
     * The Material You switch on and read afresh, as on a start with the theme picked. The switch's
     * answer is kept for the whole process, so a read another class made while paused or with the
     * switch off would otherwise still hold here, and the dark page would get no Material colors
     * (ScreenColors.shown null) only when such a class happened to run first in the same worker.
     */
    private static void materialYouSwitchedOn() {
        Settings.MATERIAL_YOU.resetToDefault();
        app.morphe.extension.facebook.theme.MaterialYouForTests.forget();
    }

    @Test public void homeAndEveryCategoryAreReachableWithoutRemovingTheModel() {
        assertNotNull(page.navigation);
        // The chips, five group names, every category, the nine rows that end the page and compact
        // build details stay on the main list.
        assertEquals(37, home);
        assertEquals(21, page.sections().size());
        int total = page.getPreferenceScreen().getRootAdapter().getCount();
        Map<String, Object> before = savedValues();
        assertFalse(titles().contains("More settings"));
        for (Preference section : page.sections()) {
            // Headers keep their route ids when a section's title is renamed.
            String id = page.navigation.sectionId(section);
            String key = "section_" + id;
            assertTrue("missing main header " + id, contains(key));
            assertFalse(page.navigation.isExpanded(id));
            tap(key);
            assertTrue(page.navigation.isExpanded(id));
            // Switches that are on and Restart Facebook lead Pause, backup and diagnostics.
            int lead = "Pause, backup and diagnostics".equals(id) ? 2 : 0;
            assertEquals(home + lead + ((PreferenceCategory) section).getPreferenceCount(), list().getCount());
            int header = position(key);
            if (lead > 0) {
                assertEquals(FavoriteSwitchesScreen.ROW, ((Preference) list().getItemAtPosition(header + 1)).getKey());
                assertEquals(SettingsNavigation.RESTART_NOW, ((Preference) list().getItemAtPosition(header + 2)).getKey());
            }
            for (int child = 0; child < ((PreferenceCategory) section).getPreferenceCount(); child++) {
                assertTrue("the visible row is a copy in " + id,
                        list().getItemAtPosition(header + lead + child + 1) == ((PreferenceCategory) section).getPreference(child));
            }
            assertEquals(total, page.getPreferenceScreen().getRootAdapter().getCount());
            assertNotNull(page.findPreference(Settings.TAP_TO_PLAY.key));
            assertMainToolbar();
            tap(key);
            assertFalse(page.navigation.isExpanded(id));
            assertEquals(home, list().getCount());
        }
        assertEquals(before, savedValues());
        assertFalse(page.navigation.back());
    }

    /**
     * #604: with a section open, Back folds it and its header stays where it was on the screen. The
     * settings stay open, and the next Back, with everything folded, closes them.
     */
    @Test public void backFoldsTheOpenSectionFirstAndTheNextBackCloses() {
        layout(dialog.getView(), 1200);
        tap("section_News feed");
        layout(dialog.getView(), 1200);
        assertTrue(page.navigation.isExpanded("News feed"));
        int header = position("section_News feed");
        View shownHeader = list().getChildAt(header - list().getFirstVisiblePosition());
        assertNotNull("the open section's header is off the screen", shownHeader);
        int top = shownHeader.getTop();
        android.app.Dialog shown = dialog.getDialog();

        shown.onBackPressed();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView(), 1200);
        assertTrue("Back closed the settings with a section open", shown.isShowing());
        assertFalse(page.navigation.isExpanded("News feed"));
        assertEquals(home, list().getCount());
        header = position("section_News feed");
        assertEquals(top, list().getChildAt(header - list().getFirstVisiblePosition()).getTop());

        shown.onBackPressed();
        ShadowLooper.idleMainLooper();
        assertFalse("Back with every section folded left the settings open", shown.isShowing());
    }

    /**
     * #691: Got it takes the About your account card away for good, and a row after Switches Meta
     * can see brings it back. Nothing in the settings could before (the S22, 2026-12-18).
     */
    @Test public void aDismissedAccountCardComesBackFromARowAtTheEndOfTheMainPage() {
        View notice = dialog.getView().findViewWithTag(RiskNotice.TAG);
        assertEquals(View.VISIBLE, notice.getVisibility());
        assertFalse("the row shows with the card there", contains("action_show_account_card"));
        assertTrue(notice.findViewWithTag(RiskNotice.GOT_IT).performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(View.GONE, notice.getVisibility());
        assertTrue("no row brings the card back", contains("action_show_account_card"));
        assertEquals("the row isn't right after Switches Meta can see", position(MetaSeesScreen.ROW) + 1,
                position("action_show_account_card"));

        tap("action_show_account_card");
        assertEquals("the card didn't come back", View.VISIBLE, notice.getVisibility());
        assertFalse("Got it is still saved", RiskNotice.dismissed(dialog.getContext()));
        assertFalse("the row stayed with the card back", contains("action_show_account_card"));
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void bringingTheCardBackFromTheBottomRevealsTheHeaderToo() {
        HeaderColumn column = (HeaderColumn) dialog.getView();
        View notice = column.findViewWithTag(RiskNotice.TAG);
        assertTrue(notice.findViewWithTag(RiskNotice.GOT_IT).performClick());
        ShadowLooper.idleMainLooper();
        layout(column);
        list().setSelection(position("action_show_account_card"));
        layout(column);
        column.collapse();
        assertFalse("the list never left its top", HeaderColumn.atTop(list()));

        tap("action_show_account_card");
        layout(column);
        assertTrue(HeaderColumn.atTop(list()));
        assertEquals("Privacy still covers the restored card", 0, column.getScrollY());
        assertTrue(shownTop(notice) >= column.pinnedBottom());
    }

    /** The list view shows every section open at once, so Back there leaves as before (#604). */
    @Test public void backInTheListViewStillCloses() {
        page.navigation.showAsList(true);
        try {
            page.navigation.navigate("News feed");
            assertFalse(page.navigation.back());
        } finally {
            page.navigation.showAsList(false);
        }
    }

    /**
     * Export and Import settings (#608) and Switches Meta can see are in the rows that end the main
     * page, in HushGram's order, with only the build details under Support Hushfacebook, and search
     * finds them. Switches that are on (#353) leads Pause, backup and diagnostics, and search finds
     * it too. The chips lead the page.
     */
    @Test public void theRowsThatEndTheMainPageHoldExportImportAndTheSwitchesThatAreOnRow() {
        assertEquals(CategoryStripTest.STRIP, ((Preference) list().getItemAtPosition(0)).getKey());
        int report = position(SettingsNavigation.REPORT);
        assertTrue(report > position("section_About"));
        List<String> bottom = new ArrayList<>();
        for (int i = report; i < home - 1; i++) bottom.add(((Preference) list().getItemAtPosition(i)).getKey());
        assertEquals(Arrays.asList(SettingsNavigation.REPORT,
                SettingsNavigation.LIST_TOGGLE, SettingsNavigation.GRID_TOGGLE,
                "action_export_settings", "action_import_settings", BackupFile.ROW, "action_meta_sees_switches",
                SettingsNavigation.SUSPENDED, HushfacebookPages.SUPPORT), bottom);
        for (String key : new String[]{"action_export_settings", "action_import_settings", BackupFile.ROW}) {
            assertFalse(key + " still sits in a section's card",
                    page.findPreference(key).getParent() instanceof android.preference.PreferenceCategory);
        }
        page.navigation.navigate("Pause, backup and diagnostics");
        assertEquals(FavoriteSwitchesScreen.ROW, ((Preference) list().getItemAtPosition(
                position("section_Pause, backup and diagnostics") + 1)).getKey());
        tap(FavoriteSwitchesScreen.ROW);
        AlertDialog opened = (AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertNotNull("the row opened nothing", opened);
        assertTrue(opened.isShowing());
        opened.dismiss();
        page.navigation.navigate("");

        EditText search = findSearch(dialog.getView());
        search.setText("switches that are on");
        ShadowLooper.idleMainLooper();
        assertEquals(FavoriteSwitchesScreen.ROW, ((Preference) list().getItemAtPosition(0)).getKey());
        search.setText("export settings");
        ShadowLooper.idleMainLooper();
        assertEquals("action_export_settings", ((Preference) list().getItemAtPosition(0)).getKey());
        search.setText("");
        ShadowLooper.idleMainLooper();
        assertEquals(home, list().getCount());
    }

    /**
     * An import with search open flipped every changed switch in one main-thread message, and each
     * flip re-ran search over every row. 150 switches was enough for Facebook isn't responding.
     * A burst of row changes now rebuilds the list once.
     */
    @Test public void aBurstOfSwitchChangesDuringSearchRebuildsTheListOnce() {
        findSearch(dialog.getView()).setText("hide");
        ShadowLooper.idleMainLooper();
        List<SwitchPreference> rows = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) {
            Object item = list().getItemAtPosition(i);
            if (!(item instanceof SwitchPreference) || !((Preference) item).isEnabled()) continue;
            Setting<?> setting = Setting.getSettingFromPath(((Preference) item).getKey());
            if (setting != null && !setting.rebootApp) rows.add((SwitchPreference) item);
        }
        assertTrue("too few switches to make a burst: " + rows.size(), rows.size() >= 10);
        int[] rebuilds = {0};
        android.database.DataSetObserver counter = new android.database.DataSetObserver() {
            @Override public void onChanged() { rebuilds[0]++; }
        };
        page.navigation.registerDataSetObserver(counter);
        try {
            for (SwitchPreference row : rows) row.setChecked(!row.isChecked());
            assertEquals("the list rebuilt during the burst", 0, rebuilds[0]);
            ShadowLooper.idleMainLooper();
            assertEquals(1, rebuilds[0]);
            for (SwitchPreference row : rows) assertTrue(contains(row.getKey()));
        } finally {
            page.navigation.unregisterDataSetObserver(counter);
            for (SwitchPreference row : rows) row.setChecked(!row.isChecked());
            ShadowLooper.idleMainLooper();
        }
    }

    /**
     * An import notes every restart-gated setting it changes, twice over, in one main-thread
     * message. Each note rebuilt the list with search over every row, about 110 ms apiece on an
     * S22, so a big import froze settings for seconds. The first note still shows at once, and the
     * rest share one rebuild.
     */
    @Test public void restartChangesDuringSearchRebuildTheListTwiceAtMost() {
        findSearch(dialog.getView()).setText("hide");
        ShadowLooper.idleMainLooper();
        int[] rebuilds = {0};
        android.database.DataSetObserver counter = new android.database.DataSetObserver() {
            @Override public void onChanged() { rebuilds[0]++; }
        };
        page.navigation.registerDataSetObserver(counter);
        try {
            HushfacebookPreferenceFragment.restartPending.add(Settings.BOTTOM_TAB_BAR.key);
            HushfacebookPreferenceFragment.restartPending.add(Settings.MARKETPLACE_ONLY.key);
            page.onRestartPendingChanged();
            assertEquals("the first restart change waited", 1, rebuilds[0]);
            assertTrue(restartShown());
            for (int i = 0; i < 10; i++) page.onRestartPendingChanged();
            assertEquals("the list rebuilt per restart change", 1, rebuilds[0]);
            ShadowLooper.idleMainLooper();
            assertEquals(2, rebuilds[0]);
        } finally {
            page.navigation.unregisterDataSetObserver(counter);
            HushfacebookPreferenceFragment.restartPending.clear();
            page.onRestartPendingChanged();
            ShadowLooper.idleMainLooper();
        }
    }

    /**
     * Pass 9: in search the box and the count sit over a list that runs past the bottom of the
     * screen until the top scrolls away, and the green button, at the list's bottom, was out of
     * sight. It's held at the bottom of the screen, as on a section's page, and goes back down
     * as the top scrolls away.
     */
    @Test public void theGreenButtonShowsAtTheBottomOfTheScreenInSearch() {
        HeaderColumn column = (HeaderColumn) dialog.getView();
        View searchButton = findDescribed(column, L10n.t("Search settings"));
        assertTrue(searchButton instanceof android.widget.ImageButton);
        assertTrue(searchButton.performClick());
        findSearch(column).setText("Reaction face size");
        ShadowLooper.idleMainLooper();
        try {
            HushfacebookPreferenceFragment.restartPending.add(Settings.BOTTOM_TAB_BAR.key);
            page.onRestartPendingChanged();
            ShadowLooper.idleMainLooper();
            layout(column);
            assertTrue(restartShown());
            assertTrue("the list didn't run past the bottom in search", column.hiddenBelow() > 0);
            int bottom = column.getHeight() - column.getPaddingBottom();
            assertEquals("the green button sat below the screen", bottom, shownBottom(restartBar()));
            column.collapse();
            assertEquals(0, column.hiddenBelow());
            assertEquals(bottom, shownBottom(restartBar()));
        } finally {
            HushfacebookPreferenceFragment.restartPending.clear();
            page.onRestartPendingChanged();
            ShadowLooper.idleMainLooper();
        }
    }

    /** Where [view] ends on screen, from the top of the settings column, after scrolls and lifts, past its bottom margin. */
    private int shownBottom(View view) {
        View column = dialog.getView();
        float bottom = view.getHeight() + ((android.view.ViewGroup.MarginLayoutParams) view.getLayoutParams()).bottomMargin;
        for (View at = view; at != column; ) {
            bottom += at.getTop() + at.getTranslationY();
            at = (View) at.getParent();
            bottom -= at.getScrollY();
        }
        return Math.round(bottom);
    }

    /** Support Hushfacebook is the last row of the main page, over the build details, and opens the project link. */
    @Test public void supportHushfacebookEndsTheMainPageAndOpensTheProjectLink() {
        Map<String, Object> before = savedValues();
        assertTrue(contains(SettingsNavigation.REPORT));
        assertFalse("Restart Facebook is on the main page", contains(SettingsNavigation.RESTART_NOW));
        int count = list().getCount();
        Preference row = (Preference) list().getItemAtPosition(count - 2);
        assertEquals(HushfacebookPages.SUPPORT, row.getKey());
        assertEquals("Support Hushfacebook", String.valueOf(row.getTitle()));
        assertNull(row.getSummary());
        tap(HushfacebookPages.SUPPORT);
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull("nothing opened", started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertEquals("https://ko-fi.com/X8K126YVER", started.getDataString());
        assertTrue(started.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        assertNull(started.getComponent());
        assertEquals("the tap changed the page", count, list().getCount());
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true);
        tap(HushfacebookPages.SUPPORT);
        // The address follows on a toast of its own, so neither runs past two lines.
        assertTrue(ShadowToast.showedToast("No app on this phone can open the link."));
        assertEquals("ko-fi.com/X8K126YVER", ShadowToast.getTextOfLatestToast());
        assertFalse(controller.get().isFinishing());
        assertEquals(before, savedValues());
        assertEquals(home, list().getCount());
    }

    @Test public void categoryClickChangesOnlyTheSettingWhoseRowWasTapped() {
        assertTrue(page.navigation.open(page.findPreference(Settings.TAP_TO_PLAY.key)));
        tap("section_News feed");
        tap("section_Playback");
        assertTrue(page.navigation.isExpanded("Playback"));
        assertFalse(page.navigation.isExpanded("News feed"));
        assertFalse(Settings.TAP_TO_PLAY.savedValue());
        tap(Settings.TAP_TO_PLAY.key);
        assertTrue(Settings.TAP_TO_PLAY.savedValue());
        assertFalse(Settings.DOWNLOAD_COMPATIBLE.savedValue());
    }

    /** #368: one section open at a time, so opening another folds the one open before. */
    @Test public void openingAHeaderFoldsTheSectionOpenBefore() {
        Map<String, Object> before = savedValues();
        tap("section_Playback");
        tap("section_Downloads");
        assertFalse("the section open before stayed open", page.navigation.isExpanded("Playback"));
        assertTrue(page.navigation.isExpanded("Downloads"));
        assertFalse(contains(Settings.TAP_TO_PLAY.key));
        assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
        assertEquals(home + categoryCount("Downloads"), list().getCount());
        tap("section_Downloads");
        assertFalse(page.navigation.isExpanded("Downloads"));
        assertEquals(home, list().getCount());
        tap("section_Downloads");
        assertTrue(page.navigation.open(page.findPreference(Settings.DOWNLOAD_COMPATIBLE.key)));
        assertTrue("revealing an open section collapsed it", page.navigation.isExpanded("Downloads"));
        assertTrue(page.navigation.open(page.findPreference(Settings.TAP_TO_PLAY.key)));
        assertTrue(page.navigation.isExpanded("Playback"));
        assertFalse("a jump to a setting left the section open before it", page.navigation.isExpanded("Downloads"));
        assertEquals(home + categoryCount("Playback"), list().getCount());
        assertEquals(before, savedValues());
        assertMainToolbar();
    }

    /** Pause is on its page, and the bar holds only Back; the card that comes up has Undo. */
    @Test public void pauseFromItsPageThenTheCardsUndoUpdateTheSavedSwitchAndRestartNotice() {
        layout(dialog.getView());
        assertFalse("a card with nothing to say", list().getItemAtPosition(0) == page.getPreferenceScreen().getPreference(0));
        assertNull("Pause is back in the bar", firstButton(((android.view.ViewGroup) dialog.getView()).getChildAt(0)));
        page.navigation.navigate("Pause, backup and diagnostics");
        tap(BaseSettings.PAUSED.key);
        ShadowLooper.idleMainLooper();
        layout(dialog.getView());
        assertTrue(BaseSettings.PAUSED.savedValue());
        assertTrue(((Preference) list().getItemAtPosition(0)).getSummary().toString()
                .contains("pauses when Facebook restarts"));
        // The card showed "Hushfacebook pauses when Facebook restarts." twice, as its title and its line.
        View card = list().getAdapter().getView(0, null, list());
        TextView title = card.findViewById(android.R.id.title);
        TextView line = card.findViewById(android.R.id.summary);
        assertEquals("Hushfacebook is on", title.getText().toString());
        assertTrue(line.getText().toString(), line.getText().toString().contains("pauses when Facebook restarts"));
        android.widget.Button action = statusAction();
        assertEquals("Undo", action.getText().toString());
        assertTrue(action.getMinimumHeight() >= Math.round(48 * action.getResources().getDisplayMetrics().density));
        action.performClick();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView());
        assertFalse(BaseSettings.PAUSED.savedValue());
        assertFalse(((SwitchPreference) page.findPreference(BaseSettings.PAUSED.key)).isChecked());
        assertFalse("the card stays with nothing to say",
                list().getItemAtPosition(0) == page.getPreferenceScreen().getPreference(0));
        assertFalse(Settings.DOWNLOAD_COMPATIBLE.savedValue());
    }

    /** A Resume the store can't keep leaves the pause on screen, in storage and in the switch, and says so. */
    @Test public void aResumeTheStoreCanNotKeepLeavesThePauseAndSaysSo() {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        recreate();
        layout(dialog.getView());
        assertEquals("Resume", statusAction().getText().toString());
        try (FailingStore ignored = FailingStore.install(FailingStore.Fault.COMMIT_THROWS, FailingStore.Fault.COMMIT_THROWS)) {
            statusAction().performClick();
            ShadowLooper.idleMainLooper();
        }
        layout(dialog.getView());
        assertEquals("Couldn't turn Hushfacebook back on. Try again.", ShadowToast.getTextOfLatestToast());
        assertTrue(BaseSettings.PAUSED.savedValue());
        assertTrue(Setting.preferences.preferences.getBoolean(BaseSettings.PAUSED.key, false));
        assertTrue(((SwitchPreference) page.findPreference(BaseSettings.PAUSED.key)).isChecked());
        assertEquals("Resume", statusAction().getText().toString());

        // The same tap with the store working turns it back on from the next start.
        statusAction().performClick();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView());
        assertFalse(BaseSettings.PAUSED.savedValue());
        assertFalse(((SwitchPreference) page.findPreference(BaseSettings.PAUSED.key)).isChecked());
        assertEquals("Undo", statusAction().getText().toString());
    }

    /** A marker Resume can't remove keeps the Pause switch on, and the card says both steps. */
    @Test public void aMarkerResumeCanNotRemoveKeepsTheSwitchAndSaysWhatToDo() throws Exception {
        File marker = HushfacebookPause.markerFile(controller.get());
        File held = new File(marker, "held");
        // A folder with something in it can't be deleted.
        assertTrue(marker.mkdirs() && held.createNewFile());
        try {
            BaseSettings.PAUSED.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            recreate();
            layout(dialog.getView());
            statusAction().performClick();
            ShadowLooper.idleMainLooper();
            layout(dialog.getView());
            assertTrue(BaseSettings.PAUSED.savedValue());
            assertEquals("Resume", statusAction().getText().toString());
            String[] lines = String.valueOf(((Preference) list().getItemAtPosition(0)).getSummary()).split("\n", 2);
            String line = lines[0];
            assertTrue(line, line.contains("couldn't be removed") && line.endsWith("then tap Resume again."));
            assertEquals(HushfacebookPreferenceFragment.overviewBuildDetails(), lines[1]);
            // The toast leaves the file name and folder to the card, so it fits two short lines.
            assertEquals("The safe mode file is still there. Delete it first.", ShadowToast.getTextOfLatestToast());
        } finally {
            held.delete();
            marker.delete();
        }
    }

    /**
     * A header at the bottom edge opens onto the start of its first row. Until the top scrolls away
     * the list runs past the bottom of the screen, so a section opened there showed every row it
     * added out of sight and looked like the tap did nothing.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aHeaderAtTheBottomEdgeOpensOntoItsFirstRow() {
        HeaderColumn column = (HeaderColumn) dialog.getView();
        layout(column);
        assertEquals("the top started scrolled away", 0, column.getScrollY());
        assertTrue("the list fit above the bottom edge", column.hiddenBelow() > 0);
        int bottom = column.getHeight() - column.getPaddingBottom();
        int child = Math.round(72 * column.getResources().getDisplayMetrics().density);
        String lowest = null;
        for (int i = 0; i < list().getChildCount(); i++) {
            View row = list().getChildAt(i);
            String key = ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition() + i)).getKey();
            if (key != null && key.startsWith("section_") && shownTop(row) + row.getHeight() / 2 < bottom) lowest = key;
        }
        assertNotNull("no section header on screen", lowest);
        View header = shownRow(lowest);
        assertTrue("the lowest header left room for its row anyway", shownTop(header) + header.getHeight() + child > bottom);

        tap(lowest);
        layout(column);
        header = shownRow(lowest);
        assertTrue(lowest + " didn't open", page.navigation.isExpanded(lowest.substring("section_".length())));
        assertTrue(lowest + " went up under the bar", shownTop(header) >= column.pinnedBottom());
        assertTrue(lowest + " opened with its first row out of sight",
                shownTop(header) + header.getHeight() + child <= bottom + 1);
    }

    /** Where [view] starts on screen, from the top of the settings column, after the top's scroll. */
    private int shownTop(View view) {
        View column = dialog.getView();
        int top = 0;
        for (View at = view; at != column; ) {
            top += at.getTop();
            at = (View) at.getParent();
            top -= at.getScrollY();
        }
        return top;
    }

    /** The laid-out row of the item [key], which has to be on the list's page. */
    private View shownRow(String key) {
        for (int i = 0; i < list().getChildCount(); i++) {
            Object item = list().getItemAtPosition(list().getFirstVisiblePosition() + i);
            if (key.equals(((Preference) item).getKey())) return list().getChildAt(i);
        }
        throw new AssertionError("No laid-out row " + key);
    }

    private static final String PAUSED_LINE = "Until you resume, every switch but Debug logging and Lock Facebook "
            + "acts as if it were off. Changes made when you patched stay in.";

    /**
     * The global pause status stays above expanded sections, and switches keep their saved
     * choices. The card's Resume and Undo preserve the visible control when the restart row changes.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void anExpandedPausedSectionKeepsItsPlaceThroughResumeAndUndo() {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        recreate();
        layout(dialog.getView(), 1200);
        page.navigation.navigate("News feed");
        layout(dialog.getView(), 1200);
        Preference line = (Preference) list().getItemAtPosition(0);
        assertEquals("Hushfacebook is paused", String.valueOf(line.getTitle()));
        assertTrue(String.valueOf(line.getSummary()).contains("paused"));
        assertTrue("a saved choice was changed to look paused",
                ((SwitchPreference) page.findPreference(Settings.HIDE_SPONSORED_POSTS.key)).isChecked());
        assertTrue(Settings.HIDE_SPONSORED_POSTS.savedValue());

        list().scrollListBy(40);
        layout(dialog.getView(), 1200);
        Preference anchor = (Preference) list().getItemAtPosition(list().getFirstVisiblePosition());
        int offset = list().getChildAt(0).getTop();
        android.widget.Button action = statusAction();
        assertEquals("Resume", action.getText().toString());
        assertTrue(action.getMinimumHeight() >= Math.round(48 * action.getResources().getDisplayMetrics().density));
        action.performClick();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView(), 1200);
        assertFalse(BaseSettings.PAUSED.savedValue());
        assertTrue(String.valueOf(((Preference) list().getItemAtPosition(0)).getSummary()).contains("turns back on"));
        assertTrue("Resume left the page", contains(Settings.HIDE_SPONSORED_POSTS.key));
        assertTrue(page.navigation.isExpanded("News feed"));
        assertTrue(anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
        assertEquals(offset, list().getChildAt(0).getTop());

        action = statusAction();
        assertEquals("Undo", action.getText().toString());
        action.performClick();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView(), 1200);
        assertTrue(BaseSettings.PAUSED.savedValue());
        assertEquals("Resume", statusAction().getText().toString());
        assertTrue(anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
        assertEquals(offset, list().getChildAt(0).getTop());

        // Back folds the open section first (#604), and only the next one leaves.
        assertTrue(page.navigation.back());
        assertFalse(page.navigation.isExpanded("News feed"));
        assertFalse(page.navigation.back());
    }

    /** Search explains paused controls while the main list keeps one global status line. */
    @Test public void pausedSearchSaysSoAndExpandedSectionsKeepTheirSavedChoices() {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.CRASH_LOOP);
        recreate();
        findSearch(dialog.getView()).setText("Tap to play");
        ShadowLooper.idleMainLooper();
        assertEquals(PAUSED_LINE, String.valueOf(((Preference) list().getItemAtPosition(0)).getSummary()));
        assertTrue(contains(Settings.TAP_TO_PLAY.key));
        page.navigation.back();
        for (String quiet : new String[]{"About", "Set when you patched"}) {
            page.navigation.navigate("");
            page.navigation.navigate(quiet);
            assertTrue(page.navigation.isExpanded(quiet));
            assertEquals(quiet, home + 1 + categoryCount(quiet), list().getCount());
            assertEquals(1, java.util.Collections.frequency(titles(), "Hushfacebook is paused"));
            assertTrue(page.navigation.back());
            assertFalse(page.navigation.isExpanded(quiet));
            assertEquals(1, java.util.Collections.frequency(titles(), "Hushfacebook is paused"));
            assertFalse(page.navigation.back());
        }
    }

    /**
     * Pause switched on from its section is owed a restart. The green button comes up under the
     * page, the status stays first, and Undo takes the button away without collapsing the section.
     * While anything waits, the button stands in for the Restart Facebook row.
     */
    @Test public void aPauseOrAChangeWaitingOnARestartBringsUpTheGreenButton() {
        assertFalse(restartShown());
        page.navigation.navigate("Pause, backup and diagnostics");
        tap(BaseSettings.PAUSED.key);
        layout(dialog.getView());
        Preference line = (Preference) list().getItemAtPosition(0);
        assertTrue(String.valueOf(line.getSummary()).contains("pauses when Facebook restarts"));
        assertTrue(restartShown());
        assertEquals("Tap to apply changes", ((TextView) restartBar()).getText().toString());
        assertTrue("the green button can't be tapped", restartBar().isClickable());
        assertFalse("two restarts on one page", contains(SettingsNavigation.RESTART_NOW));
        assertNull("a restart saved message went to a toast instead of the button", ShadowToast.getLatestToast());
        statusAction().performClick();
        ShadowLooper.idleMainLooper();
        layout(dialog.getView());
        assertFalse(BaseSettings.PAUSED.savedValue());
        assertTrue(page.navigation.isExpanded("Pause, backup and diagnostics"));
        assertTrue(contains(BaseSettings.PAUSED.key));
        assertFalse(restartShown());

        page.navigation.navigate("");
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.add(
                Settings.MARKETPLACE_ONLY.key);
        page.navigation.navigate("Opening Facebook");
        // Revealing a section keeps its header in view while the button stays under the list.
        layout(dialog.getView(), 1200);
        assertTrue(restartShown());
        assertVisible("section_Opening Facebook");
        assertEquals(categoryCount("Opening Facebook") + home, list().getCount());
        page.navigation.navigate("");
        page.navigation.navigate("Playback");
        assertTrue(restartShown());
        assertEquals(categoryCount("Playback") + home, list().getCount());
        page.navigation.navigate("");
        assertTrue(restartShown());
        assertEquals(home, list().getCount());

        // Two changes keep it up, and it goes once neither is owed.
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.add(
                Settings.BOTTOM_TAB_BAR.key);
        page.navigation.restartChanged();
        ShadowLooper.idleMainLooper();
        assertTrue(restartShown());
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.clear();
        page.navigation.restartChanged();
        ShadowLooper.idleMainLooper();
        assertFalse(restartShown());
        assertEquals(home, list().getCount());
        page.navigation.navigate("Pause, backup and diagnostics");
        assertTrue("Restart Facebook didn't come back once nothing waits", contains(SettingsNavigation.RESTART_NOW));
    }

    /**
     * See-through bars shows right away, except on a kept tab bar, whose layout was built as the
     * main screen started (#250): that flip brings up the green button, and flipping it back takes
     * the button away again, since the bar is back to the layout it was built with.
     */
    @Test public void seeThroughOnAKeptTabBarBringsUpTheGreenButtonUntilItIsPutBack() {
        app.morphe.extension.facebook.navigation.TabBarScrollAway.forgetBuilt();
        try {
            Settings.KEEP_TAB_BAR.save(true);
            // The main screen started with the bar kept and not see-through.
            assertTrue(app.morphe.extension.facebook.navigation.TabBarScrollAway.staysPut());
            page.navigation.navigate("Appearance");
            assertFalse(restartShown());

            tap(Settings.TRANSLUCENT_BARS.key);
            assertTrue(Settings.TRANSLUCENT_BARS.savedValue());
            assertTrue(app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment
                    .restartPending.contains(Settings.TRANSLUCENT_BARS.key));
            layout(dialog.getView());
            assertTrue(restartShown());
            assertNull("the see-through change went to a toast instead of the button", ShadowToast.getLatestToast());

            tap(Settings.TRANSLUCENT_BARS.key);
            assertFalse(Settings.TRANSLUCENT_BARS.savedValue());
            assertFalse(app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment
                    .restartPending.contains(Settings.TRANSLUCENT_BARS.key));
            assertFalse(restartShown());
        } finally {
            app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.clear();
            app.morphe.extension.facebook.navigation.TabBarScrollAway.forgetBuilt();
            Settings.KEEP_TAB_BAR.resetToDefault();
            Settings.TRANSLUCENT_BARS.resetToDefault();
        }
    }

    /**
     * A row's icon pushes its text in, so every row of a card has an icon or none does, and the
     * card's text starts in one line. "Forget seen posts" and "Hide reaction counts" started theirs
     * 78 px in from the switches around them (device audit, 2026-10-15). A card is a run of rows of
     * one group, the way the list draws it, on every page, running and paused.
     */
    @Test public void aCardHasAnIconOnEveryRowOrOnNone() {
        List<String> mixed = new ArrayList<>();
        for (boolean paused : new boolean[]{false, true}) {
            if (paused) {
                PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
                recreate();
            }
            mixedCards("home", mixed);
            for (Preference section : page.sections()) {
                String title = String.valueOf(section.getTitle());
                page.navigation.navigate("");
                page.navigation.navigate(title);
                mixedCards(title, mixed);
            }
            page.navigation.navigate("");
        }
        assertEquals("cards mixing rows with and without an icon", new ArrayList<String>(), mixed);
    }

    /** Adds each card of the page shown now whose rows mix icons and none to [mixed]. */
    private void mixedCards(String pageName, List<String> mixed) {
        Object card = null;
        List<String> with = new ArrayList<>();
        List<String> without = new ArrayList<>();
        for (int position = 0; position <= list().getCount(); position++) {
            Preference row = position < list().getCount() ? (Preference) list().getItemAtPosition(position) : null;
            Object group = row == null || row instanceof PreferenceCategory ? null : page.navigation.group(row);
            if (group == null || group != card) {
                if (!with.isEmpty() && !without.isEmpty()) mixed.add(pageName + ": " + with + " beside " + without);
                with = new ArrayList<>();
                without = new ArrayList<>();
                card = group;
            }
            if (group != null) (row.getIcon() != null ? with : without).add(String.valueOf(row.getTitle()));
        }
    }

    /** A switch that needs a restart brings the green button up the moment it's flipped, and flipping it back takes it away. */
    @Test public void flippingARestartGatedSwitchShowsTheGreenButtonAtOnce() {
        try {
            page.navigation.navigate("Privacy");
            assertFalse(restartShown());
            tap(Settings.HOLD_ANALYTICS_UPLOADS.key);
            assertTrue(Settings.HOLD_ANALYTICS_UPLOADS.savedValue());
            assertTrue(restartShown());
            assertNull("the restart was said in a toast with nothing to tap", ShadowToast.getLatestToast());
            tap(Settings.HOLD_ANALYTICS_UPLOADS.key);
            assertFalse(Settings.HOLD_ANALYTICS_UPLOADS.savedValue());
            assertFalse(restartShown());
        } finally {
            Settings.HOLD_ANALYTICS_UPLOADS.resetToDefault();
        }
    }

    /**
     * The font, emoji, text size and accent rows all tell the person to restart Facebook, so a
     * change to any of them brings the green button up rather than leaving the restart to them.
     */
    @Test public void appearanceChoicesThatSayRestartBringUpTheGreenButton() {
        assertTrue(Settings.USE_SYSTEM_FONT.rebootApp);
        assertTrue(Settings.USE_SYSTEM_EMOJI.rebootApp);
        assertTrue(Settings.TEXT_SIZE.rebootApp);
        assertTrue(Settings.ACCENT_COLOR.rebootApp);
        try {
            page.navigation.navigate("Appearance");
            assertFalse(restartShown());
            tap(Settings.USE_SYSTEM_FONT.key);
            assertTrue(Settings.USE_SYSTEM_FONT.savedValue());
            assertTrue(restartShown());
        } finally {
            Settings.USE_SYSTEM_FONT.resetToDefault();
        }
    }

    /**
     * Restart Facebook sits under Switches that are on, atop Pause, backup and diagnostics, while
     * nothing waits. A pending change puts the green button in its place, and a restart from the
     * row brings back the open section.
     */
    @Test public void restartFacebookLeadsThePausePageUntilAChangeWaits() {
        List<Context> restarted = new ArrayList<>();
        app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart.setRestarterForTests(restarted::add);
        assertFalse("Restart Facebook is on the main page", contains(SettingsNavigation.RESTART_NOW));
        page.navigation.navigate("Pause, backup and diagnostics");
        int own = position(SettingsNavigation.RESTART_NOW);
        assertEquals(FavoriteSwitchesScreen.ROW, ((Preference) list().getItemAtPosition(own - 1)).getKey());
        assertEquals("section_Pause, backup and diagnostics", ((Preference) list().getItemAtPosition(own - 2)).getKey());
        Preference row = (Preference) list().getItemAtPosition(own);
        assertEquals("Restart Facebook", String.valueOf(row.getTitle()));
        assertEquals("Facebook closes and reopens on this page.", String.valueOf(row.getSummary()));
        assertFalse(restartShown());

        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.add(
                Settings.HOLD_ANALYTICS_UPLOADS.key);
        page.navigation.restartChanged();
        ShadowLooper.idleMainLooper();
        assertFalse("two restarts on one page", contains(SettingsNavigation.RESTART_NOW));
        assertTrue(restartShown());
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.clear();
        page.navigation.restartChanged();
        ShadowLooper.idleMainLooper();
        assertFalse(restartShown());
        assertEquals(own, position(SettingsNavigation.RESTART_NOW));

        Map<String, Object> before = savedValues();
        tap(SettingsNavigation.RESTART_NOW);
        assertEquals(1, restarted.size());
        assertEquals(before, savedValues());
        reopenFromRestart();
        assertTrue(page.navigation.isExpanded("Pause, backup and diagnostics"));
        assertTrue(contains(SettingsNavigation.RESTART_NOW));
        assertTrue(contains(SettingsNavigation.REPORT));
        assertMainToolbar();
    }

    /** The green button's restart restores the expanded sections and the visible row, and the button goes. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void theGreenButtonRestoresExpandedSectionsAndTheVisibleAnchor() {
        List<Context> restarted = new ArrayList<>();
        app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart.setRestarterForTests(restarted::add);
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.add(
                Settings.HOLD_ANALYTICS_UPLOADS.key);
        page.navigation.navigate("News feed");
        page.navigation.navigate("Privacy");
        layout(dialog.getView(), 1200);
        list().setSelectionFromTop(position(Settings.HOLD_ANALYTICS_UPLOADS.key), -24);
        layout(dialog.getView(), 1200);
        String first = ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition())).getKey();
        int offset = list().getChildAt(0).getTop();
        Map<String, Object> before = savedValues();
        tapRestart();
        assertEquals(1, restarted.size());
        assertEquals(before, savedValues());
        reopenFromRestart();
        layout(dialog.getView(), 1200);
        assertFalse(page.navigation.isExpanded("News feed"));
        assertTrue(page.navigation.isExpanded("Privacy"));
        assertEquals(first, ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition())).getKey());
        assertEquals(offset, list().getChildAt(0).getTop());
        assertFalse(restartShown());
        assertEquals(before, savedValues());
        assertMainToolbar();
    }

    @Test public void restartingFromSearchRestoresItsQueryAndTheExpandedMainList() {
        List<Context> restarted = new ArrayList<>();
        app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart.setRestarterForTests(restarted::add);
        page.navigation.navigate("Playback");
        page.navigation.navigate("Downloads");
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.add(
                Settings.HOLD_ANALYTICS_UPLOADS.key);
        findSearch(dialog.getView()).setText("other apps");
        Map<String, Object> before = savedValues();
        tapRestart();
        assertEquals(1, restarted.size());
        reopenFromRestart();
        assertEquals("other apps", findSearch(dialog.getView()).getText().toString());
        assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
        assertTrue(page.navigation.back());
        assertFalse(page.navigation.isExpanded("Playback"));
        assertTrue(page.navigation.isExpanded("Downloads"));
        assertFalse(contains(Settings.TAP_TO_PLAY.key));
        assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
        assertEquals(before, savedValues());
        assertMainToolbar();
    }

    /** Older category markers reveal their section; the removed More hub returns to main. */
    @Test public void aLegacyPageRequestExpandsItsSectionOnTheMainList() {
        reopenOn("Links");
        assertTrue(contains(Settings.OPEN_LINKS_EXTERNALLY.key));
        assertTrue(page.navigation.isExpanded("Links"));
        assertEquals(home + categoryCount("Links"), list().getCount());
        assertMainToolbar();
        assertTrue(page.navigation.back());
        assertFalse(page.navigation.isExpanded("Links"));
        assertFalse(page.navigation.back());
        for (String legacy : new String[]{"more", "No such page"}) {
            reopenOn(legacy);
            assertEquals(home, list().getCount());
            assertFalse(page.navigation.isExpanded("Links"));
            assertFalse(titles().contains("More settings"));
            assertMainToolbar();
        }
    }

    /** Quick setups are gone (Reset to defaults on each page took their place). */
    @Test public void homeHasNoQuickSetupsOrHiddenLongPressAction() {
        Map<String, Object> before = savedValues();
        assertFalse(contains("action_quick_setups"));
        assertNull(page.findPreference("action_quick_setups_home"));
        assertEquals(before, savedValues());
        assertFalse(restartShown());
    }

    /**
     * A long press on a row copies the setting's name with a short toast (#689), in search results
     * and on the main page, and changes nothing: the switch keeps its value and no restart waits.
     * The search's empty result is no setting and takes no long press.
     */
    @Test public void aLongPressOnARowCopiesItsNameAndChangesNothing() {
        Map<String, Object> before = savedValues();
        EditText search = findSearch(dialog.getView());
        search.setText("tap to play");
        ShadowLooper.idleMainLooper();
        assertTrue(longPress(Settings.TAP_TO_PLAY.key));
        assertEquals("Tap to play", clipboardText());
        assertEquals("Setting name copied", org.robolectric.shadows.ShadowToast.getTextOfLatestToast());
        assertEquals(before, savedValues());
        assertFalse(restartShown());

        search.setText("noSuchSetting987654");
        ShadowLooper.idleMainLooper();
        View none = list().getAdapter().getView(0, null, list());
        assertFalse(list().getOnItemLongClickListener().onItemLongClick(list(), none, 0, list().getAdapter().getItemId(0)));
        assertEquals("Tap to play", clipboardText());

        assertTrue(page.navigation.back());
        int copied = 0;
        for (int i = 0; i < list().getCount() && copied == 0; i++) {
            Preference item = (Preference) list().getItemAtPosition(i);
            if (!list().getAdapter().isEnabled(i) || item.getTitle() == null || item.getTitle().length() == 0) continue;
            View row = list().getAdapter().getView(i, null, list());
            assertTrue(item.getTitle().toString(),
                    list().getOnItemLongClickListener().onItemLongClick(list(), row, i, list().getAdapter().getItemId(i)));
            assertEquals(item.getTitle().toString().trim(), clipboardText());
            copied++;
        }
        assertEquals(1, copied);
        assertEquals(before, savedValues());
        assertFalse(restartShown());
    }

    private String clipboardText() {
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                controller.get().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        android.content.ClipData clip = clipboard.getPrimaryClip();
        return clip == null ? null : clip.getItemAt(0).getText().toString();
    }

    /** The restore row shows up in the settings search. */
    @Test public void searchDoesNotOfferTheRemovedHomeRestoreControl() {
        findSearch(dialog.getView()).setText("quick setups on the home page");
        assertEquals(java.util.List.of("No matching settings"), titles());
    }

    private boolean longPress(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (!key.equals(((Preference) list().getItemAtPosition(i)).getKey())) continue;
            View row = list().getAdapter().getView(i, null, list());
            boolean handled = list().getOnItemLongClickListener()
                    .onItemLongClick(list(), row, i, list().getAdapter().getItemId(i));
            ShadowLooper.idleMainLooper();
            return handled;
        }
        fail("No visible row " + key);
        return false;
    }

    /** Report a problem opens GitHub's bug form in a browser with the versions and switches filled in. */
    @Test public void reportAProblemOpensAFilledInGitHubForm() throws Exception {
        Map<String, Object> before = savedValues();
        tap(SettingsNavigation.REPORT);
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull("nothing opened", started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertTrue(started.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        String url = started.getDataString();
        assertTrue(url, url.startsWith("https://github.com/SysAdminDoc/Hushfacebook/issues/new?template=bug_report.yml&"));
        assertTrue(url, url.length() <= app.morphe.extension.shared.settings.preference.ReportProblem.MAX_LENGTH);
        String decoded = java.net.URLDecoder.decode(url, "UTF-8");
        assertTrue(decoded, decoded.contains("&versions=Hushfacebook "));
        assertTrue(decoded, decoded.contains(" on Facebook "));
        assertTrue(decoded, decoded.contains("&device="));
        // "What went wrong?" stays empty for the person to type in (#488).
        assertFalse(decoded, decoded.contains("bug_description="));
        assertFalse(decoded, decoded.contains("What happened:"));
        // Hide sponsored posts starts on, Marketplace only starts off.
        assertTrue(decoded, decoded.contains("Switches on: "));
        assertTrue(decoded, decoded.contains("Hide sponsored posts"));
        assertFalse(decoded, decoded.contains("Marketplace only"));
        assertEquals(before, savedValues());

        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true);
        tap(SettingsNavigation.REPORT);
        assertTrue(ShadowToast.showedToast("No app on this phone can open the link."));
        assertEquals("github.com/SysAdminDoc/Hushfacebook", ShadowToast.getTextOfLatestToast());
        assertFalse(controller.get().isFinishing());
    }

    /** The paused line on real pages, dark and light, for a look before the phone does. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void renderPausedPages() throws Exception {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        recreate();
        page.navigation.navigate("News feed");
        capture("paused-news-feed");
        assertUncutText(dialog.getView());
        statusAction().performClick();
        ShadowLooper.idleMainLooper();
        capture("paused-news-feed-resume-pending");
        findSearch(dialog.getView()).setText("video");
        capture("paused-search");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h844dp-notnight-xhdpi")
    public void renderPausedPageInTheLightTheme() throws Exception {
        controller.close();
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        assertTrue(ScreenColors.shown.light);
        page.navigation.navigate("Playback");
        capture("light-paused-playback");
        assertUncutText(dialog.getView());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-rXB-ldrtl-w390dp-h844dp-night-xhdpi")
    public void aPausedPageKeepsItsLineWholeAtLargeRightToLeftText() throws Exception {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        org.robolectric.RuntimeEnvironment.setFontScale(2f);
        try {
            recreate();
            page.navigation.navigate("Playback");
            layout(dialog.getView());
            assertUncutText(dialog.getView());
            capture("large-rtl-paused-playback");
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f);
        }
    }

    private int categoryCount(String id) {
        for (Preference section : page.sections()) {
            if (id.equals(page.navigation.sectionId(section))) return ((PreferenceCategory) section).getPreferenceCount();
        }
        throw new AssertionError("No section " + id);
    }

    /** Paused, the overview says what to do in order. It used to read as if a restart came before Resume. */
    @Test public void aPausedOverviewSaysToTapResumeThenRestart() {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        recreate();
        layout(dialog.getView());
        TextView summary = list().getChildAt(0).findViewById(android.R.id.summary);
        assertEquals("Tap Resume, then restart Facebook.", summary.getText().toString());
        assertEquals("Resume", statusAction().getText().toString());
    }

    /**
     * At twice the text size a button beside the card's text left the name too little room and
     * "Hushfacebook" broke inside the word. The button goes under the card's title instead, ahead
     * of long recovery advice, and stays whole.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void theCardsResumeStaysWholeAtLargeText() {
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        org.robolectric.RuntimeEnvironment.setFontScale(2f);
        try {
            recreate();
            layout(dialog.getView());
            // At twice the size the header and notice fill the first screen; a first scroll slides
            // them up under the bar, and then the card is in view.
            ((HeaderColumn) dialog.getView()).collapse();
            layout(dialog.getView());
            android.widget.Button action = statusAction();
            View card = list().getChildAt(0);
            TextView title = card.findViewById(android.R.id.title);
            assertEquals("Resume", action.getText().toString());
            assertEquals("hushfacebook_status_action", action.getTag());
            assertTrue("the button isn't with the card's text", action.getParent() == title.getParent());
            assertTrue("the button isn't under the card's title", action.getTop() >= title.getBottom());
            android.graphics.Rect shown = new android.graphics.Rect();
            assertTrue(action.getGlobalVisibleRect(shown));
            assertEquals(action.getHeight(), shown.height());
            assertEquals(action.getWidth(), shown.width());
            assertUncutText(card);
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f);
        }
    }

    private static android.widget.Button firstButton(View view) {
        if (view instanceof android.widget.Button) return (android.widget.Button) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                android.widget.Button found = firstButton(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Resume or Undo on the status card, the first row while Hushfacebook is paused or pauses at
     * the next start. The bar holds only Back, so the card is where they are. The laid-out card
     * when it's on screen, otherwise one bound the same way.
     */
    private android.widget.Button statusAction() {
        assertTrue("the status card isn't first",
                page.getPreferenceScreen().getPreference(0) == list().getItemAtPosition(0));
        View card = list().getFirstVisiblePosition() == 0 && list().getChildCount() > 0
                ? list().getChildAt(0) : list().getAdapter().getView(0, null, list());
        android.widget.Button action = firstButton(card);
        assertNotNull("no Resume or Undo on the status card", action);
        return action;
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w384dp-h824dp-night-450dpi")
    public void qualityDialogShowsAllSixChoicesWithoutClippingTheLastRow() {
        ValueRows.QualityRow quality = (ValueRows.QualityRow)
                page.findPreference(Settings.DOWNLOAD_QUALITY.key);
        quality.showDialog(null);
        try {
            layout(dialog.getView());
            ShadowLooper.idleMainLooper();
            ListView choices = ((AlertDialog) quality.getDialog()).getListView();
            assertEquals(6, choices.getCount());
            assertEquals(5, choices.getLastVisiblePosition());
            View last = choices.getChildAt(choices.getChildCount() - 1);
            assertTrue("Last quality choice extends beyond the visible list",
                    last.getBottom() <= choices.getHeight() - choices.getPaddingBottom());
        } finally {
            quality.getDialog().dismiss();
        }
    }

    @Test public void searchUsesRealControlsAndClearReturnsHome() {
        EditText search = findSearch(dialog.getView());
        assertNotNull(search);
        search.setText("other apps");
        ShadowLooper.idleMainLooper();
        assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
        tap(Settings.DOWNLOAD_COMPATIBLE.key);
        assertTrue(Settings.DOWNLOAD_COMPATIBLE.savedValue());
        search.setText("noSuchSetting987654");
        assertEquals(1, list().getCount());
        assertFalse(list().getAdapter().isEnabled(0));
        assertEquals("No matching settings", ((Preference) list().getItemAtPosition(0)).getTitle());
        assertTrue(page.navigation.back());
        assertEquals("", search.getText().toString());
        assertEquals(home, list().getCount());
    }

    @Test public void searchFindsReportAProblemAndRestartFacebook() {
        EditText search = findSearch(dialog.getView());
        search.setText("Report a problem");
        assertTrue(contains(SettingsNavigation.REPORT));
        assertTrue(list().getAdapter().isEnabled(position(SettingsNavigation.REPORT)));
        search.setText("Restart Facebook");
        assertTrue(contains(SettingsNavigation.RESTART_NOW));
        assertTrue(list().getAdapter().isEnabled(position(SettingsNavigation.RESTART_NOW)));
        assertTrue(page.navigation.back());
        assertEquals(home, list().getCount());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi")
    public void narrowHeaderAndSearchStayReadableAtLargeText() throws Exception {
        checkHeaderAndSearch(2f, "header-narrow-large");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-rXB-ldrtl-w320dp-h640dp-night-xhdpi")
    public void narrowRightToLeftHeaderAndSearchStayReadableAtLargeText() throws Exception {
        checkHeaderAndSearch(2f, "header-narrow-large-rtl");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void ordinaryHeaderAndSearchKeepTheirSpacing() throws Exception {
        checkHeaderAndSearch(1f, "header-ordinary");
    }

    private void checkHeaderAndSearch(float scale, String name) throws Exception {
        RuntimeEnvironment.setFontScale(scale);
        try {
            recreate();
            View root = dialog.getView();
            float density = root.getResources().getDisplayMetrics().density;
            int width = Math.round(root.getResources().getConfiguration().screenWidthDp * density);
            int height = Math.round(root.getResources().getConfiguration().screenHeightDp * density);
            TextView title = findHeading(root);
            assertNotNull("The page title must remain an accessibility heading", title);
            View back = findDescribed(root, L10n.t("Back"));
            assertNotNull("The back action must remain available", back);
            android.view.ViewGroup bar = (android.view.ViewGroup) back.getParent();
            android.view.ViewGroup heading = (android.view.ViewGroup) title.getParent();
            // The search waits behind the bar's button on the main page too.
            for (int at = 0; at < bar.getChildCount(); at++) {
                View child = bar.getChildAt(at);
                if (child instanceof android.widget.ImageButton
                        && L10n.t("Search settings").contentEquals(String.valueOf(child.getContentDescription()))) {
                    assertTrue(child.performClick());
                }
            }
            ShadowLooper.idleMainLooper();
            EditText search = findSearch(root);
            View clear = findDescribed(root, L10n.t("Clear search"));
            assertNotNull("The search must retain its clear action", clear);
            for (int pass = 0; pass < 3; pass++) {
                root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, width, height);
                ShadowLooper.idleMainLooper();
            }
            File folder = new File("build/reports/settings-design");
            assertTrue(folder.isDirectory() || folder.mkdirs());
            Bitmap image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            root.draw(new Canvas(image));
            try (FileOutputStream out = new FileOutputStream(new File(folder, name + ".png"))) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
            image.recycle();
            assertEquals("Hushfacebook", title.getText().toString());
            assertEquals("The app name must not break inside the word", 1, title.getLineCount());
            assertTrue("The whole title must fit", title.getPaint().measureText(title.getText().toString())
                    <= title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight());
            if (root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) {
                assertEquals("The Latin app name must align with the heading's right edge in RTL",
                        title.getWidth() - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight(),
                        title.getLayout().getLineRight(0), 1f);
            }
            assertTrue("The whole search hint must fit", search.getPaint().measureText(search.getHint().toString())
                    <= search.getWidth() - search.getCompoundPaddingLeft() - search.getCompoundPaddingRight());
            assertEquals(L10n.t("Search settings"), search.getContentDescription().toString());
            assertTrue(search.isFocusable());
            assertEquals(L10n.t("Back"), back.getContentDescription().toString());
            assertTrue(back.getWidth() >= 48 * density && back.getHeight() >= 48 * density);
            assertTrue("The title stays in the toolbar", heading == bar || heading.getParent() == bar);
            assertTrue("The search must sit below the page title", search.getTop() + ((View) search.getParent()).getTop()
                    >= bar.getBottom());
            if (scale == 1f) {
                assertEquals(SettingsDialog.TITLE_SP * density, title.getTextSize(), 0.1f);
                assertEquals(View.INVISIBLE, clear.getVisibility());
                assertEquals(4 * density, bar.getPaddingStart(), 0.1f);
                assertEquals(4 * density, bar.getPaddingEnd(), 0.1f);
                assertEquals(4 * density, heading.getPaddingStart(), 0.1f);
                assertEquals(4 * density, heading.getPaddingEnd(), 0.1f);
            }
            search.setText("video");
            assertEquals(View.VISIBLE, clear.getVisibility());
            assertTrue(clear.isClickable());
            assertTrue(clear.performClick());
            assertEquals("", search.getText().toString());
            assertEquals(home, list().getCount());
            android.app.Dialog shown = dialog.getDialog();
            // The first Back folds the open search, the next one leaves.
            assertTrue(back.performClick());
            assertTrue(shown.isShowing());
            assertEquals(View.GONE, ((View) search.getParent()).getVisibility());
            assertTrue(back.performClick());
            assertFalse(shown.isShowing());
        } finally {
            RuntimeEnvironment.setFontScale(1f);
        }
    }

    private static TextView findHeading(View view) {
        if (view instanceof TextView && view.isAccessibilityHeading()) return (TextView) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = findHeading(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View findDescribed(View view, String description) {
        if (view.getContentDescription() != null && description.contentEquals(view.getContentDescription())) return view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findDescribed(group.getChildAt(i), description);
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * On the S22 with TalkBack, typing a search said only "Edit box": the list changed without a
     * word. The count now sits in a polite live region, written once the typing settles.
     */
    @Test public void searchSpeaksItsResultCountOnceTheTypingSettles() {
        EditText search = findSearch(dialog.getView());
        TextView before = resultCount(dialog.getView());
        assertTrue(before == null || before.getVisibility() == View.GONE);
        java.util.List<String> spoken = new java.util.ArrayList<>();
        search.setText("t");
        TextView count = resultCount(dialog.getView());
        assertNotNull("a live region for the result count", count);
        count.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int before, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int after) { spoken.add(s.toString()); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        search.setText("ta");
        search.setText("tap to");
        search.setText("tap to play");
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        int rows = 0;
        for (int i = 0; i < list().getCount(); i++) if (!(list().getItemAtPosition(i) instanceof PreferenceCategory)) rows++;
        assertTrue(rows > 0);
        assertEquals(java.util.Collections.singletonList(rows + (rows == 1 ? " setting found" : " settings found")), spoken);
        assertEquals(View.VISIBLE, count.getVisibility());
        search.setText("noSuchSetting987654");
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals("0 settings found", count.getText().toString());
        search.setText("");
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(View.GONE, count.getVisibility());
    }

    /**
     * Collapsing a section must leave screen-reader focus on its header. Robolectric's
     * window has no surface and drops accessibility focus on its next traversal, so the test
     * reads the focus event the row sent rather than the row's state afterwards.
     */
    @Test public void collapsingASectionKeepsScreenReaderFocusOnItsHeader() {
        android.view.accessibility.AccessibilityManager a11y = controller.get().getSystemService(android.view.accessibility.AccessibilityManager.class);
        org.robolectric.Shadows.shadowOf(a11y).setEnabled(true);
        org.robolectric.Shadows.shadowOf(a11y).setTouchExplorationEnabled(true);
        layout(dialog.getView());
        page.navigation.navigate("Playback");
        layout(dialog.getView());
        tap("section_Playback");
        layout(dialog.getView());
        assertFalse(page.navigation.isExpanded("Playback"));
        assertEquals("Video and audio", focusedTitle(a11y));
        page.navigation.navigate("About");
        layout(dialog.getView());
        tap("section_About");
        layout(dialog.getView());
        assertFalse(page.navigation.isExpanded("About"));
        assertEquals("About", focusedTitle(a11y));
    }

    /** The first text of the last row that took accessibility focus. */
    private static String focusedTitle(android.view.accessibility.AccessibilityManager a11y) {
        String title = null;
        for (android.view.accessibility.AccessibilityEvent event : org.robolectric.Shadows.shadowOf(a11y).getSentAccessibilityEvents()) {
            if (event.getEventType() != android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED) continue;
            title = event.getText().isEmpty() ? null : String.valueOf(event.getText().get(0));
        }
        return title;
    }

    private static TextView resultCount(View view) {
        if (view instanceof TextView && !(view instanceof EditText)
                && view.getAccessibilityLiveRegion() == View.ACCESSIBILITY_LIVE_REGION_POLITE) return (TextView) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = resultCount(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Renamed sections and rows still answer to their earlier names, each tab bar pair answers to
     * both of its switches' names, and an inline heading finds the rows under it without showing
     * up as a result itself.
     */
    @Test public void earlierNamesAndInlineHeadingsStillFindTheirRows() {
        Map<String, Object> before = savedValues();
        String[][] searches = {
                {"Playback", Settings.TAP_TO_PLAY.key},
                {"Playback quality", Settings.PLAYBACK_QUALITY.key},
                {"Writing", Settings.TAG_SUGGESTIONS_ONLY_AFTER_AT.key},
                {"Set when you patched", null},
                {String.valueOf(SwitchLabels.title(Settings.BOTTOM_TAB_BAR)), TabBarChoices.POSITION_ROW},
                {String.valueOf(SwitchLabels.title(Settings.TOP_TAB_BAR)), TabBarChoices.POSITION_ROW},
                {String.valueOf(SwitchLabels.title(Settings.TAB_BAR_SCROLL_AWAY)), TabBarChoices.SCROLLING_ROW},
                {String.valueOf(SwitchLabels.title(Settings.KEEP_TAB_BAR)), TabBarChoices.SCROLLING_ROW},
                {"AI posts in groups", PostPlaces.AI.rowKey},
                {"Your words in search results", PostPlaces.WORDS.rowKey},
                {"Troubleshooting", Settings.SAVE_CRASH_FILE.key}};
        for (String[] search : searches) {
            findSearch(dialog.getView()).setText(search[0]);
            ShadowLooper.idleMainLooper();
            if (search[1] == null) assertTrue(titles().toString(), titles().contains("Built-in changes"));
            else assertTrue(search[0] + " lost " + search[1] + ": " + titles(), contains(search[1]));
            for (int i = 0; i < list().getCount(); i++) {
                assertFalse(search[0] + " shows a heading as a result",
                        list().getItemAtPosition(i) instanceof SettingsRows.Subheading);
            }
            for (TabBarChoices.Pair pair : TabBarChoices.Pair.values()) {
                assertFalse("a switch behind a tab bar row is on the screen", contains(pair.first.key));
                assertFalse("a switch behind a tab bar row is on the screen", contains(pair.second.key));
            }
        }
        // Crash saving moved to Troubleshooting, so Privacy no longer answers to it.
        findSearch(dialog.getView()).setText("Troubleshooting");
        ShadowLooper.idleMainLooper();
        assertFalse(titles().toString(), titles().contains("Privacy"));
        page.navigation.back();
        assertEquals(before, savedValues());
    }

    /**
     * Discussion #17 asked how to block Reels. The words people type reach the map, each line whose
     * patch is in opens its setting's page on that setting's row, and nothing saved changes.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void blockReelsFindsTheMapAndEachLinkOpensItsSettingWithoutChangingOne() throws Exception {
        Map<String, Object> before = savedValues();
        findSearch(dialog.getView()).setText("block reels");
        capture("search-block-reels");
        assertTrue(titles().toString(), titles().containsAll(Arrays.asList("How to block Reels", "Reels in the feed",
                "Reels that play by themselves", "The Reels tab", "Everything except Marketplace")));
        findSearch(dialog.getView()).setText("reels");
        assertTrue(titles().toString(), titles().contains("How to block Reels"));
        page.navigation.back();

        String[][] links = {
                {Settings.HIDE_FEED_REELS.key, "News feed"},
                {Settings.TAP_TO_PLAY.key, "Video and audio"},
                {Settings.HIDE_REELS_TAB.key, "Reels and Watch"},
                {Settings.MARKETPLACE_ONLY.key, "Opening Facebook"}};
        for (String[] link : links) {
            page.navigation.navigate("Reels and Watch");
            tap("action_show_" + link[0]);
            layout(dialog.getView(), 1200);
            int row = position(link[0]);
            assertTrue(link[0] + " wasn't opened", row >= 0);
            assertEquals(link[1], String.valueOf(((Preference) list().getItemAtPosition(row)).getParent().getTitle()));
            assertTrue(link[0] + " is off screen at " + row + " of " + list().getFirstVisiblePosition() + ".."
                            + list().getLastVisiblePosition(),
                    row >= list().getFirstVisiblePosition() && row <= list().getLastVisiblePosition());
            page.navigation.navigate("");
        }
        assertEquals(before, savedValues());
    }

    /**
     * A build that lacks default patches says how many under the card, and a tap opens and closes
     * their names. Every default patch in, the row isn't there (the twelve rows of the first test).
     */
    @Test public void theOverviewNamesTheDefaultPatchesABuildLacks() {
        assertFalse(contains(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.SPONSORED_REELS);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        Map<String, Object> before = savedValues();

        assertEquals(home + 1, list().getCount());
        assertEquals(0, position(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
        Preference row = (Preference) list().getItemAtPosition(0);
        assertEquals("1 default patch isn't in this build", String.valueOf(row.getTitle()));
        assertEquals("Tap to see which.", String.valueOf(row.getSummary()));
        tap(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
        assertEquals("Not in this build: " + L10n.isolate("Hide sponsored reels") + ". Morphe Manager selects it by "
                + "default. Patch again with it selected to get what it does.", String.valueOf(row.getSummary()));
        tap(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
        assertEquals("Tap to see which.", String.valueOf(row.getSummary()));
        assertEquals(before, savedValues());

        controller.close();
        PatchFamily.inBuildForTests.remove(PatchFamily.SPONSORED_POSTS);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        row = (Preference) list().getItemAtPosition(0);
        assertEquals("2 default patches aren't in this build", String.valueOf(row.getTitle()));
        tap(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
        assertEquals("Not in this build: " + L10n.isolate("Hide sponsored posts") + " and "
                + L10n.isolate("Hide sponsored reels") + ". Morphe Manager selects them by default. Patch again with "
                + "them selected to get what they do.", String.valueOf(row.getSummary()));
    }

    /**
     * #676: every build trusts its own package, so one patched without Restore screens on re-signed
     * builds opens profiles, posts and Marketplace listings, and the patch is one more default the
     * build lacks, with no warning that those won't open.
     */
    @Test public void aReSignedBuildWithoutRestoreScreensListsItWithTheOtherDefaults() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.RESTORE_TRUST);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);

        assertEquals(home + 1, list().getCount());
        assertFalse("warned that profiles and posts won't open", contains("action_missing_restore_trust"));
        assertEquals(0, position(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
        Preference row = (Preference) list().getItemAtPosition(0);
        assertEquals("1 default patch isn't in this build", String.valueOf(row.getTitle()));
        tap(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
        assertEquals("Not in this build: " + L10n.isolate("Restore screens on re-signed builds") + ". Morphe Manager "
                + "selects it by default. Patch again with it selected to get what it does.", String.valueOf(row.getSummary()));
    }

    @Test public void rootMountInstallDoesNotWarnAboutMissingRestoreScreens() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.RESTORE_TRUST);
        installSelf(metaCertificate());
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);

        assertEquals(home, list().getCount());
        assertFalse(contains(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
    }

    /** A re-signed clone checks its own key, not that of Meta's Facebook installed beside it. */
    @Test public void aCloneBesideStockFacebookIsCheckedForItsOwnKey() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.RESTORE_TRUST);
        install("com.facebook.katana", metaCertificate());
        install(CloneActivity.PACKAGE, new Signature("308201a0b1c2d3"));
        ActivityController<CloneActivity> clone = Robolectric.buildActivity(CloneActivity.class).setup().visible();
        try {
            dialog = SettingsL10nTest.show(clone.get());
            page = page(dialog);
            assertEquals(0, position(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
        } finally {
            clone.close();
        }
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
    }

    /** Pausing turns the controls off, but the build still needs patching again, so the row stays. */
    @Test public void pauseLeavesTheMissingDefaultsRowUp() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.RESTORE_TRUST);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);

        // Paused with the switch off, the next start turns Hushfacebook back on: the green button
        // comes up under the page, and the row stays right under the card.
        assertTrue(restartShown());
        assertEquals(1, position(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
        assertEquals("1 default patch isn't in this build",
                String.valueOf(((Preference) list().getItemAtPosition(1)).getTitle()));
    }

    public static class CloneActivity extends Activity {
        static final String PACKAGE = "com.facebook.katana.hushfacebook";
        @Override public String getPackageName() { return PACKAGE; }
    }

    /**
     * A build patched before 32 patches joined the default selection lacks them all, and the opened
     * row named every one. Past nine it names eight and counts the rest, and nine are all named.
     */
    @Test public void aBuildLackingManyDefaultsNamesEightAndCountsTheRest() {
        List<String> names = new ArrayList<>();
        for (int lacking : new int[]{9, 10}) {
            controller.close();
            PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
            PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
            names.clear();
            for (PatchFamily family : PatchFamily.values()) {
                if (names.size() == lacking) break;
                if (!PatchFamily.DEFAULT_SELECTION.contains(family) || family == PatchFamily.RESTORE_TRUST) continue;
                PatchFamily.inBuildForTests.remove(family);
                names.add(L10n.isolate(family.patchName));
            }
            controller = Robolectric.buildActivity(Activity.class).setup().visible();
            dialog = SettingsL10nTest.show(controller.get());
            page = page(dialog);

            Preference row = (Preference) list().getItemAtPosition(position(HushfacebookPreferenceFragment.MISSING_DEFAULTS));
            assertEquals(lacking + " default patches aren't in this build", String.valueOf(row.getTitle()));
            tap(HushfacebookPreferenceFragment.MISSING_DEFAULTS);
            List<String> shown = lacking == 9 ? names : new ArrayList<>(names.subList(0, 8));
            if (lacking == 10) shown.add("2 more");
            assertEquals("Not in this build: " + L10n.join(shown) + ". Morphe Manager selects them by default. Patch "
                    + "again with them selected to get what they do.", String.valueOf(row.getSummary()));
        }
    }

    /**
     * After an update from a build made before 32 patches joined the default selection, a note
     * right under the card names the switches that start off now and that nobody set: one turned
     * back on isn't named, and nor is one stored off, which someone chose. A tap opens the names
     * and the note is read, a second tap takes it off the page, and it doesn't come back.
     */
    @Test public void anUpdateShowsWhichSwitchesStartOffNowOnce() {
        // The open page drops a stored value that equals its default, which would undo the
        // stored-off switch below, so it's written with no page listening.
        controller.close();
        ShadowLooper.idleMainLooper();
        forgetStartedOn();
        Settings.TAP_TO_PLAY.save(true);
        // Off and stored, the way a build before stored a switch someone turned off.
        assertTrue(Setting.preferences.preferences.edit().putBoolean(Settings.HIDE_REELS_TAB.key, false).commit());
        StartsOffNote.Stored.STATE.save(StartsOffNote.SHOW);
        try {
            controller = Robolectric.buildActivity(Activity.class).setup().visible();
            dialog = SettingsL10nTest.show(controller.get());
            page = page(dialog);
            assertTrue("the stored-off switch was dropped", Setting.preferences.preferences.contains(Settings.HIDE_REELS_TAB.key));
            assertEquals(0, position(StartsOffNote.KEY));
            Preference note = (Preference) list().getItemAtPosition(0);
            assertEquals("28 switches start off now", String.valueOf(note.getTitle()));
            assertEquals("After this update, a switch you had on may be off now. Tap to see which.",
                    String.valueOf(note.getSummary()));

            tap(StartsOffNote.KEY);
            List<String> names = new ArrayList<>();
            for (BooleanSetting setting : StartsOffNote.startedOn()) {
                if (setting != Settings.TAP_TO_PLAY && setting != Settings.HIDE_REELS_TAB) {
                    names.add(SwitchLabels.title(setting));
                }
            }
            assertEquals(28, names.size());
            assertEquals("Now off: " + L10n.join(names) + ". Turn back on the ones you want in their sections. Tap again "
                    + "to hide this note.", String.valueOf(note.getSummary()));
            assertTrue(String.valueOf(note.getSummary()).contains("Hide Reels in the feed"));
            assertFalse(String.valueOf(note.getSummary()).contains("Tap to play"));
            assertFalse(String.valueOf(note.getSummary()).contains("Hide the Reels tab"));
            assertEquals(StartsOffNote.DONE, (int) StartsOffNote.Stored.STATE.savedValue());
            assertFalse("the note changed a switch", Settings.HIDE_FEED_REELS.savedValue());

            tap(StartsOffNote.KEY);
            assertFalse("a second tap left the note", contains(StartsOffNote.KEY));
            assertNull(page.findPreference(StartsOffNote.KEY));
            recreate();
            assertFalse("the note came back", contains(StartsOffNote.KEY));

            // Owed but with nothing left to name, as when the build has none of those patches, there's no note.
            StartsOffNote.Stored.STATE.save(StartsOffNote.SHOW);
            controller.close();
            PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.SPONSORED_POSTS, PatchFamily.REELS_TAB);
            controller = Robolectric.buildActivity(Activity.class).setup().visible();
            dialog = SettingsL10nTest.show(controller.get());
            page = page(dialog);
            assertFalse(contains(StartsOffNote.KEY));
        } finally {
            StartsOffNote.Stored.STATE.resetToDefault();
            forgetStartedOn();
        }
    }

    /** Every switch the note can name, back to its default and out of the store. */
    private static void forgetStartedOn() {
        for (BooleanSetting setting : StartsOffNote.startedOn()) {
            setting.resetToDefault();
            assertTrue(Setting.preferences.preferences.edit().remove(setting.key).commit());
        }
    }

    /**
     * Owed only to an install an earlier build ran on: Hushfacebook first started before the APK
     * running now went in. Decided at the first start and never again, so a fresh install of this
     * build that later updates never sees it.
     */
    @Test public void theNoteIsOwedOnlyWhenAnEarlierBuildRanHere() {
        Context app = RuntimeEnvironment.getApplication();
        long firstStart = BaseSettings.FIRST_TIME_APP_LAUNCHED.savedValue();
        try {
            StartsOffNote.Stored.STATE.resetToDefault();
            BaseSettings.FIRST_TIME_APP_LAUNCHED.save(1_000L);
            StartsOffNote.installedAtForTests = 2_000L;
            StartsOffNote.onFacebookStart(app);
            assertEquals(StartsOffNote.SHOW, (int) StartsOffNote.Stored.STATE.savedValue());

            // Read, it stays read through a later update.
            StartsOffNote.Stored.STATE.save(StartsOffNote.DONE);
            StartsOffNote.installedAtForTests = 3_000L;
            StartsOffNote.onFacebookStart(app);
            assertEquals(StartsOffNote.DONE, (int) StartsOffNote.Stored.STATE.savedValue());

            // A fresh install's first start comes after its APK went in.
            StartsOffNote.Stored.STATE.resetToDefault();
            StartsOffNote.installedAtForTests = 500L;
            StartsOffNote.onFacebookStart(app);
            assertEquals(StartsOffNote.DONE, (int) StartsOffNote.Stored.STATE.savedValue());
            // And a later update finds it decided.
            StartsOffNote.installedAtForTests = 5_000L;
            StartsOffNote.onFacebookStart(app);
            assertEquals(StartsOffNote.DONE, (int) StartsOffNote.Stored.STATE.savedValue());

            assertFalse("no first start known", StartsOffNote.updated(-1, 2_000L));
            assertFalse("no install time known", StartsOffNote.updated(1_000L, 0));
            assertFalse(StartsOffNote.updated(2_000L, 2_000L));
            assertTrue(StartsOffNote.updated(1_999L, 2_000L));
        } finally {
            StartsOffNote.installedAtForTests = null;
            StartsOffNote.Stored.STATE.resetToDefault();
            BaseSettings.FIRST_TIME_APP_LAUNCHED.save(firstStart);
        }
    }

    /** Without its patch a line names the patch to add, can't be tapped and says nothing is installed. */
    @Test public void aMapLineWithoutItsPatchNamesThePatchAndGoesNowhere() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.SPONSORED_POSTS);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        Map<String, Object> before = savedValues();
        page.navigation.navigate("Reels and Watch");
        assertEquals(Arrays.asList("How to block Reels", "Reels in the feed", "Reels that play by themselves",
                "The Reels tab", "Everything except Marketplace"), categoryTitles("Reels and Watch"));
        String[][] missing = {
                {"Reels in the feed", "Hide Reels in the feed"},
                {"Reels that play by themselves", "Tap to play"},
                {"Everything except Marketplace", "Marketplace only"}};
        for (String[] line : missing) {
            int row = titles().indexOf(line[0]);
            assertFalse(line[0] + " can be tapped", list().getAdapter().isEnabled(row));
            assertEquals("Not in this build. To block this, choose the " + L10n.isolate(line[1])
                    + " patch in Morphe Manager and patch again.",
                    String.valueOf(((Preference) list().getItemAtPosition(row)).getSummary()));
        }
        // Without Hide the Reels tab, the tab's line is Facebook's own setting, and it names the patch.
        int tab = titles().indexOf("The Reels tab");
        assertFalse("The Reels tab can be tapped", list().getAdapter().isEnabled(tab));
        assertEquals("Facebook's own setting blocks it. Open Settings, Tab bar, Customize the bar and choose Hide next "
                        + "to Reels, which some accounts call Video. If neither is listed, choose the "
                        + L10n.isolate("Hide the Reels tab") + " patch in Morphe Manager and patch again.",
                String.valueOf(((Preference) list().getItemAtPosition(tab)).getSummary()));
        assertNull(page.findPreference(Settings.HIDE_FEED_REELS.key));
        assertNull(page.findPreference(Settings.HIDE_REELS_TAB.key));
        assertEquals(before, savedValues());
    }

    /**
     * Morphe Manager leaves the AMOLED theme out unless it's picked, so a build without it says so
     * under Colors and theme and on a search. A build with it, or with Material You, which recolours
     * the same grays, has no such row (#275).
     */
    @Test public void aBuildWithoutTheAmoledThemeSaysHowToAddIt() {
        String hint = "Not in this build, so dark mode stays Facebook's dark gray. Morphe Manager doesn't pick it by "
                + "default. Turn on Expert mode in Manager, choose the " + L10n.isolate("AMOLED black theme")
                + " patch and patch again.";
        page.navigation.navigate("Appearance");
        assertFalse(summaries().contains(hint));

        controller.close();
        PatchFamily.inBuildForTests.remove(PatchFamily.AMOLED_THEME);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        page.navigation.navigate("Appearance");
        assertEquals(hint, summaryOf("AMOLED black theme"));
        assertFalse("the hint can be tapped", list().getAdapter().isEnabled(titles().indexOf("AMOLED black theme")));
        page.navigation.navigate("");
        findSearch(dialog.getView()).setText("amoled");
        ShadowLooper.idleMainLooper();
        assertTrue(titles().contains("AMOLED black theme"));

        controller.close();
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        page.navigation.navigate("Appearance");
        assertFalse(summaries().contains(hint));
    }

    /** The summary of every row the list shows now. */
    private List<String> summaries() {
        List<String> summaries = new ArrayList<>();
        for (int position = 0; position < list().getCount(); position++) {
            summaries.add(String.valueOf(((Preference) list().getItemAtPosition(position)).getSummary()));
        }
        return summaries;
    }

    private static final List<String> ADS_MAP = Arrays.asList("Where ads and tracking are blocked", "Ads in the feed",
            "Ads on profiles", "Ads in Stories", "Ads in Reels", "Ads in search results", "Ads in Marketplace",
            "Ads in Instant Games", "Ads downloaded in advance", "Ad tracking", "Facebook ads in other apps",
            "Usage statistics uploads", "Reel watch history");

    /**
     * Privacy ends with the map of where ads and tracking are blocked. With every patch in, each
     * line with a switch opens the page the line names on that switch's row, a patch with no
     * switch says patching set it, the blocks that cost something say what, and nothing saved changes.
     */
    @Test public void theAdsMapEndsPrivacyAndEachLineWithASwitchOpensIt() {
        Map<String, Object> before = savedValues();
        page.navigation.navigate("Privacy");
        List<String> titles = categoryTitles("Privacy");
        assertEquals(ADS_MAP, titles.subList(titles.size() - ADS_MAP.size(), titles.size()));
        assertEquals("Its switch is " + L10n.isolate("Hide sponsored posts") + ", in " + L10n.isolate("News feed") + ".",
                summaryOf("Ads in the feed"));
        assertEquals("Blocked since you patched. There's no switch for it. Those apps show their own ads or none, and "
                + "their rewarded ads may fail.", summaryOf("Facebook ads in other apps"));
        assertEquals("Its switch is " + L10n.isolate("Hold back analytics uploads") + ", in " + L10n.isolate("Privacy")
                + ". Facebook's on-phone learning jobs stop too, and a change applies after Facebook restarts.",
                summaryOf("Usage statistics uploads"));
        assertTrue(summaryOf("Reel watch history").endsWith(" Reels you've already seen may come back."));
        page.navigation.navigate("");

        int switches = 0;
        for (AdsMap.Line line : AdsMap.lines()) {
            page.navigation.navigate("Privacy");
            BooleanSetting setting = line.setting();
            if (setting == null) {
                assertNull(line.title, line.section);
                assertFalse(line.title + " can be tapped", list().getAdapter().isEnabled(titles().indexOf(line.title)));
                assertTrue(summaryOf(line.title).startsWith("Blocked since you patched. There's no switch for it."));
            } else {
                switches++;
                tap("action_show_" + setting.key);
                layout(dialog.getView(), 1200);
                int row = position(setting.key);
                assertTrue(setting.key + " wasn't opened", row >= 0);
                assertEquals(line.title, line.section,
                        String.valueOf(((Preference) list().getItemAtPosition(row)).getParent().getTitle()));
                assertTrue(setting.key + " is off screen at " + row + " of " + list().getFirstVisiblePosition() + ".."
                                + list().getLastVisiblePosition(),
                        row >= list().getFirstVisiblePosition() && row <= list().getLastVisiblePosition());
            }
            page.navigation.navigate("");
        }
        assertEquals(9, switches);
        assertEquals(before, savedValues());
    }

    /**
     * A build without a line's patch says which patch to choose, still says what that block would
     * cost, and the line can't be tapped. One that's in keeps its link.
     */
    @Test public void anAdsMapLineWithoutItsPatchNamesThePatchAndWhatItCosts() {
        controller.close();
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.SPONSORED_POSTS, PatchFamily.AD_PREFETCH);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        Map<String, Object> before = savedValues();
        page.navigation.navigate("Privacy");
        // Close Facebook when you leave it, Hide pictures on the Blocked list and In-app proxy belong to no
        // patch, so every build has them. Save crashes to Downloads moved to Troubleshooting under Pause,
        // backup and diagnostics.
        List<String> expected = new ArrayList<>(Arrays.asList("Lock Facebook", "Lock after",
                "Close Facebook when you leave it", "Hide pictures on the Blocked list", "Count blocked accounts",
                "Review sent requests", "In-app proxy"));
        expected.addAll(ADS_MAP);
        assertEquals(expected, categoryTitles("Privacy"));

        assertTrue(list().getAdapter().isEnabled(titles().indexOf("Ads in the feed")));
        assertEquals("Blocked since you patched. There's no switch for it.", summaryOf("Ads downloaded in advance"));
        assertEquals("Not in this build. To block this, choose the " + L10n.isolate("Disable Audience Network")
                + " patch in Morphe Manager and patch again. Those apps show their own ads or none, and their rewarded "
                + "ads may fail.", summaryOf("Facebook ads in other apps"));
        assertEquals("Not in this build. To block this, choose the " + L10n.isolate("Hold back analytics uploads")
                + " patch in Morphe Manager and patch again. Facebook's on-phone learning jobs stop too, and a change "
                + "applies after Facebook restarts.", summaryOf("Usage statistics uploads"));
        for (AdsMap.Line line : AdsMap.lines()) {
            if (line.family == PatchFamily.SPONSORED_POSTS) continue;
            assertFalse(line.title + " can be tapped", list().getAdapter().isEnabled(titles().indexOf(line.title)));
            if (line.family == PatchFamily.AD_PREFETCH) continue;
            assertTrue(line.title, summaryOf(line.title).startsWith("Not in this build. To block this, choose the "
                    + L10n.isolate(line.family.patchName) + " patch"));
        }
        assertEquals(-1, position("action_show_" + Settings.HIDE_SPONSORED_REELS.key));
        assertEquals(before, savedValues());
    }

    private String summaryOf(String title) {
        int row = titles().indexOf(title);
        assertTrue("No visible row " + title, row >= 0);
        return String.valueOf(((Preference) list().getItemAtPosition(row)).getSummary());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void recreationKeepsExpandedSectionsTheirAnchorAndTheSearchQuery() {
        page.navigation.navigate("Downloads");
        page.navigation.open(page.findPreference(Settings.TAP_TO_PLAY.key));
        layout(dialog.getView(), 1200);
        list().scrollListBy(40);
        layout(dialog.getView(), 1200);
        String anchor = ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition())).getKey();
        int offset = list().getChildAt(0).getTop();
        int before = list().getCount();
        recreate();
        layout(dialog.getView(), 1200);
        assertTrue(page.navigation.isExpanded("Playback"));
        assertFalse(page.navigation.isExpanded("Downloads"));
        assertTrue(contains(Settings.TAP_TO_PLAY.key));
        assertTrue(contains(Settings.INLINE_FEED_VIDEO_CONTROLS.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR_FADE.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR_LOWER.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR_EDGE.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR_THIN.key));
        assertTrue(contains(Settings.FEED_VIDEO_SEEK_BAR_LENGTH.key));
        assertTrue(contains(Settings.FEED_VIDEO_FULL_PLAYER_CORNER.key));
        assertEquals(before, list().getCount());
        assertEquals(anchor, ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition())).getKey());
        assertEquals(offset, list().getChildAt(0).getTop());
        findSearch(dialog.getView()).setText("other apps");
        recreate();
        assertEquals("other apps", findSearch(dialog.getView()).getText().toString());
        assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
        assertTrue(page.navigation.back());
        layout(dialog.getView(), 1200);
        assertTrue(page.navigation.isExpanded("Playback"));
        assertFalse(page.navigation.isExpanded("Downloads"));
        assertEquals(anchor, ((Preference) list().getItemAtPosition(list().getFirstVisiblePosition())).getKey());
        assertEquals(offset, list().getChildAt(0).getTop());
        assertMainToolbar();
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void recreationKeepsAnInlineHeadingAtTheTop() {
        page.navigation.navigate("Playback");
        layout(dialog.getView(), 1200);
        int heading = -1;
        for (int i = 0; i < list().getCount() && heading < 0; i++) {
            if (list().getItemAtPosition(i) instanceof SettingsRows.Subheading) heading = i;
        }
        assertTrue("no inline heading in Video and audio", heading > 0);
        String title = String.valueOf(((Preference) list().getItemAtPosition(heading)).getTitle());
        list().setSelectionFromTop(heading, 0);
        layout(dialog.getView(), 1200);
        assertEquals(heading, list().getFirstVisiblePosition());
        recreate();
        layout(dialog.getView(), 1200);
        // An inline heading has no key, so it comes back by its section and title.
        Object first = list().getItemAtPosition(list().getFirstVisiblePosition());
        assertTrue(String.valueOf(first), first instanceof SettingsRows.Subheading);
        assertEquals(title, String.valueOf(((Preference) first).getTitle()));
    }

    /** Both Backs clear a search first, then fold the open section (#604), then close the settings. */
    @Test public void bothBackPathsClearSearchThenFoldTheOpenSectionThenClose() {
        for (boolean toolbar : new boolean[]{true, false}) {
            reopenOn("");
            page.navigation.navigate("Playback");
            page.navigation.navigate("About");
            findSearch(dialog.getView()).setText("Tap to play");
            android.app.Dialog shown = dialog.getDialog();
            if (toolbar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertTrue(shown.isShowing());
            assertEquals("", findSearch(dialog.getView()).getText().toString());
            assertFalse(page.navigation.isExpanded("Playback"));
            assertTrue(page.navigation.isExpanded("About"));
            if (toolbar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertTrue("Back closed the settings with a section open", shown.isShowing());
            assertFalse(page.navigation.isExpanded("About"));
            if (toolbar) SettingsL10nTest.backOf(dialog).performClick();
            else shown.onBackPressed();
            ShadowLooper.idleMainLooper();
            assertFalse("Back with every section folded kept the settings open", shown.isShowing());
            assertFalse(controller.get().isFinishing());
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void sectionChangesAndSearchClearKeepTheVisibleRowAndExpandedSections() {
        Object root = org.robolectric.util.ReflectionHelpers.callInstanceMethod(
                dialog.getDialog().getWindow().getDecorView(), "getViewRootImpl");
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(root, "ensureTouchMode",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, true));
        try {
            layout(dialog.getView(), 1200);
            assertTrue(list().isInTouchMode());
            // Every section folded, so opening one can't fold the row in view (#368), with Opening
            // Facebook's header scrolled off above it.
            page.navigation.navigate("");
            layout(dialog.getView(), 1200);
            list().setSelectionFromTop(position("section_Opening Facebook") + 3, -24);
            layout(dialog.getView(), 1200);
            Preference anchor = (Preference) list().getItemAtPosition(list().getFirstVisiblePosition());
            assertTrue(list().getFirstVisiblePosition() > position("section_Opening Facebook"));
            int offset = list().getChildAt(0).getTop();
            tap("section_Opening Facebook");
            assertTrue(page.navigation.isExpanded("Opening Facebook"));
            // Source preference updates can arrive before the new expansion has laid out.
            ((android.widget.BaseAdapter) page.getPreferenceScreen().getRootAdapter()).notifyDataSetChanged();
            layout(dialog.getView(), 1200);
            assertTrue(anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals(offset, list().getChildAt(0).getTop());
            tap("section_Opening Facebook");
            layout(dialog.getView(), 1200);
            assertTrue(anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals(offset, list().getChildAt(0).getTop());
            findSearch(dialog.getView()).setText("other apps");
            assertTrue(contains(Settings.DOWNLOAD_COMPATIBLE.key));
            assertFalse(page.navigation.isExpanded("Downloads"));
            assertTrue(page.navigation.back());
            layout(dialog.getView(), 1200);
            assertFalse(page.navigation.isExpanded("Opening Facebook"));
            assertFalse(page.navigation.isExpanded("Downloads"));
            assertTrue(anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals(offset, list().getChildAt(0).getTop());
        } finally {
            org.robolectric.util.ReflectionHelpers.callInstanceMethod(root, "ensureTouchMode",
                    org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, false));
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void resumeAndUndoKeepTheScrolledFeedControlInPlace() {
        // Resume and Undo are on the status card, which shows while paused.
        BaseSettings.PAUSED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        recreate();
        forceTouchMode(true);
        try {
            page.navigation.navigate("News feed");
            layout(dialog.getView(), 1200);
            assertTrue(list().isInTouchMode());
            list().setSelectionFromTop(position(Settings.HIDE_FEED_REELS.key), -24);
            layout(dialog.getView(), 1200);
            Preference anchor = (Preference) list().getItemAtPosition(list().getFirstVisiblePosition());
            assertTrue(anchor == page.findPreference(Settings.HIDE_FEED_REELS.key));
            int offset = list().getChildAt(0).getTop();
            assertTrue(BaseSettings.PAUSED.savedValue());
            assertEquals("Resume", statusAction().getText().toString());
            statusAction().performClick();
            ShadowLooper.idleMainLooper();
            layout(dialog.getView(), 1200);
            assertFalse(BaseSettings.PAUSED.savedValue());
            assertTrue(page.navigation.isExpanded("News feed"));
            assertTrue("Resume changed the visible control",
                    anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals("Resume moved the visible control", offset, list().getChildAt(0).getTop());
            assertEquals("Undo", statusAction().getText().toString());
            statusAction().performClick();
            ShadowLooper.idleMainLooper();
            layout(dialog.getView(), 1200);
            assertTrue(BaseSettings.PAUSED.savedValue());
            assertTrue("Undo changed the visible control",
                    anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals("Undo moved the visible control", offset, list().getChildAt(0).getTop());
        } finally {
            forceTouchMode(false);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h600dp-night-xhdpi")
    public void changingDownloadsChildrenKeepsTheScrolledCommentsControlInPlace() {
        Preference child = page.findPreference(Settings.DOWNLOAD_COMPATIBLE.key);
        PreferenceCategory downloads = (PreferenceCategory) child.getParent();
        int children = downloads.getPreferenceCount();
        forceTouchMode(true);
        try {
            page.navigation.navigate("Downloads");
            page.navigation.navigate("Comments");
            layout(dialog.getView(), 1200);
            assertTrue(list().isInTouchMode());
            list().setSelectionFromTop(position(Settings.COMMENT_ORDER.key), -24);
            layout(dialog.getView(), 1200);
            Preference anchor = (Preference) list().getItemAtPosition(list().getFirstVisiblePosition());
            assertTrue(anchor == page.findPreference(Settings.COMMENT_ORDER.key));
            int offset = list().getChildAt(0).getTop();
            assertTrue(downloads.removePreference(child));
            ShadowLooper.idleMainLooper();
            layout(dialog.getView(), 1200);
            assertEquals(children - 1, downloads.getPreferenceCount());
            assertTrue("removing an earlier child changed the visible control",
                    anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals("removing an earlier child moved Comments", offset, list().getChildAt(0).getTop());
            assertTrue(downloads.addPreference(child));
            ShadowLooper.idleMainLooper();
            layout(dialog.getView(), 1200);
            assertEquals(children, downloads.getPreferenceCount());
            assertTrue("adding an earlier child changed the visible control",
                    anchor == list().getItemAtPosition(list().getFirstVisiblePosition()));
            assertEquals("adding an earlier child moved Comments", offset, list().getChildAt(0).getTop());
            assertFalse(page.navigation.isExpanded("Downloads"));
            assertTrue(page.navigation.isExpanded("Comments"));
        } finally {
            if (child.getParent() != downloads) downloads.addPreference(child);
            forceTouchMode(false);
        }
    }

    @Test public void visibleNavigationAndSearchKeepTheirAccessibilityRoles() {
        layout(dialog.getView());
        assertTrue(findHeading(dialog.getView()).createAccessibilityNodeInfo().isHeading());
        // The first section on the home page, under the group chips.
        View feed = list().getChildAt(position("section_News feed") - list().getFirstVisiblePosition());
        assertEquals(android.widget.Button.class.getName(), feed.createAccessibilityNodeInfo().getClassName());
        assertTrue(feed.createAccessibilityNodeInfo().isHeading());
        assertTrue(feed.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null));
        assertTrue(page.navigation.isExpanded("News feed"));
        assertTrue(contains(Settings.HIDE_FEED_REELS.key));
        findSearch(dialog.getView()).setText("Tap to play");
        layout(dialog.getView());
        // Other rows' text holds every word too (the Reels map's autoplay line, Open feed videos on their own),
        // so the switch is found by its key and scrolled to, not taken from its place.
        int tapToPlay = position(Settings.TAP_TO_PLAY.key);
        assertTrue("search lost Tap to play", tapToPlay >= 0);
        list().setSelectionFromTop(tapToPlay, 0);
        layout(dialog.getView());
        View toggle = list().getChildAt(tapToPlay - list().getFirstVisiblePosition());
        assertEquals(android.widget.Switch.class.getName(), toggle.createAccessibilityNodeInfo().getClassName());
        assertTrue(toggle.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, null));
        assertTrue(Settings.TAP_TO_PLAY.savedValue());
    }

    @Test public void accordionHeadersExposeAndPerformTheirCurrentExpandedAction() {
        layout(dialog.getView());
        String key = "section_News feed";
        View header = visibleRow(key);
        android.view.accessibility.AccessibilityNodeInfo closed = header.createAccessibilityNodeInfo();
        assertTrue(closed.isHeading());
        assertEquals(android.widget.Button.class.getName(), String.valueOf(closed.getClassName()));
        assertNotNull(closed.getCollectionItemInfo());
        assertNotNull(closed.getStateDescription());
        assertFalse(closed.getStateDescription().toString().isEmpty());
        assertTrue(closed.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND));
        assertFalse(closed.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE));
        assertTrue(header.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND, null));
        layout(dialog.getView());
        assertTrue(page.navigation.isExpanded("News feed"));
        header = visibleRow(key);
        assertTrue(header.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND, null));
        assertTrue("an explicit Expand toggled the section closed", page.navigation.isExpanded("News feed"));
        android.view.accessibility.AccessibilityNodeInfo opened = header.createAccessibilityNodeInfo();
        assertTrue(opened.isHeading());
        assertNotEquals(closed.getStateDescription(), opened.getStateDescription());
        assertTrue(opened.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE));
        assertFalse(opened.getActionList().contains(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND));
        assertTrue(header.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_COLLAPSE, null));
        layout(dialog.getView());
        assertFalse(page.navigation.isExpanded("News feed"));
        assertFalse(contains(Settings.HIDE_FEED_REELS.key));
        assertEquals(closed.getStateDescription(), visibleRow(key).createAccessibilityNodeInfo().getStateDescription());
    }

    /** All pages are rendered with the same viewport as the design reference. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void renderEveryPageAndSearchOffscreen() throws Exception {
        renderPagesAndSearch("");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void renderEveryPageAndSearchInMaterialDarkOffscreen() throws Exception {
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        materialYouSwitchedOn();
        recreate();
        assertFalse(ScreenColors.shown.light);
        renderPagesAndSearch("material-dark-");
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h844dp-notnight-xhdpi")
    public void renderEveryPageAndSearchInMaterialLightOffscreen() throws Exception {
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        materialYouSwitchedOn();
        recreate();
        assertTrue(ScreenColors.shown.light);
        renderPagesAndSearch("material-light-");
    }

    private void renderPagesAndSearch(String prefix) throws Exception {
        page.navigation.navigate("");
        capture(prefix + "00-overview");
        for (Preference section : page.sections()) {
            page.navigation.navigate("");
            page.navigation.open(section);
            String name = section.getTitle().toString().toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", "-");
            capture(prefix + name);
            assertMainToolbar();
            if ("pause-backup-and-diagnostics".equals(name)) {
                View header = visibleRow("section_Pause, backup and diagnostics");
                TextView title = header.findViewById(android.R.id.title);
                assertTrue("A long category heading must fit or wrap without shrinking",
                        title.getPaint().measureText(title.getText().toString()) <= title.getWidth()
                                - title.getCompoundPaddingLeft() - title.getCompoundPaddingRight()
                                || title.getLineCount() > 1);
            }
            assertUncutText(dialog.getView());
            PreferenceCategory category = (PreferenceCategory) section;
            Preference last = category.getPreference(category.getPreferenceCount() - 1);
            int lastRow = indexOf(last);
            list().setSelection(lastRow);
            capture(prefix + name + "-end");
            assertTrue("the last setting is reachable on " + section.getTitle(),
                    lastRow >= list().getFirstVisiblePosition() && lastRow <= list().getLastVisiblePosition());
            assertUncutText(dialog.getView());
        }
        page.navigation.navigate("");
        list().setSelection(list().getCount() - 1);
        capture(prefix + "bottom");
        assertMainToolbar();
        page.navigation.navigate("");
        page.navigation.navigate("Playback");
        page.navigation.navigate("Downloads");
        capture(prefix + "one-expanded");
        assertFalse("the section open before stayed open (#368)", page.navigation.isExpanded("Playback"));
        assertTrue(page.navigation.isExpanded("Downloads"));
        page.navigation.navigate("");
        findSearch(dialog.getView()).setText("video");
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        capture(prefix + "search-results");
        findSearch(dialog.getView()).setText("noSuchSetting987654");
        ShadowLooper.idleMainLooper(1, java.util.concurrent.TimeUnit.SECONDS);
        capture(prefix + "search-empty");
        page.navigation.navigate("");
        page.navigation.navigate("Downloads");
        ValueRows.QualityRow quality = (ValueRows.QualityRow) page.findPreference(Settings.DOWNLOAD_QUALITY.key);
        quality.showDialog(null);
        captureDialog(prefix + "dialog-quality", (AlertDialog) quality.getDialog());
        quality.getDialog().dismiss();
        ValueRows.FolderRow folder = (ValueRows.FolderRow) page.findPreference(Settings.SAVE_FOLDER.key);
        folder.showDialog(null);
        captureDialog(prefix + "dialog-folder", (AlertDialog) folder.getDialog());
        folder.getDialog().dismiss();
        ValueRows.FileNameRow name = (ValueRows.FileNameRow) page.findPreference(Settings.FILENAME_TEMPLATE.key);
        name.showDialog(null);
        captureDialog(prefix + "dialog-file-name", (AlertDialog) name.getDialog());
        name.getDialog().dismiss();
        page.navigation.navigate("");
        page.navigation.navigate("Pause, backup and diagnostics");
        Preference export = page.findPreference("action_export_diagnostic_report");
        export.getOnPreferenceClickListener().onPreferenceClick(export);
        AlertDialog report = (AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        captureDialog(prefix + "dialog-report", report);
        report.dismiss();
        page.pendingImport = SettingsBackup.parse("{\"format\":\"hushfacebook-settings\",\"schema\":1,\"settings\":{\"hushfacebook_tap_to_play\":false}}").toBundle();
        SettingsBackupPreference.onPageResumed(page);
        captureDialog(prefix + "dialog-import", page.importPreview);
        page.importPreview.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        page.navigation.navigate("");
        page.navigation.navigate("About");
        PreferenceCategory about = (PreferenceCategory) page.sections().get(page.sections().size() - 1);
        Preference licenses = null;
        for (int i = 0; i < about.getPreferenceCount(); i++) {
            if ("Licenses".contentEquals(about.getPreference(i).getTitle())) licenses = about.getPreference(i);
        }
        assertNotNull("About has no Licenses row", licenses);
        licenses.getOnPreferenceClickListener().onPreferenceClick(licenses);
        AlertDialog notice = (AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        captureDialog(prefix + "dialog-licenses", notice);
        notice.dismiss();
        renderControlStates(prefix);
    }

    private void renderControlStates(String prefix) throws Exception {
        page.navigation.navigate("");
        EditText search = findSearch(dialog.getView());
        search.setText("");
        search.requestFocus();
        capture(prefix + "state-search-focused");
        search.clearFocus();
        page.navigation.navigate("Opening Facebook");
        capture(prefix + "state-dependent-disabled");
        page.navigation.navigate("");
        page.navigation.navigate("Downloads");
        ValueRows.QualityRow quality = (ValueRows.QualityRow) page.findPreference(Settings.DOWNLOAD_QUALITY.key);
        quality.showDialog(null);
        AlertDialog choices = (AlertDialog) quality.getDialog();
        int checked = choices.getListView().getCheckedItemPosition();
        ShadowLooper.idleMainLooper();
        Object choiceRoot = org.robolectric.util.ReflectionHelpers.callInstanceMethod(
                choices.getWindow().getDecorView(), "getViewRootImpl");
        assertNotNull("the choice window has not attached", choiceRoot);
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(choiceRoot, "ensureTouchMode",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, false));
        assertFalse("directional navigation is still in touch mode", choices.getListView().isInTouchMode());
        assertTrue(choices.getListView().requestFocus());
        choices.getListView().dispatchKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        choices.getListView().dispatchKeyEvent(new android.view.KeyEvent(
                android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN));
        captureDialog(prefix + "state-choice-focused", choices);
        assertTrue("the choice list lost navigation focus", choices.getListView().hasFocus());
        assertNotNull("no choice has navigation focus", choices.getListView().getSelectedView());
        assertTrue("the focused choice has no selected state", choices.getListView().getSelectedView().isSelected());
        assertEquals("moving focus must not change the saved choice", checked,
                choices.getListView().getCheckedItemPosition());
        choices.dismiss();
        ValueRows.FolderRow folder = (ValueRows.FolderRow) page.findPreference(Settings.SAVE_FOLDER.key);
        folder.showDialog(null);
        AlertDialog editor = (AlertDialog) folder.getDialog();
        folder.getEditText().requestFocus();
        captureDialog(prefix + "state-field-focused", editor);
        folder.getEditText().clearFocus();
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        captureDialog(prefix + "state-save-disabled", editor);
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
        assertTrue(editor.getButton(AlertDialog.BUTTON_POSITIVE).requestFocusFromTouch());
        captureDialog(prefix + "state-save-focused", editor);
        assertTrue(editor.getButton(AlertDialog.BUTTON_POSITIVE).hasFocus());
        editor.dismiss();
        int save = app.morphe.extension.facebook.download.SavesForTests.begin(controller.get().getApplicationContext(), true);
        try {
            app.morphe.extension.facebook.download.SavesForTests.joining(save);
            capture(prefix + "state-save-joining");
            assertTrue(app.morphe.extension.facebook.download.SavesForTests.publishing(save));
            capture(prefix + "state-save-publishing");
        } finally { app.morphe.extension.facebook.download.SavesForTests.end(save); }
        capture(prefix + "state-save-failed");
        page.navigation.navigate("");
        page.navigation.navigate("News feed");
        ValueRows.SourcesRow sources = (ValueRows.SourcesRow) page.findPreference(Settings.HIDDEN_SOURCES.key);
        sources.showDialog(null);
        sources.getEditText().setText(new String(new char[app.morphe.extension.facebook.feed.PostSources.MAX_LENGTH + 1]).replace('\0', 'x'));
        AlertDialog sourceEditor = (AlertDialog) sources.getDialog();
        sourceEditor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue("a rejected draft must stay open", sourceEditor.isShowing());
        captureDialog(prefix + "state-sources-invalid", sourceEditor);
        sourceEditor.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        page.navigation.navigate("");
        page.navigation.navigate("Appearance");
        capture(prefix + "state-font-choice");
        page.navigation.navigate("");
        page.navigation.navigate("Pause, backup and diagnostics");
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        app.morphe.extension.shared.settings.preference.LogBufferManager.registerReportSection(
                new app.morphe.extension.shared.settings.preference.LogBufferManager.ReportSection() {
                    @Override public String title() { return "VISUAL CHECK"; }
                    @Override public List<String> lines() {
                        entered.countDown();
                        try {
                            if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS))
                                throw new IllegalStateException("export capture did not release its worker");
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(interrupted);
                        }
                        return java.util.Collections.emptyList();
                    }
                });
        Preference export = page.findPreference("action_export_diagnostic_report");
        export.getOnPreferenceClickListener().onPreferenceClick(export);
        AlertDialog chooser = (AlertDialog) org.robolectric.shadows.ShadowDialog.getLatestDialog();
        try {
            chooser.getListView().performItemClick(null, 0, 0);
            assertTrue("report worker never entered", entered.await(10, java.util.concurrent.TimeUnit.SECONDS));
            assertFalse(export.isEnabled());
            capture(prefix + "state-report-copying");
        } finally { release.countDown(); chooser.dismiss(); }
        app.morphe.extension.shared.Utils.awaitBackgroundTasksForTests();
        ShadowLooper.idleMainLooper();
        assertTrue(export.isEnabled());
        capture(prefix + "state-report-copied");
    }

    @Test public void fileNameExampleUsesTheSameFormatterAndCancelKeepsTheSavedTemplate() {
        ValueRows.FileNameRow name = (ValueRows.FileNameRow) page.findPreference(Settings.FILENAME_TEMPLATE.key);
        String before = Settings.FILENAME_TEMPLATE.savedValue();
        name.showDialog(null);
        name.getEditText().setText("Example_{video_id}");
        assertEquals("Example_123456.mp4", ValueRows.FileNameRow.previewName("Example_{video_id}", new java.util.Date(0), false));
        ((AlertDialog) name.getDialog()).getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(before, Settings.FILENAME_TEMPLATE.savedValue());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "ar-rXB-ldrtl-w390dp-h844dp-night-xhdpi")
    public void largeRightToLeftPagesKeepTheirCompleteText() throws Exception {
        org.robolectric.RuntimeEnvironment.setFontScale(2f);
        try {
            recreate();
            capture("large-rtl-overview");
            for (Preference section : page.sections()) {
                page.navigation.navigate("");
                page.navigation.open(section);
                layout(dialog.getView());
                assertUncutText(dialog.getView());
            }
            capture("large-rtl-about");
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f);
        }
    }

    /**
     * Brazilian Portuguese runs longer than English (PR #15's wording). Every page still wraps its
     * whole text at twice the text size, and the table is the one on screen.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "pt-rBR-w390dp-h844dp-night-xhdpi")
    public void brazilianPortuguesePagesKeepTheirCompleteText() throws Exception {
        assertEquals("Feed de not\u00edcias", String.valueOf(page.sections().get(1).getTitle()));
        capture("pt-br-overview");
        page.navigation.navigate("News feed");
        capture("pt-br-news-feed");
        org.robolectric.RuntimeEnvironment.setFontScale(2f);
        try {
            recreate();
            for (Preference section : page.sections()) {
                page.navigation.navigate("");
                page.navigation.open(section);
                layout(dialog.getView());
                assertUncutText(dialog.getView());
            }
            page.navigation.navigate("");
            page.navigation.navigate("News feed");
            capture("pt-br-large-news-feed");
            page.navigation.navigate("");
            page.navigation.navigate("Reels and Watch");
            capture("pt-br-large-reels");
            page.navigation.navigate("");
            page.navigation.navigate("Pause, backup and diagnostics");
            capture("pt-br-large-pause");
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1f);
        }
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w390dp-h844dp-notnight-xhdpi")
    public void lightThemeUsesTheSameNavigationAndReadableRows() throws Exception {
        controller.close();
        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        assertTrue(ScreenColors.shown.light);
        capture("light-overview");
        page.navigation.navigate("Downloads");
        capture("light-downloads");
        assertUncutText(dialog.getView());
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void recoveryKeepsRetryAndBackVisible() throws Exception {
        dialog.dismiss();
        controller.get().getFragmentManager().executePendingTransactions();
        HushfacebookPreferenceFragment.failNextInitialization = new IllegalStateException("render recovery");
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
        capture("recovery");
        assertNull(page.navigation);
        assertEquals(3, list().getCount());
        assertUncutText(dialog.getView());
    }

    private static void assertUncutText(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof android.widget.TextView && !(view instanceof EditText)) {
            android.text.Layout text = ((android.widget.TextView) view).getLayout();
            if (text != null) for (int line = 0; line < text.getLineCount(); line++) assertEquals(0, text.getEllipsisCount(line));
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) assertUncutText(group.getChildAt(i));
        }
    }

    private void captureDialog(String name, AlertDialog modal) throws Exception {
        assertNotNull(modal);
        layout(dialog.getView());
        ShadowLooper.idleMainLooper();
        View content = modal.getWindow().getDecorView();
        assertTrue(content.getWidth() > 0 && content.getHeight() > 0);
        Bitmap image = Bitmap.createBitmap(780, 1688, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(image);
        dialog.getView().draw(canvas);
        canvas.drawColor(0x99000000);
        canvas.translate((780 - content.getWidth()) / 2f, (1688 - content.getHeight()) / 2f);
        content.draw(canvas);
        writeCapture(image, name);
        image.recycle();
    }

    private void capture(String name) throws Exception {
        File folder = new File("build/reports/settings-design");
        assertTrue(folder.isDirectory() || folder.mkdirs());
        View root = dialog.getView();
        layout(root);
        Bitmap image = Bitmap.createBitmap(780, 1688, Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(image));
        writeCapture(image, name);
        image.recycle();
    }

    private static void writeCapture(Bitmap image, String name) throws Exception {
        File folder = new File("build/reports/settings-design");
        File sdk = new File(folder, "sdk-" + android.os.Build.VERSION.SDK_INT);
        assertTrue(sdk.isDirectory() || sdk.mkdirs());
        // The flat names remain convenient for documentation. Each SDK also keeps its own proof.
        for (File file : new File[]{new File(folder, name + ".png"), new File(sdk, name + ".png")}) {
            try (FileOutputStream out = new FileOutputStream(file)) {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
            }
        }
    }

    private static void layout(View root) {
        layout(root, 1688);
    }

    private static void layout(View root, int height) {
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, height);
        ShadowLooper.idleMainLooper();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, height);
    }

    /**
     * Issue #214: with AMOLED and no Material You, Appearance has the Light background color row
     * next to Background color. Save turns down a color too dark for light mode's text with the
     * dialog still open, and keeps a light one in capitals. With Material You neither row shows.
     */
    @Test
    public void appearanceHasTheLightBackgroundRowWithoutMaterialYou() {
        try {
            page.navigation.navigate("Appearance");
            assertNotNull("the dark row", page.findPreference(Settings.AMOLED_BACKGROUND.key));
            ValueRows.BackgroundRow light = (ValueRows.BackgroundRow) page.findPreference(Settings.AMOLED_LIGHT_BACKGROUND.key);
            assertNotNull(light);
            assertEquals("Light background color", light.getTitle().toString());
            assertEquals("Uses Facebook's own white. Type a color code to change it.", light.getSummary().toString());

            light.showDialog(null);
            AlertDialog editor = (AlertDialog) light.getDialog();
            light.getEditText().setText("#2D88FF");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            ShadowLooper.idleMainLooper();
            assertTrue("a refused color keeps the dialog open", editor.isShowing());
            assertEquals("", Settings.AMOLED_LIGHT_BACKGROUND.savedValue());

            light.getEditText().setText("fff8e7");
            editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            ShadowLooper.idleMainLooper();
            assertFalse(editor.isShowing());
            assertEquals("#FFF8E7", Settings.AMOLED_LIGHT_BACKGROUND.savedValue());
            assertTrue(light.getSummary().toString(), light.getSummary().toString().contains("#FFF8E7"));

            PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
            recreate();
            page.navigation.navigate("Appearance");
            assertNull(page.findPreference(Settings.AMOLED_LIGHT_BACKGROUND.key));
            assertNull(page.findPreference(Settings.AMOLED_BACKGROUND.key));
        } finally {
            Settings.AMOLED_LIGHT_BACKGROUND.resetToDefault();
        }
    }

    /**
     * Issue #704: with AMOLED in the build, Appearance has its switch, on by default, so going back
     * to Facebook's own dark gray needs no new patch. Material You keeps the theme on and hides the
     * switch, and a build without the theme has none.
     */
    @Test
    public void appearanceHasTheAmoledSwitchWithoutMaterialYou() {
        page.navigation.navigate("Appearance");
        Preference amoled = page.findPreference(Settings.AMOLED_BLACK.key);
        assertNotNull("the AMOLED switch", amoled);
        assertEquals("AMOLED black theme", amoled.getTitle().toString());
        assertTrue(amoled.getSummary().toString(), amoled.getSummary().toString().contains("Facebook's own dark gray"));
        assertTrue("on by default", ((SwitchPreference) amoled).isChecked());

        PatchFamily.inBuildForTests.add(PatchFamily.MATERIAL_YOU_THEME);
        recreate();
        page.navigation.navigate("Appearance");
        assertNull("Material You keeps the theme on", page.findPreference(Settings.AMOLED_BLACK.key));

        PatchFamily.inBuildForTests.remove(PatchFamily.MATERIAL_YOU_THEME);
        PatchFamily.inBuildForTests.remove(PatchFamily.AMOLED_THEME);
        recreate();
        page.navigation.navigate("Appearance");
        assertNull("a build without the theme", page.findPreference(Settings.AMOLED_BLACK.key));
    }

    /**
     * #683: Search has the group order switch, off, only when the patch is in. #715: it says a later
     * page's groups go in among the ones not reached yet, as they do.
     */
    @Test
    public void searchHasTheBiggestGroupsFirstSwitch() {
        page.navigation.navigate("Search");
        Preference groups = page.findPreference(Settings.SORT_GROUP_SEARCH.key);
        assertNotNull("the group order switch", groups);
        assertEquals("Biggest groups first", groups.getTitle().toString());
        assertTrue(groups.getSummary().toString(), groups.getSummary().toString().contains("among the ones you haven't reached yet"));
        assertFalse("off by default", ((SwitchPreference) groups).isChecked());

        PatchFamily.inBuildForTests.remove(PatchFamily.GROUP_SEARCH_ORDER);
        recreate();
        page.navigation.navigate("Search");
        assertNull("a build without the patch", page.findPreference(Settings.SORT_GROUP_SEARCH.key));
    }

    /** D#763: News feed has the switch and the order it works with, Facebook's until one is picked, only with the patch in. */
    @Test
    public void theNewsFeedPageHasTheGroupOrderAndItsSwitch() {
        page.navigation.navigate("News feed");
        Preference toggle = page.findPreference(Settings.DEFAULT_GROUP_ORDER.key);
        assertNotNull("the group order switch", toggle);
        assertEquals("Default group order", toggle.getTitle().toString());
        assertFalse("off by default", ((SwitchPreference) toggle).isChecked());
        ListPreference order = (ListPreference) page.findPreference(Settings.GROUP_ORDER.key);
        assertNotNull("the order", order);
        assertEquals(Arrays.asList("Facebook's choice", "Most relevant", "Recent activity", "New posts"),
                Arrays.asList(order.getEntries()));
        assertEquals("Groups open in the order Facebook picks.", order.getSummary().toString());
        order.setValue("NEW_POSTS");
        assertEquals("Groups open sorted by New posts, where the group offers it.", order.getSummary().toString());

        PatchFamily.inBuildForTests.remove(PatchFamily.DEFAULT_GROUP_ORDER);
        recreate();
        page.navigation.navigate("News feed");
        assertNull("a build without the patch", page.findPreference(Settings.DEFAULT_GROUP_ORDER.key));
        assertNull("a build without the patch", page.findPreference(Settings.GROUP_ORDER.key));
    }

    private void recreate() {
        controller.recreate();
        ShadowLooper.idleMainLooper();
        dialog = (SettingsDialog) controller.get().getFragmentManager().findFragmentByTag("hushfacebook_settings");
        assertNotNull(dialog);
        page = page(dialog);
    }

    private void reopenOn(String state) {
        if (dialog != null && dialog.isAdded()) dialog.dismissAllowingStateLoss();
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        dialog = SettingsDialog.onPage(state);
        dialog.show(controller.get().getFragmentManager(), "hushfacebook_settings");
        controller.get().getFragmentManager().executePendingTransactions();
        ShadowLooper.idleMainLooper();
        page = page(dialog);
    }

    private void reopenFromRestart() {
        String state = app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart
                .takeFresh(Setting.preferences.preferences, android.os.SystemClock.elapsedRealtime());
        assertNotNull("restart did not save where settings was", state);
        assertNull("restart state was not consumed", app.morphe.extension.shared.settings.preference.ReopenSettingsAfterRestart
                .takeFresh(Setting.preferences.preferences, android.os.SystemClock.elapsedRealtime()));
        app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment.restartPending.clear();
        reopenOn(state);
    }

    /** The main page's bar, with its search folded behind the bar's button unless a search is typed. */
    private void assertMainToolbar() {
        assertEquals("Hushfacebook", findHeading(dialog.getView()).getText().toString());
        EditText search = findSearch(dialog.getView());
        assertEquals(search.length() > 0 ? View.VISIBLE : View.GONE, ((View) search.getParent()).getVisibility());
    }

    /** The green Tap to apply changes button under the page. */
    private View restartBar() {
        View bar = dialog.getView().findViewWithTag(SettingsDialog.RESTART_BAR);
        assertNotNull("no green button under the page", bar);
        return bar;
    }

    private boolean restartShown() {
        return restartBar().getVisibility() == View.VISIBLE;
    }

    private void tapRestart() {
        assertTrue("nothing waits on a restart", restartShown());
        assertTrue(restartBar().performClick());
        ShadowLooper.idleMainLooper();
    }

    private void forceTouchMode(boolean touch) {
        Object root = org.robolectric.util.ReflectionHelpers.callInstanceMethod(
                dialog.getDialog().getWindow().getDecorView(), "getViewRootImpl");
        org.robolectric.util.ReflectionHelpers.callInstanceMethod(root, "ensureTouchMode",
                org.robolectric.util.ReflectionHelpers.ClassParameter.from(boolean.class, touch));
    }

    private void assertVisible(String key) {
        int row = position(key);
        assertTrue(key + " is off screen at " + row + " of " + list().getFirstVisiblePosition() + ".."
                        + list().getLastVisiblePosition(),
                row >= list().getFirstVisiblePosition() && row <= list().getLastVisiblePosition());
    }

    private View visibleRow(String key) {
        assertVisible(key);
        return list().getChildAt(position(key) - list().getFirstVisiblePosition());
    }

    private int indexOf(Preference row) {
        for (int i = 0; i < list().getCount(); i++) if (row == list().getItemAtPosition(i)) return i;
        throw new AssertionError("No visible preference " + row.getTitle());
    }

    private List<String> categoryTitles(String title) {
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) {
            Preference row = (Preference) list().getItemAtPosition(i);
            if (row.getParent() != null && row.getParent().getTitle() != null
                    && title.contentEquals(row.getParent().getTitle()))
                titles.add(String.valueOf(row.getTitle()));
        }
        return titles;
    }

    private static HushfacebookPreferenceFragment page(SettingsDialog dialog) {
        return (HushfacebookPreferenceFragment) dialog.getChildFragmentManager().findFragmentById(SettingsDialog.CONTAINER_ID);
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private boolean contains(String key) {
        return position(key) >= 0;
    }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(((Preference) list().getItemAtPosition(i)).getKey())) return i;
        }
        return -1;
    }

    private List<String> titles() {
        List<String> titles = new ArrayList<>();
        for (int i = 0; i < list().getCount(); i++) titles.add(String.valueOf(((Preference) list().getItemAtPosition(i)).getTitle()));
        return titles;
    }

    private static Map<String, Object> savedValues() {
        Map<String, Object> values = new TreeMap<>();
        for (Setting<?> setting : Setting.allLoadedSettings()) values.put(setting.key, setting.savedValue());
        return values;
    }

    private void tap(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (!key.equals(((Preference) list().getItemAtPosition(i)).getKey())) continue;
            View row = list().getAdapter().getView(i, null, list());
            assertTrue(list().performItemClick(row, i, list().getAdapter().getItemId(i)));
            ShadowLooper.idleMainLooper();
            return;
        }
        fail("No visible row " + key);
    }

    private static void installSelf(Signature certificate) {
        install(RuntimeEnvironment.getApplication().getPackageName(), certificate);
    }

    private static void install(String packageName, Signature certificate) {
        Context context = RuntimeEnvironment.getApplication();
        ShadowPackageManager packages = shadowOf(context.getPackageManager());
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = info.packageName;
        app.uid = Process.myUid();
        info.applicationInfo = app;
        SigningInfo signing = new SigningInfo();
        ((ShadowSigningInfo) Shadow.extract(signing)).setSignatures(new Signature[]{certificate});
        info.signingInfo = signing;
        packages.installPackage(info);
    }

    private static Signature metaCertificate() {
        Context context = RuntimeEnvironment.getApplication();
        PackageInfo info = new PackageInfo();
        info.packageName = context.getPackageName();
        ApplicationInfo app = new ApplicationInfo();
        app.packageName = info.packageName;
        app.uid = Process.myUid();
        info.applicationInfo = app;
        return FacebookSignature.originalSigners(info).get(0);
    }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findSearch(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
