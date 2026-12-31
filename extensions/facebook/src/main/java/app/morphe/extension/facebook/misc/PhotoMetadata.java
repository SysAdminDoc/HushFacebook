/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Size;

import androidx.annotation.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Hold back analytics uploads patch asks as Facebook puts a file into an upload, for its
 * Remove photo metadata switch (#807).
 *
 * <p>Facebook makes a photo smaller before it goes up, then copies the place, the time and the camera
 * from the original into the smaller one. A photo it doesn't resize goes up as it is. So the photo
 * is cleaned at the last step instead, where the body of the upload takes its file: a photo is
 * swapped for a copy without its details ({@link PhotoCleaner}), and anything else, videos included,
 * goes on untouched. The person's own file is only ever read.
 *
 * <p>While the switch is on a photo never goes up with its details because something went wrong.
 * One that can't be copied piece by piece (HEIC, or a damaged file) is saved again as a JPEG,
 * and when that fails too the upload gets a file that isn't there, so it fails, with a line on
 * screen saying why. Off, paused, or before the settings are ready, Facebook sends what it meant to.
 *
 * <p>Facebook also reads some details out of the photo and sends them beside it: the place, for its
 * place suggestions, and the camera model, serial number and maker note. Those are left out too.
 * The mark that a photo was made with AI, which Facebook reads from the original, isn't touched.
 */
public final class PhotoMetadata {
    /** The diagnostic counter route: each photo that came up for an upload, and what was done with it. */
    static final String ROUTE = "Photo metadata";

    /** A photo that went up as a copy without its details. */
    static final String CLEANED = "Photos cleaned";

    /** A photo saved again as a JPEG, since it couldn't be copied piece by piece. */
    static final String SAVED_AGAIN = "Photos saved again";

    /** A photo whose upload was stopped, since its details couldn't be taken out. */
    static final String STOPPED = "Photos stopped";

    /** Details Facebook reads from a photo and sends beside it, left out. */
    static final String LEFT_OUT = "Details beside a photo";

    /** The file an upload gets in place of a photo that can't be cleaned. Nothing is ever there. */
    static final File NOT_THERE = new File("/hushfacebook/photo-not-sent");

    /** Where the copies are kept, in the app's cache. */
    private static final String FOLDER = "hushfacebook-photos";

    /** An upload that waits for a connection starts from the original again, so a day is plenty. */
    private static final long KEEP_MS = 24 * 60 * 60 * 1000L;

    /** Facebook tries an upload that failed again, so the line on screen isn't shown for each try. */
    static final long TOAST_EVERY_MS = 60_000;

    /** A photo with more pixels than this is halved until it fits, so saving it again doesn't run out of memory. */
    private static final long MOST_PIXELS = 25_000_000;

    private static final int QUALITY = 95;

    /** Saves a photo again as an upright JPEG. */
    interface Saver {
        void save(File from, File to) throws IOException;
    }

    static final Saver JPEG = PhotoMetadata::saveAsJpeg;

    /** What saves a photo again. Tests stand in, since they have no HEIC decoder. */
    static volatile Saver saver = JPEG;

    /** When the line was last shown. Read and written under the class's lock, but for tests, which set it back. */
    static long lastToast = -TOAST_EVERY_MS;

    private PhotoMetadata() {
    }

    private static boolean on() {
        return Utils.settingsReady() && Settings.REMOVE_PHOTO_METADATA.get();
    }

    // ---- Injection points -----------------------------------------------------------------------

    /**
     * Injection point, first in the constructors of the bodies an upload reads a file through:
     * the file to read. Facebook makes them on its upload threads. Never throws.
     */
    public static File file(File source) {
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            // Facebook's own kind of File is a video still being written.
            if (source == null || source.getClass() != File.class || !on()) return source;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo upload", failure);
            return source;
        }
        return cleaned(source);
    }

    /**
     * Injection point, after {@link #file} in the constructor that is told how long its file is:
     * the length to go by, [length] unless the file was swapped. [type] only sits between the two
     * registers. Never throws.
     */
    public static long length(File file, String type, long length) {
        return file != null && (NOT_THERE.equals(file) || ours(file)) ? file.length() : length;
    }

    /**
     * Injection point, first in the constructor that takes a stream: one that gives the photo
     * without its details. It's read and cleaned when the upload first reads it. Never throws.
     */
    public static InputStream stream(InputStream source) {
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            return source == null || !on() ? source : new CleanStream(source);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo upload", failure);
            return source;
        }
    }

    /** Injection point, where a body that sends an address reads it: the address to send from. Never throws. */
    public static Uri uri(Uri source) {
        String scheme;
        String path;
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            if (source == null || !on()) return source;
            scheme = source.getScheme();
            path = source.getPath();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo upload", failure);
            return source;
        }
        if ("content".equals(scheme)) return content(source);
        if (!"file".equals(scheme) || path == null) return source;
        File file = new File(path);
        File clean = cleaned(file);
        return clean == file ? source : Uri.fromFile(clean);
    }

    /**
     * Injection point, first in the step that makes a chat's photo smaller: the address to read it
     * from. One of Facebook's two ways of doing it hands the whole original on. Never throws.
     */
    public static String chatPhoto(String address) {
        boolean plain;
        File file;
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            if (address == null || !on()) return address;
            plain = address.startsWith("/");
            String path = plain ? address : address.startsWith("file:") ? Uri.parse(address).getPath() : null;
            if (path == null) return address;
            file = new File(path);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "chat photo", failure);
            return address;
        }
        File clean = cleaned(file);
        return clean == file ? address : plain ? clean.getPath() : Uri.fromFile(clean).toString();
    }

    /**
     * Injection point, first in the two places Facebook reads a chosen photo's details to send them
     * beside it. True leaves them unread. Never throws.
     */
    public static boolean leavesDetailsOut() {
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            if (!on()) return false;
            FeedFilterCounters.sawList(ROUTE, 1);
            FeedFilterCounters.removed(ROUTE, 1, LEFT_OUT);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo details", failure);
            return false;
        }
    }

    /**
     * Injection point, on a photo's maker note as Facebook takes it over, and on the details a resized
     * camera roll photo carries beside it: null leaves them out. Never throws.
     */
    @Nullable
    public static String details(@Nullable String details) {
        return details != null && leavesDetailsOut() ? null : details;
    }

    // ---- The swap -------------------------------------------------------------------------------

    /**
     * The file an upload reads in place of [source]: [source] itself when it isn't a photo or has
     * nothing to take out, a clean copy, or {@link #NOT_THERE}.
     */
    private static File cleaned(File source) {
        PhotoCleaner.Kind kind;
        try (InputStream in = new FileInputStream(source)) {
            byte[] head = new byte[PhotoCleaner.HEAD];
            kind = PhotoCleaner.kind(head, fill(in, head));
        } catch (IOException | RuntimeException unreadable) {
            // Facebook's own read of the file meets the same trouble.
            return source;
        }
        if (kind == null || ours(source)) return source;
        try {
            FeedFilterCounters.sawList(ROUTE, 1);
            File copy = copy(kind, source, source.getAbsolutePath() + '|' + source.length() + '|' + source.lastModified());
            return copy == null ? source : copy;
        } catch (Throwable failure) {
            return stopped(failure);
        }
    }

    /** The same for a photo another app holds, such as one picked in the phone's own picker. */
    private static Uri content(Uri source) {
        PhotoCleaner.Kind kind = null;
        File whole = null;
        try (InputStream in = Utils.getContext().getContentResolver().openInputStream(source)) {
            if (in == null) return source;
            byte[] head = new byte[PhotoCleaner.HEAD];
            int length = fill(in, head);
            kind = PhotoCleaner.kind(head, length);
            if (kind == null) return source;
            FeedFilterCounters.sawList(ROUTE, 1);
            whole = whole(head, length, in);
            // Named for what it holds: an address can come to mean another photo.
            String held;
            try (InputStream photo = new FileInputStream(whole)) {
                held = hash(photo);
            }
            File copy = copy(kind, whole, held);
            return copy == null ? source : Uri.fromFile(copy);
        } catch (Throwable failure) {
            return kind == null ? source : Uri.fromFile(stopped(failure));
        } finally {
            if (whole != null) whole.delete();
        }
    }

    /**
     * A copy of the photo [from] without its details, or null when it has none. [key] names the copy,
     * so an upload that starts over gets the one already made, with the same bytes.
     */
    @Nullable
    private static synchronized File copy(PhotoCleaner.Kind kind, File from, String key) throws IOException {
        File folder = folder();
        String name = "photo-" + hash(new ByteArrayInputStream(key.getBytes(StandardCharsets.UTF_8)));
        File clean = new File(folder, name + kind.ending);
        File savedAgain = new File(folder, name + "-again" + PhotoCleaner.Kind.OTHER.ending);
        for (File made : new File[]{clean, savedAgain}) {
            if (!made.isFile()) continue;
            made.setLastModified(System.currentTimeMillis());
            FeedFilterCounters.removed(ROUTE, 1, made == clean ? CLEANED : SAVED_AGAIN);
            return made;
        }
        forgetOld(folder);
        File work = new File(folder, name + ".part");
        try {
            boolean piecewise = true;
            try {
                if (!PhotoCleaner.clean(kind, from, work)) return null;
            } catch (IOException unusual) {
                Logger.printDebug(() -> "Photo metadata: saving a photo again, " + kind + ": " + unusual.getMessage());
                piecewise = false;
                saver.save(from, work);
            }
            File done = piecewise ? clean : savedAgain;
            // Under its own name only once it's whole, so a copy cut short is never sent.
            if (work.length() == 0 || !work.renameTo(done)) throw new IOException("the copy wasn't kept");
            FeedFilterCounters.removed(ROUTE, 1, piecewise ? CLEANED : SAVED_AGAIN);
            Logger.printDebug(() -> "Photo metadata: " + kind + " of " + from.length() + " bytes goes up as " + done.length());
            return done;
        } finally {
            work.delete();
        }
    }

    /** Notes that a photo couldn't be cleaned, says so, and answers the file that makes its upload fail. */
    private static File stopped(Throwable failure) {
        try {
            // A damaged photo or a full phone is an IOException, and no fault of the hook's.
            if (!(failure instanceof IOException)) HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo upload", failure);
            FeedFilterCounters.removed(ROUTE, 1, STOPPED);
            // Only the kind of failure: its message can name the person's photo.
            Logger.printInfo(() -> "Photo metadata: stopped a photo's upload, its details couldn't be removed: "
                    + failure.getClass().getSimpleName());
            long now = SystemClock.elapsedRealtime();
            boolean due;
            synchronized (PhotoMetadata.class) {
                due = now - lastToast >= TOAST_EVERY_MS;
                if (due) lastToast = now;
            }
            if (due) Utils.showToastLong(L10n.t("Photo not sent. Its metadata couldn't be removed."));
        } catch (Throwable unsaid) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "photo upload notice", unsaid);
        }
        return NOT_THERE;
    }

    /** Saves [from] again as an upright JPEG with nothing beside the picture. Android turns it the right way up. */
    private static void saveAsJpeg(File from, File to) throws IOException {
        Bitmap picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(from), (decoder, info, source) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            Size size = info.getSize();
            int part = 1;
            while ((long) (size.getWidth() / part) * (size.getHeight() / part) > MOST_PIXELS) part *= 2;
            decoder.setTargetSampleSize(part);
            // A photo cut short shows as far as it goes, as it would have in Facebook.
            decoder.setOnPartialImageListener(cut -> true);
        });
        try (OutputStream out = new FileOutputStream(to)) {
            if (!picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) throw new IOException("the photo wasn't saved again");
        } finally {
            picture.recycle();
        }
    }

    /**
     * A stream that gives a photo without its details, and anything else as it came. The photo is
     * read whole and cleaned at the first read. One that can't be cleaned fails every read, so none
     * of it goes out.
     */
    static final class CleanStream extends InputStream {
        private final InputStream source;
        private InputStream clean;
        private boolean stopped;

        CleanStream(InputStream source) {
            this.source = source;
        }

        private synchronized InputStream open() throws IOException {
            if (stopped) throw new IOException("the photo's details couldn't be removed");
            if (clean != null) return clean;
            byte[] head = new byte[PhotoCleaner.HEAD];
            boolean goesBack = source.markSupported();
            if (goesBack) source.mark(head.length);
            int length = fill(source, head);
            PhotoCleaner.Kind kind = PhotoCleaner.kind(head, length);
            if (kind == null) {
                if (goesBack) source.reset();
                clean = goesBack ? source : new SequenceInputStream(new ByteArrayInputStream(head, 0, length), source);
                return clean;
            }
            File whole = null;
            File copy = null;
            try {
                FeedFilterCounters.sawList(ROUTE, 1);
                whole = whole(head, length, source);
                copy = copy(kind, whole, whole.getName());
                clean = new ByteArrayInputStream(bytes(copy == null ? whole : copy));
                return clean;
            } catch (Throwable failure) {
                stopped = true;
                PhotoMetadata.stopped(failure);
                throw new IOException("the photo's details couldn't be removed");
            } finally {
                if (whole != null) whole.delete();
                if (copy != null) copy.delete();
            }
        }

        @Override public int read() throws IOException {
            return open().read();
        }

        @Override public int read(byte[] to, int offset, int length) throws IOException {
            return open().read(to, offset, length);
        }

        @Override public long skip(long length) throws IOException {
            return open().skip(length);
        }

        @Override public int available() throws IOException {
            return open().available();
        }

        @Override public boolean markSupported() {
            try {
                return open().markSupported();
            } catch (IOException failed) {
                return false;
            }
        }

        @Override public void mark(int limit) {
            try {
                open().mark(limit);
            } catch (IOException failed) {
                // The next read says so.
            }
        }

        @Override public void reset() throws IOException {
            open().reset();
        }

        @Override public void close() throws IOException {
            source.close();
        }
    }

    // ---- Files ----------------------------------------------------------------------------------

    private static File folder() throws IOException {
        Context context = Utils.getContext();
        File folder = new File(context.getCacheDir(), FOLDER);
        if (!folder.isDirectory() && !folder.mkdirs() && !folder.isDirectory()) throw new IOException("no folder for the copies");
        return folder;
    }

    /** Whether [file] is one of the copies made here. */
    private static boolean ours(File file) {
        File parent = file.getParentFile();
        return parent != null && parent.getName().equals(FOLDER);
    }

    /** Deletes copies whose uploads are long over. */
    private static void forgetOld(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File file : files) {
            if (Math.abs(now - file.lastModified()) > KEEP_MS) file.delete();
        }
    }

    /** A file of our own holding a photo that comes as a stream: its [length] first bytes, then the rest of [in]. */
    private static File whole(byte[] head, int length, InputStream in) throws IOException {
        File whole = File.createTempFile("whole-", ".part", folder());
        try (OutputStream out = new FileOutputStream(whole)) {
            out.write(head, 0, length);
            pour(in, out);
        } catch (IOException | RuntimeException failure) {
            whole.delete();
            throw failure;
        }
        return whole;
    }

    private static byte[] bytes(File from) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) Math.min(from.length(), 1 << 28));
        try (InputStream in = new FileInputStream(from)) {
            pour(in, bytes);
        }
        return bytes.toByteArray();
    }

    private static void pour(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[65536];
        for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) out.write(buffer, 0, read);
    }

    /** Reads until [into] is full or [in] ends, and answers how much there was. */
    private static int fill(InputStream in, byte[] into) throws IOException {
        int length = 0;
        while (length < into.length) {
            int read = in.read(into, length, into.length - length);
            if (read < 0) break;
            length += read;
        }
        return length;
    }

    private static String hash(InputStream in) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) digest.update(buffer, 0, read);
            StringBuilder hex = new StringBuilder();
            byte[] sum = digest.digest();
            for (int i = 0; i < 16; i++) hex.append(String.format("%02x", sum[i]));
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IOException(impossible);
        }
    }
}
