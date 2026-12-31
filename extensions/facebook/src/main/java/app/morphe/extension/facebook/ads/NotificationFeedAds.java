/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.ads;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.feed.FeedFilter;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The ads between friends' posts on the page a tapped notification opens ("From Notifications",
 * then "More from your friends"), for Hide sponsored posts (#163).
 *
 * <p>That page has its own query and its own list, so nothing on it passes the feed's edge guard.
 * The patch asks {@link #hide} in the render method of the page's row component, once the method has
 * the unit it's about to draw, and answers no component for an ad, as the method already does for a
 * row it can't draw. Friends' posts, the title between them and the page's paging stay Facebook's.
 *
 * <p>What makes a row an ad is what makes one on a profile: a story with {@code sponsored_data}
 * ({@link ProfileAdFilter#kind}), or the feed guard's own carousel of ads by its type name.
 *
 * <p>Two rows stay whatever they are: the page's first, which is the post the notification was about
 * and can be a boosted one, and every row of the all-ads list under an ad's own page, which the same
 * component draws. Emptying that list would leave it loading pages of nothing.
 *
 * <p>It fails open: switch off, a pause, settings that aren't ready, a row or a unit it can't read,
 * or any failure in here, and Facebook draws the row.
 */
public final class NotificationFeedAds {
    /** The diagnostic counter route: each row drawn, by kind, and the ads left out. */
    static final String ROUTE = "Notification feed";

    /** The diagnostic counts of ads that stayed, by why. */
    static final String FIRST_KEPT = "Notification feed ads kept as the first post";
    static final String ADS_LIST_KEPT = "Notification feed ads kept in an ad's own list";

    /** Part of the surface name of the all-ads list under an ad's own page. */
    static final String ADS_LIST = "ads_subfeed";

    /** What {@link #position} answers until the patch fills it in. */
    static final int NO_POSITION = -1;

    /** What the patch reads off a row, or a test's stand-in. */
    interface Access extends ProfileAdFilter.Reader {
        /** The row's place in the list, from 0. */
        int position(Object row);

        /** The name of the list the row is drawn in, or null when it has none. */
        @Nullable
        Object surface(Object row);
    }

    static final Access PATCHED = new Access() {
        @Override
        public Object sponsoredData(Object story) {
            return NotificationFeedAds.sponsoredData(story);
        }

        @Override
        public int position(Object row) {
            return NotificationFeedAds.position(row);
        }

        @Override
        public Object surface(Object row) {
            return NotificationFeedAds.surface(row);
        }
    };

    private NotificationFeedAds() {
    }

    /**
     * Injection point in the row component's render method, where it has the unit it's about to
     * draw. True answers no component, so the row isn't drawn. Never throws.
     *
     * @param row the row component.
     * @param unit the unit it draws, or null when it has none.
     */
    public static boolean hide(Object row, Object unit) {
        return hide(row, unit, PATCHED);
    }

    /** {@link #hide(Object, Object)} with the reads passed in, so a test can stand in for the stubs. */
    static boolean hide(Object row, Object unit, Access access) {
        try {
            HookStatus.invoked(FamilyNames.SPONSORED_POSTS);
            FeedFilterCounters.sawList(ROUTE, 1);
            String kind = ProfileAdFilter.kind(unit, access, FamilyNames.SPONSORED_POSTS);
            // The counters keep every row's kind. Only a hidden row gets a log line, since this runs
            // on each draw of each row.
            FeedFilterCounters.sawKind(ROUTE, kind);
            boolean sponsored = ProfileAdFilter.SPONSORED.equals(kind);
            if (!sponsored && !FeedFilter.MULTI_ADS_TYPE.equals(kind)) return false;
            if (!Utils.settingsReady() || !FeedFilter.withFriendsOnly(Settings.HIDE_SPONSORED_POSTS)) return false;
            if (stays(row, access)) return false;
            FeedFilterCounters.removed(ROUTE, 1, sponsored ? ProfileAdFilter.REASON : kind);
            Logger.printDebug(() -> "Notification feed row: hid an ad (" + kind + ")");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SPONSORED_POSTS, "notification feed row", failure);
            Logger.printException(() -> "Notification feed ads: could not judge a row", failure);
            return false;
        }
    }

    /** Whether an ad stays for where it is: first on the page, in an ad's own list, or somewhere this can't tell. */
    private static boolean stays(Object row, Access access) {
        int position = access.position(row);
        if (position == NO_POSITION) {
            HookStatus.missingMember(FamilyNames.SPONSORED_POSTS, "field", "notification feed row", "position");
            return true;
        }
        if (position <= 0) {
            HookStatus.counted(FamilyNames.SPONSORED_POSTS, FIRST_KEPT);
            return true;
        }
        Object surface = access.surface(row);
        if (surface == ProfileAdFilter.UNPATCHED) {
            HookStatus.missingMember(FamilyNames.SPONSORED_POSTS, "field", "notification feed row", "surface");
            return true;
        }
        if (surface instanceof String && ((String) surface).contains(ADS_LIST)) {
            HookStatus.counted(FamilyNames.SPONSORED_POSTS, ADS_LIST_KEPT);
            return true;
        }
        return false;
    }

    /**
     * Injection point, filled in by the patch: the story's {@code sponsored_data} model, or null
     * when it has none. Only a GraphQLStory may be passed.
     */
    public static Object sponsoredData(Object story) {
        return ProfileAdFilter.UNPATCHED;
    }

    /** Injection point, filled in by the patch: the row component's place in its list, from 0. */
    public static int position(Object row) {
        return NO_POSITION;
    }

    /** Injection point, filled in by the patch: the name of the list the row component is drawn in, or null. */
    public static Object surface(Object row) {
        return ProfileAdFilter.UNPATCHED;
    }
}
