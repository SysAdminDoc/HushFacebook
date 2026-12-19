/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Glass tab bar (#596), with Rounded tab bar on. The pill gets a rim of light, bright along its top
 * and faint at its bottom, the way glass catches light from above, and a soft shadow under and
 * around it. The rim is drawn in the bar's own overlay, so the pill's clip keeps it on the pill's
 * edge. The shadow can't be: everything the bar draws is clipped to the pill, so it's drawn in the
 * overlay of the bar's parent, around the pill and never inside it, so a see-through bar doesn't
 * show it through itself. Both are brought up to date as each frame draws, so they follow the bar's
 * scale, its slide while scrolling and its fade.
 *
 * <p>The selected tab's spot becomes a bubble of glass with the same rim and a sheen, drawn in the
 * overlay of the row of tabs, over the tabs rather than behind one, so it can slide from the tab
 * you left to the one you pick. It moves the way Instagram's glass tab bar does (#640): in about a
 * quarter second at the phone's animation speed, slowing as it lands and never past the tab, drawn
 * out along the way it goes and a little thinner on the way, like a drop, with the tabs it passes
 * over a little larger, as under a lens. It lands round, with every tab its own size. Nothing is
 * laid out and no tab's background is touched, so a tap goes where it always did and the press
 * ripple stays (#412). With the phone's animations off it moves at once.
 */
final class GlassLook {
    /** The rim's width, in dp, before the pill's scale. */
    static final float RIM_DP = 1.2f;
    /** The rim's light along the pill's top and along its bottom. */
    static final int RIM_TOP = 0x8CFFFFFF;
    static final int RIM_BOTTOM = 0x1AFFFFFF;
    /** How far the shadow spreads past the pill, and how far below it it falls, in dp. */
    static final float SHADOW_DP = 10f;
    static final float SHADOW_DROP_DP = 3f;
    static final int SHADOW_COLOR = 0x47000000;
    /** The bubble's sheen, from its top to its middle, over the spot's own colour. */
    static final int SHEEN_TOP = 0x33FFFFFF;
    static final int SHEEN_BOTTOM = 0x00FFFFFF;

    /**
     * How long the bubble takes to slide to the next tab at the phone's usual animation speed, in
     * ms, timed by the clock rather than by frames (#640).
     */
    static final long SLIDE_MS = 250;
    /**
     * How far each end of the bubble runs ahead of or behind its middle at most while it slides:
     * this share of the way between the two tabs, and never more than this share of its own width,
     * so a far tab doesn't draw it out longer (#640).
     */
    static final float STRETCH_SHARE = 0.2f;
    static final float STRETCH_MOST = 0.25f;
    /** How much of its height the bubble loses drawn out all the way, the way a drawn-out drop thins (#640). */
    static final float STRETCH_THIN = 0.1f;
    /** How much larger a tab right under the bubble draws halfway through its slide, as under a lens (#640). */
    static final float LENS_ZOOM = 0.1f;
    /**
     * How long a bubble put away with no tab picked remembers where it was, in ms, so a tab picked
     * in the same row has it slide from there rather than show up on it (#640).
     */
    static final long PARK_MS = 400;
    /** A gap between two frames of a slide longer than this, in ms, moves it one frame on, not the whole gap. */
    static final long SLIDE_GAP_MS = 50;
    static final long FRAME_MS = 16;

    final Rim rim = new Rim();
    final Shadow shadow = new Shadow();
    final Bubble bubble = new Bubble();
    /** Scratch for the bubble's place in its tab. */
    final Rect scratch = new Rect();
    /** Each tab the bubble's lens magnifies now, with how much (#640). */
    final Map<View, Float> magnified = new WeakHashMap<>();
    private WeakReference<View> bar = new WeakReference<>(null);
    private WeakReference<ViewGroup> parent = new WeakReference<>(null);
    private WeakReference<ViewGroup> row = new WeakReference<>(null);
    /** The row the bubble was put away in with no tab picked, for {@link #PARK_MS}. */
    private WeakReference<ViewGroup> parkedIn = new WeakReference<>(null);
    private final RectF box = new RectF();
    private final Rect place = new Rect();
    private final Matrix lens = new Matrix();

    /** Whether the bar gets the glass look: the switch on and the settings ready. Rounded tab bar is asked first. */
    static boolean on() {
        return Utils.settingsReady() && Settings.GLASS_TAB_BAR.get();
    }

    /**
     * The phone's animator duration scale, which the bubble's slide follows (#640): 1 as Android
     * comes, 0 with animations off. Android 13 made ValueAnimator's getter for it public. Before
     * that the getter is hidden, so this reads the setting it mirrors.
     */
    static float durationScale(Context context) {
        if (!ValueAnimator.areAnimatorsEnabled()) return 0f;
        float scale = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                ? ValueAnimator.getDurationScale()
                : android.provider.Settings.Global.getFloat(context.getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        return scale > 0f ? scale : 0f;
    }

    /** Puts the rim and the shadow on [bar] around [pill], in the bar's coordinates, or brings them up to date. */
    void follow(View bar, Rect pill) {
        ViewGroup parent = bar.getParent() instanceof ViewGroup ? (ViewGroup) bar.getParent() : null;
        if (this.bar.get() != bar || this.parent.get() != parent) removeEdges();
        if (parent == null) return;
        float density = bar.getResources().getDisplayMetrics().density;
        if (this.bar.get() == null) {
            this.bar = new WeakReference<>(bar);
            this.parent = new WeakReference<>(parent);
            rim.density = density;
            shadow.density = density;
            bar.getOverlay().add(rim);
            parent.getOverlay().add(shadow);
        }
        rim.setBounds(0, 0, bar.getWidth(), bar.getHeight());
        if (!rim.pill.equals(pill)) {
            rim.pill.set(pill);
            rim.invalidateSelf();
        }
        shadow.setBounds(0, 0, parent.getWidth(), parent.getHeight());
        // Where the pill shows in the parent: the bar's scale, pivot and slide applied.
        box.set(pill);
        bar.getMatrix().mapRect(box);
        box.offset(bar.getLeft(), bar.getTop());
        int shown = bar.getVisibility() == View.VISIBLE ? Math.round(255 * Math.max(0f, Math.min(1f, bar.getAlpha()))) : 0;
        if (!box.equals(shadow.box) || shown != shadow.shown) {
            shadow.box.set(box);
            shadow.radius = box.height() / 2f;
            shadow.shown = shown;
            shadow.invalidateSelf();
        }
    }

    /**
     * Puts the bubble over [tab], at [inTab] in the tab's coordinates, sliding it there when it was
     * over another tab, and magnifies the tabs it's over on the way. False when [tab] isn't in a row
     * of tabs it can be drawn over.
     */
    boolean bubble(View tab, Rect inTab) {
        ViewGroup row = tab.getParent() instanceof ViewGroup ? (ViewGroup) tab.getParent() : null;
        if (row == null || inTab.isEmpty()) {
            removeBubble();
            return false;
        }
        if (this.row.get() != row) {
            removeBubble();
            // Put away a moment ago in this same row, it slides from where it was; anywhere else it shows.
            if (parkedIn.get() != row) bubble.unpark();
            parkedIn = new WeakReference<>(null);
            this.row = new WeakReference<>(row);
            row.getOverlay().add(bubble);
        }
        bubble.density = tab.getResources().getDisplayMetrics().density;
        bubble.setBounds(0, 0, row.getWidth(), row.getHeight());
        place.set(inTab);
        place.offset(tab.getLeft(), tab.getTop());
        long now = SystemClock.uptimeMillis();
        RoundedTabBar.Spot drag = TabSlide.highlight(row);
        if (drag != null) {
            if (drag.getCallback() != null) row.getOverlay().remove(drag);
            place.offset(drag.area.centerX() - place.centerX(), 0);
        }
        if (!bubble.isAt(place)) bubble.moveTo(place, now, drag == null ? durationScale(tab.getContext()) : 0f);
        magnify(row, now);
        return true;
    }

    /**
     * Puts the bubble away, with no tab picked or with the tab's own spot back. For {@link #PARK_MS}
     * it remembers where it was, so a tab picked in the same row has it slide from there (#640).
     */
    void hideBubble() {
        ViewGroup had = row.get();
        if (had != null && !bubble.to.isEmpty()) {
            long now = SystemClock.uptimeMillis();
            bubble.place(now);
            bubble.park(now);
            parkedIn = new WeakReference<>(had);
        }
        removeBubble();
    }

    /** Takes the rim, the shadow and the bubble off the bar they were on, and forgets where the bubble was. */
    void remove() {
        removeEdges();
        removeBubble();
        bubble.unpark();
        parkedIn = new WeakReference<>(null);
    }

    private void removeEdges() {
        View had = bar.get();
        if (had != null) had.getOverlay().remove(rim);
        ViewGroup holder = parent.get();
        if (holder != null) holder.getOverlay().remove(shadow);
        bar = new WeakReference<>(null);
        parent = new WeakReference<>(null);
        rim.pill.setEmpty();
        shadow.box.setEmpty();
    }

    private void removeBubble() {
        ViewGroup had = row.get();
        if (had != null) had.getOverlay().remove(bubble);
        row = new WeakReference<>(null);
        bubble.hide();
        unmagnify();
    }

    /**
     * Magnifies each tab in [row] the bubble is over at [now] while it slides, as much as it's over
     * it and most halfway, about the tab's middle (#640). It goes through the tab's animation matrix,
     * Android 10 and up, so whatever scale Facebook gives a tab stays its own. At rest every tab is
     * its own size.
     */
    private void magnify(ViewGroup row, long now) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        bubble.place(now);
        if (!bubble.sliding) {
            unmagnify();
            return;
        }
        RectF over = bubble.drawn;
        int rowWidth = row.getWidth();
        for (int i = 0; i < row.getChildCount(); i++) {
            View tab = row.getChildAt(i);
            int width = tab.getWidth();
            if (width <= 0 || width * 2 > rowWidth) continue;
            float covered = Math.min(over.right, tab.getRight()) - Math.max(over.left, tab.getLeft());
            float share = covered <= 0f ? 0f : Math.min(1f, covered / Math.min(width, over.width()));
            float zoom = 1f + LENS_ZOOM * bubble.motion * share;
            Float had = magnified.get(tab);
            if (zoom < 1.0005f) {
                if (had != null) {
                    magnified.remove(tab);
                    tab.setAnimationMatrix(null);
                }
                continue;
            }
            if (had != null && Math.abs(had - zoom) < 0.0005f) continue;
            magnified.put(tab, zoom);
            lens.setScale(zoom, zoom, width / 2f, tab.getHeight() / 2f);
            tab.setAnimationMatrix(lens);
        }
        bubble.magnifying = !magnified.isEmpty();
    }

    /** Every tab the lens magnified back to its own size. */
    private void unmagnify() {
        bubble.magnifying = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        if (magnified.isEmpty()) return;
        for (View tab : magnified.keySet()) tab.setAnimationMatrix(null);
        magnified.clear();
    }

    /** Whether the rim and the shadow are on [bar] now, for a test. */
    boolean isOn(View bar) {
        return this.bar.get() == bar && rim.getCallback() != null && shadow.getCallback() != null;
    }

    /** Whether the bubble is over a tab in [row] now, for a test. */
    boolean bubbleIn(View row) {
        return this.row.get() == row && bubble.getCallback() != null && !bubble.to.isEmpty();
    }

    /** [t], 0 to 1 and held there, eased out. */
    static float ease(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        float rest = 1f - t;
        return 1f - rest * rest * rest;
    }

    /** Whether [box] is exactly [target]. */
    static boolean same(RectF box, Rect target) {
        return box.left == target.left && box.top == target.top && box.right == target.right && box.bottom == target.bottom;
    }

    /** A paint's top-to-bottom gradient from [top] to [bottom], made again only when its box moved. */
    static final class Gradient {
        private float top = Float.NaN;
        private float bottom = Float.NaN;

        void on(Paint paint, float top, float bottom, int from, int to) {
            if (top == this.top && bottom == this.bottom) return;
            this.top = top;
            this.bottom = bottom;
            paint.setShader(new LinearGradient(0, top, 0, bottom, from, to, Shader.TileMode.CLAMP));
        }
    }

    /** Strokes the edge of [round], with round ends, in [width] px with [paint], kept inside [round]. */
    static void stroke(Canvas canvas, RectF round, Paint paint, float width, RectF scratch) {
        paint.setStrokeWidth(width);
        float inset = width / 2f;
        scratch.set(round);
        scratch.inset(inset, inset);
        float radius = scratch.height() / 2f;
        canvas.drawRoundRect(scratch, radius, radius, paint);
    }

    /** The light along the pill's edge, in the bar's coordinates. */
    static final class Rim extends Drawable {
        final Rect pill = new Rect();
        float density = 1f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Gradient light = new Gradient();
        private final RectF round = new RectF();
        private final RectF inner = new RectF();
        private int alpha = 255;

        Rim() {
            paint.setStyle(Paint.Style.STROKE);
        }

        @Override
        public void draw(Canvas canvas) {
            if (pill.isEmpty()) return;
            round.set(pill);
            light.on(paint, round.top, round.bottom, RIM_TOP, RIM_BOTTOM);
            paint.setAlpha(alpha);
            stroke(canvas, round, paint, RIM_DP * density, inner);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** The soft shadow around the pill, in the parent's coordinates, with the pill itself left clear. */
    static final class Shadow extends Drawable {
        /** Where the pill shows in the parent, its round ends' radius and how much of the bar shows, 0 to 255. */
        final RectF box = new RectF();
        float radius;
        int shown = 255;
        float density = 1f;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path pill = new Path();
        private final RectF dropped = new RectF();
        private float blurred;
        private int alpha = 255;

        @Override
        public void draw(Canvas canvas) {
            if (box.isEmpty() || shown <= 0) return;
            float blur = SHADOW_DP * density;
            if (blurred != blur) {
                paint.setMaskFilter(new BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL));
                blurred = blur;
            }
            paint.setColor(SHADOW_COLOR);
            paint.setAlpha((SHADOW_COLOR >>> 24) * shown / 255 * alpha / 255);
            pill.reset();
            pill.addRoundRect(box, radius, radius, Path.Direction.CW);
            dropped.set(box);
            dropped.offset(0, SHADOW_DROP_DP * density);
            int saved = canvas.save();
            canvas.clipOutPath(pill);
            canvas.drawRoundRect(dropped, radius, radius, paint);
            canvas.restoreToCount(saved);
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * The glass bubble over the selected tab, in the row's coordinates: the spot's colour, a sheen
     * and the rim, with ends as round as it is tall. [to] is where it goes, [from] where its slide
     * started, [drawn] where the last frame put it and [parked] where it was when it was put away
     * with no tab picked.
     */
    static final class Bubble extends Drawable {
        final RectF from = new RectF();
        final RectF to = new RectF();
        final RectF drawn = new RectF();
        final RectF parked = new RectF();
        boolean sliding;
        /**
         * How far into the swing of its slide it is (#640): 0 at rest and at either end, 1 halfway,
         * where it's drawn out most and magnifies most.
         */
        float motion;
        /** Whether tabs under it are magnified, so it asks for one more frame after it lands to let them go. */
        boolean magnifying;
        /** When the slide started, how long it takes in ms, and when it was put away, on the uptime clock. */
        long started;
        long length = SLIDE_MS;
        long parkedAt;
        private long lastFrame;
        float density = 1f;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Gradient sheenLight = new Gradient();
        private final Gradient rimLight = new Gradient();
        private final RectF inner = new RectF();
        private int alpha = 255;

        Bubble() {
            rim.setStyle(Paint.Style.STROKE);
        }

        /** Whether it's on its way to, or sits over, [target]. */
        boolean isAt(Rect target) {
            return same(to, target);
        }

        /**
         * Sends it to [target] from [now], over {@link #SLIDE_MS} times the phone's animation
         * [scale]: a slide from where it is, or from where it was put away up to {@link #PARK_MS}
         * before, and at once when it's new, already there, or the scale is 0.
         */
        void moveTo(Rect target, long now, float scale) {
            if (isAt(target)) return;
            RectF start = !to.isEmpty() ? (drawn.isEmpty() ? to : drawn)
                    : !parked.isEmpty() && now - parkedAt <= PARK_MS ? parked : null;
            long length = Math.round(SLIDE_MS * scale);
            if (start == null || length <= 0 || same(start, target)) {
                to.set(target);
                drawn.set(to);
                sliding = false;
                motion = 0f;
            } else {
                from.set(start);
                to.set(target);
                this.length = length;
                sliding = true;
                started = now;
                lastFrame = now;
            }
            parked.setEmpty();
            invalidateSelf();
        }

        /** Empties it, slide and all. Where it was put away stays, until {@link #unpark}. */
        void hide() {
            to.setEmpty();
            drawn.setEmpty();
            sliding = false;
            motion = 0f;
            invalidateSelf();
        }

        /** Keeps where it is drawn, as it's put away at [now]. */
        void park(long now) {
            if (drawn.isEmpty()) return;
            parked.set(drawn);
            parkedAt = now;
        }

        /** Forgets where it was put away. */
        void unpark() {
            parked.setEmpty();
        }

        /**
         * Puts in [drawn] where it is at [now]. Its middle eases out from [from] to [to], so it starts
         * quick and slows as it lands, never past [to]. On the way each end runs ahead of or behind
         * the middle, most halfway, so it's drawn out along the way it goes, and it thins as much,
         * then it pulls back into its own shape as it lands (#640).
         */
        void place(long now) {
            if (!sliding) {
                drawn.set(to);
                motion = 0f;
                return;
            }
            // A long wait between frames (a busy main thread) carries the slide one frame on, so it isn't skipped.
            if (now - lastFrame > SLIDE_GAP_MS) started += now - lastFrame - FRAME_MS;
            lastFrame = now;
            float t = (now - started) / (float) length;
            if (t >= 1f) {
                sliding = false;
                drawn.set(to);
                motion = 0f;
                return;
            }
            float way = ease(t);
            motion = (float) Math.sin(Math.PI * way);
            float left = from.left + (to.left - from.left) * way;
            float right = from.right + (to.right - from.right) * way;
            float top = from.top + (to.top - from.top) * way;
            float bottom = from.bottom + (to.bottom - from.bottom) * way;
            float most = Math.min(Math.abs(to.centerX() - from.centerX()) * STRETCH_SHARE, (right - left) * STRETCH_MOST);
            float stretch = most * motion;
            float thin = most > 0f ? (bottom - top) * STRETCH_THIN * stretch / ((right - left) * STRETCH_MOST) / 2f : 0f;
            drawn.set(left - stretch, top + thin, right + stretch, bottom - thin);
        }

        @Override
        public void draw(Canvas canvas) {
            if (to.isEmpty()) return;
            place(SystemClock.uptimeMillis());
            float radius = drawn.height() / 2f;
            int color = RoundedTabBar.spotColor();
            fill.setColor(color);
            fill.setAlpha((color >>> 24) * alpha / 255);
            canvas.drawRoundRect(drawn, radius, radius, fill);
            sheenLight.on(sheen, drawn.top, drawn.centerY(), SHEEN_TOP, SHEEN_BOTTOM);
            sheen.setAlpha(alpha);
            canvas.drawRoundRect(drawn, radius, radius, sheen);
            rimLight.on(rim, drawn.top, drawn.bottom, RIM_TOP, RIM_BOTTOM);
            rim.setAlpha(alpha);
            stroke(canvas, drawn, rim, RIM_DP * density, inner);
            if (sliding || magnifying) invalidateSelf();
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            fill.setColorFilter(filter);
            sheen.setColorFilter(filter);
            rim.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
