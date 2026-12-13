/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Giving an ad no height, rather than taking it out of the list the server updates by index,
 * follows the README of BlazeFTL's FaceBook-Lite-Morphe, which does it in Lite's props decoder.
 * This code and its hook, on the feed unit's own getHeight(), are Hushfacebook's.
 */
package app.morphe.extension.facebooklite.ads;

import android.util.Log;

/**
 * Facebook Lite's feed asks each feed unit for its height as it lays the feed out. The server marks
 * a unit's kind with a number in the unit's metadata, the same number Lite's own feed code parses
 * to pick a row type, and an ad carries the code of Lite's SPONSORED category. The patch reads both
 * from the APK it patches, so a later build that renumbers them keeps working.
 */
public final class HideSponsoredPosts {
    private static final String TAG = "morphe: HideSponsoredPosts";

    private static volatile boolean logged;

    private HideSponsoredPosts() {
    }

    /**
     * Called at the top of the feed unit's getHeight(). A true answer makes it 0, so the ad takes no
     * room in the feed.
     *
     * @param category  the unit's category, a number as text, or null for a unit the server didn't mark
     * @param sponsored the number Lite gives its SPONSORED category
     */
    public static boolean hide(String category, int sponsored) {
        if (category == null) return false;
        int code;
        try {
            // Lite parses it the same way before it picks the row type.
            code = Integer.parseInt(category);
        } catch (NumberFormatException notANumber) {
            return false;
        }
        if (code != sponsored) return false;
        if (!logged) {
            logged = true;
            Log.i(TAG, "Hiding sponsored feed units (category " + sponsored + ")");
        }
        return true;
    }
}
