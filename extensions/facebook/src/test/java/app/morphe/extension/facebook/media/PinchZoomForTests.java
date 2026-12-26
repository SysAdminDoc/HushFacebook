/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.robolectric.Robolectric;

/** Pinches a photo on a profile the way Android hands the hook a second finger. */
public final class PinchZoomForTests {
    private PinchZoomForTests() {
    }

    /** Answers whether the build carries Pinch to zoom, or [inBuild] null to ask SettingsStatus again. */
    public static void inBuild(Boolean inBuild) {
        PinchZoom.inBuildForTests = inBuild;
    }

    /** Forgets every zoom and the test's players, snapshots and frames. */
    public static void reset() {
        PinchZoom.resetForTests();
    }

    /** Whether two fingers landing on a profile's photo started a zoom. */
    public static boolean zoomsAPhoto() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout content = new FrameLayout(activity);
        ImageView photo = new ImageView(activity);
        photo.setImageDrawable(new ColorDrawable(Color.RED));
        content.addView(photo, new FrameLayout.LayoutParams(600, 600));
        activity.setContentView(content);
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, 1080, 1920);
        PinchZoom.resetForTests();
        PinchZoom.profile(content);
        PinchZoom.snapshots = (screen, target, area, done) ->
                done.accept(Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888));
        try {
            PinchZoom.touch(activity, event(MotionEvent.ACTION_DOWN, new float[][] {{250, 300}}));
            PinchZoom.touch(activity, event(MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    new float[][] {{250, 300}, {350, 300}}));
            return PinchZoom.zoom() != null;
        } finally {
            PinchZoom.resetForTests();
        }
    }

    /**
     * Two fingers on [video] in [activity] with Pinch to zoom reels on, [holder] the view the reel's
     * player has: they land 400 px apart across the middle of the screen, spread or close to
     * [spread] times that, and lift one after the other, and the zoom settles. Whether a zoom
     * started.
     */
    public static boolean pinchReel(Activity activity, View video, View holder, float spread) {
        Object player = new Object();
        PinchZoom.players = new PinchZoom.Players() {
            public java.util.List<Object> known() { return java.util.Collections.singletonList(player); }
            public View view(Object which) { return holder; }
            public boolean inFeed(Object which) { return false; }
            public boolean inReels(Object which) { return true; }
            public boolean playing(Object which) { return true; }
            public void command(Object which, boolean play) { }
        };
        PinchZoom.snapshots = (screen, target, area, done) ->
                done.accept(Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888));
        PinchZoom.frames = (zoom, source, next) -> next.run();
        float y = 960;
        float half = 200;
        PinchZoom.touch(activity, event(MotionEvent.ACTION_DOWN, new float[][] {{540 - half, y}}));
        PinchZoom.touch(activity, event(MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                new float[][] {{540 - half, y}, {540 + half, y}}));
        boolean zoomed = PinchZoom.zoom() != null;
        float moved = half * spread;
        float[][] apart = {{540 - moved, y}, {540 + moved, y}};
        PinchZoom.touch(activity, event(MotionEvent.ACTION_MOVE, apart));
        PinchZoom.touch(activity, event(MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), apart));
        PinchZoom.touch(activity, event(MotionEvent.ACTION_UP, new float[][] {apart[0]}));
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1000));
        return zoomed;
    }

    private static MotionEvent event(int action, float[][] points) {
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
        long now = SystemClock.uptimeMillis();
        return MotionEvent.obtain(now, now, action, count, properties, coords, 0, 0, 1f, 1f, 0, 0, 0, 0);
    }
}
