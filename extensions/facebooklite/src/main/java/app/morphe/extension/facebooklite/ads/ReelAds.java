/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.ads;

import android.util.Log;

import java.util.HashSet;
import java.util.Set;

/**
 * Counts the reels Lite marks as ads, and changes nothing. Lite's Reels screen comes finished from
 * the server, and the one thing in Lite that names a reel ad is an action the server's screen asks
 * for, "ads.ReportReelsClientVpvScrollPosition", which looks up where the reel sits on the screen for
 * Facebook's ad figures. Whether the server asks for it on every sponsored reel, and on no other,
 * only an account that gets ads can show. The settings page gives the count, so one person comparing
 * it with the sponsored reels they saw settles that.
 */
public final class ReelAds {
    private static final String TAG = "morphe: ReelAds";

    /** Where the action's arguments hold the ad's key, after the reel's component. */
    private static final int KEY = 1;

    /** Past this many the count stops, so a long day of Reels holds no more than this. */
    static final int MOST = 1000;

    /** The keys counted since Lite opened. They stay here: neither the log nor the page shows one. */
    private static final Set<String> keys = new HashSet<>();

    private ReelAds() {
    }

    /**
     * Called first thing in the action, before Lite asks whether this account reports ads at all. The
     * action can come more than once for a reel, so each key counts once.
     */
    public static void reported(Object[] arguments) {
        if (arguments == null || arguments.length <= KEY || !(arguments[KEY] instanceof String)) return;
        String key = (String) arguments[KEY];
        int count;
        synchronized (keys) {
            if (key.isEmpty() || keys.size() >= MOST || !keys.add(key)) return;
            count = keys.size();
        }
        Log.i(TAG, "Lite marked a reel as an ad, " + count + " since it opened");
    }

    /** How many reels Lite marked as ads since it opened. */
    public static int count() {
        synchronized (keys) {
            return keys.size();
        }
    }

    /** For JVM tests: as in a Lite that just opened. */
    public static void startOverForTests() {
        synchronized (keys) {
            keys.clear();
        }
    }
}
