/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Gives the tab bar its height back after the picture-in-picture window (#750). Facebook pads the bar
 * up over the phone's navigation bar and makes it that much taller in one method, traced as
 * TabBarController.updateTabBarHeight (589 {@code LX/02Mj;->A0J}). It runs that as the screen's
 * configuration changes, and on the way back from the window the change comes before the window's
 * insets hold the navigation bar again. So the bar came back 158 high in place of 200, 42 px low on
 * the gesture bar, until another tab was opened (S22, 590, 2026-12-21).
 *
 * <p>Once that method ran in the window, it's run once more after the window closed, as soon as the
 * insets hold more at the bottom than it last read. Paused, or when Facebook got it right by itself,
 * nothing is run.
 */
public final class BarAfterWindow {
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;
    static final String HOOK = "tab bar height after the window";
    /** Counted each time the bar got its height back after the window. */
    static final String FITTED = "Tab bar given its height back after the floating window";
    /** How long after the window closed the insets may take to come back, in ms. */
    static final long WAIT_MS = 3000;

    /** Runs Facebook's own height update again. Tests stand in for it. */
    static Consumer<Object> fits = BarAfterWindow::sizeAgain;
    /** The main screen's frames, from the first height update in the window until a while after it closed. */
    private static Watch watch;

    private BarAfterWindow() {
    }

    /** The patch fills this in with Facebook's tab bar height update on [controller]. */
    public static void sizeAgain(Object controller) {
    }

    /** The hook at the top of Facebook's tab bar height update, [controller] the bar's. Never throws. */
    public static void sized(Object controller) {
        try {
            if (controller == null || !Utils.settingsReady() || Setting.isPaused()) return;
            Activity screen = TabBarScrollAway.mainScreen.get();
            Window window = screen == null ? null : screen.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            if (decor == null) return;
            Watch watching = watch;
            if (watching == null || watching.decor.get() != decor) {
                if (!TabBarScrollAway.inWindow()) return;
                if (watching != null) watching.stop();
                HookStatus.bound(FAMILY, HOOK);
                watch = watching = new Watch(decor);
                decor.getViewTreeObserver().addOnGlobalLayoutListener(watching);
            }
            watching.controller = new WeakReference<>(controller);
            watching.strip = RoundedTabBar.navigationInset(decor);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    private static final class Watch implements ViewTreeObserver.OnGlobalLayoutListener {
        final WeakReference<View> decor;
        WeakReference<Object> controller = new WeakReference<>(null);
        /** The navigation bar's height in the insets as Facebook last worked the bar's height out. */
        int strip;
        private long closedAt = -1;

        Watch(View decor) {
            this.decor = new WeakReference<>(decor);
        }

        @Override
        public void onGlobalLayout() {
            try {
                View window = decor.get();
                Object bar = controller.get();
                if (window == null || bar == null || Setting.isPaused()) {
                    stop();
                    return;
                }
                if (TabBarScrollAway.inWindow()) {
                    closedAt = -1;
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (closedAt < 0) closedAt = now;
                int read = strip;
                int covers = RoundedTabBar.navigationInset(window);
                if (covers > read) {
                    stop();
                    fits.accept(bar);
                    HookStatus.counted(FAMILY, FITTED);
                    Logger.printDebug(() -> "Tab bar: sized for a navigation bar of " + read
                            + " on the way back from the window, sized again for " + covers);
                } else if (now - closedAt > WAIT_MS) {
                    stop();
                }
            } catch (Throwable failure) {
                stop();
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }

        void stop() {
            if (watch == this) watch = null;
            View window = decor.get();
            if (window != null) window.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        }
    }
}
