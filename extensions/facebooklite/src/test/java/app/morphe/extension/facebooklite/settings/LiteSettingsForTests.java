/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import java.util.HashMap;
import java.util.Map;

/** Sets Lite's switches for a JVM test in another package, where Android's preferences are stubs. */
public final class LiteSettingsForTests {
    private LiteSettingsForTests() {
    }

    /** Every switch at its default except [toggle], which is set to [value]. */
    public static void set(LiteSettings.Toggle toggle, boolean value) {
        Map<String, Boolean> values = new HashMap<>();
        values.put(toggle.key, value);
        LiteSettings.useForTests(values);
    }

    /** Back to the preference file, which a JVM test never attaches, so every switch answers its default. */
    public static void reset() {
        LiteSettings.useForTests(null);
    }
}
