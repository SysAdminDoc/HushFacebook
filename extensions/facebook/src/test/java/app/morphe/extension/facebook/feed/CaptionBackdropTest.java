/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;

import java.util.Locale;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Dark box behind open captions (#419): an open reel caption, the one built with no line limit,
 * gets a dark rounded box with no padding, so the caption keeps its place. A folded caption, the
 * switch off, or a paused Hushfacebook keeps Facebook's look.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class CaptionBackdropTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The few lines Facebook gives a folded caption (585 passes a small count like this). */
    private static final int FOLDED = 2;

    /** A reel's caption text. */
    private static final String CAPTION = "Sunset at the lake";

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.DIM_OPEN_REEL_CAPTIONS.resetToDefault();
        Settings.DIM_FOLDED_REEL_CAPTIONS.resetToDefault();
        Settings.DIM_STORY_NAMES.resetToDefault();
        Settings.DIM_REEL_NAMES.resetToDefault();
        Settings.DIM_FEED_VIDEO_NAMES.resetToDefault();
        Settings.SHOW_FULL_NAMES.resetToDefault();
        Settings.SHOW_FULL_REEL_NAMES.resetToDefault();
        Settings.TEXT_BOX_DARKNESS.resetToDefault();
        Settings.SOFT_TEXT_BOXES.resetToDefault();
        CaptionBackdrop.header(null, null);
        CaptionBackdrop.forNameBlock();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.FULL_POST_TEXT + ":")) return line;
        }
        return null;
    }

    @Test
    public void offByDefaultNoCaptionGetsABox() {
        assertFalse("the switch doesn't start off", Settings.DIM_OPEN_REEL_CAPTIONS.get());
        assertNull("an open caption got a box with the switch off", CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
        assertNull(CaptionBackdrop.forCaption(FOLDED, CAPTION));
    }

    @Test
    public void onAnOpenCaptionGetsADarkRoundedBoxThatKeepsItsPlace() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Drawable box = CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION);
        assertNotNull("an open caption got no box", box);
        assertTrue(box instanceof GradientDrawable);
        GradientDrawable gradient = (GradientDrawable) box;
        assertEquals("the box isn't the subtitle black", CaptionBackdrop.COLOR,
                gradient.getColor().getDefaultColor());
        assertEquals(CaptionBackdrop.CORNER_DP * Resources.getSystem().getDisplayMetrics().density,
                gradient.getCornerRadius(), 0.01f);
        // Litho turns a background's padding into the component's padding, which would move the text.
        Rect padding = new Rect();
        assertFalse("the box carries padding", box.getPadding(padding));
        assertEquals(new Rect(), padding);
        assertNotSame("two captions share one drawable", box, CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.DIMMED + " 2", statusLine());
    }

    @Test
    public void aFoldedCaptionKeepsFacebooksLook() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        assertNull("a folded caption got a box", CaptionBackdrop.forCaption(FOLDED, CAPTION));
        assertNull(CaptionBackdrop.forCaption(1, CAPTION));
        assertNull(CaptionBackdrop.forCaption(0, CAPTION));
    }

    /** "Marhaba" in Arabic letters: text that runs right to left. */
    private static String arabic() {
        return new String(new char[]{(char) 0x0645, (char) 0x0631, (char) 0x062D, (char) 0x0628, (char) 0x0627});
    }

    /**
     * A boxed caption is made as wide as its text, so its box ends where the text does instead of at the
     * reel's edge (#490). Text running the other way from the app's screens stays as wide as the reel,
     * or it would move to the other side.
     */
    @Test
    public void aBoxedCaptionIsAsWideAsItsTextUnlessItRunsTheOtherWay() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(Locale.US);
            assertTrue("an English caption on an English phone isn't fitted", CaptionBackdrop.hugsText(CAPTION));
            assertTrue("a caption starting with an emoji isn't fitted", CaptionBackdrop.hugsText(new String(Character.toChars(0x1F305)) + " " + CAPTION));
            assertFalse("an Arabic caption on an English phone is fitted", CaptionBackdrop.hugsText(arabic() + " " + CAPTION));
            assertFalse(CaptionBackdrop.hugsText(null));
            assertFalse(CaptionBackdrop.hugsText(""));

            Locale.setDefault(new Locale("ar"));
            assertTrue("an Arabic caption on an Arabic phone isn't fitted", CaptionBackdrop.hugsText(arabic()));
            assertFalse("an English caption on an Arabic phone is fitted", CaptionBackdrop.hugsText(CAPTION));
        } finally {
            Locale.setDefault(before);
        }
        assertTrue("the fitted captions aren't counted: " + statusLine(),
                statusLine().contains(CaptionBackdrop.HUGGED + " 3"));
    }

    /**
     * A reel with no caption still builds an empty one, and its box drew as a thin dark line under the
     * reel's name (#490): nothing to show gets no box, open or folded, and isn't counted.
     */
    @Test
    public void aCaptionWithNothingToShowGetsNoBox() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
        for (int limit : new int[] {Integer.MAX_VALUE, FOLDED}) {
            assertNull("an empty caption got a box", CaptionBackdrop.forCaption(limit, ""));
            assertNull("a caption with no text got a box", CaptionBackdrop.forCaption(limit, null));
            assertNull("a caption of spaces and line breaks got a box", CaptionBackdrop.forCaption(limit, " \n\t "));
            assertNull("a caption of no-break and zero-width spaces got a box",
                    CaptionBackdrop.forCaption(limit, new String(new char[] {0x00a0, 0x200b, 0x2060})));
        }
        assertNotNull("a one-letter caption got no box", CaptionBackdrop.forCaption(FOLDED, " a "));
        assertNotNull("an emoji caption got no box",
                CaptionBackdrop.forCaption(Integer.MAX_VALUE, new String(Character.toChars(0x1f305))));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.FOLDED_DIMMED + " 1, " + CaptionBackdrop.DIMMED + " 1", statusLine());
    }

    /**
     * The date under a video's caption in the full-screen player gets the box the caption above it has,
     * from either caption switch, and keeps Facebook's look with both off or Hushfacebook paused (#490).
     */
    @Test
    public void aFullScreenVideosDateFollowsTheCaptionSwitches() {
        assertNull("the date got a box with both caption switches off", CaptionBackdrop.forViewerDate());
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Drawable box = CaptionBackdrop.forViewerDate();
        assertNotNull("the date got no box with Dark box behind open captions on", box);
        assertEquals("the date's box isn't the caption's black", CaptionBackdrop.COLOR,
                ((GradientDrawable) box).getColor().getDefaultColor());
        assertFalse("the date's box carries padding", box.getPadding(new Rect()));
        assertNotSame("two dates share one drawable", box, CaptionBackdrop.forViewerDate());
        Settings.DIM_OPEN_REEL_CAPTIONS.save(false);
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
        assertNotNull("the date got no box with Dark box behind folded captions on", CaptionBackdrop.forViewerDate());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("a paused Hushfacebook still gave the date its box", CaptionBackdrop.forViewerDate());
        PauseForTests.resume();
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 3, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.VIEWER_DATED + " 3", statusLine());
    }

    /**
     * #706, S22 pass 30: the date's box ran from row 1819 to 1866 at density 2.8125 while "1 day ago"'s
     * letters ran from 1819 to 1850, so they touched its top edge with 16 px spare under them. Raised,
     * the box leaves as much room above the letters as under them, and keeps its height.
     */
    @Test
    public void aDatesBoxRisesUntilTheS22DateSitsInItsMiddle() {
        float density = 2.8125f;
        Rect bounds = new Rect(21, 1819, 177, 1867);
        float lift = CaptionBackdrop.dateLift(bounds, density);
        float above = 1819 - (bounds.top - lift);
        float below = (bounds.bottom - lift) - 1851;
        assertEquals("the room above the date's letters and under them differ", above, below, 1f);
        assertTrue("the box rose past Facebook's room above the date", lift <= CaptionBackdrop.DATE_PADDING_DP * density);
        assertEquals("a box too short for Facebook's room under the date rose", 0f,
                CaptionBackdrop.dateLift(new Rect(0, 0, 100, 20), density), 0f);
    }

    /** #706: the date's box draws that much higher, plain or soft, while a caption's box keeps its bounds. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "xxhdpi")
    public void aDatesBoxDrawsHigherPlainOrSoftWhileACaptionsKeepsItsPlace() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        float density = Resources.getSystem().getDisplayMetrics().density;
        Rect bounds = new Rect(20, 80, 220, 80 + 26 + Math.round(CaptionBackdrop.DATE_PADDING_DP * density));
        float lift = CaptionBackdrop.dateLift(bounds, density);

        int[] caption = rowsDrawn(CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION), bounds);
        assertEquals("a caption's box left its top", bounds.top, caption[0]);
        assertEquals("a caption's box left its bottom", bounds.bottom - 1, caption[1]);
        int[] date = rowsDrawn(CaptionBackdrop.forViewerDate(), bounds);
        assertTrue("the date's box didn't draw higher at density " + density, date[0] <= bounds.top - 4);
        assertEquals("the date's box didn't draw as high as its lift", bounds.top - lift, date[0], 1f);
        assertEquals("the date's box changed height", caption[1] - caption[0], date[1] - date[0], 1f);

        Settings.SOFT_TEXT_BOXES.save(true);
        int[] softCaption = rowsDrawn(CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION), bounds);
        int[] softDate = rowsDrawn(CaptionBackdrop.forViewerDate(), bounds);
        assertEquals("a soft date box didn't draw higher", softCaption[0] - lift, softDate[0], 1f);
        assertEquals("a soft date box changed height", softCaption[1] - lift, softDate[1], 1f);
    }

    /** The first and last rows down the middle of [bounds] that [box] draws at least half dark. */
    private static int[] rowsDrawn(Drawable box, Rect bounds) {
        Bitmap drawn = Bitmap.createBitmap(bounds.right + 20, bounds.bottom + 60, Bitmap.Config.ARGB_8888);
        box.setBounds(bounds);
        box.draw(new Canvas(drawn));
        int first = -1;
        int last = -1;
        for (int y = 0; y < drawn.getHeight(); y++) {
            if (Color.alpha(drawn.getPixel(bounds.centerX(), y)) * 2 >= Color.alpha(CaptionBackdrop.COLOR)) {
                if (first < 0) first = y;
                last = y;
            }
        }
        assertTrue("the box drew nothing", first >= 0);
        return new int[] {first, last};
    }

    /**
     * A group reel's name and the line under it get one box from Dark box behind reel names, and keep
     * Facebook's look with it off, with only the other name switches on, or Hushfacebook paused (#490).
     */
    @Test
    public void aGroupReelsNameFollowsTheReelNameSwitch() {
        Settings.DIM_FEED_VIDEO_NAMES.save(true);
        Settings.DIM_STORY_NAMES.save(true);
        assertNull("a group reel's name got a box with Dark box behind reel names off", CaptionBackdrop.forGroupName());
        Settings.DIM_REEL_NAMES.save(true);
        Drawable box = CaptionBackdrop.forGroupName();
        assertNotNull("a group reel's name got no box with Dark box behind reel names on", box);
        assertEquals("the group name's box isn't the reel name's black", CaptionBackdrop.COLOR,
                ((GradientDrawable) box).getColor().getDefaultColor());
        assertFalse("the group name's box carries padding", box.getPadding(new Rect()));
        assertNotSame("two group reels share one drawable", box, CaptionBackdrop.forGroupName());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("a paused Hushfacebook still gave a group reel's name its box", CaptionBackdrop.forGroupName());
        PauseForTests.resume();
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.GROUP_NAMED + " 2", statusLine());
    }

    @Test
    public void pausedNoCaptionGetsABox() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertNull("a Hushfacebook paused by " + reason + " still gave a caption its box",
                    CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
            PauseForTests.resume();
        }
        assertNotNull("resumed, an open caption got no box", CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
    }

    /** Dark box behind folded captions (#472): a folded caption gets the very box an open one does, and an open one is left to its own switch. */
    @Test
    public void theFoldedSwitchGivesAFoldedCaptionTheSameBox() {
        assertFalse("the switch doesn't start off", Settings.DIM_FOLDED_REEL_CAPTIONS.get());
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
        Drawable box = CaptionBackdrop.forCaption(FOLDED, CAPTION);
        assertNotNull("a folded caption got no box", box);
        GradientDrawable gradient = (GradientDrawable) box;
        assertEquals(CaptionBackdrop.COLOR, gradient.getColor().getDefaultColor());
        assertEquals(CaptionBackdrop.CORNER_DP * Resources.getSystem().getDisplayMetrics().density,
                gradient.getCornerRadius(), 0.01f);
        Rect padding = new Rect();
        assertFalse("the box carries padding", box.getPadding(padding));
        assertNotNull("a one-line caption is folded too", CaptionBackdrop.forCaption(1, CAPTION));
        assertNull("a caption with no lines has no text to box", CaptionBackdrop.forCaption(0, CAPTION));
        assertNull("an open caption follows its own switch", CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.FOLDED_DIMMED + " 2", statusLine());
    }

    @Test
    public void bothSwitchesOnBoxEveryCaption() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
        assertNotNull(CaptionBackdrop.forCaption(FOLDED, CAPTION));
        assertNotNull(CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.FOLDED_DIMMED + " 1, " + CaptionBackdrop.DIMMED + " 1", statusLine());

        Settings.DIM_FOLDED_REEL_CAPTIONS.save(false);
        assertNull("turned off, a folded caption keeps Facebook's look", CaptionBackdrop.forCaption(FOLDED, CAPTION));
        Settings.DIM_FOLDED_REEL_CAPTIONS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, a folded caption keeps Facebook's look", CaptionBackdrop.forCaption(FOLDED, CAPTION));
    }

    /** Box darkness (#490): a percent from 10 to 100, blank or not a number for the subtitle black. */
    @Test
    public void boxDarknessReadsItsPercent() {
        assertEquals(70, CaptionBackdrop.darknessPercent(""));
        assertEquals(70, CaptionBackdrop.darknessPercent(null));
        assertEquals(70, CaptionBackdrop.darknessPercent("dark"));
        assertEquals(45, CaptionBackdrop.darknessPercent(" 45 "));
        assertEquals("too light to see is held at the least", 10, CaptionBackdrop.darknessPercent("3"));
        assertEquals(100, CaptionBackdrop.darknessPercent("250"));
        assertEquals("70 percent is the subtitle black", CaptionBackdrop.COLOR, CaptionBackdrop.colorFor(70));
        assertEquals(0xFF000000, CaptionBackdrop.colorFor(100));
        assertEquals(0x1A000000, CaptionBackdrop.colorFor(10));
    }

    @Test
    public void everyBoxTakesTheDarknessFromItsRow() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Settings.DIM_STORY_NAMES.save(true);
        Settings.TEXT_BOX_DARKNESS.save("40");
        assertEquals(0x66000000, ((GradientDrawable) CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION)).getColor().getDefaultColor());
        assertEquals(0x66000000, ((GradientDrawable) CaptionBackdrop.forStoryName()).getColor().getDefaultColor());
    }

    /** Soft box edges (#490): the box stays whole under the text and fades out past its edge, still with no padding. */
    @Test
    public void softEdgesFadeTheBoxOutPastItsEdge() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Settings.SOFT_TEXT_BOXES.save(true);
        Settings.TEXT_BOX_DARKNESS.save("80");
        Drawable box = CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION);
        assertTrue("soft edges gave a plain box", box instanceof CaptionBackdrop.SoftBox);
        CaptionBackdrop.SoftBox soft = (CaptionBackdrop.SoftBox) box;
        float density = Resources.getSystem().getDisplayMetrics().density;
        assertEquals(CaptionBackdrop.colorFor(80), soft.paint.getColor());
        assertTrue("the edge isn't blurred", soft.paint.getMaskFilter() instanceof BlurMaskFilter);
        assertEquals(CaptionBackdrop.SOFT_DP * density, soft.blur, 0.01f);
        assertEquals(CaptionBackdrop.CORNER_DP * density, soft.corner, 0.01f);
        Rect padding = new Rect();
        assertFalse("the soft box carries padding", box.getPadding(padding));
        assertEquals(new Rect(), padding);
        assertEquals(PixelFormat.TRANSLUCENT, box.getOpacity());
        box.setBounds(0, 0, 200, 40);
        box.draw(new Canvas(Bitmap.createBitmap(220, 60, Bitmap.Config.ARGB_8888)));
        box.setAlpha(128);
        assertEquals("a faded box keeps its own darkness under it", Math.round(0xCC * 128 / 255f), soft.paint.getAlpha());
        assertNotSame(box, CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION));
    }

    /**
     * #706: a long open caption scrolls in a ScrollView of its own (S22 [34,1528][900,2010]), which cut
     * its box off square where the caption ran past the window. The box draws the part the window
     * shows, so its round corners sit at the window's edge, and draws again as the window scrolls.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aScrollingCaptionsBoxKeepsItsRoundCornersAtTheWindowsEdge() {
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Drawable box = CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION);
        assertTrue("an open caption's box can't keep its corners in a window", box instanceof CaptionBackdrop.FittedBox);
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(screen);
        ScrollView scroller = new ScrollView(screen);
        View caption = new View(screen);
        caption.setBackground(box);
        // A ScrollView measures its child's height unbounded, so a plain View takes its minimum height.
        caption.setMinimumHeight(900);
        scroller.addView(caption, new FrameLayout.LayoutParams(300, 900));
        root.addView(scroller, new FrameLayout.LayoutParams(300, 200));
        screen.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        scroller.scrollTo(0, 128);
        shadowOf(Looper.getMainLooper()).idle();

        Bitmap drawn = Bitmap.createBitmap(300, 900, Bitmap.Config.ARGB_8888);
        box.setBounds(0, 0, 300, 900);
        box.draw(new Canvas(drawn));
        assertEquals("the box drew under the window's top edge", 0, Color.alpha(drawn.getPixel(150, 60)));
        assertTrue("the box didn't draw in the window", Color.alpha(drawn.getPixel(150, 228)) > 0);
        assertEquals("the box's corner at the window's top edge is square", 0, Color.alpha(drawn.getPixel(0, 128)));
        assertEquals("and at its bottom edge", 0, Color.alpha(drawn.getPixel(299, 327)));
        assertEquals("the box drew past the window's bottom edge", 0, Color.alpha(drawn.getPixel(150, 400)));
    }

    /**
     * #706: the part of a caption a ScrollView shows, in the caption's own place: the window found up
     * the caption's parents and moved as it scrolls, its padding left out where it clips to it, and
     * the box's bounds cut to it.
     */
    @Test
    public void theScrollWindowIsThePartOfTheCaptionOnScreen() {
        Rect window = CaptionBackdrop.windowIn(new int[]{34, 1400}, new int[]{34, 1528}, 866, 482, new Rect());
        assertEquals("the window in the caption's own place", new Rect(0, 128, 866, 610), window);
        assertEquals("a window's padding it clips to is left out", new Rect(4, 138, 862, 600),
                CaptionBackdrop.windowIn(new int[]{34, 1400}, new int[]{34, 1528}, 866, 482, new Rect(4, 10, 4, 10)));
        RectF shown = new RectF();
        CaptionBackdrop.shownPart(new Rect(0, 0, 866, 900), window, shown);
        assertEquals("the box was drawn past the window", new RectF(0, 128, 866, 610), shown);
        CaptionBackdrop.shownPart(new Rect(0, 0, 866, 300), null, shown);
        assertEquals("a box in no window changed", new RectF(0, 0, 866, 300), shown);
        CaptionBackdrop.shownPart(new Rect(0, 0, 866, 100), window, shown);
        assertEquals("a box out of sight was cut to nothing", new RectF(0, 0, 866, 100), shown);
        CaptionBackdrop.shownPart(new Rect(0, 200, 866, 400), window, shown);
        assertEquals("a box the window shows whole changed", new RectF(0, 200, 866, 400), shown);

        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        Drawable box = CaptionBackdrop.forCaption(Integer.MAX_VALUE, CAPTION);
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(screen);
        ScrollView scroller = new ScrollView(screen);
        View caption = new View(screen);
        caption.setBackground(box);
        // A ScrollView measures its child's height unbounded, so a plain View takes its minimum height.
        caption.setMinimumHeight(900);
        scroller.addView(caption, new FrameLayout.LayoutParams(300, 900));
        root.addView(scroller, new FrameLayout.LayoutParams(300, 200));
        screen.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        assertSame(caption, CaptionBackdrop.hostOf(box));
        assertEquals("the window at the caption's top", new Rect(0, 0, 300, 200), CaptionBackdrop.scrollWindow(caption));
        scroller.scrollTo(0, 128);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the window as it scrolls", new Rect(0, 128, 300, 328), CaptionBackdrop.scrollWindow(caption));
        assertNull("a view in no ScrollView got a window", CaptionBackdrop.scrollWindow(root));
        assertNull(CaptionBackdrop.scrollWindow(null));
    }

    /** Dark box behind story names (#490): the names in the stories row and on an open story. */
    @Test
    public void storyNamesFollowTheirOwnSwitch() {
        assertFalse(CaptionBackdrop.storyNamesInBuild());
        assertFalse("the switch doesn't start off", Settings.DIM_STORY_NAMES.get());
        assertNull("a story name got a box with the switch off", CaptionBackdrop.forStoryName());
        Settings.DIM_OPEN_REEL_CAPTIONS.save(true);
        assertNull("a story name follows the caption switch", CaptionBackdrop.forStoryName());

        Settings.DIM_STORY_NAMES.save(true);
        Drawable box = CaptionBackdrop.forStoryName();
        assertNotNull("a story name got no box", box);
        assertEquals(CaptionBackdrop.COLOR, ((GradientDrawable) box).getColor().getDefaultColor());
        assertFalse(box.getPadding(new Rect()));
        assertNotNull(CaptionBackdrop.forStoryName());
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 2, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.STORY_NAMED + " 2", statusLine());

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, a story name keeps Facebook's look", CaptionBackdrop.forStoryName());
    }

    /**
     * Dark box behind reel names (#490): only a header the reel's author component made gets it. The
     * same header draws names on feed posts, and those keep Facebook's look.
     */
    @Test
    public void onlyTheReelAuthorsNameGetsTheBox() {
        assertFalse(CaptionBackdrop.reelNamesInBuild());
        Object reelAuthor = new Object();
        Object feedPost = new Object();
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.header(reelAuthor, null);
        assertNull("a reel name got a box with the switch off", CaptionBackdrop.forReelName());

        Settings.DIM_REEL_NAMES.save(true);
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.header(feedPost, null);
        assertNull("a feed post's name got the reel box", CaptionBackdrop.forReelName());
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertNull("a feed video's name got the reel box", CaptionBackdrop.forReelName());
        CaptionBackdrop.header(reelAuthor, null);
        Drawable box = CaptionBackdrop.forReelName();
        assertNotNull("the reel author's name got no box", box);
        assertEquals(CaptionBackdrop.COLOR, ((GradientDrawable) box).getColor().getDefaultColor());
        CaptionBackdrop.header(feedPost, null);
        assertNull("the next header, a feed post's, kept the box", CaptionBackdrop.forReelName());
        CaptionBackdrop.header(null, null);
        assertNull(CaptionBackdrop.forReelName());
        assertEquals(FamilyNames.FULL_POST_TEXT + ": invoked 1, 1 found, 0 missing. Counted: "
                + CaptionBackdrop.REEL_NAMED + " 1", statusLine());

        CaptionBackdrop.header(reelAuthor, null);
        Settings.DIM_REEL_NAMES.save(false);
        assertNull("turned off, a reel name keeps Facebook's look", CaptionBackdrop.forReelName());
        Settings.DIM_REEL_NAMES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, a reel name keeps Facebook's look", CaptionBackdrop.forReelName());
    }

    @Test
    public void aHeaderMadeWhileTheSwitchWasOffIsntMarked() {
        Object reelAuthor = new Object();
        CaptionBackdrop.reelAuthor(reelAuthor);
        Settings.DIM_REEL_NAMES.save(true);
        CaptionBackdrop.header(reelAuthor, null);
        assertNull("a header made with the switch off got the box", CaptionBackdrop.forReelName());
        Object next = new Object();
        CaptionBackdrop.reelAuthor(next);
        CaptionBackdrop.header(next, null);
        assertNotNull("the next reel's name got no box", CaptionBackdrop.forReelName());
    }

    /** The post header's looks, by the names 588's enum gives them. */
    private enum Look { DEFAULT, ON_SURFACE, ON_MEDIA, ON_OVERLAY_LIGHT, ON_OVERLAY_EXTRA_LIGHT }

    /**
     * Dark box behind feed video names (#533): a feed post's header drawn over its video, in the
     * ON_MEDIA or an ON_OVERLAY look, gets the box. A header in its everyday look, and a reel's, which
     * has its own switch, keep Facebook's look.
     */
    @Test
    public void aNameDrawnOverAFeedVideoGetsTheBox() {
        assertFalse(CaptionBackdrop.feedVideoNamesInBuild());
        Object feedPost = new Object();
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertNull("a feed video's name got a box with the switch off", CaptionBackdrop.forReelName());

        Settings.DIM_FEED_VIDEO_NAMES.save(true);
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        Drawable box = CaptionBackdrop.forReelName();
        assertNotNull("a name over a feed video got no box", box);
        assertEquals(CaptionBackdrop.COLOR, ((GradientDrawable) box).getColor().getDefaultColor());
        CaptionBackdrop.header(feedPost, Look.ON_OVERLAY_LIGHT);
        assertNotNull("a name over a light overlay got no box", CaptionBackdrop.forReelName());
        CaptionBackdrop.header(feedPost, Look.ON_OVERLAY_EXTRA_LIGHT);
        assertNotNull(CaptionBackdrop.forReelName());
        for (Object look : new Object[] {Look.DEFAULT, Look.ON_SURFACE, "ON_MEDIA", null}) {
            CaptionBackdrop.header(feedPost, look);
            assertNull("a name in the " + look + " look got the box", CaptionBackdrop.forReelName());
        }
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.MEDIA_NAMED + " 3"));

        // A reel's header keeps to Dark box behind reel names, which is off here.
        Object reelAuthor = new Object();
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.header(reelAuthor, Look.ON_MEDIA);
        assertNull("a reel's name got the feed video box", CaptionBackdrop.forReelName());

        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        Settings.DIM_FEED_VIDEO_NAMES.save(false);
        assertNull("turned off, a feed video's name keeps Facebook's look", CaptionBackdrop.forReelName());
        Settings.DIM_FEED_VIDEO_NAMES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, a feed video's name keeps Facebook's look", CaptionBackdrop.forReelName());
    }

    /**
     * #721 (591): the box behind a name over a feed video that wrapped onto two lines ran past its last
     * word to the edge of the room the name had, since Facebook's text measure gives a text that wraps all
     * of it. A name that gets the box comes back marked, and both text measures then make it as wide as
     * its widest line, with no threshold; a copy with its spans keeps the mark. Any other text keeps
     * Facebook's own flag and threshold, and a name without the box, with its switch off or paused stays
     * as it came.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aBoxedNameThatWrapsIsMeasuredToItsWidestLine() {
        Object feedPost = new Object();
        String name = "The Crafty Animations";
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertSame("with its switch off, the name was marked", name, CaptionBackdrop.fitName(name));

        Settings.DIM_FEED_VIDEO_NAMES.save(true);
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        CharSequence fitted = CaptionBackdrop.fitName(name);
        assertNotSame(name, fitted);
        assertEquals(name, fitted.toString());
        assertFalse("a fitted name stood in for the plain one", fitted.equals(new SpannableStringBuilder(name)));
        assertSame("a fitted name was marked again", fitted, CaptionBackdrop.fitName(fitted));
        assertTrue("a copy with its spans lost the mark", CaptionBackdrop.fitted(new SpannableStringBuilder(fitted)));

        TextPaint paint = new TextPaint();
        paint.setTextSize(48);
        int room = Math.round(paint.measureText(name) * 0.8f);
        StaticLayout wrapped = StaticLayout.Builder.obtain(fitted, 0, fitted.length(), paint, room).build();
        assertEquals("the name didn't wrap", 2, wrapped.getLineCount());
        float widest = Math.max(wrapped.getLineRight(0), wrapped.getLineRight(1));
        assertTrue("its widest line fills the room, so fitting changes nothing", widest < room - 1);
        assertTrue("a boxed name that wraps wasn't fitted", CaptionBackdrop.minimallyWide(wrapped, false));
        assertEquals(0, CaptionBackdrop.minimalThreshold(wrapped, 12));
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.NAME_FITTED + " 1"));
        StaticLayout oneLine = StaticLayout.Builder.obtain(fitted, 0, fitted.length(), paint, room * 2).build();
        assertTrue(CaptionBackdrop.minimallyWide(oneLine, false));
        assertTrue("a name on one line was counted", statusLine().contains(CaptionBackdrop.NAME_FITTED + " 1"));

        StaticLayout plain = StaticLayout.Builder.obtain(name, 0, name.length(), paint, room).build();
        assertFalse("a text nobody marked was fitted", CaptionBackdrop.minimallyWide(plain, false));
        assertTrue("Facebook's own flag was dropped", CaptionBackdrop.minimallyWide(plain, true));
        assertEquals("Facebook's own threshold was changed", 12, CaptionBackdrop.minimalThreshold(plain, 12));

        CaptionBackdrop.header(feedPost, Look.DEFAULT);
        assertSame("a name with no box was marked", name, CaptionBackdrop.fitName(name));
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused, the name was marked", name, CaptionBackdrop.fitName(name));
    }

    /**
     * A name the header puts into a column with the line under it (the date, "AI content", a song) leaves
     * its box to that column, so one box covers both and no edge runs through the date (#490). A reel's
     * and a feed video's names do this under their own switches; a name with no column keeps its own box,
     * and a column nobody started gets none.
     */
    @Test
    public void aNameAndTheLineUnderItShareOneBox() {
        Object reelAuthor = new Object();
        Settings.DIM_REEL_NAMES.save(true);
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.nameBlock();
        CaptionBackdrop.header(reelAuthor, null);
        assertNull("a reel's name in a column got a box of its own", CaptionBackdrop.forReelName());
        Drawable box = CaptionBackdrop.forNameBlock();
        assertNotNull("a reel's name and date line got no box", box);
        assertEquals(CaptionBackdrop.COLOR, ((GradientDrawable) box).getColor().getDefaultColor());
        assertNull("a column nobody started got a box", CaptionBackdrop.forNameBlock());
        assertNotNull("after its column, the next name alone got no box", CaptionBackdrop.forReelName());
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.REEL_NAMED + " 2"));

        Object feedPost = new Object();
        CaptionBackdrop.nameBlock();
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertNull("a feed video's name and date got a box with their switch off", CaptionBackdrop.forNameBlock());
        Settings.DIM_FEED_VIDEO_NAMES.save(true);
        CaptionBackdrop.nameBlock();
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertNull(CaptionBackdrop.forReelName());
        assertNotNull("a feed video's name and date line got no box", CaptionBackdrop.forNameBlock());
        CaptionBackdrop.nameBlock();
        CaptionBackdrop.header(feedPost, Look.DEFAULT);
        assertNull("a feed post's everyday header got the box", CaptionBackdrop.forNameBlock());

        CaptionBackdrop.nameBlock();
        CaptionBackdrop.header(reelAuthor, null);
        Settings.DIM_REEL_NAMES.save(false);
        assertNull("turned off, a reel's name and date keep Facebook's look", CaptionBackdrop.forNameBlock());
        Settings.DIM_REEL_NAMES.save(true);
        CaptionBackdrop.nameBlock();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, a reel's name and date keep Facebook's look", CaptionBackdrop.forNameBlock());
    }

    /**
     * Show full names (#533): a feed post's name Facebook cuts to a line or two gets room for four, so
     * a long one wraps instead of ending in "...". A reel's name, a limit already that big, no limit,
     * the switch off and a paused Hushfacebook keep Facebook's count.
     */
    @Test
    public void aLongPostNameGetsMoreLines() {
        assertFalse(CaptionBackdrop.fullNamesInBuild());
        Object feedPost = new Object();
        CaptionBackdrop.header(feedPost, Look.DEFAULT);
        assertEquals("the switch off changed the lines", 1, CaptionBackdrop.nameLines(1));

        Settings.SHOW_FULL_NAMES.save(true);
        CaptionBackdrop.header(feedPost, Look.DEFAULT);
        assertEquals(CaptionBackdrop.FULL_NAME_LINES, CaptionBackdrop.nameLines(1));
        assertEquals(CaptionBackdrop.FULL_NAME_LINES, CaptionBackdrop.nameLines(2));
        CaptionBackdrop.header(feedPost, Look.ON_MEDIA);
        assertEquals("a name over a feed video kept one line", CaptionBackdrop.FULL_NAME_LINES, CaptionBackdrop.nameLines(1));
        assertEquals(CaptionBackdrop.FULL_NAME_LINES, CaptionBackdrop.nameLines(CaptionBackdrop.FULL_NAME_LINES));
        assertEquals("a bigger limit got smaller", 6, CaptionBackdrop.nameLines(6));
        assertEquals("no limit got one", Integer.MAX_VALUE, CaptionBackdrop.nameLines(Integer.MAX_VALUE));
        assertEquals(0, CaptionBackdrop.nameLines(0));
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.NAME_WIDENED + " 3"));

        Object reelAuthor = new Object();
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.header(reelAuthor, null);
        assertEquals("a reel's name got more lines", 1, CaptionBackdrop.nameLines(1));

        CaptionBackdrop.header(feedPost, null);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, a post's name got more lines", 1, CaptionBackdrop.nameLines(1));
    }

    /**
     * Show full reel names (#649): a reel's name Facebook cuts to one line gets room for four, with
     * only that switch on, and a feed post's name stays Facebook's. Show full names alone still leaves
     * a reel's name as it was, and a paused Hushfacebook keeps Facebook's count.
     */
    @Test
    public void aLongReelNameGetsMoreLinesWithItsOwnSwitch() {
        Object feedPost = new Object();
        Object reelAuthor = new Object();
        Settings.SHOW_FULL_REEL_NAMES.save(true);
        CaptionBackdrop.reelAuthor(reelAuthor);
        CaptionBackdrop.header(reelAuthor, null);
        assertEquals("a reel's name kept one line", CaptionBackdrop.FULL_NAME_LINES, CaptionBackdrop.nameLines(1));
        assertEquals("a bigger limit got smaller", 6, CaptionBackdrop.nameLines(6));
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.REEL_NAME_WIDENED + " 1"));

        CaptionBackdrop.header(feedPost, Look.DEFAULT);
        assertEquals("a feed post's name got more lines with only the reel switch on", 1, CaptionBackdrop.nameLines(1));

        Settings.SHOW_FULL_REEL_NAMES.save(false);
        Settings.SHOW_FULL_NAMES.save(true);
        Object nextReel = new Object();
        CaptionBackdrop.reelAuthor(nextReel);
        CaptionBackdrop.header(nextReel, null);
        assertEquals("Show full names widened a reel's name", 1, CaptionBackdrop.nameLines(1));

        Settings.SHOW_FULL_REEL_NAMES.save(true);
        CaptionBackdrop.header(nextReel, null);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, a reel's name got more lines", 1, CaptionBackdrop.nameLines(1));
    }

    /**
     * Show full reel names (#649): before a reel's header lays its name out, the author line cuts it to 16
     * letters (two badges after it) or 20 and ends it in "...". With the switch on the name keeps every
     * letter and a bigger limit stays. Off, with only Show full names on, or paused, Facebook's count stays.
     */
    @Test
    public void aLongReelNameKeepsAllItsLetters() {
        String name = "Aurora Borealis Observatory";
        assertEquals("the switch off changed the cut", 16, CaptionBackdrop.reelNameChars(name, 16));

        Settings.SHOW_FULL_NAMES.save(true);
        assertEquals("Show full names left a reel's name whole", 16, CaptionBackdrop.reelNameChars(name, 16));

        Settings.SHOW_FULL_REEL_NAMES.save(true);
        assertTrue(name.length() < CaptionBackdrop.FULL_NAME_CHARS);
        assertEquals("a long reel name was still cut", CaptionBackdrop.FULL_NAME_CHARS, CaptionBackdrop.reelNameChars(name, 16));
        assertEquals("a long reel name was still cut", CaptionBackdrop.FULL_NAME_CHARS, CaptionBackdrop.reelNameChars(name, 20));
        assertEquals("a short name was cut", CaptionBackdrop.FULL_NAME_CHARS, CaptionBackdrop.reelNameChars("Ann", 20));
        assertEquals("a bigger limit got smaller", 20_000, CaptionBackdrop.reelNameChars(name, 20_000));
        assertEquals(CaptionBackdrop.FULL_NAME_CHARS, CaptionBackdrop.reelNameChars(null, 16));
        assertEquals("no limit got one", 0, CaptionBackdrop.reelNameChars(name, 0));
        assertTrue(statusLine(), statusLine().contains(CaptionBackdrop.REEL_NAME_UNCUT + " 2"));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, a reel's name was left whole", 16, CaptionBackdrop.reelNameChars(name, 16));
    }
}
