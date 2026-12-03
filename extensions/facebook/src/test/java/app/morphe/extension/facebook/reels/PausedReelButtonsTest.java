/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/** The buttons over a paused reel (#665): their circles, the rewind and forward skips and the speaker's place. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PausedReelButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int GRAY = 0x99333333;

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_VIDEO_BUTTON_CIRCLES.resetToDefault();
        Settings.HIDE_VIDEO_SKIP_BUTTONS.resetToDefault();
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.resetToDefault();
        Settings.HIDE_REEL_SOUND_BUTTON.resetToDefault();
        Settings.REEL_SPEAKER_ABOVE_MENU.resetToDefault();
        PausedReelButtons.controlsSpeakerHookedForTests = false;
        HookStatus.clear();
    }

    @Test
    public void theCircleIsPaintedClearOnlyWithTheSwitchOn() {
        assertEquals("the circle lost Facebook's gray with the switch off", GRAY, painted());
        Settings.HIDE_VIDEO_BUTTON_CIRCLES.save(true);
        assertEquals("the circle kept its gray", Color.TRANSPARENT, painted());
        String line = hookLine();
        assertTrue(line, line.contains(PausedReelButtons.CIRCLE_CLEARED + " 1"));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, the circle lost its gray", GRAY, painted());
    }

    @Test
    public void bothSkipButtonsStayOutOnlyWithTheSwitchOn() {
        assertTrue("a skip button went with the switch off", PausedReelButtons.showsSkipButtons(1));
        Settings.HIDE_VIDEO_SKIP_BUTTONS.save(true);
        assertFalse("a skip button was built with the switch on", PausedReelButtons.showsSkipButtons(1));
        assertFalse("a video Facebook gives no skips got one", PausedReelButtons.showsSkipButtons(0));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertTrue("paused, a skip button went", PausedReelButtons.showsSkipButtons(1));
    }

    @Test
    public void theControlsBuildTheSpeakerAndTheCornerLeavesItsOut() {
        Object speaker = new Object();
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        assertFalse("the controls were told to build it on a build whose check wasn't found",
                PausedReelButtons.controlsSpeaker(0));
        assertSame("the corner dropped its speaker with nothing to take its place", speaker, ReelDeclutter.soundButton(speaker));

        PausedReelButtons.controlsSpeakerHookedForTests = true;
        assertTrue("the controls weren't told to build the speaker", PausedReelButtons.controlsSpeaker(0));
        assertTrue("the controls' own yes was lost", PausedReelButtons.controlsSpeaker(1));
        assertNull("the corner kept a second speaker", ReelDeclutter.soundButton(speaker));
        assertNull("a corner with no speaker got one", ReelDeclutter.soundButton(null));

        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(false);
        assertFalse("off, the controls were told to build it", PausedReelButtons.controlsSpeaker(0));
        assertSame("off, the corner dropped its speaker", speaker, ReelDeclutter.soundButton(speaker));
    }

    @Test
    public void hideTheSpeakerWinsAndTheThreeDotsMoveYields() {
        PausedReelButtons.controlsSpeakerHookedForTests = true;
        Settings.VIDEO_SPEAKER_ABOVE_PLAY.save(true);
        Settings.HIDE_REEL_SOUND_BUTTON.save(true);
        assertFalse("a hidden speaker was built in the controls", PausedReelButtons.controlsSpeaker(0));
        assertFalse("a hidden speaker came back in the controls",
                ReelDeclutter.showsSoundButton(PausedReelButtons.controlsSpeaker(1)));

        Settings.HIDE_REEL_SOUND_BUTTON.save(false);
        Settings.REEL_SPEAKER_ABOVE_MENU.save(true);
        assertTrue("the move above the three dots won", PausedReelButtons.takesFooterSpeaker());
        assertFalse("the side column asked for its layout for a speaker it won't get", ReelDeclutter.speakerLayout(false));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, the controls were told to build it", PausedReelButtons.controlsSpeaker(0));
        Object speaker = new Object();
        assertSame("paused, the corner dropped its speaker", speaker, ReelDeclutter.soundButton(speaker));
    }

    private static String hookLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(PausedReelButtons.CIRCLE_HOOK + ":")) return line;
        }
        return String.join("\n", HookStatus.report());
    }

    private static int painted() {
        GradientDrawable circle = new GradientDrawable();
        PausedReelButtons.circleColor(circle, GRAY);
        assertNotNull("the circle has no color", circle.getColor());
        return circle.getColor().getDefaultColor();
    }
}
