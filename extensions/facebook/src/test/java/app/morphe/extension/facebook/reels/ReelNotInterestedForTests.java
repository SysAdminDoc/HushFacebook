/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import java.util.function.Consumer;

/** Stands in for a build whose Not interested the patch filled in, for tests outside this package. */
public final class ReelNotInterestedForTests {
    private ReelNotInterestedForTests() {
    }

    /** As a build with Facebook's Not interested, which [marks] is told of: the session, the scoped context and the reel. */
    public static void fill(Consumer<Object[]> marks) {
        ReelNotInterested.markForTests = marks;
        ReelNotInterested.filledForTests = true;
    }

    public static void reset() {
        ReelNotInterested.filledForTests = false;
        ReelNotInterested.markForTests = null;
    }
}
