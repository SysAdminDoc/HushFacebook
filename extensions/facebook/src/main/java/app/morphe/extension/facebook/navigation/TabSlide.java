/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Slide along the tab bar, as HushMessenger's switch of the same name does (#744, HushMessenger #194, #285).
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.graphics.Rect;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Slide along the tab bar (#744): a finger that goes down on one of the tab bar's tabs and moves
 * sideways takes the gesture, and each tab opens as the finger reaches it, through the same click a
 * tap on it makes, with a tick each time. Letting go keeps the tab under the finger, and a slide
 * Android cancels goes back to the tab it started on. A tap still lands on the tab, and a drag
 * that starts anywhere else is Facebook's. When the pages themselves slide, only the highlight
 * follows the pager, including the bubble on a glass bar ({@link GlassLook}). It works on the
 * main screen's window, whose {@link Window.Callback} is wrapped once to see its touches, and reads
 * its switch on every touch, so a change shows on the next slide.
 */
public final class TabSlide {
    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;
    static final String HOOK = "Slide along the tab bar";
    /** Counted each time a slide opens a tab. */
    static final String OPENED = "Tab opened by a slide";

    // One moving highlight per row. GlassLook takes over the drawing when the bar has a bubble.
    private static final Map<View, RoundedTabBar.Spot> highlights = new WeakHashMap<>();

    @Nullable
    static RoundedTabBar.Spot highlight(View row) {
        return highlights.get(row);
    }

    private static final Map<Window, Boolean> WRAPPED = Collections.synchronizedMap(new WeakHashMap<>());
    /** The main screen last brought to the front, wrapped when the switch comes on while it shows. */
    private static WeakReference<Activity> front = new WeakReference<>(null);

    private TabSlide() {
    }

    /** The switch on, Hushfacebook running and its settings ready. Paused, the switch reads off. */
    static boolean on() {
        return Utils.settingsReady() && Settings.SLIDE_TAB_BAR.get();
    }

    /** A Facebook screen came to the front: the main screen's window is wrapped once, to see its touches. */
    public static void activityResumed(Activity activity) {
        if (activity == null || !TranslucentBars.MAIN_SCREEN.equals(activity.getClass().getName())) return;
        front = new WeakReference<>(activity);
        watch(activity);
    }

    /**
     * The switch changed. The settings close back onto a main screen that doesn't resume, so the one
     * in front is wrapped now, and the slide works without leaving it first.
     */
    public static void settingsChanged() {
        Utils.runOnMainThread(() -> {
            Activity activity = front.get();
            if (activity != null && !activity.isFinishing()) watch(activity);
        });
    }

    private static void watch(Activity activity) {
        try {
            if (!on()) return;
            Window window = activity.getWindow();
            if (window == null || WRAPPED.containsKey(window)) return;
            Window.Callback inner = window.getCallback();
            if (inner == null) return;
            window.setCallback((Window.Callback) Proxy.newProxyInstance(TabSlide.class.getClassLoader(),
                    new Class<?>[]{Window.Callback.class}, new Slide(window, inner)));
            WRAPPED.put(window, Boolean.TRUE);
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HOOK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The tabs of the tab bar under the point [x], [y] on screen in [decor], left to right: the
     * shown views beside the selected tab, each at most half as wide as Facebook's row of tabs, the
     * way {@link RoundedTabBar#selectedTab} knows them. Null when the point isn't on one of them, or
     * the bar has no selected tab to tell its row by.
     */
    @Nullable
    static List<View> tabsAt(View decor, int x, int y) {
        View bar = barIn(decor);
        if (bar == null || bar.getVisibility() != View.VISIBLE || !contains(bar, x, y)) return null;
        List<View> tabs = tabsIn(bar);
        if (tabs != null) {
            for (View tab : tabs) {
                if (contains(tab, x, y)) return tabs;
            }
        }
        return null;
    }

    @Nullable
    private static List<View> tabsIn(View bar) {
        View selected = RoundedTabBar.selectedTab(bar, bar.getWidth());
        if (selected == null || !(selected.getParent() instanceof ViewGroup)) return null;
        ViewGroup row = (ViewGroup) selected.getParent();
        int rowWidth = bar.getWidth();
        List<View> tabs = new ArrayList<>();
        for (int i = 0; i < row.getChildCount(); i++) {
            View tab = row.getChildAt(i);
            if (tab.getVisibility() == View.VISIBLE && tab.getWidth() > 0 && tab.getWidth() * 2 <= rowWidth) {
                tabs.add(tab);
            }
        }
        if (tabs.size() < 2) return null;
        Collections.sort(tabs, (a, b) -> Integer.compare(onScreen(a).left, onScreen(b).left));
        return tabs;
    }

    /** Facebook's tab bar in [view], found by its kept class name, or null. */
    @Nullable
    private static View barIn(View view) {
        if (TranslucentBars.TAB_BAR.equals(view.getClass().getName())) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = barIn(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** The outer, screen-sized tab pager. Never descend into its feed or a carousel inside it. */
    @Nullable
    private static ViewGroup pagerIn(View view, int width, int height) {
        if (!(view instanceof ViewGroup) || view.getVisibility() != View.VISIBLE
                || view.getWidth() < width || view.getHeight() < height) return null;
        ViewGroup group = (ViewGroup) view;
        if (TranslucentBars.isPager(view)) return group;
        for (int i = 0; i < group.getChildCount(); i++) {
            ViewGroup found = pagerIn(group.getChildAt(i), width, height);
            if (found != null) return found;
        }
        return null;
    }

    /** The tab of [tabs] under [x] on screen, or the one at the end of the bar the finger has gone past. */
    static int indexAt(List<View> tabs, float x) {
        for (int i = 0; i < tabs.size(); i++) {
            if (x < onScreen(tabs.get(i)).right) return i;
        }
        return tabs.size() - 1;
    }

    private static Rect onScreen(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        Rect bounds = new Rect(at[0], at[1], at[0] + Math.round(view.getWidth() * scale(view, true)),
                at[1] + Math.round(view.getHeight() * scale(view, false)));
        bounds.sort(); // A mirrored row's origin is its right edge.
        return bounds;
    }

    // getLocationOnScreen includes the bar's transform, but getWidth and getHeight don't.
    private static float scale(View view, boolean horizontal) {
        float scale = 1f;
        for (View v = view; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            scale *= horizontal ? v.getScaleX() : v.getScaleY();
        }
        return scale;
    }

    private static boolean contains(View view, int x, int y) {
        return onScreen(view).contains(x, y);
    }

    /** Passes every call on, and keeps from Facebook the rest of a touch that became a slide. */
    private static final class Slide implements InvocationHandler, ViewTreeObserver.OnScrollChangedListener,
            View.OnAttachStateChangeListener {
        private final Window window;
        private final Window.Callback inner;
        /** The tabs in the current slide, across the row itself or inside the pager. */
        private List<View> tabs;
        private float downX;
        private float downY;
        /** The touch is a slide now: Facebook had a cancel, and the rest of the touch is this one's. */
        private boolean sliding;
        /** The tab the slide started from, and the one it opened last. */
        private int from;
        private int at;
        private int gesture;
        @Nullable private ViewGroup marked;
        private boolean content;
        @Nullable private ViewGroup pager;
        private int startScroll;
        private boolean settling;
        private final Runnable finish = this::reset;

        Slide(Window window, Window.Callback inner) {
            this.window = window;
            this.inner = inner;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                switch (method.getName()) {
                    case "equals": return proxy == args[0];
                    case "hashCode": return System.identityHashCode(proxy);
                    case "toString": return "TabSlide(" + inner + ")";
                }
            }
            if (args != null && args.length == 1 && args[0] instanceof MotionEvent
                    && "dispatchTouchEvent".equals(method.getName())) {
                try {
                    if (touch((MotionEvent) args[0])) return true;
                } catch (Throwable failure) {
                    reset();
                    HookStatus.threw(FAMILY, HOOK, failure);
                }
            }
            try {
                return method.invoke(inner, args);
            } catch (InvocationTargetException failure) {
                throw failure.getCause() == null ? failure : failure.getCause();
            }
        }

        /** True to keep [event] from Facebook. */
        private boolean touch(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    gesture++;
                    View decor = window.peekDecorView();
                    if (!on() || decor == null) {
                        reset();
                        return false;
                    }
                    downX = event.getRawX();
                    downY = event.getRawY();
                    List<View> touched = tabsAt(decor, Math.round(downX), Math.round(downY));
                    if (touched == null && settling && pager != null) {
                        // The finger caught a page in motion. Its current offset isn't a page
                        // boundary, even if Facebook has already selected the destination.
                        pager.removeCallbacks(finish);
                        settling = false;
                        return false;
                    }
                    reset();
                    tabs = touched;
                    content = tabs == null;
                    if (tabs != null) {
                        // The tab open now, which a cancelled slide goes back to.
                        for (int i = 0; i < tabs.size() && from < 0; i++) {
                            if (RoundedTabBar.selectedTab(tabs.get(i), Integer.MAX_VALUE) != null) from = i;
                        }
                        if (from < 0) from = indexAt(tabs, downX);
                        at = from;
                    }
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (sliding) {
                        follow(event.getRawX());
                        return true;
                    }
                    if (pager != null || (!content && tabs == null)) return false;
                    float dx = Math.abs(event.getRawX() - downX);
                    float dy = Math.abs(event.getRawY() - downY);
                    int slop = ViewConfiguration.get(window.getContext()).getScaledTouchSlop();
                    if (dx <= slop || dx <= dy) {
                        if (dy > slop) reset();
                        return false;
                    }
                    if (!on()) {
                        reset();
                        return false;
                    }
                    if (content) {
                        content = false;
                        watchPager();
                        return false;
                    }
                    begin(event);
                    follow(event.getRawX());
                    return true;
                case MotionEvent.ACTION_UP:
                    if (pager != null && (marked != null || pager.getScrollX() != startScroll)) {
                        // Facebook can pick the next tab before its pager lands. Follow the rest
                        // of that motion, with a deadline in case the page goes away instead.
                        settling = true;
                        pager.postDelayed(finish, 750);
                        return false;
                    }
                    if (!sliding) {
                        reset();
                        return false;
                    }
                    if (currentTabs()) follow(event.getRawX());
                    else afterLayout(event.getRawX(), false);
                    reset();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (!sliding) {
                        reset();
                        return false;
                    }
                    // Android took the touch: the tab the slide started from comes back. A second tap
                    // on the tab already open would take Facebook's feed back to the top, so not that.
                    if (at != from) {
                        if (currentTabs()) open(from);
                        else afterLayout(downX, true);
                    }
                    reset();
                    return true;
                default:
                    // A second finger joins a slide, and is ignored, or ends the chance of one.
                    if (sliding) return true;
                    reset();
                    return false;
            }
        }

        /** Only observe Facebook's scroll. A sideways touch can also scroll a photo or a shelf. */
        private void watchPager() {
            View decor = window.peekDecorView();
            if (decor == null) return;
            ViewGroup pages = pagerIn(decor, decor.getWidth() * 3 / 4, decor.getHeight() / 2);
            if (pages == null) return;
            View bar = barIn(decor);
            if (bar == null || !bar.isShown()) return;
            List<View> row = tabsIn(bar);
            if (row == null) return;
            from = row.indexOf(RoundedTabBar.selectedTab(bar, bar.getWidth()));
            if (from < 0) return;
            pager = pages;
            tabs = row;
            startScroll = pages.getScrollX();
            pages.addOnAttachStateChangeListener(this);
            pages.getViewTreeObserver().addOnScrollChangedListener(this);
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            if (view == pager) reset();
        }

        @Override
        public void onScrollChanged() {
            try {
                if (pager == null) return;
                if (!on() || !pager.isAttachedToWindow()) {
                    reset();
                    return;
                }
                int delta = pager.getScrollX() - startScroll;
                if (delta == 0 && marked == null && !settling) return;
                int direction = Integer.signum(delta);
                int stepInRow = scale(pager, true) < 0 ? -direction : direction;
                // Facebook can put space between pages. Measure to the next page's actual
                // position, even when it only joined the pager after the first move.
                int span = Integer.MAX_VALUE;
                for (int i = 0; i < pager.getChildCount(); i++) {
                    View page = pager.getChildAt(i);
                    int step = (page.getLeft() - pager.getPaddingLeft() - startScroll) * direction;
                    if (step >= pager.getWidth() / 2) span = Math.min(span, step);
                }
                if (span == Integer.MAX_VALUE) span = pager.getWidth();
                if (span <= 0) return;
                // A second swipe can cross the page boundary between two draws. Keep the
                // distance already covered on the new page, even after the finger lifts.
                int crossed = Math.abs(delta) / span;
                int anchor = from + stepInRow * crossed;
                if (anchor >= 0 && anchor < tabs.size()) {
                    from = anchor;
                    startScroll += direction * crossed * span;
                    delta %= span;
                }
                int next = from + stepInRow;
                if (delta == 0 || next < 0 || next >= tabs.size() || anchor != from) {
                    unmark();
                    if (settling) reset();
                    return;
                }
                if (!tabs.get(from).isAttachedToWindow() || !tabs.get(next).isAttachedToWindow()) {
                    View bar = barIn(pager.getRootView());
                    List<View> current = bar == null ? null : tabsIn(bar);
                    unmark();
                    if (current == null || current.size() != tabs.size()) return;
                    tabs = current;
                }
                View first = tabs.get(from);
                View last = tabs.get(next);
                float x = first.getLeft() + first.getWidth() / 2f;
                float end = last.getLeft() + last.getWidth() / 2f;
                mark(first, Math.round(x + (end - x) * Math.abs(delta) / span));
            } catch (Throwable failure) {
                reset();
                HookStatus.threw(FAMILY, HOOK, failure);
            }
        }

        /** The touch becomes a slide: Facebook's views get a cancel, so the tab pressed doesn't take a tap. */
        private void begin(MotionEvent event) {
            sliding = true;
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try {
                inner.dispatchTouchEvent(cancel);
            } finally {
                cancel.recycle();
            }
            Logger.printDebug(() -> "Slide along the tab bar: a slide from tab " + from + " of " + tabs.size());
        }

        // Switching sections can replace the entire row before the next move. Keep the original
        // index for cancellation, and try again on the next event if layout isn't ready yet.
        private boolean currentTabs() {
            for (View tab : tabs) {
                if (tab.isAttachedToWindow()) continue;
                View decor = window.peekDecorView();
                if (decor == null) return false;
                List<View> current = tabsAt(decor, Math.round(downX), Math.round(downY));
                if (current == null || current.size() != tabs.size()) return false;
                tabs = current;
                break;
            }
            return true;
        }

        /** Opens the tab under the finger at [x] when it isn't the one opened last. */
        private void follow(float x) {
            if (!currentTabs()) return;
            int index = indexAt(tabs, x);
            highlightAt(tabs.get(index), x);
            if (index == at) return;
            at = index;
            open(index);
        }

        private void highlightAt(View tab, float x) {
            if (!(tab.getParent() instanceof ViewGroup)) return;
            ViewGroup row = (ViewGroup) tab.getParent();
            float scale = scale(row, true);
            int[] origin = new int[2];
            row.getLocationOnScreen(origin);
            if (scale != 0) mark(tab, Math.round((x - origin[0]) / scale));
        }

        private void mark(View tab, int local) {
            ViewGroup row = (ViewGroup) tab.getParent();
            if (row != marked) {
                unmark();
                marked = row;
                RoundedTabBar.Spot spot = new RoundedTabBar.Spot();
                highlights.put(row, spot);
                row.getOverlay().add(spot);
            }
            RoundedTabBar.Spot spot = highlights.get(row);
            int half = Math.max(1, Math.min(tab.getWidth(), row.getWidth()) / 2);
            int center = Math.max(half, Math.min(row.getWidth() - half, local));
            int inset = Math.max(1, tab.getHeight() / 12);
            spot.setBounds(0, 0, row.getWidth(), row.getHeight());
            spot.area.set(center - half + inset, tab.getTop() + inset,
                    center + half - inset, tab.getBottom() - inset);
            spot.invalidateSelf();
            // GlassLook removes the spot and draws its own bubble on the next frame.
            row.invalidate();
        }

        private void unmark() {
            if (marked == null) return;
            RoundedTabBar.Spot spot = highlights.remove(marked);
            if (spot != null) marked.getOverlay().remove(spot);
            marked.invalidate();
            marked = null;
        }

        /** The replacing row may not have any widths yet when the finger lifts. */
        private void afterLayout(float x, boolean cancel) {
            View decor = window.peekDecorView();
            if (decor == null) return;
            int initial = from, last = at, count = tabs.size(), pending = gesture;
            decor.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                private final long deadline = android.os.SystemClock.uptimeMillis() + 250;

                @Override public boolean onPreDraw() {
                    boolean active = gesture == pending && on() && decor.isAttachedToWindow()
                            && android.os.SystemClock.uptimeMillis() <= deadline;
                    List<View> row = active ? tabsAt(decor, Math.round(downX), Math.round(downY)) : null;
                    // A row can be empty for more than one frame. Its own layout triggers the retry.
                    if (active && (row == null || row.size() != count)) return true;
                    decor.getViewTreeObserver().removeOnPreDrawListener(this);
                    if (row == null) return true;
                    int target = cancel ? initial : indexAt(row, x);
                    if (target != last) click(row.get(target), target);
                    return true;
                }
            });
            decor.invalidate();
        }

        /** Clicks [index]'s tab, as a tap on it does, and ticks. */
        private void open(int index) {
            if (tabs == null || index < 0 || index >= tabs.size()) return;
            click(tabs.get(index), index);
        }

        private void click(View tab, int index) {
            if (!tab.isAttachedToWindow()) return;
            tab.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            tab.performClick();
            HookStatus.counted(FAMILY, OPENED);
            Logger.printDebug(() -> "Slide along the tab bar: tab " + index + " opened");
        }

        private void reset() {
            if (pager != null) {
                ViewTreeObserver tree = pager.getViewTreeObserver();
                if (tree.isAlive()) tree.removeOnScrollChangedListener(this);
                pager.removeOnAttachStateChangeListener(this);
                pager.removeCallbacks(finish);
                pager = null;
            }
            content = false;
            settling = false;
            unmark();
            tabs = null;
            sliding = false;
            from = -1;
            at = -1;
        }
    }
}
