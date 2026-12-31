/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * What an upload gets in place of the file, stream or address Facebook gave it: a photo's clean copy
 * while Remove photo metadata is on, nothing at all when the photo can't be cleaned, and Facebook's
 * own for everything else and at every other time. {@link PhotoCleanerTest} covers the copy's bytes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PhotoMetadataTest {
    private static final String NOTICE = "Photo not sent. Its metadata couldn't be removed.";
    private static final long DAY_MS = 24 * 60 * 60 * 1000L;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    @Rule public final TemporaryFolder gallery = new TemporaryFolder();

    @Before
    public void turnTheSwitchOn() {
        Settings.REMOVE_PHOTO_METADATA.save(true);
        SettingsContextRule.forgetToasts();
        FeedFilterCounters.clear();
        PhotoMetadata.lastToast = -PhotoMetadata.TOAST_EVERY_MS;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        PhotoMetadata.saver = PhotoMetadata.JPEG;
        PhotoMetadata.lastToast = -PhotoMetadata.TOAST_EVERY_MS;
        for (File copy : copies()) copy.delete();
        Settings.REMOVE_PHOTO_METADATA.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    // ---- What the tests share -------------------------------------------------------------------

    /** The first bytes of a HEIC photo, then its details. */
    private static byte[] heic() {
        return PhotoCleanerTest.join(PhotoCleanerTest.bytes(0, 0, 0, 24), PhotoCleanerTest.text("ftypheic"),
                new byte[12], PhotoCleanerTest.text(PhotoCleanerTest.SECRET));
    }

    private static byte[] video() {
        return PhotoCleanerTest.join(PhotoCleanerTest.bytes(0, 0, 0, 24), PhotoCleanerTest.text("ftypmp42"),
                new byte[12], PhotoCleanerTest.text(PhotoCleanerTest.SECRET));
    }

    private File photo(String name, byte[] bytes) {
        try {
            File photo = new File(gallery.getRoot(), name);
            Files.write(photo.toPath(), bytes);
            return photo;
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static byte[] read(File file) {
        try {
            return Files.readAllBytes(file.toPath());
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buffer = new byte[100];
        for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) all.write(buffer, 0, read);
        return all.toByteArray();
    }

    /** What the cleaner makes of the phone's photo. */
    private byte[] cleanPhone() throws IOException {
        File copy = new File(gallery.getRoot(), "expected.jpg");
        assertTrue(PhotoCleaner.clean(PhotoCleaner.Kind.JPEG, photo("source.jpg", PhotoCleanerTest.phonePhoto()), copy));
        return read(copy);
    }

    private static File folder() {
        return new File(Utils.getContext().getCacheDir(), "hushfacebook-photos");
    }

    private static File[] copies() {
        File[] copies = folder().listFiles();
        return copies == null ? new File[0] : copies;
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(PhotoMetadata.ROUTE + ":")) return line;
        }
        return null;
    }

    private static List<String> toasts() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        List<String> toasts = new ArrayList<>();
        if (ShadowToast.shownToastCount() > 0) toasts.add(ShadowToast.getTextOfLatestToast());
        return toasts;
    }

    /** A file address as Android writes one, on whichever system the tests run. */
    private static String address(File file) {
        String path = file.getAbsolutePath().replace('\\', '/');
        return "file://" + Uri.encode(path.startsWith("/") ? path : '/' + path, "/:");
    }

    private static File atAddress(String address) {
        assertTrue(address, address.startsWith("file://"));
        return new File(Uri.decode(address.substring("file://".length())));
    }

    /** Photos that can't be saved again either. */
    private static void nothingCanBeSaved() {
        PhotoMetadata.saver = (from, to) -> {
            throw new IOException("no decoder for " + from);
        };
    }

    // ---- The switch -----------------------------------------------------------------------------

    @Test
    public void theSwitchStartsOffAndBelongsToTheUploadsPatch() {
        assertFalse("the switch starts off", Settings.REMOVE_PHOTO_METADATA.defaultValue);
        assertTrue("Pause and the settings page reach it through the analytics family",
                PatchFamily.ANALYTICS_UPLOADS.switches.contains(Settings.REMOVE_PHOTO_METADATA));
    }

    /** Every hook gives back the very thing it was given. */
    private void facebookSendsWhatItMeantTo(String when, File photo) {
        String address = address(photo);
        Uri uri = Uri.parse(address);
        InputStream stream = new ByteArrayInputStream(PhotoCleanerTest.phonePhoto());
        assertSame(when, photo, PhotoMetadata.file(photo));
        assertEquals(when, 7, PhotoMetadata.length(photo, "image/jpeg", 7));
        assertSame(when, stream, PhotoMetadata.stream(stream));
        assertSame(when, uri, PhotoMetadata.uri(uri));
        assertSame(when, address, PhotoMetadata.chatPhoto(address));
        assertFalse(when, PhotoMetadata.leavesDetailsOut());
        assertEquals(when, "{}", PhotoMetadata.details("{}"));
        assertEquals(when + ": a copy was made", 0, copies().length);
    }

    @Test
    public void offPausedOrNotReadyFacebookDecides() {
        File photo = photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto());
        Settings.REMOVE_PHOTO_METADATA.save(false);
        facebookSendsWhatItMeantTo("off", photo);
        Settings.REMOVE_PHOTO_METADATA.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            facebookSendsWhatItMeantTo("paused by " + why, photo);
        }
        PauseForTests.resume();
        assertNull("counted while it did nothing", counterLine());
        assertNotEquals("on again", photo, PhotoMetadata.file(photo));
    }

    @Test
    public void beforeTheSettingsAreReadyFacebookDecides() {
        File photo = photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto());
        InputStream stream = new ByteArrayInputStream(PhotoCleanerTest.phonePhoto());
        String address = address(photo);
        List<Object> answers = new ArrayList<>();
        SettingsContextRule.withoutContext(() -> {
            answers.add(PhotoMetadata.file(photo));
            answers.add(PhotoMetadata.stream(stream));
            answers.add(PhotoMetadata.chatPhoto(address));
            answers.add(PhotoMetadata.leavesDetailsOut());
        });
        assertEquals(Arrays.asList(photo, stream, address, false), answers);
    }

    @Test
    public void nothingToSendIsLeftAlone() {
        assertNull(PhotoMetadata.file(null));
        assertNull(PhotoMetadata.stream(null));
        assertNull(PhotoMetadata.uri(null));
        assertNull(PhotoMetadata.chatPhoto(null));
        assertNull(PhotoMetadata.details(null));
        assertEquals(5, PhotoMetadata.length(null, "image/jpeg", 5));
        assertNull("nothing was there to count", counterLine());
    }

    // ---- Files ----------------------------------------------------------------------------------

    @Test
    public void aPhotoGoesUpAsACleanCopyAndThePersonsOwnStays() throws IOException {
        File photo = photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto());
        long changed = photo.lastModified();
        File sent = PhotoMetadata.file(photo);
        assertEquals("the copy isn't in the app's cache", folder(), sent.getParentFile());
        assertArrayEquals(cleanPhone(), read(sent));
        assertFalse("the copy still holds the details",
                new String(read(sent), StandardCharsets.ISO_8859_1).contains(PhotoCleanerTest.SECRET));
        assertArrayEquals("the original was written to", PhotoCleanerTest.phonePhoto(), read(photo));
        assertEquals("the original was touched", changed, photo.lastModified());
        assertEquals("the length Facebook gave is the original's", sent.length(), PhotoMetadata.length(sent, "image/jpeg", photo.length()));
        assertEquals(PhotoMetadata.ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: " + PhotoMetadata.CLEANED
                + ". Removed: " + PhotoMetadata.CLEANED + " 1", counterLine());
        assertTrue("said something about a photo that went up", toasts().isEmpty());
    }

    /** An upload that starts over asks again, and one body's file can be handed to another. */
    @Test
    public void theSamePhotoGivesTheSameCopyAndACopyStaysItself() {
        File photo = photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto());
        File sent = PhotoMetadata.file(photo);
        assertEquals(sent, PhotoMetadata.file(photo));
        assertSame(sent, PhotoMetadata.file(sent));
        assertEquals("a copy for each try", 1, copies().length);
    }

    /** A photo edited in place is another photo. */
    @Test
    public void aChangedPhotoIsCleanedAgain() {
        File photo = photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto());
        File first = PhotoMetadata.file(photo);
        photo("IMG_1.jpg", PhotoCleanerTest.join(PhotoCleanerTest.phonePhoto(), new byte[40]));
        assertNotEquals(first, PhotoMetadata.file(photo));
    }

    @Test
    public void whatHasNothingToTakeOutGoesAsItIs() {
        File plain = photo("plain.jpg", PhotoCleanerTest.plainPhoto());
        assertSame("a photo without details", plain, PhotoMetadata.file(plain));
        assertEquals("the length changed", 9, PhotoMetadata.length(plain, "image/jpeg", 9));
        File video = photo("VID_1.mp4", video());
        assertSame("a video", video, PhotoMetadata.file(video));
        File data = photo("report.json", PhotoCleanerTest.text("{\"name\":\"value\"}"));
        assertSame("something else", data, PhotoMetadata.file(data));
        File gone = new File(gallery.getRoot(), "gone.jpg");
        assertSame("a file that isn't there", gone, PhotoMetadata.file(gone));
        File growing = new File(photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto()).getPath()) { };
        assertSame("Facebook's own kind of file", growing, PhotoMetadata.file(growing));
        assertEquals("a copy was left behind", 0, copies().length);
        assertTrue(toasts().isEmpty());
    }

    @Test
    public void oldCopiesGoAndRecentOnesStay() {
        assertTrue(folder().isDirectory() || folder().mkdirs());
        File old = new File(folder(), "photo-old.jpg");
        File recent = new File(folder(), "photo-recent.jpg");
        try {
            Files.write(old.toPath(), new byte[]{1});
            Files.write(recent.toPath(), new byte[]{1});
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
        assertTrue(old.setLastModified(System.currentTimeMillis() - 2 * DAY_MS));
        File sent = PhotoMetadata.file(photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto()));
        assertFalse("a copy from two days ago is still there", old.exists());
        assertTrue("a copy an upload may still read went", recent.exists());
        assertEquals("work files were left behind", 2, copies().length);
        assertTrue(sent.isFile());
    }

    // ---- Photos that can't be copied piece by piece ---------------------------------------------

    @Test
    public void aHeicPhotoIsSavedAgainAsAJpeg() {
        PhotoMetadata.saver = (from, to) -> Files.write(to.toPath(), PhotoCleanerTest.plainPhoto());
        File photo = photo("IMG_1.heic", heic());
        File sent = PhotoMetadata.file(photo);
        assertEquals(folder(), sent.getParentFile());
        assertTrue(sent.getName(), sent.getName().endsWith(".jpg"));
        assertArrayEquals(PhotoCleanerTest.plainPhoto(), read(sent));
        assertArrayEquals("the original was written to", heic(), read(photo));
        nothingCanBeSaved();
        assertEquals("saved again for each try", sent, PhotoMetadata.file(photo));
        assertEquals(PhotoMetadata.ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + PhotoMetadata.SAVED_AGAIN
                + ". Removed: " + PhotoMetadata.SAVED_AGAIN + " 2", counterLine());
        assertTrue(toasts().isEmpty());
    }

    /** A JPEG whose blocks don't add up may still be one Android can read. */
    @Test
    public void aDamagedJpegIsSavedAgainToo() {
        PhotoMetadata.saver = (from, to) -> Files.write(to.toPath(), PhotoCleanerTest.plainPhoto());
        File sent = PhotoMetadata.file(photo("IMG_1.jpg", Arrays.copyOf(PhotoCleanerTest.phonePhoto(), 60)));
        assertArrayEquals(PhotoCleanerTest.plainPhoto(), read(sent));
    }

    @Test
    public void aPhotoThatCantBeCleanedIsntSentAndTheReasonIsSaidOnce() {
        nothingCanBeSaved();
        File photo = photo("IMG_1.heic", heic());
        File sent = PhotoMetadata.file(photo);
        assertSame(PhotoMetadata.NOT_THERE, sent);
        assertFalse(sent.exists());
        assertEquals("the upload would wait for the original's bytes", 0, PhotoMetadata.length(sent, "image/heic", photo.length()));
        assertEquals(PhotoMetadata.ROUTE + ": 1 lists, 1 items, 1 removed. Last reason: " + PhotoMetadata.STOPPED
                + ". Removed: " + PhotoMetadata.STOPPED + " 1", counterLine());
        assertEquals(Arrays.asList(NOTICE), toasts());

        ShadowToast.reset();
        assertSame(PhotoMetadata.NOT_THERE, PhotoMetadata.file(photo));
        assertTrue("said again for Facebook's next try", toasts().isEmpty());
        assertEquals("work files were left behind", 0, copies().length);
    }

    /** An empty copy, or a failure nobody planned for, stops the photo as well. */
    @Test
    public void anEmptyCopyOrAnUnexpectedFailureStopsThePhoto() {
        PhotoMetadata.saver = (from, to) -> Files.write(to.toPath(), new byte[0]);
        assertSame(PhotoMetadata.NOT_THERE, PhotoMetadata.file(photo("IMG_1.heic", heic())));
        PhotoMetadata.saver = (from, to) -> {
            throw new OutOfMemoryError("a large photo");
        };
        assertSame(PhotoMetadata.NOT_THERE, PhotoMetadata.file(photo("IMG_2.heic", heic())));
        boolean reported = false;
        for (String line : HookStatus.report("")) reported |= line.startsWith(FamilyNames.ANALYTICS_UPLOADS + ":") && line.contains("photo upload");
        assertTrue("the unplanned failure isn't in the report: " + HookStatus.report(""), reported);
        assertEquals(0, copies().length);
    }

    // ---- Streams --------------------------------------------------------------------------------

    /** A stream that can't go back to its start, as a socket's or a cipher's can't. */
    private static InputStream oneWay(byte[] bytes) {
        return new FilterInputStream(new ByteArrayInputStream(bytes)) {
            @Override public boolean markSupported() {
                return false;
            }

            @Override public void mark(int limit) {
            }

            @Override public void reset() throws IOException {
                throw new IOException("can't go back");
            }
        };
    }

    @Test
    public void aStreamedPhotoComesOutClean() throws IOException {
        byte[] expected = cleanPhone();
        assertArrayEquals(expected, read(PhotoMetadata.stream(new ByteArrayInputStream(PhotoCleanerTest.phonePhoto()))));
        assertArrayEquals(expected, read(PhotoMetadata.stream(oneWay(PhotoCleanerTest.phonePhoto()))));
        InputStream byByte = PhotoMetadata.stream(new BufferedInputStream(new FileInputStream(photo("IMG_1.jpg", PhotoCleanerTest.phonePhoto()))));
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        assertEquals("the length asked for before the first read", expected.length, byByte.available());
        for (int value = byByte.read(); value >= 0; value = byByte.read()) all.write(value);
        byByte.close();
        assertArrayEquals(expected, all.toByteArray());
        assertEquals("the stream's files were left behind", 0, copies().length);
    }

    @Test
    public void anotherStreamComesOutAsItWent() throws IOException {
        byte[] form = PhotoCleanerTest.text("{\"name\":\"value\",\"more\":\"than twelve bytes\"}");
        for (byte[] bytes : new byte[][]{form, video(), PhotoCleanerTest.plainPhoto(), new byte[0], new byte[]{1, 2, 3}}) {
            assertArrayEquals(bytes, read(PhotoMetadata.stream(new ByteArrayInputStream(bytes))));
            assertArrayEquals(bytes, read(PhotoMetadata.stream(oneWay(bytes))));
        }
        assertEquals(0, copies().length);
    }

    @Test
    public void aStreamedPhotoThatCantBeCleanedFailsEveryRead() {
        nothingCanBeSaved();
        InputStream stream = PhotoMetadata.stream(new ByteArrayInputStream(heic()));
        assertThrows(IOException.class, stream::read);
        assertThrows("a second read went on from the original", IOException.class, () -> stream.read(new byte[10], 0, 10));
        assertThrows(IOException.class, stream::available);
        assertEquals(Arrays.asList(NOTICE), toasts());
        assertEquals(0, copies().length);
    }

    // ---- Addresses ------------------------------------------------------------------------------

    @Test
    public void aFileAddressIsSwappedForTheCopys() throws IOException {
        Uri sent = PhotoMetadata.uri(Uri.parse(address(photo("IMG 1.jpg", PhotoCleanerTest.phonePhoto()))));
        assertEquals("file", sent.getScheme());
        assertArrayEquals(cleanPhone(), read(new File(sent.getPath())));
        Uri video = Uri.parse(address(photo("VID_1.mp4", video())));
        assertSame(video, PhotoMetadata.uri(video));
        Uri web = Uri.parse("https://example.com/IMG_1.jpg");
        assertSame(web, PhotoMetadata.uri(web));
    }

    private static Uri held(String name, byte[] bytes) {
        Uri uri = Uri.parse("content://media/picker/0/" + name);
        Shadows.shadowOf(Utils.getContext().getContentResolver()).registerInputStreamSupplier(uri, () -> new ByteArrayInputStream(bytes));
        return uri;
    }

    /** A photo picked in the phone's own picker is an address in another app. */
    @Test
    public void aPhotoAnotherAppHoldsIsCopiedAndCleaned() throws IOException {
        Uri photo = held("1", PhotoCleanerTest.phonePhoto());
        Uri sent = PhotoMetadata.uri(photo);
        assertEquals("file", sent.getScheme());
        assertArrayEquals(cleanPhone(), read(new File(sent.getPath())));
        assertEquals("the same photo again", sent, PhotoMetadata.uri(photo));
        assertEquals("the whole original was left behind", 1, copies().length);
        assertNotEquals("the same address with another photo in it", sent,
                PhotoMetadata.uri(held("1", PhotoCleanerTest.join(PhotoCleanerTest.phonePhoto(), new byte[9]))));
        Uri video = held("2", video());
        assertSame(video, PhotoMetadata.uri(video));
        Uri plain = held("3", PhotoCleanerTest.plainPhoto());
        assertSame(plain, PhotoMetadata.uri(plain));
    }

    @Test
    public void aHeldPhotoThatCantBeCleanedIsntSent() {
        nothingCanBeSaved();
        Uri sent = PhotoMetadata.uri(held("1", heic()));
        assertEquals(Uri.fromFile(PhotoMetadata.NOT_THERE), sent);
        assertEquals(Arrays.asList(NOTICE), toasts());
        assertEquals("the whole original was left behind", 0, copies().length);
    }

    // ---- Chat photos ----------------------------------------------------------------------------

    @Test
    public void aChatPhotoIsReadFromItsCopy() throws IOException {
        String sent = PhotoMetadata.chatPhoto(address(photo("IMG 1.jpg", PhotoCleanerTest.phonePhoto())));
        assertArrayEquals(cleanPhone(), read(atAddress(sent)));
        String video = address(photo("VID_1.mp4", video()));
        assertSame(video, PhotoMetadata.chatPhoto(video));
        for (String other : new String[]{"content://media/picker/0/1", "https://example.com/IMG_1.jpg", "", "file:"}) {
            assertSame(other, PhotoMetadata.chatPhoto(other));
        }
    }

    /** Facebook gives some as a bare path. It stays one. */
    @Test
    public void aChatPhotoGivenAsAPathStaysAPath() throws IOException {
        // A path without a drive letter is on the drive the tests run from, so the photo has to be there too.
        File build = new File("build").getAbsoluteFile();
        assertTrue(build.isDirectory() || build.mkdirs());
        File here = File.createTempFile("photo-metadata", ".jpg", build);
        try {
            Files.write(here.toPath(), PhotoCleanerTest.phonePhoto());
            String whole = here.getPath().replace('\\', '/');
            String sent = PhotoMetadata.chatPhoto(whole.substring(whole.indexOf('/')));
            assertFalse(sent, sent.startsWith("file:"));
            assertEquals(folder(), new File(sent).getParentFile());
            assertArrayEquals(cleanPhone(), read(new File(sent)));
        } finally {
            here.delete();
        }
    }

    // ---- What goes beside the photo -------------------------------------------------------------

    @Test
    public void detailsBesideAPhotoAreLeftOut() {
        assertTrue(PhotoMetadata.leavesDetailsOut());
        assertNull(PhotoMetadata.details("{\"maker_note\":\"" + PhotoCleanerTest.SECRET + "\"}"));
        assertEquals(PhotoMetadata.ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + PhotoMetadata.LEFT_OUT
                + ". Removed: " + PhotoMetadata.LEFT_OUT + " 2", counterLine());
    }
}
