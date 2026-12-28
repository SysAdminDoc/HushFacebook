/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.content.res.Resources;
import android.util.DisplayMetrics;

/** Asks {@link ReelFill} about a reel the way Facebook's sizing would, on whatever screen the test has. */
public final class ReelFillForTests {
    private ReelFillForTests() {
    }

    /**
     * Hands the hook a container the size of the screen in fit mode, holding a video a tenth wider
     * than the screen's shape. True when the hook asked for fill, which is the switch changing what
     * Facebook would have done.
     */
    public static boolean fillsAFullScreenReel() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double box = (double) screen.widthPixels / screen.heightPixels;
        return ReelFill.sizeMode(box * 1.1, screen.widthPixels, screen.heightPixels, ReelFill.FIT, 0) == ReelFill.FILL;
    }

    /**
     * Hands the hook a container the size of the screen in fit mode, holding a video a tenth narrower
     * than the screen's shape, then asks where Facebook's top placement puts it (#654). True when the
     * answer moved it, which is the switch changing what Facebook would have done.
     */
    public static boolean centersATallFilledReel() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double box = (double) screen.widthPixels / screen.heightPixels;
        ReelFill.sizeMode(box / 1.1, screen.widthPixels, screen.heightPixels, ReelFill.FIT, 0);
        return ReelFill.places(TOP) != TOP;
    }

    /**
     * Hands the hook a container the size of the screen in fit mode, holding a video a tenth wider
     * than the screen's shape, then asks where Facebook's top placement puts it (#793). True when
     * the answer moved it, which is Run Reels behind the tab bar changing what Facebook would have
     * done. Only a reel left fitted moves, so the caller turns Fill the screen with reels off first.
     */
    public static boolean setsAFittedReelOnTheBottomEdge() {
        DisplayMetrics screen = Resources.getSystem().getDisplayMetrics();
        double box = (double) screen.widthPixels / screen.heightPixels;
        ReelFill.sizeMode(box * 1.1, screen.widthPixels, screen.heightPixels, ReelFill.FIT, 0);
        return ReelFill.places(TOP) != TOP;
    }

    /** Facebook's placement that keeps a video against the top of its container. */
    private static final int TOP = 7;
}
