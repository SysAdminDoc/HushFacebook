/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Open photos at full size (#725): with its switch on, a photo query asks for up to 4096 pixels each
 * way. Off, paused or before the settings are ready, Facebook's own size stays.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FullSizePhotosTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.FULL_SIZE_PHOTOS.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void theSwitchStartsOffAndBelongsToItsPatch() {
        assertFalse("Open photos at full size doesn't start off", Settings.FULL_SIZE_PHOTOS.defaultValue);
        assertTrue(PatchFamily.PHOTO_DOWNLOAD.switches.contains(Settings.FULL_SIZE_PHOTOS));
        assertNull("off, a photo query asked for more", FullSizePhotos.side());
    }

    @Test
    public void onAPhotoQueryAsksForMoreThanFacebooksBoxAndIsCounted() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        assertEquals(Integer.valueOf(4096), FullSizePhotos.side());
        assertTrue("a decoded photo this size is past what Android draws",
                4L * FullSizePhotos.SIDE * FullSizePhotos.SIDE < 100L * 1024 * 1024);
        boolean counted = false;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PHOTO_DOWNLOAD + ":") && line.contains(FullSizePhotos.ASKED + " 1")) counted = true;
        }
        assertTrue("the bigger ask isn't in the report: " + HookStatus.report(), counted);
    }

    @Test
    public void pausedOrColdFacebooksSizeStays() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertNull("paused by " + reason + ", a photo query asked for more", FullSizePhotos.side());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertNull("a photo query asked for more before the settings were ready",
                FullSizePhotos.side()));
        assertEquals("on again after the pause", Integer.valueOf(4096), FullSizePhotos.side());
    }
}
