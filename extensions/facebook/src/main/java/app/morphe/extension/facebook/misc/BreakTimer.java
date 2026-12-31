/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import app.morphe.extension.facebook.navigation.FacebookTabs;
import app.morphe.extension.facebook.notifications.QuietHour;
import app.morphe.extension.facebook.navigation.StartTabRoute;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.SettingsEntry;
import app.morphe.extension.facebook.settings.ShimmerTitle;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ToastText;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Take breaks. With its switch on, time spent browsing counts toward the use time picked in
 * settings, and once it's used up a break of the chosen length starts: a cover over Home, Feeds,
 * Video and Reels counts down until they open again. Chats, your profile, the Menu and the Hush
 * settings stay reachable, and the cover's Break settings button can turn the switch off at once.
 *
 * <p>Browsing is the main screen on the Home, Feeds, Most recent or Video tab, the Feeds page the
 * Menu opens, and a screen a reel started playing on. Pages opened from those tabs, a profile or a
 * group, don't count and are never covered. Only a resumed screen with the phone's screen on
 * counts, by elapsedRealtime, at most two seconds per tick, so time in the background, asleep, or
 * between a rotation's two screens adds nothing. The Hushfacebook settings are a dialog over the
 * screen, which stays resumed under it, so time with them up over a feed adds nothing either (pass
 * 11b), toward a break or the day's total. A photo opened from the feed still counts.
 *
 * <p>A break's end is fixed when it starts and kept on disk with the phone's boot count, so leaving
 * Facebook, a restart of it or a rotation can't end it early. After a phone restart it goes on with
 * the smaller of what was left at the last save and the time left by the wall clock, so moving the
 * clock can only shorten it. Time away from browsing at least as long as a break counts as one and
 * starts the use time over. The switch off, or Hushfacebook paused, ends a break and the count.
 *
 * <p>With {@link Settings#BREAK_AFTER_REELS} on, the {@link Settings#BREAK_REELS} count of different
 * reels (20 unless picked) starts a break too, whichever comes first. A reel counts once in a count
 * when it has played on for {@link #REEL_WATCHED_AFTER_MS}; ads, live videos, GIFs and audio don't. A
 * break, time away as long as one, the switch off or a pause starts the reels over, and they're kept
 * on disk with the use time. With {@link Settings#BREAK_REELS_LONGER} on too, each break the reels
 * start lasts one more Break length than the last one this process started, up to
 * {@link #LONGEST_BREAK_MS}; a cold start of Facebook starts that over.
 *
 * <p>With {@link Settings#BREAK_AFTER_POSTS} on, the {@link Settings#BREAK_POSTS} count of different
 * posts (30 unless picked) starts a break too. A post counts once, by the key Hide seen posts
 * would keep it by, when Facebook's viewport logger says it was seen as it went by on Home, Feeds or
 * Most recent ({@link #postSeen}), whatever Hide seen posts says; posts loaded ahead and never
 * scrolled to, reels and stories don't, and a pull to refresh keeps the count. It starts over and is
 * kept on disk like the reels.
 *
 * <p>With {@link Settings#BREAK_SNOOZE} on, the cover offers "5 more minutes" once a break: the
 * cover goes, nothing counts for {@link #SNOOZE_MS}, and then the break starts over at its full
 * length with no snooze on it. It starts when the snooze ends, Facebook in front or not, so time
 * away after that counts toward it. A restart of Facebook keeps the snooze; a phone restart drops it
 * with the use time.
 *
 * <p>With {@link Settings#BREAK_LOCK} on as a break from the use time, the reels or the posts starts, or
 * coming on while one runs, that break is locked until it ends, kept on disk with it: its cover
 * offers neither "5 more minutes" nor Break settings, and Take breaks switched off any other way, a
 * reset or Favorite switches, doesn't end it. The settings page greys the rows that start and shape
 * a break, and Pause and a settings import wait ({@link #lockedUntil}). Hushfacebook paused, by safe
 * mode or its file, lifts it. The daily and night covers are never locked and their rows stay
 * usable, so a locked break runs on under either cover, which then offers no "5 more minutes", and
 * its own cover is back if that one ends first.
 *
 * <p>With {@link Settings#BREAK_DAILY} on, browsing also counts toward the day's
 * {@link Settings#BREAK_DAILY_LIMIT}, and once it's used the same cover stays over Home, Feeds,
 * Video and Reels until local midnight. With {@link Settings#BREAK_NIGHT} on, it's over them from
 * the start of {@link Settings#BREAK_NIGHT_FROM} until the start of
 * {@link Settings#BREAK_NIGHT_UNTIL}; the same hour for both covers nothing. Where one runs into
 * the other they make one cover. Either takes over a break under way that isn't locked, and nothing counts toward a
 * break while either is up. The day's count is kept on disk with its local day, apart from the boot
 * count, so restarts of Facebook and of the phone keep it. A later day, at midnight or with the
 * time zone moved east past it, starts it over; an earlier one, the clock or the zone moved back,
 * keeps it, counted on that day from then, so moving the clock back can't give the day's time
 * back. Both covers end by the wall clock, and "5 more minutes" holds each off once, a day's or a
 * night's, kept on disk by the local time it ends. The switch off or a pause lifts them but keeps
 * the day's count.
 *
 * <p>With {@link Settings#BREAK_TODAY_READOUT} on, the day's count runs too, Daily total on or
 * not, and {@link TodayReadout} shows it at the top of the browsing screen it counts on.
 */
public final class BreakTimer {
    /** How often the count runs while a Facebook screen is in front. */
    static final long TICK_MS = 1000;

    /** The most one tick adds, so a stalled main thread can't add a burst. */
    static final long MOST_PER_TICK_MS = 2000;

    /** How often the count is written down while browsing or on a break. */
    static final long SAVE_EVERY_MS = 15_000;

    /** The file the count lives in, apart from the settings so a settings backup never carries it. */
    static final String STORE = "hushfacebook_breaks";
    static final String USED = "used_ms", BROWSED_AT = "browsed_at", ENDS_AT = "ends_at",
            LEFT = "left_ms", WALL_ENDS_AT = "wall_ends_at", BOOT = "boot", REELS = "reels",
            SNOOZE_ENDS_AT = "snooze_ends_at", SNOOZED = "snoozed", DAY_USED = "day_used_ms", DAY = "day",
            LIMIT_SNOOZED_FOR = "limit_snoozed_for", LIMIT_SNOOZE_ENDS_AT = "limit_snooze_ends_at", LOCKED = "locked",
            POSTS = "posts";

    /** How long "5 more minutes" holds a break off. */
    static final long SNOOZE_MS = 5 * 60_000L;

    /** The longest a break gets, a growing reels break included. */
    static final long LONGEST_BREAK_MS = 60 * 60_000L;

    /** How long after its start a reel is checked, and counted if it played on. */
    static final long REEL_WATCHED_AFTER_MS = 3000;

    private static final long NEVER = -1;

    /** Facebook's link for the Menu. */
    static final String MENU_LINK = "fb://bookmarks";

    /** Facebook's own handler for the links it opens, a manifest component that keeps its name. */
    static final String URI_HANDLER = "com.facebook.katana.IntentUriHandler";

    /** The tabs whose screen is browsing. */
    static final Set<String> BROWSING_TABS = Set.of(FacebookTabs.HOME_CLASS, FacebookTabs.FEEDS_CLASS,
            FacebookTabs.MOST_RECENT_CLASS, FacebookTabs.VIDEO_CLASS);

    /** The tabs whose posts count with {@link Settings#BREAK_AFTER_POSTS} on. */
    static final Set<String> POSTS_TABS = Set.of(FacebookTabs.HOME_CLASS, FacebookTabs.FEEDS_CLASS,
            FacebookTabs.MOST_RECENT_CLASS);

    /** How long browsing lasts before a break. */
    public enum Use {
        TEN_MINUTES(10, "10_minutes"),
        FIFTEEN_MINUTES(15, "15_minutes"),
        THIRTY_MINUTES(30, "30_minutes"),
        FORTY_FIVE_MINUTES(45, "45_minutes"),
        SIXTY_MINUTES(60, "60_minutes");

        public final int minutes;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Use(int minutes, String fileValue) {
            this.minutes = minutes;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null for anything else. */
        @Nullable
        public static Use fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Use use : values()) {
                if (use.fileValue.equals(value)) return use;
            }
            return null;
        }
    }

    /** How long a break lasts. */
    public enum Length {
        ONE_MINUTE(1, "1_minute"),
        FIVE_MINUTES(5, "5_minutes"),
        TEN_MINUTES(10, "10_minutes"),
        FIFTEEN_MINUTES(15, "15_minutes"),
        THIRTY_MINUTES(30, "30_minutes");

        public final int minutes;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Length(int minutes, String fileValue) {
            this.minutes = minutes;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null for anything else. */
        @Nullable
        public static Length fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Length length : values()) {
                if (length.fileValue.equals(value)) return length;
            }
            return null;
        }
    }

    /** How many different reels start a break with {@link Settings#BREAK_AFTER_REELS} on. */
    public enum Reels {
        TEN(10, "10_reels"),
        TWENTY(20, "20_reels"),
        THIRTY(30, "30_reels"),
        FIFTY(50, "50_reels");

        public final int count;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Reels(int count, String fileValue) {
            this.count = count;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null for anything else. */
        @Nullable
        public static Reels fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Reels reels : values()) {
                if (reels.fileValue.equals(value)) return reels;
            }
            return null;
        }
    }

    /** How many different posts start a break with {@link Settings#BREAK_AFTER_POSTS} on. */
    public enum Posts {
        TWENTY(20, "20_posts"),
        THIRTY(30, "30_posts"),
        FIFTY(50, "50_posts"),
        HUNDRED(100, "100_posts");

        public final int count;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Posts(int count, String fileValue) {
            this.count = count;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null for anything else. */
        @Nullable
        public static Posts fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Posts posts : values()) {
                if (posts.fileValue.equals(value)) return posts;
            }
            return null;
        }
    }

    /** How long Home, Feeds, Video and Reels can be browsed in a day with {@link Settings#BREAK_DAILY} on. */
    public enum Daily {
        THIRTY_MINUTES(30, "30_minutes"),
        ONE_HOUR(60, "1_hour"),
        TWO_HOURS(120, "2_hours"),
        THREE_HOURS(180, "3_hours"),
        FOUR_HOURS(240, "4_hours");

        public final int minutes;

        /** What a settings file holds for this choice. It never changes once written. */
        public final String fileValue;

        Daily(int minutes, String fileValue) {
            this.minutes = minutes;
            this.fileValue = fileValue;
        }

        /** The choice a settings file names, or null for anything else. */
        @Nullable
        public static Daily fromFile(@Nullable Object value) {
            if (!(value instanceof String)) return null;
            for (Daily daily : values()) {
                if (daily.fileValue.equals(value)) return daily;
            }
            return null;
        }
    }

    /** Browsing counted toward the next break. */
    private static long usedMs;
    /** When browsing last counted, by the clock, or NEVER. */
    private static long browsedAt = NEVER;
    /** When the live break ends, by the clock, or NEVER with no break on. */
    private static long endsAt = NEVER;
    /** The last tick that counted, or NEVER, so a fresh screen starts its own count. */
    private static long countedAt = NEVER;
    /** When the count was last written down, by the clock. */
    private static long savedAt = NEVER;
    /** Whether this process read the count back from disk. */
    private static boolean loaded;
    /** The reels counted toward the next break, by video id. Main thread only. */
    private static final Set<String> reelsWatched = new HashSet<>();
    /** Moves on each time the reels start over, so a check from before then counts nothing. */
    private static volatile long reelGeneration;
    /** The posts counted toward the next break, by the key Hide seen posts would keep them by. Main thread only. */
    private static final Set<String> postsSeen = new HashSet<>();
    /** When a snoozed break starts, by the clock, or NEVER with no snooze on. */
    private static long snoozeEndsAt = NEVER;
    /** Whether the break owed or under way had its snooze, so its cover offers none. */
    private static boolean snoozed;
    /** How long the break under way or snoozed lasts, or NEVER where this process didn't start it. */
    private static long breakLengthMs = NEVER;
    /** Whether the break under way is locked: Lock breaks was on as it started, or came on during it. */
    private static boolean locked;
    /** Whether the last tick found a locked break running on with Take breaks off, for the player's thread. */
    private static volatile boolean lockedWhileOff;
    /** Browsing counted on {@link #day} with Daily total on. */
    private static long dayUsedMs;
    /** The local day {@link #dayUsedMs} is for, as days since 1970-01-01, or NEVER. */
    private static long day = NEVER;
    /** When the day's count last counted, by elapsedRealtime, or NEVER when it isn't counting. */
    private static long dayCountedAt = NEVER;
    /** By the wall clock, when the daily or night cover that's up ends, or NEVER while none is. */
    private static long limitEndsAt = NEVER;
    /** The local time that cover ends at, as {@link #localKey} writes it, or NEVER. */
    private static long limitKey = NEVER;
    /** The {@link #limitKey} of the daily or night cover "5 more minutes" was taken on, or NEVER. */
    private static long limitSnoozedFor = NEVER;
    /** When the snooze on a daily or night cover ends, by elapsedRealtime, or NEVER. */
    private static long limitSnoozeEndsAt = NEVER;
    /** The breaks the reels started in this process, which a cold start of Facebook starts over. */
    private static int reelBreaks;

    /** The resumed screen, while there is one. */
    private static WeakReference<Activity> front = new WeakReference<>(null);
    /** The screen a reel last started playing on. */
    private static WeakReference<Activity> reelScreen = new WeakReference<>(null);
    private static final Map<Activity, Cover> covers = new WeakHashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Runnable tick = BreakTimer::tick;

    /** The clock everything here runs on. */
    static LongSupplier clock = SystemClock::elapsedRealtime;
    /** The wall clock, read only to carry a break over a phone restart. */
    static LongSupplier wallClock = System::currentTimeMillis;
    /** The phone's time zone, read each time: Android moves the default when the zone changes. */
    static Supplier<ZoneId> zone = ZoneId::systemDefault;
    /** Whether the main screen or the Feeds page in [activity] is browsing. Tests swap it. */
    static Predicate<Activity> feedScreen = BreakTimer::feedScreen;
    /** Whether [activity] shows Home, Feeds or Most recent, where posts count. Tests swap it. */
    static Predicate<Activity> postsScreen = BreakTimer::postsScreen;

    /** The application this process's callbacks went on, so a second start of the hook adds none. */
    private static WeakReference<Application> watching = new WeakReference<>(null);

    private BreakTimer() {
    }

    /** From the settings entry's application hook, in the main process, after the opening pause's. */
    public static void watch(Context context) {
        if (!(context instanceof Application)) return;
        Application application = (Application) context;
        if (watching.get() == application) return;
        application.registerActivityLifecycleCallbacks(new Watcher());
        watching = new WeakReference<>(application);
    }

    static final class Watcher implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(Activity activity) { }
        @Override public void onActivityResumed(Activity activity) { resumed(activity); }
        @Override public void onActivityPaused(Activity activity) { paused(activity); }
        @Override public void onActivityStopped(Activity activity) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { destroyed(activity); }
    }

    /** Whether the switch is on and Hushfacebook isn't paused. */
    public static boolean switchedOn() {
        return Utils.settingsReady() && Settings.TAKE_BREAKS.get();
    }

    /** Whether a reel's start matters here: Take breaks is on, or a locked break runs on without it. From any thread. */
    public static boolean takesReels() {
        return switchedOn() || lockedWhileOff;
    }

    static void resumed(Activity activity) {
        front = new WeakReference<>(activity);
        countedAt = NEVER;
        dayCountedAt = NEVER;
        tick();
    }

    static void paused(Activity activity) {
        try {
            if (front.get() != activity) return;
            front = new WeakReference<>(null);
            main.removeCallbacks(tick);
            if (countedAt != NEVER || endsAt != NEVER || dayCountedAt != NEVER || limitEndsAt != NEVER) save(activity);
            countedAt = NEVER;
            dayCountedAt = NEVER;
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not save the count", failure);
        }
    }

    static void destroyed(Activity activity) {
        Cover cover = covers.remove(activity);
        if (cover != null) cover.close();
        if (reelScreen.get() == activity) reelScreen = new WeakReference<>(null);
        TodayReadout.clear(activity);
    }

    /**
     * From the player hook Recently watched shares: a reel started playing. Its screen counts as
     * browsing from now on, and on a break it's covered. The player's thread hands it to the main
     * one, where the count lives.
     */
    public static void reelStarted() {
        try {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post(BreakTimer::reelStarted);
                return;
            }
            Activity activity = front.get();
            if (activity == null || !switchedOn() && !lockHolds(activity)) return;
            reelScreen = new WeakReference<>(activity);
            tick();
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not take a reel's start", failure);
        }
    }

    /** Whether reels are counted: Take breaks on and its reel switch on. */
    public static boolean countingReels() {
        return switchedOn() && Settings.BREAK_AFTER_REELS.get();
    }

    /**
     * From the same player hook, after {@link #reelStarted}: reel [videoId] started, and [playsOn]
     * says later whether it played on. It's asked {@link #REEL_WATCHED_AFTER_MS} later on the
     * player's own thread, and a reel that did is counted on the main thread. Never throws.
     */
    public static void reelPlaying(String videoId, BooleanSupplier playsOn) {
        try {
            long generation = reelGeneration;
            Looper looper = Looper.myLooper();
            new Handler(looper != null ? looper : Looper.getMainLooper()).postDelayed(() -> {
                try {
                    if (generation == reelGeneration && playsOn.getAsBoolean()) {
                        main.post(() -> reelWatched(videoId, generation));
                    }
                } catch (Throwable failure) {
                    Logger.printException(() -> "Breaks: could not check a reel", failure);
                }
            }, REEL_WATCHED_AFTER_MS);
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not take a reel", failure);
        }
    }

    /** Counts reel [videoId] once, and starts a break at the picked count. */
    private static void reelWatched(String videoId, long generation) {
        try {
            Activity activity = front.get();
            if (activity == null || generation != reelGeneration || !countingReels()) return;
            load(activity);
            if (endsAt != NEVER || snoozeEndsAt != NEVER || limitEndsAt != NEVER || limitSnoozeEndsAt != NEVER
                    || !reelsWatched.add(videoId)) return;
            long now = clock.getAsLong();
            int count = Settings.BREAK_REELS.get().count;
            if (reelsWatched.size() >= count) {
                reelBreaks++;
                startBreak(activity, now, reelBreakMs(), count + " reels watched, reels break " + reelBreaks);
            } else {
                save(activity);
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not count a reel", failure);
        }
    }

    /** Starts the reels over, and retires every check from before. */
    private static void forgetReels() {
        reelsWatched.clear();
        reelGeneration++;
    }

    /** Whether posts are counted: Take breaks on and its post switch on. */
    public static boolean countingPosts() {
        return switchedOn() && Settings.BREAK_AFTER_POSTS.get();
    }

    /**
     * From Hide seen posts' viewport hook: a post Facebook counted as seen went by, kept as [key].
     * It counts once toward a break while Home, Feeds or Most recent is in front, and the picked
     * count starts one. Any thread; the count lives on the main one. Never throws.
     */
    public static void postSeen(String key) {
        try {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                main.post(() -> postSeen(key));
                return;
            }
            Activity activity = front.get();
            if (activity == null || key == null || !countingPosts() || !postsScreen.test(activity)) return;
            load(activity);
            if (endsAt != NEVER || snoozeEndsAt != NEVER || limitEndsAt != NEVER || limitSnoozeEndsAt != NEVER
                    || !postsSeen.add(key)) return;
            int count = Settings.BREAK_POSTS.get().count;
            if (postsSeen.size() >= count) {
                startBreak(activity, clock.getAsLong(), breakMs(), count + " posts seen");
            } else {
                save(activity);
            }
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not count a post", failure);
        }
    }

    /** Starts the reels and the posts over. */
    private static void forgetCounts() {
        forgetReels();
        postsSeen.clear();
    }

    /**
     * From the switch's row: the screen under the settings stays resumed while it's flipped, so the
     * next tick, after the new value is saved, starts the count or ends it and any break.
     */
    public static void switched() {
        main.removeCallbacks(tick);
        main.post(tick);
    }

    /** Whether [activity] is browsing. */
    static boolean browsing(Activity activity) {
        return reelScreen.get() == activity || feedScreen.test(activity);
    }

    private static boolean postsScreen(Activity activity) {
        if (FacebookTabs.MAIN_TAB_ACTIVITY.equals(activity.getClass().getName())) {
            String tab = StartTabRoute.shownTab(activity);
            return tab != null && POSTS_TABS.contains(tab);
        }
        return StartTabRoute.feedsPage(activity);
    }

    private static boolean feedScreen(Activity activity) {
        if (FacebookTabs.MAIN_TAB_ACTIVITY.equals(activity.getClass().getName())) {
            String tab = StartTabRoute.shownTab(activity);
            return tab != null && BROWSING_TABS.contains(tab);
        }
        return StartTabRoute.feedsPage(activity);
    }

    /** Counts, starts and ends breaks, and comes back each second while a screen is in front. */
    static void tick() {
        main.removeCallbacks(tick);
        Activity activity = front.get();
        if (activity == null) return;
        try {
            if (!switchedOn()) {
                lockedWhileOff = lockHolds(activity);
                if (lockedWhileOff) {
                    // Take breaks went off another way, a reset or Favorite switches: the locked break runs on.
                    long now = clock.getAsLong();
                    onBreak(activity, now);
                    BreakFade.clearAll();
                    TodayReadout.clearAll();
                    main.postDelayed(tick, nextTickMs(now));
                    return;
                }
                if (loaded && (endsAt != NEVER || snoozeEndsAt != NEVER || usedMs > 0 || !reelsWatched.isEmpty() || !postsSeen.isEmpty()
                        || limitEndsAt != NEVER || limitSnoozeEndsAt != NEVER)) {
                    Logger.printDebug(() -> "Breaks: switched off, so the count and any break end");
                    reset();
                    save(activity);
                }
                closeCovers();
                BreakFade.clearAll();
                TodayReadout.clearAll();
                return;
            }
            load(activity);
            if (!reelsWatched.isEmpty() && !Settings.BREAK_AFTER_REELS.get()) {
                Logger.printDebug(() -> "Breaks: reels aren't counted, so their count ends");
                forgetReels();
                save(activity);
            }
            if (!postsSeen.isEmpty() && !Settings.BREAK_AFTER_POSTS.get()) {
                Logger.printDebug(() -> "Breaks: posts aren't counted, so their count ends");
                postsSeen.clear();
                save(activity);
            }
            long now = clock.getAsLong();
            rollDay();
            if (snoozeEndsAt != NEVER && now >= snoozeEndsAt) snoozeOver(activity);
            if (limitSnoozeEndsAt != NEVER && now >= limitSnoozeEndsAt) limitSnoozeOver(activity);
            if (limited(activity, now)) {
                BreakFade.clearAll();
                TodayReadout.clearAll();
                main.postDelayed(tick, nextTickMs(now));
                return;
            }
            if (endsAt != NEVER) {
                if (now < endsAt) {
                    if (!locked && Settings.BREAK_LOCK.get()) {
                        locked = true;
                        Logger.printDebug(() -> "Breaks: Lock breaks came on, this break is locked");
                        save(activity);
                    }
                    onBreak(activity, now);
                    BreakFade.clearAll();
                    TodayReadout.clearAll();
                    main.postDelayed(tick, nextTickMs(now));
                    return;
                }
                breakOver(activity, now);
            }
            boolean inSettings = browsing(activity) && screenOn(activity) && SettingsEntry.showingOver(activity);
            boolean counts = browsing(activity) && screenOn(activity) && !OpeningPause.covering() && !AppLock.covering()
                    && !inSettings;
            if (counts && (Settings.BREAK_DAILY.get() || Settings.BREAK_TODAY_READOUT.get())) {
                countDay(activity, now);
            } else {
                dayCountedAt = NEVER;
            }
            if (snoozeEndsAt != NEVER || limitSnoozeEndsAt != NEVER) {
                // Nothing counts toward another break while one is snoozed.
                countedAt = NEVER;
            } else if (counts) {
                count(activity, now);
            } else {
                countedAt = NEVER;
                // The settings pause the count: time in them isn't time away either.
                if (inSettings && browsedAt != NEVER) browsedAt = now;
            }
            // The day's time can run out on this tick, and its cover then goes up at once.
            limited(activity, now);
            fade(activity, counts);
            readout(activity, counts);
            main.postDelayed(tick, nextTickMs(now));
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not count", failure);
        }
    }

    /**
     * A second from [now], or less where the break or the snooze ends before then: a snooze taken
     * between two ticks would otherwise bring its break back up to a second late and a second short.
     */
    private static long nextTickMs(long now) {
        long next = TICK_MS;
        if (endsAt != NEVER) next = Math.min(next, endsAt - now);
        if (snoozeEndsAt != NEVER) next = Math.min(next, snoozeEndsAt - now);
        if (limitSnoozeEndsAt != NEVER) next = Math.min(next, limitSnoozeEndsAt - now);
        return Math.max(1, next);
    }

    /**
     * Fade before a break: the step the use time left shows on [activity] while it's browsing toward
     * a break ([counts]), and none anywhere while a break, a snooze or a day's or night's cover is up
     * or the switch is off.
     */
    private static void fade(Activity activity, boolean counts) {
        if (!Settings.BREAK_FADE.get() || endsAt != NEVER || snoozeEndsAt != NEVER || limitEndsAt != NEVER
                || covering()) {
            BreakFade.clearAll();
            return;
        }
        BreakFade.show(activity, counts ? BreakFade.step(useMs() - usedMs) : 0);
    }

    /**
     * Show today's time: the day's count on [activity] while it's browsing ([counts]), and on no
     * screen while it isn't, a cover is up or the switch is off.
     */
    private static void readout(Activity activity, boolean counts) {
        if (!counts || !Settings.BREAK_TODAY_READOUT.get() || covering()) {
            TodayReadout.clearAll();
            return;
        }
        TodayReadout.show(activity, dayUsedMs, postsScreen.test(activity));
    }

    private static void count(Activity activity, long now) {
        // Time away at least as long as a break counts as one.
        if (browsedAt != NEVER && now - browsedAt >= breakMs()) {
            usedMs = 0;
            forgetCounts();
        }
        if (countedAt != NEVER) usedMs += Math.min(Math.max(0, now - countedAt), MOST_PER_TICK_MS);
        countedAt = now;
        browsedAt = now;
        if (usedMs >= useMs()) {
            startBreak(activity, now, breakMs(), "use time is up");
        } else if (savedAt == NEVER || now - savedAt >= SAVE_EVERY_MS) {
            save(activity);
        }
    }

    /**
     * Today's count: a later local day than the count's, midnight or the time zone moved east past
     * it, starts it over, and an earlier one, the clock or the zone moved back, keeps it, counted on
     * the earlier day from now on.
     */
    private static void rollDay() {
        long today = Instant.ofEpochMilli(wallClock.getAsLong()).atZone(zone.get()).toLocalDate().toEpochDay();
        if (day != NEVER && today > day && dayUsedMs > 0) Logger.printDebug(() -> "Breaks: a new day, its count starts over");
        if (day == NEVER || today > day) dayUsedMs = 0;
        day = today;
    }

    private static void countDay(Activity activity, long now) {
        if (dayCountedAt != NEVER) dayUsedMs += Math.min(Math.max(0, now - dayCountedAt), MOST_PER_TICK_MS);
        dayCountedAt = now;
        if (savedAt == NEVER || now - savedAt >= SAVE_EVERY_MS) save(activity);
    }

    /** Whether Daily total is on and today's time is used. */
    private static boolean dayUsedUp() {
        return Settings.BREAK_DAILY.get() && day != NEVER && dayUsedMs >= dailyMs();
    }

    /** Whether Night hours are on and [at]'s hour is one of them. The same hour for both is none. */
    private static boolean night(ZonedDateTime at) {
        if (!Settings.BREAK_NIGHT.get()) return false;
        QuietHour from = Settings.BREAK_NIGHT_FROM.get();
        QuietHour until = Settings.BREAK_NIGHT_UNTIL.get();
        return from != until && QuietHour.holds(at.getHour(), from, until);
    }

    /** The first start of the night's last hour after [at]. */
    private static ZonedDateTime nightEnd(ZonedDateTime at) {
        int hour = Settings.BREAK_NIGHT_UNTIL.get().hour();
        ZonedDateTime ends = at.toLocalDate().atTime(hour, 0).atZone(at.getZone());
        return ends.isAfter(at) ? ends : at.toLocalDate().plusDays(1).atTime(hour, 0).atZone(at.getZone());
    }

    /**
     * When the daily or night cover holding at [at] ends, or null where neither holds. A night that
     * starts as the day's cover ends, or a used day that the night runs into, make one cover.
     */
    @Nullable
    private static ZonedDateTime limitEnd(ZonedDateTime at) {
        boolean daily = dayUsedUp();
        if (!daily && !night(at)) return null;
        LocalDate today = at.toLocalDate();
        ZonedDateTime ends = at;
        for (int i = 0; i < 3; i++) {
            ZonedDateTime next = ends;
            if (daily && next.toLocalDate().equals(today)) next = today.plusDays(1).atStartOfDay(at.getZone());
            if (night(next)) next = nightEnd(next);
            if (next.equals(ends)) break;
            ends = next;
        }
        return ends;
    }

    /** [ends] as the clock on the wall reads it, the same wherever the zone moves. */
    private static long localKey(ZonedDateTime ends) {
        return ends.toLocalDateTime().toEpochSecond(ZoneOffset.UTC);
    }

    /**
     * The daily or night cover: whether one holds now and isn't snoozed, with [activity] then covered
     * while it's browsing and every cover saying when Home, Feeds, Video and Reels open again. It
     * takes over a break under way, except a locked one: that runs on underneath, or keeps its own
     * cover where it's the one that ends later. Where the day's or night's has just ended, its covers go.
     */
    private static boolean limited(Activity activity, long now) {
        long wall = wallClock.getAsLong();
        ZonedDateTime at = Instant.ofEpochMilli(wall).atZone(zone.get());
        ZonedDateTime ends = limitEnd(at);
        if (ends == null || limitSnoozeEndsAt != NEVER) {
            if (limitEndsAt != NEVER) limitOver(activity);
            return false;
        }
        if (lockRuns(now) && endsAt - now > ends.toInstant().toEpochMilli() - wall) {
            limitEndsAt = NEVER;
            limitKey = NEVER;
            return false;
        }
        boolean starting = limitEndsAt == NEVER;
        boolean nightNow = night(at);
        limitEndsAt = ends.toInstant().toEpochMilli();
        limitKey = localKey(ends);
        countedAt = NEVER;
        dayCountedAt = NEVER;
        if ((endsAt != NEVER || snoozeEndsAt != NEVER) && !lockRuns(now)) {
            // The longer cover takes over, and the use time starts over as after any break.
            endsAt = NEVER;
            locked = false;
            snoozeEndsAt = NEVER;
            snoozed = false;
            breakLengthMs = NEVER;
            usedMs = 0;
            forgetCounts();
        }
        if (starting) {
            Logger.printDebug(() -> "Breaks: " + (nightNow ? "night hours" : "today's time is used")
                    + ", a cover until " + ends.toLocalTime());
            save(activity);
        }
        if (OpeningPause.covering() || AppLock.covering()) return true;
        for (Map.Entry<Activity, Cover> each : new ArrayList<>(covers.entrySet())) {
            if (!browsing(each.getKey())) {
                covers.remove(each.getKey());
                each.getValue().close();
            }
        }
        if (browsing(activity)) cover(activity);
        String opens = timeLabel(ends);
        for (Cover cover : new ArrayList<>(covers.values())) cover.showLimit(limitEndsAt - wall, nightNow, opens);
        if (savedAt == NEVER || now - savedAt >= SAVE_EVERY_MS) save(activity);
        return true;
    }

    /** The daily or night cover is over: its covers go and say so. */
    private static void limitOver(Activity activity) {
        limitEndsAt = NEVER;
        limitKey = NEVER;
        // A locked break it was over isn't: its own cover is up again this same tick.
        boolean shown = !covers.isEmpty() && !lockRuns(clock.getAsLong());
        closeCovers();
        save(activity);
        Logger.printDebug(() -> "Breaks: the day's or the night's cover is over");
        if (shown) ToastText.show(activity, L10n.t("Your break is over."), Toast.LENGTH_SHORT);
    }

    /** The snooze on a daily or night cover is up: the cover comes back at this tick if it still holds. */
    private static void limitSnoozeOver(Activity activity) {
        limitSnoozeEndsAt = NEVER;
        countedAt = NEVER;
        save(activity);
        Logger.printDebug(() -> "Breaks: the snooze is over");
    }

    /** [at] as the phone's language writes a time, such as 6:00 AM, isolated as a time from the platform is. */
    static String timeLabel(ZonedDateTime at) {
        DateFormat format = DateFormat.getTimeInstance(DateFormat.SHORT, L10n.locale());
        format.setTimeZone(TimeZone.getTimeZone(at.getZone()));
        return L10n.isolate(format.format(Date.from(at.toInstant())));
    }

    /** A break of [length] starts now, and the use time and reels start over. [why] goes in the debug log. */
    private static void startBreak(Activity activity, long now, long length, String why) {
        endsAt = now + length;
        breakLengthMs = length;
        locked = Settings.BREAK_LOCK.get();
        snoozed = false;
        usedMs = 0;
        countedAt = NEVER;
        forgetCounts();
        Logger.printDebug(() -> "Breaks: " + why + ", a break starts");
        save(activity);
        onBreak(activity, now);
    }

    /** On a break: [activity] covered while it's browsing, every cover showing the time left. */
    private static void onBreak(Activity activity, long now) {
        if (OpeningPause.covering() || AppLock.covering()) return;
        for (Map.Entry<Activity, Cover> each : new ArrayList<>(covers.entrySet())) {
            if (!browsing(each.getKey())) {
                covers.remove(each.getKey());
                each.getValue().close();
            }
        }
        if (browsing(activity)) cover(activity);
        long left = endsAt - now;
        for (Cover cover : new ArrayList<>(covers.values())) cover.showLeft(left);
        if (savedAt == NEVER || now - savedAt >= SAVE_EVERY_MS) save(activity);
    }

    /**
     * "5 more minutes": with its switch on and this break not snoozed yet, the covers go and the
     * break starts over at its full length {@link #SNOOZE_MS} from now, with no snooze on it.
     */
    static void snooze(Activity activity) {
        try {
            if (!snoozeOffered()) return;
            if (limitEndsAt != NEVER) {
                // Once for this day's or this night's cover, which it's known by.
                limitSnoozeEndsAt = clock.getAsLong() + SNOOZE_MS;
                limitSnoozedFor = limitKey;
                limitEndsAt = NEVER;
                limitKey = NEVER;
            } else {
                snoozeEndsAt = clock.getAsLong() + SNOOZE_MS;
                snoozed = true;
                endsAt = NEVER;
            }
            countedAt = NEVER;
            closeCovers();
            save(activity);
            Logger.printDebug(() -> "Breaks: snoozed, the break starts again in 5 minutes");
            ToastText.show(activity, L10n.t("Your break is back in 5 minutes."), Toast.LENGTH_SHORT);
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not snooze", failure);
        }
    }

    /**
     * Whether the cover offers "5 more minutes": its switch on, on a break that wasn't snoozed, or
     * on a daily or night cover whose day or night wasn't, and never while a locked break runs.
     */
    static boolean snoozeOffered() {
        if (!Settings.BREAK_SNOOZE.get() || lockRuns(clock.getAsLong())) return false;
        if (limitEndsAt != NEVER) return limitSnoozedFor != limitKey;
        return endsAt != NEVER && !snoozed && !locked;
    }

    /** Whether a locked break is under way at [now], whichever cover is up. */
    private static boolean lockRuns(long now) {
        return locked && endsAt != NEVER && now < endsAt;
    }

    /**
     * Whether a locked break holds [context]'s screens now: one Lock breaks was on for, not over
     * yet, with Hushfacebook running. Reads the count back once a process.
     */
    static boolean lockHolds(Context context) {
        if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return false;
        load(context);
        return lockRuns(clock.getAsLong());
    }

    /**
     * When the locked break under way ends, as the phone's language writes a time such as 11:45 AM,
     * or null with none. The settings page greys the rows it locks and says this while it's non-null.
     */
    @Nullable
    public static String lockedUntil(Context context) {
        try {
            if (!lockHolds(context)) return null;
            long ends = wallClock.getAsLong() + endsAt - clock.getAsLong();
            return timeLabel(Instant.ofEpochMilli(ends).atZone(zone.get()));
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not read the lock", failure);
            return null;
        }
    }

    /** How long the locked break under way has left, or 0 with none. */
    public static long lockedForMs(Context context) {
        try {
            return lockHolds(context) ? Math.max(0, endsAt - clock.getAsLong()) : 0;
        } catch (Throwable failure) {
            Logger.printException(() -> "Breaks: could not read the lock", failure);
            return 0;
        }
    }

    /**
     * Whether a locked break stops what the user just asked for, Pause or a settings import. If so
     * a toast says why with [line], which gets the time the break ends.
     */
    public static boolean refusesWhileLocked(Context context, Function<String, String> line) {
        String until = lockedUntil(context);
        if (until == null) return false;
        Logger.printDebug(() -> "Breaks: refused while the break is locked, until " + until);
        ToastText.show(context, line.apply(until), Toast.LENGTH_LONG);
        return true;
    }

    /**
     * The snooze is up: the break starts from when it ended, so time away since then counts
     * toward it, and the use time and reels start over as at any break.
     */
    private static void snoozeOver(Activity activity) {
        endsAt = snoozeEndsAt + (breakLengthMs != NEVER ? breakLengthMs : breakMs());
        locked = Settings.BREAK_LOCK.get();
        snoozeEndsAt = NEVER;
        usedMs = 0;
        countedAt = NEVER;
        forgetCounts();
        Logger.printDebug(() -> "Breaks: the snooze is over, the break starts");
        save(activity);
    }

    private static void breakOver(Activity activity, long now) {
        endsAt = NEVER;
        locked = false;
        snoozed = false;
        usedMs = 0;
        browsedAt = now;
        countedAt = NEVER;
        forgetCounts();
        boolean shown = !covers.isEmpty();
        closeCovers();
        save(activity);
        Logger.printDebug(() -> "Breaks: the break is over");
        if (shown) ToastText.show(activity, L10n.t("Your break is over."), Toast.LENGTH_SHORT);
    }

    private static boolean screenOn(Activity activity) {
        PowerManager power = activity.getSystemService(PowerManager.class);
        return power == null || power.isInteractive();
    }

    private static long useMs() {
        return Settings.BREAK_AFTER.get().minutes * 60_000L;
    }

    private static long breakMs() {
        return Settings.BREAK_LENGTH.get().minutes * 60_000L;
    }

    private static long dailyMs() {
        return Settings.BREAK_DAILY_LIMIT.get().minutes * 60_000L;
    }

    /**
     * How long the reels break this process just counted lasts: Break length, or with
     * {@link Settings#BREAK_REELS_LONGER} on that many times it, up to {@link #LONGEST_BREAK_MS}.
     */
    private static long reelBreakMs() {
        long length = breakMs();
        if (!Settings.BREAK_REELS_LONGER.get()) return length;
        return Math.min(length * Math.max(1, reelBreaks), Math.max(length, LONGEST_BREAK_MS));
    }

    /** Whether the daily or the night cover is up. */
    static boolean limitCovering() {
        return limitEndsAt != NEVER && covering();
    }

    /** Whether a break cover is up. */
    static boolean covering() {
        for (Cover cover : covers.values()) {
            if (cover.isShowing()) return true;
        }
        return false;
    }

    private static void cover(Activity activity) {
        if (activity.isFinishing()) return;
        Cover cover = covers.get(activity);
        if (cover == null) {
            try {
                cover = new Cover(activity);
                covers.put(activity, cover);
            } catch (RuntimeException failure) {
                // A break that can't be shown leaves Facebook as it is.
                Logger.printException(() -> "Breaks: could not cover " + activity.getClass().getSimpleName(), failure);
                return;
            }
        }
        if (!cover.isShowing()) cover.show();
    }

    private static void closeCovers() {
        for (Cover cover : new ArrayList<>(covers.values())) cover.close();
        covers.clear();
    }

    private static void reset() {
        usedMs = 0;
        browsedAt = NEVER;
        endsAt = NEVER;
        locked = false;
        snoozeEndsAt = NEVER;
        snoozed = false;
        breakLengthMs = NEVER;
        countedAt = NEVER;
        dayCountedAt = NEVER;
        limitEndsAt = NEVER;
        limitKey = NEVER;
        limitSnoozeEndsAt = NEVER;
        forgetCounts();
    }

    // ------------------------------------------------------------------ on disk

    private static SharedPreferences store(Context context) {
        return context.getApplicationContext().getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    /** The phone's boot count, or -1 where it can't be read. */
    static int boot(Context context) {
        try {
            return android.provider.Settings.Global.getInt(context.getContentResolver(),
                    android.provider.Settings.Global.BOOT_COUNT, -1);
        } catch (RuntimeException unreadable) {
            return -1;
        }
    }

    /**
     * Reads the count back once a process. A count from before a phone restart, or one stamped
     * later than now, starts over, and a break from before a restart keeps what was left of it.
     */
    private static void load(Context context) {
        if (loaded) return;
        loaded = true;
        SharedPreferences stored = store(context);
        long now = clock.getAsLong();
        int boot = boot(context);
        boolean sameBoot = boot != -1 && stored.getInt(BOOT, -1) == boot;
        long longest = LONGEST_BREAK_MS;
        if (sameBoot) {
            long ends = stored.getLong(ENDS_AT, NEVER);
            long browsed = stored.getLong(BROWSED_AT, NEVER);
            endsAt = ends != NEVER && ends > now && ends - now <= longest ? ends : NEVER;
            browsedAt = browsed != NEVER && browsed <= now ? browsed : NEVER;
            usedMs = browsedAt == NEVER ? 0 : Math.max(0, stored.getLong(USED, 0));
            reelsWatched.clear();
            if (browsedAt != NEVER) reelsWatched.addAll(stored.getStringSet(REELS, Collections.emptySet()));
            postsSeen.clear();
            if (browsedAt != NEVER) postsSeen.addAll(stored.getStringSet(POSTS, Collections.emptySet()));
            // One that ended while Facebook was gone starts its break at the next tick, from when it ended.
            long snooze = stored.getLong(SNOOZE_ENDS_AT, NEVER);
            snoozeEndsAt = endsAt == NEVER && snooze != NEVER && snooze - now <= SNOOZE_MS ? snooze : NEVER;
            long limitSnooze = stored.getLong(LIMIT_SNOOZE_ENDS_AT, NEVER);
            limitSnoozeEndsAt = limitSnooze != NEVER && limitSnooze - now <= SNOOZE_MS ? limitSnooze : NEVER;
        } else {
            long left = Math.min(stored.getLong(LEFT, 0), stored.getLong(WALL_ENDS_AT, 0) - wallClock.getAsLong());
            endsAt = left > 0 && left <= longest ? now + left : NEVER;
            browsedAt = NEVER;
            usedMs = 0;
            reelsWatched.clear();
            postsSeen.clear();
            snoozeEndsAt = NEVER;
            limitSnoozeEndsAt = NEVER;
        }
        // The day's count and the cover its snooze was taken on go by the wall clock, whatever the boot.
        day = stored.getLong(DAY, NEVER);
        dayUsedMs = day == NEVER ? 0 : Math.max(0, stored.getLong(DAY_USED, 0));
        limitSnoozedFor = stored.getLong(LIMIT_SNOOZED_FOR, NEVER);
        snoozed = (endsAt != NEVER || snoozeEndsAt != NEVER) && stored.getBoolean(SNOOZED, false);
        locked = endsAt != NEVER && stored.getBoolean(LOCKED, false);
        Logger.printDebug(() -> "Breaks: read back " + usedMs / 1000 + " s used, " + dayUsedMs / 1000 + " s today, "
                + reelsWatched.size() + " reels, " + postsSeen.size() + " posts"
                + (endsAt == NEVER ? "" : ", a break with " + (endsAt - now) / 1000 + " s left"));
    }

    private static void save(Context context) {
        long now = clock.getAsLong();
        savedAt = now;
        long left = endsAt == NEVER ? 0 : Math.max(0, endsAt - now);
        store(context).edit()
                .putLong(USED, usedMs)
                .putLong(BROWSED_AT, browsedAt)
                .putLong(ENDS_AT, endsAt)
                .putLong(LEFT, left)
                .putLong(WALL_ENDS_AT, endsAt == NEVER ? 0 : wallClock.getAsLong() + left)
                .putInt(BOOT, boot(context))
                .putStringSet(REELS, new HashSet<>(reelsWatched))
                .putStringSet(POSTS, new HashSet<>(postsSeen))
                .putLong(SNOOZE_ENDS_AT, snoozeEndsAt)
                .putBoolean(SNOOZED, snoozed)
                .putBoolean(LOCKED, locked)
                .putLong(DAY_USED, dayUsedMs)
                .putLong(DAY, day)
                .putLong(LIMIT_SNOOZED_FOR, limitSnoozedFor)
                .putLong(LIMIT_SNOOZE_ENDS_AT, limitSnoozeEndsAt)
                .apply();
    }

    /** How many reels count toward the next break. */
    static int reelsCounted() {
        return reelsWatched.size();
    }

    /** How many posts count toward the next break. */
    static int postsCounted() {
        return postsSeen.size();
    }

    // ------------------------------------------------------------------ the cover

    /** "4:05" for [millis], rounded up to the second, and past an hour "7:04:05". */
    static String clockText(long millis) {
        long seconds = Math.max(0, (millis + 999) / 1000);
        if (seconds > 3600) {
            return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        }
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    /**
     * An opaque window over a browsing screen with the time left, and buttons for the Menu, for
     * closing Facebook, for 5 more minutes while the snooze is on offer, and for the break settings.
     * It takes every touch. Back leaves the screen, or
     * sends Facebook to the background from the main screen.
     */
    private static final class Cover extends Dialog {
        private final Activity activity;
        private final TextView time;
        private final TextView left;
        private final Button snooze;
        private final Button settings;

        Cover(Activity activity) {
            super(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
            this.activity = activity;
            setCancelable(false);
            setCanceledOnTouchOutside(false);
            float density = activity.getResources().getDisplayMetrics().density;
            int gap = Math.round(24 * density);

            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER);
            column.setPadding(gap, gap, gap, gap);
            column.setBackgroundColor(Color.BLACK);

            TextView title = new TextView(activity);
            title.setText(L10n.t("Time for a break"));
            ShimmerTitle.wear(title, Color.BLACK);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            title.setGravity(Gravity.CENTER);
            title.setAccessibilityHeading(true);
            column.addView(title);
            // What a screen reader speaks as the cover comes up, rather than the app's name.
            setTitle(title.getText());

            // The clock is for the eye; the line under it says the same in words.
            time = new TextView(activity);
            time.setTextColor(Color.WHITE);
            time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 40);
            time.setGravity(Gravity.CENTER);
            time.setPadding(0, gap / 2, 0, 0);
            time.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            column.addView(time);

            left = new TextView(activity);
            left.setTextColor(0xFFB0B3B8);
            left.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            left.setGravity(Gravity.CENTER);
            left.setPadding(0, gap / 2, 0, 0);
            column.addView(left);

            TextView still = new TextView(activity);
            still.setText(L10n.t("Chats, your profile and the Menu still work."));
            still.setTextColor(0xFFB0B3B8);
            still.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            still.setGravity(Gravity.CENTER);
            still.setPadding(0, gap / 2, 0, gap);
            column.addView(still);

            // Each at least 48dp tall, a touch target TalkBack and a thumb can find.
            int target = Math.round(48 * density);
            Button menu = new Button(getContext());
            menu.setText(L10n.t("Go to the Menu"));
            menu.setMinHeight(target);
            menu.setOnClickListener(view -> toMenu(activity));
            column.addView(menu);

            Button close = new Button(getContext());
            close.setText(L10n.t("Close Facebook"));
            close.setMinHeight(target);
            close.setOnClickListener(view -> activity.moveTaskToBack(true));
            column.addView(close);

            // Shown only while this break can still be snoozed (showLeft).
            snooze = new Button(getContext());
            snooze.setText(L10n.t("5 more minutes"));
            snooze.setMinHeight(target);
            snooze.setOnClickListener(view -> snooze(activity));
            column.addView(snooze);

            // Gone while the break is locked (showLeft).
            settings = new Button(getContext());
            settings.setText(L10n.t("Break settings"));
            settings.setMinHeight(target);
            settings.setOnClickListener(view -> SettingsEntry.open(activity, Settings.TAKE_BREAKS.key));
            column.addView(settings);

            setContentView(column, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            Window window = getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                window.setWindowAnimations(0);
            }
            showLeft(endsAt == NEVER ? 0 : endsAt - clock.getAsLong());
        }

        /** [millis] left of the break. */
        void showLeft(long millis) {
            snooze.setVisibility(snoozeOffered() ? View.VISIBLE : View.GONE);
            settings.setVisibility(locked ? View.GONE : View.VISIBLE);
            time.setText(clockText(millis));
            long minutes = (Math.max(0, millis) + 59_999) / 60_000;
            if (minutes > 1) {
                left.setText(L10n.quantity(minutes, "Home, Feeds, Video and Reels open again in %1$d minute.",
                        "Home, Feeds, Video and Reels open again in %1$d minutes.", minutes));
            } else {
                left.setText(L10n.t("Home, Feeds, Video and Reels open again in under a minute."));
            }
        }

        /**
         * [millis] left of the daily cover, or with [night] of the night's, which ends at [opens].
         * The rest of the cover is the break's.
         */
        void showLimit(long millis, boolean night, String opens) {
            snooze.setVisibility(snoozeOffered() ? View.VISIBLE : View.GONE);
            settings.setVisibility(View.VISIBLE);
            time.setText(clockText(millis));
            left.setText(night ? L10n.f("It's night hours. Home, Feeds, Video and Reels open again at %1$s.", opens)
                    : L10n.f("Today's time is used up. Home, Feeds, Video and Reels open again at %1$s.", opens));
        }

        /**
         * Back, as a key or as the back callback. Facebook targets API 36, so on Android 16 Back
         * never arrives as a key: the dialog's own callback calls this instead.
         */
        @Override
        public void onBackPressed() {
            if (FacebookTabs.MAIN_TAB_ACTIVITY.equals(activity.getClass().getName())) {
                activity.moveTaskToBack(true);
            } else {
                activity.finish();
            }
        }

        void close() {
            try {
                dismiss();
            } catch (RuntimeException gone) {
                // Its screen's window is already gone, and the cover with it.
            }
        }
    }

    /**
     * The Menu, through Facebook's own link for it: its link helper switches the main screen to the
     * Menu tab where the bar has one, and opens the Menu as a page of its own where it doesn't. On
     * 585 an account can keep the Menu behind a button at the top with a profile tab in its place on
     * the bar, and a start of the main screen asking for the Menu tab then stayed on Home, covered.
     */
    static void toMenu(Activity activity) {
        try {
            Intent menu = new Intent(Intent.ACTION_VIEW, Uri.parse(MENU_LINK))
                    .setClassName(activity.getPackageName(), URI_HANDLER);
            activity.startActivity(menu);
            if (!FacebookTabs.MAIN_TAB_ACTIVITY.equals(activity.getClass().getName())) activity.finish();
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Breaks: could not open the Menu", failure);
        }
    }

    /** Forgets this process's count, break, screens and covers. */
    static void forgetForTests() {
        reset();
        BreakFade.clearAll();
        BreakFade.forgetForTests();
        TodayReadout.clearAll();
        dayUsedMs = 0;
        day = NEVER;
        limitSnoozedFor = NEVER;
        reelBreaks = 0;
        savedAt = NEVER;
        loaded = false;
        lockedWhileOff = false;
        front = new WeakReference<>(null);
        reelScreen = new WeakReference<>(null);
        main.removeCallbacks(tick);
        closeCovers();
        clock = SystemClock::elapsedRealtime;
        wallClock = System::currentTimeMillis;
        zone = ZoneId::systemDefault;
        feedScreen = BreakTimer::feedScreen;
        postsScreen = BreakTimer::postsScreen;
    }
}
