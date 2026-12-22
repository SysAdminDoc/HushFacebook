/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Open photos at full size (#725). As a photo opens, Facebook's photo queries ask the server for a
 * copy that fits a box as wide as the screen and 2048 pixels tall, so a bigger photo shows and saves
 * no larger than that. While the switch is on they ask for one that fits {@link #SIDE} pixels each
 * way. The server still decides what it holds: a photo it only keeps smaller comes back as it was.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook's own box stays.
 */
public final class FullSizePhotos {
    /**
     * The longest side asked for. A decoded photo takes four bytes a pixel, and Android refuses to
     * draw one past 100 MB: a square photo this size is 64 MB, and the 6144 Facebook's HD upload
     * allows would be 144 MB.
     */
    static final int SIDE = 4096;

    /** Counted for each photo query that asks for the bigger copy. */
    static final String ASKED = "photos asked for at full size";

    private static final String FAMILY = FamilyNames.PHOTO_DOWNLOAD;

    private FullSizePhotos() {
    }

    /** Whether the photo queries ask {@link #side}. The patch answers false on a build where they don't. */
    public static boolean inBuild() {
        return true;
    }

    /**
     * Injection point, as Facebook hands on a photo query it built: the width and height to ask for
     * instead of its own, or null to leave them. Never throws.
     */
    @Nullable
    public static Integer side() {
        try {
            if (!Utils.settingsReady() || !Settings.FULL_SIZE_PHOTOS.get()) return null;
            HookStatus.bound(FAMILY, "photo size");
            HookStatus.counted(FAMILY, ASKED);
            return SIDE;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "photo size", failure);
            return null;
        }
    }
}
