/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Double tap to skip patch asks each time Facebook reads whether its own double-tap skip
 * is on (issue #225).
 *
 * <p>Facebook's reel and video players carry a double-tap skip of their own: a double tap on the
 * left or right fifth of the player skips back or forward, 10 seconds on a video of 30 seconds or
 * more and 5 on a shorter one, and the tap goes no further, so it doesn't like the video. One of
 * Facebook's server tests turns it on, and most accounts don't get it. The patch hands every read
 * of that test to {@link #flag}, which answers yes while the switch is on. A double tap in the
 * middle of the player still does what it did.
 *
 * <p>How wide each side is comes from another server value, and on some accounts it's a tenth of the
 * player or less, which on the right falls under the like, comment and share buttons. While the
 * switch is on, {@link #edge} makes each side a third of the player when Facebook's is narrower
 * (#648).
 *
 * <p>Each skip shows the seconds over the player, "+5s" or "-10s", in a label the player's gesture
 * view keeps. The patch hands each of Facebook's setVisibility calls on that label to {@link #label},
 * which keeps it hidden while Hide the skip seconds is on (#476), whichever of the two turned the
 * skip on.
 *
 * <p>Facebook 591 has none of this left: no test, no skip and no label. There the patch hands each
 * double tap on the player's gesture view to {@link #takes} before the heart and the like, and the
 * skip, its sides, its seconds and their label are all done here, the same way. The taps that follow
 * a skip come to {@link #holds}, so quick tapping on a side skips and never pauses.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook's own answer
 * goes on.
 */
public final class DoubleTapSkip {
    /** Counted each time a read of Facebook's test is answered yes in its place. */
    static final String TURNED_ON = "double-tap skip turned on";

    /** Counted each time the skip label is kept hidden where Facebook showed it. */
    static final String SECONDS_HIDDEN = "skip seconds hidden";

    /** Counted each time a double tap's edge is widened from the narrower one Facebook gave. */
    static final String EDGE_WIDENED = "double-tap skip edge widened";

    /** Counted each time a double tap skipped where Facebook has no skip of its own. */
    static final String SKIPPED = "double tap skipped";

    /** Counted each time a tap right after a skip is kept from pausing the video. */
    static final String TAP_HELD = "tap right after a skip held back";

    /** How much of the player's width, on the left and on the right, a double tap skips from while the switch is on. */
    static final float EDGE = 1f / 3f;

    /** How far a skip of ours goes, and how far on a video shorter than {@link #SHORT_UNDER_MS}, as Facebook's did. */
    static final int LONG_SKIP_MS = 10_000, SHORT_SKIP_MS = 5_000, SHORT_UNDER_MS = 30_000;

    /** How long after a skip a tap on either side does nothing, as after Facebook's own skip. */
    static final long TAPS_HELD_MS = 1_000;

    /** The player the last skip of ours moved, and when. Main thread only. */
    private static WeakReference<Object> skipped = new WeakReference<>(null);
    private static long skippedAt;

    private DoubleTapSkip() {
    }

    /**
     * Injection point, right after the double-tap skip reads how much of the player's width, on the
     * left and on the right, a double tap skips from (#648): Facebook's share, or {@link #EDGE} when
     * Facebook's is narrower and the switch is on. Facebook's comes from a server value, and on some
     * accounts it's so narrow that the right side's strip sits under the like, comment and share
     * buttons, so only a skip back ever worked. Never throws.
     */
    public static float edge(float facebooks) {
        try {
            HookStatus.invoked(FamilyNames.DOUBLE_TAP_SKIP);
            HookStatus.bound(FamilyNames.DOUBLE_TAP_SKIP, "double-tap skip edge");
            if (!(facebooks < EDGE) || !Utils.settingsReady() || !Settings.DOUBLE_TAP_SKIP.get()) return facebooks;
            HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, EDGE_WIDENED);
            return EDGE;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DOUBLE_TAP_SKIP, "double-tap skip edge", failure);
            return facebooks;
        }
    }

    /**
     * Injection point, right after Facebook reads whether its double-tap skip is on: the answer to
     * go on with. Never throws.
     */
    public static boolean flag(boolean facebooks) {
        try {
            HookStatus.invoked(FamilyNames.DOUBLE_TAP_SKIP);
            HookStatus.bound(FamilyNames.DOUBLE_TAP_SKIP, "double-tap skip test");
            if (facebooks || !Utils.settingsReady() || !Settings.DOUBLE_TAP_SKIP.get()) return facebooks;
            HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, TURNED_ON);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DOUBLE_TAP_SKIP, "double-tap skip test", failure);
            return facebooks;
        }
    }

    /**
     * Injection point, in place of Facebook's setVisibility on the skip label: shows or hides it as
     * Facebook asked, except that a label Facebook shows stays hidden while the switch is on. The
     * call to the label itself stays outside the guard, so it does what Facebook's call did.
     */
    public static void label(View label, int visibility) {
        int shown = visibility;
        try {
            HookStatus.invoked(FamilyNames.DOUBLE_TAP_SKIP);
            HookStatus.bound(FamilyNames.DOUBLE_TAP_SKIP, "skip seconds label");
            if (visibility == View.VISIBLE && Utils.settingsReady() && Settings.HIDE_SKIP_SECONDS.get()) {
                shown = View.GONE;
                HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, SECONDS_HIDDEN);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DOUBLE_TAP_SKIP, "skip seconds label", failure);
            shown = visibility;
        }
        label.setVisibility(shown);
    }

    /**
     * Injection point, on a build whose player has no double-tap skip of its own (591): first in what
     * a double tap on the gesture view [over] a reel or video does, before the heart and the like.
     * True when the tap skipped, and Facebook then takes the tap as it did for its own skip, so no
     * heart or like follows. False in the middle, on an ad, on photos, with the switch off, and when
     * anything in here fails. Never throws.
     */
    public static boolean takes(@Nullable View over, @Nullable MotionEvent event) {
        try {
            HookStatus.invoked(FamilyNames.DOUBLE_TAP_SKIP);
            HookStatus.bound(FamilyNames.DOUBLE_TAP_SKIP, "double tap on a player");
            if (over == null || event == null || !Utils.settingsReady() || !Settings.DOUBLE_TAP_SKIP.get()) return false;
            int side = side(over, event.getRawX());
            if (side == 0) return false;
            Object player = playerUnder(over);
            if (player == null) return false;
            int length = FeedVideoControls.lengthOf(player);
            int by = length < SHORT_UNDER_MS ? SHORT_SKIP_MS : LONG_SKIP_MS;
            if (length == 0 || !FeedVideoControls.jump(player, side * by)) return false;
            skipped = new WeakReference<>(player);
            skippedAt = SystemClock.uptimeMillis();
            HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, SKIPPED);
            if (Settings.HIDE_SKIP_SECONDS.get()) {
                HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, SECONDS_HIDDEN);
            } else {
                ViewGroup host = over instanceof ViewGroup ? (ViewGroup) over : FeedVideoControls.access.view(player);
                SkipLabel.jumped(host, side, by, FamilyNames.DOUBLE_TAP_SKIP);
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DOUBLE_TAP_SKIP, "double tap on a player", failure);
            return false;
        }
    }

    /**
     * Injection point, first in what a single tap on the gesture view [over] asks about the last skip:
     * true for a tap on either side within {@link #TAPS_HELD_MS} of a skip on the same video, and the
     * tap then does nothing. Facebook's own answer follows a false. Its answer alone isn't enough: it
     * covers only the outer quarter on each side, narrower than {@link #EDGE}, and it forgets the skip
     * when the reel is drawn again, which the skip itself can cause, so a third quick tap paused the
     * reel. Never throws.
     */
    public static boolean holds(@Nullable View over, @Nullable MotionEvent event) {
        try {
            HookStatus.invoked(FamilyNames.DOUBLE_TAP_SKIP);
            HookStatus.bound(FamilyNames.DOUBLE_TAP_SKIP, "tap after a skip");
            Object player = skipped.get();
            if (player == null || over == null || event == null) return false;
            // The tap's own time: the call for a lone tap comes a third of a second after it.
            if (event.getDownTime() - skippedAt > TAPS_HELD_MS || side(over, event.getRawX()) == 0) return false;
            if (playerUnder(over) != player) return false;
            HookStatus.counted(FamilyNames.DOUBLE_TAP_SKIP, TAP_HELD);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.DOUBLE_TAP_SKIP, "tap after a skip", failure);
            return false;
        }
    }

    /** -1 for a tap at screen x [x] on [over]'s left {@link #EDGE}, 1 on its right one, 0 between them. */
    private static int side(View over, float x) {
        if (over.getWidth() <= 0) return 0;
        int[] at = new int[2];
        over.getLocationOnScreen(at);
        float across = (x - at[0]) / over.getWidth();
        return across < EDGE ? -1 : across >= 1f - EDGE ? 1 : 0;
    }

    /**
     * The player playing under the gesture view [over]: of the players shown in its window, not an ad
     * nor photos with sound, the one covering the most of it. The gesture view fills the reel's page,
     * where the video can be shorter, so the tap itself may land above or below the video. Null when
     * none is there.
     */
    @Nullable
    private static Object playerUnder(View over) {
        FeedVideoControls.Players read = FeedVideoControls.access;
        int[] at = new int[2];
        over.getLocationOnScreen(at);
        Object found = null;
        long most = 0;
        for (Object player : FeedVideoControls.knownPlayers()) {
            ViewGroup view = read.view(player);
            if (view == null || !view.isAttachedToWindow() || !view.isShown() || view.getRootView() != over.getRootView()) continue;
            Object params = read.params(player);
            if (params == null || !read.eligible(params)) continue;
            int[] spot = new int[2];
            view.getLocationOnScreen(spot);
            long wide = Math.min(at[0] + over.getWidth(), spot[0] + view.getWidth()) - Math.max(at[0], spot[0]);
            long high = Math.min(at[1] + over.getHeight(), spot[1] + view.getHeight()) - Math.max(at[1], spot[1]);
            if (wide <= 0 || high <= 0 || wide * high <= most) continue;
            most = wide * high;
            found = player;
        }
        return found;
    }
}
