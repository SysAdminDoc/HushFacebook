/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import android.os.Build;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.shared.Utils;

/**
 * Whether the AMOLED black theme runs (#704): in the build, and its switch on. Off, every route
 * answers Facebook's colour in dark mode, route three's fields take back the greys Facebook wrote in
 * code ({@link AmoledTheme#load}), and the colour resources route two wrote over take Facebook's
 * colours back as Facebook starts ({@link AmoledResources#recolour}), so going back to Facebook's own
 * dark gray needs no new patch. Light mode's Light background color row works either way.
 *
 * <p>The switch is read once per start, the first time it's asked after the settings are ready:
 * resources and fields set at the start and routes asked later must agree, so a change waits for
 * the restart its row offers. Before the settings are ready it answers on without keeping the
 * answer, as the patch's resources and code are then. Unlike other switches it reads the saved
 * choice while Hushfacebook is paused, so the theme stays in then, as it did before it had a switch.
 */
public final class AmoledSwitch {

    private AmoledSwitch() {}

    /** A test's answer for whether the theme is in the build, in place of {@link SettingsStatus}'s. */
    @Nullable
    static volatile Boolean inBuildForTests;

    /** 0 until the switch is read, then 1 for on and 2 for off. */
    private static volatile int read;

    /** Whether the AMOLED patch is in this build. */
    public static boolean inBuild() {
        Boolean forced = inBuildForTests;
        return forced != null ? forced : SettingsStatus.amoledTheme();
    }

    /** Whether the theme is in the build and switched on. */
    public static boolean on() {
        return inBuild() && switchedOn();
    }

    /** Whether the theme is in the build and switched off, so dark mode goes back to Facebook's colours. */
    public static boolean off() {
        return inBuild() && !switchedOn();
    }

    /**
     * Whether the theme's switch is on, the build aside. Before Android 11 it's always on: the
     * resources can only go back through a resource loader, which came in Android 11, and routes off
     * over black resources would leave half a theme. Material You running keeps it on too, since it
     * recolours AMOLED's greys and the page hides the switch then.
     */
    public static boolean switchedOn() {
        int known = read;
        if (known != 0) return known == 1;
        if (!Utils.settingsReady()) return true;
        boolean on = Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                || MaterialYouSwitch.on()
                || Settings.AMOLED_BLACK.savedValue();
        read = on ? 1 : 2;
        return on;
    }

    /** Forgets the switch's answer and any build a test gave. */
    static void forgetForTests() {
        read = 0;
        inBuildForTests = null;
    }
}
