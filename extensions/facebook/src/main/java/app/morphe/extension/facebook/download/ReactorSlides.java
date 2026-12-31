/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * The people before and after the one whose picture is open big ({@link ReactorPictures}, #796), in
 * the order of the reaction list they're in. The list only has views for the people on screen, so a
 * step scrolls it under the open picture far enough for the next row to be there, which is also
 * what makes Facebook load more of a long list, and reads the picture from the same spot in that
 * row. A row with no picture there, a heading or a loading line, is stepped over. The person shown is
 * always on screen in the list, so closing the picture leaves the list at them. Main thread.
 */
final class ReactorSlides {
    /** What a step finds: maybe {@link #waiting} a few times, then one of the others once. */
    interface Found {
        /** The list or the row is still loading. */
        void waiting();

        /** On to the next person: their picture, or null where it never came. */
        void person(@Nullable ReactorPictures.Picture picture);

        /** Nobody further that way, for now. */
        void nobody();
    }

    private static final String LIST = "androidx.recyclerview.widget.RecyclerView";

    /** How often the list is looked at again, and how long it gets: a row to load its picture, or to draw one at all, and more rows to come. */
    static final long AGAIN_MS = 150;
    static final long PICTURE_WAIT_MS = 5_000;
    static final long DRAW_WAIT_MS = 450;
    static final long ROW_WAIT_MS = 4_000;

    /** How many rows in a row without a picture one step goes over. */
    private static final int MOST_SKIPPED = 6;

    private final Handler main = new Handler(Looper.getMainLooper());
    /** The reaction list's own view, and the scrolling list in it. */
    private final View list;
    private final ViewGroup rows;
    /** The row of the person shown, how far down the list it was, and where in a row the picture is. */
    private View row;
    private int rowTop;
    private final int inRowX;
    private final int inRowY;
    /** When the step under way stops waiting for more rows. */
    private long rowsUntil;

    private ReactorSlides(View list, ViewGroup rows, View row, int inRowX, int inRowY) {
        this.list = list;
        this.rows = rows;
        this.row = row;
        rowTop = row.getTop();
        this.inRowX = inRowX;
        this.inRowY = inRowY;
    }

    /** The people around the picture at the screen point ([x], [y]) in [list], or null when its rows aren't found. */
    @Nullable
    static ReactorSlides around(View list, int x, int y) {
        List<View> at = new ArrayList<>();
        ReactorPictures.collectAt(list, x, y, at);
        for (int i = at.size() - 1; i > 0; i--) {
            View row = at.get(i);
            if (row.getParent() != at.get(i - 1) || !isList(at.get(i - 1))) continue;
            int[] corner = new int[2];
            row.getLocationOnScreen(corner);
            return new ReactorSlides(list, (ViewGroup) at.get(i - 1), row, x - corner[0], y - corner[1]);
        }
        return null;
    }

    private static boolean isList(View view) {
        if (!(view instanceof ViewGroup)) return false;
        for (Class<?> type = view.getClass(); type != null && type != View.class; type = type.getSuperclass()) {
            if (LIST.equals(type.getName())) return true;
        }
        return false;
    }

    /** Whether the list goes on past the person shown, [down] it or up. */
    boolean more(boolean down) {
        return here() && (beside(row, down) != null || rows.canScrollVertically(down ? 1 : -1));
    }

    /** On to the next person [down] the list or up it. One still under way gives way to this one. */
    void step(boolean down, Found found) {
        stop();
        rowsUntil = SystemClock.uptimeMillis() + ROW_WAIT_MS;
        fromHere(down, found);
    }

    private void fromHere(boolean down, Found found) {
        if (here()) seek(row, down, 0, found);
        else found.nobody();
    }

    void stop() {
        main.removeCallbacksAndMessages(null);
    }

    /** Whether the list still has the row of the person shown: the same view, or the one it was drawn again into. */
    private boolean here() {
        if (row.getParent() == rows) {
            rowTop = row.getTop();
            return true;
        }
        for (int i = 0; i < rows.getChildCount(); i++) {
            if (rows.getChildAt(i).getTop() != rowTop) continue;
            row = rows.getChildAt(i);
            return true;
        }
        return false;
    }

    /** The row right after [from], or right before it with [down] false, among those the list has views for. */
    @Nullable
    private View beside(View from, boolean down) {
        View nearest = null;
        for (int i = 0; i < rows.getChildCount(); i++) {
            View each = rows.getChildAt(i);
            if (each.getVisibility() != View.VISIBLE || each.getHeight() <= 0) continue;
            int past = down ? each.getTop() - from.getTop() : from.getTop() - each.getTop();
            if (past <= 0) continue;
            if (nearest == null || (down ? each.getTop() < nearest.getTop() : each.getTop() > nearest.getTop())) nearest = each;
        }
        return nearest;
    }

    private void seek(View from, boolean down, int skipped, Found found) {
        try {
            if (from.getParent() != rows || !list.isAttachedToWindow()) {
                found.nobody();
                return;
            }
            // Rows without a picture took the last person's own off screen: go on from here instead.
            if (row.getParent() != rows) row = from;
            View next = beside(from, down);
            if (next == null && rows.canScrollVertically(down ? 1 : -1)) {
                // As far as brings one more row in while this one, which says where the list is, stays.
                int room = down ? from.getTop() - rows.getPaddingTop()
                        : rows.getHeight() - rows.getPaddingBottom() - from.getBottom();
                int by = Math.min(room, from.getHeight());
                if (by > 0) rows.scrollBy(0, down ? by : -by);
                next = beside(from, down);
            }
            if (next != null) {
                bringIn(next);
                if (row.getParent() == rows) rowTop = row.getTop();
                read(next, down, skipped, 0, found);
            } else if (down && SystemClock.uptimeMillis() < rowsUntil) {
                // The end of what's loaded, and more may be on its way, in place of a loading line stepped over here.
                found.waiting();
                main.postDelayed(() -> fromHere(true, found), AGAIN_MS);
            } else {
                found.nobody();
            }
        } catch (RuntimeException failure) {
            Logger.printException(() -> "Reaction list pictures: could not step through the list", failure);
            found.nobody();
        }
    }

    /** Scrolls the list just enough to have the whole of [next] on screen. */
    private void bringIn(View next) {
        int top = rows.getPaddingTop();
        int bottom = rows.getHeight() - rows.getPaddingBottom();
        if (next.getBottom() > bottom) rows.scrollBy(0, Math.min(next.getBottom() - bottom, next.getTop() - top));
        else if (next.getTop() < top) rows.scrollBy(0, next.getTop() - top);
    }

    private void read(View next, boolean down, int skipped, long waited, Found found) {
        if (next.getParent() != rows) {
            // Drawn again into another row, as a loading line is once its people are there.
            if (SystemClock.uptimeMillis() < rowsUntil) fromHere(down, found);
            else found.nobody();
            return;
        }
        int[] corner = new int[2];
        next.getLocationOnScreen(corner);
        ReactorPictures.Picture picture = ReactorPictures.lookAt(list, corner[0] + inRowX, corner[1] + inRowY);
        if (picture != null) {
            row = next;
            rowTop = next.getTop();
        }
        if (picture != null && !picture.empty()) {
            found.person(picture);
        } else if (waited < (picture != null ? PICTURE_WAIT_MS : DRAW_WAIT_MS)) {
            found.waiting();
            main.postDelayed(() -> read(next, down, skipped, waited + AGAIN_MS, found), AGAIN_MS);
        } else if (picture != null) {
            found.person(null);
        } else if (skipped < MOST_SKIPPED) {
            seek(next, down, skipped + 1, found);
        } else {
            found.nobody();
        }
    }
}
