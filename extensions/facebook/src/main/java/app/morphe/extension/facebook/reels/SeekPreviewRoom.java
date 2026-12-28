/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.AbsSeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.media.ProgressBar;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Keeps Facebook's seek preview off a reel's kept name and caption (found during #120). With Keep
 * the name and buttons while seeking on, a press of the bar leaves the footer up, but Facebook still
 * shows its preview frame and time just above the bar, where its own seek look has nothing. The box
 * drew over the creator line and the caption's second row. The S22 tree mid-drag on 586 (2026-11-10):
 *
 * <pre>
 *   X.0A4v 0,1085-1080,2165             the scrubber's host, beside the list of reels
 *     X.0TKN 0,0-1080,1080
 *       X.02Eg 0,918-291,1080           the time label, hidden while the preview shows
 *       X.0DAH 45,529-1035,1080         the preview, inflated from a stub at the first drag
 *         LinearLayout 349,0-630,410    the frame and its time, following the finger
 *       X.09jb                          the bar
 * </pre>
 *
 * <p>The footer's block started near 1771 on screen, so the box from 1614 to 2024 covered its first
 * rows. While the preview of a kept press shows, this raises it until the box clears the footer by
 * {@link #GAP_DP}, and puts it back when the box goes. The footer is the block {@link CaptionRoom}
 * knows, hanging below its column. With none under the box, Facebook's placement stays. 586's ids
 * are obfuscated, so the preview is the label's sibling holding a LinearLayout.
 */
public final class SeekPreviewRoom {
    private static final String FAMILY = FamilyNames.PROGRESS_BAR;
    static final String HOOK = "reel seek preview room";
    /** Counted each time a kept press's preview is raised over the reel's name and caption. */
    static final String LIFTED = "Reel seek preview raised over the kept name and caption";
    /** Counted each time a bar's track is shortened for the time beside it (#729). */
    static final String BESIDE = "Reel time put beside the bar";

    /** How far above the footer the box sits. */
    static final float GAP_DP = 8f;
    /** A preview that shows this soon after a kept press's last event belongs to that press. */
    static final long PRESS_MS = 1000;
    private static final String BOX = "android.widget.LinearLayout";

    /** The label's parents being watched. */
    private static final Map<View, Room> rooms = new WeakHashMap<>();
    /** The labels whose time sits beside their bar, for {@link #timeSitsBeside}. */
    private static final Map<View, Boolean> besideLabels = Collections.synchronizedMap(new WeakHashMap<>());
    /** View's onSizeChanged, once looked up, or null. */
    @Nullable private static Method sizeChanged;
    /** When a press of the bar last left the footer up, or 0. */
    private static volatile long pressedAt;

    private SeekPreviewRoom() {
    }

    /** From each event of a press that leaves the reel's name and buttons up. */
    public static void pressed() {
        pressedAt = Math.max(1, SystemClock.uptimeMillis());
    }

    /**
     * From the scrubber's light mount, with its time label. With the time beside the bar, the bar is
     * looked for beside the label, so the time moves there from the mount on (#729). A reel loaded
     * paused, as with Tap to play, gets no progress update until it plays, and on the S22 its time
     * stayed above the bar over the caption's last row until then.
     */
    public static void updated(@Nullable View label) {
        View bar = null;
        try {
            if (label != null && Utils.settingsReady() && ProgressBar.timeBeside()) bar = barBeside(label);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
        updated(label, bar);
    }

    /** The progress update also supplies the bar, so a tall time label can move toward it (#706). */
    public static void updated(@Nullable View label, @Nullable View bar) {
        try {
            if (label == null || !Utils.settingsReady()
                    || !(Settings.KEEP_REEL_OVERLAY.get() || bar != null && Settings.KEEP_PROGRESS_BAR.get())) return;
            ViewParent above = label.getParent();
            if (!(above instanceof ViewGroup) || !label.isAttachedToWindow()) return;
            ViewTreeObserver tree = label.getViewTreeObserver();
            Room held = rooms.get(above);
            if (held != null && held.tree == tree && tree.isAlive() && held.heldLabel.get() == label) {
                held.bar(bar);
                return;
            }
            if (!tree.isAlive()) return;
            if (held != null) held.stop((ViewGroup) above);
            Room room = new Room(label, (ViewGroup) above, tree);
            room.bar(bar);
            rooms.put((View) above, room);
            tree.addOnGlobalLayoutListener(room);
            tree.addOnPreDrawListener(room);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * The scrubber's bar beside [label]: a SeekBar among the label's siblings or inside one of them,
     * as 591's bar sits in a row of its own under the label's parent. Null without one.
     */
    @Nullable
    static View barBeside(View label) {
        ViewParent above = label.getParent();
        if (!(above instanceof ViewGroup)) return null;
        ViewGroup frame = (ViewGroup) above;
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (child == label || child.getVisibility() != View.VISIBLE) continue;
            if (child instanceof AbsSeekBar) return child;
            if (!(child instanceof ViewGroup)) continue;
            ViewGroup row = (ViewGroup) child;
            for (int j = 0; j < row.getChildCount(); j++) {
                View inner = row.getChildAt(j);
                if (inner instanceof AbsSeekBar && inner.getVisibility() == View.VISIBLE) return inner;
            }
        }
        return null;
    }

    /**
     * #729: whether a reel's time sits beside its bar now, on a label still in a window. Until one
     * does, the time is where Facebook put it, above the bar, so {@link ProgressBar#playingRoom} and
     * {@link ProgressBar#liftsFooter} keep the caption's room for it. Asked from the footer's layout,
     * on any thread.
     */
    public static boolean timeSitsBeside() {
        synchronized (besideLabels) {
            for (View label : besideLabels.keySet()) {
                if (label != null && label.isAttachedToWindow()) return true;
            }
        }
        return false;
    }

    /** The shown box of the preview beside [label] in [frame], or null. */
    @Nullable
    static View boxIn(ViewGroup frame, View label) {
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (child == label || !(child instanceof ViewGroup) || child.getWidth() == frame.getWidth()) continue;
            ViewGroup preview = (ViewGroup) child;
            for (int j = 0; j < preview.getChildCount(); j++) {
                View box = preview.getChildAt(j);
                if (BOX.equals(box.getClass().getName()) && box.getHeight() > 0 && box.isShown()) return box;
            }
        }
        return null;
    }

    /** How far the preview holding [box] has to rise for the box to clear the footer of [label]'s page. */
    private static int liftFor(View label, View box, Room state) {
        View preview = (View) box.getParent();
        int gap = Math.round(GAP_DP * label.getResources().getDisplayMetrics().density);
        int[] at = state.at;
        box.getLocationInWindow(at);
        int top = at[1];
        preview.getLocationInWindow(at);
        int lift = state.overlap(label, at[0], at[0] + preview.getWidth(), top, top + box.getHeight() + gap, false);
        // The preview's parent clips it, so it rises no further than that parent's top.
        int room = Math.round(preview.getTop() + preview.getTranslationY());
        return Math.max(0, Math.min(lift, room));
    }

    /**
     * #706: the time can start right at the caption's bottom, with room still above the bar.
     * Measure the elapsed and total children, since their label extends down past the bar.
     * Only use spare room between them and the thumb, never move the bar or the caption.
     */
    private static int roomForTime(ViewGroup label, View bar, int previous, Room roomState) {
        if (label.getChildCount() < 2 || !bar.isShown() || bar.getHeight() <= 0) return 0;
        View first = label.getChildAt(0);
        View last = label.getChildAt(label.getChildCount() - 1);
        if (!(first instanceof TextView) || !(last instanceof TextView)) return 0;
        int gap = Math.round(GAP_DP * label.getResources().getDisplayMetrics().density);
        int[] at = roomState.at;
        label.getLocationInWindow(at);
        int top = at[1] - previous + Math.min(first.getTop(), last.getTop());
        int bottom = at[1] - previous + Math.max(first.getBottom(), last.getBottom());
        int left = at[0];
        bar.getLocationInWindow(at);
        int room = at[1] + bar.getHeight() / 2 - gap - bottom;
        if (room <= 0 || bottom <= top) return 0;
        return Math.min(room, roomState.overlap(label, left, left + label.getWidth(), top - gap, bottom, true));
    }

    /** The left, top, right and bottom of [label]'s shown text, in its own coordinates, or null. */
    @Nullable
    private static int[] textIn(ViewGroup label) {
        int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
        for (int i = 0; i < label.getChildCount(); i++) {
            View child = label.getChildAt(i);
            if (!(child instanceof TextView) || child.getVisibility() != View.VISIBLE || child.getWidth() <= 0) continue;
            left = Math.min(left, child.getLeft());
            top = Math.min(top, child.getTop());
            right = Math.max(right, child.getRight());
            bottom = Math.max(bottom, child.getBottom());
        }
        return right > left && bottom > top ? new int[] {left, top, right, bottom} : null;
    }

    /**
     * A SeekBar sizes its track only as its own size changes, so a new padding alone left the track
     * running under the time. This has [bar] size it again at its size. False when it can't.
     */
    private static boolean resized(View bar) {
        if (!(bar instanceof AbsSeekBar)) return true;
        try {
            Method method = sizeChanged;
            if (method == null) {
                method = View.class.getDeclaredMethod("onSizeChanged", int.class, int.class, int.class, int.class);
                method.setAccessible(true);
                sizeChanged = method;
            }
            int width = bar.getWidth();
            int height = bar.getHeight();
            method.invoke(bar, width, height, width, height);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }

    /** How far this currently shifted [label] down to clear a caption, or 0. */
    public static int timeShiftOf(@Nullable View label) {
        if (label == null) return 0;
        ViewParent above = label.getParent();
        if (!(above instanceof View)) return 0;
        Room room = rooms.get(above);
        if (room == null || room.heldLabel.get() != label) return 0;
        return label.getTranslationY() == room.shiftedTo ? room.timeShift : 0;
    }

    /** Forgets every watched label and press, for tests. */
    static void reset() {
        rooms.clear();
        besideLabels.clear();
        pressedAt = 0;
    }

    private static final class Room implements ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnGlobalLayoutListener {
        private final WeakReference<View> heldLabel;
        private final WeakReference<ViewGroup> heldFrame;
        final ViewTreeObserver tree;
        @Nullable private WeakReference<View> heldBar;
        private int timeShift;
        private float shiftedTo;
        private final int[] at = new int[2];
        private final ArrayList<WeakReference<View>> footers = new ArrayList<>();
        private boolean scanned;

        @Nullable
        private WeakReference<View> heldPreview;
        /** How far this raised the preview, and the translation that left it at. */
        private int lift;
        private float raisedTo;
        /** Whether this show of the box has been measured. */
        private boolean measured;

        /** #729: how far this moved the time to sit beside the bar, and the translations that left it at. */
        private int besideX;
        private int besideY;
        private float besideToX;
        private float besideToY;
        /** The bar this shortened, its own right padding, the room kept for the time and the padding set. */
        @Nullable private WeakReference<View> paddedBar;
        private int barRight;
        private int kept;
        private int paddedTo = -1;
        /** #729: the buttons down the reel's side that could reach the time beside the bar, found once per layout. */
        private final ArrayList<WeakReference<View>> sideButtons = new ArrayList<>();
        private boolean buttonsScanned;
        /** Whether this has the time beside the bar, as {@link #timeSitsBeside} reads it. */
        private boolean placed;

        Room(View label, ViewGroup frame, ViewTreeObserver tree) {
            heldLabel = new WeakReference<>(label);
            heldFrame = new WeakReference<>(frame);
            this.tree = tree;
        }

        void bar(@Nullable View bar) {
            if (bar != null && (heldBar == null || bar != heldBar.get())) {
                heldBar = new WeakReference<>(bar);
            }
        }

        @Override
        public void onGlobalLayout() {
            scanned = false;
            buttonsScanned = false;
        }

        /** A neighboring reel's footer can slide under the time between layouts (#706). */
        private void findFooters(View view, int depth, int most) {
            if (!(view instanceof ViewGroup) || depth > CaptionRoom.MAX_DEPTH) return;
            ViewGroup row = (ViewGroup) view;
            for (int i = 0; i < row.getChildCount(); i++) {
                View column = row.getChildAt(i);
                View block = CaptionRoom.hangingBlock(row, column, most);
                if (block != null) footers.add(new WeakReference<>(block));
                findFooters(column, depth + 1, most);
            }
        }

        /** Scan once per layout. On each draw check only the current positions of those blocks. */
        private int overlap(View label, int left, int right, int top, int bottom, boolean below) {
            if (!scanned) {
                View page = CaptionRoom.pageOf(label);
                if (page == null) return 0;
                footers.clear();
                float density = page.getResources().getDisplayMetrics().density;
                findFooters(page, 0, Math.round(CaptionRoom.MAX_HANG_DP * density));
                scanned = true;
            }
            int best = 0;
            // Clearing one block can move the time into the next. Each pass clears
            // at least one more block or stops, without scanning the view tree again.
            for (int pass = 0; pass < footers.size(); pass++) {
                int previous = best;
                int shift = below ? best : -best;
                for (int i = 0; i < footers.size(); i++) {
                    View block = footers.get(i).get();
                    if (block == null || !block.isShown()) continue;
                    block.getLocationInWindow(at);
                    if (at[0] >= right || at[0] + block.getWidth() <= left
                            || at[1] >= bottom + shift || at[1] + block.getHeight() <= top + shift) continue;
                    int distance = below ? at[1] + block.getHeight() - top : bottom - at[1];
                    best = Math.max(best, distance);
                }
                if (best == previous) break;
            }
            return best;
        }

        /** Translations can move the footer or thumb between layouts without moving the label. */
        private void placeTime(View label, boolean visible) {
            View bar = heldBar == null ? null : heldBar.get();
            boolean beside = bar != null && label instanceof ViewGroup && ProgressBar.timeBeside();
            // Each way gives its move back before the other one measures.
            if (!beside) placeBeside(label, null);
            boolean show = !beside && visible && bar != null && label instanceof ViewGroup && label.isShown()
                    && Settings.KEEP_PROGRESS_BAR.get();
            if (show || timeShift != 0) {
                float current = label.getTranslationY();
                int previous = current == shiftedTo ? timeShift : 0;
                timeShift = show ? roomForTime((ViewGroup) label, bar, previous, this) : 0;
                shiftedTo = current - previous + timeShift;
                if (current != shiftedTo) label.setTranslationY(shiftedTo);
            }
            if (beside) placeBeside(label, bar);
        }

        /**
         * #729: with the time beside the bar, the time's text ends where the bar's track ended, centered
         * on the bar's line, and the track ends before it, clear of the digits by the thumb's overhang
         * and {@link #GAP_DP}. The room kept only grows for a bar, so the track's end doesn't move as
         * the digits change. A button down the reel's side that reaches the time's line moves the text's
         * end short of it ({@link #sideClear}). A null [bar] gives both back, unless Facebook changed
         * them since.
         */
        private void placeBeside(View label, @Nullable View bar) {
            View padded = paddedBar == null ? null : paddedBar.get();
            if (paddedBar != null && padded != bar) giveBarBack(padded);
            if (bar == null) {
                giveTimeBack(label);
                return;
            }
            if (!bar.isShown() || bar.getWidth() <= 0) return;
            int[] text = textIn((ViewGroup) label);
            if (text == null) return;
            if (paddedBar == null) {
                paddedBar = new WeakReference<>(bar);
                barRight = bar.getPaddingRight();
                kept = 0;
                HookStatus.bound(FAMILY, HOOK);
                HookStatus.counted(FAMILY, BESIDE);
                Logger.printDebug(() -> "Reel bar: the time sits beside the bar");
            } else if (bar.getPaddingRight() != paddedTo) {
                // Facebook set a padding of its own since.
                barRight = bar.getPaddingRight();
            }
            kept = Math.max(kept, text[2] - text[0]);
            int space = Math.round(GAP_DP * label.getResources().getDisplayMetrics().density);
            int gap = space + (bar instanceof AbsSeekBar ? Math.max(0, ((AbsSeekBar) bar).getThumbOffset()) : 0);
            float currentX = label.getTranslationX();
            float currentY = label.getTranslationY();
            int ownX = currentX == besideToX ? besideX : 0;
            int ownY = currentY == besideToY ? besideY : 0;
            label.getLocationInWindow(at);
            int textRight = at[0] - ownX + text[2];
            int labelTop = at[1] - ownY;
            bar.getLocationInWindow(at);
            int barLeft = at[0];
            int top = bar.getPaddingTop();
            int line = at[1] + top + (bar.getHeight() - top - bar.getPaddingBottom()) / 2;
            int moveY = line - (labelTop + (text[1] + text[3]) / 2);
            // Where the track ended before this shortened it, and how far short of that the text stops.
            int end = barLeft + bar.getWidth() - barRight;
            int textTop = labelTop + moveY + text[1];
            int clear = sideClear(label, bar, barLeft, end, text[2] - text[0], textTop, textTop + text[3] - text[1], space);
            int want = barRight + clear + kept + gap;
            if (bar.getPaddingRight() != want) {
                bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), want, bar.getPaddingBottom());
                if (!resized(bar)) {
                    bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), barRight, bar.getPaddingBottom());
                    paddedBar = null;
                    giveTimeBack(label);
                    return;
                }
            }
            paddedTo = want;
            besideX = end - clear - textRight;
            besideY = moveY;
            besideToX = currentX - ownX + besideX;
            besideToY = currentY - ownY + besideY;
            if (currentX != besideToX) label.setTranslationX(besideToX);
            if (currentY != besideToY) label.setTranslationY(besideToY);
            if (!placed) {
                placed = true;
                besideLabels.put(label, Boolean.TRUE);
            }
        }

        /**
         * #729: how far short of [end], where the track ended, the time's text of [width] has to stop to
         * stay off the buttons down the reel's side. On the S22's Reels tab (591, 2026-12-28) the side
         * column's last button, More options at 945,2007 to 1080,2083, reached down past the bar's line,
         * and its three dots sat on the digits from 823 to 1046. A button counts when it starts in the
         * bar's last quarter, is narrower than a quarter of the bar and reaches into the text's [top] to
         * [bottom]: the text then ends [space] short of its left edge. The buttons are looked for in the
         * reel's page once per layout, and each frame reads only where they are, as the lift above the
         * tab bar moves the details without a layout.
         */
        private int sideClear(View label, View bar, int barLeft, int end, int width, int top, int bottom, int space) {
            if (!buttonsScanned) {
                sideButtons.clear();
                View page = CaptionRoom.pageOf(label);
                if (page != null) {
                    findButtons(page, heldFrame.get(), barLeft + bar.getWidth() * 3 / 4, end, bar.getWidth() / 4, 0);
                }
                buttonsScanned = true;
            }
            int clear = 0;
            for (int i = 0; i < sideButtons.size(); i++) {
                View button = sideButtons.get(i).get();
                if (button == null || !button.isShown()) continue;
                button.getLocationInWindow(at);
                if (at[1] >= bottom || at[1] + button.getHeight() <= top) continue;
                if (at[0] >= end || at[0] + button.getWidth() <= end - width) continue;
                clear = Math.max(clear, end - at[0] + space);
            }
            return clear;
        }

        /**
         * Notes each button in [view] that takes presses, is narrower than [narrow] and starts from
         * [from] up to [to] in the window. The scrubber's own frame, [skip], holds none.
         */
        private void findButtons(View view, @Nullable View skip, int from, int to, int narrow, int depth) {
            if (view == skip || view.getVisibility() != View.VISIBLE || depth > CaptionRoom.MAX_DEPTH) return;
            if ((view.isClickable() || view.isLongClickable()) && view.getWidth() > 0 && view.getWidth() < narrow) {
                view.getLocationInWindow(at);
                if (at[0] >= from && at[0] < to) sideButtons.add(new WeakReference<>(view));
                return;
            }
            if (!(view instanceof ViewGroup)) return;
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                findButtons(group.getChildAt(i), skip, from, to, narrow, depth + 1);
            }
        }

        private void giveTimeBack(View label) {
            if (besideX != 0 && label.getTranslationX() == besideToX) label.setTranslationX(besideToX - besideX);
            if (besideY != 0 && label.getTranslationY() == besideToY) label.setTranslationY(besideToY - besideY);
            besideX = 0;
            besideY = 0;
            besideToX = 0;
            besideToY = 0;
            if (placed) {
                placed = false;
                besideLabels.remove(label);
            }
        }

        private void giveBarBack(@Nullable View bar) {
            if (bar != null && bar.getPaddingRight() == paddedTo) {
                bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), barRight, bar.getPaddingBottom());
                resized(bar);
            }
            paddedBar = null;
            paddedTo = -1;
            kept = 0;
        }

        @Override
        public boolean onPreDraw() {
            try {
                place();
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, HOOK, failure);
            }
            return true;
        }

        private void place() {
            View label = heldLabel.get();
            ViewGroup frame = heldFrame.get();
            if (label == null || frame == null || label.getParent() != frame || !frame.isAttachedToWindow()) {
                stop(frame);
                return;
            }
            View box = Settings.KEEP_REEL_OVERLAY.get() ? boxIn(frame, label) : null;
            placeTime(label, box == null);
            if (box == null) {
                settle();
                return;
            }
            View preview = (View) box.getParent();
            if (measured) {
                // Facebook set the preview's translation itself, so the rise goes on top of its value.
                if (lift > 0 && preview.getTranslationY() != raisedTo) raise(preview);
                return;
            }
            long at = pressedAt;
            if (at == 0 || SystemClock.uptimeMillis() - at > PRESS_MS) return;
            measured = true;
            lift = liftFor(label, box, this);
            if (lift <= 0) return;
            heldPreview = new WeakReference<>(preview);
            raise(preview);
            HookStatus.bound(FAMILY, HOOK);
            HookStatus.counted(FAMILY, LIFTED);
            int by = lift;
            Logger.printDebug(() -> "Reel bar: the seek preview rose " + by + " px over the kept name and caption");
        }

        private void raise(View preview) {
            raisedTo = preview.getTranslationY() - lift;
            preview.setTranslationY(raisedTo);
        }

        /** Puts the preview back as the box goes, unless Facebook moved it meanwhile. */
        private void settle() {
            View preview = heldPreview == null ? null : heldPreview.get();
            if (preview != null && lift > 0 && preview.getTranslationY() == raisedTo) {
                preview.setTranslationY(raisedTo + lift);
            }
            heldPreview = null;
            lift = 0;
            measured = false;
        }

        private void stop(@Nullable ViewGroup frame) {
            settle();
            View label = heldLabel.get();
            if (label != null) placeTime(label, false);
            if (label != null) placeBeside(label, null);
            else if (paddedBar != null) giveBarBack(paddedBar.get());
            if (tree.isAlive()) {
                tree.removeOnPreDrawListener(this);
                tree.removeOnGlobalLayoutListener(this);
            }
            if (frame != null && rooms.get(frame) == this) rooms.remove(frame);
        }
    }
}
