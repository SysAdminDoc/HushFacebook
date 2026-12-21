/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

import app.morphe.extension.facebook.reels.ReelFitPinch;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The Save photo row Download any reel adds to a reel's More sheet, under Download (#715). It saves
 * the picture the reel shows at that moment as a photo, the way a screenshot would catch it but
 * without the buttons, caption and sheet drawn over it, the way Save photo saves a video story's
 * picture.
 *
 * <p>The picture is copied off the reel's own video surface: the SurfaceView or TextureView under
 * the middle of the screen whose reel fills it ({@link ReelFitPinch#videoUnder}), read with
 * PixelCopy or the TextureView's own copy at the size the surface holds. Nothing is fetched, so a
 * reel saves the frame you paused on, and the save itself is the usual one, with its notification,
 * the photo folder and the file name the settings give a reel's video.
 *
 * <p>The row's click type is a Facebook interface whose name changes every build, so the patch makes
 * this class implement it while patching and adds its one method, which calls {@link #run}.
 */
public final class ReelPhoto {
    private static final String SOURCE = "ReelPhoto";

    /** Counted each time a reel's More sheet gets the row. */
    static final String ROW_ADDED = "More sheet with Save photo";

    /** Counted each time a reel's picture went to a save. */
    static final String FRAME_COPIED = "reel picture copied for Save photo";

    private final WeakReference<Activity> screen;
    @Nullable private final String videoId;

    private ReelPhoto(Activity screen, @Nullable String videoId) {
        this.screen = new WeakReference<>(screen);
        this.videoId = videoId;
    }

    /**
     * Injection point, asked each time a reel's More sheet is built, with the Context the sheet is
     * built in and the reel's video id: the row's handler, or null to leave the sheet as Facebook
     * built it. Download any reel off, paused, settings not ready, or no screen behind the Context
     * and none showing, and the answer is null. Never throws.
     */
    @Nullable
    public static ReelPhoto forReel(@Nullable Context context, @Nullable String videoId) {
        try {
            if (!Utils.settingsReady() || !Settings.DOWNLOAD_REELS.get()) return null;
            Activity activity = QualityChooser.activityOf(context);
            // The screen showing now stands in for a sheet Context with none behind it, as it does for the quality list.
            if (activity == null) activity = Utils.getActivity();
            if (!readable(activity)) return null;
            HookStatus.counted(FamilyNames.REEL_DOWNLOAD, ROW_ADDED);
            return new ReelPhoto(activity, videoId);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DOWNLOAD, "More sheet Save photo row", failure);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "could not add the Save photo row", failure);
            return null;
        }
    }

    /** The row's title. */
    public static String label() {
        try {
            return L10n.t("Save photo");
        } catch (Throwable failure) {
            return "Save photo";
        }
    }

    /**
     * The row's tap, through the method the patch adds for Facebook's click interface. The copy is
     * taken once the tap's own dispatch is done. A tap after the switch went off does nothing.
     * Never throws.
     */
    public void run() {
        try {
            if (!Utils.settingsReady() || !Settings.DOWNLOAD_REELS.get()) return;
            Activity activity = screen.get();
            Context application = activity == null ? Utils.getContext() : activity.getApplicationContext();
            if (MediaDownload.busy(application)) return;
            Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "Save photo tapped on a reel's More menu");
            new Handler(Looper.getMainLooper()).post(() -> save(activity, application, videoId));
        } catch (Throwable failure) {
            // The sheet's click runs inside Facebook's own dispatch, so nothing may leave here.
            HookStatus.threw(FamilyNames.REEL_DOWNLOAD, "More sheet Save photo tap", failure);
        }
    }

    /** Copies the reel's picture off [activity]'s screen and saves it, or says it couldn't. Never throws. */
    static void save(@Nullable Activity activity, @Nullable Context application, @Nullable String videoId) {
        try {
            View video = readable(activity) ? videoOf(activity) : null;
            if (video == null) {
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "no reel video under the middle of the screen");
                couldNot(application, "Couldn't get this photo. Try again in a moment.");
                return;
            }
            copy(video, frame -> {
                if (frame == null || !readable(activity)) {
                    if (frame != null) frame.recycle();
                    couldNot(application, "Couldn't get this photo. Try again in a moment.");
                    return;
                }
                HookStatus.counted(FamilyNames.REEL_DOWNLOAD, FRAME_COPIED);
                if (!MediaDownload.saveFrame(application, frame, PostDetails.of(videoId))) {
                    frame.recycle();
                    couldNot(application, "Couldn't save this photo. Try again in a moment.");
                }
            });
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DOWNLOAD, "reel picture save", failure);
            Logger.diagnosticError(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "the reel's Save photo failed", failure);
            couldNot(application, "Couldn't get this photo. Try again in a moment.");
        }
    }

    private static boolean readable(@Nullable Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed()
                && activity.getWindow() != null
                && (activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) == 0;
    }

    private static void couldNot(@Nullable Context application, String text) {
        if (application != null) Feedback.show(application, L10n.t(application, text), true);
    }

    /** The video surface of the reel filling [activity]'s screen, under its middle, or null. */
    @Nullable
    static View videoOf(Activity activity) {
        Window window = activity.getWindow();
        if (window == null) return null;
        View root = window.getDecorView();
        int width = root.getWidth();
        int height = root.getHeight();
        if (width <= 0 || height <= 0) return null;
        return ReelFitPinch.videoUnder(root, width / 2f, height / 2f, width, height);
    }

    /**
     * Hands [done] a copy of the picture [video] shows, or null when it can't be read. A TextureView
     * copies itself; a SurfaceView's surface is read with PixelCopy at the size the surface holds,
     * which is the video's own when the player sized it so, and [done] runs on the main thread.
     */
    static void copy(View video, Consumer<Bitmap> done) {
        if (video instanceof TextureView) {
            TextureView texture = (TextureView) video;
            done.accept(texture.isAvailable() ? texture.getBitmap() : null);
            return;
        }
        if (!(video instanceof SurfaceView)) {
            done.accept(null);
            return;
        }
        SurfaceView surface = (SurfaceView) video;
        if (!surface.getHolder().getSurface().isValid()) {
            done.accept(null);
            return;
        }
        Rect held = surface.getHolder().getSurfaceFrame();
        int width = held.width() > 0 ? held.width() : video.getWidth();
        int height = held.height() > 0 ? held.height() : video.getHeight();
        if (width <= 0 || height <= 0) {
            done.accept(null);
            return;
        }
        Bitmap frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, frame, result -> {
            if (result == PixelCopy.SUCCESS) {
                done.accept(frame);
            } else {
                frame.recycle();
                Logger.diagnosticInfo(DiagnosticCategory.DOWNLOADS, SOURCE, () -> "PixelCopy answered " + result + " for the reel's surface");
                done.accept(null);
            }
        }, new Handler(Looper.getMainLooper()));
    }
}
