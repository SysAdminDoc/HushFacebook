/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.view.View;

import com.facebook.bookmark.tab.BookmarkTab;
import com.facebook.feed.tab.FeedTab;
import com.facebook.marketplace.tab.MarketplaceTab;
import com.facebook.notifications.tab.NotificationsTab;
import com.facebook.timeline.dashboard.tab.TimelineTab;
import com.facebook.video.videohome.tab.WatchTab;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hold the Home tab for Hushfacebook settings (#605): with the switch on, a long press on the Home
 * tab opens the Hushfacebook settings over Facebook's screen and takes the press, so Facebook's own
 * long press on Home, which works like a tap there, doesn't run. Off, paused, outside an activity or
 * on any other tab, the press is Facebook's. The tab bar's hook hands every tab's long press to
 * {@link ProfileTabHold#held}, so these go through it the way the patched listener does.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class HomeTabHoldTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<Activity> main;

    /** Long presses Facebook's own handling of the tab got, after the hook let them through. */
    private int facebooksPresses;

    @Before
    public void start() {
        HookStatus.clear();
        main = Robolectric.buildActivity(Activity.class).setup();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HOME_TAB_SETTINGS.resetToDefault();
        Settings.PROFILE_TAB_ACTIVITY_LOG.resetToDefault();
        main.pause().stop().destroy();
        HookStatus.clear();
    }

    /** A tab in the main screen with the tab bar's long-click listener: the hook first, then Facebook's own. */
    private View tab(Object tag) {
        View tab = new View(main.get());
        tab.setOnLongClickListener(view -> {
            if (ProfileTabHold.held(view, tag)) return true;
            facebooksPresses++;
            return true;
        });
        return tab;
    }

    private Object settingsScreen() {
        ShadowLooper.idleMainLooper();
        main.get().getFragmentManager().executePendingTransactions();
        return main.get().getFragmentManager().findFragmentByTag("hushfacebook_settings");
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void startsOffAndBelongsToTheTabBarSwitches() {
        assertFalse("it starts off", Settings.HOME_TAB_SETTINGS.get());
        assertFalse("a change shows on the next press", Settings.HOME_TAB_SETTINGS.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.HOME_TAB_SETTINGS));
    }

    @Test
    public void offTheLongPressIsFacebooks() {
        assertTrue(tab(new FeedTab()).performLongClick());
        assertEquals("Facebook's own long press ran", 1, facebooksPresses);
        assertNull("nothing opened", settingsScreen());
    }

    @Test
    public void onItOpensTheSettingsAndTakesThePress() {
        Settings.HOME_TAB_SETTINGS.save(true);
        assertTrue(tab(new FeedTab()).performLongClick());
        assertEquals("Facebook's own long press didn't run", 0, facebooksPresses);
        assertNotNull("the settings opened over the main screen", settingsScreen());
        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + HomeTabHold.OPENED + " 1"));
    }

    @Test
    public void outsideAnActivityThePressIsFacebooks() {
        Settings.HOME_TAB_SETTINGS.save(true);
        assertFalse(ProfileTabHold.held(new View(RuntimeEnvironment.getApplication()), new FeedTab()));
        assertNull("nothing opened", settingsScreen());
    }

    @Test
    public void everyOtherTabKeepsItsOwnLongPress() {
        Settings.HOME_TAB_SETTINGS.save(true);
        for (Object tag : new Object[] {new TimelineTab(), new BookmarkTab(), new WatchTab(), new MarketplaceTab(),
                new NotificationsTab(), new Object()}) {
            assertTrue(tag.getClass().getName(), tab(tag).performLongClick());
        }
        assertEquals("Facebook's own long press ran on each", 6, facebooksPresses);
        assertNull("nothing opened", settingsScreen());
        assertNull("no shortcut from the activity", shadowOf(main.get()).getNextStartedActivity());
    }

    @Test
    public void theProfileTabSwitchLeavesHomeAlone() {
        Settings.PROFILE_TAB_ACTIVITY_LOG.save(true);
        assertTrue(tab(new FeedTab()).performLongClick());
        assertEquals(1, facebooksPresses);
        assertNull(settingsScreen());
    }

    @Test
    public void pausedTheLongPressIsFacebooks() {
        Settings.HOME_TAB_SETTINGS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " took the press",
                    ProfileTabHold.held(tab(new FeedTab()), new FeedTab()));
            PauseForTests.resume();
        }
        assertNull("nothing opened", settingsScreen());
    }
}
