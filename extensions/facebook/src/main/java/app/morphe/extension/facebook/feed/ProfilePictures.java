/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.facebook.profile.LocalProfileCounts;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * What the Hide profile pictures patch asks as a post header or a comment draws (#400).
 *
 * <p>A post header's picture comes from the person or Page model the header builds for it, and
 * Facebook already draws a header with no model for a header kind it doesn't know. A comment's
 * picture is a component the comment row adds before the bubble, and the row already skips it when
 * it's null. Answering null takes the picture away, and with it the space it held, so the name and
 * text start where the picture was.
 *
 * <p>The same patch sizes those pictures and can draw them square (#633). Facebook draws a profile
 * picture at one of its own fixed sizes, so a typed size goes to the nearest of them, and smaller
 * pictures beside it (a reply's, a second person's) follow in proportion. The square is the shape
 * Facebook gives a Page's picture.
 *
 * <p>A reel's author line draws its picture at a dp size of its own, so a typed reel size is drawn
 * as typed, and its own switch leaves the picture out the way Facebook's viewer setting does (#633).
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook draws its own.
 */
public final class ProfilePictures {
    /** Counted each time a post header is drawn without its picture. */
    static final String FEED_PICTURE_HIDDEN = "post header picture hidden";

    /** Counted each time a comment is drawn without its picture. */
    static final String COMMENT_PICTURE_HIDDEN = "comment picture hidden";

    /** Counted each time a picture is drawn at a size of the user's. */
    static final String PICTURE_SIZED = "picture sized";

    /** Counted each time a picture is drawn square. */
    static final String PICTURE_SQUARED = "picture squared";

    /** The sizes a post header's picture can take, in dp, and the one Facebook gives a post's author. */
    static final int[] POST_SIZES = {32, 40, 52, 60, 72, 96};
    public static final int DEFAULT_POST_DP = 40;
    public static final int POST_SIZES_MIN = 32;
    public static final int POST_SIZES_MAX = 96;

    /** The sizes a comment's picture can take, and the one Facebook gives a comment. */
    static final int[] COMMENT_SIZES = {24, 28, 32, 40, 52, 60};
    public static final int DEFAULT_COMMENT_DP = 40;
    public static final int COMMENT_SIZES_MIN = 24;
    public static final int COMMENT_SIZES_MAX = 60;

    /** Counted each time a reel's author line is drawn without its picture. */
    static final String REEL_PICTURE_HIDDEN = "reel picture hidden";

    /** The ends of the size a reel's picture can be given, in dp. */
    public static final int REEL_SIZES_MIN = 24;
    public static final int REEL_SIZES_MAX = 96;

    /** The sizes Facebook draws a reel's picture at, in dp, smallest and largest, by where the reel plays. */
    public static final int FACEBOOK_REEL_DP_MIN = 32;
    public static final int FACEBOOK_REEL_DP_MAX = 40;

    /** The sizes a reply's picture can take, and the one Facebook gives a reply. */
    static final int[] REPLY_SIZES = {20, 24, 28, 32, 40, 52};
    static final int DEFAULT_REPLY_DP = 24;

    /** The shape Facebook draws a Page's picture with, by its enum name. */
    static final String SQUARE_SHAPE = "NON_ACTOR";

    /** How Facebook's picture size enum names the size of a number of dp. */
    static final String SIZE_PREFIX = "SIZE_";

    /**
     * The corner tokens Facebook rounds a picture's border with, by their enum names: a person's,
     * all the way round, and a Page's at the sizes a reel's picture comes in.
     */
    static final String ROUND_CORNERS = "PROFILE_PHOTO_ACTOR_CORNER_RADIUS";
    static final String SQUARE_CORNERS = "PROFILE_PHOTO_NON_ACTOR_MEDIUM_CORNER_RADIUS";

    /** The corner Facebook's theme gives a Page's picture from 21 to 96 dp, in dp. */
    static final int SQUARE_CORNER_DP = 8;

    /** How far the story ring around a reel's picture stands off it, in dp. */
    static final int STORY_RING_GAP_DP = 4;

    /** The LIVE ring's padding around a reel's picture and its stroke, in pixels as Facebook sets them. */
    static final int LIVE_RING_PADDING_PX = 10;
    static final int LIVE_RING_STROKE_PX = 6;

    /** Set as a reel's author line asks for its LIVE ring, so the ring builder knows it's a reel's. */
    private static final ThreadLocal<Boolean> reelLiveRingNext = new ThreadLocal<>();

    /** The reel square lines already in the debug log this process. */
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private ProfilePictures() {
    }

    /** Of [sizes], the one nearest [dp], the larger on a tie. */
    static int nearest(int[] sizes, float dp) {
        int best = sizes[0];
        for (int size : sizes) {
            if (Math.abs(size - dp) <= Math.abs(best - dp)) best = size;
        }
        return best;
    }

    /** The size [text], the digits typed in a size row, picks among [sizes], or 0 for Facebook's own. */
    static int chosen(@Nullable String text, int[] sizes) {
        String digits = LocalProfileCounts.clean(text);
        if (digits.isEmpty() || digits.length() > 3) return 0;
        return nearest(sizes, Integer.parseInt(digits));
    }

    /**
     * [dp] as drawn with [chosen] picked: the picture Facebook draws at [standard] takes [chosen], and
     * any other takes the size of [sizes] nearest its share of it. [chosen] 0 leaves [dp] alone.
     */
    static float sized(float dp, int chosen, int standard, int[] sizes) {
        if (chosen == 0 || dp <= 0) return dp;
        if (dp == standard) return chosen;
        return nearest(sizes, dp * chosen / standard);
    }

    /** The size a post picture row's [text], the digits typed there, draws posts' pictures at. */
    public static int postSizeOf(@Nullable String text) {
        int chosen = chosen(text, POST_SIZES);
        return chosen == 0 ? DEFAULT_POST_DP : chosen;
    }

    /** The size a comment picture row's [text] draws comments' pictures at. */
    public static int commentSizeOf(@Nullable String text) {
        int chosen = chosen(text, COMMENT_SIZES);
        return chosen == 0 ? DEFAULT_COMMENT_DP : chosen;
    }

    /** Facebook's picture size enum, its constants and their sizes in dp, kept from the last lookup. */
    private static volatile ActorSizes actorSizes;

    private static final class ActorSizes {
        final Class<?> type;
        final Object[] constants;
        final int[] dps;

        ActorSizes(Class<?> type, Object[] constants, int[] dps) {
            this.type = type;
            this.constants = constants;
            this.dps = dps;
        }
    }

    /** The dp a picture size constant named [name] stands for (SIZE_40 is 40), or 0. */
    static int dpOf(@Nullable String name) {
        if (name == null || !name.startsWith(SIZE_PREFIX)) return 0;
        String digits = name.substring(SIZE_PREFIX.length());
        if (digits.isEmpty() || digits.length() > 3) return 0;
        for (int i = 0; i < digits.length(); i++) {
            if (!Character.isDigit(digits.charAt(i))) return 0;
        }
        return Integer.parseInt(digits);
    }

    /** [type]'s constants named for a size, smallest first, with their dp. */
    private static ActorSizes actorSizesOf(Class<?> type) {
        ActorSizes known = actorSizes;
        if (known != null && known.type == type) return known;
        Object[] all = type.getEnumConstants();
        List<Object> constants = new ArrayList<>();
        List<Integer> dps = new ArrayList<>();
        if (all != null) {
            for (Object each : all) {
                int dp = dpOf(((Enum<?>) each).name());
                if (dp <= 0) continue;
                int at = 0;
                while (at < dps.size() && dps.get(at) < dp) at++;
                constants.add(at, each);
                dps.add(at, dp);
            }
        }
        int[] sizes = new int[dps.size()];
        for (int i = 0; i < sizes.length; i++) sizes[i] = dps.get(i);
        ActorSizes made = new ActorSizes(type, constants.toArray(), sizes);
        actorSizes = made;
        return made;
    }

    /**
     * The size a post header lays its picture out at, [size] being Facebook's, a constant of its
     * picture size enum (SIZE_16 up to SIZE_172) that the header's kind or model holds (#633).
     *
     * <p>The header reads that one size for the picture's slot, for measuring the name and time
     * beside it and for the photo, so answering here moves all three together. The size Facebook
     * gives a post's author, 40, takes the typed size, and a smaller one (a group post's member, a
     * shared post's author) keeps its share of it, each the nearest size the enum has.
     */
    public static Object postActorSize(Object size) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "post picture size");
            if (!(size instanceof Enum) || !Utils.settingsReady()) return size;
            int chosen = chosen(Settings.POST_PICTURE_SIZE.get(), POST_SIZES);
            if (chosen == 0) return size;
            int dp = dpOf(((Enum<?>) size).name());
            if (dp <= 0) return size;
            ActorSizes sizes = actorSizesOf(((Enum<?>) size).getDeclaringClass());
            if (sizes.dps.length == 0) return size;
            int target = Math.round(sized(dp, chosen, DEFAULT_POST_DP, sizes.dps));
            for (int i = 0; i < sizes.dps.length; i++) {
                if (sizes.dps[i] != target) continue;
                Object picked = sizes.constants[i];
                if (picked != size) HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SIZED);
                return picked;
            }
            return size;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "post picture size", failure);
            return size;
        }
    }

    /**
     * The size a post header's own size override asks for, [dp] as Facebook set it, which the
     * picture takes over the one {@link #postActorSize} answered. The same object when unchanged.
     */
    @Nullable
    public static Integer postPictureOverride(@Nullable Integer dp) {
        if (dp == null) return null;
        try {
            if (!Utils.settingsReady()) return dp;
            int sized = Math.round(sized(dp, chosen(Settings.POST_PICTURE_SIZE.get(), POST_SIZES), DEFAULT_POST_DP, POST_SIZES));
            return sized == dp ? dp : Integer.valueOf(sized);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "post picture size", failure);
            return dp;
        }
    }

    /** The size in dp the comment row draws a comment's picture at, [dp] as Facebook resolved it. */
    public static float commentPictureDp(float dp) {
        return commentDp(dp, DEFAULT_COMMENT_DP, COMMENT_SIZES);
    }

    /** The same for a reply's picture, which keeps its share of the comment's. */
    public static float replyPictureDp(float dp) {
        return commentDp(dp, DEFAULT_REPLY_DP, REPLY_SIZES);
    }

    private static float commentDp(float dp, int standard, int[] sizes) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "comment picture size");
            if (!Utils.settingsReady() || dp != standard) return dp;
            int chosen = chosen(Settings.COMMENT_PICTURE_SIZE.get(), COMMENT_SIZES);
            if (chosen == 0) return dp;
            float sized = standard == DEFAULT_COMMENT_DP ? chosen : nearest(sizes, (float) standard * chosen / DEFAULT_COMMENT_DP);
            if (sized != dp) HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SIZED);
            return sized;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "comment picture size", failure);
            return dp;
        }
    }

    /**
     * The size a comment's picture is drawn at, [size] being Facebook's pick for [dp] among its own
     * picture sizes, an enum. Facebook's comment code maps only its own sizes, so one the user picked
     * is looked up by its name in that enum. With none picked, or no such size, [size] stays.
     */
    public static Object commentPictureSize(Object size, float dp) {
        try {
            if (!(size instanceof Enum) || !Utils.settingsReady()) return size;
            if (chosen(Settings.COMMENT_PICTURE_SIZE.get(), COMMENT_SIZES) == 0) return size;
            String name = SIZE_PREFIX + Math.round(dp);
            if (name.equals(((Enum<?>) size).name())) return size;
            Object[] sizes = ((Enum<?>) size).getDeclaringClass().getEnumConstants();
            if (sizes == null) return size;
            for (Object each : sizes) {
                if (name.equals(((Enum<?>) each).name())) return each;
            }
            return size;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "comment picture size", failure);
            return size;
        }
    }

    /** The shape a post header draws its picture in, [shape] being Facebook's, an enum. */
    public static Object postPictureShape(Object shape) {
        return squared(shape, "post picture shape");
    }

    /** The shape a comment draws its picture in. */
    public static Object commentPictureShape(Object shape) {
        return squared(shape, "comment picture shape");
    }

    /**
     * The shape to give a friends list row's picture (#670), [type] being Facebook's shape enum: the
     * Page's square with the switch on, or null to leave the row's own shape, which it never sets, so
     * the picture keeps its round default.
     */
    @Nullable
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static Object friendPictureShape(@Nullable Class<?> type) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "friend picture shape");
            if (type == null || !type.isEnum() || !Utils.settingsReady() || !Settings.SQUARE_PROFILE_PICTURES.get()) return null;
            Object square = Enum.valueOf((Class) type, SQUARE_SHAPE);
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
            return square;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "friend picture shape", failure);
            return null;
        }
    }

    /**
     * The shape a profile page's Friends tile hands its picture (#670), Facebook's round ACTOR: the
     * Page's square with the switch on, otherwise the shape as it came.
     */
    public static Object friendTileShape(Object shape) {
        return squared(shape, "friend tile shape");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object squared(Object shape, String hook) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, hook);
            if (!(shape instanceof Enum) || !Utils.settingsReady() || !Settings.SQUARE_PROFILE_PICTURES.get()) return shape;
            if (SQUARE_SHAPE.equals(((Enum<?>) shape).name())) return shape;
            Object square = Enum.valueOf((Class) ((Enum<?>) shape).getDeclaringClass(), SQUARE_SHAPE);
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
            return square;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, hook, failure);
            return shape;
        }
    }

    /** The model a post header draws its picture from, or null with the posts switch on. */
    public static Object feedPicture(Object picture) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "post header picture");
            if (picture == null) return null;
            if (!Utils.settingsReady() || !Settings.HIDE_FEED_PROFILE_PICTURES.get()) return picture;
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, FEED_PICTURE_HIDDEN);
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "post header picture", failure);
            return picture;
        }
    }

    /**
     * The size in dp a reel's author line draws its picture at, [dp] being Facebook's (32 to 40,
     * by where the reel shows), the typed size with one picked (#633). A reel's picture takes any
     * size: its builders draw the dp they're handed, with no fixed sizes to snap to.
     */
    public static int reelPictureDp(int dp) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel picture size");
            if (dp <= 0 || !Utils.settingsReady()) return dp;
            int chosen = reelChosen(Settings.REEL_PICTURE_SIZE.get());
            if (chosen == 0 || chosen == dp) return dp;
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SIZED);
            return chosen;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel picture size", failure);
            return dp;
        }
    }

    /** Whether this build reaches a reel's author line (#633); the patch answers true once it hooks it. */
    public static boolean reelPicturesInBuild() {
        return false;
    }

    /** The size the digits typed in the reel picture row pick, held between the row's ends, or 0 for Facebook's. */
    public static int reelChosen(@Nullable String text) {
        String digits = LocalProfileCounts.clean(text);
        if (digits.isEmpty() || digits.length() > 3) return 0;
        return Math.max(REEL_SIZES_MIN, Math.min(REEL_SIZES_MAX, Integer.parseInt(digits)));
    }

    /**
     * Whether a reel's author line leaves its picture out, [facebooks] being Facebook's own answer
     * (a viewer setting of its own), true with the reels switch on (#633). Facebook's no-picture
     * layout also drops the gap the picture kept from the name, so the name starts at the edge.
     */
    public static boolean reelPictureHidden(boolean facebooks) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel picture");
            if (facebooks || !Utils.settingsReady() || !Settings.HIDE_REEL_PROFILE_PICTURES.get()) return facebooks;
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, REEL_PICTURE_HIDDEN);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel picture", failure);
            return facebooks;
        }
    }

    /** Whether this build draws a reel's author picture square (#633); the patch answers true once it hooks it. */
    public static boolean reelSquareInBuild() {
        return false;
    }

    private static boolean reelSquare() {
        return Utils.settingsReady() && Settings.SQUARE_REEL_PROFILE_PICTURES.get();
    }

    /**
     * The shape a reel's author picture is drawn in, [shape] being Facebook's (a person's, round),
     * a Page's rounded square with the reels square switch on (#633).
     */
    public static Object reelPictureShape(Object shape) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel picture shape");
            Object square = renamed(shape, null, SQUARE_SHAPE);
            if (square != shape) {
                HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
                logOnce("picture", () -> "Square reel pictures: drew a reel author's picture as a rounded square");
            }
            return square;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel picture shape", failure);
            return shape;
        }
    }

    /**
     * The corner token the thin border over a reel's author picture is rounded with, [corners] being
     * Facebook's, a Page's corner in place of a person's with the reels square switch on (#633), so
     * the border follows the picture's new shape.
     */
    public static Object reelPictureCorners(Object corners) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel picture corners");
            return renamed(corners, ROUND_CORNERS, SQUARE_CORNERS);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel picture corners", failure);
            return corners;
        }
    }

    /** The constant of [value]'s enum named [to], when the switch is on and [value] is named [from] (any, if null). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object renamed(Object value, @Nullable String from, String to) {
        if (!(value instanceof Enum) || !reelSquare()) return value;
        String name = ((Enum<?>) value).name();
        if (to.equals(name) || (from != null && !from.equals(name))) return value;
        return Enum.valueOf((Class) ((Enum<?>) value).getDeclaringClass(), to);
    }

    /**
     * Draws the story ring's track around a reel's author picture: Facebook's circle, or with the
     * reels square switch on a rounded square standing off the picture's corners as the circle
     * stands off its edge (#633).
     */
    public static void reelStoryRing(Canvas canvas, float cx, float cy, float radius, Paint paint) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel story ring");
            if (reelSquare()) {
                float corner = storyRingCorner(radius, paint.getStrokeWidth(), density());
                canvas.drawRoundRect(new RectF(cx - radius, cy - radius, cx + radius, cy + radius), corner, corner, paint);
                HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
                logOnce("story", () -> "Square reel pictures: drew the story ring around a reel author's picture as a rounded square");
                return;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel story ring", failure);
        }
        canvas.drawCircle(cx, cy, radius, paint);
    }

    /**
     * Draws the colored part of that story ring, [sweep] degrees from [start] the way drawArc does
     * ([useCenter] being its flag as an int): Facebook's arc, or the same share of the rounded
     * square's outline from the same place with the reels square switch on (#633).
     */
    public static void reelStoryRingArc(Canvas canvas, RectF oval, float start, float sweep, int useCenter, Paint paint) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel story ring");
            if (useCenter == 0 && reelSquare()) {
                float corner = storyRingCorner(Math.min(oval.width(), oval.height()) / 2, paint.getStrokeWidth(), density());
                canvas.drawPath(outlinePart(oval, corner, start, sweep), paint);
                return;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel story ring", failure);
        }
        canvas.drawArc(oval, start, sweep, useCenter != 0, paint);
    }

    /**
     * The corner of the story ring's line, in pixels: the picture's corner plus the gap to the ring,
     * less half the line, which is drawn centered on it. Never more than [radius], a circle.
     */
    static float storyRingCorner(float radius, float stroke, float density) {
        float corner = (SQUARE_CORNER_DP + STORY_RING_GAP_DP) * density - stroke / 2;
        return Math.max(0, Math.min(radius, corner));
    }

    /**
     * The part of [box]'s rounded outline ([corner] its corner) that an arc of [sweep] degrees from
     * [start] covers, angles as drawArc reads them: 0 at three o'clock, clockwise.
     */
    static Path outlinePart(RectF box, float corner, float start, float sweep) {
        float r = Math.max(0.01f, Math.min(corner, Math.min(box.width(), box.height()) / 2));
        Path outline = new Path();
        outline.moveTo(box.centerX(), box.top);
        outline.lineTo(box.right - r, box.top);
        outline.arcTo(box.right - 2 * r, box.top, box.right, box.top + 2 * r, -90, 90, false);
        outline.lineTo(box.right, box.bottom - r);
        outline.arcTo(box.right - 2 * r, box.bottom - 2 * r, box.right, box.bottom, 0, 90, false);
        outline.lineTo(box.left + r, box.bottom);
        outline.arcTo(box.left, box.bottom - 2 * r, box.left + 2 * r, box.bottom, 90, 90, false);
        outline.lineTo(box.left, box.top + r);
        outline.arcTo(box.left, box.top, box.left + 2 * r, box.top + 2 * r, 180, 90, false);
        outline.lineTo(box.centerX(), box.top);
        if (Math.abs(sweep) >= 360) return outline;

        // The outline starts at twelve o'clock, a quarter turn after drawArc's zero.
        PathMeasure measure = new PathMeasure(outline, false);
        float length = measure.getLength();
        float from = ((((start + 90) / 360f) % 1f) + 1f) % 1f * length;
        float span = sweep / 360f * length;
        if (span < 0) {
            from += span;
            span = -span;
            if (from < 0) from += length;
        }
        Path part = new Path();
        float to = from + span;
        measure.getSegment(from, Math.min(to, length), part, true);
        if (to > length) measure.getSegment(0, to - length, part, true);
        return part;
    }

    /** Marks the LIVE ring about to be built as a reel author's (#633), the only one the switch squares. */
    public static void reelLiveRingNext() {
        try {
            reelLiveRingNext.set(Boolean.TRUE);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel live ring", failure);
        }
    }

    /**
     * The LIVE ring Facebook has just made round, made a rounded square around a reel author's
     * picture with the reels square switch on (#633). A LIVE ring anywhere else stays round.
     */
    public static void reelLiveRing(GradientDrawable ring) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel live ring");
            boolean reels = Boolean.TRUE.equals(reelLiveRingNext.get());
            reelLiveRingNext.remove();
            if (!reels || ring == null || !reelSquare()) return;
            ring.setShape(GradientDrawable.RECTANGLE);
            ring.setCornerRadius(liveRingCorner(density()));
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
            logOnce("live", () -> "Square reel pictures: made the LIVE ring around a reel author's picture a rounded square");
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel live ring", failure);
        }
    }

    /**
     * The LIVE ring's corner in pixels: the picture's corner plus the ring's padding, less half its
     * line, which a GradientDrawable draws centered inside its edge.
     */
    static float liveRingCorner(float density) {
        return SQUARE_CORNER_DP * density + LIVE_RING_PADDING_PX - LIVE_RING_STROKE_PX / 2f;
    }

    /**
     * The corner in pixels a group reel's member picture is cut to, a Page's with the reels square
     * switch on, or 0 for Facebook's circle (#633).
     */
    public static int reelGroupPictureCorner() {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "reel group picture");
            if (!reelSquare()) return 0;
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, PICTURE_SQUARED);
            int corner = Math.max(1, Math.round(SQUARE_CORNER_DP * density()));
            logOnce("group", () -> "Square reel pictures: cut a group reel member's picture to a " + corner + " px corner");
            return corner;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "reel group picture", failure);
            return 0;
        }
    }

    /** Writes [message] to the debug log once per process with Debug logging on, the line a device check reads. */
    private static void logOnce(String key, Logger.LogMessage message) {
        if (!Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
        if (LOGGED.add(key)) Logger.printDebug(message);
    }

    private static float density() {
        return Resources.getSystem().getDisplayMetrics().density;
    }

    /** The picture a comment row is about to add, or null with the comments switch on. */
    public static Object commentPicture(Object picture) {
        try {
            HookStatus.invoked(FamilyNames.PROFILE_PICTURES);
            HookStatus.bound(FamilyNames.PROFILE_PICTURES, "comment picture");
            if (picture == null) return null;
            if (!Utils.settingsReady() || !Settings.HIDE_COMMENT_PROFILE_PICTURES.get()) return picture;
            HookStatus.counted(FamilyNames.PROFILE_PICTURES, COMMENT_PICTURE_HIDDEN);
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROFILE_PICTURES, "comment picture", failure);
            return picture;
        }
    }
}
