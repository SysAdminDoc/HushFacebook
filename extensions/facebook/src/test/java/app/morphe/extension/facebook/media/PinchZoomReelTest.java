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
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Pinch to zoom reels (#707). Two fingers on a reel Tap to play knows in a reel viewer, the Reels
 * tab's or a full reel's, zoom it while it plays, the copy following its video, and it springs back
 * once fewer than two fingers are down, Stay zoomed or not. Facebook gets a cancel from the second
 * finger on. A finger held past the long-press time before the second one lands is a hold for 2x and
 * stays Facebook's, and one finger's taps, double taps and swipes reach it as they came, Double tap
 * to zoom or not. The switch off, Pinch to zoom off or Hushfacebook paused leave a reel's every
 * touch to Facebook.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h1920dp-mdpi")
public class PinchZoomReelTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Activity activity;
    private FrameLayout reel;
    private TextureView video;
    private final Object player = new Object();
    private boolean reelPlayer = true;
    private final List<Bitmap> frames = new ArrayList<>();

    @Before
    public void setUp() {
        HookStatus.clear();
        PinchZoom.resetForTests();
        Settings.PINCH_TO_ZOOM.save(true);
        Settings.PINCH_TO_ZOOM_REELS.save(true);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        reel = new FrameLayout(activity);
        video = new TextureView(activity);
        reel.addView(video, new FrameLayout.LayoutParams(1080, 1920));
        activity.setContentView(reel);
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 1080, 1920);
        PinchZoom.snapshots = (screen, target, area, done) ->
                done.accept(Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888));
        PinchZoom.frames = (zoom, source, next) -> {
            assertSame("a frame came from something other than the reel's video", video, source);
            Bitmap frame = zoom.spare(source.getWidth(), source.getHeight());
            zoom.showFrame(frame, null);
            frames.add(frame);
            next.run();
        };
        PinchZoom.players = new PinchZoom.Players() {
            public List<Object> known() { return Collections.singletonList(player); }
            public View view(Object which) { return reel; }
            public boolean inFeed(Object which) { return false; }
            public boolean inReels(Object which) { return reelPlayer; }
            public boolean playing(Object which) { return true; }
            public void command(Object which, boolean play) { }
        };
    }

    @After
    public void restore() {
        PauseForTests.resume();
        PinchZoom.resetForTests();
        Settings.PINCH_TO_ZOOM.resetToDefault();
        Settings.PINCH_TO_ZOOM_REELS.resetToDefault();
        Settings.PINCH_TO_ZOOM_KEEP.resetToDefault();
        Settings.PINCH_TO_ZOOM_KEEP_REELS.resetToDefault();
        Settings.PINCH_TO_ZOOM_DOUBLE_TAP.resetToDefault();
        Settings.PINCH_TO_ZOOM_LIVE.resetToDefault();
        HookStatus.clear();
    }

    private static MotionEvent event(int action, float[][] points, long downTime) {
        int count = points.length;
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = points[i][0];
            coords[i].y = points[i][1];
            coords[i].pressure = 1f;
            coords[i].size = 1f;
        }
        return MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0);
    }

    private static int pointer(int action, int index) {
        return action | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
    }

    /** Hands [event] to the hook and gives back the action Facebook would see. Outside the story viewer every event reaches it. */
    private int touch(MotionEvent event) {
        assertFalse("an event on a reel was kept from Facebook", PinchZoom.touch(activity, event));
        return event.getActionMasked();
    }

    /** Two fingers landing on the reel, the first [held] ms before the second. The action Facebook sees for the second. */
    private int pinch(long held) {
        long down = SystemClock.uptimeMillis() - held;
        touch(event(MotionEvent.ACTION_DOWN, new float[][] {{500, 900}}, down));
        return touch(event(pointer(MotionEvent.ACTION_POINTER_DOWN, 1), new float[][] {{500, 900}, {600, 1000}}, down));
    }

    private static void idle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PINCH_TO_ZOOM + ":")) return line;
        }
        return "";
    }

    @Test
    public void theSwitchStartsOff() {
        assertFalse(Settings.PINCH_TO_ZOOM_REELS.defaultValue);
    }

    @Test
    public void aPinchOnAReelZoomsItWhileItPlaysAndItSpringsBackOnTheLift() {
        assertEquals("Facebook didn't get a cancel for the pinch", MotionEvent.ACTION_CANCEL, pinch(0));
        PinchZoom.Zoom zoom = PinchZoom.zoom();
        assertNotNull("no zoom started on the reel", zoom);
        assertSame("the zoom doesn't follow the reel's video", video, zoom.source);
        for (int i = 0; i < 3; i++) idle(PinchZoom.FRAME_MILLIS + 1);
        assertEquals("frames taken while the reel played", 3, frames.size());
        assertTrue(statusLine(), statusLine().contains(PinchZoom.REEL_ZOOMED + " 1"));

        long down = SystemClock.uptimeMillis();
        assertEquals(MotionEvent.ACTION_CANCEL,
                touch(event(MotionEvent.ACTION_MOVE, new float[][] {{450, 850}, {650, 1050}}, down)));
        assertEquals(MotionEvent.ACTION_CANCEL,
                touch(event(pointer(MotionEvent.ACTION_POINTER_UP, 1), new float[][] {{450, 850}, {650, 1050}}, down)));
        assertTrue("the zoom didn't spring back once a finger lifted", zoom.settling);
        assertEquals(MotionEvent.ACTION_CANCEL, touch(event(MotionEvent.ACTION_UP, new float[][] {{450, 850}}, down)));
        idle(1000);
        assertNull("the zoom stayed", PinchZoom.zoom());
        int taken = frames.size();
        idle(500);
        assertEquals("frames went on after the zoom", taken, frames.size());
    }

    /** Stay zoomed would leave the reel stuck under a zoom that keeps its swipes, so a reel springs back anyway. */
    @Test
    public void withStayZoomedOnAReelStillSpringsBack() {
        Settings.PINCH_TO_ZOOM_KEEP.save(true);
        pinch(0);
        PinchZoom.Zoom zoom = PinchZoom.zoom();
        assertNotNull(zoom);
        assertFalse("a reel's zoom was kept", zoom.keep);
        long down = SystemClock.uptimeMillis();
        touch(event(MotionEvent.ACTION_MOVE, new float[][] {{400, 800}, {700, 1100}}, down));
        touch(event(pointer(MotionEvent.ACTION_POINTER_UP, 1), new float[][] {{400, 800}, {700, 1100}}, down));
        touch(event(MotionEvent.ACTION_UP, new float[][] {{400, 800}}, down));
        assertFalse("a reel's zoom stayed when the fingers lifted", zoom.parked);
        idle(1000);
        assertNull(PinchZoom.zoom());
    }

    /**
     * #721: Stay zoomed on reels keeps a reel's zoom when the fingers lift, the reel playing on under it,
     * and a tap lets it go. It starts off, and Pinch to zoom's own Stay zoomed doesn't turn it on.
     */
    @Test
    public void withStayZoomedOnReelsAReelStaysZoomedUntilATap() {
        assertFalse(Settings.PINCH_TO_ZOOM_KEEP_REELS.defaultValue);
        Settings.PINCH_TO_ZOOM_KEEP_REELS.save(true);
        pinch(0);
        PinchZoom.Zoom zoom = PinchZoom.zoom();
        assertNotNull(zoom);
        assertTrue("a reel's zoom wasn't kept", zoom.keep);
        long down = SystemClock.uptimeMillis();
        touch(event(MotionEvent.ACTION_MOVE, new float[][] {{400, 800}, {700, 1100}}, down));
        touch(event(pointer(MotionEvent.ACTION_POINTER_UP, 1), new float[][] {{400, 800}, {700, 1100}}, down));
        assertFalse("the zoom sprang back with a finger still down", zoom.settling);
        touch(event(MotionEvent.ACTION_UP, new float[][] {{400, 800}}, down));
        assertTrue("the reel's zoom didn't stay when the fingers lifted", zoom.parked);
        idle(1000);
        assertSame("the kept zoom went by itself", zoom, PinchZoom.zoom());
        int taken = frames.size();
        idle(PinchZoom.FRAME_MILLIS * 3);
        assertTrue("the kept zoom stopped following the reel", frames.size() > taken);

        long tap = SystemClock.uptimeMillis();
        PinchZoom.touch(activity, event(MotionEvent.ACTION_DOWN, new float[][] {{540, 960}}, tap));
        PinchZoom.touch(activity, event(MotionEvent.ACTION_UP, new float[][] {{540, 960}}, tap));
        idle(1000);
        assertNull("a tap didn't let the reel's zoom go", PinchZoom.zoom());
    }

    /** A hold for 2x, Facebook's or Hold a reel for 2x's, has begun by the long-press time, and a second finger leaves it be. */
    @Test
    public void aSecondFingerAfterAHoldLeavesTheHoldToFacebook() {
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, pinch(ViewConfiguration.getLongPressTimeout() + 10L));
        assertNull("a held reel was zoomed", PinchZoom.zoom());
    }

    /** One finger is Facebook's: a swipe to the next reel and a double tap that likes it reach it as they came. */
    @Test
    public void oneFingersSwipesAndDoubleTapsReachFacebookAsTheyCame() {
        Settings.PINCH_TO_ZOOM_DOUBLE_TAP.save(true);
        long down = SystemClock.uptimeMillis();
        assertEquals(MotionEvent.ACTION_DOWN, touch(event(MotionEvent.ACTION_DOWN, new float[][] {{540, 1500}}, down)));
        assertEquals(MotionEvent.ACTION_MOVE, touch(event(MotionEvent.ACTION_MOVE, new float[][] {{540, 900}}, down)));
        assertEquals(MotionEvent.ACTION_UP, touch(event(MotionEvent.ACTION_UP, new float[][] {{540, 300}}, down)));
        for (int tap = 0; tap < 2; tap++) {
            long at = SystemClock.uptimeMillis();
            assertEquals("a tap on a reel was held", MotionEvent.ACTION_DOWN,
                    touch(event(MotionEvent.ACTION_DOWN, new float[][] {{540, 900}}, at)));
            assertEquals(MotionEvent.ACTION_UP, touch(event(MotionEvent.ACTION_UP, new float[][] {{540, 900}}, at)));
            idle(50);
        }
        assertNull(PinchZoom.zoom());
    }

    @Test
    public void offPausedOrPinchToZoomOffAPinchOnAReelIsFacebooks() {
        Settings.PINCH_TO_ZOOM_REELS.save(false);
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, pinch(0));
        assertNull(PinchZoom.zoom());
        Settings.PINCH_TO_ZOOM_REELS.save(true);
        Settings.PINCH_TO_ZOOM.save(false);
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, pinch(0));
        assertNull(PinchZoom.zoom());
        Settings.PINCH_TO_ZOOM.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, pinch(0));
        assertNull(PinchZoom.zoom());
    }

    /** A video Tap to play knows outside a reel viewer, such as a reel unit in the feed, isn't a reel here. */
    @Test
    public void aVideoOutsideAReelViewerIsLeftToFacebook() {
        reelPlayer = false;
        assertEquals(MotionEvent.ACTION_POINTER_DOWN, pinch(0));
        assertNull(PinchZoom.zoom());
    }

    @Test
    public void aReelViewerIsToldApartByItsOrigin() {
        assertTrue(TapToPlay.isReelViewerOrigin("video_home::fb_shorts_viewer"));
        assertTrue(TapToPlay.isReelViewerOrigin("newsfeed::fb_shorts_viewer"));
        assertTrue(TapToPlay.isReelViewerOrigin("profile::fb_shorts_profile_viewer"));
        assertTrue(TapToPlay.isReelViewerOrigin("fb_shorts_viewer::search_results_page"));
        assertTrue(TapToPlay.isReelViewerOrigin("fb_stories_video_view::fb_shorts_viewer"));
        assertFalse("a reel unit in the feed", TapToPlay.isReelViewerOrigin("newsfeed::fb_shorts_native_in_feed_unit"));
        assertFalse(TapToPlay.isReelViewerOrigin("newsfeed"));
        assertFalse(TapToPlay.isReelViewerOrigin("fb_stories_video_view"));
        assertFalse(TapToPlay.isReelViewerOrigin(null));
    }
}
