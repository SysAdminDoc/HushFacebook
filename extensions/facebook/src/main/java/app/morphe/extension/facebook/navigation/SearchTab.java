/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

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
 *
 * <p>Facebook puts the cursor in the tab's search box with the keyboard up only as the search
 * screen's suggestions are made, so the keyboard came up the first time the tab opened and never
 * after (#721). The search screen hands itself here each time the tab opens ({@link #entered}) and
 * leaves ({@link #exited}), and the cursor goes in the search box on every entry. With Keyboard on a
 * second tap on, the tab's screen is made with Facebook's own hide_keyboard extra ({@link #tabIntent})
 * and the keyboard waits for a tap on the tab while it's open ({@link #tapped}). Classic search icon
 * gives the tab the top bar's plain magnifying glass in place of Facebook's newer one ({@link #icon}),
 * which shows after a restart. Off, paused or failing, each of these leaves Facebook's way.
 */
public final class SearchTab {
    /** Counted under the patch's name each time a read of the flag is answered yes. */
    static final String TURNED_ON = "Search tab flag answered yes";

    /** Counted each time the cursor goes in the tab's search box with the keyboard up. */
    static final String KEYBOARD_RAISED = "Search tab keyboard raised";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;
    private static final String KEYBOARD_HOOK = "Search tab keyboard";
    private static final String ICON_HOOK = "Classic search icon";

    /** Facebook's extra that keeps the search screen from raising the keyboard as it's made. */
    static final String HIDE_KEYBOARD = "hide_keyboard";

    /** The top bar's search icon, a name of the same enum as the tab's. */
    static final String CLASSIC_ICON = "MAGNIFYING_GLASS";

    /** How many times, {@link #LOOK_EVERY} ms apart, the search box is looked for while the screen lays out. */
    static final int LOOKS = 10;
    static final long LOOK_EVERY = 50;

    /** The search screen while the Search tab is open. */
    private static volatile WeakReference<Object> open = new WeakReference<>(null);

    /** Bumped as the tab opens or leaves, so a look for the search box that's still waiting stops. */
    private static volatile int entry;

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

    private static boolean on() {
        return Utils.settingsReady() && Settings.SEARCH_TAB.get();
    }

    /**
     * Injection point, before SearchTab returns the intent the tab's screen is made from. With
     * Keyboard on a second tap on, puts Facebook's own hide_keyboard extra in it. Never throws.
     */
    public static void tabIntent(@Nullable Intent intent) {
        try {
            HookStatus.invoked(FAMILY);
            if (intent == null || !on() || !Settings.SEARCH_TAB_KEYBOARD_ON_TAP.get()) return;
            HookStatus.bound(FAMILY, KEYBOARD_HOOK);
            intent.putExtra(HIDE_KEYBOARD, true);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, KEYBOARD_HOOK, failure);
        }
    }

    /**
     * Injection point, first in the search screen's onTabEntered, each time the Search tab opens.
     * Puts the cursor in its search box with the keyboard up, unless Keyboard on a second tap is on.
     * Never throws.
     */
    public static void entered(@Nullable Object screen) {
        try {
            HookStatus.invoked(FAMILY);
            entry++;
            open = new WeakReference<>(screen);
            if (screen == null || !on()) return;
            HookStatus.bound(FAMILY, KEYBOARD_HOOK);
            if (!Settings.SEARCH_TAB_KEYBOARD_ON_TAP.get()) raiseKeyboard(screen);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, KEYBOARD_HOOK, failure);
        }
    }

    /** Injection point, first in the search screen's onTabDidExit, as the Search tab leaves. Never throws. */
    public static void exited(@Nullable Object screen) {
        try {
            entry++;
            open = new WeakReference<>(null);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, KEYBOARD_HOOK, failure);
        }
    }

    /**
     * Injection point, first in the tab bar's tap handler, with the tab tapped. A tap on the Search
     * tab while it's open puts the cursor in its search box, with Keyboard on a second tap on.
     * Never throws.
     */
    public static void tapped(@Nullable Object tab) {
        try {
            if (tab == null || !FacebookTabs.SEARCH_CLASS.equals(tab.getClass().getName())) return;
            HookStatus.invoked(FAMILY);
            if (!on() || !Settings.SEARCH_TAB_KEYBOARD_ON_TAP.get()) return;
            Object screen = open.get();
            if (screen == null) return;
            HookStatus.bound(FAMILY, KEYBOARD_HOOK);
            raiseKeyboard(screen);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, KEYBOARD_HOOK, failure);
        }
    }

    /**
     * Injection point, right after TabTag's icon getter reads the Search tab's icon, with that icon,
     * a constant of Facebook's icon enum. The getter returns the answer: the same enum's
     * {@link #CLASSIC_ICON} with Classic search icon on, Facebook's icon otherwise. Never throws.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    @Nullable
    public static Object icon(@Nullable Object facebooks) {
        try {
            if (!(facebooks instanceof Enum)) return facebooks;
            HookStatus.invoked(FAMILY);
            if (!on() || !Settings.SEARCH_TAB_CLASSIC_ICON.get()) return facebooks;
            HookStatus.bound(FAMILY, ICON_HOOK);
            return Enum.valueOf((Class) ((Enum<?>) facebooks).getDeclaringClass(), CLASSIC_ICON);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, ICON_HOOK, failure);
            return facebooks;
        }
    }

    /** Puts the cursor in [screen]'s search box with the keyboard up, looking again while it lays out. */
    private static void raiseKeyboard(Object screen) {
        int asked = ++entry;
        look(new WeakReference<>(screen), asked, 0);
    }

    private static void look(WeakReference<Object> screen, int asked, int looked) {
        Utils.runOnMainThreadDelayed(() -> {
            try {
                Object shown = screen.get();
                if (shown == null || asked != entry || !on()) return;
                EditText box = searchBox(shown);
                if (box == null) {
                    if (looked + 1 < LOOKS) look(screen, asked, looked + 1);
                    return;
                }
                box.requestFocus();
                InputMethodManager keyboard = (InputMethodManager) box.getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
                if (keyboard == null) return;
                keyboard.showSoftInput(box, 0);
                HookStatus.counted(FAMILY, KEYBOARD_RAISED);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, KEYBOARD_HOOK, failure);
            }
        }, looked == 0 ? 0 : LOOK_EVERY);
    }

    /** The search box: the first shown text box in the screen's view, or else in the window it's in. */
    @Nullable
    private static EditText searchBox(Object screen) throws ReflectiveOperationException {
        Object view = screen.getClass().getMethod("getView").invoke(screen);
        if (!(view instanceof View) || !((View) view).isShown()) return null;
        EditText box = firstBox((View) view);
        return box != null ? box : firstBox(((View) view).getRootView());
    }

    @Nullable
    private static EditText firstBox(View view) {
        if (!view.isShown()) return null;
        if (view instanceof EditText) return view.isEnabled() ? (EditText) view : null;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            EditText box = firstBox(group.getChildAt(i));
            if (box != null) return box;
        }
        return null;
    }
}
