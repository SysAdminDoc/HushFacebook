/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.inspector.WindowInspector;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.misc.WindowsAbove;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Frosted post menu (#641): a post's three-dot sheet turns to frosted glass, the screen behind it
 * blurred under a see-through coat of the sheet's own colour, so it follows dark mode and light.
 *
 * <p>The sheet is a dialog window of its own over the screen's: a full-screen see-through window
 * whose scrim holds the sheet, a view along the bottom with the grab handle and the rows. A window
 * can't blur another, so once the post menu's hook has sorted a sheet's rows
 * ({@link app.morphe.extension.facebook.misc.PostMenuItems#arrange}) this waits for the window the
 * screen opens next, copies the screen's own window under it small (PixelCopy), blurs the copy once
 * and draws it as the sheet's background, lined up with the screen as the sheet slides up or is
 * dragged, under Facebook's colour at the bars' opacity. The menu holds the screen still while it's
 * open, so one copy is enough. Facebook's scrim keeps darkening the rest of the screen.
 *
 * <p>588's sheet has no background at all (S22, 2026-12-02): its frame (X.0CYW, a FrameLayout)
 * fills itself in its own dispatchDraw with the colour in its one int field, inside round corners
 * it keeps in a float[8]. The frost reads that fill and keeps the field empty ({@link Painted}), and
 * solid cards inside the sheet, like light mode's grey ones, get the coat's opacity too.
 */
public final class GlassSheet {
    /** Counted each time a post menu sheet gets its frost. */
    static final String FROSTED = "Post menu sheet frosted";
    /** Counted each time no sheet showed in time after a post menu's rows were sorted. */
    static final String NO_SHEET = "Post menu sheet not found";
    /** Counted each time Android couldn't copy the screen under a sheet. */
    static final String NO_COPY = "Screen under the post menu not copied";

    /** How long after the rows are sorted the sheet's window can take to show and lay itself out. */
    static final long WAIT_MS = 1500;
    /** How often it looks for the window meanwhile. */
    static final long STEP_MS = 50;
    /** How many times smaller the screen is copied. The blur takes the detail out anyway. */
    static final int SCALE = 8;
    /** The least of its window's width a sheet takes. */
    static final float MIN_WIDTH = 0.9f;
    /** The most of its window's height a sheet takes; taller is a page, not a sheet. */
    static final float MAX_HEIGHT = 0.9f;
    /** The least of its window's height a sheet takes; a bar along the bottom is thinner. */
    static final float MIN_HEIGHT = 0.1f;
    /** How low a sheet's bottom sits, of its window's height, at least. */
    static final float MIN_BOTTOM = 0.8f;
    /** The least alpha of a colour that counts as the sheet's own fill. */
    static final int OPAQUE = 0xE0;
    /** How far below the window's root a sheet can sit. Main's is four down. */
    static final int MAX_DEPTH = 10;
    /** How far inside the sheet the view that paints its colour can sit. */
    static final int FILL_DEPTH = 3;
    /** How many passes of a box blur make the frost; three come close to a true blur. */
    static final int PASSES = 3;
    /** How far inside the sheet a card with a solid colour can sit; 588's rows are about ten down. */
    static final int CARD_DEPTH = 20;

    private static final String FAMILY = FamilyNames.POST_MENU_ITEMS;

    /** The windows already frosted, so a sheet that lays itself out again isn't frosted twice. Main thread only. */
    private static final Set<View> FROSTED_WINDOWS = Collections.newSetFromMap(new WeakHashMap<>());

    /** Per view class, the fills its own draw paints from a field, most derived class first. */
    private static final Map<Class<?>, List<Painted>> PAINTERS = new HashMap<>();

    /** Until when a sheet is due, by the uptime clock, or -1 with none due. Main thread only. */
    private static long dueUntil = -1;

    private GlassSheet() {
    }

    /** Whether the switch is on and this Android can copy one window and list the app's windows. */
    public static boolean on() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Utils.settingsReady()
                && Settings.FROSTED_POST_MENU.get();
    }

    /**
     * Called each time the post menu hook has sorted a sheet's rows, before Facebook shows it. Looks
     * for its window from the main thread until it shows. Never throws.
     */
    public static void menuSorted() {
        try {
            if (!on()) return;
            Utils.runOnMainThread(() -> {
                boolean looking = dueUntil >= 0;
                dueUntil = SystemClock.uptimeMillis() + WAIT_MS;
                if (!looking) look();
            });
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "frosted post menu", failure);
        }
    }

    /** Looks for the sheet's window once, and again after {@link #STEP_MS} until it's found or late. */
    private static void look() {
        try {
            if (dueUntil < 0) return;
            if (SystemClock.uptimeMillis() > dueUntil) {
                dueUntil = -1;
                HookStatus.counted(FAMILY, NO_SHEET);
                Logger.printDebug(() -> "Frosted post menu: no sheet showed" + topWindowFor());
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && frostTopWindow()) {
                dueUntil = -1;
                return;
            }
        } catch (Throwable failure) {
            dueUntil = -1;
            HookStatus.threw(FAMILY, "frosted post menu", failure);
            return;
        }
        Utils.runOnMainThreadDelayed(GlassSheet::look, STEP_MS);
    }

    /** The top window's tree, for the debug log, or nothing with Debug logging off. */
    private static String topWindowFor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "";
        List<View> roots = WindowInspector.getGlobalWindowViews();
        return roots.isEmpty() ? "" : ", top window:\n" + describe(roots.get(roots.size() - 1), 16, 120);
    }

    /**
     * Frosts the sheet in the app's top window when that window is a sheet's, over one of the app's
     * screens. Answers whether it's done with this sheet: frosted, or already frosted.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static boolean frostTopWindow() {
        List<View> roots = WindowInspector.getGlobalWindowViews();
        for (int i = roots.size() - 1; i >= 0; i--) {
            View root = roots.get(i);
            if (root.getVisibility() != View.VISIBLE || root.getWidth() <= 0 || root.getHeight() <= 0) continue;
            Activity activity = WindowsAbove.activityOf(root.getContext());
            if (activity == null) continue;
            Window window = activity.getWindow();
            View decor = window == null ? null : window.peekDecorView();
            // The screen's own window on top: the sheet's isn't up yet.
            if (decor == null || root == decor) return false;
            if (FROSTED_WINDOWS.contains(root)) return true;
            Sheet sheet = sheetIn(root);
            if (sheet == null) return false;
            FROSTED_WINDOWS.add(root);
            copyAndFrost(window, decor, root, sheet);
            return true;
        }
        return false;
    }

    /** Copies [window], the screen under the sheet, small, then blurs the copy and frosts [sheet] with it. */
    private static void copyAndFrost(Window window, View decor, View root, Sheet sheet) {
        int width = Math.max(1, decor.getWidth() / SCALE);
        int height = Math.max(1, decor.getHeight() / SCALE);
        Bitmap copy = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        float density = sheet.view.getResources().getDisplayMetrics().density;
        int radius = Math.round(TranslucentBars.frostRadius(density) / SCALE);
        View bar = barUnder(root, sheet);
        PixelCopy.request(window, copy, result -> {
            try {
                if (result != PixelCopy.SUCCESS) {
                    HookStatus.counted(FAMILY, NO_COPY);
                    Logger.printDebug(() -> "Frosted post menu: the screen under the sheet wasn't copied, " + result);
                    return;
                }
                blur(copy, radius);
                int kept = TranslucentBars.keptAlpha(true);
                Glass glass = frost(sheet, decor, copy, kept);
                root.getViewTreeObserver().addOnPreDrawListener(glass);
                if (bar != null) frostBar(bar, decor, copy, kept);
                HookStatus.counted(FAMILY, FROSTED);
                Logger.printDebug(() -> "Frosted post menu: " + box(sheet.view) + " frosted, its colour #"
                        + Integer.toHexString(sheet.colour) + " from " + box(sheet.fill) + " ("
                        + (sheet.painted != null ? "its own draw, " + sheet.fill.getClass().getName() + "."
                                + sheet.painted.colour.getName() + (glass.radii != null ? ", round corners" : "")
                                : sheet.drawn == null ? "none" : sheet.drawn.getClass().getName())
                        + "), " + glass.cards + " cards inside coated, blur "
                        + radius + " px of a " + copy.getWidth() + "x" + copy.getHeight() + " copy"
                        + (bar != null ? ", the bar under it " + box(bar) + " too" : ", no bar under it")
                        + ", the sheet:\n" + describe(sheet.view, 14, 80));
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "frosted post menu", failure);
            }
        }, new Handler(Looper.getMainLooper()));
    }

    /**
     * A post menu's sheet: the view along the bottom of its window, and the view that paints its
     * colour, with a background ([drawn]) or in its own draw ([painted]).
     */
    static final class Sheet {
        final View view;
        final View fill;
        @Nullable
        final Drawable drawn;
        final int colour;
        @Nullable
        final Painted painted;

        Sheet(View view, View fill, Drawable drawn, int colour) {
            this(view, fill, drawn, colour, null);
        }

        Sheet(View view, View fill, @Nullable Drawable drawn, int colour, @Nullable Painted painted) {
            this.view = view;
            this.fill = fill;
            this.drawn = drawn;
            this.colour = colour;
            this.painted = painted;
        }
    }

    /**
     * A fill a view of Facebook's paints in its own draw, from a field rather than a background:
     * the one int field of a class of the view's that declares dispatchDraw or onDraw, and that
     * class's float[8] field, the round corners it clips the fill to, when it has one. 588's sheet
     * frame (X.0CYW) is one: drawColor(A00) inside the corners in A07.
     */
    static final class Painted {
        final Field colour;
        @Nullable
        final Field corners;

        Painted(Field colour, @Nullable Field corners) {
            this.colour = colour;
            this.corners = corners;
        }

        /** The colour [view] fills with now, or 0 when it can't be read. */
        int colourIn(View view) {
            try {
                return colour.getInt(view);
            } catch (Throwable unreadable) {
                return 0;
            }
        }

        /** The corners [view] rounds its fill with, eight radii from the top left, or null for square ones. */
        @Nullable
        float[] radiiIn(View view) {
            if (corners == null) return null;
            try {
                float[] radii = (float[]) corners.get(view);
                if (radii == null || radii.length != 8) return null;
                for (float radius : radii) if (radius > 0) return radii.clone();
            } catch (Throwable unreadable) {
                // Square corners, then.
            }
            return null;
        }
    }

    /** How [view] paints a solid fill in its own draw, when it does just now, or null. */
    @Nullable
    static Painted paintedFill(View view) {
        for (Painted painted : paintersOf(view.getClass())) {
            if (Color.alpha(painted.colourIn(view)) >= OPAQUE) return painted;
        }
        return null;
    }

    private static List<Painted> paintersOf(Class<?> type) {
        synchronized (PAINTERS) {
            List<Painted> known = PAINTERS.get(type);
            if (known != null) return known;
        }
        List<Painted> found = new ArrayList<>();
        try {
            for (Class<?> at = type; at != null && !framework(at); at = at.getSuperclass()) {
                if (!drawsItself(at)) continue;
                Field colour = null;
                Field corners = null;
                int ints = 0;
                for (Field field : at.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers())) continue;
                    if (field.getType() == int.class) {
                        ints++;
                        colour = field;
                    } else if (field.getType() == float[].class && corners == null) {
                        corners = field;
                    }
                }
                if (ints != 1) continue;
                colour.setAccessible(true);
                if (corners != null) corners.setAccessible(true);
                found.add(new Painted(colour, corners));
            }
        } catch (Throwable unreadable) {
            // A class that can't be read paints nothing this knows of.
        }
        synchronized (PAINTERS) {
            PAINTERS.put(type, found);
        }
        return found;
    }

    /** Whether [type] itself declares dispatchDraw or onDraw. */
    private static boolean drawsItself(Class<?> type) {
        for (String name : new String[]{"dispatchDraw", "onDraw"}) {
            try {
                type.getDeclaredMethod(name, Canvas.class);
                return true;
            } catch (Throwable none) {
                // Not this one.
            }
        }
        return false;
    }

    /** Whether [type] is Android's, Java's or Litho's own, whose fields this never reads. */
    private static boolean framework(Class<?> type) {
        String name = type.getName();
        return name.startsWith("android.") || name.startsWith("androidx.") || name.startsWith("java.")
                || name.startsWith("com.facebook.litho.") || name.startsWith("com.google.android.material.");
    }

    /**
     * Puts solid colours views inside [sheet] paint behind its rows, such as light mode's grey
     * cards, at [kept] of 255 too, so the frost shows through them as well. Only views at least
     * half the sheet's width, so icons and pictures stay as they are. Answers how many.
     */
    static int coatCards(Sheet sheet, int kept) {
        int coated = 0;
        int width = sheet.view.getWidth();
        ArrayDeque<View> level = new ArrayDeque<>();
        level.add(sheet.view);
        for (int depth = 0; depth <= CARD_DEPTH && !level.isEmpty(); depth++) {
            ArrayDeque<View> next = new ArrayDeque<>();
            for (View view : level) {
                if (view.getVisibility() != View.VISIBLE) continue;
                Drawable drawn = view.getBackground();
                if (view != sheet.view && view != sheet.fill && drawn != null && !(drawn instanceof Glass)
                        && view.getWidth() * 2 >= width && Color.alpha(colourOf(drawn)) >= OPAQUE) {
                    drawn.mutate().setAlpha(kept);
                    coated++;
                }
                if (view instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) view;
                    for (int i = 0; i < group.getChildCount(); i++) next.add(group.getChildAt(i));
                }
            }
            level = next;
        }
        return coated;
    }

    /**
     * The sheet in the window whose root is [root]: the highest view of the window's content at
     * least {@link #MIN_WIDTH} of the window's width and between {@link #MIN_HEIGHT} and
     * {@link #MAX_HEIGHT} of its height, reaching down to {@link #MIN_BOTTOM} of it or lower, that
     * paints a solid colour or holds a view that does across it, by where the views are laid out,
     * so a sheet still sliding up counts. Null with none. The window's own bar backgrounds sit
     * beside its content and never count: on the S22 the navigation bar's, a solid strip along the
     * bottom one level under the root, was frosted in place of the sheet five levels down (#641).
     */
    @Nullable
    static Sheet sheetIn(View root) {
        int width = root.getWidth();
        int height = root.getHeight();
        if (width <= 0 || height <= 0) return null;
        View content = root.findViewById(android.R.id.content);
        ArrayDeque<View> level = new ArrayDeque<>();
        level.add(content != null ? content : root);
        for (int depth = 0; depth <= MAX_DEPTH && !level.isEmpty(); depth++) {
            ArrayDeque<View> next = new ArrayDeque<>();
            for (View view : level) {
                if (view != root && view.getVisibility() == View.VISIBLE && !barBackground(view)
                        && view.getWidth() >= width * MIN_WIDTH && view.getHeight() >= height * MIN_HEIGHT
                        && view.getHeight() <= height * MAX_HEIGHT
                        && laidOutTop(view, root) + view.getHeight() >= height * MIN_BOTTOM) {
                    Sheet sheet = filled(view);
                    if (sheet != null) return sheet;
                }
                if (view instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) view;
                    for (int i = 0; i < group.getChildCount(); i++) next.add(group.getChildAt(i));
                }
            }
            level = next;
        }
        return null;
    }

    /** [view] as a sheet when it, or a view inside it that spans it, paints a solid colour. */
    @Nullable
    private static Sheet filled(View view) {
        ArrayDeque<View> level = new ArrayDeque<>();
        level.add(view);
        for (int depth = 0; depth <= FILL_DEPTH && !level.isEmpty(); depth++) {
            ArrayDeque<View> next = new ArrayDeque<>();
            for (View inside : level) {
                if (inside.getVisibility() != View.VISIBLE) continue;
                if (spans(inside, view)) {
                    Drawable drawn = inside.getBackground();
                    int colour = colourOf(drawn);
                    if (colour == 0 && drawn != null) colour = sampled(drawn, inside.getWidth(), inside.getHeight());
                    if (Color.alpha(colour) >= OPAQUE) return new Sheet(view, inside, drawn, colour);
                    Painted painted = paintedFill(inside);
                    if (painted != null) return new Sheet(view, inside, null, painted.colourIn(inside), painted);
                }
                if (inside instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) inside;
                    for (int i = 0; i < group.getChildCount(); i++) next.add(group.getChildAt(i));
                }
            }
            level = next;
        }
        return null;
    }

    /** Whether [view] is one of the views Android paints a window's status or navigation bar colour with. */
    private static boolean barBackground(View view) {
        int id = view.getId();
        return id == android.R.id.navigationBarBackground || id == android.R.id.statusBarBackground;
    }

    /**
     * The view painting the window's navigation bar colour right under [sheet] along the bottom of
     * the window, beside the window's content, when it paints a plain solid colour: it gets the
     * frost too, so the glass reaches the screen's edge (S22: [0,2274][1080,2316] under a sheet
     * ending at 2274). Only a plain colour: Android paints it again whenever the bars change, a
     * plain colour by replacing whatever is there, but a divider's layers by reading them back as
     * layers. Null with none.
     */
    @Nullable
    static View barUnder(View root, Sheet sheet) {
        if (!(root instanceof ViewGroup)) return null;
        int bottom = laidOutTop(sheet.view, root) + sheet.view.getHeight();
        ViewGroup window = (ViewGroup) root;
        for (int i = 0; i < window.getChildCount(); i++) {
            View bar = window.getChildAt(i);
            if (bar instanceof ViewGroup || bar.getVisibility() != View.VISIBLE) continue;
            Drawable drawn = bar.getBackground();
            if (!(drawn instanceof ColorDrawable) || Color.alpha(((ColorDrawable) drawn).getColor()) < OPAQUE) continue;
            if (bar.getWidth() < root.getWidth() * MIN_WIDTH || bar.getBottom() != root.getHeight()) continue;
            if (Math.abs(bar.getTop() - bottom) <= 1) return bar;
        }
        return null;
    }

    /** Gives [bar], the navigation bar's colour under a frosted sheet, the same frost under its own colour. */
    static Glass frostBar(View bar, View screen, Bitmap copy, int kept) {
        int colour = ((ColorDrawable) bar.getBackground()).getColor();
        Glass glass = new Glass(bar, screen, copy, new ColorDrawable(colour), kept, null);
        bar.setBackground(glass);
        return glass;
    }

    /**
     * The colour a drawable this can't read by its type paints across its middle: drawn small, at
     * [width] x [height] over {@link #SCALE}, and read at four points that have to agree. 0 when
     * they don't, or it can't be drawn. Its bounds are put back after.
     */
    static int sampled(Drawable drawn, int width, int height) {
        int w = Math.min(256, Math.max(8, width / SCALE));
        int h = Math.min(256, Math.max(8, height / SCALE));
        Rect was = drawn.copyBounds();
        Bitmap small = null;
        try {
            small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            drawn.setBounds(0, 0, w, h);
            drawn.draw(new Canvas(small));
            int colour = small.getPixel(w / 2, h / 2);
            if (small.getPixel(w / 4, h / 2) != colour || small.getPixel(3 * w / 4, h / 2) != colour
                    || small.getPixel(w / 2, 3 * h / 4) != colour) return 0;
            return colour;
        } catch (Throwable unreadable) {
            return 0;
        } finally {
            drawn.setBounds(was);
            if (small != null) small.recycle();
        }
    }

    /** Whether [inside] covers most of [sheet]: nearly all its width and over half its height. */
    private static boolean spans(View inside, View sheet) {
        return inside == sheet || (inside.getWidth() >= sheet.getWidth() * MIN_WIDTH
                && inside.getHeight() * 2 > sheet.getHeight());
    }

    /** Where [view] is laid out below the top of [root], its ancestor, leaving out any slide. */
    static int laidOutTop(View view, View root) {
        int top = 0;
        View at = view;
        for (int depth = 0; at != null && at != root && depth <= MAX_DEPTH + 1; depth++) {
            top += at.getTop();
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        return top;
    }

    /**
     * The solid colour [drawn] fills with, or 0 when it isn't one this can read: a plain colour, a
     * shape's fill, the top solid layer of a list of layers, or what a wrapper wraps.
     */
    static int colourOf(@Nullable Drawable drawn) {
        return colourOf(drawn, 0);
    }

    private static int colourOf(@Nullable Drawable drawn, int depth) {
        if (drawn == null || depth > 4) return 0;
        if (drawn instanceof ColorDrawable) return ((ColorDrawable) drawn).getColor();
        if (drawn instanceof GradientDrawable) {
            ColorStateList fill = ((GradientDrawable) drawn).getColor();
            if (fill == null) return 0;
            int colour = fill.getColorForState(drawn.getState(), fill.getDefaultColor());
            return Color.argb(Color.alpha(colour) * drawn.getAlpha() / 255, Color.red(colour), Color.green(colour), Color.blue(colour));
        }
        if (drawn instanceof LayerDrawable) {
            LayerDrawable layers = (LayerDrawable) drawn;
            for (int i = layers.getNumberOfLayers() - 1; i >= 0; i--) {
                int colour = colourOf(layers.getDrawable(i), depth + 1);
                if (Color.alpha(colour) >= OPAQUE) return colour;
            }
            return 0;
        }
        if (drawn instanceof DrawableWrapper) return colourOf(((DrawableWrapper) drawn).getDrawable(), depth + 1);
        if (drawn instanceof DrawableContainer) return colourOf(drawn.getCurrent(), depth + 1);
        return 0;
    }

    /**
     * Gives [sheet] its frost: [copy], the screen under it at {@link #SCALE} times smaller and already
     * blurred, drawn where the screen sits, under the sheet's colour at [kept] of 255. The view that
     * painted the colour inside the sheet stops painting it, so the frost shows through it, and
     * solid cards inside get the same see-through coat.
     */
    static Glass frost(Sheet sheet, View screen, Bitmap copy, int kept) {
        Glass glass;
        if (sheet.painted != null) {
            // A fill drawn from a field: the frost takes over its colour and corners, and the
            // field stays empty from here on, so Facebook's own draw paints nothing over it.
            glass = new Glass(sheet.view, screen, copy, new ColorDrawable(sheet.colour), kept,
                    sheet.painted.radiiIn(sheet.fill));
            glass.keepClear(sheet.fill, sheet.painted);
        } else {
            // A copy of what painted the colour keeps its shape. Without one, the sheet's own
            // background can serve, as it leaves the sheet for the frost; failing that, the plain colour.
            Drawable coat = sheet.drawn != null && sheet.drawn.getConstantState() != null
                    ? sheet.drawn.getConstantState().newDrawable(sheet.view.getResources()).mutate()
                    : sheet.fill == sheet.view && sheet.drawn != null ? sheet.drawn : new ColorDrawable(sheet.colour);
            glass = new Glass(sheet.view, screen, copy, coat, kept, radiiOf(sheet.drawn));
            if (sheet.fill != sheet.view) {
                Drawable own = sheet.fill.getBackground();
                if (own != null) own.mutate().setAlpha(0);
            }
        }
        glass.cards = coatCards(sheet, kept);
        sheet.view.setBackground(glass);
        return glass;
    }

    /** The round corners [drawn] draws, eight radii from the top left, or null for square ones. */
    @Nullable
    static float[] radiiOf(@Nullable Drawable drawn) {
        if (!(drawn instanceof GradientDrawable)) return null;
        GradientDrawable shape = (GradientDrawable) drawn;
        float[] radii = null;
        try {
            radii = shape.getCornerRadii();
        } catch (NullPointerException none) {
            // Set with one radius for every corner, or none at all.
        }
        if (radii != null && radii.length == 8) return radii;
        float radius = shape.getCornerRadius();
        if (radius <= 0) return null;
        return new float[]{radius, radius, radius, radius, radius, radius, radius, radius};
    }

    /**
     * The frost behind a sheet: a blurred copy of the screen, drawn where the screen is so it stays
     * lined up as the sheet moves, inside the sheet's round corners, under the sheet's colour. A
     * coat whose corners this can't read by its type cuts the frost to its own shape instead.
     */
    static final class Glass extends Drawable implements ViewTreeObserver.OnPreDrawListener {
        final View sheet;
        final View screen;
        final Bitmap copy;
        final Drawable coat;
        @Nullable
        final float[] radii;
        private final int kept;
        /** Whether the coat's own shape, drawn whole, cuts the frost: a coat of unknown shape. */
        private final boolean shaped;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint cut = new Paint();
        private final Path corners = new Path();
        private final RectF area = new RectF();
        private final int[] sheetAt = new int[2];
        private final int[] screenAt = new int[2];
        /** Where the sheet was on the screen at the last frame, to tell when it moved. */
        private int lastX = Integer.MIN_VALUE;
        private int lastY = Integer.MIN_VALUE;
        /** The view whose own draw painted the sheet's colour from [painted], kept empty each frame. */
        @Nullable
        private View painter;
        @Nullable
        private Painted painted;
        /** For the log: the cards inside the sheet coated. */
        int cards;

        Glass(View sheet, View screen, Bitmap copy, Drawable coat, int kept, @Nullable float[] radii) {
            this.sheet = sheet;
            this.screen = screen;
            this.copy = copy;
            this.coat = coat;
            this.radii = radii;
            this.kept = kept;
            this.shaped = radii == null && !(coat instanceof ColorDrawable);
            cut.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            coat.setAlpha(kept);
        }

        /** Has [view] stop painting the colour in [fill] for good: it's cleared now and at every frame. */
        void keepClear(View view, Painted fill) {
            painter = view;
            painted = fill;
            clearFill();
        }

        /**
         * Empties the painter's colour field, taking a new colour Facebook put there since as the
         * coat's. Runs as the background draws, right before the view's own draw reads the field.
         */
        private void clearFill() {
            if (painter == null || painted == null) return;
            try {
                int now = painted.colour.getInt(painter);
                if (now == 0) return;
                if (Color.alpha(now) >= OPAQUE && coat instanceof ColorDrawable) {
                    ((ColorDrawable) coat).setColor(now);
                    coat.setAlpha(kept);
                }
                painted.colour.setInt(painter, 0);
            } catch (Throwable failure) {
                painted = null;
                HookStatus.threw(FAMILY, "frosted post menu", failure);
            }
        }

        @Override
        public void draw(Canvas canvas) {
            clearFill();
            Rect bounds = getBounds();
            sheet.getLocationOnScreen(sheetAt);
            screen.getLocationOnScreen(screenAt);
            lastX = sheetAt[0];
            lastY = sheetAt[1];
            area.set(bounds);
            coat.setBounds(bounds);
            int save = shaped ? canvas.saveLayer(area, null) : canvas.save();
            if (radii != null) {
                corners.reset();
                corners.addRoundRect(area, radii, Path.Direction.CW);
                canvas.clipPath(corners);
            } else {
                canvas.clipRect(bounds);
            }
            canvas.save();
            canvas.translate(screenAt[0] - sheetAt[0], screenAt[1] - sheetAt[1]);
            canvas.scale(screen.getWidth() / (float) copy.getWidth(), screen.getHeight() / (float) copy.getHeight());
            canvas.drawBitmap(copy, 0, 0, paint);
            canvas.restore();
            if (shaped) {
                // Only what the coat covers, drawn whole, keeps the frost: round corners of any kind.
                canvas.saveLayer(area, cut);
                coat.setAlpha(255);
                coat.draw(canvas);
                coat.setAlpha(kept);
                canvas.restoreToCount(save);
                coat.draw(canvas);
            } else {
                // A plain coat keeps inside the corners too, as the frame's own fill did.
                coat.draw(canvas);
                canvas.restoreToCount(save);
            }
        }

        /** Draws again when the sheet moved on the screen since the last frame, so the frost keeps up. */
        @Override
        public boolean onPreDraw() {
            if (sheet.getBackground() != this) return true;
            sheet.getLocationOnScreen(sheetAt);
            if (sheetAt[0] != lastX || sheetAt[1] != lastY) invalidateSelf();
            return true;
        }

        @Override
        public boolean getPadding(Rect padding) {
            return coat.getPadding(padding);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter filter) {
            coat.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /**
     * Blurs [bitmap] in place by [radius] pixels: {@link #PASSES} box blurs across and down, which
     * come close to a true blur, with the edges held. Nothing changes at a radius of 0.
     */
    static void blur(Bitmap bitmap, int radius) {
        if (radius <= 0) return;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        int[] scratch = new int[pixels.length];
        for (int pass = 0; pass < PASSES; pass++) {
            boxBlur(pixels, scratch, width, height, radius, 1, width);
            boxBlur(scratch, pixels, height, width, radius, width, 1);
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
    }

    /**
     * One box blur of [from] into [to] along lines of [length] pixels [step] apart in the array,
     * [lines] of them [lineStep] apart. Each channel is the mean of the 2 [radius] + 1 pixels around
     * it, the end pixels counted again past each end.
     */
    private static void boxBlur(int[] from, int[] to, int lines, int length, int radius, int step, int lineStep) {
        int span = 2 * radius + 1;
        for (int line = 0; line < lines; line++) {
            int start = line * lineStep;
            long a = 0, r = 0, g = 0, b = 0;
            for (int i = -radius; i <= radius; i++) {
                int pixel = from[start + clamp(i, length) * step];
                a += pixel >>> 24;
                r += (pixel >> 16) & 0xFF;
                g += (pixel >> 8) & 0xFF;
                b += pixel & 0xFF;
            }
            for (int i = 0; i < length; i++) {
                to[start + i * step] = (int) (a / span) << 24 | (int) (r / span) << 16 | (int) (g / span) << 8 | (int) (b / span);
                int out = from[start + clamp(i - radius, length) * step];
                int in = from[start + clamp(i + radius + 1, length) * step];
                a += (in >>> 24) - (out >>> 24);
                r += ((in >> 16) & 0xFF) - ((out >> 16) & 0xFF);
                g += ((in >> 8) & 0xFF) - ((out >> 8) & 0xFF);
                b += (in & 0xFF) - (out & 0xFF);
            }
        }
    }

    private static int clamp(int index, int length) {
        return index < 0 ? 0 : Math.min(index, length - 1);
    }

    /**
     * [root]'s tree, a line a view, for the debug log: class, box, background and a fill its own
     * draw paints, [depths] levels down and [most] lines at most.
     */
    static String describe(View root, int depths, int most) {
        StringBuilder out = new StringBuilder();
        describe(root, 0, depths, most, out, new int[]{0});
        return out.toString();
    }

    private static void describe(View view, int depth, int depths, int most, StringBuilder out, int[] lines) {
        if (depth > depths || lines[0] >= most) return;
        lines[0]++;
        for (int i = 0; i < depth; i++) out.append("  ");
        Drawable drawn = view.getBackground();
        out.append(view.getClass().getName()).append(' ').append(box(view));
        if (drawn != null) {
            out.append(" bg ").append(drawn.getClass().getName()).append(" #").append(Integer.toHexString(colourOf(drawn)))
                    .append(" alpha ").append(drawn.getAlpha());
        }
        Painted painted = paintedFill(view);
        if (painted != null) {
            out.append(" fills #").append(Integer.toHexString(painted.colourIn(view))).append(" from ").append(painted.colour.getName());
        }
        out.append('\n');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) describe(group.getChildAt(i), depth + 1, depths, most, out, lines);
        }
    }

    private static String box(View view) {
        int[] at = new int[2];
        view.getLocationOnScreen(at);
        return "[" + at[0] + "," + at[1] + "][" + (at[0] + view.getWidth()) + "," + (at[1] + view.getHeight()) + "]";
    }

    /** Forgets every frosted window and any sheet due, for a test. */
    static void forgetForTests() {
        FROSTED_WINDOWS.clear();
        dueUntil = -1;
    }

    /** The windows frosted so far, for a test. */
    static List<View> frostedForTests() {
        return new ArrayList<>(FROSTED_WINDOWS);
    }
}
