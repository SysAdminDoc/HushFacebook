/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;

import app.morphe.extension.facebook.font.FontFile;
import app.morphe.extension.facebook.font.FontFileTest;
import app.morphe.extension.facebook.font.OwnFont;
import app.morphe.extension.facebook.settings.HeaderFont;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Home header text (#230): saved words take the wordmark's place at its height and in its theme
 * color, come back when Facebook reloads its wordmark, and step the picked app icon aside. Blank,
 * Pause and a view that isn't an image keep Facebook's header.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HeaderTextTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        PatchFamilyForTests.reset();
        Settings.HEADER_TEXT.resetToDefault();
        Settings.HEADER_TEXT_FONT.resetToDefault();
        Settings.FONT_SOURCE.resetToDefault();
        OwnFont.fileChanged();
        File font = FontFile.file(RuntimeEnvironment.getApplication());
        if (font.exists()) assertTrue(font.delete());
        Settings.HEADER_PICTURE.resetToDefault();
        Settings.LOGO_EMOJI.resetToDefault();
        HeaderPicture.forget();
        File picture = HeaderPicture.file(RuntimeEnvironment.getApplication());
        if (picture.exists()) assertTrue(picture.delete());
        HookStatus.clear();
    }

    /** Facebook's header after its stock load: a wordmark bitmap 24 pixels high. */
    private static ImageView header(Drawable[] stock) {
        Context context = RuntimeEnvironment.getApplication();
        ImageView logo = new ImageView(context);
        stock[0] = new BitmapDrawable(context.getResources(), Bitmap.createBitmap(120, 24, Bitmap.Config.ARGB_8888));
        logo.setImageDrawable(stock[0]);
        logo.setScaleType(ImageView.ScaleType.MATRIX);
        return logo;
    }

    @Test
    public void savedWordsTakeTheWordmarksPlaceAtItsHeight() {
        assertEquals("the text starts blank", "", Settings.HEADER_TEXT.defaultValue);
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        Settings.HEADER_TEXT.save("Matt's feed");

        HeaderText.dress(logo);

        assertNotSame("the stock wordmark was replaced", stock[0], logo.getDrawable());
        assertTrue(logo.getDrawable() instanceof HeaderText.TextMark);
        assertEquals("the words", "Matt's feed", ((HeaderText.TextMark) logo.getDrawable()).text);
        assertEquals("the text keeps the wordmark's height", 24, logo.getDrawable().getIntrinsicHeight());
        assertTrue("the text is wider than tall", logo.getDrawable().getIntrinsicWidth() > 24);
        assertEquals("Facebook's own scale type stays", ImageView.ScaleType.MATRIX, logo.getScaleType());
    }

    /** The words dressed into a fresh header, as Facebook builds it, with [font] picked. */
    private static HeaderText.TextMark dressedIn(HeaderFont font) {
        Settings.HEADER_TEXT_FONT.save(font);
        ImageView logo = header(new Drawable[1]);
        HeaderText.dress(logo);
        return (HeaderText.TextMark) logo.getDrawable();
    }

    @Test
    public void theWordsDrawInTheHeaderTextFontPicked() {
        assertEquals("bold, as the words have always been", HeaderFont.BOLD, Settings.HEADER_TEXT_FONT.defaultValue);
        Settings.HEADER_TEXT.save("Matt's feed");

        Typeface bold = dressedIn(HeaderFont.BOLD).typeface();
        assertEquals(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), bold);
        assertTrue(bold.isBold());
        Typeface regular = dressedIn(HeaderFont.REGULAR).typeface();
        assertEquals(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL), regular);
        assertFalse("regular isn't bold", regular.isBold());
        assertEquals(Typeface.create(Typeface.SERIF, Typeface.BOLD), dressedIn(HeaderFont.SERIF).typeface());
        assertEquals(Typeface.create("cursive", Typeface.BOLD), dressedIn(HeaderFont.SCRIPT).typeface());
        assertEquals(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD), dressedIn(HeaderFont.MONOSPACE).typeface());
        for (HeaderFont font : HeaderFont.values()) {
            HeaderText.TextMark mark = dressedIn(font);
            assertEquals(font + " keeps the wordmark's height", 24, mark.getIntrinsicHeight());
            assertEquals(font + " keeps the words", "Matt's feed", mark.text);
        }
    }

    @Test
    public void yourFontIsThePickedFontFileInBoldAndBoldWhileNoneIsPicked() throws Exception {
        Settings.HEADER_TEXT.save("Matt's feed");
        Typeface bold = dressedIn(HeaderFont.BOLD).typeface();
        HeaderText.TextMark none = dressedIn(HeaderFont.YOUR_FONT);
        assertEquals("no font file picked draws in bold", bold, none.typeface());

        // A font file picked under Font file, with Use the system font left off.
        File copy = FontFile.file(RuntimeEnvironment.getApplication());
        FontFile.copy(new ByteArrayInputStream(FontFileTest.font(FontFileTest.STATIC_FONT)), copy, OwnFont::loads);
        Settings.FONT_SOURCE.save("Rubik-Regular.ttf");
        OwnFont.fileChanged();
        assertFalse(Settings.USE_SYSTEM_FONT.get());

        HeaderText.TextMark own = dressedIn(HeaderFont.YOUR_FONT);
        assertEquals("the picked file at bold's weight", OwnFont.pickedAt(700), own.typeface());
        assertNotEquals("not the phone's bold", bold, own.typeface());
        assertTrue("drawn bold", own.typeface().isBold());
        assertNotEquals("Rubik's letters are another width", none.getIntrinsicWidth(), own.getIntrinsicWidth());
        assertEquals("still the wordmark's height", 24, own.getIntrinsicHeight());
        assertEquals("Bold stays the phone's bold with a file picked", bold, dressedIn(HeaderFont.BOLD).typeface());
    }

    @Test
    public void theTextTakesTheThemeColorFacebookGivesItsWordmark() {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        Settings.HEADER_TEXT.save("H");
        HeaderText.dress(logo);
        Drawable mark = logo.getDrawable();
        Bitmap drawn = Bitmap.createBitmap(mark.getIntrinsicWidth(), mark.getIntrinsicHeight(), Bitmap.Config.ARGB_8888);
        mark.setBounds(0, 0, drawn.getWidth(), drawn.getHeight());
        mark.draw(new Canvas(drawn));
        int center = drawn.getPixel(drawn.getWidth() / 2, drawn.getHeight() / 2);
        assertEquals("before the header's color, Facebook's blue", 0x0866FF, center & 0xFFFFFF);

        // The header colors its wordmark as an ImageView color filter, as Facebook's does in dark mode.
        logo.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        drawn.eraseColor(Color.TRANSPARENT);
        mark.draw(new Canvas(drawn));
        assertEquals("the header's color", Color.WHITE, drawn.getPixel(drawn.getWidth() / 2, drawn.getHeight() / 2));
    }

    @Test
    public void longTextShrinksToFitAndALongerOneIsCut() {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        Settings.HEADER_TEXT.save("WWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW");
        HeaderText.dress(logo);
        HeaderText.TextMark mark = (HeaderText.TextMark) logo.getDrawable();
        assertEquals("cut at the most characters", HeaderText.MAX_LENGTH, mark.text.length());
        int widest = Math.round(logo.getResources().getDisplayMetrics().widthPixels * 0.55f);
        assertTrue("narrow enough for the header: " + mark.getIntrinsicWidth(), mark.getIntrinsicWidth() <= widest + 1);
        assertEquals("still the wordmark's height", 24, mark.getIntrinsicHeight());
    }

    @Test
    public void wordsTooWideForTheHeadersRoomGetSmallerAndGrowBackWithIt() {
        Settings.HEADER_TEXT.save("Test Name");
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        HeaderText.dress(logo);
        Drawable whole = logo.getDrawable();
        int wanted = whole.getIntrinsicWidth();

        logo.layout(0, 0, wanted + 40, 24);
        assertFalse("room to spare changes nothing", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertSame(whole, logo.getDrawable());

        int room = wanted * 3 / 4;
        logo.layout(0, 0, room, 24);
        assertTrue("the cut off draw is skipped", logo.getViewTreeObserver().dispatchOnPreDraw());
        int small = logo.getDrawable().getIntrinsicWidth();
        assertTrue(small + " in " + room, small <= room + 1 && small > room * 3 / 4);
        assertEquals("as tall a mark as before, so it stays on the header's line", whole.getIntrinsicHeight(),
                logo.getDrawable().getIntrinsicHeight());
        logo.layout(0, 0, room, 24);
        assertFalse("sized once", logo.getViewTreeObserver().dispatchOnPreDraw());

        logo.setImageDrawable(stock[0]);
        logo.layout(0, 0, room, 24);
        assertTrue("Facebook's wordmark came back", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals("the words come back at the size that fits", small, logo.getDrawable().getIntrinsicWidth());

        logo.layout(0, 0, wanted + 40, 24);
        assertTrue("there's room again", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertEquals(wanted, logo.getDrawable().getIntrinsicWidth());
    }

    @Test
    public void wordsLeaveRoomForTheEmojiAfterThem() {
        Settings.HEADER_TEXT.save("Test Name");
        Settings.LOGO_EMOJI.save("\uD83D\uDE00");
        ImageView logo = header(new Drawable[1]);
        HeaderText.dress(logo);
        int room = logo.getDrawable().getIntrinsicWidth() * 3 / 4;
        logo.layout(0, 0, room, 24);
        assertTrue("the cut off draw is skipped", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertTrue(logo.getDrawable() instanceof LogoEmoji.Tail);
        int small = logo.getDrawable().getIntrinsicWidth();
        assertTrue(small + " in " + room, small <= room + 1 && small > room * 3 / 4);
    }

    @Test
    public void facebookLoadingItsWordmarkAgainGetsTheTextBack() {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        Settings.HEADER_TEXT.save("Home");
        HeaderText.dress(logo);

        // A theme change runs Facebook's stock load again.
        logo.setImageDrawable(stock[0]);
        logo.setScaleType(ImageView.ScaleType.MATRIX);
        assertTrue("that draw is skipped for one with the text", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertTrue("the text came back", logo.getDrawable() instanceof HeaderText.TextMark);
        assertEquals("the words", "Home", ((HeaderText.TextMark) logo.getDrawable()).text);
        assertEquals("Facebook's own scale type stays", ImageView.ScaleType.MATRIX, logo.getScaleType());
        assertEquals("the same height", 24, logo.getDrawable().getIntrinsicHeight());

        Drawable kept = logo.getDrawable();
        assertFalse("with the text in place, drawing goes on", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertSame("and nothing changes", kept, logo.getDrawable());
    }

    @Test
    public void blankPausedOrAnotherViewKeepFacebooksHeader() {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        HeaderText.dress(logo);
        assertSame("blank", stock[0], logo.getDrawable());

        Settings.HEADER_TEXT.save("   \n ");
        HeaderText.dress(logo);
        assertSame("only spaces", stock[0], logo.getDrawable());

        Settings.HEADER_TEXT.save("Home");
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        HeaderText.dress(logo);
        assertSame("paused", stock[0], logo.getDrawable());
        PauseForTests.resume();

        HeaderText.dress(new View(RuntimeEnvironment.getApplication()));
        HeaderText.dress(null);
        assertEquals(ImageView.ScaleType.MATRIX, logo.getScaleType());
    }

    @Test
    public void theTextIsOneTrimmedLineOfAtMostThirtyCharacters() {
        assertEquals("", HeaderText.clean(null));
        assertEquals("", HeaderText.clean(" \t\n "));
        assertEquals("Matt's feed", HeaderText.clean("  Matt's \n\t feed  "));
        assertEquals("no invisible characters", "ab", HeaderText.clean("a" + (char) 0x200B + (char) 0x202E + "b" + (char) 7));
        String emoji = new String(Character.toChars(0x1F600));
        assertEquals("an emoji is one character", emoji + " hi", HeaderText.clean(emoji + "  hi"));
        StringBuilder long31 = new StringBuilder();
        for (int i = 0; i < 31; i++) long31.append(emoji);
        assertEquals(HeaderText.MAX_LENGTH, HeaderText.clean(long31.toString()).codePointCount(0,
                HeaderText.clean(long31.toString()).length()));
        assertEquals("the cut never ends on a space", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                HeaderText.clean("aaaaaaaaaaaaaaaaaaaaaaaaaaaaa bbbb"));
        assertTrue(HeaderText.isClean("Home"));
        assertTrue(HeaderText.isClean(""));
        assertFalse(HeaderText.isClean(" Home"));
        assertFalse(HeaderText.isClean(null));
    }

    /** A picture picked in the settings, its copy in Facebook's files: [width] by [height], all [color]. */
    private static void pictureSaved(int width, int height, int color) throws Exception {
        Files.write(HeaderPicture.file(RuntimeEnvironment.getApplication()).toPath(),
                HeaderPictureTest.picture(width, height, color, Bitmap.CompressFormat.PNG));
        HeaderPicture.forget();
        Settings.HEADER_PICTURE.save("logo.png");
    }

    @Test
    public void aSavedPictureTakesTheWordmarksPlaceInItsOwnColors() throws Exception {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        pictureSaved(200, 100, Color.RED);
        Settings.HEADER_TEXT.save("Home");

        HeaderText.dress(logo);

        assertTrue("the picture wins over the words", logo.getDrawable() instanceof HeaderText.PictureMark);
        Drawable mark = logo.getDrawable();
        assertEquals("the wordmark's height", 24, mark.getIntrinsicHeight());
        assertEquals("its shape kept", 48, mark.getIntrinsicWidth());
        assertEquals("Facebook's own scale type stays", ImageView.ScaleType.MATRIX, logo.getScaleType());

        // Dark mode colors the wordmark through the header's color filter, which would paint the
        // picture one color.
        logo.setColorFilter(new PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN));
        Bitmap drawn = Bitmap.createBitmap(48, 24, Bitmap.Config.ARGB_8888);
        mark.setBounds(0, 0, 48, 24);
        mark.draw(new Canvas(drawn));
        assertEquals("its own color", Color.RED, drawn.getPixel(24, 12));
    }

    /** [logo] laid out the way Facebook's header lays it out, stretched far past its wordmark, and drawn. */
    private static Bitmap drawnAcrossTheHeader(ImageView logo) {
        logo.measure(View.MeasureSpec.makeMeasureSpec(HEADER_WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(24, View.MeasureSpec.EXACTLY));
        logo.layout(0, 0, HEADER_WIDTH, 24);
        Bitmap page = Bitmap.createBitmap(HEADER_WIDTH, 24, Bitmap.Config.ARGB_8888);
        logo.draw(new Canvas(page));
        return page;
    }

    /** How wide Facebook's header stretches its logo's view in these tests. */
    private static final int HEADER_WIDTH = 600;

    /** The first column of [page]'s middle row with anything drawn, -1 for none. */
    private static int firstDrawn(Bitmap page) {
        for (int x = 0; x < page.getWidth(); x++) {
            if (Color.alpha(page.getPixel(x, page.getHeight() / 2)) > 0) return x;
        }
        return -1;
    }

    /**
     * #673: Facebook draws its wordmark from the start of a logo view stretched across the header
     * (#399), so a picture or words centered in that view sat partway to the middle. They start
     * where the wordmark did, and an emoji after them doesn't move them.
     */
    @Test
    public void thePictureAndTheWordsStartWhereFacebooksWordmarkDoes() throws Exception {
        pictureSaved(200, 100, Color.RED);
        ImageView logo = header(new Drawable[1]);
        HeaderText.dress(logo);
        assertTrue(logo.getDrawable() instanceof HeaderText.PictureMark);
        Bitmap shown = drawnAcrossTheHeader(logo);
        assertEquals("the picture starts where the wordmark did", 0, firstDrawn(shown));
        assertEquals("its own color there", Color.RED, shown.getPixel(2, 12));
        assertEquals("and it ends at its own width, not past the middle", 0, Color.alpha(shown.getPixel(60, 12)));

        Settings.HEADER_PICTURE.resetToDefault();
        HeaderPicture.forget();
        Settings.HEADER_TEXT.save("Home");
        ImageView words = header(new Drawable[1]);
        HeaderText.dress(words);
        assertTrue(words.getDrawable() instanceof HeaderText.TextMark);
        int start = firstDrawn(drawnAcrossTheHeader(words));
        assertTrue("the words start where the wordmark did: " + start, start >= 0 && start <= 3);

        Settings.LOGO_EMOJI.save(new String(Character.toChars(0x1F383)));
        ImageView tailed = header(new Drawable[1]);
        HeaderText.dress(tailed);
        assertTrue(tailed.getDrawable() instanceof LogoEmoji.Tail);
        assertFalse("nothing is put before words drawn from the start", ((LogoEmoji.Tail) tailed.getDrawable()).centered);
        assertEquals(ImageView.ScaleType.MATRIX, tailed.getScaleType());
        int withEmoji = firstDrawn(drawnAcrossTheHeader(tailed));
        assertTrue("the emoji after the words moved them: " + withEmoji, withEmoji >= 0 && withEmoji <= 3);
    }

    /** A [size] square picture of [border], with a red [logo] painted on it, saved like a picked one. */
    private static void logoSaved(int size, int border, Rect logo) throws Exception {
        Bitmap picture = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        picture.eraseColor(border);
        Canvas canvas = new Canvas(picture);
        canvas.clipRect(logo);
        canvas.drawColor(Color.RED);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, png));
        Files.write(HeaderPicture.file(RuntimeEnvironment.getApplication()).toPath(), png.toByteArray());
        HeaderPicture.forget();
        Settings.HEADER_PICTURE.save("logo.png");
    }

    @Test
    public void aSeeThroughBorderIsLeftOutSoTheLogoFillsTheHeader() throws Exception {
        // A 100 by 50 logo in the middle of a 400 by 400 see-through square.
        logoSaved(400, Color.TRANSPARENT, new Rect(150, 175, 250, 225));
        ImageView logo = header(new Drawable[1]);
        HeaderText.dress(logo);

        Drawable mark = logo.getDrawable();
        assertEquals("the logo's height, not the square's", 24, mark.getIntrinsicHeight());
        assertEquals("the logo's own shape", 48, mark.getIntrinsicWidth());
        Bitmap drawn = Bitmap.createBitmap(48, 24, Bitmap.Config.ARGB_8888);
        mark.setBounds(0, 0, 48, 24);
        mark.draw(new Canvas(drawn));
        assertEquals("the logo reaches the left edge", Color.RED, drawn.getPixel(1, 12));
        assertEquals("and the top", Color.RED, drawn.getPixel(24, 1));

        // A border you can see is part of the picture.
        logoSaved(400, Color.WHITE, new Rect(150, 175, 250, 225));
        ImageView framed = header(new Drawable[1]);
        HeaderText.dress(framed);
        assertEquals("the whole square", 24, framed.getDrawable().getIntrinsicWidth());
        Bitmap square = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        framed.getDrawable().setBounds(0, 0, 24, 24);
        framed.getDrawable().draw(new Canvas(square));
        assertEquals("its white border kept", Color.WHITE, square.getPixel(1, 12));
    }

    @Test
    public void aFaintSpeckOrAnAllClearPictureDoesntMoveTheEdges() {
        Bitmap clear = Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888);
        assertEquals("nothing shows, so the whole picture", new Rect(0, 0, 30, 20), HeaderText.shownPart(clear));

        Bitmap specked = Bitmap.createBitmap(30, 20, Bitmap.Config.ARGB_8888);
        specked.setPixel(0, 0, Color.argb(HeaderText.CLEAR_ALPHA - 1, 0, 0, 0));
        specked.setPixel(10, 5, Color.RED);
        specked.setPixel(19, 14, Color.argb(HeaderText.CLEAR_ALPHA, 0, 0, 255));
        assertEquals("the speck is border, the faintest pixel that shows isn't",
                new Rect(10, 5, 20, 15), HeaderText.shownPart(specked));
    }

    @Test
    public void aWidePictureGetsSmallerAndComesBackAfterAReload() throws Exception {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        pictureSaved(2000, 100, Color.BLUE);
        HeaderText.dress(logo);
        Drawable mark = logo.getDrawable();
        int widest = Math.round(logo.getResources().getDisplayMetrics().widthPixels * 0.55f);
        assertTrue("narrow enough for the header: " + mark.getIntrinsicWidth(), mark.getIntrinsicWidth() <= widest);
        assertTrue("and lower to keep its shape", mark.getIntrinsicHeight() < 24);

        // A theme change runs Facebook's stock load again.
        logo.setImageDrawable(stock[0]);
        logo.setScaleType(ImageView.ScaleType.MATRIX);
        assertTrue("that draw is skipped", logo.getViewTreeObserver().dispatchOnPreDraw());
        assertTrue("the picture came back", logo.getDrawable() instanceof HeaderText.PictureMark);
        assertEquals("the same size", mark.getIntrinsicWidth(), logo.getDrawable().getIntrinsicWidth());
        assertEquals("Facebook's own scale type stays", ImageView.ScaleType.MATRIX, logo.getScaleType());
    }

    @Test
    public void pauseOrAMissingCopyKeepsTheWordsOrTheWordmark() throws Exception {
        Drawable[] stock = new Drawable[1];
        ImageView logo = header(stock);
        pictureSaved(60, 20, Color.RED);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        HeaderText.dress(logo);
        assertSame("paused", stock[0], logo.getDrawable());
        PauseForTests.resume();

        assertTrue(HeaderPicture.file(RuntimeEnvironment.getApplication()).delete());
        HeaderText.dress(logo);
        assertSame("no copy and no words", stock[0], logo.getDrawable());

        Settings.HEADER_TEXT.save("Home");
        HeaderText.dress(logo);
        assertTrue("no copy, so the words", logo.getDrawable() instanceof HeaderText.TextMark);
    }
}
