/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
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
 * Reaction face size (#721): the size Facebook worked out for a preview's faces comes back at the
 * share the row holds, and as Facebook's while the row is blank, Hush is paused or the settings
 * aren't ready.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReactionFaceSizeTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.REACTION_FACE_SIZE.resetToDefault();
        HookStatus.clear();
    }

    @Test
    public void theFacesComeBackAtTheShareTheRowHolds() {
        assertEquals("blank is Facebook's size", 48, ReactionFaceSize.pixels(48));
        Settings.REACTION_FACE_SIZE.save("150");
        assertEquals(72, ReactionFaceSize.pixels(48));
        assertTrue("the report counts a sized preview",
                String.join("\n", HookStatus.report()).contains(ReactionFaceSize.SIZED));
        Settings.REACTION_FACE_SIZE.save("999");
        assertEquals("over the top is the biggest", 96, ReactionFaceSize.pixels(48));
        Settings.REACTION_FACE_SIZE.save("10");
        assertEquals("under the bottom is the smallest", 24, ReactionFaceSize.pixels(48));
        assertEquals("a face never shrinks to nothing", 1, ReactionFaceSize.pixels(1));
        assertEquals("no size stays no size", 0, ReactionFaceSize.pixels(0));
        assertTrue("Home keeps the posts it made, so a new size asks for a restart",
                Settings.REACTION_FACE_SIZE.rebootApp);
    }

    @Test
    public void facebooksSizeWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.REACTION_FACE_SIZE.save("200");
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 48, ReactionFaceSize.pixels(48));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertEquals("settings not ready", 48, ReactionFaceSize.pixels(48)));
        assertEquals(96, ReactionFaceSize.pixels(48));
        assertEquals(ReactionFaceSize.DEFAULT_PERCENT, ReactionFaceSize.percentOf("abc"));
        assertTrue(String.join("\n", HookStatus.report()).contains(FamilyNames.POST_PROMPTS));
    }
}
