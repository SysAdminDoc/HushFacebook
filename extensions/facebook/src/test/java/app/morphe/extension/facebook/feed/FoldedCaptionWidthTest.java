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

import android.text.Layout;
import android.text.NoCopySpan;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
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
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE);
        assertTrue("a caption folded to one line over its hashtags isn't marked", marked instanceof CaptionBackdrop.FoldedCaption);
        assertEquals("the marked caption reads differently", CAPTION, marked.toString());
        assertEquals(1, ((CaptionBackdrop.FoldedCaption) marked).lines);
        assertEquals(MORE, ((CaptionBackdrop.FoldedCaption) marked).more.toString());

        assertSame("an open caption was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, Integer.MAX_VALUE, MORE));
        assertSame("a caption showing every paragraph was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 3, MORE));
        String oneParagraph = "Sunset at the lake with the whole family and the dog";
        assertSame("a one-paragraph caption was marked", oneParagraph, CaptionBackdrop.foldedText(oneParagraph, 1, MORE));
        assertSame("a caption with no more was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 1, null));
        assertSame("a caption with an empty more was marked", CAPTION, CaptionBackdrop.foldedText(CAPTION, 1, ""));
        assertSame("a marked caption was marked again", marked, CaptionBackdrop.foldedText(marked, 1, MORE));
        assertEquals(null, CaptionBackdrop.foldedText(null, 1, MORE));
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
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE);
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
        CharSequence remarked = CaptionBackdrop.foldedText(copy, 2, MORE);
        CaptionBackdrop.Fold[] marks = ((Spanned) remarked).getSpans(0, remarked.length(), CaptionBackdrop.Fold.class);
        assertEquals("a caption marked twice", 1, marks.length);
        assertEquals("the copy kept its old line limit", 2, marks[0].lines);
    }

    @Test
    public void theMarkedCopyKeepsTheCaptionsLinksAndLeavesOneThatCantBeCopied() {
        SpannableString linked = new SpannableString(CAPTION);
        int tag = CAPTION.indexOf('#');
        linked.setSpan(new URLSpan("https://www.facebook.com/hashtag/goldenretriever"), tag, tag + 16, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        CharSequence marked = CaptionBackdrop.foldedText(linked, 1, MORE);
        assertTrue(marked instanceof CaptionBackdrop.FoldedCaption);
        URLSpan[] links = ((Spanned) marked).getSpans(0, marked.length(), URLSpan.class);
        assertEquals("the hashtag's link didn't come along", 1, links.length);
        assertEquals(tag, ((Spanned) marked).getSpanStart(links[0]));

        SpannableString watched = new SpannableString(CAPTION);
        watched.setSpan(new NoCopySpan.Concrete(), 0, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame("a caption with a span a copy drops was marked", watched, CaptionBackdrop.foldedText(watched, 1, MORE));
    }

    @Test
    public void aMarkedCaptionMeasuresToItsFirstLineAndItsMore() {
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE);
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
        CharSequence marked = CaptionBackdrop.foldedText(caption, 2, MORE);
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
        CharSequence marked = CaptionBackdrop.foldedText(caption, 1, MORE);
        float fitted = CaptionBackdrop.desiredWidth(marked, paint);
        float shown = width("#Prayer") + width(MORE);
        assertTrue("the first line has no room for its more: " + fitted + " < " + shown, fitted >= shown);
        assertTrue("more than a space to spare: " + fitted, fitted <= shown + paint.measureText(" ") + 1f);
        assertTrue("the widened caption isn't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.FOLD_FITTED + " 1"));

        String longer = "A first line that's a good deal longer than the tags under it\n#tag";
        float longFitted = CaptionBackdrop.desiredWidth(CaptionBackdrop.foldedText(longer, 1, MORE), paint);
        assertTrue("a long first line has no room for its more: " + longFitted,
                longFitted >= width("A first line that's a good deal longer than the tags under it") + width(MORE));
    }

    /** The "more" goes after the last line shown, so a wider line above it needs no room for it. */
    @Test
    public void theMoreTakesRoomOnlyOnTheLastLineShown() {
        String caption = "A first line that's a good deal longer than the rest\nShort\n#tag #tag";
        CharSequence marked = CaptionBackdrop.foldedText(caption, 2, MORE);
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
        CharSequence marked = CaptionBackdrop.foldedText(CAPTION, 1, MORE);
        assertEquals("two builds of one folded caption differ", marked, CaptionBackdrop.foldedText(CAPTION, 1, MORE));
        assertEquals(marked.hashCode(), CaptionBackdrop.foldedText(CAPTION, 1, MORE).hashCode());
        assertNotEquals("a marked caption equals the plain one", marked, new SpannableString(CAPTION));
        assertNotEquals("one folded to another line count equals it", marked, CaptionBackdrop.foldedText(CAPTION, 2, MORE + "!"));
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
