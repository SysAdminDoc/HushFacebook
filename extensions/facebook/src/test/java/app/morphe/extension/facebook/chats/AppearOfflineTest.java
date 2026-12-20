/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.chats;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Appear offline (#452): only your own status is held back. What Facebook reports for you goes out
 * as away, and every other answer, other people's status included, goes through as it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AppearOfflineTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Facebook's PresenceStatus, by its kept constant names. */
    enum PresenceStatus { OFFLINE, ACTIVE, IDLE, DISABLED }

    @Before
    public void turnTheSwitchOn() {
        Settings.APPEAR_OFFLINE.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.APPEAR_OFFLINE.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.APPEAR_OFFLINE + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndOnReportsYouAsAway() {
        assertFalse("the switch starts off", Settings.APPEAR_OFFLINE.defaultValue);
        assertFalse(AppearOffline.selfReport(true));
        assertSame(PresenceStatus.IDLE, AppearOffline.presenceWrite(PresenceStatus.ACTIVE));
        assertFalse(AppearOffline.clientSetting(true));
        String line = statusLine();
        assertNotNull(String.join("\n", HookStatus.report()), line);
        assertTrue(line, line.contains(AppearOffline.SELF_REPORT_HELD + " 1"));
        assertTrue(line, line.contains(AppearOffline.PRESENCE_WRITE_HELD + " 1"));
        assertTrue(line, line.contains(AppearOffline.CLIENT_SETTING_HELD + " 1"));
    }

    /** One-way: nothing becomes "available", and no status other than your ACTIVE one changes. */
    @Test
    public void onlyYourActiveStatusChanges() {
        assertFalse(AppearOffline.selfReport(false));
        assertFalse(AppearOffline.clientSetting(false));
        assertSame(PresenceStatus.OFFLINE, AppearOffline.presenceWrite(PresenceStatus.OFFLINE));
        assertSame(PresenceStatus.IDLE, AppearOffline.presenceWrite(PresenceStatus.IDLE));
        assertSame(PresenceStatus.DISABLED, AppearOffline.presenceWrite(PresenceStatus.DISABLED));
        Object notAStatus = "ACTIVE";
        assertSame(notAStatus, AppearOffline.presenceWrite(notAStatus));
        assertSame(null, AppearOffline.presenceWrite(null));
    }

    @Test
    public void bothClientsReportAwayOnConnectEvenWithoutAPreferenceChange() {
        assertFalse(AppearOffline.connectionSetting(true));
        assertSame(Boolean.FALSE, AppearOffline.connectionSetting(Boolean.TRUE));
        assertFalse(AppearOffline.connectionSetting(false));
        assertSame(Boolean.FALSE, AppearOffline.connectionSetting(Boolean.FALSE));
        assertSame(null, AppearOffline.connectionSetting(null));
        assertTrue(Settings.APPEAR_OFFLINE.get());
        String line = statusLine();
        assertNotNull(line);
        assertTrue(line, line.contains(AppearOffline.CONNECTION_HELD + " 2"));
        assertFalse(line, line.contains(AppearOffline.CLIENT_SETTING_HELD));
    }

    @Test
    public void offOrPausedFacebookReportsYouAsItWould() {
        Settings.APPEAR_OFFLINE.save(false);
        assertTrue(AppearOffline.selfReport(true));
        assertSame(PresenceStatus.ACTIVE, AppearOffline.presenceWrite(PresenceStatus.ACTIVE));
        assertTrue(AppearOffline.clientSetting(true));
        assertTrue(AppearOffline.connectionSetting(true));
        assertSame(Boolean.TRUE, AppearOffline.connectionSetting(Boolean.TRUE));
        Settings.APPEAR_OFFLINE.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue(AppearOffline.selfReport(true));
        assertSame(PresenceStatus.ACTIVE, AppearOffline.presenceWrite(PresenceStatus.ACTIVE));
        assertTrue(AppearOffline.clientSetting(true));
        assertTrue(AppearOffline.connectionSetting(true));
        assertSame(Boolean.TRUE, AppearOffline.connectionSetting(Boolean.TRUE));
        PauseForTests.resume();
        assertFalse(AppearOffline.selfReport(true));
    }

    /** A status type with no IDLE goes out as it came, and the failure is counted. */
    @Test
    public void aStatusWithNoIdleGoesOutAsItCame() {
        assertSame(Lone.ACTIVE, AppearOffline.presenceWrite(Lone.ACTIVE));
    }

    enum Lone { ACTIVE }
}
