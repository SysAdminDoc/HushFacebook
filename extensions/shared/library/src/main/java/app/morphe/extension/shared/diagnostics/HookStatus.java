/*
 * Modified for Hushfacebook (Facebook), 2026.
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.extension.shared.diagnostics;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What each hook family found in this Facebook build, and what it did not.
 *
 * <p>The patches attach to code Facebook renames on every release, and a hook that no longer
 * finds its anchor fails quietly: the switch still reads on and the thing it promises simply
 * does not happen. Nothing told anyone, so the lookups report here and the Diagnostics screen
 * shows a family at a time.
 *
 * <p>Only lookups the caller has no fallback for belong here. Most readers try a getter and
 * then a field, or several shapes of row in turn, and expect most of those to miss. Neither
 * does a condition that varies from row to row: this says whether a build is broken, and a
 * single comment cell that came up without its thumbs down is not that.
 *
 * <p>Reporting runs on the layout callback of a scrolling feed, several times per pass, so an
 * answer already known has to cost a hash lookup and nothing else. No lock is taken on a
 * repeat, and the wording of a miss is composed only on the call that records it.
 */
public final class HookStatus {
    /** Enough detail to describe a broken build; past this a family says it stopped counting. */
    private static final int MAX_ENTRIES_PER_FAMILY = 200;
    /** Named counts a family keeps; a caller has a handful of fixed ones, never a growing set. */
    private static final int MAX_COUNTS_PER_FAMILY = 24;
    /** Serializes first observations with diagnostic snapshot, clear, and restore. */
    private static final Object STATE_LOCK = new Object();

    /** One immutable miss keeps the raw dedupe key and its displayed detail inseparable. */
    private static final class Miss {
        final String key;
        final String detail;
        /** A lookup that found several candidates and took none, rather than one that found none. */
        final boolean ambiguous;

        Miss(String key, String detail, boolean ambiguous) {
            this.key = key;
            this.detail = detail;
            this.ambiguous = ambiguous;
        }
    }

    private static final class Family {
        /** Raw names, so the hot path compares what the caller already holds. */
        final Set<String> bound = ConcurrentHashMap.newKeySet();
        final Set<String> missed = ConcurrentHashMap.newKeySet();
        /** Raw key and displayed detail together, in the order misses arrived. */
        final List<Miss> order = new CopyOnWriteArrayList<>();
        /** How many times a hook of this family ran, whatever it then found. */
        final AtomicLong invoked = new AtomicLong();
        /** What a hook decided, counted under the caller's fixed names, in the order first counted. */
        final ConcurrentHashMap<String, AtomicLong> counts = new ConcurrentHashMap<>();
        final List<String> countOrder = new CopyOnWriteArrayList<>();
        volatile boolean truncated;
        volatile boolean boundTruncated;

        int ambiguousCount() {
            int count = 0;
            for (Miss miss : order) {
                if (miss.ambiguous) count++;
            }
            return count;
        }
    }

    // Declared as the class rather than Map: putIfAbsent on the Map interface is an API 24
    // default method, and ConcurrentHashMap has carried its own since API 1.
    private static final ConcurrentHashMap<String, Family> FAMILIES = new ConcurrentHashMap<>();
    /**
     * Bumped whenever the row is emptied.
     *
     * <p>A caller that reports something once a session, rather than relying on the dedupe here,
     * has no other way to notice that a diagnostic clear threw its report away: it would stay
     * quiet and the exported report would call a broken build healthy.
     */
    private static volatile long generation;
    /** Families in the order the app first touched them; the map does not keep that. */
    private static final List<String> SEEN = new CopyOnWriteArrayList<>();

    /** What a screen's line says when the code reached it and didn't recognize what Facebook served. */
    public static final String UNKNOWN_FORM = "unknown";

    /**
     * The forms each screen came in, by screen, in the order first seen (#774, #772, #701, #691,
     * #724). Facebook builds most of those screens once a session, so a diagnostic clear keeps them.
     */
    private static final ConcurrentHashMap<String, CopyOnWriteArrayList<String>> FORMS = new ConcurrentHashMap<>();

    /** A deep copy used by the diagnostic clear row's one-tap undo. */
    public static final class Snapshot {
        private final List<FamilySnapshot> families;

        private Snapshot(List<FamilySnapshot> families) {
            this.families = families;
        }

        public boolean isEmpty() {
            return families.isEmpty();
        }
    }

    private static final class FamilySnapshot {
        final String name;
        final List<String> bound;
        final List<Miss> misses;
        final long invoked;
        final List<String> countNames;
        final List<Long> countValues = new ArrayList<>();
        final boolean truncated;
        final boolean boundTruncated;

        FamilySnapshot(String name, Family family) {
            this.name = name;
            this.bound = new ArrayList<>(family.bound);
            this.misses = new ArrayList<>(family.order);
            this.invoked = family.invoked.get();
            this.countNames = new ArrayList<>(family.countOrder);
            for (String count : countNames) countValues.add(family.counts.get(count).get());
            this.truncated = family.truncated;
            this.boundTruncated = family.boundTruncated;
        }
    }

    private HookStatus() {
    }

    /** A lookup that found what it wanted. A repeat costs one hash lookup and nothing else. */
    public static void bound(String family, String name) {
        Family entry = FAMILIES.get(family);
        if (entry != null && (entry.boundTruncated || entry.bound.contains(name))) return;
        synchronized (STATE_LOCK) {
            entry = family(family);
            if (entry.boundTruncated || entry.bound.contains(name)) return;
            if (entry.bound.size() < MAX_ENTRIES_PER_FAMILY) entry.bound.add(name);
            else entry.boundTruncated = true;
        }
    }

    /**
     * A view this build does not have under the id the extension knows it by.
     *
     * <p>An id that stays missing is reported again on every layout pass, so the check comes
     * first and the wording is built only on the pass that records it. Formatting it as an
     * argument would allocate a string per pass and throw it away.
     */
    public static void missingViewId(String family, String name) {
        Family entry = FAMILIES.get(family);
        // The truncated check comes first. Past the cap a key is never added, so without this
        // every later pass would miss the set and rebuild the wording it is not going to use.
        if (entry != null && (entry.truncated || entry.missed.contains(name))) return;
        record(family, name, "view id '" + name + "'");
    }

    /**
     * Removes a view-id miss after the same required view is found later.
     *
     * <p>Android can run a layout listener while an activity is still inflating. A lookup can
     * therefore miss on the first pass and bind on the next one without any Facebook contract
     * having changed. Keeping that first pass forever makes a working build look broken. Only
     * the exact view-id key is removed; member misses and hooks that threw remain evidence.
     */
    public static void recoveredViewId(String family, String name) {
        Family entry = FAMILIES.get(family);
        if (entry == null || !entry.missed.contains(name)) return;
        synchronized (STATE_LOCK) {
            entry = FAMILIES.get(family);
            if (entry == null || !entry.missed.remove(name)) return;
            for (Miss miss : entry.order) {
                if (miss.key.equals(name)) {
                    entry.order.remove(miss);
                    break;
                }
            }
        }
    }

    /** A member the extension asked for by name and this build does not have. */
    public static void missingMember(String family, String kind, String owner, String name) {
        String key = owner + '#' + name;
        Family entry = FAMILIES.get(family);
        if (entry != null && (entry.truncated || entry.missed.contains(key))) return;
        record(family, key, kind + " " + owner + "#" + name);
    }

    /**
     * A hook of this family ran. What it found is reported separately; this says only that
     * Facebook reached it, which is the first thing a report of "the switch is on and nothing
     * happens" needs to know. A repeat costs one hash lookup and one increment.
     *
     * <p>Hooks call this first thing, often before their own guard, so it never throws.
     *
     * <p>The count is close rather than exact across a diagnostic clear. The increment runs
     * outside the state lock, so a run counted in the instant of the clear can land on the family
     * being cleared and be lost. The feed guard and the theme's colour hook come through here on
     * every item they see, and they shouldn't wait on a lock for a number that only has to be
     * close.
     */
    public static void invoked(String family) {
        try {
            Family entry = FAMILIES.get(family);
            if (entry == null) {
                synchronized (STATE_LOCK) {
                    entry = family(family);
                }
            }
            entry.invoked.incrementAndGet();
        } catch (Throwable ignored) {
            // A count that can't be kept is not worth failing the host's call over.
        }
    }

    /**
     * One more of something a hook decided, under a name the caller holds as a constant: a reel
     * sidebar built with its button, or without it and why. It says which way a hook went where
     * nothing else is counted, such as a button that was never drawn and so never tapped (#18).
     *
     * <p>The name is written into the report as it is, so it is fixed text, never anything read
     * from Facebook. A family keeps twenty-four names at most. Like
     * {@link #invoked}, a repeat costs a hash lookup and an increment, and it never throws.
     */
    public static void counted(String family, String what) {
        if (family == null || what == null) return;
        try {
            Family entry = FAMILIES.get(family);
            AtomicLong count = entry == null ? null : entry.counts.get(what);
            if (count == null) {
                synchronized (STATE_LOCK) {
                    count = countLocked(family(family), what);
                }
                if (count == null) return;
            }
            count.incrementAndGet();
        } catch (Throwable ignored) {
            // A count that can't be kept is not worth failing the host's call over.
        }
    }

    /** The counter for [what], made if there is room, or null past the family's limit. */
    private static AtomicLong countLocked(Family entry, String what) {
        AtomicLong count = entry.counts.get(what);
        if (count != null || entry.countOrder.size() >= MAX_COUNTS_PER_FAMILY) return count;
        count = new AtomicLong();
        entry.counts.put(what, count);
        entry.countOrder.add(what);
        return count;
    }

    /**
     * A lookup that needs exactly one match and found several, so the hook took none of them.
     *
     * <p>It is kept apart from a plain miss because the fix is different: a renamed member is
     * found again by its new name, while two candidates mean the rule that picks one no longer
     * tells them apart, and taking either could act on the wrong object.
     */
    public static void ambiguous(String family, String kind, String owner, String name, int candidates) {
        String key = owner + '#' + name + " ambiguous";
        Family entry = FAMILIES.get(family);
        if (entry != null && (entry.truncated || entry.missed.contains(key))) return;
        record(family, key, "a single " + kind + " " + owner + "#" + name + " (found " + candidates + ")",
                "The " + kind + " lookup " + owner + "#" + name + " for " + family + " found " + candidates
                        + " candidates, so the hook took none of them", true);
    }

    /**
     * A hook that found its anchor, ran, and came back out through a catch.
     *
     * <p>This is a different failure from a missing view or a renamed member, and it used to
     * leave no trace at all: the extension logged an exception and returned Facebook's own value,
     * so the export called the family healthy while the feature silently did nothing. It counts
     * as a miss because a hook that threw did not do its job, and the first one is named on the
     * family's line.
     *
     * <p>Keyed by the hook rather than by the exception, so a throw on every share sheet records
     * once and a second hook in the same family still gets its own line.
     */
    public static void threw(String family, String name, Throwable failure) {
        String key = name + " threw";
        Family entry = FAMILIES.get(family);
        if (entry != null && (entry.truncated || entry.missed.contains(key))) return;
        String cause = failure == null ? "an error it could not name" : failure.getClass().getName();
        record(family, key,
                "a working '" + name + "' hook (it threw " + cause + ")",
                "The '" + name + "' hook for " + family + " threw " + cause
                        + ", so Facebook's own behaviour was left alone", false);
    }

    private static void record(String family, String key, String detail) {
        record(family, key, detail, null, false);
    }

    private static void record(String family, String key, String detail, String ownMessage, boolean ambiguous) {
        synchronized (STATE_LOCK) {
            Family entry = family(family);
            if (entry.truncated || entry.missed.contains(key)) return;
            if (entry.missed.size() >= MAX_ENTRIES_PER_FAMILY) {
                entry.truncated = true;
                return;
            }
            entry.missed.add(key);
            entry.order.add(new Miss(key, detail, ambiguous));
        }

        // Never hold STATE_LOCK while Logger enters LogBufferManager. Diagnostic clear takes
        // the buffer lock first and then snapshots this state, so doing both here would deadlock.
        String message = ownMessage == null ? "no " + detail + " for " + family : ownMessage;
        String line = ownMessage == null ? "This Facebook build has " + message : message;
        Logger.printInfo(() -> line);
        LogBufferManager.appendEvent(DiagnosticCategory.PATCH_ERRORS, "HookStatus", "WARN", message);
    }

    private static Family family(String name) {
        Family entry = FAMILIES.get(name);
        if (entry != null) return entry;
        Family created = new Family();
        Family raced = FAMILIES.putIfAbsent(name, created);
        if (raced != null) return raced;
        SEEN.add(name);
        return created;
    }

    /** Every lookup that missed, across every family, first miss first. */
    public static List<String> missing() {
        synchronized (STATE_LOCK) {
            List<String> all = new ArrayList<>();
            for (String name : SEEN) {
                Family entry = FAMILIES.get(name);
                if (entry == null) continue;
                for (Miss miss : entry.order) all.add(name + ": " + miss.detail);
            }
            return all;
        }
    }

    /** What one family looked for and did not find, first miss first. */
    public static List<String> missing(String family) {
        synchronized (STATE_LOCK) {
            Family entry = FAMILIES.get(family);
            List<String> result = new ArrayList<>();
            if (entry != null) {
                for (Miss miss : entry.order) result.add(miss.detail);
            }
            return result;
        }
    }

    /** True once any family has reported a miss, so a caller can say "all bound" cheaply. */
    public static boolean anyMissing() {
        synchronized (STATE_LOCK) {
            for (Family entry : FAMILIES.values()) {
                if (!entry.order.isEmpty()) return true;
            }
            return false;
        }
    }

    /** The families missing something, in the order the app first touched them. */
    public static List<String> familiesMissingSomething() {
        synchronized (STATE_LOCK) {
            List<String> names = new ArrayList<>();
            for (String name : SEEN) {
                Family entry = FAMILIES.get(name);
                if (entry != null && !entry.order.isEmpty()) names.add(name);
            }
            return names;
        }
    }

    /**
     * One line per family it has heard from: how many lookups bound, how many did not, and the
     * first thing that went missing. A family nothing has touched yet says nothing, because a
     * hook that has not run cannot be called broken. A family that stopped counting says so,
     * rather than letting a catastrophically broken build read like a mildly broken one.
     */
    /**
     * One family's line, written as a whole sentence.
     *
     * <p>It used to be five pieces glued together here, and no translation table can hold a
     * fragment: a language that puts the count somewhere else in the sentence had nowhere to
     * go. A bundle with a table sets one of these; a bundle without gets the English below.
     */
    public interface LineWriter {
        String line(String family, long invoked, int found, int ambiguous, int missing, boolean truncated,
                    String firstMiss);
    }

    private static final LineWriter ENGLISH = (family, invoked, found, ambiguous, missing, truncated, firstMiss) -> {
        StringBuilder line = new StringBuilder(family)
                .append(": invoked ").append(invoked).append(", ").append(found).append(" found, ");
        if (ambiguous > 0) line.append(ambiguous).append(" ambiguous, ");
        line.append(missing).append(" missing");
        if (truncated) line.append(", and more it stopped counting");
        // report() names a plain miss first when there is one, so with none missing it is an
        // ambiguous lookup.
        if (firstMiss != null) line.append(missing > 0 ? ". First missing: " : ". First ambiguous: ").append(firstMiss);
        return line.toString();
    };

    private static volatile LineWriter lineWriter;

    /** Set once by a bundle that can translate the line. */
    public static void setLineWriter(LineWriter writer) {
        lineWriter = writer;
    }

    public static List<String> report() {
        return report(null);
    }

    /**
     * One line per family, with {@code pausedMark} on the end of every line whose family reads
     * a setting, or with nothing added when the mark is null.
     */
    public static List<String> report(@Nullable String pausedMark) {
        synchronized (STATE_LOCK) {
            List<String> lines = new ArrayList<>();
            for (String name : SEEN) {
                Family entry = FAMILIES.get(name);
                if (entry == null) continue;
                LineWriter writer = lineWriter;
                int ambiguous = entry.ambiguousCount();
                // The first plain miss is the one to name. An ambiguous lookup recorded before it
                // used to take its place, so the line counted a miss it never named, and with no
                // plain miss at all it said "0 missing. First missing".
                Miss first = null;
                for (Miss miss : entry.order) {
                    if (!miss.ambiguous) {
                        first = miss;
                        break;
                    }
                    if (first == null) first = miss;
                }
                String line = (writer == null ? ENGLISH : writer).line(
                        name,
                        entry.invoked.get(),
                        entry.bound.size(),
                        ambiguous,
                        entry.order.size() - ambiguous,
                        entry.truncated || entry.boundTruncated,
                        first == null ? null : first.detail);
                if (!entry.countOrder.isEmpty()) {
                    StringBuilder counted = new StringBuilder(line).append(". Counted: ");
                    for (int i = 0; i < entry.countOrder.size(); i++) {
                        String count = entry.countOrder.get(i);
                        if (i > 0) counted.append(", ");
                        counted.append(count).append(' ').append(entry.counts.get(count).get());
                    }
                    line = counted.toString();
                }
                lines.add(pausedMark != null && !RUNS_WHILE_PAUSED.contains(name) ? line + pausedMark : line);
            }
            return lines;
        }
    }

    /** Families whose hooks read no setting, so a pause changes nothing for them. */
    private static final Set<String> RUNS_WHILE_PAUSED = Collections.newSetFromMap(new ConcurrentHashMap<>());

    /**
     * Says that this family's hooks take no setting into account. A paused export marks every
     * other family as taking Facebook's own path, and a family that does not has to say so, or the
     * sticker save button reads as switched off while it is on the screen working.
     */
    public static void runsWhilePaused(String family) {
        if (family != null) RUNS_WHILE_PAUSED.add(family);
    }

    /** Takes the state that a diagnostic clear is about to remove. */
    public static Snapshot snapshot() {
        synchronized (STATE_LOCK) {
            return snapshotLocked();
        }
    }

    /** Atomically takes the state a diagnostic clear removes, then starts a new generation. */
    public static Snapshot snapshotAndClear() {
        synchronized (STATE_LOCK) {
            Snapshot snapshot = snapshotLocked();
            FAMILIES.clear();
            SEEN.clear();
            generation++;
            return snapshot;
        }
    }

    /** Which generation of the row this is: it changes every time the row is emptied. */
    public static long generation() {
        return generation;
    }

    private static Snapshot snapshotLocked() {
        List<FamilySnapshot> copy = new ArrayList<>();
        for (String name : SEEN) {
            Family family = FAMILIES.get(name);
            if (family != null) copy.add(new FamilySnapshot(name, family));
        }
        return new Snapshot(copy);
    }

    /**
     * Puts a cleared snapshot before anything learned since the clear.
     *
     * <p>A hook can run again while the row still offers Undo. Keeping those later observations
     * avoids turning Undo into another destructive action. Misses are merged without going
     * through {@link #missingViewId}, because restoring old evidence must not emit new events.
     */
    public static void restore(Snapshot snapshot) {
        if (snapshot == null || snapshot.isEmpty()) return;

        synchronized (STATE_LOCK) {
            List<String> currentOrder = new ArrayList<>(SEEN);
            for (FamilySnapshot saved : snapshot.families) {
                Family current = family(saved.name);
                for (String name : saved.bound) {
                    if (current.bound.contains(name)) continue;
                    if (current.bound.size() < MAX_ENTRIES_PER_FAMILY) current.bound.add(name);
                    else current.boundTruncated = true;
                }

                List<Miss> laterMisses = new ArrayList<>(current.order);
                current.order.clear();
                current.missed.clear();
                for (Miss miss : saved.misses) {
                    if (!current.missed.add(miss.key)) continue;
                    current.order.add(miss);
                }
                for (Miss miss : laterMisses) {
                    if (current.missed.contains(miss.key)) continue;
                    if (current.missed.size() >= MAX_ENTRIES_PER_FAMILY) {
                        current.truncated = true;
                        break;
                    }
                    current.missed.add(miss.key);
                    current.order.add(miss);
                }
                current.truncated |= saved.truncated;
                current.boundTruncated |= saved.boundTruncated;
                // Runs since the clear happened as well as before it, so both are kept, bar one
                // counted in the instant of the clear itself (see invoked()).
                current.invoked.addAndGet(saved.invoked);
                // Counts too. Names first counted before the clear go back in front of newer ones.
                List<String> laterCounts = new ArrayList<>(current.countOrder);
                current.countOrder.clear();
                for (int i = 0; i < saved.countNames.size(); i++) {
                    String count = saved.countNames.get(i);
                    AtomicLong value = current.counts.get(count);
                    if (value == null) current.counts.put(count, value = new AtomicLong());
                    value.addAndGet(saved.countValues.get(i));
                    current.countOrder.add(count);
                }
                for (String count : laterCounts) {
                    if (current.countOrder.contains(count)) continue;
                    if (current.countOrder.size() >= MAX_COUNTS_PER_FAMILY) current.counts.remove(count);
                    else current.countOrder.add(count);
                }
            }

            // The restored families were observed first. Keep newer families after them.
            SEEN.clear();
            for (FamilySnapshot saved : snapshot.families) {
                if (!SEEN.contains(saved.name)) SEEN.add(saved.name);
            }
            for (String name : currentOrder) {
                if (!SEEN.contains(name)) SEEN.add(name);
            }
        }
    }

    /**
     * Whether a hook of [family] ran this session: one was reached ({@link #invoked}) or counted a
     * decision ({@link #counted}), under the family's own name or a longer name of its own,
     * "[family] (…)", as "Download any story (player sources)" is. A lookup that found what it
     * wanted, or one that missed, is not a run. Never throws.
     */
    public static boolean ran(@Nullable String family) {
        if (family == null) return false;
        try {
            for (Map.Entry<String, Family> entry : FAMILIES.entrySet()) {
                String name = entry.getKey();
                if (!name.equals(family) && !(name.startsWith(family) && name.startsWith(" (", family.length()))) continue;
                Family state = entry.getValue();
                if (state.invoked.get() > 0) return true;
                for (AtomicLong count : state.counts.values()) {
                    if (count.get() > 0) return true;
                }
            }
        } catch (Throwable ignored) {
            // A family that can't be read is said not to have run, which a report then shows.
        }
        return false;
    }

    /**
     * Which form of [screen] Facebook served, as the fixed words the code knows it by, or null when
     * the code reached the screen and didn't recognize what it got. Set where the code already tells
     * the forms apart, with Debug logging on or off, so a report says which one the account had. A
     * repeat costs a hash lookup and a look through a word or two. Never throws.
     */
    public static void screenForm(@Nullable String screen, @Nullable String form) {
        if (screen == null) return;
        try {
            String word = form == null ? UNKNOWN_FORM : form;
            CopyOnWriteArrayList<String> seen = FORMS.get(screen);
            if (seen != null && seen.contains(word)) return;
            if (seen == null) {
                CopyOnWriteArrayList<String> made = new CopyOnWriteArrayList<>();
                seen = FORMS.putIfAbsent(screen, made);
                if (seen == null) seen = made;
            }
            seen.addIfAbsent(word);
        } catch (Throwable ignored) {
            // A form that can't be kept is not worth failing the host's call over.
        }
    }

    /**
     * The forms [screen] came in, in the order first seen: the words recognized, joined, or
     * {@link #UNKNOWN_FORM} when it was reached and none was, or nothing for a screen not reached.
     */
    public static String screenForms(@Nullable String screen) {
        List<String> seen = screen == null ? null : FORMS.get(screen);
        if (seen == null || seen.isEmpty()) return "";
        List<String> known = new ArrayList<>();
        for (String word : seen) {
            if (!UNKNOWN_FORM.equals(word)) known.add(word);
        }
        return known.isEmpty() ? UNKNOWN_FORM : String.join(", ", known);
    }

    /** Forgets every screen's forms. For tests. */
    public static void forgetScreenForms() {
        FORMS.clear();
    }

    /** Forgets everything, which is what clearing the diagnostic data does. */
    public static void clear() {
        synchronized (STATE_LOCK) {
            FAMILIES.clear();
            SEEN.clear();
            generation++;
        }
    }
}
