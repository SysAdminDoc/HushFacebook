/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import static app.morphe.extension.facebook.misc.ViewerAccountForTests.FIRST;
import static app.morphe.extension.facebook.misc.ViewerAccountForTests.SECOND;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.feed.SeenPostsForTests.Story;
import app.morphe.extension.facebook.misc.ViewerAccountForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Each Facebook account has its own seen posts and played videos. They were one list, so a post
 * scrolled past on one account stayed out of the other's feed. The first account after the update
 * goes on with the old list, a switch needs no restart, and nothing lands on the wrong account.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SeenPostsAccountsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    @Rule public final TemporaryFolder folder = new TemporaryFolder();

    private static final long NOW = 1_000_000_000_000L;
    private static final String VIDEO = "123456782";
    private static final String OTHER_VIDEO = "123456783";

    private final Story post = new Story("seen by the first account");
    private final Story other = new Story("seen by the second account");
    private final ArrayList<?> cards = new ArrayList<>(List.of(VIDEO, OTHER_VIDEO));
    /** The list everyone had before the update, and the first account's since. */
    private File file;

    @Before
    public void start() {
        HookStatus.clear();
        FeedFilterCounters.clear();
        file = new File(folder.getRoot(), "seen.txt");
        ViewerAccountForTests.install();
        install();
        Settings.HIDE_SEEN_POSTS.save(true);
    }

    @After
    public void restore() {
        Settings.HIDE_SEEN_POSTS.resetToDefault();
        SeenPosts.resetForTests();
        ViewerAccountForTests.forget();
        HookStatus.clear();
        FeedFilterCounters.clear();
    }

    private void install() {
        SeenPosts.resetForTests();
        SeenPosts.inBuildForTests = Boolean.TRUE;
        SeenPosts.fileForTests = file;
        SeenPosts.laterForTests = () -> { };
        SeenPosts.backgroundForTests = Runnable::run;
        SeenPosts.clock = () -> NOW;
    }

    /** Facebook's process ends as it is, and starts again. */
    private void restart() {
        ViewerAccountForTests.restart();
        install();
    }

    private static boolean hidden(Story story) {
        return SeenPosts.REASON.equals(SeenPosts.hideReason(story));
    }

    private List<?> shelf() {
        return SeenPosts.reelCards(cards, Object::toString);
    }

    /** The list a build from before the update left. */
    private void writeOldList(Story story) throws IOException {
        Files.write(file.toPath(), (NOW + " " + SeenPosts.idOf(story) + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** What's on disk in the files whose names say they're another account's than the first. */
    private String othersOnDisk() throws IOException {
        StringBuilder held = new StringBuilder();
        for (File one : folder.getRoot().listFiles()) {
            if (one.equals(file)) continue;
            held.append(new String(Files.readAllBytes(one.toPath()), StandardCharsets.UTF_8));
        }
        return held.toString();
    }

    private String firstOnDisk() throws IOException {
        return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
    }

    @Test
    public void aPostSeenOnOneAccountStaysInTheOthersFeed() {
        ViewerAccountForTests.signIn(FIRST);
        SeenPosts.seen(post);
        assertTrue(hidden(post));

        ViewerAccountForTests.signIn(SECOND);
        assertFalse("the other account's feed lost a post it never saw", hidden(post));
        SeenPosts.seen(other);
        assertTrue(hidden(other));

        ViewerAccountForTests.signIn(FIRST);
        assertTrue("it came back after switching back", hidden(post));
        assertFalse(hidden(other));

        SeenPosts.writeNow();
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertFalse(hidden(post));
        assertTrue(hidden(other));
        ViewerAccountForTests.signIn(FIRST);
        assertTrue(hidden(post));
        assertFalse(hidden(other));
    }

    @Test
    public void aReelPlayedOnOneAccountStaysOnTheOthersShelf() {
        ViewerAccountForTests.signIn(FIRST);
        SeenPosts.watched(VIDEO, SeenPosts.videoGeneration());
        assertEquals(List.of(OTHER_VIDEO), shelf());
        ViewerAccountForTests.signIn(SECOND);
        assertSame("the other account's shelf lost a reel it never played", cards, shelf());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(List.of(OTHER_VIDEO), shelf());
    }

    @Test
    public void onlyTheFirstAccountAfterTheUpdateGetsTheOldList() throws IOException {
        writeOldList(post);
        ViewerAccountForTests.signIn(FIRST);
        assertTrue("the update lost the list", hidden(post));
        ViewerAccountForTests.signIn(SECOND);
        assertFalse(hidden(post));
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertFalse("another account got it by being the first after a restart", hidden(post));
        ViewerAccountForTests.signIn(FIRST);
        assertTrue(hidden(post));
    }

    /** Ended before the first account is written down, and again right after: the list is whole both times. */
    @Test
    public void aProcessEndedHalfWayLosesNothing() throws IOException {
        writeOldList(post);
        byte[] old = Files.readAllBytes(file.toPath());
        assertFalse(hidden(post));
        SeenPosts.flush();
        restart();
        assertArrayEquals(old, Files.readAllBytes(file.toPath()));

        ViewerAccountForTests.signIn(FIRST);
        assertEquals("", ViewerAccountForTests.ending());
        restart();
        assertArrayEquals(old, Files.readAllBytes(file.toPath()));
        ViewerAccountForTests.signIn(SECOND);
        assertFalse(hidden(post));
        ViewerAccountForTests.signIn(FIRST);
        assertTrue(hidden(post));
    }

    @Test
    public void aWriteThatWaitedThroughASwitchGoesToTheAccountThatSawThePost() throws IOException {
        ViewerAccountForTests.signIn(FIRST);
        SeenPosts.seen(post);
        // Its write is still waiting when the other account comes on.
        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.seen(other);
        SeenPosts.startWrite();

        String first = firstOnDisk();
        String second = othersOnDisk();
        assertTrue(first, first.contains(SeenPosts.idOf(post)) && !first.contains(SeenPosts.idOf(other)));
        assertTrue(second, second.contains(SeenPosts.idOf(other)) && !second.contains(SeenPosts.idOf(post)));
    }

    @Test
    public void aReelStillPlayingThroughASwitchGoesToTheAccountThatStartedIt() {
        ViewerAccountForTests.signIn(FIRST);
        long began = SeenPosts.videoGeneration();
        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.watched(VIDEO, began);
        assertSame(cards, shelf());
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(List.of(OTHER_VIDEO), shelf());
    }

    @Test
    public void beforeTheAccountIsKnownNothingIsHiddenAndNothingIsLost() throws IOException {
        writeOldList(other);
        assertFalse("judged against a list that may be someone else's", hidden(other));
        SeenPosts.seen(post);
        long began = SeenPosts.videoGeneration();
        assertTrue("the playback check has to go on", began >= 0);
        SeenPosts.watched(VIDEO, began);
        assertFalse(hidden(post));
        assertSame(cards, shelf());
        SeenPosts.flush();
        assertFalse(firstOnDisk(), firstOnDisk().contains(SeenPosts.idOf(post)));

        ViewerAccountForTests.signIn(FIRST);
        assertTrue("a post seen before the account was known was lost", hidden(post));
        assertTrue("the old list was lost", hidden(other));
        assertEquals(List.of(OTHER_VIDEO), shelf());
        ViewerAccountForTests.signIn(SECOND);
        assertFalse(hidden(post));
        assertSame(cards, shelf());
    }

    @Test
    public void forgetEmptiesTheAccountYoureOnAndTheSwitchEveryAccounts() throws IOException {
        ViewerAccountForTests.signIn(FIRST);
        SeenPosts.seen(post);
        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.seen(other);
        SeenPosts.writeNow();

        SeenPosts.clear();
        assertFalse(hidden(other));
        assertEquals("", othersOnDisk());
        ViewerAccountForTests.signIn(FIRST);
        assertTrue("Forget took another account's list", hidden(post));

        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.seen(other);
        SeenPosts.writeNow();
        restart();
        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.switchedOff();
        assertEquals("a list not read in this run stayed", "", firstOnDisk());
        assertEquals("", othersOnDisk());
        assertFalse(hidden(other));
        ViewerAccountForTests.signIn(FIRST);
        assertFalse(hidden(post));
    }

    /** Before Facebook says who's signed in, Forget empties the list of whoever was last, at once and on disk. */
    @Test
    public void forgetBeforeAnyoneIsKnownEmptiesTheLastAccounts() throws IOException {
        ViewerAccountForTests.signIn(FIRST);
        SeenPosts.seen(post);
        ViewerAccountForTests.signIn(SECOND);
        SeenPosts.seen(other);
        SeenPosts.writeNow();
        restart();

        SeenPosts.clear();
        assertEquals("the list is still on disk", "", othersOnDisk());
        restart();
        ViewerAccountForTests.signIn(SECOND);
        assertFalse(hidden(other));
        ViewerAccountForTests.signIn(FIRST);
        assertTrue("Forget took another account's list", hidden(post));
    }

    @Test
    public void withoutTheLookupItsOneListAsBefore() throws IOException {
        ViewerAccountForTests.forget();
        writeOldList(post);
        assertTrue(hidden(post));
        SeenPosts.seen(other);
        SeenPosts.writeNow();
        assertTrue(firstOnDisk().contains(SeenPosts.idOf(post)));
        assertTrue(firstOnDisk().contains(SeenPosts.idOf(other)));
        assertEquals("", othersOnDisk());
    }

    /** A list that couldn't be read is still on disk, so what's seen meanwhile must not replace it. */
    @Test
    public void aListThatCouldNotBeReadIsNotWrittenOver() throws IOException {
        writeOldList(post);
        byte[] old = Files.readAllBytes(file.toPath());
        ViewerAccountForTests.signIn(FIRST);
        // Windows refuses to read a file another handle has locked.
        try (FileChannel holder = FileChannel.open(file.toPath(), StandardOpenOption.WRITE);
             FileLock ignored = holder.lock()) {
            org.junit.Assume.assumeFalse("a locked file reads fine here", hidden(post));
        }
        SeenPosts.seen(other);
        assertTrue(hidden(other));
        SeenPosts.writeNow();
        assertArrayEquals("the list was written over", old, Files.readAllBytes(file.toPath()));
        restart();
        ViewerAccountForTests.signIn(FIRST);
        assertTrue(hidden(post));

        // Forget still empties it.
        SeenPosts.clear();
        assertEquals("", firstOnDisk());
        assertNull(SeenPosts.hideReason(post));
    }
}
