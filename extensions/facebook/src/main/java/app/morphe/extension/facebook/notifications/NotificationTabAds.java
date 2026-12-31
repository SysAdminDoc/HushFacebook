/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.notifications;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The ads in the Notifications tab's own list, for Hide sponsored posts (#163).
 *
 * <p>The patch asks {@link #hide} first in the factory that turns each row Facebook sent into what
 * the tab draws. A yes answers null, which is what the factory answers for a kind of row it doesn't
 * know, and the tab goes on to the next one. The list behind the unread count and the next page's
 * request is built apart from this one and keeps every row.
 *
 * <p>A row is an ad when it carries the token Facebook logs an ad's views under, its
 * {@code ad_tracking_token}. A row without one always stays, and nothing else about a row is judged:
 * not its text, not who it's from, not its kind.
 *
 * <p>It fails open: switch off, a pause, settings that aren't ready, a row it can't read, or any
 * failure in here, and the tab shows the row.
 */
public final class NotificationTabAds {
    /** The diagnostic counter route: each row built, by its kind, and the ads left out. */
    static final String ROUTE = "Notifications tab";

    /** What a kind is counted with when the row carries an ad's token. */
    static final String AD = " (ad)";
    static final String NO_TYPE = "no type";
    static final String OTHER_TYPE = "unlisted type";
    static final String NOT_PATCHED = "reader not patched";

    /** What a hidden row is counted under: the field that marks it an ad. */
    static final String REASON = "ad_tracking_token";

    /** What {@link #adToken} and {@link #rowType} answer until the patch fills them in. */
    static final Object UNPATCHED = new Object();

    /** The longest row type on Facebook's own list has 26 characters. */
    private static final int LONGEST_TYPE = 40;

    /** What the patch reads off a row, or a test's stand-in. */
    interface Reader {
        @Nullable
        Object adToken(Object row);

        @Nullable
        Object rowType(Object row);
    }

    static final Reader PATCHED = new Reader() {
        @Override
        public Object adToken(Object row) {
            return NotificationTabAds.adToken(row);
        }

        @Override
        public Object rowType(Object row) {
            return NotificationTabAds.rowType(row);
        }
    };

    private NotificationTabAds() {
    }

    /**
     * Injection point, first in the factory of the tab's rows. True answers null, so the tab has no
     * such row. Never throws.
     *
     * @param row the row Facebook sent, or null.
     */
    public static boolean hide(Object row) {
        return hide(row, PATCHED);
    }

    /** {@link #hide(Object)} with the reads passed in, so a test can stand in for the stubs. */
    static boolean hide(Object row, Reader reader) {
        if (row == null) return false;
        try {
            HookStatus.invoked(FamilyNames.SPONSORED_POSTS);
            FeedFilterCounters.sawList(ROUTE, 1);
            Object token = reader.adToken(row);
            if (token == UNPATCHED) {
                HookStatus.missingMember(FamilyNames.SPONSORED_POSTS, "method", "notification row", REASON);
                FeedFilterCounters.sawKind(ROUTE, NOT_PATCHED);
                return false;
            }
            HookStatus.bound(FamilyNames.SPONSORED_POSTS, "notification row#" + REASON);
            boolean ad = token instanceof String && !((String) token).isEmpty();
            String kind = kind(reader.rowType(row));
            // Only the kind is kept, never the token or anything the row says.
            FeedFilterCounters.sawKind(ROUTE, ad ? kind + AD : kind);
            if (!ad || !Utils.settingsReady() || !Settings.HIDE_SPONSORED_POSTS.get()) return false;
            FeedFilterCounters.removed(ROUTE, 1, REASON);
            Logger.printDebug(() -> "Notifications tab: hid an ad (" + kind + ")");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SPONSORED_POSTS, "notification row", failure);
            Logger.printException(() -> "Notifications tab ads: could not judge a row", failure);
            return false;
        }
    }

    /**
     * A row type as the counters keep it. Facebook's are constant names, capitals and underscores,
     * so anything else the server might put there is counted without being written down.
     */
    static String kind(@Nullable Object type) {
        if (!(type instanceof String)) return NO_TYPE;
        String name = (String) type;
        if (name.isEmpty() || name.length() > LONGEST_TYPE) return OTHER_TYPE;
        for (int i = 0; i < name.length(); i++) {
            char letter = name.charAt(i);
            if (letter != '_' && (letter < 'A' || letter > 'Z')) return OTHER_TYPE;
        }
        return name;
    }

    /** Injection point, filled in by the patch: the row's ad token, or null when it has none. */
    public static Object adToken(Object row) {
        return UNPATCHED;
    }

    /** Injection point, filled in by the patch: the name of the row's type, or null. */
    public static Object rowType(Object row) {
        return UNPATCHED;
    }
}
