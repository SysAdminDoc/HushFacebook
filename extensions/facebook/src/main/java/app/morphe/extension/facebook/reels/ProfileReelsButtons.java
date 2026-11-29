/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Facebook's own sort buttons on a profile's Reels tab (#232): Latest, Most popular and Oldest. A tap
 * asks Facebook's server for the profile's reels in that order, so the whole list is sorted, not
 * only what the tab has loaded. The app has the buttons but draws them only when a server setting
 * says so, and the Reels tab reads that setting once as it's built. The patch hands the answer to
 * {@link #shown} right where the tab reads it, and with the switch on the answer is yes. The tab
 * then shows the buttons once it's on screen, as it does on accounts where Facebook turned them on.
 * Off, paused, or before the settings are ready, the answer is Facebook's.
 */
public final class ProfileReelsButtons {
    private static final String FAMILY = FamilyNames.NEWEST_REELS_FIRST;
    static final String GATE = "profile reels sort buttons";
    static final String SHOWN = "Profile reels sort buttons shown";

    private static boolean logged;

    private ProfileReelsButtons() {
    }

    /**
     * The hook for the Reels tab's read of Facebook's server setting: [facebook] is that answer,
     * and the return is whether the tab draws its sort buttons. Never throws.
     */
    public static boolean shown(boolean facebook) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, GATE);
            if (facebook || !Utils.settingsReady() || !Settings.PROFILE_REELS_SORT_BUTTONS.get()) return facebook;
            HookStatus.counted(FAMILY, SHOWN);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Profile reels: Facebook's sort buttons turned on for the Reels tab");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, GATE, failure);
            return facebook;
        }
    }
}
