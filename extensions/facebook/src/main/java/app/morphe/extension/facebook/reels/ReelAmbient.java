/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Ambient mode (#799): the bars around a reel or full-screen video that doesn't fill the screen
 * show a soft, dimmed copy of its picture instead of black.
 *
 * <p>While a screen is in front ({@link LandscapeFill}'s watcher), every {@link #LOOK_MS} this finds
 * the video surface under the middle of the window ({@link ReelFitPinch#videoUnder}). When the video
 * leaves bars in its reel, a copy of its picture {@link #TINY} pixels across, read off the surface
 * the way Save photo reads it ({@code ReelPhoto}), is softened and set, under a dark layer, as the
 * reel's background. The video covers its own part of that background, so only the bars show it,
 * and the whole picture stays. A reel that fills the screen has no bars and keeps its own
 * background. The background a reel had goes back when the video moves on, the screen leaves, or
 * the switch goes off.
 */
public final class ReelAmbient {
    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Ambient mode behind reels";

    /** How often a playing reel's picture is copied again. */
    static final long LOOK_MS = 1_500L;

    /** The copy's width in pixels; its height keeps the video's shape. Stretched, it comes out soft. */
    static final int TINY = 16;

    /** The tallest copy, for a very tall video. */
    static final int TINY_MOST = 48;

    /** How much of the copy shows through the dark layer over it: about half. */
    static final int SCRIM = 0x8C000000;

    /** Bars thinner than this share of the reel's height (or width) aren't worth filling. */
    static final double LEAST_BAR = 0.02;

    /** The reels whose background is ours, with the one each had before. */
    private static final Map<View, Drawable> TAKEN = new WeakHashMap<>();

    /** The screen being looked at, and its pending look. */
    private static WeakReference<Activity> front = new WeakReference<>(null);
    @Nullable private static Runnable look;
    @Nullable private static Handler main;

    private ReelAmbient() {
    }

    /** A screen came to the front: look at it now and every {@link #LOOK_MS} until it leaves. */
    static void front(Activity activity) {
        try {
            stop();
            front = new WeakReference<>(activity);
            if (main == null) main = new Handler(Looper.getMainLooper());
            Runnable next = new Runnable() {
                @Override public void run() {
                    if (look != this) return;
                    Activity shown = front.get();
                    if (shown == null || shown.isFinishing() || shown.isDestroyed()) {
                        stop();
                        return;
                    }
                    lookAt(shown);
                    if (look == this && main != null) main.postDelayed(this, LOOK_MS);
                }
            };
            look = next;
            main.postDelayed(next, LOOK_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
        }
    }

    /** The screen left: no more looks, and every reel gets its own background back. */
    static void left(Activity activity) {
        if (front.get() != activity) return;
        stop();
        giveBackAll();
    }

    private static void stop() {
        Runnable pending = look;
        look = null;
        if (pending != null && main != null) main.removeCallbacks(pending);
    }

    private static boolean on() {
        return Utils.settingsReady() && !Setting.isPaused() && Settings.REEL_AMBIENT.get();
    }

    /** One look at [activity]'s window. Never throws. */
    static void lookAt(Activity activity) {
        try {
            if (!on()) {
                giveBackAll();
                return;
            }
            Window window = activity.getWindow();
            View root = window == null ? null : window.peekDecorView();
            if (root == null || root.getWidth() <= 0 || root.getHeight() <= 0) return;
            View video = ReelFitPinch.videoUnder(root, root.getWidth() / 2f, root.getHeight() / 2f,
                    root.getWidth(), root.getHeight());
            View reel = video == null || !(video.getParent() instanceof View) ? null : (View) video.getParent();
            for (View taken : TAKEN.keySet().toArray(new View[0])) {
                if (taken != null && taken != reel) giveBack(taken);
            }
            if (video == null || reel == null || !showsBars(video, reel)) {
                if (reel != null) giveBack(reel);
                return;
            }
            copy(video, frame -> {
                if (frame == null || !on() || video.getParent() != reel) return;
                show(reel, frame);
            });
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
        }
    }

    /** Whether [video] leaves bars in [reel] worth filling, above and below or at the sides. */
    static boolean showsBars(View video, View reel) {
        Rect shown = new Rect();
        Rect around = new Rect();
        if (!video.getGlobalVisibleRect(shown) || !reel.getGlobalVisibleRect(around)) return false;
        return bars(shown, around);
    }

    /** Whether [video]'s box leaves bars in [reel]'s box, as {@link #showsBars} asks. */
    static boolean bars(Rect video, Rect reel) {
        if (reel.width() <= 0 || reel.height() <= 0) return false;
        double down = (reel.height() - video.height()) / (double) reel.height();
        double across = (reel.width() - video.width()) / (double) reel.width();
        return down > LEAST_BAR || across > LEAST_BAR;
    }

    /** The copy's size for a video [width] by [height]: {@link #TINY} across, its shape kept. */
    static int[] tinySize(int width, int height) {
        int tall = width <= 0 || height <= 0 ? TINY : (int) Math.round(TINY * (double) height / width);
        return new int[]{TINY, Math.max(1, Math.min(TINY_MOST, tall))};
    }

    /** Hands [done] a small copy of [video]'s picture on the main thread, or null. */
    private static void copy(View video, java.util.function.Consumer<Bitmap> done) {
        int[] size = tinySize(video.getWidth(), video.getHeight());
        if (video instanceof TextureView) {
            TextureView texture = (TextureView) video;
            done.accept(texture.isAvailable() ? texture.getBitmap(size[0], size[1]) : null);
            return;
        }
        if (!(video instanceof SurfaceView) || main == null) {
            done.accept(null);
            return;
        }
        SurfaceView surface = (SurfaceView) video;
        if (!surface.getHolder().getSurface().isValid()) {
            done.accept(null);
            return;
        }
        Bitmap frame = Bitmap.createBitmap(size[0], size[1], Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, frame, result -> {
            if (result == PixelCopy.SUCCESS) {
                done.accept(frame);
            } else {
                frame.recycle();
                done.accept(null);
            }
        }, main);
    }

    /** Sets a softened [frame] under a dark layer as [reel]'s background, keeping the one it had. */
    static void show(View reel, Bitmap frame) {
        Bitmap soft = frame.copy(Bitmap.Config.ARGB_8888, true);
        frame.recycle();
        if (soft == null) return;
        int width = soft.getWidth();
        int height = soft.getHeight();
        int[] pixels = new int[width * height];
        soft.getPixels(pixels, 0, width, 0, 0, width, height);
        soften(pixels, width, height);
        soft.setPixels(pixels, 0, width, 0, 0, width, height);
        BitmapDrawable picture = new BitmapDrawable(reel.getResources(), soft);
        picture.setFilterBitmap(true);
        if (!TAKEN.containsKey(reel)) TAKEN.put(reel, reel.getBackground());
        reel.setBackground(new LayerDrawable(new Drawable[]{picture, new ColorDrawable(SCRIM)}));
        HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
    }

    /** Two passes of a 3 by 3 box blur, in place, edges clamped: a stretched copy then has no blocks. */
    static void soften(int[] pixels, int width, int height) {
        int[] out = new int[pixels.length];
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int a = 0, r = 0, g = 0, b = 0;
                    for (int dy = -1; dy <= 1; dy++) {
                        int row = Math.max(0, Math.min(height - 1, y + dy)) * width;
                        for (int dx = -1; dx <= 1; dx++) {
                            int pixel = pixels[row + Math.max(0, Math.min(width - 1, x + dx))];
                            a += pixel >>> 24;
                            r += (pixel >> 16) & 0xFF;
                            g += (pixel >> 8) & 0xFF;
                            b += pixel & 0xFF;
                        }
                    }
                    out[y * width + x] = (a / 9) << 24 | (r / 9) << 16 | (g / 9) << 8 | b / 9;
                }
            }
            System.arraycopy(out, 0, pixels, 0, pixels.length);
        }
    }

    /** Puts back [reel]'s own background if this set one. */
    static void giveBack(View reel) {
        if (!TAKEN.containsKey(reel)) return;
        reel.setBackground(TAKEN.remove(reel));
    }

    private static void giveBackAll() {
        for (View taken : TAKEN.keySet().toArray(new View[0])) {
            if (taken != null) giveBack(taken);
        }
    }

    /** Whether this has set [reel]'s background. For tests. */
    static boolean showing(View reel) {
        return TAKEN.containsKey(reel);
    }

    static void resetForTests() {
        stop();
        giveBackAll();
        front = new WeakReference<>(null);
    }
}
