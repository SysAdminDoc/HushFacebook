/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/**
 * The switches of Facebook Lite's Hushfacebook settings page, kept in Lite's own private
 * preferences. Every hook reads them as it runs, so a change takes effect on the next post or
 * video Lite lays out, with no repatching. Until Lite's first screen hands over its context, every
 * switch answers its default, which keeps a patch doing what it did before the switch existed.
 */
public final class LiteSettings {
    /** Lite's own preference file for these switches and the extension's marks, apart from Lite's files. */
    public static final String FILE = "hushfacebook_lite";

    /** One switch: its key in {@link #FILE}, the value it starts at, and its row on the page. */
    public enum Toggle {
        HIDE_SPONSORED("lite_hide_sponsored", true, "Hide sponsored posts",
                "Takes the ads out of Lite's news feed, with no gap left behind."),
        VIDEO_CONTROLS("lite_video_controls", true, "Video controls",
                "Double tap the left or right side of a video to skip back or ahead. Reels also get a seek bar."),
        LINKS_IN_BROWSER("lite_links_in_browser", true, "Open links in your browser",
                "Links to other websites open in your own browser instead of Lite's. Facebook's own pages stay in Lite.");

        public final String key;
        public final boolean defaultValue;
        public final String title;
        public final String summary;

        Toggle(String key, boolean defaultValue, String title, String summary) {
            this.key = key;
            this.defaultValue = defaultValue;
            this.title = title;
            this.summary = summary;
        }

        /** Whether this Lite carries the switch's patch, so the page lists only switches that do something. */
        public boolean patched() {
            if (allPatchedForTests) return true;
            if (this == HIDE_SPONSORED) return hideSponsoredPatched();
            if (this == VIDEO_CONTROLS) return videoControlsPatched();
            return linksPatched();
        }
    }

    private static volatile SharedPreferences preferences;
    /** Stands in for the preference file in a JVM test, where Android's is a stub. */
    private static volatile Map<String, Boolean> testValues;
    /** Stands in for every switch's patch in a JVM test, where no patch rewrote the checks below. */
    private static volatile boolean allPatchedForTests;

    private LiteSettings() {
    }

    // Each Lite patch rewrites its own method here to answer true.
    static boolean hideSponsoredPatched() {
        return false;
    }

    static boolean videoControlsPatched() {
        return false;
    }

    static boolean linksPatched() {
        return false;
    }

    /** Called from each hook that has a context, so a process Lite started elsewhere reads them too. */
    public static void attach(Context context) {
        if (preferences != null || context == null) return;
        Context app = context.getApplicationContext();
        preferences = (app != null ? app : context).getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean get(Toggle setting) {
        Map<String, Boolean> values = testValues;
        if (values != null) {
            Boolean value = values.get(setting.key);
            return value != null ? value : setting.defaultValue;
        }
        SharedPreferences store = preferences;
        if (store == null) return setting.defaultValue;
        try {
            return store.getBoolean(setting.key, setting.defaultValue);
        } catch (ClassCastException wrongType) {
            return setting.defaultValue;
        }
    }

    public static void set(Toggle setting, boolean value) {
        Map<String, Boolean> values = testValues;
        if (values != null) {
            values.put(setting.key, value);
            return;
        }
        SharedPreferences store = preferences;
        if (store == null) return;
        // A switch back at its default leaves the file, so a later default change reaches it.
        if (value == setting.defaultValue) {
            store.edit().remove(setting.key).apply();
        } else {
            store.edit().putBoolean(setting.key, value).apply();
        }
    }

    /** Whether Lite's first screen has handed over a context, so a change is kept. */
    public static boolean ready() {
        return testValues != null || preferences != null;
    }

    /** For JVM tests: a map in place of the preference file, or null to go back to it. */
    static void useForTests(Map<String, Boolean> values) {
        testValues = values;
    }

    static void patchAllForTests(boolean patched) {
        allPatchedForTests = patched;
    }
}
