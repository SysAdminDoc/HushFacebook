/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;


import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The emoji after the Facebook logo (#360): what a saved string keeps, where the emoji is drawn
 * (right after the wordmark, at its height), that the header's color filter reaches the wordmark and
 * not the emoji, and that a reloaded wordmark gets its emoji back.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class LogoEmojiTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String PUMPKIN = new String(Character.toChars(0x1F383));
    /** A snowflake with its emoji mark: thin lines that showed soft where a tree stayed clear (#721). */
    private static final String SNOWFLAKE = "\u2744\uFE0F";
    private static final String TREE = new String(Character.toChars(0x1F332));
    private static final String JOINER = String.valueOf((char) 0x200D);
    private static final String FAMILY = new String(Character.toChars(0x1F468)) + JOINER
            + new String(Character.toChars(0x1F469)) + JOINER + new String(Character.toChars(0x1F467));

    @After
    public void restore() {
        PatchFamilyForTests.reset();
        Settings.LOGO_EMOJI.resetToDefault();
        Settings.HEADER_TEXT.resetToDefault();
        HookStatus.clear();
    }

    /** A canvas that notes each piece of text and each picture, and what its paint carried. */
    private static final class Recorder extends Canvas {
        final List<String> texts = new ArrayList<>();
        final List<Bitmap> pictures = new ArrayList<>();
        final List<float[]> places = new ArrayList<>();
        final List<ColorFilter> filters = new ArrayList<>();
        final List<Integer> flags = new ArrayList<>();

        Recorder() {
            super(Bitmap.createBitmap(400, 60, Bitmap.Config.ARGB_8888));
        }

        @Override
        public void drawText(String text, float x, float y, Paint paint) {
            texts.add(text);
            places.add(new float[]{x, y});
            filters.add(paint.getColorFilter());
            flags.add(paint.getFlags());
        }

        @Override
        public void drawBitmap(Bitmap bitmap, float left, float top, Paint paint) {
            pictures.add(bitmap);
            places.add(new float[]{left, top});
            filters.add(paint == null ? null : paint.getColorFilter());
            flags.add(paint == null ? 0 : paint.getFlags());
        }
    }

    /** A wordmark that notes the bounds it was drawn in and the filter it was given. */
    private static final class Wordmark extends Drawable {
        final Rect drawnIn = new Rect();
        ColorFilter filter;
        boolean drawn;

        @Override
        public void draw(Canvas canvas) {
            drawn = true;
            drawnIn.set(getBounds());
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            filter = colorFilter;
        }

        @Override
        public ColorFilter getColorFilter() {
            return filter;
        }

        @Override
        public int getIntrinsicWidth() {
            return 120;
        }

        @Override
        public int getIntrinsicHeight() {
            return 24;
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    private static ImageView header(Wordmark wordmark) {
        Context context = RuntimeEnvironment.getApplication();
        ImageView logo = new ImageView(context);
        logo.setImageDrawable(wordmark);
        logo.setScaleType(ImageView.ScaleType.MATRIX);
        return logo;
    }

    @Test
    public void cleanKeepsOneShortLineWithItsEmoji() {
        assertEquals("", LogoEmoji.clean(null));
        assertEquals("", LogoEmoji.clean("   "));
        assertEquals(PUMPKIN, LogoEmoji.clean("  " + PUMPKIN + "\n"));
        assertEquals("a family keeps its joiners", FAMILY, LogoEmoji.clean(FAMILY));
        assertEquals("spaces and controls go", "ab", LogoEmoji.clean(" a\tb\u0007 "));
        assertEquals("a joiner with nothing to join goes", PUMPKIN, LogoEmoji.clean(JOINER + PUMPKIN + JOINER + JOINER));
        assertEquals("at most eight code points", 8,
                LogoEmoji.clean("123456789" + PUMPKIN).codePointCount(0, LogoEmoji.clean("123456789" + PUMPKIN).length()));
        assertTrue(LogoEmoji.isClean(PUMPKIN));
        assertFalse(LogoEmoji.isClean(" " + PUMPKIN));
    }

    @Test
    public void theEmojiIsDrawnRightAfterTheWordmarkAtItsHeight() {
        Wordmark wordmark = new Wordmark();
        LogoEmoji.Tail tail = new LogoEmoji.Tail(wordmark, PUMPKIN, 24, false);
        assertEquals("as tall as the wordmark", 24, tail.getIntrinsicHeight());
        assertTrue("wider than the wordmark by the emoji", tail.getIntrinsicWidth() > 120);

        tail.setBounds(0, 0, tail.getIntrinsicWidth(), 24);
        Recorder canvas = new Recorder();
        tail.draw(canvas);

        assertTrue("the wordmark is drawn", wordmark.drawn);
        assertEquals("at its own width, at the left", new Rect(0, 0, 120, 24), wordmark.drawnIn);
        assertEquals("the emoji is drawn once, as a picture", 1, canvas.pictures.size());
        assertTrue("and not as text the canvas scales", canvas.texts.isEmpty());
        assertEquals(PUMPKIN, tail.emoji());
        assertTrue("the emoji starts after the wordmark ends", canvas.places.get(0)[0] >= 120);
        assertTrue("and inside the drawable", canvas.places.get(0)[0] < tail.getIntrinsicWidth());
        assertTrue("about as tall as the wordmark", Math.abs(canvas.pictures.get(0).getHeight() - 24) <= 2);
    }

    @Test
    public void theHeadersColorGoesToTheWordmarkAndNotTheEmoji() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        Settings.LOGO_EMOJI.save(PUMPKIN);
        HeaderText.dress(logo);
        Drawable shown = logo.getDrawable();
        assertTrue(shown instanceof LogoEmoji.Tail);

        PorterDuffColorFilter white = new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        logo.setColorFilter(white);
        assertSame("the wordmark took the header's color", white, wordmark.filter);

        shown.setBounds(0, 0, shown.getIntrinsicWidth(), shown.getIntrinsicHeight());
        Recorder canvas = new Recorder();
        shown.draw(canvas);
        assertEquals(1, canvas.pictures.size());
        assertEquals(1, canvas.filters.size());
        assertNull("the emoji was drawn in its own colors", canvas.filters.get(0));
    }

    @Test
    public void savedEmojiGoesAfterFacebooksWordmarkAndLogsWhereItAttached() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        Settings.LOGO_EMOJI.save(PUMPKIN);

        HeaderText.dress(logo);

        assertTrue(logo.getDrawable() instanceof LogoEmoji.Tail);
        LogoEmoji.Tail tail = (LogoEmoji.Tail) logo.getDrawable();
        assertSame("Facebook's wordmark stays", wordmark, tail.base);
        assertEquals(PUMPKIN, tail.emoji());
        assertEquals("the wordmark's height", 24, tail.getIntrinsicHeight());
        // Facebook draws its wordmark from the start of a stretched view; centering it moved the logo (#399).
        assertEquals("Facebook's own scale type stays", ImageView.ScaleType.MATRIX, logo.getScaleType());
        assertFalse("nothing is mirrored before a logo drawn from the start", tail.centered);
    }

    @Test
    public void aCenteredHeaderKeepsTheLogoWhereItWas() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        logo.setScaleType(ImageView.ScaleType.CENTER);
        Settings.LOGO_EMOJI.save(PUMPKIN);

        HeaderText.dress(logo);

        LogoEmoji.Tail tail = (LogoEmoji.Tail) logo.getDrawable();
        assertTrue(tail.centered);
        assertEquals(ImageView.ScaleType.CENTER, logo.getScaleType());
        int width = tail.getIntrinsicWidth();
        tail.setBounds(0, 0, width, 24);
        tail.draw(new Recorder());
        assertEquals("the wordmark keeps its width", 120, wordmark.drawnIn.width());
        assertEquals("with as much room before it as the emoji takes after it, so its center doesn't move",
                width - wordmark.drawnIn.right, wordmark.drawnIn.left);
    }

    @Test
    public void theEmojiLandsOnWholePixelsAtItsOwnSize() {
        Wordmark wordmark = new Wordmark();
        LogoEmoji.Tail tail = new LogoEmoji.Tail(wordmark, PUMPKIN, 24, false);
        tail.setBounds(0, 0, tail.getIntrinsicWidth(), 24);
        Recorder canvas = new Recorder();
        tail.draw(canvas);

        // drawBitmap(bitmap, left, top, paint) puts each of the picture's pixels on one of the canvas's.
        assertEquals("one picture, drawn pixel for pixel", 1, canvas.pictures.size());
        float[] at = canvas.places.get(0);
        assertEquals("a whole x", Math.floor(at[0]), at[0], 0f);
        assertEquals("a whole y", Math.floor(at[1]), at[1], 0f);
        assertEquals("no subpixel text positioning", 0, canvas.flags.get(0) & Paint.SUBPIXEL_TEXT_FLAG);
        assertTrue("the emoji's picture is filtered when scaled", (canvas.flags.get(0) & Paint.FILTER_BITMAP_FLAG) != 0);
    }

    /**
     * #721: a tree came out clear after the logo and a snowflake blurred. A color emoji is a picture
     * the font holds at one size (Noto's are 128 pixels tall), which the phone's font engine scales to
     * the text size. The emoji has to come out as the font's picture shrunk by area, where it lands:
     * drawn eight times as large in the same place and averaged eight by eight, neither softer nor more
     * jagged. Measured 2026-12-25, the test engine's own scaling lands 0.012 to 0.029 apart from that,
     * the snowflake furthest, and the tail's picture 0.002 to 0.004. The phone's engine blurs more.
     */
    @Test
    public void everyEmojiIsDrawnSharp() {
        StringBuilder off = new StringBuilder();
        String[] emojis = {SNOWFLAKE, TREE};
        String[] names = {"snowflake", "tree"};
        for (int e = 0; e < emojis.length; e++) {
            String emoji = emojis[e];
            for (int height : new int[]{37, 40, 45, 63}) {
                LogoEmoji.Tail tail = new LogoEmoji.Tail(new Wordmark(), emoji, height, false);
                int width = tail.getIntrinsicWidth();
                Bitmap drawn = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                tail.setBounds(0, 0, width, height);
                tail.draw(new Canvas(drawn));

                float[][][] shown = premultiplied(drawn);
                float[][][] reference = areaAveraged(emoji, width, height, 120 + Math.max(1, height / 6), 8);
                assertTrue("the emoji font draws " + names[e], sharpness(reference) > 0);
                double ratio = sharpness(shown) / sharpness(reference);
                double apart = difference(shown, reference);
                String line = String.format(Locale.ROOT, "%s at %d px: %.3f as sharp, %.3f apart", names[e], height, ratio, apart);
                System.out.println(line);
                if (ratio < 0.96 || ratio > 1.04 || apart > MOST_APART) off.append(line).append('\n');
            }
        }
        assertEquals("every emoji as the font's picture shrunk by area", "", off.toString());
    }

    /** How far an emoji may be from its picture shrunk by area: the sum of the channels' differences over the picture's. */
    private static final double MOST_APART = 0.01;

    /** Under a canvas scaled two times, the emoji is drawn at the screen's pixels, not scaled up from the drawable's. */
    @Test
    public void aScaledCanvasGetsTheEmojiAtItsOwnPixels() {
        LogoEmoji.Tail tail = new LogoEmoji.Tail(new Wordmark(), PUMPKIN, 24, false);
        tail.setBounds(0, 0, tail.getIntrinsicWidth(), 24);
        Recorder canvas = new Recorder();
        canvas.scale(2f, 2f);
        tail.draw(canvas);

        assertEquals(1, canvas.pictures.size());
        assertTrue("twice as many pixels for twice the size", Math.abs(canvas.pictures.get(0).getHeight() - 48) <= 2);
    }

    /** The text size the tail gives [emoji] for an ink [height]: the sizing it has always used. */
    private static int textSize(String emoji, int height) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Rect ink = new Rect();
        paint.setTextSize(100f);
        paint.getTextBounds(emoji, 0, emoji.length(), ink);
        return Math.max(1, (int) (100f * height / ink.height()));
    }

    /**
     * [emoji] as a [width] by [height] tail draws it with its baseline starting at [x], drawn [times]
     * as large in the same place and averaged [times] by [times].
     */
    private static float[][][] areaAveraged(String emoji, int width, int height, int x, int times) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(textSize(emoji, height));
        Rect ink = new Rect();
        paint.getTextBounds(emoji, 0, emoji.length(), ink);
        int y = Math.round(height / 2f - (ink.top + ink.bottom) / 2f);
        paint.setTextSize(textSize(emoji, height) * times);
        Bitmap big = Bitmap.createBitmap(width * times, height * times, Bitmap.Config.ARGB_8888);
        new Canvas(big).drawText(emoji, x * times, y * times, paint);
        float[][][] large = premultiplied(big);
        float[][][] small = new float[height][width][4];
        for (int row = 0; row < height * times; row++) {
            for (int column = 0; column < width * times; column++) {
                for (int c = 0; c < 4; c++) small[row / times][column / times][c] += large[row][column][c] / (times * times);
            }
        }
        return small;
    }

    /** The sum of how far [image]'s channels are from [reference]'s, over the sum of [reference]'s. */
    private static double difference(float[][][] image, float[][][] reference) {
        double apart = 0;
        double total = 0;
        for (int y = 0; y < reference.length; y++) {
            for (int x = 0; x < reference[y].length; x++) {
                for (int c = 0; c < 4; c++) {
                    apart += Math.abs(image[y][x][c] - reference[y][x][c]);
                    total += reference[y][x][c];
                }
            }
        }
        return apart / total;
    }

    /** [bitmap]'s pixels as premultiplied channels from 0 to 1: red, green, blue, alpha. */
    private static float[][][] premultiplied(Bitmap bitmap) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] argb = new int[w * h];
        bitmap.getPixels(argb, 0, w, 0, 0, w, h);
        float[][][] out = new float[h][w][4];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int c = argb[y * w + x];
                float a = (c >>> 24) / 255f;
                out[y][x][0] = ((c >> 16) & 0xFF) / 255f * a;
                out[y][x][1] = ((c >> 8) & 0xFF) / 255f * a;
                out[y][x][2] = (c & 0xFF) / 255f * a;
                out[y][x][3] = a;
            }
        }
        return out;
    }

    /** How much an image changes from each pixel to the next, summed, so empty room around it adds nothing. */
    private static double sharpness(float[][][] image) {
        double sum = 0;
        for (int y = 0; y < image.length; y++) {
            for (int x = 0; x < image[y].length; x++) {
                float here = shade(image[y][x]);
                if (x + 1 < image[y].length) sum += Math.abs(shade(image[y][x + 1]) - here);
                if (y + 1 < image.length) sum += Math.abs(shade(image[y + 1][x]) - here);
            }
        }
        return sum;
    }

    private static float shade(float[] pixel) {
        return (pixel[0] + pixel[1] + pixel[2]) / 3f + pixel[3];
    }

    @Test
    public void onlyCenteringScaleTypesCountAsCentered() {
        assertTrue(HeaderText.centers(ImageView.ScaleType.CENTER));
        assertTrue(HeaderText.centers(ImageView.ScaleType.CENTER_INSIDE));
        assertTrue(HeaderText.centers(ImageView.ScaleType.CENTER_CROP));
        assertTrue(HeaderText.centers(ImageView.ScaleType.FIT_CENTER));
        assertFalse(HeaderText.centers(ImageView.ScaleType.MATRIX));
        assertFalse(HeaderText.centers(ImageView.ScaleType.FIT_START));
        assertFalse(HeaderText.centers(null));
    }

    @Test
    public void noEmojiLeavesTheWordmarkAlone() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        HeaderText.dress(logo);
        assertSame(wordmark, logo.getDrawable());
        assertEquals(ImageView.ScaleType.MATRIX, logo.getScaleType());
    }

    @Test
    public void theEmojiFollowsTheHeaderTextWhenThereIsOne() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        Settings.HEADER_TEXT.save("Matt");
        Settings.LOGO_EMOJI.save(PUMPKIN);

        HeaderText.dress(logo);

        assertTrue(logo.getDrawable() instanceof LogoEmoji.Tail);
        Drawable base = ((LogoEmoji.Tail) logo.getDrawable()).base;
        assertTrue("the words are what the emoji follows", base instanceof HeaderText.TextMark);
        assertEquals(24, logo.getDrawable().getIntrinsicHeight());
    }

    @Test
    public void aReloadedWordmarkGetsItsEmojiBack() {
        Wordmark wordmark = new Wordmark();
        ImageView logo = header(wordmark);
        Settings.LOGO_EMOJI.save(PUMPKIN);
        HeaderText.dress(logo);
        Drawable first = logo.getDrawable();
        assertFalse("with the emoji in place, drawing goes on", logo.getViewTreeObserver().dispatchOnPreDraw());

        Wordmark reloaded = new Wordmark();
        logo.setImageDrawable(reloaded);
        assertTrue("that draw is skipped for the one with the emoji", logo.getViewTreeObserver().dispatchOnPreDraw());

        assertNotSame(first, logo.getDrawable());
        assertTrue(logo.getDrawable() instanceof LogoEmoji.Tail);
        assertSame("the new wordmark has the emoji", reloaded, ((LogoEmoji.Tail) logo.getDrawable()).base);
        assertNotNull(((LogoEmoji.Tail) logo.getDrawable()).emoji());
    }

    @Test
    public void aBitmapWordmarkWorksToo() {
        Context context = RuntimeEnvironment.getApplication();
        ImageView logo = new ImageView(context);
        logo.setImageDrawable(new BitmapDrawable(context.getResources(),
                Bitmap.createBitmap(120, 24, Bitmap.Config.ARGB_8888)));
        Settings.LOGO_EMOJI.save(FAMILY);
        HeaderText.dress(logo);
        assertTrue(logo.getDrawable() instanceof LogoEmoji.Tail);
        assertEquals(24, logo.getDrawable().getIntrinsicHeight());
        logo.getDrawable().setBounds(0, 0, logo.getDrawable().getIntrinsicWidth(), 24);
        logo.getDrawable().draw(new Canvas(Bitmap.createBitmap(300, 24, Bitmap.Config.ARGB_8888)));
    }
}
