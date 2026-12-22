/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.Insets;
import android.os.SystemClock;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * #750, S22 590 2026-12-21: Facebook works the tab bar's height out as the screen's configuration
 * changes. Back from the picture-in-picture window that ran before the window's insets held the
 * navigation bar again, so the bar was 158 high in place of 200 and stood on the gesture bar until
 * another tab was opened. It's worked out again once the insets are back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class BarAfterWindowTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int GESTURE_BAR = 42;

    public static final class Floating extends Activity {
        boolean inWindow;

        @Override
        public boolean isInPictureInPictureMode() {
            return inWindow;
        }
    }

    private final Object controller = new Object();
    private final List<Object> fitted = new ArrayList<>();
    private Consumer<Object> fits;
    private Floating screen;

    @Before
    public void start() {
        SystemClock.sleep(60_000);
        HookStatus.clear();
        screen = Robolectric.buildActivity(Floating.class).setup().get();
        screen.setContentView(new FrameLayout(screen));
        TabBarScrollAway.mainScreen = new WeakReference<>(screen);
        fits = BarAfterWindow.fits;
        // Facebook's update runs the hook at its top each time.
        BarAfterWindow.fits = bar -> {
            fitted.add(bar);
            BarAfterWindow.sized(bar);
        };
        navigationBar(GESTURE_BAR);
    }

    @After
    public void restore() {
        PauseForTests.resume();
        BarAfterWindow.fits = fits;
        RoundedTabBar.insetsForTests = null;
        TabBarScrollAway.mainScreen = new WeakReference<>(null);
        HookStatus.clear();
    }

    private static void navigationBar(int height) {
        RoundedTabBar.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, height)).build();
    }

    private void frame() {
        screen.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
    }

    private void opensTheWindow() {
        BarAfterWindow.sized(controller);
        screen.inWindow = true;
        navigationBar(0);
        BarAfterWindow.sized(controller);
        frame();
    }

    @Test
    public void theBarIsSizedAgainOnceTheNavigationBarIsBack() {
        opensTheWindow();
        assertTrue("the bar was sized again in the window", fitted.isEmpty());
        // The configuration change on the way back, the insets still the window's.
        screen.inWindow = false;
        BarAfterWindow.sized(controller);
        frame();
        assertTrue("the bar was sized again for the same insets", fitted.isEmpty());
        navigationBar(GESTURE_BAR);
        frame();
        assertEquals(List.of(controller), fitted);
        frame();
        frame();
        assertEquals("the bar was sized more than once", 1, fitted.size());
        boolean counted = false;
        for (String line : HookStatus.report()) {
            counted |= line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":") && line.contains(BarAfterWindow.FITTED + " 1");
        }
        assertTrue(String.valueOf(HookStatus.report()), counted);

        // The next window is watched like the first.
        opensTheWindow();
        screen.inWindow = false;
        navigationBar(GESTURE_BAR);
        frame();
        assertEquals("the bar wasn't sized again after the second window", 2, fitted.size());
    }

    @Test
    public void aBarFacebookSizedRightIsLeftAlone() {
        opensTheWindow();
        screen.inWindow = false;
        navigationBar(GESTURE_BAR);
        BarAfterWindow.sized(controller);
        frame();
        SystemClock.sleep(BarAfterWindow.WAIT_MS + 1);
        frame();
        // Long after the window, a navigation bar that grows is Facebook's to handle.
        navigationBar(3 * GESTURE_BAR);
        frame();
        assertTrue("a bar with its height was sized again", fitted.isEmpty());
    }

    @Test
    public void withNoWindowNothingIsWatched() {
        navigationBar(0);
        BarAfterWindow.sized(controller);
        navigationBar(GESTURE_BAR);
        frame();
        assertTrue("the bar was sized again with no window before", fitted.isEmpty());
    }

    @Test
    public void pausedTheBarStaysFacebooks() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        opensTheWindow();
        screen.inWindow = false;
        navigationBar(GESTURE_BAR);
        frame();
        assertTrue("the bar was sized again while paused", fitted.isEmpty());
    }
}
