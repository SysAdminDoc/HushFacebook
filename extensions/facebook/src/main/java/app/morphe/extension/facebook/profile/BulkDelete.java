/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The engine behind Delete your posts (#635): what a run may delete and how fast.
 *
 * <p>A run takes a copy of the list you read and waits before each call, including the first: a
 * few seconds drawn again each time ({@link #natural}), so the deletes don't keep a beat no person
 * taps in. Every attempt counts, even a failure or opening Facebook's confirmation for one item.
 * That confirmation ends the run without claiming the item was deleted. Stop cancels the next call.
 */
public final class BulkDelete {
    /** The shortest wait between two deletes, about what a person tapping through the menus takes. */
    public static final long PACE_MS = 3_000L;

    /** How much longer than {@link #PACE_MS} a wait can be: 3 to 6 seconds in all. */
    static final long PACE_SPREAD_MS = 3_000L;

    /** The daily limit when the Deletes a day row is blank. */
    public static final int DEFAULT_CAP = 50;

    /** The most the Deletes a day row takes. */
    public static final int MAX_CAP = DEFAULT_CAP;
    private static final int CAUTIOUS_CAP = 25;
    private static final long CAUTIOUS_PACE_MS = 5_000L;
    /** After a refusal, 5 to 9 seconds. */
    private static final long CAUTIOUS_SPREAD_MS = 4_000L;

    /** What an item is. */
    public enum Kind {
        /** Something you posted yourself. */
        POST,
        /** Someone else's post you shared. */
        SHARE,
        /** A comment you wrote. */
        COMMENT,
        /** A story from the signed-in account's archive. */
        ARCHIVE;

        public boolean needsReview() {
            return this == COMMENT || this == ARCHIVE;
        }
    }

    /** One thing of yours the list can show and a run can delete. */
    public static final class Item {
        /** Facebook's id for it: a story's or a comment's. */
        public final String id;
        /** A post's legacy API id, which Facebook's story delete takes beside its id, or null. */
        @Nullable
        public final String legacyId;
        public final Kind kind;
        /** When it was posted, in seconds, or 0 when it didn't say. */
        public final long postedSeconds;
        /** The start of its words, for the list, or empty. */
        public final String preview;
        /** The name of the icon Facebook shows for who can see it ({@link PostAudience}), or null when it didn't say. */
        @Nullable
        public final String audience;

        public Item(String id, @Nullable String legacyId, Kind kind, long postedSeconds, @Nullable String preview) {
            this(id, legacyId, kind, postedSeconds, preview, null);
        }

        public Item(String id, @Nullable String legacyId, Kind kind, long postedSeconds, @Nullable String preview,
                    @Nullable String audience) {
            this.id = id;
            this.legacyId = legacyId;
            this.kind = kind;
            this.postedSeconds = Math.max(0L, postedSeconds);
            this.preview = preview == null ? "" : preview;
            this.audience = audience;
        }

        /** Whether [other] is this post saying the same things, so a list read with one stands for the other. */
        boolean same(@Nullable Item other) {
            return other != null && id.equals(other.id) && Objects.equals(legacyId, other.legacyId) && kind == other.kind
                    && postedSeconds == other.postedSeconds && preview.equals(other.preview)
                    && Objects.equals(audience, other.audience);
        }

        /** The same post once [audience] can see it. */
        Item seenBy(PostAudience audience) {
            return new Item(id, legacyId, kind, postedSeconds, preview, audience.icon);
        }

        @Override
        public String toString() {
            // Never the id or the words: an item can end up in a log line.
            return "Item(" + kind + ", posted " + (postedSeconds > 0 ? "known" : "unknown") + ")";
        }
    }

    /**
     * Which items the list shows: by kind, and posted on or after [fromSeconds] and before
     * [untilSeconds] (each 0 for no bound). An item that doesn't say when it was posted shows only
     * when neither bound is set.
     */
    public static final class Filter {
        public final Set<Kind> kinds;
        public final long fromSeconds;
        public final long untilSeconds;

        public Filter(Collection<Kind> kinds, long fromSeconds, long untilSeconds) {
            this.kinds = kinds.isEmpty() ? Collections.<Kind>emptySet()
                    : Collections.unmodifiableSet(EnumSet.copyOf(kinds));
            this.fromSeconds = Math.max(0L, fromSeconds);
            this.untilSeconds = Math.max(0L, untilSeconds);
        }

        /** Every kind, any date. */
        public static Filter everything() {
            return new Filter(EnumSet.allOf(Kind.class), 0L, 0L);
        }

        public boolean matches(Item item) {
            if (!kinds.contains(item.kind)) return false;
            if (fromSeconds == 0L && untilSeconds == 0L) return true;
            if (item.postedSeconds <= 0L) return false;
            if (fromSeconds > 0L && item.postedSeconds < fromSeconds) return false;
            return untilSeconds <= 0L || item.postedSeconds < untilSeconds;
        }

        /** The items that match, in the order given. */
        public List<Item> pick(Collection<Item> items) {
            List<Item> picked = new ArrayList<>();
            for (Item item : items) {
                if (item != null && matches(item)) picked.add(item);
            }
            return picked;
        }
    }

    /** How long a run waits before its next delete. */
    public interface Pace {
        /** The wait in milliseconds; [cautious] once Facebook refused a delete today. */
        long next(boolean cautious);
    }

    /** Every wait the shortest one, for tests that count the seconds. */
    public static final Pace STEADY = cautious -> cautious ? CAUTIOUS_PACE_MS : PACE_MS;

    /**
     * A new wait before each delete, drawn evenly from 3 to 6 seconds, or from 5 to 9 once Facebook
     * refused a delete today. Never shorter than {@link #STEADY}'s.
     */
    public static Pace natural(Random random) {
        return cautious -> cautious ? CAUTIOUS_PACE_MS + random.nextInt((int) CAUTIOUS_SPREAD_MS + 1)
                : PACE_MS + random.nextInt((int) PACE_SPREAD_MS + 1);
    }

    /** {@link #natural(Random)} with a random source of its own. */
    public static Pace natural() {
        return natural(new Random());
    }

    /** Time, and running a step later. Tests hand in a fake one. */
    public interface Clock {
        long now();

        void after(long delayMs, Runnable step);
    }

    /** True for a completed post delete or a single native prompt. Cancellation means no dispatch. */
    public interface Deleter {
        boolean delete(Item item) throws Exception;
    }

    /** How many deletes were sent today, and one more. */
    public interface Tally {
        int used(long now);

        void add(long now);

        void undo(long now);

        boolean warned(long now);

        void warn(long now);
    }

    /** Where a run reports, on the thread the run steps on. */
    public interface Listener {
        void progress(Progress progress);

        void finished(Progress progress, End end);
    }

    /** Why a run ended. */
    public enum End {
        /** Every item in the list was tried. */
        DONE,
        /** Stop was tapped. */
        STOPPED,
        /** The day's limit was used up first. */
        CAP,
        /** The user must finish the deletion in Facebook. */
        REVIEW
    }

    /** Where a run is. */
    public static final class Progress {
        public final int total;
        public final int deleted;
        public final int failed;
        public final int cap;

        public Progress(int total, int deleted, int failed, int cap) {
            this.total = total;
            this.deleted = deleted;
            this.failed = failed;
            this.cap = cap;
        }

        /** Items tried so far. */
        public int tried() {
            return deleted + failed;
        }
    }

    private BulkDelete() {
    }

    /** [now]'s calendar day in [zone] as yyyymmdd. */
    public static long day(long now, TimeZone zone) {
        Calendar calendar = Calendar.getInstance(zone);
        calendar.setTimeInMillis(now);
        return calendar.get(Calendar.YEAR) * 10_000L + (calendar.get(Calendar.MONTH) + 1) * 100L
                + calendar.get(Calendar.DAY_OF_MONTH);
    }

    /** The daily limit from the Deletes a day row's digits: {@link #DEFAULT_CAP} for blank or anything that isn't 1 to {@link #MAX_CAP}. */
    public static int cap(@Nullable String saved) {
        if (saved == null) return DEFAULT_CAP;
        String digits = saved.trim();
        if (digits.isEmpty() || digits.length() > 3) return DEFAULT_CAP;
        for (int at = 0; at < digits.length(); at++) {
            if (digits.charAt(at) < '0' || digits.charAt(at) > '9') return DEFAULT_CAP;
        }
        int cap = Integer.parseInt(digits);
        return cap < 1 || cap > MAX_CAP ? DEFAULT_CAP : cap;
    }

    /** One run over the list you read. */
    public static final class Run {
        private final List<Item> items;
        private final Deleter deleter;
        private final Clock clock;
        private final Tally tally;
        private final int configuredCap;
        private volatile int cap;
        private final Listener listener;
        private final Pace pace;
        private final AtomicBoolean started = new AtomicBoolean();
        private final AtomicBoolean ended = new AtomicBoolean();
        private volatile boolean stopped;
        /** A delete is out with Facebook, so Stop lets it finish and the run ends after it. */
        private volatile boolean inFlight;
        private int next;
        /** Written by the run's steps only; read by a Stop from another thread. */
        private volatile int deleted;
        private volatile int failed;

        /** A run that waits a {@link #natural()} pause before each delete. */
        public Run(List<Item> reviewed, Deleter deleter, Clock clock, Tally tally, int cap, Listener listener) {
            this(reviewed, deleter, clock, tally, cap, listener, natural());
        }

        /** [reviewed] is copied: a list that changes after this never reaches the run. */
        public Run(List<Item> reviewed, Deleter deleter, Clock clock, Tally tally, int cap, Listener listener, Pace pace) {
            this.pace = pace;
            this.items = Collections.unmodifiableList(new ArrayList<>(reviewed));
            this.deleter = deleter;
            this.clock = clock;
            this.tally = tally;
            this.configuredCap = Math.min(MAX_CAP, Math.max(1, cap));
            this.cap = configuredCap;
            this.listener = listener;
        }

        /** Leave time for Stop before the first dispatch too. A run starts only once. */
        public void start() {
            if (!started.compareAndSet(false, true)) return;
            schedule();
        }

        private boolean refreshLimit(long now) {
            boolean cautious = tally.warned(now);
            cap = cautious ? Math.min(configuredCap, CAUTIOUS_CAP) : configuredCap;
            return cautious;
        }

        private void schedule() {
            boolean cautious = refreshLimit(clock.now());
            long wait = Math.max(0L, pace.next(cautious));
            clock.after(wait, () -> step(cautious, wait));
        }

        /**
         * Ends the run before its next delete. A delete already sent finishes first, and the run
         * ends right after it, counted.
         */
        public void stop() {
            stopped = true;
            if (!inFlight) end(End.STOPPED);
        }

        public boolean running() {
            return started.get() && !ended.get();
        }

        public int total() {
            return items.size();
        }

        /** [waited] is how long this step has waited since the last one, [waitedCautiously] whether that was a cautious pause. */
        private synchronized void step(boolean waitedCautiously, long waited) {
            if (ended.get()) return;
            if (next >= items.size()) {
                end(End.DONE);
                return;
            }
            // A dismissed list's last request can fail while this step waits on the shared worker.
            long now = clock.now();
            boolean cautious = refreshLimit(now);
            if (tally.used(now) >= cap) {
                end(End.CAP);
                return;
            }
            if (cautious && !waitedCautiously) {
                // A refusal came during a normal pause: wait on until a cautious one has gone by.
                long more = Math.max(0L, pace.next(true) - waited);
                clock.after(more, () -> step(true, waited + more));
                return;
            }
            inFlight = true;
            // Stop may have come between the checks above and the flag: it ended the run, so no delete.
            if (stopped) {
                inFlight = false;
                end(End.STOPPED);
                return;
            }
            Item item = items.get(next++);
            boolean gone;
            try {
                tally.add(now);
                gone = deleter.delete(item);
            } catch (CancellationException lostApproval) {
                tally.undo(now);
                inFlight = false;
                end(End.STOPPED);
                return;
            } catch (Throwable failure) {
                gone = false;
            }
            if (item.kind.needsReview() && gone) {
                end(End.REVIEW);
                inFlight = false;
                return;
            }
            // Counted before the flag drops, so a Stop that ends the run from here on counts it.
            if (gone) deleted++;
            else {
                failed++;
                // The helper doesn't distinguish a warning from another refusal. Be conservative.
                tally.warn(now);
                cap = Math.min(cap, CAUTIOUS_CAP);
            }
            inFlight = false;
            listener.progress(progress());
            if (stopped || item.kind.needsReview()) {
                end(End.STOPPED);
                return;
            }
            if (next >= items.size()) {
                end(End.DONE);
                return;
            }
            schedule();
        }

        private Progress progress() {
            return new Progress(items.size(), deleted, failed, cap);
        }

        private void end(End end) {
            if (!ended.compareAndSet(false, true)) return;
            listener.finished(progress(), end);
        }
    }

    /**
     * The day's count kept in a [Store], by calendar day in [zone]: a new day starts again at 0.
     */
    public static final class DayTally implements Tally {
        /** Where the day and its count are kept. */
        public interface Store {
            long day();

            int count();

            void save(long day, int count);

            /** Other users of the daily counter have no warning state. */
            default long warningDay() { return 0L; }

            default void warn(long today) { }
        }

        private final Store store;
        private final TimeZone zone;

        public DayTally(Store store, TimeZone zone) {
            this.store = store;
            this.zone = zone;
        }

        /** [now]'s calendar day as yyyymmdd. */
        long dayOf(long now) {
            return day(now, zone);
        }

        @Override
        public synchronized int used(long now) {
            return store.day() == dayOf(now) ? Math.max(0, store.count()) : 0;
        }

        @Override
        public synchronized void add(long now) {
            long today = dayOf(now);
            int count = store.day() == today ? Math.max(0, store.count()) : 0;
            store.save(today, count + 1);
        }

        @Override
        public synchronized void undo(long now) {
            long day = dayOf(now);
            if (store.day() == day && store.count() > 0) store.save(day, store.count() - 1);
        }

        @Override
        public boolean warned(long now) {
            return store.warningDay() == dayOf(now);
        }

        @Override
        public void warn(long now) {
            store.warn(dayOf(now));
        }
    }
}
