/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.media.PinchZoom;
import app.morphe.extension.facebook.navigation.ReelDetailsLift;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A pinch on a reel while Fill the screen with reels is on (#466). Pinch in and the reel under your
 * fingers shows its whole picture again, with bars where it's short. Pinch out and it fills the
 * screen, which also works on a reel Facebook kept whole because filling cuts more than
 * {@link ReelFill#MOST_CUT}. The reel goes back to the switch's way once it's off the screen, so the
 * next one fills as usual.
 *
 * <p>When a reel fills, Facebook sizes its video view bigger than the reel and centers it
 * ({@link ReelFill}). Scaling that view down by how far it hangs over shows all of it, and scaling a
 * whole one up until it reaches every edge fills it. The scale is worked out again each time
 * Facebook lays the view out anew, such as after the comments close, and goes back to 1 once the
 * view is off the screen or moves to another reel.
 *
 * <p>This gets the activity's first look at each touch. Once two fingers on a reel have spread or
 * closed far enough to count, and the pinch changes how the reel shows, Facebook gets a cancel and
 * none of the rest of that gesture. Until then it sees everything. Off, paused, settings that aren't
 * ready, the story viewer (Pinch to zoom has that one) or a failure here, and the touch goes to
 * Facebook as it was. With Pinch to zoom reels on (#707), a pinch on a reel zooms it instead, so
 * this one steps aside. With both zoom and fill off, Pinch to hide reel buttons uses the same
 * gesture for just this page's details (#177), without changing Facebook's Clean mode. With Pinch to
 * zoom reels on and fill off, where a spread zooms, two fingers closed on a reel at its own size
 * hide them, and close again to bring them back ({@link #pinchedTogether}, #721).
 */
public final class ReelFitPinch {
    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Pinch a reel to fit or fill";
    private static final String DETAILS_HOOK = "Pinch to hide reel buttons";

    /** Counted each time a pinch changes how a reel shows. */
    static final String PINCHED = "Reel pinched to fit or fill";

    /** How far the fingers' spread has to close, against where it started, to show the whole reel. */
    public static final float PINCH_IN = 0.8f;

    /** How far it has to open to fill the screen. */
    static final float PINCH_OUT = 1.25f;

    /** A scale closer than this to the one a view has is no change. */
    static final float SAME = 0.01f;

    /** How long the reel takes to settle at its new size, in milliseconds. */
    static final long SETTLE_MS = 180;

    /** The video view two fingers came down on, until the pinch counts or the fingers lift. */
    @Nullable private static WeakReference<View> candidate;
    private static boolean forDetails;
    private static WeakReference<Hidden> hidden = new WeakReference<>(null);
    private static float startSpan;
    /** True from the event Facebook got as a cancel to the end of that gesture. */
    private static boolean taken;
    /** The reel a pinch changed, while it's still on the screen. */
    @Nullable private static Kept kept;

    private ReelFitPinch() {
    }

    /**
     * Injection point, first thing in FbFragmentActivity.dispatchTouchEvent. True keeps {@code event}
     * from Facebook, and the dispatch returns true without handing it on. Never throws.
     */
    public static boolean touch(@Nullable Activity activity, @Nullable MotionEvent event) {
        try {
            if (activity == null || event == null) return false;
            return handle(activity, event);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            candidate = null;
            // A gesture Facebook already had a cancel for stays away from it to its end.
            return taken;
        }
    }

    /** True when Facebook shouldn't get {@code event} at all. */
    static boolean handle(Activity activity, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            taken = false;
            candidate = null;
            Kept last = kept;
            if (last != null) last.check(false);
            Hidden details = hidden.get();
            if (details != null) details.check();
            return false;
        }
        if (taken) {
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) taken = false;
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            candidate = null;
            if (event.getPointerCount() != 2) return false;
            if (!Utils.settingsReady()) return false;
            forDetails = !Settings.FILL_REELS.get();
            if (forDetails && (!Settings.PINCH_HIDE_REEL_DETAILS.get() || BurnInGuard.camera(activity))) return false;
            if (PinchZoom.storyViewer(activity)) return false;
            // Pinch to zoom reels zooms the reel with this pinch instead (#707).
            if (PinchZoom.zoomsReels()) return false;
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, forDetails ? DETAILS_HOOK : HOOK);
            Window window = activity.getWindow();
            if (window == null) return false;
            View root = window.getDecorView();
            float x = (event.getX(0) + event.getX(1)) / 2;
            float y = (event.getY(0) + event.getY(1)) / 2;
            View video = videoUnder(root, x, y, root.getWidth(), root.getHeight());
            float span = span(event);
            if (video == null || span < 1) return false;
            candidate = new WeakReference<>(video);
            startSpan = span;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && candidate != null && event.getPointerCount() >= 2) {
            float spread = span(event) / startSpan;
            boolean inward;
            if (spread <= PINCH_IN) inward = true;
            else if (spread >= PINCH_OUT) inward = false;
            else return false;
            View video = candidate.get();
            candidate = null;
            if (video == null) return false;
            if (forDetails) {
                if (!detailsOn() || !changeDetails(video, inward)) return false;
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, inward ? "Reel details restored" : "Reel details hidden");
            } else {
                if (Math.abs(target(video, inward) - video.getScaleX()) < SAME) return false;
                pinch(video, inward);
                HookStatus.counted(FamilyNames.REEL_DECLUTTER, PINCHED);
                Logger.printDebug(() -> "Reel fit pinch: " + (inward ? "whole picture" : "filling the screen"));
            }
            taken = true;
            event.setAction(MotionEvent.ACTION_CANCEL);
            return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) candidate = null;
        return false;
    }

    /**
     * Pinch to hide reel buttons is on, with Fill the screen with reels off, which takes the pinch.
     * With Pinch to zoom reels on, the gesture is {@link #pinchedTogether}'s.
     */
    private static boolean detailsOn() {
        return Utils.settingsReady() && Settings.PINCH_HIDE_REEL_DETAILS.get() && !Settings.FILL_REELS.get();
    }

    /**
     * From Pinch to zoom as two fingers that only closed on [video] at its own size lift, while Pinch
     * to zoom reels has the reel's pinch (#721: Pinch to hide reel buttons did nothing with it on,
     * since a spread zooms). Hides this reel's buttons and caption, or brings back the ones a pinch
     * hid. True when it changed them. Never throws.
     */
    public static boolean pinchedTogether(@Nullable View video) {
        try {
            if (video == null || !detailsOn()) return false;
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, DETAILS_HOOK);
            Hidden last = hidden.get();
            boolean show = last != null && last.video == video;
            if (!changeDetails(video, show)) return false;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, show ? "Reel details restored" : "Reel details hidden");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, DETAILS_HOOK, failure);
            return false;
        }
    }

    /** A pinch in can only undo a pinch out on this video. */
    private static boolean changeDetails(View video, boolean show) {
        Hidden last = hidden.get();
        if (last != null && last.video == video) {
            if (show) last.restore();
            return show;
        }
        if (last != null) last.restore();
        if (show || !video.isShown()) return false;
        View page = BurnInGuard.settledPage(video);
        if (page == null) return false;
        Hidden now = new Hidden(video, page);
        hidden = new WeakReference<>(now);
        now.check();
        // An empty frame during a redraw is fine once this pinch hid a host.
        if (now.parts.isEmpty()) now.restore();
        return !now.parts.isEmpty();
    }

    /** The viewer's activity left the front. */
    static void restoreDetails() {
        Hidden last = hidden.get();
        if (last != null) last.restore();
    }

    /**
     * Hide only the hosts the tab bar lifts. INVISIBLE keeps their layout and stops a tap reaching
     * an unseen Like button. The video and full-size tap layer keep their own visibility. The
     * video owns the listeners until it leaves this page, including when Litho recycles the row.
     */
    private static final class Hidden implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final View video;
        final View page;
        final ViewTreeObserver tree;
        final List<View> parts = new ArrayList<>();

        Hidden(View video, View page) {
            this.video = video;
            this.page = page;
            tree = video.getViewTreeObserver();
            video.addOnAttachStateChangeListener(this);
            tree.addOnPreDrawListener(this);
        }

        @Override public boolean onPreDraw() {
            check();
            return true;
        }

        void check() {
            if (hidden.get() != this) return;
            try {
                if (!detailsOn() || !video.isShown() || BurnInGuard.settledPage(video) != page) {
                    restore();
                    return;
                }
                ViewGroup branch = ReelDetailsLift.branchOf(page);
                if (branch != null) hideIn(branch);
            } catch (Throwable failure) {
                restore();
                HookStatus.threw(FamilyNames.REEL_DECLUTTER, DETAILS_HOOK, failure);
            }
        }

        private void hideIn(ViewGroup branch) {
            // Never hide the video, even when it's deeper than the lift normally looks.
            View holder = video;
            while (holder.getParent() != branch) {
                if (!(holder.getParent() instanceof View)) return;
                holder = (View) holder.getParent();
            }
            // Litho can replace a host or make it visible again while this reel plays.
            for (int i = 0; i < branch.getChildCount(); i++) {
                View part = branch.getChildAt(i);
                if (part == holder || !ReelDetailsLift.lifts(part, branch)) continue;
                if (!parts.contains(part)) {
                    parts.add(part);
                    part.addOnAttachStateChangeListener(this);
                }
                part.setVisibility(View.INVISIBLE);
            }
        }

        @Override public void onViewAttachedToWindow(View view) { }

        @Override public void onViewDetachedFromWindow(View view) {
            if (view == video) {
                restore();
            } else {
                parts.remove(view);
                putBack(view);
            }
        }

        void restore() {
            if (hidden.get() == this) hidden.clear();
            if (tree.isAlive()) tree.removeOnPreDrawListener(this);
            video.removeOnAttachStateChangeListener(this);
            for (View part : parts) putBack(part);
            parts.clear();
        }

        private void putBack(View part) {
            part.removeOnAttachStateChangeListener(this);
            if (part.getVisibility() == View.INVISIBLE) part.setVisibility(View.VISIBLE);
        }
    }

    /** Shows {@code video} whole ({@code fit}) or filling its reel, and keeps it that way while it's on the screen. */
    static void pinch(View video, boolean fit) {
        Kept last = kept;
        if (last != null && last.view.get() != video) last.back();
        Kept now = kept;
        if (now == null) {
            now = new Kept(video);
            kept = now;
        }
        now.fit = fit;
        now.show(video, true);
    }

    /**
     * The scale that shows {@code video} whole ({@code fit}) or filling its parent, from the sizes
     * Facebook laid them out at. A landscape video in a turned window fills the window, since its
     * player is only as big as the video. Never shrinks to fill or grows to fit, so a reel already
     * that way gets 1.
     */
    static float target(View video, boolean fit) {
        ViewParent parent = video.getParent();
        if (!(parent instanceof View)) return 1f;
        float width = video.getWidth();
        float height = video.getHeight();
        float across = ((View) parent).getWidth();
        float down = ((View) parent).getHeight();
        if (width <= 0 || height <= 0 || across <= 0 || down <= 0) return 1f;
        View root = video.getRootView();
        if (!fit && width > height && root != null && root.getWidth() > root.getHeight()) {
            // A landscape player sized to its video, with bars at the turned screen's sides, fills the screen (LandscapeFill).
            across = Math.max(across, root.getWidth());
            down = Math.max(down, root.getHeight());
        }
        return fit
                ? Math.min(1f, Math.min(across / width, down / height))
                : Math.max(1f, Math.max(across / width, down / height));
    }

    /**
     * The video surface, a SurfaceView or TextureView, that's shown at {@code x}, {@code y} in a
     * reel about the size of a {@code screenWidth} by {@code screenHeight} window, or null. Its
     * parent is the reel, since the view itself hangs over it when it fills. Pinch to zoom reels
     * finds a reel to zoom with it too.
     */
    @Nullable
    public static View videoUnder(View view, float x, float y, int screenWidth, int screenHeight) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View found = videoUnder(group.getChildAt(i), x, y, screenWidth, screenHeight);
                if (found != null) return found;
            }
            return null;
        }
        if (!(view instanceof SurfaceView) && !(view instanceof TextureView)) return null;
        if (!(view.getParent() instanceof View)) return null;
        View reel = (View) view.getParent();
        int width = reel.getWidth();
        int height = reel.getHeight();
        if (!ReelFill.fullScreen(height > width, width, height, screenWidth, screenHeight)) return null;
        Rect shown = new Rect();
        return view.getGlobalVisibleRect(shown) && shown.contains((int) x, (int) y) ? view : null;
    }

    private static float span(MotionEvent event) {
        float across = event.getX(0) - event.getX(1);
        float down = event.getY(0) - event.getY(1);
        return (float) Math.sqrt(across * across + down * down);
    }

    /** Whether a pinch is keeping {@code video} its way. For tests. */
    static boolean keeping(View video) {
        Kept now = kept;
        return now != null && now.view.get() == video;
    }

    static void resetForTests() {
        restoreDetails();
        Kept now = kept;
        if (now != null) now.drop();
        kept = null;
        candidate = null;
        taken = false;
        startSpan = 0;
    }

    /**
     * A pinched reel's view, held weakly, and the parent it had then. Each layout of the view works
     * its scale out again, and a layout or scroll that finds it gone, off the screen or in another
     * parent sets it back to 1 and lets it go.
     */
    private static final class Kept implements View.OnLayoutChangeListener, ViewTreeObserver.OnScrollChangedListener {
        final WeakReference<View> view;
        final WeakReference<ViewParent> parent;
        final WeakReference<ViewTreeObserver> observer;
        boolean fit;

        Kept(View video) {
            view = new WeakReference<>(video);
            parent = new WeakReference<>(video.getParent());
            ViewTreeObserver tree = video.getViewTreeObserver();
            observer = new WeakReference<>(tree);
            video.addOnLayoutChangeListener(this);
            tree.addOnScrollChangedListener(this);
        }

        void show(View video, boolean settle) {
            float scale = target(video, fit);
            video.animate().cancel();
            if (settle) {
                video.animate().scaleX(scale).scaleY(scale).setDuration(SETTLE_MS).start();
            } else {
                video.setScaleX(scale);
                video.setScaleY(scale);
            }
        }

        @Override
        public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                   int oldLeft, int oldTop, int oldRight, int oldBottom) {
            check(true);
        }

        @Override
        public void onScrollChanged() {
            check(false);
        }

        /** After a layout ({@code laidOut}), a scroll or a new touch: still the pinched reel, on the screen? */
        void check(boolean laidOut) {
            try {
                View video = view.get();
                if (video == null) {
                    drop();
                    return;
                }
                if (!video.isAttachedToWindow() || video.getParent() != parent.get() || !onScreen(video)
                        || !Utils.settingsReady() || !Settings.FILL_REELS.get()) {
                    back();
                    return;
                }
                if (laidOut) show(video, false);
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
                back();
            }
        }

        /** Sets the view back to its own size and lets it go. */
        void back() {
            View video = view.get();
            if (video != null) {
                video.animate().cancel();
                video.setScaleX(1f);
                video.setScaleY(1f);
            }
            drop();
        }

        void drop() {
            View video = view.get();
            if (video != null) video.removeOnLayoutChangeListener(this);
            ViewTreeObserver tree = observer.get();
            if (tree != null && tree.isAlive()) tree.removeOnScrollChangedListener(this);
            if (kept == this) kept = null;
        }

        private static boolean onScreen(View video) {
            Rect shown = new Rect();
            return video.getGlobalVisibleRect(shown) && !shown.isEmpty();
        }
    }
}
