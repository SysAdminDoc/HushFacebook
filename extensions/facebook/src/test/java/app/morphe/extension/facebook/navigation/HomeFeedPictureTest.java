/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.view.View;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import com.facebook.litho.ComponentHost;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Home feed picture (#672): the picked picture shows behind the Home feed's list, cut from its
 * middle to the list's shape, with the posts' cards over it, the rows' plain colors held clear and
 * the picture staying put as they move. Blank, paused, settings not ready, a missing copy or another
 * tab, and the list gets the very drawable Facebook gave it back, with its padding as it was, and
 * the rows their colors.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class HomeFeedPictureTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int RED = 0xFFFF0000;
    private static final int BLUE = 0xFF0000FF;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int WASH = 0xFF18191A;
    private static final int CARD = 0xFF242526;

    @Before
    public void start() {
        HookStatus.clear();
        TranslucentBars.homeForTests = null;
        HomeFeedPicture.forget();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        TranslucentBars.homeForTests = null;
        Settings.HOME_FEED_PICTURE.resetToDefault();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        HomeFeedPicture.forget();
        File copy = copy();
        if (copy.exists()) assertTrue(copy.delete());
        HookStatus.clear();
    }

    private static File copy() {
        return HomeFeedPicture.file(RuntimeEnvironment.getApplication());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    /** Saves a [width] by [height] picture, red over its top half and blue under it, as the copy, named beach.png. */
    private static void picked(int width, int height) throws Exception {
        Files.write(copy().toPath(), png(width, height));
        Settings.HOME_FEED_PICTURE.save("beach.png");
        HomeFeedPicture.forget();
    }

    /** A [width] by [height] PNG, red over its top half and blue under it. */
    private static byte[] png(int width, int height) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(BLUE);
        new Canvas(bitmap).drawRect(new Rect(0, 0, width, height / 2), paint(RED));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes));
        return bytes.toByteArray();
    }

    private static android.graphics.Paint paint(int colour) {
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColor(colour);
        return paint;
    }

    /** What [view] draws, background and rows, at [x], [y]. */
    private static int pixel(View view, int x, int y) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap.getPixel(x, y);
    }

    private static HomeFeedPicture.Backing backingOf(View view) {
        Drawable background = view.getBackground();
        assertTrue("the picture is behind it: " + background, background instanceof HomeFeedPicture.Backing);
        return (HomeFeedPicture.Backing) background;
    }

    @Test
    public void theNameIsTextThatShowsWithoutARestart() {
        assertEquals("", Settings.HOME_FEED_PICTURE.get());
        assertFalse(Settings.HOME_FEED_PICTURE.rebootApp);
        assertTrue("about one phone screen", HomeFeedPicture.MAX_SIDE >= 1600 && HomeFeedPicture.MAX_SIDE <= 2400);
    }

    @Test
    public void thePictureIsCutFromItsMiddleToTheListsShape() {
        Rect part = new Rect();
        // A picture wider than the list's shape loses its sides.
        HomeFeedPicture.crop(400, 800, 720, 1600, part);
        assertEquals(new Rect(20, 0, 380, 800), part);
        HomeFeedPicture.crop(1000, 500, 720, 1600, part);
        assertEquals(new Rect(387, 0, 612, 500), part);
        // A taller one loses its top and bottom.
        HomeFeedPicture.crop(400, 1600, 720, 1600, part);
        assertEquals(new Rect(0, 355, 400, 1244), part);
        // The same shape keeps all of it.
        HomeFeedPicture.crop(360, 800, 720, 1600, part);
        assertEquals(new Rect(0, 0, 360, 800), part);
        HomeFeedPicture.crop(360, 800, 0, 1600, part);
        assertEquals(new Rect(0, 0, 360, 800), part);
    }

    @Test
    public void nothingPickedIsNoPicture() throws Exception {
        assertNull(HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 0));
        Settings.HOME_FEED_PICTURE.save("beach.png");
        assertNull("the copy is missing", HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 0));
        Files.write(copy().toPath(), "just some words".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        HomeFeedPicture.forget();
        assertNull("the copy won't decode", HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 0));
    }

    @Test
    public void theCopyIsReadOnceAndAgainOnlyWhenItChanges() throws Exception {
        picked(40, 80);
        Bitmap first = HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 0);
        assertNotNull(first);
        assertEquals(40, first.getWidth());
        assertSame("read once", first, HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 10));
        assertSame("a second later the file hasn't changed", first,
                HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 5_000));
        // Another picture written over the copy is read at the next look, a second on.
        Files.write(copy().toPath(), png(60, 80));
        assertSame("the file isn't looked at again within the second", first,
                HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 5_500));
        Bitmap second = HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 6_000);
        assertNotNull(second);
        assertEquals(60, second.getWidth());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused", HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 6_000));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertNull("settings not ready", HomeFeedPicture.wanted(RuntimeEnvironment.getApplication(), 6_000)));
    }

    @Test
    public void thePictureShowsBehindTheFeedWithTheBarsLeftAlone() throws Exception {
        picked(400, 800);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        Drawable wash = new ColorDrawable(WASH);
        feed.setBackground(wash);
        View row = feed.getChildAt(0);
        Drawable topBar = screen.topHolder.getBackground();
        screen.bars.update();

        HomeFeedPicture.Backing backing = backingOf(feed);
        assertSame("Facebook's own is kept under it", wash, backing.getDrawable());
        assertSame("and still redraws through it", backing, wash.getCallback());
        assertSame("the bars stay Facebook's", topBar, screen.topHolder.getBackground());
        assertEquals(255, topBar.getAlpha());
        assertTrue(statusLine(), statusLine().contains(HomeFeedPicture.SHOWN));

        // The row's plain color, which covers the gap under its post on a phone, is held clear,
        // so the picture's red top half shows through it and below it, and its blue bottom half
        // lower down.
        assertTrue("the row keeps its drawable", row.getBackground() instanceof ColorDrawable);
        assertEquals(0, row.getBackground().getAlpha());
        assertTrue(statusLine(), statusLine().contains(HomeFeedPicture.ROW_CLEARED));
        assertEquals(RED, pixel(feed, 360, 100));
        assertEquals(RED, pixel(feed, 360, 600));
        assertEquals(BLUE, pixel(feed, 360, 1500));
        // The row moves up, as rows do when the feed scrolls, and the picture stays put.
        row.offsetTopAndBottom(-300);
        assertEquals(RED, pixel(feed, 360, 200));
        assertEquals(BLUE, pixel(feed, 360, 1500));

        // A second frame changes nothing.
        screen.bars.update();
        assertSame(backing, feed.getBackground());
    }

    /**
     * On a phone each row of the feed is painted in the page's color and its post's card stops
     * short of the row's bottom (#672): the card stays, the gap under it shows the picture, and the
     * row's color comes back as Facebook had it when the picture goes.
     */
    @Test
    public void aRowsPlainColorIsHeldClearUnderItsCardAndGivenBack() throws Exception {
        picked(400, 800);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        FrameLayout post = new FrameLayout(screen.activity);
        ColorDrawable postColor = new ColorDrawable(WASH);
        post.setBackground(postColor);
        View card = new View(screen.activity);
        card.setBackground(new ColorDrawable(CARD));
        // Rows 400 to 700, so the gap at 694 to 700 is well inside the picture's red half.
        post.addView(card, new FrameLayout.LayoutParams(720, 294));
        FrameLayout.LayoutParams below = new FrameLayout.LayoutParams(720, 300);
        below.topMargin = 400;
        feed.addView(post, below);
        screen.layOut();
        // Another view of Facebook's showing the same color, from the same drawable.
        Drawable twin = postColor.getConstantState().newDrawable();

        screen.bars.update();
        assertSame("the row keeps its drawable", postColor, post.getBackground());
        assertEquals(0, postColor.getAlpha());
        assertEquals("the other view keeps its color", 255, twin.getAlpha());
        assertEquals("the card stays", CARD, pixel(feed, 360, 550));
        assertEquals("the gap under it shows the picture", RED, pixel(feed, 360, 697));

        // Facebook paints the row again, or gives it a new color: held clear at the next frame.
        postColor.setColor(WHITE);
        screen.bars.update();
        assertEquals(0, postColor.getAlpha());
        ColorDrawable fresh = new ColorDrawable(WASH);
        post.setBackground(fresh);
        screen.bars.update();
        assertEquals(0, fresh.getAlpha());

        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertEquals("another tab", WASH, fresh.getColor());
        assertEquals(WHITE, postColor.getColor());
        assertEquals(WHITE, pixel(feed, 360, 100));
        assertEquals(WASH, pixel(feed, 360, 697));

        // Pause gives it back too, and a color Facebook painted after the last frame stays.
        TranslucentBars.homeForTests = true;
        screen.bars.update();
        assertEquals(0, fresh.getAlpha());
        fresh.setColor(CARD);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        screen.bars.update();
        assertEquals("Facebook's newer color", CARD, fresh.getColor());
        assertEquals(WHITE, ((ColorDrawable) feed.getChildAt(0).getBackground()).getColor());
    }

    /**
     * 589's post rows have no color of their own (#672, S22 2026-12-07): the gray gap under each post
     * is painted inside the row, by a drawable Litho mounted in it or a view as big as it, under the
     * post's card three views in, which ends just above the row's bottom. The gap shows the picture,
     * the card stays, a row whose post paints down to its bottom keeps its color, and Facebook's
     * colors come back when the picture goes.
     */
    @Test
    public void aGapPaintedInsideARowIsHeldClearUnderItsPost() throws Exception {
        picked(400, 800);
        BaseSettings.DEBUG.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        // Rows 400 to 700, in the picture's red half: Litho mounted the gap's color in the row.
        ColorDrawable mountedGap = new ColorDrawable(WASH);
        feed.addView(new LithoRow(screen.activity, mountedGap,
                full(screen, full(screen, card(screen, CARD)))), rowAt(400));
        // Rows 900 to 1200, in its blue half: the gap is the color of a view as big as the row.
        FrameLayout inner = full(screen, card(screen, CARD));
        ColorDrawable viewGap = new ColorDrawable(WASH);
        inner.setBackground(viewGap);
        feed.addView(new LithoRow(screen.activity, null, full(screen, inner)), rowAt(900));
        // Rows 1250 to 1550: the post's own color goes down to the row's bottom, and the view
        // ending above it paints nothing.
        ColorDrawable postColor = new ColorDrawable(CARD);
        View empty = new View(screen.activity);
        feed.addView(new LithoRow(screen.activity, postColor, full(screen, empty, 294)), rowAt(1250));
        screen.layOut();
        assertEquals(WASH, pixel(feed, 360, 697));

        screen.bars.update();
        assertEquals("the card stays", CARD, pixel(feed, 360, 550));
        assertEquals("the mounted gap shows the picture", RED, pixel(feed, 360, 697));
        assertSame("the row keeps its drawable", mountedGap, ((LithoRow) feed.getChildAt(1)).mounted());
        assertEquals(0, mountedGap.getAlpha());
        assertEquals("the second card stays", CARD, pixel(feed, 360, 1050));
        assertEquals("the view's gap shows the picture", BLUE, pixel(feed, 360, 1197));
        assertSame(viewGap, inner.getBackground());
        assertEquals("the post down to the row's bottom keeps its color", CARD, pixel(feed, 360, 1547));
        assertEquals(255, postColor.getAlpha());

        // Facebook paints the gap again: held clear at the next frame.
        mountedGap.setColor(WASH);
        screen.bars.update();
        assertEquals(RED, pixel(feed, 360, 697));

        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertEquals("another tab", WASH, pixel(feed, 360, 697));
        assertEquals(WASH, pixel(feed, 360, 1197));
        assertEquals(255, mountedGap.getAlpha());
        assertEquals(255, viewGap.getAlpha());
        assertEquals(WASH, viewGap.getColor());
    }

    private static FrameLayout.LayoutParams rowAt(int top) {
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(720, 300);
        at.topMargin = top;
        return at;
    }

    /** A post's card, 6 px short of its row's 300. */
    private static View card(TranslucentBarsForTests screen, int colour) {
        View card = new View(screen.activity);
        card.setBackground(new ColorDrawable(colour));
        card.setLayoutParams(new FrameLayout.LayoutParams(720, 294));
        return card;
    }

    /** A view as big as its row holding [child]. */
    private static FrameLayout full(TranslucentBarsForTests screen, View child) {
        FrameLayout holder = new FrameLayout(screen.activity);
        holder.addView(child);
        holder.setLayoutParams(new FrameLayout.LayoutParams(720, 300));
        return holder;
    }

    /** A view as big as its row holding [child], [height] tall. */
    private static FrameLayout full(TranslucentBarsForTests screen, View child, int height) {
        child.setLayoutParams(new FrameLayout.LayoutParams(720, height));
        return full(screen, child);
    }

    /**
     * A feed row as 589's post rows are: one of Litho's hosts with no background, drawing what
     * Litho mounted in it, as big as itself, under its views.
     */
    public static final class LithoRow extends ComponentHost {
        /** [mounted] may be null, for a row with nothing mounted. */
        LithoRow(Context context, Drawable mounted, View child) {
            super(context);
            GlassSheetTest.MountItems items = new GlassSheetTest.MountItems();
            // A sparse array keeps spare slots empty.
            items.A03 = new Object[2];
            if (mounted != null) items.A03[0] = new GlassSheetTest.MountItem(mounted);
            A0O = items;
            addView(child);
            setWillNotDraw(false);
        }

        /** What's mounted in it, or null. */
        Drawable mounted() {
            Object item = ((GlassSheetTest.MountItems) A0O).A03[0];
            return item == null ? null : (Drawable) ((GlassSheetTest.MountItem) item).A05;
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            super.onLayout(changed, left, top, right, bottom);
            Drawable drawn = mounted();
            if (drawn != null) drawn.setBounds(0, 0, right - left, bottom - top);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            Drawable drawn = mounted();
            if (drawn != null) drawn.draw(canvas);
            super.dispatchDraw(canvas);
        }
    }

    @Test
    public void anotherTabPauseOrNoPictureGiveFacebooksBackgroundBack() throws Exception {
        picked(40, 80);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        Drawable wash = new ColorDrawable(WASH);
        feed.setBackground(wash);

        screen.bars.update();
        backingOf(feed);
        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertSame("another tab", wash, feed.getBackground());
        assertTrue(statusLine(), statusLine().contains(HomeFeedPicture.GIVEN_BACK));

        TranslucentBars.homeForTests = true;
        screen.bars.update();
        backingOf(feed);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        screen.bars.update();
        assertSame("paused", wash, feed.getBackground());

        PauseForTests.resume();
        screen.bars.update();
        backingOf(feed);
        SettingsContextRule.withoutContext(screen.bars::update);
        assertSame("settings not ready", wash, feed.getBackground());

        screen.bars.update();
        backingOf(feed);
        Settings.HOME_FEED_PICTURE.save("");
        screen.bars.update();
        assertSame("removed", wash, feed.getBackground());

        Settings.HOME_FEED_PICTURE.save("beach.png");
        screen.bars.update();
        backingOf(feed);
        assertTrue(copy().delete());
        HomeFeedPicture.forget();
        screen.bars.update();
        assertSame("the copy went", wash, feed.getBackground());
    }

    @Test
    public void theListsPaddingStaysAsFacebookSetIt() throws Exception {
        picked(40, 80);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        // A background with padding of its own, then Facebook's own padding for the top bar.
        Drawable inset = new InsetDrawable(new ColorDrawable(WASH), 10);
        feed.setBackground(inset);
        feed.setPadding(0, 88, 0, 0);

        screen.bars.update();
        backingOf(feed);
        assertEquals(88, feed.getPaddingTop());
        assertEquals(0, feed.getPaddingLeft());
        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertSame(inset, feed.getBackground());
        assertEquals(88, feed.getPaddingTop());
        assertEquals(0, feed.getPaddingLeft());
        assertEquals(0, feed.getPaddingBottom());
    }

    @Test
    public void aBackgroundFacebookSetsLaterGoesUnderThePicture() throws Exception {
        picked(40, 80);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        screen.bars.update();
        assertNull("the feed had none", backingOf(feed).getDrawable());

        // Light mode to dark mode: Facebook gives the list a new background.
        Drawable dark = new ColorDrawable(WASH);
        feed.setBackground(dark);
        screen.bars.update();
        assertSame(dark, backingOf(feed).getDrawable());
        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertSame(dark, feed.getBackground());
    }

    @Test
    public void onlyAListThatScrollsUpAndDownOverHalfTheScreenGetsIt() throws Exception {
        picked(40, 80);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        // A row of stories across the top: it scrolls sideways.
        RecyclerView stories = new RecyclerView(screen.activity, false);
        screen.page.addView(stories, new FrameLayout.LayoutParams(720, 1600));
        // A short list of comments.
        RecyclerView small = new RecyclerView(screen.activity, true);
        screen.page.addView(small, new FrameLayout.LayoutParams(720, 600));
        screen.layOut();
        screen.bars.update();
        assertNull(stories.getBackground());
        assertNull(small.getBackground());
        assertTrue(statusLine(), statusLine().contains(HomeFeedPicture.NO_FEED));

        // The feed turns up a moment later and gets it once the look comes round again.
        RecyclerView feed = screen.feed(WHITE);
        screen.bars.update();
        assertNull("too soon to look again", feed.getBackground());
        ShadowLooper.idleMainLooper(HomeFeedPicture.LOOK_AGAIN_MS, TimeUnit.MILLISECONDS);
        screen.bars.update();
        backingOf(feed);
        assertNull(stories.getBackground());
        assertNull(small.getBackground());
    }

    @Test
    public void stoppingTheBarsGivesTheFeedBack() throws Exception {
        picked(40, 80);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        screen.bars.update();
        backingOf(feed);
        screen.bars.stop();
        assertNull(feed.getBackground());
    }

    @Test
    public void withSeeThroughBarsOnTheFeedStillGetsIt() throws Exception {
        picked(40, 80);
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = screen.feed(WHITE);
        screen.bars.update();
        backingOf(feed);
        assertTrue("the bars went see-through too", screen.topHolder.getBackground().getAlpha() < 255);
    }
}
