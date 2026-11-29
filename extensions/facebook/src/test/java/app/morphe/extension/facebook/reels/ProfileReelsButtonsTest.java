/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertFalse;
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
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/** Facebook's sort buttons on a profile's Reels tab (#232). */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProfileReelsButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        Settings.PROFILE_REELS_SORT_BUTTONS.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.NEWEST_REELS_FIRST + ":")) return line;
        }
        return "";
    }

    @Test
    public void offLeavesFacebooksAnswer() {
        assertFalse(Settings.PROFILE_REELS_SORT_BUTTONS.defaultValue);
        assertTrue(PatchFamily.NEWEST_REELS_FIRST.switches.contains(Settings.PROFILE_REELS_SORT_BUTTONS));
        assertFalse(ProfileReelsButtons.shown(false));
        assertTrue("where Facebook turned them on they stay", ProfileReelsButtons.shown(true));
        assertFalse(statusLine().contains(ProfileReelsButtons.SHOWN));
    }

    @Test
    public void onShowsTheButtons() {
        Settings.PROFILE_REELS_SORT_BUTTONS.save(true);
        assertTrue(ProfileReelsButtons.shown(false));
        assertTrue(ProfileReelsButtons.shown(true));
        assertTrue(statusLine().contains(ProfileReelsButtons.SHOWN + " 1"));
    }
}
