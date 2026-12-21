/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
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
import org.robolectric.shadows.ShadowToast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.media.ResumePlaybackForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Issue #715: a reel's More sheet gets a Save photo row while Download any reel is on, and its tap
 * saves the picture the reel's video surface shows, as a JPEG photo through the usual save.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h1920dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class ReelPhotoTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int SCREEN_WIDTH = 1080;
    private static final int SCREEN_HEIGHT = 1920;
    private static final String VIDEO_ID = "2233445566778899";

    private Context context;
    private Activity activity;
    private FrameLayout reel;
    private final List<Thread> workers = new ArrayList<>();

    /** A reel's video view showing [shown], the way a playing TextureView hands over its picture. */
    private static final class ShownTexture extends TextureView {
        private final Bitmap shown;

        ShownTexture(Context context, Bitmap shown) {
            super(context);
            this.shown = shown;
        }

        @Override
        public boolean isAvailable() {
            return shown != null;
        }

        @Override
        public Bitmap getBitmap() {
            return shown;
        }
    }

    @Before
    public void setUp() {
        clean();
        context = RuntimeEnvironment.getApplication();
        MediaDownload.threadsForTests = (work, name) -> {
            Thread worker = new Thread(work, name);
            workers.add(worker);
            return worker;
        };
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        reel = new FrameLayout(activity);
        activity.setContentView(reel);
    }

    @After
    public void tearDown() throws Exception {
        for (Thread worker : workers) worker.join(10_000);
        MediaDownload.threadsForTests = null;
        clean();
    }

    private static void clean() {
        HookStatus.clear();
        PauseForTests.resume();
        Settings.DOWNLOAD_REELS.resetToDefault();
        Settings.DOWNLOAD_VIDEOS.resetToDefault();
        Settings.COPY_TEXT_LENS.resetToDefault();
        ResumePlaybackForTests.forgetScreen();
        Utils.setActivity(null);
        LogBufferManager.clearLogBuffer();
    }

    /** [video] filling a player [width] by [height] in the middle of the screen, as the reel's own player holds it. */
    private void show(View video, int width, int height) {
        FrameLayout player = new FrameLayout(activity);
        player.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        reel.addView(player, new FrameLayout.LayoutParams(width, height, Gravity.CENTER));
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(SCREEN_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(SCREEN_HEIGHT, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, SCREEN_WIDTH, SCREEN_HEIGHT);
    }

    private static Bitmap picture() {
        Bitmap frame = Bitmap.createBitmap(72, 128, Bitmap.Config.ARGB_8888);
        frame.eraseColor(Color.rgb(200, 40, 70));
        return frame;
    }

    private static String line() {
        List<String> lines = HookStatus.report();
        assertEquals(lines.toString(), 1, lines.size());
        return lines.get(0);
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    @Test
    public void aStoryMenuCannotCopyTheVideoOnItsReplacementCard() {
        Settings.COPY_TEXT_LENS.save(true);
        // Facebook opens the Story in its own window. The application has no main activity here.
        Utils.setActivity(null);
        ShownTexture texture = new ShownTexture(activity, picture());
        show(texture, 720, 960);
        ResumePlaybackForTests.Player player = ResumePlaybackForTests.playingOn(VIDEO_ID, texture, false);
        class Card {
            final com.facebook.graphservice.tree.TreeJNI media =
                    new com.facebook.graphservice.tree.TreeJNI().holding("is_public", true)
                            .with("id", VIDEO_ID).with("playable_url", "https://video.xx.fbcdn.net/v/t42/clip.mp4");
        }
        Card card = new Card();
        assertNull(StoryPhoto.lensTitle(context, card));
        activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        assertNull(StoryPhoto.lensTitle(activity, card));
        activity.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        assertNotNull(StoryPhoto.lensTitle(new android.content.ContextWrapper(activity), card));
        Object item = new Object();
        StoryPhoto.lensOffered(item);
        card.media.with("id", "next");
        player.params.id = "next";
        assertTrue(StoryPhoto.lensTapped(activity, card, item));
        idle();
        assertTrue("the old menu started a copy for the new player", workers.isEmpty());
    }

    @Test
    public void copyTextHandsOnlyTheSelectedFrameToTheChooserAndNeverAStaleOrSecureSurface() throws Exception {
        Settings.COPY_TEXT_LENS.save(true);
        Bitmap source = picture();
        ShownTexture texture = new ShownTexture(activity, source);
        show(texture, 720, 960);
        ResumePlaybackForTests.Player player = ResumePlaybackForTests.playingOn(VIDEO_ID, texture, false);
        assertNull(PhotoSearch.forReel(activity, "not-playing"));
        PhotoSearch row = PhotoSearch.forReel(activity, VIDEO_ID);
        assertNotNull(row);
        assertTrue(workers.isEmpty());
        assertNull(shadowOf(activity).getNextStartedActivity());
        player.params.id = "next";
        row.run();
        idle();
        assertTrue("a stale row copied another reel", workers.isEmpty());
        player.params.id = VIDEO_ID;
        activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        assertNull(PhotoSearch.forReel(activity, VIDEO_ID));
        row.run();
        idle();
        assertTrue(workers.isEmpty());
        activity.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        Settings.COPY_TEXT_LENS.save(false);
        row.run();
        idle();
        assertTrue("switch off while the menu was open", workers.isEmpty());
        Settings.COPY_TEXT_LENS.save(true);
        row.run();
        idle();
        assertEquals(1, workers.size());
        workers.get(0).join(10_000);
        idle();
        Intent chooser = shadowOf(activity).getNextStartedActivity();
        assertNotNull(chooser);
        assertEquals(Intent.ACTION_CHOOSER, chooser.getAction());
        Intent send = chooser.getParcelableExtra(Intent.EXTRA_INTENT);
        assertEquals(Intent.ACTION_SEND, send.getAction());
        assertNull(send.getPackage());
        assertNull(send.getComponent());
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.getFlags());
        assertEquals(1, send.getClipData().getItemCount());
        Uri uri = send.getClipData().getItemAt(0).getUri();
        File file = PhotoSearchFiles.photoOf(context, uri);
        assertNotNull(file);
        Bitmap copy = BitmapFactory.decodeFile(file.getPath());
        assertEquals("only the texture was read", 72, copy.getWidth());
        assertEquals(128, copy.getHeight());
    }

    @Test
    public void theFeedMenuOffersOnlyTheLiveVideoThatIsPlaying() {
        Settings.COPY_TEXT_LENS.save(true);
        Settings.DOWNLOAD_VIDEOS.save(false);
        ShownTexture texture = new ShownTexture(activity, picture());
        show(texture, 720, 960);
        ResumePlaybackForTests.Player player = ResumePlaybackForTests.playingOn("1234567890123456", texture, true);
        assertEquals(3, liveMenuSize());
        player.params.id = "another";
        assertEquals(2, liveMenuSize());
        assertTrue(workers.isEmpty());
    }

    private int liveMenuSize() {
        android.view.Menu menu = VideoMenuItemForTests.facebooksMenu(activity);
        VideoMenuItem.add(menu, new View(activity), VideoMenuItemForTests.videoPost(), 0,
                VideoMenuItemForTests.ATTACHMENTS, VideoMenuItemForTests.MEDIA,
                VideoMenuItemForTests.ATTACHED_STORY, PhotoMenuItemForTests.SUBATTACHMENTS);
        return menu.size();
    }

    @Test
    public void aReelsSheetGetsTheRowWhileDownloadAnyReelIsOn() {
        Settings.DOWNLOAD_REELS.save(true);
        assertNotNull(ReelPhoto.forReel(activity, VIDEO_ID));
        assertEquals("Save photo", ReelPhoto.label());
        assertTrue(line(), line().contains(ReelPhoto.ROW_ADDED + " 1"));
    }

    @Test
    public void theSwitchAPauseOrNoScreenLeaveTheSheetAlone() {
        Settings.DOWNLOAD_REELS.save(false);
        assertNull(ReelPhoto.forReel(activity, VIDEO_ID));
        Settings.DOWNLOAD_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull(ReelPhoto.forReel(activity, VIDEO_ID));
        PauseForTests.resume();
        // The app's own Context has no screen behind it, and with none showing there's nothing to copy.
        assertNull(ReelPhoto.forReel(context, VIDEO_ID));
        assertNull(ReelPhoto.forReel(null, VIDEO_ID));
        Utils.setActivity(activity);
        assertNotNull("the screen showing stands in", ReelPhoto.forReel(context, VIDEO_ID));
        activity.finish();
        assertNull(ReelPhoto.forReel(activity, VIDEO_ID));
    }

    @Test
    public void aMenuOpenedBeforeTheWindowBecameSecureCannotSaveItsFrame() {
        Settings.DOWNLOAD_REELS.save(true);
        show(new ShownTexture(activity, picture()), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ReelPhoto row = ReelPhoto.forReel(activity, VIDEO_ID);
        assertNotNull(row);
        activity.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        row.run();
        idle();
        assertTrue(workers.isEmpty());
        assertNull(ReelPhoto.forReel(activity, VIDEO_ID));
    }

    @Test
    public void theTapSavesTheReelsPictureAsAJpegPhoto() throws Exception {
        Settings.DOWNLOAD_REELS.save(true);
        MediaSaveTest.Gallery gallery = Robolectric.setupContentProvider(MediaSaveTest.Gallery.class, MediaStore.AUTHORITY);
        Uri photo = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 1);
        ByteArrayOutputStream published = new ByteArrayOutputStream();
        shadowOf(context.getContentResolver()).registerOutputStream(photo, published);
        Bitmap frame = picture();
        show(new ShownTexture(activity, frame), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);

        ReelPhoto row = ReelPhoto.forReel(activity, VIDEO_ID);
        assertNotNull(row);
        row.run();
        idle();
        assertEquals("one save started", 1, workers.size());
        workers.get(0).join(10_000);
        assertFalse("the save didn't finish", workers.get(0).isAlive());
        idle();

        assertEquals(gallery.inserts.toString(), Collections.singletonList(photo), gallery.inserts);
        ContentValues row1 = gallery.rows.get(1L);
        assertEquals("image/jpeg", row1.getAsString(MediaStore.MediaColumns.MIME_TYPE));
        String name = row1.getAsString(MediaStore.MediaColumns.DISPLAY_NAME);
        assertTrue(name, name.matches("FB_IMG_\\d{8}_\\d{6}\\.jpg"));
        byte[] saved = published.toByteArray();
        assertTrue("nothing was published", saved.length > 2);
        assertEquals("a JPEG's start of image", 0xFF, saved[0] & 0xFF);
        assertEquals(0xD8, saved[1] & 0xFF);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(saved, 0, saved.length, bounds);
        assertEquals("the reel's picture at its own size", 72, bounds.outWidth);
        assertEquals(128, bounds.outHeight);
        assertTrue("the copy is let go once saved", frame.isRecycled());
        File work = new File(context.getCacheDir(), "hushfacebook-save");
        String[] left = work.list((folder, file) -> file.startsWith("frame"));
        assertTrue("the work file is gone", left == null || left.length == 0);
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains(ReelPhoto.FRAME_COPIED + " 1"));
    }

    @Test
    public void aSmallPlayerOrAVideoNotShowingYetSaysItCouldNotGetThePhoto() throws Exception {
        Settings.DOWNLOAD_REELS.save(true);
        // A feed video's player across the middle of the screen isn't a reel filling it.
        show(new ShownTexture(activity, picture()), SCREEN_WIDTH, 608);
        assertNull(ReelPhoto.videoOf(activity));
        ReelPhoto.save(activity, context, VIDEO_ID);
        idle();
        assertEquals("Couldn't get this photo. Try again in a moment.", ShadowToast.getTextOfLatestToast());

        // A reel filling the screen whose picture isn't there yet.
        reel.removeAllViews();
        ShadowToast.reset();
        show(new ShownTexture(activity, null), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        assertNotNull(ReelPhoto.videoOf(activity));
        ReelPhoto.save(activity, context, VIDEO_ID);
        idle();
        assertEquals("Couldn't get this photo. Try again in a moment.", ShadowToast.getTextOfLatestToast());
        assertTrue("nothing was saved", workers.isEmpty());
    }

    @Test
    public void aViewThatIsNoVideoGivesNoPicture() {
        Bitmap[] got = { picture() };
        ReelPhoto.copy(new View(activity), frame -> got[0] = frame);
        assertNull(got[0]);
        assertFalse("nothing to save starts nothing", MediaDownload.saveFrame(context, null, PostDetails.of(VIDEO_ID)));
        assertTrue(workers.isEmpty());
    }

    @Test
    public void aTapAfterTheSwitchWentOffDoesNothing() {
        Settings.DOWNLOAD_REELS.save(true);
        show(new ShownTexture(activity, picture()), ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        ReelPhoto row = ReelPhoto.forReel(activity, VIDEO_ID);
        assertNotNull(row);
        Settings.DOWNLOAD_REELS.save(false);
        // setUp's clear of the diagnostic data says so in a toast of its own.
        idle();
        ShadowToast.reset();
        row.run();
        idle();
        assertTrue(workers.isEmpty());
        assertNull(ShadowToast.getTextOfLatestToast());
    }
}
