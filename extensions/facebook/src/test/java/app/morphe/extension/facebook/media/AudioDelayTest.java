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

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.EditText;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowLooper;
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
        TapToPlay.activityResumed(null);
        ResumePlaybackForTests.forget();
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

    private static AlertDialog edit(String id, String value) {
        AudioDelay row = AudioDelay.forReel(id);
        assertNotNull("the playing reel has no sound delay row", row);
        row.run();
        ShadowLooper.idleMainLooper();
        AlertDialog editor = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(editor);
        assertTrue(editor.isShowing());
        EditText field = editor.findViewById(android.R.id.edit);
        assertNotNull(field);
        field.setText(value);
        return editor;
    }

    private static void accept(AlertDialog editor) {
        editor.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
        ShadowLooper.idleMainLooper();
    }

    @Test
    public void aReelsDelaySurvivesAPauseButNotTheNextVideoOrALateTap() {
        delay("120");
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        TapToPlay.activityResumed(screen);
        ResumePlaybackForTests.install();
        ResumePlaybackForTests.Params params = new ResumePlaybackForTests.Params("r1", 20_000);
        params.reel = true;
        ResumePlaybackForTests.Player player = new ResumePlaybackForTests.Player(params);
        assertNull(AudioDelay.forReel("r1"));
        ResumePlayback.started(player, ResumePlaybackForTests.Trigger.BY_USER);
        assertNull("another reel's sheet", AudioDelay.forReel("r2"));

        accept(edit("r1", "-80"));
        assertEquals(PLAYED - 80_000L, AudioDelay.shift(params.id, PLAYED));
        assertEquals("120", Settings.AUDIO_DELAY_MS.get());
        ResumePlayback.started(player, ResumePlaybackForTests.Trigger.BY_USER);
        assertEquals(PLAYED - 80_000L, AudioDelay.shift(params.id, PLAYED));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull(AudioDelay.forReel("r1"));
        assertEquals(PLAYED, AudioDelay.shift(params.id, PLAYED));
        PauseForTests.resume();
        accept(edit("r1", "0"));
        assertEquals("zero also overrides the saved delay", PLAYED, AudioDelay.shift(params.id, PLAYED));

        AlertDialog stale = edit("r1", "800");
        params.id = "r2";
        ResumePlayback.started(player, ResumePlaybackForTests.Trigger.BY_AUTOPLAY);
        accept(stale);
        assertEquals(PLAYED + 120_000L, AudioDelay.shift(params.id, PLAYED));
        params.id = "r1";
        ResumePlayback.started(player, ResumePlaybackForTests.Trigger.BY_USER);
        assertEquals("no old override when returning", PLAYED + 120_000L, AudioDelay.shift(params.id, PLAYED));
        accept(edit("r1", "9999"));
        assertEquals(PLAYED + 1_000_000L, AudioDelay.shift(params.id, PLAYED));
        edit("r1", "25").getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
        ShadowLooper.idleMainLooper();
        assertEquals(PLAYED + 120_000L, AudioDelay.shift(params.id, PLAYED));
        assertEquals("120", Settings.AUDIO_DELAY_MS.get());
        Settings.AUDIO_DELAY.save(false);
        assertNull(AudioDelay.forReel("r1"));
    }

    @Test
    public void aSecondPlayersDelayNeverMovesTheFirstPlayersClockOrItsFinalRead() {
        delay("120");
        TapToPlay.activityResumed(Robolectric.buildActivity(Activity.class).setup().get());
        ResumePlaybackForTests.install();
        ResumePlaybackForTests.Player first = new ResumePlaybackForTests.Player(
                new ResumePlaybackForTests.Params("first", 20_000));
        ResumePlaybackForTests.Player second = new ResumePlaybackForTests.Player(
                new ResumePlaybackForTests.Params("second", 20_000));
        ResumePlayback.started(first, ResumePlaybackForTests.Trigger.BY_USER);
        ResumePlayback.started(second, ResumePlaybackForTests.Trigger.BY_AUTOPLAY);
        accept(edit("second", "-80"));
        assertEquals(PLAYED - 80_000L, AudioDelay.shift(second.params.id, PLAYED));
        assertEquals("overlap", PLAYED + 120_000L, AudioDelay.shift(first.params.id, PLAYED));
        assertEquals("no attached request", PLAYED + 120_000L, AudioDelay.shift(null, PLAYED));
        assertEquals("unidentified renderer", PLAYED + 120_000L, AudioDelay.shift(PLAYED));
        ResumePlayback.stopped(first, ResumePlaybackForTests.Trigger.BY_USER);
        assertEquals("onStopped", PLAYED + 120_000L, AudioDelay.shift(first.params.id, PLAYED));
        assertEquals(PLAYED - 80_000L, AudioDelay.shift(second.params.id, PLAYED));
        assertEquals(Long.MIN_VALUE, AudioDelay.shift(second.params.id, Long.MIN_VALUE));
        Settings.AUDIO_DELAY_MS.save("15");
        assertEquals(PLAYED + 15_000L, AudioDelay.shift(first.params.id, PLAYED));
        assertEquals(PLAYED - 80_000L, AudioDelay.shift(second.params.id, PLAYED));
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
