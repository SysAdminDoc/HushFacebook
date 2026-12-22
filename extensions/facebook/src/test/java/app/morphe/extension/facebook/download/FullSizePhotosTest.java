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

import com.facebook.graphservice.tree.TreeJNI;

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
 * are cut down from public posts', read 2026-12-22, whose CDN sent the whole picture for an older one
 * without its ctp and an error for a size off its list, and an error for a newer one without its ctp.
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
        PhotoSave.resizerForTests = null;
        HookStatus.clear();
    }

    /** One photo's addresses as Facebook 591 held them: the newer kind goes up to 1080x2341... */
    private static final String NEWER = "https://scontent.xx.fbcdn.net/o1/v/t0/f2/m611/AQOG.avif?strext=1&stp=d2_e48_tt6"
        + "&cstp=mx1080x2341&ctp=d2_p720x720_q65&oh=1&oe=6";
    /** ...and the older kind to the original. */
    private static final String OLDER = "https://scontent.xx.fbcdn.net/v/t39.30808-6/936_n.jpg?stp=cp0_dst-jpg_e48_fr_q65_tt6"
        + "&cstp=mx2580x5592&ctp=s810x810&oh=2&oe=6";
    private static final Uri ORIGINAL = Uri.parse(OLDER.replace("&ctp=s810x810", ""));
    /** The square a profile's photo grid shows, cut out of the same photo. */
    private static final String GRID = "https://scontent.xx.fbcdn.net/v/t39.30808-6/936_n.jpg?stp=c0.1506.2580.2580a_cp0_dst-jpg_e15_q65_tt6"
        + "&cstp=mx2160x2160&ctp=s394x394&oh=3&oe=6";

    private static TreeJNI photo(String id, String... images) {
        TreeJNI photo = new TreeJNI("Photo").with("id", id);
        for (int i = 0; i < images.length; i += 2) photo.with(images[i], new TreeJNI().with("uri", images[i + 1]));
        return photo;
    }

    @Test
    public void thePageOpensTheBiggestCopyAnyOfThePhotosImagesLeadsTo() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        Object page = new Object();
        TreeJNI photo = photo("936", "imageHigh", NEWER, "image", NEWER, "imageMedium", OLDER, "imageLow", OLDER.replace("s810x810", "p240x240"));
        assertEquals("the page isn't told to load", 1, FullSizePhotos.photo(page, photo));
        Uri facebooks = Uri.parse(NEWER);
        assertSame("Facebook's own copy isn't what shows first", facebooks, FullSizePhotos.first(null, facebooks, page));
        assertEquals("the photo opened short of its original", ORIGINAL, FullSizePhotos.shown(facebooks, page));
        assertEquals("the decoder would halve it", 5592, FullSizePhotos.room());
        assertEquals("the same photo again loads again", 0, FullSizePhotos.photo(page, photo));

        Uri zoomed = Uri.parse(NEWER.replace("d2_p720x720_q65", "d2_q65_s1080x2341"));
        assertEquals("zooming in went back to Facebook's copy", ORIGINAL, FullSizePhotos.shown(zoomed, page));
        assertEquals("a grid's square opened as the photo", ORIGINAL, FullSizePhotos.shown(Uri.parse(GRID), page));
        assertSame("another page got this one's photo", facebooks, FullSizePhotos.shown(facebooks, new Object()));
    }

    @Test
    public void aPhotoThatComesAgainKeepsItsBiggestCopyAndAnotherPhotoDoesNot() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        Object page = new Object();
        Uri facebooks = Uri.parse(NEWER);
        assertEquals("nothing is known of it yet", 0, FullSizePhotos.photo(page, photo("936", "imageHigh", NEWER)));
        assertSame(facebooks, FullSizePhotos.shown(facebooks, page));
        assertEquals("the page kept its small copy once a bigger one was known", 1,
            FullSizePhotos.photo(page, photo("936", "imageHigh", NEWER, "imageLow", OLDER)));
        assertEquals("fewer images took the big one away", 0, FullSizePhotos.photo(page, photo("936", "imageHigh", NEWER)));
        assertEquals(ORIGINAL, FullSizePhotos.shown(facebooks, page));

        assertEquals(0, FullSizePhotos.photo(page, photo("937", "imageHigh", NEWER)));
        assertSame("another photo opened as the last one", facebooks, FullSizePhotos.shown(facebooks, page));
        assertEquals(0, FullSizePhotos.photo(page, null));
        assertEquals(0, FullSizePhotos.photo(null, photo("936", "imageLow", OLDER)));
    }

    @Test
    public void aSquareCutFromThePhotoIsNeverTakenForIt() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        Object page = new Object();
        Uri grid = Uri.parse(GRID);
        assertSame("a cut went as the whole picture", grid, FullSizePhotos.shown(grid, null));
        assertEquals(0, FullSizePhotos.photo(page, photo("936", "imageHigh", GRID)));
        assertSame(grid, FullSizePhotos.shown(grid, page));
        // A smaller whole picture still beats the bigger cut.
        String small = OLDER.replace("mx2580x5592", "mx945x2048");
        assertEquals(1, FullSizePhotos.photo(page, photo("936", "imageHigh", GRID, "imageLow", small)));
        assertEquals(Uri.parse(small.replace("&ctp=s810x810", "")), FullSizePhotos.shown(grid, page));
    }

    @Test
    public void theNewerKindOfAddressKeepsASizeFacebooksModifierPicks() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        Uri facebooks = Uri.parse(NEWER);
        assertSame("with no modifier the newer address lost its size", facebooks, FullSizePhotos.shown(facebooks, null));
        PhotoSave.resizerForTests = (address, width, height) ->
            Uri.parse(address.toString().replace("d2_p720x720_q65", "d2_q65_s" + width + "x" + height));
        assertEquals(Uri.parse(NEWER.replace("d2_p720x720_q65", "d2_q65_s1080x2341")), FullSizePhotos.shown(facebooks, null));
        assertEquals(2341, FullSizePhotos.room());
        // The two kinds at one size: the older goes, which nothing shrinks on its way out.
        Object page = new Object();
        String older = OLDER.replace("mx2580x5592", "mx1080x2341");
        assertEquals(1, FullSizePhotos.photo(page, photo("936", "imageHigh", NEWER, "imageLow", older)));
        assertEquals(Uri.parse(older.replace("&ctp=s810x810", "")), FullSizePhotos.shown(facebooks, page));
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
        assertSame(when + ", another copy was loaded", FEED, FullSizePhotos.shown(FEED, null));
        assertSame(when + ", another copy was shown first", TINY, FullSizePhotos.first(TINY, FEED, null));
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
        assertSame("Facebook's own copy isn't what shows until the whole picture is in", FEED, FullSizePhotos.first(null, FEED, null));
        assertSame("the smallest copy shows instead of the better one", FEED, FullSizePhotos.first(TINY, FEED, null));
        assertEquals("the size asked for isn't all that's gone", FULL, FullSizePhotos.shown(FEED, null));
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
            assertSame("changed: " + address, address, FullSizePhotos.shown(address, null));
            assertSame("shown first for " + address, TINY, FullSizePhotos.first(TINY, address, null));
            assertEquals("the decoder was told something for " + address, 0, FullSizePhotos.room());
        }
        // One that's bigger one way only still has more to load.
        assertNotEquals(sized("3121x1173", "s2048x2048"), FullSizePhotos.shown(sized("3121x1173", "s2048x2048"), null));
        assertEquals(3121, FullSizePhotos.room());
    }

    @Test
    public void aSizeLeftFromOnePhotoNeverReachesTheNext() {
        Settings.FULL_SIZE_PHOTOS.save(true);
        FullSizePhotos.shown(FEED, null); // its page had no view yet, so nothing asked for the size
        Uri whole = sized("960x960", "s960x960");
        assertSame(whole, FullSizePhotos.shown(whole, null));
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
        Object page = new Object();
        TreeJNI photo = photo("936", "imageHigh", NEWER, "imageLow", OLDER);
        assertEquals(1, FullSizePhotos.photo(page, photo));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, a photo already known still opened big", FEED, FullSizePhotos.shown(FEED, page));
        assertEquals(0, FullSizePhotos.photo(new Object(), photo));
        PauseForTests.resume();
        assertEquals("on again after the pause", FULL, FullSizePhotos.shown(FEED, null));
    }
}
