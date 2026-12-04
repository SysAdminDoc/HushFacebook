/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.theme.DarkMode;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Light tab bar in dark mode (#641).
 *
 * <p>Facebook's tab bar takes all its colours (its background, the icons, the selected tab's) from
 * one set built from a context: the Reels tab's own, or one for every other tab, which the bar builds
 * as it's made and on each tab change. Facebook's theme can also make a context that's always in
 * light mode, the way the Reels tab's set is made from one that's always dark. First thing as the
 * other tabs' set is built, the patch asks this class, and while the switch is on and Facebook's dark
 * mode is on, it builds the set from that light context, so the tab bar looks the way it does in
 * light mode. With See-through bars on, the bar keeps that light colour at the opacity set there, so
 * it turns into light frosted glass. The Reels tab's own dark tab bar stays.
 *
 * <p>Light mode, the switch off, a pause, settings that aren't ready yet or a failure in here, and
 * Facebook's own colours go on.
 */
public final class LightTabBar {
    /** Counted each time the tab bar's colours are built from the light context. */
    static final String KEPT_LIGHT = "Tab bar kept light in dark mode";

    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Light tab bar in dark mode";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    private static volatile boolean logged;

    private LightTabBar() {
    }

    /**
     * Injection point, first thing as Facebook builds the tab bar's colours for any tab but Reels:
     * whether to build them from Facebook's light-mode context. Yes with the switch on and nothing
     * paused, once Facebook has said its dark mode is on. Never throws.
     */
    public static boolean lightTabBar() {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HOOK);
            if (!Utils.settingsReady() || !Settings.LIGHT_TAB_BAR_IN_DARK_MODE.get()) return false;
            if (!DarkMode.hasAnswered() || !DarkMode.on()) return false;
            HookStatus.counted(FAMILY, KEPT_LIGHT);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Light tab bar in dark mode: the tab bar's colours were built from Facebook's light mode");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }
}
