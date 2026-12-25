/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.os.SystemClock;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Keep my place in the stories row (#764). Facebook scrolls Home's stories row back to its first
 * tile on its own each time the row's stories change, which watching one does, and when Home shows
 * again. The patch has those trips ask {@link #hold} first. The trips a person asks for never ask:
 * Back on Home, a tap on Home and the scroll to the top go to the start as they always did.
 *
 * <p>Keep story order holds them as well (#715): a new page of stories is one of those changes, so
 * with only the order kept, the row still went back each time one came in.
 *
 * <p>Pulling Home down to refresh is the person's too, but its new stories arrive through the same
 * road as the ones Facebook loads on its own, so {@link #refreshAsked} lets the trips through for a
 * moment after one.
 */
public final class StoriesRowPlace {
    /** The Hook status name of the held trip. */
    static final String HOLD_HOOK = "stories row place";

    /** How long after a refresh the person asked for its new stories still take the row to the start. */
    static final long REFRESH_MS = 15_000;

    private static volatile long refreshedAt = Long.MIN_VALUE;

    private StoriesRowPlace() {
    }

    /** The person refreshed Home themselves, so the row goes to the start with the new stories. */
    static void refreshAsked() {
        refreshedAt = SystemClock.elapsedRealtime();
    }

    private static boolean justRefreshed() {
        long at = refreshedAt;
        return at != Long.MIN_VALUE && SystemClock.elapsedRealtime() - at < REFRESH_MS;
    }

    /**
     * Injection point, before each trip back to the row's start that Facebook makes on its own.
     * Non-zero keeps the row where it is. Never throws.
     */
    public static int hold() {
        try {
            HookStatus.invoked(FamilyNames.SUGGESTED_STORIES);
            if (!Utils.settingsReady() || justRefreshed()) return 0;
            if (!Settings.KEEP_STORIES_PLACE.get() && !Settings.KEEP_STORY_ORDER.get()) return 0;
            HookStatus.bound(FamilyNames.SUGGESTED_STORIES, HOLD_HOOK);
            Logger.diagnosticDebug(DiagnosticCategory.FEED_AND_NAVIGATION, "StoriesRowPlace",
                    () -> "Stories row: kept its place where Facebook would have gone back to the start.");
            return 1;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.SUGGESTED_STORIES, HOLD_HOOK, failure);
            return 0;
        }
    }

    /** Forgets the last refresh, as a fresh start of the app would. */
    static void forgetForTests() {
        refreshedAt = Long.MIN_VALUE;
    }
}
