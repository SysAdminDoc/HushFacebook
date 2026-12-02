/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Each reel's video runs under the tab bar and the gesture bar while its name, caption and buttons
 * stay above the bar (#466). See-through bars and Rounded tab bar run the Reels page down under the
 * tab bar, and a reel's row fills that whole page ({@link TabBarScrollAway#reelRow}), so its video
 * shows through the bar down to the screen's bottom edge. Seen on the S22 with 588 (2026-11-19), a
 * row is a LithoView whose first host with more than one child holds the video beside the rest:
 *
 * <pre>
 *   LithoView 0,0-1080,2241                 the reel's row
 *     ComponentHost 0,0-1080,2241
 *       ComponentHost 0,0-1080,2241         the first one with more than one child
 *         ComponentHost 0,0-1080,2241       tap layers, the whole row
 *         ComponentHost 0,-142-1080,2241    the details: name, caption, buttons down the side
 *         X.05kO 0,0-1080,2241              the video's holder
 *           SurfaceView 0,0-1149,2241
 * </pre>
 *
 * <p>Each frame, every child there with a button smaller than a quarter of the row, and no video
 * under it, moves up by as much as the row's bottom is under the top of the tab bar's rows on
 * screen once the row is paged in at the list's top, wherever it is now, so a reel's details travel
 * with it through a swipe. That holds for a row taller than the list too, so the details sit above
 * the bar before the page runs under it, and with no bar along the bottom a row that runs past the
 * list's bottom has its details lifted to it (#646). A row shorter than the list, one Facebook's
 * height was left on, ends above the bar and isn't moved. The tap layers, the video and its cover stay where Facebook has
 * them. The details ride with the bar as it slides away and back, and a part no longer found goes
 * back where Facebook had it.
 *
 * <p>Facebook draws the shade that darkens a reel's bottom behind its caption as part of the same
 * host, so the lift carried the shade up too: its darkest edge sat across the reel above the bar,
 * and the strip under it, down through the bar, showed the video undimmed (#642). The strip the lift
 * uncovers is painted with the colour of the part's own bottom edge, read as it's first lifted and
 * every {@link #REREAD_MS} after, so the shade runs on down to where Facebook had it and follows it
 * as it fades in or changes. The strip takes the part's own alpha too, since Facebook fades the
 * details while a reel is seeked. A part whose bottom edge is clear gets nothing.
 *
 * <p>Those reads ride on the page's frames, and a playing reel is a surface that never redraws the
 * page around it, so once a swipe settled the frames stopped. Litho mounts a reel's shade a moment
 * after the rest of its details (a reel paged in read clear at first in a 588 log, 2026-12-02), so a
 * part last read clear could keep no strip and the hard edge stayed. A read that comes back
 * clear or changed asks the part for one more frame {@link #REREAD_MS} later, for
 * {@link #SETTLE_MS} after the part was first held or last moved on screen.
 */
final class ReelDetailsLift {
    /** Counted each time a reel's details are lifted above the tab bar. */
    static final String LIFTED = "Reel details lifted above the tab bar";

    /** How many single-child levels down a row its first branch may be. Two on 588. */
    static final int BRANCH_DEPTH = 6;

    /** How deep under a part a button is looked for. Six levels on 588. */
    static final int BUTTON_DEPTH = 8;

    /** How deep under a part a video surface is looked for. Two levels on 588. */
    static final int VIDEO_DEPTH = 4;

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    /** Each part held, by the part: how far this has moved it up. */
    final Map<View, int[]> held = new WeakHashMap<>();

    /** The parts this frame lifts and by how much, reused from frame to frame. */
    private final Map<View, Integer> wanted = new IdentityHashMap<>();

    /** Each held part's fill of the strip its lift uncovers, by the part. */
    final Map<View, Fill> fills = new WeakHashMap<>();

    /**
     * How long a held part's bottom edge colour is used before it's read again, in ms: Litho can
     * mount the shade a frame after the rest, and fades it in.
     */
    static final long REREAD_MS = 500;

    /**
     * How long after a part is first held, or last moves on screen, a clear or changed read of its
     * bottom edge asks for another frame to read it again, in ms.
     */
    static final long SETTLE_MS = 3000;

    /**
     * The strip under one lifted part, painted in the colour of the part's bottom edge on the
     * overlay of the view holding it, so it moves with the reel through a swipe.
     */
    static final class Fill {
        final ColorDrawable paint = new ColorDrawable(Color.TRANSPARENT);
        /** The view whose overlay holds {@link #paint}, or null while it's on none. */
        @Nullable ViewGroup owner;
        /** When the part's bottom edge was last read, or 0 before it was, and its colour then. */
        long readAt;
        int edge;
        /** When the part was first held or last moved, and its top in the window then. */
        long settledFrom;
        int seenTop;
    }

    /** Where a part is in the window, reused from part to part. */
    private final int[] spot = new int[2];

    /**
     * One frame: the details of each reel in [list], the Reels list, moved up by as much as their
     * row's bottom is under [cover], the top of the tab bar's rows on screen, or under the list's own
     * bottom, whichever is higher, once the row is paged in. [cover] is {@link Integer#MAX_VALUE}
     * with no rows there. A null list or one not shown gives every part back.
     *
     * <p>With Hide the tab bar on the Reels tab on, the Reels page keeps the gesture bar's room, so
     * the list stops above the screen's bottom while a row can run on to it, and Facebook pins the
     * reel's time and seek bar to the list's bottom but lays the caption out from the row's. With no
     * tab bar there was nothing to lift to, and the time drew over the caption's last line (#646,
     * emulator, 1080 by 2400: list to 2337, row to 2401, caption to 2251 over the time from 2209).
     */
    void place(@Nullable View list, int cover) {
        wanted.clear();
        boolean toListBottom = false;
        if (list instanceof ViewGroup && list.isShown()) {
            ViewGroup rows = (ViewGroup) list;
            int listTop = TranslucentBars.laidOutTop(list);
            int top = listTop + list.getPaddingTop();
            int bottom = list.getHeight() > 0 ? listTop + list.getHeight() - list.getPaddingBottom() : Integer.MAX_VALUE;
            int edge = Math.min(cover, bottom);
            toListBottom = bottom < cover;
            for (int i = 0; edge != Integer.MAX_VALUE && i < rows.getChildCount(); i++) {
                View row = rows.getChildAt(i);
                if (row.getVisibility() != View.VISIBLE || row.getHeight() <= 0) continue;
                // The row's own bottom, not the list's: a row taller than its list, as one made
                // ahead is before the page runs under the bar, or in a page Facebook keeps putting
                // its gap back on, was lifted only to the list's bottom, so its details stayed cut
                // off behind the bar (#503).
                int lift = Math.max(0, top + row.getHeight() - edge);
                if (lift == 0) continue;
                ViewGroup branch = branchOf(row);
                if (branch == null) continue;
                for (int k = 0; k < branch.getChildCount(); k++) {
                    View part = branch.getChildAt(k);
                    if (lifts(part, branch)) wanted.put(part, lift);
                }
            }
        }
        Iterator<Map.Entry<View, int[]>> each = held.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<View, int[]> entry = each.next();
            View part = entry.getKey();
            if (part == null) continue;
            if (!wanted.containsKey(part) || !part.isAttachedToWindow()) {
                move(part, entry.getValue(), 0);
                unfill(part);
                each.remove();
            }
        }
        int fresh = 0;
        for (Map.Entry<View, Integer> entry : wanted.entrySet()) {
            int[] applied = held.get(entry.getKey());
            if (applied == null) {
                applied = new int[1];
                held.put(entry.getKey(), applied);
                HookStatus.counted(FAMILY, LIFTED);
                fresh = Math.max(fresh, entry.getValue());
            }
            move(entry.getKey(), applied, entry.getValue());
            fill(entry.getKey(), entry.getValue());
        }
        wanted.clear();
        if (fresh > 0) {
            int lifted = fresh;
            String to = toListBottom ? "to the Reels list's bottom" : "above the tab bar";
            Logger.printDebug(() -> "Top bars: a reel's details lifted " + lifted + " px " + to);
        }
    }

    /** Every part back where Facebook has it. */
    void giveBack() {
        if (held.isEmpty()) return;
        for (Map.Entry<View, int[]> entry : held.entrySet()) {
            if (entry.getKey() == null) continue;
            move(entry.getKey(), entry.getValue(), 0);
            unfill(entry.getKey());
        }
        held.clear();
    }

    /**
     * Paints the strip [part]'s lift of [lift] uncovers, from the part's bottom as it's drawn now
     * down to where Facebook had it, in the colour of the part's own bottom edge.
     */
    private void fill(View part, int lift) {
        Fill fill = fills.get(part);
        if (fill == null) {
            fill = new Fill();
            fills.put(part, fill);
        }
        long now = SystemClock.uptimeMillis();
        part.getLocationInWindow(spot);
        if (fill.settledFrom == 0 || spot[1] != fill.seenTop) {
            fill.settledFrom = Math.max(1, now);
            fill.seenTop = spot[1];
        }
        if (fill.readAt == 0 || now - fill.readAt >= REREAD_MS) {
            int before = fill.edge;
            fill.readAt = Math.max(1, now);
            fill.edge = bottomColour(part);
            if ((Color.alpha(fill.edge) == 0 || fill.edge != before) && now - fill.settledFrom < SETTLE_MS) {
                part.postInvalidateDelayed(REREAD_MS);
            }
        }
        ViewParent parent = part.getParent();
        ViewGroup owner = parent instanceof ViewGroup && Color.alpha(fill.edge) != 0 ? (ViewGroup) parent : null;
        if (fill.owner != owner) {
            if (fill.owner != null) fill.owner.getOverlay().remove(fill.paint);
            if (owner != null) owner.getOverlay().add(fill.paint);
            fill.owner = owner;
        }
        if (owner == null) return;
        int shown = faded(fill.edge, part.getAlpha());
        if (fill.paint.getColor() != shown) fill.paint.setColor(shown);
        int top = part.getBottom() + Math.round(part.getTranslationY());
        Rect at = fill.paint.getBounds();
        if (at.left != part.getLeft() || at.top != top || at.right != part.getRight() || at.bottom != top + lift) {
            fill.paint.setBounds(part.getLeft(), top, part.getRight(), top + lift);
            owner.invalidate();
        }
    }

    /** [colour] with its alpha scaled by [alpha], a view's own from 0 to 1. */
    static int faded(int colour, float alpha) {
        int scaled = Math.round(Color.alpha(colour) * Math.max(0f, Math.min(1f, alpha)));
        return (colour & 0x00FFFFFF) | (scaled << 24);
    }

    /** Takes [part]'s fill off. */
    private void unfill(View part) {
        Fill fill = fills.remove(part);
        if (fill == null || fill.owner == null) return;
        fill.owner.getOverlay().remove(fill.paint);
        fill.owner.invalidate();
        fill.owner = null;
    }

    /**
     * The colour [part] draws along its bottom edge, a little in from its left side where a caption
     * doesn't reach: the bottom of Facebook's shade, with its alpha, or clear when nothing's drawn
     * there or the part can't be drawn here.
     */
    static int bottomColour(View part) {
        int width = part.getWidth();
        int height = part.getHeight();
        if (width <= EDGE_IN || height <= 0) return Color.TRANSPARENT;
        Bitmap one = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(one);
            canvas.translate(-EDGE_IN, -(height - 1));
            part.draw(canvas);
            return one.getPixel(0, 0);
        } catch (RuntimeException undrawable) {
            return Color.TRANSPARENT;
        } finally {
            one.recycle();
        }
    }

    /** How far in from a part's left side its bottom edge is read. */
    static final int EDGE_IN = 2;

    /** The first view down from [row] with more than one child, through single-child hosts only, or null. */
    @Nullable
    static ViewGroup branchOf(View row) {
        View at = row;
        for (int depth = 0; depth <= BRANCH_DEPTH && at instanceof ViewGroup; depth++) {
            ViewGroup group = (ViewGroup) at;
            if (group.getChildCount() > 1) return group;
            if (group.getChildCount() == 0) return null;
            at = group.getChildAt(0);
        }
        return null;
    }

    /** Whether [part], a child of [branch], is details to lift: shown, with a small button and no video under it. */
    static boolean lifts(View part, ViewGroup branch) {
        if (part.getVisibility() != View.VISIBLE || part.getHeight() <= 0) return false;
        long quarter = (long) branch.getWidth() * branch.getHeight() / 4;
        return holdsButton(part, quarter, BUTTON_DEPTH) && !holdsVideo(part, VIDEO_DEPTH);
    }

    /** Whether [view] is or holds, within [depth] levels, a shown clickable view smaller than [area]. */
    static boolean holdsButton(View view, long area, int depth) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view.isClickable() && (long) view.getWidth() * view.getHeight() < area && view.getWidth() > 0) return true;
        if (depth <= 0 || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (holdsButton(group.getChildAt(i), area, depth - 1)) return true;
        }
        return false;
    }

    /** Whether [view] is or holds, within [depth] levels, a video surface. */
    static boolean holdsVideo(View view, int depth) {
        if (view instanceof SurfaceView || view instanceof TextureView) return true;
        if (depth <= 0 || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (holdsVideo(group.getChildAt(i), depth - 1)) return true;
        }
        return false;
    }

    /** Moves [part] up by [lift] in all, on top of whatever Facebook's own move is. */
    private static void move(View part, int[] applied, int lift) {
        ViewLift.move(part, lift);
        applied[0] = lift;
    }
}
