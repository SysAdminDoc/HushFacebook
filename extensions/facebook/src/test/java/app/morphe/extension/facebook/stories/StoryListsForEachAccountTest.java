/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import static app.morphe.extension.facebook.misc.ViewerAccountForTests.FIRST;
import static app.morphe.extension.facebook.misc.ViewerAccountForTests.SECOND;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.misc.ViewerAccountForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Each Facebook account has its own watched and scrolled-past stories. Two accounts in one app can
 * share a friend, whose bucket and stories have the same ids for both, so what one watched was grey
 * or gone on the other. Each check asks all five stores by name, so a failure says which was shared.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoryListsForEachAccountTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String[] FILES = {SeenBuckets.FILE, SeenBuckets.CARDS_FILE, SeenBuckets.TRAY_FILE,
            SeenBuckets.OWNERS_FILE, PassedStories.FILE};

    /** Facebook's story bucket, as far as the code here sees it. */
    private static final class Bucket {
        final String id;
        final List<String> cards;

        Bucket(String id, String... cards) {
            this.id = id;
            this.cards = Arrays.asList(cards);
        }
    }

    private static final StorySeen.Stories STORIES = new StorySeen.Stories() {
        @Override public String bucketId(Object bucket) { return ((Bucket) bucket).id; }
        @Override public List<?> cards(Object bucket) { return ((Bucket) bucket).cards; }
        @Override public String storyId(Object card) { return (String) card; }
        @Override public String ownerId(Object bucket) { return "owner of " + ((Bucket) bucket).id; }
        @Override public boolean hasUnwatched(Object bucket) { return true; }
        @Override public void publishWatched(Object bucket, String bucketId) { }
    };

    private static final Bucket FRIEND = new Bucket("b1", "s1", "s2");
    /** A Highlights tile Facebook sent as watched. */
    private static final String TILE = "tile";
    /** When a friend's story you only scrolled past runs out, in seconds. */
    private static final long EXPIRES = System.currentTimeMillis() / 1000 + 60 * 60;

    private static final List<String> ALL = List.of("bucket", "card", "tray", "owner", "passed");

    private Activity home;

    @Before
    public void start() {
        clearFirst();
        ViewerAccountForTests.install();
        StorySeen.useForTests(STORIES);
        PassedStories.resetForTests();
        Settings.VIEW_STORIES_ANONYMOUSLY.save(true);
        Settings.HIDE_PASSED_STORIES.save(true);
        home = Robolectric.buildActivity(Activity.class).get();
        PassedStories.activityStarted(home);
    }

    @After
    public void restore() {
        Settings.VIEW_STORIES_ANONYMOUSLY.resetToDefault();
        Settings.HIDE_PASSED_STORIES.resetToDefault();
        StorySeen.useForTests(null);
        PassedStories.resetForTests();
        ViewerAccountForTests.forget();
        clearFirst();
        HookStatus.clear();
    }

    private static SharedPreferences preferences(String file) {
        return RuntimeEnvironment.getApplication().getSharedPreferences(file, Context.MODE_PRIVATE);
    }

    private static void clearFirst() {
        for (String file : FILES) preferences(file).edit().clear().commit();
    }

    /** Facebook's process ends as it is, and starts again. */
    private static void restart() {
        ViewerAccountForTests.restart();
        StorySeen.useForTests(STORIES);
        PassedStories.resetForTests();
    }

    /** Puts something on each of the five: a friend watched to the end, a tile sent watched, a story scrolled past. */
    private void fill() {
        for (String card : FRIEND.cards) StorySeen.viewed(FRIEND, card, new Object(), null);
        StorySeen.trayHighlightsReadWatched(TILE);
        PassedStories.shownInFeed("b2", EXPIRES);
        // What you scrolled past leaves from the next visit.
        PassedStories.activityStopped(home);
        PassedStories.activityStarted(home);
    }

    /** The stores that hold what {@link #fill} put on them. */
    private static List<String> holding() {
        List<String> holding = new ArrayList<>();
        if (StorySeen.readsWatched(FRIEND)) holding.add("bucket");
        if (StorySeen.watchedHere(FRIEND.cards.get(0))) holding.add("card");
        if (StorySeen.trayHighlightsWatchedHere(TILE)) holding.add("tray");
        if (StorySeen.ownerWatched(STORIES.ownerId(FRIEND))) holding.add("owner");
        if (PassedStories.listed("b2", EXPIRES)) holding.add("passed");
        return holding;
    }

    @Test
    public void whatOneAccountWatchedIsNewOnTheOther() {
        ViewerAccountForTests.signIn(FIRST);
        fill();
        assertEquals(ALL, holding());
        ViewerAccountForTests.signIn(SECOND);
        assertEquals("shared with the other account", List.of(), holding());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("lost by switching back", ALL, holding());

        // The other account's own go in files of its own, which a restart reads back.
        ViewerAccountForTests.signIn(SECOND);
        fill();
        for (String file : FILES) preferences(file).edit().clear().commit();
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertEquals(ALL, holding());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(List.of(), holding());
    }

    /** A build without the lookup keeps one list, and the first account known after it goes on with that. */
    @Test
    public void onlyTheFirstAccountAfterTheUpdateGetsTheOldLists() {
        ViewerAccountForTests.forget();
        fill();
        assertEquals(ALL, holding());

        ViewerAccountForTests.install();
        restart();
        assertEquals("shown before anyone is known", List.of(), holding());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("", ViewerAccountForTests.ending());
        // Ended right after the first account was written down.
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertEquals(List.of(), holding());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("the update lost them", ALL, holding());
    }

    /** View stories anonymously off empties its four lists for every account, read this run or not, each time it goes off. */
    @Test
    public void turningTheSwitchOffForgetsEveryAccounts() {
        ViewerAccountForTests.signIn(FIRST);
        fill();
        ViewerAccountForTests.signIn(SECOND);
        fill();
        for (int turn = 0; turn < 2; turn++) {
            restart();
            ViewerAccountForTests.signIn(SECOND);
            Settings.VIEW_STORIES_ANONYMOUSLY.save(false);
            StorySeen.bucketMade(FRIEND);
            StorySeen.bucketMade(FRIEND);
            Settings.VIEW_STORIES_ANONYMOUSLY.save(true);
            assertEquals(List.of("passed"), holding());
            ViewerAccountForTests.signIn(FIRST);
            assertEquals("the other account's stayed", List.of("passed"), holding());
            // On again, off again in the same run.
            fill();
            assertEquals(ALL, holding());
            Settings.VIEW_STORIES_ANONYMOUSLY.save(false);
            StorySeen.bucketMade(FRIEND);
            Settings.VIEW_STORIES_ANONYMOUSLY.save(true);
            assertEquals("the second time off kept them", List.of("passed"), holding());
        }
    }

    @Test
    public void whatsWatchedBeforeTheAccountIsKnownWaitsForIt() {
        fill();
        assertEquals(List.of(), holding());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(ALL, holding());
        ViewerAccountForTests.signIn(SECOND);
        assertEquals(List.of(), holding());
    }

    /** What was asked for on one account stays that account's, even when it's used after a switch. */
    @Test
    public void aStoreHandedOutBeforeASwitchStaysWithItsAccount() {
        AccountBuckets stores = new AccountBuckets(SeenBuckets.FILE, SeenBuckets.MAX_BUCKETS, SeenBuckets.KEEP_MS);
        long now = System.currentTimeMillis();
        ViewerAccountForTests.signIn(FIRST);
        SeenBuckets first = stores.get();
        ViewerAccountForTests.signIn(SECOND);
        first.watched("b1", "s1", now);
        assertNull(stores.get().newestWatched("b1", now));
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("s1", stores.get().newestWatched("b1", now));
    }
}
