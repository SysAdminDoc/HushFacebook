/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * "Are you still watching?" (#427).
 *
 * <p>Facebook's Reels auto-advance controller asks one check whether you've gone idle: its idle timer
 * ran out, or enough videos went by since you last touched the screen. A yes holds the next video back
 * and shows the prompt, which pauses playback until you tap it. The patch hands every answer of that
 * check to {@link #idle}, which says not idle while the switch is on, so the next video comes as it
 * would for anyone touching the screen.
 *
 * <p>Play reels once says not idle too (#606). A looping reel never ends, so Facebook only asks at a
 * reel's end once that switch stops it there, and then it asks at every reel. Once enough reels went by
 * without a tap, the answer held the next reel back: the S22 (2026-11-27) showed it black at 0:00, with
 * no sidebar and in Clean mode no way out, until a tap. Nothing plays on by itself after a reel that
 * stopped, so the prompt has nothing left to stop.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook's answer stands.
 */
public final class StillWatching {
    /** Counted each time Facebook would have held a video back to ask. */
    static final String SKIPPED = "Still watching prompt skipped";

    /** Counted each time it would have, with Play reels once on and Skip "Are you still watching?" off. */
    static final String SKIPPED_PLAYED_ONCE = "Still watching hold skipped for Play reels once";

    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Still watching";

    private StillWatching() {
    }

    /**
     * Injection point, at each return of the controller's idle check: what it answers instead. An int,
     * since the check may return a register typed as one. Never throws.
     */
    public static boolean idle(int idle) {
        return idle(idle != 0);
    }

    static boolean idle(boolean idle) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (!idle || !Utils.settingsReady()) return idle;
            if (Settings.SKIP_STILL_WATCHING.get()) {
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, SKIPPED);
                return false;
            }
            if (!Settings.PLAY_REELS_ONCE.get()) return idle;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, SKIPPED_PLAYED_ONCE);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return idle;
        }
    }
}
