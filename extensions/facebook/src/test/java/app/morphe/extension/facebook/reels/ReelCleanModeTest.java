/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Always use Clean mode: with the switch on, each part of the Reels viewer that reads Facebook's
 * remembered Clean mode flag as it's made gets a yes, and each one is counted. A yes from Facebook
 * passes as it came. Off, paused, or before the settings are ready, Facebook's answer is kept.
 * The Clean mode button (#304) takes the sticky way, and a reel taken out keeps its button while
 * an ad's plain no doesn't.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelCleanModeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Facebook's Clean mode store, held here: ReelCleanMode keeps it weakly, and a GC lost a bare one. */
    private final Object store = new Object();

    @Before
    public void start() {
        HookStatus.clear();
        ReelCleanMode.store = null;
        ReelCleanMode.chosen = false;
        ReelCleanMode.sidebarInBuild = Boolean.FALSE;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.REEL_CLEAN_MODE.resetToDefault();
        Settings.REEL_CLEAN_BUTTON.resetToDefault();
        ReelCleanMode.store = null;
        ReelCleanMode.chosen = false;
        ReelCleanMode.sidebarInBuild = null;
        HookStatus.clear();
    }

    @Test
    public void aReelTakenOutGoesBackThroughTheSidebarButtonWhenTheBuildHasIt() {
        Settings.REEL_CLEAN_MODE.save(true);
        ReelCleanMode.keepStore(store);
        ReelCleanMode.sidebarInBuild = Boolean.TRUE;
        assertFalse("the button's own switch doesn't start off", Settings.REEL_CLEAN_BUTTON.get());
        assertTrue("Always use Clean mode left the sidebar without its way back", ReelCleanMode.cleanButton());

        Object[] left = {Boolean.FALSE};
        ReelCleanMode.markLeftClean(left);
        assertSame("Facebook's button was kept over the sidebar's last buttons",
                ReelCleanMode.LEFT_CLEAN, ReelCleanMode.cleanButtonState(left[0]));
        assertTrue("the hand-over wasn't counted", statusLine().contains(ReelCleanMode.WAY_BACK_IN_SIDEBAR + " 1"));
        assertSame("a clean reel's button changed", Boolean.TRUE, ReelCleanMode.cleanButtonState(Boolean.TRUE));

        // A build without the sidebar's button, or without the store it goes through, keeps Facebook's.
        ReelCleanMode.sidebarInBuild = Boolean.FALSE;
        assertSame("a build without the sidebar button lost the way back",
                Boolean.TRUE, ReelCleanMode.cleanButtonState(left[0]));
        ReelCleanMode.sidebarInBuild = Boolean.TRUE;
        ReelCleanMode.store = null;
        assertSame("without a store the way back went", Boolean.TRUE, ReelCleanMode.cleanButtonState(left[0]));
        assertFalse("without a store the sidebar got a button that does nothing", ReelCleanMode.cleanButton());

        Settings.REEL_CLEAN_MODE.save(false);
        ReelCleanMode.keepStore(store);
        assertFalse("with both switches off the sidebar got the button", ReelCleanMode.cleanButton());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":")) return line;
        }
        return null;
    }

    @Test
    public void onEveryPartStartsCleanAndIsCounted() {
        Settings.REEL_CLEAN_MODE.save(true);
        // The overlay, the footer and the unified player's controls read the flag as a boolean,
        // the video controls through Facebook's helper that boxes it.
        assertTrue("the overlay started with its buttons", ReelCleanMode.startClean(false));
        assertTrue("the footer started outside Clean mode", ReelCleanMode.startClean(false));
        assertTrue("the player controls started outside Clean mode", ReelCleanMode.startClean(false));
        assertSame("the boxed read wasn't turned into a yes", Boolean.TRUE, ReelCleanMode.startClean(Boolean.FALSE));
        assertEquals(FamilyNames.REEL_DECLUTTER + ": invoked 4, 1 found, 0 missing. Counted: "
                + ReelCleanMode.STARTED_CLEAN + " 4", statusLine());
    }

    @Test
    public void facebooksYesPassesAsItCame() {
        // An account with sticky Clean mode that left it on: nothing to change, nothing counted.
        Boolean facebooks = Boolean.TRUE;
        assertTrue(ReelCleanMode.startClean(true));
        assertSame(facebooks, ReelCleanMode.startClean(facebooks));
        Settings.REEL_CLEAN_MODE.save(true);
        assertTrue(ReelCleanMode.startClean(true));
        assertSame(facebooks, ReelCleanMode.startClean(facebooks));
        String line = statusLine();
        assertFalse("a yes Facebook gave was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void offOrPausedFacebookDecides() {
        assertFalse("the switch doesn't start off", Settings.REEL_CLEAN_MODE.get());
        assertFalse("off, a reel started clean", ReelCleanMode.startClean(false));
        assertSame("off, the boxed read changed", Boolean.FALSE, ReelCleanMode.startClean(Boolean.FALSE));
        assertNull("off, a missing answer was filled in", ReelCleanMode.startClean((Boolean) null));

        Settings.REEL_CLEAN_MODE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " started a reel clean", ReelCleanMode.startClean(false));
            assertSame("a Hushfacebook paused by " + reason + " changed the boxed read",
                    Boolean.FALSE, ReelCleanMode.startClean(Boolean.FALSE));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() ->
                assertFalse("a reel started clean before the settings were ready", ReelCleanMode.startClean(false)));

        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the reel didn't start clean", ReelCleanMode.startClean(false));
    }

    @Test
    public void onTheButtonTakesTheStickyWayAndIsCounted() {
        Settings.REEL_CLEAN_MODE.save(true);
        // The tap and the store's setter each ask the sticky check once.
        assertTrue("the tap didn't take the sticky way", ReelCleanMode.stickyClean(false));
        assertTrue("the setter didn't take the sticky way", ReelCleanMode.stickyClean(false));
        assertTrue("an account with sticky Clean mode lost it", ReelCleanMode.stickyClean(true));
        assertEquals(FamilyNames.REEL_DECLUTTER + ": invoked 3, 1 found, 0 missing. Counted: "
                + ReelCleanMode.SWITCHED_BY_BUTTON + " 2", statusLine());
    }

    @Test
    public void onAReelTakenOutKeepsItsButtonAndAnAdDoesNot() {
        Settings.REEL_CLEAN_MODE.save(true);
        Object[] left = {Boolean.FALSE};
        assertSame("the listener's update changed", left, ReelCleanMode.markLeftClean(left));
        assertSame("a reel taken out wasn't marked", ReelCleanMode.LEFT_CLEAN, left[0]);
        assertEquals("the mark doesn't read as a no to Facebook", Boolean.FALSE, left[0]);
        assertSame("the button left a reel the person took out", Boolean.TRUE, ReelCleanMode.cleanButtonState(left[0]));

        Object[] back = {Boolean.TRUE};
        ReelCleanMode.markLeftClean(back);
        assertSame("a reel put back in Clean mode was marked", Boolean.TRUE, back[0]);
        assertSame("a clean reel's value changed", Boolean.TRUE, ReelCleanMode.cleanButtonState(Boolean.TRUE));

        // An ad starts with Facebook's own no and never hears the event, so it keeps no button.
        assertSame("an ad got the button", Boolean.FALSE, ReelCleanMode.cleanButtonState(Boolean.FALSE));
        assertNull("a missing value was filled in", ReelCleanMode.cleanButtonState(null));
        Object[] other = {Boolean.FALSE, Boolean.FALSE};
        ReelCleanMode.markLeftClean(other);
        assertSame("an update with more than the value was marked", Boolean.FALSE, other[0]);
        assertNull("a missing update broke", ReelCleanMode.markLeftClean(null));
    }

    @Test
    public void aKeptButtonIsLaidOverTheDetailsAndAClearOneLiftedOffTheSeekBar() throws InterruptedException {
        Settings.REEL_CLEAN_MODE.save(true);
        Object[] left = {Boolean.FALSE};
        ReelCleanMode.markLeftClean(left);
        ReelCleanMode.cleanButtonState(left[0]);
        assertTrue("a kept button stayed in the column under the details (#329)", ReelCleanMode.floatCleanButton());

        // The button over a clean reel sat right on the seek bar, so taps moved the video (#391).
        ReelCleanMode.cleanButtonState(Boolean.TRUE);
        assertTrue("a clean reel's button stayed on the seek bar", ReelCleanMode.floatCleanButton());
        String line = statusLine();
        assertTrue("the kept and the lifted button weren't told apart: " + line, line != null
                && line.contains(ReelCleanMode.FLOATED_BUTTON + " 1") && line.contains(ReelCleanMode.LIFTED_BUTTON + " 1"));

        // A kept button's read doesn't carry over to the next button, on this thread or another.
        ReelCleanMode.cleanButtonState(left[0]);
        boolean[] elsewhere = {false};
        Thread other = new Thread(() -> elsewhere[0] = ReelCleanMode.floatCleanButton());
        other.start();
        other.join();
        assertTrue("a clean reel's button on another thread stayed on the seek bar", elsewhere[0]);
        assertTrue("this thread's kept button was lost", ReelCleanMode.floatCleanButton());
        assertTrue("the next button wasn't lifted", ReelCleanMode.floatCleanButton());
        line = statusLine();
        assertTrue("each button wasn't counted once, as what it is: " + line, line != null
                && line.contains(ReelCleanMode.FLOATED_BUTTON + " 2") && line.contains(ReelCleanMode.LIFTED_BUTTON + " 3"));

        // The sidebar's Clean mode button alone lifts it too, since that's its way in.
        Settings.REEL_CLEAN_MODE.save(false);
        Settings.REEL_CLEAN_BUTTON.save(true);
        ReelCleanMode.cleanButtonState(Boolean.TRUE);
        assertTrue("with the sidebar button on, the button stayed on the seek bar", ReelCleanMode.floatCleanButton());

        // Both off, or paused, the button is Facebook's again and nothing moves.
        Settings.REEL_CLEAN_BUTTON.save(false);
        ReelCleanMode.cleanButtonState(left[0]);
        assertFalse("off, a kept button moved", ReelCleanMode.floatCleanButton());
        ReelCleanMode.cleanButtonState(Boolean.TRUE);
        assertFalse("off, a clean reel's button moved", ReelCleanMode.floatCleanButton());
        Settings.REEL_CLEAN_MODE.save(true);
        Settings.REEL_CLEAN_BUTTON.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ReelCleanMode.cleanButtonState(left[0]);
        assertFalse("paused, a kept button moved", ReelCleanMode.floatCleanButton());
        ReelCleanMode.cleanButtonState(Boolean.TRUE);
        assertFalse("paused, a clean reel's button moved", ReelCleanMode.floatCleanButton());
    }

    @Test
    public void offOrPausedTheButtonIsFacebooks() {
        assertFalse("off, the button took the sticky way", ReelCleanMode.stickyClean(false));
        Object[] left = {Boolean.FALSE};
        ReelCleanMode.markLeftClean(left);
        assertSame("off, a reel taken out was marked", Boolean.FALSE, left[0]);

        // A reel marked while on, then the switch goes off: Facebook's no again, and its button goes.
        Settings.REEL_CLEAN_MODE.save(true);
        ReelCleanMode.markLeftClean(left);
        Settings.REEL_CLEAN_MODE.save(false);
        assertSame("off, a marked reel kept its button", ReelCleanMode.LEFT_CLEAN, ReelCleanMode.cleanButtonState(left[0]));

        Settings.REEL_CLEAN_MODE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " took the sticky way", ReelCleanMode.stickyClean(false));
            Object[] paused = {Boolean.FALSE};
            ReelCleanMode.markLeftClean(paused);
            assertSame("a Hushfacebook paused by " + reason + " marked a reel", Boolean.FALSE, paused[0]);
            assertSame("a Hushfacebook paused by " + reason + " kept a marked reel's button",
                    ReelCleanMode.LEFT_CLEAN, ReelCleanMode.cleanButtonState(left[0]));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() ->
                assertFalse("the button took the sticky way before the settings were ready", ReelCleanMode.stickyClean(false)));

        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void theSwitchNeedsNoRestartAndTravelsWithCleanUpReels() {
        assertFalse("a new reel reads the switch as it's made", Settings.REEL_CLEAN_MODE.rebootApp);
        assertTrue("Pause and the report don't know the switch",
                PatchFamily.REEL_DECLUTTER.switches.contains(Settings.REEL_CLEAN_MODE));
        assertFalse("a new sidebar reads the button's switch as it's made", Settings.REEL_CLEAN_BUTTON.rebootApp);
        assertTrue("Pause and the report don't know the button's switch",
                PatchFamily.REEL_DECLUTTER.switches.contains(Settings.REEL_CLEAN_BUTTON));
    }

    /**
     * Issue #391: the sidebar's Clean mode button turns Clean mode on through the store, and only
     * once the store was kept, which a build without Clean up Reels never does.
     */
    @Test
    public void theSidebarButtonNeedsItsSwitchAndTheStore() {
        assertFalse("the button's switch doesn't start off", Settings.REEL_CLEAN_BUTTON.get());
        Object facebooks = new Object();
        ReelCleanMode.keepStore(facebooks);
        assertFalse("off, the sidebar got the button", ReelCleanMode.cleanButton());

        Settings.REEL_CLEAN_BUTTON.save(true);
        assertTrue("on with a store, the sidebar got no button", ReelCleanMode.cleanButton());
        ReelCleanMode.store = null;
        assertFalse("without a store, the sidebar got a button that does nothing", ReelCleanMode.cleanButton());
        ReelCleanMode.keepStore(null);
        assertFalse("a missing store was kept", ReelCleanMode.cleanButton());

        ReelCleanMode.keepStore(facebooks);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook showed the button", ReelCleanMode.cleanButton());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("the button showed before the settings were ready", ReelCleanMode.cleanButton()));
        assertEquals("Clean mode", ReelCleanMode.cleanLabel());
    }

    @Test
    public void aTapOnTheSidebarButtonIsCountedOnlyWithAStore() {
        Settings.REEL_CLEAN_BUTTON.save(true);
        ReelCleanMode.enterClean(null);
        String line = statusLine();
        assertFalse("a tap with no store was counted: " + line, line != null && line.contains("Counted"));

        Object facebooks = new Object();
        ReelCleanMode.keepStore(facebooks);
        ReelCleanMode.enterClean(null);
        assertEquals(FamilyNames.REEL_DECLUTTER + ": invoked 2, 1 found, 0 missing. Counted: "
                + ReelCleanMode.ENTERED_FROM_SIDEBAR + " 1", statusLine());

        Settings.REEL_CLEAN_BUTTON.save(false);
        ReelCleanMode.enterClean(null);
        assertTrue("a tap with the switch off was counted: " + statusLine(),
                statusLine().endsWith(ReelCleanMode.ENTERED_FROM_SIDEBAR + " 1"));
    }

    /**
     * With only the sidebar button on, Facebook's own button over a clean reel still takes the
     * sticky way, so it turns the choice the sidebar button set back off. A reel it takes out isn't
     * marked, since that's Always use Clean mode's, so it's Facebook's plain no and the sidebar
     * comes back.
     */
    @Test
    public void onlyTheSidebarButtonOnFacebooksButtonStillTurnsItOff() {
        Settings.REEL_CLEAN_BUTTON.save(true);
        assertTrue("Facebook's button didn't take the sticky way", ReelCleanMode.stickyClean(false));
        assertFalse("a new reel started clean without Always use Clean mode", ReelCleanMode.startClean(false));
        Object[] left = {Boolean.FALSE};
        ReelCleanMode.markLeftClean(left);
        assertSame("a reel taken out was marked without Always use Clean mode", Boolean.FALSE, left[0]);
        assertSame(Boolean.FALSE, ReelCleanMode.cleanButtonState(left[0]));
    }

    /**
     * #606: the sidebar's button keeps the person's choice here rather than in Facebook's
     * remembered choice, which left most of the reels after it black at 0:00. The reels that
     * follow start clean the way Always use Clean mode starts them, until a reel leaves Clean mode
     * or the button's switch goes off.
     */
    @Test
    public void theSidebarButtonsChoiceStartsTheReelsThatFollowClean() {
        Settings.REEL_CLEAN_BUTTON.save(true);
        ReelCleanMode.keepStore(store);
        assertFalse("a reel started clean before the button was tapped", ReelCleanMode.startClean(false));

        ReelCleanMode.enterClean(null);
        assertTrue("the next reel's overlay started with its buttons", ReelCleanMode.startClean(false));
        assertSame("the boxed read wasn't turned into a yes", Boolean.TRUE, ReelCleanMode.startClean(Boolean.FALSE));

        Object[] left = {Boolean.FALSE};
        ReelCleanMode.markLeftClean(left);
        assertFalse("a reel started clean after one left Clean mode", ReelCleanMode.startClean(false));

        ReelCleanMode.enterClean(null);
        Settings.REEL_CLEAN_BUTTON.save(false);
        assertFalse("a reel started clean with the button's switch off", ReelCleanMode.startClean(false));
    }
}
