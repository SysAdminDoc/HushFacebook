/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Built on SysAdminDoc/HushGram's Burn-in guard (GPL-3.0).
 */
package app.morphe.extension.facebook.reels;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.stories.StorySeenButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Burn-in guard (#288), HushGram's ported to Facebook: keeps a reel's fixed controls from sitting on
 * the same pixels of an OLED screen for hours.
 *
 * <p>The Reels screen: the window in front has focus, and its largest shown video surface, a
 * TextureView or SurfaceView, shows over at least {@link #REELS_SHARE} of it ({@link #reelOf}).
 * Facebook's views carry no ids to know a reel by, and the Reels tab and a reel or video opened full
 * screen are built differently, but each plays on one surface that fills the screen. A reel takes
 * about 87% of an S22's window with the tab bar showing, a tall video in the feed about 58% and a
 * landscape one about 26%. A video opened from the feed plays on a page of Facebook's full-screen
 * viewer sized to the video, so a wide one there is small too, but its page is the screen's size
 * ({@link #onAFullPage}, #370). In the story viewer the story's own layers, the views about the size
 * of the window, stay bright with everything in them, a video under them or not ({@link #pictures}):
 * a photo story plays on no surface at all (#401), and a note's bubble sits on a layer over the
 * story, its song's video included (#523). So does what sits between the story's header and its
 * reply bar ({@link #spareTheMiddle}): 588 lays a note's parts out beside the layers rather than in
 * one, and only the header, the reply bar and the tap zones dim (#523). Facebook's camera and story editor
 * fill the screen with a preview too, and their shutter and tools are never dimmed ({@link #camera}).
 *
 * <p>The dim: once the Reels screen has gone the Dim after choice ({@link BurnInWait}) without a
 * touch, what shows beside the video is drawn at the Dim to share ({@link #level}, {@link #IDLE_LEVEL}
 * when it's blank) of what Facebook draws it at, and the next touch brings it back. With Smooth fade
 * on ({@link #fade}) it eases down over {@link #FADE_DIM_MS} and back up over {@link #FADE_BACK_MS},
 * unless the phone's animations are off; leaving the Reels screen still brings it back at once. Going up from each shown surface to the content frame, the
 * shown views at each level that hold no surface are dimmed: the reel's buttons, author and caption,
 * the top bar and the tab bar. A surface's own branch never is, so a reel the pager holds ready
 * beside the one playing isn't dimmed whole. Only alpha changes, so a dimmed button still takes its
 * tap. A finger held on the screen counts as a touch until it lifts. Hushfacebook's own buttons on the
 * window's decor view, outside the content frame, dim with them: the story eye ({@link #overlay}).
 *
 * <p>What a touch is: a finger going down on something that takes taps other than the video itself
 * ({@link #quietAt}), or moving as a swipe does. A tap on the video (to pause or play, a double tap
 * to like) leaves the controls dimmed and the wait running, unless Tap the video to bring them back is
 * on ({@link #tapBrings}, #523): then a tap on the video while dimmed brings them back and Facebook gets
 * a cancel in place of its lift, so the video doesn't pause. With Stay dim when I tap on ({@link
 * #stayDim}), no finger on the Reels screen is a touch, swipes to the next reel included: the wait
 * runs from arriving on Reels, and once dimmed the controls stay dimmed until you leave it.
 *
 * <p>The shift moves the window's content around a small square, {@link #STEP_DP} at a time, every
 * {@link #SHIFT_EVERY_MS}. It's one view's translation, the content frame's, which Facebook doesn't
 * animate, where each control's would be fought over with Facebook's own animations. A window the
 * screen under it shows through, the story viewer's, is never moved ({@link #seeThrough}, #369).
 *
 * <p>Both run only on the Reels screen, with the choice on, Hushfacebook not paused and the activity
 * in front. While guarding, a look that doesn't find the Reels screen is made again {@link
 * #SETTLE_MS} later before it counts as leaving, since a swipe between reels shows half of each for
 * a moment. Anywhere else nothing dims and the content goes back where it was. A view whose alpha,
 * or a content frame whose translation, something else changed after Hushfacebook wrote it is left
 * the way that left it. The window getting focus back counts as a touch, so coming back from the
 * settings or another screen doesn't land on dimmed controls.
 *
 * <p>No layout listener runs for nothing: with the choice off an activity gets only a window focus
 * listener, which hears the choice turned on once the settings close. While it's on, a layout asks
 * for a look at most every {@link #LOOK_MS}, and while the controls are dimmed a look comes every
 * {@link #KEEP_MS} to dim what Facebook brought back on its own. A draw listener dims a dimmed view
 * again before the frame that would show Facebook's alpha ({@link #redim}), and a layout while dimmed
 * dims what it brought in at once, so a reel scrolled to is dimmed before its first frame.
 */
public final class BurnInGuard {
    private static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    /** The share of Facebook's own opacity the controls dim to with Dim to left blank. */
    static final float IDLE_LEVEL = 0.25f;
    /** Dim to's least and most percent, and the one a blank row stands for: {@link #IDLE_LEVEL}'s (#523). */
    public static final int MIN_LEVEL = 0;
    public static final int MAX_LEVEL = 100;
    public static final int DEFAULT_LEVEL = 25;
    /** With Smooth fade on, how long the controls take to dim, and to come back (#523). */
    static final long FADE_DIM_MS = 600L;
    static final long FADE_BACK_MS = 250L;
    /** How often a Smooth fade steps, about one frame. */
    static final long FADE_FRAME_MS = 16L;
    /** A step later than this after the last one moves the fade on by one frame only. */
    static final long FADE_GAP_MS = 50L;
    /**
     * The least share of the window the largest video surface shows over on the Reels screen, and of
     * the video a view that takes taps covers for a tap on it to be a tap on the video.
     */
    static final float REELS_SHARE = 0.7f;
    /** The least share of a full-screen viewer's page on the screen for it to have settled there. */
    static final float PAGE_SHOWN = 0.95f;
    /** The package of Facebook's camera and story editor screens (585: InspirationCameraActivity). */
    static final String CAMERA_PACKAGE = "com.facebook.inspiration.";
    /** How long the content stays in one place. */
    static final long SHIFT_EVERY_MS = 120_000L;
    static final float STEP_DP = 2f;
    /** The most often a layout asks for a look. */
    static final long LOOK_MS = 250L;
    /**
     * How often a pass looks again while the controls are dimmed, for an alpha Facebook put back on
     * its own with no layout to say so. A look that finds nothing changed writes nothing.
     */
    static final long KEEP_MS = 1_000L;
    /**
     * How long a look that doesn't find the Reels screen waits for a second one before it counts as
     * leaving: mid-swipe, half of each reel shows and neither fills the screen.
     */
    static final long SETTLE_MS = 600L;
    /** The most views looked at in one search, so a strange tree can't make a long one. */
    static final int MAX_VIEWS = 4000;
    /**
     * How far inside a story's picture its header may start, or its reply bar end, and still count as
     * that edge's band ({@link #spareTheMiddle}).
     */
    static final float BAND_SLACK_DP = 16f;
    /** The views the Debug report's story lines name from each of kept and dimmed, biggest first. */
    static final int REPORT_VIEWS = 16;

    /** Where the content goes, in steps: where Facebook put it, then once around it. */
    private static final int[][] PLACES = {
            {0, 0}, {1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}
    };

    static final String COUNT_DIMMED = "Reels controls dimmed while idle";
    static final String COUNT_SHIFTED = "Reels screen moved a step";
    static final String COUNT_QUIET = "Reels tap on the video left the controls dimmed";
    static final String COUNT_STAY_DIM = "Reels touch left the controls dimmed (Stay dim when I tap)";
    static final String COUNT_TAP_BACK = "Reels tap on the video brought the controls back (Tap the video to bring them back)";

    /** The application this process's callbacks went on, so a second start adds none. */
    private static WeakReference<Application> watching = new WeakReference<>(null);
    private static final Map<Window, Boolean> WRAPPED = new WeakHashMap<>();
    /** Views this class dimmed: the alpha they had, then the alpha written here. */
    private static final Map<View, float[]> DIMMED = new WeakHashMap<>();
    /** Content views this class moved: the [x, y] they had, then the [x, y] written here. */
    private static final Map<View, float[]> MOVED = new WeakHashMap<>();
    /** Hushfacebook's own buttons put on a window's decor view ({@link #overlay}). Main thread. */
    private static final Map<View, Boolean> OVERLAYS = new WeakHashMap<>();
    private static final Runnable TICK = BurnInGuard::tick;
    private static final Focus FOCUS = new Focus();
    private static final Layout LAYOUT = new Layout();
    private static final Draw DRAW = new Draw();

    /**
     * The Debug report's look at the story viewer (#523): what the last dim pass there kept bright and
     * what it dimmed, each view by class, resource name, box, share of the window, and whether it
     * takes taps. Recorded only while Debug logging is on. No text or description on the screen is
     * read.
     */
    public static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override public String title() { return "BURN-IN GUARD"; }
        @Override public List<String> lines() { return report(SystemClock.elapsedRealtime()); }
        @Override public boolean isAppState() { return true; }
    };
    /** The story viewer's last dim pass, as the report writes it, or null before one. */
    private static volatile List<String> storyLayout;
    private static volatile long storyLayoutAt;

    private static Handler handler;
    /** The activity in front, the one every pass looks at. */
    private static WeakReference<Activity> front = new WeakReference<>(null);
    /** The activity in front lets the screen under it show through ({@link #seeThrough}). */
    private static boolean frontSeeThrough;
    /** The activity in front is the story viewer ({@link StorySeenButton#isViewer}). */
    private static boolean frontStory;
    /** The decor view whose observer has the listeners. */
    private static WeakReference<View> observed = new WeakReference<>(null);
    private static boolean layoutWatched;
    /** When a finger last touched the screen. */
    private static long touchedAt;
    /** A finger is on the screen: holding still is still a touch, and the wait starts when it lifts. */
    private static boolean fingerDown;
    /** The last pass found the Reels screen with the choice on. */
    private static boolean guarding;
    /** The last pass dimmed the controls, and nothing has brought them back since. */
    private static boolean dimming;
    /** How far into the dim the controls are: 0 up, 1 all the way to Dim to's share. */
    private static float depth;
    /** A Smooth fade is running: {@link #FADE_STEP} is posted. */
    private static boolean fading;
    /** The depth the fade running now set out from, and the one it's heading to. */
    private static float fadeFrom, fadingTo;
    /** How long the fade running now takes, how far into it the steps are, and when the last one ran. */
    private static long fadeMs, fadeRan, fadeStepAt;
    private static final Runnable FADE_STEP = BurnInGuard::fadeStep;
    /** The finger now down went down on the video itself, and hasn't swiped. */
    private static boolean quiet;
    /** Where on the screen that finger went down. */
    private static float quietX, quietY;
    /** That finger went down while the controls were dimmed, with Tap the video to bring them back on. */
    private static boolean tapBack;
    /** When the next timed pass is due, or -1 when none is. */
    private static long tickAt = -1L;
    /** When a look made while guarding first didn't find the Reels screen, or -1 while none has. */
    private static long doubtSince = -1L;

    private BurnInGuard() {
    }

    /** From the settings entry's application hook, in the main process, with Clean up Reels in the build. */
    public static synchronized void install(Context context) {
        try {
            if (!(context instanceof Application)) return;
            Application application = (Application) context;
            if (watching.get() == application) return;
            application.registerActivityLifecycleCallbacks(new Lifecycle());
            watching = new WeakReference<>(application);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "burn-in guard start", failure);
        }
    }

    /**
     * From where Hushfacebook adds a button of its own to a window's decor view, beside the content
     * frame, where the dim's walk up from the video never reaches: the story eye. While it shows on
     * the window in front it dims and comes back with Facebook's controls. Main thread.
     */
    public static void overlay(View view) {
        OVERLAYS.put(view, Boolean.TRUE);
    }

    /** The choice now: off until the settings are read and while Hushfacebook is paused. */
    static BurnInMode mode() {
        if (!Utils.settingsReady() || Setting.isPaused()) return BurnInMode.OFF;
        BurnInMode mode = Settings.BURN_IN_GUARD.get();
        return mode == null ? BurnInMode.OFF : mode;
    }

    /** How long the screen goes untouched before the controls dim: the Dim after choice. */
    static long idleAfter() {
        BurnInWait wait = Settings.BURN_IN_WAIT.get();
        return (wait == null ? BurnInWait.FIVE_SECONDS : wait).millis;
    }

    /** Stay dim when I tap: no finger on the Reels screen brings the controls back. Off while paused. */
    static boolean stayDim() {
        return Settings.BURN_IN_STAY_DIM.get();
    }

    /** Tap the video to bring them back: a tap on the video while dimmed is a touch, kept from Facebook (#523). */
    static boolean tapBrings() {
        return Settings.BURN_IN_TAP_BACK.get();
    }

    /** The Dim to percent typed as [saved], held to 0 to 100: 25 when it's blank or not a number. */
    public static int levelPercent(@Nullable String saved) {
        return TranslucentBars.percent(saved, MIN_LEVEL, MAX_LEVEL, DEFAULT_LEVEL);
    }

    /** The share of Facebook's own opacity the controls dim to: the Dim to choice. */
    static float level() {
        int percent = levelPercent(Settings.BURN_IN_LEVEL.get());
        return percent == DEFAULT_LEVEL ? IDLE_LEVEL : percent / 100f;
    }

    /** Smooth fade: the controls ease down and back up rather than changing in one frame. */
    static boolean fade() {
        return Settings.BURN_IN_FADE.get();
    }

    /** The place the content is in at [now], in steps of {@link #STEP_DP}. */
    static int[] placeAt(long now) {
        return PLACES[(int) ((now / SHIFT_EVERY_MS) % PLACES.length)];
    }

    /** As [activity] comes to the front: listens to it and looks once. */
    static void resumed(Activity activity) {
        try {
            leave();
            front = new WeakReference<>(activity);
            toldVerdict = null;
            frontSeeThrough = seeThrough(activity);
            frontStory = StorySeenButton.isViewer(activity);
            View decor = activity.getWindow() == null ? null : activity.getWindow().peekDecorView();
            if (decor == null) return;
            ViewTreeObserver observer = decor.getViewTreeObserver();
            if (!observer.isAlive()) return;
            observer.addOnWindowFocusChangeListener(FOCUS);
            observed = new WeakReference<>(decor);
            // A window that already has focus hears no change, so Back to Clean mode is told now.
            if (decor.hasWindowFocus()) ReelCleanReturn.focused(true);
            touchedAt = SystemClock.uptimeMillis();
            fingerDown = false;
            pass();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "burn-in guard watch", failure);
        }
    }

    /** As [activity] leaves the front: puts back what it changed and takes its listeners off. */
    static void paused(Activity activity) {
        try {
            if (front.get() == activity) leave();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "burn-in guard release", failure);
        }
    }

    private static void leave() {
        Activity activity = front.get();
        ReelFitPinch.restoreDetails();
        if (activity != null) ReelCleanReturn.focused(false);
        putBack();
        if (activity != null) place(activity, false, 0L);
        watchLayouts(false);
        View decor = observed.get();
        if (decor != null && decor.getViewTreeObserver().isAlive()) {
            decor.getViewTreeObserver().removeOnWindowFocusChangeListener(FOCUS);
        }
        observed = new WeakReference<>(null);
        front = new WeakReference<>(null);
        guarding = false;
        fingerDown = false;
        quiet = false;
        doubtSince = -1L;
        schedule(Long.MAX_VALUE);
    }

    /**
     * Looks at the activity in front: dims or brings back its controls, moves its content or puts it
     * back, and asks for a pass at the moment either next changes, since nothing lays out on its own
     * while a reel just plays.
     */
    static void pass() {
        Activity activity = front.get();
        if (activity == null) return;
        try {
            Window window = activity.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            BurnInMode mode = mode();
            // The exit button and the action row need the reel page even with the guard off.
            boolean buttons = CleanExitSpot.faintOn() || ReelButtonRow.enabled();
            watchLayouts(mode != BurnInMode.OFF || buttons);
            long now = SystemClock.uptimeMillis();
            List<View> surfaces = (mode == BurnInMode.OFF && !buttons) || decor == null || camera(activity)
                    ? Collections.<View>emptyList() : playing(decor);
            View reel = decor == null ? null : reelOf(decor, surfaces);
            if (buttons && reel != null && !frontStory) CleanExitSpot.sawReel(reel);
            boolean on = mode != BurnInMode.OFF && reel != null;
            if (!on && guarding && mode != BurnInMode.OFF && decor != null) {
                // Mid-swipe, or a moment without focus: what's dimmed stays so, and a second look decides.
                if (doubtSince < 0L) doubtSince = now;
                if (now - doubtSince < SETTLE_MS) {
                    schedule(doubtSince + SETTLE_MS);
                    return;
                }
            }
            doubtSince = -1L;
            if (mode != BurnInMode.OFF && decor != null) tellVerdict(activity, decor, surfaces, reel);
            if (on) {
                watch(window);
                // Coming onto the Reels screen starts the wait.
                if (!guarding) touchedAt = now;
            }
            guarding = on;
            long wait = idleAfter();
            boolean dim = on && !fingerDown && now - touchedAt >= wait;
            if (dim) {
                if (!dimming) {
                    dimming = true;
                    if (fade() && animatorsOn()) {
                        fadeTo(1f, FADE_DIM_MS);
                    } else {
                        stopFade();
                        depth = 1f;
                    }
                }
                dimAll(decor, surfaces);
            } else if (on) {
                undim();
            } else {
                // Off the Reels screen: back at once, not faded in over what's there now.
                putBack();
            }
            boolean shifting = on && mode == BurnInMode.DIM_AND_SHIFT && !frontSeeThrough;
            place(activity, shifting, now);
            long next = !on || fingerDown ? Long.MAX_VALUE : dim ? now + KEEP_MS : touchedAt + wait;
            schedule(Math.min(next,
                    shifting ? (now / SHIFT_EVERY_MS + 1) * SHIFT_EVERY_MS : Long.MAX_VALUE));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "burn-in guard", failure);
            try {
                putBack();
                place(activity, false, 0L);
            } catch (Throwable again) {
                HookStatus.threw(FAMILY, "burn-in guard put back", again);
            }
        }
    }

    /** Whether [activity] is Facebook's camera or story editor, whose full-screen picture is a preview. */
    static boolean camera(Activity activity) {
        return activity.getClass().getName().startsWith(CAMERA_PACKAGE);
    }

    /**
     * Whether [activity]'s window lets the screen under it show through, as the story viewer's does
     * (585: StoryViewerActivity's theme is translucent on a clear background). Moved a step, its
     * content would uncover a strip of the feed beneath along one edge (#369), so it's never moved.
     */
    static boolean seeThrough(Activity activity) {
        TypedArray style = activity.obtainStyledAttributes(new int[]{android.R.attr.windowIsTranslucent});
        try {
            return style.getBoolean(0, false);
        } finally {
            style.recycle();
        }
    }

    /** The video the Reels screen in [decor] plays, or null when [decor] isn't showing it. */
    @Nullable
    static View reelOf(View decor) {
        return reelOf(decor, playing(decor));
    }

    /**
     * What a pass keeps bright in [decor]: its shown video surfaces, and in the story viewer the
     * story's layers as well ({@link #pictures}), whether a video fills the screen or not: a note
     * story's bubble sits on a layer over its song's video (#523). Surfaces come first, so the
     * video still answers {@link #reelOf} when a layer is no bigger.
     */
    private static List<View> playing(View decor) {
        List<View> found = surfaces(decor);
        if (!frontStory) return found;
        for (View picture : pictures(decor)) {
            if (!found.contains(picture)) found.add(picture);
        }
        return found;
    }

    /**
     * The deepest shown views in [decor]'s content frame each the size of at least {@link
     * #REELS_SHARE} of the window, with no shown child that is: on a story, the layers that draw the
     * photo or video and the ones over it holding the story's own text, stickers and buttons, which
     * stay bright with all they hold ({@link #dimAll}) (585 on an S22: a 1080x1920 media frame in a
     * 1080x2316 window, with the header, the tap zones and the reply bar beside it).
     * Size rather than the part on the screen, so the photo the pager holds ready beside the one
     * showing keeps its branch bright, as a reel's surface does. Looks at no more than {@link
     * #MAX_VIEWS} views.
     */
    private static List<View> pictures(View decor) {
        List<View> found = new ArrayList<>();
        View content = decor.findViewById(android.R.id.content);
        long least = (long) Math.ceil(REELS_SHARE * decor.getWidth() * decor.getHeight());
        if (content == null || least <= 0L) return found;
        ArrayDeque<View> pending = new ArrayDeque<>();
        pending.add(content);
        int seen = 0;
        while (!pending.isEmpty() && seen++ < MAX_VIEWS) {
            View view = pending.poll();
            boolean deeper = false;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View child = group.getChildAt(i);
                    if (child.getVisibility() == View.VISIBLE && (long) child.getWidth() * child.getHeight() >= least) {
                        pending.add(child);
                        deeper = true;
                    }
                }
            }
            if (!deeper && view != content) found.add(view);
        }
        return found;
    }

    /**
     * The largest of [surfaces] (the shown ones in [decor]) by the part of it on the screen, when the
     * window has focus and that part is at least {@link #REELS_SHARE} of the window or it plays on a
     * full-screen viewer's page ({@link #onAFullPage}). Null otherwise.
     */
    @Nullable
    private static View reelOf(View decor, List<View> surfaces) {
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (surfaces.isEmpty() || width <= 0 || height <= 0 || !decor.hasWindowFocus()) return null;
        View largest = largestShown(decor, surfaces);
        if (largest == null) return null;
        return fills(largest, decor) || onAFullPage(largest, decor) ? largest : null;
    }

    /** The reason Debug logging last got from {@link #tellVerdict}, or null since the screen came to the front. */
    private static String toldVerdict;

    /**
     * With Debug logging on, says why the screen in front is or isn't the Reels screen, once each
     * time the reason changes (#642): a reel that never dims on someone's phone then says which test
     * it missed. Only view classes, ids and sizes are read, never what the screen says. A pass that
     * waits out a swipe returns before this, so a swipe from reel to reel logs nothing.
     */
    private static void tellVerdict(Activity activity, View decor, List<View> surfaces, @Nullable View reel) {
        if (!Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
        View[] seen = new View[3];
        String reason = verdict(decor, surfaces, reel, seen);
        if (reason.equals(toldVerdict)) return;
        toldVerdict = reason;
        String screen = activity.getClass().getSimpleName();
        String views = judgedOn(decor, seen);
        Logger.printDebug(() -> "Burn-in guard on " + screen + ": " + reason + "; " + views);
    }

    /**
     * Why [decor] is or isn't the Reels screen, given the pass's [surfaces] and the [reel] it found.
     * The answer stays the same while nothing changes. [seen] gets the video it was judged on, then
     * that video's page and the list the page is on when it has one.
     */
    static String verdict(View decor, List<View> surfaces, @Nullable View reel, View[] seen) {
        if (surfaces.isEmpty()) return "no video plays";
        if (!decor.hasWindowFocus()) return "the window has no focus";
        View largest = largestShown(decor, surfaces);
        if (largest == null) return "no video shows";
        seen[0] = largest;
        View[] found = new View[2];
        int page = pageCheck(largest, decor, found);
        seen[1] = found[0];
        seen[2] = found[1];
        long share = Math.round(REELS_SHARE * 100);
        if (reel != null) {
            return fills(reel, decor) ? "Reels screen, the video fills " + share + "% of the window or more"
                    : found[1] != null && reelsList(found[1]) ? "Reels screen, the video is on a row of the Reels list"
                    : "Reels screen, the video is on a full-screen page";
        }
        switch (page) {
            case NO_PAGER:
                return "not the Reels screen, the video fills under " + share + "% of the window with no list above it";
            case PAGE_SIZE:
                return "not the Reels screen, the video's page isn't its list's size";
            case PAGER_HIDDEN:
                return "not the Reels screen, the video's list shows on under " + share + "% of the window";
            case PAGE_MOVING:
                return "not the Reels screen, the video's page isn't settled on the screen";
            default:
                return "not the Reels screen";
        }
    }

    /** What {@link #verdict} judged [decor] on: the views in [seen], the window, and the Reels list's id. */
    static String judgedOn(View decor, View[] seen) {
        long window = (long) decor.getWidth() * decor.getHeight();
        StringBuilder text = new StringBuilder();
        if (seen[0] != null) text.append("video ").append(describe(seen[0], window)).append(", ");
        if (seen[2] != null) {
            text.append("on page ").append(describe(seen[1], window))
                    .append(" of list ").append(describe(seen[2], window)).append(", ");
        }
        int listId = TabBarScrollAway.reelsListId();
        if (listId == 0) listId = reelsListIdForTests;
        return text.append("window ").append(decor.getWidth()).append('x').append(decor.getHeight())
                .append(", Reels list id ").append(listId == 0 ? "not found" : "0x" + Integer.toHexString(listId))
                .toString();
    }

    /** The one of [surfaces] with the most of itself on the screen, or null when none shows. */
    @Nullable
    private static View largestShown(View decor, List<View> surfaces) {
        View largest = null;
        long most = 0L;
        for (View surface : surfaces) {
            long area = shownArea(surface, decor);
            if (area > most) {
                most = area;
                largest = surface;
            }
        }
        return largest;
    }

    /** How much of [view] is on the screen, in pixels. */
    private static long shownArea(View view, View decor) {
        Rect shown = new Rect();
        if (!view.getGlobalVisibleRect(shown) || !shown.intersect(0, 0, decor.getWidth(), decor.getHeight())) return 0L;
        return (long) shown.width() * shown.height();
    }

    /** Whether at least {@link #REELS_SHARE} of the window is [surface] on the screen. */
    private static boolean fills(View surface, View decor) {
        return shownArea(surface, decor) >= REELS_SHARE * decor.getWidth() * decor.getHeight();
    }

    /**
     * Whether [surface] plays on a page of a scrolling view that shows over at least {@link
     * #REELS_SHARE} of the window, the page exactly the scrolling view's size and settled on the
     * screen: Facebook's full-screen video viewer, where a video sits on a page the size of the screen
     * whatever its own shape (585 on a 720x1600 emulator: the pager and its page are 720x1453 of a
     * 720x1558 content frame, and the TextureView in it is the video's shape, 720x1280 for a tall one)
     * (#370). The pager is a RecyclerView ({@link PostLongPress#LIST}), which doesn't scroll while it
     * holds just the one video, so a list counts whether it scrolls or not. A post in the feed is a
     * page of a scrolling list too, but never exactly the list's own height. The nearest scrolling
     * view or list above [surface] decides. A row of the Reels list ({@link #reelsList}) counts at
     * any height, settled once it shows over the list or all of itself: Facebook makes it the
     * list's height, but a row made for another setup runs past the list (#620), and a sideways
     * reel on one, small in the middle of the screen, never dimmed (#642).
     */
    private static boolean onAFullPage(View surface, View decor) {
        return pageCheck(surface, decor, null) == ON_A_PAGE;
    }

    /** The settled viewer page holding this video, excluding ordinary feed rows and mid-swipe pages. */
    @Nullable
    static View settledPage(View surface) {
        View[] found = new View[2];
        return pageCheck(surface, surface.getRootView(), found) == ON_A_PAGE ? found[0] : null;
    }

    /** {@link #pageCheck}'s answers: the full page, and the test each miss failed. */
    static final int ON_A_PAGE = 0, NO_PAGER = 1, PAGE_SIZE = 2, PAGER_HIDDEN = 3, PAGE_MOVING = 4;

    /**
     * {@link #onAFullPage}'s test, saying which part a miss failed. [found], when given, gets the
     * page and the scrolling view or list it's on, for Debug logging's verdict (#642).
     */
    private static int pageCheck(View surface, View decor, @Nullable View[] found) {
        View content = decor.findViewById(android.R.id.content);
        Rect shown = new Rect();
        for (View page = surface; page != content; ) {
            View pager = parentOf(page);
            if (pager == null) return NO_PAGER;
            if (pager.canScrollVertically(1) || pager.canScrollVertically(-1)
                    || PostLongPress.isNamed(pager, PostLongPress.LIST)) {
                if (found != null) {
                    found[0] = page;
                    found[1] = pager;
                }
                boolean reelsRow = reelsList(pager);
                if (page.getWidth() != pager.getWidth() || (!reelsRow && page.getHeight() != pager.getHeight())) {
                    return PAGE_SIZE;
                }
                if (!pager.getGlobalVisibleRect(shown) || !shown.intersect(0, 0, decor.getWidth(), decor.getHeight())
                        || (long) shown.width() * shown.height() < REELS_SHARE * decor.getWidth() * decor.getHeight()) {
                    return PAGER_HIDDEN;
                }
                long room = (long) page.getWidth() * Math.min(page.getHeight(), pager.getHeight());
                return page.getGlobalVisibleRect(shown) && (long) shown.width() * shown.height() >= PAGE_SHOWN * room
                        ? ON_A_PAGE : PAGE_MOVING;
            }
            page = pager;
        }
        return NO_PAGER;
    }

    /** Whether [pager] is the Reels list, the Reels tab's or the reels scroller's opened over Home. */
    private static boolean reelsList(View pager) {
        int id = TabBarScrollAway.reelsListId();
        if (id == 0) id = reelsListIdForTests;
        return id != 0 && pager.getId() == id;
    }

    /** The Reels list's view id for tests, where the patch hasn't filled {@link TabBarScrollAway#reelsListId}. */
    static volatile int reelsListIdForTests;

    /** The shown TextureViews and SurfaceViews under [root], looking at no more than {@link #MAX_VIEWS} views. */
    private static List<View> surfaces(View root) {
        List<View> found = new ArrayList<>();
        ArrayDeque<View> pending = new ArrayDeque<>();
        pending.add(root);
        int seen = 0;
        while (!pending.isEmpty() && seen++ < MAX_VIEWS) {
            View view = pending.poll();
            if (view.getVisibility() != View.VISIBLE) continue;
            if (view instanceof TextureView || view instanceof SurfaceView) {
                found.add(view);
            } else if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) pending.add(group.getChildAt(i));
            }
        }
        return found;
    }

    /**
     * Dims what shows beside the video in [decor]: going up from each of [surfaces] in the content
     * frame to the frame itself, the shown views at each level that hold none of them. What's inside
     * one of [surfaces] is never dimmed: a story's layer keeps its note, text and stickers bright
     * (#523), and a video surface holds nothing. On a story, nor is what sits between its header and
     * its reply bar ({@link #spareTheMiddle}). A view dimmed before that no longer is one of those
     * (a reel the pager moved on from) gets its alpha back.
     */
    private static void dimAll(View decor, List<View> surfaces) {
        View content = decor.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) return;
        Set<View> kept = Collections.newSetFromMap(new IdentityHashMap<>());
        kept.addAll(surfaces);
        Set<View> bright = Collections.newSetFromMap(new IdentityHashMap<>());
        List<View> path = new ArrayList<>();
        for (View surface : surfaces) {
            path.clear();
            View at = surface;
            while (at != null && at != content && !bright.contains(at)) {
                path.add(at);
                at = parentOf(at);
            }
            // Outside the content frame, and so not the reel's.
            if (at == null) continue;
            bright.addAll(path);
            bright.add(content);
        }
        Set<View> beside = Collections.newSetFromMap(new IdentityHashMap<>());
        for (View held : bright) {
            if (!(held instanceof ViewGroup) || inside(held, kept, content)) continue;
            ViewGroup group = (ViewGroup) held;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && !bright.contains(child)) beside.add(child);
            }
        }
        if (frontStory) spareTheMiddle(decor, surfaces, beside);
        for (View overlay : OVERLAYS.keySet()) {
            if (overlay != null && overlay.getVisibility() == View.VISIBLE && overlay.getParent() != null
                    && overlay.getRootView() == decor) {
                beside.add(overlay);
            }
        }
        for (Iterator<Map.Entry<View, float[]>> entries = DIMMED.entrySet().iterator(); entries.hasNext(); ) {
            Map.Entry<View, float[]> entry = entries.next();
            View view = entry.getKey();
            if (view != null && beside.contains(view)) continue;
            if (view != null && view.getAlpha() == entry.getValue()[1]) view.setAlpha(entry.getValue()[0]);
            entries.remove();
        }
        if (frontStory) noteStoryLayout(decor, surfaces, beside);
        float factor = factor(level());
        for (View view : beside) dim(view, factor);
    }

    /**
     * On a story, takes out of [beside] what sits wholly between the story's header and its reply
     * bar, so it stays bright: a note's bubble, picture and text, and stickers and text on views of
     * their own. 588 lays a note out that way, its parts beside the story's layers rather than in one
     * (#523, a 1080x2400 phone: the layers 1080x1920 at 130, the header 282 tall at their top, the
     * reply bar right under them and a 33 px strip just over it, and the note's parts between).
     * The story's picture is the shortest of [kept] filling {@link #REELS_SHARE} of the window. The
     * header is a view of [beside] at least {@link #REELS_SHARE} of the window wide that starts
     * within {@link #BAND_SLACK_DP} of the picture's top or above it and ends above its middle row;
     * the reply bar, one as wide that ends within as much of its bottom or below it and starts below
     * that row. Nothing is spared without both, and the tap zones running the picture's height, the
     * bands themselves and anything above or below the picture still dim. Hushfacebook's own buttons
     * ({@link #overlay}) aren't in [beside] yet, so they dim wherever they sit.
     */
    private static void spareTheMiddle(View decor, Collection<View> kept, Collection<View> beside) {
        long least = (long) Math.ceil(REELS_SHARE * decor.getWidth() * decor.getHeight());
        int[] at = new int[2];
        int top = 0;
        int bottom = 0;
        boolean pictured = false;
        for (View layer : kept) {
            if ((long) layer.getWidth() * layer.getHeight() < least) continue;
            if (pictured && layer.getHeight() >= bottom - top) continue;
            layer.getLocationInWindow(at);
            top = at[1];
            bottom = at[1] + layer.getHeight();
            pictured = true;
        }
        if (!pictured) return;
        int middle = top + (bottom - top) / 2;
        int slack = Math.round(BAND_SLACK_DP * decor.getResources().getDisplayMetrics().density);
        int wide = (int) Math.ceil(REELS_SHARE * decor.getWidth());
        int from = top;
        int to = bottom;
        boolean header = false;
        boolean reply = false;
        for (View band : beside) {
            if (band.getWidth() < wide) continue;
            band.getLocationInWindow(at);
            int end = at[1] + band.getHeight();
            if (at[1] <= top + slack && end <= middle) {
                from = Math.max(from, end);
                header = true;
            } else if (end >= bottom - slack && at[1] >= middle) {
                to = Math.min(to, at[1]);
                reply = true;
            }
        }
        if (!header || !reply) return;
        for (Iterator<View> views = beside.iterator(); views.hasNext(); ) {
            View view = views.next();
            view.getLocationInWindow(at);
            if (at[1] >= from && at[1] + view.getHeight() <= to) views.remove();
        }
    }

    /** Whether [view] is one of [kept] or sits inside one, below [content]. */
    private static boolean inside(View view, Set<View> kept, View content) {
        for (View at = view; at != null && at != content; at = parentOf(at)) {
            if (kept.contains(at)) return true;
        }
        return false;
    }

    /** The Debug report's story section: nothing until the story viewer has dimmed with Debug logging on. */
    static List<String> report(long now) {
        List<String> layout = storyLayout;
        if (layout == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "story viewer, last dimmed %d s before this report",
                Math.max(0L, (now - storyLayoutAt) / 1000L)));
        out.addAll(layout);
        return out;
    }

    /** Keeps what a dim pass in the story viewer kept bright and dimmed, with Debug logging on (#523). */
    private static void noteStoryLayout(View decor, List<View> kept, Collection<View> dimmed) {
        try {
            if (!Utils.settingsReady() || !BaseSettings.DEBUG.get()) return;
            long window = (long) decor.getWidth() * decor.getHeight();
            if (window <= 0L) return;
            List<String> lines = new ArrayList<>();
            lines.add(String.format(Locale.ROOT, "window %dx%d", decor.getWidth(), decor.getHeight()));
            for (View view : biggest(kept)) lines.add("kept: " + describe(view, window));
            for (View view : biggest(dimmed)) lines.add("dimmed: " + describe(view, window));
            storyLayout = lines;
            storyLayoutAt = SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
            // The report goes without these lines rather than the pass going without its dim.
        }
    }

    /** The first {@link #REPORT_VIEWS} of [views] by size, biggest first. */
    private static List<View> biggest(Collection<View> views) {
        List<View> sorted = new ArrayList<>(views);
        Collections.sort(sorted, new Comparator<View>() {
            @Override
            public int compare(View a, View b) {
                return Long.compare((long) b.getWidth() * b.getHeight(), (long) a.getWidth() * a.getHeight());
            }
        });
        return sorted.size() > REPORT_VIEWS ? sorted.subList(0, REPORT_VIEWS) : sorted;
    }

    /** A view by class and resource name, its box in the window, its share of the window, and whether it takes taps. */
    static String describe(View view, long window) {
        String name = view.getClass().getName();
        if (name.startsWith("android.") || name.startsWith("androidx.")) name = view.getClass().getSimpleName();
        StringBuilder text = new StringBuilder(name);
        if (view.getId() != View.NO_ID) {
            try {
                text.append(' ').append(view.getResources().getResourceEntryName(view.getId()));
            } catch (Throwable ignored) {
                // An id made at run time has no name.
            }
        }
        int[] at = new int[2];
        view.getLocationInWindow(at);
        long area = (long) view.getWidth() * view.getHeight();
        text.append(String.format(Locale.ROOT, " [%d,%d %dx%d, %d%%]", at[0], at[1], view.getWidth(),
                view.getHeight(), Math.round(100.0 * area / window)));
        if (view.isClickable()) text.append(", takes taps");
        if (view instanceof ViewGroup) text.append(", ").append(((ViewGroup) view).getChildCount()).append(" children");
        return text.toString();
    }

    @Nullable
    private static View parentOf(View view) {
        ViewParent parent = view.getParent();
        return parent instanceof View ? (View) parent : null;
    }

    /** The share of Facebook's alpha drawn at {@link #depth} into a dim to [level]. */
    static float factor(float level) {
        if (depth >= 1f) return level;
        if (depth <= 0f) return 1f;
        return 1f - depth * (1f - level);
    }

    /** The phone's animations are on: off, Smooth fade changes in one frame like the rest of Android. */
    static boolean animatorsOn() {
        return animationScale() > 0f;
    }

    /**
     * The phone's animation duration scale, which Smooth fade's length follows. Android 13 made
     * ValueAnimator's getter for it public. Before that the getter is hidden, so this reads the
     * setting it mirrors, through the screen in front or the application the guard watches: 1,
     * Android's default, with neither.
     */
    static float animationScale() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return ValueAnimator.getDurationScale();
        Context context = front.get();
        if (context == null) context = watching.get();
        if (context == null) return 1f;
        return android.provider.Settings.Global.getFloat(context.getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
    }

    private static void dim(View view, float factor) {
        float[] held = DIMMED.get(view);
        if (held == null) {
            float alpha = view.getAlpha();
            held = new float[]{alpha, alpha};
            DIMMED.put(view, held);
            HookStatus.counted(FAMILY, COUNT_DIMMED);
        }
        write(view, held, factor);
    }

    /** Draws [view] at [factor] of Facebook's alpha, taking Facebook's new one if it set its own since. */
    private static void write(View view, float[] held, float factor) {
        float alpha = view.getAlpha();
        if (alpha != held[1]) held[0] = alpha;
        float to = held[0] * factor;
        held[1] = to;
        if (alpha != to) view.setAlpha(to);
    }

    /** A touch on the Reels screen: the controls come back, eased up with Smooth fade on. */
    private static void undim() {
        dimming = false;
        if (DIMMED.isEmpty()) {
            stopFade();
            depth = 0f;
            return;
        }
        if (depth > 0f && fade() && animatorsOn()) {
            fadeTo(0f, FADE_BACK_MS);
            return;
        }
        putBack();
    }

    /** Brings back at once each view dimmed here, if its alpha is still the one written here. */
    private static void putBack() {
        dimming = false;
        stopFade();
        depth = 0f;
        if (DIMMED.isEmpty()) return;
        for (Map.Entry<View, float[]> entry : DIMMED.entrySet()) {
            View view = entry.getKey();
            float[] held = entry.getValue();
            if (view != null && view.getAlpha() == held[1]) view.setAlpha(held[0]);
        }
        DIMMED.clear();
    }

    /**
     * Eases {@link #depth} to [to] over [fullMs] for the whole way, less for part of it, scaled by the
     * phone's animation scale. It steps every {@link #FADE_FRAME_MS} on the main thread.
     */
    private static void fadeTo(float to, long fullMs) {
        if (fading && fadingTo == to) return;
        stopFade();
        long duration = Math.round(fullMs * Math.abs(to - depth) * animationScale());
        if (duration <= 0L) {
            depth = to;
            if (to <= 0f) putBack();
            else applyDepth();
            return;
        }
        fading = true;
        fadeFrom = depth;
        fadingTo = to;
        fadeMs = duration;
        fadeRan = 0L;
        fadeStepAt = SystemClock.uptimeMillis();
        handler().postDelayed(FADE_STEP, FADE_FRAME_MS);
    }

    /**
     * One step of the fade running now. A step that comes more than {@link #FADE_GAP_MS} after the
     * last one, the main thread having been busy, moves on by one frame only, so the fade doesn't
     * skip ahead over the gap.
     */
    private static void fadeStep() {
        if (!fading) return;
        try {
            long now = SystemClock.uptimeMillis();
            long gap = Math.max(0L, now - fadeStepAt);
            fadeStepAt = now;
            fadeRan += gap > FADE_GAP_MS ? FADE_FRAME_MS : gap;
            if (fadeRan >= fadeMs) {
                fading = false;
                depth = fadingTo;
                if (fadingTo <= 0f) putBack();
                else applyDepth();
                return;
            }
            depth = fadeFrom + (fadingTo - fadeFrom) * ((float) fadeRan / fadeMs);
            applyDepth();
            handler().postDelayed(FADE_STEP, FADE_FRAME_MS);
        } catch (Throwable failure) {
            fading = false;
            HookStatus.threw(FAMILY, "burn-in guard fade", failure);
        }
    }

    private static void stopFade() {
        if (!fading) return;
        fading = false;
        handler().removeCallbacks(FADE_STEP);
    }

    /**
     * Writes {@link #depth} to every view dimmed here. On the way back up, a view whose alpha Facebook
     * changed since is left the way Facebook set it.
     */
    private static void applyDepth() {
        float factor = factor(level());
        for (Iterator<Map.Entry<View, float[]>> entries = DIMMED.entrySet().iterator(); entries.hasNext(); ) {
            Map.Entry<View, float[]> entry = entries.next();
            View view = entry.getKey();
            float[] held = entry.getValue();
            if (view == null || (!dimming && view.getAlpha() != held[1])) {
                entries.remove();
                continue;
            }
            write(view, held, factor);
        }
    }

    private static void place(Activity activity, boolean shifting, long now) {
        // peekDecorView, so an activity that never made its views doesn't get them made here as it leaves.
        Window window = activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        View content = decor == null ? null : decor.findViewById(android.R.id.content);
        if (content == null) return;
        float[] held = MOVED.get(content);
        if (!shifting) {
            if (held != null) {
                MOVED.remove(content);
                if (content.getTranslationX() == held[2]) content.setTranslationX(held[0]);
                if (content.getTranslationY() == held[3]) content.setTranslationY(held[1]);
            }
            return;
        }
        float x = content.getTranslationX();
        float y = content.getTranslationY();
        if (held == null) {
            held = new float[]{x, y, x, y};
            MOVED.put(content, held);
        } else {
            // Something else wrote its own since the last pass; that's where the content is now.
            if (x != held[2]) held[0] = x;
            if (y != held[3]) held[1] = y;
        }
        int[] at = placeAt(now);
        float step = STEP_DP * content.getResources().getDisplayMetrics().density;
        held[2] = held[0] + at[0] * step;
        held[3] = held[1] + at[1] * step;
        if (x == held[2] && y == held[3]) return;
        content.setTranslationX(held[2]);
        content.setTranslationY(held[3]);
        HookStatus.counted(FAMILY, COUNT_SHIFTED);
    }

    private static void schedule(long next) {
        if (next == Long.MAX_VALUE) next = -1L;
        if (next == tickAt) return;
        Handler main = handler();
        main.removeCallbacks(TICK);
        tickAt = next;
        if (next >= 0L) main.postAtTime(TICK, next);
    }

    private static void tick() {
        tickAt = -1L;
        pass();
    }

    /**
     * A pass as soon as the main thread is free, in place of any timed one. It counts as due now, so
     * a layout before it runs leaves it be rather than putting it off by up to {@link #LOOK_MS}.
     */
    private static void passSoon() {
        Handler main = handler();
        main.removeCallbacks(TICK);
        tickAt = SystemClock.uptimeMillis();
        main.post(TICK);
    }

    /**
     * A finger on the window ([action] is its MotionEvent action, or -1 for the window getting focus
     * back): dimmed controls come back now, and a lift asks for a pass so the wait is timed from it.
     * The watcher stays on a window once added, so with the guard off a lift asks for nothing; the
     * focus coming back still does, which is how a choice made in the settings is seen. With it on, a
     * lift off the Reels screen asks too, since a swipe that settles on a reel needn't lay anything out.
     */
    static void touched(int action) {
        if (action < 0 && guarding && stayDim()) {
            // Stay dim: a sheet closing leaves the controls as they are, and the pass still sees a
            // choice changed in the settings.
            if (front.get() != null) passSoon();
            return;
        }
        touchedAt = SystemClock.uptimeMillis();
        boolean lifted = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL || action < 0;
        if (action == MotionEvent.ACTION_DOWN) fingerDown = true;
        else if (lifted) fingerDown = false;
        undim();
        if (lifted && (guarding || action < 0 || mode() != BurnInMode.OFF) && front.get() != null) passSoon();
    }

    /**
     * A finger event on the window. While the guard is on, one that goes down on the video itself
     * isn't a touch ({@link #quietAt}) until it lifts, unless it moves farther than a tap does or a
     * second finger joins: a swipe to the next reel or a pinch counts from then. With Stay dim when I
     * tap on, no finger on the Reels screen is a touch at all. With Tap the video to bring them back on
     * (#523), a tap on the video that went down while the controls were dimmed is a touch when it lifts,
     * shorter than a long press, and answers true: the window hands Facebook a cancel for that lift, so
     * the video neither pauses nor plays. Anything else answers false and goes to Facebook as it came.
     */
    static boolean seen(MotionEvent event) {
        int action = event.getActionMasked();
        if (guarding && stayDim()) {
            quiet = false;
            tapBack = false;
            fingerDown = false;
            if (action == MotionEvent.ACTION_DOWN) HookStatus.counted(FAMILY, COUNT_STAY_DIM);
            return false;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            quiet = guarding && quietAt(event.getRawX(), event.getRawY());
            tapBack = quiet && dimming && tapBrings();
            if (quiet) {
                quietX = event.getRawX();
                quietY = event.getRawY();
                HookStatus.counted(FAMILY, COUNT_QUIET);
                return false;
            }
        } else if (quiet) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                quiet = false;
                boolean back = tapBack && action == MotionEvent.ACTION_UP
                        && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
                tapBack = false;
                if (!back) return false;
                HookStatus.counted(FAMILY, COUNT_TAP_BACK);
                touched(MotionEvent.ACTION_UP);
                return true;
            }
            if (action == MotionEvent.ACTION_MOVE && !swiped(event)) return false;
            quiet = false;
            tapBack = false;
            touched(MotionEvent.ACTION_DOWN);
            return false;
        }
        touched(action);
        return false;
    }

    /** The quiet finger moved farther from where it went down than a tap does. */
    private static boolean swiped(MotionEvent event) {
        Activity activity = front.get();
        int slop = activity == null ? 0 : ViewConfiguration.get(activity).getScaledTouchSlop();
        float dx = event.getRawX() - quietX;
        float dy = event.getRawY() - quietY;
        return dx * dx + dy * dy > (float) slop * slop;
    }

    /**
     * A finger going down at [x, y] on the screen lands on the video itself: the deepest view there
     * that takes taps, as the window hands the touch on, is none, the video or a view it sits in, or
     * one covering at least {@link #REELS_SHARE} of the video, the layer that takes the taps that
     * pause it. Anything smaller is one of the controls, and off the Reels screen it's a touch.
     */
    static boolean quietAt(float x, float y) {
        Activity activity = front.get();
        Window window = activity == null ? null : activity.getWindow();
        View decor = window == null ? null : window.peekDecorView();
        if (decor == null) return false;
        View video = reelOf(decor);
        if (video == null) return false;
        View hit = landsOn(decor, x, y, new int[1], new int[2]);
        if (hit == null) return true;
        for (View view = video; view != null; view = parentOf(view)) {
            if (view == hit) return true;
        }
        Rect hitBox = onScreen(hit);
        Rect videoBox = onScreen(video);
        long videoArea = (long) videoBox.width() * videoBox.height();
        return videoArea > 0 && hitBox.intersect(videoBox)
                && (long) hitBox.width() * hitBox.height() >= REELS_SHARE * videoArea;
    }

    private static Rect onScreen(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight());
    }

    /** The deepest view under [view] at [x, y] on the screen that takes taps, trying the topmost first, or null when none does. */
    @Nullable
    private static View landsOn(View view, float x, float y, int[] seen, int[] at) {
        if (seen[0]++ >= MAX_VIEWS || view.getVisibility() != View.VISIBLE) return null;
        view.getLocationOnScreen(at);
        if (x < at[0] || y < at[1] || x >= at[0] + view.getWidth() || y >= at[1] + view.getHeight()) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View found = landsOn(group.getChildAt(i), x, y, seen, at);
                if (found != null) return found;
            }
        }
        return view.isClickable() || view.isLongClickable() ? view : null;
    }

    /** Adds or takes off the layout and draw listeners on the window in front. */
    private static void watchLayouts(boolean on) {
        if (on == layoutWatched) return;
        View decor = observed.get();
        if (on && decor == null) return;
        layoutWatched = on;
        if (decor == null || !decor.getViewTreeObserver().isAlive()) return;
        ViewTreeObserver observer = decor.getViewTreeObserver();
        if (on) {
            observer.addOnGlobalLayoutListener(LAYOUT);
            observer.addOnPreDrawListener(DRAW);
        } else {
            observer.removeOnGlobalLayoutListener(LAYOUT);
            observer.removeOnPreDrawListener(DRAW);
        }
    }

    /**
     * Dims again each dimmed view whose alpha Facebook changed since, from Facebook's new alpha. A
     * write is drawn on the next frame, so waiting for the {@link #KEEP_MS} look would let a control
     * flash bright for up to a second. Done before the frame is drawn, the flash never shows.
     */
    private static void redim() {
        // Easing back up, what Facebook changed is its own again.
        if (!dimming || DIMMED.isEmpty()) return;
        float factor = factor(level());
        for (Map.Entry<View, float[]> entry : DIMMED.entrySet()) {
            View view = entry.getKey();
            if (view != null && view.getAlpha() != entry.getValue()[1]) dim(view, factor);
        }
    }

    private static Handler handler() {
        Looper main = Looper.getMainLooper();
        if (handler == null || handler.getLooper() != main) handler = new Handler(main);
        return handler;
    }

    /**
     * Back to Clean mode armed: the window in front gets the touch watch whatever the guard's
     * choice, so a touch holds the timed return. Main thread.
     */
    static void watchFront() {
        Activity activity = front.get();
        if (activity != null) watch(activity.getWindow());
    }

    /** Wraps [window]'s callback once, to see touches. */
    private static void watch(@Nullable Window window) {
        if (window == null || WRAPPED.containsKey(window)) return;
        Window.Callback inner = window.getCallback();
        if (inner == null) return;
        window.setCallback((Window.Callback) Proxy.newProxyInstance(BurnInGuard.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class}, new Watcher(inner)));
        WRAPPED.put(window, Boolean.TRUE);
    }

    /** Passes every call on to the callback it wraps, and looks at touches on the way. */
    private static final class Watcher implements InvocationHandler {
        final Window.Callback inner;

        Watcher(Window.Callback inner) {
            this.inner = inner;
        }

        @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            MotionEvent kept = null;
            if (args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName())) {
                MotionEvent event = (MotionEvent) args[0];
                try {
                    // A tap that brought the dimmed controls back reaches Facebook as a cancel (#523).
                    if (seen(event)) {
                        kept = MotionEvent.obtain(event);
                        kept.setAction(MotionEvent.ACTION_CANCEL);
                    }
                } catch (Throwable failure) {
                    HookStatus.threw(FAMILY, "burn-in guard touch", failure);
                }
                try {
                    ReelCleanReturn.touched(event.getActionMasked());
                } catch (Throwable failure) {
                    HookStatus.threw(FAMILY, "Back to Clean mode touch", failure);
                }
            }
            try {
                return method.invoke(inner, kept == null ? args : new Object[]{kept});
            } catch (InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            } finally {
                if (kept != null) kept.recycle();
            }
        }
    }

    /**
     * The window getting focus back: the settings closing, or a screen over it going away. Back to
     * Clean mode hears it lose focus too, as a sheet opens over a reel.
     */
    private static final class Focus implements ViewTreeObserver.OnWindowFocusChangeListener {
        @Override public void onWindowFocusChanged(boolean hasFocus) {
            try {
                ReelCleanReturn.focused(hasFocus);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "Back to Clean mode focus", failure);
            }
            if (!hasFocus) return;
            try {
                touched(-1);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "burn-in guard focus", failure);
            }
        }
    }

    /** A frame about to be drawn: what Facebook brought back while dimmed is dimmed again first. */
    private static final class Draw implements ViewTreeObserver.OnPreDrawListener {
        @Override public boolean onPreDraw() {
            try {
                redim();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "burn-in guard redim", failure);
            }
            return true;
        }
    }

    /**
     * A layout: a new reel, or another screen, so a look soon. While the controls are dimmed, what the
     * layout brought in (the next reel's buttons as it scrolls in) is dimmed now, before it's drawn.
     */
    private static final class Layout implements ViewTreeObserver.OnGlobalLayoutListener {
        private long lastLook = Long.MIN_VALUE / 2;

        @Override public void onGlobalLayout() {
            View decor = observed.get();
            if (dimming && decor != null) {
                try {
                    // Still on Reels: a layout that opened another screen is left to the pass, which brings them back.
                    List<View> surfaces = playing(decor);
                    if (reelOf(decor, surfaces) != null) dimAll(decor, surfaces);
                } catch (Throwable failure) {
                    HookStatus.threw(FAMILY, "burn-in guard layout dim", failure);
                }
            }
            long now = SystemClock.uptimeMillis();
            long due = Math.max(now, lastLook + LOOK_MS);
            if (tickAt >= 0L && tickAt <= due) return;
            lastLook = due;
            schedule(due);
        }
    }

    private static final class Lifecycle implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityResumed(@NonNull Activity activity) {
            resumed(activity);
        }

        @Override public void onActivityPaused(@NonNull Activity activity) {
            paused(activity);
        }

        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }
        @Override public void onActivityStarted(@NonNull Activity activity) { }
        @Override public void onActivityStopped(@NonNull Activity activity) { }
        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }
        @Override public void onActivityDestroyed(@NonNull Activity activity) { }
    }

    static long nextPassAtForTests() {
        return tickAt;
    }

    static boolean watchingLayoutsForTests() {
        return layoutWatched;
    }

    static void resetForTests() {
        leave();
        if (handler != null) handler.removeCallbacks(TICK);
        frontSeeThrough = false;
        frontStory = false;
        tickAt = -1L;
        touchedAt = 0L;
        doubtSince = -1L;
        quiet = false;
        tapBack = false;
        LAYOUT.lastLook = Long.MIN_VALUE / 2;
        DIMMED.clear();
        MOVED.clear();
        OVERLAYS.clear();
        WRAPPED.clear();
        storyLayout = null;
        reelsListIdForTests = 0;
        toldVerdict = null;
    }
}
