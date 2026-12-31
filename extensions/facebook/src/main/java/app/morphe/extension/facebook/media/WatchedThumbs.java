/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import app.morphe.extension.facebook.misc.ViewerAccount;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.stories.StorySeenButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The small pictures beside the entries of Recently watched (#742). Facebook's player hands the
 * patch no poster, so when a reel or video counts as watched, the frame on screen then is taken
 * from the largest video surface showing, a TextureView read back directly or a SurfaceView through
 * {@link PixelCopy}, scaled down to {@link #LONG_SIDE_PX} on its long side and kept as a JPEG in
 * the app's own files, named for the entry. A picture goes with its entry, every one goes with a
 * cleared list, and the folder keeps to {@link #FOLDER_CAP} bytes, the oldest pictures going
 * first. Each Facebook account's pictures are in a folder of their own, as its list is
 * ({@link ViewerAccount}). A video Android keeps from being copied, or a frame that can't be read,
 * leaves its entry without one. In the story viewer a full-size photo can also supply its picture.
 * Nothing leaves the phone.
 */
public final class WatchedThumbs {
    /** The folder under the app's files, the first account's. Another's name has the account's ending. */
    static final String FOLDER = "hushfacebook_watched_thumbs";
    /** The picture's long side, in pixels. */
    static final int LONG_SIDE_PX = 192;
    static final int JPEG_QUALITY = 70;
    /** No one picture is kept past this, in bytes. */
    static final int MOST_BYTES = 48 * 1024;
    /** The whole folder keeps to this, in bytes: a few hundred pictures. */
    static final long FOLDER_CAP = 4L * 1024 * 1024;
    /** A surface smaller than this on either side, in pixels, is a preview or an icon, not the video. */
    static final int SMALLEST_SURFACE_PX = 120;

    private static final String FAMILY = FamilyNames.RESUME_LONG_VIDEOS;
    static final String HOOK = "recently watched picture";

    /** The Facebook screen in front, whose video a counted watch is taken from. */
    private static volatile WeakReference<Activity> front = new WeakReference<>(null);

    private WatchedThumbs() {
    }

    /** A Facebook screen came to the front. */
    public static void activityResumed(@Nullable Activity activity) {
        if (activity != null) front = new WeakReference<>(activity);
    }

    public static void activityPaused(Activity activity) {
        if (front.get() == activity) front.clear();
    }

    /** The folder [account]'s pictures are in, or null without a context. */
    @Nullable
    static File folder(@Nullable Context context, String account) {
        return context == null ? null : new File(context.getFilesDir(), FOLDER + account);
    }

    /** The file of [kind]'s [id], letters, digits, dashes and underscores only. */
    static String fileName(String kind, String id) {
        StringBuilder name = new StringBuilder(kind).append('_');
        for (int i = 0; i < id.length() && name.length() < 100; i++) {
            char c = id.charAt(i);
            name.append((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-'
                    ? c : '_');
        }
        return name.append(".jpg").toString();
    }

    /** The picture of [entry] on [account]'s list, or null when it has none. */
    @Nullable
    public static File of(@Nullable Context context, String account, RecentlyWatched.Entry entry) {
        File folder = folder(context, account);
        if (folder == null) return null;
        File file = new File(folder, fileName(entry.kind, entry.id));
        return file.isFile() ? file : null;
    }

    /** Read files off the UI thread even when rows scroll fast. The page lists the account you're on. */
    public static void loadAsync(Context context, RecentlyWatched.Entry entry, Consumer<Bitmap> then) {
        String account = ViewerAccount.current();
        RecentlyWatched.writer.execute(() -> {
            Bitmap result = account == null ? null : load(context, account, entry);
            Utils.runOnMainThreadNowOrLater(() -> then.accept(result));
        });
    }

    /** [entry]'s picture, read back small for a row, or null. Never throws. */
    @Nullable
    static Bitmap load(@Nullable Context context, String account, RecentlyWatched.Entry entry) {
        try {
            File file = of(context, account, entry);
            return file == null ? null : BitmapFactory.decodeFile(file.getPath());
        } catch (Throwable failure) {
            Logger.printDebug(() -> "Recently watched: a picture couldn't be read: " + failure);
            return null;
        }
    }

    /**
     * Keeps [frame] as the picture of [kind] [id] on [account]'s list, scaled down, in place of any
     * it had, then trims the folder to its cap. False when nothing was kept. Never throws.
     */
    static synchronized boolean keep(@Nullable Context context, String account, String kind, String id,
                                     @Nullable Bitmap frame) {
        File folder = folder(context, account);
        if (folder == null || frame == null || frame.getWidth() <= 0 || frame.getHeight() <= 0 || blank(frame)) {
            return false;
        }
        File part = null;
        try {
            if (!folder.mkdirs() && !folder.isDirectory()) return false;
            float scale = Math.min(1f, LONG_SIDE_PX / (float) Math.max(frame.getWidth(), frame.getHeight()));
            int width = Math.max(1, Math.round(frame.getWidth() * scale));
            int height = Math.max(1, Math.round(frame.getHeight() * scale));
            Bitmap small = scale < 1f ? Bitmap.createScaledBitmap(frame, width, height, true) : frame;
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            boolean written = small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, jpeg);
            if (small != frame) small.recycle();
            if (!written || jpeg.size() == 0 || jpeg.size() > MOST_BYTES) return false;
            File file = new File(folder, fileName(kind, id));
            part = new File(folder, file.getName() + ".part");
            try (FileOutputStream out = new FileOutputStream(part)) {
                jpeg.writeTo(out);
            }
            if (!part.renameTo(file)) {
                if (!file.delete() || !part.renameTo(file)) return false;
            }
            part = null;
            trim(folder);
            return true;
        } catch (IOException | RuntimeException failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        } finally {
            if (part != null && part.exists() && !part.delete()) {
                Logger.printDebug(() -> "Recently watched: a part file stayed behind");
            }
        }
    }

    /**
     * Whether [frame] is black all over, as a video Android keeps from being copied reads, or one
     * not drawn yet: a 5 by 5 grid of its pixels, none brighter than a shade off black.
     */
    static boolean blank(Bitmap frame) {
        for (int row = 0; row < 5; row++) {
            for (int column = 0; column < 5; column++) {
                int x = (frame.getWidth() - 1) * column / 4;
                int y = (frame.getHeight() - 1) * row / 4;
                int pixel = frame.getPixel(x, y);
                int brightest = Math.max((pixel >> 16) & 0xFF, Math.max((pixel >> 8) & 0xFF, pixel & 0xFF));
                if (brightest > 16) return false;
            }
        }
        return true;
    }

    /** Deletes the oldest pictures in [folder] until it keeps to {@link #FOLDER_CAP}. */
    static void trim(File folder) {
        File[] files = folder.listFiles();
        if (files == null) return;
        long total = 0;
        for (File file : files) total += file.length();
        if (total <= FOLDER_CAP) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File file : files) {
            if (total <= FOLDER_CAP) break;
            long size = file.length();
            if (file.delete()) total -= size;
        }
    }

    /** Deletes every picture of [account]'s whose entry isn't one of [kept]: after a clear, every one. Never throws. */
    static synchronized void keepOnly(@Nullable Context context, String account, Collection<RecentlyWatched.Entry> kept) {
        File folder = folder(context, account);
        File[] files = folder == null ? null : folder.listFiles();
        if (files == null) return;
        Set<String> names = new HashSet<>();
        for (RecentlyWatched.Entry entry : kept) names.add(fileName(entry.kind, entry.id));
        for (File file : files) {
            if (!names.contains(file.getName()) && !file.delete()) {
                Logger.printDebug(() -> "Recently watched: a picture couldn't be deleted");
            }
        }
    }

    /** A pause invalidates this watch's screen even if the same activity resumes again. */
    static BooleanSupplier sameScreen() {
        WeakReference<Activity> resumed = front;
        Activity activity = resumed.get();
        if (activity == null || !copyable(activity.getWindow())) return () -> false;
        return () -> front == resumed && resumed.get() != null;
    }

    private static boolean copyable(@Nullable Window window) {
        return window != null && (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) == 0;
    }

    /** Recheck the window and the card or player on the main thread, including after PixelCopy. */
    @Nullable
    private static View sourceOf(Activity activity, Window window, RecentlyWatched.Entry entry,
                                 BooleanSupplier source, BooleanSupplier current) {
        if (activity != front.get() || activity.isFinishing() || activity.isDestroyed() ||
                window != activity.getWindow() || !copyable(window) || !source.getAsBoolean() || !current.getAsBoolean()) {
            return null;
        }
        boolean story = RecentlyWatched.STORY.equals(entry.kind);
        if (story != StorySeenButton.isViewer(activity) || (story && !StorySeenButton.showing(activity, entry.id))) {
            return null;
        }
        View root = window.peekDecorView();
        View video = largestSurface(root);
        if (!story) return video;
        View photo = largest(root, true);
        return inFront(photo, video) ? photo : video;
    }

    // Global visible rectangles don't subtract opaque siblings. On a tie, compare the
    // two branches at their nearest common parent, first by elevation and then draw order.
    private static boolean inFront(@Nullable View candidate, @Nullable View other) {
        if (candidate == null) return false;
        if (other == null) return true;
        long area = visibleArea(candidate), previous = visibleArea(other);
        if (area != previous) return area > previous;
        for (View a = candidate; a.getParent() instanceof ViewGroup; a = (View) a.getParent()) {
            ViewGroup parent = (ViewGroup) a.getParent();
            for (View b = other; b.getParent() instanceof ViewGroup; b = (View) b.getParent()) {
                if (b.getParent() == parent) {
                    if (a.getZ() != b.getZ()) return a.getZ() > b.getZ();
                    return parent.indexOfChild(a) > parent.indexOfChild(b);
                }
            }
        }
        return false;
    }

    private static long visibleArea(@Nullable View view) {
        if (view == null) return 0;
        Rect bounds = new Rect();
        return view.getGlobalVisibleRect(bounds) ? (long) bounds.width() * bounds.height() : 0;
    }

    /**
     * Read while the watch is current. Do not write a picture until the history entry has been kept:
     * [listed] then says on which account's list, or null when it wasn't.
     */
    static void takeFrame(RecentlyWatched.Entry entry, BooleanSupplier source, BooleanSupplier current,
                          CompletableFuture<String> listed) {
        Activity activity = front.get();
        if (activity == null) return;
        Window window = activity.getWindow();
        if (!copyable(window)) return;
        Context application = activity.getApplicationContext();
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                View surface = sourceOf(activity, window, entry, source, current);
                if (surface == null) return;
                frameOf(surface, frame -> {
                    try {
                        if (sourceOf(activity, window, entry, source, current) != surface) {
                            frame.recycle();
                            return;
                        }
                        listed.thenAcceptAsync(account -> {
                            try {
                                synchronized (WatchedThumbs.class) {
                                    // A delayed PixelCopy must not restore a picture after Clear.
                                    if (account != null && current.getAsBoolean()) {
                                        keep(application, account, entry.kind, entry.id, frame);
                                    }
                                }
                            } finally {
                                frame.recycle();
                            }
                        }, RecentlyWatched.writer);
                    } catch (Throwable failure) {
                        frame.recycle();
                        HookStatus.threw(FAMILY, HOOK, failure);
                    }
                });
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        });
    }

    @Nullable
    static View largestSurface(@Nullable View view) {
        return largest(view, false);
    }

    /** Ignore preloaded offscreen pages. Only a large story photo qualifies, never an avatar or an icon. */
    @Nullable
    static View largest(@Nullable View view, boolean photo) {
        if (view == null || view.getVisibility() != View.VISIBLE || view.getAlpha() == 0 || !view.isShown()) return null;
        View best = null;
        if (photo ? view instanceof ImageView && ((ImageView) view).getImageAlpha() != 0
                && ((ImageView) view).getDrawable() != null && ((ImageView) view).getDrawable().getAlpha() != 0
                : view instanceof TextureView || view instanceof SurfaceView) {
            Rect visible = new Rect();
            if (view.getGlobalVisibleRect(visible) && visible.width() >= SMALLEST_SURFACE_PX
                    && visible.height() >= SMALLEST_SURFACE_PX
                    && (!photo || (visible.width() * 2 >= view.getRootView().getWidth()
                        && visible.height() * 3 >= view.getRootView().getHeight()))) best = view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = largest(group.getChildAt(i), photo);
                if (inFront(found, best)) {
                    best = found;
                }
            }
        }
        return best;
    }

    /** Hands [then] a frame of [surface], scaled down already where that's free, or nothing when it can't be read. */
    private static void frameOf(View surface, Consumer<Bitmap> then) {
        float scale = Math.min(1f, LONG_SIDE_PX / (float) Math.max(surface.getWidth(), surface.getHeight()));
        int width = Math.max(1, Math.round(surface.getWidth() * scale));
        int height = Math.max(1, Math.round(surface.getHeight() * scale));
        if (surface instanceof ImageView) {
            Bitmap picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(picture);
            canvas.scale(scale, scale);
            surface.draw(canvas);
            then.accept(picture);
            return;
        }
        if (surface instanceof TextureView) {
            TextureView texture = (TextureView) surface;
            if (!texture.isAvailable()) return;
            Bitmap frame = texture.getBitmap(width, height);
            if (frame != null) then.accept(frame);
            return;
        }
        SurfaceView view = (SurfaceView) surface;
        if (view.getHolder() == null || view.getHolder().getSurface() == null
                || !view.getHolder().getSurface().isValid()) {
            return;
        }
        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        PixelCopy.request(view, frame, result -> {
            if (result == PixelCopy.SUCCESS) {
                then.accept(frame);
            } else {
                frame.recycle();
                Logger.printDebug(() -> "Recently watched: the video's frame couldn't be copied (" + result + ")");
            }
        }, new Handler(Looper.getMainLooper()));
    }
}
