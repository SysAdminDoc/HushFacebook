/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.SeekBar;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.navigation.ReelDetailsLift;
import app.morphe.extension.facebook.navigation.TabBarScrollAway;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.navigation.ViewLift;
import app.morphe.extension.facebook.reels.SeekPreviewRoom;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Lets a kept reel bar and its time travel with the reel while a finger drags the reel away (#120).
 * Facebook has one scrubber for the whole Reels viewer, in a host beside the list of reels, not in
 * a reel's page. Seen mid-drag on the S22 with 585 (2026-11-01):
 *
 * <pre>
 *   LithoView 0,0-1080,2041
 *     X.01UW 0,0-1080,2041
 *       X.038A 0,0-1080,2041            the list of reels
 *         LithoView 0,-416-1080,1625    the reel leaving
 *         LithoView 0,1625-1080,3666    the reel coming
 *     X.0Az0 0,986-1080,2066            the scrubber's host, which stays put
 *       X.0iF4 0,0-1080,1080
 *         X.02DN 0,918-291,1080         the time
 *         X.0AyQ 0,984-1080,1080        the bar
 * </pre>
 *
 * <p>So the caption and buttons left with the reel while the bar and time stayed on screen over the
 * next one. Each frame this moves the host by as much as the page the bar belongs to has moved. Its
 * values turn into the next reel's when Facebook hands the scrubber over, partway through a drag,
 * and from then on it rides on the page coming in, which brings it into place.
 *
 * <p>Only while Keep the progress bar is on. Otherwise the bar isn't up during a drag anyway, and
 * the host goes back to where Facebook has it.
 *
 * <p>The same move lifts the bar when its line would sit behind the tab bar (#282). One reporter's
 * Reels tab runs the whole reel about 60 px lower than ours, so Facebook's own line and the kept
 * bar's thumb both went under the tabs. On the S22 and the emulator the line clears the tab bar by
 * 8 dp or more, so nothing moves there. A viewer drawn over the tab bar, as the reels opened from a
 * feed video play in, hides the tabs, so there, and wherever no tab bar shows, the line only has to
 * clear the phone's navigation strip, which an edge-to-edge reel leaves it under (#469).
 * See-through bars and Rounded tab bar stretch the reel under
 * the tabs, which takes Facebook's own scrubber, shown while a reel is paused, behind them too, so
 * with either one on the lift runs with Keep the progress bar off as well (#412), without the follow.
 *
 * <p>Facebook gives an ad no bar (#73) and lays its footer out without the room a reel with a bar
 * keeps over the scrubber, so the kept bar and its time drew over the ad's caption and its Ad chip.
 * While the bar is kept, that reel's footer is lifted clear of the time and the bar each frame
 * ({@link ReelDetailsLift#room}). On a tablet the whole seek target has to fit between the speaker
 * and the tabs even on a reel with its own bar (#531, #756).
 *
 * <p>Facebook can also leave the scrubber alone through a whole swipe: on a reel opened from the feed,
 * after a drag of its bar, the next reel settled with no hand-over, and the bar stood still over it
 * while a press previewed the reel swiped away from (#738). So each reel that settles in place gets
 * {@link #STRANDED_MS} for Facebook's registry, a load or a mount of the scrubber, and with none the
 * bar and its time are hidden ({@link ProgressBar#strandedOn}) until one comes or the bar's own reel
 * is back in place. After Not interested or a refresh the next reel takes the place of one that never
 * moved, and Facebook hands the scrubber over while the old page still sits there, so a hand-over
 * from just before counts for the new one.
 *
 * <p>From 591 the host is a Litho ComponentHost around the scrubber. Litho gives it back its own
 * translation as it binds it for each reel, and the see-through bars' {@code ControlsLift} moves it
 * too, so this move is kept in {@link ViewLift}. Counted here instead, it grew by the lift on every
 * reel, to 5605 px on the S22 (2026-12-22), and was all given back at once to a host Litho then used
 * for another part of a reel.
 */
final class ReelBarFollow {
    private static final String FAMILY = FamilyNames.PROGRESS_BAR;
    private static final String HOOK = "reel bar follow";
    /** A reel's page is a plain LithoView, whose name Redex keeps. */
    private static final String PAGE = "com.facebook.litho.LithoView";
    static final String FOLLOWED = "reel bar followed its reel";
    static final String LIFTED = "reel bar lifted above the tab bar";
    static final String REHOSTED = "reel bar followed its scrubber into a new host";
    private static final String TAB_BAR = "com.facebook.navigation.tabbar.ui.TabBarContainerLayout";
    /** How far above the tab bar the line has to sit for the whole thumb to show. */
    private static final int LINE_CLEARANCE_DP = 6;
    /** How deep under the window's root to look for the tab bar. */
    private static final int TAB_BAR_LEVELS = 20;
    /** The host is two levels above the time label on 585. */
    private static final int LEVELS_UP = 4;
    /** The list is one level inside the host's sibling on 585. */
    private static final int LEVELS_DOWN = 3;
    /**
     * How long after a reel settles on screen Facebook has to give the scrubber something before the
     * bar is taken for one left on the reel swiped away from (#738). A hand-over that waits for the
     * reel's player came within a second on the S22.
     */
    static final long STRANDED_MS = 1500;

    /** The labels being followed, the follows holding nothing but weak references. */
    private static final Map<View, Follow> follows = new WeakHashMap<>();
    /** Labels with no list of reels beside them, as under a feed video, so an update doesn't look again. */
    private static final Set<View> noReels = Collections.newSetFromMap(new WeakHashMap<>());
    /** Labels whose scrubber Facebook last handed a reel it gave no bar of its own, an ad mostly. */
    private static final Set<View> noBar = Collections.newSetFromMap(new WeakHashMap<>());
    /** What a test's window reports, as Robolectric's has no navigation bar. */
    @Nullable
    static WindowInsets insetsForTests;

    private ReelBarFollow() {
    }

    /** As Facebook mounts a scrubber, which may be in another viewer by now: look again if nothing matched. */
    static void mounted(@Nullable View label) {
        if (label == null) return;
        noReels.remove(label);
        updated(label);
        taken(label);
    }

    /**
     * Facebook did something with the scrubber for the reel on screen: its registry picked it, or it
     * loaded, took or mounted a reel. The reel settled on screen is then the bar's own (#738).
     */
    static void taken(@Nullable View label) {
        try {
            Follow follow = label == null ? null : follows.get(label);
            if (follow != null) follow.taken();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /** On 590 a tablet's first scrubber gets a load but no light mount before a pause. */
    static void loaded(View label) {
        if (label.getResources().getConfiguration().smallestScreenWidthDp < 600 || keeps()) {
            taken(label);
            return;
        }
        if (label.isAttachedToWindow()) mounted(label);
        else label.post(() -> mounted(label));
    }

    /** From each drawing update of the scrubber, many times a second, so anything already looked at ends here. */
    static void updated(@Nullable View label) {
        try {
            if (label == null || follows.containsKey(label) || noReels.contains(label)) return;
            if (!label.isAttachedToWindow() || !lifts(label)) return;
            start(label);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * Facebook gave the scrubber to another reel, so the bar belongs to the other page now.
     * [barless] when Facebook gave that reel no bar of its own.
     */
    static void handedOver(@Nullable View label, boolean barless) {
        if (label == null) return;
        if (barless) {
            noBar.add(label);
        } else {
            noBar.remove(label);
        }
        Follow follow = follows.get(label);
        if (follow == null) return;
        follow.handed = true;
        follow.handedUntil = SystemClock.uptimeMillis() + STRANDED_MS;
        follow.taken();
    }

    static void resetForTests() {
        follows.clear();
        noReels.clear();
        noBar.clear();
        insetsForTests = null;
    }

    private static boolean keeps() {
        return Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get();
    }

    /** A tablet's paused seek target can also reach into plain tabs on 590. */
    private static boolean lifts(View label) {
        return keeps() || TranslucentBars.stretchesPages() || (Utils.settingsReady() && !Setting.isPaused()
                && label.getResources().getConfiguration().smallestScreenWidthDp >= 600);
    }

    /** Walks up from the label to the view with a list of reels beside it, the one to move. */
    private static void start(View label) {
        View up = label;
        for (int level = 0; level < LEVELS_UP; level++) {
            ViewParent above = up.getParent();
            if (!(above instanceof ViewGroup)) break;
            ViewGroup parent = (ViewGroup) above;
            for (int index = 0; index < parent.getChildCount(); index++) {
                View beside = parent.getChildAt(index);
                if (beside == up) continue;
                ViewGroup pager = pagerIn(beside, LEVELS_DOWN);
                if (pager != null) {
                    Follow follow = new Follow(label, up, pager);
                    follows.put(label, follow);
                    follow.tree.addOnGlobalLayoutListener(follow);
                    follow.tree.addOnPreDrawListener(follow);
                    HookStatus.bound(FAMILY, HOOK);
                    Logger.printDebug(() -> "Reel bar: following the reel beside " + pager.getClass().getName());
                    return;
                }
            }
            up = parent;
        }
        noReels.add(label);
    }

    @Nullable
    private static ViewGroup pagerIn(View view, int levels) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE) return null;
        ViewGroup group = (ViewGroup) view;
        // On rotation the identified list may still contain the previous orientation's
        // rows. Follow it now instead of permanently classifying this bar as a feed bar.
        if (TabBarScrollAway.isReelsList(group)) return group;
        for (int index = 0; index < group.getChildCount(); index++) {
            if (isPage(group.getChildAt(index), group)) return group;
        }
        if (levels == 0) return null;
        for (int index = 0; index < group.getChildCount(); index++) {
            ViewGroup pager = pagerIn(group.getChildAt(index), levels - 1);
            if (pager != null) return pager;
        }
        return null;
    }

    /** A feed's rows are shorter than their list, so only a viewer of whole-screen pages matches. */
    private static boolean isPage(View child, ViewGroup group) {
        return child.getVisibility() == View.VISIBLE
                && PAGE.equals(child.getClass().getName())
                && child.getWidth() > 0
                && child.getWidth() == group.getWidth()
                && (child.getHeight() == group.getHeight()
                || TabBarScrollAway.fillsReelsListAboveNavigation(group, child.getHeight()));
    }

    @Nullable
    private static View tabBarIn(View view, int levels) {
        if (TAB_BAR.equals(view.getClass().getName())) return view;
        if (levels == 0 || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int index = 0; index < group.getChildCount(); index++) {
            View found = tabBarIn(group.getChildAt(index), levels - 1);
            if (found != null) return found;
        }
        return null;
    }

    /** Whether [view] and every level above it draw at all, so a tab bar faded right out hides nothing. */
    private static boolean opaque(View view) {
        float alpha = 1f;
        for (View up = view; up != null; up = parentOf(up)) {
            alpha *= up.getAlpha();
            if (alpha < 0.01f) return false;
        }
        return true;
    }

    /**
     * Whether the reels [pager] belongs to draw on top of [tabBar] and reach down over its top. A
     * reel opened from a feed video plays in a viewer laid over the whole window, the tab bar
     * included, which stays shown underneath it, so the line rose by the tab bar's height onto the
     * caption (#469). In the Reels tab the tab bar draws after the reels, so its lift stays. Compares
     * the two branches where they meet: elevation first, then the order they're drawn in.
     */
    private static boolean underReels(View tabBar, View pager, int tabTop, int[] at) {
        View tabSide = tabBar;
        View reelSide = pager;
        int tabDepth = depth(tabSide);
        int reelDepth = depth(reelSide);
        for (; tabDepth > reelDepth; tabDepth--) tabSide = parentOf(tabSide);
        for (; reelDepth > tabDepth; reelDepth--) reelSide = parentOf(reelSide);
        if (tabSide == null || reelSide == null || tabSide == reelSide) return false;
        while (true) {
            View tabUp = parentOf(tabSide);
            View reelUp = parentOf(reelSide);
            if (tabUp == null || reelUp == null) return false;
            if (tabUp == reelUp) break;
            tabSide = tabUp;
            reelSide = reelUp;
        }
        ViewGroup both = (ViewGroup) tabSide.getParent();
        boolean reelsLater = reelSide.getZ() > tabSide.getZ()
                || (reelSide.getZ() == tabSide.getZ() && both.indexOfChild(reelSide) > both.indexOfChild(tabSide));
        if (!reelsLater || !reelSide.isShown()) return false;
        reelSide.getLocationInWindow(at);
        return at[1] + reelSide.getHeight() > tabTop;
    }

    private static int depth(View view) {
        int levels = 0;
        for (View up = parentOf(view); up != null; up = parentOf(up)) levels++;
        return levels;
    }

    @Nullable
    private static View parentOf(@Nullable View view) {
        if (view == null) return null;
        ViewParent above = view.getParent();
        return above instanceof View ? (View) above : null;
    }

    /** Whether [mover] is still [label] or one of the levels above it that {@link #start} walks. */
    private static boolean holds(View mover, View label) {
        View up = label;
        for (int level = 0; level < LEVELS_UP && up != null; level++) {
            if (up == mover) return true;
            ViewParent above = up.getParent();
            up = above instanceof View ? (View) above : null;
        }
        return false;
    }

    /**
     * The scrubber's line, the lowest full-width view beside the time. Of two ending together the
     * thinner one wins: 588 lays a taller overlay ahead of the SeekBar row that ends where it does,
     * and its middle sits clear of the gesture strip while the line doesn't (#466).
     */
    @Nullable
    private static View barBeside(View label) {
        ViewParent above = label.getParent();
        if (!(above instanceof ViewGroup)) return null;
        ViewGroup plugin = (ViewGroup) above;
        View lowest = null;
        for (int index = 0; index < plugin.getChildCount(); index++) {
            View child = plugin.getChildAt(index);
            if (child == label || child.getWidth() != plugin.getWidth() || child.getHeight() >= plugin.getHeight()) continue;
            if (lowest == null || child.getBottom() > lowest.getBottom()
                    || child.getBottom() == lowest.getBottom() && child.getHeight() < lowest.getHeight()) {
                lowest = child;
            }
        }
        return lowest;
    }

    /** On 590 the tablet's SeekBar ends 8 dp above the bottom of its row. Leave that padding alone. */
    private static View touchTarget(View row) {
        if (row instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) row;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof SeekBar && child.getHeight() > 0 && child.getVisibility() == View.VISIBLE) return child;
            }
        }
        return row;
    }

    private static final class Follow implements ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalLayoutListener {
        private final WeakReference<View> heldLabel;
        private final WeakReference<View> heldMover;
        private final WeakReference<ViewGroup> heldPager;
        final ViewTreeObserver tree;
        @Nullable
        private WeakReference<View> heldTabBar;
        private boolean searchedForTabs;
        @Nullable
        private WeakReference<View> heldPage;
        /** Whose move the host's is in {@link ViewLift}. Not this follow, whose tree leads to the screen. */
        private final Object moves = new Object();
        private int lastFollow;
        private int lastLift;
        boolean handed;
        private boolean stopped;
        /** Whether the debug log has heard this follow's first lift. */
        private boolean told;
        private final int[] at = new int[2];
        /** A footer that needs room for the kept bar. */
        private final ReelDetailsLift footer = ReelDetailsLift.footerRoom();
        /** The caption and sidebar can move independently of the tablet seek target's lift. */
        private final ReelDetailsLift columns = ReelDetailsLift.footerRoom();
        /** The page whose reel the scrubber holds, as far as the takes seen tell, and the page last settled on screen (#738). */
        @Nullable
        private WeakReference<View> ownPage;
        @Nullable
        private WeakReference<View> settledPage;
        /** How many times Facebook did something with the scrubber, and how many of those the own page has seen. */
        private int takes;
        private int takesSeen;
        /** Until when a hand-over also counts for a reel that takes the settled page's place, in uptime. */
        private long handedUntil;
        /** Whether the page settled last has been out of its place since, as in a swipe. */
        private boolean left;
        /** Whether this follow had the bar hidden for holding a reel swiped away from. */
        private boolean stranded;

        Follow(View label, View mover, ViewGroup pager) {
            heldLabel = new WeakReference<>(label);
            heldMover = new WeakReference<>(mover);
            heldPager = new WeakReference<>(pager);
            tree = pager.getViewTreeObserver();
        }

        @Override
        public void onGlobalLayout() {
            // Facebook can mount Home after the scrubber. Retry a miss once per layout, not per frame.
            searchedForTabs = false;
        }

        @Override
        public boolean onPreDraw() {
            try {
                if (!stopped) place();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
            return true;
        }

        private void place() {
            View mover = heldMover.get();
            ViewGroup pager = heldPager.get();
            View label = heldLabel.get();
            if (mover == null || pager == null || label == null || !pager.isAttachedToWindow()) {
                stop(mover);
                return;
            }
            if (!holds(mover, label)) {
                // Facebook mounted the scrubber in another host, as when See-through bars stretch
                // the page under the tab bar (#395): the old one gets its place back, the new one moves.
                stop(mover);
                HookStatus.counted(FAMILY, REHOSTED);
                Logger.printDebug(() -> "Reel bar: the scrubber moved to another host, following that one");
                if (label.isAttachedToWindow()) start(label);
                return;
            }
            // Where the line is only means something with every move on the host.
            ViewLift.settle(mover);
            int moved = -Math.round(ViewLift.liftBy(mover, moves));
            int follow = keeps() ? offsetIn(pager) : 0;
            boolean lifting = lifts(label);
            int tabTop = lifting ? tabTop(label) : Integer.MAX_VALUE;
            boolean tabletTabs = tabTop != Integer.MAX_VALUE
                    && label.getResources().getConfiguration().smallestScreenWidthDp >= 600;
            View bar = lifting ? barBeside(label) : null;
            if (tabletTabs && bar != null) bar = touchTarget(bar);
            int lift = lifting ? liftOver(bar, tabTop, tabletTabs, moved) : 0;
            if (follow != 0 && lastFollow == 0) HookStatus.counted(FAMILY, FOLLOWED);
            if (lift != 0 && lastLift == 0) HookStatus.counted(FAMILY, LIFTED);
            lastFollow = follow;
            lastLift = lift;
            int offset = follow - lift;
            if (offset != moved) ViewLift.shift(mover, moves, 0f, offset);
            makeRoom(label, bar, tabletTabs, pager);
        }

        /**
         * A barless reel needs room for the time too. On a regular tablet reel the speaker at the
         * right only needs to clear the seek target, even when the time shows at the left.
         */
        private void makeRoom(View label, @Nullable View bar, boolean tabletTabs, ViewGroup pager) {
            boolean kept = keeps();
            if (!kept && !tabletTabs) {
                footer.giveBack();
                columns.giveBack();
                return;
            }
            boolean barless = kept && noBar.contains(label);
            View page = heldPage == null ? null : heldPage.get();
            if (!kept) {
                // Facebook's paused bar stays in the window instead of following a swipe.
                page = null;
                for (int i = 0; i < pager.getChildCount(); i++) {
                    View child = pager.getChildAt(i);
                    if (Math.abs(pageOffset(child, pager)) <= 1 && isPage(child, pager)) {
                        page = child;
                        break;
                    }
                }
            }
            if (page == null || bar == null || !bar.isShown()) {
                footer.room(page, 0, 0);
                columns.giveBack();
                return;
            }
            if (barless || tabletTabs) {
                bar.getLocationInWindow(at);
                int top = at[1];
                int bottom = at[1] + bar.getHeight();
                if (barless && ProgressBar.showsTime()) {
                    label.getLocationInWindow(at);
                    top = Math.min(top, at[1]);
                }
                footer.room(page, top, bottom - top);
            } else {
                footer.room(page, 0, 0);
            }
            if (kept && !barless && ProgressBar.showsTimeAbove() && label.isShown() && !Settings.REEL_BUTTON_ROW.get()
                    && !bar.isPressed() && !touchTarget(bar).isPressed()) {
                label.getLocationInWindow(at);
                columns.alignColumns(page, at[1] - SeekPreviewRoom.timeShiftOf(label));
            } else {
                columns.giveBack();
            }
        }

        private int tabTop(View label) {
            View tabBar = heldTabBar == null ? null : heldTabBar.get();
            if (tabBar == null ? !searchedForTabs : !tabBar.isAttachedToWindow()) {
                tabBar = tabBarIn(label.getRootView(), TAB_BAR_LEVELS);
                heldTabBar = tabBar == null ? null : new WeakReference<>(tabBar);
                searchedForTabs = true;
            }
            return tabTopOverReels(tabBar, label.getRootView(), at);
        }

        /**
         * Keep the thumb above navigation and, on tablets, the whole seek target above the tabs.
         * [moved] is what this has the bar's host moved by now.
         */
        private int liftOver(@Nullable View bar, int tabTop, boolean tabletTabs, int moved) {
            if (bar == null) {
                if (!told) Logger.printDebug(() -> "Reel bar: no line beside the time, so nothing lifts");
                told = true;
                return 0;
            }
            View root = bar.getRootView();
            bar.getLocationInWindow(at);
            int line = at[1] + bar.getHeight() / 2 - moved;
            WindowInsets insets = insetsForTests != null ? insetsForTests : root.getRootWindowInsets();
            int navigation = TabBarScrollAway.reelNavigationBottom(insets);
            int limit = tabTop;
            // A line past the window's end belongs to a viewer still sliding in, which brings it up.
            if (line < root.getHeight()) limit = Math.min(limit, root.getHeight() - navigation);
            int clearance = Math.round(LINE_CLEARANCE_DP * bar.getResources().getDisplayMetrics().density);
            int thumbLift = limit == Integer.MAX_VALUE ? 0 : Math.max(0, line + clearance - limit);
            int lift = tabletTabs ? Math.max(thumbLift, at[1] + bar.getHeight() - moved - tabTop) : thumbLift;
            if (!told || lift != lastLift) {
                told = true;
                int below = limit;
                Logger.printDebug(() -> "Reel bar: lift " + lift + " for the line at " + line + " with " + below
                        + " below it (tab top " + tabTop + ", window " + root.getHeight() + ", navigation " + navigation
                        + "), measured on " + bar.getClass().getName() + " " + bar.getHeight() + " tall");
            }
            return lift;
        }

        /** The top of a tab bar showing in front of the reels low in the window, or MAX_VALUE without one. */
        private int tabTopOverReels(@Nullable View tabBar, View root, int[] at) {
            if (tabBar == null || !tabBar.isShown() || !opaque(tabBar)) return Integer.MAX_VALUE;
            tabBar.getLocationInWindow(at);
            int tabTop = at[1];
            if (tabTop < root.getHeight() / 2) return Integer.MAX_VALUE;
            ViewGroup pager = heldPager.get();
            if (pager != null && underReels(tabBar, pager, tabTop, at)) return Integer.MAX_VALUE;
            return tabTop;
        }

        /** Rows start below the list's top padding, including while their height catches up. */
        private static int pageOffset(View page, ViewGroup pager) {
            return page.getTop() - pager.getPaddingTop();
        }

        /** How far the page the bar belongs to is from its place, and 0 once a reel has settled. */
        private int offsetIn(ViewGroup pager) {
            View followed = heldPage == null ? null : heldPage.get();
            View settled = settledPage == null ? null : settledPage.get();
            if (settled != null && settled.getParent() == pager && Math.abs(pageOffset(settled, pager)) > 1) left = true;
            boolean followedThere = false;
            View nearest = null;
            for (int index = 0; index < pager.getChildCount(); index++) {
                View child = pager.getChildAt(index);
                if (!isPage(child, pager)) continue;
                if (Math.abs(pageOffset(child, pager)) <= 1) {
                    heldPage = new WeakReference<>(child);
                    handed = false;
                    settledOn(child);
                    return 0;
                }
                if (child == followed) {
                    followedThere = true;
                    if (handed) continue;
                }
                if (nearest == null || Math.abs(pageOffset(child, pager)) < Math.abs(pageOffset(nearest, pager))) nearest = child;
            }
            if (handed || !followedThere) {
                if (nearest != null) {
                    followed = nearest;
                    heldPage = new WeakReference<>(followed);
                    handed = false;
                } else if (!followedThere) {
                    return 0;
                }
            }
            return followed == null ? 0 : pageOffset(followed, pager);
        }

        /**
         * [page] sits in place this frame. A reel newly settled there with no take since the last one
         * settled gets {@link #STRANDED_MS} for one before {@link #strandCheck}. The own page back in
         * place brings a bar hidden for that back. A take during the swipe makes the page its own, and
         * so does a hand-over just before it replaced a page that never moved.
         */
        private void settledOn(View page) {
            View before = settledPage == null ? null : settledPage.get();
            boolean replaced = before != null && !left;
            left = false;
            if (page == before) return;
            settledPage = new WeakReference<>(page);
            View own = ownPage == null ? null : ownPage.get();
            if (own == null || takes != takesSeen || replaced && SystemClock.uptimeMillis() < handedUntil) {
                own(page);
                return;
            }
            if (page == own) {
                View label = heldLabel.get();
                if (stranded && label != null) ProgressBar.backOnItsReel(label);
                stranded = false;
                return;
            }
            WeakReference<View> settled = new WeakReference<>(page);
            Utils.runOnMainThreadDelayed(() -> strandCheck(settled), STRANDED_MS);
        }

        private void own(View page) {
            ownPage = new WeakReference<>(page);
            takesSeen = takes;
            stranded = false;
        }

        /** Facebook did something with the scrubber: a page settled in place right now is its own. */
        void taken() {
            takes++;
            View settled = settledPage == null ? null : settledPage.get();
            ViewGroup pager = heldPager.get();
            if (settled != null && pager != null && settled.getParent() == pager && Math.abs(pageOffset(settled, pager)) <= 1) own(settled);
        }

        /**
         * {@link #STRANDED_MS} after [held] settled in place: still there, with nothing taken since,
         * and not the own page, the scrubber still holds the reel swiped away from, so its bar and
         * time are hidden ({@link ProgressBar#strandedOn}).
         */
        private void strandCheck(WeakReference<View> held) {
            try {
                View page = held.get();
                View label = heldLabel.get();
                ViewGroup pager = heldPager.get();
                if (stopped || page == null || label == null || pager == null || follows.get(label) != this || !keeps()) return;
                View settled = settledPage == null ? null : settledPage.get();
                if (settled != page || page.getParent() != pager || Math.abs(pageOffset(page, pager)) > 1) return;
                if (takes != takesSeen) {
                    own(page);
                    return;
                }
                View own = ownPage == null ? null : ownPage.get();
                if (page == own || stranded) return;
                stranded = ProgressBar.strandedOn(label, barBeside(label));
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }

        /** Gives up on a viewer that's gone, so the label's next update looks again. */
        private void stop(@Nullable View mover) {
            stopped = true;
            if (mover != null) ViewLift.shift(mover, moves, 0f, 0f);
            footer.giveBack();
            columns.giveBack();
            if (tree.isAlive()) {
                tree.removeOnPreDrawListener(this);
                tree.removeOnGlobalLayoutListener(this);
            }
            View label = heldLabel.get();
            if (label != null) follows.remove(label);
        }
    }
}
