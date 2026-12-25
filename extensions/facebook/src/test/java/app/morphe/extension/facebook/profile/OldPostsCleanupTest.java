/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.profile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Parcel;
import android.os.Parcelable;

import com.facebook.api.feed.method.DeleteStoryMethod;
import com.facebook.auth.usersession.FbUserSession;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.profile.BulkDelete.Item;
import app.morphe.extension.facebook.profile.BulkDelete.Kind;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Delete old posts on a schedule (#635), on a fake clock: once a day per account, after Facebook
 * comes to the front, the remembered posts and shares older than the days set go one by one, at the
 * list's pace and within its daily limit. A comment never joins, nothing of another account's is
 * touched, the session is checked before every delete, and the run stops before its next delete
 * once the schedule is off, Facebook leaves the front or the account changes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class OldPostsCleanupTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String YOU = OwnPostsForTests.YOU;
    private static final String OTHER = "100002";
    private static final long DAY_MS = 86_400_000L;
    private static final TimeZone ZONE = TimeZone.getTimeZone("UTC");
    /** 2026-12-25 09:00 UTC. */
    private static final long MORNING = 1_798_189_200_000L;
    private static final long NOW_SECONDS = MORNING / 1000L;
    private static final long DAY_SECONDS = 86_400L;

    /** A signed-in session as Facebook parcels it: the account id first. */
    static final class Session extends FbUserSession implements Parcelable {
        final String account;

        Session(String account) {
            this.account = account;
        }

        @Override public int describeContents() { return 0; }

        @Override public void writeToParcel(Parcel parcel, int flags) { parcel.writeString(account); }
    }

    /** Facebook's delete: the session follows [env]'s session account, and each delete is recorded. */
    static final class FakeFacebook implements OwnPosts.Facebook {
        final FakeEnv env;
        final List<String> deleted = new ArrayList<>();
        final List<String> sessions = new ArrayList<>();
        final List<String> refused = new ArrayList<>();
        final List<Long> at = new ArrayList<>();

        FakeFacebook(FakeEnv env) {
            this.env = env;
        }

        @Override
        public Object session() {
            return env.sessionAccount == null ? null : new Session(env.sessionAccount);
        }

        @Override
        public Object delete(Object params, Object session) {
            DeleteStoryMethod.Params read = (DeleteStoryMethod.Params) params;
            deleted.add(read.storyId + "/" + read.legacyApiPostId + "/" + read.deleteMode);
            at.add(env.clock.now());
            sessions.add(((Session) session).account);
            CompletableFuture<Object> answer = new CompletableFuture<>();
            if (refused.contains(read.storyId)) answer.cancel(false);
            else answer.complete(null);
            return answer;
        }
    }

    /** What remembered posts and run days are kept, in memory. */
    static final class MemoryStore implements OldPostsCleanup.Store {
        final Map<String, List<Item>> posts = new HashMap<>();
        final Map<String, Long> days = new HashMap<>();
        boolean noticed;

        @Override public List<Item> posts(String account) {
            List<Item> kept = posts.get(account);
            return kept == null ? Collections.<Item>emptyList() : new ArrayList<>(kept);
        }

        @Override public void savePosts(String account, List<Item> list) { posts.put(account, new ArrayList<>(list)); }

        @Override public long lastDay(String account) {
            Long day = days.get(account);
            return day == null ? 0L : day;
        }

        @Override public void ranOn(String account, long day) { days.put(account, day); }

        @Override public boolean noticed() { return noticed; }

        @Override public void notice() { noticed = true; }

        @Override public void clear() {
            posts.clear();
            days.clear();
        }
    }

    /** Everything the cleanup reads, set by the test. */
    static final class FakeEnv implements OldPostsCleanup.Env {
        boolean on = true;
        boolean inFront = true;
        String account = YOU;
        String sessionAccount = YOU;
        int days = 30;
        int cap = 50;
        final BulkDeleteTest.FakeClock clock = new BulkDeleteTest.FakeClock(MORNING);
        final BulkDeleteTest.MemoryStore day = new BulkDeleteTest.MemoryStore();
        final BulkDelete.DayTally tally = new BulkDelete.DayTally(day, ZONE);
        final MemoryStore store = new MemoryStore();
        final FakeFacebook facebook = new FakeFacebook(this);
        final List<String> toasts = new ArrayList<>();
        BulkDelete.Pace pace = BulkDelete.STEADY;
        Runnable beforeEachDelete;

        @Override public boolean on() { return on; }
        @Override public boolean inFront() { return inFront; }
        @Override public String account() { return account; }
        @Override public int days() { return days; }
        @Override public int cap() { return cap; }
        @Override public long today(long now) { return BulkDelete.day(now, ZONE); }
        @Override public BulkDelete.Clock clock() { return clock; }
        @Override public BulkDelete.Tally tally() { return tally; }
        @Override public BulkDelete.Pace pace() { return pace; }
        @Override public OldPostsCleanup.Store store() { return store; }
        @Override public void later(Runnable task) { task.run(); }

        @Override
        public boolean delete(Item item, String owner, BooleanSupplier approved) throws Exception {
            if (beforeEachDelete != null) beforeEachDelete.run();
            return OwnPosts.deleteFor(item, owner, approved, facebook);
        }

        @Override public void toast(String text) { toasts.add(text); }
    }

    private final FakeEnv env = new FakeEnv();

    @After
    public void restore() {
        OldPostsCleanup.useForTests(null);
        Settings.DELETE_OWN_POSTS.resetToDefault();
        Settings.DELETE_OLD_POSTS.resetToDefault();
        OwnPosts.clear();
    }

    private static Item post(String id, long daysOld) {
        return new Item(id, "legacy-" + id, Kind.POST, NOW_SECONDS - daysOld * DAY_SECONDS, "words of " + id);
    }

    private static List<String> ids(List<Item> items) {
        List<String> ids = new ArrayList<>();
        for (Item item : items) ids.add(item.id);
        return ids;
    }

    private void start() {
        OldPostsCleanup.useForTests(env);
    }

    /** Facebook comes to the front and stays there until [until]. */
    private void front(long until) {
        OldPostsCleanup.cameToFront();
        env.clock.runUntil(until);
    }

    /** It ships off, and a settings file never carries it to another phone. */
    @Test
    public void itStartsOff() {
        assertFalse(Settings.DELETE_OLD_POSTS.defaultValue);
        assertEquals("", Settings.DELETE_OLDER_THAN_DAYS.defaultValue);
        assertEquals(365, OldPostsCleanup.days(""));
    }

    /** The days row: blank or anything outside 1 to 3650 reads 365. */
    @Test
    public void theDaysRowReadsOneTo3650() {
        assertEquals(365, OldPostsCleanup.days(null));
        assertEquals(365, OldPostsCleanup.days("0"));
        assertEquals(365, OldPostsCleanup.days("3651"));
        assertEquals(365, OldPostsCleanup.days("12x"));
        assertEquals(365, OldPostsCleanup.days("99999"));
        assertEquals(1, OldPostsCleanup.days("1"));
        assertEquals(30, OldPostsCleanup.days(" 30 "));
        assertEquals(3650, OldPostsCleanup.days("3650"));
    }

    /**
     * The age cutoff: only posts and shares posted more than the days ago, oldest first. One exactly
     * that old, a newer one, one with no date, a comment and an archived story all stay.
     */
    @Test
    public void theAgeCutoffTakesOnlyOlderPostsOldestFirst() {
        Item month = post("month", 31);
        Item exactly = new Item("exactly", "l", Kind.POST, NOW_SECONDS - 30 * DAY_SECONDS, "");
        Item newer = post("newer", 29);
        Item years = post("years", 800);
        Item share = new Item("share", "ls", Kind.SHARE, NOW_SECONDS - 90 * DAY_SECONDS, "");
        Item undated = new Item("undated", "lu", Kind.POST, 0L, "");
        Item comment = new Item("comment", null, Kind.COMMENT, NOW_SECONDS - 500 * DAY_SECONDS, "a comment");
        Item archived = new Item("story", null, Kind.ARCHIVE, NOW_SECONDS - 500 * DAY_SECONDS, "");
        Item noLegacy = new Item("nolegacy", null, Kind.POST, NOW_SECONDS - 500 * DAY_SECONDS, "");

        List<Item> due = OldPostsCleanup.due(Arrays.asList(month, exactly, newer, years, share, undated, comment,
                archived, noLegacy), MORNING, 30);

        assertEquals(Arrays.asList("years", "share", "month"), ids(due));
        assertEquals(Collections.singletonList("years"),
                ids(OldPostsCleanup.due(Arrays.asList(month, years, share), MORNING, 365)));
    }

    /** Only a post or share of yours is remembered, under your account, and never its words. */
    @Test
    public void onlyYourPostsAreRememberedWithoutTheirWords() {
        start();
        OldPostsCleanup.remember(post("p1", 40), YOU);
        OldPostsCleanup.remember(new Item("s1", "ls1", Kind.SHARE, NOW_SECONDS - 50 * DAY_SECONDS, "shared words"), YOU);
        OldPostsCleanup.remember(new Item("c1", null, Kind.COMMENT, NOW_SECONDS - 50 * DAY_SECONDS, "a comment"), YOU);
        OldPostsCleanup.remember(new Item("u1", "lu1", Kind.POST, 0L, "no date"), YOU);
        OldPostsCleanup.remember(post("o1", 40), OTHER);

        List<Item> yours = OldPostsCleanup.remembered(YOU);
        assertEquals(Arrays.asList("p1", "s1"), ids(yours));
        for (Item item : yours) assertEquals("", item.preview);
        assertEquals(Collections.singletonList("o1"), ids(OldPostsCleanup.remembered(OTHER)));
        assertEquals(Arrays.asList("p1", "s1"), ids(env.store.posts(YOU)));
    }

    /** With the schedule off, nothing is remembered at all. */
    @Test
    public void offNothingIsRemembered() {
        env.on = false;
        start();
        OldPostsCleanup.remember(post("p1", 40), YOU);
        assertTrue(OldPostsCleanup.remembered(YOU).isEmpty());
        assertTrue(env.store.posts.isEmpty());
    }

    /** The profile timeline hook hands each post of yours on, only while the schedule is on. */
    @Test
    public void theProfileHookRemembersYourPostsWhileTheScheduleIsOn() {
        start();
        Settings.DELETE_OWN_POSTS.save(true);
        OwnPosts.sawWith(OwnPostsForTests.story(YOU, "s1", "l1", "hello", NOW_SECONDS - 40 * DAY_SECONDS),
                OwnPosts.PATCHED, YOU);
        OwnPosts.sawWith(OwnPostsForTests.story(OTHER, "s2", "l2", "theirs", NOW_SECONDS - 40 * DAY_SECONDS),
                OwnPosts.PATCHED, YOU);
        assertEquals(Collections.singletonList("s1"), ids(OldPostsCleanup.remembered(YOU)));

        env.on = false;
        OwnPosts.sawWith(OwnPostsForTests.story(YOU, "s3", "l3", "later", NOW_SECONDS - 40 * DAY_SECONDS),
                OwnPosts.PATCHED, YOU);
        assertEquals(Collections.singletonList("s1"), ids(OldPostsCleanup.remembered(YOU)));
    }

    /**
     * Facebook comes to the front: after the start delay and then the pace, the old posts go one by
     * one through Facebook's own delete, the oldest first, and the toasts say how many.
     */
    @Test
    public void anOpenDeletesThePostsOlderThanTheDaysOneByOne() {
        start();
        OldPostsCleanup.remember(post("a", 40), YOU);
        OldPostsCleanup.remember(post("b", 400), YOU);
        OldPostsCleanup.remember(post("young", 3), YOU);
        front(MORNING + OldPostsCleanup.START_DELAY_MS + 2_999L);
        assertTrue("nothing before the start delay and the first pause", env.facebook.deleted.isEmpty());

        env.clock.runUntil(MORNING + 120_000L);
        assertEquals(Arrays.asList("b/legacy-b/LOCAL_AND_SERVER", "a/legacy-a/LOCAL_AND_SERVER"), env.facebook.deleted);
        assertEquals(Arrays.asList(YOU, YOU), env.facebook.sessions);
        assertEquals(Collections.singletonList("young"), ids(OldPostsCleanup.remembered(YOU)));
        assertEquals(2, env.tally.used(env.clock.now()));
        assertFalse(OldPostsCleanup.running());
        assertEquals(2, env.toasts.size());
        assertTrue(env.toasts.get(0), env.toasts.get(0).contains("2"));
        assertEquals("Posts deleted: 2", env.toasts.get(1));
    }

    /** It paces like the list: a few seconds drawn again before each delete. */
    @Test
    public void theScheduleUsesTheListsPace() {
        env.pace = new BulkDeleteTest.ScriptedPace(3_200L, 5_700L);
        start();
        OldPostsCleanup.remember(post("a", 40), YOU);
        OldPostsCleanup.remember(post("b", 41), YOU);
        front(MORNING + 120_000L);
        long first = MORNING + OldPostsCleanup.START_DELAY_MS + 3_200L;
        assertEquals(Arrays.asList(first, first + 5_700L), env.facebook.at);
    }

    /** At most once a day for an account, however often Facebook comes to the front. */
    @Test
    public void atMostOnceADay() {
        start();
        OldPostsCleanup.remember(post("a", 40), YOU);
        front(MORNING + 120_000L);
        assertEquals(1, env.facebook.deleted.size());

        OldPostsCleanup.remember(post("b", 40), YOU);
        front(MORNING + 240_000L);
        front(MORNING + 360_000L);
        assertEquals("a second open the same day deleted more", 1, env.facebook.deleted.size());

        env.clock.runUntil(MORNING + DAY_MS);
        front(MORNING + DAY_MS + 120_000L);
        assertEquals(2, env.facebook.deleted.size());
        assertTrue(env.facebook.deleted.get(1).startsWith("b/"));
    }

    /** Off, in the background or signed out, an open does nothing, and the day stays unused. */
    @Test
    public void nothingRunsOffInTheBackgroundOrSignedOut() {
        start();
        OldPostsCleanup.remember(post("a", 40), YOU);
        env.on = false;
        front(MORNING + 120_000L);
        env.on = true;
        env.inFront = false;
        front(MORNING + 240_000L);
        env.inFront = true;
        env.account = null;
        front(MORNING + 360_000L);
        assertTrue(env.facebook.deleted.isEmpty());
        assertTrue(env.toasts.isEmpty());

        env.account = YOU;
        front(MORNING + 480_000L);
        assertEquals("the day was used up without a run", 1, env.facebook.deleted.size());
    }

    /**
     * The account is checked before every delete: after a switch to another account the run sends
     * nothing more, the other account's posts are never touched, and yours wait for your next open.
     */
    @Test
    public void anAccountSwitchStopsTheRunBeforeTheNextDelete() {
        start();
        for (int at = 1; at <= 3; at++) OldPostsCleanup.remember(post("y" + at, 40 + at), YOU);
        OldPostsCleanup.remember(post("o1", 100), OTHER);
        env.beforeEachDelete = () -> {
            if (env.facebook.deleted.size() == 1) {
                env.account = OTHER;
                env.sessionAccount = OTHER;
            }
        };
        front(MORNING + 120_000L);

        assertEquals(1, env.facebook.deleted.size());
        assertTrue(env.facebook.deleted.get(0).startsWith("y3/"));
        assertEquals(Collections.singletonList(YOU), env.facebook.sessions);
        assertEquals(Arrays.asList("y2", "y1"), ids(OldPostsCleanup.due(OldPostsCleanup.remembered(YOU), MORNING, 30)));
        assertEquals(Collections.singletonList("o1"), ids(OldPostsCleanup.remembered(OTHER)));
        assertFalse(OldPostsCleanup.running());
        assertEquals("the stopped delete wasn't counted", 1, env.tally.used(env.clock.now()));
    }

    /**
     * The session handed to Facebook is checked on its own, right before the delete: one that's
     * another account's sends nothing, even while the account the cleanup reads still says yours.
     */
    @Test
    public void aSessionOfAnotherAccountSendsNothing() {
        start();
        OldPostsCleanup.remember(post("y1", 40), YOU);
        OldPostsCleanup.remember(post("y2", 41), YOU);
        env.sessionAccount = OTHER;
        front(MORNING + 120_000L);

        assertTrue(env.facebook.deleted.isEmpty());
        assertEquals(0, env.tally.used(env.clock.now()));
        assertEquals(2, OldPostsCleanup.remembered(YOU).size());
    }

    /** A comment, or a post with no legacy id, never reaches Facebook's story delete. */
    @Test
    public void theDeleteTakesOnlyAPostOrShare() throws Exception {
        Item comment = new Item("c1", "lc1", Kind.COMMENT, NOW_SECONDS, "a comment");
        Item archived = new Item("a1", "la1", Kind.ARCHIVE, NOW_SECONDS, "");
        Item noLegacy = new Item("p1", null, Kind.POST, NOW_SECONDS, "");
        for (Item item : Arrays.asList(comment, archived, noLegacy)) {
            assertFalse(OwnPosts.deleteFor(item, YOU, () -> true, env.facebook));
        }
        assertTrue(env.facebook.deleted.isEmpty());
        assertTrue(OwnPosts.deleteFor(post("p2", 40), YOU, () -> true, env.facebook));
        assertEquals(Collections.singletonList("p2/legacy-p2/LOCAL_AND_SERVER"), env.facebook.deleted);
    }

    /** Turning the schedule off stops the run before its next delete and forgets what it remembered. */
    @Test
    public void turningTheScheduleOffStopsBeforeTheNextDelete() {
        start();
        for (int at = 1; at <= 4; at++) OldPostsCleanup.remember(post("y" + at, 40 + at), YOU);
        front(MORNING + OldPostsCleanup.START_DELAY_MS + 3_000L);
        assertEquals(1, env.facebook.deleted.size());
        assertTrue(OldPostsCleanup.running());

        env.on = false;
        OldPostsCleanup.switched(false);
        env.clock.runUntil(MORNING + 120_000L);
        assertEquals(1, env.facebook.deleted.size());
        assertFalse(OldPostsCleanup.running());
        assertTrue(OldPostsCleanup.remembered(YOU).isEmpty());
        assertTrue(env.store.posts(YOU).isEmpty());
    }

    /** Leaving Facebook during a pause stops the run there too. */
    @Test
    public void leavingFacebookStopsBeforeTheNextDelete() {
        start();
        for (int at = 1; at <= 3; at++) OldPostsCleanup.remember(post("y" + at, 40 + at), YOU);
        front(MORNING + OldPostsCleanup.START_DELAY_MS + 3_000L);
        assertEquals(1, env.facebook.deleted.size());
        env.inFront = false;
        env.clock.runUntil(MORNING + 120_000L);
        assertEquals(1, env.facebook.deleted.size());
        assertFalse(OldPostsCleanup.running());
        assertEquals(2, OldPostsCleanup.remembered(YOU).size());
    }

    /** The day's limit is the list's: what was deleted by hand today counts against it. */
    @Test
    public void theDailyLimitIsShared() {
        env.cap = 3;
        env.tally.add(MORNING);
        env.tally.add(MORNING);
        start();
        for (int at = 1; at <= 4; at++) OldPostsCleanup.remember(post("y" + at, 40 + at), YOU);
        front(MORNING + 120_000L);
        assertEquals(1, env.facebook.deleted.size());
        assertEquals(3, env.tally.used(env.clock.now()));
        assertEquals(3, OldPostsCleanup.remembered(YOU).size());
    }

    /** A post Facebook refuses to delete leaves the list too, so it can't use up the limit every day. */
    @Test
    public void aRefusedPostIsForgotten() {
        start();
        OldPostsCleanup.remember(post("y1", 41), YOU);
        OldPostsCleanup.remember(post("y2", 40), YOU);
        env.facebook.refused.add("y1");
        front(MORNING + 120_000L);
        assertEquals(2, env.facebook.deleted.size());
        assertTrue(OldPostsCleanup.remembered(YOU).isEmpty());
    }

    /** A post deleted from the list by hand is never sent again, and another account's call forgets nothing of yours. */
    @Test
    public void aPostDeletedByHandIsNotSentAgain() {
        start();
        OldPostsCleanup.remember(post("a", 40), YOU);
        OldPostsCleanup.remember(post("b", 41), YOU);
        OldPostsCleanup.gone(YOU, "b");
        OldPostsCleanup.gone(OTHER, "a");
        front(MORNING + 120_000L);
        assertEquals(Collections.singletonList("a/legacy-a/LOCAL_AND_SERVER"), env.facebook.deleted);
    }

    /** A run by hand from the list ends the scheduled one, so the two never pace side by side. */
    @Test
    public void aRunByHandEndsTheScheduledOne() {
        start();
        for (int at = 1; at <= 3; at++) OldPostsCleanup.remember(post("y" + at, 40 + at), YOU);
        front(MORNING + OldPostsCleanup.START_DELAY_MS + 3_000L);
        assertEquals(1, env.facebook.deleted.size());
        BulkDelete.Run byHand = new BulkDelete.Run(Collections.<Item>emptyList(), item -> true, env.clock, env.tally, 50,
                new BulkDeleteTest.Heard(), BulkDelete.STEADY);
        OldPostsCleanup.byHand(byHand);
        byHand.start();
        env.clock.runUntil(MORNING + 120_000L);
        assertEquals(1, env.facebook.deleted.size());
        assertFalse(OldPostsCleanup.running());
    }

    /** The first time the schedule goes on it says what happens, once. */
    @Test
    public void theFirstTurnOnSaysWhatHappensOnce() {
        start();
        OldPostsCleanup.switched(true);
        OldPostsCleanup.switched(false);
        OldPostsCleanup.switched(true);
        assertEquals(1, env.toasts.size());
        assertTrue(env.store.noticed);
    }

    /** On the phone the remembered posts come back from the file per account, ids and dates only. */
    @Test
    public void theFileKeepsIdsAndDatesPerAccountAndNoWords() {
        OldPostsCleanup.PrefsStore store = new OldPostsCleanup.PrefsStore();
        Item post = post("p1", 40);
        Item share = new Item("s1", "ls1", Kind.SHARE, NOW_SECONDS - 50 * DAY_SECONDS, "shared words");
        store.savePosts(YOU, Arrays.asList(post, share));
        store.savePosts(OTHER, Collections.singletonList(post("o1", 60)));
        store.ranOn(YOU, 20261225L);

        OldPostsCleanup.PrefsStore again = new OldPostsCleanup.PrefsStore();
        List<Item> back = again.posts(YOU);
        assertEquals(Arrays.asList("p1", "s1"), ids(back));
        assertEquals("legacy-p1", back.get(0).legacyId);
        assertEquals(Kind.SHARE, back.get(1).kind);
        assertEquals(post.postedSeconds, back.get(0).postedSeconds);
        assertEquals("", back.get(0).preview);
        assertEquals(Collections.singletonList("o1"), ids(again.posts(OTHER)));
        assertEquals(20261225L, again.lastDay(YOU));
        assertEquals(0L, again.lastDay(OTHER));

        Map<String, ?> file = RuntimeEnvironment.getApplication()
                .getSharedPreferences(OldPostsCleanup.FILE, Context.MODE_PRIVATE).getAll();
        assertFalse(file.isEmpty());
        assertFalse(String.valueOf(file), String.valueOf(file).contains("words"));
        again.clear();
        assertTrue(new OldPostsCleanup.PrefsStore().posts(YOU).isEmpty());
        assertNull(RuntimeEnvironment.getApplication().getSharedPreferences(OldPostsCleanup.FILE,
                Context.MODE_PRIVATE).getAll().get("posts:" + YOU));
    }
}
