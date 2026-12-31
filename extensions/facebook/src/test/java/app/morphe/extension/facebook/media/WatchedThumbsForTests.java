/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;
import java.util.Collections;

/** Recently watched's pictures for tests outside this package (#742). */
public final class WatchedThumbsForTests {
    private WatchedThumbsForTests() {
    }

    /** Keeps [frame] as [kind] [id]'s picture, as a counted watch does. */
    public static boolean keep(Context context, String kind, String id, Bitmap frame) {
        return WatchedThumbs.keep(context, "", kind, id, frame);
    }

    /** How many pictures the folder holds. */
    public static int count(Context context) {
        File[] files = WatchedThumbs.folder(context, "").listFiles();
        return files == null ? 0 : files.length;
    }

    /** Deletes every picture. */
    public static void deleteAll(Context context) {
        WatchedThumbs.keepOnly(context, "", Collections.emptyList());
    }
}
