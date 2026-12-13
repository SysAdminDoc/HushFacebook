/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Search tab (#706): Facebook's own Search tab in the tab bar, with no search button in the top bar.
 *
 * <p>Facebook gives some accounts a Search tab behind one MobileConfig flag. While it reads yes, the
 * tab bar's list builder puts the Search tab in front of the last tab, the top bars leave their
 * search button out, and the search screen opened from the tab acts as the tab's own page. The
 * patch hands every read of that flag to {@link #flag}, which says yes while the switch is on.
 * Facebook builds the tab bar and the top bar as its main screen starts, so a change shows after a
 * restart. {@link TopBarButtons} also hides Home's search button while the switch is on, for a top
 * bar that doesn't ask the flag.
 *
 * <p>It fails open: off, paused, before the settings are ready, or when anything here fails, the
 * flag reads what Facebook gave the account.
 */
public final class SearchTab {
    /** Counted under the patch's name each time a read of the flag is answered yes. */
    static final String TURNED_ON = "Search tab flag answered yes";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** Whether the debug log has said the flag reads yes. Facebook reads it on every top bar build, so it's said once. */
    private static volatile boolean logged;

    private SearchTab() {
    }

    /** Forgets the logged line, for a test that counts the debug lines. */
    static void forgetLogged() {
        logged = false;
    }

    /**
     * Injection point, right after each read of Facebook's Search tab flag, with its answer,
     * non-zero for yes. Yes while Search tab is on, Facebook's answer otherwise. Never throws.
     */
    public static boolean flag(int facebooks) {
        boolean answer = facebooks != 0;
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.SEARCH_TAB.get()) return answer;
            HookStatus.bound(FAMILY, "Search tab");
            HookStatus.counted(FAMILY, TURNED_ON);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Search tab: Facebook's Search tab flag reads yes");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Search tab", failure);
            return answer;
        }
    }
}
