/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.view.View;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsEntry;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What Hold the Home tab for Hushfacebook settings does (#605): a long press on the Home tab opens
 * the Hushfacebook settings over Facebook's screen.
 *
 * <p>The tab bar's long-click hook, the one {@link ProfileTabHold} answers, hands a press on the
 * Home tab here. Facebook's own long press there (588 {@code LX/02L4;->onLongClick}) does what a
 * tap does on ordinary accounts, taking you to the top of the feed or refreshing it, and opens its
 * staff tools on employee accounts. True takes the press, so none of that runs and letting go isn't
 * a tap. The settings open the way the Facebook logo's long press opens them
 * ({@link SettingsEntry#requestFromLongPress}), once the screen has settled.
 *
 * <p>Off, paused, before the settings are ready, or when the tab isn't in an activity, the long
 * press is Facebook's.
 */
public final class HomeTabHold {
    /** Counted under the patch's name each time a long press opened the settings. */
    static final String OPENED = "Hushfacebook settings opened from the Home tab";

    private static final String HOOK = "Home tab hold";
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    private HomeTabHold() { }

    /**
     * Asked by {@link ProfileTabHold#held} about a long press on the Home tab's [view], once the
     * settings are ready. True when the settings were asked for, or {@link HomeTabAges} listed the
     * post ages, which takes the press.
     */
    static boolean held(View view) {
        boolean settings = Settings.HOME_TAB_SETTINGS.get();
        // Hold the Home tab to pick a post age (#669) lists the ages instead, with the settings last.
        if (HomeTabAges.on()) return HomeTabAges.show(view, settings);
        if (!settings) return false;
        HookStatus.bound(FAMILY, HOOK);
        if (!SettingsEntry.requestFromLongPress(view, "the Home tab")) return false;
        HookStatus.counted(FAMILY, OPENED);
        Logger.printDebug(() -> "Hold the Home tab: the settings open");
        return true;
    }
}
