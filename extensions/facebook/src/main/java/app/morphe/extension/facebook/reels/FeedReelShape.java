/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.content.res.Resources;
import android.util.DisplayMetrics;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Show feed reels uncropped (#581). A reel posted in the feed plays in a frame whose shape Facebook
 * works out from the story, held to a server-set least width over height and at most 16:9, so a
 * tall reel gets a wider frame and its picture is cut to fill it. Facebook hands the frame's shape to
 * the reel's cover and to its player from one helper, and the hook gets the helper's answer and the
 * video's own shape right before it returns. While the switch is on the frame takes the video's
 * shape, no taller than the screen has room for under the status bar and Facebook's top bar.
 *
 * <p>A tall video posted as a plain feed video is drawn by the rich video attachment, not the reel
 * unit, so the same switch also takes two of its hooks: Facebook's shape clamp, which holds a video's
 * width over height to the server minimum, and the feed video sizer's frame height, which stops short
 * of the video's own height. Both keep the video whole within the same room. The rich video
 * component can also clamp a shape it settled on before, already 4:5 for a tall reel, so a third
 * hook gets that clamp's answer beside the video's own shape and keeps the taller.
 */
public final class FeedReelShape {
    /** The member the report names once the helper has asked. */
    static final String HOOK = "Show feed reels uncropped";

    /** What the report counts each time a feed reel's frame takes the video's shape. */
    static final String SHOWN_WHOLE = "Feed reel shown uncropped";

    /** The member the report names once Facebook's shape clamp has asked. */
    static final String CLAMP_HOOK = "Show feed videos uncropped (shape)";

    /** The member the report names once the feed video sizer has asked. */
    static final String FRAME_HOOK = "Show feed videos uncropped (frame)";

    /** What the report counts each time the shape clamp keeps a tall video's own shape. */
    static final String SHAPE_KEPT = "Feed video kept its shape";

    /** What the report counts each time a feed video's frame keeps the video's height. */
    static final String FRAME_KEPT = "Feed video frame kept whole";

    /** The member the report names once the rich video component has asked. */
    static final String VIDEO_HOOK = "Show feed videos uncropped (video)";

    /** What the report counts each time the rich video component takes the video's own shape. */
    static final String VIDEO_KEPT = "Feed video took its own shape";

    /** Facebook's top bar, which its own tallest feed frame leaves room for, in dp. */
    static final float TOP_BAR_DP = 52f;

    /** The status bar when the phone doesn't say, in dp. */
    static final float STATUS_BAR_DP = 24f;

    private FeedReelShape() {
    }

    /**
     * Injection point, right before Facebook's feed reel frame helper returns: the frame's width over
     * height it's about to answer, and the video's own width over height (0 when the story didn't
     * say). Answers the shape the frame gets. Never throws.
     */
    public static float shape(float facebooks, float video) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            float whole = whole(facebooks, video, screen.widthPixels, room(screen));
            if (whole != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, SHOWN_WHOLE);
                Logger.printDebug(() -> "Feed reel frame: Facebook " + facebooks + ", video " + video + ", shown " + whole);
            }
            return whole;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return facebooks;
        }
    }

    /**
     * The frame's width over height for a video of {@code video} on a screen {@code width} pixels
     * wide with {@code room} pixels of height for the feed: the video's own shape, or the screen's
     * room when the video is taller than that. Facebook's answer when it, the video's shape or the
     * screen's size is unknown.
     */
    static float whole(float facebooks, float video, float width, float room) {
        if (!(facebooks > 0) || !(video > 0) || !(width > 0) || !(room > 0)) return facebooks;
        return Math.max(video, width / room);
    }

    /**
     * Injection point, right before Facebook's shape clamp returns (#581): the shape, width over
     * height, it's about to answer, and the shape it was given. The rich video attachment a plain
     * feed video plays in, the feed video sizer and the feed reel helper above all hold a video's
     * shape to a server minimum through it. Answers the shape to use. Never throws.
     */
    public static double clamp(double facebooks, double video) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, CLAMP_HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            double shown = taller(facebooks, video, screen.widthPixels, room(screen));
            if (shown != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, SHAPE_KEPT);
                Logger.printDebug(() -> "Feed video shape: Facebook " + facebooks + ", video " + video + ", shown " + shown);
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, CLAMP_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * The shape to use when Facebook's clamp answered {@code facebooks} for a video of {@code video}
     * on a screen {@code width} pixels wide with {@code room} pixels for the feed. Only a clamp that
     * widened a tall video changes: it gets the video's own shape, or the room's when the video is
     * taller, never wider than Facebook's. Facebook's answer otherwise, or when a size is unknown.
     */
    static double taller(double facebooks, double video, double width, double room) {
        if (!(facebooks > 0) || !(video > 0) || !(width > 0) || !(room > 0) || !(facebooks > video)) return facebooks;
        return Math.min(facebooks, Math.max(video, width / room));
    }

    /**
     * Injection point, right after the rich video component's shape clamp answers (#581): the shape,
     * width over height, the clamp answered, and the video's own shape read from its media (0 when
     * the media doesn't say). Without the story's style info the component clamps a shape it settled
     * on elsewhere, which for a tall reel can already be the server's 4:5, so the clamp hook above
     * sees nothing widened. Answers the shape to use. Never throws.
     */
    public static double videoShape(double facebooks, double media) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, VIDEO_HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            double shown = taller(facebooks, media, screen.widthPixels, room(screen));
            if (shown != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, VIDEO_KEPT);
                Logger.printDebug(() -> "Feed video: Facebook " + facebooks + ", video " + media + ", shown " + shown);
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, VIDEO_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * Injection point, right before Facebook's feed video sizer builds a frame's size (#581): the
     * frame's height and the video's own height at the frame's width, in pixels. Answers the frame's
     * height. Never throws.
     */
    public static int frameHeight(int facebooks, int video) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, FRAME_HOOK);
            if (!Utils.settingsReady() || !Settings.UNCROPPED_FEED_REELS.get()) return facebooks;
            int shown = tallerFrame(facebooks, video, room(Resources.getSystem().getDisplayMetrics()));
            if (shown != facebooks) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, FRAME_KEPT);
                Logger.printDebug(() -> "Feed video frame: Facebook " + facebooks + " high, video " + video + ", shown " + shown);
            }
            return shown;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, FRAME_HOOK, failure);
            return facebooks;
        }
    }

    /**
     * The frame's height when Facebook made it {@code facebooks} pixels for a video {@code video}
     * pixels high at the same width, with {@code room} pixels for the feed: the video's height, up to
     * the room, when the frame was cutting it. Facebook's height otherwise, or when a size is unknown.
     */
    static int tallerFrame(int facebooks, int video, float room) {
        if (facebooks <= 0 || video <= facebooks || !(room > 0)) return facebooks;
        return Math.max(facebooks, (int) Math.min(video, room));
    }

    /** The screen's height for the feed, in pixels: below the status bar and Facebook's top bar. */
    private static float room(DisplayMetrics screen) {
        return screen.heightPixels - statusBar(screen) - TOP_BAR_DP * screen.density;
    }

    private static float statusBar(DisplayMetrics screen) {
        Resources system = Resources.getSystem();
        int id = system.getIdentifier("status_bar_height", "dimen", "android");
        if (id != 0) {
            int height = system.getDimensionPixelSize(id);
            if (height > 0) return height;
        }
        return STATUS_BAR_DP * screen.density;
    }
}
