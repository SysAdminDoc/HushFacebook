/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import static app.morphe.extension.facebook.misc.ViewerAccountForTests.FIRST;
import static app.morphe.extension.facebook.misc.ViewerAccountForTests.SECOND;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.misc.ViewerAccountForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * Each Facebook account has its own Recently watched and its own pictures. They were one list, so
 * one account's page showed what the other had watched. The first account after the update goes on
 * with the old list, and a watch lands on the account it began under, however late it's written.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class RecentlyWatchedAccountsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Context context = RuntimeEnvironment.getApplication();

    @Before
    public void start() {
        ViewerAccountForTests.install();
        ResumePlaybackForTests.install();
        firstOnDisk().edit().clear().commit();
        deletePictures("");
        install();
        Settings.RECENTLY_WATCHED.save(true);
    }

    @After
    public void restore() {
        Settings.RECENTLY_WATCHED.resetToDefault();
        Settings.RECENTLY_WATCHED_KEEP.resetToDefault();
        firstOnDisk().edit().clear().commit();
        deletePictures("");
        ResumePlaybackForTests.forget();
        RecentlyWatchedForTests.forget();
        ViewerAccountForTests.forget();
    }

    /** The real files, with checks that wait to be run and writes that land at once. */
    private static void install() {
        RecentlyWatchedForTests.install();
        RecentlyWatched.listForTests = null;
    }

    /** Facebook's process ends as it is, and starts again. */
    private static void restart() {
        ViewerAccountForTests.restart();
        install();
    }

    /** The list everyone had before the update, and the first account's since. */
    private SharedPreferences firstOnDisk() {
        return context.getSharedPreferences(WatchedList.FILE, Context.MODE_PRIVATE);
    }

    private void deletePictures(String ending) {
        WatchedThumbs.keepOnly(context, ending, new ArrayList<>());
    }

    private static RecentlyWatched.Entry story(String id) {
        return new RecentlyWatched.Entry(RecentlyWatched.STORY, id, null, null, "bucket", System.currentTimeMillis(), 0);
    }

    /** A story watched on the account you're on, its picture kept as a frame of the viewer would be. */
    private void watch(String id) {
        RecentlyWatched.storyViewed(id, "bucket", null);
        keepPicture(ViewerAccountForTests.ending(), id);
    }

    private void keepPicture(String ending, String id) {
        Bitmap frame = Bitmap.createBitmap(360, 640, Bitmap.Config.ARGB_8888);
        frame.eraseColor(Color.RED);
        assertTrue(WatchedThumbs.keep(context, ending, RecentlyWatched.STORY, id, frame));
    }

    private boolean pictured(String id) {
        return WatchedThumbs.of(context, ViewerAccountForTests.ending(), story(id)) != null;
    }

    private static List<String> listed() {
        List<String> ids = new ArrayList<>();
        for (RecentlyWatched.Entry entry : RecentlyWatched.entries()) ids.add(entry.id);
        return ids;
    }

    @Test
    public void whatOneAccountWatchedIsNotOnTheOthersPage() {
        ViewerAccountForTests.signIn(FIRST);
        watch("a");
        assertEquals(List.of("a"), listed());
        assertTrue(pictured("a"));

        ViewerAccountForTests.signIn(SECOND);
        assertEquals("the other account's page showed it", List.of(), listed());
        assertFalse(pictured("a"));
        watch("b");
        assertEquals(List.of("b"), listed());

        ViewerAccountForTests.signIn(FIRST);
        assertEquals(List.of("a"), listed());
        assertTrue(pictured("a"));
        assertFalse(pictured("b"));

        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertEquals(List.of("b"), listed());
        assertTrue(pictured("b"));
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(List.of("a"), listed());
    }

    @Test
    public void onlyTheFirstAccountAfterTheUpdateGetsTheOldList() {
        new WatchedList(firstOnDisk()).add(story("old"));
        keepPicture("", "old");
        // Ended before anyone was known, and again right after the first account was.
        assertEquals("shown before anyone is known", List.of(), listed());
        restart();
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("", ViewerAccountForTests.ending());
        restart();

        ViewerAccountForTests.signIn(SECOND);
        assertEquals(List.of(), listed());
        assertFalse(pictured("old"));
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("the update lost the list", List.of("old"), listed());
        assertTrue(pictured("old"));
    }

    @Test
    public void aWatchWrittenAfterASwitchGoesToTheAccountItBeganUnder() {
        ArrayDeque<Runnable> work = new ArrayDeque<>();
        ViewerAccountForTests.signIn(FIRST);
        RecentlyWatched.writer = work::add;
        RecentlyWatched.storyViewed("a", "bucket", null);
        ResumePlaybackForTests.Player player = new ResumePlaybackForTests.Player(
                new ResumePlaybackForTests.Params("123456782", 30_000));
        RecentlyWatched.started(player);

        ViewerAccountForTests.signIn(SECOND);
        player.position = 3_000;
        RecentlyWatchedForTests.runChecks();
        while (!work.isEmpty()) work.remove().run();
        assertEquals("a late write went to the account signed in by then", List.of(), listed());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(2, listed().size());
        assertTrue(listed().toString(), listed().containsAll(List.of("a", "123456782")));
    }

    @Test
    public void aWatchBeforeTheAccountIsKnownWaitsForIt() {
        new WatchedList(firstOnDisk()).add(story("old"));
        RecentlyWatched.storyViewed("early", "bucket", null);
        assertEquals(List.of(), listed());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(2, listed().size());
        assertTrue(listed().toString(), listed().containsAll(List.of("early", "old")));
        ViewerAccountForTests.signIn(SECOND);
        assertEquals(List.of(), listed());
    }

    @Test
    public void clearEmptiesOnlyTheAccountYoureOn() {
        ViewerAccountForTests.signIn(FIRST);
        watch("a");
        ViewerAccountForTests.signIn(SECOND);
        watch("b");
        RecentlyWatched.clear();
        assertEquals(List.of(), listed());
        assertFalse(pictured("b"));
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("Clear took another account's list", List.of("a"), listed());
        assertTrue(pictured("a"));
    }

    /** Before Facebook says who's signed in, Clear empties the list of whoever was last, with its pictures. */
    @Test
    public void clearBeforeAnyoneIsKnownEmptiesTheLastAccounts() {
        ViewerAccountForTests.signIn(FIRST);
        watch("a");
        ViewerAccountForTests.signIn(SECOND);
        watch("b");
        restart();
        RecentlyWatched.clear();
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertEquals("it came back", List.of(), listed());
        assertFalse(pictured("b"));
        ViewerAccountForTests.signIn(FIRST);
        assertEquals("Clear took another account's list", List.of("a"), listed());
        assertTrue(pictured("a"));
    }

    /** The other account may not be signed in for weeks, and its entries still leave when their time is up. */
    @Test
    public void everyAccountsListRunsOutOnTime() {
        Settings.RECENTLY_WATCHED_KEEP.save(RecentlyWatched.Keep.SEVEN_DAYS);
        ViewerAccountForTests.signIn(FIRST);
        watch("a");
        assertNotNull(WatchedThumbs.of(context, "", story("a")));
        ViewerAccountForTests.signIn(SECOND);
        watch("b");
        assertTrue(firstOnDisk().getAll().toString().contains("\"a\""));
        restart();
        ViewerAccountForTests.signIn(SECOND);
        RecentlyWatchedForTests.clockAt(System.currentTimeMillis() + 8 * RecentlyWatched.DAY_MS);
        RecentlyWatched.age();
        assertFalse(firstOnDisk().getAll().toString(), firstOnDisk().getAll().toString().contains("\"a\""));
        assertNull(WatchedThumbs.of(context, "", story("a")));
        assertEquals(List.of(), listed());
        assertFalse(pictured("b"));
    }

    @Test
    public void withoutTheLookupItsOneListAsBefore() {
        ViewerAccountForTests.forget();
        new WatchedList(firstOnDisk()).add(story("old"));
        watch("new");
        assertEquals(2, listed().size());
        assertTrue(listed().toString(), listed().containsAll(List.of("new", "old")));
        File[] pictures = WatchedThumbs.folder(context, "").listFiles();
        assertEquals(1, pictures == null ? 0 : pictures.length);
    }
}
