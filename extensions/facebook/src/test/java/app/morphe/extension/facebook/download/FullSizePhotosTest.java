/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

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
 * Open photos at full size (#725): with its switch on, the photo page loads the CDN's own copy of the
 * photo, shows Facebook's until it's in, and lets the decoder keep all of it. Off, paused, before the
 * settings are ready, or with no bigger copy behind the address, Facebook's copy stays. The addresses
 * are cut down from a public post's, read 2026-12-22, whose CDN sent the whole 1290x2796 picture for
 * one without its ctp and an error for a size off its list.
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

    private static final String HOST = "https://scontent.xx.fbcdn.net/v/t39.30808-6/937_n.jpg?";
    /** What a feed's copy asks for: a 1290x2796 photo inside 590 pixels. */
    private static final Uri FEED = Uri.parse(HOST + "stp=dst-jpg_tt6&cstp=mx1290x2796&ctp=s590x590&_nc_ohc=a%2Fb&oh=00_x&oe=6");
    private static final Uri FULL = Uri.parse(HOST + "stp=dst-jpg_tt6&cstp=mx1290x2796&_nc_ohc=a%2Fb&oh=00_x&oe=6");
    private static final Uri TINY = Uri.parse(HOST + "cstp=mx1290x2796&ctp=s120x120");

    private static Uri sized(String most, String asked) {
        return Uri.parse(HOST + "cstp=mx" + most + "&ctp=" + asked + "&oh=1");
    }

    private static void assertFacebooks(String when) {
        assertSame(when + ", another copy was loaded", FEED, FullSizePhotos.shown(FEED));
        assertSame(when + ", another copy was shown first", TINY, FullSizePhotos.first(TINY, FEED));
        assertEquals(when + ", the decoder was told something", 0, FullSizePhotos.room());
    }

    @Test
    public void theSwitchStartsOffAndBelongsToItsPatch() {
        assertFalse("Open photos at full size doesn't start off", Settings.FULL_SIZE_PHOTOS.defaultValue);
        assertTrue(PatchFamily.PHOTO_DOWNLOAD.switches.contains(Settings.FULL_SIZE_PHOTOS));
        assertFacebooks("off");
    }

    @Test
    public void onThePageLoadsTheWholePictureShowsFacebooksFirstAndIsCounted() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        assertSame("Facebook's own copy isn't what shows until the whole picture is in", FEED, FullSizePhotos.first(null, FEED));
        assertSame("the smallest copy shows instead of the better one", FEED, FullSizePhotos.first(TINY, FEED));
        assertEquals("the size asked for isn't all that's gone", FULL, FullSizePhotos.shown(FEED));
        assertEquals("the decoder would halve it", 2796, FullSizePhotos.room());
        assertEquals("the next request got this one's size", 0, FullSizePhotos.room());
        boolean counted = false;
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PHOTO_DOWNLOAD + ":") && line.contains(FullSizePhotos.LOADED + " 1")) counted = true;
        }
        assertTrue("the photo isn't in the report: " + HookStatus.report(), counted);
    }

    @Test
    public void aPhotoWithNoBiggerCopyIsLeftToFacebook() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        for (Uri address : new Uri[] {
                null,
                FULL, // names no size, so it's the whole picture already
                sized("2048x1536", "s2048x2048"), // the whole picture fits the size asked for
                sized("720x1280", "p720x1280"),
                Uri.parse(HOST + "ctp=s590x590&oh=1"), // doesn't say how big the CDN's copy is
                sized("0x0", "s590x590"),
                sized("1290x2796", "c0.35.495.495a_s590x590"), // only part of the picture was asked for
                Uri.parse("content://media/external/images/7"),
                Uri.parse("mailto:someone")}) {
            assertSame("changed: " + address, address, FullSizePhotos.shown(address));
            assertSame("shown first for " + address, TINY, FullSizePhotos.first(TINY, address));
            assertEquals("the decoder was told something for " + address, 0, FullSizePhotos.room());
        }
        // One that's bigger one way only still has more to load.
        assertNotEquals(sized("3121x1173", "s2048x2048"), FullSizePhotos.shown(sized("3121x1173", "s2048x2048")));
        assertEquals(3121, FullSizePhotos.room());
    }

    @Test
    public void aSizeLeftFromOnePhotoNeverReachesTheNext() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        FullSizePhotos.shown(FEED); // its page had no view yet, so nothing asked for the size
        Uri whole = sized("960x960", "s960x960");
        assertSame(whole, FullSizePhotos.shown(whole));
        assertEquals("a photo left to Facebook got the last one's size", 0, FullSizePhotos.room());
    }

    @Test
    public void nothingPastWhatAndroidDrawsIsLetThroughWhole() {
        long most = 100L * 1024 * 1024;
        for (int[] photo : new int[][] {{4096, 4096}, {2580, 5592}, {8192, 2048}, {6144, 4096}, {8192, 6144}, {12000, 9000}, {30000, 2000}}) {
            int longest = FullSizePhotos.longestLetThrough(photo[0], photo[1]);
            // Fresco halves a JPEG until its longest side fits.
            int halved = 1;
            while (Math.max(photo[0], photo[1]) / halved > longest) halved *= 2;
            long bytes = 4L * (photo[0] / halved) * (photo[1] / halved);
            assertTrue(photo[0] + "x" + photo[1] + " decodes to " + bytes + " bytes", bytes < most);
        }
        assertEquals("a tall photo Android can draw is cut down", 5592, FullSizePhotos.longestLetThrough(2580, 5592));
        assertEquals(4096, FullSizePhotos.longestLetThrough(6144, 4096));
    }

    @Test
    public void pausedOrColdFacebooksCopyStays() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFacebooks("paused by " + reason);
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertFacebooks("before the settings were ready"));
        assertEquals("on again after the pause", FULL, FullSizePhotos.shown(FEED));
    }
}
