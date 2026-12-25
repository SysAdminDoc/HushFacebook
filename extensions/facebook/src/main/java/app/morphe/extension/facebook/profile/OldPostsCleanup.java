/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.profile.BulkDelete.End;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.profile.BulkDelete.Progress;
import app.morphe.extension.facebook.settings.DeleteOwnPostsScreen;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Delete old posts on a schedule (#635): once a day, when Facebook comes to the front, the posts and
 * shares of yours older than the days you set go through the same paced run as Your posts to delete.
 *
 * <p>Where a run's list comes from: while the schedule is on, each post of yours the profile timeline
 * hook keeps ({@link OwnPosts#saw}) is also remembered here, on this phone and under the account that
 * posted it: its two ids, its kind and when it was posted, never its words. That is everything a run
 * can delete, so a post someone else wrote on your timeline never gets in. A comment can't either:
 * Facebook asks about each one, and nothing here answers for you.
 *
 * <p>A run waits {@link #START_DELAY_MS} after Facebook comes to the front, at most once a calendar
 * day per account, then takes the oldest first at the list's pace ({@link BulkDelete#natural}) and
 * within the same daily limit. Before each delete it checks that the schedule is still on, Facebook
 * is still in front and the signed-in account is still the one the posts were remembered for, and
 * the delete itself checks the session it hands Facebook ({@link OwnPosts#deleteRemembered}). Any
 * of those failing ends the run before its next delete; an account switch leaves the other
 * account's posts alone. Turning the schedule off empties what it remembered. A run started by hand
 * from the list ends a scheduled one first.
 */
public final class OldPostsCleanup {
    /** The file the remembered posts and the day of each account's last run are kept in. */
    static final String FILE = "hushfacebook_old_posts";

    /** The days when the Delete posts older than row is blank. */
    public static final int DEFAULT_DAYS = 365;

    /** The most days that row takes, ten years. */
    public static final int MAX_DAYS = 3_650;

    /** The most posts remembered for one account; past it the newest go first, being furthest from due. */
    static final int MAX_REMEMBERED = OwnPosts.MAX_KEPT;

    /** How long Facebook is in front before a run starts, so opening it stays quick. */
    static final long START_DELAY_MS = 20_000L;

    private static final long DAY_SECONDS = 86_400L;

    private OldPostsCleanup() {
    }

    // ------------------------------------------------------------------ what's due

    /** The days from the Delete posts older than row's digits: {@link #DEFAULT_DAYS} for blank or anything outside 1 to {@link #MAX_DAYS}. */
    public static int days(@Nullable String saved) {
        if (saved == null) return DEFAULT_DAYS;
        String digits = saved.trim();
        if (digits.isEmpty() || digits.length() > 4) return DEFAULT_DAYS;
        for (int at = 0; at < digits.length(); at++) {
            if (digits.charAt(at) < '0' || digits.charAt(at) > '9') return DEFAULT_DAYS;
        }
        int days = Integer.parseInt(digits);
        return days < 1 || days > MAX_DAYS ? DEFAULT_DAYS : days;
    }

    /** Whether a run may take [item]: a dated post or share with both of the ids Facebook's delete needs. */
    static boolean deletable(@Nullable Item item) {
        return item != null && (item.kind == Kind.POST || item.kind == Kind.SHARE) && item.postedSeconds > 0
                && item.legacyId != null && !item.legacyId.isEmpty() && !item.id.isEmpty();
    }

    /** The [remembered] posts posted more than [days] days before [nowMs], the oldest first. */
    static List<Item> due(Collection<Item> remembered, long nowMs, int days) {
        long cutoff = nowMs / 1000L - days * DAY_SECONDS;
        List<Item> due = new ArrayList<>();
        for (Item item : remembered) {
            if (deletable(item) && item.postedSeconds < cutoff) due.add(item);
        }
        Collections.sort(due, Comparator.comparingLong((Item item) -> item.postedSeconds).thenComparing(item -> item.id));
        return due;
    }

    // ------------------------------------------------------------------ what it reads and keeps

    /** Where the remembered posts and each account's last run day are kept. */
    interface Store {
        List<Item> posts(String account);

        void savePosts(String account, List<Item> posts);

        /** The yyyymmdd day of [account]'s last run, or 0. */
        long lastDay(String account);

        void ranOn(String account, long day);

        /** Whether the first turn-on has said what happens. */
        boolean noticed();

        void notice();

        /** Forgets every remembered post and run day, keeping {@link #noticed}. */
        void clear();
    }

    /** Everything a run reads and calls. The tests hand in their own. */
    interface Env {
        /** Delete your posts in bulk and the schedule both on, the settings ready and the build patched. */
        boolean on();

        /** A Facebook screen is in front. */
        boolean inFront();

        /** The signed-in account's id, or null. */
        @Nullable
        String account();

        int days();

        int cap();

        /** [now]'s calendar day as yyyymmdd. */
        long today(long now);

        BulkDelete.Clock clock();

        BulkDelete.Tally tally();

        BulkDelete.Pace pace();

        Store store();

        /** Runs [task] off the calling thread. */
        void later(Runnable task);

        /** Facebook's delete of [item] for [owner], only while [approved] holds and the session is [owner]'s. */
        boolean delete(Item item, String owner, BooleanSupplier approved) throws Exception;

        void toast(String text);
    }

    /** The phone's own: the settings, Facebook's session and delete, and a file of ids and dates. */
    private static final Env PATCHED = new Env() {
        @Override
        public boolean on() {
            try {
                return OwnPosts.switchedOn() && Settings.DELETE_OLD_POSTS.get() && OwnPosts.canDelete();
            } catch (Throwable failure) {
                return false;
            }
        }

        @Override public boolean inFront() { return started > 0; }
        @Nullable @Override public String account() { return OwnPosts.viewer(); }
        @Override public int days() { return OldPostsCleanup.days(Settings.DELETE_OLDER_THAN_DAYS.get()); }
        @Override public int cap() { return BulkDelete.cap(Settings.DELETE_POSTS_A_DAY.get()); }
        @Override public long today(long now) { return BulkDelete.day(now, TimeZone.getDefault()); }
        @Override public BulkDelete.Clock clock() { return OwnPosts.clock(); }
        @Override public BulkDelete.Tally tally() { return OwnPosts.tally(); }
        @Override public BulkDelete.Pace pace() { return BulkDelete.natural(); }
        @Override public Store store() { return STORE; }
        @Override public void later(Runnable task) { Utils.runOnBackgroundThread(task); }

        @Override
        public boolean delete(Item item, String owner, BooleanSupplier approved) throws Exception {
            return OwnPosts.deleteRemembered(item, owner, approved);
        }

        @Override public void toast(String text) { Utils.showToastLong(text); }
    };

    private static final Store STORE = new PrefsStore();

    private static volatile Env env = PATCHED;

    /** The remembered posts of one account, as the file holds them. Guarded by OldPostsCleanup.class. */
    @Nullable
    private static String cachedAccount;
    private static final Map<String, Item> CACHE = new LinkedHashMap<>();
    /** {@link #CACHE} holds a change the store doesn't have yet. Guarded by OldPostsCleanup.class. */
    private static boolean dirty;

    /** A save of {@link #CACHE} is waiting for the background thread. */
    private static final AtomicBoolean saveQueued = new AtomicBoolean();

    /** A check is waiting for the start delay. */
    private static final AtomicBoolean checkQueued = new AtomicBoolean();

    @Nullable
    private static volatile BulkDelete.Run scheduled;
    private static WeakReference<BulkDelete.Run> byHand = new WeakReference<>(null);

    /** Main process Facebook screens between their start and their stop. Written on the main thread only. */
    private static volatile int started;
    private static WeakReference<Application> watching = new WeakReference<>(null);

    /** The tests' own [testEnv], or the phone's again with null. Forgets everything kept in memory. */
    static void useForTests(@Nullable Env testEnv) {
        stop();
        synchronized (OldPostsCleanup.class) {
            CACHE.clear();
            cachedAccount = null;
            dirty = false;
        }
        saveQueued.set(false);
        checkQueued.set(false);
        byHand = new WeakReference<>(null);
        env = testEnv != null ? testEnv : PATCHED;
    }

    // ------------------------------------------------------------------ remembering

    /** From the profile timeline hook, for each post of [account]'s newly kept. Never throws. */
    public static void remember(Item item, String account) {
        try {
            if (account == null || !deletable(item) || !env.on()) return;
            Item bare = new Item(item.id, item.legacyId, item.kind, item.postedSeconds, null);
            synchronized (OldPostsCleanup.class) {
                Map<String, Item> posts = loaded(account);
                Item known = posts.get(bare.id);
                if (known != null && same(known, bare)) return;
                posts.put(bare.id, bare);
                trim(posts);
                dirty = true;
            }
            saveSoon();
        } catch (Throwable failure) {
            HookStatus.threw(OwnPosts.FAMILY, OwnPosts.HOOK, failure);
        }
    }

    /** What's remembered for [account] now, in the order it was first seen. */
    static synchronized List<Item> remembered(String account) {
        return new ArrayList<>(loaded(account).values());
    }

    private static boolean same(Item a, Item b) {
        return a.kind == b.kind && a.postedSeconds == b.postedSeconds && a.legacyId.equals(b.legacyId);
    }

    /** Over the limit, the most recently posted go: the oldest are the next ones due. */
    private static void trim(Map<String, Item> posts) {
        while (posts.size() > MAX_REMEMBERED) {
            Item newest = null;
            for (Item item : posts.values()) if (newest == null || item.postedSeconds > newest.postedSeconds) newest = item;
            posts.remove(newest.id);
        }
    }

    /** [account]'s posts, read from the store the first time they're asked for. Guarded by OldPostsCleanup.class. */
    private static Map<String, Item> loaded(String account) {
        if (!account.equals(cachedAccount)) {
            // Another account's change still waiting goes to the store first, under its own account.
            if (dirty && cachedAccount != null) env.store().savePosts(cachedAccount, new ArrayList<>(CACHE.values()));
            dirty = false;
            CACHE.clear();
            for (Item item : env.store().posts(account)) if (deletable(item)) CACHE.put(item.id, item);
            cachedAccount = account;
        }
        return CACHE;
    }

    /** The list deleted [id] for [account] by hand, so a scheduled run never sends it again. Never throws. */
    public static void gone(@Nullable String account, String id) {
        try {
            if (account != null && env.on()) forget(account, id);
        } catch (Throwable failure) {
            HookStatus.threw(OwnPosts.FAMILY, OwnPosts.HOOK, failure);
        }
    }

    private static void forget(String account, String id) {
        synchronized (OldPostsCleanup.class) {
            if (loaded(account).remove(id) == null) return;
            dirty = true;
        }
        saveSoon();
    }

    /** Writes the remembered posts on the background thread, one write for any number of changes. */
    private static void saveSoon() {
        if (!saveQueued.compareAndSet(false, true)) return;
        env.later(OldPostsCleanup::saveNow);
    }

    private static void saveNow() {
        saveQueued.set(false);
        String account;
        List<Item> posts;
        synchronized (OldPostsCleanup.class) {
            if (!dirty || cachedAccount == null) return;
            account = cachedAccount;
            posts = new ArrayList<>(CACHE.values());
            dirty = false;
        }
        env.store().savePosts(account, posts);
    }

    // ------------------------------------------------------------------ the run

    /** From the application's start in the main process: counts the Facebook screens started. */
    public static void watch(Context context) {
        if (!(context instanceof Application)) return;
        Application application = (Application) context;
        if (watching.get() == application) return;
        application.registerActivityLifecycleCallbacks(new Watcher());
        watching = new WeakReference<>(application);
    }

    static final class Watcher implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, @Nullable Bundle state) { }

        @Override
        public void onActivityStarted(Activity activity) {
            if (started++ == 0) cameToFront();
        }

        @Override public void onActivityResumed(Activity activity) { }
        @Override public void onActivityPaused(Activity activity) { }

        @Override
        public void onActivityStopped(Activity activity) {
            if (started > 0) started--;
        }

        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    /** Facebook came to the front: a check after {@link #START_DELAY_MS}, when the schedule is on. Never throws. */
    public static void cameToFront() {
        try {
            if (!env.on() || running() || !checkQueued.compareAndSet(false, true)) return;
            env.clock().after(START_DELAY_MS, () -> {
                checkQueued.set(false);
                check();
            });
        } catch (Throwable failure) {
            checkQueued.set(false);
            Logger.printException(() -> OwnPosts.FAMILY + ": couldn't plan the old posts cleanup", failure);
        }
    }

    /** Starts today's run for the signed-in account, if it has none yet and something is due. */
    static void check() {
        try {
            Env now = env;
            if (!now.on() || !now.inFront() || running() || handRunning()) return;
            String owner = now.account();
            if (owner == null) return;
            BulkDelete.Clock clock = now.clock();
            long at = clock.now();
            long today = now.today(at);
            List<Item> due;
            synchronized (OldPostsCleanup.class) {
                if (now.store().lastDay(owner) == today) return;
                // The day counts from here, so a run cut short waits for tomorrow.
                now.store().ranOn(owner, today);
                due = due(loaded(owner).values(), at, now.days());
            }
            int cap = now.cap();
            int left = cap - now.tally().used(at);
            if (due.isEmpty() || left <= 0) return;
            if (due.size() > left) due = new ArrayList<>(due.subList(0, left));
            BooleanSupplier approved = () -> now.on() && now.inFront() && owner.equals(now.account());
            BulkDelete.Run run = new BulkDelete.Run(due, item -> {
                if (!approved.getAsBoolean()) throw new CancellationException();
                boolean gone;
                try {
                    gone = now.delete(item, owner, approved);
                } catch (CancellationException stopped) {
                    throw stopped;
                } catch (Exception failure) {
                    // Tried and failed: off the list, so one post can't use the limit up every day.
                    forget(owner, item.id);
                    throw failure;
                }
                forget(owner, item.id);
                return gone;
            }, clock, now.tally(), cap, new BulkDelete.Listener() {
                @Override
                public void progress(Progress progress) {
                }

                @Override
                public void finished(Progress progress, End end) {
                    scheduled = null;
                    Logger.printInfo(() -> OwnPosts.FAMILY + ": old posts cleanup " + end + ", " + progress.deleted
                            + " deleted, " + progress.failed + " failed");
                    if (now.inFront()) now.toast(DeleteOwnPostsScreen.endToast(progress, end));
                }
            }, now.pace());
            scheduled = run;
            now.toast(startToast(due.size()));
            run.start();
        } catch (Throwable failure) {
            Logger.printException(() -> OwnPosts.FAMILY + ": couldn't start the old posts cleanup", failure);
        }
    }

    /** The toast as a run starts: how many old posts it deletes. */
    static String startToast(int count) {
        return L10n.f("Deleting %1$d old posts of yours.", count);
    }

    /** The toast the first time the schedule goes on, where a confirmation would otherwise be. */
    static String firstOnToast() {
        return L10n.t("Old posts now go once a day.");
    }

    /** Whether a scheduled run is going. */
    public static boolean running() {
        BulkDelete.Run run = scheduled;
        return run != null && run.running();
    }

    private static boolean handRunning() {
        BulkDelete.Run run = byHand.get();
        return run != null && run.running();
    }

    /** Ends a scheduled run before its next delete. */
    public static void stop() {
        BulkDelete.Run run = scheduled;
        if (run != null) run.stop();
    }

    /** A run the list started by hand: a scheduled one ends first, and none starts while it goes. */
    public static void byHand(BulkDelete.Run run) {
        byHand = new WeakReference<>(run);
        stop();
    }

    /**
     * The schedule's switch row changed to [on]. The first time it goes on, a toast says what
     * happens; off, a run ends before its next delete and what was remembered is forgotten.
     */
    public static void switched(boolean on) {
        try {
            Env now = env;
            if (on) {
                if (now.store().noticed()) return;
                now.store().notice();
                now.toast(firstOnToast());
                return;
            }
            stop();
            synchronized (OldPostsCleanup.class) {
                CACHE.clear();
                cachedAccount = null;
                dirty = false;
            }
            now.later(() -> now.store().clear());
        } catch (Throwable failure) {
            Logger.printException(() -> OwnPosts.FAMILY + ": couldn't change the old posts cleanup", failure);
        }
    }

    // ------------------------------------------------------------------ the file

    /**
     * The phone's store, a private preferences file: for each account its posts as a JSON array of
     * id, legacy id, kind and posted time, and the day of its last run. Words are never written.
     */
    static final class PrefsStore implements Store {
        private static final String POSTS = "posts:";
        private static final String DAY = "day:";
        private static final String NOTICED = "noticed";

        @Nullable
        private static SharedPreferences file() {
            Context context = Utils.getContext();
            return context == null ? null : context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        }

        @Override
        public List<Item> posts(String account) {
            SharedPreferences file = file();
            String saved = file == null ? null : file.getString(POSTS + account, null);
            List<Item> posts = new ArrayList<>();
            if (saved == null) return posts;
            try {
                JSONArray array = new JSONArray(saved);
                for (int at = 0; at < array.length(); at++) {
                    JSONObject one = array.optJSONObject(at);
                    if (one == null) continue;
                    Kind kind = "SHARE".equals(one.optString("k")) ? Kind.SHARE
                            : "POST".equals(one.optString("k")) ? Kind.POST : null;
                    if (kind == null) continue;
                    Item item = new Item(one.optString("i"), one.optString("l"), kind, one.optLong("t"), null);
                    if (deletable(item)) posts.add(item);
                }
            } catch (JSONException damaged) {
                Logger.printInfo(() -> OwnPosts.FAMILY + ": the old posts list was unreadable and starts again");
            }
            return posts;
        }

        @Override
        public void savePosts(String account, List<Item> posts) {
            SharedPreferences file = file();
            if (file == null) return;
            JSONArray array = new JSONArray();
            try {
                for (Item item : posts) {
                    array.put(new JSONObject().put("i", item.id).put("l", item.legacyId)
                            .put("k", item.kind.name()).put("t", item.postedSeconds));
                }
            } catch (JSONException failure) {
                return;
            }
            SharedPreferences.Editor edit = file.edit();
            if (posts.isEmpty()) edit.remove(POSTS + account);
            else edit.putString(POSTS + account, array.toString());
            edit.apply();
        }

        @Override
        public long lastDay(String account) {
            SharedPreferences file = file();
            return file == null ? 0L : file.getLong(DAY + account, 0L);
        }

        @Override
        public void ranOn(String account, long day) {
            SharedPreferences file = file();
            if (file != null) file.edit().putLong(DAY + account, day).apply();
        }

        @Override
        public boolean noticed() {
            SharedPreferences file = file();
            return file != null && file.getBoolean(NOTICED, false);
        }

        @Override
        public void notice() {
            SharedPreferences file = file();
            if (file != null) file.edit().putBoolean(NOTICED, true).apply();
        }

        @Override
        public void clear() {
            SharedPreferences file = file();
            if (file == null) return;
            SharedPreferences.Editor edit = file.edit();
            for (Iterator<String> keys = file.getAll().keySet().iterator(); keys.hasNext(); ) {
                String key = keys.next();
                if (key.startsWith(POSTS) || key.startsWith(DAY)) edit.remove(key);
            }
            edit.apply();
        }
    }
}
