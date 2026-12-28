/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Fill the screen with reels (#453, #456).
 *
 * <p>Facebook works out how big a video should be in its container with one helper, asked by the
 * method that sizes a player view, by the reel's binder and by the video surface's own resize. The
 * Reels tab and the full-screen viewers ask it to fit the video inside, so a 9:16 reel on a taller
 * screen gets black bars above and below. The patch has the helper ask {@link #fills} first thing,
 * and a yes has it fill the container instead, cutting a little off the reel's sides, whoever asked.
 * Closing a reel's comment sheet resizes the surface, so a hook on the player view's call alone let
 * the bars come back after the sheet closed.
 *
 * <p>Only a portrait video in a portrait container about the size of the screen fills, or a landscape
 * video in a landscape container about the size of the turned screen (a full-screen video, #466), and
 * only when no more than {@link #MOST_CUT} of the picture would be cut off, so feed videos and square
 * or 4:5 posts keep their whole picture. Fill every reel lifts that limit for foldables and tablets,
 * where a 9:16 reel would lose about a third of its width and so kept its bars (#571). Off, paused,
 * settings that aren't ready yet or a failure in here, and Facebook's fit stands. {@link ReelFitPinch}
 * lets a pinch show one reel whole again.
 *
 * <p>The story viewer asks the same helper for a story's video, and a story keeps Facebook's fit
 * (#563): filling cut the sides off a Page's story sharing a 2:3 or 3:4 video, and the top and bottom
 * off one taller than the story's frame. {@link LandscapeFill}'s watcher says which screen is in
 * front, and the full reel opened from a story plays in a screen of its own, where it still fills.
 *
 * <p>A reel or video shared into a story plays in a player that asks the helper to fill its frame
 * itself, so with Fill off a 2:3, 3:4 or 4:5 one still lost its sides, and one taller than the frame
 * its top and bottom (#563 again, 0.28.0). With Show feed reels uncropped on, {@link #storyWhole}
 * has a story's video that Facebook fills fit inside its frame instead when its shape is far from
 * both the frame's and 9:16, so a story made at 9:16 keeps Facebook's look. The hook answers the
 * mode the helper uses ({@link #sizeMode}).
 */
public final class ReelFill {
    /** Counted each time a reel fills its container instead of fitting inside it. */
    static final String FILLED = "Reel filled the screen";

    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Fill the screen with reels";

    /** Counted each time a story's video keeps Facebook's fit while the story viewer is in front (#563). */
    static final String STORY_KEPT = "Story video kept its fit";

    /** Facebook's story viewer; 584 and later also open it as one of its empty subclasses. */
    static final String STORY_VIEWER = "com.facebook.stories.viewer.activity.StoryViewerActivity";

    /** Counted each time a story's video Facebook fills fits inside its frame instead (#563). */
    static final String STORY_WHOLE = "Story video shown whole";

    /**
     * How far a story's video can be from its frame's shape, and from 9:16, and still fill the way
     * Facebook has it: 1 less the narrower shape over the wider. 2:3 is 0.16 from 9:16 and 9:18 is
     * 0.11, so a 2:3 video fits and a story made a little taller than 9:16 still fills (#563).
     */
    static final double STORY_MOST_OFF = 0.12;

    /** The shape a story is made in, 9:16, width over height. */
    static final double STORY_SHAPE = 9.0 / 16.0;

    /** Whether the story viewer is the screen in front, as screens resume and pause (#563). */
    private static volatile boolean storyInFront;

    /** Facebook's helper mode that crops the video to fill its container. */
    static final int FILL = 1;

    /** Facebook's helper mode that fits the whole video inside its container, with bars where it's short. */
    static final int FIT = 2;

    /** Facebook's placement that puts a sized video in the middle of its container both ways. */
    static final int CENTER = 1;

    /** Counted each time a reel filled taller than its container is put in the middle (#654). */
    static final String CENTERED = "Filled reel put in the middle";

    /**
     * Facebook's placement that sets a sized video on its container's bottom edge, in the middle
     * across: case 5 of its placer's switch, read from 591 and 589 (arm64), 2026-12-28.
     */
    static final int BOTTOM = 5;

    /** Counted each time a fitted reel is set on the bottom edge to run behind the tab bar (#793). */
    static final String ON_BOTTOM = "Reel set on the bottom edge behind the tab bar";

    /** The placement hook's name in the diagnostics report. */
    static final String PLACEMENT_HOOK = "Fill the screen with reels placement";

    /** The most of a reel's width (or height) filling may cut off, unless Fill every reel is on. */
    static final double MOST_CUT = 0.25;

    /** Less than this cut and the reel already fits its container. */
    static final double LEAST_CUT = 0.005;

    /** How much of the screen's width a container needs to count as full screen. */
    static final double FULL_WIDTH = 0.9;

    /** How much of the screen's height a container needs to count as full screen. */
    static final double FULL_HEIGHT = 0.75;

    /**
     * How much wider than tall a container can be and still hold a portrait reel upright. An unfolded
     * foldable's inner screen is nearly square, so once the status and tab bars are taken off, its Reels
     * container can come out a little wider than tall (#583).
     */
    static final double SQUARE_SLACK = 1.2;

    private ReelFill() {
    }

    /**
     * Injection point, first thing in Facebook's size helper: the video's aspect ratio (width over
     * height), the container's width and height in pixels, and the mode and the flag the helper got.
     * Answers the mode the helper uses instead, with its flag cleared, or 0 to leave both as they
     * are: {@link #FILL} where {@link #fills} says so, {@link #FIT} where {@link #storyWhole} does.
     * Never throws.
     */
    public static int sizeMode(double aspect, int width, int height, int mode, int flag) {
        try {
            if (fills(aspect, width, height, mode, flag)) return FILL;
            return storyWhole(aspect, width, height, mode, flag) ? FIT : 0;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return 0;
        }
    }

    /**
     * Whether the helper should fill a container it was asked to fit a video in: the video's aspect
     * ratio (width over height), the container's width and height in pixels, the mode and the flag
     * the helper got. Never throws.
     */
    static boolean fills(double aspect, int width, int height, int mode, int flag) {
        try {
            FILLED_TALL.remove();
            FITTED_SHORT.remove();
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (mode != FIT) return false;
            DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
            double cut = cut(aspect, width, height, screen.widthPixels, screen.heightPixels);
            if (!(cut > LEAST_CUT)) {
                tellFit(aspect, width, height, screen);
                return false;
            }
            if (!Utils.settingsReady()) return false;
            if (!Settings.FILL_REELS.get()) {
                if (behindTabBar(aspect, width, height, cut)) FITTED_SHORT.set(Boolean.TRUE);
                return false;
            }
            if (storyInFront) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, STORY_KEPT);
                tellStory(aspect, width, height);
                return false;
            }
            if (cut > MOST_CUT && !Settings.FILL_EVERY_REEL.get()) {
                tellFit(aspect, width, height, screen);
                return false;
            }
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, FILLED);
            // Narrower than its container, the reel comes out taller than it (#654).
            if (aspect * height < width) FILLED_TALL.set(Boolean.TRUE);
            Logger.printDebug(() -> "Reel fill: " + shape(aspect) + " video filling " + width + "x" + height);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return false;
        }
    }

    /**
     * Injection point, where Facebook picks how a video it just sized sits in its container: the
     * placement it's about to use, one of its own numbers. Facebook only ever asks right after its size
     * helper, on the same thread, and a reel {@link #fills} made taller than its container there comes
     * back as {@link #CENTER} (#654). Facebook's placements were made for cutting the sides off, and
     * on a nearly square screen some of them leave the reel against the top or the bottom. A reel
     * {@link #fills} left fitted with room above and below, where {@link #behindTabBar} says so,
     * comes back as {@link #BOTTOM} (#793). Only the player view moves: the cover picture Facebook's
     * cover plugin draws over a reel that waits for a tap is a layer of its own in the reel's page,
     * so a held reel shows its cover in Facebook's place until it plays (S22, 2026-12-28: every
     * check with Tap to play on looked unchanged, Rounded tab bar too, while the log set each reel on
     * the bottom edge at its first decoded frame). Anything else keeps Facebook's placement. Never throws.
     */
    public static int places(int placement) {
        try {
            boolean tall = Boolean.TRUE.equals(FILLED_TALL.get());
            boolean fittedShort = Boolean.TRUE.equals(FITTED_SHORT.get());
            FILLED_TALL.remove();
            FITTED_SHORT.remove();
            if (fittedShort) {
                HookStatus.bound(FamilyNames.REEL_DECLUTTER, PLACEMENT_HOOK);
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, ON_BOTTOM);
                if (placement != BOTTOM) {
                    Logger.printDebug(() -> "Reel fill: placement " + placement + " set on the bottom edge behind the tab bar");
                }
                return BOTTOM;
            }
            if (!tall) return placement;
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, PLACEMENT_HOOK);
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, CENTERED);
            if (placement != CENTER) Logger.printDebug(() -> "Reel fill: placement " + placement + " put in the middle");
            return CENTER;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, PLACEMENT_HOOK, failure);
            return placement;
        }
    }

    /** From {@link LandscapeFill}'s watcher: [activity] came to the front. */
    static void front(Activity activity) {
        storyInFront = storyViewer(activity);
    }

    /** From {@link LandscapeFill}'s watcher: [activity] left the front. */
    static void left(Activity activity) {
        if (storyViewer(activity)) storyInFront = false;
    }

    /**
     * True for the story viewer, StoryViewerActivity or one of its empty subclasses (DefaultNavBar,
     * BlackNavBar, Floating), so the kept name is looked for up the class's parents.
     */
    static boolean storyViewer(Activity activity) {
        for (Class<?> type = activity.getClass(); type != null; type = type.getSuperclass()) {
            if (STORY_VIEWER.equals(type.getName())) return true;
        }
        return false;
    }

    /** With Debug logging on, says once for each video shape and player size that a story kept its fit. */
    private static void tellStory(double aspect, int width, int height) {
        if (!BaseSettings.DEBUG.get() || !firstTold("story " + String.format(Locale.ROOT, "%.3f %dx%d", aspect, width, height))) return;
        Logger.printDebug(() -> "Reel fill: left a " + shape(aspect) + " video fitting " + width + "x" + height
                + " in the story viewer: a story keeps Facebook's fit");
    }

    /**
     * Whether a story's video that Facebook fills fits inside its frame instead (#563): the story
     * viewer in front, Show feed reels uncropped on, the helper asked to fill with its flag clear,
     * and the video's shape more than {@link #STORY_MOST_OFF} from both its frame's and 9:16.
     * Anything else, and Facebook's mode stands. Never throws.
     */
    static boolean storyWhole(double aspect, int width, int height, int mode, int flag) {
        if (!storyInFront || width <= 0 || height <= 0) return false;
        double frame = (double) width / height;
        boolean whole = mode == FILL && flag == 0 && off(aspect, frame) > STORY_MOST_OFF
                && off(aspect, STORY_SHAPE) > STORY_MOST_OFF
                && Utils.settingsReady() && Settings.UNCROPPED_FEED_REELS.get();
        if (whole) HookStatus.counted(FamilyNames.REEL_DECLUTTER, STORY_WHOLE);
        tellStoryMode(aspect, width, height, mode, flag, whole);
        return whole;
    }

    /** How far apart two shapes are: 1 less the narrower over the wider, 0 when either is unknown. */
    static double off(double aspect, double other) {
        if (!(aspect > 0) || !(other > 0) || Double.isInfinite(aspect) || Double.isInfinite(other)) return 0;
        return 1 - Math.min(aspect, other) / Math.max(aspect, other);
    }

    /**
     * With Debug logging on, says once for each mode, video shape and frame what the story viewer
     * asked the helper for and what the video got, so a device check can tell a shared reel's player
     * from a story's own (#563).
     */
    private static void tellStoryMode(double aspect, int width, int height, int mode, int flag, boolean whole) {
        if (!Utils.settingsReady() || !BaseSettings.DEBUG.get()
                || !firstTold("story mode " + mode + " " + flag + " " + String.format(Locale.ROOT, "%.3f %dx%d", aspect, width, height))) {
            return;
        }
        Logger.printDebug(() -> "Story video: Facebook asked to " + modeName(mode) + (flag != 0 ? " (flag set)" : "")
                + " a " + shape(aspect) + " video in a " + width + "x" + height + " frame (" + shape((double) width / height)
                + "), " + (whole ? "fitted inside instead" : "left as Facebook has it"));
    }

    /** Facebook's helper mode in words for the log. */
    static String modeName(int mode) {
        return mode == FILL ? "fill" : mode == FIT ? "fit" : "keep the frame's size (mode " + mode + ")";
    }

    /** Whether this thread's last {@link #fills} made a reel taller than its container, until {@link #places} reads it. */
    private static final ThreadLocal<Boolean> FILLED_TALL = new ThreadLocal<>();

    /**
     * Whether this thread's last {@link #fills} left a reel fitted, shorter than its container, for
     * {@link #places} to set on the bottom edge (#793), until it reads it.
     */
    private static final ThreadLocal<Boolean> FITTED_SHORT = new ThreadLocal<>();

    /**
     * Whether a reel of {@code aspect} that Facebook fits in a {@code width} by {@code height}
     * container, cutting off {@code cut} if it filled, goes on the container's bottom edge (#793):
     * Run Reels behind the tab bar on, the tabs at the bottom, and pages running under the tab bar,
     * which See-through bars and Rounded tab bar both have them do. Only an upright video wider for
     * its height than the container, with a band above or below, that filling would cut no more than
     * {@link #MOST_CUT} off, so a 4:5 or square post keeps Facebook's placement. Not in the story
     * viewer. Decided from settings, never from the tab showing now, since Facebook builds the Reels
     * list ahead while another tab shows.
     */
    static boolean behindTabBar(double aspect, int width, int height, double cut) {
        return aspect < 1 && aspect * height > width && cut <= MOST_CUT && !storyInFront
                && Settings.REELS_BEHIND_TAB_BAR.get() && TranslucentBars.stretchesPages()
                && TabBarScrollAway.tabsAlongBottom();
    }

    /** How many different videos and players {@link #tellFit} logs, so a long session can't fill the log. */
    static final int MOST_TOLD = 32;

    /** The videos and players {@link #tellFit} logged: aspect to three places, width and height. */
    private static final Set<String> TOLD = new HashSet<>();

    /**
     * With Fill the screen with reels and Debug logging on, says once for each video shape and
     * player size why a video Facebook fits was left fitted (#654): a reel that keeps its bars on
     * someone's phone then shows its player's size, the screen's and the test it missed in an
     * exported log. A feed video's player is left alone too and says so the same way.
     */
    private static void tellFit(double aspect, int width, int height, DisplayMetrics screen) {
        if (!Utils.settingsReady() || !BaseSettings.DEBUG.get() || !Settings.FILL_REELS.get()) return;
        String reason = whyFit(aspect, width, height, screen.widthPixels, screen.heightPixels,
                Settings.FILL_EVERY_REEL.get());
        if (reason == null || !firstTold(aspect, width, height)) return;
        Logger.printDebug(() -> "Reel fill: left a " + shape(aspect) + " video fitting " + width + "x" + height
                + " on a " + screen.widthPixels + "x" + screen.heightPixels + " screen: " + reason);
    }

    /**
     * A video's aspect to four places for the log. The exported report blanks a long run of digits as
     * an id, which hid the aspect of every reel that isn't exactly 9:16 (#654).
     */
    static String shape(double aspect) {
        return String.format(Locale.ROOT, "%.4f", aspect);
    }

    /** True the first time a video of [aspect] in a [width] by [height] player is told, while fewer than {@link #MOST_TOLD} were. */
    static boolean firstTold(double aspect, int width, int height) {
        return firstTold(String.format(Locale.ROOT, "%.3f %dx%d", aspect, width, height));
    }

    /** True the first time [what] is told, while fewer than {@link #MOST_TOLD} things were. */
    private static boolean firstTold(String what) {
        synchronized (TOLD) {
            if (TOLD.size() >= MOST_TOLD) return false;
            return TOLD.add(what);
        }
    }

    static void forgetToldForTests() {
        synchronized (TOLD) {
            TOLD.clear();
        }
    }

    /**
     * Why a video of {@code aspect} in a {@code width} by {@code height} player on a {@code
     * screenWidth} by {@code screenHeight} screen keeps Facebook's fit, with Fill every reel
     * {@code fillEvery}, or null when it fills.
     */
    @Nullable
    static String whyFit(double aspect, int width, int height, int screenWidth, int screenHeight, boolean fillEvery) {
        if (!(aspect > 0) || Double.isInfinite(aspect)) return "the video has no shape yet";
        if (width <= 0 || height <= 0) return "the player has no size yet";
        if (aspect == 1) return "a square video keeps its whole picture";
        if (!fullScreen(aspect < 1, width, height, screenWidth, screenHeight)) {
            return aspect < 1 ? "the player isn't an upright box about the screen's size"
                    : "the player isn't a sideways box about the turned screen's size";
        }
        double cut = cut(aspect, width, height, screenWidth, screenHeight);
        if (!(cut > LEAST_CUT)) return "the video already fits";
        if (cut > MOST_CUT && !fillEvery) {
            return "filling would cut off " + Math.round(cut * 100) + "%, more than "
                    + Math.round(MOST_CUT * 100) + "% without Fill every reel";
        }
        return null;
    }

    /**
     * Whether a video of {@code aspect} in a {@code width} by {@code height} container on a
     * {@code screenWidth} by {@code screenHeight} screen is worth filling: a portrait video in a
     * portrait container or a landscape video in a landscape container, about the screen's size either
     * way up, and a cut of more than nothing and at most {@link #MOST_CUT}: the rule with Fill every
     * reel off.
     */
    static boolean worthFilling(double aspect, int width, int height, int screenWidth, int screenHeight) {
        double cut = cut(aspect, width, height, screenWidth, screenHeight);
        return cut > LEAST_CUT && cut <= MOST_CUT;
    }

    /**
     * How much of a video of {@code aspect} filling a {@code width} by {@code height} container on a
     * {@code screenWidth} by {@code screenHeight} screen would cut off its width (or height), or 0
     * unless it's a portrait video in a portrait container or a landscape video in a landscape
     * container, about the screen's size either way up.
     */
    static double cut(double aspect, int width, int height, int screenWidth, int screenHeight) {
        if (!(aspect > 0) || Double.isInfinite(aspect) || aspect == 1 || width <= 0 || height <= 0) return 0;
        if (!fullScreen(aspect < 1, width, height, screenWidth, screenHeight)) return 0;
        double box = (double) width / height;
        return 1 - Math.min(aspect, box) / Math.max(aspect, box);
    }

    /**
     * Whether a {@code width} by {@code height} box is about the screen's size held {@code upright}
     * (taller than wide, or up to {@link #SQUARE_SLACK} wider than tall) or turned (wider than tall):
     * its width upright, or its height turned, at least {@link #FULL_WIDTH} of the screen's short side,
     * and its other side at least {@link #FULL_HEIGHT} of the screen's long side, which leaves room for
     * a tab bar. The screen's own way up doesn't matter.
     */
    static boolean fullScreen(boolean upright, int width, int height, int screenWidth, int screenHeight) {
        if (upright ? height * SQUARE_SLACK <= width : width <= height) return false;
        int across = upright ? width : height;
        int along = upright ? height : width;
        return across >= FULL_WIDTH * Math.min(screenWidth, screenHeight)
                && along >= FULL_HEIGHT * Math.max(screenWidth, screenHeight);
    }
}
