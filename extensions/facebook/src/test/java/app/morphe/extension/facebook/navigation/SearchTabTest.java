/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Search tab (#706): with the switch on, every read of Facebook's Search tab flag answers yes and is
 * counted, and Home's top bar loses its search button. Off or paused, the flag reads Facebook's
 * answer and the button stays.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SearchTabTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        SearchTab.forgetLogged();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SEARCH_TAB.resetToDefault();
        HookStatus.clear();
        SearchTab.forgetLogged();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void offTheFlagReadsFacebooksAnswer() {
        assertFalse("the switch starts on", Settings.SEARCH_TAB.get());
        assertFalse(SearchTab.flag(0));
        assertTrue("Facebook's yes was turned into a no", SearchTab.flag(1));
        String line = statusLine();
        assertNotNull(line);
        assertFalse("a read was counted with the switch off: " + line, line.contains(SearchTab.TURNED_ON));
    }

    @Test
    public void onEveryReadAnswersYes() {
        Settings.SEARCH_TAB.save(true);
        assertTrue(SearchTab.flag(0));
        assertTrue(SearchTab.flag(1));
        String line = statusLine();
        assertNotNull(line);
        assertTrue("the reads weren't counted: " + line, line.contains(SearchTab.TURNED_ON + " 2"));
    }

    @Test
    public void pausedTheFlagReadsFacebooksAnswer() {
        Settings.SEARCH_TAB.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " turned the flag on", SearchTab.flag(0));
            PauseForTests.resume();
        }
    }

    @Test
    public void onHomesTopBarSearchButtonGoes() {
        View classic = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.searchButton(classic);
        assertEquals("the button went with the switch off", View.VISIBLE, classic.getVisibility());

        Settings.SEARCH_TAB.save(true);
        View home = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.searchButton(home);
        assertEquals("Home's classic bar kept its search button", View.GONE, home.getVisibility());
        View newer = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.barSearchButton(newer, "NewsFeedFragment");
        assertEquals("Home's newer bar kept its search button", View.GONE, newer.getVisibility());
        View marketplace = new View(RuntimeEnvironment.getApplication());
        TopBarButtons.barSearchButton(marketplace, "MarketplaceHomeFragment");
        assertEquals("another screen's bar lost its search button", View.VISIBLE, marketplace.getVisibility());
    }
}
