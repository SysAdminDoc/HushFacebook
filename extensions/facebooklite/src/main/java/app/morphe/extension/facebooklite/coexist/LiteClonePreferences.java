/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.coexist;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebooklite.settings.LiteSettings;

/**
 * The move Clone install in Lite makes right before Lite opens its device ID file (#798). Lite
 * keeps its device ID, whether that ID reached Facebook and its early connection hints in a
 * preferences file it opens by Lite's own name, com.facebook.lite, while chat login and the rest of
 * Lite open the file named after the running app. In Lite those are one file. A copy patched before
 * this fix kept them apart, so chat login read no device ID and Messages never got past
 * "Preparing". The patch now opens that file under the copy's name, and the first time it does,
 * this copies each key the old file holds that the copy's file lacks, then notes in the extension's
 * own file that the move is done. The old file is left as it was.
 */
public final class LiteClonePreferences {
    private static final String TAG = "HushLiteClone";

    /** Lite's package, and the name Lite opens its device ID file by. */
    static final String LITE = "com.facebook.lite";

    /** Set in {@link LiteSettings#FILE} once the old file's keys were looked at, so it happens once. */
    static final String MOVED_KEY = "hushfacebook_lite_clone_preferences_moved";

    /** Whether this process has looked already, so every later open costs one read of this field. */
    private static volatile boolean looked;

    private LiteClonePreferences() {
    }

    /**
     * Called right before Lite opens its device ID file, with the context Lite opens it from, which
     * at the first call is the one Lite's application is attaching. Does nothing in Lite itself or
     * once the move is done, and never throws.
     */
    public static void moveOnce(Context context) {
        if (looked || context == null) return;
        synchronized (LiteClonePreferences.class) {
            if (looked) return;
            looked = true;
            try {
                String own = context.getPackageName();
                if (own == null || LITE.equals(own)) return;
                SharedPreferences marks = context.getSharedPreferences(LiteSettings.FILE, Context.MODE_PRIVATE);
                if (marks.getBoolean(MOVED_KEY, false)) return;
                Map<String, ?> old = context.getSharedPreferences(LITE, Context.MODE_PRIVATE).getAll();
                int moved = copyMissing(old, context.getSharedPreferences(own, Context.MODE_PRIVATE));
                // A failed write is tried again at the next start, since nothing marks it done.
                if (moved < 0) return;
                marks.edit().putBoolean(MOVED_KEY, true).commit();
                if (moved > 0) Log.i(TAG, "Moved " + moved + " of Lite's device settings into " + own);
            } catch (RuntimeException failure) {
                Log.w(TAG, "Lite's device settings didn't move (" + failure.getClass().getSimpleName() + ")");
            }
        }
    }

    /**
     * Copies each entry of [from] that [to] doesn't hold, at once and to disk before it answers.
     * Answers how many it copied, or -1 when the write failed. Android keeps a failed write's
     * values in memory, which is what Lite should read here anyway.
     */
    @SuppressWarnings("unchecked")
    static int copyMissing(Map<String, ?> from, SharedPreferences to) {
        SharedPreferences.Editor editor = to.edit();
        int copied = 0;
        for (Map.Entry<String, ?> entry : from.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null || to.contains(key)) continue;
            if (value instanceof String) {
                editor.putString(key, (String) value);
            } else if (value instanceof Boolean) {
                editor.putBoolean(key, (Boolean) value);
            } else if (value instanceof Integer) {
                editor.putInt(key, (Integer) value);
            } else if (value instanceof Long) {
                editor.putLong(key, (Long) value);
            } else if (value instanceof Float) {
                editor.putFloat(key, (Float) value);
            } else if (value instanceof Set) {
                editor.putStringSet(key, (Set<String>) value);
            } else {
                continue;
            }
            copied++;
        }
        if (copied == 0) return 0;
        return editor.commit() ? copied : -1;
    }

    /** For JVM tests: forget that this process looked. */
    static void forgetForTests() {
        looked = false;
    }
}
