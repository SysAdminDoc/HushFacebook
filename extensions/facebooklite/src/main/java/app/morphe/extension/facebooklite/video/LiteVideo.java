/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.video;

import android.Manifest;
import android.app.DownloadManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.MediaController.MediaPlayerControl;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.Toast;

import app.morphe.extension.facebooklite.settings.LiteSettings;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/** Lite already has a seek listener, a double-tap handler and the current video's source. */
public final class LiteVideo {
    private static final String TAG = "morphe: LiteVideo";

    private LiteVideo() {
    }

    /** The Video controls switch on Lite's Hushfacebook settings page. Downloads have their own patch. */
    private static boolean controls() {
        return LiteSettings.get(LiteSettings.Toggle.VIDEO_CONTROLS);
    }

    private static boolean playable(JSONObject config) {
        String format = config.optString("player_format").toLowerCase(Locale.ROOT);
        String origin = config.optString("player_suborigin").toLowerCase(Locale.ROOT);
        return !config.optBoolean("is_live_streaming")
                && !origin.contains("stories") && !origin.endsWith("_story")
                && (format.isEmpty() || "inline".equals(format) || "channel".equals(format));
    }

    /** Let Lite calculate the skip interval and show its own feedback. */
    public static void skip(JSONObject config) {
        if (!controls() || !playable(config)) return;
        try {
            config.put("force_enable_double_tap_skip", true);
        } catch (JSONException invalid) {
            Log.w(TAG, "Lite did not accept the double tap option");
        }
    }

    private static boolean shortVideo(JSONObject config) {
        if (!playable(config)) return false;
        String origin = config.optString("player_suborigin").toLowerCase(Locale.ROOT);
        return config.optBoolean("is_reels") || origin.startsWith("fb_shorts_")
                || "watch_feed_short_videos".equals(origin) || "watch_feed_reels_hscroll".equals(origin)
                || "short_videos_spotlight".equals(origin) || origin.startsWith("clips.clips_viewer");
    }

    public static void seekBar(JSONObject config) {
        if (!controls() || !shortVideo(config)) return;
        try {
            config.put("show_progress_bar", true);
            config.put("show_video_overlay", true);
            config.put("tap_to_toggle_overlay", true);
            config.put("trigger_show_video_overlay_on_first_play", true);
        } catch (JSONException invalid) {
            Log.w(TAG, "Lite did not accept the seek bar options");
        }
    }

    static int position(int duration, int width, float x, boolean rtl) {
        if (width <= 0 || duration <= 0 || Float.isNaN(x)) return -1;
        float fraction = Math.max(0, Math.min(1, x / width));
        return Math.round((rtl ? 1 - fraction : fraction) * duration);
    }

    /** Each binding owns one gesture. Android may deliver the previous row's release to its replacement. */
    static final class Drag {
        private long down = -1;

        boolean accepts(int action, long downTime, int duration) {
            if (action == MotionEvent.ACTION_DOWN) {
                down = duration > 0 ? downTime : -1;
                return down >= 0;
            }
            if (down < 0 || (action != MotionEvent.ACTION_CANCEL && down != downTime)) return false;
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) down = -1;
            return true;
        }
    }

    /** Lite keeps this line up to date even on builds where the thumb is turned off. */
    public static void bindProgress(ProgressBar bar, MediaPlayerControl player, String options) {
        if (bar == null) return;
        // Lite reuses the bar for the next row. It has no listener of its own.
        bar.setOnTouchListener(null);
        if (options == null || player == null || !controls()) return;
        try {
            if (!shortVideo(new JSONObject(options))) return;
        } catch (JSONException malformed) {
            return;
        }
        Drag drag = new Drag();
        bar.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (!drag.accepts(action, event.getDownTime(), bar.getMax())) return false;
            if (action == MotionEvent.ACTION_DOWN) {
                view.getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) {
                view.getParent().requestDisallowInterceptTouchEvent(false);
                if (action == MotionEvent.ACTION_CANCEL) return true;
            }
            int to = position(bar.getMax(), view.getWidth() - view.getPaddingLeft() - view.getPaddingRight(),
                    event.getX() - view.getPaddingLeft(), view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL);
            if (to >= 0 && action == MotionEvent.ACTION_UP) {
                try {
                    player.seekTo(to);
                } catch (IllegalStateException released) {
                    Log.w(TAG, "The player closed before the seek");
                }
            } else if (to >= 0) {
                bar.setProgress(to);
            }
            return true;
        });
    }

    /** Resolve only the current row's direct video, never a manifest, thumbnail or previous player. */
    static String download(JSONObject config, int width, float x) {
        if (!(x >= 0 && x < width / 3f) || !playable(config)) return null;
        String source = config.optString("video_url");
        if (!source.startsWith("https://")) return null;
        try {
            URI uri = new URI(source);
            String host = uri.getHost();
            if (host == null || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || !uri.getRawPath().toLowerCase(Locale.ROOT).endsWith(".mp4")) return null;
            String domain = host.toLowerCase(Locale.ROOT);
            return domain.endsWith(".fbcdn.net") || domain.endsWith(".fbsbx.com")
                    || domain.endsWith(".cdninstagram.com") ? source : null;
        } catch (URISyntaxException malformed) {
            return null;
        }
    }

    /** This is the same public getter the patch follows to read the held video's options. */
    static Object binding(Object player) {
        try {
            return player.getClass().getMethod("getExtraConfig").invoke(player);
        } catch (ReflectiveOperationException | SecurityException unavailable) {
            return null;
        }
    }

    /** False leaves the event with Lite. Only choosing the menu item starts a download. */
    public static boolean offer(View player, MotionEvent hold, String options) {
        if (options == null || hold == null || !player.isShown() || !player.isAttachedToWindow()) return false;
        Context context = player.getContext();
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        try {
            String url = download(new JSONObject(options), player.getWidth(), hold.getX());
            if (url == null) return false;
            Object held = binding(player);
            if (held == null) return false;
            PopupMenu menu = new PopupMenu(context, player);
            menu.getMenu().add("Download video").setOnMenuItemClickListener(item -> {
                if (!player.isAttachedToWindow() || !player.isShown() || binding(player) != held) return false;
                Context app = context.getApplicationContext();
                new Thread(() -> save(app, url), "LiteVideoDownload").start();
                return true;
            });
            menu.show();
            return true;
        } catch (JSONException | WindowManager.BadTokenException unavailable) {
            return false;
        }
    }

    private static void save(Context app, String url) {
        boolean started = false;
        try {
            String file = "Facebook-" + System.currentTimeMillis() + ".mp4";
            DownloadManager manager = app.getSystemService(DownloadManager.class);
            if (manager != null) {
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url))
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, file)
                        .setMimeType("video/mp4")
                        .setTitle(file)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                started = manager.enqueue(request) > 0;
            }
        } catch (RuntimeException failure) {
            // The platform exception can contain a signed URL.
            Log.w(TAG, "Download failed (" + failure.getClass().getSimpleName() + ")");
        }
        String message = started ? "Downloading video" : "Couldn’t start the video download";
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(app, message, Toast.LENGTH_SHORT).show());
    }
}
