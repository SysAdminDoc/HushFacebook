/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.SettingsContextRule;

/**
 * The hook state a report carries per family: how often Facebook reached a hook, what its
 * lookups found, and which lookups found nothing or more than one candidate.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class HookStatusTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    @After
    public void clear() {
        HookStatus.clear();
    }

    @Test
    public void aLineCountsRunsFindsAmbiguitiesAndMisses() {
        HookStatus.invoked("Reels");
        HookStatus.invoked("Reels");
        HookStatus.invoked("Reels");
        HookStatus.bound("Reels", "section item list");
        HookStatus.ambiguous("Reels", "field", "X.abc", "source", 2);
        HookStatus.missingMember("Reels", "field", "X.def", "items");

        // The miss that 'missing' counts is the one named, though the ambiguous lookup came first.
        assertEquals(Arrays.asList(
                "Reels: invoked 3, 1 found, 1 ambiguous, 1 missing. First missing: field X.def#items"),
                HookStatus.report());
        assertTrue("an ambiguous lookup is a finding a report has to carry", HookStatus.anyMissing());
    }

    /** With nothing missing, the lookup the line names is an ambiguous one, and it says so. */
    @Test
    public void aFamilyWhoseOnlyFindingIsAmbiguousDoesNotCallItMissing() {
        HookStatus.invoked("Download any reel");
        HookStatus.ambiguous("Download any reel", "field", "X.params", "com.facebook.video.engine.api.VideoDataSource", 2);

        assertEquals(Arrays.asList("Download any reel: invoked 1, 0 found, 1 ambiguous, 0 missing. First ambiguous: "
                        + "a single field X.params#com.facebook.video.engine.api.VideoDataSource (found 2)"),
                HookStatus.report());
    }

    /** A family that only ran has a line too, and a line with nothing wrong in it is no finding. */
    @Test
    public void aFamilyThatOnlyRanIsListedAndIsNoFinding() {
        HookStatus.invoked("Browser");
        assertEquals(Arrays.asList("Browser: invoked 1, 0 found, 0 missing"), HookStatus.report());
        assertEquals(false, HookStatus.anyMissing());
    }

    @Test
    public void anAmbiguityIsRecordedOnceAndKeptApartFromAMiss() {
        for (int i = 0; i < 5; i++) HookStatus.ambiguous("Reels", "field", "X.abc", "source", 2);
        HookStatus.missingMember("Reels", "field", "X.abc", "source");

        List<String> details = HookStatus.missing("Reels");
        assertEquals(details.toString(), 2, details.size());
        assertEquals("a single field X.abc#source (found 2)", details.get(0));
        assertEquals("field X.abc#source", details.get(1));
    }

    @Test
    public void runsCountedBeforeAClearComeBackAddedToTheOnesSince() {
        HookStatus.invoked("Feed");
        HookStatus.invoked("Feed");
        HookStatus.Snapshot before = HookStatus.snapshotAndClear();
        HookStatus.invoked("Feed");

        HookStatus.restore(before);
        assertEquals(Arrays.asList("Feed: invoked 3, 0 found, 0 missing"), HookStatus.report());
    }

    /**
     * What a hook decided, counted under a fixed name, goes on its family's line in the order it
     * was first counted. A family whose only runs are decisions still gets a line, which is what a
     * reel sidebar built without its button needs: the tap counter never runs there.
     */
    @Test
    public void countedDecisionsAreNamedOnTheFamilyLine() {
        HookStatus.counted("Download any reel", "UDD sidebar with Download");
        HookStatus.counted("Download any reel", "FbShorts sidebar");
        HookStatus.counted("Download any reel", "UDD sidebar with Download");

        assertEquals(Arrays.asList("Download any reel: invoked 0, 0 found, 0 missing. "
                        + "Counted: UDD sidebar with Download 2, FbShorts sidebar 1"),
                HookStatus.report());
        assertEquals("a count is no finding", false, HookStatus.anyMissing());
        assertEquals(Arrays.asList("Download any reel: invoked 0, 0 found, 0 missing. "
                        + "Counted: UDD sidebar with Download 2, FbShorts sidebar 1 (paused)"),
                HookStatus.report(" (paused)"));
    }

    /**
     * A family keeps twenty-four names at most, so a caller that passes varying text can't grow the
     * report, while Picture-in-picture's eighteen fixed ones all fit.
     */
    @Test
    public void aFamilyCountsTwentyFourNamesAtMost() {
        for (int i = 0; i < 40; i++) HookStatus.counted("Reels", "kind " + i);
        String line = HookStatus.report().get(0);
        assertTrue(line, line.contains("kind 23 1"));
        assertTrue(line, !line.contains("kind 24"));
    }

    @Test
    public void countsTakenBeforeAClearComeBackAddedToTheOnesSince() {
        HookStatus.counted("Reels", "shown");
        HookStatus.counted("Reels", "shown");
        HookStatus.Snapshot before = HookStatus.snapshotAndClear();
        HookStatus.counted("Reels", "off");
        HookStatus.counted("Reels", "shown");

        HookStatus.restore(before);
        assertEquals(Arrays.asList("Reels: invoked 0, 0 found, 0 missing. Counted: shown 3, off 1"),
                HookStatus.report());
    }

    /** Hooks call it before their own guard, so nothing it is handed may throw into the host. */
    @Test
    public void countingADecisionNeverThrows() {
        HookStatus.counted(null, "shown");
        HookStatus.counted("Reels", null);
        assertEquals(Arrays.asList(), HookStatus.report());
    }

    /** Hooks call it before their own guard, so nothing it is handed may throw into the host. */
    @Test
    public void countingARunNeverThrows() {
        HookStatus.invoked(null);
        HookStatus.invoked("");
        assertEquals(Arrays.asList(": invoked 1, 0 found, 0 missing"), HookStatus.report());
    }

    /**
     * "It's on and nothing happened" (#774): a family ran once a hook of its own was reached or
     * counted a decision, under its name or a longer name of its own. A lookup that found what it
     * wanted, or one that missed, is not a run.
     */
    @Test
    public void aFamilyRanOnlyOnceAHookOfItsOwnRanUnderAnyOfItsNames() {
        assertFalse(HookStatus.ran("Download any story"));
        HookStatus.bound("Download any story", "player sources");
        HookStatus.missingViewId("Download any story", "button");
        assertFalse("bound and missing, but never invoked", HookStatus.ran("Download any story"));
        HookStatus.invoked("Download any story (player sources)");
        assertTrue("a longer name of its own counts", HookStatus.ran("Download any story"));
        HookStatus.invoked("Hide Reelsy");
        assertFalse("another name that starts the same isn't its", HookStatus.ran("Hide Reels"));
        HookStatus.counted("Hide Reels", "left out");
        assertTrue("a counted decision is a run", HookStatus.ran("Hide Reels"));
        assertFalse(HookStatus.ran(null));
    }

    /**
     * Which form of each screen this account was served (#774, #772, #701, #691, #724): the words
     * the code knows each form by, in the order first seen, unknown for one it didn't recognize, and
     * nothing for a screen not reached. Facebook builds a screen once, so a clear keeps them.
     */
    @Test
    public void screenFormsKeepTheirWordsAndSayUnknownForOneNotRecognized() {
        HookStatus.forgetScreenForms();
        assertEquals("", HookStatus.screenForms("Search"));
        HookStatus.screenForm("Search", null);
        assertEquals("unknown", HookStatus.screenForms("Search"));
        HookStatus.screenForm("Search", "wrapped rows");
        HookStatus.screenForm("Search", "server page");
        HookStatus.screenForm("Search", "wrapped rows");
        HookStatus.screenForm("Search", null);
        assertEquals("wrapped rows, server page", HookStatus.screenForms("Search"));
        HookStatus.clear();
        assertEquals("wrapped rows, server page", HookStatus.screenForms("Search"));
        assertEquals("", HookStatus.screenForms("Tab bar"));
        HookStatus.screenForm(null, "classic");
        HookStatus.forgetScreenForms();
        assertEquals("", HookStatus.screenForms("Search"));
    }
}
