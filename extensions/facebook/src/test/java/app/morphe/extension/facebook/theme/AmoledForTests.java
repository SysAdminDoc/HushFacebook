/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import app.morphe.extension.facebook.settings.Settings;

/** The AMOLED theme's Background colour and its switch, set from tests in other packages. */
public final class AmoledForTests {
    private AmoledForTests() {
    }

    /** Puts {@code colour} in use with the lightest step the row gives it, as {@link AmoledTheme#load} does. */
    public static void useBackground(int colour) {
        AmoledTheme.use(colour, AmoledBackground.lightestStep(colour));
    }

    /** Puts the Light background color row's {@code colour} in use, as {@link AmoledTheme#load} does. */
    public static void useLightBackground(int colour) {
        AmoledTheme.useLight(colour);
    }

    /** Saves the theme's switch as {@code on} with the theme in the build, read afresh as a new start reads it (#704). */
    public static void switchTo(boolean on) {
        Settings.AMOLED_BLACK.save(on);
        AmoledSwitch.forgetForTests();
        AmoledSwitch.inBuildForTests = true;
    }

    /** Back to the black the patch fills in, no Light background color, and the switch as it starts. */
    public static void reset() {
        AmoledTheme.useBackground(0xFF000000);
        AmoledTheme.useLight(0);
        Settings.AMOLED_BLACK.resetToDefault();
        AmoledSwitch.forgetForTests();
    }
}
