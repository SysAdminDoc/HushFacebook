/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

/** Lets tests outside the feed package start from an empty tally. */
public final class HiddenTallyForTests {
    private HiddenTallyForTests() {
    }

    public static void clear() {
        HiddenTally.clearForTests();
    }
}
