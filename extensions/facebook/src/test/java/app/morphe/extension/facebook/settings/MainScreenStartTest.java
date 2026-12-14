/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.os.SystemClock;
import android.view.View;

import com.facebook.katana.activity.FbMainTabActivity;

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
import org.robolectric.shadows.ShadowLooper;

import app.morphe.extension.facebook.navigation.TranslucentBarsForTests;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * #706: on one phone Facebook's start never ran the main process's part of the settings entry. The
 * report said the network count hadn't started and the push records weren't open, and the rounded
 * tab bar, See-through bars and the Home feed picture never came, since the tab bar's watch is
 * started there too. Facebook's main screen now runs that start when it opens without it.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MainScreenStartTest {
    private static final String LATE = "the main screen opened before the main process's start ran";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void logEvents() {
        // The report shows its events only with Debug logging on, as the reporter had it.
        BaseSettings.DEBUG_LOG_FILTERS.save("all");
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
    }

    @After public void restore() throws Exception {
        PatchFamilyForTests.reset();
        SettingsEntry.tabBarInBuildForTests = null;
        NetworkUsage.resetForTests(null);
        Utils.awaitBackgroundTasksForTests();
        BaseSettings.DEBUG.resetToDefault();
        LogBufferManager.clearLogBuffer();
    }

    /** The main screen opening with no start behind it gets the pill and the bars, and the count starts. */
    @Test public void theMainScreenRunsAStartThatNeverRan() {
        PatchFamilyForTests.carry(PatchFamily.BOTTOM_TAB_BAR);
        SettingsEntry.tabBarInBuildForTests = true;
        NetworkUsage.resetForTests(null);

        ActivityController<FbMainTabActivity> main = openMainScreen();

        View window = main.get().getWindow().getDecorView();
        assertTrue("the main screen got no pill and no bars", TranslucentBarsForTests.watched(window));
        String network = NetworkUsage.lines(SystemClock.elapsedRealtime()).get(0);
        assertFalse(network, network.startsWith("not counted"));
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains(LATE));
        main.pause().stop().destroy();
    }

    /**
     * A start that took this process for another of Facebook's (the second way the reporter's start
     * could have missed it) leaves the main part to the main screen too.
     */
    @Test public void aStartThatTookThisForAnotherProcessIsMadeUpByTheMainScreen() {
        PatchFamilyForTests.carry(PatchFamily.BOTTOM_TAB_BAR);
        SettingsEntry.tabBarInBuildForTests = true;
        Application app = RuntimeEnvironment.getApplication();
        ApplicationInfo info = app.getApplicationInfo();
        String declared = info.processName;
        info.processName = app.getPackageName() + ":quicksilver";
        try {
            SettingsEntry.onApplicationCreate(app);
        } finally {
            info.processName = declared;
        }

        ActivityController<FbMainTabActivity> main = openMainScreen();

        assertTrue("the main screen got no pill and no bars",
                TranslucentBarsForTests.watched(main.get().getWindow().getDecorView()));
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains(LATE + " (Facebook's start reached Hushfacebook"));
        main.pause().stop().destroy();
    }

    /** A start that ran isn't run a second time, and no other screen runs it. */
    @Test public void aStartThatRanIsLeftAlone() {
        PatchFamilyForTests.carry(PatchFamily.BOTTOM_TAB_BAR);
        SettingsEntry.tabBarInBuildForTests = true;
        Application app = RuntimeEnvironment.getApplication();
        ActivityController<Activity> other = Robolectric.buildActivity(Activity.class);
        SettingsEntry.onActivityCreate(other.get());
        other.setup();
        assertFalse("another screen ran the start", LogBufferManager.buildExportText().contains(LATE));

        SettingsEntry.onApplicationCreate(app);
        ActivityController<FbMainTabActivity> main = openMainScreen();

        assertTrue("the start's own watch gave the main screen no pill or bars",
                TranslucentBarsForTests.watched(main.get().getWindow().getDecorView()));
        assertFalse("the main screen ran a start that had run", LogBufferManager.buildExportText().contains(LATE));
        main.pause().stop().destroy();
        other.pause().stop().destroy();
    }

    /** The main screen as Facebook opens it, with the settings entry's hook first in its onCreate. */
    private static ActivityController<FbMainTabActivity> openMainScreen() {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class);
        SettingsEntry.onActivityCreate(main.get());
        main.setup();
        ShadowLooper.idleMainLooper();
        return main;
    }
}
