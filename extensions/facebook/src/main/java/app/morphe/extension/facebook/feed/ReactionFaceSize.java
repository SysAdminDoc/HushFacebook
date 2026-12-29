/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Reaction face size (#721): the faces of every reaction preview, under posts, at the top of a
 * post's comments and on comments, at a share of Facebook's size. Facebook works out one pixel size
 * for each preview's faces, sets every face to it and answers it as the preview's height, so the
 * patch hands that size here as soon as it's worked out and Facebook lays the preview out from the
 * answer.
 */
public final class ReactionFaceSize {
    /** Facebook's own size, what a blank row means. */
    public static final int DEFAULT_PERCENT = 100;
    public static final int MIN_PERCENT = 50;
    public static final int MAX_PERCENT = 200;

    /** What the patch counts for each preview it sized. */
    static final String SIZED = "reaction previews sized";

    private static final String FAMILY = FamilyNames.POST_PROMPTS;

    private ReactionFaceSize() {
    }

    /** The share of Facebook's size [saved], the digits typed in the row, picks, kept in range. */
    public static int percentOf(@Nullable String saved) {
        return TranslucentBars.percent(saved, MIN_PERCENT, MAX_PERCENT, DEFAULT_PERCENT);
    }

    /** [pixels] at [percent] of its size, never under one pixel. */
    static int scaled(int pixels, int percent) {
        if (pixels <= 0 || percent == DEFAULT_PERCENT) return pixels;
        return Math.max(1, Math.round(pixels * percent / 100f));
    }

    /**
     * Injection point, in both reaction drawables right after Facebook works out their faces' size
     * in pixels: [pixels] at Reaction face size. Facebook's own size while the row is blank, while
     * Hush is paused and before the settings are ready. Never throws.
     */
    public static int pixels(int pixels) {
        try {
            HookStatus.invoked(FAMILY);
            if (pixels <= 0 || !Utils.settingsReady()) return pixels;
            int percent = percentOf(Settings.REACTION_FACE_SIZE.get());
            if (percent == DEFAULT_PERCENT) return pixels;
            HookStatus.bound(FAMILY, "reaction face size");
            HookStatus.counted(FAMILY, SIZED);
            return scaled(pixels, percent);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reaction face size", failure);
            return pixels;
        }
    }
}
