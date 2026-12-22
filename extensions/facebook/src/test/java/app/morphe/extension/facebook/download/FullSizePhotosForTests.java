/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.net.Uri;

/** Open photos at full size from outside its package. */
public final class FullSizePhotosForTests {
    private FullSizePhotosForTests() {
    }

    /** Whether a photo you open loads the CDN's own copy now. */
    public static boolean opensAtFullSize() {
        Uri facebooks = Uri.parse("https://scontent.xx.fbcdn.net/v/p.jpg?stp=dst-jpg_tt6&cstp=mx1290x2796&ctp=s590x590&oh=1");
        return !facebooks.equals(FullSizePhotos.shown(facebooks, null));
    }
}
