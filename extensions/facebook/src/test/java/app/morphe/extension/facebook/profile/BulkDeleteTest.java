/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CancellationException;

import app.morphe.extension.facebook.profile.BulkDelete.End;
import app.morphe.extension.facebook.profile.BulkDelete.Filter;
import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.profile.BulkDelete.Progress;
import app.morphe.extension.facebook.profile.BulkDelete.Run;

/**
 * Delete your posts' engine (#635), on a fake clock: a few seconds drawn again before each delete (the
 * steady pace these tests mostly use waits the shortest, 3 seconds), through the list you
 * read and nothing else, the day's limit ends a run and says so, Stop ends it before the next delete,
 * and a delete Facebook refuses is counted and skipped.
 */
public class BulkDeleteTest {
    /** A clock whose time moves only when the test says, running each step when its time comes. */
    static final class FakeClock implements BulkDelete.Clock {
        private static final class Pending implements Comparable<Pending> {
            final long at;
            final long order;
            final Runnable step;

            Pending(long at, long order, Runnable step) {
                this.at = at;
                this.order = order;
                this.step = step;
            }

            @Override
            public int compareTo(Pending other) {
                return at != other.at ? Long.compare(at, other.at) : Long.compare(order, other.order);
            }
        }

        long now;
        private long made;
        private final PriorityQueue<Pending> pending = new PriorityQueue<>();

        FakeClock(long now) {
            this.now = now;
        }

        @Override
        public long now() {
            return now;
        }

        @Override
        public void after(long delayMs, Runnable step) {
            pending.add(new Pending(now + delayMs, made++, step));
        }

        /** Moves time to [until], running every step due on the way. */
        void runUntil(long until) {
            while (!pending.isEmpty() && pending.peek().at <= until) {
                Pending next = pending.poll();
                now = next.at;
                next.step.run();
            }
            now = until;
        }

        boolean idle() {
            return pending.isEmpty();
        }
    }

    /** Facebook's delete, keeping what it was asked to delete and when; ids in [refused] fail. */
    static final class FakeDeleter implements BulkDelete.Deleter {
        final List<String> asked = new ArrayList<>();
        final List<Long> at = new ArrayList<>();
        final Set<String> refused = new HashSet<>();
        final Set<String> threw = new HashSet<>();
        final FakeClock clock;
        Runnable during;

        FakeDeleter(FakeClock clock) {
            this.clock = clock;
        }

        @Override
        public boolean delete(Item item) throws Exception {
            asked.add(item.id);
            at.add(clock.now());
            if (during != null) during.run();
            if (threw.contains(item.id)) throw new IllegalStateException("Facebook said no");
            return !refused.contains(item.id);
        }
    }

    /** The day's count in memory. */
    static final class MemoryStore implements BulkDelete.DayTally.Store {
        long day;
        int count;
        long warningDay;

        public long warningDay() {
            return warningDay;
        }

        public void warn(long today) {
            warningDay = today;
        }

        @Override
        public long day() {
            return day;
        }

        @Override
        public int count() {
            return count;
        }

        @Override
        public void save(long day, int count) {
            this.day = day;
            this.count = count;
        }
    }

    /** What the run reported. */
    static final class Heard implements BulkDelete.Listener {
        final List<Progress> progress = new ArrayList<>();
        Progress last;
        End end;
        int finishedCalls;

        @Override
        public void progress(Progress progress) {
            this.progress.add(progress);
        }

        @Override
        public void finished(Progress progress, End end) {
            last = progress;
            this.end = end;
            finishedCalls++;
        }
    }

    private static final TimeZone ZONE = TimeZone.getTimeZone("America/New_York");
    /** 2026-12-13 10:00 in New York. */
    private static final long MORNING = 1_797_174_000_000L;

    private final FakeClock clock = new FakeClock(MORNING);
    private final FakeDeleter deleter = new FakeDeleter(clock);
    private final MemoryStore store = new MemoryStore();
    private final BulkDelete.DayTally tally = new BulkDelete.DayTally(store, ZONE);
    private final Heard heard = new Heard();

    private static List<Item> items(int count) {
        List<Item> items = new ArrayList<>();
        for (int at = 1; at <= count; at++) items.add(new Item("story" + at, "legacy" + at, Kind.POST, 1_700_000_000L + at, "post " + at));
        return items;
    }

    private Run run(List<Item> reviewed, int cap) {
        return new Run(reviewed, deleter, clock, tally, cap, heard, BulkDelete.STEADY);
    }

    @Test
    public void eachArchivePromptNeedsAFreshTapAndCountsEvenWhenDismissed() {
        Kind archive = Kind.valueOf("ARCHIVE");
        Item a = new Item("a", null, archive, 1, "a");
        Item b = new Item("b", null, archive, 2, "b");
        run(Arrays.asList(a, b), 1).start();
        clock.runUntil(MORNING + 2_999L);
        assertTrue(deleter.asked.isEmpty());
        clock.runUntil(MORNING + 60_000L);
        assertEquals(Arrays.asList("a"), deleter.asked);
        assertEquals(End.REVIEW, heard.end);
        assertEquals(0, heard.last.deleted);
        assertEquals(1, tally.used(clock.now()));
        run(Arrays.asList(b), 1).start();
        clock.runUntil(MORNING + 90_000L);
        assertEquals(End.CAP, heard.end);
        assertEquals(Arrays.asList("a"), deleter.asked);
    }

    /** Five items take one delete every 3 seconds and the run ends after the fifth. */
    @Test
    public void deletesOneEveryThreeSeconds() {
        Run run = run(items(5), 50);
        run.start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1", "story2", "story3", "story4", "story5"), deleter.asked);
        assertEquals(Arrays.asList(MORNING + 3_000L, MORNING + 6_000L, MORNING + 9_000L,
                        MORNING + 12_000L, MORNING + 15_000L),
                deleter.at);
        assertEquals(End.DONE, heard.end);
        assertEquals(1, heard.finishedCalls);
        assertEquals(5, heard.last.deleted);
        assertEquals(0, heard.last.failed);
        assertEquals(5, heard.progress.size());
        assertFalse(run.running());
        assertTrue(clock.idle());
        assertEquals(5, tally.used(clock.now()));
    }

    /** Nothing goes out between two paced deletes. */
    @Test
    public void nothingGoesOutBeforeThePace() {
        run(items(3), 50).start();
        clock.runUntil(MORNING + 2_999L);
        assertTrue(deleter.asked.isEmpty());
        clock.runUntil(MORNING + 3_000L);
        assertEquals(Arrays.asList("story1"), deleter.asked);
        clock.runUntil(MORNING + 5_999L);
        assertEquals(Arrays.asList("story1"), deleter.asked);
        clock.runUntil(MORNING + 6_000L);
        assertEquals(Arrays.asList("story1", "story2"), deleter.asked);
    }

    @Test
    public void stopBeforeTheFirstDeleteLeavesTheListAndTheDailyLimitAlone() {
        Run run = run(items(2), 50);
        run.start();
        clock.runUntil(MORNING + 2_999L);
        run.stop();
        clock.runUntil(MORNING + 60_000L);
        assertTrue(deleter.asked.isEmpty());
        assertEquals(0, tally.used(clock.now()));
        assertEquals(End.STOPPED, heard.end);
        assertEquals(0, heard.last.tried());
        assertEquals(1, heard.finishedCalls);
    }

    @Test
    public void lossOfApprovalBeforeFacebookIsCalledEndsTheWholeRun() {
        Run run = new Run(items(3), item -> {
            if ("story1".equals(item.id)) throw new CancellationException();
            return deleter.delete(item);
        }, clock, tally, 50, heard, BulkDelete.STEADY);
        run.start();
        clock.runUntil(MORNING + 60_000L);
        assertEquals(End.STOPPED, heard.end);
        assertTrue(deleter.asked.isEmpty());
        assertEquals(0, heard.last.tried());
        assertEquals(0, tally.used(clock.now()));
    }

    @Test
    public void theFirstCommentOpensItsOwnConfirmationAndDoesNotReportADeletionOrAdvance() {
        Item first = new Item("c1", null, Kind.COMMENT, 1L, "mine");
        Item second = new Item("c2", null, Kind.COMMENT, 2L, "also mine");
        run(Arrays.asList(first, second), 50).start();
        clock.runUntil(MORNING + 60_000L);
        assertEquals(Arrays.asList("c1"), deleter.asked);
        assertEquals("REVIEW", heard.end.name());
        assertEquals(0, heard.last.deleted);
        assertEquals(0, heard.last.failed);
        assertEquals(1, tally.used(clock.now()));
    }

    @Test
    public void evenAnOldSavedLimitCannotSendMoreThanFifty() {
        run(items(52), 500).start();
        clock.runUntil(MORNING + 300_000L);
        assertEquals(End.CAP, heard.end);
        assertEquals(50, heard.last.cap);
        assertEquals(50, deleter.asked.size());
    }

    @Test
    public void aRefusalSlowsThisRunAndLaterRunsUntilTomorrow() {
        deleter.refused.add("story1");
        run(items(2), 50).start();
        clock.runUntil(MORNING + 8_000L);
        assertEquals(Arrays.asList(MORNING + 3_000L, MORNING + 8_000L), deleter.at);
        assertEquals(25, heard.last.cap);

        // Reopen the list, including the persisted day's count and warning.
        deleter.refused.clear();
        Heard again = new Heard();
        new Run(items(30), deleter, clock, new BulkDelete.DayTally(store, ZONE), 50, again, BulkDelete.STEADY).start();
        clock.runUntil(MORNING + 12_999L);
        assertEquals(2, deleter.at.size());
        clock.runUntil(MORNING + 300_000L);
        assertEquals(25, deleter.at.size());
        assertEquals(End.CAP, again.end);
        assertEquals(25, again.last.cap);

        long tomorrow = MORNING + 86_400_000L;
        clock.runUntil(tomorrow);
        run(items(1), 50).start();
        clock.runUntil(tomorrow + 3_000L);
        assertEquals(26, deleter.at.size());
        assertEquals(50, heard.last.cap);
    }

    @Test
    public void aRefusalOnAttempt25StopsAnAlreadyQueuedRun() {
        for (int i = 0; i < 24; i++) tally.add(MORNING);
        reopenDuringRefusal(50);
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(25, tally.used(clock.now()));
        assertEquals(End.CAP, heard.end);
        assertEquals(25, heard.last.cap);
        assertEquals(0, heard.last.tried());
    }

    @Test
    public void aQueuedRunWaitsFiveSecondsAfterARefusalEvenWithASmallerLimit() {
        reopenDuringRefusal(2);
        clock.runUntil(MORNING + 7_999L);
        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(1, tally.used(clock.now()));

        clock.runUntil(MORNING + 8_000L);
        assertEquals(Arrays.asList("story1", "story2"), deleter.asked);
        assertEquals(2, tally.used(clock.now()));
        assertEquals(End.DONE, heard.end);
        assertEquals(2, heard.last.cap);
    }

    @Test
    public void stopDuringTheExtraWaitSpendsNoAttempt() {
        Run queued = reopenDuringRefusal(50);
        clock.runUntil(MORNING + 6_000L);
        queued.stop();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(1, tally.used(clock.now()));
        assertEquals(End.STOPPED, heard.end);
        assertEquals(1, heard.finishedCalls);
    }

    /** Dismiss the first list and approve a different post while Facebook still owes an answer. */
    private Run reopenDuringRefusal(int cap) {
        List<Item> posts = items(2);
        Run first = new Run(posts.subList(0, 1), deleter, clock, tally, 50, new Heard(), BulkDelete.STEADY);
        Run queued = new Run(posts.subList(1, 2), deleter, clock, new BulkDelete.DayTally(store, ZONE), cap, heard,
                BulkDelete.STEADY);
        deleter.refused.add("story1");
        deleter.during = () -> {
            deleter.during = null;
            first.stop();
            queued.start();
        };
        first.start();
        return queued;
    }

    @Test
    public void aWarningExpiresIfTheWaitCrossesMidnight() {
        long midnight = MORNING + 14 * 3_600_000L;
        clock.runUntil(midnight - 4_000L);
        tally.warn(clock.now());
        run(items(1), 40).start();
        clock.runUntil(midnight + 1_000L);

        assertEquals(End.DONE, heard.end);
        assertEquals(40, heard.last.cap);
        assertEquals(1, tally.used(midnight));
        assertEquals(0, tally.used(midnight - 1L));
    }

    @Test
    public void aFailureNeverRaisesASmallerLimit() {
        deleter.threw.add("story1");
        run(items(3), 2).start();
        clock.runUntil(MORNING + 60_000L);
        assertEquals(Arrays.asList(MORNING + 3_000L, MORNING + 8_000L), deleter.at);
        assertEquals(End.CAP, heard.end);
        assertEquals(2, heard.last.cap);
    }

    /** The day's limit ends the run and says so; the rest of the list isn't touched. */
    @Test
    public void theDailyLimitStopsTheRun() {
        Run run = run(items(10), 4);
        run.start();
        clock.runUntil(MORNING + 120_000L);

        assertEquals(Arrays.asList("story1", "story2", "story3", "story4"), deleter.asked);
        assertEquals(End.CAP, heard.end);
        assertEquals(4, heard.last.deleted);
        assertEquals(4, heard.last.cap);
        assertFalse(run.running());
    }

    /** Deletes sent earlier the same day count toward the limit, and the next day starts again at 0. */
    @Test
    public void theLimitIsPerDay() {
        tally.add(MORNING - 3_600_000L);
        tally.add(MORNING - 3_600_000L);
        run(items(5), 3).start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(End.CAP, heard.end);

        long tomorrow = MORNING + 24 * 3_600_000L;
        assertEquals(0, tally.used(tomorrow));
        FakeClock nextDay = new FakeClock(tomorrow);
        FakeDeleter later = new FakeDeleter(nextDay);
        Heard again = new Heard();
        new Run(items(5), later, nextDay, tally, 3, again, BulkDelete.STEADY).start();
        nextDay.runUntil(tomorrow + 60_000L);
        assertEquals(Arrays.asList("story1", "story2", "story3"), later.asked);
        assertEquals(End.CAP, again.end);
    }

    /** Already at the limit, a run sends nothing. */
    @Test
    public void atTheLimitNothingIsSent() {
        for (int at = 0; at < 50; at++) tally.add(MORNING);
        run(items(3), 50).start();
        clock.runUntil(MORNING + 60_000L);

        assertTrue(deleter.asked.isEmpty());
        assertEquals(End.CAP, heard.end);
        assertEquals(0, heard.last.tried());
    }

    /** Stop between two deletes ends the run there, and no later delete goes out. */
    @Test
    public void stopHaltsMidRun() {
        Run run = run(items(6), 50);
        run.start();
        clock.runUntil(MORNING + 7_000L);
        run.stop();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1", "story2"), deleter.asked);
        assertEquals(End.STOPPED, heard.end);
        assertEquals(1, heard.finishedCalls);
        assertEquals(2, heard.last.deleted);
        assertFalse(run.running());
    }

    /** Stop while a delete is out lets that one finish, counts it, and sends no other. */
    @Test
    public void stopDuringADeleteCountsItAndEnds() {
        Run run = run(items(4), 50);
        deleter.during = () -> {
            if (deleter.asked.size() == 2) run.stop();
        };
        run.start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1", "story2"), deleter.asked);
        assertEquals(End.STOPPED, heard.end);
        assertEquals(1, heard.finishedCalls);
        assertEquals(2, heard.last.deleted);
    }

    /** A delete Facebook refuses, or one that throws, is counted as failed and the run goes on. */
    @Test
    public void aFailedDeleteIsCountedAndSkipped() {
        deleter.refused.add("story2");
        deleter.threw.add("story4");
        run(items(5), 50).start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1", "story2", "story3", "story4", "story5"), deleter.asked);
        assertEquals(End.DONE, heard.end);
        assertEquals(3, heard.last.deleted);
        assertEquals(2, heard.last.failed);
        // Each one reached Facebook, so each counts toward the day.
        assertEquals(5, tally.used(clock.now()));
    }

    /** Only the list read when Delete was tapped is touched: items added to the source later never are. */
    @Test
    public void nothingOutsideTheReviewedListIsTouched() {
        List<Item> all = items(8);
        List<Item> reviewed = new ArrayList<>(Arrays.asList(all.get(1), all.get(4), all.get(6)));
        Run run = run(reviewed, 50);
        reviewed.add(all.get(0));
        reviewed.clear();
        run.start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story2", "story5", "story7"), deleter.asked);
        assertEquals(3, run.total());
        assertEquals(End.DONE, heard.end);
    }

    /** An empty list ends at once, having sent nothing. */
    @Test
    public void anEmptyListSendsNothing() {
        run(new ArrayList<>(), 50).start();
        clock.runUntil(MORNING + 10_000L);

        assertTrue(deleter.asked.isEmpty());
        assertEquals(End.DONE, heard.end);
    }

    /** A run starts once; a second Delete tap on the same run sends nothing more. */
    @Test
    public void aRunStartsOnce() {
        Run run = run(items(2), 50);
        run.start();
        run.start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1", "story2"), deleter.asked);
    }

    /** The filter picks by kind and by the posted date's range, dateless items only with no range. */
    @Test
    public void theFilterPicksByKindAndDate() {
        Item post = new Item("p", "lp", Kind.POST, 1_000L, "a");
        Item share = new Item("s", "ls", Kind.SHARE, 2_000L, "b");
        Item comment = new Item("c", null, Kind.COMMENT, 3_000L, "c");
        Item undated = new Item("u", "lu", Kind.POST, 0L, null);
        List<Item> all = Arrays.asList(post, share, comment, undated);

        assertEquals(all, Filter.everything().pick(all));
        assertEquals(Arrays.asList(post, undated), new Filter(EnumSet.of(Kind.POST), 0L, 0L).pick(all));
        assertEquals(Arrays.asList(share, comment), new Filter(EnumSet.allOf(Kind.class), 2_000L, 0L).pick(all));
        assertEquals(Arrays.asList(post), new Filter(EnumSet.allOf(Kind.class), 0L, 2_000L).pick(all));
        assertEquals(Arrays.asList(share), new Filter(EnumSet.of(Kind.POST, Kind.SHARE), 1_500L, 2_500L).pick(all));
        assertTrue(new Filter(EnumSet.noneOf(Kind.class), 0L, 0L).pick(all).isEmpty());
        assertEquals("", undated.preview);
        assertNull(comment.legacyId);
    }

    /** The Deletes a day row: blank or anything outside 1 to 50 reads 50. */
    @Test
    public void theCapReadsDigitsFromOneTo50() {
        assertEquals(50, BulkDelete.cap(null));
        assertEquals(50, BulkDelete.cap(""));
        assertEquals(50, BulkDelete.cap("0"));
        assertEquals(50, BulkDelete.cap("501"));
        assertEquals(50, BulkDelete.cap("1000"));
        assertEquals(50, BulkDelete.cap("2x"));
        assertEquals(1, BulkDelete.cap("1"));
        assertEquals(20, BulkDelete.cap(" 20 "));
        assertEquals(50, BulkDelete.cap("51"));
        assertEquals(50, BulkDelete.cap("500"));
    }

    /** An item's text form names neither its id nor its words. */
    @Test
    public void anItemNeverLogsItsIdOrWords() {
        String text = new Item("123456789", "987654321", Kind.POST, 5L, "my words").toString();

        assertFalse(text, text.contains("123456789"));
        assertFalse(text, text.contains("987654321"));
        assertFalse(text, text.contains("my words"));
    }

    /** A pace that hands out the waits it was given, in order, and says which kind each call asked for. */
    static final class ScriptedPace implements BulkDelete.Pace {
        final List<Long> waits;
        final List<Boolean> asked = new ArrayList<>();
        private int next;

        ScriptedPace(Long... waits) {
            this.waits = Arrays.asList(waits);
        }

        @Override
        public long next(boolean cautious) {
            asked.add(cautious);
            return waits.get(Math.min(next++, waits.size() - 1));
        }
    }

    /**
     * The pause before each delete is drawn again every time: a few seconds, never under 3 or over
     * 6, and 5 to 9 once Facebook has refused one today. A pause that never changes would be a
     * rhythm no person taps in.
     */
    @Test
    public void theNaturalPauseIsAFewSecondsAndNeverTheSame() {
        BulkDelete.Pace pace = BulkDelete.natural(new java.util.Random(635L));
        Set<Long> seen = new HashSet<>();
        for (int draw = 0; draw < 200; draw++) {
            long wait = pace.next(false);
            assertTrue("a pause of " + wait + " ms", wait >= 3_000L && wait <= 6_000L);
            seen.add(wait);
            long cautious = pace.next(true);
            assertTrue("a cautious pause of " + cautious + " ms", cautious >= 5_000L && cautious <= 9_000L);
        }
        assertTrue("only " + seen.size() + " different pauses in 200", seen.size() > 150);
    }

    /** A run waits what its pace says before each delete, the first included. */
    @Test
    public void aRunWaitsItsPaceBeforeEveryDelete() {
        ScriptedPace pace = new ScriptedPace(3_400L, 5_900L, 4_100L);
        new Run(items(3), deleter, clock, tally, 50, heard, pace).start();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList(MORNING + 3_400L, MORNING + 9_300L, MORNING + 13_400L), deleter.at);
        assertEquals(Arrays.asList(false, false, false), pace.asked);
        assertEquals(End.DONE, heard.end);
        assertEquals(3, heard.last.deleted);
    }

    /**
     * A run made without a pace, the way the list starts one, waits a different few seconds before
     * each delete.
     */
    @Test
    public void theListsRunPausesNaturally() {
        new Run(items(12), deleter, clock, tally, 50, heard).start();
        clock.runUntil(MORNING + 120_000L);

        assertEquals(12, deleter.at.size());
        Set<Long> gaps = new HashSet<>();
        long before = MORNING;
        for (long at : deleter.at) {
            long gap = at - before;
            assertTrue("a pause of " + gap + " ms", gap >= 3_000L && gap <= 6_000L);
            gaps.add(gap);
            before = at;
        }
        assertTrue("the run kept one rhythm: " + gaps, gaps.size() > 6);
    }

    /** Stop during a long pause: nothing more goes out, and the count says what went. */
    @Test
    public void stopDuringALongPauseSendsNothingMoreAndCounts() {
        ScriptedPace pace = new ScriptedPace(3_000L, 6_000L);
        Run run = new Run(items(4), deleter, clock, tally, 50, heard, pace);
        run.start();
        clock.runUntil(MORNING + 8_999L);
        assertEquals(Arrays.asList("story1"), deleter.asked);
        run.stop();
        clock.runUntil(MORNING + 60_000L);

        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(End.STOPPED, heard.end);
        assertEquals(1, heard.last.deleted);
        assertEquals(1, tally.used(clock.now()));
    }

    /**
     * A refusal elsewhere while a run waits a normal pause: before its next delete it waits until a
     * cautious pause has gone by in all.
     */
    @Test
    public void aWarningDuringANaturalPauseStretchesItToACautiousOne() {
        ScriptedPace pace = new ScriptedPace(3_500L, 7_000L);
        new Run(items(2), deleter, clock, tally, 50, heard, pace).start();
        clock.runUntil(MORNING + 1_000L);
        tally.warn(clock.now());
        clock.runUntil(MORNING + 6_999L);
        assertTrue(deleter.asked.isEmpty());
        clock.runUntil(MORNING + 7_000L);
        assertEquals(Arrays.asList("story1"), deleter.asked);
        assertEquals(Arrays.asList(false, true), pace.asked.subList(0, 2));
    }
}
