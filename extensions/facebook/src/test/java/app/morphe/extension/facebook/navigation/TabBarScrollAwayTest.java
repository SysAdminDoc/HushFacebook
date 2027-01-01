/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ContextWrapper;
import android.content.pm.ActivityInfo;
import android.graphics.Insets;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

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

import com.facebook.feed.tab.FeedTab;
import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.navigation.tabbar.ui.TabBarContainerLayout;
import com.facebook.notifications.tab.NotificationsTab;
import com.facebook.video.videohome.tab.WatchTab;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.ShimmerTitleTest;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Hide the tab bar while scrolling: with the switch on, Facebook's check of whether the bar at the
 * bottom slides away answers yes, every time it's asked, and each yes is counted. Off, paused, or
 * before the settings are ready, it answers no, so Facebook goes on to its own server settings.
 * The slide itself is Facebook's code, which this check turns on.
 *
 * Keep the tab bar on screen answers no to the same check before Facebook's server settings get a
 * say, unless the slide is switched on, which wins. Keep the top bar on screen hands back 0 for the
 * distance the top bar's entry is asked to move, and every other entry's distance untouched.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class TabBarScrollAwayTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private FbMainTabActivity screen;

    @Before
    public void start() {
        HookStatus.clear();
        // Each section stands for a tree of its own, unless a test says otherwise.
        TabBarScrollAway.sectionTree = section -> new Object[]{section, "root"};
        // Pagers an earlier test gave a listener would be padded again as the Reels tab bar goes.
        synchronized (TabBarScrollAway.CLEARED_PAGERS) {
            TabBarScrollAway.CLEARED_PAGERS.clear();
        }
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TAB_BAR_SCROLL_AWAY.resetToDefault();
        Settings.KEEP_TAB_BAR.resetToDefault();
        Settings.KEEP_TOP_BAR.resetToDefault();
        Settings.BOTTOM_TAB_BAR.resetToDefault();
        Settings.TOP_TAB_BAR.resetToDefault();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.HIDE_STATUS_BAR.resetToDefault();
        Settings.ROUNDED_TAB_BAR.resetToDefault();
        Settings.HIDE_REELS_TAB_BAR.resetToDefault();
        ReelsTabBarHidden.insetsForTests = null;
        ReelsTabBarHidden.forgetWindow();
        TabBarScrollAway.frontInsetsForTests = null;
        TabBarScrollAway.listInsetsForTests = null;
        TabBarScrollAway.listIdForTests = 0;
        TabBarScrollAway.sectionScreen = TabBarScrollAway::sectionContext;
        TabBarScrollAway.sectionTree = TabBarScrollAway::sectionHome;
        TabBarScrollAway.filledList = TabBarScrollAway::sectionList;
        TabBarScrollAway.fullScreenPlayer = TabBarScrollAway::fullScreenPlayerShows;
        TabBarScrollAway.topBarsTakenBack();
        TabBarScrollAway.mainScreenCreated(null);
        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.Stored.ROW_MADE.resetToDefault();
        TabBarScrollAway.Stored.LIST_HEIGHT.resetToDefault();
        TabBarScrollAway.Stored.ROW_SETUP.resetToDefault();
        TabBarScrollAway.Stored.WIDE_ROW_MADE.resetToDefault();
        TabBarScrollAway.Stored.WIDE_LIST_HEIGHT.resetToDefault();
        TabBarScrollAway.Stored.WIDE_ROW_SETUP.resetToDefault();
        TabBarScrollAway.Stored.BAR_ROOM.resetToDefault();
        TabBarScrollAway.Stored.WIDE_BAR_ROOM.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        LogBufferManager.clearLogBuffer();
        HookStatus.clear();
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) count++;
        return count;
    }

    @Test
    public void theReelUnderTheBarsIsLoggedOnceEachTimeItStarts() {
        // Facebook asks for the padding on every layout pass of the Reels tab. A debug line on each
        // answer put 1,202 copies of it in one S22 log export.
        TabBarScrollAway.forgetBuilt();
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        Settings.TOP_TAB_BAR.save(true);
        for (int visit = 0; visit < 2; visit++) {
            onTab(new WatchTab());
            TabBarScrollAway.topBarsLetGo();
            for (int pass = 0; pass < 5; pass++) assertEquals(0, TabBarScrollAway.pagesTop(150));
            TabBarScrollAway.topBarsTakenBack();
            onTab(new FeedTab());
            assertEquals("back on the feed", 150, TabBarScrollAway.pagesTop(150));
        }
        String log = LogBufferManager.buildExportText();
        assertEquals("one line per visit to the Reels tab: " + log, 2,
                occurrences(log, "Top bars: the reel runs under them"));
    }

    @Test
    public void aKeptBarsSeeThroughChangeWaitsForARestartUntilItIsPutBack() {
        Settings.KEEP_TAB_BAR.save(true);
        assertFalse("a restart was owed before the bar was built", TabBarScrollAway.seeThroughRestartOwed());
        // The main screen starts: the bar is built kept, without see-through.
        assertTrue(TabBarScrollAway.staysPut());
        assertFalse("a restart was owed for the layout the bar was built with", TabBarScrollAway.seeThroughRestartOwed());

        Settings.TRANSLUCENT_BARS.save(true);
        assertTrue("the kept bar's see-through change didn't wait for a restart", TabBarScrollAway.seeThroughRestartOwed());
        // The floating button asks again later: the bar keeps the layout it was built with.
        assertFalse(TabBarScrollAway.staysPut());
        assertTrue(TabBarScrollAway.slidesAway());
        assertTrue("a later ask forgot the built layout", TabBarScrollAway.seeThroughRestartOwed());

        Settings.TRANSLUCENT_BARS.save(false);
        assertFalse("a change put back still waited", TabBarScrollAway.seeThroughRestartOwed());
    }

    @Test
    public void seeThroughShowsRightAwayOnABarThatIsntKept() {
        // Built with the bar left to Facebook.
        assertFalse(TabBarScrollAway.staysPut());
        assertFalse(TabBarScrollAway.slidesAway());
        Settings.TRANSLUCENT_BARS.save(true);
        assertFalse("see-through waited on a bar that isn't kept", TabBarScrollAway.seeThroughRestartOwed());
        // Keeping the bar now waits under its own switch, not under See-through bars.
        Settings.KEEP_TAB_BAR.save(true);
        assertFalse("see-through waited under its own key for a bar kept after the start", TabBarScrollAway.seeThroughRestartOwed());

        // A bar built kept and see-through, then set to slide away: that switch says its own restart.
        TabBarScrollAway.forgetBuilt();
        assertFalse(TabBarScrollAway.staysPut());
        assertTrue(TabBarScrollAway.slidesAway());
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        Settings.TRANSLUCENT_BARS.save(false);
        assertFalse("see-through waited for a bar set to slide away", TabBarScrollAway.seeThroughRestartOwed());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void onTheBarSlidesAwayEachTimeFacebookAsks() {
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        // The start, the floating button and the mini player each ask.
        for (int asked = 0; asked < 3; asked++) {
            assertTrue("the check answered no with the switch on", TabBarScrollAway.slidesAway());
        }
        assertEquals(FamilyNames.BOTTOM_TAB_BAR + ": invoked 3, 1 found, 0 missing. Counted: "
                + TabBarScrollAway.SLIDES_AWAY + " 3", statusLine());
    }

    @Test
    public void theSwitchWorksWithoutTabBarAtTheBottomsOwnSwitch() {
        // Accounts Facebook gives the bar at the bottom don't need the other switch.
        assertFalse(Settings.BOTTOM_TAB_BAR.get());
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        assertTrue("the slide waited for Tab bar at the bottom's switch", TabBarScrollAway.slidesAway());
    }

    @Test
    public void offOrPausedFacebookDecides() {
        assertFalse("the switch doesn't start off", Settings.TAB_BAR_SCROLL_AWAY.get());
        assertFalse("off, the bar slid away", TabBarScrollAway.slidesAway());

        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " slid the bar away", TabBarScrollAway.slidesAway());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() ->
                assertFalse("the bar slid away before the settings were ready", TabBarScrollAway.slidesAway()));

        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the bar didn't slide away", TabBarScrollAway.slidesAway());
    }

    @Test
    public void theSwitchAsksForARestartAndTravelsWithTheBarsFamily() {
        assertEquals(true, Settings.TAB_BAR_SCROLL_AWAY.rebootApp);
        assertNull("nothing asks before the switch changes", Settings.TAB_BAR_SCROLL_AWAY.userDialogMessage);
        assertTrue("Pause and the report don't know the switch",
                PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.TAB_BAR_SCROLL_AWAY));
    }

    @Test
    public void aKeptBarStaysPutEachTimeFacebookAsks() {
        assertFalse("the kept bar's switch doesn't start off", Settings.KEEP_TAB_BAR.get());
        assertFalse("off, the bar was kept", TabBarScrollAway.staysPut());

        Settings.KEEP_TAB_BAR.save(true);
        for (int asked = 0; asked < 2; asked++) {
            assertTrue("on, the bar wasn't kept", TabBarScrollAway.staysPut());
        }
        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.STAYS_PUT + " 2"));
    }

    @Test
    public void hidingWhileScrollingWinsOverAKeptBar() {
        Settings.KEEP_TAB_BAR.save(true);
        assertTrue("the kept bar's switch is greyed out with the slide off", Settings.KEEP_TAB_BAR.isAvailable());
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        assertFalse("the kept bar's switch isn't greyed out under the slide", Settings.KEEP_TAB_BAR.isAvailable());
        assertFalse("both on, the bar was kept", TabBarScrollAway.staysPut());
        assertTrue("both on, the bar didn't slide away", TabBarScrollAway.slidesAway());
    }

    @Test
    public void aKeptSeeThroughBarTakesFacebooksScrollAwayLayoutAndIsHeldInIt() {
        // A kept bar alone answers Facebook's check no, so its pages are padded up to it, and
        // the bar's entry is left to Facebook as before.
        Settings.KEEP_TAB_BAR.save(true);
        assertTrue(TabBarScrollAway.staysPut());
        assertFalse(TabBarScrollAway.slidesAway());
        assertEquals("the bar's entry was held without see-through", 96,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));
        assertEquals("the bar's entry was kept from fading without see-through", 0.5f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.BOTTOM_TABS, 0.5f), 0f);

        // With See-through bars on it answers yes instead, so Facebook builds the layout with the
        // pages under the bar (#250), then holds the bar's own entry where it rests, fully drawn.
        Settings.TRANSLUCENT_BARS.save(true);
        assertFalse("the see-through bar was kept by a no", TabBarScrollAway.staysPut());
        assertTrue("the see-through bar didn't take the scroll-away layout", TabBarScrollAway.slidesAway());
        assertEquals("the see-through bar's entry slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));
        assertEquals("the see-through bar's entry faded", 0f, TabBarScrollAway.topBarFade(TabBarScrollAway.BOTTOM_TABS, 0.5f), 0f);
        assertEquals("the top bar was held by the bar's switches", -120,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        assertEquals("another entry was held", -50, TabBarScrollAway.topBarOffset("some_other_entry", -50));

        // Hide the tab bar while scrolling still wins over both.
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        assertTrue(TabBarScrollAway.slidesAway());
        assertEquals("the sliding bar's entry was held", 96, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));

        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.STAYS_PUT + " 1"));
        assertTrue(line, line.contains(TabBarScrollAway.PAGES_RUN_UNDER + " 1"));
        assertTrue(line, line.contains(TabBarScrollAway.BAR_HELD + " 1"));
        assertTrue(line, line.contains(TabBarScrollAway.SLIDES_AWAY + " 1"));
        assertFalse("a top bar move was counted as held: " + line, line.contains(TabBarScrollAway.TOP_BAR_HELD));
    }

    @Test
    public void aKeptSeeThroughBarGoesWithFacebooksOwnHideOffTheFeed() {
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        assertEquals("on the feed, the bar's entry slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));

        TabBarScrollAway.topBarsLetGo();
        assertEquals("the bar was held over a reel", 96, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));
        assertEquals("the bar was kept from fading over a reel", 1f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.BOTTOM_TABS, 1f), 0f);

        TabBarScrollAway.topBarsTakenBack();
        assertEquals("back on the feed, the bar's entry slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.BAR_HELD + " 2"));
        assertTrue(line, line.contains(TabBarScrollAway.BAR_LET_GO + " 1"));
    }

    @Test
    public void aKeptSeeThroughBarsPagesGetNoPaddingListener() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        android.view.View pager = new android.widget.FrameLayout(context);
        TabBarScrollAway.padsPager(pager, 0, 0, 0, 147);
        assertEquals("Facebook's padding wasn't set first", 147, pager.getPaddingBottom());
        assertNull("a see-through bar's pager got the kept bar's listener", TabBarScrollAway.CLEARED_PAGERS.get(pager));
    }

    /** A list standing in for the feed, which can or can't still scroll up. */
    private static View feed(boolean canScrollUp) {
        return new androidx.recyclerview.widget.RecyclerView(RuntimeEnvironment.getApplication(), true) {
            @Override
            public boolean canScrollVertically(int direction) {
                return direction < 0 && canScrollUp;
            }
        };
    }

    @Test
    public void onlyAListAtItsTopBringsTheBarsAllTheWayBack() {
        // Facebook checks the view is a list before it treats it as one, and a view that can't
        // scroll would read as always at its top.
        View notAList = new View(RuntimeEnvironment.getApplication());
        assertEquals("a view that isn't a list changed the distance", -40, TabBarScrollAway.shownAtTop(notAList, -40));
        // The hook takes an Object (with no manager it gets null), so anything but a view is left alone.
        assertEquals("something that isn't a view changed the distance", -40, TabBarScrollAway.shownAtTop(new Object(), -40));
        String line = statusLine();
        assertFalse("a distance left to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void theBarsComeAllTheWayBackOnceTheFeedReachesItsTop() {
        // Whatever the switches: a bar Facebook slides away on its own stops short the same way.
        assertEquals("at the feed's top the bars got only Facebook's distance", TabBarScrollAway.ALL_THE_WAY_BACK,
                TabBarScrollAway.shownAtTop(feed(false), -40));
        assertTrue("the distance doesn't beat a tall bar", TabBarScrollAway.ALL_THE_WAY_BACK < -10_000);
        assertEquals("below the feed's top the distance changed", -40, TabBarScrollAway.shownAtTop(feed(true), -40));
        assertEquals("a scroll down was changed", 40, TabBarScrollAway.shownAtTop(feed(false), 40));
        assertEquals("with no view the distance changed", -40, TabBarScrollAway.shownAtTop(null, -40));
        String line = statusLine();
        assertTrue(line, line != null && line.endsWith("Counted: " + TabBarScrollAway.BARS_BACK_AT_TOP + " 1"));
    }

    @Test
    public void pausedOrNotReadyTheBarsComeBackAsFacebookBringsThem() {
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertEquals("a Hushfacebook paused by " + reason + " changed the distance", -40,
                    TabBarScrollAway.shownAtTop(feed(false), -40));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertEquals("the distance changed before the settings were ready",
                -40, TabBarScrollAway.shownAtTop(feed(false), -40)));
        String line = statusLine();
        assertFalse("a distance left to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void theOpeningNudgeIsSkippedOnlyWhileTheSwitchSlidesTheBar() {
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        assertFalse("skipped before Facebook asked whether the bar slides", TabBarScrollAway.skipsOpeningNudge());
        assertTrue(TabBarScrollAway.slidesAway());
        assertTrue("the nudge ran with the switch sliding the bar", TabBarScrollAway.skipsOpeningNudge());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook skipped the nudge", TabBarScrollAway.skipsOpeningNudge());
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("skipped before the settings were ready", TabBarScrollAway.skipsOpeningNudge()));
        Settings.TAB_BAR_SCROLL_AWAY.save(false);
        assertFalse("skipped with the switch off", TabBarScrollAway.skipsOpeningNudge());
    }

    @Test
    public void aKeptSeeThroughBarOrFacebooksOwnAnswerLeavesTheNudge() {
        // A kept see-through bar takes the scroll-away layout too, but it never slides.
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        assertTrue(TabBarScrollAway.slidesAway());
        assertFalse("a kept bar skipped the nudge", TabBarScrollAway.skipsOpeningNudge());

        // Off, Facebook's server settings decide the slide, and its nudge stays with it.
        Settings.KEEP_TAB_BAR.resetToDefault();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        TabBarScrollAway.forgetBuilt();
        assertFalse(TabBarScrollAway.slidesAway());
        assertFalse("Facebook's own slide skipped the nudge", TabBarScrollAway.skipsOpeningNudge());
    }

    @Test
    public void aKeptTopBarHoldsStillAndTheOtherEntriesMove() {
        assertFalse("the top bar's switch doesn't start off", Settings.KEEP_TOP_BAR.get());
        assertEquals("off, the top bar was held", -120, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));

        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("the top bar slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        assertEquals("the top bar with the tabs in it slid away", 0,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        // A move of nothing passes straight through, so it isn't counted: the count below stays 2.
        assertEquals("a top bar back home moved", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, 0));
        assertEquals("the bottom bar's entry was held", 96, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));
        assertEquals("an entry with no name was held", -50, TabBarScrollAway.topBarOffset(null, -50));
        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.TOP_BAR_HELD + " 2"));
    }

    @Test
    public void aKeptTopBarDoesNotFadeOutAndTheOtherEntriesStillDo() {
        assertEquals("off, the top bar was kept from fading", 0.75f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.75f), 0f);

        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("the top bar faded", 0f, TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.75f), 0f);
        assertEquals("the top bar with the tabs in it faded", 0f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 1f), 0f);
        // Nothing hidden passes straight through, so it isn't counted: the count below stays 2.
        assertEquals("a top bar in full view faded", 0f, TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0f), 0f);
        assertEquals("the bottom bar's entry was kept from fading", 0.5f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.BOTTOM_TABS, 0.5f), 0f);
        assertEquals("an entry with no name was kept from fading", 0.5f, TabBarScrollAway.topBarFade(null, 0.5f), 0f);
        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.TOP_BAR_UNFADED + " 2"));
    }

    /**
     * #588: Facebook fades the top bar as it slides it away on some accounts. With See-through
     * bars on, the bar's fills keep Facebook's color over the feed's empty top padding, and the
     * fade let the page's darker background through them as a strip mid-slide. The see-through top
     * bar slides away fully drawn; its distance still moves, and off the feed Facebook's fade stays.
     */
    @Test
    public void aSeeThroughTopBarSlidesAwayWithoutFading() {
        Settings.TRANSLUCENT_BARS.save(true);
        try {
            assertEquals("the see-through top bar faded", 0f,
                    TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.6f), 0f);
            assertEquals("the see-through top bar with the tabs in it faded", 0f,
                    TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 1f), 0f);
            assertEquals("the see-through top bar was held instead of sliding", -120,
                    TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
            assertEquals("the bottom bar's entry was kept from fading", 0.5f,
                    TabBarScrollAway.topBarFade(TabBarScrollAway.BOTTOM_TABS, 0.5f), 0f);
            String line = statusLine();
            assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.SEE_THROUGH_UNFADED + " 2"));

            TabBarScrollAway.topBarsLetGo();
            assertEquals("off the feed the top bar was kept from fading", 0.6f,
                    TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.6f), 0f);
        } finally {
            TabBarScrollAway.topBarsTakenBack();
        }

        Settings.TRANSLUCENT_BARS.save(false);
        assertEquals("with the bars plain the top bar was kept from fading", 0.6f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.6f), 0f);
    }

    @Test
    public void aTabBarAtTheTopThatStaysOnScreenHoldsTheTopBarItRidesIn() {
        // #662: Tab bar position At the top, Tab bar while scrolling Stays on screen, Keep the top
        // bar off. Facebook moves the tabs at the top in one entry with the top bar, and the tabs
        // slid off with it.
        Settings.TOP_TAB_BAR.save(true);
        Settings.KEEP_TAB_BAR.save(true);
        assertFalse(Settings.KEEP_TOP_BAR.get());
        assertEquals("the tabs at the top slid away", 0,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertEquals("the tabs at the top faded", 0f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 1f), 0f);
        assertTrue("the Reels layout didn't count the top bar as kept", TabBarScrollAway.topBarKept(TabBarScrollAway.tabsOnTop()));
        // The top bar's own entry, which carries no tabs, is still Keep the top bar's to hold.
        assertEquals("the top bar without the tabs was held", -120,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        assertFalse("a bottom tab bar's top bar counted as kept", TabBarScrollAway.topBarKept(false));

        // Hide the tab bar while scrolling wins, as it does at the bottom.
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        assertEquals("the sliding tabs at the top were held", -80,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertFalse(TabBarScrollAway.topBarKept(true));
        Settings.TAB_BAR_SCROLL_AWAY.save(false);

        // As Facebook has it leaves the entry to Facebook.
        Settings.KEEP_TAB_BAR.save(false);
        assertEquals("the tabs at the top were held as Facebook has it", -80,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertEquals("the tabs at the top were kept from fading as Facebook has it", 1f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 1f), 0f);

        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.TOP_BAR_HELD + " 1"));
        assertTrue(line, line.contains(TabBarScrollAway.TOP_BAR_UNFADED + " 1"));
    }

    @Test
    public void aBottomTabBarThatStaysOnScreenLeavesTheTopBarToSlide() {
        // #588: Tab bar at the bottom on, Stays on screen, Keep the top bar off. Facebook still named
        // the top bar's entry for the tabs, and the top bar was held on screen instead of sliding.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.KEEP_TAB_BAR.save(true);
        assertFalse(Settings.KEEP_TOP_BAR.get());
        assertEquals("the top bar was held with the tabs at the bottom", -80,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertEquals("the top bar was kept from fading with the tabs at the bottom", 1f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 1f), 0f);
        assertFalse("the Reels layout counted the top bar as kept", TabBarScrollAway.topBarKept(TabBarScrollAway.tabsOnTop()));

        // Put the tab bar at the top as well: the bottom switch still wins.
        Settings.TOP_TAB_BAR.save(true);
        assertEquals("the top bar was held with both tab bar switches on", -80,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertFalse(TabBarScrollAway.topBarKept(true));

        // Keep the top bar on screen still holds it.
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("Keep the top bar on screen let it slide", 0,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));

        String line = statusLine();
        assertTrue(line, line != null && line.contains("Counted: " + TabBarScrollAway.TOP_BAR_HELD + " 1"));
        assertFalse(line, line.contains(TabBarScrollAway.TOP_BAR_UNFADED));
    }

    @Test
    public void aKeptTopBarGoesWithFacebooksOwnHideOffTheFeedAndComesBackWithIt() {
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("on the feed, the top bar slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));

        // The main screen opens the Reels tab: Facebook turns scroll-away off and hides the bars itself.
        TabBarScrollAway.topBarsLetGo();
        assertEquals("the top bar was held over a reel", -120, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        assertEquals("the tabs in the top bar were held over a reel", -80,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80));
        assertEquals("the top bar was kept from fading over a reel", 1f,
                TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 1f), 0f);
        assertEquals("the bottom bar's entry was held", 96, TabBarScrollAway.topBarOffset(TabBarScrollAway.BOTTOM_TABS, 96));

        // Back on the feed: Facebook turns scroll-away on again and shows the bars, then the feed's scrolls hold it.
        TabBarScrollAway.topBarsTakenBack();
        assertEquals("back on the feed, the top bar slid away", 0, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        assertEquals("back on the feed, the top bar faded", 0f, TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.5f), 0f);
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.TOP_BAR_LET_GO + " 2"));
        assertTrue(line, line.contains(TabBarScrollAway.TOP_BAR_HELD + " 2"));
        assertTrue(line, line.contains(TabBarScrollAway.TOP_BAR_UNFADED + " 1"));
    }

    @Test
    public void offTheFeedWithTheSwitchOffNothingIsCounted() {
        TabBarScrollAway.topBarsLetGo();
        assertEquals(-120, TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        String line = statusLine();
        assertFalse("a move left to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void pausedOrNotReadyBothBarsAreFacebooks() {
        Settings.KEEP_TAB_BAR.save(true);
        Settings.KEEP_TOP_BAR.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " kept the bar", TabBarScrollAway.staysPut());
            assertEquals("a Hushfacebook paused by " + reason + " held the top bar", -120,
                    TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
            assertEquals("a Hushfacebook paused by " + reason + " kept the top bar from fading", 1f,
                    TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 1f), 0f);
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertFalse("the bar was kept before the settings were ready", TabBarScrollAway.staysPut());
            assertEquals("the top bar was held before the settings were ready", -120,
                    TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
        });

        String line = statusLine();
        assertFalse("an answer that left it to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertTrue("on again after the pause, the bar wasn't kept", TabBarScrollAway.staysPut());
        assertEquals("on again after the pause, the top bar moved", 0,
                TabBarScrollAway.topBarOffset(TabBarScrollAway.APP_HEADER, -120));
    }

    @Test
    public void onlyTheKeptBarAsksForARestartAndBothTravelWithTheBarsFamily() {
        assertEquals("the bar's entry is built as Facebook starts", true, Settings.KEEP_TAB_BAR.rebootApp);
        assertEquals("the top bar is asked on every move", false, Settings.KEEP_TOP_BAR.rebootApp);
        assertTrue("Pause and the report don't know the switches", PatchFamily.BOTTOM_TAB_BAR.switches.containsAll(
                Arrays.asList(Settings.KEEP_TAB_BAR, Settings.KEEP_TOP_BAR)));
    }

    @Test
    public void aKeptBarsPagesClearTheNavigationBarTheyReachUnder() {
        // The Android 16 emulator: the pager runs to the bottom of a 2400 px window, the bar is
        // 147 px and the navigation bar under it 63 px.
        assertEquals(210, TabBarScrollAway.keptPadding(147, 147, -1, 2400, 2400, 63, false));
        assertEquals("the padding already set here was changed", 210, TabBarScrollAway.keptPadding(210, 147, 210, 2400, 2400, 63, false));
        assertEquals("a window that stops above the navigation bar got more", 147, TabBarScrollAway.keptPadding(147, 147, -1, 2337, 2400, 63, false));
        assertEquals("part of the navigation bar", 147 + 33, TabBarScrollAway.keptPadding(147, 147, -1, 2370, 2400, 63, false));
        assertEquals("no navigation bar", 147, TabBarScrollAway.keptPadding(147, 147, -1, 2400, 2400, 0, false));
        assertEquals("a padding Facebook set since was taken over", -1, TabBarScrollAway.keptPadding(0, 147, 210, 2400, 2400, 63, false));
    }

    @Test
    public void thePagerGetsFacebooksPaddingFirstWhateverTheSwitches() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        for (boolean kept : new boolean[] {false, true}) {
            Settings.KEEP_TAB_BAR.save(kept);
            android.view.View pager = new android.widget.FrameLayout(context);
            TabBarScrollAway.padsPager(pager, 0, 0, 0, 147);
            // Not in a window, so there are no insets to clear yet.
            pager.layout(0, 0, 1080, 2272);
            assertEquals("kept " + kept, 147, pager.getPaddingBottom());
            assertEquals("kept " + kept, 0, pager.getPaddingTop());
        }
        TabBarScrollAway.padsPager(null, 0, 0, 0, 147);
        String line = statusLine();
        assertTrue(line, line != null && line.contains("invoked 2,"));
        assertFalse("a padding was counted without a window: " + line, line.contains(TabBarScrollAway.PAGES_CLEARED));
    }

    @Test
    public void aPagerSetUpAgainKeepsOneListenerAndOnlyAKeptBarsPaddingGetsOne() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        Settings.KEEP_TAB_BAR.save(true);
        android.view.View pager = new android.widget.FrameLayout(context);
        TabBarScrollAway.padsPager(pager, 0, 0, 0, 147);
        TabBarScrollAway.ClearsNavigationBar first = TabBarScrollAway.CLEARED_PAGERS.get(pager);
        assertTrue("a kept bar's pager got no listener", first != null);
        TabBarScrollAway.padsPager(pager, 0, 0, 0, 147);
        assertTrue("a second set-up added another listener", first == TabBarScrollAway.CLEARED_PAGERS.get(pager));

        android.view.View unpadded = new android.widget.FrameLayout(context);
        TabBarScrollAway.padsPager(unpadded, 0, 0, 0, 0);
        assertNull("a pager Facebook gives no bottom padding got a listener", TabBarScrollAway.CLEARED_PAGERS.get(unpadded));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        android.view.View paused = new android.widget.FrameLayout(context);
        TabBarScrollAway.padsPager(paused, 0, 0, 0, 147);
        assertNull("a paused Hushfacebook gave a pager a listener", TabBarScrollAway.CLEARED_PAGERS.get(paused));
        assertEquals(147, paused.getPaddingBottom());
    }

    @Test
    public void theReelRunsUnderATopBarOnlyOnTheReelsTab() {
        Settings.TOP_TAB_BAR.save(true);
        onTab(new FeedTab());
        assertEquals("the feed keeps its padding", 150, TabBarScrollAway.pagesTop(150));
        onTab(new WatchTab());
        TabBarScrollAway.topBarsLetGo();
        assertEquals("on the Reels tab the top bar's padding is dropped", 0, TabBarScrollAway.pagesTop(150));
        assertEquals("a zero stays zero", 0, TabBarScrollAway.pagesTop(0));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.REEL_UNDER_BAR + " 1"));
        TabBarScrollAway.topBarsTakenBack();
        onTab(new FeedTab());
        assertEquals("back on the feed", 150, TabBarScrollAway.pagesTop(150));
    }

    @Test
    public void reelsFirstOnTheBarRunsUnderTheTopBarUnlessTheBarIsKept() {
        Settings.TOP_TAB_BAR.save(true);
        // Reels first on the bar: Facebook treats it as its feed, so scroll-away stays on there (#390).
        onTab(new WatchTab());
        assertEquals("the title bar slides off the reels, so no band is left where it was", 0,
                TabBarScrollAway.pagesTop(150));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept title bar stays, so the reel starts below it", 150, TabBarScrollAway.pagesTop(150));
        TabBarScrollAway.topBarsLetGo();
        assertEquals("Reels further along the bar, where Facebook hides the title bar itself", 0,
                TabBarScrollAway.pagesTop(150));
        TabBarScrollAway.topBarsTakenBack();
        Settings.KEEP_TOP_BAR.save(false);
        onTab(new FeedTab());
        assertEquals("Home with the title bar free to slide keeps its padding", 150, TabBarScrollAway.pagesTop(150));
        onTab(null);
        assertEquals("a main screen with no tab yet keeps it too", 150, TabBarScrollAway.pagesTop(150));
    }

    @Test
    public void reelsFirstRunsUnderTheTitleBarWhereverTheTabBarSits() {
        // Reels first with the bar at the bottom: scroll-away stays on and Facebook pads the reel by the title bar (#390).
        Settings.BOTTOM_TAB_BAR.save(true);
        onTab(new WatchTab());
        assertEquals("tab bar at the bottom", 0, TabBarScrollAway.pagesTop(150));
        Settings.BOTTOM_TAB_BAR.save(false);
        assertEquals("tab bar where Facebook has it", 0, TabBarScrollAway.pagesTop(150));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept title bar stays, so the reel starts below it", 150, TabBarScrollAway.pagesTop(150));
        Settings.KEEP_TOP_BAR.save(false);
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        assertEquals("Reels further along a bottom bar keeps Facebook's padding", 150, TabBarScrollAway.pagesTop(150));
        TabBarScrollAway.topBarsTakenBack();
        onTab(new FeedTab());
        assertEquals("Home under a bottom bar keeps its padding", 150, TabBarScrollAway.pagesTop(150));
    }

    @Test
    public void tabsLaidOutAlongTheBottomAreReadAsAtTheBottomWhateverTheTopBarsEntryIsCalled() {
        // #594, #665, S22 pass 30 on 589: every tab bar switch off, the tab row laid out along the
        // bottom (2116 to 2274), yet Facebook moved its top bar as the title and tabs entry. Read
        // from that name, the tabs were on top, so the Reels tab ran its reel under the title bar
        // and grew each row by the padding it dropped, past the list and under the tab bar.
        ActivityController<FbMainTabActivity> bottom = onTabWithBarAt(true, new WatchTab(),
                new FeedTab(), new WatchTab(), new NotificationsTab());
        try {
            TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -80);
            TabBarScrollAway.topBarsLetGo();
            assertFalse("the tabs along the bottom were read as on top from the entry's name", TabBarScrollAway.tabsOnTop());
            assertEquals("Reels further along a bottom bar keeps Facebook's padding", 150, TabBarScrollAway.pagesTop(150));
            assertEquals("the row stays Facebook's, inside its list", 2041, TabBarScrollAway.rowFor(2041, -1, 0));
        } finally {
            bottom.pause().stop().destroy();
        }

        TabBarScrollAway.topBarsTakenBack();
        TabBarScrollAway.forgetBuilt();
        ActivityController<FbMainTabActivity> top = onTabWithBarAt(false, new FeedTab(),
                new FeedTab(), new WatchTab(), new NotificationsTab());
        try {
            assertTrue("a tab bar laid out at the top", TabBarScrollAway.tabsOnTop());
            Settings.BOTTOM_TAB_BAR.save(true);
            assertTrue("where it's laid out wins over the switch until the restart moves it", TabBarScrollAway.tabsOnTop());
        } finally {
            top.pause().stop().destroy();
        }

        TabBarScrollAway.mainScreenCreated(null);
        assertFalse("with no bar laid out, the switch decides as before", TabBarScrollAway.tabsOnTop());
    }

    /**
     * A main screen showing [tab] with Facebook's tab bar laid out along its bottom or top, its tab
     * bar showing [bar] in order. The caller ends the screen.
     */
    private ActivityController<FbMainTabActivity> onTabWithBarAt(boolean atBottom, Object tab, Object... bar) {
        ActivityController<FbMainTabActivity> controller = Robolectric.buildActivity(FbMainTabActivity.class).create();
        screen = controller.get();
        FrameLayout root = new FrameLayout(screen);
        root.addView(new TabBarContainerLayout(screen), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 60, atBottom ? Gravity.BOTTOM : Gravity.TOP));
        screen.setContentView(root);
        controller.start().resume().visible();
        shadowOf(Looper.getMainLooper()).idle();
        screen.currentTab = tab;
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(bar), null);
        return controller;
    }

    @Test
    public void theOtherTabsKeepTheirPaddingUnderATopBar() {
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTab(new NotificationsTab());
        assertEquals("Notifications", 150, TabBarScrollAway.pagesTop(150));
        onTab(new FeedTab());
        assertEquals("Home", 150, TabBarScrollAway.pagesTop(150));
        onTab(new WatchTab());
        assertEquals("then Reels", 0, TabBarScrollAway.pagesTop(150));
        onTab(new NotificationsTab());
        assertEquals("and back to Notifications", 150, TabBarScrollAway.pagesTop(150));
    }

    @Test
    public void thePaddingStaysWhenTheTabCantBeRead() {
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        assertEquals("no main screen", 150, TabBarScrollAway.pagesTop(150));
        onTab(null);
        assertEquals("a main screen with no tab yet", 150, TabBarScrollAway.pagesTop(150));
        onTab("not a tab");
        assertEquals("something that isn't a tab", 150, TabBarScrollAway.pagesTop(150));
    }

    /** A new main screen showing [tab], kept so the weak hold on it lasts the test. */
    private void onTab(Object tab) {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).get();
        screen.currentTab = tab;
        TabBarScrollAway.mainScreenCreated(screen);
    }

    /** A new main screen showing [tab], its tab bar showing [bar] in order. */
    private void onTabOf(Object tab, Object... bar) {
        onTab(tab);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(bar), null);
    }

    @Test
    public void aReelsRowMadeAheadOnHomeGetsTheTabBarPaddingBack() {
        // #466 on a cold start: Facebook made the Reels list while Home showed, each row 2075 tall,
        // the 2199 page less the 124 tab bar, and kept those rows once Reels showed with the reel run
        // from the top of the page, so the next reel showed in the last 124.
        Settings.TOP_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home, Reels further along a top bar", 2199, TabBarScrollAway.rowFor(2075, 124, 0));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_FILLED + " 1"));
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made again on the Reels tab", 2199, TabBarScrollAway.rowFor(2075, 124, 0));
        assertEquals("with the status bar hidden the tab bar's padding takes it in too", 2274,
                TabBarScrollAway.rowFor(2075, 199, 0));
        assertEquals("no padding read and nothing dropped yet", 2075, TabBarScrollAway.rowFor(2075, 0, 0));
        assertEquals(0, TabBarScrollAway.pagesTop(124));
        assertEquals("the dropped padding when the maker's can't be read", 2199, TabBarScrollAway.reelRow(2075, new Object()));
        assertEquals("no row yet", 0, TabBarScrollAway.reelRow(0, null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 2075, TabBarScrollAway.reelRow(2075, null));
    }

    @Test
    public void aReelsRowTakesTheListsHeightAndRowsMadeAheadTakeTheLastOneSeen() {
        // #466 on the S22: the maker's tab padding read -1 on every row, Facebook worked the row out
        // once as 2075 while Home showed, before the Reels page was laid out, and pagesTop dropped
        // 126 where the list it ran under was 2199 (2075 + 126 left the next reel 2 px short).
        Settings.TOP_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("a cold start, nothing seen yet", 2075, TabBarScrollAway.rowFor(2075, -1, 0));
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals(0, TabBarScrollAway.pagesTop(126));
        assertEquals("on the Reels tab the row is the list's height, not the dropped padding's", 2199,
                TabBarScrollAway.rowFor(2075, -1, 2199));
        assertEquals("a list still padded below the bars", 2199, TabBarScrollAway.rowFor(2075, -1, 2073));

        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.topBarsTakenBack();
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the next cold start, made ahead on Home", 2199, TabBarScrollAway.rowFor(2075, -1, 0));
        assertEquals("a row Facebook worked out another way isn't the one seen", 2150, TabBarScrollAway.rowFor(2150, -1, 0));
        Settings.KEEP_TOP_BAR.save(true);
        Settings.TOP_TAB_BAR.save(false);
        assertEquals("a kept top bar leaves the list padded below it, and the height seen without it stays behind",
                2075, TabBarScrollAway.rowFor(2075, -1, 2073));
        assertEquals("made ahead under the kept bar", 2075, TabBarScrollAway.rowFor(2075, -1, 0));
        Settings.KEEP_TOP_BAR.save(false);
        Settings.TOP_TAB_BAR.save(true);

        // The status bar hidden: the list runs 75 taller, seen once, then made ahead to match.
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals(2274, TabBarScrollAway.rowFor(2075, -1, 2274));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals(2274, TabBarScrollAway.rowFor(2075, -1, 0));
        assertEquals("a list shorter than the row is passed over for the one seen", 2274, TabBarScrollAway.rowFor(2075, -1, 1800));
    }

    @Test
    public void aReelsRowFillsTheListWithTheTabsAtTheBottomToo() {
        // #494: tabs at the bottom, see-through and kept, the status bar hidden, on a 2362 tall
        // screen. Reels sits second, so it runs off the feed and nothing runs under the top bars,
        // yet Facebook made each row 2071 while the list ran the whole 2362, so the next reel
        // showed below a black band.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.HIDE_STATUS_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("nothing dropped and no list yet", 2071, TabBarScrollAway.rowFor(2071, -1, 0));
        assertEquals("a list as tall as the row", 2071, TabBarScrollAway.rowFor(2071, -1, 2071));
        assertEquals("on the Reels tab the row is the list's height", 2362, TabBarScrollAway.rowFor(2071, -1, 2362));

        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.topBarsTakenBack();
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the next start, made ahead on Home", 2362, TabBarScrollAway.rowFor(2071, -1, 0));
        Settings.HIDE_STATUS_BAR.save(false);
        assertEquals("the status bar back: the height seen with it hidden stays behind", 2071,
                TabBarScrollAway.rowFor(2071, -1, 0));
        assertEquals("until the list is seen again", 2287, TabBarScrollAway.rowFor(2071, -1, 2287));
        assertEquals(2287, TabBarScrollAway.rowFor(2071, -1, 0));
    }

    @Test
    public void choosingStaysOnScreenKeepsTheListSeenWhilePagesRunUnderTheTabBar() {
        // #552: tabs at the bottom and See-through bars, the tab bar sliding away while scrolling.
        // The list runs the whole page, seen once. Then Stays on screen: the list still runs the
        // whole page under the bar, yet the next start's rows came out Facebook's short 2071, with
        // the next reel showing under the bar, until the Reels list was laid out again.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TAB_BAR_SCROLL_AWAY.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("seen sliding away", 2287, TabBarScrollAway.rowFor(2071, -1, 2287));

        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.topBarsTakenBack();
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        Settings.TAB_BAR_SCROLL_AWAY.save(false);
        Settings.KEEP_TAB_BAR.save(true);
        assertEquals("the next start under Stays on screen, made ahead on Home", 2287,
                TabBarScrollAway.rowFor(2071, -1, 0));

        Settings.TRANSLUCENT_BARS.save(false);
        assertEquals("a solid tab bar keeps the list above it, so the height seen without it stays behind", 2071,
                TabBarScrollAway.rowFor(2071, -1, 0));
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.HIDE_STATUS_BAR.save(true);
        assertEquals("another switch flipped as well still waits for the list", 2071,
                TabBarScrollAway.rowFor(2071, -1, 0));
    }

    @Test
    public void aReelsRowMadeAheadOnHomeTakesTheReelsTabsHeightOverAListLaidOutForHome() {
        // #554 on the S22 (2026-11-26): the tab bar at the bottom kept on screen under See-through
        // bars and Rounded tab bar. On Home the Reels list kept its whole 2316 below the status
        // bar's strip and read 2391 with the strip's room, so the rows made ahead came out 2391 in
        // the Reels tab's 2316 list, and the first reel's caption, time and seek bar sat behind the bar.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("nothing seen yet: the list as Home has it", 2391, TabBarScrollAway.rowFor(2041, -1, 2391));

        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab", 2316, TabBarScrollAway.rowFor(2041, -1, 2316));

        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home, the Reels tab's height", 2316, TabBarScrollAway.rowFor(2041, -1, 2391));
        assertEquals("and before Home's list is laid out", 2316, TabBarScrollAway.rowFor(2041, -1, 0));
        assertEquals("a row Facebook worked out another way takes the list", 2391,
                TabBarScrollAway.rowFor(2100, -1, 2391));
    }

    @Test
    public void aReelsTabListShorterThanTheHeightKeptForItIsThePage() {
        // #620 (realme GT Neo 2, 0.25.0, every bar switch off): the Reels tab's list was laid out
        // 2133, the row Facebook worked out, while 2290 was kept for that row, a list laid out with
        // the tab bar's 157 px out of the way. Every Reels tab row came out 2290, so the bottom of
        // each reel, its caption, sound line and comment box, sat below the screen. A reel opened
        // from a post was fine, since its rows stay Facebook's.
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("nothing kept yet: the list as Home has it", 2290, TabBarScrollAway.rowFor(2133, -1, 2290));

        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the Reels tab's list is the page", 2133, TabBarScrollAway.rowFor(2133, -1, 2133));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_REFIT + " 1"));

        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home, the Reels tab's list over Home's", 2133, TabBarScrollAway.rowFor(2133, -1, 2290));
        assertEquals("and before Home's list is laid out", 2133, TabBarScrollAway.rowFor(2133, -1, 0));
        assertEquals("a row Facebook worked out another way takes the list", 2290,
                TabBarScrollAway.rowFor(2100, -1, 2290));

        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("a Reels tab list taller than the row still fills it", 2290, TabBarScrollAway.rowFor(2133, -1, 2290));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("and is the one kept", 2290, TabBarScrollAway.rowFor(2133, -1, 0));
    }

    @Test
    public void aReelsRowMadeWhileTheStretchedPageIsLaidOutGetsTheWholeList() throws Exception {
        // S22, 591 and 590: the row worked out 14 ms after the stretch came between the page's new
        // height and its list's. The page ran under the bar already, the list still ended at it, so
        // the 2241 kept was dropped and the first reel was 2041 tall until the next row.
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).create();
        try {
            screen = main.get();
            FrameLayout root = new FrameLayout(screen);
            FrameLayout holder = new FrameLayout(screen);
            holder.setPadding(0, 0, 0, 60);
            View list = new View(screen);
            List<Integer> rows = new ArrayList<>();
            int[] row = new int[1];
            // Facebook's own page hands its list the new height only after it made the rows for it.
            FrameLayout page = new FrameLayout(screen) {
                @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                    if (row[0] > 0) rows.add(TabBarScrollAway.rowFor(row[0], -1, TabBarScrollAway.reelsListHeight()));
                    super.onLayout(changed, left, top, right, bottom);
                }
            };
            page.addView(list);
            holder.addView(page);
            root.addView(holder);
            root.addView(new TabBarContainerLayout(screen), new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 60, Gravity.BOTTOM));
            screen.setContentView(root);
            main.start().resume().visible();
            shadowOf(Looper.getMainLooper()).idle();
            screen.currentTab = new WatchTab();
            TabBarScrollAway.mainScreenCreated(screen);
            StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab(), new NotificationsTab()), null);
            ShimmerTitleTest.appVisible(list, true);
            TabBarScrollAway.reelsList = new WeakReference<>(list);
            TabBarScrollAway.topBarsLetGo();
            int whole = holder.getHeight();
            row[0] = whole - 60;
            assertEquals("the page stops at the tab bar", row[0], list.getHeight());
            Settings.TRANSLUCENT_BARS.save(true);
            assertEquals("a stretched list was seen before", whole, TabBarScrollAway.rowFor(row[0], -1, whole));

            TranslucentBars.Stretch stretch = new TranslucentBars.Stretch();
            stretch.take(page, 0);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("laid out under the bar", whole, list.getHeight());
            assertFalse("a row was made in the layout", rows.isEmpty());
            assertEquals("rows made in the layout: " + rows, Set.of(whole), Set.copyOf(rows));
            String line = statusLine();
            assertFalse(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_REFIT));
            assertEquals("no more room is coming", whole, TabBarScrollAway.reelsListHeight());

            // Once Facebook has its gap back the page stops at the bar again, and nothing is to come.
            row[0] = 0;
            stretch.giveBack(page);
            TranslucentBars.LEFT_ALONE.add(page);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("the gap's back", whole - 60, TabBarScrollAway.reelsListHeight());
        } finally {
            TranslucentBars.LEFT_ALONE.clear();
            main.pause().stop().destroy();
        }
    }

    @Test
    public void aReelsRowMadeAsItsPageIsStretchedUnderTheTabBarGetsTheWholeList() throws Exception {
        // S22, 589, See-through bars on and the tabs along the bottom: the Reels tab opened, its page
        // was stretched 200 px under the bar, and 2 ms later, before that was laid out, a row was
        // worked out from a list of 2041. That's Facebook's own row, so the 2241 kept was dropped
        // as another tab's (#620) and the rows stayed 200 px short of the list.
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).create();
        try {
            screen = main.get();
            FrameLayout root = new FrameLayout(screen);
            FrameLayout holder = new FrameLayout(screen);
            holder.setPadding(0, 0, 0, 60);
            FrameLayout page = new FrameLayout(screen);
            View list = new View(screen);
            page.addView(list);
            holder.addView(page);
            root.addView(holder);
            root.addView(new TabBarContainerLayout(screen), new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, 60, Gravity.BOTTOM));
            screen.setContentView(root);
            main.start().resume().visible();
            shadowOf(Looper.getMainLooper()).idle();
            screen.currentTab = new WatchTab();
            TabBarScrollAway.mainScreenCreated(screen);
            StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab(), new NotificationsTab()), null);
            ShimmerTitleTest.appVisible(list, true);
            TabBarScrollAway.reelsList = new WeakReference<>(list);
            TabBarScrollAway.topBarsLetGo();
            int whole = holder.getHeight();
            int row = whole - 60;
            assertEquals("the page stops at the tab bar", row, list.getHeight());
            assertEquals("solid bars: the list is as tall as it's laid out", row, TabBarScrollAway.reelsListHeight());

            Settings.TRANSLUCENT_BARS.save(true);
            assertEquals("a stretched list was seen before", whole, TabBarScrollAway.rowFor(row, -1, whole));
            assertEquals("the page about to be stretched", whole, TabBarScrollAway.rowFor(row, -1, TabBarScrollAway.reelsListHeight()));

            holder.setPadding(0, 0, 0, 0);
            assertEquals("the gap is gone, the list not laid out again yet", row, list.getHeight());
            assertEquals("the row for the list that's coming", whole, TabBarScrollAway.rowFor(row, -1, TabBarScrollAway.reelsListHeight()));
            String line = statusLine();
            assertFalse(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_REFIT));

            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("laid out under the bar", whole, list.getHeight());
            assertEquals("no more room is coming", whole, TabBarScrollAway.reelsListHeight());

            // A page Facebook keeps its gap on stops at the bar for good, and so do its rows.
            holder.setPadding(0, 0, 0, 60);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("the gap's back", row, list.getHeight());
            TranslucentBars.LEFT_ALONE.add(page);
            assertEquals("a page left alone", row, TabBarScrollAway.reelsListHeight());
            assertEquals("its rows end at the bar", row, TabBarScrollAway.rowFor(row, -1, TabBarScrollAway.reelsListHeight()));
            TranslucentBars.LEFT_ALONE.clear();

            Settings.HIDE_REELS_TAB_BAR.save(true);
            assertEquals("the Reels tab bar hidden, no page is stretched", row, TabBarScrollAway.reelsListHeight());
        } finally {
            TranslucentBars.LEFT_ALONE.clear();
            main.pause().stop().destroy();
        }
    }

    @Test
    @Config(sdk = 35)
    public void theFirstStartAfterABarSwitchChangesFillsTheWindowBeforeTheListIsLaidOut() {
        // #503 on the S22 (Android 16, 2026-11-26): the first start after See-through bars went on,
        // with no list height kept for that setup yet. Facebook made the rows ahead 2041, the
        // Reels list ran 2316 once laid out (the whole window, the status bar's strip counted),
        // so the first reel stopped short and the next one showed under the bar until a swipe.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home, nothing kept for this setup", 2316,
                TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        assertEquals("with the window unknown", 2041, TabBarScrollAway.rowFor(2041, -1, 0, 0));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept top bar may sit over the list, so the row waits for it", 2041,
                TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.KEEP_TOP_BAR.save(false);
        Settings.HIDE_REELS_TAB_BAR.save(true);
        assertEquals("the hidden Reels tab bar leaves the page its navigation bar, its own case (#566)", 2041,
                TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.HIDE_REELS_TAB_BAR.save(false);
        Settings.TRANSLUCENT_BARS.save(false);
        assertEquals("solid bars keep the list above the tab bar", 2041, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.TRANSLUCENT_BARS.save(true);

        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab before its list is laid out", 2316, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        assertEquals("a list laid out shorter than the window says so", 2287,
                TabBarScrollAway.rowFor(2041, -1, 2287, 2316));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the next start, the list kept wins over the window", 2287,
                TabBarScrollAway.rowFor(2041, -1, 0, 2316));
    }

    @Test
    @Config(sdk = 35)
    public void theFirstStretchedReelReachesTheWindowBottomBelowAVisibleStatusBar() {
        // S22, Facebook 590. The 2199 px row left room for the next reel in a 2241 px list.
        // Only that next row matched the pager's height, so the seek bar followed it off screen.
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(75, true, 42);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        Settings.ROUNDED_TAB_BAR.save(true);
        assertEquals("rounded tabs", 2241, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.BOTTOM_TAB_BAR.save(true);
        assertEquals("rounded tabs pinned to the bottom", 2241, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.BOTTOM_TAB_BAR.save(false);
        Settings.ROUNDED_TAB_BAR.save(false);
        Settings.TRANSLUCENT_BARS.save(true);
        assertEquals("see-through bars with Facebook's own bottom tabs", 2241,
                TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.TOP_TAB_BAR.save(true);
        assertEquals("top tabs stop above navigation", 2199, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
    }

    @Test
    public void beforeAndroid15TheRowsMadeAheadWaitForTheList() {
        // Below Android 15 Facebook 588 isn't drawn edge to edge, so its window can run on under
        // the navigation bar while the Reels page stops above it.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals(2041, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
    }

    /**
     * #642 on the S22 (Facebook 589, 2026-12-07), the first start after Tab bar position went to the
     * top. 589 hands the list's maker no tab bar padding, and makes the Reels rows ahead on Home and
     * again as the Reels tab first shows, both before the list is laid out: 2075 with gesture
     * navigation, 1982 with three buttons, 2041 with See-through bars. The list then ran 2199 or
     * 2106, from under the status bar down to the navigation bar's top, so the first reels stopped
     * short and the next one showed under them until a swipe. Those rows get that list now.
     */
    @Test
    public void reelsRowsMadeBeforeTheListIsLaidOutGetTheListToComeWithTheTabsOnTop() {
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(75, true, 42);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home, gesture navigation", 2199, TabBarScrollAway.rowFor(2075, -1, 0, 2316));
        assertEquals("made ahead with See-through bars' row", 2199, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        assertEquals("with the window unknown", 2075, TabBarScrollAway.rowFor(2075, -1, 0, 0));
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(75, false, 42);
        assertEquals("a hidden status bar leaves the list its strip", 2274, TabBarScrollAway.rowFor(2075, -1, 0, 2316));

        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(75, true, 135);
        assertEquals("three-button navigation", 2106, TabBarScrollAway.rowFor(1982, -1, 0, 2316));
        onTabOf(new FeedTab(), new FeedTab(), new NotificationsTab());
        assertEquals("no Reels on the bar", 1982, TabBarScrollAway.rowFor(1982, -1, 0, 2316));

        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab before its list is laid out", 2106, TabBarScrollAway.rowFor(1982, -1, 0, 2316));
        assertEquals("a list laid out says how tall it is", 2150, TabBarScrollAway.rowFor(1982, -1, 2150, 2316));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the next start, the list kept wins", 2150, TabBarScrollAway.rowFor(1982, -1, 0, 2316));

        TabBarScrollAway.listInsetsForTests = null;
        assertEquals("no insets to read", 2075, TabBarScrollAway.rowFor(2075, -1, 0, 2316));
    }

    /**
     * #642 on a Xiaomi 13 (Android 14, Facebook 589): See-through bars with the tab bar at the bottom,
     * where the main screen isn't laid out behind the status bar. The rows made ahead before the list
     * was laid out stayed Facebook's 2098, and the list ran 2252 from under the 104 px status bar
     * down to the 44 px navigation bar, so the first reels stopped short. Pages that run under the
     * tab bar run at least that far, so those rows get it now.
     */
    @Test
    public void reelsRowsMadeBeforeTheListIsLaidOutGetTheListToComeWithTheTabsAtTheBottom() {
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(104, true, 44);
        onTabOf(new FeedTab(), new WatchTab(), new FeedTab(), new NotificationsTab());
        assertEquals("made ahead, Reels first on the bar", 2252, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead, Reels further along", 2252, TabBarScrollAway.rowFor(2098, -1, 0, 2400));

        Settings.TRANSLUCENT_BARS.save(false);
        assertEquals("solid bars keep the list above the tab bar", 2098, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
        Settings.ROUNDED_TAB_BAR.save(true);
        assertEquals("Rounded tab bar runs the page under the bar too", 2252, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
        Settings.ROUNDED_TAB_BAR.save(false);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept top bar may sit over the list", 2098, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
        Settings.KEEP_TOP_BAR.save(false);
        Settings.HIDE_REELS_TAB_BAR.save(true);
        assertEquals("the hidden Reels tab bar is its own case (#566)", 2098, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
        Settings.HIDE_REELS_TAB_BAR.save(false);

        onTabOf(new WatchTab(), new WatchTab(), new FeedTab(), new NotificationsTab());
        assertEquals("a list laid out says how tall it is", 2300, TabBarScrollAway.rowFor(2098, -1, 2300, 2400));
        onTabOf(new FeedTab(), new WatchTab(), new FeedTab(), new NotificationsTab());
        assertEquals("the next start, the list kept wins", 2300, TabBarScrollAway.rowFor(2098, -1, 0, 2400));
    }

    @Test
    public void aReelsRowFillsTheWholeListUnderATabBarAlongTheBottom() throws Exception {
        // #466 on 588 (S22, 2026-11-19): tabs at the bottom with See-through bars, Rounded tab bar
        // and the status bar hidden run the Reels list the whole screen down under the bar. Rows
        // that stopped at the bar's top (#503) left the reel's video ending there over black, so
        // it never ran under the bar and the gesture bar. A row fills the list again, and
        // ReelDetailsLift holds the reel's name, caption and buttons above the bar.
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout window = new FrameLayout(activity);
        View list = new View(activity);
        place(window, list, 0, 2400);
        TabBarContainerLayout bar = new TabBarContainerLayout(activity);
        place(window, bar, 2190, 2400);
        activity.setContentView(window);
        layOut(activity);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.HIDE_STATUS_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        ShimmerTitleTest.appVisible(list, true);
        assertTrue("the list is in the window", list.isAttachedToWindow());
        assertEquals("and the window shows", View.VISIBLE, list.getWindowVisibility());
        assertEquals(2400, list.getHeight());
        assertEquals("the list's whole height, the part under the bar too", 2400, TabBarScrollAway.reelsListHeight());
        assertEquals("the row fills the list", 2400, TabBarScrollAway.rowFor(2062, -1, TabBarScrollAway.reelsListHeight()));
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("and rows made ahead on Home take the same", 2400, TabBarScrollAway.rowFor(2062, -1, 0));
        list.setPadding(0, 30, 0, 50);
        assertEquals("inside the list's padding", 2320, TabBarScrollAway.reelsListHeight());
    }

    @Test
    public void reelsOpenedFromAPostOverHomeKeepFacebooksRows() throws Exception {
        // #505 (OnePlus 13, 0.25.0): tabs at the bottom, See-through bars and Rounded tab bar run the
        // Reels tab's list the whole 3168 window down under the bar, so its rows of 2958 grew to
        // 3168. A reel tapped in a post opened Facebook's scroller inside the main screen over Home,
        // a list of 2958, and the height kept from the Reels tab made each of its rows 3168 too: the
        // reel slid down over the seek bar, and the bar stayed on the reel before.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        FrameLayout window = new FrameLayout(screen);
        FrameLayout reelsPage = new FrameLayout(screen);
        place(window, reelsPage, 0, 3168);
        View reelsTab = new View(screen);
        reelsTab.setId(0x7f0a2358);
        place(reelsPage, reelsTab, 0, 3168);
        View scroller = new View(screen);
        scroller.setId(0x7f0a2358);
        scroller.setVisibility(View.GONE);
        place(window, scroller, 0, 2958);
        screen.setContentView(window);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new FeedTab(), new WatchTab()), null);
        layOut(screen);
        ShimmerTitleTest.appVisible(reelsTab, true);
        TabBarScrollAway.reelsList = new WeakReference<>(reelsTab);
        assertEquals("the Reels tab's list", 3168, TabBarScrollAway.reelsListHeight());
        assertEquals("its rows fill it", 3168, TabBarScrollAway.rowFor(2958, -1, TabBarScrollAway.reelsListHeight(), 3168));

        screen.currentTab = new FeedTab();
        reelsPage.setVisibility(View.GONE);
        layOut(screen);
        assertEquals("rows made ahead on Home for the Reels tab", 3168, TabBarScrollAway.rowFor(2958, -1, 0, 3168));

        scroller.setVisibility(View.VISIBLE);
        layOut(screen);
        TabBarScrollAway.reelsList = new WeakReference<>(scroller);
        assertEquals("the scroller's list", 2958, TabBarScrollAway.reelsListHeight());
        assertEquals("the scroller's rows fit its list", 2958,
                TabBarScrollAway.rowFor(2958, -1, TabBarScrollAway.reelsListHeight(), 3168));
        assertEquals("made before its list is read too", 2958, TabBarScrollAway.rowFor(2958, -1, 0, 3168));

        TabBarScrollAway.reelsList = new WeakReference<>(reelsTab);
        TabBarScrollAway.listIdForTests = 0x7f0a2358;
        assertEquals("found by its id while the Reels tab's list is the one held", 2958,
                TabBarScrollAway.rowFor(2958, -1, 0, 3168));

        scroller.setVisibility(View.GONE);
        layOut(screen);
        assertEquals("the scroller closed, rows made ahead for the Reels tab fill it again", 3168,
                TabBarScrollAway.rowFor(2958, -1, 0, 3168));
    }

    @Test
    public void aListSeenWithRoundedTabBarStaysBehindOnceItsOff() {
        // #551 (S26 Ultra, and Matt's account on the emulator, 2026-11-24): Facebook's own tab bar
        // at the bottom, every bar switch off. Rounded tab bar had run the Reels list down under the
        // bar once, and the height seen then stayed the setup's, so each start grew Facebook's rows
        // of 2062 to 2272 in a 2062 list, and the reel's name, caption and buttons sat behind the bar.
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        Settings.ROUNDED_TAB_BAR.save(true);
        assertEquals("seen with the rounded bar", 2272, TabBarScrollAway.rowFor(2062, -1, 2272));
        assertEquals("made ahead with it still on", 2272, TabBarScrollAway.rowFor(2062, -1, 0));
        Settings.ROUNDED_TAB_BAR.save(false);
        TabBarScrollAway.forgetBuilt();
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the next start without it, made ahead on Home", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab, the list as tall as the row", 2062, TabBarScrollAway.rowFor(2062, -1, 2062));
        Settings.ROUNDED_TAB_BAR.save(true);
        assertEquals("turned back on, the height seen with it comes back", 2272, TabBarScrollAway.rowFor(2062, -1, 0));
    }

    @Test
    public void aListSeenWithTheReelsTabBarHiddenStaysBehindOnceItShows() {
        // #551: Hide the tab bar on the Reels tab runs the list down to the screen's bottom as well.
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        Settings.HIDE_REELS_TAB_BAR.save(true);
        assertEquals("seen with the bar hidden", 2337, TabBarScrollAway.rowFor(2062, -1, 2337));
        Settings.HIDE_REELS_TAB_BAR.save(false);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("the bar showing again, made ahead on Home", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
    }

    @Test
    public void aReelsRowMadeBeforeItsListShowsWithTheReelsTabBarHiddenRunsToTheGestureBar() {
        // #566 (Matt's account on the emulator, 2026-11-24): the first start after Hide the tab bar
        // on the Reels tab went on, with no list height kept for that setup yet. Facebook made its
        // rows of 2062 for a list the hidden bar ran 147 taller (the 210 bar less the 63 gesture
        // bar the page keeps), so the next reel showed in a black band under the first.
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 63)).build();
        View bar = new View(RuntimeEnvironment.getApplication());
        bar.layout(0, 2190, 1080, 2400);
        ReelsTabBarHidden.barLaidOut(bar);
        Settings.HIDE_REELS_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab before its list is laid out", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        assertEquals("a list laid out no taller than the row says so", 2062, TabBarScrollAway.rowFor(2062, -1, 2062));
        bar.setVisibility(View.GONE);
        assertEquals("the bar gone on the Reels tab", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        Settings.HIDE_REELS_TAB_BAR.save(false);
        assertEquals("the switch off", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
        Settings.HIDE_REELS_TAB_BAR.save(true);
        Settings.TOP_TAB_BAR.save(true);
        assertEquals("tabs at the top", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
    }

    @Test
    public void aReelsRowMadeAsFacebookStartsGetsTheRoomItsTabBarTookAtAnEarlierStart() {
        // #566 again (emulator, 2026-11-24): Facebook makes the first Reels rows as it starts, before
        // its tab bar is laid out in that process, so a bar read then gave no room at all.
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 63)).build();
        View bar = new View(RuntimeEnvironment.getApplication());
        bar.layout(0, 2190, 1080, 2400);
        // An earlier start, with the switch still off.
        ReelsTabBarHidden.barLaidOut(bar);
        ReelsTabBarHidden.forgetWindow();
        Settings.HIDE_REELS_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead as Facebook starts", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab before any bar is laid out", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        assertEquals("a list laid out says how tall it is", 2209, TabBarScrollAway.rowFor(2062, -1, 2209));
        Settings.HIDE_REELS_TAB_BAR.save(false);
        assertEquals("the switch off", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
    }

    @Test
    public void aReelsRowMadeWhileTheTabBarIsLaidOutShortGetsTheRoomItTakesOnceItsDone() {
        // #566 on the emulator once more (2026-11-24): with the room kept from an earlier start, the
        // rows made ahead still came out 2062 with a 146 band under them, because the bar was read
        // as it stood that moment. A bar no taller than the gesture bar frees nothing, so the room
        // it takes once it's done has to stand in.
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 63)).build();
        View bar = new View(RuntimeEnvironment.getApplication());
        bar.layout(0, 2190, 1080, 2400);
        ReelsTabBarHidden.barLaidOut(bar);
        ReelsTabBarHidden.forgetWindow();
        Settings.HIDE_REELS_TAB_BAR.save(true);
        View starting = new View(RuntimeEnvironment.getApplication());
        starting.layout(0, 2337, 1080, 2400);
        ReelsTabBarHidden.barLaidOut(starting);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead with the bar half laid out", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
        assertEquals("the room kept stays", 147, TabBarScrollAway.Stored.BAR_ROOM.get().intValue());
        ReelsTabBarHidden.barLaidOut(bar);
        assertEquals("made ahead once the bar is done", 2209, TabBarScrollAway.rowFor(2062, -1, 0));
    }

    @Test
    public void aReelsRowMadeAheadUnderTheBarsWithTheReelsTabBarHiddenRunsDownToTheNavigationBar() {
        // #566 on the S22 (588, 2026-11-24): the first start after Hide the tab bar on the Reels tab
        // went on. The list kept from the start before was the one with the bar, so the rows made
        // ahead stayed 2041 in a 2274 list (the 2316 window less its 42 navigation bar), and the
        // first reels showed a black band at the bottom. The next start, with that list kept, was fine.
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 42)).build();
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("a start with the bar, its list seen", 2316, TabBarScrollAway.rowFor(2041, -1, 2316, 2316));

        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.topBarsTakenBack();
        Settings.HIDE_REELS_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home", 2274, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        assertEquals("with the window unknown", 2041, TabBarScrollAway.rowFor(2041, -1, 0, 0));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept top bar leaves the row to the lists seen", 2041, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.KEEP_TOP_BAR.save(false);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab before its list is laid out", 2274, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        assertEquals("its list laid out says how tall it is", 2274, TabBarScrollAway.rowFor(2041, -1, 2274, 2316));
        Settings.HIDE_REELS_TAB_BAR.save(false);
        assertEquals("the switch off, a list laid out", 2316, TabBarScrollAway.rowFor(2041, -1, 2316, 2316));
    }

    @Test
    public void aReelsRowMadeAheadWithTheReelsTabBarHiddenStartsUnderTheStatusBarWherePagesDontStretch() {
        // #646 on the S22 (2026-12-03): Hide the tab bar on the Reels tab with See-through bars and
        // Rounded tab bar off. The Reels list starts under the 75 px status bar there, so rows made
        // ahead the 2316 window less its 42 px navigation bar ran 75 px past the list's 2199.
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 42))
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 75, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), true).build();
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(false);
        Settings.TOP_TAB_BAR.save(true);
        Settings.HIDE_REELS_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home ran past the list", 2199, TabBarScrollAway.rowFor(2041, -1, 0, 2316));

        Settings.TRANSLUCENT_BARS.save(true);
        assertEquals("see-through pages run up the whole window", 2274, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.ROUNDED_TAB_BAR.save(true);
        assertEquals("Rounded tab bar's pages run up the whole window", 2274, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
        Settings.ROUNDED_TAB_BAR.save(false);

        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 42))
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, 75, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), false).build();
        assertEquals("a hidden status bar leaves the page the whole window", 2274, TabBarScrollAway.rowFor(2041, -1, 0, 2316));
    }

    @Test
    public void aKeptBarsPagerKeepsOnlyTheNavigationBarWhileTheReelsTabBarIsHidden() {
        // #646 on the S22 (2026-12-03): with the tab bar kept on screen and See-through bars off,
        // Facebook pads the tab pager by the bar's height for every tab. Hide the tab bar on the
        // Reels tab took the bar away and left that padding, a black band over the bottom 158 px
        // of the Reels page (list [75,2116] in a 2316 window over a 42 px navigation bar).
        assertEquals("the hidden bar's padding stayed", 42, TabBarScrollAway.keptPadding(158, 158, -1, 2316, 2316, 42, true));
        assertEquals("the bar back, its padding back", 200, TabBarScrollAway.keptPadding(42, 158, 42, 2316, 2316, 42, false));
        assertEquals("hidden again from the kept padding", 42, TabBarScrollAway.keptPadding(200, 158, 200, 2316, 2316, 42, true));
        assertEquals("a window that stops above the navigation bar", 0, TabBarScrollAway.keptPadding(158, 158, -1, 2274, 2316, 42, true));
        assertEquals("a padding Facebook set since stays", -1, TabBarScrollAway.keptPadding(0, 158, 42, 2316, 2316, 42, true));

        // In a window, so the pager's posted padding runs; it reaches the window's bottom, so the
        // whole 42 px navigation bar is under it.
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ReelsTabBarHidden.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 42)).build();
        Settings.KEEP_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(false);
        Settings.HIDE_REELS_TAB_BAR.save(true);
        FrameLayout root = new FrameLayout(activity);
        FrameLayout pager = new FrameLayout(activity);
        root.addView(pager, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        View bar = new View(activity);
        root.addView(bar, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 200, Gravity.BOTTOM));
        TabBarScrollAway.padsPager(pager, 0, 0, 0, 158);
        activity.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        int[] at = new int[2];
        pager.getLocationInWindow(at);
        assertEquals("the pager stops short of the window's bottom", root.getRootView().getHeight(), at[1] + pager.getHeight());
        assertEquals("Home's pages lost the bar's room", 200, pager.getPaddingBottom());

        ReelsTabBarHidden.tabShown(bar, new WatchTab());
        assertEquals(View.GONE, bar.getVisibility());
        assertEquals("the Reels page kept the hidden bar's room", 42, pager.getPaddingBottom());
        pager.requestLayout();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("a layout on the Reels tab put the bar's room back", 42, pager.getPaddingBottom());

        ReelsTabBarHidden.tabShown(bar, new FeedTab());
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertEquals("Home's pages didn't get the bar's room back", 200, pager.getPaddingBottom());
        String line = statusLine();
        assertTrue(line, line.contains(ReelsTabBarHidden.UNPADDED + " 1"));

        Settings.HIDE_REELS_TAB_BAR.save(false);
        ReelsTabBarHidden.tabShown(bar, new WatchTab());
        pager.requestLayout();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the switch off, the Reels page lost the bar's room", 200, pager.getPaddingBottom());
    }

    @Test
    public void aListHeightKeptBeforeTheSetupCountedTheReelsBarSwitchesIsSeenAgain() {
        // #551: phones updating keep the height and setup saved before, numbered without the two
        // switches. With every bar switch off that number was 0, the same as now, so the 2272
        // seen under Rounded tab bar would still have grown the rows.
        TabBarScrollAway.Stored.ROW_MADE.save(2062);
        TabBarScrollAway.Stored.LIST_HEIGHT.save(2272);
        TabBarScrollAway.Stored.ROW_SETUP.save(0);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("made ahead on Home", 2062, TabBarScrollAway.rowFor(2062, -1, 0));
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on the Reels tab", 2062, TabBarScrollAway.rowFor(2062, -1, 2062));
    }

    @Test
    public void aReelsRowWorkedOutForTheScreenHeldTheOtherWayFitsTheTurnedList() {
        // #531 on a 3:2 tablet (S22 set to 1600x2400 with Facebook let turn, 588, 2026-11-22):
        // Facebook keeps the row height it worked out when the screen turns, so a row worked out
        // upright ran past the bottom of the screen on its side, and one worked out on its side
        // stopped short upright with the next reel below it.
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("on its side, a row worked out upright is taller than the window", 1600,
                TabBarScrollAway.rowFor(2198, -1, 1600, 1600));
        assertEquals("upright, a row worked out on its side is short of the list", 2400,
                TabBarScrollAway.rowFor(1398, -1, 2400, 2400));
        assertEquals("a list shorter than a row that fits the window is still passed over", 2400,
                TabBarScrollAway.rowFor(1398, -1, 1200, 2400));
        assertEquals("with the window unknown nothing is taken for a turn", 2500,
                TabBarScrollAway.rowFor(2500, -1, 1300, 0));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 2198, TabBarScrollAway.reelRow(2198, null));
    }

    @Test
    public void theRowHeightsSeenAreKeptForEachWayUp() {
        // #531: a tablet started on its side after a start upright made its rows ahead with the
        // upright heights, which didn't match, so the reels came out short.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("upright, seen once", 2400, TabBarScrollAway.rowFor(2198, -1, 2400));
        RuntimeEnvironment.setQualifiers("+land");
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertTrue("the main screen is on its side", TabBarScrollAway.wide());
        assertEquals("on its side, seen once", 1600, TabBarScrollAway.rowFor(1398, -1, 1600));
        assertEquals("made ahead on its side", 1600, TabBarScrollAway.rowFor(1398, -1, 0));
        RuntimeEnvironment.setQualifiers("+port");
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertFalse(TabBarScrollAway.wide());
        assertEquals("made ahead upright, the upright heights still there", 2400,
                TabBarScrollAway.rowFor(2198, -1, 0));
    }

    @Test
    public void reelsRowsKeepTheirUprightHeightThroughAFullScreenVideo() {
        // #621 on the S22 (588, 1080x2316, 2026-11-28): a reel's video opened full screen holds
        // the main screen on its side. Facebook made the Reels rows again for the 1080 list, and a
        // row worked out upright, taller than that window, was fitted to it as on a turned tablet
        // (#531). Back upright Facebook kept the 1080 rows, so the reel sat at the top with the
        // next one in the lower half until a swipe.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("upright, the list's height", 2316, TabBarScrollAway.rowFor(2041, -1, 2316, 2316));
        RuntimeEnvironment.setQualifiers("+land");
        screen.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        assertTrue("held on its side", TabBarScrollAway.wide());
        assertEquals("Facebook's upright row while the video is full screen", 2316,
                TabBarScrollAway.rowFor(2316, -1, 1080, 1080));
        assertEquals("its own upright row too", 2316, TabBarScrollAway.rowFor(2041, -1, 1080, 1080));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_KEPT + " 2"));
        RuntimeEnvironment.setQualifiers("+port");
        screen.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        assertFalse(TabBarScrollAway.wide());
        assertEquals("upright again, the page's height", 2316, TabBarScrollAway.rowFor(2041, -1, 2316, 2316));
    }

    @Test
    public void aTurnWithNoUprightRowSeenStillFitsTheTurnedList() {
        // #621: with no upright row made yet in this process there's nothing to keep, so a row made
        // while a full-screen video holds the screen on its side fits the list as before (#531).
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        RuntimeEnvironment.setQualifiers("+land");
        screen.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        assertEquals(1080, TabBarScrollAway.rowFor(2316, -1, 1080, 1080));
        RuntimeEnvironment.setQualifiers("+port");
    }

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1200dp")
    public void aTabletRebindsOnlyWhenTheReelHeightActuallyChanges() {
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertTrue(TabBarScrollAway.refreshReels(1540, 2289));
        assertTrue(TabBarScrollAway.refreshReels(2289, 1540));
        assertFalse(TabBarScrollAway.refreshReels(1540, 1540));
        assertFalse(TabBarScrollAway.refreshReels(0, 1540));
        assertFalse(TabBarScrollAway.refreshReels(2289, -1));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(TabBarScrollAway.refreshReels(1540, 2289));
    }

    @Test
    public void aPhoneDoesNotRebindReelsAsItsBarsMove() {
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertFalse(TabBarScrollAway.refreshReels(2075, 2199));
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    public void aPhoneRebindsWindowSizedRowsAfterPictureInPictureExpands() throws Exception {
        // #750, #758: Next reel in the window fetches new reels at the PiP window's height (436 portrait,
        // 278 square on the S22). Keep Facebook's height during PiP (#495), then rebind those rows when
        // the window expands back to full screen without disturbing normal phone bar moves.
        WindowedMainTab windowed = Robolectric.buildActivity(WindowedMainTab.class).setup().get();
        View list = new View(windowed);
        windowed.setContentView(list);
        windowed.currentTab = new WatchTab();
        screen = windowed;
        TabBarScrollAway.mainScreenCreated(windowed);
        StartTabRouteForTests.tabBar(windowed,
                StartTabRouteForTests.tabs(new FeedTab(), new WatchTab(), new NotificationsTab()), null);
        layOut(windowed);
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);

        windowed.inWindow = true;
        assertEquals("portrait row stays Facebook's in PiP", 436, TabBarScrollAway.rowFor(436, -1, 2241));
        assertEquals("square row stays Facebook's in PiP", 278, TabBarScrollAway.rowFor(278, -1, 2241));
        assertFalse("no rebind while still in PiP", TabBarScrollAway.refreshReels(436, 2241));
        assertFalse("no rebind between PiP shapes", TabBarScrollAway.refreshReels(278, 436));

        Object section = new Object();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        java.util.List<Integer> heights = new java.util.ArrayList<>();
        try {
            TabBarScrollAway.resizeRequest = (scope, key, height) -> {
                heights.add(height);
                return true;
            };
            TabBarScrollAway.bindReelSection(section, 436);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue("no resize requested while in PiP", heights.isEmpty());

            windowed.inWindow = false;
            assertTrue("portrait PiP row rebinds on expand", TabBarScrollAway.refreshReels(436, 2241));
            assertTrue("square PiP row rebinds on expand", TabBarScrollAway.refreshReels(278, 2241));
            assertFalse("normal phone bar move still does not rebind", TabBarScrollAway.refreshReels(2075, 2199));

            int full = list.getHeight();
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("expanding PiP requests full list height", Arrays.asList(full), heights);

            // Once rebound to full height, later bar shifts do not trigger another rebind.
            TabBarScrollAway.bindReelSection(section, full);
            heights.clear();
            list.setPadding(0, 40, 0, 0);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue("full-screen bar move requests nothing", heights.isEmpty());

            // A window pinched to many sizes: the last one's rows rebind like the first one's.
            windowed.inWindow = true;
            for (int height = 300; height < 340; height++) TabBarScrollAway.rowFor(height, -1, 2241);
            windowed.inWindow = false;
            assertTrue("a row from the fortieth window size rebinds", TabBarScrollAway.refreshReels(339, 2241));

            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertFalse("paused does not rebind", TabBarScrollAway.refreshReels(436, 2241));
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw360dp-land")
    public void aWidePhoneLeavesWindowSizedRowsAlone() {
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(60, true, 30);
        assertEquals(1600, TabBarScrollAway.rowFor(1600, -1, 0, 1600));
    }

    @Test
    @Config(sdk = 34, qualifiers = "sw800dp-land")
    public void aHiddenStatusBarDoesNotShrinkTheWideRow() {
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(60, false, 30);
        assertEquals(1600, TabBarScrollAway.rowFor(1600, -1, 0, 1600));
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw800dp-land")
    public void theMeasuredTabletRowBeatsAnEstimateAfterTheFirstLoad() {
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(60, true, 30);
        assertEquals(1600, TabBarScrollAway.rowFor(1570, -1, 1600, 1600));
        assertEquals(1600, TabBarScrollAway.rowFor(1570, -1, 0, 1600));
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw800dp-w800dp-h1200dp")
    public void aNewBindingAfterLayoutStillRequestsTheUsableHeight() throws Exception {
        checkResizeAfterLayout(true, false);
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw800dp-w800dp-h1200dp")
    public void aPaddingChangeAndARejectedRequestBothGetAResize() throws Exception {
        checkResizeAfterLayout(false, true);
    }

    private void checkResizeAfterLayout(boolean rebind, boolean rejectFirst) throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View list = new View(screen);
        screen.setContentView(list);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        layOut(screen);
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        int initial = list.getHeight();
        Object section = new Object();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        java.util.List<Integer> heights = new java.util.ArrayList<>();
        try {
            TabBarScrollAway.resizeRequest = (scope, key, height) -> {
                assertTrue(scope == section);
                heights.add(height);
                return !rejectFirst || heights.size() > 1;
            };
            TabBarScrollAway.bindReelSection(section, initial);
            if (rebind) list.layout(0, 111, 1600, 2400);
            else list.setPadding(0, 60, 0, 0);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            if (rebind) TabBarScrollAway.bindReelSection(section, initial);
            shadowOf(Looper.getMainLooper()).idle();
            int expected = rebind ? 2289 : initial - 60;
            assertEquals(Arrays.asList(expected), heights);
            if (rejectFirst) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16));
                list.getViewTreeObserver().dispatchOnGlobalLayout();
                shadowOf(Looper.getMainLooper()).idle();
                assertEquals("the pending retry already owns this height", Arrays.asList(expected), heights);
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
            assertEquals(rejectFirst ? Arrays.asList(expected, expected) : Arrays.asList(expected), heights);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(rejectFirst ? Arrays.asList(expected, expected) : Arrays.asList(expected), heights);
            if (rejectFirst) {
                heights.clear();
                for (int padding : new int[]{80, 60, 80}) {
                    list.setPadding(0, padding, 0, 0);
                    list.getViewTreeObserver().dispatchOnGlobalLayout();
                    shadowOf(Looper.getMainLooper()).idle();
                }
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
                assertEquals("a stale retry cannot repeat an accepted request",
                        Arrays.asList(initial - 80, initial - 60, initial - 80), heights);

                heights.clear();
                TabBarScrollAway.resizeRequest = (scope, key, size) -> {
                    heights.add(size);
                    return heights.size() > 2;
                };
                list.setPadding(0, 70, 0, 0);
                list.getViewTreeObserver().dispatchOnGlobalLayout();
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
                assertEquals("one automatic retry", 2, heights.size());
                list.getViewTreeObserver().dispatchOnGlobalLayout();
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
                assertEquals("let a later layout recover the rejected height", 3, heights.size());

                heights.clear();
                list.setPadding(0, 64, 0, 0);
                list.getViewTreeObserver().dispatchOnGlobalLayout();
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(48));
                assertEquals(2, heights.size());
                list.getViewTreeObserver().dispatchOnGlobalLayout();
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
                assertEquals("the first layout after the retry must see a free slot", 3, heights.size());
            }
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw800dp-w800dp-h1200dp")
    public void aTurnSchedulesAResizeForTheCurrentReelWithoutAnotherSwipe() throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View list = new View(screen);
        screen.setContentView(list);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        layOut(screen);
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        BaseSettings.DEBUG.save(true);
        list.layout(0, 60, 2289, 1600);
        Object section = new Object();
        java.lang.reflect.Field send = TabBarScrollAway.class.getDeclaredField("resizeRequest");
        Object previous = send.get(null);
        java.util.List<Integer> heights = new java.util.ArrayList<>();
        try {
            send.set(null, (TabBarScrollAway.ResizeRequest) (scope, key, height) -> {
                assertTrue(scope == section);
                heights.add(height);
                return true;
            });
            TabBarScrollAway.class.getMethod("bindReelSection", Object.class, int.class).invoke(null, section, 1540);
            shadowOf(Looper.getMainLooper()).idle();
            list.layout(0, 111, 1600, 2400);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80));
            assertEquals(Arrays.asList(2289), heights);
            list.layout(0, 100, 1600, 2389);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80));
            assertEquals(Arrays.asList(2289), heights);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            list.layout(0, 60, 2289, 1600);
            list.getViewTreeObserver().dispatchOnGlobalLayout();
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80));
            assertEquals(Arrays.asList(2289), heights);
        } finally {
            send.set(null, previous);
        }
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw800dp")
    public void aTabletOpenedSidewaysKeepsTheFirstReelBelowTheStatusBar() {
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.ROUNDED_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        RuntimeEnvironment.setQualifiers("+land");
        try {
            onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
            TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(60, true, 30);
            assertEquals(1540, TabBarScrollAway.rowFor(2147, -1, 0, 1600));
            assertEquals(1540, TabBarScrollAway.rowFor(1600, -1, 0, 1600));
            assertEquals(1540, TabBarScrollAway.rowFor(1570, -1, 0, 1600));
            assertEquals(1540, TabBarScrollAway.rowFor(1600, -1, 1540, 1600));
            assertEquals(1540, TabBarScrollAway.rowFor(2147, -1, 1540, 1600));
            TabBarScrollAway.listInsetsForTests = statusAndNavigationBars(60, false, 30);
            assertEquals(1600, TabBarScrollAway.rowFor(2147, -1, 0, 1600));
        } finally {
            RuntimeEnvironment.setQualifiers("+port");
        }
    }

    @Test
    public void aRowMadeAheadOnATabletOnItsSideBeforeItsListIsLaidOutFitsTheWindow() {
        // #680 on a Xiaomi Pad 8 held on its side: Facebook made the first Reels rows with the height
        // worked out upright before the list was laid out, and they ran far past the screen's bottom.
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        RuntimeEnvironment.setQualifiers("+land");
        try {
            onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
            assertTrue("held on its side", TabBarScrollAway.wide());
            assertEquals("no list seen on its side yet: the window", 1600, TabBarScrollAway.rowFor(2198, -1, 0, 1600));
            TabBarScrollAway.Stored.WIDE_LIST_HEIGHT.save(1480);
            TabBarScrollAway.Stored.WIDE_ROW_SETUP.save(TabBarScrollAway.barSetup());
            assertEquals("the list seen on its side under these switches", 1480, TabBarScrollAway.rowFor(2198, -1, 0, 1600));
            assertEquals("a laid out list still wins", 1450, TabBarScrollAway.rowFor(2198, -1, 1450, 1600));
            String line = statusLine();
            assertTrue(line, line != null && line.contains(TabBarScrollAway.REEL_ROW_TURNED + " 3"));
        } finally {
            RuntimeEnvironment.setQualifiers("+port");
        }
    }

    @Test
    public void aPhoneUprightKeepsARowTallerThanTheWindowBeforeItsListIsLaidOut() {
        // Phones stay as they were (#680 fits only a screen on its side): upright, with no list laid
        // out and nothing kept, a row taller than the window is Facebook's.
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertFalse(TabBarScrollAway.wide());
        assertEquals(2400, TabBarScrollAway.rowFor(2400, -1, 0, 2316));
        String line = statusLine();
        assertTrue(line, line == null || !line.contains(TabBarScrollAway.REEL_ROW_TURNED));
    }

    @Test
    public void aPhoneTurnedForAFullScreenVideoKeepsFacebooksRowBeforeItsListIsLaidOut() {
        // #621's full-screen turn on the S22 (1080x2316) with no upright row made yet and no list laid
        // out: the row stays Facebook's upright one, which still fits once the phone is upright again.
        Settings.BOTTOM_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        RuntimeEnvironment.setQualifiers("+land");
        try {
            screen.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            assertTrue(TabBarScrollAway.turnedForFullScreen());
            assertEquals(2316, TabBarScrollAway.rowFor(2316, -1, 0, 1080));
        } finally {
            RuntimeEnvironment.setQualifiers("+port");
        }
    }

    /** A main screen that says whether it shows in a picture in picture window. */
    public static class WindowedMainTab extends FbMainTabActivity {
        boolean inWindow;

        @Override
        public boolean isInPictureInPictureMode() {
            return inWindow;
        }
    }

    @Test
    public void aReelsRowInAPictureInPictureWindowKeepsFacebooksHeight() {
        // #495 on 588 (emulator 1080x2400, 2026-11-18): after unlocking with a reel in the window,
        // Facebook made the Reels rows again for the 451 px window while the list still read its
        // full 2062, and a row grown to that ran the reel mostly outside the window, so Facebook
        // let its video go and the sound stopped.
        Settings.BOTTOM_TAB_BAR.save(true);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.HIDE_STATUS_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        WindowedMainTab windowed = Robolectric.buildActivity(WindowedMainTab.class).get();
        windowed.currentTab = new WatchTab();
        screen = windowed;
        TabBarScrollAway.mainScreenCreated(windowed);
        StartTabRouteForTests.tabBar(windowed,
                StartTabRouteForTests.tabs(new FeedTab(), new WatchTab(), new NotificationsTab()), null);
        assertEquals("full screen, the row fills the list", 2062, TabBarScrollAway.rowFor(1900, -1, 2062));
        windowed.inWindow = true;
        assertEquals("in the window the row stays Facebook's", 451, TabBarScrollAway.rowFor(451, -1, 2062));
        windowed.inWindow = false;
        assertEquals("full screen again, the row seen before the window is still the one kept", 2062,
                TabBarScrollAway.rowFor(1900, -1, 0));
    }

    @Test
    public void aReelsRowForAScreenOverTheMainOneKeepsFacebooksHeight() {
        // On 588 (S22, 2026-11-19, tabs at the top): a saved video opened from the Reels tab's
        // library plays in a screen of its own over the main one, which still shows the Reels tab
        // behind it. That screen's rows of 2105 got the 126 the Reels tab drops under the top bars,
        // so the bottom of the reel's overlay, Clear mode's way out included, ran under the
        // comment box below the reel.
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new FeedTab(), new WatchTab()), null);
        assertEquals(0, TabBarScrollAway.pagesTop(126));
        assertEquals("on the Reels tab the row gets the dropped padding back", 2231, TabBarScrollAway.rowFor(2105, -1, 0));

        main.pause();
        ActivityController<Activity> viewer = Robolectric.buildActivity(Activity.class).setup();
        assertEquals("a saved video's screen over the main one", 2105, TabBarScrollAway.rowFor(2105, -1, 0));
        assertEquals("nor the list's height seen for the Reels tab", 2105, TabBarScrollAway.rowFor(2105, -1, 2231));

        viewer.pause();
        main.resume();
        viewer.stop().destroy();
        assertEquals("back on the main screen", 2231, TabBarScrollAway.rowFor(2105, -1, 0));
    }

    /**
     * #575 and #715, S22 590: a Page opened from a link covered the main screen, Facebook made the Reels
     * tab's list again behind it, and those rows were taken for the Page's and left at 2041 in a list
     * of 2241. Back on the tab, the reel stopped short of the screen's bottom.
     */
    @Test
    public void theReelsTabsOwnRowMadeBehindAnotherScreenStillFillsTheTab() {
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new FeedTab(), new WatchTab()), null);
        assertEquals(0, TabBarScrollAway.pagesTop(126));
        int shown = TabBarScrollAway.reelRow(2105, null);
        assertEquals("on the Reels tab the row gets the dropped padding back", 2231, shown);

        main.pause();
        ActivityController<Activity> page = Robolectric.buildActivity(Activity.class).setup();
        TabBarScrollAway.reelListFor(new ContextThemeWrapper(new ContextWrapper(screen), 0));
        assertEquals("the tab's own row, made behind a Page", shown, TabBarScrollAway.reelRow(2105, null));
        assertEquals("the screen a list was made for goes with its row", 2105, TabBarScrollAway.reelRow(2105, null));
        TabBarScrollAway.reelListFor(page.get());
        assertEquals("the covering screen's own row", 2105, TabBarScrollAway.reelRow(2105, null));
        TabBarScrollAway.reelListFor(screen);
        TabBarScrollAway.reelListFor(screen.getApplicationContext());
        assertEquals("a list made for no screen", 2105, TabBarScrollAway.reelRow(2105, null));
        TabBarScrollAway.reelListFor(null);
        assertEquals("a list made with no context", 2105, TabBarScrollAway.reelRow(2105, null));
        assertTrue(HookStatus.report().toString().contains(TabBarScrollAway.REEL_ROW_FILLED));
    }

    /**
     * #585, S22 589 with three-button navigation: the Shorts viewer a feed video opens in made its
     * rows 35 px short of its list, so each reel ended at 2146 over buttons from 2181 and the next one
     * showed in the strip. A row there gets the list's height down to the top of the buttons, and
     * gesture navigation, a gap too wide to be that, or no list laid out leaves Facebook's row.
     */
    @Test
    public void aViewersRowReachesThreeButtonNavigation() throws Exception {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        TabBarScrollAway.mainScreenCreated(screen);
        main.pause();
        ActivityController<Activity> viewer = Robolectric.buildActivity(Activity.class).setup();
        FrameLayout root = new FrameLayout(viewer.get());
        View list = new View(viewer.get());
        list.setId(0x7f0a2358);
        TabBarScrollAway.listIdForTests = 0x7f0a2358;
        root.addView(list, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        int buttons = 48;
        TabBarScrollAway.frontInsetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, buttons))
                .setInsets(WindowInsets.Type.tappableElement(), Insets.of(0, 0, 0, buttons))
                .build();
        assertEquals("a row made before its list is in the window changed", 300, TabBarScrollAway.rowFor(300, -1, 0));
        viewer.get().setContentView(root);
        layOut(viewer.get());
        View decor = viewer.get().getWindow().getDecorView();
        int[] at = new int[2];
        list.getLocationInWindow(at);
        int fit = decor.getHeight() - buttons - at[1];
        assertTrue("the list didn't run down to the buttons: " + at[1] + " + " + list.getHeight() + " in " + decor.getHeight(),
                at[1] + list.getHeight() > decor.getHeight() - buttons);

        ShimmerTitleTest.appVisible(list, true);
        assertEquals("the viewer's window doesn't show", View.VISIBLE, list.getWindowVisibility());

        assertEquals("the row stopped short of the buttons", fit, TabBarScrollAway.rowFor(fit - 35, -1, 0));
        assertEquals("a row already the list's height changed", fit, TabBarScrollAway.rowFor(fit, -1, 0));
        assertTrue(HookStatus.report().toString().contains(TabBarScrollAway.REEL_ROW_ABOVE_BUTTONS + " 1"));
        assertEquals("a row much shorter than the list was made something it isn't", 200, TabBarScrollAway.rowFor(200, -1, 0));

        TabBarScrollAway.frontInsetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 16))
                .build();
        assertEquals("gesture navigation's row changed", fit - 35, TabBarScrollAway.rowFor(fit - 35, -1, 0));

        viewer.pause();
        main.resume();
        viewer.stop().destroy();
        TabBarScrollAway.frontInsetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, buttons))
                .setInsets(WindowInsets.Type.tappableElement(), Insets.of(0, 0, 0, buttons))
                .build();
        assertEquals("the main screen's row went by the viewer's list", fit - 35, TabBarScrollAway.rowFor(fit - 35, -1, 0));
    }

    /** A view with the Reels list's id as all of [screen]'s content. */
    private static View viewerList(Activity screen) throws Exception {
        View list = new View(screen);
        list.setId(0x7f0a2358);
        TabBarScrollAway.listIdForTests = 0x7f0a2358;
        FrameLayout root = new FrameLayout(screen);
        root.addView(list);
        screen.setContentView(root);
        layOut(screen);
        ShimmerTitleTest.appVisible(list, true);
        return list;
    }

    /** Lays [screen]'s window and its [list] out as a turn leaves them. */
    private static void turnTo(Activity screen, View list, int width, int height, int listHeight) {
        screen.getWindow().getDecorView().layout(0, 0, width, height);
        list.layout(0, 0, width, listHeight);
        list.getViewTreeObserver().dispatchOnGlobalLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(80));
    }

    /**
     * #531, a Xiaomi Pad 8 at 3200x2136: reels opened from the feed's Reels row play in a screen of
     * their own with a comment box under them. Turned on its side, each row kept the height it had
     * upright, about 1060 px past the window's bottom.
     */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w1600dp-h960dp-land-mdpi")
    public void aViewersRowOnATabletOnItsSideLosesWhatTheWindowLost() throws Exception {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        TabBarScrollAway.mainScreenCreated(screen);
        main.pause();
        Activity viewer = Robolectric.buildActivity(Activity.class).setup().get();
        layOut(viewer);
        View decor = viewer.getWindow().getDecorView();
        assertEquals("the tablet isn't on its side", Arrays.asList(1600, 960), Arrays.asList(decor.getWidth(), decor.getHeight()));
        assertEquals("before the list is laid out", 885, TabBarScrollAway.reelRow(1525, null));
        assertTrue(HookStatus.report().toString().contains(TabBarScrollAway.REEL_ROW_TURNED + " 1"));

        View list = viewerList(viewer);
        list.layout(0, 0, 1600, 885);
        assertEquals("the page above the comment box", 885, TabBarScrollAway.reelRow(1525, null));
        list.layout(0, 0, 1600, 870);
        assertEquals("a list a little shorter shows no more than itself", 870, TabBarScrollAway.reelRow(1525, null));
        list.layout(0, 0, 1600, 400);
        assertEquals("the keyboard doesn't squeeze the reel", 885, TabBarScrollAway.reelRow(1525, null));
        list.layout(0, 0, 1600, 960);
        assertEquals("a list under the comment box doesn't put the reel there", 885, TabBarScrollAway.reelRow(1525, null));
        assertEquals("a row that fits is Facebook's", 885, TabBarScrollAway.reelRow(885, null));

        viewer.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        assertEquals("a full-screen video turned it", 1525, TabBarScrollAway.reelRow(1525, null));
        viewer.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 1525, TabBarScrollAway.reelRow(1525, null));
        PauseForTests.resume();
        decor.layout(0, 0, 960, 1600);
        assertEquals("upright", 1525, TabBarScrollAway.reelRow(1525, null));
        decor.layout(0, 0, 1000, 500);
        assertEquals("beside another app the window isn't the turned screen", 1525, TabBarScrollAway.reelRow(1525, null));
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw411dp-w915dp-h411dp-land-mdpi")
    public void aViewersRowOnAPhoneOnItsSideIsFacebooks() throws Exception {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        TabBarScrollAway.mainScreenCreated(screen);
        main.pause();
        layOut(Robolectric.buildActivity(Activity.class).setup().get());
        assertEquals(840, TabBarScrollAway.reelRow(840, null));
        TabBarScrollAway.fullScreenPlayer = at -> true;
        assertEquals("a phone's rows don't go by the player", 336, TabBarScrollAway.reelRow(336, null));
    }

    /** The reel on screen has its row already, so a turn asks its own section for a new one (#531). */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w960dp-h1600dp-port-mdpi")
    public void aTurnResizesTheReelOnScreenInAViewerAndTheTabKeepsItsSection() throws Exception {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        View tabList = viewerList(screen);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        TabBarScrollAway.reelsList = new WeakReference<>(tabList);
        Settings.BOTTOM_TAB_BAR.save(true);
        Object tabSection = new Object();
        Object viewerSection = new Object();
        Activity[] viewer = {null};
        List<String> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.sectionScreen = section -> section == viewerSection ? new ContextThemeWrapper(viewer[0], 0) : screen;
            TabBarScrollAway.resizeRequest = (section, key, height) -> asked.add((section == viewerSection ? "viewer " : "tab ") + height);
            TabBarScrollAway.bindReelSection(tabSection, tabList.getHeight());
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Collections.emptyList(), asked);

            main.pause();
            ActivityController<Activity> over = Robolectric.buildActivity(Activity.class).setup();
            viewer[0] = over.get();
            View list = viewerList(viewer[0]);
            turnTo(viewer[0], list, 960, 1600, 1525);
            assertEquals(1525, TabBarScrollAway.reelRow(1525, null));
            TabBarScrollAway.bindReelSection(viewerSection, 1525);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("upright", Collections.emptyList(), asked);

            turnTo(viewer[0], list, 1600, 960, 885);
            assertEquals(Collections.singletonList("viewer 885"), asked);
            TabBarScrollAway.bindReelSection(viewerSection, 885);
            turnTo(viewer[0], list, 1600, 960, 885);
            assertEquals("asked again for a row it has", Collections.singletonList("viewer 885"), asked);
            turnTo(viewer[0], list, 960, 1600, 1525);
            assertEquals(Arrays.asList("viewer 885", "viewer 1525"), asked);

            over.pause();
            main.resume();
            over.stop().destroy();
            asked.clear();
            turnTo(screen, tabList, 1600, 960, 900);
            assertEquals("the tab's section, not the closed viewer's", Collections.singletonList("tab 900"), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    /**
     * Facebook 591 opens the reel in its own sideways player as a tablet turns, over the list (#531,
     * S22 as a tablet). Rows fitted to the list under it kept that height once upright again: pages
     * of 1458 in a list of 2147, the next reel's top under each. They keep the height from before.
     */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w960dp-h1600dp-port-mdpi")
    public void facebooksSidewaysPlayerLeavesTheReelsTabsRowsAsTheyWere() throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View list = viewerList(screen);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        boolean[] player = {false};
        TabBarScrollAway.fullScreenPlayer = at -> at == screen && player[0];
        List<Integer> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.resizeRequest = (section, key, height) -> asked.add(height);
            turnTo(screen, list, 960, 1600, 1347);
            assertEquals(1347, TabBarScrollAway.rowFor(1347, -1, 1347, 1600));
            TabBarScrollAway.bindReelSection(new Object(), 1347);

            player[0] = true;
            turnTo(screen, list, 1600, 960, 818);
            assertEquals("sideways", 1347, TabBarScrollAway.rowFor(1600, -1, 818, 960));
            assertEquals("turning back", 1347, TabBarScrollAway.rowFor(960, -1, 818, 960));
            assertEquals("upright, the player still closing", 1347, TabBarScrollAway.rowFor(1600, -1, 1458, 1600));
            assertFalse("the page under the player isn't made again", TabBarScrollAway.refreshReels(1347, 818));
            player[0] = false;
            turnTo(screen, list, 960, 1600, 1347);
            assertEquals("the reel has the row it needs", Collections.emptyList(), asked);

            player[0] = true;
            turnTo(screen, list, 1600, 960, 818);
            player[0] = false;
            turnTo(screen, list, 1600, 960, 818);
            assertEquals("closed while on its side, the list shows", Collections.singletonList(818), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    /**
     * Facebook's sideways player fills a Reels list of its own in the same screen, with the same root
     * (#531, S22 as a tablet, 591). Turned with the comments open, that list's rows came last, and the
     * height for the list on screen went to it once the player was closed: a page of 2147 in a list of
     * 1347, its caption and buttons past the bottom, until the next swipe.
     */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w960dp-h1600dp-port-mdpi")
    public void theListOnScreenGetsItsRowsWhenTheSidewaysPlayersCameLast() throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View list = viewerList(screen);
        View playersList = new View(screen);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        boolean[] player = {false};
        TabBarScrollAway.fullScreenPlayer = at -> at == screen && player[0];
        Object tab = new Object();
        Object players = new Object();
        View[] playerFills = {null};
        TabBarScrollAway.filledList = tree -> tree == tab ? list : tree == players ? playerFills[0] : null;
        List<String> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.resizeRequest = (tree, key, height) ->
                    asked.add((tree == tab ? "tab " : "player ") + key + " " + height);
            turnTo(screen, list, 960, 1600, 1347);
            TabBarScrollAway.bindReelSection(tab, 1347);

            player[0] = true;
            playerFills[0] = playersList;
            turnTo(screen, list, 1600, 960, 818);
            TabBarScrollAway.bindReelSection(players, 1347);
            turnTo(screen, list, 1600, 960, 818);
            assertEquals("the player covers the list", Collections.emptyList(), asked);

            player[0] = false;
            playerFills[0] = null;
            turnTo(screen, list, 1600, 960, 818);
            assertEquals(Collections.singletonList("tab root 818"), asked);
            TabBarScrollAway.bindReelSection(tab, 818);
            TabBarScrollAway.bindReelSection(players, 1347);
            turnTo(screen, list, 1600, 960, 818);
            assertEquals("the list on screen has its rows", Collections.singletonList("tab root 818"), asked);
            turnTo(screen, list, 960, 1600, 1347);
            assertEquals("upright again", Arrays.asList("tab root 818", "tab root 1347"), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    /** Facebook makes a context for each build and can let it go while the list it built still shows (#531). */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w960dp-h1600dp-port-mdpi")
    public void aListStillGetsItsRowsOnceFacebookDropsTheContextItBuiltThemWith() throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View list = viewerList(screen);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        Settings.BOTTOM_TAB_BAR.save(true);
        Object tree = new Object();
        TabBarScrollAway.sectionTree = context -> new Object[]{tree, "root"};
        List<Integer> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.resizeRequest = (section, key, height) -> section == tree && asked.add(height);
            turnTo(screen, list, 960, 1600, 1347);
            Object context = new Object();
            TabBarScrollAway.bindReelSection(context, 1347);
            shadowOf(Looper.getMainLooper()).idle();
            WeakReference<Object> dropped = new WeakReference<>(context);
            context = null;
            for (int i = 0; i < 50 && dropped.get() != null; i++) {
                System.gc();
                Thread.sleep(10);
            }
            assertEquals("something still holds the context", null, dropped.get());
            turnTo(screen, list, 1600, 960, 818);
            assertEquals(Collections.singletonList(818), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w960dp-h1600dp-port-mdpi")
    public void facebooksSidewaysPlayerLeavesAViewersRowsAsTheyWere() throws Exception {
        ActivityController<FbMainTabActivity> main = Robolectric.buildActivity(FbMainTabActivity.class).setup();
        screen = main.get();
        TabBarScrollAway.mainScreenCreated(screen);
        main.pause();
        Activity viewer = Robolectric.buildActivity(Activity.class).setup().get();
        View list = viewerList(viewer);
        boolean[] player = {false};
        TabBarScrollAway.fullScreenPlayer = at -> at == viewer && player[0];
        TabBarScrollAway.sectionScreen = section -> viewer;
        List<Integer> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.resizeRequest = (section, key, height) -> asked.add(height);
            turnTo(viewer, list, 960, 1600, 1525);
            assertEquals(1525, TabBarScrollAway.reelRow(1525, null));
            TabBarScrollAway.bindReelSection(new Object(), 1525);

            player[0] = true;
            turnTo(viewer, list, 1600, 960, 885);
            assertEquals("turning back", 1525, TabBarScrollAway.reelRow(960, null));
            turnTo(viewer, list, 960, 1600, 1525);
            assertEquals("upright, the player still closing", 1525, TabBarScrollAway.reelRow(1600, null));
            player[0] = false;
            turnTo(viewer, list, 960, 1600, 1525);
            assertEquals("the reel has the row it needs", Collections.emptyList(), asked);

            assertEquals("made before the list had its room", 1600, TabBarScrollAway.reelRow(1600, null));
            Object section = new Object();
            TabBarScrollAway.bindReelSection(section, 1600);
            turnTo(viewer, list, 960, 1600, 1525);
            assertEquals("the comment box gets its room", Collections.singletonList(1525), asked);
            TabBarScrollAway.bindReelSection(section, 1525);
            turnTo(viewer, list, 960, 1600, 1100);
            assertEquals("the keyboard doesn't squeeze the reel", Collections.singletonList(1525), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    /** Some phones and tablets open the viewer over the tab in the main screen itself (#505). */
    @Test
    @Config(sdk = 35, qualifiers = "sw960dp-w1600dp-h960dp-land-mdpi")
    public void aViewerInsideTheMainScreenFitsATurnedTabletToo() throws Exception {
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        View scroller = viewerList(screen);
        screen.currentTab = new FeedTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab()), null);
        TabBarScrollAway.reelsTabList = new WeakReference<>(new View(screen));
        TabBarScrollAway.reelsList = new WeakReference<>(scroller);
        scroller.layout(0, 0, 1600, 885);
        assertEquals(885, TabBarScrollAway.rowFor(1525, -1, 885, 960));
        List<Integer> asked = new ArrayList<>();
        TabBarScrollAway.ResizeRequest previous = TabBarScrollAway.resizeRequest;
        try {
            TabBarScrollAway.resizeRequest = (section, key, height) -> asked.add(height);
            TabBarScrollAway.bindReelSection(new Object(), 1525);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Collections.singletonList(885), asked);
        } finally {
            TabBarScrollAway.resizeRequest = previous;
        }
    }

    /**
     * With the tab bar at the top, Facebook 589 runs the main screen's Reels list down behind the
     * navigation bar: 2241 from 75 in the S22's 2316 window with its 42 px gesture bar (2026-12-07),
     * where 588's stopped above it at 2199. Each row was the whole list, so a 9:16 video centered
     * 160 px down showed 34 px of its black band under the 126 px tab bar, and the name, sound line
     * and caption Facebook keeps at the row's bottom sat on the gesture bar, the caption off the
     * screen (a Reddit report). The list counts down to the navigation bar's top there, as on 588.
     */
    @Test
    @Config(qualifiers = "w1080dp-h2316dp-mdpi")
    public void aReelsRowUnderTheTabsAtTheTopEndsAboveTheNavigationBar() throws Exception {
        Settings.TOP_TAB_BAR.save(true);
        screen = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        FrameLayout root = new FrameLayout(screen);
        View list = new View(screen);
        FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT);
        under.topMargin = 75;
        root.addView(list, under);
        screen.setContentView(root);
        screen.currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(screen);
        StartTabRouteForTests.tabBar(screen, StartTabRouteForTests.tabs(new FeedTab(), new WatchTab(), new NotificationsTab()), null);
        layOut(screen);
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        TabBarScrollAway.listInsetsForTests = navigationBar(42);
        View decor = screen.getWindow().getDecorView();
        int[] at = new int[2];
        list.getLocationInWindow(at);
        int whole = list.getHeight();
        assertEquals("the list runs down to the window's bottom", decor.getHeight(), at[1] + whole);
        // Facebook's own row: 2075 in the S22's list of 2241.
        int made = whole - 166;

        assertEquals("counted down to the navigation bar's top", whole - 42, TabBarScrollAway.reelsListHeight());
        assertEquals("the row ends there", whole - 42, TabBarScrollAway.rowFor(made, -1, TabBarScrollAway.reelsListHeight()));

        TabBarScrollAway.listInsetsForTests = navigationBar(126);
        assertEquals("three-button navigation", whole - 126, TabBarScrollAway.reelsListHeight());
        TabBarScrollAway.listInsetsForTests = navigationBar(0);
        assertEquals("the navigation bar hidden", whole, TabBarScrollAway.reelsListHeight());

        TabBarScrollAway.listInsetsForTests = navigationBar(42);
        list.setPadding(0, 0, 0, 42);
        assertEquals("a list padded up off the navigation bar", whole - 42, TabBarScrollAway.reelsListHeight());
        list.setPadding(0, 0, 0, 0);

        Settings.BOTTOM_TAB_BAR.save(true);
        assertEquals("the tabs at the bottom, the whole list", whole, TabBarScrollAway.reelsListHeight());
    }

    private static WindowInsets navigationBar(int bottom) {
        return new WindowInsets.Builder().setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, bottom)).build();
    }

    private static WindowInsets statusAndNavigationBars(int top, boolean statusShows, int bottom) {
        return new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, top, 0, 0))
                .setVisible(WindowInsets.Type.statusBars(), statusShows)
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, bottom))
                .build();
    }

    private static void place(FrameLayout parent, View child, int top, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(1080, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.topMargin = top;
        parent.addView(child, params);
    }

    private static void layOut(Activity activity) {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }

    @Test
    public void aReelsRowMadeAheadKeepsItsHeightWhereReelsWontRunUnderTheBars() {
        Settings.TOP_TAB_BAR.save(true);
        assertEquals("no main screen", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
        onTabOf(new FeedTab(), new FeedTab(), new NotificationsTab());
        assertEquals("no Reels on the bar", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
        onTab(new FeedTab());
        assertEquals("a bar that can't be read", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
        Settings.TOP_TAB_BAR.save(false);
        onTabOf(new FeedTab(), new FeedTab(), new WatchTab());
        assertEquals("Reels further along a bar at the bottom", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
    }

    @Test
    public void aReelsRowGetsBackThePaddingDroppedOverIt() {
        // Reels first with the bar at the bottom: the title bar's padding goes, so the row gets it
        // back, never a tab padding Facebook gives for a bar that isn't at the top.
        Settings.BOTTOM_TAB_BAR.save(true);
        onTabOf(new WatchTab(), new WatchTab(), new FeedTab());
        assertEquals("nothing dropped yet", 2000, TabBarScrollAway.rowFor(2000, 120, 0));
        assertEquals(0, TabBarScrollAway.pagesTop(150));
        assertEquals("the dropped padding goes back on the row", 2150, TabBarScrollAway.rowFor(2000, 120, 0));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept title bar keeps its padding, and the row its height", 2000, TabBarScrollAway.rowFor(2000, 120, 0));
        Settings.KEEP_TOP_BAR.save(false);
        TabBarScrollAway.topBarsLetGo();
        assertEquals("Reels further along a bottom bar keeps Facebook's row", 2000, TabBarScrollAway.rowFor(2000, 120, 0));
    }

    @Test
    public void reelsFirstMadeAheadRunsUnderTheBarsUnlessTheTopBarIsKept() {
        // Reels first, its list made before the first tab shows: Facebook leaves scroll-away on there.
        Settings.TOP_TAB_BAR.save(true);
        onTabOf(new FeedTab(), new WatchTab(), new FeedTab());
        assertEquals(2199, TabBarScrollAway.rowFor(2075, 124, 0));
        Settings.KEEP_TOP_BAR.save(true);
        assertEquals("a kept top bar", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
    }

    @Test
    public void aReelsRowFollowsTheReelsTabNotTheTabShowing() {
        Settings.TOP_TAB_BAR.save(true);
        TabBarScrollAway.topBarsLetGo();
        onTabOf(new NotificationsTab(), new FeedTab(), new WatchTab(), new NotificationsTab());
        assertEquals("another tab off the feed, Reels further along a top bar", 2199, TabBarScrollAway.rowFor(2075, 124, 0));
        Settings.TOP_TAB_BAR.save(false);
        onTabOf(new WatchTab(), new FeedTab(), new WatchTab());
        assertEquals("Reels further along with the top bar off", 2075, TabBarScrollAway.rowFor(2075, 124, 0));
    }

    @Test
    public void thePaddingStaysWithoutATopBarOrWhilePaused() {
        onTab(new WatchTab());
        TabBarScrollAway.topBarsLetGo();
        assertEquals("Reels further along with the top bar off", 150, TabBarScrollAway.pagesTop(150));
        Settings.TOP_TAB_BAR.save(true);
        Settings.BOTTOM_TAB_BAR.save(true);
        assertEquals("the bottom switch wins", 150, TabBarScrollAway.pagesTop(150));
        Settings.BOTTOM_TAB_BAR.save(false);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", 150, TabBarScrollAway.pagesTop(150));
    }

    @Test
    public void reelsFurtherAlongABarFacebookPutAtTheTopRunsUnderIt() {
        // Neither position switch is on: Facebook put the tabs at the top itself, so the top bar's
        // scroll-away entry it moves carries them (#390).
        onTab(new FeedTab());
        assertEquals(-40, TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, -40));
        TabBarScrollAway.topBarsLetGo();
        onTab(new WatchTab());
        assertEquals("Reels second on a bar Facebook put at the top kept a band where the title bar was", 0,
                TabBarScrollAway.pagesTop(150));
        onTab(new NotificationsTab());
        assertEquals("Notifications under that bar lost its padding", 150, TabBarScrollAway.pagesTop(150));

        // The same account with its bar at the bottom: the top entry is the title bar alone.
        TabBarScrollAway.topBarsTakenBack();
        assertEquals(0.5f, TabBarScrollAway.topBarFade(TabBarScrollAway.APP_HEADER, 0.5f), 0f);
        TabBarScrollAway.topBarsLetGo();
        onTab(new WatchTab());
        assertEquals("Reels further along a bar at the bottom lost Facebook's padding", 150, TabBarScrollAway.pagesTop(150));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        TabBarScrollAway.topBarOffset(TabBarScrollAway.TITLE_AND_TABS, 0);
        assertEquals("paused", 150, TabBarScrollAway.pagesTop(150));
    }
}
