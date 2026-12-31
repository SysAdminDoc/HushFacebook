/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * The tablet layout here, the wider column and the Home Reels shelf kept to a phone's cards
 * included, follows Arnab11's pull request 680 (#531, #680), reworked so phones keep their layout.
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Center the feed on big screens (#531): on a tablet or an unfolded phone, Facebook's phone layout
 * stretches the feed and its other lists from edge to edge, so a post's text runs across the whole
 * screen and a photo fills it. Facebook's own big screen layout is its servers' call per account (a
 * web of rollout flags read in 588's {@code LX/01Bu;}), so this works on the lists themselves: a
 * list that scrolls up and down, or whose rows all fit and are stacked down it, and is wider than
 * {@link #COLUMN_DP} is kept in a column down the middle. That's on the main screen and on the
 * screen Facebook opens Menu, Notifications from a link, profiles, groups and Pages in
 * ({@link #PAGE_SCREEN}).
 *
 * <p>The side padding goes on the frame that holds the list and nothing else ({@link #hostOf}), not
 * on the list: Menu's, Notifications' and a profile's rows are sized from the width Facebook's
 * layout gave the list, so padding the list alone only pushed them right and cut them off (seen on
 * 588). A frame is a FrameLayout, which hands its padding down. The climb to it stops below anything
 * else on the screen, so the top bar, a page's title bar and the tab bar keep the whole width, and
 * at the screen's content frame. A list with no such frame gets the padding itself, unless its rows
 * still run past it once it's laid out, and then it's left wide. A list's frame only moves up: a
 * pull-to-refresh spinner showing beside the list for a moment doesn't move its padding lower.
 *
 * <p>The column is two thirds of the window, never narrower than {@link #COLUMN_DP} or wider than
 * {@link #MAX_COLUMN_DP} ({@link #columnDp}), so a window up to 900 dp wide keeps the 600 dp column
 * and a big tablet's feed doesn't sit in a narrow strip with most of the screen blank beside it.
 * Feed column width picks it as a percent of the window instead, never under {@link #MIN_PICKED_DP}
 * dp, and a window no wider than {@link #COLUMN_DP} keeps its whole width whatever's picked
 * (discussion #752). Facebook works a feed photo's box out from the window's width, so the width
 * it fills is the column's ({@link #photoWidth}) and a photo is sized for the column it shows in.
 * Story tiles Facebook sizes from the window's width are sized for a 600 dp screen instead
 * ({@link #tileInColumn}), so they keep one size whichever way the tablet is held. The Home feed's
 * Reels shelf makes its cards from a phone's width ({@link #shelfWidth}), so a tablet's cards are a
 * phone's and the column shows more of them. Keeping the shelf near a phone's size on a tablet is
 * Arnab11's idea from pull request 680, done here through the width Facebook sizes the cards from.
 *
 * <p>A list that pages, as the Reels viewer does, keeps the whole screen, and so does a list that
 * scrolls sideways. The Reels viewer is known by its view id too ({@link TabBarScrollAway#isReelsList}),
 * since a page Facebook made before a turn keeps its height and no longer matches the list's, and
 * the climb to a list's frame stops at a pager, so a tab page's padding never narrows the tabs beside
 * it. The wider column, the Reels viewer by its id and the stop at a pager follow Arnab11's pull
 * request 680. A list inside a centered one is left as it is, since it's in the column already.
 * Facebook's own side padding stays when it's wider than the column's. Facebook setting its padding
 * again is followed, and a frame it keeps setting it on is left as Facebook has it for a while, so
 * the two never fight over its layout. The lists are looked through as each screen lays itself out,
 * resumes and gets its focus back, so a change shows when the settings close. A list found with no
 * rows yet, or none stacked down it, is asked again before each frame is drawn
 * ({@link Columns#onPreDraw}): Facebook's lists add their rows by laying themselves out, which
 * lays nothing else out, so the screen's layout never comes again. A profile opened once the
 * screen had settled, after a tablet turned and back, kept the whole width that way, or was
 * narrowed only when something else laid the screen out, after Facebook had sized its rows for
 * the whole width, and they ran past the column (#531). Facebook can put a whole list in the same
 * way, so a frame drawn a moment after the last check looks through the screen again too, and a
 * screen that stands still draws nothing and costs nothing. Off or paused, each frame gets Facebook's
 * padding back. Any failure gives the padding back and stops the checks of that screen.
 */
public final class CenteredFeed {
    /** Facebook's main screen, a manifest component, the one screen with the feed and the tab bar. */
    static final String MAIN_SCREEN = TranslucentBars.MAIN_SCREEN;
    /**
     * The screen Facebook opens over the main one for Menu, Notifications from a link, profiles,
     * groups, Pages and reels from a post. Its reels page, so they keep the whole screen.
     */
    static final String PAGE_SCREEN = StartTabRoute.PAGE_SCREEN;
    /** The column's narrowest width, in dp: a small tablet's, and about what Facebook's web feed keeps to. */
    public static final int COLUMN_DP = 600;
    /**
     * The column's widest, in dp: what Arnab11 picked for a Xiaomi Pad 8 held on its side (#680),
     * reached on a window 1380 dp wide.
     */
    static final int MAX_COLUMN_DP = 920;
    /** The width in dp of the phone whose Reels shelf cards a big screen keeps: a Pixel's, held upright. */
    static final int SHELF_PHONE_DP = 411;
    /** How far below the window's top view a list can sit. The Home feed is about twenty down. */
    static final int MAX_DEPTH = 40;
    /** How soon after a centering Facebook setting its padding again counts as it wanting its own. */
    static final long PUT_BACK_MS = 3000;
    /** How many put-backs in a row leave a list as Facebook has it. */
    static final int MAX_PUT_BACKS = 3;
    /** How long a list left as Facebook has it waits before it's centered again. */
    static final long LEFT_ALONE_MS = 10_000;
    /**
     * How long after the last check a frame being drawn checks the screen again, for a list Facebook
     * put in without laying the screen out (#531). Nothing is drawn on a screen that stands still.
     */
    static final long RECHECK_MS = 200;

    /** Counted each time a list's padding is set to center it. */
    static final String CENTERED = "List centered on a big screen";
    /** Counted each time a centered list gets Facebook's padding back. */
    static final String GIVEN_BACK = "Centered list given back";
    /** Counted each time Facebook kept setting a list's padding and it was left alone. */
    static final String LEFT_ALONE = "Centered list left as Facebook has it";
    /** Counted each time a list padded itself and its rows ran past the padding, so it was left wide. */
    static final String ROWS_STAY_WIDE = "Centered list left wide, its rows ignore padding";
    /** Counted each time a finger coming down beside a centered list is handed to the list. */
    static final String GUTTER_TOUCHES = "Touch beside a centered list handed to it";
    /** Counted each time the Home feed's Reels shelf is sized from a phone's width. */
    static final String SHELF_AS_ON_A_PHONE = "Reels shelf cards sized as on a phone";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** Counted each time a feed photo's box is worked out from the column's width, not the window's. */
    static final String PHOTO_IN_COLUMN = "Feed photo sized for the column";
    /** Counted each time a tall feed photo's box is kept to the window's height. */
    static final String PHOTO_KEPT_TO_WINDOW = "Tall feed photo kept to the window's height";
    /** Feed column width's narrowest pick, in percent of the window (discussion #752). */
    public static final int MIN_PICKED_PERCENT = 40;
    /** Feed column width's widest pick: the whole window, so nothing's centered. */
    public static final int MAX_PICKED_PERCENT = 100;
    /** The narrowest a picked column gets, in dp: about a small phone's width. */
    static final int MIN_PICKED_DP = 360;

    private static boolean watching;

    /** Whether the screen in front is one whose lists are centered: the main screen or the page screen. */
    private static volatile boolean frontWatched;

    /** Each main or page screen's window and its columns. */
    static final Map<View, Columns> WINDOWS = new WeakHashMap<>();

    private CenteredFeed() {
    }

    /**
     * Called once per Facebook start, from the settings entry's onApplicationCreate, with the tab bar
     * patch in the build. Each main or page screen gets its checks as it resumes; the switch is asked at each.
     */
    public static synchronized void watch(Context context) {
        try {
            if (watching || !(context instanceof Application)) return;
            ((Application) context).registerActivityLifecycleCallbacks(new Screens());
            watching = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "centered feed", failure);
        }
    }

    /** Whether lists are centered now: the switch on, nothing paused, the settings ready. */
    public static boolean on() {
        return Utils.settingsReady() && Settings.CENTER_FEED_ON_BIG_SCREENS.get();
    }

    /**
     * [width], a story tile's width Facebook worked out from the window's width in [context], as
     * Facebook works it out for a screen {@link #COLUMN_DP} wide while lists are centered on a
     * tablet or an unfolded phone. Sized for the whole window, the tiles came out about half as big
     * again as the column holds well, and bigger still on a tablet on its side (#680, which halved
     * them). [width] as it is on a phone, held either way, with the switch off, without the tab bar
     * patch in the build, or in a window no wider than the column.
     */
    public static int tileInColumn(Context context, int width) {
        if (width <= 1 || !watching || !on()) return width;
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        if (Math.min(metrics.widthPixels, metrics.heightPixels) < COLUMN_DP * metrics.density) return width;
        int windowDp = Math.round(metrics.widthPixels / metrics.density);
        if (windowDp <= COLUMN_DP) return width;
        return Math.max(1, Math.round(width * (float) COLUMN_DP / windowDp));
    }

    /**
     * Injection point, first thing in Facebook's feed photo box sizer: [width], the width Facebook
     * fills with a post's photo, the window's less the post's insets, made the column's while lists
     * are centered on a tablet or an unfolded phone (#531). Worked out from the whole window, the
     * photo came out wider than the column and taller than it needed, and the column cut its sides
     * off. What the window is wider than the column comes off [width], so the insets stay off.
     * [width] as it is with the switch off, paused, without the tab bar patch in the build, on a
     * screen whose lists aren't centered, or in a window no wider than the column. Never throws.
     */
    public static int photoWidth(int width) {
        if (width <= 1 || !watching || !frontWatched || !on()) return width;
        try {
            Context context = Utils.getContext();
            if (context == null) return width;
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            int window = metrics.widthPixels;
            int column = Math.round(columnDp(Math.round(window / metrics.density)) * metrics.density);
            if (column >= window || width <= window - column) return width;
            HookStatus.counted(FAMILY, PHOTO_IN_COLUMN);
            return width - (window - column);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "feed photo width", failure);
            return width;
        }
    }

    /**
     * Injection point, in Facebook's feed photo box sizer right after {@link #photoWidth}: [aspect],
     * the narrowest a photo's box gets (its width over its height, 2/3 on 591), raised so a tall
     * photo's box is no taller than the window, for a sizer filling [width] in a centered column
     * with the tablet on its side (#531). A 920 dp column made a 2:3 photo 1380 dp tall in an
     * 800 dp window. The box keeps the column's width, and Facebook fits the photo to it as it does a
     * photo taller than 2:3 on a phone. [photoWidth] and [photoHeight] are the photo's own: Facebook
     * reads [aspect] only for a photo at least as tall as it's wide, so a wider one keeps it and isn't
     * counted. [aspect] as it is held upright, whenever {@link #photoWidth} keeps the window's width,
     * and when it already keeps the box to the window. Never throws.
     */
    public static float photoAspect(float aspect, int width, int photoWidth, int photoHeight) {
        if (width <= 1 || photoWidth > photoHeight || !watching || !frontWatched || !on()) return aspect;
        try {
            Context context = Utils.getContext();
            if (context == null) return aspect;
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            int window = metrics.widthPixels;
            if (window <= metrics.heightPixels) return aspect;
            int column = Math.round(columnDp(Math.round(window / metrics.density)) * metrics.density);
            if (column >= window) return aspect;
            float least = (float) width / metrics.heightPixels;
            if (!(least > aspect)) return aspect;
            HookStatus.counted(FAMILY, PHOTO_KEPT_TO_WINDOW);
            return least;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "feed photo height", failure);
            return aspect;
        }
    }

    /**
     * [width], the width in dp Facebook sizes the cards of the Home feed's Reels shelf from in
     * [context], as a phone {@link #SHELF_PHONE_DP} wide has it while lists are centered on a tablet
     * or an unfolded phone (#531). Facebook fits two and a quarter cards across that width (or one
     * and a half) and makes each one 16 by 9 tall, so on a Xiaomi Pad 8 the cards came out about
     * 460 dp wide and 820 dp tall, and taller than the window with the tablet on its side (#680,
     * which scaled the shelf down to 0.4). From a phone's width they're a phone's cards, and the
     * column decides how many show side by side. The screen is the whole display, not the window,
     * so a tablet in split screen keeps them too. [width] as it is on a phone, held either way,
     * with the switch off, or without the tab bar patch in the build.
     */
    public static int shelfWidth(Context context, int width) {
        if (width <= SHELF_PHONE_DP || context == null || !watching || !on()) return width;
        try {
            int sized = shelfWidthOn(width, screenShortDp(context));
            if (sized != width) HookStatus.counted(FAMILY, SHELF_AS_ON_A_PHONE);
            return sized;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "Reels shelf cards", failure);
            return width;
        }
    }

    /**
     * [width] in dp no wider than {@link #SHELF_PHONE_DP} on a screen whose short side is
     * [screenShortDp], when that's {@link #COLUMN_DP} or more: a tablet or an unfolded phone.
     */
    static int shelfWidthOn(int width, int screenShortDp) {
        if (screenShortDp < COLUMN_DP) return width;
        return Math.min(width, SHELF_PHONE_DP);
    }

    /** The short side in dp of the display [context] shows on, however much of it the window has. */
    private static int screenShortDp(Context context) {
        DisplayMetrics screen = new DisplayMetrics();
        DisplayManager displays = context.getSystemService(DisplayManager.class);
        Display display = displays == null ? null : displays.getDisplay(Display.DEFAULT_DISPLAY);
        if (display != null) {
            display.getRealMetrics(screen);
        } else {
            screen = context.getResources().getDisplayMetrics();
        }
        return Math.round(Math.min(screen.widthPixels, screen.heightPixels) / screen.density);
    }

    /** The columns of [window], made once and asked again at each check. */
    static Columns attach(View window) {
        synchronized (WINDOWS) {
            Columns columns = WINDOWS.get(window);
            if (columns == null) {
                columns = new Columns(window);
                WINDOWS.put(window, columns);
                ViewTreeObserver observer = window.getViewTreeObserver();
                observer.addOnGlobalLayoutListener(columns);
                observer.addOnWindowFocusChangeListener(columns);
                observer.addOnPreDrawListener(columns);
            }
            return columns;
        }
    }

    /**
     * Whether [list] is centered through [host], the view whose padding keeps it to [column] pixels:
     * the list runs down ({@link #runsDown}), [host] is wider than the column, and the list spans
     * nearly all of [host] inside its padding, so a narrow list beside something else is left as it is.
     */
    static boolean centers(View list, View host, int column) {
        if (!runsDown(list) || host.getWidth() <= column) return false;
        int inside = host.getWidth() - host.getPaddingLeft() - host.getPaddingRight();
        return list.getWidth() * 10 >= inside * 9;
    }

    /**
     * Whether [view] is a list whose rows run down it: a RecyclerView that scrolls up and down and
     * doesn't page, or one whose rows all fit and are stacked down it. None of it hangs on the
     * list's width, so it reads the same before and after the column narrows it.
     */
    static boolean runsDown(View view) {
        if (!TranslucentBars.isList(view) || TabBarScrollAway.isReelsList(view)) return false;
        if (view.canScrollVertically(1) || view.canScrollVertically(-1)) return !TranslucentBars.pages(view, 0);
        return stacksRows(view);
    }

    /**
     * The view whose side padding keeps [list] in the column: the highest FrameLayout above it that
     * holds nothing else with a size, stopping below a pager ({@link #isPager}), at the screen's
     * content frame and below [window]. A pager that has laid out one page so far holds only that
     * page, and padding a frame above it would narrow every tab, the Reels tab's among them.
     * Facebook sizes most rows from the width its layout gives the list, so a frame above the list
     * narrows them where the list's own padding only moves them. [list] itself when there's none.
     */
    static View hostOf(View list, View window) {
        View host = list;
        View child = list;
        ViewParent parent = list.getParent();
        for (int depth = 0; depth < MAX_DEPTH && parent instanceof ViewGroup && parent != window; depth++) {
            ViewGroup group = (ViewGroup) parent;
            if (isPager(group) || !holdsOnly(group, child)) break;
            if (group instanceof FrameLayout) host = group;
            if (group.getId() == android.R.id.content) break;
            child = group;
            parent = group.getParent();
        }
        return host;
    }

    /** Whether [group] pages through views side by side: a ViewPager, a ViewPager2 or a sideways scroller. */
    static boolean isPager(ViewGroup group) {
        if (TranslucentBars.isPager(group)) return true;
        for (Class<?> type = group.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
            String name = type.getName();
            if ("androidx.viewpager2.widget.ViewPager2".equals(name) || "android.widget.HorizontalScrollView".equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** Whether [child] is the only one of [group]'s children that takes up any room. */
    static boolean holdsOnly(ViewGroup group, View child) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View other = group.getChildAt(i);
            if (other == child || other.getVisibility() == View.GONE) continue;
            if (other.getWidth() > 0 && other.getHeight() > 0) return false;
        }
        return true;
    }

    /**
     * Whether [list], which doesn't run down yet, could once its rows come: it scrolls no way so far
     * and isn't the Reels list. A list that scrolls has its rows, so a row tray or a pager stays as
     * it is and isn't asked again before every frame.
     */
    static boolean mayGetRows(View list) {
        if (TabBarScrollAway.isReelsList(list)) return false;
        return !list.canScrollVertically(1) && !list.canScrollVertically(-1)
                && !list.canScrollHorizontally(1) && !list.canScrollHorizontally(-1);
    }

    /** Whether [outer] is [view] or holds it somewhere below. */
    static boolean holds(View outer, View view) {
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) {
            if (at == outer) return true;
        }
        return false;
    }

    /**
     * Whether a row of [list] runs past its right padding, as a row sized from the width Facebook's
     * layout gave the list does once the list pads itself: pushed right and cut off.
     */
    static boolean rowsIgnorePadding(View view) {
        ViewGroup list = (ViewGroup) view;
        int edge = list.getWidth() - list.getPaddingRight();
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (row.getVisibility() == View.GONE || row.getWidth() == 0) continue;
            if (row.getRight() > edge + 2) return true;
        }
        return false;
    }

    /**
     * Whether [view], a list that doesn't scroll, holds rows stacked down it, as Menu does on a
     * tablet where all of it fits. Each row spans nearly the list's width and none fills its
     * height, so a row of cards side by side or a single page is left as it is. Judged against
     * the width inside the padding, so it reads the same before and after centering.
     */
    static boolean stacksRows(View view) {
        if (view.canScrollHorizontally(1) || view.canScrollHorizontally(-1)) return false;
        ViewGroup list = (ViewGroup) view;
        int across = list.getWidth() - list.getPaddingLeft() - list.getPaddingRight();
        int down = list.getHeight() - list.getPaddingTop() - list.getPaddingBottom();
        int rows = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (row.getVisibility() == View.GONE) continue;
            if (row.getWidth() * 10 < across * 9 || Math.abs(row.getHeight() - down) <= 2) return false;
            rows++;
        }
        return rows > 0;
    }

    /** The column's width in pixels for [window], the screen's top view, as wide as its window. */
    static int columnPixels(View window) {
        float density = window.getResources().getDisplayMetrics().density;
        return Math.round(columnDp(Math.round(window.getWidth() / density)) * density);
    }

    /**
     * The column's width in dp for a window [windowDp] wide: two thirds of it, from {@link #COLUMN_DP}
     * to {@link #MAX_COLUMN_DP}. Every window up to 900 dp wide, an unfolded phone, a phone on its
     * side or a small tablet held upright, keeps the 600 dp column it always had. A 1000 dp tablet
     * gets 666 dp and one 1380 dp wide or more gets 920 dp, so the side margins stay about a sixth
     * of the screen each instead of growing to most of it (#680).
     */
    static int columnDp(int windowDp) {
        return columnDp(windowDp, Utils.settingsReady() ? pickedPercent(Settings.CENTER_FEED_WIDTH.get()) : -1);
    }

    /**
     * The column's width in dp for a window [windowDp] wide with Feed column width at [picked]
     * percent, or -1 for blank: two thirds then, as {@link #columnDp(int)} has it. A picked width is
     * never under {@link #MIN_PICKED_DP}, and a window no wider than {@link #COLUMN_DP}, a phone's,
     * keeps its whole width, so a phone held upright never gets a column (discussion #752).
     */
    static int columnDp(int windowDp, int picked) {
        if (picked < 0) return Math.max(COLUMN_DP, Math.min(MAX_COLUMN_DP, windowDp * 2 / 3));
        if (windowDp <= COLUMN_DP) return windowDp;
        return Math.max(MIN_PICKED_DP, windowDp * picked / 100);
    }

    /**
     * The Feed column width typed in [saved], held to {@link #MIN_PICKED_PERCENT} to
     * {@link #MAX_PICKED_PERCENT}, or -1 when it's blank or not a number: the two thirds rule.
     */
    public static int pickedPercent(@Nullable String saved) {
        return TranslucentBars.percent(saved, MIN_PICKED_PERCENT, MAX_PICKED_PERCENT, -1);
    }

    /** The lists in [view] and below it, to [depth] down, not looking inside a list. */
    static void listsIn(View view, int depth, List<View> found) {
        if (view.getVisibility() == View.GONE) return;
        if (TranslucentBars.isList(view)) {
            found.add(view);
            return;
        }
        if (depth >= MAX_DEPTH || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            listsIn(group.getChildAt(i), depth + 1, found);
        }
    }

    /** Whether a screen of class [name] gets its lists centered: the main screen or the page screen. */
    static boolean watches(String name) {
        return MAIN_SCREEN.equals(name) || PAGE_SCREEN.equals(name);
    }

    /**
     * Gives each main or page screen its checks as it resumes, and runs one. Each screen that
     * resumes also says whether the one in front has its lists centered, for {@link #photoWidth}.
     */
    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityResumed(Activity activity) {
            try {
                frontWatched = watches(activity.getClass().getName());
                if (!frontWatched || activity.getWindow() == null) return;
                attach(activity.getWindow().getDecorView()).check();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "centered feed", failure);
            }
        }

        @Override
        public void onActivityCreated(Activity activity, @Nullable Bundle state) {
        }

        @Override
        public void onActivityStarted(Activity activity) {
        }

        @Override
        public void onActivityPaused(Activity activity) {
        }

        @Override
        public void onActivityStopped(Activity activity) {
        }

        @Override
        public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        }

        @Override
        public void onActivityDestroyed(Activity activity) {
        }
    }

    /** One frame's side padding, or a list's: Facebook's, and what this set. */
    static final class Column {
        int facebookLeft;
        int facebookRight;
        int left = -1;
        int right = -1;
        long setAt;
        int putBacks;
        boolean leftAlone;
        long leftAt;
        /** A list that padded itself and whose rows ran past the padding: left wide from then on. */
        boolean rowsStayWide;

        Column(View view) {
            facebookLeft = view.getPaddingLeft();
            facebookRight = view.getPaddingRight();
        }

        /** Whether [view]'s side padding is still what this set. */
        boolean ours(View view) {
            return view.getPaddingLeft() == left && view.getPaddingRight() == right;
        }

        /** Facebook's side padding back on [view], where nothing has set it since. */
        void giveBack(View view) {
            if (left >= 0 && ours(view)) {
                view.setPadding(facebookLeft, view.getPaddingTop(), facebookRight, view.getPaddingBottom());
                HookStatus.counted(FAMILY, GIVEN_BACK);
            }
            left = -1;
            right = -1;
        }
    }

    /**
     * Hands a finger that comes down in a centered list's blank side, its frame's padding, on to the
     * list, so the feed scrolls from either side of a big screen (#531). Nothing in the frame takes a
     * touch there, so the frame kept it and the list never moved. The list gets it where it came down,
     * outside every row, so a swipe scrolls it and a tap presses nothing. Only while the padding is
     * still the one {@link #center} set; otherwise every touch stays the frame's own.
     */
    static final class Gutters implements View.OnTouchListener {
        private WeakReference<View> list = new WeakReference<>(null);
        private Column column;
        private boolean forwarding;

        /** The list the frame holds now and the padding that keeps it in the column, as each check finds them. */
        void to(View list, Column column) {
            if (this.list.get() != list) this.list = new WeakReference<>(list);
            this.column = column;
        }

        @Override
        public boolean onTouch(View host, MotionEvent event) {
            try {
                View target = list.get();
                Column column = this.column;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    forwarding = target != null && column != null && on() && column.left >= 0 && column.ours(host)
                            && holds(host, target)
                            && inGutter(host, event.getX());
                    if (forwarding) HookStatus.counted(FAMILY, GUTTER_TOUCHES);
                }
                if (!forwarding || target == null) return false;
                float[] at = offsetIn(host, target);
                MotionEvent copy = MotionEvent.obtain(event);
                copy.offsetLocation(-at[0], -at[1]);
                target.dispatchTouchEvent(copy);
                copy.recycle();
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) forwarding = false;
                return true;
            } catch (Throwable failure) {
                forwarding = false;
                HookStatus.threw(FAMILY, "gutter touches", failure);
                return false;
            }
        }
    }

    /** Where [view]'s top left corner sits in [outer]'s own coordinates, [outer] holding it. */
    static float[] offsetIn(View outer, View view) {
        float x = 0;
        float y = 0;
        for (View at = view; at != outer; ) {
            x += at.getLeft() + at.getTranslationX();
            y += at.getTop() + at.getTranslationY();
            ViewParent parent = at.getParent();
            if (!(parent instanceof View)) break;
            at = (View) parent;
            x -= at.getScrollX();
            y -= at.getScrollY();
        }
        return new float[] {x, y};
    }

    /** Whether [x], across [host], falls in its side padding. */
    static boolean inGutter(View host, float x) {
        return x < host.getPaddingLeft() || x >= host.getWidth() - host.getPaddingRight();
    }

    /** One main or page screen's lists, the frames that keep them in the column, and their padding. */
    static final class Columns implements ViewTreeObserver.OnGlobalLayoutListener,
            ViewTreeObserver.OnWindowFocusChangeListener, ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<View> window;
        /** Each frame or list padded, by the view. */
        final Map<View, Column> padded = new WeakHashMap<>();
        /** Each list's frame as last used, so it only moves up. Weak both ways: the frame holds the list. */
        final Map<View, WeakReference<View>> hosts = new WeakHashMap<>();
        /** Each padded frame's gutter touches, handed to its list ({@link Gutters}). */
        final Map<View, Gutters> gutters = new WeakHashMap<>();
        /** The lists the last check found with no rows running down them yet, asked again before each frame. */
        final List<WeakReference<View>> waiting = new ArrayList<>();
        /** When the last check ran, on the uptime clock or the time a test hands {@link #check(long)}. */
        long checkedAt;
        boolean stopped;
        /** Tablet layout's rail and the pages beside it, asked with the lists. */
        final RailInset rail = new RailInset();

        Columns(View window) {
            this.window = new WeakReference<>(window);
        }

        @Override
        public void onGlobalLayout() {
            check();
        }

        /** The settings page closing hands the window its focus back. */
        @Override
        public void onWindowFocusChanged(boolean hasFocus) {
            if (hasFocus) check();
        }

        /**
         * Before each frame is drawn: a list the last check found waiting for its rows that has them
         * now gets the check it would have had from a layout of the screen (#531). Facebook's lists
         * keep their size and lay their new rows out themselves, so nothing else is laid out and no
         * layout of the screen follows, but every frame that shows the rows is drawn. And a frame
         * drawn {@link #RECHECK_MS} or more after the last check checks the whole screen again:
         * Facebook can also put a whole list in, rows and all, straight from its own layout of a page
         * that keeps its size, as a profile opened on a tablet turned on its side and back did (S22,
         * 1600 x 2400). No check had found that list, so it wasn't waiting, and it kept the whole width.
         * Never holds up the frame: the padding set here lays the screen out again for the next one.
         */
        @Override
        public boolean onPreDraw() {
            if (stopped) return true;
            try {
                long now = SystemClock.uptimeMillis();
                if (now - checkedAt >= RECHECK_MS || (!waiting.isEmpty() && rowsCame())) check(now);
            } catch (Throwable failure) {
                fail(failure);
            }
            return true;
        }

        /** Whether a list in {@link #waiting}, still on the screen, has rows running down it now. */
        private boolean rowsCame() {
            View window = this.window.get();
            if (window == null) return false;
            for (int i = 0; i < waiting.size(); i++) {
                View list = waiting.get(i).get();
                if (list != null && holds(window, list) && runsDown(list)) return true;
            }
            return false;
        }

        void check() {
            check(SystemClock.uptimeMillis());
        }

        /**
         * Centers each wide list while on, or gives every frame its padding back once when off. The
         * pages are moved clear of a tab rail first ({@link RailInset}), so a list is centered in
         * the room beside it.
         */
        void check(long now) {
            if (stopped) return;
            checkedAt = now;
            try {
                waiting.clear();
                rail.check(window.get());
                if (!on()) {
                    giveBackAll();
                    return;
                }
                View window = this.window.get();
                if (window == null) return;
                List<View> found = new ArrayList<>();
                listsIn(window, 0, found);
                int width = columnPixels(window);
                for (View list : found) {
                    View host = hostFor(list, window);
                    Column column = padded.get(host);
                    if (!centers(list, host, width)) {
                        if (!runsDown(list) && mayGetRows(list)) waiting.add(new WeakReference<>(list));
                        if (column != null) column.giveBack(host);
                        continue;
                    }
                    if (column == null) {
                        column = new Column(host);
                        padded.put(host, column);
                    }
                    if (column.rowsStayWide) continue;
                    if (host == list && column.left >= 0 && column.ours(list) && !list.isLayoutRequested()
                            && rowsIgnorePadding(list)) {
                        // Laid out with the padding and its rows still run past it: they're cut off.
                        column.giveBack(list);
                        column.rowsStayWide = true;
                        HookStatus.counted(FAMILY, ROWS_STAY_WIDE);
                        continue;
                    }
                    center(host, column, width, now);
                    if (host != list) {
                        Gutters forward = gutters.get(host);
                        if (forward == null) {
                            forward = new Gutters();
                            gutters.put(host, forward);
                            host.setOnTouchListener(forward);
                        }
                        forward.to(list, column);
                    }
                }
            } catch (Throwable failure) {
                fail(failure);
            }
        }

        /** Gives every frame its padding back and stops this screen's checks. */
        private void fail(Throwable failure) {
            HookStatus.threw(FAMILY, "centered feed", failure);
            stopped = true;
            waiting.clear();
            try {
                giveBackAll();
                forget();
            } catch (Throwable ignored) {
                // Already failing; the checks stay stopped either way.
            }
        }

        /**
         * [list]'s frame ({@link #hostOf}), kept where it was while that one still holds the one
         * found now: something showing beside the list for a moment stops the climb lower, and
         * padding a frame inside the padded one would narrow the list twice. A frame found higher,
         * or one that no longer holds the list, gives the old one its padding back first.
         */
        private View hostFor(View list, View window) {
            View found = hostOf(list, window);
            WeakReference<View> kept = hosts.get(list);
            View before = kept == null ? null : kept.get();
            if (before != null && before != found) {
                if (holds(before, found)) return before;
                Column old = padded.remove(before);
                if (old != null) old.giveBack(before);
            }
            hosts.put(list, new WeakReference<>(found));
            return found;
        }

        /** Side padding on [view], a list's frame or the list, that keeps it [width] pixels wide inside. */
        private void center(View view, Column column, int width, long now) {
            if (column.leftAlone) {
                if (now - column.leftAt < LEFT_ALONE_MS) return;
                column.leftAlone = false;
                column.putBacks = 0;
                column.left = -1;
                column.right = -1;
            }
            if (column.left >= 0 && !column.ours(view)) {
                // Facebook set its own padding since: that's its padding now.
                if (now - column.setAt < PUT_BACK_MS) {
                    if (++column.putBacks >= MAX_PUT_BACKS) {
                        column.leftAlone = true;
                        column.leftAt = now;
                        column.left = -1;
                        column.right = -1;
                        HookStatus.counted(FAMILY, LEFT_ALONE);
                        return;
                    }
                } else {
                    column.putBacks = 0;
                }
                column.facebookLeft = view.getPaddingLeft();
                column.facebookRight = view.getPaddingRight();
            } else if (column.left < 0) {
                column.facebookLeft = view.getPaddingLeft();
                column.facebookRight = view.getPaddingRight();
            }
            int side = (view.getWidth() - width) / 2;
            int left = Math.max(column.facebookLeft, side);
            int right = Math.max(column.facebookRight, side);
            if (view.getPaddingLeft() != left || view.getPaddingRight() != right) {
                HookStatus.invoked(FAMILY);
                view.setPadding(left, view.getPaddingTop(), right, view.getPaddingBottom());
                column.setAt = now;
                HookStatus.counted(FAMILY, CENTERED);
                Logger.printDebug(() -> "Centered feed: " + view.getClass().getName() + " " + view.getWidth()
                        + " px wide kept to " + width);
            }
            column.left = left;
            column.right = right;
        }

        private void giveBackAll() {
            hosts.clear();
            if (padded.isEmpty()) return;
            for (Map.Entry<View, Column> entry : new ArrayList<>(padded.entrySet())) {
                entry.getValue().giveBack(entry.getKey());
            }
            padded.clear();
        }

        private void forget() {
            View window = this.window.get();
            if (window == null) return;
            ViewTreeObserver observer = window.getViewTreeObserver();
            if (!observer.isAlive()) return;
            observer.removeOnGlobalLayoutListener(this);
            observer.removeOnWindowFocusChangeListener(this);
            observer.removeOnPreDrawListener(this);
        }
    }
}
