/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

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
 * <p>Facebook hands its Menu buttons, the one left of the Reels tab's title among them, what they
 * run only while it sets up the sliding Menu panel, which it skips while a Menu tab is on the bar.
 * So with the Menu tab put back, those buttons got nothing and a tap did nothing (#724). Each read
 * of what they run comes here: Facebook's own opener when there is one, else, with the switch on,
 * one that shows the Menu tab through the main screen's controller the panel's set-up last saw.
 *
 * <p>It fails open: with Tab bar at the bottom not in the build, the switch off, Hushfacebook
 * paused, the settings not ready yet, no Menu tab to be found, or a failure in here, the bar is
 * Facebook's own.
 */
public final class ClassicTabs {
    /** The name the log lines go under, which is also their logcat tag after Morphe's prefix. */
    static final String SOURCE = "ClassicTabs";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /**
     * The words the report's SCREEN FORMS SEEN gives the bars Facebook builds (#724): Reels first,
     * Home first with a Menu tab, and Home first with the profile tab where Menu was and Menu in
     * the top bar, which pass 9's account got on 591.
     */
    static final String FORM_REELS_FIRST = "reels first";
    static final String FORM_CLASSIC = "classic";
    static final String FORM_PROFILE_FOR_MENU = "profile in Menu's place";

    /** Whether the patch is in this build, when a test says so instead of {@link SettingsStatus}. */
    @Nullable
    static volatile Boolean inBuildForTests;

    /** The name the Menu buttons' hook is bound and logged under (#724). */
    static final String MENU_BUTTON = "classic tabs Menu button";
    /** Counted each time a Menu button Facebook left nothing to run opens the Menu tab (#724). */
    static final String MENU_OPENED = "Menu button opened the Menu tab";

    /** Facebook's main screen controller, as its sliding Menu panel's set-up last saw it, weakly. */
    private static volatile WeakReference<Object> mainViews = new WeakReference<>(null);

    /** Facebook's own switch to the tab of an id on the main screen controller ({@link #showTab}). Tests stand in for it. */
    static final BiPredicate<Object, Long> FACEBOOKS_TAB_SWITCH = (controllers, id) -> showTab(controllers, id, false);
    static volatile BiPredicate<Object, Long> tabShows = FACEBOOKS_TAB_SWITCH;

    private ClassicTabs() {
    }

    /** The hook at the start of Facebook's sliding Menu panel set-up, [controllers] the main screen's controller. Never throws. */
    public static void controllers(@Nullable Object controllers) {
        if (controllers != null) mainViews = new WeakReference<>(controllers);
    }

    /**
     * The hook on each read of what Facebook's Menu buttons run, [facebook]: that, unless it's null
     * and the switch is on, when it's an opener of the Menu tab. Never throws.
     */
    @Nullable
    public static Runnable menuButton(@Nullable Runnable facebook) {
        if (facebook != null) return facebook;
        try {
            if (!inBuild() || !Utils.settingsReady() || !Settings.CLASSIC_TABS.get()) return null;
            return OPEN_MENU;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, MENU_BUTTON, failure);
            return null;
        }
    }

    private static final Runnable OPEN_MENU = ClassicTabs::openMenu;

    /** A tap on a Menu button Facebook left nothing to run: the Menu tab shows. Never throws. */
    private static void openMenu() {
        try {
            HookStatus.invoked(FAMILY);
            Object controllers = mainViews.get();
            if (controllers == null) {
                Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "Classic tabs: the top bar's Menu button was tapped before the main screen was set up.");
                return;
            }
            HookStatus.bound(FAMILY, MENU_BUTTON);
            if (tabShows.test(controllers, FacebookTabs.MENU_ID)) {
                HookStatus.counted(FAMILY, MENU_OPENED);
                Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "Classic tabs: the top bar's Menu button opened the Menu tab.");
            } else {
                Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, SOURCE,
                        () -> "Classic tabs: the top bar's Menu button found no Menu tab to open.");
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, MENU_BUTTON, failure);
        }
    }

    /**
     * Facebook's switch to the tab of [id] on the main screen controller [controllers], true when
     * the bar has that tab. [again] is Facebook's flag for a tap on the tab already shown. The patch
     * fills this in; until then it's false.
     */
    public static boolean showTab(Object controllers, long id, boolean again) {
        return false;
    }

    /** Forgets the main screen controller and puts Facebook's tab switch back, for tests. */
    static void resetMenuButtonForTests() {
        mainViews = new WeakReference<>(null);
        tabShows = FACEBOOKS_TAB_SWITCH;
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

    /**
     * Reels first for the newer layout, Home first with a Menu tab for the classic one, Home first
     * with a profile tab and no Menu tab for the one between, else null.
     */
    @Nullable
    private static String form(List<?> shown) {
        if (indexOf(shown, FacebookTabs.VIDEO_CLASS) == 0) return FORM_REELS_FIRST;
        if (indexOf(shown, FacebookTabs.HOME_CLASS) != 0) return null;
        if (indexOf(shown, FacebookTabs.MENU_CLASS) >= 0) return FORM_CLASSIC;
        return indexOf(shown, FacebookTabs.PROFILE_CLASS) >= 0 ? FORM_PROFILE_FOR_MENU : null;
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
