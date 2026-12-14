/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 *
 * Modified for Hushfacebook (Facebook), 2026.
 */
package app.morphe.extension.facebook.settings.pictures;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What a visual setting does, as two small phone sketches side by side: the setting off (or at one end of its
 * choices) and on (or at the other), each with its label under it. The sketches come from {@link Sketches}.
 * <p>
 * Nothing in here knows the app it runs in. The colors come in a {@link Palette}, Facebook's own icons through
 * {@link Icons}, and a sketch that fails is handed to a callback, so another app copies this file,
 * {@link Sketches} and the area sketch files as they are and writes one adapter that builds
 * the palette and the strings.
 * <p>
 * Sized in dp, so it scales with the screen's density. In a right-to-left layout the pair is mirrored as a
 * whole: the first frame sits on the right, as its label does, and each sketch reads the other way. Drawing
 * never throws: a sketch that fails is reported once and the whole block hides, so whatever holds it shows
 * without it.
 */
public final class PicturePair extends LinearLayout {
    /** One phone's width, bezel included, in dp. */
    public static final int PHONE_DP = 84;
    /** The most room each half of the pair takes, in dp: a phone and the space round it. */
    public static final int HALF_DP = 112;
    /** The gap between a phone and its label, in dp. */
    static final int LABEL_GAP_DP = 6;

    /** Finds one of an app's own icons by its names, the first it has, or null when it has none. */
    public interface Icons {
        @Nullable
        Drawable find(String[] names);
    }

    /** The colors a picture is drawn in, all opaque. */
    public static final class Palette {
        /** The phone's screen, behind everything a sketch draws. */
        public final int screen;
        /** The phone's bezel round the screen. */
        public final int edge;
        /** Quiet blocks: photos, cards, a reel's video. */
        public final int block;
        /** Quiet bars: the tab bar and pill, the band round a bar. */
        public final int bar;
        /** Quiet marks: lines of text, icons, rings, avatars on a block. */
        public final int line;
        /** The part the setting changes. */
        public final int accent;
        /** The labels under the frames. */
        public final int label;
        /** The color picked for the app's own accent, for the pictures of that choice. */
        public final int picked;

        public Palette(int screen, int edge, int block, int bar, int line, int accent, int label) {
            this(screen, edge, block, bar, line, accent, label, accent);
        }

        public Palette(int screen, int edge, int block, int bar, int line, int accent, int label, int picked) {
            this.screen = screen | 0xff000000;
            this.edge = edge | 0xff000000;
            this.block = block | 0xff000000;
            this.bar = bar | 0xff000000;
            this.line = line | 0xff000000;
            this.accent = accent | 0xff000000;
            this.label = label | 0xff000000;
            this.picked = picked | 0xff000000;
        }

        /** [over] laid on [under] at [amount], 0 to 1. */
        public static int blend(int over, int under, float amount) {
            int r = Math.round(Color.red(over) * amount + Color.red(under) * (1 - amount));
            int g = Math.round(Color.green(over) * amount + Color.green(under) * (1 - amount));
            int b = Math.round(Color.blue(over) * amount + Color.blue(under) * (1 - amount));
            return Color.rgb(r, g, b);
        }
    }

    private final Frames frames;
    private final TextView first;
    private final TextView second;

    /**
     * The pair for [sketch] in [palette], [offLabel] under the first frame and [onLabel] under the second, read
     * by a screen reader as [description]. [icons] finds the app's tab icons (null draws plain shapes), and
     * [failed] hears of a sketch that throws, once.
     */
    public PicturePair(Context context, Sketches.Sketch sketch, Palette palette, @Nullable Icons icons,
            CharSequence offLabel, CharSequence onLabel, CharSequence description,
            @Nullable Consumer<Throwable> failed) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        // One stop for a screen reader: the description says both frames and their labels.
        setContentDescription(description);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setScreenReaderFocusable(true);
        frames = new Frames(context, sketch, palette, icons, failed);
        frames.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        addView(frames, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout labels = new LinearLayout(context);
        labels.setOrientation(HORIZONTAL);
        labels.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        first = label(context, offLabel, palette.label);
        second = label(context, onLabel, palette.label);
        labels.addView(first, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        labels.addView(second, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LayoutParams under = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        under.topMargin = dp(context, LABEL_GAP_DP);
        addView(labels, under);
    }

    private static TextView label(Context context, CharSequence text, int color) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextColor(color);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setGravity(Gravity.CENTER);
        return label;
    }

    /** The label under the first frame and the one under the second, for the tests. */
    public TextView firstLabel() {
        return first;
    }

    public TextView secondLabel() {
        return second;
    }

    /** The view that draws the two frames, for the tests. */
    public View frames() {
        return frames;
    }

    /** Whether its sketch threw, which hides the pair. */
    public boolean failed() {
        return frames.failed;
    }

    /** No wider than two halves, centered by whatever holds it, so the labels stay under their phones. */
    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int most = dp(getContext(), HALF_DP * 2);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED || MeasureSpec.getSize(widthSpec) > most) {
            widthSpec = MeasureSpec.makeMeasureSpec(most, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    static int dp(Context context, float value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                context.getResources().getDisplayMetrics()));
    }

    /**
     * Draws [sketch]'s frame, the setting [on] or off, as a whole phone filling [bounds]'s width, in [palette].
     * For the frames view and the tests; it throws what the sketch throws.
     */
    public static void drawPhone(Canvas canvas, RectF bounds, Sketches.Sketch sketch, boolean on, Palette palette,
            @Nullable Icons icons) {
        Phone phone = new Phone(canvas, bounds, palette, icons);
        int saved = canvas.save();
        try {
            phone.body();
            sketch.drawer.draw(phone, on);
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    /** A phone's height for [width], bezel included. */
    public static float phoneHeight(float width) {
        return width * Phone.OUTER_HEIGHT / Phone.OUTER_WIDTH;
    }

    /** The two phones, each centered in its half of the width. */
    static final class Frames extends View {
        private final Sketches.Sketch sketch;
        private final Palette palette;
        @Nullable private final Icons icons;
        @Nullable private final Consumer<Throwable> failedHere;
        private final RectF phone = new RectF();
        boolean failed;

        Frames(Context context, Sketches.Sketch sketch, Palette palette, @Nullable Icons icons,
                @Nullable Consumer<Throwable> failed) {
            super(context);
            this.sketch = sketch;
            this.palette = palette;
            this.icons = icons == null ? null : new Remembered(icons);
            this.failedHere = failed;
        }

        private float phoneWidth(int width) {
            float half = width / 2f;
            return Math.max(0, Math.min(dp(getContext(), PHONE_DP), half - dp(getContext(), 8)));
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) width = dp(getContext(), HALF_DP * 2);
            setMeasuredDimension(width, Math.round(phoneHeight(phoneWidth(width))));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (failed) return;
            float wide = phoneWidth(getWidth());
            if (wide <= 0) return;
            int saved = canvas.save();
            try {
                // Right to left mirrors the pair: Off on the right, as its label is, and each sketch turned round.
                if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) canvas.scale(-1, 1, getWidth() / 2f, 0);
                float half = getWidth() / 2f;
                for (int frame = 0; frame < 2; frame++) {
                    float center = half * frame + half / 2f;
                    phone.set(center - wide / 2f, 0, center + wide / 2f, phoneHeight(wide));
                    drawPhone(canvas, phone, sketch, frame == 1, palette, icons);
                }
            } catch (Throwable failure) {
                failed = true;
                if (failedHere != null) failedHere.accept(failure);
                // Hidden after this draw, so the sheet shows the rest without it.
                post(() -> {
                    if (getParent() instanceof View) ((View) getParent()).setVisibility(GONE);
                });
            } finally {
                canvas.restoreToCount(saved);
            }
        }
    }

    /** Looks an icon up once, then hands the same one back. */
    private static final class Remembered implements Icons {
        private final Icons from;
        private final Map<String, Drawable> found = new HashMap<>();
        private final Map<String, Boolean> missing = new HashMap<>();

        Remembered(Icons from) {
            this.from = from;
        }

        @Nullable
        @Override
        public Drawable find(String[] names) {
            String first = names[0];
            Drawable known = found.get(first);
            if (known != null || missing.containsKey(first)) return known;
            Drawable icon = from.find(names);
            if (icon == null) {
                missing.put(first, Boolean.TRUE);
                return null;
            }
            Drawable own = icon.mutate();
            found.put(first, own);
            return own;
        }
    }

    /**
     * One phone a sketch draws on. Its screen is {@link #WIDTH} by {@link #HEIGHT} units, whatever size it's drawn
     * at, with (0, 0) at the screen's top left; everything outside the screen is cut off. The shapes below are the
     * whole kit: blocks, lines of text, circles and rings, and the bars of a phone and of Facebook. Each takes
     * its color, so a sketch draws the part its setting changes in {@link #accent} and the rest in the quiet
     * {@link #block}, {@link #bar} and {@link #line}.
     */
    public static final class Phone {
        /** The screen's size, in units. */
        public static final float WIDTH = 84;
        public static final float HEIGHT = 168;
        /** The bezel round the screen, in units. */
        static final float BEZEL = 3;
        static final float OUTER_WIDTH = WIDTH + BEZEL * 2;
        static final float OUTER_HEIGHT = HEIGHT + BEZEL * 2;
        /** The status bar's and the navigation bar's heights, and Facebook's tab bar's. */
        public static final float STATUS = 8;
        public static final float NAVIGATION = 8;
        public static final float TAB_BAR = 12;

        /** Facebook's top bar's height under the status bar: the wordmark and its round buttons. */
        public static final float TOP_BAR = 12;

        /**
         * Facebook's tabs in its order, then Groups and Search, each by the names its icon has had. A build
         * without one draws a plain shape.
         */
        static final String[][] TABS = {
                {"fb_ic_home_filled_24", "fb_ic_home_24", "fb_ic_news_feed_24"},
                {"fb_ic_video_filled_24", "fb_ic_video_24", "fb_ic_play_list_24"},
                {"fb_ic_friends_filled_24", "fb_ic_friends_24"},
                {"fb_ic_marketplace_filled_24", "fb_ic_marketplace_24", "fb_ic_shops_tag_24"},
                {"fb_ic_notifications_filled_24", "fb_ic_bell_24"},
                {"fb_ic_menu_filled_24", "fb_ic_profile_24"},
                {"fb_ic_app_groups_24"},
                {"fb_ic_magnifying_glass_24"}};
        public static final int HOME = 0;
        public static final int VIDEO = 1;
        public static final int FRIENDS = 2;
        public static final int MARKETPLACE = 3;
        public static final int NOTIFICATIONS = 4;
        public static final int MENU = 5;
        public static final int GROUPS = 6;
        public static final int SEARCH = 7;
        /** Facebook's six tabs. */
        public static final int[] ALL_TABS = {0, 1, 2, 3, 4, 5};

        /** Facebook's own blue, on its buttons and links, which an accent color replaces. */
        public static final int FACEBOOK_BLUE = 0xFF0866FF;
        /** Facebook's red, on the dots and counts of its badges. */
        public static final int FACEBOOK_RED = 0xFFE41E3F;

        public final int screen;
        public final int block;
        public final int bar;
        public final int line;
        public final int accent;
        /** The accent laid faintly on the screen: a changed surface that's still a surface. */
        public final int soft;
        /** The color picked for the app's own accent. */
        public final int picked;
        private final Canvas canvas;
        private final RectF outer;
        private final RectF inner = new RectF();
        private final RectF scratch = new RectF();
        private final Path path = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Palette palette;
        @Nullable private final Icons icons;
        private final float scale;

        Phone(Canvas canvas, RectF bounds, Palette palette, @Nullable Icons icons) {
            this.canvas = canvas;
            this.palette = palette;
            this.icons = icons;
            scale = bounds.width() / OUTER_WIDTH;
            outer = new RectF(bounds.left, bounds.top, bounds.right, bounds.top + OUTER_HEIGHT * scale);
            screen = palette.screen;
            block = palette.block;
            bar = palette.bar;
            line = palette.line;
            accent = palette.accent;
            soft = Palette.blend(palette.accent, palette.screen, 0.35f);
            picked = palette.picked;
        }

        /** The bezel and the screen, which everything after is cut to. */
        void body() {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.edge);
            canvas.drawRoundRect(outer, 12 * scale, 12 * scale, paint);
            inner.set(outer.left + BEZEL * scale, outer.top + BEZEL * scale,
                    outer.right - BEZEL * scale, outer.bottom - BEZEL * scale);
            paint.setColor(palette.screen);
            canvas.drawRoundRect(inner, 9 * scale, 9 * scale, paint);
            path.rewind();
            path.addRoundRect(inner, 9 * scale, 9 * scale, Path.Direction.CW);
            canvas.clipPath(path);
        }

        private float x(float units) {
            return inner.left + units * scale;
        }

        private float y(float units) {
            return inner.top + units * scale;
        }

        // The kit's shapes, in screen units.

        /** A block from ([left], [top]) to ([right], [bottom]) with [round] corners. */
        public void rect(float left, float top, float right, float bottom, float round, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            scratch.set(x(left), y(top), x(right), y(bottom));
            canvas.drawRoundRect(scratch, round * scale, round * scale, paint);
        }

        /** The accent laid over what's already drawn from [top] to [bottom], so it shows through. */
        public void tint(float top, float bottom) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((accent & 0x00ffffff) | 0x66000000);
            canvas.drawRect(x(0), y(top), x(WIDTH), y(bottom), paint);
        }

        /** A line of text [wide] long starting at [left], centered on [middle]. */
        public void text(float left, float middle, float wide, int color) {
            rect(left, middle - 1.2f, left + wide, middle + 1.2f, 1.2f, color);
        }

        public void circle(float centerX, float centerY, float radius, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            canvas.drawCircle(x(centerX), y(centerY), radius * scale, paint);
        }

        /** A ring [thick] wide whose outside is [radius]. */
        public void ring(float centerX, float centerY, float radius, float thick, int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(thick * scale);
            paint.setColor(color);
            canvas.drawCircle(x(centerX), y(centerY), (radius - thick / 2f) * scale, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        /** A ring like {@link #ring} that sweeps through [colors] the way round, starting at its bottom left. */
        public void gradientRing(float centerX, float centerY, float radius, float thick, int[] colors) {
            SweepGradient sweep = new SweepGradient(x(centerX), y(centerY), colors, null);
            Matrix turn = new Matrix();
            turn.setRotate(135, x(centerX), y(centerY));
            sweep.setLocalMatrix(turn);
            paint.setShader(sweep);
            try {
                ring(centerX, centerY, radius, thick, Color.BLACK);
            } finally {
                paint.setShader(null);
            }
        }

        /**
         * Frosted glass over what's drawn, from [solid], where it's thickest, to [clear], where it's gone: it
         * washes what's under it toward the screen with the accent laid in, so the shapes show soft through it
         * and the edge has no line. Either may be the higher one.
         */
        public void frost(float solid, float clear) {
            int glass = Palette.blend(accent, screen, 0.28f) & 0x00ffffff;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, y(solid), 0, y(clear), glass | 0xd8000000, glass,
                    Shader.TileMode.CLAMP));
            try {
                canvas.drawRect(x(0), y(Math.min(solid, clear)), x(WIDTH), y(Math.max(solid, clear)), paint);
            } finally {
                paint.setShader(null);
            }
        }

        /** Frosted glass of even strength from [top] to [bottom], with a hard edge: a glass bar or box. */
        public void glass(float top, float bottom) {
            glass(0, top, WIDTH, bottom, 0);
        }

        /** The same glass over a block from ([left], [top]) to ([right], [bottom]) with [round] corners. */
        public void glass(float left, float top, float right, float bottom, float round) {
            rect(left, top, right, bottom, round, (Palette.blend(accent, screen, 0.28f) & 0x00ffffff) | 0xd8000000);
        }

        /** A soft round glow of [color] on ([centerX], [centerY]) fading out by [radius]: a blurred shape. */
        public void glow(float centerX, float centerY, float radius, int color) {
            int rgb = color & 0x00ffffff;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(x(centerX), y(centerY), radius * scale,
                    new int[]{rgb | 0xd0000000, rgb | 0x80000000, rgb}, new float[]{0, 0.5f, 1},
                    Shader.TileMode.CLAMP));
            try {
                canvas.drawCircle(x(centerX), y(centerY), radius * scale, paint);
            } finally {
                paint.setShader(null);
            }
        }

        /** A rounded outline [thick] wide just inside the block it would be. */
        public void outline(float left, float top, float right, float bottom, float round, float thick, int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(thick * scale);
            paint.setColor(color);
            float half = thick / 2f;
            scratch.set(x(left + half), y(top + half), x(right - half), y(bottom - half));
            canvas.drawRoundRect(scratch, round * scale, round * scale, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        /** A small chevron pointing down, its point at ([centerX], [tip]). */
        public void chevronDown(float centerX, float tip, int color) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.4f * scale);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(color);
            path.rewind();
            path.moveTo(x(centerX - 4), y(tip - 3.5f));
            path.lineTo(x(centerX), y(tip));
            path.lineTo(x(centerX + 4), y(tip - 3.5f));
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        // The phone's own bars.

        /** The status bar across the top: a band in the accent with the clock and icons on it when [changed]. */
        public void statusBar(boolean changed) {
            int marks = changed ? screen : line;
            if (changed) rect(0, 0, WIDTH, STATUS, 0, accent);
            text(7, STATUS / 2f, 8, marks);
            circle(66, STATUS / 2f, 1.2f, marks);
            circle(70, STATUS / 2f, 1.2f, marks);
            rect(73, STATUS / 2f - 1.4f, 79, STATUS / 2f + 1.4f, 0.6f, marks);
        }

        /** The navigation bar across the bottom, its gesture line on it: a band in the accent when [changed]. */
        public void navigationBar(boolean changed) {
            if (changed) rect(0, HEIGHT - NAVIGATION, WIDTH, HEIGHT, 0, accent);
            else rect(0, HEIGHT - NAVIGATION, WIDTH, HEIGHT, 0, screen);
            gestureLine(HEIGHT - NAVIGATION / 2f, changed ? screen : line);
        }

        /** The gesture line alone, centered on [middle]. */
        public void gestureLine(float middle, int color) {
            text(WIDTH / 2f - 13, middle, 26, color);
        }

        // Facebook's screens.

        /** Cuts what's drawn next to the band from [top] to [bottom]; hand the result to {@link #unclip}. */
        public int clip(float top, float bottom) {
            int saved = canvas.save();
            canvas.clipRect(x(0), y(top), x(WIDTH), y(bottom));
            return saved;
        }

        /** Ends a {@link #clip}. */
        public void unclip(int saved) {
            canvas.restoreToCount(saved);
        }

        /**
         * Facebook's top bar from [top]: the wordmark at the start in [logo], then its round Create, Search and
         * Messenger buttons in [create], [search] and [messenger]. A color of 0 leaves that part out.
         */
        public void topBar(float top, int logo, int create, int search, int messenger) {
            float middle = top + TOP_BAR / 2f;
            if (logo != 0) rect(5, middle - 1.8f, 29, middle + 1.8f, 1.8f, logo);
            float at = 76;
            for (int button : new int[]{messenger, search, create}) {
                if (button == 0) continue;
                circle(at, middle, 3.3f, button == line ? block : button);
                circle(at, middle, 1.2f, button == line ? line : screen);
                at -= 9;
            }
        }

        /** The top bar with everything in its quiet colors. */
        public void topBar(float top) {
            topBar(top, line, line, line, line);
        }

        /** Facebook's tab bar as a flat band from [top], its tabs in [color], Home's underlined. */
        public void tabBar(float top, int band, int color) {
            rect(0, top, WIDTH, top + TAB_BAR, 0, band);
            tabs(0, WIDTH, top + TAB_BAR / 2f, ALL_TABS, color, -1, 0);
            rect(2, top + TAB_BAR - 1, WIDTH / 6f - 2, top + TAB_BAR, 0, color);
        }

        /** The tab bar in its quiet colors, or in the accent when [changed]. */
        public void tabBar(float top, boolean changed) {
            tabBar(top, changed ? soft : bar, changed ? accent : line);
        }

        /** A post's room: header, two lines of text, a photo, the counts and the buttons. */
        public static final float POST = 70;

        /**
         * A plain post from [top]: the poster's photo and name, two lines of text, a photo, the reactions and
         * counts, and Like, Comment and Share.
         */
        public void post(float top) {
            circle(8, top + 7, 4, block);
            text(15, top + 5, 22, line);
            text(15, top + 9.5f, 12, block);
            text(70, top + 6, 8, line);
            text(4, top + 16, 60, line);
            text(4, top + 20, 40, line);
            rect(0, top + 25, WIDTH, top + 52, 0, block);
            circle(6, top + 56, 1.8f, line);
            text(10, top + 56, 8, line);
            text(58, top + 56, 22, line);
            buttons(top + 63, new int[]{line, line, line});
        }

        /** [colors.length] buttons spread across the post's width on [middle], each an icon and its word. */
        public void buttons(float middle, int[] colors) {
            float slot = WIDTH / colors.length;
            for (int at = 0; at < colors.length; at++) {
                float center = slot * (at + 0.5f);
                circle(center - 5, middle, 1.7f, colors[at]);
                text(center - 2, middle, 7, colors[at]);
            }
        }

        /** Posts from [top] down to [bottom], with a gap between them. */
        public void feed(float top, float bottom) {
            int saved = clip(top, bottom);
            for (float post = top; post < bottom; post += POST + 4) {
                post(post);
                rect(0, post + POST, WIDTH, post + POST + 4, 0, bar);
            }
            unclip(saved);
        }

        /** The status bar, the top bar, the tab bar under it, and posts down to [bottom]. */
        public void home(float bottom) {
            statusBar(false);
            topBar(STATUS);
            tabBar(STATUS + TOP_BAR, false);
            feed(STATUS + TOP_BAR + TAB_BAR + 2, bottom);
        }

        /** Home with the tab bar at the bottom over the gesture line, posts above it. */
        public void homeTabsBelow() {
            statusBar(false);
            topBar(STATUS);
            feed(STATUS + TOP_BAR + 1, HEIGHT - NAVIGATION - TAB_BAR);
            tabBar(HEIGHT - NAVIGATION - TAB_BAR, bar, line);
            navigationBar(false);
        }

        /** The "What's on your mind?" row from [top]: a photo, the field and the photo button. */
        public void composer(float top, int color) {
            circle(8, top + 5, 3.6f, color == line ? block : color);
            rect(15, top + 1.5f, 68, top + 8.5f, 3.5f, color == line ? block : color);
            rect(72, top + 2, 80, top + 8, 1.5f, color == line ? line : color);
        }

        /** Story cards from [top], [tall] high: a photo each, the poster's ring at its top start, a name at its foot. */
        public void storyCards(float top, float tall, int ringColor, int cardColor) {
            for (int card = 0; card < 4; card++) {
                float left = 3 + card * 21;
                rect(left, top, left + 19, top + tall, 3, cardColor);
                ring(left + 5, top + 5, 3.4f, 1, ringColor);
                text(left + 3, top + tall - 3, 11, line);
            }
        }

        /**
         * A reel from [top] to [bottom]: its video as a block, the buttons down its end side and its author and
         * caption at the bottom start, all above [over].
         */
        public void reel(float top, float bottom, float over) {
            rect(0, top, WIDTH, bottom, 0, block);
            for (int button = 0; button < 4; button++) circle(77, over - 8 - button * 10, 2.4f, line);
            circle(6, over - 15, 2.8f, line);
            text(11, over - 15, 18, line);
            text(4, over - 9, 52, line);
            text(4, over - 5, 34, line);
        }

        /**
         * Comments from [top] to [bottom]: a photo and a rounded bubble of text each, Like and Reply under the
         * bubble.
         */
        public void comments(float top, float bottom) {
            int saved = clip(top, bottom);
            for (float row = top + 6; row < bottom; row += 22) comment(row, line, line, block);
            unclip(saved);
        }

        /** One comment centered on [middle]: its photo, its bubble in [bubble], Like and Reply in [words]. */
        public void comment(float middle, int photo, int words, int bubble) {
            if (photo != 0) circle(7, middle, 3.4f, photo == line ? block : photo);
            rect(13, middle - 4.5f, 64, middle + 4.5f, 4, bubble);
            text(16, middle - 1.6f, 30, line);
            text(16, middle + 1.8f, 40, line);
            if (words != 0) {
                text(16, middle + 8.5f, 6, words);
                text(26, middle + 8.5f, 8, words);
            }
        }

        /** The comment box across the foot of the screen from [top]: a photo and the field. */
        public void commentBox(float top, int color) {
            rect(0, top, WIDTH, top + 12, 0, screen);
            circle(8, top + 6, 3, color == line ? block : color);
            rect(14, top + 2.5f, 80, top + 9.5f, 3.5f, color == line ? block : color);
        }

        /** The chats list from [top] to [bottom]: a heading, then a photo and two lines a chat. */
        public void chats(float top, float bottom) {
            int saved = clip(top, bottom);
            text(6, top + 5, 26, line);
            for (float row = top + 16; row < bottom + 8; row += 16) {
                circle(10, row, 5.5f, block);
                text(20, row - 2.5f, 30, line);
                text(20, row + 2.5f, 44, block);
            }
            unclip(saved);
        }

        /** The menu from [top] to [bottom]: a heading, your profile, then shortcut tiles two across. */
        public void menu(float top, float bottom) {
            int saved = clip(top, bottom);
            text(5, top + 5, 18, line);
            circle(10, top + 15, 4, block);
            text(18, top + 15, 24, line);
            for (int tile = 0; tile < 8; tile++) {
                float left = tile % 2 == 0 ? 4 : 43;
                float upper = top + 23 + (tile / 2) * 14;
                rect(left, upper, left + 37, upper + 12, 3, block);
                circle(left + 5, upper + 4, 1.8f, line);
                text(left + 3, upper + 9, 18, line);
            }
            unclip(saved);
        }

        /** Marketplace's listings from [top] to [bottom], two across, each a photo over its price. */
        public void listings(float top, float bottom) {
            int saved = clip(top, bottom);
            for (float row = top; row < bottom; row += 44) {
                for (int column = 0; column < 2; column++) {
                    float left = 2 + column * 41;
                    rect(left, row, left + 39, row + 34, 2, block);
                    text(left + 1, row + 37.5f, 14, line);
                    text(left + 1, row + 41, 24, block);
                }
            }
            unclip(saved);
        }

        /** A search box across the top from [top]. */
        public void searchBox(float top) {
            rect(4, top + 1, WIDTH - 4, top + 8, 3.5f, block);
        }

        /** A play button: a disc of [color] with a triangle cut in it, centered on ([centerX], [centerY]). */
        public void play(float centerX, float centerY, float radius, int color) {
            circle(centerX, centerY, radius, color);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color == screen ? line : screen);
            path.rewind();
            path.moveTo(x(centerX - radius * 0.3f), y(centerY - radius * 0.45f));
            path.lineTo(x(centerX + radius * 0.5f), y(centerY));
            path.lineTo(x(centerX - radius * 0.3f), y(centerY + radius * 0.45f));
            path.close();
            canvas.drawPath(path, paint);
        }

        /** A video's progress bar across [left] to [right] on [middle], played to [played] (0 to 1). */
        public void seekBar(float left, float right, float middle, float played, float thick, int color) {
            rect(left, middle - thick / 2f, right, middle + thick / 2f, thick / 2f, line);
            rect(left, middle - thick / 2f, left + (right - left) * played, middle + thick / 2f, thick / 2f, color);
        }

        /** A dark box behind words over a picture, from ([left], [top]) to ([right], [bottom]). */
        public void shade(float left, float top, float right, float bottom, boolean soft) {
            int dark = Palette.blend(0xFF000000, screen, 0.55f) & 0x00ffffff;
            if (!soft) {
                rect(left, top, right, bottom, 2, dark | 0xb0000000);
                return;
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, y(top), 0, y(bottom), new int[]{dark, dark | 0xb0000000,
                    dark | 0xb0000000, dark}, new float[]{0, 0.3f, 0.7f, 1}, Shader.TileMode.CLAMP));
            try {
                canvas.drawRect(x(left), y(top), x(right), y(bottom), paint);
            } finally {
                paint.setShader(null);
            }
        }

        /** Settings rows on a card from [top]: [rows] of them, each a title over a line and a switch. */
        public void settingsCard(float top, int rows, boolean lines, int switchColor) {
            float tall = lines ? 13 : 9;
            rect(5, top, WIDTH - 5, top + rows * tall, 4, block);
            for (int row = 0; row < rows; row++) {
                float middle = top + row * tall + tall / 2f;
                text(10, lines ? middle - 2 : middle, 30, line);
                if (lines) text(10, middle + 2.4f, 44, bar);
                rect(66, middle - 2, 76, middle + 2, 2, switchColor);
            }
        }

        /**
         * [shown] of Facebook's tabs spread evenly from [left] to [right] on [middle], in [color], the tab
         * [marked] in [markedColor]. Each is Facebook's own icon where the app has it, or a plain shape.
         */
        public void tabs(float left, float right, float middle, int[] shown, int color, int marked, int markedColor) {
            tabs(left, right, middle, shown, color, marked, markedColor, 1);
        }

        /** The same tabs drawn [size] times Facebook's size. */
        public void tabs(float left, float right, float middle, int[] shown, int color, int marked, int markedColor,
                float size) {
            float slot = (right - left) / shown.length;
            for (int at = 0; at < shown.length; at++) {
                tab(shown[at], left + slot * (at + 0.5f), middle, shown[at] == marked ? markedColor : color, size);
            }
        }

        /** Facebook's [tab] icon centered on ([centerX], [centerY]) in [color]. */
        public void tab(int tab, float centerX, float centerY, int color) {
            tab(tab, centerX, centerY, color, 1);
        }

        /** The same icon [size] times Facebook's size. */
        public void tab(int tab, float centerX, float centerY, int color, float size) {
            Drawable icon = icons == null ? null : icons.find(TABS[tab]);
            if (icon != null) {
                float half = 3.2f * size * scale;
                icon.setBounds(Math.round(x(centerX) - half), Math.round(y(centerY) - half),
                        Math.round(x(centerX) + half), Math.round(y(centerY) + half));
                icon.setTint(color);
                icon.draw(canvas);
                return;
            }
            if (tab != SEARCH) {
                circle(centerX, centerY, 1.6f * size, color);
                return;
            }
            // A magnifying glass where the app has no Search icon.
            ring(centerX - 0.6f * size, centerY - 0.6f * size, 2.2f * size, 0.8f * size, color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.9f * size * scale);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(color);
            canvas.drawLine(x(centerX + 0.9f * size), y(centerY + 0.9f * size), x(centerX + 2.4f * size),
                    y(centerY + 2.4f * size), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        /**
         * A floating pill from ([left], [top]) to ([right], [bottom]) with [round] corners holding [shown] tabs:
         * in the accent when [changed], else a quiet glass one with a thin rim.
         */
        public void pill(float left, float top, float right, float bottom, float round, boolean changed, int[] shown) {
            rect(left, top, right, bottom, round, changed ? soft : bar);
            outline(left, top, right, bottom, round, 0.7f, changed ? accent : line);
            tabs(left, right, (top + bottom) / 2f, shown, changed ? accent : line, -1, accent);
        }

        /** A small badge dot of [color] at ([centerX], [centerY]). */
        public void badge(float centerX, float centerY, int color) {
            circle(centerX, centerY, 1.8f, color);
        }
    }
}
