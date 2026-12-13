/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * What the Upload photos in HD patch asks as a photo's upload settings are made (#725).
 *
 * <p>Before a photo goes up, Facebook's resizer re-encodes it with settings one builder makes. With
 * the builder's HD flag set, the photo may keep up to 6144 pixels on its longest side at the HD
 * quality, Facebook's own HD upload; without it the side stops at 2048. The feed sets the flag only
 * when Facebook marks the photo HD. While the switch is on, a photo the feed uploads (the builder's
 * PRIMARY mode) takes the HD path. A Story's photo comes with the DISABLED mode and keeps Facebook's
 * choice, and so does any mode this doesn't know.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook's own flag goes on.
 */
public final class PhotoUpload {
    /** The builder's mode for a photo the feed uploads, by the enum constant's name. */
    static final String FEED_MODE = "PRIMARY";

    /** Counted each time a photo goes up through the HD path that Facebook's flag left off. */
    static final String RAISED = "photo upload set to HD";

    private static volatile boolean logged;

    private PhotoUpload() {
    }

    /**
     * Injection point, first thing in the builder of a photo's upload settings: whether to take the
     * HD path. [hd] is Facebook's own flag, non-zero for yes. Never throws.
     */
    public static boolean hd(@Nullable Object mode, float scale, int width, int height, int hd) {
        boolean facebooks = hd != 0;
        try {
            HookStatus.invoked(FamilyNames.PHOTO_UPLOAD_HD);
            HookStatus.bound(FamilyNames.PHOTO_UPLOAD_HD, "photo upload");
            if (facebooks) return true;
            if (!Utils.settingsReady() || !Settings.UPLOAD_PHOTOS_IN_HD.get()) return false;
            if (!(mode instanceof Enum) || !FEED_MODE.equals(((Enum<?>) mode).name())) return false;
            HookStatus.counted(FamilyNames.PHOTO_UPLOAD_HD, RAISED);
            if (!logged) {
                logged = true;
                Logger.printInfo(() -> "Upload photos in HD: a " + width + "x" + height
                        + " photo goes up through the HD path");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PHOTO_UPLOAD_HD, "photo upload size", failure);
            return facebooks;
        }
    }
}
