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
import android.text.TextUtils;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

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
 * <p>On some phones Facebook's shade ends a little above the bottom of the part it's drawn in (a
 * Xiaomi 13 with the details lifted 265 px, 2026-12-07), so the bottom row read clear and the band
 * by the three dots came back (#642). A clear bottom row is read up past to where the shade fades
 * out from, the strip starts there, and the rows of it still inside the part are painted on the
 * overlay of the sibling drawn under the part, so the name and buttons there aren't dimmed.
 *
 * <p>Those reads ride on the page's frames, and a playing reel is a surface that never redraws the
 * page around it, so once a swipe settled the frames stopped. Litho mounts a reel's shade a moment
 * after the rest of its details (a reel paged in read clear at first in a 588 log, 2026-12-02), so a
 * part last read clear could keep no strip and the hard edge stayed. A read that comes back
 * clear or changed asks the part for one more frame {@link #REREAD_MS} later, for
 * {@link #SETTLE_MS} after the part was first held or last moved on screen.
 *
 * <p>One made by {@link #footerRoom} moves the same parts for the kept reel bar instead ({@link
 * #room}). Facebook gives an ad no bar (#73) and lays its footer out without the room a reel with a
 * bar keeps for it, so with Keep the progress bar on the kept bar and its time drew over the ad's
 * caption and its Ad chip (GEICO, Honda and Ford ads on the S22, time at 918 to 1080 of a 1080-tall
 * scrubber host). Its moves are its own owner's in {@link ViewLift}, on top of the lift above the
 * tab bar, and the strip it uncovers is painted under that one's.
 */
public final class ReelDetailsLift {
    /** Counted each time a reel's details are lifted above the tab bar. */
    static final String LIFTED = "Reel details lifted above the tab bar";

    /** Counted each time a reel's footer is lifted clear of the kept bar. */
    public static final String ROOMED = "reel footer lifted clear of the kept bar";

    /** How far above the kept bar or its time the footer ends. */
    static final float ROOM_GAP_DP = 4f;

    /** How deep under a part the lowest thing it draws is looked for. */
    static final int CONTENT_DEPTH = 12;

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
        /** The rows of the strip still inside the part, painted under it so what it draws there stays bright. */
        final ColorDrawable under = new ColorDrawable(Color.TRANSPARENT);
        /** The sibling drawn under the part whose overlay holds {@link #under}, or null while it's on none. */
        @Nullable View underOwner;
        /** Whether {@link #underOwner} drew nothing of its own before {@link #under} went on it. */
        boolean underWasBare;
        /**
         * When the part's bottom edge was last read, or 0 before it was, its colour then, and how many
         * rows above the part's bottom the shade ends.
         */
        long readAt;
        int edge;
        int gap;
        /** When the part was first held or last moved, and its top in the window then. */
        long settledFrom;
        int seenTop;
    }

    /** Where a part is in the window, reused from part to part. */
    private final int[] spot = new int[2];

    /** What of a part shows on the screen, reused from part to part. */
    private final Rect shown = new Rect();

    /** The owner of these moves in {@link ViewLift}, or null for the lift above the tab bar. */
    @Nullable
    private final Object owner;

    /** The page {@link #room} last logged, so the debug log hears of each one once. */
    @Nullable
    private WeakReference<View> toldPage;

    private static final Object NO_METHOD = new Object();

    /** Each view class's getTextContent, Litho's list of the text a host draws, or {@link #NO_METHOD}. */
    private static final Map<Class<?>, Object> TEXT_CONTENT = new ConcurrentHashMap<>();

    ReelDetailsLift() {
        this(null);
    }

    private ReelDetailsLift(@Nullable Object owner) {
        this.owner = owner;
    }

    /** A lift of its own for {@link #room}, kept apart from the lift above the tab bar. */
    public static ReelDetailsLift footerRoom() {
        return new ReelDetailsLift(new Object());
    }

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

    /**
     * One frame of the room the kept bar needs on [page], the reel the scrubber is on. [top] is
     * the window top of the seek target, including the time on a reel Facebook gave no bar of its
     * own. A zero [most] gives this page its lift back. The page's lowest button or text ends
     * {@link #ROOM_GAP_DP} above [top], by no more than [most] and that gap. A page the scrubber has
     * left keeps its lift while any of it shows, so its footer doesn't drop back mid-swipe, and gets
     * it back once it's gone.
     */
    public void room(@Nullable View page, int top, int most) {
        wanted.clear();
        int lowest = Integer.MIN_VALUE;
        int lift = 0;
        if (page != null && page.isShown() && most > 0) {
            ViewGroup branch = branchOf(page);
            if (branch != null) {
                long quarter = (long) branch.getWidth() * branch.getHeight() / 4;
                for (int k = 0; k < branch.getChildCount(); k++) {
                    View part = branch.getChildAt(k);
                    if (!lifts(part, branch)) continue;
                    wanted.put(part, 0);
                    int bottom = lowestContent(part, quarter, CONTENT_DEPTH);
                    // Where it ends without this lift, so the lift doesn't feed on itself.
                    if (bottom != Integer.MIN_VALUE) lowest = Math.max(lowest, bottom + Math.round(ViewLift.liftBy(part, owner)));
                }
                int gap = Math.round(ROOM_GAP_DP * page.getResources().getDisplayMetrics().density);
                if (lowest != Integer.MIN_VALUE) lift = Math.max(0, Math.min(most + gap, lowest + gap - top));
            }
        }
        if (lift == 0) wanted.clear();
        for (Map.Entry<View, Integer> entry : wanted.entrySet()) entry.setValue(lift);
        if (page != null && most > 0 && (toldPage == null || toldPage.get() != page)) {
            toldPage = new WeakReference<>(page);
            int end = lowest;
            int lifted = lift;
            Logger.printDebug(() -> "Reel bar: footer ending at " + end
                    + " and the kept bar from " + top + ", lifted " + lifted + " px");
        }
        applyRoom(page, true);
    }

    /**
     * On 590 the two columns end together, 40 or 58 px above the time on the S22 (#690).
     * A short reel's last button also covers the first 19 px of the corner speaker. Move the
     * caption within the spare space under its column. When the first button starts at the top
     * of its touch parent, lift the whole corner and put the speaker back independently.
     */
    public void alignColumns(View page, int timeTop) {
        wanted.clear();
        ViewGroup branch = branchOf(page);
        if (branch != null) {
            for (int i = 0; i < branch.getChildCount(); i++) {
                View part = branch.getChildAt(i);
                if (!(part instanceof ViewGroup) || !part.isShown() || part.getWidth() != branch.getWidth()) continue;
                ViewGroup corner = (ViewGroup) part;
                for (int j = 0; j < corner.getChildCount(); j++) {
                    View child = corner.getChildAt(j);
                    if (child instanceof ViewGroup && child.isShown() && child.getWidth() == corner.getWidth()
                            && ((ViewGroup) child).getChildCount() == 2
                            && alignRow(corner, (ViewGroup) child, timeTop)) break;
                }
                if (!wanted.isEmpty()) break;
            }
        }
        applyRoom(page, false);
    }

    private boolean alignRow(ViewGroup corner, ViewGroup row, int timeTop) {
        int half = row.getWidth() / 2;
        int side = row.getChildAt(0).getWidth() < half ? 0 : 1;
        View buttons = row.getChildAt(side);
        View caption = row.getChildAt(1 - side);
        if (!(buttons instanceof ViewGroup) || !(caption instanceof ViewGroup) || !buttons.isShown() || !caption.isShown()
                || buttons.getRotation() != 0 || buttons.getWidth() <= 0 || buttons.getWidth() > half / 2
                || buttons.getHeight() < 3 * buttons.getWidth() || caption.getWidth() <= half
                || buttons.getBottom() != caption.getBottom()
                || buttons.getLeft() != caption.getRight() && buttons.getRight() != caption.getLeft()) return false;

        // CaptionRoom lets the last line hang below its column. Leave room for that too.
        int end = caption.getBottom();
        ViewGroup text = (ViewGroup) caption;
        for (int i = 0; i < text.getChildCount(); i++) {
            View block = text.getChildAt(i);
            if (block.getVisibility() == View.VISIBLE) end = Math.max(end, caption.getTop() + block.getBottom());
        }
        row.getLocationInWindow(spot);
        int bottom = spot[1] + Math.round(ViewLift.liftBy(corner, owner)) + end;
        int gap = Math.round(ROOM_GAP_DP * row.getResources().getDisplayMetrics().density);
        // After a floating window expands, the speaker can disappear and both columns
        // drop while the scrubber rises. Move their common parent so the first button
        // stays inside its touch bounds. The clock can also move back on the next frame.
        int roomAboveTime = timeTop - gap - bottom;
        int lift = Math.max(0, -roomAboveTime);
        for (int i = 0; i < corner.getChildCount(); i++) {
            View speaker = corner.getChildAt(i);
            if (!speaker.isShown() || !speaker.isClickable() || speaker.getWidth() != speaker.getHeight()) continue;
            int mid = speaker.getLeft() + speaker.getWidth() / 2;
            if (mid < buttons.getLeft() || mid >= buttons.getRight()) continue;
            int overlap = row.getTop() + buttons.getBottom() - speaker.getTop();
            if (overlap > 0 && overlap < speaker.getHeight() / 2) {
                int room = Math.min(Math.max(0, buttons.getTop()), overlap);
                if (room > 0) wanted.put(buttons, room);
                int keepSpeaker = overlap - room;
                if (keepSpeaker > 0) {
                    lift = Math.max(lift, keepSpeaker);
                    wanted.put(speaker, -keepSpeaker);
                }
                break;
            }
        }
        // The row moves with the corner. Both the drop and the compensation use its spare room.
        if (lift > 0) wanted.put(corner, lift);
        int withinRow = Math.min(roomAboveTime + lift, row.getHeight() - end);
        if (withinRow > 0) wanted.put(caption, -withinRow);
        return true;
    }

    private void applyRoom(@Nullable View page, boolean countLift) {
        Iterator<Map.Entry<View, int[]>> each = held.entrySet().iterator();
        while (each.hasNext()) {
            Map.Entry<View, int[]> entry = each.next();
            View part = entry.getKey();
            if (part == null || wanted.containsKey(part)) continue;
            if (part.isAttachedToWindow() && !inside(part, page) && part.isShown() && part.getGlobalVisibleRect(shown)) {
                move(part, entry.getValue(), entry.getValue()[0]);
                fill(part, entry.getValue()[0]);
                continue;
            }
            move(part, entry.getValue(), 0);
            unfill(part);
            each.remove();
        }
        boolean fresh = false;
        for (Map.Entry<View, Integer> entry : wanted.entrySet()) {
            int[] applied = held.get(entry.getKey());
            if (applied == null) {
                applied = new int[1];
                held.put(entry.getKey(), applied);
                fresh = true;
            }
            move(entry.getKey(), applied, entry.getValue());
            fill(entry.getKey(), entry.getValue());
        }
        wanted.clear();
        if (fresh && countLift) HookStatus.counted(FamilyNames.PROGRESS_BAR, ROOMED);
    }

    /** Whether [part] is in [page], within the levels {@link #branchOf} goes down. */
    private static boolean inside(View part, @Nullable View page) {
        if (page == null) return false;
        View up = part;
        for (int level = 0; level <= BRANCH_DEPTH + 1 && up != null; level++) {
            if (up == page) return true;
            ViewParent above = up.getParent();
            up = above instanceof View ? (View) above : null;
        }
        return false;
    }

    /**
     * The lowest window bottom of what [view] draws within [depth] levels: every shown view in it
     * smaller than [area] that takes a tap or draws text. MIN_VALUE when there's none.
     */
    private int lowestContent(View view, long area, int depth) {
        if (view.getVisibility() != View.VISIBLE || view.getWidth() <= 0 || view.getHeight() <= 0) return Integer.MIN_VALUE;
        int lowest = Integer.MIN_VALUE;
        if ((long) view.getWidth() * view.getHeight() < area && (view.isClickable() || drawsText(view))) {
            view.getLocationInWindow(spot);
            lowest = spot[1] + view.getHeight();
        }
        if (depth > 0 && view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                lowest = Math.max(lowest, lowestContent(group.getChildAt(i), area, depth - 1));
            }
        }
        return lowest;
    }

    /** Whether [view] draws text of its own: a TextView's, or a Litho host's that lists some. */
    static boolean drawsText(View view) {
        if (view instanceof TextView) return !TextUtils.isEmpty(((TextView) view).getText());
        if (!(view instanceof ViewGroup)) return false;
        Class<?> type = view.getClass();
        Object method = TEXT_CONTENT.get(type);
        if (method == null) {
            try {
                Method found = type.getMethod("getTextContent");
                method = List.class.isAssignableFrom(found.getReturnType()) ? found : NO_METHOD;
            } catch (NoSuchMethodException | SecurityException none) {
                method = NO_METHOD;
            }
            TEXT_CONTENT.put(type, method);
        }
        if (method == NO_METHOD) return false;
        try {
            Object content = ((Method) method).invoke(view);
            return content instanceof List && !((List<?>) content).isEmpty();
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            return false;
        }
    }

    /** Every part back where Facebook has it. */
    public void giveBack() {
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
     * down to where Facebook had it, in the colour of the part's own bottom edge. A {@link
     * #footerRoom} strip starts below the lift above the tab bar's, where that one ends.
     */
    private void fill(View part, int lift) {
        if (lift <= 0) {
            unfill(part);
            return;
        }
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
            int gapBefore = fill.gap;
            fill.readAt = Math.max(1, now);
            int[] read = bottomEdge(part);
            fill.edge = read[0];
            fill.gap = read[1];
            if ((Color.alpha(fill.edge) == 0 || fill.edge != before || fill.gap != gapBefore) && now - fill.settledFrom < SETTLE_MS) {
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
        if (owner == null) {
            putUnder(fill, null);
            return;
        }
        int shown = faded(fill.edge, part.getAlpha());
        if (fill.paint.getColor() != shown) fill.paint.setColor(shown);
        // The strip runs from where the shade ends now down to where Facebook had it end; the rows of
        // it still inside the part go under the part, the rest over the parent.
        int drawnBottom = part.getBottom() + Math.round(part.getTranslationY());
        int top = drawnBottom - fill.gap + Math.max(0, Math.round(ViewLift.liftOf(part)) - lift);
        int split = Math.min(Math.max(top, drawnBottom), top + lift);
        Rect at = fill.paint.getBounds();
        if (at.left != part.getLeft() || at.top != split || at.right != part.getRight() || at.bottom != top + lift) {
            fill.paint.setBounds(part.getLeft(), split, part.getRight(), top + lift);
            owner.invalidate();
        }
        View under = split > top ? drawnUnder(part, owner, part.getLeft(), top, part.getRight(), split) : null;
        putUnder(fill, under);
        if (under == null) return;
        if (fill.under.getColor() != shown) fill.under.setColor(shown);
        int x = under.getLeft() + Math.round(under.getTranslationX());
        int y = under.getTop() + Math.round(under.getTranslationY());
        Rect below = fill.under.getBounds();
        if (below.left != part.getLeft() - x || below.top != top - y || below.right != part.getRight() - x || below.bottom != split - y) {
            fill.under.setBounds(part.getLeft() - x, top - y, part.getRight() - x, split - y);
            under.invalidate();
        }
    }

    /** Moves [fill]'s rows under the part onto [under]'s overlay, or takes them off with null. */
    private static void putUnder(Fill fill, @Nullable View under) {
        if (fill.underOwner == under) return;
        if (fill.underOwner != null) {
            fill.underOwner.getOverlay().remove(fill.under);
            if (fill.underWasBare) fill.underOwner.setWillNotDraw(true);
            fill.underOwner.invalidate();
        }
        // A view that draws nothing of its own skips its overlay when it's drawn in software (a
        // software layer, a screenshot), so it draws while it holds the rows, and stops after.
        fill.underWasBare = under != null && under.willNotDraw();
        if (fill.underWasBare) under.setWillNotDraw(false);
        if (under != null) under.getOverlay().add(fill.under);
        fill.underOwner = under;
        fill.under.setBounds(0, 0, 0, 0);
    }

    /**
     * The sibling of [part] in [parent] drawn before it, the nearest one, that covers [left] to
     * [right] and [top] to [bottom] in [parent]: shown whole, not raised above the part, with no fade
     * of its own. Its overlay draws over it and under [part]. Null when there's none.
     */
    @Nullable
    static View drawnUnder(View part, ViewGroup parent, int left, int top, int right, int bottom) {
        for (int i = parent.indexOfChild(part) - 1; i >= 0; i--) {
            View sibling = parent.getChildAt(i);
            if (sibling.getVisibility() != View.VISIBLE || sibling.getAlpha() < 1f || sibling.getZ() > part.getZ()) continue;
            int x = sibling.getLeft() + Math.round(sibling.getTranslationX());
            int y = sibling.getTop() + Math.round(sibling.getTranslationY());
            if (x <= left && y <= top && x + sibling.getWidth() >= right && y + sibling.getHeight() >= bottom) return sibling;
        }
        return null;
    }

    /** [colour] with its alpha scaled by [alpha], a view's own from 0 to 1. */
    static int faded(int colour, float alpha) {
        int scaled = Math.round(Color.alpha(colour) * Math.max(0f, Math.min(1f, alpha)));
        return (colour & 0x00FFFFFF) | (scaled << 24);
    }

    /** Takes [part]'s fill off. */
    private void unfill(View part) {
        Fill fill = fills.remove(part);
        if (fill == null) return;
        putUnder(fill, null);
        if (fill.owner == null) return;
        fill.owner.getOverlay().remove(fill.paint);
        fill.owner.invalidate();
        fill.owner = null;
    }

    /** How many rows, up from its lowest, a shade must fade over for a clear bottom row to be read past. */
    static final int SHADE_RUN = 16;

    /** How much a shade's alpha may grow from one row to the row above and still count as fading out. */
    static final int SHADE_TOLERANCE = 4;

    /**
     * The colour of the shade [part] draws along its bottom, read a little in from its left side
     * where a caption doesn't reach, and how many rows above the part's bottom the shade ends: the
     * bottom row's own colour, with no gap, when something's drawn there. A clear bottom row is read
     * up past, through the part's lower half, to the lowest row of a run of {@link #SHADE_RUN} rows
     * that only get lighter going up, the way Facebook's shade fades out (#642: on a Xiaomi 13 it
     * ended above the details' bottom). Clear with no gap when there's no shade or the part can't be
     * drawn here.
     */
    static int[] bottomEdge(View part) {
        int width = part.getWidth();
        int height = part.getHeight();
        if (width <= EDGE_IN || height <= 0) return new int[] {Color.TRANSPARENT, 0};
        int rows = Math.max(1, Math.min(height, Math.round(height * 0.5f)));
        Bitmap column = Bitmap.createBitmap(1, rows, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(column);
            canvas.translate(-EDGE_IN, -(height - rows));
            part.draw(canvas);
            int[] colours = new int[rows];
            column.getPixels(colours, 0, 1, 0, 0, 1, rows);
            int bottom = rows - 1;
            if (Color.alpha(colours[bottom]) != 0) return new int[] {colours[bottom], 0};
            for (int end = bottom - 1; end >= SHADE_RUN - 1; end--) {
                if (Color.alpha(colours[end]) != 0 && fadesUp(colours, end)) return new int[] {colours[end], bottom - end};
            }
            return new int[] {Color.TRANSPARENT, 0};
        } catch (RuntimeException undrawable) {
            return new int[] {Color.TRANSPARENT, 0};
        } finally {
            column.recycle();
        }
    }

    /** Whether the {@link #SHADE_RUN} rows of [colours] up from [end] are all drawn on and only get lighter going up. */
    private static boolean fadesUp(int[] colours, int end) {
        for (int row = end - 1; row > end - SHADE_RUN; row--) {
            int alpha = Color.alpha(colours[row]);
            if (alpha == 0 || alpha > Color.alpha(colours[row + 1]) + SHADE_TOLERANCE) return false;
        }
        return true;
    }

    /** How far in from a part's left side its bottom edge is read. */
    static final int EDGE_IN = 2;

    /** The first view down from [row] with more than one child, through single-child hosts only, or null. */
    @Nullable
    public static ViewGroup branchOf(View row) {
        View at = row;
        for (int depth = 0; depth <= BRANCH_DEPTH && at instanceof ViewGroup; depth++) {
            ViewGroup group = (ViewGroup) at;
            if (group.getChildCount() > 1) return group;
            if (group.getChildCount() == 0) return null;
            at = group.getChildAt(0);
        }
        return null;
    }

    /**
     * Whether [part], a child of [branch], is details to lift: shown, with a small button and no video
     * under it. A paused reel's play and skip buttons sit in the same host as the layer that takes the
     * taps on the whole reel, so that host is never details (#776).
     */
    public static boolean lifts(View part, ViewGroup branch) {
        if (part.getVisibility() != View.VISIBLE || part.getHeight() <= 0) return false;
        long row = (long) branch.getWidth() * branch.getHeight();
        return holdsButton(part, row / 4, BUTTON_DEPTH) && !holdsVideo(part, VIDEO_DEPTH)
                && !holdsTapLayer(part, row / 4 * 3, VIDEO_DEPTH);
    }

    /** Whether [view] is or holds, within [depth] levels, a shown clickable view of at least [area]. */
    private static boolean holdsTapLayer(View view, long area, int depth) {
        if (view.getVisibility() != View.VISIBLE) return false;
        if (view.isClickable() && (long) view.getWidth() * view.getHeight() >= area) return true;
        if (depth <= 0 || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (holdsTapLayer(group.getChildAt(i), area, depth - 1)) return true;
        }
        return false;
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
    private void move(View part, int[] applied, int lift) {
        if (owner == null) {
            ViewLift.move(part, lift);
        } else {
            ViewLift.shift(part, owner, 0f, -lift);
        }
        applied[0] = lift;
    }
}
