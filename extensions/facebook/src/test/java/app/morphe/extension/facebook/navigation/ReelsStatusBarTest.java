/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import com.facebook.feed.tab.FeedTab;
import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.video.videohome.tab.WatchTab;

import java.lang.ref.WeakReference;
import java.time.Duration;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.settings.ShimmerTitleTest;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #466: with the tab bar at the bottom and See-through bars on, the Reels tab runs its reel up
 * behind the status bar. Facebook's padding for the bar is answered 0 on the main screen while the
 * Reels tab shows, and its own on every other tab, in a window over the main screen, with the
 * switch off, the tabs at the top or Hushfacebook paused. The window's insets are asked for again
 * once per change, the Reels header makes room for the bar, and a Reels row made while the strip
 * is open gets the room it closes over.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelsStatusBarTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int BAR = 75;

    private Activity main;
    private View content;
    private Asks tabBar;

    /** A view counting the times its window's insets are asked for again. */
    static final class Asks extends View {
        int asked;

        Asks(Context context) {
            super(context);
        }

        @Override
        public void requestApplyInsets() {
            asked++;
            super.requestApplyInsets();
        }
    }

    @Before
    public void start() {
        HookStatus.clear();
        ReelsStatusBar.resetForTests();
        main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        content = main.findViewById(android.R.id.content);
        tabBar = new Asks(main);
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.BOTTOM_TAB_BAR.save(true);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.BOTTOM_TAB_BAR.resetToDefault();
        Settings.TOP_TAB_BAR.resetToDefault();
        Settings.HIDE_STATUS_BAR.resetToDefault();
        Settings.HIDE_REELS_TAB_BAR.resetToDefault();
        ReelsTabBarHidden.forgetWindow();
        TabBarScrollAway.Stored.BAR_ROOM.resetToDefault();
        TabBarScrollAway.Stored.WIDE_BAR_ROOM.resetToDefault();
        ReelsHeaderClear.resetForTests();
        TabBarScrollAway.mainScreenCreated(null);
        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.reelsList = new WeakReference<>(null);
        ReelsStatusBar.resetForTests();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    @Test
    public void theReelsTabClosesTheStripAndTheOtherTabsOpenIt() {
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals("the window's insets asked for again", 1, tabBar.asked);
        assertEquals("the reel runs up behind the status bar", 0, HiddenStatusBar.topInset(content, BAR));
        assertTrue(ReelsStatusBar.closed());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(ReelsStatusBar.CLOSED + " 1"));

        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals("the same tab again asks nothing", 1, tabBar.asked);

        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        assertEquals(2, tabBar.asked);
        assertEquals("Home keeps the strip", BAR, HiddenStatusBar.topInset(content, BAR));
        assertFalse(ReelsStatusBar.closed());
    }

    /**
     * On the S22 (588) Facebook still names its top bar's entry for the title and the tabs with the
     * tabs moved to the bottom, which reads as tabs on top, and the strip never closed.
     */
    @Test
    public void tabsMovedDownCloseItWhateverFacebookNamesItsTopEntry() {
        TabBarScrollAway.topBarFade(TabBarScrollAway.TITLE_AND_TABS, 0f);
        assertTrue("Facebook's entry reads as tabs on top", TabBarScrollAway.tabsOnTop());
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals(1, tabBar.asked);
        assertEquals(0, HiddenStatusBar.topInset(content, BAR));
    }

    @Test
    public void theStripStaysWithTheSwitchOffTheTabsAtTheTopOrPaused() {
        Settings.TRANSLUCENT_BARS.save(false);
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals("switch off", BAR, HiddenStatusBar.topInset(content, BAR));
        assertEquals(0, tabBar.asked);

        Settings.TRANSLUCENT_BARS.save(true);
        Settings.BOTTOM_TAB_BAR.save(false);
        Settings.TOP_TAB_BAR.save(true);
        ReelsStatusBar.frame(tabBar);
        assertEquals("tabs at the top", BAR, HiddenStatusBar.topInset(content, BAR));
        assertEquals(0, tabBar.asked);

        Settings.TOP_TAB_BAR.save(false);
        Settings.BOTTOM_TAB_BAR.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ReelsStatusBar.frame(tabBar);
        assertEquals("paused", BAR, HiddenStatusBar.topInset(content, BAR));
        assertEquals(0, tabBar.asked);

        PauseForTests.resume();
        ReelsStatusBar.frame(tabBar);
        assertEquals("back on, the frame asks", 1, tabBar.asked);
        assertEquals(0, HiddenStatusBar.topInset(content, BAR));

        Settings.TRANSLUCENT_BARS.save(false);
        ReelsStatusBar.frame(tabBar);
        assertEquals("the switch off on the Reels tab opens it again", 2, tabBar.asked);
        assertEquals(BAR, HiddenStatusBar.topInset(content, BAR));
        assertFalse(ReelsStatusBar.closed());
    }

    @Test
    public void aWindowOverTheMainScreenOrAnotherScreenKeepsItsStrip() {
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        Dialog sheet = new Dialog(main);
        sheet.setContentView(new View(main));
        sheet.show();
        assertEquals("the comment sheet pads for its own bar", BAR,
                HiddenStatusBar.topInset(sheet.findViewById(android.R.id.content), BAR));
        sheet.dismiss();
        Activity other = Robolectric.buildActivity(Activity.class).setup().get();
        assertEquals("a reel opened full screen", BAR, HiddenStatusBar.topInset(other.findViewById(android.R.id.content), BAR));
        assertEquals("the main screen's own", 0, HiddenStatusBar.topInset(content, BAR));
    }

    @Test
    public void startingOnTheReelsTabClosesItBeforeATabIsPicked() {
        ((FbMainTabActivity) main).currentTab = new WatchTab();
        TabBarScrollAway.mainScreenCreated(main);
        ReelsStatusBar.frame(tabBar);
        assertEquals(1, tabBar.asked);
        assertEquals(0, HiddenStatusBar.topInset(content, BAR));

        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        ReelsStatusBar.frame(tabBar);
        assertEquals("once a tab's picked, that's the one", 2, tabBar.asked);
        assertEquals(BAR, HiddenStatusBar.topInset(content, BAR));
    }

    /**
     * #587: Facebook taken out of the recent apps with the Reels tab open kept its process (HONOR,
     * Android 16), and the next main screen opened on Home while Facebook held its first tab bar
     * restyle back. The strip stayed closed for it, and Home ran up under the status bar.
     */
    @Test
    public void aNewMainScreenForgetsTheReelsTabTheLastOneShowed() {
        TabBarScrollAway.mainScreenCreated(main);
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals(0, HiddenStatusBar.topInset(content, BAR));

        Activity next = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        ((FbMainTabActivity) next).currentTab = new FeedTab();
        TabBarScrollAway.mainScreenCreated(next);
        ReelsStatusBar.frame(tabBar);
        assertEquals("Home on the new main screen keeps its strip", BAR,
                HiddenStatusBar.topInset(next.findViewById(android.R.id.content), BAR));
        assertFalse(ReelsStatusBar.closed());

        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals("its own Reels tab still closes it", 0,
                HiddenStatusBar.topInset(next.findViewById(android.R.id.content), BAR));
    }

    /** #587 again, in a build whose start-up hook never reports the new main screen. */
    @Test
    public void aMainScreenNobodyReportedStartsOverToo() {
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        assertEquals(0, HiddenStatusBar.topInset(content, BAR));

        Activity next = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        assertEquals("the new main screen pads for the bar", BAR,
                HiddenStatusBar.topInset(next.findViewById(android.R.id.content), BAR));
        assertFalse(ReelsStatusBar.closed());
    }

    @Test
    public void hideTheStatusBarStillClosesItsOwnStrip() {
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        Settings.HIDE_STATUS_BAR.save(true);
        HiddenStatusBar.Checks checks = HiddenStatusBar.attach(main.getWindow());
        checks.check();
        assertEquals("a bar asked away", 0, HiddenStatusBar.topInset(content, BAR));
        assertFalse("its header needn't make room", ReelsStatusBar.closed());
    }

    /**
     * #745: with the status bar hidden, the reel ran up under the camera's punch hole. Keep reels
     * below the camera pads the Reels tab by the cutout's height instead, the other tabs keep the
     * top edge, the switch off keeps #466's reel at the edge, and each tab change asks for the
     * insets again so Facebook pads the main screen anew, see-through bars off included.
     */
    @Test
    public void keepReelsBelowTheCameraPadsTheReelsTabByTheCutout() {
        Settings.TRANSLUCENT_BARS.save(false);
        ReelsStatusBar.cutoutForTests = 88;
        Settings.HIDE_STATUS_BAR.save(true);
        Settings.REELS_BELOW_CAMERA.save(true);
        try {
            HiddenStatusBar.Checks checks = HiddenStatusBar.attach(main.getWindow());
            checks.check();
            ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
            int askedOnHome = tabBar.asked;
            assertEquals("Home keeps the top edge", 0, HiddenStatusBar.topInset(content, BAR));

            ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
            assertEquals("the Reels tab asks for the insets again", askedOnHome + 1, tabBar.asked);
            assertEquals("the reel stops below the camera", 88, HiddenStatusBar.topInset(content, BAR));
            assertFalse("the header has nothing more to clear", ReelsStatusBar.closed());
            String line = statusLine();
            assertTrue(String.valueOf(line), line != null && line.contains(ReelsStatusBar.BELOW_CAMERA));

            ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
            assertEquals("leaving the tab asks again", askedOnHome + 2, tabBar.asked);
            assertEquals(0, HiddenStatusBar.topInset(content, BAR));

            ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
            Settings.REELS_BELOW_CAMERA.save(false);
            assertEquals("off, the reel runs up under the camera as before", 0, HiddenStatusBar.topInset(content, BAR));
            Settings.REELS_BELOW_CAMERA.save(true);
            PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
            assertEquals("paused, Facebook's own inset", BAR, HiddenStatusBar.topInset(content, BAR));
            PauseForTests.resume();
            ReelsStatusBar.cutoutForTests = 0;
            assertEquals("no cutout in the window, nothing to keep", 0, HiddenStatusBar.topInset(content, BAR));
        } finally {
            Settings.REELS_BELOW_CAMERA.resetToDefault();
        }
    }

    @Test
    public void keepReelsBelowTheCameraStartsOffUnderHideTheStatusBar() {
        assertFalse(Settings.REELS_BELOW_CAMERA.get());
        assertFalse("a change shows on the next visit to the tab", Settings.REELS_BELOW_CAMERA.rebootApp);
        assertTrue(PatchFamily.BOTTOM_TAB_BAR.switches.contains(Settings.REELS_BELOW_CAMERA));
        assertFalse("greyed out with the status bar shown", Settings.REELS_BELOW_CAMERA.isAvailable());
        Settings.HIDE_STATUS_BAR.save(true);
        assertTrue(Settings.REELS_BELOW_CAMERA.isAvailable());
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void theReelsHeaderGoesBelowTheStatusBarWhileTheStripIsClosed() {
        ReelsStatusBar.statusBarForTests = BAR;
        TabBarScrollAway.mainScreenCreated(main);
        FrameLayout page = new FrameLayout(main);
        View header = new View(main);
        page.addView(header, new FrameLayout.LayoutParams(1080, 338, Gravity.TOP));
        ((FrameLayout) content).addView(page, new FrameLayout.LayoutParams(1080, 2000, Gravity.TOP));
        layOut();
        int[] at = new int[2];
        page.getLocationInWindow(at);
        int pageTop = at[1];
        ReelsHeaderClear.headerMade(header);
        frame();
        assertEquals("Home's strip open: Facebook's place", 0, header.getTop());

        ((FbMainTabActivity) main).currentTab = new WatchTab();
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        HiddenStatusBar.topInset(content, BAR);
        frame();
        assertEquals("below the time and the battery", Math.max(0, BAR - pageTop), header.getTop());

        ((FbMainTabActivity) main).currentTab = new FeedTab();
        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        HiddenStatusBar.topInset(content, BAR);
        frame();
        assertEquals("back with the strip open", 0, header.getTop());
    }

    /**
     * #631: a video viewer in a screen of its own, over the main screen's Reels tab with the strip
     * closed, keeps its header where Facebook put it. The strip is the main screen's.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aViewerInAScreenOfItsOwnKeepsItsHeaderWhileTheStripIsClosed() {
        ReelsStatusBar.statusBarForTests = BAR;
        TabBarScrollAway.mainScreenCreated(main);
        ((FbMainTabActivity) main).currentTab = new WatchTab();
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        HiddenStatusBar.topInset(content, BAR);
        assertTrue("the main screen's strip is closed", ReelsStatusBar.closed());

        Activity viewer = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout page = new FrameLayout(viewer);
        View header = new View(viewer);
        page.addView(header, new FrameLayout.LayoutParams(1080, 338, Gravity.TOP));
        viewer.setContentView(page);
        viewer.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        int[] at = new int[2];
        page.getLocationInWindow(at);
        assertTrue("the viewer's page starts under the status bar's height", at[1] < BAR);

        ReelsHeaderClear.headerMade(header);
        page.getViewTreeObserver().dispatchOnPreDraw();
        viewer.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));

        assertEquals(0, header.getTop());
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aReelsRowMadeWithTheStripOpenGetsTheRoomItClosesOver() throws Exception {
        ReelsStatusBar.statusBarForTests = BAR;
        FrameLayout page = new FrameLayout(main);
        View list = new View(main);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(1080, 1000, Gravity.TOP);
        at.topMargin = 200;
        page.addView(list, at);
        ((FrameLayout) content).addView(page, new FrameLayout.LayoutParams(1080, 1600, Gravity.TOP));
        layOut();
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        // Facebook pads Home for the status bar itself, so the strip can close over the Reels tab.
        assertEquals(BAR, HiddenStatusBar.topInset(content, BAR));
        assertEquals("on Home, the list and the strip it'll close over", 1000 + BAR, TabBarScrollAway.reelsListHeight());
        int setup = TabBarScrollAway.barSetup();

        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        HiddenStatusBar.topInset(content, BAR);
        assertEquals("closed, the list has that room itself", 1000, TabBarScrollAway.reelsListHeight());

        Settings.TRANSLUCENT_BARS.save(false);
        HiddenStatusBar.topInset(content, BAR);
        assertEquals("switch off, the list as it is", 1000, TabBarScrollAway.reelsListHeight());
        assertNotEquals("a height seen before isn't handed to these rows", setup, TabBarScrollAway.barSetup());
    }

    /**
     * #642 on a Xiaomi 13 (Android 14, 589, 2026-12-07): Facebook never padded the main screen for
     * the status bar there and drew no strip of its own, so nothing closed over the Reels tab and its
     * list stayed below the bar, 2252 tall from 104. Each row still got the room a closed strip would
     * free, 2356, so every reel ran 104 px past its list.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aStripFacebookNeverPadsForGivesTheRowsNoRoom() throws Exception {
        ReelsStatusBar.statusBarForTests = BAR;
        FrameLayout page = new FrameLayout(main);
        View list = new View(main);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(1080, 1000, Gravity.TOP);
        at.topMargin = 200;
        page.addView(list, at);
        ((FrameLayout) content).addView(page, new FrameLayout.LayoutParams(1080, 1600, Gravity.TOP));
        layOut();
        ShimmerTitleTest.appVisible(list, true);
        TabBarScrollAway.reelsList = new WeakReference<>(list);
        assertEquals("on Home, the list as it is", 1000, TabBarScrollAway.reelsListHeight());
        // A window not laid out behind the status bar hands Facebook no top inset to pad by.
        assertEquals(0, HiddenStatusBar.topInset(content, 0));
        assertEquals("padded by nothing, the list as it is", 1000, TabBarScrollAway.reelsListHeight());

        ((FbMainTabActivity) main).currentTab = new WatchTab();
        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        frame();
        assertFalse("nothing closed the strip", ReelsStatusBar.closed());
        assertEquals("on the Reels tab, the list as it is", 1000, TabBarScrollAway.reelsListHeight());
    }

    /** Facebook's strip behind the status bar, a plain view along the top of the content view. */
    private View strip() {
        View strip = new View(main);
        strip.setBackgroundColor(0xff242526);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, BAR);
        at.topMargin = -BAR;
        ((FrameLayout) content).addView(strip, at);
        return strip;
    }

    /** What Facebook's padding pass does with the top inset it's answered: the content and its strip. */
    private void padded(View strip, int top) {
        content.setPadding(content.getPaddingLeft(), top, content.getPaddingRight(), content.getPaddingBottom());
        FrameLayout.LayoutParams at = (FrameLayout.LayoutParams) strip.getLayoutParams();
        at.height = top;
        at.topMargin = -top;
        strip.setLayoutParams(at);
    }

    /**
     * #621 on the S22 (588, 2026-11-28): after a reel's video went full screen and back, Facebook
     * stopped padding the main screen for the status bar. The strip opened for Home and asked for
     * the window's insets, but Facebook never padded again, so the 0 it was answered on the Reels
     * tab stayed and Home's top bar sat under the status bar until Facebook restarted.
     */
    @Test
    public void thePaddingFacebookSkipsIsPutBackAsTheStripOpensAndCloses() {
        ReelsStatusBar.statusBarForTests = BAR;
        View strip = strip();
        content.setPadding(0, BAR, 0, 0);
        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        assertEquals(BAR, HiddenStatusBar.topInset(content, BAR));
        frame();

        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        padded(strip, HiddenStatusBar.topInset(content, BAR));
        frame();
        assertEquals("Facebook padded for the Reels tab itself", 0, content.getPaddingTop());
        String line = statusLine();
        assertFalse(line, line != null && line.contains(ReelsStatusBar.PUT_BACK));

        // Full screen and back: Facebook pads no more.
        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        frame();
        assertEquals("Home below the status bar again", BAR, content.getPaddingTop());
        assertEquals("the strip as tall as the bar", BAR, strip.getLayoutParams().height);
        assertEquals(-BAR, ((FrameLayout.LayoutParams) strip.getLayoutParams()).topMargin);
        assertFalse(ReelsStatusBar.closed());
        line = statusLine();
        assertTrue(line, line != null && line.contains(ReelsStatusBar.PUT_BACK + " 1"));

        ReelsTabBarHidden.tabShown(tabBar, new WatchTab());
        frame();
        assertEquals("the Reels tab up behind the status bar", 0, content.getPaddingTop());
        assertEquals(0, strip.getLayoutParams().height);
        assertTrue(ReelsStatusBar.closed());

        Settings.HIDE_STATUS_BAR.save(true);
        ReelsTabBarHidden.tabShown(tabBar, new FeedTab());
        frame();
        assertEquals("a bar Hide the status bar took away gets no room", 0, content.getPaddingTop());
    }

    private void frame() {
        content.getViewTreeObserver().dispatchOnPreDraw();
        layOut();
    }

    private void layOut() {
        main.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }
}
