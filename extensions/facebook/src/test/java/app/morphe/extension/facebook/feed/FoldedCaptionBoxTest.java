/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Pass 17 on the S22 (#490): a folded reel caption's box still ran 15 to 43 px past its "more". Most
 * of those captions had a first line longer than the reel, so the caption was the reel's width and
 * Facebook cut the line a character short of it to fit the "more". The box now ends where the text
 * Facebook draws does: a span over the caption sees each line drawn and the box takes the widest.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FoldedCaptionBoxTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** What 588 ends a folded reel caption with. */
    private static final String MORE = (char) 0x2026 + " more";

    /** A reel's width for its caption. */
    private static final int REEL = 900;

    private TextPaint paint;

    @Before
    public void start() {
        HookStatus.clear();
        paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setTextSize(42f);
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
    }

    @After
    public void restore() {
        Settings.DIM_FOLDED_REEL_CAPTIONS.resetToDefault();
        Settings.DIM_OPEN_REEL_CAPTIONS.resetToDefault();
        Settings.SOFT_TEXT_BOXES.resetToDefault();
        HookStatus.clear();
    }

    /** A caption's text as the box's helper hands it on: its box made first, then the text. */
    private static final class Built {
        final Drawable box;
        final CharSequence text;

        Built(Drawable box, CharSequence text) {
            this.box = box;
            this.text = text;
        }
    }

    private static Built build(String caption, int lines) {
        Drawable box = CaptionBackdrop.forCaption(lines, caption);
        assertNotNull("a folded caption got no box", box);
        return new Built(box, CaptionBackdrop.foldedText(caption, lines, MORE, 0));
    }

    /**
     * Facebook's folded caption as it draws it: the first line cut where the "more" fits in the reel,
     * the "more" after it, laid out the reel's width. The cut keeps the caption's spans, as Facebook's does.
     */
    private StaticLayout facebookLayout(CharSequence text) {
        int end = text.length();
        int lineBreak = text.toString().indexOf('\n');
        if (lineBreak >= 0) end = lineBreak;
        int cut = paint.getOffsetForAdvance(text, 0, end, 0, end, false, REEL - paint.measureText(MORE)) - 1;
        cut = Math.max(1, Math.min(cut, end));
        SpannableStringBuilder shown = new SpannableStringBuilder(text, 0, cut).append(MORE);
        return StaticLayout.Builder.obtain(shown, 0, shown.length(), paint, REEL).build();
    }

    private static void draw(Layout layout) {
        Bitmap page = Bitmap.createBitmap(REEL, layout.getHeight(), Bitmap.Config.ARGB_8888);
        layout.draw(new Canvas(page));
    }

    /** The box drawn over a clear page the caption's size: its pixels. */
    private static Bitmap drawn(Drawable box, int height) {
        Bitmap page = Bitmap.createBitmap(REEL + 40, height, Bitmap.Config.ARGB_8888);
        box.setBounds(0, 0, REEL, height);
        box.draw(new Canvas(page));
        return page;
    }

    private static int alphaAt(Bitmap page, int x) {
        return Color.alpha(page.getPixel(x, page.getHeight() / 2));
    }

    private float textEnd(Layout layout) {
        float widest = 0;
        for (int line = 0; line < layout.getLineCount(); line++) {
            int start = layout.getLineStart(line);
            int end = layout.getLineEnd(line);
            while (end > start && Character.isWhitespace(layout.getText().charAt(end - 1))) end--;
            widest = Math.max(widest, Layout.getDesiredWidth(layout.getText(), start, end, paint));
        }
        return widest;
    }

    /** The S22's long first lines: the box ends at the "more", not at the caption's edge. */
    @Test
    public void aFoldedCaptionsBoxEndsWhereItsDrawnTextDoes() {
        String[] captions = {
                "Hold everything! This tiny bunny just became the softest thing you will see on your whole feed today",
                "Way to go Michael Ferguson and every one of the volunteers who came out to clean the river this year\n#river",
        };
        for (String caption : captions) {
            Built built = build(caption, 1);
            StaticLayout layout = facebookLayout(built.text);
            draw(layout);
            int end = (int) Math.ceil(textEnd(layout));
            assertTrue("the text fills the reel, nothing to check: " + end, end < REEL - 10);
            Bitmap page = drawn(built.box, layout.getHeight());
            assertTrue("\"" + caption + "\": no box under the text's end", alphaAt(page, end - 3) > 0);
            assertEquals("\"" + caption + "\": the box runs past the more at " + (end + 3) + " of " + REEL,
                    0, alphaAt(page, end + 3));
            assertEquals("\"" + caption + "\": the box runs to the caption's edge", 0, alphaAt(page, REEL - 5));
        }
    }

    /**
     * Pass 18 on the S22: the caption has padding (10 px a side there), the box covers it and the text
     * starts that far in, so a box ending at its left edge plus the text's width left the "more"'s last
     * letter sticking out by that much. The box covers the last letter Facebook draws and ends no more
     * than its padding past the text, flat or soft. A first line cut short, as on the S22, nearly
     * fills the reel, so a soft box's fade there reaches the caption's edge and only the flat box's end
     * is checked for it; a short first line checks both.
     */
    @Test
    public void aPaddedCaptionsBoxCoversItsMoreAndEndsItsPaddingPastIt() {
        String cutShort = "NOT EVERYONE IS BUILT FOR THIS LIFE, discipline and courage on every single mission\n#USMilitary";
        String short_ = "Morning walk\n#dogs #zoomies #bringyourdog #goodboy #dogsofinstagram";
        for (boolean soft : new boolean[] {false, true}) {
            paddedCaptionBox(cutShort, soft, !soft);
            paddedCaptionBox(short_, soft, true);
        }
    }

    private void paddedCaptionBox(String caption, boolean soft, boolean checkEnd) {
        int padding = 28;
        Settings.SOFT_TEXT_BOXES.save(soft);
        Built built = build(caption, 1);
        StaticLayout layout = facebookLayout(built.text);
        assertTrue("the caption doesn't end in its more", layout.getText().toString().endsWith(MORE));
        int height = layout.getHeight();
        int width = REEL + 2 * padding + 40;
        // Facebook's caption: the text inside the padding, drawn first so the box knows where it ends.
        Bitmap text = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas textCanvas = new Canvas(text);
        textCanvas.translate(padding, 0);
        layout.draw(textCanvas);
        int lastInk = -1;
        for (int x = width - 1; x >= 0 && lastInk < 0; x--) {
            for (int y = 0; y < height; y++) {
                if (Color.alpha(text.getPixel(x, y)) > 0) {
                    lastInk = x;
                    break;
                }
            }
        }
        int textEnd = padding + (int) Math.ceil(textEnd(layout));
        assertTrue("no text drawn", lastInk > padding);
        assertTrue("the text fills the reel, nothing to check: " + textEnd, textEnd < REEL + padding - 10);
        // The box over the whole caption, padding and all.
        Bitmap page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        built.box.setBounds(0, 0, REEL + 2 * padding, height);
        built.box.draw(new Canvas(page));
        String kind = (soft ? "soft box" : "box") + " of \"" + caption.substring(0, caption.indexOf('\n')) + "\"";
        assertTrue("the more's last letter, at " + lastInk + ", sticks out of the " + kind, alphaAt(page, lastInk) > 0);
        if (!checkEnd) return;
        int past = textEnd + padding + 3 + (soft ? 3 * (int) Math.ceil(((CaptionBackdrop.SoftBox) built.box).blur) : 0);
        assertTrue("the " + kind + " runs to the caption's edge, nothing to check: " + past, past < REEL + 2 * padding - 5);
        assertEquals("the " + kind + " runs more than its padding past the text's end at " + textEnd,
                0, alphaAt(page, past));
    }

    /** Soft box edges fade out past the "more", not past the caption's edge. */
    @Test
    public void aSoftBoxEndsWhereItsDrawnTextDoesToo() {
        Settings.SOFT_TEXT_BOXES.save(true);
        Built built = build("Morning walk\n#dogs #zoomies #bringyourdog #goodboy #dogsofinstagram", 1);
        assertTrue("soft edges gave a plain box", built.box instanceof CaptionBackdrop.SoftBox);
        StaticLayout layout = facebookLayout(built.text);
        draw(layout);
        int end = (int) Math.ceil(textEnd(layout));
        Bitmap page = drawn(built.box, layout.getHeight());
        float blur = ((CaptionBackdrop.SoftBox) built.box).blur;
        assertTrue("no box under the text's end", alphaAt(page, end - 3) > 0);
        // A Gaussian fade reaches about three times its radius.
        int past = end + 3 * (int) Math.ceil(blur) + 3;
        assertTrue("the soft box runs past the more and its fade at " + past, past < REEL - 5);
        assertEquals("the soft box runs past the more and its fade at " + past, 0, alphaAt(page, past));
    }

    /**
     * Facebook can lay a caption built again out from a layout it kept, and that never draws through
     * the new caption's text: a box made for the same caption ends at its text from its first draw.
     */
    @Test
    public void aBoxMadeAgainForTheSameCaptionEndsThereBeforeItsTextDraws() {
        String caption = "The same reel shown again after a swipe back, with a first line that runs past the reel's edge";
        Built first = build(caption, 1);
        StaticLayout layout = facebookLayout(first.text);
        draw(layout);
        int end = (int) Math.ceil(textEnd(layout));
        Built again = build(caption, 1);
        assertEquals("a caption built again isn't equal to the first, so Facebook can't keep its layout",
                first.text, again.text);
        assertEquals(first.text.hashCode(), again.text.hashCode());
        assertEquals("the box made again runs past the more", 0, alphaAt(drawn(again.box, layout.getHeight()), end + 3));
    }

    /** A box whose caption hasn't drawn yet, one laid out right to left and an open caption's are the caption's width. */
    @Test
    public void untilItsTextDrawsTheBoxIsTheCaptionsWidth() {
        Built fresh = build("A caption nobody has drawn yet, with a first line far wider than the reel is from edge to edge", 1);
        Bitmap page = drawn(fresh.box, 60);
        assertTrue("a box before its text drew isn't the caption's width", alphaAt(page, REEL - 5) > 0);

        Built rtl = build("A box laid out right to left keeps its width, since its text would sit at the other edge", 1);
        StaticLayout layout = facebookLayout(rtl.text);
        draw(layout);
        rtl.box.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        assertTrue("a box laid out right to left was cut", alphaAt(drawn(rtl.box, layout.getHeight()), REEL - 5) > 0);

        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        String open = "An open caption is laid out whole, so its box is the width Facebook gives it";
        Drawable openBox = CaptionBackdrop.forCaption(Integer.MAX_VALUE, open);
        CharSequence openText = CaptionBackdrop.foldedText(open, Integer.MAX_VALUE, MORE, 0);
        assertEquals("an open caption's text was changed", open, openText);
        assertTrue("an open caption's box was cut", alphaAt(drawn(openBox, 60), REEL - 5) > 0);
    }

    /**
     * The box that drew at the caption's width before its text drew is drawn once more at the text's
     * width, and the redraw doesn't ask for another one.
     */
    @Test
    public void theBoxIsDrawnAgainOnceWhenItsTextFirstDraws() {
        Built built = build("Drawn again once: the box drew first, then the text that says how wide it is, then the box", 1);
        int[] asked = {0};
        built.box.setCallback(new Drawable.Callback() {
            @Override
            public void invalidateDrawable(Drawable who) {
                asked[0]++;
            }

            @Override
            public void scheduleDrawable(Drawable who, Runnable what, long when) {
            }

            @Override
            public void unscheduleDrawable(Drawable who, Runnable what) {
            }
        });
        StaticLayout layout = facebookLayout(built.text);
        drawn(built.box, layout.getHeight());
        draw(layout);
        assertEquals("the box wasn't drawn again once its text drew", 1, asked[0]);
        drawn(built.box, layout.getHeight());
        draw(layout);
        drawn(built.box, layout.getHeight());
        draw(layout);
        assertEquals("the box keeps asking to be drawn again", 1, asked[0]);
    }
}
