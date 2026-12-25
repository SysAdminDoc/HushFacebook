/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import androidx.annotation.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Classic Home and Menu tabs (#724): the tab bar Facebook builds for its newer layout goes back to
 * the classic one.
 *
 * <p>Meta moves accounts to a layout whose bar starts with Reels, has a Feed tab, and keeps the
 * profile where Menu was, with Menu moved to a button in the top bar. Facebook decides each part of
 * that from the bar it built: Home's tab draws a house unless Reels is the first tab, the top bar
 * shows its logo unless Reels is the first tab, and the Menu button goes in the top bar only while
 * no Menu tab is on the bar. So the shown tabs are put back the classic way and the rest follows:
 * Menu takes the profile's place (or goes last when there's no profile), Home goes first, and Reels
 * goes second. That's how Facebook's own builder ends the bar too, with the profile or Menu last.
 *
 * <p>With Keep the profile tab on, Menu isn't put on the bar: the profile keeps its tab at the end,
 * and with no Menu tab Facebook leaves Menu as the top bar's button, as accounts that never had the
 * newer layout have it (#724). Home and Reels still go first and second.
 *
 * <p>Facebook keeps one Menu tab, in a static field of its class, which this reads when the bar
 * Facebook built has none. Tab order's saved order is applied after, so a user's own order still
 * wins. {@link TabOrder#order} calls this first, before anything there reads the list.
 *
 * <p>It fails open: with Tab bar at the bottom not in the build, the switch off, Hushfacebook
 * paused, the settings not ready yet, no Menu tab to be found, or a failure in here, the bar is
 * Facebook's own.
 */
public final class ClassicTabs {
    /** The name the log lines go under, which is also their logcat tag after Morphe's prefix. */
    static final String SOURCE = "ClassicTabs";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** The words the report's SCREEN FORMS SEEN gives the two bars Facebook builds (#724). */
    static final String FORM_REELS_FIRST = "reels first";
    static final String FORM_CLASSIC = "classic";

    /** Whether the patch is in this build, when a test says so instead of {@link SettingsStatus}. */
    @Nullable
    static volatile Boolean inBuildForTests;

    private ClassicTabs() {
    }

    private static boolean inBuild() {
        Boolean forced = inBuildForTests;
        return forced != null ? forced : SettingsStatus.bottomTabBar();
    }

    /**
     * The bar Facebook built, [shown], put back the classic way, or [shown] itself when the switch
     * is off or nothing moves. Never throws.
     */
    @Nullable
    static List<?> restore(@Nullable List<?> shown) {
        try {
            if (shown == null || shown.isEmpty() || !inBuild()) return shown;
            // Which bar the account got, with the switch off too.
            HookStatus.screenForm(FamilyNames.SCREEN_TAB_BAR, form(shown));
            // The settings aren't read before they're ready, and a bar built then keeps Facebook's tabs.
            if (!Utils.settingsReady() || !Settings.CLASSIC_TABS.get()) return shown;
            HookStatus.invoked(FAMILY);
            List<Object> tabs = new ArrayList<>(shown);
            if (indexOf(tabs, FacebookTabs.MENU_CLASS) < 0 && !Settings.CLASSIC_TABS_KEEP_PROFILE.get()) {
                Object menu = keptTab(tabs, FacebookTabs.MENU_CLASS);
                if (menu == null) {
                    Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                            () -> "Classic tabs: no Menu tab to put on the bar, so it keeps Facebook's tabs, "
                                    + names(shown) + ".");
                    return shown;
                }
                int profile = indexOf(tabs, FacebookTabs.PROFILE_CLASS);
                if (profile >= 0) tabs.set(profile, menu);
                else tabs.add(menu);
            }
            int home = indexOf(tabs, FacebookTabs.HOME_CLASS);
            if (home > 0) tabs.add(0, tabs.remove(home));
            int video = indexOf(tabs, FacebookTabs.VIDEO_CLASS);
            // Reels goes second, never on either end, where Facebook takes it for the newer layout's lead.
            if (home >= 0 && video >= 0 && video != 1 && tabs.size() > 2) tabs.add(1, tabs.remove(video));
            if (tabs.equals(shown)) {
                Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "Classic tabs: Facebook's tab bar is already classic, " + names(shown) + ".");
                return shown;
            }
            HookStatus.bound(FAMILY, "classic tabs");
            Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                    () -> "Classic tabs: Facebook built " + names(shown) + ", the bar gets " + names(tabs) + ".");
            return tabs;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "classic tabs", failure);
            return shown;
        }
    }

    /** Reels first for the newer layout, Home first with a Menu tab for the classic one, else null. */
    @Nullable
    private static String form(List<?> shown) {
        if (indexOf(shown, FacebookTabs.VIDEO_CLASS) == 0) return FORM_REELS_FIRST;
        if (indexOf(shown, FacebookTabs.HOME_CLASS) == 0 && indexOf(shown, FacebookTabs.MENU_CLASS) >= 0) return FORM_CLASSIC;
        return null;
    }

    /** Where the first tab of the class Java names [className] is in [tabs], or -1. */
    private static int indexOf(List<?> tabs, String className) {
        for (int index = 0; index < tabs.size(); index++) {
            Object tab = tabs.get(index);
            if (tab != null && tab.getClass().getName().equals(className)) return index;
        }
        return -1;
    }

    /**
     * The one tab Facebook keeps of the class Java names [className], the Menu tab's for the bar:
     * the one static field of that class that holds its own class, loaded through the class loader
     * of a tab on the bar. Null when the class isn't there or it doesn't have exactly one such field.
     */
    @Nullable
    static Object keptTab(List<?> tabs, String className) throws IllegalAccessException {
        for (Object tab : tabs) {
            if (tab == null) continue;
            Class<?> kind;
            try {
                kind = Class.forName(className, true, tab.getClass().getClassLoader());
            } catch (ClassNotFoundException missing) {
                return null;
            }
            Field kept = null;
            for (Field field : kind.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != kind) continue;
                if (kept != null) return null;
                kept = field;
            }
            if (kept == null) return null;
            kept.setAccessible(true);
            return kept.get(null);
        }
        return null;
    }

    /** The simple class names of [tabs], in order, for the log. */
    private static String names(List<?> tabs) {
        StringBuilder text = new StringBuilder();
        for (Object tab : tabs) {
            if (text.length() > 0) text.append(", ");
            text.append(tab == null ? "null" : tab.getClass().getSimpleName());
        }
        return text.toString();
    }
}
