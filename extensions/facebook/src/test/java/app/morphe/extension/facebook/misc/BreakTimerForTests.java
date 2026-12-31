/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import android.os.PowerManager;

import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;

import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.settings.Settings;

/** Take breaks as another package's test sees it. */
public final class BreakTimerForTests {
    private BreakTimerForTests() {
    }

    /**
     * Whether the chosen use time's worth of browsing on a feed screen, and a second more, put a
     * break over it. Any longer and a short break could be over again. Back to a fresh process, with
     * nothing on disk, after.
     */
    public static boolean aBreakCovers() {
        return onABreak(BreakTimer::covering);
    }

    /**
     * Whether a break, put up as {@link #aBreakCovers} puts one, offers 5 more minutes. Lock breaks
     * is held off for it, since a locked break never offers one.
     */
    public static boolean aBreakOffersASnooze() {
        boolean lock = Settings.BREAK_LOCK.savedValue();
        Settings.BREAK_LOCK.save(false);
        try {
            return onABreak(() -> BreakTimer.covering() && BreakTimer.snoozeOffered());
        } finally {
            Settings.BREAK_LOCK.save(lock);
        }
    }

    /** Whether a break, put up as {@link #aBreakCovers} puts one, is locked and says until when. */
    public static boolean aBreakIsLocked() {
        return browsed(Duration.ofSeconds(1), activity -> BreakTimer.covering() && BreakTimer.lockedUntil(activity) != null);
    }

    /**
     * Whether a screen that isn't a feed gets the cover when [reelStarts] on it, during a break that's
     * locked or not, after Take breaks went off.
     */
    public static boolean aReelIsCoveredAfterTakeBreaksWentOff(boolean locked, Runnable reelStarts) {
        Settings.TAKE_BREAKS.save(true);
        Settings.BREAK_LOCK.save(locked);
        try {
            return browsed(Duration.ofSeconds(1), feed -> {
                Settings.TAKE_BREAKS.save(false);
                BreakTimer.switched();
                BreakTimer.feedScreen = activity -> activity == feed;
                BreakTimer.paused(feed);
                try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
                    BreakTimer.resumed(controller.get());
                    BreakTimer.destroyed(feed);
                    reelStarts.run();
                    shadowOf(Looper.getMainLooper()).idle();
                    return BreakTimer.covering();
                }
            });
        } finally {
            Settings.TAKE_BREAKS.resetToDefault();
            Settings.BREAK_LOCK.resetToDefault();
        }
    }

    /** Runs [body] while a locked break, put up as {@link #aBreakCovers} puts one, is under way. */
    public static void whileABreakIsLocked(Runnable body) {
        if (!browsed(Duration.ofSeconds(1), activity -> {
            if (BreakTimer.lockedUntil(activity) == null) return false;
            body.run();
            return true;
        })) throw new IllegalStateException("no locked break came up");
    }

    /** Whether a feed screen browsed as {@link #aBreakCovers} browses one, but 30 seconds short of its break, is faded. */
    public static boolean aBreakFades() {
        return browsed(Duration.ofSeconds(-30), activity -> BreakFade.shown(activity) > 0);
    }

    /** Whether a feed screen browsed as {@link #aBreakFades} browses one shows today's time. */
    public static boolean todaysTimeShows() {
        return browsed(Duration.ofSeconds(-30), activity -> TodayReadout.shown(activity) != null);
    }

    /**
     * Whether a feed screen on a day whose Daily total is used up, as the count on disk says, gets
     * the cover, at an hour outside the night hours. Back to a fresh process, with nothing on disk, after.
     */
    public static boolean aUsedUpDayCovers() {
        return limited(true);
    }

    /** Whether a feed screen half an hour into the night hours gets the cover, as {@link #aUsedUpDayCovers} asks. */
    public static boolean aNightCovers() {
        return limited(false);
    }

    private static boolean limited(boolean day) {
        BreakTimer.forgetForTests();
        BreakTimer.feedScreen = activity -> true;
        ZoneId zone = ZoneId.of("UTC");
        BreakTimer.zone = () -> zone;
        int hour = day ? dayHour() : Settings.BREAK_NIGHT_FROM.get().hour();
        LocalDate today = LocalDate.of(2026, 12, 25);
        long wall = today.atTime(hour, 30).atZone(zone).toInstant().toEpochMilli();
        BreakTimer.wallClock = () -> wall;
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            shadowOf(activity.getSystemService(PowerManager.class)).setIsInteractive(true);
            if (day) {
                activity.getSharedPreferences(BreakTimer.STORE, Context.MODE_PRIVATE).edit()
                        .putLong(BreakTimer.DAY, today.toEpochDay())
                        .putLong(BreakTimer.DAY_USED, Settings.BREAK_DAILY_LIMIT.get().minutes * 60_000L)
                        .commit();
            }
            try {
                BreakTimer.resumed(activity);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
                return BreakTimer.limitCovering();
            } finally {
                BreakTimer.forgetForTests();
                activity.getSharedPreferences(BreakTimer.STORE, Context.MODE_PRIVATE).edit().clear().commit();
            }
        }
    }

    private static boolean onABreak(java.util.function.BooleanSupplier answer) {
        return browsed(Duration.ofSeconds(1), activity -> answer.getAsBoolean());
    }

    /** An hour outside the night hours, or their first hour when they take the whole day. */
    private static int dayHour() {
        QuietHour from = Settings.BREAK_NIGHT_FROM.get();
        QuietHour until = Settings.BREAK_NIGHT_UNTIL.get();
        for (int each = 0; each < 24; each++) {
            if (!QuietHour.holds(each, from, until)) return each;
        }
        return from.hour();
    }

    /**
     * [answer] for a feed screen browsed for the use time and [beyond] it, then back to a fresh
     * process. The clock reads a day hour, so a run in the night hours with Night hours on gets the
     * break, not the night cover.
     */
    private static boolean browsed(Duration beyond, java.util.function.Predicate<Activity> answer) {
        BreakTimer.forgetForTests();
        BreakTimer.feedScreen = activity -> true;
        ZoneId zone = ZoneId.of("UTC");
        BreakTimer.zone = () -> zone;
        long wall = LocalDate.of(2026, 12, 25).atTime(dayHour(), 30).atZone(zone).toInstant().toEpochMilli();
        BreakTimer.wallClock = () -> wall;
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            shadowOf(activity.getSystemService(PowerManager.class)).setIsInteractive(true);
            try {
                BreakTimer.resumed(activity);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(Settings.BREAK_AFTER.get().minutes).plus(beyond));
                return answer.test(activity);
            } finally {
                BreakTimer.forgetForTests();
                activity.getSharedPreferences(BreakTimer.STORE, Context.MODE_PRIVATE).edit().clear().commit();
            }
        }
    }

    /**
     * Whether [turnOn], run with a feed screen in front while Take breaks is off and so not
     * counting, starts the count with no switch row tapped: the use time and a second after it, a
     * break covers. Back to a fresh process, with nothing on disk, after.
     */
    public static boolean turningOnCounts(java.util.concurrent.Callable<?> turnOn) throws Exception {
        BreakTimer.forgetForTests();
        BreakTimer.feedScreen = activity -> true;
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            shadowOf(activity.getSystemService(PowerManager.class)).setIsInteractive(true);
            try {
                if (Settings.TAKE_BREAKS.get()) throw new IllegalStateException("Take breaks is already on");
                BreakTimer.resumed(activity);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
                turnOn.call();
                shadowOf(Looper.getMainLooper()).idleFor(
                        Duration.ofMinutes(Settings.BREAK_AFTER.get().minutes).plusSeconds(1));
                return BreakTimer.covering();
            } finally {
                BreakTimer.forgetForTests();
                activity.getSharedPreferences(BreakTimer.STORE, Context.MODE_PRIVATE).edit().clear().commit();
            }
        }
    }

    /**
     * A screen in front with Take breaks counting reels, for a test that starts players. Close it,
     * then call {@link #stopCountingReels}.
     */
    public static ActivityController<Activity> countingReels() {
        BreakTimer.forgetForTests();
        Settings.TAKE_BREAKS.save(true);
        Settings.BREAK_AFTER_REELS.save(true);
        ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup();
        shadowOf(controller.get().getSystemService(PowerManager.class)).setIsInteractive(true);
        BreakTimer.resumed(controller.get());
        return controller;
    }

    /** How many reels count toward the next break. */
    public static int reelsCounted() {
        return BreakTimer.reelsCounted();
    }

    /** Back to a fresh process with Take breaks off and nothing on disk. */
    public static void stopCountingReels(Context context) {
        BreakTimer.forgetForTests();
        Settings.TAKE_BREAKS.resetToDefault();
        Settings.BREAK_AFTER_REELS.resetToDefault();
        context.getSharedPreferences(BreakTimer.STORE, Context.MODE_PRIVATE).edit().clear().commit();
    }
}
