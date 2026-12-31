/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;

/** A feed reel's viewer for the reels loading page hook, and the screen in front, for tests in any package. */
public final class FeedVideoAloneForTests {
    private FeedVideoAloneForTests() {
    }

    /** Records [screen] as the Facebook screen in front, as its being created or resumed does. Null for none. */
    public static void inFront(Activity screen) {
        FeedVideoAlone.inFront(screen);
    }

    /**
     * A reels viewer opened from the home feed reads that more reels are coming. True when the hook
     * said none are, which is the switch changing what Facebook would have done.
     */
    public static boolean dropsTheLoadingPage() {
        FeedVideoAlone.originForTests = params -> "newsfeed::feed_story";
        try {
            return !FeedVideoAlone.moreReelsComing(true, new Object());
        } finally {
            FeedVideoAlone.forgetForTests();
        }
    }
}
