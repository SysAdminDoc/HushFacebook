/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.VelocityTracker;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EdgeEffect;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;

import app.morphe.extension.facebook.misc.AppLock;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Plays the videos in Saved one after another (#404).
 *
 * <p>A reel tapped on Facebook's Saved page opens in a Reels viewer of its own, and when it ends or
 * you swipe up, the viewer goes on to suggested reels ("Up next"), never the next thing you saved.
 * Facebook 585 has no route that plays Saved in order: its saved reels link bounces back to the
 * main screen, and both Saved and Your library's saved reels play the tapped one, then suggestions
 * (S22 2026-11-08). So this goes back to the Saved page and taps the next card for you.
 *
 * <p>The patch hands {@link #touched} each finger press on Facebook's screens, and this keeps the
 * card a press landed on: a child of a scrolling list (a RecyclerView, or anything that scrolls up
 * or down) with another child of the same width beside it, the shape of Saved's grid of cards. A
 * Reels viewer opening from Saved ({@link #viewerOpening}, origin "saved::fb_shorts_viewer") within
 * {@link #TOUCH_WINDOW_MS} of such a press starts a chain, and the screen created for it is the
 * chain's viewer. While that viewer is in front with nothing over it, a reel ending there
 * ({@link #ended}) or a second reel taking its screen ({@link #bound}) closes it. Once the Saved
 * page is back, the card after the one played (by its label when it has one, else its place in the
 * grid, left to right and then down) is scrolled into view if it has to be and tapped, and the
 * viewer that opens starts the chain again. The last saved video closes as well, and with no card
 * after it the chain ends on Saved. A card the chain taps can be a saved post, which opens a post
 * page instead and used to end the chain there (#404, a reporter's video): a screen that comes in
 * front from the chain's own tap with no saved video starting is closed again ({@link #closePost})
 * and the card after it tapped. Facebook 588 shows that post page as a window over Saved's own
 * screen instead ({@link #checkPostWindow}), which gets a Back the same way. Back from the viewer, another viewer opening from anywhere but
 * Saved, the Saved page closing, a page that doesn't come back within {@link #RETURN_WINDOW_MS},
 * the switch going off and Pause each end the chain.
 *
 * <p>Facebook's own swipe showed a suggested reel before the viewer closed, and a swipe down had
 * nothing to go back to (#404, a reporter's video). So in the chain's viewer an up or down drag is
 * taken from Facebook once it passes the touch slop: Facebook gets a cancel, the video follows the
 * finger, and a long enough or quick enough swipe slides it off and plays the next saved video, or
 * the one before for a swipe down, while anything shorter slides back. A swipe down on the first
 * card slides back too. While the viewer closes and Saved taps the next card, a black cover lies
 * over the Saved page, taken off once the next video's screen is in front or the chain ends. That
 * screen, and any window the chain's tap brings up over Saved, is black itself from its first frame
 * until its video settles into place or it's closed ({@link SettleCover}), so neither Facebook moving
 * the new video up under the status bar nor a post being skipped shows between two videos. With
 * Stay on a saved video when it ends on, an end leaves the video where Facebook does and only a
 * swipe moves on.
 *
 * <p>Those covers aren't plain black when they can help it (#404, 2026-11-26: about two seconds of
 * black between two videos). While Saved is in front, as a chain starts from a press and before each
 * tap the chain makes, the cards beside the one opening are drawn into small pictures
 * ({@link SavedPictures}), and the covers draw the picture of the card the chain is moving to. A swipe
 * slides that picture in as the video goes off, so the swipe lands on it and the video then takes its
 * place. Each move's steps are timed ({@link Timeline}) and logged once the next item shows.
 *
 * <p>With Show saved posts in the row on, a saved post the chain's tap opens as a window over Saved
 * stays open instead ({@link #stopOnPost}, #404: the reporter wanted posts in the row too). Its
 * window's touches are watched ({@link #postTouched}): while the post can still scroll the way the
 * finger goes they're Facebook's, and past its end an up or down swipe slides it off and plays the
 * next saved item, or the one before, the way a swipe on a saved video does. With Slide between
 * saved posts on (#721), every up or down swipe does, however far the post could still scroll.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, Facebook's viewer
 * goes on as it was. Cards' labels are only compared, never written anywhere.
 *
 * <p>With Play the feed's Reels row in order on, the same goes for a Reels row in the feed (#599):
 * a reel tapped there opens Facebook's own viewer (origin "newsfeed::fb_shorts_viewer"), which went
 * on to suggested reels too, never the next tile in the row (S22 2026-11-26). A viewer opening from
 * the feed starts a chain only when the press landed on a tile in a row that goes sideways
 * ({@link Card#row}), so a reel posted in the feed on its own still plays the way Facebook plays it.
 * Back on the feed, a next tile off the edge of the row is scrolled into view sideways, and since a
 * row only holds reels, nothing a tile opens is closed as a post. Only a swipe moves along the row:
 * a reel from it that ends stays where Facebook leaves it, starting over or, with Play reels once on,
 * stopping on its last frame, since Facebook's own viewer never goes on by itself (#599, a reporter
 * on 0.26.0). Stay on a saved video when it ends is Saved's alone. Past the row's last reel, the
 * "See more reels" card that ends the row included, a swipe up is left to Facebook's viewer, which
 * goes on to its suggested reels ({@link #hasNext}).
 */
public final class SavedChain {
    static final String FAMILY = FamilyNames.REEL_DECLUTTER;

    /** The press observer's name in the diagnostics report. */
    static final String TOUCH_HOOK = "Saved page taps";

    /** The chain's name in the diagnostics report. */
    static final String CHAIN_HOOK = "Saved videos in a row";

    /** Counted each time the next saved video is tapped open. */
    static final String NEXT = "Next saved video opened";

    /** The surface Facebook names in a player origin for a video opened from Saved. */
    static final String SAVED_SURFACE = "saved";

    /** The surface Facebook names in a player origin for a reel opened from the feed, a Reels row's included (#599). */
    static final String FEED_SURFACE = "newsfeed";

    /** The feed's chain's name in the diagnostics report (#599). */
    static final String ROW_HOOK = "Feed Reels row in order";

    /** Counted each time the next reel in a feed's Reels row is tapped open (#599). */
    static final String ROW_NEXT = "Next reel in the row opened";

    /** Counted each time a swipe goes back to the reel before in a feed's Reels row (#599). */
    static final String ROW_PREVIOUS = "Previous reel in the row opened";

    /** How long after a press on a card the viewer opening from Saved counts as that card's. */
    static final long TOUCH_WINDOW_MS = 3000;

    /** How long after the viewer starts opening a new screen counts as the viewer. */
    static final long SCREEN_WINDOW_MS = 5000;

    /** A reel that ends this soon after its viewer opened is taken as a leftover, not the saved one. */
    static final long OPEN_GUARD_MS = 1000;

    /** A second reel taking the viewer's screen this soon after the first is Facebook settling in, not a swipe. */
    static final long SWIPE_GUARD_MS = 700;

    /** How long the Saved page has to come back after the viewer closes. */
    static final long RETURN_WINDOW_MS = 4000;

    /** How long the Saved page gets to settle after it's back, before the next card is tapped. */
    static final long SETTLE_MS = 350;

    /** How long a scroll gets to settle before the next card is looked for again. */
    static final long SCROLL_SETTLE_MS = 300;

    /** How long apart the chain looks at a Reels row tile to see whether the row is still sliding (#599). */
    static final long ROW_STILL_MS = 120;

    /** How many looks that see a Reels row still sliding the chain takes before it taps anyway. */
    static final int MAX_ROW_WAITS = 20;

    /** How long the made-up finger stays down. */
    static final long PRESS_MS = 60;

    /** Scrolls tried while looking for the next card. */
    static final int MAX_SCROLLS = 4;

    /** Where on a card the tap lands, down from its top: in the picture, clear of the menu button below it. */
    static final float TAP_DOWN = 0.35f;

    /** Widths within this many pixels count as the same. */
    static final int SAME_PX = 2;

    /**
     * A child of a feed's Reels row narrower than this share of a reel's tile is the row's end card,
     * not a reel (#599): 588 ends the row with a "See more reels" card 478 pixels wide against 706 for
     * a tile on the S22, while its narrower first tile is 683.
     */
    static final float ROW_TILE_SHARE = 0.85f;

    /** The end card's description on an English phone, for one as wide as a tile (#599). Only ever compared. */
    static final String ROW_END_LABEL = "See more reels";

    /** A card's tap point has to be this far inside the list's visible part, as a share of its height. */
    static final float EDGE_SHARE = 0.08f;

    /** The swipe takeover's name in the diagnostics report. */
    static final String SWIPE_HOOK = "Saved video swipes";

    /** Counted each time a swipe goes back to the saved video before. */
    static final String PREVIOUS = "Previous saved video opened";

    /** A drag past this share of the viewer's height is a swipe, however slow. */
    static final float SWIPE_SHARE = 0.12f;

    /** A drag moving faster than this, in dp a second, is a swipe, however short. */
    static final float FLING_DP_PER_SECOND = 350f;

    /** How long the video takes to slide off or back. */
    static final long SLIDE_MS = 160;

    /** How long the cover stays on Saved after the next video's screen is in front, while it opens. */
    static final long UNCOVER_MS = 400;

    /** The longest the cover stays on Saved, whatever happens. */
    static final long COVER_MS = RETURN_WINDOW_MS + 2000;

    /**
     * How long a screen a tapped card opened is in front, with no saved video starting, before it
     * counts as a post. Facebook's Reels viewer says where it opens from as it's built, before it's
     * in front, so this only waits out a slow one.
     */
    static final long POST_CHECK_MS = 500;

    /** How often, after the chain's tap, Saved is checked for a new window to keep black. Under a frame. */
    static final long WINDOW_POLL_MS = 4;

    /** How many posts in a row the chain closes before it gives up on Saved. */
    static final int MAX_POSTS_SKIPPED = 12;

    /** Counted each time a card the chain tapped opened a post, which it closed for the card after it. */
    static final String POST_SKIPPED = "Saved post skipped";

    /** Counted each time a saved post the chain's tap opened stays open, with Show saved posts in the row on. */
    static final String POST_SHOWN = "Saved post kept in the row";

    /** The clock for tests, or null for the uptime clock. */
    @Nullable static LongSupplier clockForTests;

    private static final WeakReference<Activity> NO_SCREEN = new WeakReference<>(null);
    private static final WeakReference<Object> NO_PLAYER = new WeakReference<>(null);

    /** A card a finger pressed: where it sat in its list and how big it is. Read and moved on the main thread. */
    static final class Card {
        final WeakReference<Activity> page;
        final WeakReference<ViewGroup> list;
        int left;
        int top;
        final int width;
        final int height;
        final Class<?> tileClass;
        @Nullable final Class<?> hitClass;
        @Nullable final String label;
        final long at;
        /** Whether the card sits in a row that goes sideways, like a Reels row in the feed (#599). */
        final boolean row;
        /**
         * In a row going sideways, the reel tiles after and before the card as it was pressed, and their
         * descriptions. 589 describes a tile as "View reel by" its author and, as its viewer closes,
         * slides the row so the reel the viewer ended on sits where the pressed tile was. Neither the
         * card's place nor its description then points back at it when reels share an author, while a
         * tile the row only slid along is still the same reel (#599).
         */
        final WeakReference<View> after;
        final WeakReference<View> before;
        @Nullable final String afterLabel;
        @Nullable final String beforeLabel;
        /**
         * In a row going sideways, whether the row's end card sat just past the row's edge as the card
         * was pressed, with no tile laid out after the card ({@link #endCardPastEdge}, #599).
         */
        final boolean endPastEdge;

        Card(Activity page, ViewGroup list, View card, long at) {
            this.page = new WeakReference<>(page);
            this.list = new WeakReference<>(list);
            left = card.getLeft();
            top = card.getTop();
            width = card.getWidth();
            height = card.getHeight();
            tileClass = card.getClass();
            hitClass = hitClass(card);
            label = labelOf(card);
            this.at = at;
            row = inRow(list, card);
            View next = null;
            View previous = null;
            boolean end = false;
            if (row) {
                List<View> tiles = tiles(list, this);
                int index = tiles.indexOf(card);
                if (index >= 0 && index + 1 == tiles.size() && list.canScrollHorizontally(1) && !endCardAfter(list, this)) {
                    end = endCardPastEdge(list, card, this);
                    // The look past the edge laid the row out again.
                    tiles = tiles(list, this);
                    index = tiles.indexOf(card);
                }
                if (index >= 0 && index + 1 < tiles.size()) next = tiles.get(index + 1);
                if (index > 0) previous = tiles.get(index - 1);
            }
            endPastEdge = end;
            after = new WeakReference<>(next);
            before = new WeakReference<>(previous);
            afterLabel = labelOf(next);
            beforeLabel = labelOf(previous);
        }
    }

    /** A viewer a saved card opened, and how far its trip back to the Saved page has got. */
    static final class Chain {
        final Card card;
        final long openedAt;
        WeakReference<Activity> viewer = NO_SCREEN;
        WeakReference<Object> player = NO_PLAYER;
        long boundAt;
        boolean moving;
        boolean returned;
        int scrolls;
        /** Which card Saved taps once it's back: 1 the one after, -1 the one before. */
        int direction = 1;
        /** How many posts in a row the chain has closed to get here (#404). */
        int postsSkipped;
        /** Whether the chain's own tap opened this viewer, which then stays black while its video settles. */
        boolean chained;
        /** Whether the viewer opened from a Reels row in the feed rather than from Saved (#599). */
        final boolean feed;
        /** Where in the window the row tile tapped next sat at the last look, and how many looks saw it move. */
        int rowLeft = Integer.MIN_VALUE;
        int rowWaits;
        /** The pictures of the cards after and before this one, for the move on from it. */
        volatile SavedPictures.Pair pictures = SavedPictures.Pair.NONE;

        Chain(Card card, long openedAt) {
            this(card, openedAt, false);
        }

        Chain(Card card, long openedAt, boolean feed) {
            this.card = card;
            this.openedAt = openedAt;
            this.feed = feed;
        }
    }

    /** The card the chain just tapped on Saved, until a saved video opens from it or it's known to be a post. */
    static final class Tapped {
        final WeakReference<Activity> page;
        final long at;
        final int direction;
        final int postsSkipped;
        /** Whether the tap was on a Reels row in the feed, where nothing a tile opens is a post to skip (#599). */
        final boolean feed;
        /** The dialog windows already over the Saved page when the chain tapped, which aren't the card's. */
        final List<WeakReference<View>> windowsBefore = new ArrayList<>();
        /** The windows the tap brought up over Saved, kept black until it's known what they are. Main thread. */
        final List<WeakReference<View>> blackedOut = new ArrayList<>();
        /** The post window the chain is closing, which keeps its black as it goes. Main thread. */
        WeakReference<View> closing = new WeakReference<>(null);
        /** The pictures of the cards after and before the tapped one, taken as Saved showed them. */
        SavedPictures.Pair pictures = SavedPictures.Pair.NONE;

        Tapped(Activity page, long at, int direction, int postsSkipped, boolean feed, List<View> windowsBefore) {
            this.page = new WeakReference<>(page);
            this.at = at;
            this.direction = direction;
            this.postsSkipped = postsSkipped;
            this.feed = feed;
            for (View window : windowsBefore) this.windowsBefore.add(new WeakReference<>(window));
        }

        boolean hadBefore(View window) {
            for (WeakReference<View> old : windowsBefore) {
                if (old.get() == window) return true;
            }
            return false;
        }
    }

    /** A finger on the chain's viewer, watched for an up or down swipe. Main thread only. */
    static final class Drag {
        final WeakReference<Activity> viewer;
        final Chain chain;
        final float downX;
        final float downY;
        final int slop;
        boolean taken;
        boolean dropped;
        WeakReference<View> moved = new WeakReference<>(null);
        /** How fast the finger goes. A lift often lands right where the last move did, so two events can't tell. */
        @Nullable private VelocityTracker tracker = VelocityTracker.obtain();

        Drag(Activity viewer, Chain chain, MotionEvent down) {
            this.viewer = new WeakReference<>(viewer);
            this.chain = chain;
            downX = down.getX();
            downY = down.getY();
            slop = ViewConfiguration.get(viewer).getScaledTouchSlop();
            track(down);
        }

        void track(MotionEvent event) {
            if (tracker != null) tracker.addMovement(event);
        }

        /** The finger's speed up or down in pixels a second, down positive. */
        float speed() {
            if (tracker == null) return 0;
            tracker.computeCurrentVelocity(1000);
            return tracker.getYVelocity();
        }

        void forget() {
            if (tracker != null) tracker.recycle();
            tracker = null;
        }

        /** The top view of the viewer's window, or null. */
        @Nullable
        View root() {
            Activity screen = viewer.get();
            Window window = screen == null ? null : screen.getWindow();
            return window == null ? null : window.peekDecorView();
        }
    }

    /**
     * A saved post the chain's tap opened and left open (#404): its window over the Saved page, the
     * card it came from, and a finger on it. Main thread only.
     */
    static final class PostStop {
        final Card card;
        final WeakReference<Activity> page;
        final WeakReference<View> window;
        final WeakReference<Dialog> dialog;
        /** The pictures of the cards after and before the post's. */
        final SavedPictures.Pair pictures;
        boolean pressed;
        boolean taken;
        boolean dropped;
        /** Sliding off to the next saved item, so no new finger is taken. */
        boolean leaving;
        /** Whether the post could still scroll down, and up, when the finger went down. */
        boolean scrollsDown;
        boolean scrollsUp;
        float downX;
        float downY;
        int slop;
        @Nullable private VelocityTracker tracker;

        PostStop(Card card, Activity page, View window, @Nullable Dialog dialog, SavedPictures.Pair pictures) {
            this.card = card;
            this.page = new WeakReference<>(page);
            this.window = new WeakReference<>(window);
            this.dialog = new WeakReference<>(dialog);
            this.pictures = pictures;
        }

        void press(MotionEvent down, View root) {
            forget();
            pressed = true;
            downX = down.getX();
            downY = down.getY();
            slop = ViewConfiguration.get(root.getContext()).getScaledTouchSlop();
            scrollsDown = postScrolls(root, root, 1);
            scrollsUp = postScrolls(root, root, -1);
            tracker = VelocityTracker.obtain();
            track(down);
        }

        void track(MotionEvent event) {
            if (tracker != null) tracker.addMovement(event);
        }

        /** The finger's speed up or down in pixels a second, down positive. */
        float speed() {
            if (tracker == null) return 0;
            tracker.computeCurrentVelocity(1000);
            return tracker.getYVelocity();
        }

        void forget() {
            pressed = false;
            taken = false;
            dropped = false;
            if (tracker != null) tracker.recycle();
            tracker = null;
        }

        /** What follows the finger: the post window's content, else the whole window. */
        @Nullable
        View moved() {
            View root = window.get();
            if (root == null) return null;
            View content = root.findViewById(android.R.id.content);
            return content != null ? content : root;
        }
    }

    @Nullable private static Card lastCard;
    @Nullable private static Chain chain;
    @Nullable private static Tapped tapped;
    @Nullable private static Drag drag;
    /** The saved post the chain stopped on, with Show saved posts in the row on (#404). Written holding the lock. */
    @Nullable private static volatile PostStop postStop;
    /**
     * The event {@link #touched} read last, with its times and its action as left after the read, and
     * the answer it got. Facebook reuses event objects, so the times and action tell a second read of
     * one event from the next event in the same object. Main thread only.
     */
    @Nullable private static MotionEvent readEvent;
    private static long readDownTime;
    private static long readEventTime;
    private static int readAction;
    private static boolean readAnswer;
    /** The window of the Saved page the chain covered in black, and that page. */
    private static WeakReference<View> cover = new WeakReference<>(null);
    private static WeakReference<Activity> coveredPage = NO_SCREEN;
    private static int coverToken;
    private static WeakReference<Activity> resumed = NO_SCREEN;
    private static WeakReference<Activity> lastCreated = NO_SCREEN;
    private static long lastCreatedAt;
    private static boolean watching;
    @Nullable private static Card directPress;
    private static float pressX;
    private static float pressY;

    private SavedChain() {
    }

    /**
     * Injection point, first thing in Facebook's screens' touch dispatch: keeps the card a finger
     * press lands on, for a viewer that opens from it, and in the chain's viewer takes an up or down
     * swipe from Facebook. True keeps the event from Facebook. Never throws.
     *
     * Facebook 587's Saved page and viewer hand each event to a delegate that runs the base screen's
     * dispatch with the same event, so both hooks read it. The second read gets the first one's
     * answer: read again, the move a swipe was taken on is a cancel by then, which used to end the
     * swipe and leave the rest of it to Facebook's pager (#404).
     */
    public static boolean touched(@Nullable Activity activity, @Nullable MotionEvent event) {
        if (activity == null || event == null) return false;
        if (event == readEvent && event.getDownTime() == readDownTime && event.getEventTime() == readEventTime
                && event.getActionMasked() == readAction) {
            return readAnswer;
        }
        boolean answer = read(activity, event);
        readEvent = event;
        readDownTime = event.getDownTime();
        readEventTime = event.getEventTime();
        readAction = event.getActionMasked();
        readAnswer = answer;
        return answer;
    }

    /** One event's first read, for {@link #touched}. */
    private static boolean read(Activity activity, MotionEvent event) {
        try {
            int action = event.getActionMasked();
            if (action != MotionEvent.ACTION_DOWN) {
                if (directPress != null) directTouch(activity, event, action);
                return dragged(activity, event, action);
            }
            directPress = null;
            Drag old = drag;
            drag = null;
            if (old != null) old.forget();
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, TOUCH_HOOK);
            if (!on()) return false;
            Card card = cardAt(activity, event.getX(), event.getY());
            Chain current;
            synchronized (SavedChain.class) {
                lastCard = card;
                current = chain;
                if (current == null || current.moving || current.viewer.get() != activity || !viewerInFront(current)) {
                    current = null;
                }
            }
            if (current != null && activity.hasWindowFocus()) drag = new Drag(activity, current, event);
            if (card != null && card.label != null && card.hitClass != null && chain == null && tapped == null
                    && savedOn() && Settings.SAVED_POSTS_IN_ROW.get()) {
                directPress = card;
                pressX = event.getX();
                pressY = event.getY();
            }
            return false;
        } catch (Throwable failure) {
            Drag lost = drag;
            drag = null;
            if (lost != null) {
                lost.forget();
                if (lost.taken) slideBack(lost);
            }
            HookStatus.threw(FAMILY, TOUCH_HOOK, failure);
            return false;
        }
    }

    /** A hand-opened post has no player origin. Wait for a short tap on a Saved card,
     * then watch only a new full-size dialog. Never close or cover a window on this path. */
    private static void directTouch(Activity page, MotionEvent event, int action) {
        Card card = directPress;
        if (card == null) return;
        int slop = ViewConfiguration.get(page).getScaledTouchSlop();
        boolean tap = card == lastCard && page == card.page.get()
                && Math.abs(pressX - event.getX()) <= slop && Math.abs(pressY - event.getY()) <= slop
                && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
        if (tap && action == MotionEvent.ACTION_MOVE) return;
        directPress = null;
        if (!tap || action != MotionEvent.ACTION_UP || chain != null || tapped != null) return;
        ViewGroup list = card.list.get();
        if (list == null || card.height * 2 < card.width || list.canScrollHorizontally(1)
                || list.canScrollHorizontally(-1)) return;
        int[] at = new int[2];
        list.getLocationInWindow(at);
        float x = (pressX - at[0] - card.left) / card.width;
        float y = (pressY - at[1] - card.top) / card.height;
        // Keep the header's overflow and the footer's Share button out of the gesture.
        if (x < .08f || x > .92f || y > .75f || !SavedCards.onSaved(page)) return;
        List<View> before = dialogsOver(page);
        if (!before.isEmpty()) return;
        Tapped opened = new Tapped(page, card.at, 1, 0, false, before);
        Utils.runOnMainThreadDelayed(() -> checkDirectPost(opened, card, null), POST_CHECK_MS);
    }

    private static void checkDirectPost(Tapped opened, Card card, @Nullable View candidate) {
        try {
            Activity page = opened.page.get();
            ViewGroup list = card.list.get();
            if (card != lastCard || chain != null || tapped != null || page == null || page != resumed.get()
                    || page.isFinishing() || list == null || !list.isAttachedToWindow() || !savedOn()
                    || !Settings.SAVED_POSTS_IN_ROW.get() || now() - card.at > TOUCH_WINDOW_MS) return;
            View post = newDialogOver(page, opened);
            if (candidate != null && post != candidate) return;
            View base = page.getWindow().getDecorView();
            // A native collection opens an empty dialog before its post controls arrive.
            // Wait only for that same window and within the original tap's time limit.
            if (post == null || post.getHeight() < base.getHeight() * .8f
                    || post.getWidth() < base.getWidth() * .8f || !SavedCards.postActions(post)) {
                if (now() - card.at + POST_CHECK_MS <= TOUCH_WINDOW_MS) {
                    Utils.runOnMainThreadDelayed(() -> checkDirectPost(opened, card, post), POST_CHECK_MS);
                }
                return;
            }
            if (dialogOf(post) == null || !SavedCards.onSaved(page)) return;
            opened.pictures = SavedPictures.around(list, card);
            stopOnPost(opened, page, post, card);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * The rest of a finger's way across the chain's viewer. Until it passes the touch slop up or down
     * it's Facebook's. Then Facebook gets a cancel, the video follows the finger, and the lift
     * decides between the next saved video, the one before and staying.
     */
    private static boolean dragged(Activity activity, MotionEvent event, int action) {
        Drag current = drag;
        if (current == null || current.viewer.get() != activity) return false;
        boolean ends = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
        if (current.dropped) {
            if (ends) drag = null;
            return false;
        }
        current.track(event);
        float dx = event.getX() - current.downX;
        float dy = event.getY() - current.downY;
        if (!current.taken) {
            if (ends) {
                drag = null;
                current.forget();
                return false;
            }
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                drop(current);
                return false;
            }
            if (action != MotionEvent.ACTION_MOVE) return false;
            if (Math.abs(dx) > current.slop && Math.abs(dx) >= Math.abs(dy)) {
                drop(current);
                return false;
            }
            if (Math.abs(dy) <= current.slop || Math.abs(dy) <= Math.abs(dx)) return false;
            synchronized (SavedChain.class) {
                if (chain != current.chain || current.chain.moving || !viewerInFront(current.chain)) {
                    drop(current);
                    return false;
                }
            }
            if (!on(current.chain)) {
                drop(current);
                return false;
            }
            if (dy < 0 && !hasNext(current.chain)) {
                // Past the row's last reel the swipe is Facebook's: its viewer goes on to its own
                // suggested reels, where closing it left the feed with nothing to open (#599).
                Logger.printDebug(() -> name(current.chain) + ": a swipe up on the row's last reel, left to Facebook");
                drop(current);
                return false;
            }
            current.taken = true;
            current.moved = new WeakReference<>(activity.findViewById(android.R.id.content));
            HookStatus.bound(FAMILY, SWIPE_HOOK);
            SavedPictures.peek(current.root(), current.moved.get(), current.chain.pictures);
            follow(current, dy);
            event.setAction(MotionEvent.ACTION_CANCEL);
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            follow(current, dy);
        } else if (action == MotionEvent.ACTION_UP) {
            drag = null;
            follow(current, dy);
            release(current, dy);
        } else if (action == MotionEvent.ACTION_CANCEL) {
            drag = null;
            current.forget();
            slideBack(current);
        }
        return true;
    }

    /** Leaves the rest of the finger's way to Facebook. */
    private static void drop(Drag current) {
        current.dropped = true;
        current.forget();
    }

    /** Moves the video with the finger, and the next item's picture past its edge with it. */
    private static void follow(Drag current, float dy) {
        View moved = current.moved.get();
        if (moved != null) moved.setTranslationY(dy);
        SavedPictures.moved(current.root());
    }

    /** The finger lifted after a taken drag: slide off to the next or previous saved video, or back. */
    private static void release(Drag current, float dy) {
        float speed = current.speed();
        current.forget();
        View moved = current.moved.get();
        Activity viewer = current.viewer.get();
        if (moved == null || viewer == null) return;
        float height = Math.max(1, moved.getHeight());
        float fling = FLING_DP_PER_SECOND * viewer.getResources().getDisplayMetrics().density;
        int direction = 0;
        if (dy < 0 && (-dy > height * SWIPE_SHARE || -speed > fling)) direction = 1;
        else if (dy > 0 && (dy > height * SWIPE_SHARE || speed > fling)) direction = -1;
        if (direction == -1 && !hasPrevious(current.chain)) {
            Logger.printDebug(() -> name(current.chain) + ": a swipe down on the first one, so it stays");
            direction = 0;
        }
        if (direction == 1 && !hasNext(current.chain)) {
            // Taken going down, so Facebook's pager already had its cancel and can't go on (#599).
            Logger.printDebug(() -> name(current.chain) + ": a swipe up on the row's last reel, so it stays");
            direction = 0;
        }
        if (direction == 0) {
            slideBack(current);
            return;
        }
        int way = direction;
        long since = now();
        moved.animate().translationY(-way * height).setDuration(SLIDE_MS);
        SavedPictures.moved(current.root());
        Utils.runOnMainThreadDelayed(() -> {
            try {
                if (!leave(current.chain, way > 0 ? "a swipe up" : "a swipe down", way, since)) slideBack(current);
            } catch (Throwable failure) {
                slideBack(current);
                disarm();
                HookStatus.threw(FAMILY, SWIPE_HOOK, failure);
            }
        }, SLIDE_MS);
    }

    /** Puts the video back where Facebook had it, the picture past its edge going with it. */
    private static void slideBack(Drag current) {
        View moved = current.moved.get();
        if (moved != null) moved.animate().translationY(0).setDuration(SLIDE_MS);
        SavedPictures.slidesBack(current.root());
    }

    /**
     * Whether Saved, or the feed's Reels row, may hold a card before the chain's: one is shown before
     * it, or the list scrolls back up or to the left.
     */
    static boolean hasPrevious(Chain current) {
        return hasPrevious(current.card);
    }

    /** The same, for the chain's [card]. */
    static boolean hasPrevious(Card card) {
        ViewGroup list = card.list.get();
        return list != null && (previousTile(list, card) != null || list.canScrollVertically(-1)
                || (card.row && list.canScrollHorizontally(-1)));
    }

    /**
     * Whether the feed's Reels row may hold a tile after the chain's: one is laid out past it, or the
     * row still scrolls on to the right with no end card laid out past it, nor found just past the
     * row's edge as the tile was pressed (#599). The row's end card is no reel, so a tile with only
     * that after it is the row's last. Saved always may, since only Saved back in front can tell what
     * sits below the fold, and so may a row that's gone.
     */
    static boolean hasNext(Chain current) {
        Card card = current.card;
        if (!current.feed || !card.row) return true;
        ViewGroup list = card.list.get();
        if (list == null || nextTile(list, card) != null) return true;
        return list.canScrollHorizontally(1) && !endCardAfter(list, card) && !card.endPastEdge;
    }

    /**
     * Called as Facebook's Reels viewer opens, with its player origin as text. One from Saved starts
     * a chain from the card pressed just before it, and so does one from the feed when that card sat
     * in a Reels row (#599). One from anywhere else ends any chain. Never throws.
     */
    public static void viewerOpening(@Nullable String origin) {
        try {
            boolean feed = origin != null && fromFeed(origin);
            if (origin == null || (!feed && !fromSaved(origin))) {
                disarm();
                return;
            }
            Card card;
            boolean byChain;
            SavedPictures.Pair tappedPictures;
            synchronized (SavedChain.class) {
                card = lastCard;
                if (card == null && chain != null) return; // The same viewer asking again.
                byChain = tapped != null;
                tappedPictures = tapped != null ? tapped.pictures : SavedPictures.Pair.NONE;
                lastCard = null;
                chain = null;
                tapped = null; // A saved video, so the card the chain tapped was no post.
            }
            // A feed reel that starts no chain still ends any other, as every viewer not from Saved did.
            if (!(feed ? rowOn() : savedOn())) {
                if (feed) disarm();
                return;
            }
            String name = feed ? ROW_HOOK : CHAIN_HOOK;
            long at = now();
            if (card == null || at - card.at > TOUCH_WINDOW_MS || card.page.get() == null) {
                if (feed) disarm();
                Logger.printDebug(() -> name + ": a video opened with no card pressed just before it");
                return;
            }
            if (feed && !card.row) {
                disarm();
                Logger.printDebug(() -> name + ": a reel opened from the feed, not from a Reels row");
                return;
            }
            HookStatus.bound(FAMILY, name);
            Chain started = new Chain(card, at, feed);
            started.chained = byChain;
            started.pictures = tappedPictures;
            synchronized (SavedChain.class) {
                Activity created = lastCreated.get();
                if (created != null && created != card.page.get() && lastCreatedAt >= card.at) {
                    started.viewer = new WeakReference<>(created);
                }
                chain = started;
            }
            if (!byChain) {
                // Saved is still in front and drawn as the viewer opens, so the cards beside the one
                // pressed are drawn now, before its image views can let their images go.
                Utils.runOnMainThreadNowOrLater(() -> started.pictures = SavedPictures.around(card.list.get(), card));
            }
            Logger.printDebug(() -> name + ": a video opened from the card at " + card.left + "," + card.top
                    + " (" + card.width + "x" + card.height + ")");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * Injection point's hand-off, as a video ends. In a chain from Saved, that plays the next saved
     * video. A reel from a feed's Reels row stays where it ended (#599). Never throws.
     */
    public static void ended(@Nullable Object player) {
        try {
            Chain current;
            synchronized (SavedChain.class) {
                current = chain;
                if (current == null || current.moving || !viewerInFront(current)) return;
                if (now() - current.openedAt < OPEN_GUARD_MS) return;
            }
            if (current.feed || Settings.SAVED_VIDEOS_STAY_ON_END.get()) return;
            advance(current, "the video ended", now());
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * Hand-off as a reel takes the Reels viewer's screen. The chain's first is the saved video, and
     * another one later is a swipe on to the next, which plays the next saved video instead. Never throws.
     */
    public static void bound(@Nullable Object player) {
        try {
            if (player == null) return;
            Chain current;
            synchronized (SavedChain.class) {
                current = chain;
                if (current == null || current.moving) return;
                Object held = current.player.get();
                long at = now();
                if (held == null || (held != player && at - current.boundAt < SWIPE_GUARD_MS)) {
                    current.player = new WeakReference<>(player);
                    current.boundAt = at;
                    return;
                }
                if (held == player || !viewerInFront(current)) return;
            }
            advance(current, "a swipe", now());
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * Closes the chain's viewer, on the main thread, so Saved can open the next card. The last saved
     * video closes too: a card after it may sit below the fold, so only Saved can tell, and when there's
     * none the chain ends there rather than in Facebook's suggestions. [since] is when [why] happened.
     */
    private static void advance(Chain current, String why, long since) {
        if (!on(current)) {
            disarm();
            return;
        }
        Utils.runOnMainThread(() -> {
            try {
                if (!hasNext(current)) {
                    // Facebook's viewer went on past the row's last reel to its suggested reels (#599).
                    disarm();
                    Logger.printDebug(() -> name(current) + ": " + why + " past the row's last reel, so Facebook's "
                            + "suggested reels go on");
                    return;
                }
                leave(current, why, 1, since);
            } catch (Throwable failure) {
                disarm();
                HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
            }
        });
    }

    /**
     * On the main thread: covers the Saved page, with the picture of the card [direction] away from
     * the chain's on it when there is one, and closes the chain's viewer with no animation, so Saved
     * taps that card. [since] is when the move started. False when the viewer stays.
     */
    private static boolean leave(Chain current, String why, int direction, long since) {
        if (!on(current)) {
            disarm();
            return false;
        }
        Activity viewer;
        synchronized (SavedChain.class) {
            if (chain != current || current.moving) return false;
            viewer = current.viewer.get();
        }
        if (viewer == null || viewer.isFinishing()) return false;
        if (!viewer.hasWindowFocus()) {
            Logger.printDebug(() -> name(current) + ": " + why + " with something over the video, so it stays");
            return false;
        }
        if (current.card.list.get() == null) {
            disarm();
            return false;
        }
        synchronized (SavedChain.class) {
            current.moving = true;
            current.direction = direction;
        }
        Logger.printDebug(() -> name(current) + ": " + why + ", back to " + (current.feed ? "the feed" : "Saved")
                + " for the " + (direction > 0 ? "next" : "previous") + " one");
        SavedPictures.coming(current.pictures.toward(direction));
        Window shown = viewer.getWindow();
        SavedPictures.remember(shown != null ? shown.getDecorView() : null);
        Timeline.start(why + (current.feed ? " in a Reels row" : ""), since);
        coverPage(current.card.page.get());
        // The closed viewer's window stays up until Saved draws, seconds on a slow phone, and after a
        // swipe its video has slid off, so Facebook's own page under it showed ("No More", #404).
        if (shown != null) SettleCover.blackOut(shown.getDecorView());
        viewer.finish();
        viewer.overridePendingTransition(0, 0);
        Timeline.step("viewer closed");
        Utils.runOnMainThreadDelayed(() -> giveUp(current), RETURN_WINDOW_MS);
        return true;
    }

    /**
     * On the main thread, [POST_CHECK_MS] after [screen] came in front from a card the chain tapped:
     * with no saved video started from it and [screen] still in front, the card was a post or
     * something else that isn't a video (#404). The chain closes it with no animation, keeps Saved
     * covered, and taps the card after the post once Saved is back, or the one before it after a
     * swipe down. A card the user pressed is never closed, and after [MAX_POSTS_SKIPPED] posts in a
     * row the chain ends there.
     */
    static void closePost(Activity screen, Tapped opened) {
        try {
            Activity page = opened.page.get();
            synchronized (SavedChain.class) {
                if (tapped != opened) return;
                if (page == null || screen == page || screen.isFinishing() || screen != resumed.get()) {
                    tapped = null;
                    return;
                }
            }
            if (opened.feed) return; // A Reels row's tiles open reels, so nothing they open is closed (#599).
            Chain skipped = skip(opened, page, screen);
            if (skipped == null) {
                synchronized (SavedChain.class) {
                    if (chain != null && chain.viewer.get() == screen) return; // A saved video after all.
                }
                SettleCover.lift(screen.getWindow().getDecorView());
                Timeline.revealed("a post, which it stops on");
                SavedPictures.coming(null);
                return;
            }
            skipped(opened);
            SavedPictures.coming(opened.pictures.toward(opened.direction));
            coverPage(page);
            screen.finish();
            screen.overridePendingTransition(0, 0);
            Timeline.step("post closed");
            Utils.runOnMainThreadDelayed(() -> giveUp(skipped), RETURN_WINDOW_MS);
        } catch (Throwable failure) {
            disarm();
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * On the main thread, [POST_CHECK_MS] after the chain's tap lifts, and again every [POST_CHECK_MS]
     * until [TOUCH_WINDOW_MS] has passed: with no saved video started from the card, a new dialog
     * window over the Saved page's own screen is the post Facebook opened from it. Facebook 588 shows
     * a saved post that way, in a window over Saved with no screen of its own, so {@link #closePost}
     * never hears of it (#404, S22 2026-11-22). That window's dialog gets the Back a finger on the
     * phone's Back would give it, and once it's gone the card after the post is tapped.
     */
    static void checkPostWindow(Tapped opened) {
        try {
            Activity page;
            synchronized (SavedChain.class) {
                if (tapped != opened || chain != null) return;
                page = opened.page.get();
            }
            if (page == null || page.isFinishing() || !savedOn()) return;
            View post = newDialogOver(page, opened);
            if (post == null) {
                if (now() - opened.at + POST_CHECK_MS <= TOUCH_WINDOW_MS) {
                    Utils.runOnMainThreadDelayed(() -> checkPostWindow(opened), POST_CHECK_MS);
                }
                return;
            }
            if (Settings.SAVED_POSTS_IN_ROW.get() && stopOnPost(opened, page, post, null)) return;
            Chain skipped = skip(opened, page, page);
            if (skipped == null) {
                Timeline.revealed("a post, which it stops on");
                SavedPictures.coming(null);
                return;
            }
            opened.closing = new WeakReference<>(post);
            synchronized (SavedChain.class) {
                skipped.returned = true; // Saved never left: the post was a window over it.
            }
            skipped(opened);
            SavedPictures.coming(opened.pictures.toward(opened.direction));
            coverPage(page);
            Dialog dialog = dialogOf(post);
            if (dialog != null) {
                pressBack(dialog);
            } else {
                pressEscape(post);
            }
            Timeline.step("post closed");
            long since = now();
            WeakReference<View> window = new WeakReference<>(post);
            WeakReference<Dialog> closing = new WeakReference<>(dialog);
            Utils.runOnMainThreadDelayed(() -> afterPostWindow(skipped, window, closing, since, false), SETTLE_MS);
        } catch (Throwable failure) {
            disarm();
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * Taps the card after a post whose window got a Back or an Escape, once it's gone. A window still
     * up at the first look kept that, so its dialog, when there is one, is dismissed ([dismissed]).
     */
    private static void afterPostWindow(Chain skipped, WeakReference<View> window, WeakReference<Dialog> closing,
            long since, boolean dismissed) {
        try {
            synchronized (SavedChain.class) {
                if (chain != skipped) return;
            }
            View post = window.get();
            if (post != null && post.getWindowToken() != null && post.isShown()) {
                if (now() - since < RETURN_WINDOW_MS) {
                    Dialog dialog = closing.get();
                    if (!dismissed && dialog != null) dialog.dismiss();
                    Utils.runOnMainThreadDelayed(() -> afterPostWindow(skipped, window, closing, since, true), SETTLE_MS);
                } else {
                    disarm();
                    SettleCover.lift(post);
                    Logger.printDebug(() -> "Saved videos in a row: the post's window stayed open, so the chain ends there");
                }
                return;
            }
            Timeline.step("post window gone");
            tapNext(skipped);
        } catch (Throwable failure) {
            disarm();
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * With Show saved posts in the row on, keeps the post [opened]'s tap brought up over [page] open
     * instead of closing it (#404): its black comes off, so does Saved's, and its window's touches go
     * to {@link #postTouched} first. False when the post isn't the chain's or its window can't be
     * watched, and then it's closed as before.
     */
    private static boolean stopOnPost(Tapped opened, Activity page, View post, @Nullable Card direct) {
        Window window;
        try {
            window = readWindows ? windowField(post) : null;
        } catch (Throwable unreadable) {
            window = null;
        }
        Window.Callback facebooks = window == null ? null : window.getCallback();
        if (facebooks == null) {
            Logger.printDebug(() -> "Saved videos in a row: the post's window can't be watched for a swipe, so it's skipped");
            return false;
        }
        Dialog dialog = dialogOf(post);
        PostStop stop;
        synchronized (SavedChain.class) {
            if (chain != null || (direct == null ? tapped != opened : tapped != null || lastCard != direct)) return false;
            Card card = lastCard;
            if (card == null || card.page.get() != page || card.at < opened.at) return false;
            tapped = null;
            lastCard = null;
            stop = new PostStop(card, page, post, dialog, opened.pictures);
            postStop = stop;
        }
        if (!Proxy.isProxyClass(facebooks.getClass()) || !(Proxy.getInvocationHandler(facebooks) instanceof PostWatcher)) {
            window.setCallback((Window.Callback) Proxy.newProxyInstance(Window.Callback.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, new PostWatcher(facebooks)));
        }
        uncover();
        SettleCover.lift(post);
        Timeline.revealed("a saved post, which stays");
        SavedPictures.coming(null);
        HookStatus.bound(FAMILY, CHAIN_HOOK);
        HookStatus.counted(FAMILY, POST_SHOWN);
        Logger.printDebug(() -> "Saved videos in a row: the card opened a post, which stays until a swipe past its end");
        return true;
    }

    /** Hands a saved post window's touches to {@link #postTouched} first, and every call on to Facebook's callback. */
    static final class PostWatcher implements InvocationHandler {
        final Window.Callback facebooks;

        PostWatcher(Window.Callback facebooks) {
            this.facebooks = facebooks;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName()) && postTouched((MotionEvent) args[0])) {
                return true;
            }
            try {
                return method.invoke(facebooks, args);
            } catch (InvocationTargetException thrown) {
                throw thrown.getCause();
            }
        }
    }

    /**
     * A finger on the saved post the chain stopped on (#404). While the post can still scroll the way
     * the finger goes, it's Facebook's. Past the post's end, an up or down drag is taken once it passes
     * the touch slop: Facebook gets a cancel, the post follows the finger, and a long or quick enough
     * swipe slides it off to the next saved item, or the one before, while anything shorter slides
     * back. True keeps the event from Facebook. Never throws.
     */
    static boolean postTouched(MotionEvent event) {
        PostStop stop = postStop;
        if (stop == null) return false;
        try {
            View root = stop.window.get();
            if (root == null || !root.isShown() || stop.leaving) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                stop.forget();
                if (!savedOn() || !Settings.SAVED_POSTS_IN_ROW.get()) return false;
                stop.press(event, root);
                return false;
            }
            if (!stop.pressed) return false;
            boolean ends = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (stop.dropped) {
                if (ends) stop.forget();
                return false;
            }
            stop.track(event);
            float dx = event.getX() - stop.downX;
            float dy = event.getY() - stop.downY;
            if (!stop.taken) {
                if (ends) {
                    stop.forget();
                    return false;
                }
                if (action == MotionEvent.ACTION_POINTER_DOWN) {
                    stop.dropped = true;
                    return false;
                }
                if (action != MotionEvent.ACTION_MOVE) return false;
                if (Math.abs(dx) > stop.slop && Math.abs(dx) >= Math.abs(dy)) {
                    stop.dropped = true;
                    return false;
                }
                if (Math.abs(dy) <= stop.slop || Math.abs(dy) <= Math.abs(dx)) return false;
                // With Slide between saved posts on, every swipe pages, as on a reel (#721).
                if (!Settings.SAVED_POSTS_SLIDE.get() && (dy < 0 ? stop.scrollsDown : stop.scrollsUp)) {
                    stop.dropped = true; // The post still scrolls that way: Facebook's.
                    return false;
                }
                stop.taken = true;
                HookStatus.bound(FAMILY, SWIPE_HOOK);
                SavedPictures.peek(root, stop.moved(), stop.pictures);
                followPost(stop, dy);
                event.setAction(MotionEvent.ACTION_CANCEL);
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                followPost(stop, dy);
            } else if (action == MotionEvent.ACTION_UP) {
                followPost(stop, dy);
                releasePost(stop, dy);
            } else if (action == MotionEvent.ACTION_CANCEL) {
                stop.forget();
                slidePostBack(stop);
            }
            return true;
        } catch (Throwable failure) {
            stop.forget();
            slidePostBack(stop);
            HookStatus.threw(FAMILY, SWIPE_HOOK, failure);
            return false;
        }
    }

    /** Whether a view in [root] that's a third of [window]'s height or more can still scroll [direction] (1 down, -1 up). */
    static boolean postScrolls(View root, View window, int direction) {
        if (!root.isShown()) return false;
        if (root.getHeight() * 3 >= window.getHeight() && root.canScrollVertically(direction)) return true;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (postScrolls(group.getChildAt(i), window, direction)) return true;
            }
        }
        return false;
    }

    /** Moves the post with the finger. */
    private static void followPost(PostStop stop, float dy) {
        View moved = stop.moved();
        if (moved != null) moved.setTranslationY(dy);
        SavedPictures.moved(stop.window.get());
    }

    /** Puts the post back where Facebook had it. */
    private static void slidePostBack(PostStop stop) {
        View moved = stop.moved();
        if (moved != null) moved.animate().translationY(0).setDuration(SLIDE_MS);
        SavedPictures.slidesBack(stop.window.get());
    }

    /** The finger lifted after a taken drag on the post: slide off to the next or previous saved item, or back. */
    private static void releasePost(PostStop stop, float dy) {
        float speed = stop.speed();
        stop.forget();
        View moved = stop.moved();
        View root = stop.window.get();
        if (moved == null || root == null) return;
        float height = Math.max(1, moved.getHeight());
        float fling = FLING_DP_PER_SECOND * root.getResources().getDisplayMetrics().density;
        int direction = 0;
        if (dy < 0 && (-dy > height * SWIPE_SHARE || -speed > fling)) direction = 1;
        else if (dy > 0 && (dy > height * SWIPE_SHARE || speed > fling)) direction = -1;
        if (direction == -1 && !hasPrevious(stop.card)) {
            Logger.printDebug(() -> "Saved videos in a row: a swipe down on a post with nothing saved before it, so it stays");
            direction = 0;
        }
        if (direction == 0) {
            slidePostBack(stop);
            return;
        }
        int way = direction;
        long since = now();
        stop.leaving = true;
        moved.animate().translationY(-way * height).setDuration(SLIDE_MS);
        SavedPictures.moved(root);
        Utils.runOnMainThreadDelayed(() -> {
            try {
                if (!leavePost(stop, way, since)) {
                    stop.leaving = false;
                    slidePostBack(stop);
                }
            } catch (Throwable failure) {
                stop.leaving = false;
                slidePostBack(stop);
                disarm();
                HookStatus.threw(FAMILY, SWIPE_HOOK, failure);
            }
        }, SLIDE_MS);
    }

    /**
     * Closes the saved post [stop] and, once it's gone, taps the card [direction] away from it: Saved
     * is covered, the post keeps black as it goes, and its dialog gets the Back the phone's Back would
     * give it. The black has the picture of the card it's moving to on it when there is one. [since]
     * is when the finger lifted. False when the post isn't the chain's any more.
     */
    private static boolean leavePost(PostStop stop, int direction, long since) {
        Activity page = stop.page.get();
        View root = stop.window.get();
        if (page == null || page.isFinishing() || root == null || !root.isShown() || !savedOn()) return false;
        Chain next = new Chain(stop.card, now());
        next.viewer = new WeakReference<>(page);
        next.moving = true;
        next.returned = true; // Saved never left: the post was a window over it.
        next.direction = direction;
        synchronized (SavedChain.class) {
            if (postStop != stop || chain != null) return false;
            postStop = null;
            chain = next;
        }
        Logger.printDebug(() -> "Saved videos in a row: a swipe " + (direction > 0 ? "up" : "down")
                + " past the post, back to Saved for the " + (direction > 0 ? "next" : "previous") + " one");
        SavedPictures.coming(stop.pictures.toward(direction));
        Timeline.start(direction > 0 ? "a swipe up past a post" : "a swipe down past a post", since);
        coverPage(page);
        SettleCover.blackOut(root);
        Dialog dialog = stop.dialog.get();
        if (dialog != null) {
            pressBack(dialog);
        } else {
            pressEscape(root);
        }
        Timeline.step("post closed");
        long closed = now();
        WeakReference<View> window = new WeakReference<>(root);
        WeakReference<Dialog> closing = new WeakReference<>(dialog);
        Utils.runOnMainThreadDelayed(() -> afterPostWindow(next, window, closing, closed, false), SETTLE_MS);
        return true;
    }

    /**
     * The chain that skips the post [opened]'s tap brought up over [page], shown by [screen], or null
     * when it isn't the chain's to close: a video started, the press wasn't the chain's own, the switch
     * is off, or [MAX_POSTS_SKIPPED] posts in a row were closed already, which ends the chain on this one.
     */
    @Nullable
    private static Chain skip(Tapped opened, Activity page, Activity screen) {
        synchronized (SavedChain.class) {
            if (tapped != opened) return null;
            tapped = null;
            if (chain != null) return null;
            Card card = lastCard;
            if (card == null || card.page.get() != page || card.at < opened.at) return null;
            if (!savedOn()) return null;
            if (opened.postsSkipped >= MAX_POSTS_SKIPPED) {
                Logger.printDebug(() -> "Saved videos in a row: " + MAX_POSTS_SKIPPED
                        + " posts in a row, so it stops on this one");
                return null;
            }
            lastCard = null;
            Chain skipped = new Chain(card, now());
            skipped.viewer = new WeakReference<>(screen);
            skipped.moving = true;
            skipped.direction = opened.direction;
            skipped.postsSkipped = opened.postsSkipped + 1;
            chain = skipped;
            return skipped;
        }
    }

    private static void skipped(Tapped opened) {
        HookStatus.bound(FAMILY, CHAIN_HOOK);
        HookStatus.counted(FAMILY, POST_SKIPPED);
        Logger.printDebug(() -> "Saved videos in a row: the card opened a post, not a video, so it's closed for the "
                + (opened.direction > 0 ? "next" : "previous") + " one");
    }

    /**
     * Every {@link #WINDOW_POLL_MS} from the chain's tap until it's known what the card opened, lays
     * black over any new window over Saved, so a saved post doesn't show while the chain waits to
     * close it (#404: on the S22 one showed for 0.4 s between two videos, 2026-11-22). The checks are
     * asynchronous messages, which Android runs ahead of the frame a new window waits for, so one
     * lands before the post first draws. Once the tap is settled, every window but the post being
     * closed gets its black lifted. Main thread.
     */
    private static void blackOutNewWindows(Tapped opened) {
        Handler handler = asyncMain();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                boolean more = false;
                try {
                    more = blackOutNew(opened);
                } catch (Throwable failure) {
                    HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
                }
                if (more) {
                    handler.postDelayed(this, WINDOW_POLL_MS);
                } else {
                    liftUnclosed(opened);
                }
            }
        }, WINDOW_POLL_MS);
    }

    @Nullable private static Handler asyncMain;

    /** A main-thread handler whose messages don't wait behind a frame. */
    private static Handler asyncMain() {
        Handler handler = asyncMain;
        if (handler == null) asyncMain = handler = Handler.createAsync(Looper.getMainLooper());
        return handler;
    }

    /** Blacks out each window that came over Saved after [opened]. False once that tap is settled. */
    private static boolean blackOutNew(Tapped opened) {
        Activity page;
        synchronized (SavedChain.class) {
            if (tapped != opened) return false;
            page = opened.page.get();
        }
        if (page == null || page.isFinishing() || !savedOn() || now() - opened.at > TOUCH_WINDOW_MS) return false;
        for (View window : windowsOver(page, false)) {
            if (opened.hadBefore(window) || SettleCover.blackedOut(window)) continue;
            SettleCover.blackOut(window);
            opened.blackedOut.add(new WeakReference<>(window));
            Timeline.step("next window up");
        }
        return true;
    }

    /** Lifts the black off the windows [opened]'s tap brought up, all but the post the chain is closing. */
    private static void liftUnclosed(Tapped opened) {
        View closing = opened.closing.get();
        for (WeakReference<View> held : opened.blackedOut) {
            View window = held.get();
            if (window != null && window != closing) SettleCover.lift(window);
        }
        opened.blackedOut.clear();
    }

    /** Whether [screen], just created, came from the chain's own tap: it stays black while it settles. Holding the lock. */
    private static boolean openedByChain(Activity screen) {
        Tapped card = tapped;
        if (card != null && card.page.get() != screen && now() - card.at <= TOUCH_WINDOW_MS) return true;
        Chain current = chain;
        return current != null && current.chained && !current.moving && current.viewer.get() == screen
                && screen != current.card.page.get();
    }

    /**
     * The dialog windows showing over [page]'s screen: windows of the plain application type that
     * belong to it, by its token or by the screen their views were made for. Empty when the phone
     * won't list its windows.
     */
    static List<View> dialogsOver(Activity page) {
        return windowsOver(page, true);
    }

    /** The same, with [shownOnly] false also a window Android hasn't laid out or drawn yet. */
    private static List<View> windowsOver(Activity page, boolean shownOnly) {
        List<View> found = new ArrayList<>();
        Window window = page.getWindow();
        List<View> roots = AppLock.windowsForDiagnostics();
        if (window == null || roots == null) return found;
        IBinder token = window.getAttributes().token;
        View base = window.getDecorView();
        for (View root : roots) {
            if (root == null || root == base) continue;
            if (shownOnly && (root.getWindowToken() == null || !root.isShown())) continue;
            ViewGroup.LayoutParams params = root.getLayoutParams();
            if (!(params instanceof WindowManager.LayoutParams)) continue;
            WindowManager.LayoutParams attributes = (WindowManager.LayoutParams) params;
            if (attributes.type != WindowManager.LayoutParams.TYPE_APPLICATION) continue;
            if ((token != null && attributes.token == token) || activityOf(root.getContext()) == page) found.add(root);
        }
        return found;
    }

    /** The screen [context] was made for, unwrapping wrappers, or null. */
    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int i = 0; context != null && i < 10; i++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /** The dialog window over [page] that came after the chain's tap and holds the focus, or null. */
    @Nullable
    private static View newDialogOver(Activity page, Tapped opened) {
        List<View> dialogs = dialogsOver(page);
        for (int i = dialogs.size() - 1; i >= 0; i--) {
            View dialog = dialogs.get(i);
            if (opened.hadBefore(dialog)) continue;
            if (dialog.hasWindowFocus() || !page.hasWindowFocus()) return dialog;
        }
        return null;
    }

    /**
     * Gives [dialog] the Back the phone's Back button would. Facebook's windows take Back through
     * Android's back callbacks, so a Back key handed to the window's views does nothing there (S22
     * 2026-11-22), and an app can't send keys through the phone's input.
     */
    @SuppressWarnings("deprecation")
    private static void pressBack(Dialog dialog) {
        dialog.onBackPressed();
    }

    /**
     * Hands the window whose top view is [root] a press and lift of Escape, for a post window whose
     * dialog can't be read. Since Android 14 a dialog cancels on Escape, a keyboard's way out, even
     * where Back goes through Android's back callbacks.
     */
    private static void pressEscape(View root) {
        long at = SystemClock.uptimeMillis();
        root.dispatchKeyEvent(new KeyEvent(at, at, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, 0));
        root.dispatchKeyEvent(new KeyEvent(at, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, 0));
    }

    /** False to read no window's `mWindow`, as on a phone that refuses it. For tests. */
    static volatile boolean readWindows = true;

    /**
     * The dialog whose window [root] is the top view of, or null. Android keeps that window in the
     * top view's `mWindow`, the field LeakCanary reads for the same reason, and the window reports to
     * the dialog, sometimes through a wrapper that holds it. Why there's none is logged.
     */
    @Nullable
    static Dialog dialogOf(View root) {
        String why;
        try {
            Window window = readWindows ? windowField(root) : null;
            if (window == null) {
                why = "no window in its " + root.getClass().getName();
            } else {
                Object callback = window.getCallback();
                why = "its window reports to " + (callback == null ? "nothing" : callback.getClass().getName());
                for (int i = 0; callback != null && i < 4; i++) {
                    if (callback instanceof Dialog) return (Dialog) callback;
                    callback = heldCallback(callback);
                }
            }
        } catch (Throwable unreadable) {
            why = "its window couldn't be read: " + unreadable;
        }
        String reason = why;
        Logger.printDebug(() -> "Saved videos in a row: the post's window has no dialog to close, " + reason);
        return null;
    }

    @Nullable
    private static Window windowField(View root) throws IllegalAccessException {
        for (Class<?> type = root.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            try {
                Field field = type.getDeclaredField("mWindow");
                field.setAccessible(true);
                Object value = field.get(root);
                return value instanceof Window ? (Window) value : null;
            } catch (NoSuchFieldException notHere) {
                // A parent class may declare it, or the phone keeps it from apps.
            }
        }
        return null;
    }

    /**
     * What window callback [wrapper] passes things on to: a proxy's handler (Facebook 588 gives a
     * dialog's window one, S22 2026-11-22), a field holding a dialog, else one holding another
     * callback, or null.
     */
    @Nullable
    private static Object heldCallback(Object wrapper) throws IllegalAccessException {
        if (Proxy.isProxyClass(wrapper.getClass())) return Proxy.getInvocationHandler(wrapper);
        Object held = null;
        for (Class<?> type = wrapper.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                field.setAccessible(true);
                Object value = field.get(wrapper);
                if (value == null || value == wrapper) continue;
                if (value instanceof Dialog) return value;
                if (held == null && value instanceof Window.Callback) held = value;
            }
        }
        return held;
    }

    /** Ends a chain whose Saved page never came back. */
    private static void giveUp(Chain current) {
        synchronized (SavedChain.class) {
            if (chain != current || current.returned) return;
            chain = null;
        }
        uncover();
        Timeline.revealed("the Saved page didn't come back");
        SavedPictures.coming(null);
        Logger.printDebug(() -> "Saved videos in a row: the Saved page didn't come back");
    }

    /**
     * Lays black over everything [page]'s window draws, so it doesn't show between one saved video
     * and the next. Main thread. It's drawn over the window's views rather than being one of them,
     * so touches pass through it, and Facebook laying its page out again on top of a view added
     * after it doesn't show the page (S22 2026-11-22: the grid showed for 80 ms as a post opened).
     */
    static void coverPage(@Nullable Activity page) {
        if (page == null) return;
        Window window = page.getWindow();
        if (window == null) return;
        uncover();
        View decor = window.getDecorView();
        SettleCover.blackOut(decor);
        cover = new WeakReference<>(decor);
        coveredPage = new WeakReference<>(page);
        int token = ++coverToken;
        Utils.runOnMainThreadDelayed(() -> {
            if (coverToken == token) uncover();
        }, COVER_MS);
    }

    /** Takes the cover off the Saved page, if one is on. Main thread. */
    static void uncover() {
        View decor = cover.get();
        cover = new WeakReference<>(null);
        coveredPage = NO_SCREEN;
        coverToken++;
        SettleCover.lift(decor);
    }

    /** Takes the cover off after [delay], unless another one went on meanwhile. Main thread. */
    private static void uncoverAfter(long delay) {
        if (cover.get() == null) return;
        int token = coverToken;
        Utils.runOnMainThreadDelayed(() -> {
            if (coverToken == token) uncover();
        }, delay);
    }


    /**
     * Taps the card after the chain's, or the one before it after a swipe down, once the Saved page
     * is back, scrolling to it first when it has to. In a Reels row in the feed that scroll goes
     * sideways along the row (#599).
     */
    static void tapNext(Chain current) {
        try {
            synchronized (SavedChain.class) {
                if (chain != current) return;
            }
            if (!on(current)) {
                disarm();
                return;
            }
            Card card = current.card;
            Activity page = card.page.get();
            ViewGroup list = card.list.get();
            if (page == null || list == null || page.isFinishing() || list.getWindowToken() == null) {
                disarm();
                return;
            }
            boolean back = current.direction < 0;
            boolean sideways = current.feed && card.row;
            View next = back ? previousTile(list, card) : nextTile(list, card);
            if (next == null) {
                int step = Math.max(1, (sideways ? list.getWidth() : list.getHeight()) / 2);
                int by = back ? -step : step;
                if (current.scrolls < MAX_SCROLLS && (sideways ? slideRow(current, list, by) : scroll(list, card, by))) {
                    current.scrolls++;
                    Utils.runOnMainThreadDelayed(() -> tapNext(current), SCROLL_SETTLE_MS);
                    return;
                }
                ends(current);
                return;
            }
            if (sideways && !rowStill(current, next)) {
                Utils.runOnMainThreadDelayed(() -> tapNext(current), ROW_STILL_MS);
                return;
            }
            float[] point = tapPoint(next);
            Rect visible = new Rect();
            if (!list.getGlobalVisibleRect(visible)) {
                disarm();
                return;
            }
            if (sideways) {
                float side = visible.width() * EDGE_SHARE;
                if (point[0] < visible.left + side || point[0] > visible.right - side) {
                    int dx = Math.round(point[0] - visible.exactCenterX());
                    if (dx != 0 && current.scrolls < MAX_SCROLLS && slideRow(current, list, dx)) {
                        current.scrolls++;
                        Utils.runOnMainThreadDelayed(() -> tapNext(current), SCROLL_SETTLE_MS);
                        return;
                    }
                }
            }
            float edge = visible.height() * EDGE_SHARE;
            boolean inView = point[1] >= visible.top + edge && point[1] <= visible.bottom - edge
                    && point[0] >= visible.left && point[0] <= visible.right;
            if (!inView) {
                int dy = Math.round(point[1] - visible.exactCenterY());
                if (dy != 0 && current.scrolls < MAX_SCROLLS && scroll(list, card, dy)) {
                    current.scrolls++;
                    Utils.runOnMainThreadDelayed(() -> tapNext(current), SCROLL_SETTLE_MS);
                    return;
                }
                if (!visible.contains(Math.round(point[0]), Math.round(point[1]))) {
                    disarm();
                    Logger.printDebug(() -> name(current) + ": the next card couldn't be scrolled into view");
                    return;
                }
            }
            List<View> before = current.feed ? Collections.emptyList() : dialogsOver(page);
            // The cards beside the one tapped, for the chain it starts, and the tapped card's own
            // picture on the covers when none was kept for it.
            SavedPictures.Pair around = SavedPictures.around(list, new Card(page, list, next, now()));
            if (SavedPictures.coming() == null) SavedPictures.coming(SavedPictures.snapshot(next));
            if (!tapTarget(list, next, card) || !java.util.Arrays.equals(point, tapPoint(next))) {
                disarm();
                return;
            }
            Tapped opened;
            synchronized (SavedChain.class) {
                if (chain != current) return;
                chain = null; // The viewer the tap opens starts the next chain.
                opened = new Tapped(page, now(), back ? -1 : 1, current.postsSkipped, current.feed, before);
                opened.pictures = around;
                tapped = opened;
            }
            int left = next.getLeft();
            int top = next.getTop();
            // A stretch Facebook's slide left on the row's end would take the press (#599).
            int settled = settleEdges(next);
            if (settled > 0) Logger.printDebug(() -> name(current) + ": ended " + settled
                    + " edge stretch" + (settled == 1 ? "" : "es") + " before the tap");
            tap(page, point[0], point[1]);
            Timeline.step("next card tapped");
            if (!current.feed) {
                // Saved's posts open over it, and a Reels row only holds reels (#599).
                blackOutNewWindows(opened);
                Utils.runOnMainThreadDelayed(() -> checkPostWindow(opened), PRESS_MS + POST_CHECK_MS);
            }
            HookStatus.counted(FAMILY, current.feed ? (back ? ROW_PREVIOUS : ROW_NEXT) : (back ? PREVIOUS : NEXT));
            Logger.printDebug(() -> name(current) + ": tapped the " + (back ? "previous" : "next") + " card, at "
                    + left + "," + top);
        } catch (Throwable failure) {
            disarm();
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /** Ends [current] on Saved, or on the feed's row, when no card is left its way. */
    private static void ends(Chain current) {
        synchronized (SavedChain.class) {
            if (chain != current) return;
        }
        boolean back = current.direction < 0;
        String where = current.feed ? "the row" : "Saved";
        Timeline.revealed(back ? "no card before it, so it ends on " + where
                : "no card after it, so it ends on " + where);
        disarm();
        Logger.printDebug(() -> name(current) + (back
                ? ": no card before the one played, so it ends on " + where
                : ": no card after the last one played, so it ends on " + where));
    }

    /**
     * Whether [current]'s card, back in front, is the last one its way: no card past it, and its list
     * unable to scroll that way. Then Saved shows at once instead of black for the settle wait first
     * (#404). A card cut by the screen's edge, or a list that still scrolls, gets its scroll now: a
     * list lays out what comes next as it scrolls (a RecyclerView fills inside scrollBy), so a card
     * after it shows up there and then. False whenever that can't be told, and tapNext looks as before.
     */
    static boolean endsHere(Chain current) {
        try {
            Card card = current.card;
            ViewGroup list = card.list.get();
            if (list == null || list.getWindowToken() == null) return false;
            boolean back = current.direction < 0;
            if (besideStill(list, card, back) != null) return false;
            List<View> tiles = tiles(list, card);
            int at = labelled(tiles, card);
            if (at < 0) {
                for (int i = 0; i < tiles.size(); i++) {
                    View tile = tiles.get(i);
                    if (Math.abs(tile.getTop() - card.top) <= SAME_PX && Math.abs(tile.getLeft() - card.left) <= SAME_PX) at = i;
                }
            }
            if (at < 0) return false;
            if (back ? at != 0 : at != tiles.size() - 1) return false;
            int way = back ? -1 : 1;
            boolean whole = whole(tiles.get(at));
            if (current.feed && card.row) {
                return whole && (!list.canScrollHorizontally(way) || (!back && endCardAfter(list, card)));
            }
            if (whole && scroller(list, way) == null) return true;
            if (current.scrolls >= MAX_SCROLLS || !scroll(list, card, Math.max(1, list.getHeight() / 2) * way)) {
                return scroller(list, way) == null;
            }
            current.scrolls++;
            return (back ? previousTile(list, card) : nextTile(list, card)) == null && scroller(list, way) == null;
        } catch (Throwable failure) {
            Logger.printDebug(() -> name(current) + ": whether the chain ends here couldn't be read: " + failure);
            return false;
        }
    }

    /** Whether [view] shows whole on screen, none of it clipped. */
    private static boolean whole(View view) {
        Rect shown = new Rect();
        return view.getGlobalVisibleRect(shown) && shown.width() == view.getWidth() && shown.height() == view.getHeight();
    }

    /**
     * The reel tile that sat after [card] in its row as it was pressed, or before it when [back], while
     * it's still one of [list]'s shown children with the same description; else null (#599).
     */
    @Nullable
    static View besideStill(ViewGroup list, Card card, boolean back) {
        View tile = (back ? card.before : card.after).get();
        if (tile == null || !tapTarget(list, tile, card)) return null;
        String label = labelOf(tile);
        String was = back ? card.beforeLabel : card.afterLabel;
        return was == null ? (label == null ? tile : null) : (was.equals(label) ? tile : null);
    }

    /** The card after [card] among [list]'s children, or null when none of them is. */
    @Nullable
    static View nextTile(ViewGroup list, Card card) {
        View known = besideStill(list, card, false);
        if (known != null) return known;
        List<View> tiles = tiles(list, card);
        int at = labelled(tiles, card);
        if (at >= 0) return at + 1 < tiles.size() ? tiles.get(at + 1) : null;
        for (View tile : tiles) {
            int top = tile.getTop();
            if (top > card.top + SAME_PX) return tile;
            if (Math.abs(top - card.top) <= SAME_PX && tile.getLeft() > card.left + SAME_PX) return tile;
        }
        return null;
    }

    /** The card before [card] among [list]'s children, or null when none of them is. */
    @Nullable
    static View previousTile(ViewGroup list, Card card) {
        View known = besideStill(list, card, true);
        if (known != null) return known;
        List<View> tiles = tiles(list, card);
        int at = labelled(tiles, card);
        if (at >= 0) return at > 0 ? tiles.get(at - 1) : null;
        View before = null;
        for (View tile : tiles) {
            int top = tile.getTop();
            if (top < card.top - SAME_PX || (Math.abs(top - card.top) <= SAME_PX && tile.getLeft() < card.left - SAME_PX)) {
                before = tile;
            }
        }
        return before;
    }

    /** Where among [tiles] [card] is by its label, the nearest when several share it, or -1. */
    private static int labelled(List<View> tiles, Card card) {
        if (card.label == null) return -1;
        int at = -1;
        int nearest = Integer.MAX_VALUE;
        for (int i = 0; i < tiles.size(); i++) {
            View tile = tiles.get(i);
            if (!card.label.equals(labelOf(tile))) continue;
            int distance = Math.abs(tile.getTop() - card.top) + Math.abs(tile.getLeft() - card.left);
            if (distance < nearest) {
                nearest = distance;
                at = i;
            }
        }
        return at;
    }

    /**
     * [list]'s shown children shaped like [card], in reading order: down by top, then left to right.
     * In a row going sideways that's every child as tall as the card but the row's end card, since 588
     * draws its feed Reels row's first tile narrower than the rest (#599); anywhere else, every child as wide.
     */
    static List<View> tiles(ViewGroup list, Card card) {
        List<View> tiles = new ArrayList<>();
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) continue;
            int off = card.row ? child.getHeight() - card.height : child.getWidth() - card.width;
            if (Math.abs(off) <= SAME_PX && !(card.row && rowEnd(child, card)) && tapTarget(list, child, card)) {
                tiles.add(child);
            }
        }
        Collections.sort(tiles, (a, b) -> a.getTop() != b.getTop()
                ? Integer.compare(a.getTop(), b.getTop())
                : Integer.compare(a.getLeft(), b.getLeft()));
        return tiles;
    }

    /**
     * Whether [child] of a feed's Reels row is the row's end card rather than a reel's tile: far
     * narrower than [card]'s tile ({@link #ROW_TILE_SHARE}), or described as {@link #ROW_END_LABEL}.
     * 588 ends the row with a "See more reels" card as tall as its tiles, which opens Facebook's Reels
     * tab with its first reel paused, and the chain tapped it for the next reel (#599, S22 2026-12-04).
     */
    static boolean rowEnd(View child, Card card) {
        if (child.getWidth() < card.width * ROW_TILE_SHARE) return true;
        String label = labelOf(child);
        return label != null && ROW_END_LABEL.equalsIgnoreCase(label.trim());
    }

    /** Whether [list] lays out the Reels row's end card past [card] ({@link #rowEnd}), so no reel comes after it (#599). */
    static boolean endCardAfter(ViewGroup list, Card card) {
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child == null || child.getVisibility() != View.VISIBLE) continue;
            if (Math.abs(child.getHeight() - card.height) > SAME_PX || child.getLeft() <= card.left + SAME_PX) continue;
            if (rowEnd(child, card)) return true;
        }
        return false;
    }

    /**
     * Whether the child just past the edge of [list], a Reels row whose last tile laid out is [tile],
     * is the row's end card ({@link #rowEnd}) rather than a reel (#599). A RecyclerView lays out only
     * what shows, so with the last reel's tile flush with the row's edge the end card after it wasn't
     * there to read: the row still scrolled on, the chain took the last reel for one with more after
     * it, and a swipe up there closed the viewer onto the feed (0.28.0, the reporter's recording).
     * This scrolls the row just far enough for the next child to be laid out (a RecyclerView fills
     * inside scrollBy), reads it, and scrolls back by as far as the row moved, before anything draws.
     * False when nothing comes into view.
     */
    static boolean endCardPastEdge(ViewGroup list, View tile, Card card) {
        int edge = list.getWidth() - list.getPaddingRight();
        int by = Math.max(1, tile.getRight() - edge + 1);
        int before = tile.getLeft();
        list.scrollBy(by, 0);
        int moved = tile.getParent() == list ? before - tile.getLeft() : by;
        try {
            View next = null;
            for (int i = 0; i < list.getChildCount(); i++) {
                View child = list.getChildAt(i);
                if (child == null || child == tile || child.getVisibility() != View.VISIBLE) continue;
                if (Math.abs(child.getHeight() - card.height) > SAME_PX || child.getLeft() < tile.getRight() - SAME_PX) continue;
                if (next == null || child.getLeft() < next.getLeft()) next = child;
            }
            boolean end = next != null && rowEnd(next, card);
            boolean found = next != null;
            Logger.printDebug(() -> ROW_HOOK + ": looked past the row's edge after the tile pressed, "
                    + (end ? "the row's end card" : found ? "a reel" : "nothing") + " comes next");
            return end;
        } finally {
            if (moved != 0) list.scrollBy(-moved, 0);
        }
    }

    /**
     * Scrolls [list], or the first view around it that can scroll that way, by [dy], and moves the
     * card's place in the list by however far the list's children actually moved.
     */
    static boolean scroll(ViewGroup list, Card card, int dy) {
        View scroller = scroller(list, dy > 0 ? 1 : -1);
        if (scroller == null) return false;
        View reference = list.getChildCount() > 0 ? list.getChildAt(0) : null;
        int before = reference == null ? 0 : reference.getTop();
        scroller.scrollBy(0, dy);
        int moved;
        if (reference != null && reference.getParent() == list) moved = before - reference.getTop();
        else moved = scroller == list ? dy : 0;
        card.top -= moved;
        Logger.printDebug(() -> "Saved videos in a row: scrolled " + dy + " to find the next card");
        return true;
    }

    /** [list] when it scrolls [direction] (1 down, -1 up), else the nearest view around it that does. */
    @Nullable
    static View scroller(View list, int direction) {
        View view = list;
        while (view != null) {
            if (view.canScrollVertically(direction)) return view;
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        return null;
    }

    /**
     * Scrolls a Reels row [list] sideways by [dx] when it goes that way, and moves the card's place in
     * the row by however far the row's children actually moved (#599). False when the row can't.
     */
    static boolean scrollRow(ViewGroup list, Card card, int dx) {
        if (!list.canScrollHorizontally(dx > 0 ? 1 : -1)) return false;
        View reference = list.getChildCount() > 0 ? list.getChildAt(0) : null;
        int before = reference == null ? 0 : reference.getLeft();
        list.scrollBy(dx, 0);
        int moved;
        if (reference != null && reference.getParent() == list) moved = before - reference.getLeft();
        else moved = dx;
        card.left -= moved;
        Logger.printDebug(() -> ROW_HOOK + ": scrolled the row " + dx + " to find the next reel");
        return true;
    }

    /** {@link #scrollRow} for [current]'s row, moving its last look at the next tile along with it. */
    private static boolean slideRow(Chain current, ViewGroup list, int dx) {
        int before = current.card.left;
        if (!scrollRow(list, current.card, dx)) return false;
        if (current.rowLeft != Integer.MIN_VALUE) current.rowLeft -= before - current.card.left;
        return true;
    }

    /**
     * Whether [next], the Reels row tile the chain taps next, sits where it did at the last look.
     * Facebook slides its feed's Reels row along by itself as the viewer closes, and a press on a
     * row still sliding only stops it, so the chain's tap opened nothing (#599 on 588). The first
     * look only notes where the tile is, and after MAX_ROW_WAITS looks that saw it move the chain
     * taps anyway.
     */
    static boolean rowStill(Chain current, View next) {
        int[] at = new int[2];
        next.getLocationInWindow(at);
        boolean first = current.rowLeft == Integer.MIN_VALUE;
        boolean still = !first && at[0] == current.rowLeft;
        current.rowLeft = at[0];
        if (still) return true;
        if (!first) current.rowWaits++;
        return current.rowWaits > MAX_ROW_WAITS;
    }

    /** The first look {@link #rowStill} compares with: where [current]'s next row tile sits as the feed comes back. */
    static void lookAtRow(Chain current) {
        try {
            if (!current.feed || !current.card.row) return;
            ViewGroup list = current.card.list.get();
            if (list == null) return;
            View next = current.direction < 0 ? previousTile(list, current.card) : nextTile(list, current.card);
            if (next != null) rowStill(current, next);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /**
     * Whether [child] sits in a row of [list]'s that goes sideways: the list scrolls left or right,
     * or, scrolling neither up nor down, it shows another child beside [child] (#599). Saved's grid
     * scrolls down and a feed's posts sit one under the other, so neither is a row.
     */
    static boolean inRow(ViewGroup list, View child) {
        if (list.canScrollHorizontally(1) || list.canScrollHorizontally(-1)) return true;
        if (list.canScrollVertically(1) || list.canScrollVertically(-1)) return false;
        boolean sideBySide = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View other = list.getChildAt(i);
            if (other == null || other == child || other.getVisibility() != View.VISIBLE) continue;
            // A short collection fits on screen. A second line makes this a grid even
            // when the first two videos have equal heights and the next post is shorter.
            if (Math.abs(other.getWidth() - child.getWidth()) <= SAME_PX
                    && (other.getTop() >= child.getBottom() || other.getBottom() <= child.getTop())) return false;
            if (beside(other, child)) sideBySide = true;
        }
        return sideBySide;
    }

    /**
     * Whether [other] stands beside [child] as the next tile of a row would: as tall, as high up,
     * somewhere else along it. Width doesn't count, since 588's feed Reels row draws its first tile
     * 23 pixels narrower than the ones after it, which start with a gap (#599).
     */
    static boolean beside(View other, View child) {
        return Math.abs(other.getHeight() - child.getHeight()) <= SAME_PX
                && Math.abs(other.getTop() - child.getTop()) <= SAME_PX
                && other.getLeft() != child.getLeft();
    }

    /** A same-width list child may be a control. Only follow the same card and hit
     * surface we saw under the original press, including on a recycled row. */
    private static boolean tapTarget(ViewGroup list, View tile, Card card) {
        for (View part = tile; part != null; part = part.getParent() instanceof View ? (View) part.getParent() : null) {
            if (part.getScaleX() != 1f || part.getScaleY() != 1f || part.getRotation() != 0f
                    || part.getRotationX() != 0f || part.getRotationY() != 0f || part.getAlpha() <= 0f) return false;
        }
        return tile.getParent() == list && tile.getClass() == card.tileClass
                && card.hitClass != null && hitClass(tile) == card.hitClass;
    }

    @Nullable
    private static Class<?> hitClass(View tile) {
        if (!(tile instanceof ViewGroup) || tile.getWidth() <= 0 || tile.getHeight() * 3 < tile.getWidth()
                || ((ViewGroup) tile).getChildCount() == 0) return null;
        return hitClass(tile, tile.getWidth() / 2f, tile.getHeight() * TAP_DOWN, tile);
    }

    /** A full-card clickable container is expected on Saved. A nested button, a smaller
     * clickable area or an ambiguous overlap at the actual tap point is not a card. */
    @Nullable
    private static Class<?> hitClass(View view, float x, float y, View tile) {
        if (!view.isEnabled() || view.getVisibility() != View.VISIBLE) return null;
        Class<?> target = Void.class; // A card may receive its touches through the list.
        if (view.isClickable() || view.hasOnClickListeners()) {
            if (!(view instanceof ViewGroup) || view.getWidth() < tile.getWidth() * .8f
                    || view.getHeight() < tile.getHeight() * .8f || labelOf(view) == null) return null;
            target = view.getClass();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                float dx = x + group.getScrollX() - child.getLeft();
                float dy = y + group.getScrollY() - child.getTop();
                // Android maps the press through the child's inverse transform before
                // testing its bounds. A scaled control can cover a neighboring tile.
                if (!child.getMatrix().isIdentity()) {
                    Matrix inverse = new Matrix();
                    if (!child.getMatrix().invert(inverse)) return null;
                    float[] point = {dx, dy};
                    inverse.mapPoints(point);
                    dx = point[0];
                    dy = point[1];
                }
                if (dx < 0 || dy < 0 || dx >= child.getWidth() || dy >= child.getHeight()) continue;
                Class<?> inside = hitClass(child, dx, dy, tile);
                if (inside == null) return null;
                if (inside == Void.class) continue;
                if (target != Void.class) return null;
                target = inside;
            }
        }
        return target;
    }

    /** Where in the window to tap [tile]: across its middle, {@link #TAP_DOWN} of the way down. */
    static float[] tapPoint(View tile) {
        int[] at = new int[2];
        tile.getLocationInWindow(at);
        return new float[]{at[0] + tile.getWidth() / 2f, at[1] + tile.getHeight() * TAP_DOWN};
    }

    /**
     * Ends the edge stretch on the views holding [card], so the tap that follows reaches the card,
     * and answers how many it ended (#599). Facebook slides the Reels row as a reel's viewer closes,
     * and toward the row's last reel, with no end card after it, that slide runs into the row's end
     * with speed left, which on Android 12 and later stretches the row's edge. A stretch moves no
     * view, so the row looks still to {@link #rowStill}, but a press landing on a stretched row is
     * the row's: 591's RecyclerView.onInterceptTouchEvent catches the stretch on ACTION_DOWN and
     * keeps the press. In the reporter's 0.28.0 recording, a swipe up on the reel before the row's
     * last opened nothing, and the cover held the last reel's picture for its whole time before the
     * feed came back. The stretch is kept in the row's EdgeEffect fields, found by their type as
     * 591 renames them, and the page is under the cover while they're ended. Main thread only.
     */
    static int settleEdges(View card) {
        int settled = 0;
        for (ViewParent parent = card.getParent(); parent instanceof View; parent = parent.getParent()) {
            View holder = (View) parent;
            int before = settled;
            for (Field field : edgeFields(holder.getClass())) {
                try {
                    Object edge = field.get(holder);
                    if (edge instanceof EdgeEffect && !((EdgeEffect) edge).isFinished()) {
                        ((EdgeEffect) edge).finish();
                        settled++;
                    }
                } catch (IllegalAccessException | RuntimeException unreadable) {
                    // That edge stays as it is, and the tap still goes.
                }
            }
            if (settled > before) holder.invalidate();
        }
        return settled;
    }

    /** The EdgeEffect fields of each view class {@link #settleEdges} met, by class. Main thread only. */
    private static final Map<Class<?>, List<Field>> EDGE_FIELDS = new HashMap<>();

    /**
     * The instance fields holding an EdgeEffect that [type] and its superclasses declare, stopping
     * at Android's own classes, whose fields an app can't count on reading.
     */
    private static List<Field> edgeFields(Class<?> type) {
        List<Field> known = EDGE_FIELDS.get(type);
        if (known != null) return known;
        List<Field> found = new ArrayList<>();
        for (Class<?> at = type; at != null; at = at.getSuperclass()) {
            String name = at.getName();
            if (name.startsWith("android.") || name.startsWith("java.")) break;
            for (Field field : at.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !EdgeEffect.class.isAssignableFrom(field.getType())) continue;
                try {
                    field.setAccessible(true);
                    found.add(field);
                } catch (RuntimeException closed) {
                    // Left out: it can't be read from here.
                }
            }
        }
        known = found.isEmpty() ? Collections.emptyList() : found;
        EDGE_FIELDS.put(type, known);
        return known;
    }

    /** A finger press and lift at ([x], [y]) in [page]'s window, through the same dispatch a real one takes. */
    static void tap(Activity page, float x, float y) {
        long down = SystemClock.uptimeMillis();
        MotionEvent press = finger(down, down, MotionEvent.ACTION_DOWN, x, y);
        try {
            page.dispatchTouchEvent(press);
        } finally {
            press.recycle();
        }
        Utils.runOnMainThreadDelayed(() -> {
            MotionEvent lift = finger(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
            try {
                page.dispatchTouchEvent(lift);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
            } finally {
                lift.recycle();
            }
        }, PRESS_MS);
    }

    private static MotionEvent finger(long down, long at, int action, float x, float y) {
        MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties()};
        properties[0].id = 0;
        properties[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        MotionEvent.PointerCoords[] coords = {new MotionEvent.PointerCoords()};
        coords[0].x = x;
        coords[0].y = y;
        coords[0].pressure = 1f;
        coords[0].size = 1f;
        return MotionEvent.obtain(down, at, action, 1, properties, coords, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0);
    }

    /** The most views {@link #cardAt} looks at under one press. */
    static final int MAX_VIEWS_UNDER_PRESS = 3000;

    /**
     * The card under ([x], [y]) in [activity]'s window: the deepest view on the way down that's a
     * child of a scrolling list with another shown child the same width. Null when there's none.
     * Views under the point are tried from the top one down, as a press falls through a layer that
     * doesn't take it: 588 lays an empty frame over most of Home, and stopping at it found no card
     * under any press on the feed (#599).
     */
    @Nullable
    static Card cardAt(Activity activity, float x, float y) {
        Window window = activity.getWindow();
        View view = window == null ? null : window.peekDecorView();
        if (view == null) return null;
        List<View> path = new ArrayList<>();
        path.add(view);
        return cardUnder(activity, path, x, y, new int[]{MAX_VIEWS_UNDER_PRESS});
    }

    /**
     * The card on the first way down from [path]'s last view, at ([x], [y]) in its own coordinates,
     * that ends in one. [budget] counts down the views still allowed; when it runs out the path so far
     * is read as it is.
     */
    @Nullable
    private static Card cardUnder(Activity activity, List<View> path, float x, float y, int[] budget) {
        View view = path.get(path.size() - 1);
        boolean under = false;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0 && budget[0] > 0; i--) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                float cx = x + group.getScrollX() - child.getLeft() - child.getTranslationX();
                float cy = y + group.getScrollY() - child.getTop() - child.getTranslationY();
                if (cx < 0 || cy < 0 || cx >= child.getWidth() || cy >= child.getHeight()) continue;
                under = true;
                budget[0]--;
                path.add(child);
                Card card = cardUnder(activity, path, cx, cy, budget);
                path.remove(path.size() - 1);
                if (card != null) return card;
            }
        }
        // A way down that went on and found nothing has already read every view above it.
        if (under && budget[0] > 0) return null;
        return cardOn(activity, path);
    }

    /** The card [path] passes through: its deepest view that's a list's child with a twin, or null. */
    @Nullable
    private static Card cardOn(Activity activity, List<View> path) {
        for (int i = path.size() - 2; i >= 0; i--) {
            View parent = path.get(i);
            View child = path.get(i + 1);
            if (parent instanceof ViewGroup && isList(parent) && hasTwin((ViewGroup) parent, child)) {
                return new Card(activity, (ViewGroup) parent, child, now());
            }
        }
        return null;
    }

    /** Whether [view] is a list: it scrolls up or down, or it's a RecyclerView, ScrollView or ListView of some kind. */
    static boolean isList(View view) {
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) return true;
        for (Class<?> type = view.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            String name = type.getSimpleName();
            if (name.endsWith("RecyclerView") || name.endsWith("ScrollView") || name.endsWith("ListView")) return true;
        }
        return false;
    }

    /** Whether [list] shows another child as wide as [child] somewhere else, or one {@link #beside} it. */
    static boolean hasTwin(ViewGroup list, View child) {
        if (child.getWidth() <= 0) return false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View other = list.getChildAt(i);
            if (other == null || other == child || other.getVisibility() != View.VISIBLE) continue;
            if (beside(other, child)) return true;
            if (Math.abs(other.getWidth() - child.getWidth()) > SAME_PX) continue;
            if (other.getLeft() != child.getLeft() || other.getTop() != child.getTop()) return true;
        }
        return false;
    }

    /** [view]'s description, or the first one inside it. Only ever compared. */
    @Nullable
    static String labelOf(@Nullable View view) {
        if (view == null) return null;
        CharSequence text = view.getContentDescription();
        if (text != null && text.length() > 0) return text.toString();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                String inner = labelOf(group.getChildAt(i));
                if (inner != null) return inner;
            }
        }
        return null;
    }

    /** Whether [origin], a player origin as text, names Saved as its surface. */
    static boolean fromSaved(String origin) {
        return SAVED_SURFACE.equals(surface(origin));
    }

    /** Whether [origin], a player origin as text, names the feed as its surface (#599). */
    static boolean fromFeed(String origin) {
        return FEED_SURFACE.equals(surface(origin));
    }

    private static String surface(String origin) {
        int cut = origin.indexOf("::");
        return cut < 0 ? origin : origin.substring(0, cut);
    }

    /** Whether the chain's viewer is the screen in front. Called holding the lock. */
    private static boolean viewerInFront(Chain current) {
        Activity viewer = current.viewer.get();
        return viewer != null && viewer == resumed.get() && !viewer.isFinishing();
    }

    private static void disarm() {
        synchronized (SavedChain.class) {
            chain = null;
            tapped = null;
            postStop = null;
        }
        SavedPictures.coming(null);
        if (cover.get() != null) uncoverAfter(0);
    }

    /** Whether either chain is switched on: Saved's, or the feed's Reels row's (#599). */
    private static boolean on() {
        return Utils.settingsReady()
                && (Settings.SAVED_VIDEOS_IN_ORDER.get() || Settings.FEED_REELS_ROW_IN_ORDER.get());
    }

    /** Whether [current]'s own switch is on. */
    private static boolean on(Chain current) {
        return current.feed ? rowOn() : savedOn();
    }

    private static boolean savedOn() {
        return Utils.settingsReady() && Settings.SAVED_VIDEOS_IN_ORDER.get();
    }

    private static boolean rowOn() {
        return Utils.settingsReady() && Settings.FEED_REELS_ROW_IN_ORDER.get();
    }

    /** [current]'s name, for the debug log. */
    private static String name(Chain current) {
        return current.feed ? ROW_HOOK : CHAIN_HOOK;
    }

    static long now() {
        LongSupplier clock = clockForTests;
        return clock != null ? clock.getAsLong() : SystemClock.uptimeMillis();
    }

    /**
     * Called once per Facebook start, from the settings entry's onApplicationCreate, with Clean up
     * Reels in the build: from then on it knows which screen is in front and when the Saved page comes back.
     */
    public static synchronized void watch(Context context) {
        try {
            if (watching || !(context instanceof Application)) return;
            ((Application) context).registerActivityLifecycleCallbacks(new Screens());
            watching = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
        }
    }

    /** Follows the chain's viewer and Saved page as screens open, come back and close. */
    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Nullable private SavedCards savedCards;

        @Override
        public void onActivityCreated(Activity activity, @Nullable Bundle state) {
            boolean settle;
            synchronized (SavedChain.class) {
                lastCreated = new WeakReference<>(activity);
                lastCreatedAt = now();
                Chain current = chain;
                if (current != null && !current.moving && current.viewer.get() == null
                        && activity != current.card.page.get() && now() - current.openedAt <= SCREEN_WINDOW_MS) {
                    current.viewer = new WeakReference<>(activity);
                }
                settle = on() && openedByChain(activity);
            }
            if (!settle) return;
            Timeline.step("next screen created");
            try {
                SettleCover.untilSettled(activity);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, CHAIN_HOOK, failure);
            }
        }

        @Override
        public void onActivityResumed(Activity activity) {
            try {
                if (savedCards != null) savedCards.detach();
                savedCards = SavedCards.watch(activity);
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.POST_PROMPTS, "Saved reaction preview", failure);
            }
            Chain back = null;
            boolean ended = false;
            synchronized (SavedChain.class) {
                resumed = new WeakReference<>(activity);
                Chain current = chain;
                if (current != null && activity == current.card.page.get()) {
                    if (current.moving && !current.returned) {
                        current.returned = true;
                        back = current;
                    } else if (!current.moving) {
                        chain = null; // Back from the viewer.
                        ended = true;
                    }
                }
            }
            if (ended) SavedPictures.coming(null);
            if (back != null) Timeline.step(back.feed ? "feed back" : "Saved back");
            View black = cover.get();
            if (black != null && back == null) {
                // The next video's screen in front keeps the cover while it opens. Saved back with
                // nothing to tap shows at once.
                if (coveredPage.get() == activity) uncover();
                else uncoverAfter(UNCOVER_MS);
            }
            if (back != null) {
                Chain next = back;
                if (on(next) && endsHere(next)) ends(next);
                else {
                    lookAtRow(next);
                    Utils.runOnMainThreadDelayed(() -> tapNext(next), SETTLE_MS);
                }
            }
            Tapped card;
            synchronized (SavedChain.class) {
                card = tapped;
                if (card != null && (chain != null || activity == card.page.get() || now() - card.at > TOUCH_WINDOW_MS)) {
                    card = null;
                }
            }
            if (card != null) {
                Tapped opened = card;
                Utils.runOnMainThreadDelayed(() -> closePost(activity, opened), POST_CHECK_MS);
            }
        }

        @Override
        public void onActivityPaused(Activity activity) {
            synchronized (SavedChain.class) {
                if (resumed.get() != activity) return;
                resumed = NO_SCREEN;
            }
            if (savedCards != null) savedCards.detach();
            savedCards = null;
            directPress = null;
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
            synchronized (SavedChain.class) {
                Chain current = chain;
                if (current == null) return;
                if (activity == current.card.page.get()) chain = null;
                else if (activity == current.viewer.get() && !current.moving) chain = null;
            }
        }
    }

    /**
     * How long each step of one move to the next saved item took, in ms from the move's start (the
     * finger lifting or the video ending), logged as one debug line when the next one shows (#404).
     * A step with no move in progress is dropped.
     */
    static final class Timeline {
        @Nullable private static String from;
        private static long since;
        private static final StringBuilder steps = new StringBuilder();
        /** Counts the moves, so a cover laid in one move can't end a later one. */
        private static int move;

        private Timeline() {
        }

        /** A move started at [at], because of [why]. */
        static synchronized void start(String why, long at) {
            move++;
            from = why;
            since = at;
            steps.setLength(0);
        }

        /** The latest move's number. */
        static synchronized int move() {
            return move;
        }

        /**
         * The cover laid in move [of] came off, for [why]: logs that move's steps and ends it. False,
         * logging nothing, when a later move has started since.
         */
        static boolean revealed(int of, String why) {
            synchronized (Timeline.class) {
                if (of != move) return false;
            }
            revealed(why);
            return true;
        }

        static synchronized void step(String what) {
            if (from == null) return;
            steps.append(what).append(" +").append(now() - since).append(" ms, ");
        }

        /** The next one showed, for [why]: logs the move's steps and ends it. */
        static void revealed(String why) {
            String line;
            synchronized (Timeline.class) {
                if (from == null) return;
                line = "Saved videos in a row: timeline after " + from + ": " + steps + "revealed +" + (now() - since)
                        + " ms (" + why + "), over " + (SavedPictures.coming() != null ? "its picture" : "black");
                from = null;
                steps.setLength(0);
            }
            Logger.printDebug(() -> line);
        }

        static synchronized void resetForTests() {
            from = null;
            steps.setLength(0);
        }
    }

    /** Forgets every press and chain, as a new Facebook process would. For tests. */
    static synchronized void resetForTests() {
        SavedPictures.resetForTests();
        SettleCover.resetForTests();
        Timeline.resetForTests();
        lastCard = null;
        chain = null;
        tapped = null;
        postStop = null;
        asyncMain = null;
        if (drag != null) drag.forget();
        drag = null;
        readEvent = null;
        directPress = null;
        cover = new WeakReference<>(null);
        coveredPage = NO_SCREEN;
        coverToken = 0;
        resumed = NO_SCREEN;
        lastCreated = NO_SCREEN;
        lastCreatedAt = 0;
    }

    /** The chain in progress, for tests. */
    @Nullable
    static synchronized Chain chainForTests() {
        return chain;
    }
}
