/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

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

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Fix pale AV1 videos (#784): with the switch on, the AV1 decoder settings store false for
 * skipSetDataSpaceForSDR whatever Facebook's server flag said, and each player whose skip was
 * turned off is counted. Off or paused the stored value is Facebook's own, both ways.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class Av1ColorRangeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.AV1_COLOR_RANGE.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.HDR_BRIGHTNESS + ":")) return line;
        }
        return "";
    }

    @Test
    public void theSwitchStartsOn() {
        assertTrue("the switch starts off", Settings.AV1_COLOR_RANGE.get());
        assertFalse("the server's skip reached the decoder by default", Av1ColorRange.skip(true));
    }

    @Test
    public void offTheDecoderKeepsFacebooksFlag() {
        Settings.AV1_COLOR_RANGE.save(false);
        assertTrue("the server's skip was changed with the switch off", Av1ColorRange.skip(true));
        assertFalse(Av1ColorRange.skip(false));
        assertFalse("a player was counted with the switch off", statusLine().contains(Av1ColorRange.LABELED));
    }

    @Test
    public void onTheDecoderLabelsEverySdrFrame() {
        Settings.AV1_COLOR_RANGE.save(true);
        assertFalse("the server's skip reached the decoder", Av1ColorRange.skip(true));
        assertFalse("a player Facebook already labels was told to skip", Av1ColorRange.skip(false));
        String line = statusLine();
        assertTrue("the hook's run isn't reported: " + line, line.contains("invoked 2"));
        assertTrue("the changed player isn't counted: " + line, line.contains(Av1ColorRange.LABELED + " 1"));
    }

    @Test
    public void pausedTheDecoderKeepsFacebooksFlag() {
        Settings.AV1_COLOR_RANGE.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertEquals(reason + ": the server's skip was changed while paused", true, Av1ColorRange.skip(true));
            PauseForTests.resume();
        }
        assertFalse("resumed, the switch doesn't apply again", Av1ColorRange.skip(true));
    }
}
