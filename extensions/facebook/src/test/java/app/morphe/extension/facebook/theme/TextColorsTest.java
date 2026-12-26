/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.ColorMatrix;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.style.URLSpan;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Text and splash colors (#721): each of the six rows colors its own part and nothing else, a blank
 * row, a paused Facebook or settings not read yet keep Facebook's colors, and a post's links keep theirs.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TextColorsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for Facebook's FDS color tokens: only the names count. */
    private enum Token { PRIMARY_TEXT, SECONDARY_TEXT, ACCENT, SECONDARY_TEXT_ON_MEDIA, SECONDARY_TEXT_ON_COLOR }

    private static final int GREEN = 0xFF2ECC71;

    @After
    public void restore() {
        PauseForTests.resume();
        for (TextColors.Part part : TextColors.Part.values()) TextColors.setting(part).resetToDefault();
        HookStatus.clear();
    }

    private static int[] colours(CharSequence text) {
        if (!(text instanceof Spanned)) return new int[0];
        Spanned spanned = (Spanned) text;
        ForegroundColorSpan[] spans = spanned.getSpans(0, spanned.length(), ForegroundColorSpan.class);
        int[] found = new int[spans.length];
        for (int at = 0; at < spans.length; at++) found[at] = spans[at].getForegroundColor();
        return found;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(TextColors.FAMILY + ":")) return line;
        }
        return "";
    }

    /** How many times the status line counted [what], or -1 when it names no such count. */
    private static long counted(String what) {
        String line = statusLine();
        int at = line.indexOf(". Counted: ");
        if (at < 0) return -1;
        for (String count : line.substring(at + ". Counted: ".length()).split(", ")) {
            if (count.startsWith(what + " ") && count.substring(what.length() + 1).matches("[0-9]+")) {
                return Long.parseLong(count.substring(what.length() + 1));
            }
        }
        return -1;
    }

    /** The picked span over [text]'s [start] to [end], or null. */
    private static TextColors.Picked pickedAt(Spanned text, int start, int end) {
        for (TextColors.Picked span : text.getSpans(0, text.length(), TextColors.Picked.class)) {
            if (text.getSpanStart(span) == start && text.getSpanEnd(span) == end) return span;
        }
        return null;
    }

    @Test
    public void eachPartKeepsItsCodeInItsOwnRow() {
        assertSame(Settings.POST_TEXT_COLOR, TextColors.setting(TextColors.Part.POST_TEXT));
        assertSame(Settings.NAME_COLOR, TextColors.setting(TextColors.Part.NAME));
        assertSame(Settings.STORY_NAME_COLOR, TextColors.setting(TextColors.Part.STORY_NAME));
        assertSame(Settings.BUTTON_COLOR, TextColors.setting(TextColors.Part.BUTTON));
        assertSame(Settings.COUNT_COLOR, TextColors.setting(TextColors.Part.COUNT));
        assertSame(Settings.SPLASH_LOGO_COLOR, TextColors.setting(TextColors.Part.SPLASH_LOGO));
        for (TextColors.Part part : TextColors.Part.values()) {
            StringSetting row = TextColors.setting(part);
            assertEquals(row.key + " starts blank", "", row.defaultValue);
            assertTrue(row.key + " needs a restart", row.rebootApp);
        }
    }

    @Test
    public void blankRowsKeepEverythingAsFacebookMadeIt() {
        Spannable post = new SpannableString("A post");
        assertSame(post, TextColors.postText(post));
        assertSame("Ann", TextColors.name("Ann"));
        assertSame("Ann", TextColors.storyName("Ann"));
        assertSame("Like", TextColors.buttonText(true, Token.SECONDARY_TEXT, "Like"));
        TextPaint paint = new TextPaint();
        assertSame(paint, TextColors.countPaint(paint));
        GradientDrawable logo = new GradientDrawable();
        assertSame(logo, TextColors.splashLogo(logo));
        assertNull(logo.getColorFilter());
    }

    @Test
    public void refusedCodesKeepFacebooksColor() {
        for (String refused : new String[]{"green", "#802ECC71", "#12345"}) {
            Settings.NAME_COLOR.save(refused);
            assertSame(refused, "Ann", TextColors.name("Ann"));
        }
    }

    @Test
    public void aPostTakesThePickWhereNothingElseColorsIt() {
        Settings.POST_TEXT_COLOR.save("#2ECC71");
        SpannableString post = new SpannableString("Read this at example.com today");
        int link = post.toString().indexOf("example.com");
        post.setSpan(new URLSpan("https://example.com"), link, link + 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        post.setSpan(new StyleSpan(1), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // Facebook's own color over all of it is the default the pick replaces.
        post.setSpan(new ForegroundColorSpan(0xFF050505), 0, post.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        Spannable coloured = TextColors.postText(post);
        assertNotSame(post, coloured);
        assertEquals(post.toString(), coloured.toString());
        assertNotNull("before the link", pickedAt(coloured, 0, link));
        assertNotNull("after the link", pickedAt(coloured, link + 11, post.length()));
        assertEquals("the link keeps its own", 2, coloured.getSpans(0, coloured.length(), TextColors.Picked.class).length);
        assertEquals(GREEN, pickedAt(coloured, 0, link).getForegroundColor());
        assertEquals("the bold stays", 1, coloured.getSpans(0, coloured.length(), StyleSpan.class).length);
        assertEquals(1, coloured.getSpans(0, coloured.length(), URLSpan.class).length);

        assertSame("a second way through the builder colors nothing twice", coloured, TextColors.postText(coloured));
        assertEquals(statusLine(), 1, counted(TextColors.POST_TEXT_COLORED));
    }

    @Test
    public void aPostAllLinkKeepsItsOwnAndAnEmptyOneIsLeft() {
        Settings.POST_TEXT_COLOR.save("#2ECC71");
        SpannableString link = new SpannableString("example.com");
        link.setSpan(new URLSpan("https://example.com"), 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        link.setSpan(new ForegroundColorSpan(0xFF0064D1), 7, 11, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        assertSame(link, TextColors.postText(link));
        Spannable empty = new SpannableString("");
        assertSame(empty, TextColors.postText(empty));
        assertNull(TextColors.postText(null));
    }

    @Test
    public void thePickedSpanEqualsAnotherOfItsColor() {
        assertEquals(new TextColors.Picked(GREEN), new TextColors.Picked(GREEN));
        assertEquals(new TextColors.Picked(GREEN).hashCode(), new TextColors.Picked(GREEN).hashCode());
        assertTrue(!new TextColors.Picked(GREEN).equals(new TextColors.Picked(0xFF000000)));
        assertTrue(!new TextColors.Picked(GREEN).equals(new ForegroundColorSpan(GREEN)));
    }

    @Test
    public void namesTakeTheirOwnPickOverAllOfThem() {
        Settings.NAME_COLOR.save("#2ecc71");
        SpannableString bold = new SpannableString("Ann Lee");
        bold.setSpan(new ForegroundColorSpan(0xFF050505), 0, 7, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        CharSequence name = TextColors.name(bold);
        assertEquals("Ann Lee", name.toString());
        ForegroundColorSpan[] spans = ((Spanned) name).getSpans(0, 7, ForegroundColorSpan.class);
        assertEquals("Facebook's color stays under the pick", 2, spans.length);
        assertTrue("the pick is laid last, so it wins", spans[spans.length - 1] instanceof TextColors.Picked);
        assertEquals(GREEN, spans[spans.length - 1].getForegroundColor());
        assertSame("the story name row is its own", "Ann", TextColors.storyName("Ann"));

        Settings.STORY_NAME_COLOR.save("#FF00AA");
        assertEquals(0xFFFF00AA, colours(TextColors.storyName("Ann"))[0]);
        assertEquals(statusLine(), 1, counted(TextColors.NAME_COLORED));
        assertEquals(statusLine(), 1, counted(TextColors.STORY_NAME_COLORED));
    }

    @Test
    public void buttonWordsTakeTheButtonPickAndCountsTheCountPick() {
        Settings.BUTTON_COLOR.save("#2ECC71");
        Settings.COUNT_COLOR.save("#FF00AA");
        assertEquals(GREEN, colours(TextColors.buttonText(true, Token.SECONDARY_TEXT, "Like"))[0]);
        assertEquals(GREEN, colours(TextColors.buttonText(true, Token.PRIMARY_TEXT, "Comment"))[0]);
        assertEquals("a count beside a button", 0xFFFF00AA, colours(TextColors.buttonText(true, Token.SECONDARY_TEXT, "1.2K"))[0]);
        assertEquals(0xFFFF00AA, colours(TextColors.buttonText(true, Token.SECONDARY_TEXT, "12"))[0]);

        assertSame("a pressed Like's own color stays", "Like", TextColors.buttonText(true, Token.ACCENT, "Like"));
        assertSame("over a photo stays", "Like", TextColors.buttonText(true, Token.SECONDARY_TEXT_ON_MEDIA, "Like"));
        assertSame("not under a post", "Like", TextColors.buttonText(false, Token.SECONDARY_TEXT, "Like"));
        assertSame("a token that isn't an enum", "Like", TextColors.buttonText(true, "SECONDARY_TEXT", "Like"));
        assertSame("no token", "Like", TextColors.buttonText(true, null, "Like"));
        assertNull(TextColors.buttonText(true, Token.SECONDARY_TEXT, null));

        Settings.COUNT_COLOR.resetToDefault();
        assertSame("a blank count row leaves counts", "12", TextColors.buttonText(true, Token.SECONDARY_TEXT, "12"));
        assertEquals("the label still takes its pick", GREEN, colours(TextColors.buttonText(true, Token.SECONDARY_TEXT, "Share"))[0]);
    }

    /** The reactions bar Facebook draws with FDS: every count in it takes the count pick, names alone too. */
    @Test
    public void theFdsBarsCountsTakeTheCountPickOnPlainText() {
        assertSame("a blank count row leaves them", "12 comments", TextColors.barCount(true, Token.SECONDARY_TEXT, "12 comments"));
        Settings.COUNT_COLOR.save("#FF00AA");
        Settings.BUTTON_COLOR.save("#2ECC71");
        assertEquals(0xFFFF00AA, colours(TextColors.barCount(true, Token.SECONDARY_TEXT, "12 comments"))[0]);
        assertEquals(0xFFFF00AA, colours(TextColors.barCount(true, Token.PRIMARY_TEXT, "3 shares"))[0]);
        assertEquals("a reaction count of one name is a count too", 0xFFFF00AA,
                colours(TextColors.barCount(true, Token.SECONDARY_TEXT, "Ann Lee"))[0]);
        assertEquals(statusLine(), 3, counted(TextColors.COUNT_COLORED));

        assertSame("over a photo stays", "12", TextColors.barCount(true, Token.SECONDARY_TEXT_ON_MEDIA, "12"));
        assertSame("on a color stays", "12", TextColors.barCount(true, Token.SECONDARY_TEXT_ON_COLOR, "12"));
        assertSame("a reaction count made outside the bar stays", "12", TextColors.barCount(false, Token.SECONDARY_TEXT, "12"));
        assertSame("a token that isn't an enum", "12", TextColors.barCount(true, "SECONDARY_TEXT", "12"));
        assertSame("no token", "12", TextColors.barCount(true, null, "12"));
        assertNull(TextColors.barCount(true, Token.SECONDARY_TEXT, null));
        assertSame("", TextColors.barCount(true, Token.SECONDARY_TEXT, ""));

        Runnable facebooks = () -> assertSame("12", TextColors.barCount(true, Token.SECONDARY_TEXT, "12"));
        SettingsContextRule.withoutContext(facebooks);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        facebooks.run();
    }

    @Test
    public void theCountPaintIsACopyAtFacebooksAlpha() {
        Settings.COUNT_COLOR.save("#2ECC71");
        TextPaint paint = new TextPaint();
        paint.setColor(0xCC65676B);
        paint.setTextSize(31f);
        TextPaint copy = TextColors.countPaint(paint);
        assertNotSame(paint, copy);
        assertEquals(0xCC2ECC71, copy.getColor());
        assertEquals(31f, copy.getTextSize(), 0f);
        assertEquals("Facebook's paint is left as it was", 0xCC65676B, paint.getColor());

        paint.setTextSize(40f);
        assertSame("one copy for each paint", copy, TextColors.countPaint(paint));
        assertEquals("the copy follows Facebook's paint", 40f, copy.getTextSize(), 0f);
        assertNull(TextColors.countPaint(null));
    }

    @Test
    public void theLogoMatrixTurnsTheBlueAndLeavesTheWhite() {
        ColorMatrix matrix = TextColors.logoMatrix(GREEN);
        assertEquals(0xFF2ECC71, apply(matrix, 0xFF0866FF));
        assertEquals(0xFFFFFFFF, apply(matrix, 0xFFFFFFFF));
        assertEquals("alpha stays", 0x80, apply(matrix, 0x800866FF) >>> 24);
        // A dark pick works the same way.
        assertEquals(0xFF101820, apply(TextColors.logoMatrix(0xFF101820), 0xFF0866FF));
    }

    @Test
    public void thePickedLogoTakesTheMatrix() {
        Settings.SPLASH_LOGO_COLOR.save("#2ECC71");
        GradientDrawable logo = new GradientDrawable();
        assertSame(logo, TextColors.splashLogo(logo));
        assertNotNull(logo.getColorFilter());
        assertNull(TextColors.splashLogo(null));
        assertEquals(statusLine(), 1, counted(TextColors.SPLASH_COLORED));
    }

    @Test
    public void pausedOrNotReadYetEverythingIsFacebooks() {
        for (TextColors.Part part : TextColors.Part.values()) TextColors.setting(part).save("#2ECC71");
        Runnable facebooks = () -> {
            Spannable post = new SpannableString("A post");
            assertSame(post, TextColors.postText(post));
            assertSame("Ann", TextColors.name("Ann"));
            assertSame("Ann", TextColors.storyName("Ann"));
            assertSame("Like", TextColors.buttonText(true, Token.SECONDARY_TEXT, "Like"));
            TextPaint paint = new TextPaint();
            assertSame(paint, TextColors.countPaint(paint));
            GradientDrawable logo = new GradientDrawable();
            assertSame(logo, TextColors.splashLogo(logo));
            assertNull(logo.getColorFilter());
        };
        SettingsContextRule.withoutContext(facebooks);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        facebooks.run();
    }

    /** [colour] through [matrix], rounded as the GPU would. */
    private static int apply(ColorMatrix matrix, int colour) {
        float[] m = matrix.getArray();
        float[] in = {(colour >> 16) & 0xFF, (colour >> 8) & 0xFF, colour & 0xFF, (colour >>> 24) & 0xFF};
        int[] out = new int[4];
        for (int row = 0; row < 4; row++) {
            float value = m[row * 5] * in[0] + m[row * 5 + 1] * in[1] + m[row * 5 + 2] * in[2] + m[row * 5 + 3] * in[3] + m[row * 5 + 4];
            out[row] = Math.max(0, Math.min(255, Math.round(value)));
        }
        return out[3] << 24 | out[0] << 16 | out[1] << 8 | out[2];
    }
}
