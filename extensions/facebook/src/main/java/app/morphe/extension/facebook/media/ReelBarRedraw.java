/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Draws the Reels scrubber Facebook left out, for Keep the progress bar on screen.
 *
 * <p>The scrubber's component draws nothing while its reel's player has no video data. Facebook
 * makes the Reels tab again while another of its screens covers it, as it does after a Page's link
 * opens, and the reel's player isn't made until the tab shows, so its first draw comes out empty.
 * The component keeps a count only to be drawn again, which goes up when that player reports in,
 * but only behind a switch on Facebook's servers and only with a player there to listen to.
 * Otherwise nothing draws it again: back on the tab the registry found no scrubber, none ever loaded,
 * and the reel played with no bar until a swipe (#575 and #715, S22 590, 2026-12-21). So once the
 * registry asks for a scrubber that isn't there, the counts of the empty draws go up here, a few
 * times over about two seconds, until a scrubber loads. That load then runs the hand-over the
 * registry gave up on ({@link ProgressBar#missesHandOver}).
 *
 * <p>Never right away: the registry also finds none for a moment after the Reels tab is refreshed,
 * while Facebook is still setting the new reel up, and its own scrubber then loads within about
 * 0.15 s. A redraw in that time isn't needed, and it's the likely cause of reels that stayed black at
 * 0:00 after a refresh: 2 of the 5 refreshes with a redraw did, both with no video data yet, and none
 * of the 14 without one (S22 591, 2026-12-22).
 */
public final class ReelBarRedraw {
    static final String FAMILY = FamilyNames.PROGRESS_BAR;

    /** Counted each time a Reels scrubber Facebook drew nothing for is drawn again. */
    static final String DRAWN_AGAIN = "Reel scrubber drawn again after an empty draw";

    /**
     * When the empty draws are run again after the registry finds no scrubber, in ms. The first leaves
     * Facebook the time to set the reel up and load a scrubber of its own, and the last leaves
     * the scrubber time to load before {@link ProgressBar#MISSED_HAND_OVER_MS} lets the hand-over go.
     */
    static final long[] AGAIN_AFTER_MS = {700, 1400, 2200};

    /** The most empty draws remembered. A viewer has one scrubber, and few viewers are alive at once. */
    private static final int MAX_EMPTY = 4;

    /** Each scrubber whose last draw came out empty, oldest first. */
    private static final List<EmptyDraw> EMPTY = new ArrayList<>();

    /** The Litho scope of the empty draw this thread is in, between the render's two calls. */
    private static final ThreadLocal<Object> SCOPE = new ThreadLocal<>();

    /** The application whose closing screens let their empty draws go. */
    private static WeakReference<Application> watching = new WeakReference<>(null);

    /**
     * The redraw count of a scrubber that drew nothing. Litho keeps nothing of a component that drew
     * nothing, so the count is held here for as long as its screen is open, and only weakly when that
     * screen isn't known: it leads to the screen.
     */
    private static final class EmptyDraw {
        final WeakReference<Object> state;
        @Nullable final WeakReference<Activity> screen;
        @Nullable final Object held;

        EmptyDraw(Object state, @Nullable Activity screen) {
            this.state = new WeakReference<>(state);
            this.screen = screen == null ? null : new WeakReference<>(screen);
            held = screen == null ? null : state;
        }

        /** Whether its screen has closed. */
        boolean closed() {
            if (screen == null) return false;
            Activity activity = screen.get();
            return activity == null || activity.isDestroyed();
        }
    }

    /** The run of redraws going on, so a load or a newer run ends the ones before it. Main thread only. */
    private static int run;

    /** The last count handed to Facebook. Each has to differ from the one before, or nothing is drawn. */
    private static int lastCount;

    /** Facebook's side of a redraw, for tests, where the stubs have nothing behind them. */
    @Nullable
    static volatile DrawCounts countsForTests;

    interface DrawCounts {
        @Nullable
        Context screen(Object scope);

        Object read(Object state);

        void write(Object state, Object count);
    }

    private ReelBarRedraw() {
    }

    /** The hook in the scrubber's draw with nothing to draw, ahead of {@link #drawsNothing}, with the draw's Litho scope. */
    public static void emptyDrawIn(@Nullable Object scope) {
        SCOPE.set(scope);
    }

    /** The hook in the scrubber's draw with nothing to draw, with the state of its redraw count. May run off the main thread. */
    public static void drawsNothing(@Nullable Object state) {
        Object scope = SCOPE.get();
        SCOPE.remove();
        try {
            HookStatus.invoked(FAMILY);
            if (state == null || !Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "scrubber draw");
            DrawCounts counts = countsForTests;
            Activity screen = scope == null ? null : activityOf(counts != null ? counts.screen(scope) : drawnIn(scope));
            if (screen != null) watch(screen.getApplication());
            synchronized (EMPTY) {
                forget(state);
                EMPTY.add(new EmptyDraw(state, screen));
                while (EMPTY.size() > MAX_EMPTY) EMPTY.remove(0);
            }
            Logger.printDebug(() -> "Reel bar: Facebook drew no scrubber, its reel's player has no video yet");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrubber draw", failure);
        }
    }

    /** The hook in the scrubber's draw with a bar to draw, with the state of its redraw count. May run off the main thread. */
    public static void drawsBar(@Nullable Object state) {
        try {
            if (state == null) return;
            synchronized (EMPTY) {
                if (!EMPTY.isEmpty()) forget(state);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrubber draw", failure);
        }
    }

    /** Drops {@code state} and the ones already gone. Two draws of one component hand over equal states. */
    private static void forget(@Nullable Object state) {
        for (int i = EMPTY.size() - 1; i >= 0; i--) {
            EmptyDraw draw = EMPTY.get(i);
            Object held = draw.state.get();
            if (held == null || draw.closed() || held.equals(state)) EMPTY.remove(i);
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 20; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    private static void watch(@Nullable Application application) {
        synchronized (EMPTY) {
            if (application == null || watching.get() == application) return;
            application.registerActivityLifecycleCallbacks(new Screens());
            watching = new WeakReference<>(application);
        }
    }

    /** Lets a screen's empty draws go as it closes. */
    private static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) { }

        @Override public void onActivityStarted(@NonNull Activity activity) { }

        @Override public void onActivityResumed(@NonNull Activity activity) { }

        @Override public void onActivityPaused(@NonNull Activity activity) { }

        @Override public void onActivityStopped(@NonNull Activity activity) { }

        @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) { }

        @Override public void onActivityDestroyed(@NonNull Activity activity) {
            synchronized (EMPTY) {
                for (int i = EMPTY.size() - 1; i >= 0; i--) {
                    EmptyDraw draw = EMPTY.get(i);
                    if (draw.closed() || draw.screen != null && draw.screen.get() == activity) EMPTY.remove(i);
                }
            }
        }
    }

    private static List<Object> empty() {
        List<Object> states = new ArrayList<>();
        synchronized (EMPTY) {
            for (EmptyDraw draw : EMPTY) {
                Object state = draw.state.get();
                if (state != null && !draw.closed()) states.add(state);
            }
        }
        return states;
    }

    /** The registry has no scrubber for the reel on screen while the bar is kept. On the main thread. */
    static void noScrubber() {
        int mine = ++run;
        if (empty().isEmpty()) return;
        for (long after : AGAIN_AFTER_MS) {
            Utils.runOnMainThreadDelayed(() -> {
                if (run == mine) drawAgain();
            }, after);
        }
    }

    /** A scrubber loaded, so the redraws that were to bring one stop. */
    static void loaded() {
        run++;
    }

    private static void drawAgain() {
        try {
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            DrawCounts counts = countsForTests;
            for (Object state : empty()) {
                Object count = counts != null ? counts.read(state) : drawCount(state);
                if (!(count instanceof Integer)) continue;
                lastCount = Math.max(lastCount, (Integer) count) + 1;
                Integer next = lastCount;
                if (counts != null) counts.write(state, next);
                else setDrawCount(state, next);
                HookStatus.counted(FAMILY, DRAWN_AGAIN);
                Logger.printDebug(() -> "Reel bar: the scrubber Facebook left out is drawn again");
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrubber draw", failure);
        }
    }

    /** Filled in by the patch: the context {@code scope}, a draw's Litho scope, draws for. Null until filled. */
    @Nullable
    public static Context drawnIn(Object scope) {
        return null;
    }

    /** Filled in by the patch: the count {@code state}, a scrubber's redraw state, holds now. Null until filled. */
    @Nullable
    public static Object drawCount(Object state) {
        return null;
    }

    /** Filled in by the patch: gives {@code state} a new {@code count}, which draws its scrubber again. Does nothing until filled. */
    public static void setDrawCount(Object state, Object count) {
    }

    static void forgetForTests() {
        synchronized (EMPTY) {
            EMPTY.clear();
        }
        SCOPE.remove();
        watching = new WeakReference<>(null);
        run++;
        lastCount = 0;
        countsForTests = null;
    }
}
