/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
 * Audio delay (#696): each audio renderer hands the position it read from its audio output here, in
 * microseconds, and goes on with the answer. With the switch on, the answer is moved by the typed
 * delay, held to a second either way. Off, paused, before the settings are ready, or for the output's
 * "no position yet", the read comes back as it was.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AudioDelayTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A renderer position past ExoPlayer's renderer offset, as the output answers mid-video. */
    private static final long PLAYED = 1_000_000_012_345_678L;

    @Before
    public void start() {
        HookStatus.clear();
        AudioDelay.resetForTests();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.AUDIO_DELAY.resetToDefault();
        Settings.AUDIO_DELAY_MS.resetToDefault();
        HookStatus.clear();
        AudioDelay.resetForTests();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.AUDIO_DELAY + ":")) return line;
        }
        return null;
    }

    private static void delay(String ms) {
        Settings.AUDIO_DELAY.save(true);
        Settings.AUDIO_DELAY_MS.save(ms);
    }

    @Test
    public void theSwitchStartsOffWithNoDelayAndBelongsToItsPatch() {
        assertFalse(Settings.AUDIO_DELAY.defaultValue);
        assertEquals("", Settings.AUDIO_DELAY_MS.defaultValue);
        assertEquals("hushfacebook_audio_delay", Settings.AUDIO_DELAY.key);
        assertEquals("hushfacebook_audio_delay_ms", Settings.AUDIO_DELAY_MS.key);
        assertEquals("Audio delay", PatchFamily.AUDIO_DELAY.patchName);
        assertTrue(PatchFamily.AUDIO_DELAY.switches.contains(Settings.AUDIO_DELAY));
        Settings.AUDIO_DELAY_MS.save("250");
        assertEquals("the switch off still moved the sound", PLAYED, AudioDelay.shift(PLAYED));
        assertNull("a read left alone was counted", statusLine());
    }

    @Test
    public void aPositiveDelayRunsTheClockAheadSoTheSoundComesAfterThePicture() {
        delay("250");
        assertEquals(PLAYED + 250_000L, AudioDelay.shift(PLAYED));
        assertEquals(FamilyNames.AUDIO_DELAY + ": invoked 1, 1 found, 0 missing. Counted: " + AudioDelay.SHIFTED + " 1",
                statusLine());
    }

    @Test
    public void aNegativeDelayHoldsTheClockBackSoTheSoundComesFirst() {
        delay("-120");
        assertEquals(PLAYED - 120_000L, AudioDelay.shift(PLAYED));
        assertEquals("a small position went somewhere else", 5_000L - 120_000L, AudioDelay.shift(5_000L));
    }

    @Test
    public void aChangedDelayShowsOnTheNextRead() {
        delay("100");
        assertEquals(PLAYED + 100_000L, AudioDelay.shift(PLAYED));
        Settings.AUDIO_DELAY_MS.save("-40");
        assertEquals(PLAYED - 40_000L, AudioDelay.shift(PLAYED));
        Settings.AUDIO_DELAY.save(false);
        assertEquals(PLAYED, AudioDelay.shift(PLAYED));
    }

    @Test
    public void noPositionYetComesBackAsItCame() {
        delay("300");
        assertEquals(Long.MIN_VALUE, AudioDelay.shift(Long.MIN_VALUE));
        assertNull("the output's no position yet was counted", statusLine());
    }

    @Test
    public void aBlankOrZeroDelayLeavesTheClockAlone() {
        for (String ms : new String[] {"", "0"}) {
            delay(ms);
            assertEquals("'" + ms + "' moved the sound", PLAYED, AudioDelay.shift(PLAYED));
        }
        assertNull("a read left alone was counted", statusLine());
    }

    @Test
    public void theDelayIsHeldToASecondEitherWay() {
        delay("5000");
        assertEquals(PLAYED + 1_000_000L, AudioDelay.shift(PLAYED));
        delay("-9999");
        assertEquals(PLAYED - 1_000_000L, AudioDelay.shift(PLAYED));
        assertEquals(AudioDelay.MAX_MS, AudioDelay.ms("1000"));
        assertEquals(-AudioDelay.MAX_MS, AudioDelay.ms("-1000"));
    }

    @Test
    public void pausedOrColdTheRendererGetsItsOwnPosition() {
        delay("200");
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertEquals("paused by " + reason + ", the sound moved", PLAYED, AudioDelay.shift(PLAYED));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() ->
                assertEquals("the sound moved before the settings were ready", PLAYED, AudioDelay.shift(PLAYED)));
        assertNull("a read handed back was counted", statusLine());
        assertEquals("on again after the pause, the sound didn't move", PLAYED + 200_000L, AudioDelay.shift(PLAYED));
    }

    @Test
    public void theRowKeepsASignAndDigitsWithNoLeadingZero() {
        assertEquals("250", AudioDelay.clean("250"));
        assertEquals("250", AudioDelay.clean(" 0250 "));
        assertEquals("-80", AudioDelay.clean("-080"));
        assertEquals("0", AudioDelay.clean("000"));
        assertEquals("0", AudioDelay.clean("-0"));
        assertEquals("-1000", AudioDelay.clean("-1000"));
        for (String refused : new String[] {null, "", "-", "+50", "1.5", "12ms", "--5", "5-", "-10000", "123456"}) {
            assertEquals("'" + refused + "' was kept", "", AudioDelay.clean(refused));
            assertEquals("'" + refused + "' gave a delay", 0, AudioDelay.ms(refused));
        }
    }
}
