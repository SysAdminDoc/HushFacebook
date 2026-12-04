/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.icu.text.BreakIterator;
import android.text.Layout;
import android.text.NoCopySpan;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.URLSpan;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A boxed folded reel caption is measured to what it shows (#490). Facebook sizes text from its
 * widest paragraph, hidden ones included, so a caption folded to a short first line with a long line
 * of hashtags under it measured as wide as the reel, and so did its box. The box's helper marks such a
 * caption with its line limit and its "more", and the text layout build's size for a marked caption
 * is its first paragraphs and the "more" after the last of them, so the "more" always has room.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class FoldedCaptionWidthTest {
    /** The caption from #490's screenshots: a short line, a blank one, then hashtags wider than the first. */
    private static final String CAPTION = "EVRRY DAY IM SHUFFLIN\n\n#goldenretriever #dogsofinstagram #zoomies #bringyourdog";

    /** What 588 ends a folded reel caption with. */
    private static final String MORE = (char) 0x2026 + " more";

    private TextPaint paint;

    @Before
    public void start() {
        HookStatus.clear();
        paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setTextSize(42f);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.FULL_POST_TEXT + ":")) return line;
        }
        return null;
    }

    private float width(CharSequence text) {
        return Layout.getDesiredWidth(text, paint);
    }

    @Test
    public void onlyAFoldedCaptionHidingAParagraphIsMarked() {
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1);
        assertTrue("a caption folded to one line over its hashtags isn't marked", marked instanceof CaptionBackdrop.FoldedCaption);
        assertEquals("the marked caption reads differently", CAPTION, marked.toString());
        assertEquals(1, ((CaptionBackdrop.FoldedCaption) marked).lines);
        assertEquals(MORE, ((CaptionBackdrop.FoldedCaption) marked).more.toString());

        assertSame("an open caption was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, Integer.MAX_VALUE, MORE, 1));
        assertSame("a caption showing every paragraph was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 3, MORE, 1));
        String oneParagraph = "Sunset at the lake with the whole family and the dog";
        assertSame("a one-paragraph caption was marked", oneParagraph, CaptionBackdrop.foldedText(oneParagraph, 1, MORE, 1));
        assertSame("a caption with no more was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 1, null, 1));
        assertSame("a caption with an empty more was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 1, "", 1));
        assertSame("a marked caption was marked again", marked, CaptionBackdrop.foldedText(marked, 1, MORE, 1));
        assertEquals(null, CaptionBackdrop.foldedText(null, 1, MORE, 1));
        assertTrue("the marked caption isn't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.FOLD_MARKED + " 1"));
    }

    /**
     * Pass 14's reels on the S22: every boxed folded caption was marked, and none measured to what it
     * shows, since 588's text component runs a caption through Facebook's text processor before laying
     * it out. What that hands the text measure is a new text with the caption's spans, not the marked
     * caption, so the mark is a span that comes along.
     */
    @Test
    public void aCopyFacebookMakesWithTheCaptionsSpansMeasuresToWhatItShows() {
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1);
        SpannableStringBuilder copy = new SpannableStringBuilder(marked);
        float fitted = CaptionBackdrop.desiredWidth(copy, paint);
        float shown = width("EVRRY DAY IM SHUFFLIN") + width(MORE);
        assertTrue("the copy still measures to its hashtags: " + fitted + " of " + width(CAPTION), fitted < width(CAPTION));
        assertTrue("the copy has no room for its first line and its more: " + fitted + " < " + shown, fitted >= shown);
        assertTrue("more than a space to spare: " + fitted, fitted <= shown + paint.measureText(" ") + 1f);
        assertTrue("the fitted copy isn't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.FOLD_FITTED + " 1"));

        // A copy of the characters alone, or of the caption before it was marked, keeps Facebook's width.
        assertEquals(width(CAPTION), CaptionBackdrop.desiredWidth(marked.toString(), paint), 0f);
        assertEquals(width(CAPTION), CaptionBackdrop.desiredWidth(new SpannableStringBuilder(CAPTION), paint), 0f);

        // A caption marked again from such a copy carries one mark, its own.
        CharSequence remarked = CaptionBackdrop.foldedText(copy, 2, MORE, 1);
        CaptionBackdrop.Fold[] marks = ((Spanned) remarked).getSpans(0, remarked.length(), CaptionBackdrop.Fold.class);
        assertEquals("a caption marked twice", 1, marks.length);
        assertEquals("the copy kept its old line limit", 2, marks[0].lines);
    }

    @Test
    public void theMarkedCopyKeepsTheCaptionsLinksAndLeavesOneThatCantBeCopied() {
        SpannableString linked = new SpannableString(CAPTION);
        int tag = CAPTION.indexOf('#');
        linked.setSpan(new URLSpan("https://www.facebook.com/hashtag/goldenretriever"), tag, tag + 16, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        CharSequence marked = CaptionBackdrop.foldedText(linked, 1, MORE, 1);
        assertTrue(marked instanceof CaptionBackdrop.FoldedCaption);
        URLSpan[] links = ((Spanned) marked).getSpans(0, marked.length(), URLSpan.class);
        assertEquals("the hashtag's link didn't come along", 1, links.length);
        assertEquals(tag, ((Spanned) marked).getSpanStart(links[0]));

        SpannableString watched = new SpannableString(CAPTION);
        watched.setSpan(new NoCopySpan.Concrete(), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame("a caption with a span a copy drops was marked", watched, CaptionBackdrop.foldedText(watched, 1, MORE, 1));
    }

    @Test
    public void aMarkedCaptionMeasuresToItsFirstLineAndItsMore() {
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1);
        float facebook = width(CAPTION);
        float fitted = CaptionBackdrop.desiredWidth(marked, paint);
        float shown = width("EVRRY DAY IM SHUFFLIN") + width(MORE);
        assertTrue("the folded caption still measures to its hashtags: " + fitted + " of " + facebook, fitted < facebook);
        assertTrue("the folded caption has no room for its first line and its more: " + fitted + " < " + shown, fitted >= shown);
        assertTrue("more than a space to spare: " + fitted, fitted <= shown + paint.measureText(" ") + 1f);
        assertTrue("the fitted caption isn't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.FOLD_FITTED + " 1"));
    }

    @Test
    public void twoFoldedLinesMeasureToTheWiderOfTheFirstTwoParagraphs() {
        String caption = "Day one\nA much longer second paragraph here\n#one #two #three #four #five #six #seven #eight #nine #ten #eleven";
        CharSequence marked = CaptionBackdrop.foldedText(caption, 2, MORE, 1);
        float fitted = CaptionBackdrop.desiredWidth(marked, paint);
        float shown = width("A much longer second paragraph here") + width(MORE);
        assertTrue("the second paragraph doesn't fit: " + fitted + " < " + shown, fitted >= shown);
        assertTrue("the hidden third paragraph still sets the width: " + fitted, fitted < width(caption));
    }

    /**
     * Pass 12's reel on the S22: a short first line over a shorter one, folded to the first. Facebook's
     * width was the first line's alone, with no room for the "more", so Facebook cut the line to
     * "#P... more". The width has room for both now.
     */
    @Test
    public void aCaptionWhoseShownLineIsWidestHasRoomForItsMore() {
        String caption = "#Prayer\n#run";
        CharSequence marked = CaptionBackdrop.foldedText(caption, 1, MORE, 1);
        float fitted = CaptionBackdrop.desiredWidth(marked, paint);
        float shown = width("#Prayer") + width(MORE);
        assertTrue("the first line has no room for its more: " + fitted + " < " + shown, fitted >= shown);
        assertTrue("more than a space to spare: " + fitted, fitted <= shown + paint.measureText(" ") + 1f);
        assertTrue("the widened caption isn't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.FOLD_FITTED + " 1"));

        String longer = "A first line that's a good deal longer than the tags under it\n#tag";
        float longFitted = CaptionBackdrop.desiredWidth(CaptionBackdrop.foldedText(longer, 1, MORE, 1), paint);
        assertTrue("a long first line has no room for its more: " + longFitted,
                longFitted >= width("A first line that's a good deal longer than the tags under it") + width(MORE));
    }

    /** The "more" goes after the last line shown, so a wider line above it needs no room for it. */
    @Test
    public void theMoreTakesRoomOnlyOnTheLastLineShown() {
        String caption = "A first line that's a good deal longer than the rest\nShort\n#tag #tag";
        CharSequence marked = CaptionBackdrop.foldedText(caption, 2, MORE, 1);
        assertEquals("the first line isn't the width",
                width(caption), CaptionBackdrop.desiredWidth(marked, paint), 0f);
        String line = statusLine();
        assertFalse("a caption at Facebook's own width was counted as fitted: " + line,
                line != null && line.contains(CaptionBackdrop.FOLD_FITTED));
    }

    @Test
    public void everyOtherTextKeepsFacebooksWidth() {
        assertEquals(width(CAPTION), CaptionBackdrop.desiredWidth(CAPTION, paint), 0f);
        SpannableString plain = new SpannableString(CAPTION);
        assertEquals(width(plain), CaptionBackdrop.desiredWidth(plain, paint), 0f);
        assertEquals(width(""), CaptionBackdrop.desiredWidth("", paint), 0f);
    }

    @Test
    public void aMarkedCaptionEqualsOnlyOneFoldedTheSameWay() {
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1);
        assertEquals("two builds of one folded caption differ", marked, CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1));
        assertEquals(marked.hashCode(), CaptionBackdrop.foldedText(CAPTION, 1, MORE, 1).hashCode());
        assertNotEquals("a marked caption equals the plain one", marked, new SpannableString(CAPTION));
        assertNotEquals("one folded to another line count equals it", marked, CaptionBackdrop.foldedText(CAPTION, 2, MORE + "!", 1));
        assertNotEquals("one cut the other way equals it", marked, CaptionBackdrop.foldedText(CAPTION, 1, MORE, 0));
        assertNotEquals("one with the cut not known equals it", marked, CaptionBackdrop.foldedText(CAPTION, 1, MORE, -1));
    }

    /** A reel's width for its caption, wider than every line here and its "more". */
    private static final int REEL = 1000;

    /**
     * Facebook 588's cut of a folded caption's last line shown, to fit its "more" (LX/02vm;->truncateText),
     * for a left-to-right line with no pictures in it, laid out [width] wide: where the text shown ends
     * and the "more" goes on. [keepsLast] is Facebook's enableFixForTextEllipsisOffset.
     */
    private int facebookCut(String text, int lines, int width, boolean keepsLast) {
        StaticLayout layout = StaticLayout.Builder.obtain(text, 0, text.length(), paint, width)
                .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build();
        int line = layout.getLineCount() - 1;
        int lineStart = layout.getLineStart(line);
        int lineEnd = layout.getLineEnd(line);
        float advance = width - width(MORE);
        int cut = paint.getOffsetForAdvance(text, lineStart, lineEnd, lineStart, lineEnd, false, advance);
        if (cut <= 0) return text.length();
        if (!keepsLast) cut--;
        if (layout.getEllipsisCount(line) > 0) cut = Math.min(cut, lineStart + layout.getEllipsisStart(line));
        cut = Math.min(cut, text.length());
        if (Character.isLowSurrogate(text.charAt(cut))) {
            BreakIterator characters = BreakIterator.getCharacterInstance();
            characters.setText(text);
            cut = characters.preceding(cut);
        }
        return cut;
    }

    /**
     * Pass 16's reels on the S22: a folded caption's box still ran about a character and a space past its
     * "more". 588 cuts the last line shown one character before the nearest place for its "more" while
     * Facebook's switch for it is off, so a caption measured for the whole line and its "more" had room
     * the line never used. Measured to Facebook's own cut, either way the switch is: the cut keeps what
     * it keeps at the reel's width, the line and its "more" fit, and there's no more room than the cut
     * needs, at most half the line's last character.
     */
    @Test
    public void aFoldedCaptionIsAsWideAsFacebooksCutAndItsMore() {
        String wolf = new String(Character.toChars(0x1F43A));
        assertTrue("the wolf doesn't draw: " + paint.measureText(wolf), paint.measureText(wolf) > 1f);
        String[] captions = {
                CAPTION,
                "#Prayer\n#run",
                "Day one\nA much longer second paragraph here\n#one #two #three #four #five #six #seven #eight",
                "Good boy " + wolf + "\n#wolf #husky #snow #zoomies #goodboy #dogsofinstagram #bringyourdog",
        };
        int[] folds = {1, 1, 2, 1};
        for (int at = 0; at < captions.length; at++) {
            String caption = captions[at];
            int lines = folds[at];
            int lineStart = 0;
            for (int line = 1; line < lines; line++) lineStart = caption.indexOf('\n', lineStart) + 1;
            int lineEnd = caption.indexOf('\n', lineStart);
            float last = paint.measureText(caption, caption.offsetByCodePoints(lineEnd, -1), lineEnd);
            // A phone's font gives the line break no width; where this one gives it some, Facebook's
            // nearest place at the reel's width is after it, and the cut needs half of it instead.
            float lineBreak = paint.getRunAdvance(caption, lineStart, lineEnd + 1, lineStart, lineEnd + 1, false, lineEnd + 1)
                    - paint.getRunAdvance(caption, lineStart, lineEnd + 1, lineStart, lineEnd + 1, false, lineEnd);
            float step = lineBreak > 0.01f ? lineBreak : last;
            for (int keeps = 0; keeps <= 1; keeps++) {
                boolean keepsLast = keeps == 1;
                String name = "\"" + caption.substring(lineStart, lineEnd) + "\" cut "
                        + (keepsLast ? "with" : "without") + " the switch";
                float measured = CaptionBackdrop.desiredWidth(CaptionBackdrop.foldedText(caption, lines, MORE, keeps), paint);
                int fitted = (int) Math.ceil(measured);
                int cut = facebookCut(caption, lines, fitted, keepsLast);
                assertEquals(name + ": cut elsewhere at " + fitted, facebookCut(caption, lines, REEL, keepsLast), cut);
                assertTrue(name + ": Facebook's cut lost the line", cut > lineStart);
                float shown = Layout.getDesiredWidth(caption, lineStart, cut, paint) + width(MORE);
                assertTrue(name + ": the line and its more don't fit: " + shown + " > " + fitted, shown <= fitted);
                // The line kept whole needs no more than itself and its more.
                float spare = keepsLast && lineBreak <= 0.01f ? 2.5f : step / 2 + 2.5f;
                assertTrue(name + ": " + (fitted - shown) + " to spare past the more, over " + spare
                        + " (line break " + lineBreak + ")", fitted - shown <= spare);
            }
        }
    }

    /** Without Facebook's switch the patch can read, the caption keeps room for either cut. */
    @Test
    public void withFacebooksSwitchNotKnownTheCaptionHasRoomForEitherCut() {
        String line = "EVRRY DAY IM SHUFFLIN";
        float measured = CaptionBackdrop.desiredWidth(CaptionBackdrop.foldedText(CAPTION, 1, MORE, -1), paint);
        int fitted = (int) Math.ceil(measured);
        for (int keeps = 0; keeps <= 1; keeps++) {
            assertEquals("cut elsewhere at " + fitted, facebookCut(CAPTION, 1, REEL, keeps == 1), facebookCut(CAPTION, 1, fitted, keeps == 1));
        }
        assertTrue("no room for the line, its more and a space: " + measured,
                measured >= width(line) + width(MORE) + paint.measureText(" ") - 0.01f);
    }

    @Test
    public void aParagraphIsHiddenOnlyWhenSomethingFollowsTheLastShownLineBreak() {
        assertTrue(CaptionBackdrop.hidesParagraphs("a\nb", 1));
        assertFalse("a trailing line break hides nothing", CaptionBackdrop.hidesParagraphs("a\n", 1));
        assertFalse(CaptionBackdrop.hidesParagraphs("a\nb", 2));
        assertTrue(CaptionBackdrop.hidesParagraphs("a\n\nb", 2));
        assertFalse(CaptionBackdrop.hidesParagraphs("", 1));
    }
}
