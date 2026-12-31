/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Don't send reel watch history patch asks before a live video joins the message Facebook
 * counts its viewers with (#722).
 *
 * <p>While a live plays, Facebook sends one message every 15 seconds or so with a unit for each
 * player: the video's id, a random id for this viewing, where the player sits, what it's doing, and
 * whether the video is live. The answer brings the live's viewer count. The patch asks {@link #hold}
 * just before a unit joins the message, and a yes leaves it out. A message with no units is never
 * sent, by Facebook's own code, and the next one is still put together on time, so turning the
 * switch off brings the live back into it. The live, its comments and its end don't use the answer.
 *
 * <p>Whether the list of viewers the host sees is filled from this message can't be told from the
 * app. A unit for a video that isn't live, one played in a watch party, always goes.
 */
public final class LiveViewerCount {
    /** The diagnostic counter route: each unit Facebook went to send, and the lives left out. */
    static final String ROUTE = "Live viewer count";

    /** What a live's unit is counted under, seen or left out. */
    static final String LIVE = "live video";

    /** What a unit for a video that isn't live is counted under. */
    static final String OTHER = "other video";

    private LiveViewerCount() {
    }

    /**
     * Injection point, just before a player's unit joins the message, handed whether its video is
     * live. True leaves the unit out. Counted whatever the switch says, so the report shows the hook
     * works before anyone turns it on. Never throws.
     */
    public static boolean hold(boolean live) {
        try {
            HookStatus.invoked(FamilyNames.REEL_WATCH_HISTORY);
            FeedFilterCounters.sawList(ROUTE, 1);
            FeedFilterCounters.sawKind(ROUTE, live ? LIVE : OTHER);
            if (!live || !Utils.settingsReady() || !Settings.WATCH_LIVES_UNCOUNTED.get()) return false;
            FeedFilterCounters.removed(ROUTE, 1, LIVE);
            Logger.printDebug(() -> "Live viewer count: left a live video out of the message");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_WATCH_HISTORY, "live viewer count", failure);
            return false;
        }
    }
}
