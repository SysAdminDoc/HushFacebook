/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The Not interested button beside a reel (D#763): it's there only with its switch on in a build that
 * has Facebook's own Not interested, its tap hands that one method the reel it was built for, and a
 * tap that couldn't be handed over says so instead of looking done.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelNotInterestedTest {
    private static final String FAILED = "Couldn't start that. Try again in a moment.";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final List<Object[]> marked = new ArrayList<>();
    private final Object session = new Object();
    private final Object scoped = new Object();
    private final Object reel = new Object();

    @Before
    @After
    public void restore() {
        PauseForTests.resume();
        Settings.REEL_NOT_INTERESTED_BUTTON.resetToDefault();
        ReelNotInterestedForTests.reset();
        HookStatus.clear();
        ShadowToast.reset();
    }

    private static String toast() {
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        return ShadowToast.getTextOfLatestToast();
    }

    @Test
    public void theButtonNeedsItsSwitchAndABuildWithFacebooksNotInterested() {
        assertFalse("the button is on in a fresh install", Settings.REEL_NOT_INTERESTED_BUTTON.get());
        ReelNotInterestedForTests.fill(marked::add);
        assertFalse(ReelNotInterested.notInterestedButton());
        Settings.REEL_NOT_INTERESTED_BUTTON.save(true);
        assertTrue(ReelNotInterested.notInterestedButton());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the button showed", ReelNotInterested.notInterestedButton());
        PauseForTests.resume();
        SettingsContextRule.beforeThePauseIsDecided(() -> assertFalse(ReelNotInterested.notInterestedButton()));

        ReelNotInterestedForTests.reset();
        assertFalse("a build without Facebook's Not interested got a button that does nothing",
                ReelNotInterested.notInterestedButton());
    }

    @Test
    public void aTapHandsFacebookTheReelTheButtonWasBuiltFor() {
        ReelNotInterestedForTests.fill(marked::add);
        ReelNotInterested.tapped(ReelNotInterested.target(session, scoped), reel);
        assertEquals(1, marked.size());
        assertArrayEquals(new Object[]{session, scoped, reel}, marked.get(0));
        assertEquals("Facebook shows its own message with Undo, so ours stays out", null, toast());
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelNotInterested.MARKED + " 1"));
    }

    @Test
    public void aTapWithNoReelSaysSoAndMarksNothing() {
        ReelNotInterestedForTests.fill(marked::add);
        ReelNotInterested.tapped(ReelNotInterested.target(session, scoped), null);
        ReelNotInterested.tapped(null, reel);
        ReelNotInterested.tapped(new Object[]{session}, reel);
        assertEquals(0, marked.size());
        assertEquals(FAILED, toast());
        String report = HookStatus.report().toString();
        assertTrue(report, report.contains(ReelNotInterested.NOT_HANDED + " 3"));
        assertFalse(report, report.contains(ReelNotInterested.MARKED));
    }

    @Test
    public void aFailureInFacebooksCodeNeverLeavesTheTap() {
        ReelNotInterestedForTests.fill(handed -> {
            throw new IllegalStateException("moved");
        });
        ReelNotInterested.tapped(ReelNotInterested.target(session, scoped), reel);
        assertEquals(FAILED, toast());
        String report = HookStatus.report().toString();
        assertFalse(report, report.contains(ReelNotInterested.MARKED));
        assertTrue(report, report.contains(ReelNotInterested.TAP));
    }

    @Test
    public void theButtonsNameIsFacebooksOwnWords() {
        assertEquals("Not interested", ReelNotInterested.notInterestedLabel());
    }
}
