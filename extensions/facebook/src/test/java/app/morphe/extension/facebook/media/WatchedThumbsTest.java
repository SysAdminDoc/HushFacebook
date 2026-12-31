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
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;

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
import java.util.ArrayDeque;
import java.util.Collections;

import app.morphe.extension.facebook.misc.ViewerAccountForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.stories.StorySeenButton;
import app.morphe.extension.facebook.stories.StorySeenForTests;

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
        // The playback fixture turns off history checks until the history timer is installed.
        ResumePlaybackForTests.install();
        RecentlyWatchedForTests.install();
        WatchedThumbsForTests.deleteAll(context);
    }

    @After
    public void restore() {
        WatchedThumbsForTests.deleteAll(context);
        Settings.RECENTLY_WATCHED.resetToDefault();
        ResumePlaybackForTests.forget();
        StorySeenForTests.reset();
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
        assertTrue(WatchedThumbs.keep(context, "", RecentlyWatched.REEL, "123", frame(1080, 1920, Color.rgb(30, 140, 200))));
        File file = WatchedThumbs.of(context, "", entry(RecentlyWatched.REEL, "123"));
        assertNotNull(file);
        assertEquals(RecentlyWatched.REEL + "_123.jpg", file.getName());
        assertTrue("kept small", file.length() <= WatchedThumbs.MOST_BYTES);
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), size);
        assertEquals(WatchedThumbs.LONG_SIDE_PX, size.outHeight);
        assertEquals(108, size.outWidth);
        assertNotNull(WatchedThumbs.load(context, "", entry(RecentlyWatched.REEL, "123")));
        assertNull("another entry has none", WatchedThumbs.of(context, "", entry(RecentlyWatched.VIDEO, "123")));
        // Each dot and slash of "../x" becomes an underscore after the kind's own.
        assertEquals("an id is never a path", RecentlyWatched.VIDEO + "____x.jpg",
                WatchedThumbs.fileName(RecentlyWatched.VIDEO, "../x"));
    }

    @Test
    public void aBlackFrameIsNotKept() {
        assertFalse(WatchedThumbs.keep(context, "", RecentlyWatched.VIDEO, "v1", frame(640, 360, Color.BLACK)));
        assertNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.VIDEO, "v1")));
        assertFalse(WatchedThumbs.keep(context, "", RecentlyWatched.VIDEO, "v1", null));
    }

    @Test
    public void theFolderKeepsToItsCapOldestFirst() throws Exception {
        assertTrue(WatchedThumbs.keep(context, "", RecentlyWatched.VIDEO, "old", frame(640, 360, Color.RED)));
        File old = WatchedThumbs.of(context, "", entry(RecentlyWatched.VIDEO, "old"));
        assertTrue(old.setLastModified(1_000L));
        File folder = WatchedThumbs.folder(context, "");
        // A stand-in that fills the folder past its cap, newer than the picture.
        File big = new File(folder, "filler.jpg");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(big)) {
            out.write(new byte[(int) WatchedThumbs.FOLDER_CAP]);
        }
        assertTrue(big.setLastModified(2_000L));
        assertTrue(WatchedThumbs.keep(context, "", RecentlyWatched.VIDEO, "new", frame(640, 360, Color.GREEN)));
        assertFalse("the oldest went first", old.exists());
        assertFalse("then the next oldest, until the folder fits", big.exists());
        assertNotNull("the picture just kept stays", WatchedThumbs.of(context, "", entry(RecentlyWatched.VIDEO, "new")));
    }

    @Test
    public void aPictureGoesWithItsEntryAndAllGoWithAClear() {
        assertTrue(WatchedThumbs.keep(context, "", RecentlyWatched.REEL, "r1", frame(720, 1280, Color.BLUE)));
        assertTrue(WatchedThumbs.keep(context, "", RecentlyWatched.REEL, "r2", frame(720, 1280, Color.BLUE)));
        RecentlyWatchedForTests.watched(RecentlyWatched.REEL, "r1", null, null, null, System.currentTimeMillis(), 0);
        RecentlyWatchedForTests.watched(RecentlyWatched.REEL, "r2", null, null, null, System.currentTimeMillis(), 0);

        RecentlyWatched.Entry gone = RecentlyWatched.remove(entry(RecentlyWatched.REEL, "r2"));
        assertNotNull(gone);
        assertNotNull("kept while Undo can still bring it back",
                WatchedThumbs.of(context, "", entry(RecentlyWatched.REEL, "r2")));
        RecentlyWatched.age();
        assertNull("gone with its entry", WatchedThumbs.of(context, "", entry(RecentlyWatched.REEL, "r2")));
        assertNotNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.REEL, "r1")));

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
            Settings.RECENTLY_WATCHED.save(true);
            StorySeenButton.activityResumed(activity);
            StorySeenForTests.activeCard(story.id);
            RecentlyWatched.storyViewed(story.id, "bucket", null);
            assertNotNull(WatchedThumbs.of(context, "", story));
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
            RecentlyWatched.storyViewed(story.id, "bucket", null);
            assertNull(WatchedThumbs.of(context, "", story));
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    /** The viewer can letterbox a photo when its aspect ratio differs from the display. */
    private static int center(Bitmap image) {
        return image.getPixel(image.getWidth() / 2, image.getHeight() / 2);
    }

    private static ImageView storyPhoto(Activity activity) {
        ImageView photo = new ImageView(activity);
        photo.setImageBitmap(frame(360, 640, Color.RED));
        activity.setContentView(photo);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        WatchedThumbs.activityResumed(activity);
        StorySeenButton.activityResumed(activity);
        return photo;
    }

    private static Activity viewer() {
        return Robolectric.buildActivity(com.facebook.stories.viewer.activity.StoryViewerActivity.class)
                .setup().get();
    }

    private static ArrayDeque<Runnable> delayWrites() {
        Settings.RECENTLY_WATCHED.save(true);
        ArrayDeque<Runnable> work = new ArrayDeque<>();
        RecentlyWatched.writer = work::add;
        return work;
    }

    private static void finish(ArrayDeque<Runnable> work) {
        while (!work.isEmpty()) work.remove().run();
    }

    @Test
    public void swipingInTheSameViewerNeverSavesTheNextStoryUnderThePreviousOne() {
        Activity activity = viewer();
        ImageView photo = storyPhoto(activity);
        try {
            ArrayDeque<Runnable> work = delayWrites();
            StorySeenForTests.activeCard("first");
            RecentlyWatched.storyViewed("first", "bucket", null);
            photo.setImageBitmap(frame(360, 640, Color.BLUE));
            StorySeenForTests.activeCard("second");
            RecentlyWatched.storyViewed("second", "bucket", null);
            finish(work);

            assertEquals(2, RecentlyWatched.entries().size());
            Bitmap first = WatchedThumbs.load(context, "", entry(RecentlyWatched.STORY, "first"));
            assertTrue("first story got the next story's blue image", first == null || Color.red(center(first)) > 200);
            Bitmap second = WatchedThumbs.load(context, "", entry(RecentlyWatched.STORY, "second"));
            assertNotNull(second);
            assertTrue(Color.blue(center(second)) > 200);
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    /** A frame taken on one account and written after a switch goes with that account's list. */
    @Test
    public void aPictureWrittenAfterASwitchGoesToTheAccountItWasTakenOn() {
        ViewerAccountForTests.install();
        ViewerAccountForTests.signIn(ViewerAccountForTests.FIRST);
        assertEquals("", ViewerAccountForTests.ending());
        ViewerAccountForTests.signIn(ViewerAccountForTests.SECOND);
        String second = ViewerAccountForTests.ending();
        Activity activity = viewer();
        storyPhoto(activity);
        try {
            ArrayDeque<Runnable> work = delayWrites();
            StorySeenForTests.activeCard("one");
            RecentlyWatched.storyViewed("one", "bucket", null);
            ViewerAccountForTests.signIn(ViewerAccountForTests.FIRST);
            finish(work);
            assertNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.STORY, "one")));
            assertNotNull(WatchedThumbs.of(context, second, entry(RecentlyWatched.STORY, "one")));
        } finally {
            WatchedThumbs.activityPaused(activity);
            WatchedThumbs.keepOnly(context, second, Collections.emptyList());
            ViewerAccountForTests.forget();
        }
    }

    @Test
    public void aLateWatchNotificationCannotUseTheCardNowOnScreen() {
        Activity activity = viewer();
        storyPhoto(activity);
        try {
            Settings.RECENTLY_WATCHED.save(true);
            StorySeenForTests.activeCard("second");
            RecentlyWatched.storyViewed("first", "bucket", null);
            assertEquals(1, RecentlyWatched.entries().size());
            assertNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.STORY, "first")));
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    @Test
    public void aSecureStoryCannotBorrowTheNextWindowEvenForTheSameCard() {
        Activity secure = viewer();
        storyPhoto(secure);
        secure.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        ArrayDeque<Runnable> work = delayWrites();
        StorySeenForTests.activeCard("one");
        RecentlyWatched.storyViewed("one", "bucket", null);
        WatchedThumbs.activityPaused(secure);
        Activity next = viewer();
        storyPhoto(next);
        try {
            StorySeenForTests.activeCard("one");
            finish(work);
            assertEquals(1, RecentlyWatched.entries().size());
            assertNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.STORY, "one")));
        } finally {
            WatchedThumbs.activityPaused(next);
        }
    }

    private static final class Playing extends TextureView {
        int color = Color.RED;
        Playing(Activity activity) { super(activity); }
        @Override public boolean isAvailable() { return true; }
        @Override public Bitmap getBitmap(int width, int height) { return frame(width, height, color); }
    }

    @Test
    public void anEquallyLargePhotoInFrontOfAVideoSuppliesItsOwnPreview() {
        Activity activity = viewer();
        ImageView photo = storyPhoto(activity);
        Playing old = new Playing(activity);
        old.color = Color.BLUE;
        activity.addContentView(old, new FrameLayout.LayoutParams(-1, -1));
        photo.bringToFront();
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        try {
            Settings.RECENTLY_WATCHED.save(true);
            assertEquals(photo.getWidth(), old.getWidth());
            assertEquals(photo.getHeight(), old.getHeight());
            StorySeenForTests.activeCard("in-front");
            RecentlyWatched.storyViewed("in-front", "bucket", null);
            Bitmap image = WatchedThumbs.load(context, "", entry(RecentlyWatched.STORY, "in-front"));
            assertNotNull(image);
            assertTrue("selected the covered video", Color.red(center(image)) > 200);
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    @Test
    public void aVideoLeavingTheScreenCannotStandInForTheCurrentStoryPhoto() {
        Activity activity = viewer();
        ImageView photo = storyPhoto(activity);
        Playing old = new Playing(activity);
        old.color = Color.BLUE;
        activity.addContentView(old, new FrameLayout.LayoutParams(WatchedThumbs.SMALLEST_SURFACE_PX, -1));
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        try {
            Settings.RECENTLY_WATCHED.save(true);
            assertTrue(photo.getWidth() > old.getWidth());
            StorySeenForTests.activeCard("photo");
            RecentlyWatched.storyViewed("photo", "bucket", null);
            Bitmap image = WatchedThumbs.load(context, "", entry(RecentlyWatched.STORY, "photo"));
            assertNotNull(image);
            assertTrue("stored the outgoing video", Color.red(center(image)) > 200);
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    @Test
    public void aReusedPlayerAndTextureCannotSupplyTheNextReelsFrame() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Playing video = new Playing(activity);
        activity.setContentView(video);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        WatchedThumbs.activityResumed(activity);
        try {
            ArrayDeque<Runnable> work = delayWrites();
            ResumePlaybackForTests.Params params = new ResumePlaybackForTests.Params("123", 30_000);
            params.reel = true;
            ResumePlaybackForTests.Player player = new ResumePlaybackForTests.Player(params);
            RecentlyWatched.started(player);
            player.position = 3_000;
            RecentlyWatchedForTests.runChecks();
            params.id = "456";
            video.color = Color.BLUE;
            finish(work);

            Bitmap first = WatchedThumbs.load(context, "", entry(RecentlyWatched.REEL, "123"));
            assertTrue("the first reel got a blue frame", first == null || Color.red(center(first)) > 200);
            RecentlyWatched.started(player);
            player.position = 6_000;
            RecentlyWatchedForTests.runChecks();
            finish(work);
            Bitmap second = WatchedThumbs.load(context, "", entry(RecentlyWatched.REEL, "456"));
            assertNotNull(second);
            assertTrue(Color.blue(center(second)) > 200);
        } finally {
            WatchedThumbs.activityPaused(activity);
        }
    }

    @Test
    public void anotherPlayerStartingBeforeTheWatchCheckTakesOverTheScreen() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        Playing video = new Playing(activity);
        activity.setContentView(video);
        org.robolectric.shadows.ShadowLooper.idleMainLooper();
        WatchedThumbs.activityResumed(activity);
        try {
            Settings.RECENTLY_WATCHED.save(true);
            ResumePlaybackForTests.Player first = new ResumePlaybackForTests.Player(
                    new ResumePlaybackForTests.Params("123", 30_000));
            RecentlyWatched.started(first);
            first.position = 3_000;
            ResumePlaybackForTests.Player next = new ResumePlaybackForTests.Player(
                    new ResumePlaybackForTests.Params("456", 30_000));
            RecentlyWatched.started(next);
            video.color = Color.BLUE;
            RecentlyWatchedForTests.runChecks();
            assertEquals(1, RecentlyWatched.entries().size());
            assertNull(WatchedThumbs.of(context, "", entry(RecentlyWatched.VIDEO, "123")));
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
