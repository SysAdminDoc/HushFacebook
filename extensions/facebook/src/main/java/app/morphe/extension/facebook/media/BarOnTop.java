/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Keeps a video's kept seek bar above a later sibling that lies over it, so a press anywhere on the
 * bar's line seeks (#505, #631).
 *
 * <p>In the viewer a feed reel post opens, Facebook draws its "Add a comment" button after the
 * branch holding the seek bar, under the same parent, and the button's box covers the bar's lower
 * half. A view drawn later gets a touch first, so a drag that started on the lower half of the line
 * opened the comment sheet with the keyboard up instead of seeking (emulator 2026-12-02). From the
 * bar up, the first parent with a later child that's shown, takes taps and covers part of the bar gets
 * the bar's branch lifted just above that child. A parent hands a touch to its children by height
 * first, so the bar takes the touches on its own box, and below the bar the button still takes its
 * own. A later child over the whole bar, such as a sheet's scrim, is left on top.
 */
final class BarOnTop {
    /** How many parents up from the bar a covering sibling is looked for. */
    static final int LEVELS = 8;

    /** How long one bar's check stands before it's looked at again, in ms. */
    static final long RECHECK_MS = 500;

    /** Counted each time a bar's branch goes above a sibling that covered it. */
    static final String LIFTED = "Seek bar lifted over a button on it";

    private static final String HOOK = "seek bar over a button";

    private static final Map<View, Long> checkedAt = new WeakHashMap<>();

    private BarOnTop() {
    }

    /** Looks at [bar] again once {@link #RECHECK_MS} has passed since its last look. */
    static void check(@Nullable View bar) {
        if (bar == null || !bar.isAttachedToWindow()) return;
        long now = SystemClock.uptimeMillis();
        synchronized (checkedAt) {
            Long last = checkedAt.get(bar);
            if (last != null && now - last < RECHECK_MS) return;
            checkedAt.put(bar, now);
        }
        try {
            View lifted = lift(bar);
            if (lifted != null) {
                Logger.printDebug(() -> "Seek bar: lifted over a button lying on it, "
                        + lifted.getClass().getSimpleName() + " at z " + lifted.getZ());
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.PROGRESS_BAR, HOOK, failure);
        }
    }

    /**
     * Lifts the branch holding [bar] above the first later sibling, from the bar up, that's shown,
     * takes taps and covers part of the bar. Answers the branch lifted, or null when nothing covers
     * it. A sibling over the whole bar, such as a sheet's scrim, stays on top.
     */
    @Nullable
    static View lift(View bar) {
        if (bar.getWidth() <= 0 || bar.getHeight() <= 0) return null;
        View child = bar;
        ViewParent parent = bar.getParent();
        for (int level = 0; level < LEVELS && parent instanceof ViewGroup; level++) {
            ViewGroup group = (ViewGroup) parent;
            int at = group.indexOfChild(child);
            Rect own = boxIn(group, bar);
            float top = Float.NEGATIVE_INFINITY;
            for (int i = at + 1; i < group.getChildCount(); i++) {
                View later = group.getChildAt(i);
                if (later.getVisibility() != View.VISIBLE || !later.isClickable()) continue;
                Rect box = boxIn(group, later);
                if (!Rect.intersects(own, box) || box.contains(own)) continue;
                top = Math.max(top, later.getZ());
            }
            if (top != Float.NEGATIVE_INFINITY) {
                if (child.getZ() <= top) {
                    child.setTranslationZ(child.getTranslationZ() + (top - child.getZ()) + 1f);
                    HookStatus.counted(FamilyNames.PROGRESS_BAR, LIFTED);
                }
                return child;
            }
            child = group;
            parent = group.getParent();
        }
        return null;
    }

    /** [view]'s box in [group]'s own coordinates, [view] being one of its descendants. */
    private static Rect boxIn(ViewGroup group, View view) {
        Rect box = new Rect(0, 0, view.getWidth(), view.getHeight());
        group.offsetDescendantRectToMyCoords(view, box);
        return box;
    }

    static void forget() {
        synchronized (checkedAt) {
            checkedAt.clear();
        }
    }
}
