/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Buttons under a post that show their words without their icons (#778). When the icons and the
 * words of the row's buttons don't fit together, Facebook's classic row tries the words alone
 * before the icons alone, so a narrow phone with five buttons gets a row of words. While the switch
 * is on, the row skips the words-only try and keeps its icons. {@code Icons only on post buttons}
 * goes further: both of Facebook's rows show icons without words, whatever fits.
 */
public final class PostButtonIcons {
    private PostButtonIcons() {}

    /** The diagnostic counter for each row that kept its icons instead of its words. */
    static final String ICONS_KEPT = "row kept its icons instead of its words";

    /** The diagnostic counter for each row that showed icons alone because the switch asks for it. */
    static final String ICONS_ALONE = "row showed icons only";

    /**
     * Injection point, where the classic row starts picking its layout: true sends it straight to
     * the icons-only one. {@link PostSaveButton#labelCandidates} asks the same for the row with
     * counts in its buttons. False with the switch off, before the settings are ready, while the
     * patch is paused, and on any failure.
     */
    public static boolean iconsOnly() {
        try {
            HookStatus.invoked(FamilyNames.POST_ACTION_BUTTONS);
            HookStatus.bound(FamilyNames.POST_ACTION_BUTTONS, "button icons");
            if (!Utils.settingsReady() || !Settings.POST_BUTTON_ICONS_ONLY.get()) return false;
            HookStatus.counted(FamilyNames.POST_ACTION_BUTTONS, ICONS_ALONE);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "button icons", failure);
            return false;
        }
    }

    /**
     * Injection point, where the row compares the width of its buttons' words, alone, with the room
     * it has: the width it compares. While the switch is on, a width that would fit comes back as
     * the room, so the row goes on to its icons. Otherwise, before the settings are ready, while the
     * patch is paused, or on any failure, {@code width} comes back unchanged.
     */
    public static int wordsWidth(int width, int room) {
        try {
            HookStatus.invoked(FamilyNames.POST_ACTION_BUTTONS);
            HookStatus.bound(FamilyNames.POST_ACTION_BUTTONS, "button icons");
            if (width >= room || !Utils.settingsReady() || !Settings.POST_BUTTON_ICONS.get()) return width;
            HookStatus.counted(FamilyNames.POST_ACTION_BUTTONS, ICONS_KEPT);
            return room;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.POST_ACTION_BUTTONS, "button icons", failure);
            return width;
        }
    }
}
