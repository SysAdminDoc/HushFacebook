/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowSystemClock;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * #466: with See-through bars or Rounded tab bar on, each reel's row fills the Reels page, so its
 * video runs under the tab bar and the gesture bar down to the screen's edge. The reel's name,
 * caption and buttons sit above the bar instead of behind it, move with their reel through a swipe,
 * and go back where Facebook has them when the tabs go away or the switches go off.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelDetailsLiftTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        Settings.TRANSLUCENT_BARS.resetToDefault();
        Settings.ROUNDED_TAB_BAR.resetToDefault();
        TabBarScrollAway.forgetBuilt();
        TabBarScrollAway.mainScreenCreated(null);
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return null;
    }

    private static int bottomOnScreen(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at[1] + view.getHeight();
    }

    /**
     * One reel's row the way 588 lays it out on the S22: a host with one child, then the branch
     * holding the full-size tap layers, the details (name, caption, the buttons down the side) and
     * the video's holder with its surface.
     */
    private static final class Reel {
        final FrameLayout row;
        final FrameLayout taps;
        final FrameLayout details;
        final Button like;
        final FrameLayout video;

        Reel(TranslucentBarsForTests screen, FrameLayout list, int top, int height) {
            row = new FrameLayout(screen.activity);
            FrameLayout host = new FrameLayout(screen.activity);
            row.addView(host, new FrameLayout.LayoutParams(MATCH, MATCH));
            FrameLayout branch = new FrameLayout(screen.activity);
            host.addView(branch, new FrameLayout.LayoutParams(MATCH, MATCH));

            taps = new FrameLayout(screen.activity);
            taps.setClickable(true);
            branch.addView(taps, new FrameLayout.LayoutParams(MATCH, MATCH));

            details = new FrameLayout(screen.activity);
            TextView name = new TextView(screen.activity);
            name.setText("A Page");
            details.addView(name, new FrameLayout.LayoutParams(400, 60, Gravity.BOTTOM | Gravity.START));
            like = new Button(screen.activity);
            details.addView(like, new FrameLayout.LayoutParams(96, 96, Gravity.BOTTOM | Gravity.END));
            branch.addView(details, new FrameLayout.LayoutParams(MATCH, MATCH));

            video = new FrameLayout(screen.activity);
            video.addView(new SurfaceView(screen.activity), new FrameLayout.LayoutParams(MATCH, MATCH));
            View mute = new View(screen.activity);
            mute.setClickable(true);
            video.addView(mute, new FrameLayout.LayoutParams(80, 80, Gravity.TOP | Gravity.END));
            branch.addView(video, new FrameLayout.LayoutParams(MATCH, MATCH));

            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(MATCH, height, Gravity.TOP);
            at.topMargin = top;
            list.addView(row, at);
        }

        void scroll(int by) {
            row.offsetTopAndBottom(by);
        }
    }

    /** The Reels page: its list over the whole page, one reel paged in and the next below it. */
    private static final class Reels {
        final FrameLayout list;
        final Reel shown;
        final Reel next;

        Reels(TranslucentBarsForTests screen, int rowHeight) {
            list = new FrameLayout(screen.activity);
            shown = new Reel(screen, list, 0, rowHeight);
            next = new Reel(screen, list, rowHeight, rowHeight);
            screen.page.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));
            screen.layOut();
            TabBarScrollAway.reelsList = new WeakReference<>(list);
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aReelsDetailsSitAboveTheTabBarWhileItsVideoRunsUnderIt() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        assertNotNull("the list is shown", TabBarScrollAway.reelsListShown());
        assertSame(reels.shown.details.getParent(), ReelDetailsLift.branchOf(reels.shown.row));
        int[] at = new int[2];
        screen.tabBar.getLocationInWindow(at);
        int tabsTop = at[1];

        screen.bars.update();
        assertEquals("the buttons end where the tabs start", tabsTop, bottomOnScreen(reels.shown.like));
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
        assertEquals("the video runs on under the bar", 0f, reels.shown.video.getTranslationY(), 0f);
        assertEquals("down to the screen's bottom", bottomOnScreen(screen.tabHolder), bottomOnScreen(reels.shown.video));
        assertEquals("the taps stay the whole reel", 0f, reels.shown.taps.getTranslationY(), 0f);
        assertEquals("the next reel's come up with it", -160f, reels.next.details.getTranslationY(), 0f);
        assertTrue(statusLine(), statusLine().contains(ReelDetailsLift.LIFTED + " 2"));

        screen.bars.update();
        assertEquals("one frame's lift, not two", -160f, reels.shown.details.getTranslationY(), 0f);

        reels.shown.scroll(-700);
        reels.next.scroll(-700);
        screen.bars.update();
        assertEquals("through a swipe, each reel's details move with it", -160f, reels.shown.details.getTranslationY(), 0f);
        assertEquals(-160f, reels.next.details.getTranslationY(), 0f);
        reels.shown.scroll(700);
        reels.next.scroll(700);

        screen.tabHolder.setVisibility(View.GONE);
        screen.bars.update();
        assertEquals("back at the bottom with the tabs gone", 0f, reels.shown.details.getTranslationY(), 0f);

        screen.tabHolder.setVisibility(View.VISIBLE);
        screen.layOut();
        screen.bars.update();
        assertEquals("above them again when they come back", -160f, reels.shown.details.getTranslationY(), 0f);

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals("Facebook's place back with the switch off", 0f, reels.shown.details.getTranslationY(), 0f);
        assertEquals(0f, reels.next.details.getTranslationY(), 0f);
        assertTrue(screen.bars.details.held.isEmpty());
    }

    /**
     * #594: as the Reels tab first opens, Facebook makes the first rows before the list is in the
     * window, and no row read the list until the second reel loaded. The first reel's name, caption
     * and buttons sat behind the tab bar until then and jumped up a moment after showing. The list
     * is found by its id on the first frame now.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aListNoRowHasReadYetIsFoundOnTheFirstFrame() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        TabBarScrollAway.reelsList = new WeakReference<>(null);
        reels.list.setId(0x7f0a2358);
        TabBarScrollAway.listIdForTests = 0x7f0a2358;
        TabBarScrollAway.mainScreenCreated(screen.activity);

        screen.bars.update();
        assertEquals("lifted on the first frame", -160f, reels.shown.details.getTranslationY(), 0f);
        assertSame("and remembered", reels.list, TabBarScrollAway.reelsList.get());
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void roundedTabBarLiftsThemTooAndKeepsFacebooksOwnMove() {
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        reels.shown.details.setTranslationY(-20f);

        screen.bars.update();
        assertEquals("on top of where Facebook moved them", -180f, reels.shown.details.getTranslationY(), 0f);

        Settings.ROUNDED_TAB_BAR.save(false);
        screen.bars.update();
        assertEquals("Facebook's own move is left", -20f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void whatLithoSlidesInsideTheDetailsStaysAboveTheTabBar() {
        // 588 slides a reel's name and caption up 98 px when its comment preview comes in.
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        View name = reels.shown.details.getChildAt(0);
        screen.bars.update();
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);

        ImmersiveEdgeTest.lithoSetsY(name, reels.shown.row, name.getTop() - 98);
        assertEquals("Litho's slide lands where it meant, under the lift", -98f, name.getTranslationY(), 0f);
        screen.bars.update();
        assertEquals(-98f, name.getTranslationY(), 0f);
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
    }

    /**
     * #503: a row taller than its list, as rows made ahead are before the page runs under the tab
     * bar, or while Facebook keeps putting the page's gap back, was lifted only as far as the list's
     * bottom. With the list still stopping at the bar that's nothing, and the name, caption and
     * buttons stayed cut off behind it. The row's own bottom counts, so they sit above the bar.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aRowTallerThanItsListStillHasItsDetailsAboveTheBar() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        ((FrameLayout.LayoutParams) reels.list.getLayoutParams()).bottomMargin = 160;
        reels.list.requestLayout();
        screen.layOut();
        int[] at = new int[2];
        screen.tabBar.getLocationInWindow(at);
        int tabsTop = at[1];
        assertEquals("the page still stops at the tab bar", tabsTop, bottomOnScreen(reels.list));
        assertEquals("the row runs on past it", tabsTop + 160, bottomOnScreen(reels.shown.row));

        screen.bars.details.place(reels.list, tabsTop);
        assertEquals("the buttons end where the tabs start", tabsTop, bottomOnScreen(reels.shown.like));
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aRowThatEndsAboveTheBarIsLeftAlone() {
        // A row left at Facebook's height, shorter than the list, already ends above the tabs.
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1400);

        screen.bars.update();
        assertEquals(0f, reels.shown.details.getTranslationY(), 0f);
        assertTrue(screen.bars.details.held.isEmpty());
    }

    /**
     * #646: with Hide the tab bar on the Reels tab on, the Reels page keeps the gesture bar's room,
     * so the list stops above the screen's bottom while the row runs on to it. Facebook pins the
     * reel's time to the list's bottom and lays the caption out from the row's, and with no tab bar
     * nothing was lifted, so the time drew over the caption's last line (emulator, 1080 by 2400: list
     * to 2337, row to 2401). The details come up by as much as the row runs past the list.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void withTheTabBarHiddenARowRunningPastTheListHasItsDetailsAboveTheListsBottom() {
        Settings.ROUNDED_TAB_BAR.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        screen.tabHolder.setVisibility(View.GONE);
        ((FrameLayout.LayoutParams) reels.list.getLayoutParams()).bottomMargin = 64;
        reels.list.requestLayout();
        screen.layOut();
        int screenBottom = bottomOnScreen(screen.page);
        assertEquals("the list keeps the gesture bar's room", screenBottom - 64, bottomOnScreen(reels.list));
        assertEquals("the row runs on to the screen's bottom", screenBottom, bottomOnScreen(reels.shown.row));

        screen.bars.update();
        assertEquals("the buttons end at the list's bottom", screenBottom - 64, bottomOnScreen(reels.shown.like));
        assertEquals(-64f, reels.shown.details.getTranslationY(), 0f);
        assertEquals("the video stays", 0f, reels.shown.video.getTranslationY(), 0f);
        assertEquals("the taps stay", 0f, reels.shown.taps.getTranslationY(), 0f);
        assertEquals("the next reel's come up with it", -64f, reels.next.details.getTranslationY(), 0f);

        reels.list.setPadding(0, 0, 0, 16);
        screen.layOut();
        screen.bars.update();
        assertEquals("a list's bottom padding is room the rows don't get", -80f, reels.shown.details.getTranslationY(), 0f);
        reels.list.setPadding(0, 0, 0, 0);

        ((FrameLayout.LayoutParams) reels.list.getLayoutParams()).bottomMargin = 0;
        reels.list.requestLayout();
        screen.layOut();
        screen.bars.update();
        assertEquals("a list down to the screen's bottom lifts nothing", 0f, reels.shown.details.getTranslationY(), 0f);
        assertTrue(screen.bars.details.held.isEmpty());
    }

    /** The colour [view] draws at its own [x], [y], its overlay included. */
    private static int drawn(View view, int x, int y) {
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(bitmap));
        return bitmap.getPixel(x, y);
    }

    /**
     * #642: Facebook draws the shade that darkens a reel's bottom in the same host as its name and
     * buttons, so the lift took the shade up with them. Its darkest edge sat across the reel above
     * the tab bar and the video under it, down through the bar, showed undimmed. The strip the lift
     * uncovers takes the colour of the shade's bottom edge, rides with the reel, and goes when the
     * details go back.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void theShadeRunsOnDownUnderTheLiftedDetails() {
        int shade = 0xCC000000;
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        reels.shown.details.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {Color.TRANSPARENT, shade}));
        View branch = (View) reels.shown.details.getParent();

        screen.bars.update();
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
        int strip = drawn(branch, 10, 1600 - 80);
        assertEquals("the strip under the details is as dark as the shade's edge", 0xCC, Color.alpha(strip), 8);
        assertEquals(0, Color.red(strip));
        assertEquals("and runs to where the shade ended before", 0xCC, Color.alpha(drawn(branch, 10, 1599)), 8);
        assertEquals("above it, the shade as it was", Color.alpha(drawn(branch, 10, 1439)), Color.alpha(strip), 8);
        View nextBranch = (View) reels.next.details.getParent();
        assertEquals("details with nothing drawn at the bottom get no strip", 0, Color.alpha(drawn(nextBranch, 10, 1600 - 80)));

        reels.shown.scroll(-700);
        reels.next.scroll(-700);
        screen.bars.update();
        assertEquals("through a swipe it rides with the reel", 0xCC, Color.alpha(drawn(branch, 10, 1600 - 80)), 8);
        reels.shown.scroll(700);
        reels.next.scroll(700);

        reels.shown.details.setAlpha(0.5f);
        screen.bars.update();
        assertEquals("it fades with the details, as they do while a reel is seeked", 0x66, Color.alpha(drawn(branch, 10, 1600 - 80)), 8);
        reels.shown.details.setAlpha(1f);

        reels.shown.details.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {Color.TRANSPARENT, 0x80000000}));
        screen.bars.update();
        assertEquals("the colour read is kept a while", 0xCC, Color.alpha(drawn(branch, 10, 1600 - 80)), 8);
        ShadowSystemClock.advanceBy(Duration.ofMillis(ReelDetailsLift.REREAD_MS));
        screen.bars.update();
        assertEquals("then read again, so a shade that fades in or changes is followed", 0x80, Color.alpha(drawn(branch, 10, 1600 - 80)), 8);

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals(0f, reels.shown.details.getTranslationY(), 0f);
        assertTrue("no strip left with the switch off", screen.bars.details.fills.isEmpty());
        assertEquals("Facebook's own shade alone, not doubled", 0x80, Color.alpha(drawn(branch, 10, 1599)), 8);
    }

    /**
     * #642: Litho mounts a reel's shade a moment after the rest of its details, and a playing reel
     * is a surface that never redraws the page around it, so once a swipe settles no frame comes to
     * read the details again. Details read clear at first, whose shade turns up in the next frame
     * and then nothing redraws, still get their strip.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aShadeMountedAfterTheFirstReadStillRunsOnDown() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        View branch = (View) reels.shown.details.getParent();
        // As in the app, the bars run in each frame the page draws, and only then.
        int[] frames = {0};
        ViewTreeObserver.OnPreDrawListener counted = () -> {
            frames[0]++;
            return true;
        };
        ViewTreeObserver everyFrame = screen.window.getViewTreeObserver();
        everyFrame.addOnPreDrawListener(screen.bars);
        everyFrame.addOnPreDrawListener(counted);
        try {
            screen.bars.update();
            assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
            assertEquals("nothing drawn at the details' bottom yet", 0, Color.alpha(drawn(branch, 10, 1600 - 80)));

            reels.shown.details.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM, new int[] {Color.TRANSPARENT, 0xCC000000}));
            idle(ReelDetailsLift.REREAD_MS - 100);
            assertEquals("the frame the shade turns up in is too soon to read the details again", 0,
                    Color.alpha(drawn(branch, 10, 1600 - 80)));

            idle(ReelDetailsLift.REREAD_MS * 2);
            assertEquals("the shade that came late is carried down under the details", 0xCC,
                    Color.alpha(drawn(branch, 10, 1600 - 80)), 8);
            assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);

            idle(ReelDetailsLift.SETTLE_MS);
            frames[0] = 0;
            idle(ReelDetailsLift.SETTLE_MS);
            assertEquals("once the reels have settled, nothing asks the page for frames", 0, frames[0]);
        } finally {
            everyFrame.removeOnPreDrawListener(counted);
            everyFrame.removeOnPreDrawListener(screen.bars);
        }
    }

    /**
     * #642 (hautv404 2026-12-07, a Xiaomi 13 with See-through bars, details lifted 265 px): there
     * Facebook's shade ends a little above the bottom of the details it's drawn in, so their bottom
     * row read clear and no strip came, and the band showed by the three dots. The strip starts where
     * the shade ends, the rows still inside the details painted under them, so what they draw there
     * stays as bright as before, and it reaches no lower than Facebook's shade did.
     */
    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aShadeEndingAboveTheDetailsBottomStillRunsOnDown() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        FrameLayout details = reels.shown.details;
        // The name's text starts in from the left, as Facebook's does after the page's picture.
        details.getChildAt(0).setPadding(40, 0, 0, 0);
        View shade = new View(screen.activity);
        shade.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {Color.TRANSPARENT, 0xCC000000}));
        FrameLayout.LayoutParams shadeAt = new FrameLayout.LayoutParams(MATCH, 600, Gravity.BOTTOM);
        shadeAt.bottomMargin = 72;
        details.addView(shade, 0, shadeAt);
        // Something the details draw in the rows under the shade's end, like the three dots.
        View dots = new View(screen.activity);
        dots.setBackgroundColor(Color.WHITE);
        FrameLayout.LayoutParams dotsAt = new FrameLayout.LayoutParams(48, 48, Gravity.BOTTOM | Gravity.START);
        dotsAt.leftMargin = 500;
        dotsAt.bottomMargin = 48;
        details.addView(dots, dotsAt);
        screen.layOut();
        View branch = (View) details.getParent();

        screen.bars.update();
        assertEquals(-160f, details.getTranslationY(), 0f);
        // The shade now ends at 1528 - 160 = 1368, and Facebook had it end at 1528.
        assertEquals("the shade's own end, lifted", 0xCC, Color.alpha(drawn(branch, 10, 1366)), 8);
        assertEquals("the rows under it still inside the details take its colour", 0xCC, Color.alpha(drawn(branch, 10, 1400)), 8);
        assertEquals("and so do the rows below the details", 0xCC, Color.alpha(drawn(branch, 10, 1500)), 8);
        assertEquals("down to where Facebook's shade ended", 0xCC, Color.alpha(drawn(branch, 10, 1527)), 8);
        assertEquals("and no lower", 0, Color.alpha(drawn(branch, 10, 1560)));
        assertEquals("what the details draw there isn't dimmed", Color.WHITE, drawn(branch, 520, 1385));

        Settings.TRANSLUCENT_BARS.save(false);
        screen.bars.update();
        assertEquals(0f, details.getTranslationY(), 0f);
        assertTrue("no strip left with the switch off", screen.bars.details.fills.isEmpty());
        assertEquals("Facebook's shade alone where it was", 0, Color.alpha(drawn(branch, 10, 1560)));
        assertEquals("Facebook's shade alone where it was", 0xCC, Color.alpha(drawn(branch, 10, 1526)), 8);
        assertEquals("nothing left under the details", Color.WHITE, drawn(branch, 520, 1545));
    }

    /** Runs the main thread for [millis], frames included. */
    private static void idle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aListOutOfSightGivesTheDetailsBack() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        screen.bars.update();
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);

        reels.list.setVisibility(View.GONE);
        screen.bars.update();
        assertEquals("another tab shown", 0f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    public void onlyAPartWithASmallButtonAndNoVideoIsLifted() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        ViewGroup branch = ReelDetailsLift.branchOf(reels.shown.row);
        assertNotNull(branch);
        assertTrue("name, caption and buttons", ReelDetailsLift.lifts(reels.shown.details, branch));
        assertFalse("taps the size of the reel", ReelDetailsLift.lifts(reels.shown.taps, branch));
        assertFalse("the video, though it has a small button too", ReelDetailsLift.lifts(reels.shown.video, branch));
        reels.shown.details.setVisibility(View.GONE);
        assertFalse("details Facebook hides, as Clean mode does", ReelDetailsLift.lifts(reels.shown.details, branch));
    }

    /**
     * An ad's footer the way the S22 showed GEICO's under the kept bar: its caption, the Ad chip and
     * the call to action run down to the reel's bottom, where a reel with a bar leaves the
     * scrubber's room, so the time and the bar drew over them.
     */
    private static final class AdFooter {
        final TextView caption;
        final TextView chip;
        final Button action;

        AdFooter(Reel reel) {
            caption = new TextView(reel.details.getContext());
            caption.setText("Get a quote in minutes");
            reel.details.addView(caption, bottomStart(500, 50, 130));
            chip = new TextView(reel.details.getContext());
            chip.setText("Ad");
            chip.setClickable(true);
            reel.details.addView(chip, bottomStart(60, 40, 80));
            action = new Button(reel.details.getContext());
            action.setText("Learn more");
            reel.details.addView(action, bottomStart(600, 64, 0));
        }

        private static FrameLayout.LayoutParams bottomStart(int width, int height, int above) {
            FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(width, height, Gravity.BOTTOM | Gravity.START);
            at.bottomMargin = above;
            return at;
        }
    }

    /** A Litho host that lists the text it draws, as 588's ComponentHost does. */
    public static final class TextHost extends FrameLayout {
        final List<Object> text = new ArrayList<>();

        public TextHost(android.content.Context context) {
            super(context);
        }

        public List<Object> getTextContent() {
            return text;
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void anAdsFooterRisesClearOfTheKeptBarsTime() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        AdFooter ad = new AdFooter(reels.shown);
        screen.layOut();
        int footerEnd = bottomOnScreen(ad.action);
        assertEquals("the ad's footer runs to the reel's bottom", bottomOnScreen(reels.shown.row), footerEnd);
        // The S22's scrubber: the time from 918 and the bar to 1080 of its host, 162 tall in all, with
        // the reel's bottom 137 under the time's top.
        int timeTop = footerEnd - 137;
        int gap = Math.round(ReelDetailsLift.ROOM_GAP_DP * screen.activity.getResources().getDisplayMetrics().density);
        ReelDetailsLift room = ReelDetailsLift.footerRoom();

        room.room(reels.shown.row, timeTop, 162);
        assertEquals("the call to action ends a gap above the time", timeTop - gap, bottomOnScreen(ad.action));
        assertTrue("the Ad chip clears the time", bottomOnScreen(ad.chip) <= timeTop);
        assertTrue("the caption clears the time", bottomOnScreen(ad.caption) <= timeTop);
        assertEquals("the buttons down the side come up with it", timeTop - gap, bottomOnScreen(reels.shown.like));
        assertEquals("the video stays the whole reel", 0f, reels.shown.video.getTranslationY(), 0f);
        assertEquals("the taps stay the whole reel", 0f, reels.shown.taps.getTranslationY(), 0f);
        assertEquals("a reel the scrubber isn't on stays", 0f, reels.next.details.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(ReelDetailsLift.ROOMED + " 1"));

        room.room(reels.shown.row, timeTop, 162);
        assertEquals("one frame's lift, not two", timeTop - gap, bottomOnScreen(ad.action));

        reels.shown.scroll(-700);
        reels.next.scroll(-700);
        room.room(null, timeTop, 162);
        assertEquals("handed to a reel with a bar, the ad keeps its lift while it shows",
                -(137f + gap), reels.shown.details.getTranslationY(), 0f);

        reels.shown.scroll(-900);
        reels.next.scroll(-900);
        room.room(null, timeTop, 162);
        assertEquals("and gets it back once it's gone", 0f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void aFooterClearOfTheTimeStaysAndNoLiftPassesTheBarsHeight() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        new AdFooter(reels.shown);
        screen.layOut();
        int end = bottomOnScreen(reels.shown.row);
        int gap = Math.round(ReelDetailsLift.ROOM_GAP_DP * screen.activity.getResources().getDisplayMetrics().density);
        ReelDetailsLift room = ReelDetailsLift.footerRoom();

        room.room(reels.shown.row, end + gap, 162);
        assertEquals("room enough already", 0f, reels.shown.details.getTranslationY(), 0f);

        room.room(reels.shown.row, end - 600, 162);
        assertEquals("no more than the time and the bar", -(162f + gap), reels.shown.details.getTranslationY(), 0f);

        room.giveBack();
        assertEquals(0f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    @Config(qualifiers = "w720dp-h1800dp")
    public void theFootersLiftGoesOnTopOfTheLiftAboveTheTabBar() {
        Settings.TRANSLUCENT_BARS.save(true);
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        Reels reels = new Reels(screen, 1600);
        screen.bars.update();
        assertEquals(-160f, reels.shown.details.getTranslationY(), 0f);
        int end = bottomOnScreen(reels.shown.like);
        int gap = Math.round(ReelDetailsLift.ROOM_GAP_DP * screen.activity.getResources().getDisplayMetrics().density);
        ReelDetailsLift room = ReelDetailsLift.footerRoom();

        room.room(reels.shown.row, end - 100, 162);
        screen.bars.update();
        room.room(reels.shown.row, end - 100, 162);
        assertEquals(-160f - 100 - gap, reels.shown.details.getTranslationY(), 0f);

        room.giveBack();
        assertEquals("the lift above the tab bar stays", -160f, reels.shown.details.getTranslationY(), 0f);
    }

    @Test
    public void aLithoHostThatListsTextDrawsText() {
        TranslucentBarsForTests screen = new TranslucentBarsForTests();
        TextHost host = new TextHost(screen.activity);
        assertFalse("nothing listed", ReelDetailsLift.drawsText(host));
        host.text.add("Sponsored");
        assertTrue(ReelDetailsLift.drawsText(host));
        TextView empty = new TextView(screen.activity);
        assertFalse(ReelDetailsLift.drawsText(empty));
        empty.setText("Ad");
        assertTrue(ReelDetailsLift.drawsText(empty));
        assertFalse("a plain host", ReelDetailsLift.drawsText(new FrameLayout(screen.activity)));
    }
}
