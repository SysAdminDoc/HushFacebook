/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * A see-through status bar on the Reels tab (#466). With the tab bar at the bottom and See-through
 * bars on, the reel runs up behind the status bar, the time and the battery, instead of stopping
 * under the solid strip Facebook paints there. On the other tabs that strip is frosted from the top
 * bar ({@link TranslucentBars}, #507), but the Reels tab has no top bar and a reel's video is a
 * surface no frost can copy, so there the strip is closed: Facebook's padding for the status bar is
 * answered 0 on the main screen while the Reels tab shows ({@link HiddenStatusBar#topInset}), the
 * Reels page runs up to the top edge of the screen, and {@link ReelsHeaderClear} keeps the Reels
 * header below the status bar. Another tab, the switch off, the tabs at the top or Hushfacebook
 * paused open the strip again. Facebook only pads for the status bar again when the window's insets
 * are handed out, so each change asks for that once, from the tab bar as a tab shows and from the
 * see-through bars' frame pass for a switch flipped or a pause. The tab read belongs to one main
 * screen, and a new one starts over ({@link #mainScreenCreated}, #587). After a full-screen video
 * Facebook can stop padding at all, so a frame with no padding from Facebook since the ask puts it
 * back itself ({@link #putBack}, #621).
 */
public final class ReelsStatusBar {
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;
    static final String HOOK = "Reels under the status bar";
    /** Counted each time Facebook's strip behind the status bar is closed over the Reels tab. */
    static final String CLOSED = "Status bar strip opened over a reel";
    /** Counted each time the main screen's padding for the status bar is put back where Facebook skipped it (#621). */
    static final String PUT_BACK = "Status bar padding Facebook skipped put back";

    /** Whether the main screen shows the Reels tab, as the tab bar was last restyled for. */
    private static volatile boolean reels;
    /**
     * Whether the tab bar has been restyled for a tab yet. Facebook holds its first restyle back
     * as the app starts, so until then the tab is read off the main screen each frame.
     */
    private static volatile boolean told;
    /** Whether the strip is closed over the Reels tab now, as the main screen's padding was last answered. */
    private static volatile boolean closed;
    /** The state the window's insets were last asked again for, so each change asks once. */
    private static volatile boolean asked;
    /** The main screen the state above belongs to, and whether there's been one this process. */
    private static volatile WeakReference<Activity> screenRead = new WeakReference<>(null);
    private static volatile boolean seenScreen;
    /** The status bar's height, in place of the window's, for tests; -1 reads the window. */
    static volatile int statusBarForTests = -1;
    /** The camera cutout's height, in place of the window's, for tests; -1 reads the window. */
    static volatile int cutoutForTests = -1;
    /** Counted each time the Reels tab keeps the camera cutout's height with the status bar hidden (#745). */
    static final String BELOW_CAMERA = "Reels kept below the camera";
    /** The main screen's content view Facebook last padded for the status bar, and the top it was answered. */
    private static volatile WeakReference<View> padded = new WeakReference<>(null);
    private static volatile int lastAnswer = -1;
    /** Whether Facebook padded the main screen again since the window's insets were last asked for. */
    private static volatile boolean answered = true;
    /** The content view a frame is due to look at for a padding Facebook skipped, if any. */
    private static volatile WeakReference<View> looking = new WeakReference<>(null);
    /** How many frames that look waits for a status bar to show before it gives up. */
    static final int LOOK_FRAMES = 10;

    private ReelsStatusBar() {
    }

    /**
     * Whether the switches let the reel run under the status bar: See-through bars on, Tab bar at the
     * bottom on, nothing paused. The bottom switch is read itself, since it wins over the top one:
     * with the tabs moved down Facebook still names its top bar's entry for the title and the tabs,
     * so {@link TabBarScrollAway#tabsOnTop} reads true there (seen on the S22, 588).
     */
    static boolean wanted() {
        return Utils.settingsReady() && !Setting.isPaused() && Settings.TRANSLUCENT_BARS.get()
                && Settings.BOTTOM_TAB_BAR.get();
    }

    /**
     * Whether the switches keep the Reels tab below the camera cutout with the status bar hidden:
     * Hide the status bar and Keep reels below the camera on, nothing paused (#745).
     */
    static boolean cameraKept() {
        return Utils.settingsReady() && !Setting.isPaused() && Settings.HIDE_STATUS_BAR.get()
                && Settings.REELS_BELOW_CAMERA.get();
    }

    /**
     * The main screen's top inset once Hide the status bar has closed the strip, for [content]: the
     * camera cutout's height while the Reels tab shows and Keep reels below the camera is on, so the
     * reel stops below the notch or punch hole instead of running up under it (#745, from Reddit);
     * otherwise 0, the reel at the top edge as #466 asked. Also 0 where the window doesn't reach the
     * cutout, since Android keeps it below the camera there already. Each change of tab asks for
     * the insets again ({@link #refresh}), so Facebook pads the main screen for the tab it shows.
     */
    static int belowCamera(View content) {
        if (!reels || !cameraKept()) return 0;
        int cutout = cutout(content);
        if (cutout <= 0) return 0;
        HookStatus.invoked(FAMILY);
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, BELOW_CAMERA);
        return cutout;
    }

    /** How far the camera cutout reaches down into [view]'s window, in pixels, or 0 when it doesn't or Android can't say. */
    static int cutout(View view) {
        if (cutoutForTests >= 0) return cutoutForTests;
        WindowInsets insets = view.getRootWindowInsets();
        DisplayCutout cutout = insets == null ? null : insets.getDisplayCutout();
        return cutout == null ? 0 : Math.max(0, cutout.getSafeInsetTop());
    }

    /** Whether the strip behind the status bar is closed over the Reels tab now. */
    static boolean closed() {
        return closed;
    }

    /**
     * Called from {@link TabBarScrollAway#mainScreenCreated} as a new main screen [screen] is created:
     * the tab the last one showed isn't this one's (#587). Taking Facebook out of the recent apps with
     * the Reels tab open can leave its process running, and the next main screen opens on Home while
     * Facebook holds its first tab bar restyle back, so the strip stayed closed and Home ran up under
     * the status bar, as if it had gone full screen, until another tab was picked.
     */
    static void mainScreenCreated(@Nullable Activity screen) {
        if (screen != null) forgetTab(screen);
    }

    /** The state read for an earlier main screen goes, and [screen] is the one it's read for now. */
    private static void forgetTab(Activity screen) {
        boolean had = told || reels || closed || asked;
        screenRead = new WeakReference<>(screen);
        seenScreen = true;
        reels = false;
        told = false;
        closed = false;
        asked = false;
        padded = new WeakReference<>(null);
        lastAnswer = -1;
        answered = true;
        if (had) Logger.printDebug(() -> "Reels status bar: a new main screen, the tab the last one showed is forgotten");
    }

    /**
     * Called from {@link ReelsTabBarHidden#tabShown} each time Facebook restyles the tab bar [bar]
     * for the tab it shows, [tab]: the strip closes with the Reels tab and opens with the others.
     */
    static void tabShown(View bar, Object tab) {
        boolean was = reels;
        reels = StartTab.VIDEO.isTab(tab.getClass().getName());
        if (!told || was != reels) {
            boolean reelsNow = reels;
            // The switch and where the bar is laid out are told apart: a report read the switch's
            // false as the tabs sitting at the top while they were at the bottom (#724).
            Logger.printDebug(() -> {
                Boolean onTop = TabBarScrollAway.tabBarOnTop();
                return "Reels status bar: the tab bar shows " + tab.getClass().getName()
                        + (reelsNow ? ", the Reels tab" : "") + "; see-through " + Settings.TRANSLUCENT_BARS.get()
                        + ", Tab bar at the bottom switch " + Settings.BOTTOM_TAB_BAR.get() + ", tab bar laid out "
                        + (onTop == null ? "not seen yet" : onTop ? "at the top" : "at the bottom")
                        + ", paused " + Setting.isPaused();
            });
        }
        told = true;
        refresh(bar);
    }

    /**
     * Called from the see-through bars' frame pass over the main screen's [window]: a switch flipped
     * or a pause opens or closes the strip, and so does the tab the app started on.
     */
    static void frame(@Nullable View window) {
        if (!told) reels = TabBarScrollAway.onReelsTab();
        refresh(window);
    }

    /**
     * Asks [window]'s insets to be handed out again when the strip should close or open and hasn't
     * been asked to yet, so Facebook pads the main screen again. Once per change, so a build where
     * the padding isn't hooked never asks every frame.
     */
    static void refresh(@Nullable View window) {
        // Keep reels below the camera pads the Reels tab apart from the others too (#745).
        boolean now = reels && (wanted() || cameraKept());
        if (now == asked || window == null) return;
        asked = now;
        answered = false;
        window.getRootView().requestApplyInsets();
        Logger.printDebug(() -> "Reels status bar: the strip " + (now ? "closes" : "opens") + " as the window's insets come again");
        lookNextFrame();
    }

    /**
     * Looks on the frames after the insets were asked for whether Facebook padded the main screen
     * again, and puts the padding back itself when it didn't ({@link #putBack}).
     */
    private static void lookNextFrame() {
        View content = padded.get();
        if (content == null || looking.get() == content) return;
        looking = new WeakReference<>(content);
        ViewTreeObserver observer = content.getViewTreeObserver();
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            private int frames;

            @Override
            public boolean onPreDraw() {
                boolean done = true;
                try {
                    done = putBack(content) || ++frames >= LOOK_FRAMES;
                } catch (Throwable failure) {
                    HookStatus.threw(FAMILY, HOOK, failure);
                } finally {
                    if (done) {
                        if (looking.get() == content) looking = new WeakReference<>(null);
                        ViewTreeObserver live = content.getViewTreeObserver();
                        if (live.isAlive()) live.removeOnPreDrawListener(this);
                    }
                }
                return true;
            }
        });
    }

    /**
     * After a full-screen video and back, Facebook stopped padding the main screen for the status
     * bar each time the window's insets were handed out, so the strip closed over the Reels tab
     * stayed closed on Home and its top bar sat under the status bar until Facebook restarted (#621,
     * S22, 588). On the frame after the insets were asked for, when Facebook hasn't padded [content]
     * and its top is still the one last answered, it gets the padding the strip wants now, and
     * Facebook's strip view the same height, as Facebook's own padding pass sizes them. True once
     * there's nothing left to look for, false to look again next frame for a status bar not back yet.
     */
    static boolean putBack(View content) {
        if (answered || HiddenStatusBar.on()) return true;
        Activity screen = screenRead.get();
        Window window = screen == null ? null : screen.getWindow();
        if (window == null || !content.isAttachedToWindow() || content.getRootView() != window.peekDecorView()) return true;
        boolean close = reels && wanted();
        if (close != asked) return true;
        int bar = statusBar(content);
        if (bar <= 0) return false;
        int top = close ? 0 : bar;
        int was = lastAnswer;
        // Padded since by someone else, as Facebook does where the patch's hook doesn't hear it.
        if (was < 0 || content.getPaddingTop() != was) return true;
        closed = close;
        if (was == top) return true;
        View strip = stripIn(content, was);
        content.setPadding(content.getPaddingLeft(), top, content.getPaddingRight(), content.getPaddingBottom());
        if (strip != null) {
            FrameLayout.LayoutParams at = (FrameLayout.LayoutParams) strip.getLayoutParams();
            at.height = top;
            at.topMargin = -top;
            strip.setLayoutParams(at);
        }
        lastAnswer = top;
        HookStatus.invoked(FAMILY);
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, PUT_BACK);
        boolean stripFound = strip != null;
        Logger.printDebug(() -> "Reels status bar: Facebook didn't pad the main screen as the strip " + (close ? "closed" : "opened")
                + ", so its " + was + " px went back to " + top + (stripFound ? ", its strip too" : ", with no strip found"));
        return true;
    }

    /**
     * Facebook's strip behind the status bar in [content]: a plain view across the top whose
     * background is a color, [height] tall and pulled up above the content by as much.
     */
    @Nullable
    static View stripIn(View content, int height) {
        if (!(content instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) content;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof ViewGroup || !(child.getBackground() instanceof ColorDrawable)
                    || !(child.getLayoutParams() instanceof FrameLayout.LayoutParams)) {
                continue;
            }
            FrameLayout.LayoutParams at = (FrameLayout.LayoutParams) child.getLayoutParams();
            if (at.width == ViewGroup.LayoutParams.MATCH_PARENT && at.height == height && at.topMargin == -height
                    && (at.gravity & Gravity.VERTICAL_GRAVITY_MASK) != Gravity.BOTTOM) {
                return child;
            }
        }
        return null;
    }

    /**
     * The main screen's answer for the top inset [top] Facebook pads [content] by, once Hide the
     * status bar hasn't closed the strip already: 0 while the Reels tab shows and the switches let
     * the reel run under the status bar, otherwise [top]. A window over the main screen, a sheet or
     * a dialog, keeps its own padding.
     */
    static int topInset(int top, @Nullable Activity screen, View content) {
        Window window = screen == null ? null : screen.getWindow();
        if (window == null || !TranslucentBars.MAIN_SCREEN.equals(screen.getClass().getName())
                || content.getRootView() != window.peekDecorView()) {
            return top;
        }
        // A build without the start tab's hook never reports a new main screen, so a main screen
        // other than the one the state was read for is one here, once there's been one (#587).
        if (screenRead.get() != screen) {
            if (seenScreen) {
                forgetTab(screen);
            } else {
                screenRead = new WeakReference<>(screen);
                seenScreen = true;
            }
        }
        boolean close = reels && wanted();
        if (close != closed) {
            Logger.printDebug(() -> "Reels status bar: Facebook's " + top + " px for the status bar answered "
                    + (close ? "0" : "as it is"));
        }
        closed = close;
        if (!close) return top;
        HookStatus.invoked(FAMILY);
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, CLOSED);
        return 0;
    }

    /**
     * Facebook's padding pass for the status bar was answered [top] for [content], so that's the
     * padding it gives it. Kept for the main screen's own content view, so a frame can tell whether
     * Facebook padded it again after the insets were asked for ({@link #putBack}). Never throws.
     */
    static void padding(View content, @Nullable Activity screen, int top) {
        try {
            Window window = screen == null ? null : screen.getWindow();
            if (window == null || !TranslucentBars.MAIN_SCREEN.equals(screen.getClass().getName())
                    || content.getRootView() != window.peekDecorView()) {
                return;
            }
            padded = new WeakReference<>(content);
            lastAnswer = Math.max(0, top);
            answered = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The strip isn't closed for the Reels tab: Hide the status bar closed it itself with the bar
     * gone, or the switches leave it open. Either way the Reels header needn't make room for a bar.
     */
    static void notClosed() {
        closed = false;
    }

    /**
     * How tall the status bar over [view] is while it shows, in pixels, or 0 when it's gone or
     * Android can't say.
     */
    static int statusBar(View view) {
        if (statusBarForTests >= 0) return statusBarForTests;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0;
        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null || !insets.isVisible(WindowInsets.Type.statusBars())) return 0;
        return insets.getInsets(WindowInsets.Type.statusBars()).top;
    }

    /**
     * How much taller the Reels list [list] gets once the strip closes over it: the room between
     * the top of the window and the list's top, up to the status bar's height, while the strip is
     * open and the switches will close it on the Reels tab; 0 otherwise. The strip only exists once
     * Facebook's padding pass has padded this main screen by the status bar ({@link #lastAnswer}):
     * where the window isn't laid out behind the status bar, that pass never runs or answers 0, and
     * the room counted anyway ran every row past its list (#642, Xiaomi 13 on Android 14: a list of
     * 2252 from 104, rows made 2356, each caption cut off at the bottom).
     */
    static int roomAbove(View list) {
        if (closed || !wanted() || lastAnswer <= 0) return 0;
        int bar = statusBar(list);
        if (bar <= 0) return 0;
        int[] at = new int[2];
        list.getLocationInWindow(at);
        return Math.max(0, Math.min(at[1], bar));
    }

    static void resetForTests() {
        reels = false;
        told = false;
        closed = false;
        asked = false;
        screenRead = new WeakReference<>(null);
        seenScreen = false;
        statusBarForTests = -1;
        cutoutForTests = -1;
        padded = new WeakReference<>(null);
        lastAnswer = -1;
        answered = true;
        looking = new WeakReference<>(null);
    }
}
