/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Top bar color (#671): Home's top bar fill takes a color of your own, or a fade from one to
 * another left to right, and so does the strip behind the status bar. The search button, the tab
 * bar and its ripples keep Facebook's. With See-through bars on it keeps the Bar opacity amount.
 * Blank, paused, settings not ready or another tab, and the very drawable Facebook set goes back,
 * with any color Facebook gave it meanwhile.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class TopBarColorTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int NAVY = 0xFF1E3A8A;
    private static final int RED = 0xFFFF0000;
    private static final int BLUE = 0xFF0000FF;

    @Before
    public void start() {
        HookStatus.clear();
        TranslucentBars.homeForTests = null;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        TranslucentBars.homeForTests = null;
        Settings.TOP_BAR_COLOR.resetToDefault();
        Settings.TOP_BAR_SECOND_COLOR.resetToDefault();
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.SEE_THROUGH_OPACITY.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    /** The pixel [drawn] paints at [x] across a box [width] by [height]. */
    private static int pixel(Drawable drawn, int width, int height, int x) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Rect bounds = new Rect(drawn.getBounds());
        drawn.setBounds(0, 0, width, height);
        drawn.draw(new Canvas(bitmap));
        drawn.setBounds(bounds);
        return bitmap.getPixel(x, height / 2);
    }

    private static TopBarColor.Coat coatOf(View view) {
        Drawable background = view.getBackground();
        assertTrue("painted: " + background, background instanceof TopBarColor.Coat);
        return (TopBarColor.Coat) background;
    }

    @Test
    public void theColorsAreTextThatShowsWithoutARestart() {
        assertEquals("", Settings.TOP_BAR_COLOR.get());
        assertEquals("", Settings.TOP_BAR_SECOND_COLOR.get());
        assertFalse(Settings.TOP_BAR_COLOR.rebootApp);
        assertFalse(Settings.TOP_BAR_SECOND_COLOR.rebootApp);
    }

    @Test
    public void theCodesGiveOneColorOrAFade() {
        assertNull(TopBarColor.colours("", ""));
        assertNull("a second color alone is nothing", TopBarColor.colours("", "#00FF00"));
        assertNull(TopBarColor.colours("navy", "#00FF00"));
        assertArrayEquals(new int[]{NAVY}, TopBarColor.colours("#1E3A8A", ""));
        assertArrayEquals(new int[]{NAVY}, TopBarColor.colours("#1e3a8a", "#1E3A8A"));
        assertArrayEquals("a second code that isn't one", new int[]{NAVY}, TopBarColor.colours("#1E3A8A", "blue"));
        assertArrayEquals(new int[]{RED, BLUE}, TopBarColor.colours("#FF0000", "#0000FF"));
    }

    @Test
    public void blankLeavesEveryBarFacebooks() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        assertSame(facebooks, screen.topHolder.getBackground());
        assertFalse(statusLine().contains(TopBarColor.PAINTED));
    }

    @Test
    public void aColorPaintsTheTopBarsFillAndNothingElse() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        Drawable search = screen.searchButton.getBackground();
        Drawable tabs = screen.tabBar.getBackground();
        Drawable ripple = screen.tab.getBackground();
        Drawable badge = screen.badge.getBackground();
        screen.bars.update();

        TopBarColor.Coat coat = coatOf(screen.topHolder);
        assertSame(facebooks, coat.facebooks);
        assertEquals("Facebook's own color is still what it reads", TranslucentBarsForTests.TOP_COLOUR, coat.getColor());
        assertEquals("but the bar draws the color picked", NAVY, pixel(coat, 720, 88, 360));
        assertSame("the search button", search, screen.searchButton.getBackground());
        assertSame("the tab bar", tabs, screen.tabBar.getBackground());
        assertSame(ripple, screen.tab.getBackground());
        assertSame(badge, screen.badge.getBackground());
        assertNull("the top bar view itself has no background to paint", screen.topBar.getBackground());

        screen.bars.update();
        assertSame("the same coat frame after frame", coat, screen.topHolder.getBackground());
        assertTrue(statusLine(), statusLine().contains(TopBarColor.PAINTED + " 1"));
    }

    @Test
    public void aSecondColorFadesFromLeftToRight() {
        Settings.TOP_BAR_COLOR.save("#FF0000");
        Settings.TOP_BAR_SECOND_COLOR.save("#0000FF");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        TopBarColor.Coat coat = coatOf(screen.topHolder);
        int left = pixel(coat, 720, 88, 0);
        int middle = pixel(coat, 720, 88, 360);
        int right = pixel(coat, 720, 88, 719);
        assertTrue(Integer.toHexString(left), Color.red(left) > 250 && Color.blue(left) < 5);
        assertTrue(Integer.toHexString(right), Color.blue(right) > 250 && Color.red(right) < 5);
        assertTrue(Integer.toHexString(middle), Math.abs(Color.red(middle) - Color.blue(middle)) < 8);
        assertEquals(255, Color.alpha(middle));

        Settings.TOP_BAR_SECOND_COLOR.resetToDefault();
        screen.bars.update();
        assertSame("a new pick paints the coat that's on", coat, screen.topHolder.getBackground());
        assertEquals(RED, pixel(coat, 720, 88, 719));
    }

    @Test
    public void withSeeThroughBarsTheColorKeepsTheBarOpacity() {
        Settings.TRANSLUCENT_BARS.save(true);
        Settings.SEE_THROUGH_OPACITY.save("40");
        // 40% is 102 of 255, which a plain color holds as ColorDrawable rounds it.
        ColorDrawable probe = new ColorDrawable(0xFF000000);
        probe.setAlpha(TranslucentBars.seeThrough(255, 102));
        int kept = probe.getAlpha();
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        assertEquals("see-through, Facebook's color", kept, facebooks.getAlpha());

        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        screen.bars.update();
        TopBarColor.Coat coat = coatOf(screen.topHolder);
        assertEquals("Facebook's own alpha back under the coat", 255, facebooks.getAlpha());
        assertFalse(screen.bars.fills.containsKey(facebooks));
        assertTrue("the coat is the fill made see-through now", screen.bars.fills.containsKey(coat));
        assertEquals(kept, coat.getAlpha());
        int drawn = pixel(coat, 720, 88, 10);
        assertEquals("40% of the color picked", kept, Color.alpha(drawn), 1);
        assertEquals(Color.red(NAVY), Color.red(drawn), 4);
        assertEquals(Color.green(NAVY), Color.green(drawn), 4);
        assertEquals(Color.blue(NAVY), Color.blue(drawn), 4);
        assertEquals("the tab bar is see-through as before", kept, screen.tabBar.getBackground().getAlpha());

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertSame(coat, screen.topHolder.getBackground());
        assertEquals("off, the color is solid", 255, coat.getAlpha());
        assertEquals(255, screen.tabBar.getBackground().getAlpha());

        Settings.TRANSLUCENT_BARS.save(true);
        screen.bars.update();
        Settings.TOP_BAR_COLOR.resetToDefault();
        screen.bars.update();
        assertSame(facebooks, screen.topHolder.getBackground());
        assertEquals("Facebook's color goes see-through again", kept, facebooks.getAlpha());
        assertFalse(screen.bars.fills.containsKey(coat));
    }

    @Test
    public void blankPausedOrNotReadyGiveFacebooksOwnDrawableBack() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        coatOf(screen.topHolder);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        screen.bars.update();
        assertSame("paused", facebooks, screen.topHolder.getBackground());
        PauseForTests.resume();
        screen.bars.update();
        coatOf(screen.topHolder);

        SettingsContextRule.withoutContext(screen.bars::update);
        assertSame("settings not ready", facebooks, screen.topHolder.getBackground());
        screen.bars.update();
        coatOf(screen.topHolder);

        Settings.TOP_BAR_COLOR.resetToDefault();
        screen.bars.update();
        assertSame("blank", facebooks, screen.topHolder.getBackground());
        assertEquals(TranslucentBarsForTests.TOP_COLOUR, ((ColorDrawable) facebooks).getColor());
        assertTrue(statusLine(), statusLine().contains(TopBarColor.GIVEN_BACK));
    }

    @Test
    public void aColorFacebookSetsWhilePaintedGoesBackWithItsDrawable() {
        // Facebook recolors the bar itself as the theme changes, with setBackgroundColor.
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        TopBarColor.Coat coat = coatOf(screen.topHolder);
        screen.topHolder.setBackgroundColor(0xFFFFFFFF);
        assertSame("still the coat", coat, screen.topHolder.getBackground());
        assertEquals(NAVY, pixel(coat, 720, 88, 360));
        screen.bars.update();

        Settings.TOP_BAR_COLOR.resetToDefault();
        screen.bars.update();
        assertSame(facebooks, screen.topHolder.getBackground());
        assertEquals("light mode's white, set while painted", 0xFFFFFFFF, ((ColorDrawable) facebooks).getColor());
    }

    @Test
    public void aBackgroundFacebookPutsOnIsPaintedInTurn() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        screen.bars.update();
        TopBarColor.Coat first = coatOf(screen.topHolder);
        ColorDrawable light = new ColorDrawable(0xFFFFFFFF);
        screen.topHolder.setBackground(light);
        screen.bars.update();
        TopBarColor.Coat second = coatOf(screen.topHolder);
        assertSame(light, second.facebooks);
        assertFalse(screen.bars.painter.coats.containsValue(first));

        Settings.TOP_BAR_COLOR.resetToDefault();
        screen.bars.update();
        assertSame(light, screen.topHolder.getBackground());
    }

    @Test
    public void aBarFacebookFillsWithSomethingElseKeepsIt() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        android.graphics.drawable.GradientDrawable shaded = new android.graphics.drawable.GradientDrawable();
        screen.topHolder.setBackground(shaded);
        screen.bars.update();
        assertSame("only a plain color fill takes the color", shaded, screen.topHolder.getBackground());
        assertTrue(statusLine(), statusLine().contains(TopBarColor.NO_PLAIN_FILL));
    }

    @Test
    public void withTheTabsOnTopOnlyTheTopBarsRowIsPainted() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests.TabBarOnTop screen = new TranslucentBarsForTests.TabBarOnTop();
        Drawable tabs = screen.tabBar.getBackground();
        Drawable line = screen.line.getBackground();
        screen.bars.update();
        coatOf(screen.topRow);
        assertSame("the tab row keeps Facebook's", tabs, screen.tabBar.getBackground());
        assertSame(line, screen.line.getBackground());
    }

    @Test
    public void anotherTabHasFacebooksOwn() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        coatOf(screen.topHolder);
        TranslucentBars.homeForTests = false;
        screen.bars.update();
        assertSame(facebooks, screen.topHolder.getBackground());
        TranslucentBars.homeForTests = true;
        screen.bars.update();
        coatOf(screen.topHolder);
    }

    @Test
    public void aHiddenTopBarGivesItsColorBack() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Drawable facebooks = screen.topHolder.getBackground();
        screen.bars.update();
        coatOf(screen.topHolder);
        screen.topHolder.setVisibility(View.GONE);
        screen.bars.update();
        assertSame(facebooks, screen.topHolder.getBackground());
    }

    @Test
    public void theStripBehindTheStatusBarTakesTheColor() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        Drawable facebooks = strip.getBackground();
        int[] colours = screen.bars.painter.wanted();
        assertNotNull(colours);
        screen.bars.painter.begin();
        screen.bars.painter.strip(screen.window, 75, colours, screen.bars);
        TopBarColor.Coat coat = coatOf(strip);
        assertEquals(NAVY, pixel(coat, 720, 75, 360));
        assertSame("still found as the strip", strip, TranslucentBars.stripOf(screen.window, 75));
        assertTrue(statusLine(), statusLine().contains(TopBarColor.STRIP_PAINTED));

        screen.bars.painter.giveBack(screen.bars);
        assertSame(facebooks, strip.getBackground());
    }

    /** Records what's drawn over a strip's frost, which a plain canvas can't draw a node on. */
    private static final class Recording extends Canvas {
        final List<Integer> colours = new ArrayList<>();
        final List<Integer> alphas = new ArrayList<>();
        final List<Shader> shaders = new ArrayList<>();
        final List<Rect> boxes = new ArrayList<>();

        @Override
        public void drawRenderNode(RenderNode node) {
        }

        @Override
        public void drawColor(int colour) {
            colours.add(colour);
        }

        @Override
        public void drawRect(Rect box, Paint brush) {
            boxes.add(new Rect(box));
            alphas.add(brush.getAlpha());
            shaders.add(brush.getShader());
        }
    }

    @Test
    @Config(sdk = 34)
    @GraphicsMode(GraphicsMode.Mode.LEGACY)
    public void theStripsFrostIsCoveredWithTheColorsAtItsTintsAlpha() {
        Settings.TOP_BAR_COLOR.save("#FF0000");
        Settings.TOP_BAR_SECOND_COLOR.save("#0000FF");
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);
        screen.bars.painter.begin();
        screen.bars.painter.strip(screen.window, 75, screen.bars.painter.wanted(), screen.bars);
        coatOf(strip);
        screen.bars.frostStrip(screen.window, screen.page, 75);
        TranslucentBars.StripFrost frost = (TranslucentBars.StripFrost) screen.bars.strip;
        assertNotNull(frost);

        int tint = frost.tint;
        assertEquals("the tint reads Facebook's color, as see-through as a frosted bar's with no top bar this frame",
                (TranslucentBars.seeThrough(255, true) << 24) | (TranslucentBarsForTests.TOP_COLOUR & 0xFFFFFF), tint);
        Recording turned = new Recording();
        TranslucentBars.StripFrost.turnOver(turned, frost.blur, 720, 75, tint,
                TopBarColor.coloursOf(strip.getBackground()), new Paint(), new Rect());
        assertTrue("no plain tint", turned.colours.isEmpty());
        assertEquals(new Rect(0, 0, 720, 75), turned.boxes.get(0));
        assertEquals(Color.alpha(tint), (int) turned.alphas.get(0));
        assertTrue("the fade", turned.shaders.get(0) instanceof LinearGradient);

        Recording plain = new Recording();
        TranslucentBars.StripFrost.turnOver(plain, frost.blur, 720, 75, tint, null, new Paint(), new Rect());
        assertEquals("unpainted, Facebook's tint", tint, (int) plain.colours.get(0));
        assertTrue(plain.boxes.isEmpty());
        screen.bars.giveBack();
    }

    /**
     * One frame of [screen] as a phone draws it, with Facebook's strip [inset] tall behind the
     * status bar painted and frosted, which a test window with no insets and no hardware canvas
     * leaves out of the frame itself.
     */
    private static void frameWithStrip(TranslucentBarsForTests screen, int inset) {
        screen.bars.update();
        screen.bars.painter.strip(screen.window, inset, screen.bars.painter.wanted(), screen.bars);
        screen.bars.frostStrip(screen.window, screen.page, inset);
    }

    /**
     * Lays [screen] out again as {@link TranslucentBarsForTests#strip} did, 720 wide with the strip
     * [inset] tall over the page, so a pending layout at the test window's own width doesn't narrow
     * the content under the strip.
     */
    private static void layOutWithStrip(TranslucentBarsForTests screen, int inset) {
        ShadowLooper.idleMainLooper();
        View content = screen.activity.findViewById(android.R.id.content);
        content.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1600 + inset, View.MeasureSpec.EXACTLY));
        content.layout(0, 0, 720, 1600 + inset);
    }

    /**
     * #671: past the top of the feed the top bar goes see-through, and the strip above it has to go
     * with it. The strip's own fill drew at full strength under its frost, so where the band copied
     * from under the bar was clear, the feed's top padding, the strip stayed the whole color over a
     * bar gone dark, and the top of the screen read as two tones. Under its frost the strip's own
     * fill is clear, and the frost draws the color at the top bar's alpha.
     */
    @Test
    @Config(sdk = 34)
    public void aFrostedStripGoesAsSeeThroughAsTheTopBar() {
        Settings.TOP_BAR_COLOR.save("#1E3A8A");
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        RecyclerView feed = new RecyclerView(screen.activity, true);
        View first = new View(screen.activity);
        FrameLayout.LayoutParams firstRow = new FrameLayout.LayoutParams(720, 400);
        firstRow.topMargin = 88;
        feed.addView(first, firstRow);
        screen.page.addView(feed, new FrameLayout.LayoutParams(720, 1600));
        screen.layOut();
        View strip = screen.strip(75, TranslucentBarsForTests.TOP_COLOUR);

        frameWithStrip(screen, 75);
        assertNotNull("the strip got its frost", screen.bars.strip);
        assertEquals("at the top of the feed the bar keeps the whole color", 255, coatOf(screen.topHolder).getAlpha());
        assertEquals("the strip's own fill is clear under its frost", 0, coatOf(strip).getAlpha());
        assertEquals("and its frost draws the whole color", 255,
                Color.alpha(((TranslucentBars.StripFrost) screen.bars.strip).tint));

        firstRow.topMargin = -200;
        first.setLayoutParams(firstRow);
        layOutWithStrip(screen, 75);
        frameWithStrip(screen, 75);
        int bar = coatOf(screen.topHolder).getAlpha();
        assertTrue("scrolled, the bar is see-through: " + bar, bar < 255);
        assertEquals("and the strip's own fill still clear", 0, coatOf(strip).getAlpha());
        assertEquals("the strip as see-through as the bar", bar,
                Color.alpha(((TranslucentBars.StripFrost) screen.bars.strip).tint));
        assertSame("the frost still finds the strip with its fill clear", strip, screen.bars.stripNow(screen.window, 75));

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertNull("See-through off takes the strip's frost away", screen.bars.strip);
        screen.bars.painter.strip(screen.window, 75, screen.bars.painter.wanted(), screen.bars);
        assertEquals("and gives the strip its whole color back", 255, coatOf(strip).getAlpha());
        assertEquals(NAVY, pixel(coatOf(strip), 720, 75, 360));
        screen.bars.giveBack();
    }
}
