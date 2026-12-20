/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.theme.AccentColor;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Facebook's own reel buttons, in a row above the caption or tinted in either layout (#735).
 * The side column turns as a unit and its slots turn back. This keeps each tap inside every
 * parent that dispatches it, even for a slot that wraps a button, and lets the counters, long
 * presses, accessibility and Clean mode stay with the same controls. No button is hidden or copied.
 */
final class ReelButtonRow implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private static final Set<View> watched = Collections.newSetFromMap(new WeakHashMap<>());
    private final ViewGroup page;
    private final ViewTreeObserver tree;
    private long nextLook;
    @Nullable private Layout current;

    static boolean enabled() {
        return Utils.settingsReady() && (Settings.REEL_BUTTON_ROW.get() || Settings.REEL_BUTTON_ACCENT.get());
    }

    static void watch(ViewGroup page) {
        if (!page.isAttachedToWindow() || !watched.add(page)) return;
        new ReelButtonRow(page);
    }

    /** The Clean mode exit belongs where the person tapped, including a move to the row. */
    static void mapSpot(View button, View page, int[] spot) {
        if (!watched.contains(page) || !Settings.REEL_BUTTON_ROW.get()) return;
        float[] point = {button.getWidth() / 2f, button.getHeight() / 2f};
        boolean turned = false;
        for (View part = button; part != page; part = (View) part.getParent()) {
            if (Math.abs(part.getRotation()) == 90f) turned = true;
            part.getMatrix().mapPoints(point);
            point[0] += part.getLeft();
            point[1] += part.getTop();
        }
        if (turned) {
            spot[0] = Math.round(point[0]);
            spot[1] = Math.round(point[1]);
        }
    }

    private ReelButtonRow(ViewGroup page) {
        this.page = page;
        tree = page.getViewTreeObserver();
        tree.addOnPreDrawListener(this);
        page.addOnAttachStateChangeListener(this);
    }

    @Override
    public void onViewAttachedToWindow(View view) { }

    @Override
    public void onViewDetachedFromWindow(View view) {
        if (tree.isAlive()) tree.removeOnPreDrawListener(this);
        page.removeOnAttachStateChangeListener(this);
        watched.remove(page);
        clear();
    }

    private void clear() {
        if (current != null) current.restore();
        current = null;
    }

    @Override
    public boolean onPreDraw() {
        try {
            if (!enabled() || !page.isShown()) {
                clear();
                nextLook = 0;
                return true;
            }
            boolean row = Settings.REEL_BUTTON_ROW.get();
            boolean color = Settings.REEL_BUTTON_ACCENT.get();
            if (current != null && !current.matches(row, color)) {
                clear();
                nextLook = 0;
            }
            // Throttle the page search, never the movement of a footer we already found.
            if (current == null) {
                long now = SystemClock.uptimeMillis();
                if (now < nextLook) return true;
                nextLook = now + 300;
                current = find(page, 0, row, color);
                if (current != null) current.tint();
            }
            if (current != null && current.row) current.position();
        } catch (Throwable failure) {
            clear();
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "reel button row", failure);
        }
        return true;
    }

    /** The side column beside a caption in a full-width footer, as on the S22. */
    @Nullable
    private Layout find(ViewGroup parent, int depth, boolean row, boolean color) {
        if (depth > CaptionRoom.MAX_DEPTH || parent.getWidth() < page.getWidth() * 0.9f) return null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!(child instanceof ViewGroup) || child.getVisibility() != View.VISIBLE) continue;
            ViewGroup column = (ViewGroup) child;
            if (host(parent) && host(column) && column.getWidth() > 0
                    && column.getWidth() <= parent.getWidth() / 4 && column.getHeight() >= column.getWidth() * 3
                    && (column.getLeft() <= 2 || column.getRight() >= parent.getWidth() - 2)) {
                Layout layout = Layout.read(parent, column, row, color);
                if (layout != null) return layout;
            }
            Layout found = find(column, depth + 1, row, color);
            if (found != null) return found;
        }
        return null;
    }

    private static boolean host(View view) {
        return CaptionRoom.HOST.equals(view.getClass().getName());
    }

    private static boolean nativePosition(View view) {
        return view.getRotation() == 0 && view.getScaleX() == 1 && view.getScaleY() == 1
                && view.getTranslationX() == 0 && view.getTranslationY() == 0;
    }

    private static boolean action(View slot, int depth) {
        if (slot.isClickable()) return true;
        if (!(slot instanceof ViewGroup) || depth == 0) return false;
        ViewGroup group = (ViewGroup) slot;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (action(group.getChildAt(i), depth - 1)) return true;
        }
        return false;
    }

    /** The highest details beside the column. A full-height details host may hold them at its foot. */
    private static float ceiling(ViewGroup footer, ViewGroup column) {
        float end = column.getBottom();
        for (int i = 0; i < footer.getChildCount(); i++) {
            View details = footer.getChildAt(i);
            if (details == column || details.getVisibility() != View.VISIBLE || details.getWidth() < footer.getWidth() / 2) continue;
            if (details.getTop() > 0 || !(details instanceof ViewGroup)
                    || ((ViewGroup) details).getChildCount() == 0) {
                end = Math.min(end, details.getY());
            }
            if (details instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) details;
                for (int j = 0; j < group.getChildCount(); j++) {
                    View block = group.getChildAt(j);
                    if (block.getVisibility() == View.VISIBLE && block.getHeight() > 0) {
                        end = Math.min(end, group.getY() + block.getY() - group.getScrollY());
                    }
                }
            }
        }
        return end;
    }

    private static final class Layout {
        final ViewGroup footer, column, list;
        final View[] slots;
        final float[] offsets;
        final boolean row, color;
        final float angle, scale, stretch, gap, minimum, spread;
        final int width, height;
        float x, y;
        boolean tinted, turned;

        Layout(ViewGroup footer, ViewGroup column, ViewGroup list, View[] slots, boolean row, boolean color,
               float spread, float stretch, float density) {
            this.footer = footer;
            this.column = column;
            this.list = list;
            this.slots = slots;
            this.row = row;
            this.color = color;
            angle = column.getLeft() <= 2 ? 90f : -90f;
            this.spread = spread;
            offsets = new float[slots.length];
            if (spread != 1f) {
                for (int i = 0; i < slots.length; i++) offsets[i] = offset(slots[i]);
            }
            scale = Math.min(1f, (footer.getWidth() - 8 * density) / (column.getHeight() * spread));
            this.stretch = stretch;
            gap = 14 * density;
            minimum = 32 * density;
            width = footer.getWidth();
            height = column.getHeight();
        }

        @Nullable
        static Layout read(ViewGroup footer, ViewGroup column, boolean row, boolean color) {
            if (!nativePosition(column)) return null;
            ViewGroup list = column;
            if (column.getChildCount() == 1 && column.getChildAt(0) instanceof ViewGroup) {
                list = (ViewGroup) column.getChildAt(0);
                if (list.getWidth() != column.getWidth() || !nativePosition(list)) return null;
            }
            int n = list.getChildCount();
            if (n < 3 || n > 12) return null;
            View[] slots = new View[n];
            float stretch = 1f;
            float density = footer.getResources().getDisplayMetrics().density;
            float spread = 1f;
            for (int i = 0; i < n; i++) {
                View button = list.getChildAt(i);
                int w = button.getWidth(), h = button.getHeight();
                if (button.getVisibility() != View.VISIBLE || !nativePosition(button) || !action(button, 2)
                        || w <= 0 || h * 2 < w || h > w * 2 || w * 4 < list.getWidth() * 3
                        || Math.abs(button.getLeft() + button.getRight() - list.getWidth()) > 6
                        || i > 0 && button.getTop() < slots[i - 1].getBottom() - 4 * density) return null;
                // On 590 More options has no count and can be only 76 px high in a
                // 135 px column. Reserve its whole width in the row, including for taps.
                if (h < w) {
                    if (i != n - 1 || list.getHeight() != column.getHeight()) return null;
                    spread += (float) (w - h) / column.getHeight();
                }
                stretch = Math.max(stretch, (float) h / w);
                slots[i] = button;
            }
            return new Layout(footer, column, list, slots, row, color, spread, stretch, density);
        }

        boolean matches(boolean horizontal, boolean accent) {
            if (row != horizontal || color != accent || column.getParent() != footer || !column.isShown()
                    || (turned ? column.getRotation() != angle : !nativePosition(column))
                    || list.getChildCount() != slots.length || footer.getWidth() != width || column.getHeight() != height
                    || list != column && list.getParent() != column) return false;
            for (int i = 0; i < slots.length; i++) {
                if (list.getChildAt(i) != slots[i] || slots[i].getVisibility() != View.VISIBLE
                        || (spread != 1f && offsets[i] != offset(slots[i]))
                        || (turned ? slots[i].getRotation() != -angle : !nativePosition(slots[i]))) return false;
            }
            return true;
        }

        void tint() {
            if (color && column.getLayerType() == View.LAYER_TYPE_NONE) {
                Paint paint = new Paint();
                paint.setColorFilter(new LightingColorFilter(AccentColor.themedBlue(0xFF62B5FF), 0));
                column.setLayerType(View.LAYER_TYPE_HARDWARE, paint);
                tinted = true;
            }
        }

        private void turn() {
            turned = true;
            // The side column is narrower than a counted button is tall. Give it enough height
            // after the turn, then undo that stretch on each slot so icons and counts keep shape.
            column.setRotation(angle);
            column.setScaleX(scale * stretch);
            column.setScaleY(scale * spread);
            for (int i = 0; i < slots.length; i++) {
                View button = slots[i];
                if (spread != 1f) {
                    button.setTranslationY(offsets[i]);
                    button.setScaleX(1f / spread);
                }
                button.setRotation(-angle);
                button.setScaleY(1f / stretch);
            }
        }

        // Undo the extra spacing around each button's center. Only the final slot
        // moves into the added space. All earlier neighbors keep their original gaps.
        private float offset(View slot) {
            float center = (slot.getTop() + slot.getBottom()) / 2f;
            float extra = Math.max(0, slot.getWidth() - slot.getHeight()) / 2f;
            return (center + extra) / spread - center;
        }

        /** The original sidebar can still take the accent when there's no room to turn it. */
        void position() {
            for (View slot : slots) {
                if (slot.getWidth() * scale < minimum) {
                    straighten();
                    return;
                }
            }
            float bottom = ceiling(footer, column) - gap;
            float tall = column.getWidth() * scale * stretch;
            if (bottom < tall) {
                straighten();
                return;
            }
            if (!turned) turn();
            x = width / 2f - (column.getLeft() + column.getRight()) / 2f;
            y = bottom - tall / 2f - (column.getTop() + column.getBottom()) / 2f;
            if (column.getTranslationX() != x) column.setTranslationX(x);
            if (column.getTranslationY() != y) column.setTranslationY(y);
        }

        void restore() {
            if (tinted && column.getLayerType() == View.LAYER_TYPE_HARDWARE) column.setLayerType(View.LAYER_TYPE_NONE, null);
            straighten();
        }

        private void straighten() {
            if (!turned) return;
            turned = false;
            if (column.getTranslationX() == x) column.setTranslationX(0);
            if (column.getTranslationY() == y) column.setTranslationY(0);
            if (column.getRotation() == angle) column.setRotation(0);
            if (column.getScaleX() == scale * stretch) column.setScaleX(1);
            if (column.getScaleY() == scale * spread) column.setScaleY(1);
            for (int i = 0; i < slots.length; i++) {
                View button = slots[i];
                if (spread != 1f) {
                    if (button.getTranslationY() == offsets[i]) button.setTranslationY(0);
                    if (button.getScaleX() == 1f / spread) button.setScaleX(1);
                }
                if (button.getRotation() == -angle) button.setRotation(0);
                if (button.getScaleY() == 1f / stretch) button.setScaleY(1);
            }
        }
    }
}
