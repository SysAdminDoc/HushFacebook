/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.ByteBuffer;

/**
 * The emoji after the Facebook logo (#360). {@link #clean} says what a saved string shows, and
 * {@link Tail} draws it right after the header's wordmark (or the words or picture that replace
 * it) at the wordmark's height, in the emoji's own colors: the color filter and tint the header
 * gives its wordmark go to the wordmark alone.
 */
public final class LogoEmoji {
    /** The most code points the setting keeps: one emoji with its joiners and variation marks fits. */
    public static final int MAX_CODE_POINTS = 8;

    /** Zero width joiner, which glues family and profession emoji together. */
    private static final int JOINER = 0x200D;

    private LogoEmoji() {
    }

    /**
     * What the header shows for [typed]: one line, trimmed, with no control or invisible
     * formatting characters (the joiner stays, emoji need it) and at most {@link #MAX_CODE_POINTS}
     * code points. Empty means no emoji.
     */
    public static String clean(@Nullable String typed) {
        if (typed == null) return "";
        StringBuilder line = new StringBuilder();
        int count = 0;
        for (int at = 0; at < typed.length() && count < MAX_CODE_POINTS; ) {
            int point = typed.codePointAt(at);
            at += Character.charCount(point);
            int type = Character.getType(point);
            if (Character.isWhitespace(point) || Character.isSpaceChar(point)) continue;
            if (type == Character.CONTROL || type == Character.UNASSIGNED
                    || type == Character.PRIVATE_USE || type == Character.SURROGATE) {
                continue;
            }
            if (type == Character.FORMAT && point != JOINER) continue;
            // A joiner opening the text or doubling up joins nothing.
            if (point == JOINER && (line.length() == 0 || line.codePointBefore(line.length()) == JOINER)) continue;
            line.appendCodePoint(point);
            count++;
        }
        // A joiner left at the end joins nothing either.
        while (line.length() > 0 && line.codePointBefore(line.length()) == JOINER) {
            line.setLength(line.length() - 1);
        }
        return line.toString();
    }

    /** Whether [typed] is saved as typed, with nothing for {@link #clean} to take out. */
    public static boolean isClean(@Nullable String typed) {
        return typed != null && clean(typed).equals(typed);
    }

    /**
     * [base] with [emoji] drawn right after it. The tail is as tall as [base] and as wide as both
     * with a small gap. Color filters and tints reach [base] only. In a header that centers what it
     * shows ([centered]), the tail keeps the emoji's room empty before [base] too, so [base] stays
     * at the center where it was (#399).
     *
     * <p>The emoji is drawn from a picture of its own, made once per screen scale ({@link Picture}):
     * a color emoji is a bitmap the font holds at one size, and the font engine scales it to the
     * text size with a mipmap's nearest level, so between two levels it shows a half-size copy
     * scaled back up. A tree hid that, a snowflake's thin lines came out blurred (#721). The picture
     * is the emoji drawn several times as large, at no less than the font's own size, and averaged
     * down block by block, then put on the screen's pixels one for one.
     */
    static final class Tail extends Drawable implements Drawable.Callback {
        final Drawable base;
        final String emoji;
        final boolean centered;
        // No subpixel positioning: an emoji is a picture, and a part-pixel offset resamples it soft (#399).
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Rect ink = new Rect();
        private final int height;
        private final int baseWidth;
        private final int gap;
        private final int emojiWidth;
        /** The text size the emoji's ink fills the wordmark's height at, in the drawable's pixels. */
        private final int textSize;
        /** The emoji's picture for the last screen scale it was drawn at, or null before the first draw. */
        @Nullable private Picture picture;
        /** A screen scale no picture could be made at, so the emoji goes as text there without trying again. */
        private float failedScale = -1f;

        Tail(Drawable base, String emoji, int height, boolean centered) {
            this.base = base;
            this.emoji = emoji;
            this.centered = centered;
            this.height = Math.max(1, height);
            int intrinsic = base.getIntrinsicWidth();
            // A wordmark with no width of its own takes the room that's left once the emoji has its own.
            this.baseWidth = intrinsic > 0 ? intrinsic : -1;
            this.gap = Math.max(1, this.height / 6);
            paint.setColor(Color.BLACK);
            // Sized the way the header's words are: the emoji's ink height fills the wordmark's, at a
            // whole pixel size so its picture is scaled once and stays crisp.
            paint.setTextSize(100f);
            paint.getTextBounds(emoji, 0, emoji.length(), ink);
            float size = ink.height() > 0 ? 100f * this.height / ink.height() : this.height;
            this.textSize = Math.max(1, (int) size);
            paint.setTextSize(textSize);
            paint.getTextBounds(emoji, 0, emoji.length(), ink);
            float measured = paint.measureText(emoji);
            this.emojiWidth = Math.max(1, Math.round(measured > 0 ? measured : this.height));
            base.setCallback(this);
        }

        /** The text drawn after the base, for a test to read. */
        String emoji() {
            return emoji;
        }

        /** The empty room before the base: the emoji's, mirrored, when the header centers the tail. */
        private int lead() {
            return centered ? gap + emojiWidth : 0;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            int left = bounds.left + lead();
            int baseRight = baseWidth > 0 ? left + baseWidth : bounds.right - gap - emojiWidth;
            base.setBounds(left, bounds.top, Math.max(left, baseRight), bounds.bottom);
            base.draw(canvas);
            // On whole pixels, so the emoji's picture isn't spread across two.
            float y = Math.round(ink.height() > 0
                    ? bounds.exactCenterY() - (ink.top + ink.bottom) / 2f
                    : bounds.exactCenterY() - (paint.ascent() + paint.descent()) / 2f);
            float x = baseRight + gap;
            float scale = screenScale(canvas);
            Picture shown = scale > 0 ? picture(scale) : null;
            if (shown == null) {
                canvas.drawText(emoji, x, y, paint);
                return;
            }
            if (scale == 1f) {
                canvas.drawBitmap(shown.bitmap, x + shown.left, y + shown.top, paint);
                return;
            }
            // On the screen's whole pixels: where the baseline's start lands, rounded, then the
            // picture one for one from there.
            float[] at = {x, y};
            canvas.getMatrix().mapPoints(at);
            canvas.save();
            canvas.translate(x + (Math.round(at[0]) - at[0]) / scale, y + (Math.round(at[1]) - at[1]) / scale);
            canvas.scale(1f / scale, 1f / scale);
            canvas.drawBitmap(shown.bitmap, shown.left, shown.top, paint);
            canvas.restore();
        }

        /**
         * How many screen pixels one of the drawable's takes on [canvas], or 0 when the canvas turns
         * or skews what it draws, or scales it unevenly: then the emoji goes as text.
         */
        private static float screenScale(Canvas canvas) {
            float[] values = new float[9];
            canvas.getMatrix().getValues(values);
            float scale = values[Matrix.MSCALE_X];
            if (values[Matrix.MSKEW_X] != 0f || values[Matrix.MSKEW_Y] != 0f || values[Matrix.MPERSP_0] != 0f
                    || values[Matrix.MPERSP_1] != 0f || scale <= 0f || Math.abs(values[Matrix.MSCALE_Y] - scale) > 1e-4f) {
                return 0f;
            }
            return Math.abs(scale - 1f) < 1e-4f ? 1f : scale;
        }

        /** The emoji's picture at [scale] screen pixels per pixel: the last one when the scale is the same. Null when none can be made. */
        @Nullable
        private Picture picture(float scale) {
            Picture last = picture;
            if (last != null && last.scale == scale) return last;
            if (scale == failedScale) return null;
            try {
                Picture made = Picture.of(emoji, Math.max(1, Math.round(textSize * scale)), scale);
                picture = made;
                return made;
            } catch (RuntimeException | OutOfMemoryError failure) {
                failedScale = scale;
                return null;
            }
        }

        @Override
        public int getIntrinsicWidth() {
            return baseWidth > 0 ? lead() + baseWidth + gap + emojiWidth : -1;
        }

        @Override
        public int getIntrinsicHeight() {
            return height;
        }

        @Override
        public void setAlpha(int alpha) {
            base.setAlpha(alpha);
            paint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public int getAlpha() {
            return paint.getAlpha();
        }

        /** The wordmark's color goes to the wordmark. The emoji keeps its own colors. */
        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            base.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Nullable
        @Override
        public ColorFilter getColorFilter() {
            return base.getColorFilter();
        }

        @Override
        public void setTintList(@Nullable ColorStateList tint) {
            base.setTintList(tint);
        }

        @Override
        public boolean isStateful() {
            return base.isStateful();
        }

        @Override
        protected boolean onStateChange(@NonNull int[] state) {
            return base.setState(state);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public void invalidateDrawable(@NonNull Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(@NonNull Drawable who, @NonNull Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(@NonNull Drawable who, @NonNull Runnable what) {
            unscheduleSelf(what);
        }
    }

    /**
     * An emoji drawn once into a bitmap at a text size, with where the bitmap's corner sits from
     * the baseline's start (#721). It's drawn [times] as large as asked, so at least {@link #SHARP}
     * pixels tall, where the font engine needs no mipmap for a color emoji's picture, and each
     * [times] by [times] block becomes one pixel: the area average, which keeps a snowflake's thin
     * lines as sharp as a tree's edges.
     */
    static final class Picture {
        /** Noto Color Emoji's pictures are 128 pixels tall, other emoji fonts' about the same. */
        static final int SHARP = 160;
        /** The most a picture is drawn larger than asked. */
        static final int MOST_TIMES = 8;

        final Bitmap bitmap;
        final int left;
        final int top;
        final float scale;

        private Picture(Bitmap bitmap, int left, int top, float scale) {
            this.bitmap = bitmap;
            this.left = left;
            this.top = top;
            this.scale = scale;
        }

        /** [emoji] at [textSize], made at [scale] screen pixels per pixel. Throws when the emoji has no ink. */
        static Picture of(String emoji, int textSize, float scale) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);
            paint.setTextSize(textSize);
            Rect ink = new Rect();
            paint.getTextBounds(emoji, 0, emoji.length(), ink);
            if (ink.isEmpty()) throw new IllegalArgumentException("no ink");
            int times = Math.max(1, Math.min(MOST_TIMES, (SHARP + ink.height() - 1) / ink.height()));
            paint.setTextSize(textSize * times);
            paint.getTextBounds(emoji, 0, emoji.length(), ink);
            // Blocks line up with the baseline's start, so the picture lands on whole pixels from it.
            int left = Math.floorDiv(ink.left, times) * times;
            int top = Math.floorDiv(ink.top, times) * times;
            int width = (ink.right - left + times - 1) / times * times;
            int height = (ink.bottom - top + times - 1) / times * times;
            Bitmap large = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            new Canvas(large).drawText(emoji, -left, -top, paint);
            Bitmap small = times == 1 ? large : averaged(large, times);
            return new Picture(small, left / times, top / times, scale);
        }

        /** [large] with each [times] by [times] block averaged into one pixel, in premultiplied channels. */
        private static Bitmap averaged(Bitmap large, int times) {
            int width = large.getWidth();
            int height = large.getHeight();
            byte[] in = new byte[width * height * 4];
            large.copyPixelsToBuffer(ByteBuffer.wrap(in));
            int outWidth = width / times;
            int outHeight = height / times;
            byte[] out = new byte[outWidth * outHeight * 4];
            int area = times * times;
            int[] sums = new int[outWidth * 4];
            for (int row = 0; row < outHeight; row++) {
                java.util.Arrays.fill(sums, 0);
                for (int y = row * times; y < (row + 1) * times; y++) {
                    int from = y * width * 4;
                    for (int x = 0; x < width; x++) {
                        int at = from + x * 4;
                        int to = (x / times) * 4;
                        sums[to] += in[at] & 0xFF;
                        sums[to + 1] += in[at + 1] & 0xFF;
                        sums[to + 2] += in[at + 2] & 0xFF;
                        sums[to + 3] += in[at + 3] & 0xFF;
                    }
                }
                int from = row * outWidth * 4;
                for (int i = 0; i < outWidth * 4; i++) out[from + i] = (byte) ((sums[i] + area / 2) / area);
            }
            large.recycle();
            Bitmap small = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888);
            small.copyPixelsFromBuffer(ByteBuffer.wrap(out));
            return small;
        }
    }
}
