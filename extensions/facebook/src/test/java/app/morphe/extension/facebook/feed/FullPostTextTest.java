/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Show full post text: with the switch on, the text Facebook cut for See more is answered with
 * null, the answer Facebook gets for text that already fits, and counted. A post starts whole, a
 * tap folds it back to See more and another opens it (#354). Off, paused or with nothing cut,
 * Facebook's answer stands.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FullPostTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        HookStatus.clear();
        FullPostText.forgetForTests();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SHOW_FULL_POST_TEXT.resetToDefault();
        Settings.SHOW_FULL_REEL_CAPTIONS.resetToDefault();
        Settings.PLAIN_POST_TEXT.resetToDefault();
        HookStatus.clear();
        FullPostText.forgetForTests();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.FULL_POST_TEXT + ":")) return line;
        }
        return null;
    }

    /** A story as Facebook's GraphQL model hands it over: its id read by key, like BaseModelWithTree. */
    public static final class Story {
        private final String id;

        Story(String id) {
            this.id = id;
        }

        public final String getCachedString(int key) {
            return key == FullPostText.STORY_ID ? id : null;
        }
    }

    private static SpannableString cut() {
        return new SpannableString("A long post... See more");
    }

    @Test
    public void offByDefaultTheCutStands() {
        assertFalse("the switch doesn't start off", Settings.SHOW_FULL_POST_TEXT.get());
        SpannableString cut = cut();
        assertSame(cut, FullPostText.cut(cut, new Story("1")));
        assertTrue("a post doesn't start cut", FullPostText.allowTruncation(true));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 2 found, 0 missing", statusLine());
    }

    @Test
    public void onTheWholeTextShows() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        assertNull("the post's text is still cut", FullPostText.cut(cut(), new Story("1")));
        assertNull("text that fits was given a cut", FullPostText.cut(null, new Story("1")));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + FullPostText.KEPT_WHOLE + " 1", statusLine());
    }

    @Test
    public void onAPostStartsWhole() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        assertFalse("a post still starts cut", FullPostText.allowTruncation(true));
        assertFalse(FullPostText.allowTruncation(false));
        // A post that starts whole never reaches the cutter, so its first state is what counts the run.
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing", statusLine());
    }

    @Test
    public void aReelCaptionStartsWholeOnlyWithTheSwitchOn() {
        assertFalse("a reel caption started whole with the switch off", FullPostText.reelCaptionExpanded(false));
        assertTrue("Facebook's own expanded start was folded", FullPostText.reelCaptionExpanded(true));
        Settings.SHOW_FULL_REEL_CAPTIONS.save(true);
        assertTrue("a reel caption still starts cut", FullPostText.reelCaptionExpanded(false));
        assertTrue(FullPostText.reelCaptionExpanded(true));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a paused Hushfacebook still started a reel caption whole", FullPostText.reelCaptionExpanded(false));
        PauseForTests.resume();
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullPostText.REEL_CAPTION_WHOLE + " 1", statusLine());
    }

    /** #398: feed posts and reel captions each follow their own switch. */
    @Test
    public void feedPostsAndReelCaptionsHaveSeparateSwitches() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        assertNull("the feed switch didn't show a post whole", FullPostText.cut(cut(), new Story("1")));
        assertFalse("the feed switch alone started a reel caption whole", FullPostText.reelCaptionExpanded(false));

        Settings.SHOW_FULL_POST_TEXT.save(false);
        Settings.SHOW_FULL_REEL_CAPTIONS.save(true);
        SpannableString cut = cut();
        assertSame("the reel switch alone showed a post whole", cut, FullPostText.cut(cut, new Story("1")));
        assertTrue("the reel switch alone started a post whole", FullPostText.allowTruncation(true));
        assertTrue("the reel switch didn't start a reel caption whole", FullPostText.reelCaptionExpanded(false));
    }

    @Test
    public void aTapFoldsThePostAndAnotherOpensIt() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        Story story = new Story("1234");

        FullPostText.truncation(story, true);
        SpannableString cut = cut();
        assertSame("the folded post shows whole", cut, FullPostText.cut(cut, story));
        // Facebook builds the post again with a fresh model of the same story.
        assertSame("the folded post shows whole once it's built again", cut, FullPostText.cut(cut, new Story("1234")));
        assertNull("another post was folded too", FullPostText.cut(cut(), new Story("5678")));

        FullPostText.truncation(story, false);
        assertNull("the opened post is still cut", FullPostText.cut(cut(), story));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 4, 2 found, 0 missing. Counted: "
                + FullPostText.KEPT_FOLDED + " 2, " + FullPostText.KEPT_WHOLE + " 2", statusLine());
    }

    @Test
    public void aStoryWithNoIdIsKnownByItself() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        Object story = new Object();
        FullPostText.truncation(story, true);
        SpannableString cut = cut();
        assertSame(cut, FullPostText.cut(cut, story));
        assertNull(FullPostText.cut(cut(), new Object()));
        assertNull("a missing story was folded", FullPostText.cut(cut(), null));
    }

    @Test
    public void offTapsAreFacebooksOwn() {
        Story story = new Story("1234");
        FullPostText.truncation(story, true);
        Settings.SHOW_FULL_POST_TEXT.save(true);
        assertNull("a tap made with the switch off folded the post", FullPostText.cut(cut(), story));
    }

    @Test
    public void theOldestFoldGoesFirst() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        for (int i = 0; i <= FullPostText.MAX_FOLDED; i++) FullPostText.truncation(new Story("s" + i), true);
        assertNull("the oldest fold stayed", FullPostText.cut(cut(), new Story("s0")));
        SpannableString cut = cut();
        assertSame(cut, FullPostText.cut(cut, new Story("s" + FullPostText.MAX_FOLDED)));
    }

    @Test
    public void pausedTheCutStands() {
        Settings.SHOW_FULL_POST_TEXT.save(true);
        SpannableString cut = cut();
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertSame("a Hushfacebook paused by " + reason + " still showed the whole text", cut, FullPostText.cut(cut, new Story("1")));
            assertTrue("a Hushfacebook paused by " + reason + " still started a post whole", FullPostText.allowTruncation(true));
            PauseForTests.resume();
        }
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 2 found, 0 missing", statusLine());
    }

    /**
     * A group post's rich text as Facebook's message builder hands it over (#639): a heading made
     * bigger and bold, a line in the code font, a bold italic word, a paragraph gap sized over a
     * line break, and a link color.
     */
    private static SpannableStringBuilder richPost() {
        SpannableStringBuilder text = new SpannableStringBuilder();
        text.append("So Beautiful");
        text.setSpan(new RelativeSizeSpan(1.28f), 0, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), 0, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append("\n");
        text.setSpan(new AbsoluteSizeSpan(8, true), 12, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int code = text.length();
        text.append("npm install");
        text.setSpan(new TypefaceSpan("monospace"), code, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append(" and ");
        int both = text.length();
        text.append("really");
        text.setSpan(new StyleSpan(Typeface.BOLD_ITALIC), both, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append(" ");
        int big = text.length();
        text.append("big");
        text.setSpan(new AbsoluteSizeSpan(30, true), big, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(0xff1877f2), big, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    @Test
    public void plainPostTextTakesTheBoldSizesAndCodeFontOff() {
        Settings.PLAIN_POST_TEXT.save(true);
        SpannableStringBuilder post = richPost();
        int before = post.getSpans(0, post.length(), Object.class).length;

        Spannable plain = FullPostText.plain(post);

        assertEquals(post.toString(), plain.toString());
        assertEquals("a heading stayed bigger", 0, plain.getSpans(0, plain.length(), RelativeSizeSpan.class).length);
        assertEquals("a line stayed in the code font", 0, plain.getSpans(0, plain.length(), TypefaceSpan.class).length);
        for (StyleSpan style : plain.getSpans(0, plain.length(), StyleSpan.class)) {
            assertEquals("bold stayed on " + plain.subSequence(plain.getSpanStart(style), plain.getSpanEnd(style)),
                    Typeface.ITALIC, style.getStyle());
        }
        StyleSpan[] italic = plain.getSpans(0, plain.length(), StyleSpan.class);
        assertEquals("bold italic lost its italic", 1, italic.length);
        assertEquals("really", plain.subSequence(plain.getSpanStart(italic[0]), plain.getSpanEnd(italic[0])).toString());
        AbsoluteSizeSpan[] sizes = plain.getSpans(0, plain.length(), AbsoluteSizeSpan.class);
        assertEquals("the paragraph gap went or the sized word kept its size", 1, sizes.length);
        assertEquals("\n", plain.subSequence(plain.getSpanStart(sizes[0]), plain.getSpanEnd(sizes[0])).toString());
        assertEquals("the link color went", 1, plain.getSpans(0, plain.length(), ForegroundColorSpan.class).length);
        assertEquals("Facebook's own text lost its spans", before, post.getSpans(0, post.length(), Object.class).length);
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullPostText.PLAIN + " 1", statusLine());
    }

    @Test
    public void plainPostTextLeavesTextAloneWhenOffPausedOrUnstyled() {
        SpannableStringBuilder post = richPost();
        assertSame("off, the text changed", post, FullPostText.plain(post));
        Settings.PLAIN_POST_TEXT.save(true);
        SpannableString unstyled = new SpannableString("Just words");
        unstyled.setSpan(new StyleSpan(Typeface.ITALIC), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame("a post with nothing to take off was copied", unstyled, FullPostText.plain(unstyled));
        assertNull(FullPostText.plain(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("a paused Hushfacebook still changed the text", post, FullPostText.plain(post));
        PauseForTests.resume();
        assertTrue("Show full post text's own switch turned this on", FullPostText.plain(post) != post);
        assertFalse(Settings.SHOW_FULL_POST_TEXT.get());
    }

    /**
     * #639 (2026-12-13): with Plain post text on, a short post its writer styled still showed big.
     * 589 sets that style's size, up to 36 sp, on the post's text itself, where 0 means the size every
     * other post has, so the hook answers 0.
     */
    @Test
    public void plainPostTextTakesAStyledPostsOwnSizeOff() {
        // 30 sp at the S22's 2.625.
        int big = 79;
        assertEquals("off, the size changed", big, FullPostText.plainSize(big));
        Settings.PLAIN_POST_TEXT.save(true);
        assertEquals("the styled post kept its own size", 0, FullPostText.plainSize(big));
        assertEquals("a post with no size of its own got one", 0, FullPostText.plainSize(0));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullPostText.PLAIN_SIZE + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("a paused Hushfacebook still changed the size", big, FullPostText.plainSize(big));
    }

    /**
     * Discussion #639 on 590: a short post on a colored background kept its big text with Plain post
     * text on. Facebook hands that text its background style's size as a Float, where null means the
     * size every other post has, so the hook answers null.
     */
    @Test
    public void plainPostTextTakesAColoredBackgroundPostsSizeOff() {
        Float big = 24f;
        assertSame("off, the size changed", big, FullPostText.plainBackgroundSize(big));
        assertNull("off, a post with no size of its own got one", FullPostText.plainBackgroundSize(null));
        Settings.PLAIN_POST_TEXT.save(true);
        assertNull("the colored background post kept its big size", FullPostText.plainBackgroundSize(big));
        assertNull("a post with no size of its own got one", FullPostText.plainBackgroundSize(null));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullPostText.PLAIN_BACKGROUND_SIZE + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("a paused Hushfacebook still changed the size", big, FullPostText.plainBackgroundSize(big));
    }

    /** A stand-in for Facebook's text styles, which keep their names in the app (590 `LX/02wi;`). */
    private enum TextStyle { BODY_1, BODY_3, HEADLINE_0_EMPHASIZED, META_1 }

    /** A style set with a headline style and no body style. */
    private enum NoBody { HEADLINE_0_EMPHASIZED, META_1 }

    /**
     * Discussion #639, read from 589 and 590 (2026-12-18): Facebook's immersive component draws a
     * text post under 164 characters in the headline style HEADLINE_0_EMPHASIZED, big and bold, and a
     * longer one in BODY_3. With Plain post text on, the headline style gives way to BODY_3, so the
     * short post reads at the size every other post has. Any other style, a set with no BODY_3, the
     * switch off and a paused Hushfacebook keep the style.
     */
    @Test
    public void plainPostTextGivesAShortTextPostTheBodyStyle() {
        assertSame("off, the style changed", TextStyle.HEADLINE_0_EMPHASIZED,
                FullPostText.plainTextPostStyle(TextStyle.HEADLINE_0_EMPHASIZED));
        Settings.PLAIN_POST_TEXT.save(true);
        assertSame("the short text post kept its big headline style", TextStyle.BODY_3,
                FullPostText.plainTextPostStyle(TextStyle.HEADLINE_0_EMPHASIZED));
        assertSame("the long text post's style changed", TextStyle.BODY_3, FullPostText.plainTextPostStyle(TextStyle.BODY_3));
        assertSame("another style changed", TextStyle.META_1, FullPostText.plainTextPostStyle(TextStyle.META_1));
        assertSame("a style set with no body style lost its style", NoBody.HEADLINE_0_EMPHASIZED,
                FullPostText.plainTextPostStyle(NoBody.HEADLINE_0_EMPHASIZED));
        assertNull(FullPostText.plainTextPostStyle(null));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullPostText.PLAIN_TEXT_POST + " 1", statusLine());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("a paused Hushfacebook still changed the style", TextStyle.HEADLINE_0_EMPHASIZED,
                FullPostText.plainTextPostStyle(TextStyle.HEADLINE_0_EMPHASIZED));
    }
}
