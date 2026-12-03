/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.theme.DarkMode;
import app.morphe.extension.facebook.theme.DarkModeForTests;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;

/**
 * Light tab bar in dark mode (#641): with the switch on and Facebook in dark mode, the tab bar's
 * colours are built from Facebook's light-mode context. Facebook's own stand in light mode, before
 * Facebook has said which mode it's in, with the switch off, paused, before the settings are ready
 * and when the switch can't be read.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LightTabBarTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        DarkModeForTests.forget();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.LIGHT_TAB_BAR_IN_DARK_MODE.resetToDefault();
        DarkModeForTests.forget();
        HookStatus.clear();
    }

    @Test
    public void theSwitchStartsOffInTheTabBarFamilyAndNeedsNoRestart() {
        assertFalse(Settings.LIGHT_TAB_BAR_IN_DARK_MODE.defaultValue);
        assertFalse("a change shows the next time Facebook picks the tab bar's colours", Settings.LIGHT_TAB_BAR_IN_DARK_MODE.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.LIGHT_TAB_BAR_IN_DARK_MODE));
        DarkMode.answer(true);
        assertFalse("the tab bar went light with the switch off", LightTabBar.lightTabBar());
    }

    @Test
    public void theTabBarGoesLightInDarkMode() {
        Settings.LIGHT_TAB_BAR_IN_DARK_MODE.save(true);
        DarkMode.answer(true);
        assertTrue("the tab bar kept Facebook's dark colours", LightTabBar.lightTabBar());
    }

    @Test
    public void lightModeAndAnUnansweredModeKeepFacebooksColours() {
        Settings.LIGHT_TAB_BAR_IN_DARK_MODE.save(true);
        assertFalse("the tab bar went light before Facebook said which mode it's in", LightTabBar.lightTabBar());
        DarkMode.answer(false);
        assertFalse("the tab bar was rebuilt light in light mode", LightTabBar.lightTabBar());
        DarkMode.answer(true);
        assertTrue("dark mode after light didn't take", LightTabBar.lightTabBar());
    }

    @Test
    public void facebooksColoursStandWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.LIGHT_TAB_BAR_IN_DARK_MODE.save(true);
        DarkMode.answer(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("the tab bar went light while paused", LightTabBar.lightTabBar());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertFalse("the tab bar went light before the settings were ready",
                LightTabBar.lightTabBar()));
    }

    @Test
    public void eachLightTabBarIsCounted() {
        Settings.LIGHT_TAB_BAR_IN_DARK_MODE.save(true);
        DarkMode.answer(true);
        LightTabBar.lightTabBar();
        LightTabBar.lightTabBar();
        DarkMode.answer(false);
        LightTabBar.lightTabBar();
        String line = line();
        assertNotNull("no " + FamilyNames.BOTTOM_TAB_BAR + " line: " + HookStatus.report(), line);
        assertTrue(line, line.contains(LightTabBar.KEPT_LIGHT + " 2"));
    }

    /** A switch that can't be read leaves Facebook's colours, and the report names the hook. */
    @Test
    public void aSwitchThatCantBeReadLeavesFacebooksColours() {
        DarkMode.answer(true);
        SettingReadsForTests.breakReads(Settings.LIGHT_TAB_BAR_IN_DARK_MODE);
        try {
            assertFalse("the tab bar went light with a switch that can't be read", LightTabBar.lightTabBar());
        } finally {
            SettingReadsForTests.mend(Settings.LIGHT_TAB_BAR_IN_DARK_MODE);
        }
        String missing = HookStatus.missing(FamilyNames.BOTTOM_TAB_BAR).toString();
        assertTrue(missing, missing.contains("a working '" + LightTabBar.HOOK + "' hook (it threw "
                + NullPointerException.class.getName() + ")"));
    }

    private static String line() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":") && line.contains(LightTabBar.KEPT_LIGHT)) return line;
        }
        return null;
    }
}
