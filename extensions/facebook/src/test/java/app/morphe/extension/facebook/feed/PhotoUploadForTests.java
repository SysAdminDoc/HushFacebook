/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

/** Upload photos in HD from outside its package: the builder's modes, by Facebook's constant names. */
public final class PhotoUploadForTests {
    /** A stand-in for Facebook's upload mode enum. */
    public enum Mode { DISABLED, PRIMARY, SECONDARY }

    private PhotoUploadForTests() {
    }

    /** Whether a 4000x3000 feed photo Facebook left off the HD path takes it now. */
    public static boolean raisesAFeedPhoto() {
        return PhotoUpload.hd(Mode.PRIMARY, 1f, 4000, 3000, 0);
    }
}
