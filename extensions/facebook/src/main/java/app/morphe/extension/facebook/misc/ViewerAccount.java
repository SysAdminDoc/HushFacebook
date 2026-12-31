/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

import app.morphe.extension.facebook.feed.SeenPosts;
import app.morphe.extension.facebook.settings.SettingsStatus;
import app.morphe.extension.facebook.stories.StorySeen;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Which Facebook account is signed in, for the lists kept on the phone of what you've seen and
 * watched, so two accounts in one app each have their own.
 *
 * <p>A list's file name ends in {@link #current}. The first account ever seen here gets nothing
 * added, so it goes on with the files that held every account's list before, and no file is moved or
 * copied for it: they're whole at every moment. Which account that is goes in {@link #FILE} in one
 * step before a list is read. Any other account's files end in a short salted hash of its id. The
 * id itself is never kept, logged or reported, and neither is the hash.
 *
 * <p>The account is Facebook's own answer, asked at most once a second and after a screen comes or
 * goes, never for each post. While nobody is signed in the last one stays, so a late event is never
 * filed under the next. Before the first is known {@link #current} is null: a list then answers
 * nothing, and what should go on it waits in {@link #whenKnown}. In a build without Facebook's
 * lookup there's one list for every account.
 *
 * <p>Facebook's lookup is never called under a lock of ours. A list asks for the account before it
 * takes its own.
 */
public final class ViewerAccount {
    /** The preferences file with the first account's hash, the salt, and the endings of the others. */
    static final String FILE = "hushfacebook_history_accounts";
    private static final String FIRST = "first";
    private static final String SALT = "salt";
    /** The ending of the account signed in last, for {@link #currentOrLast}. */
    private static final String LAST = "last";
    /** What an ending starts with, and no other key in {@link #FILE} does. */
    private static final String ENDING = "_";

    /** The id Facebook's session has while nobody is signed in. */
    private static final String NOBODY = "0";

    static final long LOOK_EVERY_MS = 1_000;

    /** How many things wait for the account at most. The oldest goes first. */
    static final int MOST_WAITING = 200;

    private static final class Known {
        final String ending;
        /** Facebook keeps one session object for an account, so the same one needs no second read. */
        final WeakReference<Object> session;

        Known(String ending, Object session) {
            this.ending = ending;
            this.session = new WeakReference<>(session);
        }
    }

    /** Stands in for the patched lookup. Tests only. */
    @Nullable static volatile Function<Context, Object> lookupForTests;

    private static final Object LOCK = new Object();
    @Nullable private static volatile Known known;
    /** When Facebook is asked again, by SystemClock.elapsedRealtime. */
    private static volatile long nextLook;
    /** Set when Facebook's lookup can't be linked at all, which is the same as a build without it. */
    private static volatile boolean unusable;
    /** What the last failed look threw, by its class name, for the report. */
    @Nullable private static volatile String failed;
    /** Each look's number, so a slow one can't undo a later one's answer. Guarded by LOCK. */
    private static int looks, answered;
    /** Set while {@link #FIRST} isn't on disk yet. Guarded by LOCK. */
    private static boolean unsaved;
    /** What waits for the first account, oldest first. Guarded by LOCK. */
    private static final Deque<Consumer<String>> waiting = new ArrayDeque<>();
    /** How long after the process started the account was first asked for and first known, or -1. */
    private static volatile long askedMs = -1, knownMs = -1;

    private ViewerAccount() {
    }

    /**
     * What the signed-in account's file names end in, empty for the first account and in a build
     * without the lookup. Null while no account is known yet. Don't call it under a lock.
     */
    @Nullable
    public static String current() {
        if (!perAccount()) return "";
        if (SystemClock.elapsedRealtime() >= nextLook) look();
        if (unusable) return "";
        Known now = known;
        return now == null ? null : now.ending;
    }

    /**
     * {@link #current}, or before this run knows anyone, the account that was signed in last, whose
     * lists they are. For what the user asks for by hand, which has to be done when it says it is.
     * Don't call it under a lock.
     */
    public static String currentOrLast() {
        String now = current();
        if (now != null) return now;
        Context context = Utils.getContext();
        return context == null ? "" : context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(LAST, "");
    }

    /** Hands {@link #current} to [then], at once or as soon as the first account is known. */
    public static void whenKnown(Consumer<String> then) {
        String ending = current();
        if (ending == null) {
            synchronized (LOCK) {
                Known now = known;
                if (now == null && !unusable) {
                    if (waiting.size() >= MOST_WAITING) waiting.poll();
                    waiting.add(then);
                    return;
                }
                ending = now == null ? "" : now.ending;
            }
        }
        then.accept(ending);
    }

    /** The endings of every account seen here, the first account's empty one included. */
    public static List<String> all() {
        List<String> endings = new ArrayList<>();
        endings.add("");
        Context context = Utils.getContext();
        if (context == null) return endings;
        for (String key : context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getAll().keySet()) {
            if (key.startsWith(ENDING)) endings.add(key);
        }
        return endings;
    }

    /**
     * From the activity callbacks: one of Facebook's screens came or went, as they do when you switch
     * accounts, so the next question asks Facebook again. Asked right here while something waits.
     * Never throws.
     */
    public static void screenChanged() {
        nextLook = 0;
        boolean anyWaiting;
        synchronized (LOCK) {
            anyWaiting = !waiting.isEmpty();
        }
        if (anyWaiting) current();
    }

    private static boolean perAccount() {
        return !unusable && (lookupForTests != null || patched());
    }

    /** Asks Facebook who's signed in. Signed out, or when it can't say, the last account stays. */
    private static void look() {
        nextLook = SystemClock.elapsedRealtime() + LOOK_EVERY_MS;
        int number;
        boolean saved;
        synchronized (LOCK) {
            number = ++looks;
            saved = !unsaved;
            if (askedMs < 0) askedMs = sinceStart();
        }
        List<Consumer<String>> due;
        String ending;
        try {
            Context context = Utils.getContext();
            if (context == null) return;
            Function<Context, Object> forTests = lookupForTests;
            Object session = forTests != null ? forTests.apply(context) : userSession(context);
            Known before = known;
            if (session != null && saved && before != null && before.session.get() == session) return;
            String id = StorySeen.account(session);
            if (id == null || NOBODY.equals(id)) return;
            synchronized (LOCK) {
                if (number < answered) return;
                answered = number;
                ending = endingOf(context, id);
                SharedPreferences accounts = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
                if (!ending.equals(accounts.getString(LAST, ""))) accounts.edit().putString(LAST, ending).apply();
                known = new Known(ending, session);
                if (knownMs < 0) knownMs = sinceStart();
                due = takeWaiting();
            }
        } catch (LinkageError missing) {
            failed = missing.getClass().getSimpleName();
            synchronized (LOCK) {
                if (known != null) return;
                unusable = true;
                ending = "";
                due = takeWaiting();
            }
        } catch (Throwable failure) {
            failed = failure.getClass().getSimpleName();
            return;
        }
        for (Consumer<String> then : due) {
            try {
                then.accept(ending);
            } catch (Throwable failure) {
                Logger.printDebug(() -> "Lists for each account: something that waited failed: "
                        + failure.getClass().getSimpleName());
            }
        }
    }

    private static List<Consumer<String>> takeWaiting() {
        if (waiting.isEmpty()) return Collections.emptyList();
        List<Consumer<String>> due = new ArrayList<>(waiting);
        waiting.clear();
        return due;
    }

    /**
     * The ending for the account [id]. The first one ever is written down before anything is read or
     * kept under it, in one write Android does whole or not at all, so a process ended half way leaves
     * the older lists as they were for the same account to take next time.
     */
    private static String endingOf(Context context, String id) {
        SharedPreferences accounts = context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        String salt = accounts.getString(SALT, null);
        String first = accounts.getString(FIRST, null);
        if (salt == null || first == null) {
            salt = UUID.randomUUID().toString();
            first = SeenPosts.hash(salt + id);
            unsaved = true;
        }
        if (unsaved) unsaved = !accounts.edit().putString(SALT, salt).putString(FIRST, first).commit();
        String hash = SeenPosts.hash(salt + id);
        if (hash.equals(first)) return "";
        String ending = ENDING + hash;
        if (!accounts.contains(ending)) accounts.edit().putBoolean(ending, true).commit();
        return ending;
    }

    private static long sinceStart() {
        return Math.max(0, SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime());
    }

    /** The diagnostic report's line on whether the lists are per account, never which account. */
    public static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override public String title() {
            return "LISTS FOR EACH ACCOUNT";
        }

        @Override public List<String> lines() {
            return SettingsStatus.seenPosts() || SettingsStatus.resumeLongVideos() || SettingsStatus.storySeen()
                    || SettingsStatus.suggestedStories() ? Collections.singletonList(line()) : Collections.emptyList();
        }
    };

    /** How long after Facebook started the account was known, and whether each has its own lists. */
    static String line() {
        String why = failed == null ? "" : " (" + failed + ")";
        if (!perAccount()) return "No, one list for every account: no lookup of who's signed in" + why;
        if (askedMs < 0) return "Yes, nothing has asked who's signed in yet";
        if (knownMs < 0) return "Yes, but nobody known yet, first asked " + askedMs + " ms after start" + why;
        return "Yes, known " + knownMs + " ms after start, first asked at " + askedMs + " ms" + why;
    }

    /** Forgets what this run knows, as a fresh start of the app would. The file stays. For tests. */
    static void restartForTests() {
        synchronized (LOCK) {
            known = null;
            waiting.clear();
            unsaved = false;
            answered = looks;
        }
        nextLook = 0;
        unusable = false;
        failed = null;
        askedMs = -1;
        knownMs = -1;
    }

    // ------------------------------------------------------------------ what the patch fills in

    /** Filled in by the patch: whether this build has Facebook's session lookup. */
    public static boolean patched() {
        return false;
    }

    /** Filled in by the patch: Facebook's lookup of the signed-in FbUserSession for a Context. */
    @Nullable
    public static Object userSession(Context context) {
        return null;
    }
}
