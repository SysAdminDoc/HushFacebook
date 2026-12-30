/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Says why Home stopped, once per start, when the bottom of Home comes into view and everything the
 * feed brought since the last post it kept was a suggestion or a seen post Hush hid (#258, Discussion
 * #371). The toast names which: suggestions, posts you've seen, or both, so a Home emptied by
 * Hide seen posts doesn't read as a feed that stopped loading (#790).
 *
 * <p>Once friends' posts run out, Facebook keeps Home going with suggestions ("You're all caught up
 * with friends", then posts from Pages and people you don't follow). With those hidden, each page it
 * fetches past that point comes out empty, and the feed looks stuck on the card or the spinner. People
 * took it for a feed that stopped loading. The feed guard reports each edge it judges here: a kept one
 * starts the count over, a hidden suggestion or seen post adds one, and anything else hidden (ads
 * among them) leaves it. When the end of Home's list is on screen with at least {@link #SHOWN_AFTER}
 * of those in a row hidden, a toast says so.
 *
 * <p>Two things report the end. {@link TailFetch} sees the list's last row on screen on every swipe
 * there, and that's the one that counts in practice: Facebook's own marker at the very bottom of Home
 * mounts only once the feed has truly run out, and while it keeps paging suggestions it never does (on
 * a phone, 248 suggestions hidden in a row and the marker never showed). The marker still says it when
 * it does come into view.
 *
 * <p>Paused, before the settings are ready, after it has shown once, or when anything here fails,
 * nothing shows.
 */
public final class FeedEndHint {
    /** How many suggestions or seen posts in a row the guard has to hide before the bottom of Home says so. */
    static final int SHOWN_AFTER = 10;

    /** Counted under the patch's name the time the bottom of Home says Hush hid what came after. */
    static final String SHOWN = "Home's end said why it stopped";

    private static final String FAMILY = FamilyNames.SUGGESTED_POSTS;

    private static final String HOOK = "bottom of Home";

    private static final String LIST_END = "end of Home's list";

    /** Suggestions and seen posts the feed guard hid since the last edge it kept. */
    private static final AtomicLong STREAK = new AtomicLong();

    /** The seen posts among {@link #STREAK}, so the toast can say which switch emptied Home. */
    private static final AtomicLong SEEN = new AtomicLong();

    private static final AtomicBoolean SAID = new AtomicBoolean();

    private FeedEndHint() {
    }

    /** The feed guard kept an edge: Home has something to show below it. */
    static void kept() {
        STREAK.set(0);
        SEEN.set(0);
    }

    /** The feed guard hid an edge of this kind. */
    static void hid(@Nullable HiddenTally.Kind kind) {
        if (kind == HiddenTally.Kind.SEEN) {
            SEEN.incrementAndGet();
            STREAK.incrementAndGet();
        } else if (kind == HiddenTally.Kind.SUGGESTED) {
            STREAK.incrementAndGet();
        }
    }

    /**
     * Injection point, first in the method Facebook calls as the marker at the bottom of Home comes
     * into view and as it leaves. Never throws.
     *
     * @param visible true as the marker comes into view.
     */
    public static void endVisible(boolean visible) {
        try {
            HookStatus.invoked(FAMILY);
            if (visible) say(HOOK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            Logger.printException(() -> "Bottom of Home: could not say why it stopped", failure);
        }
    }

    /** The last row of Home's list, its loading row, is on screen. Never throws. */
    static void atEndOfList() {
        try {
            say(LIST_END);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, LIST_END, failure);
            Logger.printException(() -> "End of Home's list: could not say why it stopped", failure);
        }
    }

    private static void say(String hook) {
        if (SAID.get() || Setting.isPaused() || !Utils.settingsReady()) return;
        long hidden = STREAK.get();
        if (hidden < SHOWN_AFTER || !SAID.compareAndSet(false, true)) return;
        long seen = SEEN.get();
        Logger.printDebug(() -> "Home's end (" + hook + ") in view after " + hidden
                + " suggestions and seen posts hidden in a row (" + seen + " seen), saying why it stops");
        HookStatus.bound(FAMILY, hook);
        HookStatus.counted(FAMILY, SHOWN);
        Utils.showToastLong(message(hidden, seen));
    }

    /**
     * Names the switch that emptied Home, with no count: Facebook can judge one edge twice, and a
     * wrong number would mislead more than none.
     */
    static String message(long hidden, long seen) {
        if (seen <= 0) return L10n.t("Home ends here. Suggested posts past it are hidden.");
        if (seen >= hidden) return L10n.t("Home ends here. Posts past it are ones you've seen.");
        return L10n.t("Home ends here. Suggested and seen posts past it are hidden.");
    }

    static void resetForTests() {
        STREAK.set(0);
        SEEN.set(0);
        SAID.set(false);
    }
}
