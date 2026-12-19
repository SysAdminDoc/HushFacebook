/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;

import app.morphe.extension.shared.SettingsContextRule;

/**
 * #742: Recently watched's pictures. A frame is kept small, as a JPEG named for its entry, in place
 * of the one before; a black frame isn't kept; the folder keeps to its cap with the oldest going
 * first; a picture goes when its entry leaves the list, and every one when the list is cleared. The
 * video surface a frame is taken from is the largest one showing.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class WatchedThumbsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Context context = RuntimeEnvironment.getApplication();

    @Before
    public void start() {
        RecentlyWatchedForTests.install();
        WatchedThumbsForTests.deleteAll(context);
    }

    @After
    public void restore() {
        WatchedThumbsForTests.deleteAll(context);
        RecentlyWatchedForTests.forget();
    }

    private static Bitmap frame(int width, int height, int color) {
        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        frame.eraseColor(color);
        return frame;
    }

    private static RecentlyWatched.Entry entry(String kind, String id) {
        return new RecentlyWatched.Entry(kind, id, null, null, null, 1_000L, 0);
    }

    @Test
    public void aFrameIsKeptSmallAndNamedForItsEntry() {
        assertTrue(WatchedThumbs.keep(context, RecentlyWatched.REEL, "123", frame(1080, 1920, Color.rgb(30, 140, 200))));
        File file = WatchedThumbs.of(context, entry(RecentlyWatched.REEL, "123"));
        assertNotNull(file);
        assertEquals(RecentlyWatched.REEL + "_123.jpg", file.getName());
        assertTrue("kept small", file.length() <= WatchedThumbs.MOST_BYTES);
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), size);
        assertEquals(WatchedThumbs.LONG_SIDE_PX, size.outHeight);
        assertEquals(108, size.outWidth);
        assertNotNull(WatchedThumbs.load(context, entry(RecentlyWatched.REEL, "123")));
        assertNull("another entry has none", WatchedThumbs.of(context, entry(RecentlyWatched.VIDEO, "123")));
        // Each dot and slash of "../x" becomes an underscore after the kind's own.
        assertEquals("an id is never a path", RecentlyWatched.VIDEO + "____x.jpg",
                WatchedThumbs.fileName(RecentlyWatched.VIDEO, "../x"));
    }

    @Test
    public void aBlackFrameIsNotKept() {
        assertFalse(WatchedThumbs.keep(context, RecentlyWatched.VIDEO, "v1", frame(640, 360, Color.BLACK)));
        assertNull(WatchedThumbs.of(context, entry(RecentlyWatched.VIDEO, "v1")));
        assertFalse(WatchedThumbs.keep(context, RecentlyWatched.VIDEO, "v1", null));
    }

    @Test
    public void theFolderKeepsToItsCapOldestFirst() throws Exception {
        assertTrue(WatchedThumbs.keep(context, RecentlyWatched.VIDEO, "old", frame(640, 360, Color.RED)));
        File old = WatchedThumbs.of(context, entry(RecentlyWatched.VIDEO, "old"));
        assertTrue(old.setLastModified(1_000L));
        File folder = WatchedThumbs.folder(context);
        // A stand-in that fills the folder past its cap, newer than the picture.
        File big = new File(folder, "filler.jpg");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(big)) {
            out.write(new byte[(int) WatchedThumbs.FOLDER_CAP]);
        }
        assertTrue(big.setLastModified(2_000L));
        assertTrue(WatchedThumbs.keep(context, RecentlyWatched.VIDEO, "new", frame(640, 360, Color.GREEN)));
        assertFalse("the oldest went first", old.exists());
        assertFalse("then the next oldest, until the folder fits", big.exists());
        assertNotNull("the picture just kept stays", WatchedThumbs.of(context, entry(RecentlyWatched.VIDEO, "new")));
    }

    @Test
    public void aPictureGoesWithItsEntryAndAllGoWithAClear() {
        assertTrue(WatchedThumbs.keep(context, RecentlyWatched.REEL, "r1", frame(720, 1280, Color.BLUE)));
        assertTrue(WatchedThumbs.keep(context, RecentlyWatched.REEL, "r2", frame(720, 1280, Color.BLUE)));
        RecentlyWatchedForTests.watched(RecentlyWatched.REEL, "r1", null, null, null, System.currentTimeMillis(), 0);
        RecentlyWatchedForTests.watched(RecentlyWatched.REEL, "r2", null, null, null, System.currentTimeMillis(), 0);

        RecentlyWatched.Entry gone = RecentlyWatched.remove(entry(RecentlyWatched.REEL, "r2"));
        assertNotNull(gone);
        assertNotNull("kept while Undo can still bring it back",
                WatchedThumbs.of(context, entry(RecentlyWatched.REEL, "r2")));
        RecentlyWatched.age();
        assertNull("gone with its entry", WatchedThumbs.of(context, entry(RecentlyWatched.REEL, "r2")));
        assertNotNull(WatchedThumbs.of(context, entry(RecentlyWatched.REEL, "r1")));

        RecentlyWatched.clear();
        assertEquals("every picture goes with the list", 0, WatchedThumbsForTests.count(context));
    }

    @Test
    public void theStoryViewerUsesThePhotoAndIgnoresIconsHiddenPhotosAndSecureWindows() {
        Activity activity = Robolectric.buildActivity(com.facebook.stories.viewer.activity.StoryViewerActivity.class)
                .setup().get();
        FrameLayout screen = new FrameLayout(activity);
        android.widget.ImageView photo = new android.widget.ImageView(activity);
        photo.setImageBitmap(frame(360, 640, Color.RED));
        android.widget.ImageView avatar = new android.widget.ImageView(activity);
        avatar.setImageBitmap(frame(48, 48, Color.BLUE));
        screen.addView(photo, new FrameLayout.LayoutParams(-1, -1));
        screen.addView(avatar, new FrameLayout.LayoutParams(48, 48));
        activity.setContentView(screen);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        WatchedThumbs.activityResumed(activity);
        try {
            assertSame(photo, WatchedThumbs.largest(screen, true));
            RecentlyWatched.Entry story = entry(RecentlyWatched.STORY, "s");
            WatchedThumbs.takeFrame(story, () -> true);
            assertNotNull(WatchedThumbs.of(context, story));
            photo.setImageAlpha(0);
            assertNull("the picture is transparent", WatchedThumbs.largest(screen, true));
            photo.setImageAlpha(255);
            assertSame(photo, WatchedThumbs.largest(screen, true));
            photo.setAlpha(0f);
            assertNull("the whole view is transparent", WatchedThumbs.largest(screen, true));
            photo.setAlpha(1f);
            assertSame(photo, WatchedThumbs.largest(screen, true));
            WatchedThumbsForTests.deleteAll(context);
            activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            WatchedThumbs.takeFrame(story, () -> true);
            assertNull(WatchedThumbs.of(context, story));
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    @Test
    public void theFrameComesFromTheLargestVideoShowing() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout screen = new FrameLayout(activity);
        TextureView small = new TextureView(activity);
        SurfaceView large = new SurfaceView(activity);
        View icon = new TextureView(activity);
        screen.addView(small, new FrameLayout.LayoutParams(300, 200));
        screen.addView(large, new FrameLayout.LayoutParams(720, 1280));
        screen.addView(icon, new FrameLayout.LayoutParams(40, 40));
        activity.setContentView(screen);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        assertSame(large, WatchedThumbs.largestSurface(activity.getWindow().getDecorView()));
        large.setVisibility(View.GONE);
        assertSame(small, WatchedThumbs.largestSurface(activity.getWindow().getDecorView()));
        small.setVisibility(View.GONE);
        assertNull("an icon-sized surface isn't a video", WatchedThumbs.largestSurface(activity.getWindow().getDecorView()));
    }
}
