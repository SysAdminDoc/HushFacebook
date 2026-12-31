/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.tabs;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebooklite.settings.LiteSettings;

/**
 * Facebook's server draws Lite's tab bar, and Lite hands it two things from the phone: the list of
 * tabs, one JSON object each, and how many new things each tab has. Both go through one method of
 * Lite's (HarrisonDataModule), which the patch hooks, so a tab left out here isn't drawn and an
 * empty count map draws no count. Taps name a tab by its surface id, never by its place, so the
 * tabs that stay keep working. On an account whose bar comes from the server ready made, Lite never
 * runs that method and neither switch does anything, which the settings page says.
 */
public final class LiteTabs {
    private static final String TAG = "morphe: LiteTabs";

    /** Set in {@link LiteSettings#FILE} once Lite built its tab bar from the list on this phone. */
    static final String BUILT_KEY = "hushfacebook_lite_tabs_built";

    private static final String SURFACE_ID = "surfaceId";

    private static volatile boolean logged;
    private static volatile boolean marked;

    private LiteTabs() {
    }

    /** The surface id of the Reels tab, which the patch reads from Lite's own link to it. */
    static String reelsTab() {
        return "";
    }

    /**
     * Called with the tab list as Lite reads it, before it's parsed. Lite keeps what it parsed for as
     * long as the list has the same text in it, so a changed list is parsed again.
     */
    public static String[] shown(String[] tabs) {
        return shown(tabs, reelsTab());
    }

    static String[] shown(String[] tabs, String reels) {
        if (tabs == null || tabs.length == 0) return tabs;
        try {
            if (!marked) marked = LiteSettings.mark(BUILT_KEY);
            boolean hide = LiteSettings.get(LiteSettings.Toggle.HIDE_REELS_TAB);
            if (!hide && logged) return tabs;
            List<String> kept = new ArrayList<>(tabs.length);
            for (String tab : tabs) {
                if (!String.valueOf(new JSONObject(tab).getLong(SURFACE_ID)).equals(reels)) kept.add(tab);
            }
            if (!logged) {
                logged = true;
                Log.i(TAG, "Lite builds its tab bar on this phone: " + tabs.length + " tabs, "
                        + (tabs.length - kept.size()) + " of them Reels");
            }
            // A bar with nothing on it would leave no way around Lite.
            return hide && !kept.isEmpty() ? kept.toArray(new String[0]) : tabs;
        } catch (JSONException | RuntimeException unreadable) {
            // Lite reads the same text next and has its own answer to a list it can't parse.
            Log.w(TAG, "The tab list wasn't read (" + unreadable.getClass().getSimpleName() + ")");
            return tabs;
        }
    }

    /**
     * Called with the new things on each tab, a surface id to a number. Lite starts with an empty map
     * and draws no count until the server sends one, so that's what the switch hands on. The map Lite
     * keeps isn't touched, so the counts are back as soon as the switch is off.
     */
    public static Map<?, ?> badges(Map<?, ?> counts) {
        return LiteSettings.get(LiteSettings.Toggle.HIDE_TAB_BADGES) ? new HashMap<>() : counts;
    }

    /** Whether Lite has built its tab bar from the list on this phone, now or in an earlier run. */
    public static boolean built() {
        return marked || LiteSettings.marked(BUILT_KEY);
    }

    /** For JVM tests: as in a Lite that just started. */
    static void startOverForTests() {
        logged = false;
        marked = false;
    }
}
