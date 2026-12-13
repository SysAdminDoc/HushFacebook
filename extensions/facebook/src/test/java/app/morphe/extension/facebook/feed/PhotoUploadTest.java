/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.feed.PhotoUploadForTests.Mode;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Upload photos in HD (#725): with its switch on, a photo the feed uploads takes Facebook's own HD
 * path, up to 6144 pixels on the long side. A Story's photo (the DISABLED mode) and any mode it
 * doesn't know keep Facebook's choice, and a photo Facebook already sends in HD stays HD. Off,
 * paused or before the settings are ready, Facebook's flag goes on.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PhotoUploadTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.UPLOAD_PHOTOS_IN_HD.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PHOTO_UPLOAD_HD + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndBelongsToItsPatch() {
        assertFalse("Upload photos in HD doesn't start off", Settings.UPLOAD_PHOTOS_IN_HD.defaultValue);
        assertEquals(FamilyNames.PHOTO_UPLOAD_HD, PatchFamily.PHOTO_UPLOAD_HD.patchName);
        assertTrue(PatchFamily.PHOTO_UPLOAD_HD.switches.contains(Settings.UPLOAD_PHOTOS_IN_HD));
    }

    @Test
    public void onAFeedPhotoTakesTheHdPathAndIsCounted() {
        Settings.UPLOAD_PHOTOS_IN_HD.save(true);
        assertTrue("a feed photo stayed off the HD path", PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0));
        assertTrue("a scaled feed photo stayed off the HD path", PhotoUpload.hd(Mode.PRIMARY, 0.5f, 4000, 3000, 0));
        assertTrue("Facebook's own HD photo lost it", PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 1));
        assertFalse("a Story photo took the HD path", PhotoUpload.hd(Mode.DISABLED, 1f, 4000, 3000, 0));
        assertFalse("an unknown mode took the HD path", PhotoUpload.hd(Mode.SECONDARY, 1f, 4000, 3000, 0));
        assertFalse("a missing mode took the HD path", PhotoUpload.hd(null, 1f, 4000, 3000, 0));
        assertFalse("a mode that isn't an enum took the HD path", PhotoUpload.hd("PRIMARY", 1f, 4000, 3000, 0));
        assertEquals(FamilyNames.PHOTO_UPLOAD_HD + ": invoked 7, 1 found, 0 missing. Counted: " + PhotoUpload.RAISED + " 2",
                statusLine());
    }

    @Test
    public void offPausedOrColdFacebooksFlagGoesOn() {
        assertFalse("off, a feed photo took the HD path", PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0));
        assertTrue("off, Facebook's own HD photo lost it", PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 1));
        Settings.UPLOAD_PHOTOS_IN_HD.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " raised a feed photo",
                    PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFalse("a feed photo raised before the settings were ready",
                PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0)));
        String line = statusLine();
        assertFalse("a flag left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, a feed photo stayed off the HD path",
                PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0));
    }
}
