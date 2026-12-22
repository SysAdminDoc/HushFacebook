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
 * The order a group's posts open in (D#763).
 *
 * <p>Facebook can remember the order you pick in a group's sort menu, one per group, behind a flag
 * of the account's. Everything that opens a group asks the flag first, and then that memory: the
 * request for its posts, the refresh, and the sort menu's own label. While the switch is on and an
 * order is chosen, the flag answers yes ({@link #remembers}) and a group with nothing remembered
 * gets the chosen order ({@link #orderFor}). A group where another order was picked keeps that one,
 * because Facebook now remembers it.
 *
 * <p>A group whose menu doesn't offer the chosen order is Facebook's to answer: its page drops a
 * remembered order its menu doesn't list, and shows the order its server used.
 *
 * <p>It fails open: with the switch off, Hushfacebook paused, the settings not ready yet,
 * Facebook's order chosen, or a failure in here, both answers are Facebook's own.
 */
public final class DefaultGroupOrder {
    private static final String FAMILY = FamilyNames.DEFAULT_GROUP_ORDER;

    /** Counted each time a group with nothing remembered was given the chosen order. */
    static final String GIVEN = "Group given the chosen order";

    /** Counted each time a group had an order of its own, which stayed. */
    static final String KEPT = "Group kept its own order";

    private DefaultGroupOrder() {
    }

    /** The order to open groups in, or null for Facebook's own choice. A pause answers the switch off. */
    @Nullable
    private static GroupOrder chosen() {
        if (!Utils.settingsReady() || !Settings.DEFAULT_GROUP_ORDER.get()) return null;
        GroupOrder order = Settings.GROUP_ORDER.get();
        return order == null || order.token == null ? null : order;
    }

    /**
     * Injection point, first in Facebook's flag for remembering a group's order. True answers the
     * flag yes, and false leaves it to Facebook. Never throws.
     */
    public static boolean remembers() {
        try {
            HookStatus.invoked(FAMILY);
            return chosen() != null;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "remember a group's order", failure);
            return false;
        }
    }

    /**
     * Injection point, at each answer of Facebook's memory of a group's order. {@code remembered}
     * is that answer, null when the group has none. Returns the name of the order to answer
     * instead, or null to keep Facebook's answer. Never throws.
     */
    @Nullable
    public static String orderFor(@Nullable Object remembered) {
        try {
            GroupOrder order = chosen();
            if (order == null) return null;
            HookStatus.bound(FAMILY, "a group's order");
            HookStatus.counted(FAMILY, remembered == null ? GIVEN : KEPT);
            if (remembered != null) return null;
            Logger.printDebug(() -> "Default group order: opened a group in " + order.fileValue);
            return order.token;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "a group's order", failure);
            return null;
        }
    }
}
