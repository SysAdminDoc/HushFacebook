/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.facebook.litho.LithoView;
import com.facebook.navigation.tabbar.ui.TabBarContainerLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;

import app.morphe.extension.facebook.navigation.ReelDetailsLift;
import app.morphe.extension.facebook.navigation.ReelsTabForTests;
import app.morphe.extension.facebook.navigation.ViewLift;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The bar and time ride on the reel while a finger drags it (#120). The tree copies the S22's Reels
 * tab mid-drag on 585 (2026-11-01): a list of two whole-screen pages, with the scrubber's host beside
 * the list instead of in a page.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
public class ReelBarFollowTest {
    private static final int PAGE_HEIGHT = 2041;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Activity activity;
    private FrameLayout pager;
    private LithoView leaving;
    private LithoView coming;
    private LithoView viewer;
    private FrameLayout host;
    private FrameLayout plugin;
    private FrameLayout label;
    private FrameLayout line;
    private FrameLayout screen;
    private TabBarContainerLayout tabBar;

    @Before
    public void setUp() {
        ReelBarFollow.resetForTests();
        HookStatus.clear();
        Settings.KEEP_PROGRESS_BAR.save(true);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        viewer = new LithoView(activity);
        FrameLayout list = new FrameLayout(activity);
        place(viewer, list, 0, 0, 1080, PAGE_HEIGHT);
        pager = new FrameLayout(activity);
        place(list, pager, 0, 0, 1080, PAGE_HEIGHT);
        leaving = new LithoView(activity);
        place(pager, leaving, 0, 0, 1080, PAGE_HEIGHT);
        coming = new LithoView(activity);
        place(pager, coming, 0, PAGE_HEIGHT, 1080, 2 * PAGE_HEIGHT);
        host = new FrameLayout(activity);
        place(viewer, host, 0, 986, 1080, 2066);
        plugin = new FrameLayout(activity);
        place(host, plugin, 0, 0, 1080, 1080);
        label = new FrameLayout(activity);
        place(plugin, label, 0, 918, 291, 1080);
        line = new FrameLayout(activity);
        place(plugin, line, 0, 984, 1080, 1080);
        screen = new FrameLayout(activity);
        place(screen, viewer, 0, 0, 1080, PAGE_HEIGHT);
        activity.setContentView(screen);
        layOut();
    }

    @After
    public void tearDown() {
        PauseForTests.resume();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        ProgressBar.forgetHandOversForTests();
        ReelBarFollow.resetForTests();
        ReelsTabForTests.identifyList(0, null);
        HookStatus.clear();
    }

    @Test
    public void theBarRidesOnItsReelForTheWholeDragAndSettlesBack() {
        ReelBarFollow.updated(label);

        drag(-416);
        assertEquals(-416f, host.getTranslationY(), 0f);
        drag(-400);
        assertEquals(-816f, host.getTranslationY(), 0f);

        drag(816);
        assertEquals("a settled reel has the bar where Facebook puts it", 0f, host.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(ReelBarFollow.FOLLOWED + " 1"));
    }

    @Test
    public void atAHandOverTheBarGoesToTheReelComingInAndArrivesWithIt() {
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);

        ReelBarFollow.handedOver(label, false);
        frame();
        assertEquals("the bar waits at the incoming page, off the screen", (float) PAGE_HEIGHT - 1200, host.getTranslationY(), 0f);

        drag(-(PAGE_HEIGHT - 1200));
        assertEquals("and is in place when that page is", 0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aDragThatTurnsBackHandsTheBarBackToo() {
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);
        ReelBarFollow.handedOver(label, false);
        frame();

        drag(500);
        ReelBarFollow.handedOver(label, false);
        frame();

        assertEquals("on the first reel again", -700f, host.getTranslationY(), 0f);
    }

    @Test
    public void aPageThatLeftTheListPassesTheBarToTheOneStillThere() {
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);

        pager.removeView(leaving);
        frame();

        assertEquals((float) PAGE_HEIGHT - 1200, host.getTranslationY(), 0f);
    }

    /**
     * #738: a reel opened from the feed, its bar dragged, then a swipe to the next reel. Facebook never
     * handed the scrubber the reel on screen, so the bar stood still over it and a press previewed the
     * reel swiped away from. With no hand-over, load or mount a moment after a reel settles, the bar
     * and its time are hidden, and the bar is back with the reel it holds.
     */
    @Test
    public void aReelSettledWithNoHandOverHidesTheBarLeftOnTheLastOne() {
        ReelBarFollow.updated(label);
        frame();
        drag(-PAGE_HEIGHT);
        idle(1400);
        assertEquals("hidden before a late hand-over had its time", View.VISIBLE, line.getVisibility());
        idle(200);
        assertEquals("the bar of the reel swiped away from still shows", View.INVISIBLE, line.getVisibility());
        assertEquals(View.INVISIBLE, label.getVisibility());
        assertTrue(HookStatus.report().toString().contains("Reel bar hidden while it holds a reel swiped away from 1"));

        drag(PAGE_HEIGHT);
        assertEquals("the bar stayed hidden on its own reel", View.VISIBLE, line.getVisibility());
    }

    @Test
    public void aHandOverAMomentAfterTheReelSettlesKeepsTheBarAndMakesThatReelItsOwn() {
        ReelBarFollow.updated(label);
        frame();
        drag(-PAGE_HEIGHT);
        idle(400);
        ReelBarFollow.handedOver(label, false);
        idle(3000);
        frame();
        assertEquals(View.VISIBLE, line.getVisibility());

        drag(PAGE_HEIGHT);
        idle(1600);
        assertEquals("the reel handed over isn't the bar's", View.INVISIBLE, line.getVisibility());
    }

    @Test
    public void aHandOverDuringTheSwipeKeepsTheBar() {
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);
        ReelBarFollow.handedOver(label, false);
        frame();
        drag(-(PAGE_HEIGHT - 1200));
        idle(3000);
        frame();
        assertEquals(View.VISIBLE, line.getVisibility());
        assertFalse(HookStatus.report().toString().contains("swiped away from"));
    }

    /**
     * Not interested, or a refresh, puts the next reel where the last one sat. Facebook hands the
     * scrubber over while the old page is still there, so that page took it, and the new reel's own
     * bar went away a moment later (S22, 2026-12-22).
     */
    @Test
    public void aReelPutInPlaceOfAnotherKeepsTheBarFacebookHandedItJustBefore() {
        ReelBarFollow.updated(label);
        frame();
        ReelBarFollow.handedOver(label, false);
        frame();
        replaceInPlace();
        idle(3000);
        frame();
        assertEquals("the bar of the reel that came in went away", View.VISIBLE, line.getVisibility());
        assertFalse(HookStatus.report().toString().contains("swiped away from"));
    }

    @Test
    public void aReelPutInPlaceOfAnotherWithNoHandOverHidesTheOldOnesBar() {
        ReelBarFollow.updated(label);
        frame();
        ReelBarFollow.handedOver(label, false);
        idle(2000);
        frame();
        replaceInPlace();
        idle(1600);
        assertEquals(View.INVISIBLE, line.getVisibility());
    }

    /** #738 again, with the hand-over of the first reel only a moment before the swipe. */
    @Test
    public void aHandOverForTheReelSwipedAwayFromIsNotTakenForTheNextOnes() {
        ReelBarFollow.updated(label);
        frame();
        ReelBarFollow.handedOver(label, false);
        frame();
        drag(-PAGE_HEIGHT);
        idle(1600);
        assertEquals(View.INVISIBLE, line.getVisibility());
    }

    @Test
    public void aLoadAfterTheBarWasHiddenShowsItAgain() {
        ReelBarFollow.updated(label);
        frame();
        drag(-PAGE_HEIGHT);
        idle(1600);
        assertEquals(View.INVISIBLE, line.getVisibility());

        ProgressBar.loads(label, new Object(), "b");
        assertEquals(View.VISIBLE, line.getVisibility());
        idle(1600);
        frame();
        assertEquals("the reel the load took isn't the bar's", View.VISIBLE, line.getVisibility());
        ProgressBar.forgetWatchesForTests();
    }

    @Test
    public void withTheSwitchOffNoBarIsHiddenForAReelSwipedTo() {
        ReelBarFollow.updated(label);
        frame();
        drag(-PAGE_HEIGHT);
        Settings.KEEP_PROGRESS_BAR.save(false);
        idle(3000);
        assertEquals(View.VISIBLE, line.getVisibility());
        assertEquals(View.VISIBLE, label.getVisibility());
    }

    @Test
    public void facebooksOwnTranslationOfTheHostStays() {
        host.setTranslationY(-50);
        ReelBarFollow.updated(label);

        drag(-416);
        assertEquals(-466f, host.getTranslationY(), 0f);
        drag(416);
        assertEquals(-50f, host.getTranslationY(), 0f);
    }

    /** The see-through bars lift the same host, so the line is measured with their lift on it whoever comes first. */
    @Test
    public void aHostAnotherLiftAlreadyClearsIsNotLiftedAgainAfterLithoPutsItBack() {
        addTabBar(1980);
        Object bars = new Object();
        ViewLift.shift(host, bars, 0f, -86f);
        ReelBarFollow.updated(label);
        frame();
        assertEquals(-86f, host.getTranslationY(), 0f);

        host.setTranslationY(0f);
        frame();
        assertEquals("their lift is back on and no second one joins it", -86f, host.getTranslationY(), 0f);
        ViewLift.shift(host, bars, 0f, 0f);
        frame();
        assertEquals("without theirs the bar needs its own", -liftOver(1980), host.getTranslationY(), 0f);
    }

    @Test
    public void withTheSwitchOffOrPausedTheBarStaysWhereFacebookPutsIt() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        ReelBarFollow.updated(label);
        drag(-416);
        assertEquals(0f, host.getTranslationY(), 0f);
        drag(416);

        Settings.KEEP_PROGRESS_BAR.save(true);
        ReelBarFollow.updated(label);
        drag(-416);
        assertEquals(-416f, host.getTranslationY(), 0f);

        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals("turning it off mid-drag puts the bar back", 0f, host.getTranslationY(), 0f);

        Settings.KEEP_PROGRESS_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aFeedVideosBarHasNoReelsBesideItAndStays() {
        FrameLayout feedRoot = new FrameLayout(activity);
        FrameLayout feed = new FrameLayout(activity);
        place(feedRoot, feed, 0, 0, 1080, 2000);
        LithoView row = new LithoView(activity);
        place(feed, row, 0, 0, 1080, 600);
        FrameLayout rowHost = new FrameLayout(activity);
        place(feedRoot, rowHost, 0, 0, 1080, 600);
        FrameLayout feedLabel = new FrameLayout(activity);
        place(rowHost, feedLabel, 0, 500, 291, 600);
        activity.setContentView(feedRoot);
        layOut();

        ReelBarFollow.updated(feedLabel);
        row.offsetTopAndBottom(-300);
        frame();

        assertEquals(0f, rowHost.getTranslationY(), 0f);
        assertFalse(HookStatus.report().toString().contains("reel bar follow"));
    }

    @Test
    public void aLineClearOfTheTabBarStaysPut() {
        addTabBar(PAGE_HEIGHT);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
        assertFalse(HookStatus.report().toString().contains(ReelBarFollow.LIFTED));
    }

    @Test
    public void aLineBehindTheTabBarRisesUntilTheThumbShows() {
        // The line sits at 2018, so a tab bar from 1980 covers it, as on the reporter's Reels tab.
        addTabBar(1980);

        ReelBarFollow.updated(label);
        frame();

        float lift = 2018 + 6 * activity.getResources().getDisplayMetrics().density - 1980;
        assertEquals(-lift, host.getTranslationY(), 0f);
        frame();
        assertEquals("and it doesn't keep rising", -lift, host.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(ReelBarFollow.LIFTED + " 1"));

        drag(-400);
        assertEquals("it still rides on its reel", -400 - lift, host.getTranslationY(), 0f);
        drag(400);
        assertEquals(-lift, host.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "sw800dp-w800dp-h1200dp-xhdpi")
    public void theWholeTabletSeekTargetClearsTheTabsWithoutLiftingThePadding() {
        SeekBar target = tabletBar(2042);
        ReelBarFollow.updated(label);
        frame();

        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        assertEquals("only the 8 px behind the tabs", -8f, host.getTranslationY(), 0f);
        frame();
        assertEquals("the lift stays put", topOnScreen(tabBar), bottomOnScreen(target));
    }

    @Test
    @Config(qualifiers = "sw800dp-w1200dp-h800dp-land-xhdpi")
    public void theTabletSpeakerClearsTheSeekTargetEvenWithTheTimeOnTheOtherSide() {
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        FrameLayout details = new FrameLayout(activity);
        place(leaving, details, 0, 0, 1080, PAGE_HEIGHT);
        place(leaving, new SurfaceView(activity), 0, 0, 1080, PAGE_HEIGHT);
        Button speaker = new Button(activity);
        place(details, speaker, 896, 1325, 984, 1413);
        Button more = new Button(activity);
        place(details, more, 984, 1285, 1080, 1339);
        SeekBar target = tabletBar(1453);
        ReelBarFollow.updated(label);
        frame();

        assertEquals("leave the usual 4 dp above the touch target", topOnScreen(target) - 8, bottomOnScreen(speaker));
        assertEquals("the time is on the left", -24f, details.getTranslationY(), 0f);
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        frame();
        assertEquals(-24f, details.getTranslationY(), 0f);

        Settings.ROUNDED_TAB_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR.save(false);
        try {
            frame();
            assertEquals("Facebook's paused bar also moved up", topOnScreen(target) - 8, bottomOnScreen(speaker));
        } finally {
            Settings.ROUNDED_TAB_BAR.resetToDefault();
            Settings.KEEP_PROGRESS_BAR.save(true);
        }
        speaker.setVisibility(View.GONE);
        frame();
        assertEquals("More already clears the bar", 0f, details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "sw800dp-w1200dp-h800dp-land-xhdpi")
    public void aPausedTabletWithPlainTabsStartsWithRoomForTheSeekBar() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        SeekBar target = tabletBar(1453);
        ReelBarFollow.updated(label);
        frame();
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        frame();
        assertEquals("Pause gives the native bar back", 0f, host.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "sw800dp-w1200dp-h800dp-land-xhdpi")
    public void aNativeTabletBarOnlyGetsALoadBeforeTheFirstPause() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        FrameLayout details = new FrameLayout(activity);
        place(leaving, details, 0, 0, 1080, PAGE_HEIGHT);
        place(leaving, new SurfaceView(activity), 0, 0, 1080, PAGE_HEIGHT);
        Button speaker = new Button(activity);
        place(details, speaker, 896, 1331, 984, 1419);
        place(details, new Button(activity), 984, 1291, 1080, 1345);
        SeekBar target = tabletBar(1458);
        host.offsetTopAndBottom(-10);
        leaving.offsetTopAndBottom(1);
        line.setVisibility(View.INVISIBLE);
        ProgressBar.loads(label, new Object(), "native");
        frame();
        assertEquals(0f, details.getTranslationY(), 0f);
        line.setVisibility(View.VISIBLE);
        frame();
        assertEquals(topOnScreen(target) - 8, bottomOnScreen(speaker));
        assertEquals("the line itself already cleared the tabs", 0f, host.getTranslationY(), 0f);
        line.setVisibility(View.INVISIBLE);
        frame();
        assertEquals("resume gives back the original footer", 0f, details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "sw800dp-w1200dp-h800dp-land-xhdpi")
    public void aTabletBarCanMountBeforeItsRowsAreRefitted() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        SeekBar target = tabletBar(1453);
        pager.setId(0x7f0a1234);
        ReelsTabForTests.identifyList(pager.getId(), null);
        leaving.layout(0, 0, 1080, PAGE_HEIGHT + 700);
        coming.layout(0, PAGE_HEIGHT + 700, 1080, 2 * (PAGE_HEIGHT + 700));
        ReelBarFollow.updated(label);
        frame();
        leaving.layout(0, 0, 1080, PAGE_HEIGHT);
        coming.layout(0, PAGE_HEIGHT, 1080, 2 * PAGE_HEIGHT);
        ReelBarFollow.updated(label);
        frame();
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
    }

    @Test
    @Config(qualifiers = "sw800dp-w1200dp-h800dp-land-xhdpi")
    public void theTopPaddingIsNotPartOfTheSwipe() {
        pager.setId(0x7f0a1234);
        ReelsTabForTests.identifyList(pager.getId(), null);
        pager.setPadding(0, 60, 0, 0);
        leaving.layout(0, 60, 1080, PAGE_HEIGHT);
        coming.layout(0, PAGE_HEIGHT, 1080, 2 * PAGE_HEIGHT - 60);
        FrameLayout details = new FrameLayout(activity);
        place(leaving, details, 0, 0, 1080, PAGE_HEIGHT - 60);
        place(leaving, new SurfaceView(activity), 0, 0, 1080, PAGE_HEIGHT - 60);
        Button speaker = new Button(activity);
        place(details, speaker, 896, 1265, 984, 1353);
        Button more = new Button(activity);
        place(details, more, 984, 1225, 1080, 1279);
        SeekBar target = tabletBar(1453);
        ReelBarFollow.updated(label);
        frame();
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        assertEquals(topOnScreen(target) - 8, bottomOnScreen(speaker));
        // The first layout kept the old row height. Now Facebook refits both rows inside the padding.
        leaving.layout(0, 60, 1080, PAGE_HEIGHT);
        coming.layout(0, PAGE_HEIGHT, 1080, 2 * PAGE_HEIGHT - 60);
        frame();
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        drag(-200);
        assertEquals(topOnScreen(tabBar) - 200, bottomOnScreen(target));
        drag(200);
        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals(topOnScreen(tabBar), bottomOnScreen(target));
        assertEquals(topOnScreen(target) - 8, bottomOnScreen(speaker));
    }

    /** On 590 the 56 px SeekBar starts at the top of a 72 px row that ends 24 px under the tabs. */
    private SeekBar tabletBar(int tabTop) {
        plugin.removeView(label);
        place(plugin, label, 0, 970, 203, 1080);
        plugin.removeView(line);
        place(plugin, line, 0, 1008, 1080, 1080);
        SeekBar target = new SeekBar(activity);
        place(line, target, 0, 0, 1080, 56);
        addTabBar(tabTop);
        host.offsetTopAndBottom(tabTop + 24 - host.getBottom());
        return target;
    }

    @Test
    public void theLiftEndsWhenTheTabBarSlidesAwayOrTheSwitchGoesOff() {
        addTabBar(1980);
        ReelBarFollow.updated(label);
        frame();
        assertTrue(host.getTranslationY() < 0f);

        tabBar.setTranslationY(400);
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);

        tabBar.setTranslationY(0);
        frame();
        assertTrue(host.getTranslationY() < 0f);

        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aScrubberFacebookMountsInANewHostIsLiftedThere() {
        // See-through bars stretched the page 126 px under the tab bar, and Facebook mounted the
        // scrubber in a new host that much lower (#395). The old host was the one still moving.
        addTabBar(1980);
        ReelBarFollow.updated(label);
        frame();
        assertTrue(host.getTranslationY() < 0f);

        FrameLayout newHost = new FrameLayout(activity);
        host.removeView(plugin);
        viewer.removeView(host);
        place(viewer, newHost, 0, 986 + 126, 1080, 2066 + 126);
        place(newHost, plugin, 0, 0, 1080, 1080);
        layOut();
        frame();
        frame();

        float lift = 2018 + 126 + 6 * activity.getResources().getDisplayMetrics().density - 1980;
        assertEquals("the line clears the tab bar again", -lift, newHost.getTranslationY(), 0f);
        assertEquals("the old host has its place back", 0f, host.getTranslationY(), 0f);
        frame();
        assertEquals("and stays there", -lift, newHost.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(ReelBarFollow.REHOSTED + " 1"));
    }

    /** 591 puts the scrubber in a Litho host, and Litho sets that host's own translation again for each reel. */
    @Test
    public void aHostLithoPutsBackOnEveryReelIsLiftedByTheSameAmountAndGetsItsPlaceBack() {
        addTabBar(1980);
        ReelBarFollow.updated(label);
        frame();
        float lift = liftOver(1980);
        for (int reel = 1; reel <= 5; reel++) {
            host.setTranslationY(0f);
            frame();
            assertEquals("reel " + reel, -lift, host.getTranslationY(), 0f);
        }

        tabBar.setVisibility(View.GONE);
        frame();
        assertEquals("nothing is owed for the lifts Litho took off itself", 0f, host.getTranslationY(), 0f);

        tabBar.setVisibility(View.VISIBLE);
        frame();
        host.setTranslationY(0f);
        host.removeView(plugin);
        FrameLayout newHost = new FrameLayout(activity);
        place(viewer, newHost, 0, 986, 1080, 2066);
        place(newHost, plugin, 0, 0, 1080, 1080);
        layOut();
        frame();
        assertEquals("the old host, another part of a reel by now, stays where Litho put it", 0f, host.getTranslationY(), 0f);
        frame();
        assertEquals("and the new one is lifted", -lift, newHost.getTranslationY(), 0f);
    }

    /**
     * #412: Rounded tab bar or See-through bars stretch the reel under the tabs, so Facebook's own
     * scrubber, up while a reel is paused, sits behind them. With Keep the progress bar off it still
     * rises above the tabs, and only rises: a drag leaves it where Facebook has it.
     */
    @Test
    public void aReelStretchedUnderTheTabsLiftsFacebooksOwnScrubberWithTheBarNotKept() {
        Settings.KEEP_PROGRESS_BAR.save(false);
        addTabBar(1980);
        float lift = 2018 + 6 * activity.getResources().getDisplayMetrics().density - 1980;
        try {
            ReelBarFollow.updated(label);
            frame();
            assertEquals("with no switch that stretches the reel, Facebook's scrubber stays", 0f, host.getTranslationY(), 0f);

            ReelBarFollow.resetForTests();
            Settings.ROUNDED_TAB_BAR.save(true);
            ReelBarFollow.updated(label);
            frame();
            assertEquals("the line and its time clear the rounded bar", -lift, host.getTranslationY(), 0f);
            drag(-400);
            assertEquals("a drag doesn't move it, as the bar isn't kept", -lift, host.getTranslationY(), 0f);
            drag(400);
            assertTrue(HookStatus.report().toString().contains(ReelBarFollow.LIFTED + " 1"));

            Settings.ROUNDED_TAB_BAR.save(false);
            frame();
            assertEquals("turning the rounded bar off gives Facebook its place back", 0f, host.getTranslationY(), 0f);

            Settings.TRANSLUCENT_BARS.save(true);
            frame();
            assertEquals("see-through bars stretch the reel the same way", -lift, host.getTranslationY(), 0f);
        } finally {
            Settings.ROUNDED_TAB_BAR.resetToDefault();
            Settings.TRANSLUCENT_BARS.resetToDefault();
        }
    }

    @Test
    public void aHomeTabMountedAfterTheScrubberStillClearsTheThumb() {
        ReelBarFollow.updated(label);
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);

        addTabBar(1980);
        frame();
        assertEquals(-liftOver(1980), host.getTranslationY(), 0f);

        screen.removeView(tabBar);
        layOut();
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aTabBarFacebookBuildsAgainIsTheOneTheLineClears() {
        addTabBar(1980);
        ReelBarFollow.updated(label);
        frame();

        screen.removeView(tabBar);
        addTabBar(1900);
        frame();

        float lift = 2018 + 6 * activity.getResources().getDisplayMetrics().density - 1900;
        assertEquals(-lift, host.getTranslationY(), 0f);
    }

    @Test
    public void aViewerDrawnOverTheTabBarKeepsTheLineWhereFacebookPutsIt() {
        // A reel opened from a feed video: the viewer covers the whole window and the tab bar,
        // still shown, sits under it, so lifting the line put it on the caption (#469).
        addTabBar(1980);
        viewer.bringToFront();
        layOut();

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
        assertFalse(HookStatus.report().toString().contains(ReelBarFollow.LIFTED));

        drag(-400);
        assertEquals("the bar still rides on its reel", -400f, host.getTranslationY(), 0f);
    }

    @Test
    public void aTabBarDrawnOverTheReelsStillLiftsTheLineWhenRaisedAboveThem() {
        addTabBar(1980);
        viewer.bringToFront();
        tabBar.setZ(4f);
        layOut();

        ReelBarFollow.updated(label);
        frame();

        float lift = 2018 + 6 * activity.getResources().getDisplayMetrics().density - 1980;
        assertEquals(-lift, host.getTranslationY(), 0f);
    }

    @Test
    public void aTabBarFadedRightOutLeavesTheLineAlone() {
        addTabBar(1980);
        tabBar.setAlpha(0f);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
        tabBar.setAlpha(1f);
        frame();
        assertTrue("it rises once the tabs show", host.getTranslationY() < 0f);
    }

    @Test
    public void thePageEndsAtHomeWhileTheListContinuesBehindIt() {
        addTabBar(0);
        int end = PAGE_HEIGHT - 42;
        navigationStripFrom(end);
        pager.setId(0x7f0a1234);
        ReelsTabForTests.identifyList(pager.getId(), ReelBarFollow.insetsForTests);
        leaving.layout(0, 0, 1080, end);
        coming.layout(0, end, 1080, end * 2);

        ReelBarFollow.updated(label);
        frame();
        assertEquals(-liftOver(end), host.getTranslationY(), 0f);
        drag(-320);
        assertEquals(-320 - liftOver(end), host.getTranslationY(), 0f);
        drag(320);
        assertEquals(-liftOver(end), host.getTranslationY(), 0f);
    }

    @Test
    public void aPageCanAttachWhileTheViewerIsMovingIntoPlace() {
        addTabBar(0);
        int end = PAGE_HEIGHT - 42;
        navigationStripFrom(end);
        pager.setId(0x7f0a1234);
        ReelsTabForTests.identifyList(pager.getId(), ReelBarFollow.insetsForTests);
        leaving.layout(0, 0, 1080, end);
        coming.layout(0, end, 1080, end * 2);
        viewer.setTranslationY(100);
        ReelBarFollow.updated(label);
        viewer.setTranslationY(0);
        ReelBarFollow.updated(label);
        drag(-100);
        assertEquals(-100 - liftOver(end), host.getTranslationY(), 0f);
    }

    @Test
    public void aReelCanStopAboveTheGestureStripWhenItsWindowExpands() {
        // On the S22 the list ends 71 pixels below the page but the visible navigation
        // bar takes only 42. Its mandatory swipe strip is 90 pixels high.
        addTabBar(0);
        ReelBarFollow.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, 42))
                .setInsets(WindowInsets.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, 90))
                .build();
        pager.setId(0x7f0a1234);
        ReelsTabForTests.identifyList(pager.getId(), ReelBarFollow.insetsForTests);
        int end = PAGE_HEIGHT - 71;
        leaving.layout(0, 1, 1080, end + 1);
        coming.layout(0, end + 1, 1080, end * 2 + 1);
        ReelBarFollow.updated(label);
        frame();
        float start = host.getTranslationY();
        drag(-240);
        assertEquals(start - 239, host.getTranslationY(), 0f);
        drag(240);
        assertEquals(start, host.getTranslationY(), 0f);
    }

    @Test
    public void aFeedRowEndingAtTheNavigationBarIsStillNotAReel() {
        int end = PAGE_HEIGHT - 42;
        navigationStripFrom(end);
        ReelsTabForTests.identifyList(0x7f0a1234, ReelBarFollow.insetsForTests);
        leaving.layout(0, 0, 1080, end);
        coming.layout(0, end, 1080, end * 2);
        ReelBarFollow.updated(label);
        drag(-320);
        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aTabBarAtTheTopLeavesTheLineAlone() {
        addTabBar(0);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aViewerOverTheTabBarStillKeepsTheLineAboveTheNavigationStrip() {
        // The reel from a feed video runs edge to edge, so the line sat under the gesture pill (#469).
        addTabBar(1980);
        viewer.bringToFront();
        layOut();
        navigationStripFrom(2000);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(-liftOver(2000), host.getTranslationY(), 0f);
    }

    @Test
    public void theHomeSwipeCanReachAboveTheVisibleNavigationBar() {
        navigationStripFrom(2060);
        int bottom = screen.getRootView().getHeight() - topOnScreen(screen);
        ReelBarFollow.insetsForTests = new WindowInsets.Builder(ReelBarFollow.insetsForTests)
                .setInsets(WindowInsets.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, bottom - 2000))
                .build();
        ReelBarFollow.updated(label);
        frame();
        assertEquals(-liftOver(2000), host.getTranslationY(), 0f);

        // Switching to three buttons replaces the swipe area. Don't add the two insets.
        navigationStripFrom(1980);
        frame();
        assertEquals(-liftOver(1980), host.getTranslationY(), 0f);
        navigationStripFrom(2060);
        frame();
        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void withNoTabBarTheLineStillClearsTheNavigationStrip() {
        navigationStripFrom(2000);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(-liftOver(2000), host.getTranslationY(), 0f);
    }

    @Test
    public void aHiddenTabBarLeavesTheNavigationStripToClear() {
        addTabBar(1900);
        tabBar.setVisibility(View.GONE);
        navigationStripFrom(2000);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(-liftOver(2000), host.getTranslationY(), 0f);
    }

    @Test
    public void aTabBarHigherThanTheStripIsTheOneTheLineClears() {
        addTabBar(1900);
        navigationStripFrom(2000);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(-liftOver(1900), host.getTranslationY(), 0f);
    }

    @Test
    public void aTallerOverlayEndingWithTheLineIsNotTakenForIt() {
        // 588's scrubber plugin on the S22 (2026-11-20) lays a full-width overlay, [0,2061][1080,2316],
        // ahead of the SeekBar row, [0,2246][1080,2316], so both end at the same bottom.
        FrameLayout overlay = new FrameLayout(activity);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(1080, 280, Gravity.LEFT | Gravity.TOP);
        params.topMargin = 800;
        plugin.addView(overlay, 0, params);
        layOut();
        navigationStripFrom(2000);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(-liftOver(2000), host.getTranslationY(), 0f);
    }

    @Test
    public void aStripBelowTheLineLeavesItWhereFacebookPutsIt() {
        navigationStripFrom(2300);

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void theKeyboardDoesNotCountAsTheStrip() {
        ReelBarFollow.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.ime(), Insets.of(0, 0, 0, 900))
                .build();

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aViewerStillSlidingInBelowTheWindowIsLeftToArrive() {
        navigationStripFrom(2000);
        viewer.setTranslationY(activity.getWindow().getDecorView().getHeight());

        ReelBarFollow.updated(label);
        frame();

        assertEquals(0f, host.getTranslationY(), 0f);
    }

    @Test
    public void aReelFacebookGaveNoBarHasItsFooterLiftedClearOfTheKeptTime() {
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        View caption = footerIn(coming);
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);

        // An ad: the bar info builder answers no bar for it just before the scrubber takes it (#73).
        ProgressBar.hasBar(false, 17_000);
        ProgressBar.nextReel(label, line);
        frame();
        assertTrue("mid-drag the ad's footer ends above the time",
                bottomOnScreen(caption) <= topOnScreen(label));

        drag(-(PAGE_HEIGHT - 1200));
        assertEquals("settled, the bar is where Facebook puts it", 0f, host.getTranslationY(), 0f);
        int gap = Math.round(4f * activity.getResources().getDisplayMetrics().density);
        assertEquals("and the ad's footer ends a gap above the time", topOnScreen(label) - gap, bottomOnScreen(caption));
        assertTrue(HookStatus.report().toString().contains(ReelDetailsLift.ROOMED + " 1"));

        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals("with the bar not kept the footer goes back", 0f, ((View) caption.getParent()).getTranslationY(), 0f);
    }

    @Test
    public void aGroupVideoReturningFromTheWindowDoesNotPutItsCaptionAcrossTheTime() {
        FooterColumns footer = new FooterColumns(397, 1930, 1933, 1959);
        int gap = Math.round(4f * activity.getResources().getDisplayMetrics().density);
        int before = topOnScreen(label);
        // On 590 the speaker goes away. Both columns drop 98 px and the time rises 79.
        View left = (View) footer.caption.getParent();
        View row = (View) left.getParent();
        View corner = (View) row.getParent();
        footer.speaker.setVisibility(View.GONE);
        corner.offsetTopAndBottom(98);
        label.offsetTopAndBottom(-79);
        footer.caption.layout(0, -17, 945, 201);
        for (int i = 0; i < 4; i++) {
            frame();
            assertEquals(before - 79, topOnScreen(label));
            assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));
            assertTrue(bottomOnScreen(footer.more) < topOnScreen(label));
        }

        // Return the space as soon as Facebook restores the corner.
        footer.speaker.setVisibility(View.VISIBLE);
        corner.offsetTopAndBottom(-98);
        label.offsetTopAndBottom(79);
        frame();
        assertEquals(0f, corner.getTranslationY(), 0f);
        assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));
        assertTrue(bottomOnScreen(footer.more) <= topOnScreen(footer.speaker));
    }

    @Test
    public void aLongReelsCaptionSitsJustAboveTheKeptTimeExceptWhileSeeking() {
        FooterColumns footer = new FooterColumns(97, 1921, 1936, 1979);
        int gap = Math.round(4f * activity.getResources().getDisplayMetrics().density);
        assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));
        assertTrue(bottomOnScreen(footer.more) <= topOnScreen(footer.speaker));
        frame();
        assertEquals("no drift", gap, topOnScreen(label) - bottomOnScreen(footer.caption));

        line.setPressed(true);
        label.setVisibility(View.INVISIBLE);
        frame();
        assertEquals("leave room for the preview", 58, topOnScreen(label) - bottomOnScreen(footer.caption));
        line.setPressed(false);
        label.setVisibility(View.VISIBLE);
        frame();
        assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));

        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        frame();
        assertEquals(58, topOnScreen(label) - bottomOnScreen(footer.caption));
    }

    @Test
    public void theLastLineHangingBelowTheColumnAlsoClearsTheTime() {
        FooterColumns footer = new FooterColumns(116, 1930, 1945, 1970);
        // The 184 px column on 590 holds a block that extends 17 px beyond either end.
        footer.caption.layout(0, -17, 945, 201);
        frame();
        int gap = Math.round(4f * activity.getResources().getDisplayMetrics().density);
        assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));

        SeekBar seek = new SeekBar(activity);
        place(line, seek, 0, 3, 1080, 81);
        seek.layout(0, 3, 1080, 81);
        seek.setPressed(true);
        frame();
        assertEquals("the thumb is held before the time disappears", 40 - 17,
                topOnScreen(label) - bottomOnScreen(footer.caption));
    }

    @Test
    public void aHorizontalButtonRowKeepsControlOfBothColumns() {
        FooterColumns footer = new FooterColumns(16, 1956, 1937, 1996);
        Settings.REEL_BUTTON_ROW.save(true);
        try {
            frame();
            assertEquals(19, bottomOnScreen(footer.more) - topOnScreen(footer.speaker));
            assertEquals(40, topOnScreen(label) - bottomOnScreen(footer.caption));
        } finally {
            Settings.REEL_BUTTON_ROW.resetToDefault();
        }
    }

    @Test
    public void aShortReelsMoreButtonClearsTheCornerSpeakerWithoutRaisingTheCaption() {
        FooterColumns footer = new FooterColumns(16, 1956, 1937, 1996);
        int gap = Math.round(4f * activity.getResources().getDisplayMetrics().density);
        assertTrue("More must not cover Unmute", bottomOnScreen(footer.more) <= topOnScreen(footer.speaker));
        assertEquals("keep the speaker fixed", 1937 - 75, topOnScreen(footer.speaker) - topOnScreen(screen));
        View row = (View) footer.more.getParent().getParent();
        assertTrue("keep the caption inside the touch parent", bottomOnScreen(footer.caption) <= bottomOnScreen(row));
        assertEquals(gap, topOnScreen(label) - bottomOnScreen(footer.caption));

        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals(19, bottomOnScreen(footer.more) - topOnScreen(footer.speaker));
        assertEquals(40, topOnScreen(label) - bottomOnScreen(footer.caption));
    }

    @Test
    public void fullHeightButtonsAndAnOverhangingLineStayInTheRow() {
        FooterColumns footer = new FooterColumns(16, 1956, 1937, 1996);
        View buttons = (View) footer.more.getParent();
        View row = (View) buttons.getParent();
        buttons.layout(945, 0, 1080, 1881);
        footer.more.layout(0, 1805, 135, 1881);
        footer.caption.layout(0, -17, 945, 201);
        frame();
        frame();
        assertTrue("buttons still take taps", topOnScreen(buttons) >= topOnScreen(row));
        assertTrue(bottomOnScreen(footer.more) <= topOnScreen(footer.speaker));
        assertTrue("last line fits", bottomOnScreen(footer.caption) <= bottomOnScreen(row));
        assertTrue(bottomOnScreen(footer.caption) < topOnScreen(label));
    }

    @Test
    public void useTheSpaceAboveTheButtonsBeforeMovingTheRow() {
        FooterColumns footer = new FooterColumns(16, 1956, 1937, 1996);
        View buttons = (View) footer.more.getParent();
        View row = (View) buttons.getParent();
        buttons.layout(945, 10, 1080, 1881);
        footer.more.layout(0, 1795, 135, 1871);
        frame();
        frame();
        assertEquals(topOnScreen(row), topOnScreen(buttons));
        assertEquals(topOnScreen(footer.speaker), bottomOnScreen(footer.more));
        assertEquals(bottomOnScreen(row), bottomOnScreen(footer.caption));
    }

    /** S22 on 590 (#690). Both columns end together, with a separate speaker below the sidebar. */
    private final class FooterColumns {
        final TextView caption = new TextView(activity);
        final Button more = new Button(activity);
        final Button speaker = new Button(activity);

        FooterColumns(int seconds, int end, int speakerTop, int timeTop) {
            Settings.KEEP_PROGRESS_BAR_TIME.save(true);
            addTabBar(PAGE_HEIGHT);
            int origin = 75;
            int bottom = end - origin;
            FrameLayout row = new FrameLayout(activity);
            place(coming, row, 0, 0, 1080, PAGE_HEIGHT);
            place(row, new SurfaceView(activity), 0, 0, 1080, PAGE_HEIGHT);
            FrameLayout details = new FrameLayout(activity);
            place(row, details, 0, 0, 1080, PAGE_HEIGHT);
            FrameLayout columns = new FrameLayout(activity);
            place(details, columns, 0, 0, 1080, 1914);
            FrameLayout left = new FrameLayout(activity);
            place(columns, left, 0, bottom - 184, 945, bottom);
            caption.setText("Caption");
            place(left, caption, 34, 143, 900, 184);
            FrameLayout right = new FrameLayout(activity);
            place(columns, right, 945, bottom - 944, 1080, bottom);
            place(right, new Button(activity), 0, 0, 135, 172);
            place(right, more, 0, 868, 135, 944);
            place(details, speaker, 950, speakerTop - origin, 1074, speakerTop - origin + 124);
            layOut();
            label.layout(0, timeTop - origin - host.getTop(), 291, 1080);
            ReelBarFollow.updated(label);
            frame();
            drag(-1200);
            ProgressBar.hasBar(true, seconds * 1000);
            ProgressBar.nextReel(label, line);
            label.setVisibility(View.VISIBLE);
            drag(-(PAGE_HEIGHT - 1200));
        }
    }

    @Test
    public void aReelWithABarOfItsOwnKeepsItsFooterWhereFacebookPutsIt() {
        View caption = footerIn(coming);
        ReelBarFollow.updated(label);
        frame();
        drag(-1200);

        ProgressBar.hasBar(true, 17_000);
        ProgressBar.nextReel(label, line);
        drag(-(PAGE_HEIGHT - 1200));

        assertEquals(0f, ((View) caption.getParent()).getTranslationY(), 0f);
    }

    /**
     * A reel's name and buttons in [page], laid out as 588's on the S22: a host holding the tap
     * layers, the details and the video. Answers the caption, which runs to the page's bottom as an
     * ad's does.
     */
    private View footerIn(LithoView page) {
        FrameLayout row = new FrameLayout(activity);
        place(page, row, 0, 0, 1080, PAGE_HEIGHT);
        FrameLayout taps = new FrameLayout(activity);
        taps.setClickable(true);
        place(row, taps, 0, 0, 1080, PAGE_HEIGHT);
        FrameLayout details = new FrameLayout(activity);
        place(row, details, 0, 0, 1080, PAGE_HEIGHT);
        TextView caption = new TextView(activity);
        caption.setText("Get a quote in minutes");
        place(details, caption, 40, PAGE_HEIGHT - 60, 700, PAGE_HEIGHT);
        Button share = new Button(activity);
        place(details, share, 960, PAGE_HEIGHT - 140, 1056, PAGE_HEIGHT - 44);
        FrameLayout video = new FrameLayout(activity);
        place(row, video, 0, 0, 1080, PAGE_HEIGHT);
        place(video, new SurfaceView(activity), 0, 0, 1080, PAGE_HEIGHT);
        layOut();
        return caption;
    }

    private static int topOnScreen(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1];
    }

    private static int bottomOnScreen(View view) {
        return topOnScreen(view) + view.getHeight();
    }

    /** How far the line, at 2018, rises for its thumb to show above [limit]. */
    private float liftOver(int limit) {
        return 2018 + 6 * activity.getResources().getDisplayMetrics().density - limit;
    }

    /** Starts the strip at [top] on {@link #screen}, which the test activity's title bar sits lower in the window. */
    private void navigationStripFrom(int top) {
        int height = activity.getWindow().getDecorView().getHeight();
        int[] at = new int[2];
        screen.getLocationInWindow(at);
        int inWindow = at[1] + top;
        assertTrue("the window has to reach below the strip", height > inWindow);
        ReelBarFollow.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, height - inWindow))
                .build();
    }

    private void addTabBar(int top) {
        tabBar = new TabBarContainerLayout(activity);
        place(screen, tabBar, 0, top, 1080, top + 200);
        layOut();
    }

    /** The next reel lands where [leaving] sat, which never moved. */
    private void replaceInPlace() {
        pager.removeView(leaving);
        ((FrameLayout.LayoutParams) coming.getLayoutParams()).topMargin = 0;
        layOut();
        frame();
        assertEquals(0, coming.getTop());
    }

    private void drag(int by) {
        leaving.offsetTopAndBottom(by);
        coming.offsetTopAndBottom(by);
        frame();
    }

    private void frame() {
        pager.getViewTreeObserver().dispatchOnPreDraw();
    }

    private static void idle(long ms) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms));
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layOut() {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }
}
