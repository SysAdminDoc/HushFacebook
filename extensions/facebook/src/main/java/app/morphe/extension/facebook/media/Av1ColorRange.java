/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * The cause of pale AV1 videos and the one stored value that fixes it follow taqee's pull
 * request 785 and his measurements in issue 784 (#784, #785).
 */
package app.morphe.extension.facebook.media;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Give AV1 videos their color range (#784). Facebook's AV1 decoder (dav1d) renders an ordinary SDR
 * video's frames into the player's surface and labels the buffer BT.709 limited range, unless its
 * settings object says to skip that label ({@code skipSetDataSpaceForSDR}, set from the server
 * flag {@code dav1d_skip_set_data_space_for_sdr}). Unlabeled, Android takes the buffer as full
 * range, and on the phone that reported it (Samsung, Android 17, 589) SurfaceFlinger showed the
 * video layer with dataspace 0x08810000 instead of 0x10810000: pale, the same look as #308, while
 * the layer stayed on the display hardware.
 *
 * <p>The patch hands the constructor's value of that field to {@link #skip} right before it's
 * stored. While the switch is on the answer is false, so the decoder labels every SDR frame and the
 * video keeps its own layer (no GPU composition, unlike Fix washed-out video colors). Off, paused,
 * before the settings are ready, or on any failure here, the stored value is Facebook's own. The
 * object is built once per player and cloned with its fields, so a change shows from the next
 * video's player.
 */
public final class Av1ColorRange {
    /** Counted under the patch's name for each AV1 player whose skip was turned off. */
    static final String LABELED = "AV1 video given its color range";

    private static final String FAMILY = FamilyNames.HDR_BRIGHTNESS;

    private static volatile boolean logged;

    private Av1ColorRange() {
    }

    /**
     * Injection point, right before the AV1 decoder settings' constructor stores {@code
     * skipSetDataSpaceForSDR}: false while the switch is on, [facebook] otherwise.
     */
    public static boolean skip(boolean facebook) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "av1ColorRange");
            if (!Utils.settingsReady() || !Settings.AV1_COLOR_RANGE.get()) return facebook;
            if (facebook) {
                HookStatus.counted(FAMILY, LABELED);
                if (!logged) {
                    logged = true;
                    Logger.printDebug(() -> "Fix pale AV1 videos: the AV1 decoder labels SDR frames with their color range");
                }
            }
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "av1ColorRange", failure);
            return facebook;
        }
    }
}
