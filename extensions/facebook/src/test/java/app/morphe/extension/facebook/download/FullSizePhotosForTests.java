/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

/** Open photos at full size from outside its package. */
public final class FullSizePhotosForTests {
    private FullSizePhotosForTests() {
    }

    /** Whether a photo query asks for the bigger copy now. */
    public static boolean asksForMore() {
        return FullSizePhotos.side() != null;
    }
}
