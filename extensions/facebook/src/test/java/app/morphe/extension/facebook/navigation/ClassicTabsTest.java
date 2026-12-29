/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import app.morphe.extension.facebook.settings.FamilyNames;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.bookmark.tab.BookmarkTab;
import com.facebook.feed.tab.FeedTab;
import com.facebook.friending.tab.FriendRequestsTab;
import com.facebook.marketplace.tab.MarketplaceTab;
import com.facebook.notifications.tab.NotificationsTab;
import com.facebook.timeline.dashboard.tab.TimelineTab;
import com.facebook.video.videohome.tab.WatchTab;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Classic Home and Menu tabs (#724), through the tab order hook Facebook's tab bar builder calls:
 * the newer layout's bar, Reels first with a Feed tab and the profile where Menu was, comes back
 * as Home first, Reels second and Facebook's own Menu tab in the profile's place.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ClassicTabsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Object home = new FeedTab();
    private final Object video = new WatchTab();
    private final Object friends = new FriendRequestsTab();
    private final Object marketplace = new MarketplaceTab();
    private final Object notifications = new NotificationsTab();
    private final Object profile = new TimelineTab();

    /** The bar the #724 report's account got: Reels first, then Feed, and the profile last. */
    private final List<Object> newer = Collections.unmodifiableList(
            Arrays.asList(video, home, friends, marketplace, notifications, profile));

    @Before
    public void inBuild() {
        ClassicTabs.inBuildForTests = Boolean.TRUE;
        HiddenTabs.inBuildForTests = Boolean.FALSE;
        TabOrder.clearForTests();
    }

    @After
    public void restore() {
        ClassicTabs.inBuildForTests = null;
        HiddenTabs.inBuildForTests = null;
        ClassicTabs.resetMenuButtonForTests();
        TabOrder.clearForTests();
        PauseForTests.resume();
        Settings.CLASSIC_TABS.resetToDefault();
        Settings.TAB_ORDER.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        HookStatus.clear();
        LogBufferManager.clearLogBuffer();
    }

    @Test
    public void theNewerBarComesBackClassicWithFacebooksMenuTabInTheProfilesPlace() {
        Settings.CLASSIC_TABS.save(true);
        List<?> classic = TabOrder.order(newer);
        assertEquals(Arrays.asList(home, video, friends, marketplace, notifications, BookmarkTab.KEPT), classic);
        assertSame("the Menu tab isn't the one Facebook keeps", BookmarkTab.KEPT, classic.get(5));
        assertEquals("Facebook's list was changed",
                Arrays.asList(video, home, friends, marketplace, notifications, profile), newer);

        // With Hide tabs in the build too, its hook reads the classic bar.
        HiddenTabs.inBuildForTests = Boolean.TRUE;
        assertEquals(Arrays.asList(home, video, friends, marketplace, notifications, BookmarkTab.KEPT),
                TabOrder.order(newer));
    }

    @Test
    public void withNoProfileTabMenuGoesLastAndReelsNeverEndsUpOnAnEnd() {
        Settings.CLASSIC_TABS.save(true);
        assertEquals(Arrays.asList(home, video, friends, BookmarkTab.KEPT),
                TabOrder.order(Arrays.asList(video, friends, home)));
        assertEquals(Arrays.asList(home, video, friends, BookmarkTab.KEPT),
                TabOrder.order(Arrays.asList(home, friends, video)));
    }

    @Test
    public void aBarThatHasMenuKeepsItsProfileTab() {
        Settings.CLASSIC_TABS.save(true);
        Object menu = new BookmarkTab();
        assertEquals(Arrays.asList(home, video, friends, profile, menu),
                TabOrder.order(Arrays.asList(video, home, friends, profile, menu)));
        List<Object> classic = Arrays.asList(home, video, friends, profile, menu);
        assertSame("a classic bar was rebuilt", classic, TabOrder.order(classic));
    }

    @Test
    public void theSavedTabOrderStillWins() {
        Settings.CLASSIC_TABS.save(true);
        HiddenTabs.inBuildForTests = Boolean.TRUE;
        Settings.TAB_ORDER.save("friends,home");
        assertEquals(Arrays.asList(friends, home, video, marketplace, notifications, BookmarkTab.KEPT),
                TabOrder.order(newer));
    }

    /**
     * #724 follow-up: older accounts keep the profile as the last tab and Menu as a button in the
     * top bar, beside the logo. With Keep the profile tab on, Home still goes first and Reels
     * second, but the profile keeps its place and no Menu tab goes on the bar, which is what makes
     * Facebook keep its Menu button in the top bar. A Menu tab Facebook put on the bar itself
     * stays, and the choice does nothing without Classic Home and Menu tabs.
     */
    @Test
    public void keepingTheProfileTabLeavesMenuAsTheTopBarsButton() {
        Settings.CLASSIC_TABS.save(true);
        Settings.CLASSIC_TABS_KEEP_PROFILE.save(true);
        try {
            assertEquals(Arrays.asList(home, video, friends, marketplace, notifications, profile), TabOrder.order(newer));
            assertEquals("no profile tab, and still no Menu tab", Arrays.asList(home, video, friends),
                    TabOrder.order(Arrays.asList(video, friends, home)));
            Object menu = new BookmarkTab();
            assertEquals("Facebook's own Menu tab stays", Arrays.asList(home, video, friends, profile, menu),
                    TabOrder.order(Arrays.asList(video, home, friends, profile, menu)));

            Settings.CLASSIC_TABS.save(false);
            assertSame("on its own it does nothing", newer, TabOrder.order(newer));

            Settings.CLASSIC_TABS.save(true);
            Settings.CLASSIC_TABS_KEEP_PROFILE.save(false);
            assertEquals("off, Menu takes the profile's place again",
                    Arrays.asList(home, video, friends, marketplace, notifications, BookmarkTab.KEPT), TabOrder.order(newer));
        } finally {
            Settings.CLASSIC_TABS_KEEP_PROFILE.resetToDefault();
        }
    }

    @Test
    public void keepTheProfileTabStartsOffWaitsForARestartAndSitsUnderClassicTabs() {
        assertFalse(Settings.CLASSIC_TABS_KEEP_PROFILE.defaultValue);
        assertTrue("Facebook builds the bar as the main screen starts", Settings.CLASSIC_TABS_KEEP_PROFILE.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.CLASSIC_TABS_KEEP_PROFILE));
        assertEquals("right after Classic Home and Menu tabs in its family", 1,
                PatchFamily.BOTTOM_TAB_BAR.switches.indexOf(Settings.CLASSIC_TABS_KEEP_PROFILE)
                        - PatchFamily.BOTTOM_TAB_BAR.switches.indexOf(Settings.CLASSIC_TABS));
    }

    @Test
    public void offPausedOrOutOfTheBuildTheBarIsFacebooks() {
        assertSame("the switch starts on", newer, TabOrder.order(newer));
        Settings.CLASSIC_TABS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(newer, TabOrder.order(newer));
        PauseForTests.resume();
        ClassicTabs.inBuildForTests = Boolean.FALSE;
        assertSame(newer, TabOrder.order(newer));
        assertNull(TabOrder.order(null));
    }

    @Test
    public void debugNamesTheTabsBeforeAndAfter() {
        Settings.CLASSIC_TABS.save(true);
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        TabOrder.order(newer);
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("Classic tabs: Facebook built WatchTab, FeedTab, FriendRequestsTab, "
                + "MarketplaceTab, NotificationsTab, TimelineTab, the bar gets FeedTab, WatchTab, FriendRequestsTab, "
                + "MarketplaceTab, NotificationsTab, BookmarkTab."));
    }

    /** Two kept tabs of one class, so which one is Menu can't be told. */
    public static final class TwoKept {
        public static final TwoKept FIRST = new TwoKept();
        public static final TwoKept SECOND = new TwoKept();
    }

    /** No kept tab at all. */
    public static final class NoneKept {
    }

    @Test
    public void theMenuTabIsTheOneStaticFieldOfItsOwnClass() throws IllegalAccessException {
        List<Object> bar = Arrays.asList(video, home);
        assertSame(BookmarkTab.KEPT, ClassicTabs.keptTab(bar, FacebookTabs.MENU_CLASS));
        assertNull(ClassicTabs.keptTab(bar, TwoKept.class.getName()));
        assertNull(ClassicTabs.keptTab(bar, NoneKept.class.getName()));
        assertNull(ClassicTabs.keptTab(bar, "com.facebook.bookmark.tab.NoSuchTab"));
        assertNull(ClassicTabs.keptTab(Collections.singletonList(null), FacebookTabs.MENU_CLASS));
    }

    /** #724: the tab bar this account got, in the words the report uses, with Classic tabs off as well. */
    @Test
    public void theReportSaysWhichTabBarThisAccountGot() {
        HookStatus.forgetScreenForms();
        try {
            assertFalse(Settings.CLASSIC_TABS.get());
            TabOrder.order(Arrays.asList(friends, home));
            assertEquals("unknown", HookStatus.screenForms(FamilyNames.SCREEN_TAB_BAR));
            TabOrder.order(newer);
            assertEquals("reels first", HookStatus.screenForms(FamilyNames.SCREEN_TAB_BAR));
            TabOrder.order(Arrays.asList(home, video, friends, profile, new BookmarkTab()));
            assertEquals("reels first, classic", HookStatus.screenForms(FamilyNames.SCREEN_TAB_BAR));
            HookStatus.forgetScreenForms();
            // The bar pass 9's account got on 591: Home first, the profile last and no Menu tab.
            TabOrder.order(Arrays.asList(home, video, marketplace, notifications, profile));
            assertEquals("profile in Menu's place", HookStatus.screenForms(FamilyNames.SCREEN_TAB_BAR));
            TabOrder.order(Arrays.asList(home, video, marketplace));
            assertEquals("profile in Menu's place", HookStatus.screenForms(FamilyNames.SCREEN_TAB_BAR));
        } finally {
            HookStatus.forgetScreenForms();
        }
    }

    /**
     * #724 follow-up (591, Classic tabs on, Tab bar at the top on and off): the Menu button left of
     * "Reels" in the Reels tab's header did nothing. Facebook hands its Menu buttons the sliding Menu panel's
     * opener only as it sets that panel up, and it sets it up only while no Menu tab is on the bar.
     * With Menu back on the bar the button's runnable stayed null, so its tap ran nothing. The hook
     * hands it an opener of the Menu tab instead, through Facebook's own switch to a tab by its id.
     */
    @Test
    public void aMenuButtonFacebookLeftNothingToRunOpensTheMenuTab() {
        Settings.CLASSIC_TABS.save(true);
        List<Object> asked = new ArrayList<>();
        ClassicTabs.tabShows = (controllers, id) -> {
            asked.add(controllers);
            asked.add(id);
            return true;
        };
        Object controllers = new Object();
        ClassicTabs.controllers(controllers);

        Runnable button = ClassicTabs.menuButton(null);
        assertNotNull("the Reels header's Menu button still has nothing to run", button);
        button.run();
        assertEquals(Arrays.<Object>asList(controllers, FacebookTabs.MENU_ID), asked);
        String counts = String.join("\n", HookStatus.report());
        assertTrue(counts, counts.contains(ClassicTabs.MENU_OPENED + " 1"));

        // Where Facebook set its panel up, its own opener stays.
        Runnable facebooks = () -> { };
        assertSame(facebooks, ClassicTabs.menuButton(facebooks));
    }

    @Test
    public void aMenuButtonTappedBeforeTheMainScreenOrWithNoMenuTabDoesNothing() {
        Settings.CLASSIC_TABS.save(true);
        BaseSettings.DEBUG.save(true);
        List<Object> asked = new ArrayList<>();
        ClassicTabs.tabShows = (controllers, id) -> asked.add(id) && false;
        Runnable button = ClassicTabs.menuButton(null);
        assertNotNull(button);
        button.run();
        assertTrue("asked for a tab with no main screen", asked.isEmpty());

        ClassicTabs.controllers(new Object());
        LogBufferManager.clearLogBuffer();
        button.run();
        assertEquals(Collections.<Object>singletonList(FacebookTabs.MENU_ID), asked);
        String report = LogBufferManager.buildExportText();
        assertTrue(report, report.contains("Classic tabs: the top bar's Menu button found no Menu tab to open"));

        ClassicTabs.tabShows = (controllers, id) -> {
            throw new IllegalStateException("moved");
        };
        button.run();
    }

    @Test
    public void offPausedOrOutOfTheBuildTheMenuButtonIsFacebooks() {
        assertNull("the switch starts off", ClassicTabs.menuButton(null));
        Settings.CLASSIC_TABS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull(ClassicTabs.menuButton(null));
        PauseForTests.resume();
        ClassicTabs.inBuildForTests = Boolean.FALSE;
        assertNull(ClassicTabs.menuButton(null));
        ClassicTabs.inBuildForTests = Boolean.TRUE;
        assertNotNull(ClassicTabs.menuButton(null));
    }
}
