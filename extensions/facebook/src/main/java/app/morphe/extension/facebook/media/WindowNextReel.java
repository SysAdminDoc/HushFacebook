/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import app.morphe.extension.facebook.reels.ReelLoop;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Next reel in the window (#578). In the picture-in-picture window Facebook doesn't show its Reels
 * viewer: the window's viewer (ReelsPipFragment, which the patch finds by its container,
 * reels_pip_container) hides the whole screen and moves the armed player's video into a container
 * of its own, so the reel that ends there plays over and over.
 *
 * <p>With the switch on, as the reel in the window ends ({@link PictureInPicture#playerEnded}), the
 * Reels viewer hidden behind the window is scrolled on a page, as a swipe would, so Facebook binds
 * the next reel to a player and starts it. The first other reel's player that starts or is bound
 * after that, on the page the viewer is on now, becomes the reel in the window, or the one Facebook
 * bound for that page before, as it binds the reel a page ahead early: it's armed for the
 * window as a swipe arms it, and the window's viewer is closed and opened again for it, the way
 * Facebook closes it as the window closes, so the video it held goes back to its page and the next
 * reel's moves in, in that reel's own shape. The window's viewer moves in the video of the player
 * ReelsPipUtil keeps as armed, which its own arming leaves alone while the window is open, so the
 * next reel is handed to it first ({@link #viewerPlayer}): without that the viewer opened again
 * around the reel that ended, black, while the next one played behind it (#626). The next reel's
 * page can bind after that and take its video back, so the video is looked at a few times after the
 * viewer opened, and the viewer opened around it again when it's back on its page. With nothing
 * bound, the viewer goes back a page and on again, then is laid out by hand, on its own when the
 * window's viewer hid it ({@link #nudge}), and
 * when still nothing is bound within {@link #WAIT_MS}, it goes back a page and the reel plays again,
 * moved into the window again when the way back put its video back on its page (#578).
 * When the reel in the window was the last one Facebook had loaded, Facebook is asked for more after
 * the way back, as the viewer's loading page asks when it shows, which it never does behind the
 * window, and the viewer is laid out every {@link #NUDGE_MS} up to {@link #MORE_WAIT_MS} while they
 * load (#626).
 * A reel bound on the way back is the page passed's, not the next one, so the reel on the page on
 * top once the viewer is on is the one taken (#626).
 * When the move on leaves the window's reel's page on top, the loading page after it shorter than a
 * page, the viewer doesn't go back a page and on again, goes on to the first page the reels Facebook
 * loads fill, and the way back puts the window's reel's page where it was, not a page up from where
 * the viewer stands (#750).
 *
 * <p>The viewer moved on is the one the reel in the window showed in as the window's viewer opened
 * ({@link #viewerOpening}), looked for from that reel's video before it moves into the window. The
 * full-screen viewer a reel opens in from Home's Reels tray or a Page shows the next reel's top under
 * each page, so its pages are shorter than it, and a look through the screen for a viewer with full
 * pages found none there (#626).
 *
 * <p>Once the window closes, the viewer behind it is lined up on the reel that was in it. Facebook
 * builds pages at the window's height while it's open, 436 or 627 in a screen of 2241, and the list
 * comes down over the reels before when they don't fill the screen any more. The pages then get the
 * screen's height back where they stand, so two reels shared the screen until a swipe (#750). As the
 * page with the window's reel fills the screen again, the viewer is scrolled to its top, once
 * ({@link LinesUp}). Facebook also sizes a reel's video once, as its page binds, so one bound behind
 * the window kept the size and place of a page 436 high at the top of the full one, and the pages
 * showing together for a moment left the progress bar with whichever asked for it last. The videos
 * that were in the window are sized again for their page then ({@link #sizesAgain}), and the bar goes
 * to the reel on screen ({@link #barLook}).
 *
 * <p>On or off, a reel left at its end in the window that isn't playing {@link #REPLAY_MS} later is
 * started again from its start, the way reels loop on the Reels tab: Facebook took it back to its
 * first frame and it stood there with no sound (#626). Not when the end's loop check said no, as Play
 * reels once has it and Facebook does for a video that isn't a reel.
 *
 * <p>Paused, with Picture-in-picture off, or when anything here fails, the window is left as
 * Facebook has it.
 */
public final class WindowNextReel {
    /** How long after the scroll a reel may be bound before the viewer goes back a page. */
    static final long WAIT_MS = 2500;
    /**
     * How long after the scroll, with no reel bound, the viewer goes back a page and on again, and
     * as long again before it's laid out by hand (#626).
     */
    static final long NUDGE_MS = 700;
    /**
     * How long after the scroll a reel may be bound once Facebook was asked for more reels: they come
     * over the network, and the pager is laid out every {@link #NUDGE_MS} till then so the page they
     * fill binds its reel (#626).
     */
    static final long MORE_WAIT_MS = 8000;
    /** Counted each time Facebook was asked for more reels behind the window, as its loading page asks when it shows. */
    static final String ASKED_MORE = "Facebook asked for more reels behind the window";
    /** Counted each time the window went on to the next reel. */
    static final String MOVED_ON = "window went on to the next reel";
    /** Counted each time the window's reel ended with no next reel bound, so it played again. */
    static final String NONE_BOUND = "no next reel for the window, the reel played again";
    /**
     * How long a reel left in the window at its end, or after the viewer went back, gets to play
     * again on its own before it's started from its start (#626).
     */
    static final long REPLAY_MS = 700;
    /** Counted each time a reel that stood still at its end in the window was started again from its start. */
    static final String REPLAYED = "reel standing still in the window started again";
    /**
     * How often a reel that ended with its window not open yet is looked at again, {@link #REPLAY_MS}
     * apart. One ended as Home was pressed, just before the window opened: the window stayed black
     * for as long as it was open, since nothing took the end up again (S22, 590, #750).
     */
    static final int EARLY_LOOKS = 4;
    /** Counted each time a reel that ended just before its window opened was taken up in the window. */
    static final String ENDED_EARLY = "reel that ended as the window opened taken up";
    /**
     * How long after the window's viewer opened around the next reel, and between looks after
     * that, its video is looked at to see its page didn't take it back (#626).
     */
    static final long TAKEN_BACK_MS = 400;
    /** How many times the next reel's video is looked at after the viewer opened around it. */
    static final int TAKEN_BACK_TRIES = 3;
    /** Counted each time the next reel's page took its video back and the window's viewer opened around it again. */
    static final String TAKEN_BACK = "next reel's video taken back by its page, the window opened around it again";
    /** Counted each time the next reel's video was sized to the window's frame, from its page's size. */
    static final String FITTED = "next reel's video fitted to the window";
    /** Facebook's config for its window viewer, which keeps its name: an int, a string and the video's aspect. */
    static final String CONFIG = "com.facebook.video.reels.pip.ui.ReelsPipViewerConfig";
    /** The aspect the window viewer gets for a video of no known shape: 9 by 16, as Facebook's own window. */
    static final float PORTRAIT = 9f / 16f;

    /** How long after the window closed its reel's page may take to fill the screen again (#750). */
    static final long LINE_UP_MS = 5000;
    /**
     * How long after the window closed the page is known by where it stands, when the window's reel
     * shows on none: the lowest one on the screen, since the reels before it are what came down.
     */
    static final long GUESS_MS = 1500;
    /** Counted each time the viewer was scrolled to the window's reel after the window closed. */
    static final String LINED_UP = "viewer lined up on the window's reel after it closed";
    /** Counted each time a video that was in the window was sized again for its full page (#750). */
    static final String SIZED_AGAIN = "window's reel sized for its full page after it closed";
    /** How long after the viewer is lined up, and between looks, the progress bar is looked at (#750). */
    static final long BAR_LOOK_MS = 400;
    /** How many times the progress bar is looked at: Facebook hands it on for a moment after the pages grow. */
    static final int BAR_LOOKS = 3;
    /** Counted each time the progress bar was handed to the window's reel from another one. */
    static final String BAR_BACK = "progress bar handed to the window's reel after it closed";

    private static final String FAMILY = FamilyNames.PICTURE_IN_PICTURE;
    private static final String HOOK = "next reel in the window";
    private static final String REPLAY_HOOK = "reel replay in the window";
    private static final String LINE_UP_HOOK = "viewer after the window";
    private static final String FIT_HOOK = "next reel's fit in the window";
    private static final String SIZE_HOOK = "window's reel sized for its page";
    private static final String BAR_HOOK = "progress bar after the window";

    /** What a move on does to Facebook, apart from reading its views. Tests stand in for it. */
    interface Window {
        /** Arms the window for [player], the reel in it from now on. False when it can't. */
        boolean arm(Object player) throws Exception;

        /** Closes the window's viewer on [screen]. False when it had none. */
        boolean close(Activity screen) throws Exception;

        /** Opens the window's viewer on [screen] for the armed reel, its video [aspect] wide to one high. */
        boolean open(Activity screen, float aspect) throws Exception;

        /** Starts [player] when it isn't playing. */
        void play(Object player) throws Exception;

        /**
         * Makes [player] the one the window's viewer moves its video in from as it opens, the player
         * ReelsPipUtil keeps as armed. False when it can't.
         */
        boolean hand(Object player) throws Exception;

        /** Whether [player] is playing. */
        boolean playing(Object player) throws Exception;

        /** Puts [player] back at its start and starts it. */
        void replay(Object player) throws Exception;

        /** Has Facebook size [player]'s video for a page [height] by [width]. False when it can't. */
        boolean resize(Object player, int height, int width) throws Exception;

        /** The id of the video [player] plays, or null. */
        @Nullable
        String videoId(Object player) throws Exception;

        /**
         * Whether the loop check of the video end at [endedAt] said the video plays again, as Play
         * reels once left it, or null when no loop check was heard then.
         */
        @Nullable
        Boolean loops(long endedAt);
    }

    static volatile Window window = new Facebooks();

    /** How many of the reel players bound last are kept, for the one Facebook bound a page ahead. */
    static final int RECENT = 6;
    private static final ArrayDeque<WeakReference<Object>> recent = new ArrayDeque<>();

    private static WeakReference<Activity> screen = new WeakReference<>(null);
    private static WeakReference<Object> from = new WeakReference<>(null);
    private static WeakReference<ViewGroup> movedPager = new WeakReference<>(null);
    /**
     * The viewer's page on top as the reel in the window ended, that reel's, and its top then. The
     * way back puts it there again (#750).
     */
    private static WeakReference<View> endedPage = new WeakReference<>(null);
    private static int endedTop;
    /** The Reels viewer the reel in the window showed in as the window's viewer opened last (#626). */
    private static WeakReference<ViewGroup> openedFrom = new WeakReference<>(null);
    /** The viewer the last window closed over, until it shows the window's reel from its top (#750). */
    private static LinesUp linesUp;
    /** When the reel the move on is for ended, for its loop check. */
    private static long endedAt;
    /** Whether the video of the reel the move on is for showed in the window as it ended, not on a page. */
    private static boolean endedInWindow;
    private static int movedBy;
    private static int round;
    /** The last move on that's over: a reel was taken for it, or the viewer went back. */
    private static int settled;
    private static boolean waiting;
    /** True while the viewer behind the window goes back a page and on again (#626). */
    private static boolean goingBack;
    /** The move on that asked Facebook for more reels, which waits on till {@link #MORE_WAIT_MS} (#626). */
    private static int askedRound = -1;
    /**
     * The players bound while the viewer went back a page and on again, since the move on: the
     * page passed on the way back binds its reel again (#626).
     */
    private static final List<WeakReference<Object>> left = new ArrayList<>();

    private WindowNextReel() {
    }

    // Filled in by the patch.

    /**
     * Filled in by the patch: closes the window viewer on [screen] as Facebook closes it with the
     * window, true when it had one. False until the patch fills it in.
     */
    public static boolean closeViewer(Activity screen) {
        return false;
    }

    /**
     * Filled in by the patch: opens the window viewer on [screen] with [config], a {@link #CONFIG},
     * for the reel the window is armed for, as Facebook opens it as the window opens. False until
     * the patch fills it in.
     */
    public static boolean openViewer(Activity screen, Object config) {
        return false;
    }

    /**
     * Filled in by the patch: [player] becomes the player ReelsPipUtil keeps as armed (588
     * `LX/0DYo;->A06`), the one whose video the window's viewer moves in as it opens, true once it
     * is. ReelsPipUtil's own arming changes nothing while the window is open (#626). False until the
     * patch fills it in.
     */
    public static boolean viewerPlayer(Object player) {
        return false;
    }

    /**
     * Filled in by the patch: has [player] size its video for a page [height] by [width] and move it
     * to the middle of it, as Facebook does when the page binds (591 `LX/05Eq;->A21`). Facebook
     * changes nothing on a video that has that size already. False until the patch fills it in.
     */
    public static boolean resizeVideo(Object player, Integer height, Integer width) {
        return false;
    }

    // Hooks, through Picture-in-picture's.

    static boolean on() {
        return Utils.settingsReady() && Settings.NEXT_REEL_IN_WINDOW.get();
    }

    /**
     * [player]'s video ended. When it's the reel in the window, the viewer behind is moved on a page
     * with the switch on, and without it the reel is looked at again to see it plays.
     */
    static void ended(Object player) {
        try {
            Activity floating = PictureInPicture.windowScreen(player);
            long at = SystemClock.uptimeMillis();
            if (floating == null) {
                if (player != null && player == PictureInPicture.currentPlayer()) lookLater(player, at, 1);
                return;
            }
            endedIn(floating, player, at);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** Looks at [player], the armed reel, which ended at [at] with no window open, for the [look]th time. */
    private static void lookLater(Object player, long at, int look) {
        WeakReference<Object> held = new WeakReference<>(player);
        Utils.runOnMainThreadDelayed(() -> lookAgain(held.get(), at, look), REPLAY_MS);
    }

    /**
     * [player] ended at [at], before its window was open. Once it's in the window and still stands at
     * its end it's taken for one that ended there. A reel that plays again, as each does on the Reels
     * tab, or that isn't the armed one any more is let go at the first look.
     */
    private static void lookAgain(@Nullable Object player, long at, int look) {
        try {
            if (player == null || player != PictureInPicture.currentPlayer() || window.playing(player)) return;
            Activity floating = PictureInPicture.windowScreen(player);
            if (floating == null) {
                if (look < EARLY_LOOKS) lookLater(player, at, look + 1);
                return;
            }
            HookStatus.counted(FAMILY, ENDED_EARLY);
            Logger.printDebug(() -> "Picture-in-picture: the reel in the window ended "
                    + (SystemClock.uptimeMillis() - at) + " ms ago, before the window was open, and stands at its end");
            endedIn(floating, player, at);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** [player], the reel in the window on [floating], ended at [at]. */
    private static void endedIn(Activity floating, Object player, long at) {
        try {
            if (!on()) {
                HookStatus.bound(FAMILY, REPLAY_HOOK);
                replayLater(player, at);
                return;
            }
            HookStatus.bound(FAMILY, HOOK);
            Utils.runOnMainThread(() -> moveOn(floating, player, at));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * [player] started or was bound. True when it's taken for the window: the window waits for a
     * reel after a move on, and [player] isn't the one that ended. Kept either way with the switch
     * on, since Facebook binds the reel a page ahead while the one before it still plays. One seen
     * while the viewer goes back a page and on again ({@link #nudge}) is only kept: the page passed
     * on the way back binds its reel again, and the page on top is looked at once the viewer is on.
     */
    static boolean seen(@Nullable Object player) {
        try {
            if (player == null || !on()) return false;
            int look;
            boolean passed;
            synchronized (WindowNextReel.class) {
                remember(player);
                if (!waiting || player == from.get()) return false;
                passed = goingBack;
                if (passed) left.add(new WeakReference<>(player));
                else waiting = false;
                look = round;
            }
            if (passed) {
                Logger.printDebug(() -> "Picture-in-picture: player " + System.identityHashCode(player)
                        + " was bound as the viewer behind the window went back a page and on again, the page on top is looked at after");
                return false;
            }
            Utils.runOnMainThread(() -> take(look, player));
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }

    // The move on.

    static void moveOn(Activity floating, Object ended, long at) {
        try {
            if (!on() || PictureInPicture.windowScreen(ended) != floating) return;
            synchronized (WindowNextReel.class) {
                if (waiting) return;
            }
            ViewGroup pager = viewerBehind(floating);
            int by = pager == null ? 0 : NextReel.reelPageHeight(pager);
            if (pager == null || by <= 0) {
                String why = noViewer(floating, pager);
                Logger.printDebug(() -> "Picture-in-picture: the reel in the window ended with no Reels viewer behind it to move on ("
                        + why + ")");
                replayLater(ended, at);
                return;
            }
            View endedVideo = videoOf(ended);
            boolean inWindow = endedVideo != null && !inside(endedVideo, pager);
            View onTop = pageOnTop(pager);
            int look;
            synchronized (WindowNextReel.class) {
                waiting = true;
                look = ++round;
                screen = new WeakReference<>(floating);
                from = new WeakReference<>(ended);
                movedPager = new WeakReference<>(pager);
                movedBy = by;
                endedPage = new WeakReference<>(onTop);
                endedTop = onTop == null ? 0 : onTop.getTop();
                endedAt = at;
                endedInWindow = inWindow;
                left.clear();
            }
            pager.scrollBy(0, by);
            boolean last = atTheEnd(pager);
            Logger.printDebug(() -> "Picture-in-picture: the reel in the window ended, the Reels viewer behind it moved on a "
                    + by + " page, its pages now " + NextReel.pages(pager)
                    + (last ? ", the reel was the last one Facebook loaded" : ""));
            Utils.runOnMainThread(() -> boundAhead(look));
            Utils.runOnMainThreadDelayed(() -> nudge(look, 1), NUDGE_MS);
            Utils.runOnMainThreadDelayed(() -> nudge(look, 2), 2 * NUDGE_MS);
            Utils.runOnMainThreadDelayed(() -> waitedOut(look), WAIT_MS);
        } catch (Throwable failure) {
            synchronized (WindowNextReel.class) {
                waiting = false;
            }
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The window's viewer is opening for [player], the reel armed for the window, and hides the
     * screen first: the Reels viewer that reel's video still shows in is kept for the move on. Its
     * pages can be shorter than it, which the look through the screen passes over (#626). An opening
     * after the video moved into the window keeps the one found before.
     */
    static void viewerOpening(@Nullable Object player) {
        try {
            if (player == null || !on()) return;
            ViewGroup pager = NextReel.pagerOf(videoOf(player));
            if (pager == null) return;
            synchronized (WindowNextReel.class) {
                openedFrom = new WeakReference<>(pager);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The window closed and Facebook shows its screen again: the viewer it opened from is let go,
     * and a move on still waiting for the next reel is over, the viewer put back on the reel that was
     * in the window. It stood where the move on left it, the reel's page 436 up over the loading page
     * when that reel was the last one loaded (S22, 590, #750).
     */
    static void windowClosed() {
        linesUpAfterWindow();
        ViewGroup pager;
        int look;
        synchronized (WindowNextReel.class) {
            openedFrom = new WeakReference<>(null);
            look = round;
            if (!waiting || settled == look) return;
            settled = look;
            waiting = false;
            pager = movedPager.get();
        }
        Logger.printDebug(() -> "Picture-in-picture: the window closed while it waited for the next reel, the viewer behind it goes back to the reel that was in it");
        Utils.runOnMainThread(() -> back(pager, look));
    }

    /**
     * Watches the viewer behind the window, as the window closes, until the page of the reel that was
     * in it fills the screen again: the viewer the window opened from, else the one moved on last. The
     * window's viewer closes and opens again around each next reel, which lets the first go. Called for
     * each view of the screen shown again, and the last call's watch is the one that stays.
     */
    private static void linesUpAfterWindow() {
        try {
            if (!on()) return;
            LinesUp next;
            synchronized (WindowNextReel.class) {
                ViewGroup viewer = openedFrom.get();
                if (viewer == null) viewer = movedPager.get();
                if (viewer == null || !viewer.isAttachedToWindow()) return;
                if (linesUp != null) linesUp.stop();
                linesUp = next = new LinesUp(viewer, PictureInPicture.currentPlayer());
            }
            HookStatus.bound(FAMILY, LINE_UP_HOOK);
            next.start();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, LINE_UP_HOOK, failure);
        }
    }

    /** One close of the window: scrolls the viewer to the window's reel, once, as soon as its page fills the screen. */
    private static final class LinesUp implements ViewTreeObserver.OnGlobalLayoutListener {
        private final WeakReference<ViewGroup> viewer;
        private final WeakReference<Object> player;
        private final long closedAt = SystemClock.uptimeMillis();
        private boolean over;

        LinesUp(ViewGroup viewer, @Nullable Object player) {
            this.viewer = new WeakReference<>(viewer);
            this.player = new WeakReference<>(player);
        }

        void start() {
            ViewGroup pager = viewer.get();
            if (pager == null) return;
            pager.getViewTreeObserver().addOnGlobalLayoutListener(this);
            Utils.runOnMainThreadDelayed(this::onGlobalLayout, GUESS_MS);
            Utils.runOnMainThreadDelayed(this::stop, LINE_UP_MS);
        }

        void stop() {
            over = true;
            ViewGroup pager = viewer.get();
            if (pager != null) pager.getViewTreeObserver().removeOnGlobalLayoutListener(this);
        }

        @Override
        public void onGlobalLayout() {
            if (over) return;
            try {
                ViewGroup pager = viewer.get();
                if (pager == null || !pager.isAttachedToWindow() || !on()) {
                    stop();
                    return;
                }
                if (!fillsTheScreen(pager)) return;
                Object reel = player.get();
                View page = reel == null ? null : pageOf(reel, pager);
                if (page == null && SystemClock.uptimeMillis() - closedAt >= GUESS_MS) page = lowestPage(pager);
                // A page still the window's height gets the screen's a moment later.
                if (page == null || !fills(page, pager)) return;
                int off = page.getTop() - pager.getPaddingTop();
                stop();
                sizesAgain(pager);
                barLater(pager, reel, BAR_LOOKS);
                // Another page from its very top is where a swipe went meanwhile.
                if (off == 0 || showsAPageFromItsTop(pager)) return;
                String before = NextReel.pages(pager);
                pager.scrollBy(0, off);
                HookStatus.counted(FAMILY, LINED_UP);
                Logger.printDebug(() -> "Picture-in-picture: after the window closed, the viewer went " + off
                        + " to the window's reel, from " + before + " to " + NextReel.pages(pager));
            } catch (Throwable failure) {
                stop();
                HookStatus.threw(FAMILY, LINE_UP_HOOK, failure);
            }
        }
    }

    /**
     * Has Facebook size the videos that were in the window for their pages in [pager] again, now that
     * those fill the screen. It sizes one once, as its page binds, and behind the window a page is 436
     * or 716 high: a 9:16 reel's video stood 742 px up, black below it, and a wide one at the top of
     * the screen at its small size, until a swipe away and back bound the page again (S22, 591, #750).
     */
    private static void sizesAgain(ViewGroup pager) {
        List<WeakReference<Object>> were = new ArrayList<>(fitted);
        fitted.clear();
        for (WeakReference<Object> each : were) {
            try {
                Object player = each.get();
                View video = player == null ? null : PictureInPicture.videoViews.of(player);
                View page = video == null ? null : pageOf(player, pager);
                if (page == null || !fills(page, pager) || !(video.getParent() instanceof ViewGroup)) continue;
                // Whatever the fit still has to give back is the small page's, so it goes back first.
                Fit kept = fit;
                if (kept != null && kept.video.get() == video) kept.stop();
                ViewGroup room = (ViewGroup) video.getParent();
                int height = room.getHeight() - room.getPaddingTop() - room.getPaddingBottom();
                int width = room.getWidth() - room.getPaddingLeft() - room.getPaddingRight();
                if (height <= 0 || width <= 0) continue;
                String before = placeOf(video);
                HookStatus.bound(FAMILY, SIZE_HOOK);
                if (!window.resize(player, height, width)) continue;
                String after = placeOf(video);
                if (!after.equals(before)) HookStatus.counted(FAMILY, SIZED_AGAIN);
                Logger.printDebug(() -> "Picture-in-picture: after the window closed, player " + System.identityHashCode(player)
                        + "'s video was sized for its page of " + width + "x" + height + ", from " + before + " to " + after);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, SIZE_HOOK, failure);
            }
        }
    }

    /** The size [video] is given and how far it's moved, for the log. */
    private static String placeOf(View video) {
        ViewGroup.LayoutParams params = video.getLayoutParams();
        return (params == null ? "no size" : params.width + "x" + params.height)
                + " moved " + video.getTranslationX() + "," + video.getTranslationY();
    }

    private static void barLater(ViewGroup pager, @Nullable Object reel, int looks) {
        if (reel == null || looks <= 0) return;
        WeakReference<ViewGroup> viewer = new WeakReference<>(pager);
        WeakReference<Object> player = new WeakReference<>(reel);
        Utils.runOnMainThreadDelayed(() -> barLook(viewer.get(), player.get(), looks), BAR_LOOK_MS);
    }

    /**
     * Has the progress bar go to [reel], the one that was in the window, while its page is still the
     * one on screen. Behind the window the pages are its height, so five of them fit the screen for a
     * moment as it closes and each asks for the bar. The last one to ask kept it: the reel after the
     * window's, which wasn't playing, so the bar stood at 0:00 of that one's length while the window's
     * reel played on (S22, 591, #750).
     */
    private static void barLook(@Nullable ViewGroup pager, @Nullable Object reel, int looks) {
        try {
            if (pager == null || reel == null || !pager.isAttachedToWindow() || !on() || !fillsTheScreen(pager)) return;
            View page = pageOf(reel, pager);
            if (page == null || page.getTop() != pager.getPaddingTop()) return;
            String id = window.videoId(reel);
            if (id == null) return;
            HookStatus.bound(FAMILY, BAR_HOOK);
            if (ProgressBar.handsTo(id)) {
                HookStatus.counted(FAMILY, BAR_BACK);
                Logger.printDebug(() -> "Picture-in-picture: after the window closed, another reel had the progress bar, so it was handed to player "
                        + System.identityHashCode(reel));
            }
            barLater(pager, reel, looks - 1);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, BAR_HOOK, failure);
        }
    }

    /** Whether [pager]'s screen is out of the window and laid out as wide as the display again. */
    private static boolean fillsTheScreen(ViewGroup pager) {
        Activity app = PictureInPicture.activityOf(pager.getContext());
        if (app == null || app.isInPictureInPictureMode() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false;
        Rect display = app.getWindowManager().getMaximumWindowMetrics().getBounds();
        return pager.isShown() && pager.getRootView().getWidth() * 10L >= display.width() * 9L;
    }

    /** Whether [page] is about as tall as [pager] or taller: a viewer's pages can stop a little short (#626). */
    private static boolean fills(View page, ViewGroup pager) {
        return page.getHeight() * 10L >= pager.getHeight() * 9L;
    }

    private static boolean showsAPageFromItsTop(ViewGroup pager) {
        for (int i = 0; i < pager.getChildCount(); i++) {
            View page = pager.getChildAt(i);
            if (page.getTop() == pager.getPaddingTop() && fills(page, pager)) return true;
        }
        return false;
    }

    /** The page of [pager] whose top is furthest down in it, or null. */
    @Nullable
    private static View lowestPage(ViewGroup pager) {
        View found = null;
        for (int i = 0; i < pager.getChildCount(); i++) {
            View page = pager.getChildAt(i);
            if (page.getTop() < pager.getHeight() && page.getBottom() > 0
                    && (found == null || page.getTop() > found.getTop())) found = page;
        }
        return found;
    }

    /**
     * The Reels viewer behind the window on [floating]: the one the window's viewer opened from,
     * else the first one with full pages on the screen, else the one a reel bound since shows in.
     * Each with a page after the one on top. The full-screen viewer a reel opens in from Home's Reels
     * tray or a Page shows the next reel's top under each page, so its pages are shorter than it
     * (S22, 588: 2147 in 2274), and the look through the screen found no viewer there (#626).
     */
    @Nullable
    static ViewGroup viewerBehind(Activity floating) {
        ViewGroup kept;
        List<Object> players = new ArrayList<>();
        synchronized (WindowNextReel.class) {
            kept = openedFrom.get();
            for (Iterator<WeakReference<Object>> each = recent.descendingIterator(); each.hasNext(); ) {
                Object player = each.next().get();
                if (player != null) players.add(player);
            }
        }
        if (behind(kept, floating)) return kept;
        ViewGroup found = NextReel.pagerIn(floating, true);
        if (found != null) return found;
        for (Object player : players) {
            ViewGroup pager;
            try {
                pager = NextReel.pagerOf(videoOf(player));
            } catch (Throwable unreadable) {
                // Passed over here; take() names a reel it can't look at.
                continue;
            }
            if (behind(pager, floating)) return pager;
        }
        return null;
    }

    /** Whether [pager] is a list on [floating]'s screen with a page after the one on top. */
    private static boolean behind(@Nullable ViewGroup pager, Activity floating) {
        if (pager == null || !pager.isAttachedToWindow() || !pager.canScrollVertically(1)) return false;
        android.view.Window own = floating.getWindow();
        View decor = own == null ? null : own.peekDecorView();
        return pager.getRootView() == decor || PictureInPicture.activityOf(pager.getContext()) == floating;
    }

    /** Why the move on found no Reels viewer to scroll on [floating], [pager] the one it found, for the log. */
    private static String noViewer(Activity floating, @Nullable ViewGroup pager) {
        String name = floating.getClass().getSimpleName();
        if (pager != null) return "the one found, " + pager.getWidth() + "x" + pager.getHeight() + ", has no page on top over half its height";
        ViewGroup kept;
        synchronized (WindowNextReel.class) {
            kept = openedFrom.get();
        }
        if (kept == null) return "none seen as the window opened, none on " + name;
        if (!kept.isAttachedToWindow()) return "the one the window opened from is gone, none on " + name;
        if (!kept.canScrollVertically(1)) return "the one the window opened from has no page after it";
        return "the one the window opened from isn't on " + name;
    }

    /**
     * [player] came after the move on: when its video is on the page the viewer is on now, or it
     * shows nowhere yet (a player is bound before its page lays out its video), it's the reel in the
     * window from now on. A player on another page, the one Facebook gets ready after it, leaves the
     * window waiting, and so does one bound as the viewer went back a page and on again that shows
     * on no page: its page was the one passed on the way back (#626).
     */
    static void take(int look, Object player) {
        try {
            Activity floating;
            ViewGroup pager;
            synchronized (WindowNextReel.class) {
                if (look != round) return;
                floating = screen.get();
                pager = movedPager.get();
            }
            if (floating == null || pager == null || !floating.isInPictureInPictureMode() || !on()) {
                String why = floating == null ? "its screen is gone"
                        : pager == null ? "the Reels viewer behind it is gone"
                        : !on() ? "the switch is off"
                        : "the screen isn't in the window any more";
                Logger.printDebug(() -> "Picture-in-picture: player " + System.identityHashCode(player)
                        + " came after the move on, but " + why + ", so it isn't taken");
                return;
            }
            View page = pageOf(player, pager);
            boolean passed = page == null && passedOnTheWayBack(player);
            if (passed || (page != null && !onTop(page, pager))) {
                synchronized (WindowNextReel.class) {
                    if (look == round && settled != look) waiting = true;
                }
                Logger.printDebug(() -> "Picture-in-picture: player " + System.identityHashCode(player)
                        + (passed ? " was bound for the page passed on the way back and shows on no page now"
                        : " is on another page") + ", the window waits on");
                return;
            }
            synchronized (WindowNextReel.class) {
                if (look != round || settled == look) return;
                settled = look;
                waiting = false;
            }
            Window facebook = window;
            if (!facebook.arm(player)) {
                Logger.printDebug(() -> "Picture-in-picture: the next reel isn't one the window takes, the reel plays again");
                back(pager, look);
                replayLater(endedReel(), endedAt());
                endedBackInWindow(look);
                return;
            }
            if (!facebook.hand(player)) {
                // The viewer would open again around the reel that ended: it stays the window's reel.
                Object ended = endedReel();
                if (ended != null) facebook.arm(ended);
                Logger.printDebug(() -> "Picture-in-picture: the window's viewer can't be handed the next reel, the reel plays again");
                back(pager, look);
                replayLater(ended, endedAt());
                endedBackInWindow(look);
                return;
            }
            float shape = shape();
            boolean closed = facebook.close(floating);
            boolean opened = facebook.open(floating, shape);
            facebook.play(player);
            HookStatus.counted(FAMILY, MOVED_ON);
            Logger.printDebug(() -> "Picture-in-picture: the window went on to player " + System.identityHashCode(player)
                    + " (viewer closed " + closed + ", opened " + opened + ", " + shape + " wide)");
            if (opened) {
                fit(look, floating, player, shape);
                lookAgainLater(look, player, TAKEN_BACK_TRIES);
            }
        } catch (Throwable failure) {
            // A reel that can't be looked at leaves the wait for the next one, as a reel on another
            // page does: its seen() had ended the wait, so the reel bound on top after it was never
            // taken and the reel in the window played again (S22, 588, #626).
            boolean waits;
            synchronized (WindowNextReel.class) {
                waits = look == round && settled != look;
                if (waits) waiting = true;
            }
            Logger.printDebug(() -> "Picture-in-picture: player " + System.identityHashCode(player) + " couldn't be looked at ("
                    + failure.getClass().getSimpleName() + ")" + (waits ? ", the window waits on" : ""));
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** The shape the window's viewer opens in: the next reel's, as its arming read it, or portrait. */
    private static float shape() {
        double aspect = PictureInPicture.lastAspect;
        return aspect > 0 ? (float) aspect : PORTRAIT;
    }

    /** The fit on the video the window went on to last, or null. Main thread only. */
    @Nullable
    private static Fit fit;

    /** The players whose video was fitted to the window lately, the last one last (#750). Main thread only. */
    private static final ArrayDeque<WeakReference<Object>> fitted = new ArrayDeque<>();

    /** Keeps [player] for {@link #sizesAgain}, once. */
    private static void keepsFitted(Object player) {
        for (Iterator<WeakReference<Object>> each = fitted.iterator(); each.hasNext(); ) {
            Object held = each.next().get();
            if (held == null || held == player) each.remove();
        }
        fitted.addLast(new WeakReference<>(player));
        while (fitted.size() > RECENT) fitted.removeFirst();
    }

    /**
     * Keeps [player]'s video, just moved into the window's viewer, the size of the viewer's frame at
     * the reel's [shape]. Facebook's own move in sizes the video to the window, but a video handed to
     * the viewer this way kept its page's size, 1303x2316 in a 333x594 window (S22, 588, #626): the
     * window showed a 9:16 reel cut off on the right, a 4:5 one as a thin moving line.
     */
    private static void fit(int look, Activity floating, Object player, float shape) {
        View video = PictureInPicture.videoViews.of(player);
        if (video == null) video = PictureInPicture.views.of(player);
        if (video == null) return;
        Fit kept = fit;
        if (kept != null && kept.look == look && kept.video.get() == video) {
            kept.shape = shape;
            kept.later(video);
            return;
        }
        if (kept != null) kept.stop();
        ViewGroup pager;
        synchronized (WindowNextReel.class) {
            pager = movedPager.get();
        }
        Fit made = new Fit(look, floating, video, shape, pager);
        fit = made;
        keepsFitted(player);
        video.addOnLayoutChangeListener(made);
        made.later(video);
    }

    /** Whether [view] is inside [group]. */
    private static boolean inside(View view, @Nullable ViewGroup group) {
        if (group == null) return false;
        for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
            if (parent == group) return true;
        }
        return false;
    }

    /**
     * Fits the next reel's video to the window's frame each time it's laid out there, as a page that
     * binds after sizes it for the page again, and gives back the size it had before once it's on its
     * page again, the window closes or goes on to another reel. It keeps fitting while the reel plays
     * again in the window after a later move on found no reel: it stopped at that move on and gave the
     * video its page's size back in the window, so from the second reel's first end on the window
     * showed a third of it, about 3x zoomed (S22, 589, 2026-12-07, #578).
     */
    static final class Fit implements View.OnLayoutChangeListener {
        /**
         * The most times one video is fitted in one move on, so a page sizing it on each layout can't
         * fight it for good. Counted again from the next move on, as each one ends with the reel
         * playing again in the window or going on.
         */
        static final int MOST = 8;

        final int look;
        final WeakReference<Activity> floating;
        final WeakReference<View> video;
        /** The Reels viewer the video's page is in, from the move on that fitted it. */
        final WeakReference<ViewGroup> pager;
        volatile float shape;
        /** The move on the fits were counted in. */
        private int fitsIn;
        /** The size and gravity the video had before it was fitted, given back after. */
        private int width;
        private int height;
        private int gravity = FrameLayout.LayoutParams.UNSPECIFIED_GRAVITY;
        /** The size it was given, -1 while it isn't fitted. */
        private int fittedWidth = -1;
        private int fittedHeight = -1;
        /**
         * The page's move and scale, taken off while it's fitted and given back after. The page that
         * sizes the video again centres a video wider than the page by moving it, 111 px left for
         * 1303 px on the S22, and that move stayed on the fitted video: the window showed the reel's
         * left side cut off and black down its right third (S22, 588, #626).
         */
        private float movedX;
        private float movedY;
        private float scaledX = 1f;
        private float scaledY = 1f;
        private boolean placed;
        private int fits;
        private boolean posted;

        Fit(int look, Activity floating, View video, float shape, @Nullable ViewGroup pager) {
            this.look = look;
            this.floating = new WeakReference<>(floating);
            this.video = new WeakReference<>(video);
            this.pager = new WeakReference<>(pager);
            this.shape = shape;
            this.fitsIn = look;
        }

        @Override
        public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            later(view);
        }

        /** Looks again once the layout running now is over: a size set during one waits for the next. */
        void later(View view) {
            if (posted) return;
            posted = true;
            view.post(this::apply);
        }

        void apply() {
            posted = false;
            View view = video.get();
            try {
                if (view == null) {
                    stop();
                    return;
                }
                Activity screen = floating.get();
                int now;
                ViewGroup moved;
                synchronized (WindowNextReel.class) {
                    now = round;
                    moved = movedPager.get();
                }
                // A later move on that found no reel leaves this one in the window, so the fit stays
                // (#578); the window going on to another reel stops it from fit().
                if (screen == null || !screen.isInPictureInPictureMode() || !on()) {
                    stop();
                    return;
                }
                // Back on its page, which sizes it, until the window takes it in again.
                if (inside(view, pager.get()) || inside(view, moved)) {
                    giveBack(view);
                    return;
                }
                if (fitsIn != now) {
                    fitsIn = now;
                    fits = 0;
                }
                if (!(view.getParent() instanceof ViewGroup)) return;
                ViewGroup frame = (ViewGroup) view.getParent();
                int frameWidth = frame.getWidth() - frame.getPaddingLeft() - frame.getPaddingRight();
                int frameHeight = frame.getHeight() - frame.getPaddingTop() - frame.getPaddingBottom();
                ViewGroup.LayoutParams params = view.getLayoutParams();
                float aspect = shape;
                if (frameWidth <= 0 || frameHeight <= 0 || params == null || !(aspect > 0)) return;
                int w = frameWidth;
                int h = Math.round(frameWidth / aspect);
                if (h > frameHeight) {
                    h = frameHeight;
                    w = Math.round(frameHeight * aspect);
                }
                boolean sized = Math.abs(params.width - w) <= 1 && Math.abs(params.height - h) <= 1;
                float moveX = view.getTranslationX();
                float moveY = view.getTranslationY();
                float scaleX = view.getScaleX();
                float scaleY = view.getScaleY();
                boolean still = moveX == 0f && moveY == 0f && scaleX == 1f && scaleY == 1f;
                if (sized && still) return;
                if (fits >= MOST) return;
                int was = params.width;
                int wasHigh = params.height;
                if (!sized) {
                    if (params.width != fittedWidth || params.height != fittedHeight) {
                        // Someone else's size, the page's: the one to give back.
                        width = params.width;
                        height = params.height;
                        gravity = params instanceof FrameLayout.LayoutParams
                                ? ((FrameLayout.LayoutParams) params).gravity : FrameLayout.LayoutParams.UNSPECIFIED_GRAVITY;
                    }
                    params.width = w;
                    params.height = h;
                    if (params instanceof FrameLayout.LayoutParams) ((FrameLayout.LayoutParams) params).gravity = Gravity.CENTER;
                    fittedWidth = w;
                    fittedHeight = h;
                }
                if (!still) {
                    // Only the page moves or scales it while it's fitted: the move to give back.
                    movedX = moveX;
                    movedY = moveY;
                    scaledX = scaleX;
                    scaledY = scaleY;
                    placed = true;
                    view.setTranslationX(0f);
                    view.setTranslationY(0f);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                }
                fits++;
                if (!sized) view.setLayoutParams(params);
                HookStatus.counted(FAMILY, FITTED);
                int fitW = w;
                int fitH = h;
                Logger.printDebug(() -> "Picture-in-picture: the next reel's video fitted to the window, " + fitW + "x" + fitH
                        + " in " + frameWidth + "x" + frameHeight + " at " + aspect + " wide (it was " + was + "x" + wasHigh
                        + ", shown " + view.getWidth() + "x" + view.getHeight() + ", " + view.getClass().getName()
                        + ", moved " + moveX + "," + moveY + ", scaled " + scaleX + "," + scaleY
                        + (view instanceof TextureView ? ", drawn through " + ((TextureView) view).getTransform(null) : "") + ")");
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, FIT_HOOK, failure);
                stop();
            }
        }

        /**
         * Gives [view] back the size, move and scale it had before it was fitted, each unless someone
         * set it since.
         */
        private void giveBack(View view) {
            ViewGroup.LayoutParams params = view.getLayoutParams();
            if (fittedWidth >= 0 && params != null && params.width == fittedWidth && params.height == fittedHeight) {
                params.width = width;
                params.height = height;
                if (params instanceof FrameLayout.LayoutParams) ((FrameLayout.LayoutParams) params).gravity = gravity;
                view.setLayoutParams(params);
                int ownW = width;
                int ownH = height;
                Logger.printDebug(() -> "Picture-in-picture: the next reel's video has its own size again, " + ownW + "x" + ownH);
            }
            fittedWidth = -1;
            fittedHeight = -1;
            if (placed && view.getTranslationX() == 0f && view.getTranslationY() == 0f
                    && view.getScaleX() == 1f && view.getScaleY() == 1f) {
                view.setTranslationX(movedX);
                view.setTranslationY(movedY);
                view.setScaleX(scaledX);
                view.setScaleY(scaledY);
                float ownX = movedX;
                float ownY = movedY;
                Logger.printDebug(() -> "Picture-in-picture: the next reel's video is moved as its page had it again, " + ownX + "," + ownY);
            }
            placed = false;
        }

        /** Gives the size back and stops looking. */
        void stop() {
            View view = video.get();
            if (view != null) {
                giveBack(view);
                view.removeOnLayoutChangeListener(this);
            }
            if (fit == this) fit = null;
        }
    }

    private static void lookAgainLater(int look, Object player, int tries) {
        if (tries <= 0) return;
        WeakReference<Object> held = new WeakReference<>(player);
        Utils.runOnMainThreadDelayed(() -> takenBack(look, held.get(), tries), TAKEN_BACK_MS);
    }

    /**
     * [player], the reel the window just went on to, looked at again: when its video is back on its
     * page, the window's viewer is handed it, closed and opened around it again. The next reel's
     * page binds after the viewer opened and moves the video back onto the page, so the window
     * stayed black while the reel played behind it (S22, 588, #626). Over once the window goes on
     * again, closes, or the switch is off.
     */
    static void takenBack(int look, @Nullable Object player, int tries) {
        try {
            if (player == null) return;
            Activity floating;
            ViewGroup pager;
            synchronized (WindowNextReel.class) {
                if (look != round) return;
                floating = screen.get();
                pager = movedPager.get();
            }
            if (floating == null || pager == null || !floating.isInPictureInPictureMode() || !on()) return;
            if (pageOf(player, pager) != null) {
                Window facebook = window;
                if (!facebook.hand(player)) return;
                float shape = shape();
                boolean closed = facebook.close(floating);
                boolean opened = facebook.open(floating, shape);
                facebook.play(player);
                HookStatus.counted(FAMILY, TAKEN_BACK);
                Logger.printDebug(() -> "Picture-in-picture: " + TAKEN_BACK + " (player " + System.identityHashCode(player)
                        + ", viewer closed " + closed + ", opened " + opened + ")");
                if (opened) fit(look, floating, player, shape);
            }
            lookAgainLater(look, player, tries - 1);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * Right after the move on: a reel Facebook bound before it, a page ahead, whose video shows on
     * the page now on top, is the reel in the window from now on. Nothing binds for that page after
     * the scroll, since Facebook bound it already (S22, 588: the second reel in the window played
     * again). With none, the window waits on for a bind.
     */
    static void boundAhead(int look) {
        try {
            ViewGroup pager;
            List<Object> kept = new ArrayList<>();
            synchronized (WindowNextReel.class) {
                if (look != round || settled == look) return;
                pager = movedPager.get();
                Object ended = from.get();
                for (Iterator<WeakReference<Object>> each = recent.descendingIterator(); each.hasNext(); ) {
                    Object player = each.next().get();
                    if (player != null && player != ended) kept.add(player);
                }
            }
            if (pager == null) return;
            Object found = null;
            for (Object player : kept) {
                View page = pageOf(player, pager);
                if (page != null && onTop(page, pager)) {
                    found = player;
                    break;
                }
            }
            if (found == null) return;
            Object ahead = found;
            Logger.printDebug(() -> "Picture-in-picture: player " + System.identityHashCode(ahead)
                    + " was bound a page ahead, on the page now on top");
            take(look, ahead);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * Still nothing bound since the scroll, {@link #NUDGE_MS} on: at [stage] 1 the viewer goes back a
     * page and on again, so the page the scroll had to build is put back as one built ahead, and at 2
     * the screen is laid out by hand and the viewer scrolled a pixel there and back. Facebook binds
     * the next reel inside a scroll only when the page was built ahead, and the second reel's end in
     * the window had none: the window's own handoff left the viewer behind it unsettled, so it never
     * built the page after (S22, 588, #626; Background play's move on, 2026-11-22). The way back
     * binds the page it passes again, the reel the window had a reel before, and that player was
     * taken: its page was gone again by the time it was looked at, so it counted as one whose video
     * shows nowhere yet, and that reel played again in the window while the viewer behind went on
     * (S22, 588, 2026-12-02, #626). Players bound on the way are kept only, and the one on the page
     * on top after it is looked for. A pager the window's viewer hid is laid out on its own at 2
     * ({@link #layOutHidden}): the screen's pass skips a gone branch, so the page built under the
     * window never bound its reel and the way back took reel 1's again (emulator, 588, 2026-12-02).
     */
    static void nudge(int look, int stage) {
        try {
            ViewGroup pager;
            int by;
            synchronized (WindowNextReel.class) {
                if (look != round || settled == look || !waiting) return;
                pager = movedPager.get();
                by = movedBy;
            }
            if (pager == null || by <= 0 || !on()) return;
            if (stage == 1 && atTheEnd(pager)) {
                // Nothing after the window's reel to put back as a page built ahead: the way back would
                // only bring up the reel before it (S22, 590, #750).
                Logger.printDebug(() -> "Picture-in-picture: no next reel bound yet, the viewer behind the window is at the last reel Facebook loaded, "
                        + NextReel.pages(pager));
            } else if (stage == 1) {
                synchronized (WindowNextReel.class) {
                    goingBack = true;
                }
                try {
                    pager.scrollBy(0, -by);
                    pager.scrollBy(0, by);
                } finally {
                    synchronized (WindowNextReel.class) {
                        goingBack = false;
                    }
                }
                Logger.printDebug(() -> "Picture-in-picture: no next reel bound yet, the viewer behind the window went back a page and on again");
            } else {
                boolean hidden = !pager.isShown();
                if (hidden) layOutHidden(pager);
                NextReel.layOut(pager);
                if (stage == 2) {
                    Logger.printDebug(() -> "Picture-in-picture: no next reel bound yet, the viewer behind the window was laid out by hand"
                            + (hidden ? ", its pager on its own as the window's viewer hides it" : "") + ", " + NextReel.pages(pager));
                }
                onToALoadedReel(look, pager);
                // While Facebook loads the reels it was asked for, the page they fill gets a layout each time.
                boolean loading;
                synchronized (WindowNextReel.class) {
                    loading = askedRound == look;
                }
                if (loading && (stage + 1) * NUDGE_MS < MORE_WAIT_MS) {
                    int next = stage + 1;
                    Utils.runOnMainThreadDelayed(() -> nudge(look, next), NUDGE_MS);
                }
            }
            // Reels bound on the way back and on again only were kept, so the one on the page on top is looked for now.
            Utils.runOnMainThread(() -> {
                boundAhead(look);
                if (stage == 1) askForMore(look, pager);
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * Lays [pager] out at its own size, its pages with it. The window's viewer hides each view of the
     * screen behind it (GONE, {@link PictureInPicture#hiding}), Android's layout passes and the root
     * laid out by hand ({@link NextReel#layOut}) pass over a hidden branch, and a scroll only moves
     * the pages it has. So the page the move on had to build under the window, which asks for a
     * layout once its reel's views are ready, never got one, and Facebook never bound its reel: from
     * the second reel's end on, the reel in the window played again every time (emulator, 588,
     * 2026-12-02, #626). The first end's page was built while the screen still showed.
     */
    static void layOutHidden(ViewGroup pager) {
        int width = pager.getWidth();
        int height = pager.getHeight();
        if (width <= 0 || height <= 0) return;
        pager.forceLayout();
        pager.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        pager.layout(pager.getLeft(), pager.getTop(), pager.getRight(), pager.getBottom());
    }

    /**
     * Still nothing bound once the viewer went back a page and on again: Facebook is asked for more
     * reels, as the viewer's loading page asks when it shows, which it never does behind the window's
     * viewer, and the wait runs on to {@link #MORE_WAIT_MS}. A Page's reels in the window stopped at
     * the third one's end, the last Facebook had loaded, with nothing bound through the move on, the
     * way back and the layout by hand (S22, 588, 2026-12-02, #626).
     */
    private static void askForMore(int look, ViewGroup pager) {
        synchronized (WindowNextReel.class) {
            if (look != round || settled == look || !waiting) return;
        }
        boolean asked;
        try {
            asked = NextReel.askForMoreBehindWindow(pager);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return;
        }
        if (!asked) return;
        synchronized (WindowNextReel.class) {
            if (look != round) return;
            askedRound = look;
        }
        HookStatus.counted(FAMILY, ASKED_MORE);
        Logger.printDebug(() -> "Picture-in-picture: no next reel loaded behind the window, so Facebook was asked for more reels, "
                + NextReel.pages(pager));
    }

    /** {@link #WAIT_MS} went by: over, unless Facebook was asked for more reels, which get till {@link #MORE_WAIT_MS}. */
    static void waitedOut(int look) {
        boolean loading;
        synchronized (WindowNextReel.class) {
            loading = askedRound == look;
        }
        if (loading) {
            Utils.runOnMainThreadDelayed(() -> gaveUp(look), MORE_WAIT_MS - WAIT_MS);
            return;
        }
        gaveUp(look);
    }

    /** No reel was taken within the wait: the viewer goes back a page and the reel plays again. */
    static void gaveUp(int look) {
        try {
            ViewGroup pager;
            synchronized (WindowNextReel.class) {
                // Over even while a reel seen just now waits to be looked at, so it can't start the wait again.
                if (look != round || settled == look) return;
                settled = look;
                waiting = false;
                pager = movedPager.get();
            }
            HookStatus.counted(FAMILY, NONE_BOUND);
            Logger.printDebug(() -> "Picture-in-picture: no next reel was bound behind the window, the reel plays again, "
                    + (pager == null ? "its viewer gone" : NextReel.pages(pager)));
            back(pager, look);
            replayLater(endedReel(), endedAt());
            endedBackInWindow(look);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The reel that ended plays again in the window after move on [look]: when its video showed in the
     * window as it ended, it's looked at as the next reel's is after a move on ({@link #takenBack}), and
     * the window opened around it again when its page took it back. The way back a page and on again
     * binds the page of the reel in the window too, which moved its video back onto that page under the
     * window: from the second reel's end on, the reel played again behind a black window, sound and all
     * (S22, 589, 2026-12-07, #578).
     */
    private static void endedBackInWindow(int look) {
        Object ended;
        synchronized (WindowNextReel.class) {
            if (look != round || !endedInWindow) return;
            ended = from.get();
        }
        takenBack(look, ended, TAKEN_BACK_TRIES);
    }

    @Nullable
    private static synchronized Object endedReel() {
        return from.get();
    }

    private static synchronized long endedAt() {
        return endedAt;
    }

    /** Looks at [player], the reel left in the window at its end at [at], once {@link #REPLAY_MS} have gone by. */
    private static void replayLater(@Nullable Object player, long at) {
        if (player == null) return;
        WeakReference<Object> held = new WeakReference<>(player);
        Utils.runOnMainThreadDelayed(() -> replay(held.get(), at), REPLAY_MS);
    }

    /**
     * [player], the reel in the window whose video ended at [at], starts again from its start when
     * it stands still: not when it's out of the window or playing again on its own, or when the end's
     * loop check said it plays once.
     */
    static void replay(@Nullable Object player, long at) {
        try {
            if (player == null || PictureInPicture.windowScreen(player) == null) return;
            Window facebook = window;
            if (Boolean.FALSE.equals(facebook.loops(at))) {
                Logger.printDebug(() -> "Picture-in-picture: the reel in the window plays once, it stays at its end");
                return;
            }
            if (facebook.playing(player)) return;
            facebook.replay(player);
            HookStatus.counted(FAMILY, REPLAYED);
            Logger.printDebug(() -> "Picture-in-picture: the reel in the window stood still at its end, started again from its start");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, REPLAY_HOOK, failure);
        }
    }

    /**
     * Puts the viewer back where it was before move on [look]: the window's reel's page at its top
     * then, while that page is still in the viewer between there and a page up, otherwise a page back.
     * A page back went past it when the move on reached the last reel loaded: the loading page after
     * it was laid out 436 high after the move, the viewer came down to close the gap, and a page back
     * from there brought up the reel before it with the window's reel's top under it (S22, 590, #750).
     */
    private static void back(@Nullable ViewGroup pager, int look) {
        int by;
        View ended;
        int top;
        synchronized (WindowNextReel.class) {
            if (look != round) return;
            by = movedBy;
            movedBy = 0;
            ended = endedPage.get();
            top = endedTop;
            endedPage = new WeakReference<>(null);
        }
        if (pager == null || by <= 0) return;
        if (ended != null && ended.getParent() == pager && ended.getTop() <= top && ended.getTop() >= top - by) {
            int up = ended.getTop() - top;
            if (up != 0) pager.scrollBy(0, up);
            return;
        }
        pager.scrollBy(0, -by);
    }

    /** The page of [pager] nearest its top, when one is within half its height of it, or null. */
    @Nullable
    private static View pageOnTop(ViewGroup pager) {
        View found = null;
        for (int i = 0; i < pager.getChildCount(); i++) {
            View page = pager.getChildAt(i);
            if (onTop(page, pager) && (found == null || Math.abs(page.getTop()) < Math.abs(found.getTop()))) found = page;
        }
        return found;
    }

    /**
     * Whether the move on left the window's reel's page on top of [pager]: there was no whole page
     * after it to go to, only Facebook's loading page, 436 high on the S22 (590, #750).
     */
    private static boolean atTheEnd(ViewGroup pager) {
        View ended;
        synchronized (WindowNextReel.class) {
            ended = endedPage.get();
        }
        return ended != null && ended.getParent() == pager && onTop(ended, pager);
    }

    /**
     * At the end of what's loaded, once the reels Facebook was asked for fill a page under the
     * window's reel's, the viewer goes on to it, so its reel binds there and is taken. They filled
     * pages a page less the loading page down, never on top, so the reel bound there was left as one
     * on another page (#750).
     */
    private static void onToALoadedReel(int look, ViewGroup pager) {
        View ended;
        int top;
        synchronized (WindowNextReel.class) {
            if (look != round || settled == look) return;
            ended = endedPage.get();
            top = endedTop;
        }
        if (ended == null || ended.getParent() != pager || !onTop(ended, pager)) return;
        View after = null;
        for (int i = 0; i < pager.getChildCount(); i++) {
            View page = pager.getChildAt(i);
            if (page == ended || page.getTop() < ended.getBottom() - 1) continue;
            if (after == null || page.getTop() < after.getTop()) after = page;
        }
        // The loading page is the one after until reels come in.
        if (after == null || after.getWidth() != pager.getWidth() || after.getHeight() * 2 <= pager.getHeight()) return;
        int down = after.getTop() - top;
        if (down <= 0) return;
        synchronized (WindowNextReel.class) {
            if (look != round) return;
            movedBy += down;
        }
        pager.scrollBy(0, down);
        Logger.printDebug(() -> "Picture-in-picture: the reels Facebook loaded put a page after the window's reel, the viewer behind went on "
                + down + " to it, " + NextReel.pages(pager));
    }

    /** The page of [pager] [player]'s video shows on, or null when it shows nowhere known in [pager]. */
    @Nullable
    private static View pageOf(Object player, ViewGroup pager) {
        View video = videoOf(player);
        if (video == null) return null;
        View page = video;
        ViewParent parent = page.getParent();
        while (parent instanceof View && parent != pager) {
            page = (View) parent;
            parent = page.getParent();
        }
        return parent == pager ? page : null;
    }

    /** The view [player]'s video shows in, or the one it's attached to, or null. */
    @Nullable
    private static View videoOf(Object player) {
        View video = PictureInPicture.videoViews.of(player);
        return video != null ? video : PictureInPicture.views.of(player);
    }

    private static boolean onTop(View page, ViewGroup pager) {
        return Math.abs(page.getTop()) < Math.max(1, pager.getHeight()) / 2;
    }

    /** Whether [player] was bound while the viewer went back a page and on again since the move on. */
    private static synchronized boolean passedOnTheWayBack(Object player) {
        for (WeakReference<Object> each : left) {
            if (each.get() == player) return true;
        }
        return false;
    }

    /** Keeps [player] as the newest of the reel players bound last. Called holding the lock. */
    private static void remember(Object player) {
        for (Iterator<WeakReference<Object>> each = recent.iterator(); each.hasNext(); ) {
            Object kept = each.next().get();
            if (kept == null || kept == player) each.remove();
        }
        recent.addLast(new WeakReference<>(player));
        while (recent.size() > RECENT) recent.removeFirst();
    }

    /** Forgets any move on, the players kept and the viewer the window opened from. */
    static synchronized void forget() {
        recent.clear();
        screen = new WeakReference<>(null);
        from = new WeakReference<>(null);
        movedPager = new WeakReference<>(null);
        openedFrom = new WeakReference<>(null);
        if (linesUp != null) linesUp.stop();
        linesUp = null;
        endedPage = new WeakReference<>(null);
        endedTop = 0;
        movedBy = 0;
        endedInWindow = false;
        waiting = false;
        goingBack = false;
        askedRound = -1;
        left.clear();
        round++;
    }

    /** Facebook's own: Picture-in-picture's arming, the patch's viewer stubs and the player reader. */
    static final class Facebooks implements Window {
        private volatile Constructor<?> config;

        @Override
        public boolean arm(Object player) {
            return PictureInPicture.armForWindow(player);
        }

        @Override
        public boolean close(Activity screen) {
            return closeViewer(screen);
        }

        @Override
        public boolean open(Activity screen, float aspect) throws Exception {
            Constructor<?> made = config;
            if (made == null) {
                made = Class.forName(CONFIG).getConstructor(int.class, String.class, float.class);
                config = made;
            }
            return openViewer(screen, made.newInstance(0, "", aspect));
        }

        @Override
        public void play(Object player) throws Exception {
            BackgroundPlay.PlayerReader reader = BackgroundPlay.reader;
            if (!reader.playing(player)) reader.play(player);
        }

        @Override
        public boolean hand(Object player) {
            return viewerPlayer(player);
        }

        @Override
        public boolean playing(Object player) throws Exception {
            return BackgroundPlay.reader.playing(player);
        }

        @Override
        public void replay(Object player) throws Exception {
            BackgroundPlay.PlayerReader reader = BackgroundPlay.reader;
            reader.seek(player, 0);
            reader.play(player);
        }

        @Override
        public boolean resize(Object player, int height, int width) {
            return resizeVideo(player, height, width);
        }

        @Nullable
        @Override
        public String videoId(Object player) throws Exception {
            return BackgroundPlay.reader.videoId(player);
        }

        @Nullable
        @Override
        public Boolean loops(long endedAt) {
            return ReelLoop.answeredAround(endedAt, PictureInPicture.LOOP_MS);
        }
    }
}
