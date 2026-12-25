/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.function.Function;
import java.util.function.Predicate;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Plays each reel once, for Clean up Reels.
 *
 * <p>When a video reaches its end, Facebook's player reads whether the video's settings ask for a
 * loop, and with a yes it goes back to the start and plays again. Reels ask for one. Without it the
 * player finishes the video the way it does any other: it tells the screen the video completed, and
 * the video stays on its last frame. The patch hands that read here with the video's settings.
 *
 * <p>With the switch on, a reel's yes becomes a no, so the reel stops at its end. A tap plays it
 * again, once, and a swipe moves on. Everything that isn't a reel, feed videos and stories among
 * them, keeps Facebook's answer. Off, paused, before the settings are ready, or when anything here
 * fails, the answer is Facebook's own.
 *
 * <p>A video in Facebook's Reels viewer counts as a reel too, by its player's origin, which names
 * the viewer after "::" ("user_timeline::fb_shorts_viewer"). A Page's reels opened from its All
 * tab play there with settings that don't say reel, and looped on (#136).
 *
 * <p>The last answer is kept with its time, so a reel that ends in the picture-in-picture window is
 * started again only when its end loops (#626).
 */
public final class ReelLoop {
    /** Counted under the patch's name each time a reel stops at its end instead of starting over. */
    static final String PLAYED_ONCE = "Reel played once";

    /**
     * Counted beside it when the video stopped plays in the Reels viewer with params that don't mark
     * it a reel, as a Page's All tab reel does (#136).
     */
    static final String VIEWER_PLAYED_ONCE = "Reels viewer video played once";

    /** What Facebook's Reels viewer names itself after "::" in a player's origin. */
    static final String REELS_VIEWER = "fb_shorts_viewer";

    private static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    /** Stands in for {@link #fbShorts} when a test sets it. */
    @Nullable
    static volatile Predicate<Object> reelForTests;

    /** Stands in for {@link #playerOrigin} when a test sets it. */
    @Nullable
    static volatile Function<Object, Object> originForTests;

    private static volatile boolean logged;

    /** The loop check's last answer and when it was given. */
    private static final class Answer {
        final long at;
        final boolean loops;

        Answer(long at, boolean loops) {
            this.at = at;
            this.loops = loops;
        }
    }

    @Nullable
    private static volatile Answer lastAnswer;

    private ReelLoop() {
    }

    /**
     * Injection point, right after Facebook's player reads, at a video's end, whether the video's
     * settings ask for a loop. False lets the video finish there. Never throws.
     *
     * @param facebook what the settings asked for.
     * @param params   the video's settings, Facebook's VideoPlayerParams.
     */
    public static boolean loops(boolean facebook, @Nullable Object params) {
        return loops(facebook, params, null);
    }

    /**
     * Injection point, as {@link #loops(boolean, Object)} with the player whose video ended, so
     * its origin can say it plays in Facebook's Reels viewer. Never throws.
     *
     * @param player the player, FbGrootPlayer, or null when the build gave none.
     */
    public static boolean loops(boolean facebook, @Nullable Object params, @Nullable Object player) {
        boolean answer = answer(facebook, params, player);
        lastAnswer = new Answer(SystemClock.uptimeMillis(), answer);
        return answer;
    }

    private static boolean answer(boolean facebook, @Nullable Object params, @Nullable Object player) {
        try {
            HookStatus.invoked(FAMILY);
            // Settings mustn't load before the extension has its context.
            if (!facebook || params == null || !Utils.settingsReady() || !Settings.PLAY_REELS_ONCE.get()) return facebook;
            HookStatus.bound(FAMILY, "reel loop");
            if (!isReel(params)) {
                if (!inReelsViewer(player)) return facebook;
                HookStatus.counted(FAMILY, VIEWER_PLAYED_ONCE);
            }
            HookStatus.counted(FAMILY, PLAYED_ONCE);
            logOnce();
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel loop", failure);
            return facebook;
        }
    }

    /**
     * Whether the loop check of the video end at [at], give or take [withinMs], said the video
     * plays again, or null when none was answered then.
     */
    @Nullable
    public static Boolean answeredAround(long at, long withinMs) {
        Answer last = lastAnswer;
        if (last == null || Math.abs(last.at - at) > withinMs) return null;
        return last.loops;
    }

    /** Whether [params] are a reel's. */
    static boolean isReel(Object params) {
        Predicate<Object> forced = reelForTests;
        return forced != null ? forced.test(params) : fbShorts(params);
    }

    /** Whether [player] plays in Facebook's Reels viewer, by its origin. False without a player or an origin. */
    static boolean inReelsViewer(@Nullable Object player) {
        if (player == null) return false;
        Function<Object, Object> forced = originForTests;
        Object origin = forced != null ? forced.apply(player) : playerOrigin(player);
        if (origin == null) return false;
        String text = origin.toString();
        int split = text.indexOf("::");
        return split >= 0 && REELS_VIEWER.equals(text.substring(split + 2));
    }

    /** Filled in by the patch: the field VideoPlayerParams' debug dump reports as isFbShorts. Only params may be passed. */
    public static boolean fbShorts(Object params) {
        return false;
    }

    /** Filled in by the patch: the player's PlayerOrigin getter, the one its end-of-video step reads. Only a player may be passed. */
    @Nullable
    public static Object playerOrigin(Object player) {
        return null;
    }

    private static void logOnce() {
        if (logged) return;
        logged = true;
        Logger.printDebug(() -> "Clean up Reels: a reel stopped at its end instead of starting over");
    }

    /** Forgets the one-time log line and any stand-in reel check. Tests only. */
    static void forgetForTests() {
        logged = false;
        lastAnswer = null;
        reelForTests = null;
        originForTests = null;
    }
}
