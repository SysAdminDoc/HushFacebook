/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.content.Intent;

import app.morphe.extension.shared.L10n;

/**
 * An optional launcher entry for your likes and reactions, and the Likes and reactions row the Menu
 * gets beside the Watch history one (#677). It opens Facebook's own Activity log route with the
 * Likes and reactions category, the page that otherwise sits several taps deep in Settings and
 * privacy. Opening it is the same request Facebook makes when you walk there yourself. Never evicts
 * another shortcut.
 */
public final class LikesShortcut {
    static final String ID = "hushfacebook_likes";

    /**
     * Facebook's Activity log route, filtered to its Likes and reactions category. 588 builds the
     * route as {@code activitylog?...&category_key=%s} and takes the key from the server, the same
     * key the web's Activity log uses for Likes and reactions.
     */
    static final String ROUTE = "fb://activitylog?category_key=LIKEDPOSTS";

    private static final RouteShortcut SHORTCUT = new RouteShortcut(ID, "Likes and reactions", ROUTE,
            Settings.LIKES_SHORTCUT, context -> L10n.t(context, "Likes and reactions"),
            () -> L10n.t("Likes and reactions isn't available in this build."), android.R.drawable.star_big_on);

    private LikesShortcut() { }

    static Intent intent(Context context) {
        return SHORTCUT.intent(context);
    }

    /** Whether the Likes and reactions row belongs in the Menu: the switch is on and this build opens the route. */
    public static boolean wanted(Context context) {
        return SHORTCUT.wanted(context);
    }

    /**
     * Opens your likes and reactions from [context], inside the current task when it's an activity.
     * False when this build has no such route of its own or Android refused to start it.
     */
    public static boolean open(Context context) {
        return SHORTCUT.open(context);
    }

    /** The toast for a row this build can't open. */
    public static String unavailable() {
        return SHORTCUT.unavailable();
    }

    static void refresh(Context context) {
        SHORTCUT.refresh(context);
    }

    /** Settings changes give immediate feedback; application starts quietly retry when needed. */
    static void changed(Context context) {
        SHORTCUT.changed(context);
    }

    static SavedShortcut.Result refreshNow(Context context) {
        return SHORTCUT.refreshNow(context);
    }
}
