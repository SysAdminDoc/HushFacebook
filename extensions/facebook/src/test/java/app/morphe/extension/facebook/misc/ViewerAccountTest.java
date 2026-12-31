/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import static app.morphe.extension.facebook.misc.ViewerAccountForTests.FIRST;
import static app.morphe.extension.facebook.misc.ViewerAccountForTests.SECOND;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import app.morphe.extension.facebook.stories.StorySeenForTests;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.DiagnosticRedactor;

/**
 * Whose lists are used: the first account ever seen keeps the file names every list had before, any
 * other gets an ending of its own, and nobody's id shows anywhere. Before the account is known what
 * should go on a list waits, and a build without Facebook's lookup has one list for all.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ViewerAccountTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final List<String> landed = new ArrayList<>();

    @Before
    public void start() {
        ViewerAccountForTests.install();
    }

    @After
    public void restore() {
        ViewerAccountForTests.forget();
    }

    private static String endingFor(String user) {
        ViewerAccountForTests.signIn(user);
        return ViewerAccount.current();
    }

    /** The marker as it is on disk, not as Android holds it. */
    private static String onDisk() throws IOException {
        File file = new File(RuntimeEnvironment.getApplication().getDataDir(),
                "shared_prefs/" + ViewerAccount.FILE + ".xml");
        return file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8) : "";
    }

    @Test
    public void withoutTheLookupEveryAccountHasOneList() {
        ViewerAccountForTests.forget();
        assertEquals("", ViewerAccount.current());
        ViewerAccount.whenKnown(landed::add);
        assertEquals("nothing waits", Collections.singletonList(""), landed);
        assertEquals(Collections.singletonList(""), ViewerAccount.all());
        assertTrue(ViewerAccount.line(), ViewerAccount.line().startsWith("No, one list for every account"));
        assertTrue("nothing is written down", ViewerAccountForTests.accounts().getAll().isEmpty());
    }

    @Test
    public void theFirstAccountKeepsTheOldNamesAndAnotherGetsItsOwn() {
        assertEquals("", endingFor(FIRST));
        String second = endingFor(SECOND);
        assertTrue(second, second.matches("_[0-9a-f]{16}"));
        assertEquals("", endingFor(FIRST));
        assertEquals("the same every time", second, endingFor(SECOND));
        String third = endingFor("100000000000003");
        assertNotEquals(second, third);
        assertEquals(new HashSet<>(Arrays.asList("", second, third)), new HashSet<>(ViewerAccount.all()));

        // Facebook starts again, with the other account signed in first this time.
        ViewerAccountForTests.restart();
        assertEquals("the first account stays the first", second, endingFor(SECOND));
        assertEquals("", endingFor(FIRST));
    }

    /** An id is a small number, so a plain hash of it could be turned back by trying them all. */
    @Test
    public void nothingWrittenDownNamesAnAccount() throws IOException {
        endingFor(FIRST);
        String second = endingFor(SECOND);
        String written = onDisk();
        assertTrue(written, written.contains(second));
        assertFalse(written, written.contains(FIRST) || written.contains(SECOND));

        ViewerAccountForTests.install();
        endingFor(FIRST);
        assertNotEquals("the ending depends on the phone", second, endingFor(SECOND));
    }

    @Test
    public void whatWaitsGoesToTheFirstAccountKnownInItsOrder() {
        assertNull(ViewerAccount.current());
        ViewerAccount.whenKnown(ending -> landed.add("one" + ending));
        ViewerAccount.whenKnown(ending -> { throw new IllegalStateException("one that fails"); });
        ViewerAccount.whenKnown(ending -> landed.add("two" + ending));
        ViewerAccountForTests.signOut();
        assertNull("nobody signed in is no account", ViewerAccount.current());
        assertEquals(Collections.emptyList(), landed);

        // The screens a sign-in brings are enough, whether or not a list asks.
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(Arrays.asList("one", "two"), landed);
        String second = endingFor(SECOND);
        assertEquals("nothing is handed over twice", Arrays.asList("one", "two"), landed);
        ViewerAccount.whenKnown(ending -> landed.add("three" + ending));
        assertEquals(Arrays.asList("one", "two", "three" + second), landed);
    }

    @Test
    public void onlyTheNewestWait() {
        for (int i = 0; i < ViewerAccount.MOST_WAITING + 5; i++) {
            int number = i;
            ViewerAccount.whenKnown(ending -> landed.add(String.valueOf(number)));
        }
        ViewerAccountForTests.signIn(FIRST);
        assertEquals(ViewerAccount.MOST_WAITING, landed.size());
        assertEquals("the oldest went", "5", landed.get(0));
    }

    /** Signed out, a late event still belongs to the account that just left. */
    @Test
    public void theLastAccountStaysWhileNobodyIsSignedInOrFacebookCantSay() {
        endingFor(FIRST);
        String second = endingFor(SECOND);
        ViewerAccountForTests.signOut();
        assertEquals(second, ViewerAccount.current());
        ViewerAccountForTests.facebookAnswers(() -> null);
        ViewerAccount.screenChanged();
        assertEquals(second, ViewerAccount.current());
        ViewerAccountForTests.facebookAnswers(() -> { throw new IllegalStateException("closing"); });
        ViewerAccount.screenChanged();
        assertEquals(second, ViewerAccount.current());
        assertTrue(ViewerAccount.line(), ViewerAccount.line().endsWith("(IllegalStateException)"));
    }

    /** The feed asks about every post, so most answers come from the last look. */
    @Test
    public void facebookIsAskedOnceASecondAtMost() {
        ViewerAccountForTests.signIn(FIRST);
        for (int i = 0; i < 100; i++) assertEquals("", ViewerAccount.current());
        assertEquals(1, ViewerAccountForTests.looks());

        // A switch that brought no screen with it is noticed a second later.
        ViewerAccountForTests.facebookAnswers(() -> new StorySeenForTests.Session(SECOND));
        assertEquals("", ViewerAccount.current());
        ShadowSystemClock.advanceBy(Duration.ofMillis(ViewerAccount.LOOK_EVERY_MS));
        assertNotEquals("", ViewerAccount.current());
        assertEquals(2, ViewerAccountForTests.looks());
    }

    /**
     * The process can end at any moment. Before the first account is written down nobody has the old
     * lists yet, and once anything gets its ending it's on disk, so nobody else can take them.
     */
    @Test
    public void theFirstAccountIsOnDiskBeforeAnythingGoesOnItsList() throws IOException {
        List<String> disk = new ArrayList<>();
        ViewerAccount.whenKnown(ending -> {
            try {
                disk.add(onDisk());
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        });
        ViewerAccountForTests.facebookAnswers(() -> { throw new IllegalStateException("ended here"); });
        ViewerAccount.screenChanged();
        assertFalse(onDisk(), onDisk().contains("\"first\""));
        assertEquals(Collections.emptyList(), disk);

        ViewerAccountForTests.signIn(FIRST);
        assertEquals(1, disk.size());
        assertTrue(disk.get(0), disk.get(0).contains("\"first\"") && disk.get(0).contains("\"salt\""));
        ViewerAccountForTests.restart();
        assertNotEquals("", endingFor(SECOND));
    }

    @Test
    public void aLookupThatCantBeLinkedIsABuildWithoutIt() {
        ViewerAccount.whenKnown(landed::add);
        ViewerAccountForTests.facebookAnswers(() -> { throw new NoSuchMethodError("moved"); });
        ViewerAccount.screenChanged();
        assertEquals("", ViewerAccount.current());
        assertEquals("what waited goes on the one list", Collections.singletonList(""), landed);
        assertEquals("No, one list for every account: no lookup of who's signed in (NoSuchMethodError)",
                ViewerAccount.line());
        assertTrue(ViewerAccountForTests.accounts().getAll().isEmpty());
    }

    @Test
    public void theReportSaysHowSoonWithoutSayingWho() {
        assertEquals("Yes, nothing has asked who's signed in yet", ViewerAccount.line());
        ViewerAccount.current();
        assertTrue(ViewerAccount.line(), ViewerAccount.line().matches("Yes, but nobody known yet, first asked \\d+ ms after start"));
        endingFor(FIRST);
        String second = endingFor(SECOND);
        String line = ViewerAccount.line();
        assertTrue(line, line.matches("Yes, known \\d+ ms after start, first asked at \\d+ ms"));
        assertFalse(line, line.contains(FIRST) || line.contains(SECOND) || line.contains(second.substring(1)));
        assertEquals("the redactor leaves it readable", line, DiagnosticRedactor.redact(line));
    }
}
