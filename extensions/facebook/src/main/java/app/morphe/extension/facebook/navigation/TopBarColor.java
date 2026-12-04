/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.theme.MarkColors;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Top bar color (#671): a color of your own, or a fade from one color on the left to another on
 * the right, for the top bar on Home, the bar with the Facebook logo and the search and Messenger
 * buttons. The strip Facebook paints behind the status bar above it takes the same colors, so no
 * stripe of Facebook's color shows between them.
 *
 * <p>It rides See-through bars' frame on the main screen ({@link TranslucentBars.Bars}) and its
 * finder: the bar holding Facebook's NavigationBar, and in it each plain color background that
 * spans the bar along the top bar's own row (a fill, {@link TranslucentBars#fills}). Each such
 * ColorDrawable is swapped for a {@link Coat}, a ColorDrawable that keeps Facebook's color and
 * alpha as its own state and draws the picked colors at that alpha. Facebook's own
 * {@code setBackgroundColor} and anything that reads the fill as a ColorDrawable work on it as
 * before, and See-through bars scales its alpha the way it scales Facebook's fill, so the picked
 * color keeps the Bar opacity amount over the frost. With the tab bar at the top, only the row of
 * the top bar takes it, and the tab row keeps Facebook's. The icons and the logo are drawn over
 * the background, so they stay as Facebook draws them.
 *
 * <p>Only while Home shows. Blank, paused, settings not ready, another tab, or a fill Facebook
 * takes out of the bar, and the fill gets Facebook's own drawable back, with any color Facebook
 * set on the coat meanwhile.
 */
public final class TopBarColor {
    /** Counted each time a fill of the top bar gets the picked colors. */
    static final String PAINTED = "Top bar painted";
    /** Counted each time the strip behind the status bar gets them. */
    static final String STRIP_PAINTED = "Status bar strip painted";
    /** Counted each time the painted fills get Facebook's own back at once. */
    static final String GIVEN_BACK = "Top bar color given back";
    /** Counted once per screen when a top bar shows with no plain color fill to paint. */
    static final String NO_PLAIN_FILL = "Top bar with no plain color fill";

    private static final String FAMILY = FamilyNames.BOTTOM_TAB_BAR;

    private TopBarColor() {
    }

    /**
     * The colors [first] and [second], each blank or a code, give the top bar: one for a solid
     * color, two for a fade from left to right, or null for Facebook's own. A second color alone,
     * or the same one twice, is no fade.
     */
    @Nullable
    static int[] colours(@Nullable String first, @Nullable String second) {
        Integer one = MarkColors.colour(first);
        if (one == null) return null;
        Integer two = MarkColors.colour(second);
        return two == null || two.equals(one) ? new int[]{one} : new int[]{one, two};
    }

    /**
     * Draws [colours] over [box] on [canvas] at [alpha], with [brush]: one color plain, two as a
     * fade from the box's left edge to its right.
     */
    static void cover(Canvas canvas, Paint brush, int[] colours, Rect box, int alpha) {
        if (alpha <= 0 || box.isEmpty()) return;
        if (colours.length == 1) {
            brush.setShader(null);
            brush.setColor(colours[0]);
        } else {
            brush.setColor(0xFF000000);
            brush.setShader(new LinearGradient(box.left, 0, box.right, 0, colours[0], colours[1], Shader.TileMode.CLAMP));
        }
        brush.setAlpha(alpha);
        canvas.drawRect(box, brush);
    }

    /** The colors [drawn] paints, when it's a {@link Coat}, otherwise null. */
    @Nullable
    static int[] coloursOf(@Nullable Drawable drawn) {
        return drawn instanceof Coat ? ((Coat) drawn).colours : null;
    }

    /**
     * Facebook's plain fill with the picked colors drawn in its place. It is still a ColorDrawable:
     * Facebook's color and alpha are its own state, so {@code setBackgroundColor}, {@code setAlpha}
     * and a cast to ColorDrawable work as they did, and See-through bars reads and scales it the same
     * way. Only the drawing is the picked colors, at the alpha that state has.
     */
    static final class Coat extends ColorDrawable {
        /** The drawable Facebook set, which goes back when the coat comes off. */
        final ColorDrawable facebooks;
        /** The picked colors. */
        int[] colours;
        /** Whether Facebook set a color on the coat since it went on, which then goes back with it. */
        boolean recolored;
        /** The last frame of its window's bars it was painted on. */
        int frame;
        private final Paint brush = new Paint();
        private final Rect box = new Rect();
        @Nullable
        private Shader shader;
        @Nullable
        private int[] shaderColours;
        private int shaderLeft;
        private int shaderRight;

        Coat(ColorDrawable facebooks, int[] colours) {
            super(facebooks.getColor());
            this.facebooks = facebooks;
            this.colours = colours;
            // ColorDrawable's constructor sets the color through setColor, which isn't Facebook's.
            recolored = false;
            setBounds(facebooks.getBounds());
        }

        @Override
        public void setColor(int color) {
            super.setColor(color);
            recolored = true;
        }

        /** Draws [wanted] from now on. */
        void paint(int[] wanted) {
            if (wanted == colours) return;
            colours = wanted;
            invalidateSelf();
        }

        @Override
        public void draw(Canvas canvas) {
            int alpha = getAlpha();
            if (alpha == 0) return;
            box.set(getBounds());
            if (colours.length == 1) {
                brush.setShader(null);
                brush.setColor(colours[0]);
            } else {
                // The fade's shader is made again only when its width or colors change.
                if (shader == null || shaderColours != colours || shaderLeft != box.left || shaderRight != box.right) {
                    shader = new LinearGradient(box.left, 0, box.right, 0, colours[0], colours[1], Shader.TileMode.CLAMP);
                    shaderColours = colours;
                    shaderLeft = box.left;
                    shaderRight = box.right;
                }
                brush.setColor(0xFF000000);
                brush.setShader(shader);
            }
            brush.setAlpha(alpha);
            canvas.drawRect(box, brush);
        }
    }

    /** What could be wrapped, by the kind of drawable Facebook used, for the one-time report line. */
    private static String kind(@Nullable Drawable drawn) {
        return drawn == null ? "none" : drawn.getClass().getSimpleName();
    }

    /** One window's painted fills, asked by its bars as each frame draws. */
    static final class Painter {
        /** Each view wearing a coat, by the view. */
        final Map<View, Coat> coats = new IdentityHashMap<>();
        private final int[] at = new int[2];
        private int frame;
        @Nullable
        private String rawFirst;
        @Nullable
        private String rawSecond;
        @Nullable
        private int[] colours;
        /** Whether a fill was painted this frame, and whether a frame with none was reported. */
        private boolean paintedNow;
        private boolean describedNoFill;
        private boolean bound;

        /**
         * The picked colors now, or null for Facebook's own: blank, paused or settings not ready.
         * The codes are parsed again only when the saved text changes, so a frame parses nothing.
         */
        @Nullable
        int[] wanted() {
            if (!Utils.settingsReady()) return null;
            String first = Settings.TOP_BAR_COLOR.get();
            String second = Settings.TOP_BAR_SECOND_COLOR.get();
            if (!first.equals(rawFirst) || !second.equals(rawSecond)) {
                rawFirst = first;
                rawSecond = second;
                colours = colours(first, second);
            }
            return colours;
        }

        /** A new frame. */
        void begin() {
            frame++;
            paintedNow = false;
        }

        /**
         * Paints each plain fill in [view] and under it, down to {@link TranslucentBars#MAX_DEPTH},
         * that spans [bar], whose rows are [row] pixels tall, and lies along [topBar]'s own row,
         * with [colours]. [bars] gives back See-through bars' alpha on a fill before it's coated.
         */
        void paint(View view, View bar, int row, View topBar, int[] colours, TranslucentBars.Bars bars, int depth) {
            if (view.getVisibility() != View.VISIBLE) return;
            Drawable background = view.getBackground();
            if (TranslucentBars.fills(view, background, bar, row) && along(view, topBar)) {
                coat(view, background, colours, bars);
            }
            if (depth < TranslucentBars.MAX_DEPTH && view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    paint(group.getChildAt(i), bar, row, topBar, colours, bars, depth + 1);
                }
            }
        }

        /** Whether [view] runs along [topBar]'s row, where it lies in the window, slid or not. */
        private boolean along(View view, View topBar) {
            topBar.getLocationInWindow(at);
            int top = at[1];
            int bottom = top + topBar.getHeight();
            view.getLocationInWindow(at);
            return at[1] < bottom && at[1] + view.getHeight() > top;
        }

        /**
         * Paints the strip Facebook paints behind the status bar over [window], [inset] tall (#507),
         * and the window's own status bar background where Facebook colors that instead.
         */
        void strip(View window, int inset, int[] colours, TranslucentBars.Bars bars) {
            View strip = bars.stripNow(window, inset);
            if (strip != null && coat(strip, strip.getBackground(), colours, bars)) {
                HookStatus.counted(FAMILY, STRIP_PAINTED);
                Logger.printDebug(() -> "Top bar color: painting the status bar strip");
            }
            View behind = window.getRootView().findViewById(android.R.id.statusBarBackground);
            if (behind != null && behind.getVisibility() == View.VISIBLE && behind.getWidth() > 0
                    && coat(behind, behind.getBackground(), colours, bars)) {
                HookStatus.counted(FAMILY, STRIP_PAINTED);
                Logger.printDebug(() -> "Top bar color: painting the window's status bar background");
            }
        }

        /**
         * Puts a coat of [colours] on [view], whose background is [background], or keeps the one it
         * has. Answers whether a new coat went on. A background that isn't a plain color, or is one
         * with no alpha, stays Facebook's.
         */
        private boolean coat(View view, @Nullable Drawable background, int[] colours, TranslucentBars.Bars bars) {
            if (background instanceof Coat && coats.get(view) == background) {
                Coat worn = (Coat) background;
                worn.paint(colours);
                worn.frame = frame;
                paintedNow = true;
                return false;
            }
            if (!(background instanceof ColorDrawable) || background instanceof Coat) return false;
            ColorDrawable facebooks = (ColorDrawable) background;
            // Facebook's own alpha first, so the coat starts from it and See-through bars scales the
            // coat. A strip's fill is clear under its frost until then (#671).
            bars.forget(facebooks);
            if (Color.alpha(facebooks.getColor()) == 0) return false;
            Coat coat = new Coat(facebooks, colours);
            coat.frame = frame;
            Coat old = coats.put(view, coat);
            if (old != null) bars.forget(old);
            view.setBackground(coat);
            paintedNow = true;
            if (!bound) {
                bound = true;
                HookStatus.bound(FAMILY, "top bar color");
            }
            HookStatus.counted(FAMILY, PAINTED);
            return true;
        }

        /**
         * After a frame: each coat on a view not painted this frame comes off. [topBar], the top bar
         * on screen this frame or null, with no fill painted is said once, by the kinds of
         * background found.
         */
        void finish(@Nullable View topBar, TranslucentBars.Bars bars) {
            if (topBar != null && !paintedNow && !describedNoFill) {
                describedNoFill = true;
                HookStatus.counted(FAMILY, NO_PLAIN_FILL);
                View holder = topBar.getParent() instanceof View ? (View) topBar.getParent() : null;
                Logger.printDebug(() -> "Top bar color: no plain color fill along the top bar. Its background "
                        + kind(topBar.getBackground()) + ", its holder's " + (holder == null ? "none" : kind(holder.getBackground())));
            }
            if (coats.isEmpty()) return;
            Iterator<Map.Entry<View, Coat>> each = coats.entrySet().iterator();
            while (each.hasNext()) {
                Map.Entry<View, Coat> entry = each.next();
                if (entry.getValue().frame == frame) continue;
                takeOff(entry.getKey(), entry.getValue(), bars);
                each.remove();
            }
        }

        /** Every coat comes off. */
        void giveBack(TranslucentBars.Bars bars) {
            if (coats.isEmpty()) return;
            for (Map.Entry<View, Coat> entry : coats.entrySet()) takeOff(entry.getKey(), entry.getValue(), bars);
            coats.clear();
            HookStatus.counted(FAMILY, GIVEN_BACK);
            Logger.printDebug(() -> "Top bar color: gave the top bar back");
        }

        /**
         * Facebook's drawable back on [view] in place of [coat], with the color Facebook set on the
         * coat meanwhile, unless Facebook put another background there since.
         */
        private static void takeOff(View view, Coat coat, TranslucentBars.Bars bars) {
            bars.forget(coat);
            if (view.getBackground() != coat) return;
            // As View.setBackgroundColor does, on a state of its own.
            if (coat.recolored) ((ColorDrawable) coat.facebooks.mutate()).setColor(coat.getColor());
            view.setBackground(coat.facebooks);
        }
    }
}
