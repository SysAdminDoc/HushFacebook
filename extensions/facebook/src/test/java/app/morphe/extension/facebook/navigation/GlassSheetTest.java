/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.facebook.litho.ComponentHost;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.time.Duration;

import app.morphe.extension.facebook.misc.PostMenuItems;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Frosted post menu (#641): a post's three-dot sheet, a dialog window of its own, shows the screen
 * behind it blurred under a see-through coat of its own colour.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 31)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GlassSheetTest {

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** A row of the sorted menu's metadata, whose A01 is its kind. */
    public static final class Meta {
        Object A01;
    }

    /** A sorted post menu with nothing on its first page. */
    public static final class Sorted {
        public boolean A05;
        public final java.util.List<Object> A07 = new java.util.ArrayList<>();
        public final java.util.List<Object> A08 = new java.util.ArrayList<>();
    }

    @After
    public void restore() {
        Settings.FROSTED_POST_MENU.resetToDefault();
        Settings.SEE_THROUGH_OPACITY.resetToDefault();
        Settings.SEE_THROUGH_BLUR.resetToDefault();
        PatchFamilyForTests.reset();
        GlassSheet.forgetForTests();
        HookStatus.clear();
    }

    /**
     * A view laid out at [left, top] with [width] x [height], holding [children]. Its layout params
     * say the same, so the box it goes in keeps it there when that one lays out.
     */
    private static FrameLayout box(Activity activity, int left, int top, int width, int height, View... children) {
        return laid(new FrameLayout(activity), left, top, width, height, children);
    }

    /** [box] laid out as {@link #box} lays out a new one. */
    private static <T extends FrameLayout> T laid(T box, int left, int top, int width, int height, View... children) {
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(width, height);
        at.leftMargin = left;
        at.topMargin = top;
        box.setLayoutParams(at);
        for (View child : children) box.addView(child);
        box.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        box.layout(left, top, left + width, top + height);
        return box;
    }

    private static GradientDrawable roundTop(int colour, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        return shape;
    }

    /** The post menu's window on main: a scrim from below the status bar holding the sheet along the bottom. */
    @Test
    public void thePostMenuSheetIsFoundAlongTheBottomOfItsWindow() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            View list = box(activity, 0, 60, 1080, 1000);
            FrameLayout sheet = box(activity, 0, 1069, 1080, 1130, list);
            sheet.setBackground(roundTop(Color.BLACK, 40));
            FrameLayout scrim = box(activity, 0, 75, 1080, 2199, sheet);
            scrim.setBackgroundColor(0x99000000);
            FrameLayout root = box(activity, 0, 0, 1080, 2316, scrim);

            GlassSheet.Sheet found = GlassSheet.sheetIn(root);
            assertNotNull("the sheet wasn't found", found);
            assertSame(sheet, found.view);
            assertSame("the colour isn't the sheet's own", sheet, found.fill);
            assertEquals(Color.BLACK, found.colour);
            float[] radii = GlassSheet.radiiOf(found.drawn);
            assertNotNull("the round top corners were lost", radii);
            assertEquals(40f, radii[0], 0f);
            assertEquals(0f, radii[4], 0f);
        }
    }

    /** A sheet whose colour a view inside it paints, across it, still counts, by that view's colour. */
    @Test
    public void aSheetPaintedByTheViewAcrossItCounts() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            View handle = box(activity, 0, 0, 1080, 60);
            FrameLayout rows = box(activity, 0, 60, 1080, 1070);
            rows.setBackground(new ColorDrawable(Color.WHITE));
            FrameLayout sheet = box(activity, 0, 1069, 1080, 1130, handle, rows);
            FrameLayout root = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));

            GlassSheet.Sheet found = GlassSheet.sheetIn(root);
            assertNotNull("the sheet wasn't found", found);
            assertSame(sheet, found.view);
            assertSame(rows, found.fill);
            assertEquals(Color.WHITE, found.colour);
        }
    }

    /** A page as tall as the window, a sheet with no colour and a see-through one are no sheet. */
    @Test
    public void aPageOrASheetWithNoSolidColourIsNoSheet() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            FrameLayout page = box(activity, 0, 75, 1080, 2241);
            page.setBackgroundColor(Color.BLACK);
            assertNull("a page counted", GlassSheet.sheetIn(box(activity, 0, 0, 1080, 2316, page)));

            FrameLayout bare = box(activity, 0, 1069, 1080, 1130, box(activity, 0, 0, 1080, 300));
            assertNull("a sheet with no colour counted", GlassSheet.sheetIn(box(activity, 0, 0, 1080, 2316, bare)));

            FrameLayout faint = box(activity, 0, 1069, 1080, 1130);
            faint.setBackgroundColor(0x80000000);
            assertNull("a see-through sheet counted", GlassSheet.sheetIn(box(activity, 0, 0, 1080, 2316, faint)));

            FrameLayout high = box(activity, 0, 75, 1080, 700);
            high.setBackgroundColor(Color.BLACK);
            assertNull("a box at the top counted", GlassSheet.sheetIn(box(activity, 0, 0, 1080, 2316, high)));
        }
    }

    /**
     * #641 on the S22 (f641-e and f641-g, 2026-12-02): the post menu's dialog window holds the sheet
     * five levels down inside its content, [0,1144] or [0,523] to [1080,2274], with the grab handle
     * and the rows in it, and beside the content, one level down, Android's strip for the navigation
     * bar's colour, [0,2274][1080,2316]. The frost went on the strip. Now the sheet is found, in dark
     * and light, even with a colour drawn by a drawable of no type this reads, and the strip under it
     * gets the same frost: the middle of each carries the screen's colours, not a flat colour, and
     * the frost keeps to the sheet's round corners. A strip alone is no sheet.
     */
    @Test
    public void theSheetIsFrostedNotTheNavigationBarsStripUnderIt() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            for (int top : new int[]{1144, 523}) {
                for (int colour : new int[]{Color.BLACK, Color.WHITE}) {
                    String which = "sheet from " + top + ", #" + Integer.toHexString(colour);
                    View handle = box(activity, 0, 0, 1080, 34);
                    View rows = box(activity, 0, 34, 1080, 2274 - top - 34);
                    FrameLayout sheet = box(activity, 0, top - 75, 1080, 2274 - top,
                            box(activity, 0, 0, 1080, 2274 - top, handle, rows));
                    ShapeDrawable shape = new ShapeDrawable(new RoundRectShape(new float[]{40, 40, 40, 40, 0, 0, 0, 0}, null, null));
                    shape.getPaint().setColor(colour);
                    sheet.setBackground(shape);
                    FrameLayout scrim = box(activity, 0, 75, 1080, 2199, sheet);
                    FrameLayout content = box(activity, 0, 0, 1080, 2316, box(activity, 0, 0, 1080, 2316, scrim));
                    content.setId(android.R.id.content);
                    View strip = new View(activity);
                    FrameLayout.LayoutParams under = new FrameLayout.LayoutParams(1080, 42);
                    under.topMargin = 2274;
                    strip.setLayoutParams(under);
                    strip.setBackground(new ColorDrawable(colour));
                    FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 0, 1080, 2316, content), strip);
                    assertEquals(which + ": the strip isn't where the S22 had it", 2274, strip.getTop());

                    GlassSheet.Sheet found = GlassSheet.sheetIn(decor);
                    assertNotNull(which + ": the sheet wasn't found", found);
                    assertSame(which + ": the frost would go on " + found.view, sheet, found.view);
                    assertEquals(which, colour, found.colour);
                    assertSame(which + ": the strip under the sheet", strip, GlassSheet.barUnder(decor, found));

                    GlassSheet.Glass glass = GlassSheet.frost(found, decor, screen, 0x80);
                    assertSame(glass, sheet.getBackground());
                    Bitmap drawn = drawn(glass, sheet.getWidth(), sheet.getHeight());
                    carriesTheScreen(which + ", the sheet's middle", drawn.getPixel(540, sheet.getHeight() / 2));
                    assertEquals(which + ": the frost spilled past the round corner", 0, Color.alpha(drawn.getPixel(2, 2)));
                    GlassSheet.Glass bar = GlassSheet.frostBar(strip, decor, screen, 0x80);
                    assertSame(bar, strip.getBackground());
                    carriesTheScreen(which + ", the strip", drawn(bar, 1080, 42).getPixel(540, 21));
                }
            }
            FrameLayout alone = box(activity, 0, 2274, 1080, 42);
            alone.setBackgroundColor(Color.BLACK);
            assertNull("a strip along the bottom counted", GlassSheet.sheetIn(box(activity, 0, 0, 1080, 2316, alone)));
        }
    }

    /**
     * 588's sheet frame (X.0CYW) as the S22 had it: no background, it fills itself in its own
     * dispatchDraw with the colour in its one int field, A00, clipped to the round corners kept in
     * its float[8], A07.
     */
    public static final class RoundFrame extends FrameLayout {
        public int A00;
        public final float[] A07 = new float[8];
        private final Path A05 = new Path();
        private final RectF A06 = new RectF();

        public RoundFrame(Context context) {
            super(context);
            setWillNotDraw(false);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            canvas.save();
            A05.reset();
            A06.set(0, 0, getWidth(), getHeight());
            A05.addRoundRect(A06, A07, Path.Direction.CW);
            canvas.clipPath(A05);
            if (Color.alpha(A00) != 0) canvas.drawColor(A00);
            super.dispatchDraw(canvas);
            canvas.restore();
        }
    }

    /**
     * #641 round 3 on the S22 (f641b-dark and f641b-light, 2026-12-02): 588's post menu sheet has no
     * background anywhere. Its frame fills itself in its own draw ({@link RoundFrame}), black or
     * white, so the log said "no sheet showed" and the sheet stayed flat. Now the frame is found by
     * that fill in dark and light, and once frosted it paints its fill no more: the frame, drawn
     * whole as Android draws it, shows the screen under the coat in its upper and lower half, and
     * its round corners stay clear. A colour Facebook puts back in the field is taken off again the
     * next time it draws.
     */
    @Test
    public void aSheetFrameThatFillsItselfInItsOwnDrawIsFrosted() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            for (int colour : new int[]{Color.BLACK, Color.WHITE}) {
                String which = "#" + Integer.toHexString(colour);
                RoundFrame frame = laid(new RoundFrame(activity), 0, 448, 1080, 1751,
                        box(activity, 0, 0, 1080, 34), box(activity, 17, 40, 1046, 1683));
                frame.A00 = colour;
                frame.A07[0] = frame.A07[1] = frame.A07[2] = frame.A07[3] = 40;
                FrameLayout scroller = box(activity, 0, 75, 1080, 2199, frame);
                FrameLayout content = box(activity, 0, 0, 1080, 2316, box(activity, 0, 0, 1080, 2316, scroller));
                content.setId(android.R.id.content);
                FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 0, 1080, 2316, content));

                GlassSheet.Sheet found = GlassSheet.sheetIn(decor);
                assertNotNull(which + ": the sheet that fills itself wasn't found", found);
                assertSame(which + ": the frost would go on " + found.view, frame, found.view);
                assertEquals(which, colour, found.colour);

                GlassSheet.Glass glass = GlassSheet.frost(found, decor, screen, 0x80);
                assertSame(which, glass, frame.getBackground());
                assertEquals(which + ": the frame still paints its own fill", 0, frame.A00);
                Bitmap drawn = drawnView(frame);
                carriesTheScreen(which + ", the sheet's upper half", drawn.getPixel(5, 300));
                carriesTheScreen(which + ", the sheet's lower half", drawn.getPixel(5, 1500));
                assertEquals(which + ": the frost spilled past the round corner", 0, Color.alpha(drawn.getPixel(2, 2)));

                frame.A00 = colour;
                carriesTheScreen(which + ", the sheet once Facebook set its colour again", drawnView(frame).getPixel(5, 900));
                assertEquals(which + ": the colour put back stayed", 0, frame.A00);
            }
        }
    }

    /**
     * Light mode's rows sit on grey cards (#f5f3f9) inside the white sheet. Frosted, a wide view with
     * a solid background of its own takes the coat's opacity, so the frost shows through the cards
     * too, while a narrow one, like an icon's, keeps its colour.
     */
    @Test
    public void solidCardsInsideAFrostedSheetTurnSeeThroughToo() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            View card = box(activity, 17, 660, 1012, 372);
            card.setBackground(new ColorDrawable(0xFFF5F3F9));
            View icon = box(activity, 34, 700, 100, 100);
            icon.setBackground(new ColorDrawable(Color.RED));
            FrameLayout sheet = box(activity, 0, 448, 1080, 1751, box(activity, 17, 40, 1046, 1683, card, icon));
            sheet.setBackground(roundTop(Color.WHITE, 40));
            FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);

            GlassSheet.Sheet found = GlassSheet.sheetIn(decor);
            assertNotNull("the sheet wasn't found", found);
            GlassSheet.frost(found, decor, screen, 0x80);
            assertEquals("the card stayed solid", 0x80, card.getBackground().getAlpha());
            assertEquals("the icon's colour changed", 255, icon.getBackground().getAlpha());
        }
    }

    /** 588's mount items as its ComponentHost keeps them: a sparse array, its values in an Object[] (A03). */
    public static final class MountItems {
        public int[] A02 = new int[0];
        public Object[] A03 = new Object[0];
    }

    /** One mount item, holding what it mounted in A05. */
    public static final class MountItem {
        public final Object A05;

        MountItem(Object content) {
            A05 = content;
        }
    }

    /** A card as 588's sheet holds one: a Litho host that draws what's mounted in it over its rows. */
    public static final class Card extends ComponentHost {
        Card(Context context, Drawable... mounted) {
            super(context);
            MountItems items = new MountItems();
            // A sparse array keeps spare slots empty.
            items.A03 = new Object[mounted.length + 2];
            for (int i = 0; i < mounted.length; i++) items.A03[i] = new MountItem(mounted[i]);
            A0O = items;
            setWillNotDraw(false);
        }

        @Override
        protected void dispatchDraw(Canvas canvas) {
            super.dispatchDraw(canvas);
            for (Object item : ((MountItems) A0O).A03) {
                if (item != null) ((Drawable) ((MountItem) item).A05).draw(canvas);
            }
        }
    }

    /**
     * A 16 px frame round a card in one colour, the way a border draws: it takes its colour from a
     * field at every draw and heeds neither alpha nor a colour filter.
     */
    public static final class Frame extends Drawable {
        final int colour;
        private final Paint paint = new Paint();

        Frame(int colour) {
            this.colour = colour;
        }

        @Override
        public void draw(Canvas canvas) {
            paint.setColor(colour);
            Rect at = getBounds();
            canvas.drawRect(at.left, at.top, at.right, at.top + 16, paint);
            canvas.drawRect(at.left, at.bottom - 16, at.right, at.bottom, paint);
            canvas.drawRect(at.left, at.top, at.left + 16, at.bottom, paint);
            canvas.drawRect(at.right - 16, at.top, at.right, at.bottom, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** A ring a framework drawable draws: a 16 px stroke in [colour] with nothing inside. */
    private static GradientDrawable ring(int colour) {
        GradientDrawable ring = new GradientDrawable();
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(16, colour);
        return ring;
    }

    /**
     * #641 round 3 (apkD, 2026-12-02): frosted, 588's cards still sat in a 16 px rim of solid black
     * (white in light mode), with 32 px bands between two cards, as each card's Litho view is a 16
     * px frame wider than its rows and something it mounts paints that frame the sheet's colour.
     * Now a drawable mounted in the sheet that paints nothing but the sheet's colour stops painting,
     * whether it heeds alpha or not, so the rim and the bands show the frost, while a mounted icon
     * of another colour keeps it.
     */
    @Test
    public void theFrameRoundEachCardInTheSheetsColourLetsTheFrostThrough() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            for (int colour : new int[]{Color.BLACK, Color.WHITE}) {
                String which = "#" + Integer.toHexString(colour);
                Frame frame = new Frame(colour);
                frame.setBounds(0, 0, 1048, 380);
                ColorDrawable icon = new ColorDrawable(Color.RED);
                icon.setBounds(40, 30, 80, 70);
                GradientDrawable ring = ring(colour);
                ring.setBounds(0, 0, 1048, 300);
                Card first = laid(new Card(activity, frame, icon), 0, 0, 1048, 380);
                Card second = laid(new Card(activity, ring), 0, 380, 1048, 300);
                RoundFrame sheet = laid(new RoundFrame(activity), 0, 448, 1080, 1751,
                        box(activity, 0, 0, 1080, 34), box(activity, 16, 40, 1048, 1683, first, second));
                sheet.A00 = colour;
                FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));

                GlassSheet.Sheet found = GlassSheet.sheetIn(decor);
                assertNotNull(which + ": the sheet wasn't found", found);
                GlassSheet.Glass glass = GlassSheet.frost(found, decor, screen, 0x80);
                Bitmap drawn = drawnView(sheet);
                carriesTheScreen(which + ", the rim beside the first card", drawn.getPixel(24, 230));
                carriesTheScreen(which + ", the band under the first card", drawn.getPixel(500, 412));
                carriesTheScreen(which + ", the band over the second card", drawn.getPixel(500, 428));
                carriesTheScreen(which + ", the rim beside the second card", drawn.getPixel(1056, 600));
                int kept = drawn.getPixel(76, 90);
                assertTrue(which + ": the red icon changed: #" + Integer.toHexString(kept),
                        Color.red(kept) > 200 && Color.blue(kept) < 50);
                assertSame(which, glass, sheet.getBackground());
            }
        }
    }

    /**
     * #641 round 3: the frost comes while the sheet still slides up, and on a second open the More
     * options card wasn't mounted yet, so it stayed solid. Now a card mounted after the frost has
     * its rows coated and its frame cleared once the sheet stops where it is.
     */
    @Test
    public void aCardMountedWhileTheSheetSlidesUpIsCoatedOnceItSettles() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            View firstRow = box(activity, 16, 16, 1016, 116);
            firstRow.setBackground(new ColorDrawable(0xFF242526));
            FrameLayout list = box(activity, 16, 40, 1048, 1683, laid(new Card(activity), 0, 0, 1048, 148, firstRow));
            RoundFrame sheet = laid(new RoundFrame(activity), 0, 448, 1080, 1751, box(activity, 0, 0, 1080, 34), list);
            sheet.A00 = Color.BLACK;
            FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));
            sheet.setTranslationY(300);

            GlassSheet.Glass glass = GlassSheet.frost(GlassSheet.sheetIn(decor), decor, screen, 0x80);
            assertEquals("the first card's row stayed solid", 0x80, firstRow.getBackground().getAlpha());
            View lateRow = box(activity, 16, 16, 1016, 116);
            lateRow.setBackground(new ColorDrawable(0xFF242526));
            Frame frame = new Frame(Color.BLACK);
            frame.setBounds(0, 0, 1048, 148);
            list.addView(laid(new Card(activity, frame), 0, 148, 1048, 148, lateRow));
            glass.onPreDraw();
            sheet.setTranslationY(120);
            glass.onPreDraw();
            sheet.setTranslationY(0);
            glass.onPreDraw();
            glass.onPreDraw();

            assertEquals("the card mounted late stayed solid", 0x80, lateRow.getBackground().getAlpha());
            carriesTheScreen("the rim beside the card mounted late", drawnView(sheet).getPixel(24, 260));
            assertEquals("cards coated", 2, glass.cards);
        }
    }

    /**
     * #641 round 4 (S22 dark mode, 2026-12-02): each of 589's rows paints the sheet's own black, and
     * coated over the sheet's coat it carried two, a dark box behind the options a third as bright
     * as the sheet's edge beside it. Now the sheet's coat is left out under a coated card, wherever
     * the card has moved to, so the frost shows as much through a card as beside it, in dark mode
     * and under light mode's grey cards.
     */
    @Test
    public void theFrostShowsAsMuchThroughACardAsBesideIt() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            for (int[] colours : new int[][]{{Color.BLACK, Color.BLACK}, {Color.WHITE, 0xFFF5F3F9}}) {
                String which = "#" + Integer.toHexString(colours[0]);
                View row = box(activity, 16, 16, 1016, 116);
                row.setBackground(new ColorDrawable(colours[1]));
                FrameLayout list = box(activity, 16, 40, 1048, 1683, row);
                RoundFrame sheet = laid(new RoundFrame(activity), 0, 448, 1080, 1751, box(activity, 0, 0, 1080, 34), list);
                sheet.A00 = colours[0];
                FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));

                GlassSheet.frost(GlassSheet.sheetIn(decor), decor, screen, 0x80);
                assertEquals(which + ": the row stayed solid", 0x80, row.getBackground().getAlpha());
                Bitmap drawn = drawnView(sheet);
                coatedOnce(which + ", the row", drawn.getPixel(500, 110), drawn.getPixel(500, 300));

                list.setTranslationY(200);
                drawn = drawnView(sheet);
                coatedOnce(which + ", the row moved down", drawn.getPixel(500, 310), drawn.getPixel(500, 600));
                coatedOnce(which + ", where the row was", drawn.getPixel(500, 110), drawn.getPixel(500, 600));
            }
        }
    }

    /**
     * #641 round 5 (S22 589, 2026-12-13): More options slides its page in from the right by the
     * page's own translation, and a view moved that way never draws its parent's background again.
     * So the frost kept the coat left out where the cards were a frame before they came to rest: a
     * strip of two coats along their left edge, black in dark mode, and one of none along their
     * right, until a tap drew the sheet again. Here the sheet's background is drawn again only when
     * it asks to be, as Android's display lists do. Now a card that moves inside the sheet has the
     * frost drawn again on the next frame, and a frame where nothing moved asks for nothing.
     */
    @Test
    public void aPageThatSlidesInHasTheFrostDrawnAgainWhereItsCardsComeToRest() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            Bitmap screen = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            screen.eraseColor(Color.BLUE);
            View row = box(activity, 16, 16, 1016, 116);
            row.setBackground(new ColorDrawable(Color.BLACK));
            FrameLayout page = box(activity, 16, 40, 1048, 1683, row);
            RoundFrame sheet = laid(new RoundFrame(activity), 0, 448, 1080, 1751, box(activity, 0, 0, 1080, 34), page);
            sheet.A00 = Color.BLACK;
            FrameLayout decor = box(activity, 0, 0, 1080, 2316, box(activity, 0, 75, 1080, 2199, sheet));
            // The page's last frame but one, 22 px short of where it comes to rest.
            page.setTranslationX(22);

            GlassSheet.Glass glass = GlassSheet.frost(GlassSheet.sheetIn(decor), decor, screen, 0x80);
            int[] asked = {0};
            glass.setCallback(new Drawable.Callback() {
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
            Bitmap background = drawn(glass, 1080, 1751);
            glass.onPreDraw();
            asked[0] = 0;

            page.setTranslationX(0);
            glass.onPreDraw();
            assertTrue("the frost wasn't drawn again once the page came to rest", asked[0] > 0);
            background = drawn(glass, 1080, 1751);
            int askedAtRest = asked[0];
            glass.onPreDraw();
            assertEquals("a frame where nothing moved drew the frost again", askedAtRest, asked[0]);

            // What shows: the background as last drawn, the row's own coat where the row is now.
            Bitmap shown = background.copy(Bitmap.Config.ARGB_8888, true);
            Drawable coat = row.getBackground();
            Rect was = coat.copyBounds();
            coat.setBounds(32, 56, 1048, 172);
            coat.draw(new Canvas(shown));
            coat.setBounds(was);
            int beside = shown.getPixel(500, 300);
            coatedOnce("the row's left edge", shown.getPixel(40, 110), beside);
            coatedOnce("the row's middle", shown.getPixel(500, 110), beside);
            coatedOnce("just right of the row", shown.getPixel(1060, 110), beside);
        }
    }

    /** Whether [inside] shows the screen's blue as strongly as [beside], under one coat, not two or none. */
    private static void coatedOnce(String what, int inside, int beside) {
        carriesTheScreen(what, inside);
        assertTrue(what + " shows the screen as #" + Integer.toHexString(inside) + " beside #" + Integer.toHexString(beside),
                Math.abs(Color.blue(inside) - Color.blue(beside)) <= 8 && Math.abs(Color.red(inside) - Color.red(beside)) <= 16);
    }

    /** [view] drawn whole onto a bitmap of its size, as Android draws it. */
    private static Bitmap drawnView(View view) {
        Bitmap drawn = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(drawn));
        return drawn;
    }

    private static Bitmap drawn(Drawable drawable, int width, int height) {
        Bitmap drawn = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        drawable.setBounds(0, 0, width, height);
        drawable.draw(new Canvas(drawn));
        return drawn;
    }

    /** Whether [pixel] shows the screen's blue under a half coat of black or white, not a flat colour. */
    private static void carriesTheScreen(String what, int pixel) {
        assertTrue(what + " is flat: #" + Integer.toHexString(pixel),
                Color.alpha(pixel) == 255 && Color.blue(pixel) - Color.red(pixel) > 100);
    }

    /** The blur spreads a bright dot to the pixels around it and leaves a flat colour as it was. */
    @Test
    public void theBlurSpreadsDetailAndKeepsAFlatColour() {
        Bitmap dot = Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888);
        dot.eraseColor(Color.BLACK);
        dot.setPixel(4, 4, Color.WHITE);
        GlassSheet.blur(dot, 1);
        int centre = Color.red(dot.getPixel(4, 4));
        int beside = Color.red(dot.getPixel(5, 4));
        assertTrue("the dot stayed sharp: " + centre, centre < 255 && centre > 0);
        assertTrue("nothing spread beside the dot: " + beside, beside > 0);
        assertEquals("the blur made the picture see-through", 255, Color.alpha(dot.getPixel(0, 0)));

        Bitmap flat = Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888);
        flat.eraseColor(0xFF336699);
        GlassSheet.blur(flat, 3);
        assertEquals(0xFF336699, flat.getPixel(0, 0));
        assertEquals(0xFF336699, flat.getPixel(4, 8));

        Bitmap kept = Bitmap.createBitmap(9, 9, Bitmap.Config.ARGB_8888);
        kept.eraseColor(Color.BLACK);
        kept.setPixel(4, 4, Color.WHITE);
        GlassSheet.blur(kept, 0);
        assertEquals("a blur of 0 changed the picture", Color.WHITE, kept.getPixel(4, 4));
    }

    /**
     * #641 round 4 (2026-12-07): the screen's copy is taller than it's wide (135 x 289 on the S22),
     * and the blur only reached its top half, so the sheet along the bottom showed the copy sharp,
     * eight times bigger: pixelated. Now a dot near the far corner of a tall copy, or of a wide one,
     * spreads up and sideways the way one in a square copy does, and the copy stays solid.
     */
    @Test
    public void theBlurReachesTheFarCornerOfACopyTallerOrWiderThanASquare() {
        for (int[] size : new int[][]{{9, 40}, {40, 9}}) {
            int width = size[0];
            int height = size[1];
            String which = width + " x " + height;
            Bitmap copy = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            copy.eraseColor(Color.BLACK);
            int x = width - 3;
            int y = height - 3;
            copy.setPixel(x, y, Color.WHITE);
            GlassSheet.blur(copy, 1);
            int centre = Color.red(copy.getPixel(x, y));
            assertTrue(which + ": the dot stayed sharp: " + centre, centre > 0 && centre < 255);
            assertTrue(which + ": nothing spread above the dot", Color.red(copy.getPixel(x, y - 1)) > 0);
            assertTrue(which + ": nothing spread beside the dot", Color.red(copy.getPixel(x - 1, y)) > 0);
            for (int across = 0; across < width; across++) {
                for (int down = 0; down < height; down++) {
                    assertEquals(which + ": see-through at " + across + ", " + down, 255,
                            Color.alpha(copy.getPixel(across, down)));
                }
            }
        }
    }

    /**
     * #641: the menu takes the bars' Blur strength. A low one rounded to no blur at all on the copy
     * eight times smaller, and with the blur at 0 the copy was still eight times smaller, so either
     * way the sheet showed the screen unblurred and eight times bigger: big square pixels. Now any
     * blur takes at least one of the small copy's pixels, so a hard edge in it comes out soft, and
     * with no blur the screen is copied at its own size. The stock blur stays as it was.
     */
    @Test
    public void aLowOrNoBlurStrengthLeavesNoBigSquarePixels() {
        float density = 2.625f;
        float stock = TranslucentBars.frostRadius(density);
        assertEquals(GlassSheet.SCALE, GlassSheet.copyScale(stock));
        assertEquals(Math.round(stock / GlassSheet.SCALE), GlassSheet.copyRadius(stock, GlassSheet.SCALE));

        Settings.SEE_THROUGH_BLUR.save("5");
        float low = TranslucentBars.frostRadius(density);
        assertTrue("5% isn't a low blur: " + low + " of " + stock, low > 0 && low < stock / 10);
        int scale = GlassSheet.copyScale(low);
        Bitmap copy = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
        copy.eraseColor(Color.BLACK);
        for (int down = 0; down < 16; down++) {
            for (int across = 8; across < 16; across++) copy.setPixel(across, down, Color.WHITE);
        }
        GlassSheet.blur(copy, GlassSheet.copyRadius(low, scale));
        int edge = Color.red(copy.getPixel(7, 8));
        assertTrue("a low Blur strength left the copy " + scale + " times smaller sharp: " + edge,
                edge > 0 && edge < 255);

        Settings.SEE_THROUGH_BLUR.save("0");
        assertEquals("with no blur the screen was still copied smaller", 1,
                GlassSheet.copyScale(TranslucentBars.frostRadius(density)));
    }

    /**
     * The frost draws the screen's copy where the screen is, so the sheet over the screen's blue
     * bottom shows blue, under the sheet's black at the alpha kept; the view that painted the colour
     * inside the sheet paints nothing now.
     */
    @Test
    public void theFrostShowsTheScreenBehindUnderTheSheetsColour() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            FrameLayout screen = new FrameLayout(activity);
            FrameLayout sheet = new FrameLayout(activity);
            FrameLayout rows = new FrameLayout(activity);
            rows.setBackground(new ColorDrawable(Color.BLACK));
            sheet.addView(rows, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            screen.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 80, Gravity.BOTTOM));
            activity.setContentView(screen);
            shadowOf(Looper.getMainLooper()).idle();
            assertTrue("the screen wasn't laid out", screen.getHeight() > 200);

            Bitmap copy = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            copy.setPixel(0, 0, Color.RED);
            copy.setPixel(1, 0, Color.RED);
            copy.setPixel(0, 1, Color.BLUE);
            copy.setPixel(1, 1, Color.BLUE);
            GlassSheet.Sheet found = new GlassSheet.Sheet(sheet, rows, rows.getBackground(), Color.BLACK);
            GlassSheet.Glass glass = GlassSheet.frost(found, screen, copy, 0x80);

            assertSame(glass, sheet.getBackground());
            assertEquals("the rows still paint their black", 0, rows.getBackground().getAlpha());
            Bitmap drawn = Bitmap.createBitmap(sheet.getWidth(), sheet.getHeight(), Bitmap.Config.ARGB_8888);
            glass.setBounds(0, 0, sheet.getWidth(), sheet.getHeight());
            glass.draw(new Canvas(drawn));
            int middle = drawn.getPixel(sheet.getWidth() / 2, sheet.getHeight() / 2);
            assertEquals("the screen's red showed under the sheet", 0, Color.red(middle));
            assertTrue("the screen's blue didn't show through the coat: #" + Integer.toHexString(middle),
                    Color.blue(middle) > 100 && Color.blue(middle) < 160);
        }
    }

    /**
     * With the switch on, the window a post menu opens after its rows are sorted gets the frost; with
     * it off, Facebook's sheet is left as it is.
     */
    @Test
    public void theSheetAPostMenuOpensIsFrostedOnlyWithTheSwitchOn() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            FrameLayout off = openSheet(activity);
            GlassSheet.Sheet before = GlassSheet.sheetIn(off.getRootView());
            assertNotNull("the test sheet isn't a sheet", before);
            Drawable facebooks = off.getBackground();
            arrangeAMenu();
            assertSame("the sheet changed with the switch off", facebooks, off.getBackground());

            Settings.FROSTED_POST_MENU.save(true);
            FrameLayout on = openSheet(activity);
            arrangeAMenu();
            assertTrue("the sheet wasn't frosted: " + on.getBackground(), on.getBackground() instanceof GlassSheet.Glass);
        }
    }

    /** Opens a sheet's window over [activity] the way Facebook does: full screen, see-through, the sheet at the bottom. */
    private static FrameLayout openSheet(Activity activity) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        FrameLayout scrim = new FrameLayout(activity);
        FrameLayout sheet = new FrameLayout(activity);
        sheet.setBackground(roundTop(Color.BLACK, 12));
        scrim.addView(sheet, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200, Gravity.BOTTOM));
        dialog.setContentView(scrim, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.show();
        shadowOf(Looper.getMainLooper()).idle();
        return sheet;
    }

    /** Has the post menu hook sort a menu, then lets the main thread run past the wait for its window. */
    private static void arrangeAMenu() {
        PostMenuItems.arrange(new Sorted(), Meta.class.getName(), "A01", "A08", "A05");
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(GlassSheet.WAIT_MS + 500));
        shadowOf(Looper.getMainLooper()).idle();
    }
}
