/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import app.morphe.extension.facebook.settings.Settings;

/** Default group order's probe for the settings tests, which live in another package. */
public final class DefaultGroupOrderForTests {
    private DefaultGroupOrderForTests() {
    }

    /** Whether a group with nothing remembered is given an order, once one is chosen. */
    public static boolean opensAGroupInTheChosenOrder() {
        Settings.GROUP_ORDER.save(GroupOrder.NEW_POSTS);
        try {
            return DefaultGroupOrder.remembers() && DefaultGroupOrder.orderFor(null) != null;
        } finally {
            Settings.GROUP_ORDER.resetToDefault();
        }
    }
}
