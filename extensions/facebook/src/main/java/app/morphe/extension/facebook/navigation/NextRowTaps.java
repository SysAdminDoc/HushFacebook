/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.Setting;

/**
 * Keeps a touch on the strip of the next reel under the one on screen from reaching that reel (#795).
 *
 * <p>A reel list's rows don't always fill it. The full-screen viewer a reel or a video from Home
 * opens takes a band off every row for its comment bar, and the next row's top sits in that band
 * (#585); a Reels row that comes out short of its list leaves the same kind of strip. Where nothing
 * Facebook draws over the list takes a touch there, the list hands it to the next row, and that
 * row's tap starts its reel: the reel on screen pauses for it, and the next one plays out of sight
 * with its sound.
 *
 * <p>The patch asks {@link #takesTouch} first thing in AndroidX RecyclerView's
 * onInterceptTouchEvent. A press that lands on a Reels list at rest, below the row resting at its
 * top and on another row, is taken by the list itself, as a press on its empty space would be: a
 * swipe from there still moves the list, and a tap or a long press does nothing. A press on a
 * button narrower than the list inside that row (an UP NEXT pill) is left to it, and so is every
 * press on any other list, a list mid-swipe, while Hushfacebook is paused or before the settings
 * are ready. A view Facebook draws over the list, such as its comment bar, gets its touches before
 * the list is asked.
 */
public final class NextRowTaps {
    /** Counted each time a press on the next reel's strip is kept from that reel. */
    static final String KEPT = "Press on the next reel's strip kept from it";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    private NextRowTaps() {
    }

    /**
     * The hook first thing in RecyclerView's onInterceptTouchEvent, handed the list and the touch in
     * the list's own coordinates. True means the list takes the gesture, so its rows never see it.
     * Never throws.
     */
    public static boolean takesTouch(@Nullable ViewGroup list, @Nullable MotionEvent event) {
        try {
            if (list == null || event == null || event.getActionMasked() != MotionEvent.ACTION_DOWN) return false;
            if (!reelList(list)) return false;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || Setting.isPaused()) return false;
            float x = event.getX();
            float y = event.getY();
            View resting = restingRow(list);
            if (resting == null) return false;
            int end = resting.getTop() + Math.round(resting.getTranslationY()) + resting.getHeight();
            if (y < end) return false;
            View next = rowAt(list, resting, x, y);
            // The next reel is a page of its own; a short row under a tall one is something else.
            if (next == null || next.getHeight() * 2 < resting.getHeight()) return false;
            if (buttonAt(next, list.getWidth(), x - left(next), y - top(next))) {
                Logger.printDebug(() -> "Next reel strip: a press on a button in the next reel's strip went to the button");
                return false;
            }
            HookStatus.bound(FAMILY, "next reel strip");
            HookStatus.counted(FAMILY, KEPT);
            Logger.printDebug(() -> "Next reel strip: a press at " + Math.round(y) + " below the reel ending at " + end
                    + " in a list of " + list.getHeight() + " stays with the list, not the next reel");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "next reel strip", failure);
            return false;
        }
    }

    /**
     * Whether [list] is a Reels list: the Reels list's id, or a list at least half as tall as the
     * full-screen viewer's own window. A list in a sheet over the viewer, its comments, has a window
     * of its own and is left alone.
     */
    private static boolean reelList(ViewGroup list) {
        if (TabBarScrollAway.isReelsList(list)) return true;
        Activity screen = activityOf(list.getContext());
        if (screen == null || !CommentSheetOptions.SHORTS_SCREENS.contains(screen.getClass().getName())) return false;
        View root = list.getRootView();
        return root != null && screen.getWindow() != null && root == screen.getWindow().peekDecorView()
                && list.getHeight() * 2 >= root.getHeight();
    }

    /**
     * The row resting at [list]'s top, as wide as the list and at least half as tall as the room
     * inside its padding, or null while the list moves or shows something else.
     */
    @Nullable
    private static View restingRow(ViewGroup list) {
        int top = list.getPaddingTop();
        int inner = list.getHeight() - top - list.getPaddingBottom();
        if (inner <= 0) return null;
        for (int i = 0; i < list.getChildCount(); i++) {
            View child = list.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() < list.getWidth()) continue;
            // A 1 px header can come before the first video opened from a post (#758).
            if (Math.abs(top(child) - top) <= 1 && child.getHeight() * 2 >= inner) return child;
        }
        return null;
    }

    /** The shown row of [list] other than [resting] under [x], [y], or null. */
    @Nullable
    private static View rowAt(ViewGroup list, View resting, float x, float y) {
        for (int i = list.getChildCount() - 1; i >= 0; i--) {
            View child = list.getChildAt(i);
            if (child == resting || child.getVisibility() != View.VISIBLE) continue;
            if (x >= left(child) && x < left(child) + child.getWidth() && y >= top(child) && y < top(child) + child.getHeight()) {
                return child;
            }
        }
        return null;
    }

    /** Whether [x], [y] in [view] lands on a shown view inside it that takes presses and is narrower than [width]. */
    private static boolean buttonAt(View view, int width, float x, float y) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() <= 0f) return false;
        if (x < 0 || x >= view.getWidth() || y < 0 || y >= view.getHeight()) return false;
        if ((view.isClickable() || view.isLongClickable()) && view.getWidth() < width) return true;
        if (!(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = group.getChildCount() - 1; i >= 0; i--) {
            View child = group.getChildAt(i);
            if (buttonAt(child, width, x - left(child) + group.getScrollX(), y - top(child) + group.getScrollY())) return true;
        }
        return false;
    }

    private static float left(View view) {
        return view.getLeft() + view.getTranslationX();
    }

    private static int top(View view) {
        return view.getTop() + Math.round(view.getTranslationY());
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }
}
