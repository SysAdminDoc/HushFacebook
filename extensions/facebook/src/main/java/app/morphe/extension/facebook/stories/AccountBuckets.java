/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import android.content.Context;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.facebook.misc.ViewerAccount;
import app.morphe.extension.shared.Utils;

/**
 * One kind of {@link SeenBuckets} for every Facebook account signed in here, each in a file of its
 * own ({@link ViewerAccount}). Ask {@link #get} each time: the answer changes with the account.
 */
final class AccountBuckets {
    private final String file;
    private final int max;
    private final long keepMs;
    /** By the ending of the account's file name. Guarded by this. */
    private final Map<String, SeenBuckets> byAccount = new HashMap<>();
    /** Set while {@link #clearAll} has nothing to do: no account's got anything since. */
    private volatile boolean cleared;
    /** Stands in while no account is known: it answers nothing, and what it's told waits for the account. */
    private final SeenBuckets waiting = new SeenBuckets(null) {
        @Nullable @Override String newestWatched(String bucketId, long now) {
            return null;
        }

        @Override void watched(String bucketId, String newestStory, long now) {
            ViewerAccount.whenKnown(account -> of(account).watched(bucketId, newestStory, now));
        }

        @Override void forgetPicturesFor(@Nullable String story, long now) {
            ViewerAccount.whenKnown(account -> of(account).forgetPicturesFor(story, now));
        }

        @Override void forget(String bucketId, long now) {
            ViewerAccount.whenKnown(account -> of(account).forget(bucketId, now));
        }

        @Override void clear() {
            ViewerAccount.whenKnown(account -> of(account).clear());
        }

        @Override boolean isEmpty(long now) {
            return true;
        }

        @Override int size(long now) {
            return 0;
        }
    };

    /** Buckets in the preferences file [file], at most [max] of them, each for [keepMs]. */
    AccountBuckets(String file, int max, long keepMs) {
        this.file = file;
        this.max = max;
        this.keepMs = keepMs;
    }

    /** The signed-in account's, or null without a context. Don't call it under a lock. */
    @Nullable
    SeenBuckets get() {
        if (Utils.getContext() == null) return null;
        String account = ViewerAccount.current();
        return account == null ? waiting : of(account);
    }

    private synchronized SeenBuckets of(String account) {
        SeenBuckets kept = byAccount.get(account);
        if (kept == null) {
            kept = new SeenBuckets(Utils.getContext().getSharedPreferences(file + account, Context.MODE_PRIVATE), max, keepMs) {
                @Override void watched(String bucketId, String newestStory, long now) {
                    cleared = false;
                    super.watched(bucketId, newestStory, now);
                }
            };
            byAccount.put(account, kept);
        }
        return kept;
    }

    /** Empties every account's, and answers how many buckets they held. Don't call it under a lock. */
    int clearAll(long now) {
        if (cleared || Utils.getContext() == null) return 0;
        // First, so a bucket that lands meanwhile has the next call empty them again.
        cleared = true;
        int held = 0;
        for (String account : ViewerAccount.all()) {
            SeenBuckets kept = of(account);
            int size = kept.size(now);
            if (size > 0) kept.clear();
            held += size;
        }
        return held;
    }

    /** Forgets what was read, as a fresh start of the app would. For tests. */
    synchronized void reset() {
        cleared = false;
        byAccount.clear();
    }
}
