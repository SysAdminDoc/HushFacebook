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
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #722: a live video's unit is left out of the message Facebook counts viewers with while the switch
 * is on, and every other unit joins it as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LiveViewerCountTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void turnTheSwitchOn() {
        Settings.WATCH_LIVES_UNCOUNTED.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.WATCH_LIVES_UNCOUNTED.resetToDefault();
        Settings.DONT_SEND_REEL_WATCH_HISTORY.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(LiveViewerCount.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_WATCH_HISTORY + ":")) return line;
        }
        return null;
    }

    @Test
    public void theSwitchStartsOffAndBelongsToReelWatchHistory() {
        assertFalse("the switch starts off", Settings.WATCH_LIVES_UNCOUNTED.defaultValue);
        assertTrue("the report and Pause don't know the switch",
                PatchFamily.REEL_WATCH_HISTORY.switches.contains(Settings.WATCH_LIVES_UNCOUNTED));
    }

    /** On, a live is left out each time the message is put together, and the report counts it. */
    @Test
    public void onALiveIsLeftOutOfTheMessage() {
        assertTrue(LiveViewerCount.hold(true));
        assertTrue(LiveViewerCount.hold(true));
        assertEquals(LiveViewerCount.ROUTE + ": 2 lists, 2 items, 2 removed. Last reason: " + LiveViewerCount.LIVE
                + ". Removed: " + LiveViewerCount.LIVE + " 2. Kinds: " + LiveViewerCount.LIVE + " 2", counterLine());
        assertEquals(FamilyNames.REEL_WATCH_HISTORY + ": invoked 2, 0 found, 0 missing", statusLine());
    }

    /** A watch party's video that isn't live goes whatever the switch says. */
    @Test
    public void aVideoThatIsntLiveAlwaysGoes() {
        assertFalse(LiveViewerCount.hold(false));
        assertEquals(LiveViewerCount.ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: " + LiveViewerCount.OTHER + " 1",
                counterLine());
    }

    /** Off, paused or with only the watch history switch on, a live is counted as Facebook counts it. */
    @Test
    public void offOrPausedALiveGoes() {
        Settings.WATCH_LIVES_UNCOUNTED.save(false);
        assertFalse(LiveViewerCount.hold(true));
        assertEquals("the report doesn't show the hook working with the switch off",
                LiveViewerCount.ROUTE + ": 1 lists, 1 items, 0 removed. Kinds: " + LiveViewerCount.LIVE + " 1", counterLine());
        Settings.DONT_SEND_REEL_WATCH_HISTORY.save(true);
        assertFalse("the watch history switch holds a live's unit too", LiveViewerCount.hold(true));

        Settings.WATCH_LIVES_UNCOUNTED.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(LiveViewerCount.hold(true));
        PauseForTests.resume();
        assertTrue(LiveViewerCount.hold(true));
    }
}
