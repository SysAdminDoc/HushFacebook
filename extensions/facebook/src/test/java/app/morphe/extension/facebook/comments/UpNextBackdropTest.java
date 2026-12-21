/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import com.facebook.feed.tab.FeedTab;
import com.facebook.katana.activity.FbMainTabActivity;
import com.facebook.katana.immersiveactivity.ImmersiveActivity;
import com.facebook.video.videohome.tab.WatchTab;

import java.time.Duration;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import app.morphe.extension.facebook.navigation.ReelsTabForTests;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * #585: with Hide the video comment box on and Up next showing, the Shorts viewer's list takes the
 * band off every reel's row once the UP NEXT pill has shown. Facebook draws its comment bar over the
 * next row there, so with the bar dropped a reel without the pill showed the next reel in the band,
 * and the pill's reel a strip of it above the pill. The band is black under a reel at rest, the pill
 * still shows over it, and a reel mid-swipe, Hide Up next or a viewer that kept its bar leave the
 * rows as they are.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class UpNextBackdropTest {
    /** The band Facebook reads, in dp; the test screen is mdpi, so in px too. */
    private static final int BAND = 60;
    private static final int WIDTH = 300;
    private static final int LIST = 400;
    private static final int ROW = LIST - BAND;
    private static final int PILL = 40;

    private static final int THIS_REEL = Color.RED;
    private static final int NEXT_REEL = Color.GREEN;
    private static final int PILL_COLOUR = Color.BLUE;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Object viewer = new Object();
    private Activity screen;
    private FrameLayout holder;
    private RecyclerView list;
    private View thisReel;
    private View nextReel;
    private View pill;

    @Before
    public void start() {
        HookStatus.clear();
        CommentSheetOptions.UpNextBackdrop.forgetForTests();
        CommentSheetOptions.pickingShortsBar();
        viewerOn(Robolectric.buildActivity(ImmersiveActivity.class).setup().get());
    }

    private void viewerOn(Activity activity) {
        screen = activity;
        holder = new FrameLayout(screen);
        list = new RecyclerView(screen, true);
        // AndroidX's list draws itself for its overscroll glow; a plain layout would skip its overlay
        // when drawn without a GPU, as here.
        list.setWillNotDraw(false);
        thisReel = reel(THIS_REEL, 0);
        nextReel = reel(NEXT_REEL, ROW);
        holder.addView(list, new FrameLayout.LayoutParams(WIDTH, LIST, Gravity.TOP));
        pill = new View(screen);
        pill.setBackgroundColor(PILL_COLOUR);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(WIDTH, PILL, Gravity.TOP);
        at.topMargin = LIST - PILL;
        holder.addView(pill, at);
        screen.setContentView(holder, new FrameLayout.LayoutParams(WIDTH, LIST));
        CommentSheetOptions.shown(screen);
        idle();
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.HIDE_UP_NEXT.save(false);
        CommentSheetOptions.upNextPillHookForTests = true;
        CommentSheetOptions.UpNextSeen.AT.save(System.currentTimeMillis());
    }

    @After
    public void restore() {
        Settings.HIDE_UP_NEXT.resetToDefault();
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.resetToDefault();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.UpNextBackdrop.forgetForTests();
        CommentSheetOptions.UpNextSeen.AT.resetToDefault();
        CommentSheetOptions.upNextPillHookForTests = null;
        HookStatus.clear();
    }

    private View reel(int colour, int top) {
        View reel = new View(screen);
        reel.setBackgroundColor(colour);
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(WIDTH, ROW, Gravity.TOP);
        at.topMargin = top;
        list.addView(reel, at);
        return reel;
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
    }

    /** A root render that drops the comment bar, then the list sizing its videos. */
    private int sized() {
        CommentSheetOptions.pickingShortsBar();
        assertTrue("the Shorts viewer dropped its bar", CommentSheetOptions.dropsShortsCommentBar());
        CommentSheetOptions.keptShortsBar(null, viewer, null);
        int band = CommentSheetOptions.shortsVideoBand(BAND, viewer);
        idle();
        return band;
    }

    /** The holder drawn as the screen shows it: the list, its overlay, then the pill. */
    private Bitmap drawn() {
        holder.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(LIST, View.MeasureSpec.EXACTLY));
        holder.layout(0, 0, WIDTH, LIST);
        Bitmap shot = Bitmap.createBitmap(WIDTH, LIST, Bitmap.Config.ARGB_8888);
        holder.draw(new Canvas(shot));
        return shot;
    }

    private static String colour(int pixel) {
        return String.format("#%08X", pixel);
    }

    private static void assertColour(String what, int expected, int pixel) {
        assertEquals(what + " was " + colour(pixel), colour(expected), colour(pixel));
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.COMMENT_SHEET_OPTIONS + ":")) return line;
        }
        return null;
    }

    @Test
    public void aReelWithoutThePillShowsNoNextReelInTheBand() {
        pill.setVisibility(View.GONE);
        assertEquals("the band stays for Up next", BAND, sized());
        Bitmap shot = drawn();
        assertColour("the reel itself", THIS_REEL, shot.getPixel(WIDTH / 2, ROW / 2));
        assertColour("the top of the band", Color.BLACK, shot.getPixel(5, ROW + 2));
        assertColour("the band where the pill would be", Color.BLACK, shot.getPixel(WIDTH / 2, LIST - PILL / 2));
        assertColour("the bottom of the band", Color.BLACK, shot.getPixel(WIDTH - 5, LIST - 1));
        String line = statusLine();
        assertTrue(line, line != null && line.contains(CommentSheetOptions.UP_NEXT_BACKDROP + " 1"));
    }

    @Test
    public void thePillStillShowsOverTheBand() {
        assertEquals(BAND, sized());
        Bitmap shot = drawn();
        assertColour("the pill", PILL_COLOUR, shot.getPixel(WIDTH / 2, LIST - PILL / 2));
        assertColour("the strip above the pill", Color.BLACK, shot.getPixel(5, ROW + 2));
        assertColour("the reel itself", THIS_REEL, shot.getPixel(WIDTH / 2, ROW - 2));
    }

    @Test
    public void theKeptTimeBandGetsTheBlackToo() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        pill.setVisibility(View.GONE);
        assertEquals(CommentSheetOptions.upNextTimeBand(BAND), sized());
        assertColour("the band", Color.BLACK, drawn().getPixel(5, ROW + 2));
    }

    @Test
    public void aKeptSeekBarCoversTheNextReelEvenWhenUpNextIsHidden() {
        Settings.HIDE_UP_NEXT.save(true);
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        pill.setVisibility(View.GONE);
        // S22, 590: the list stops 15 dp above the window bottom, but its row
        // ends 40 dp above it. The next reel starts inside that remaining strip.
        int kept = sized();
        assertEquals(40, kept);
        int end = LIST + 15 - kept;
        FrameLayout.LayoutParams first = new FrameLayout.LayoutParams(WIDTH, end - 1, Gravity.TOP);
        first.topMargin = 1;
        thisReel.setLayoutParams(first);
        FrameLayout.LayoutParams second = new FrameLayout.LayoutParams(WIDTH, end - 1, Gravity.TOP);
        second.topMargin = end;
        nextReel.setLayoutParams(second);
        Bitmap shot = drawn();
        assertColour("the video's bottom edge", THIS_REEL, shot.getPixel(5, end - 1));
        assertColour("the gap under the kept seek bar", Color.BLACK, shot.getPixel(5, end));
        assertColour("the gap at the bottom", Color.BLACK, shot.getPixel(5, LIST - 1));

        thisReel.setTranslationY(-100);
        nextReel.setTranslationY(-100);
        assertColour("the next video sliding into view", NEXT_REEL, drawn().getPixel(5, end - 50));
        thisReel.setTranslationY(0);
        nextReel.setTranslationY(0);
        Settings.KEEP_PROGRESS_BAR.save(false);
        assertColour("the band no longer kept", NEXT_REEL, drawn().getPixel(5, end));
    }

    @Test
    public void aReelMidSwipeLetsTheNextOneSlideIn() {
        pill.setVisibility(View.GONE);
        assertEquals(BAND, sized());
        thisReel.setTranslationY(-100);
        nextReel.setTranslationY(-100);
        assertColour("the next reel sliding in", NEXT_REEL, drawn().getPixel(5, ROW - 100 + 20));
    }

    @Test
    public void hideUpNextLeavesTheRowsAsTheyAre() {
        Settings.HIDE_UP_NEXT.save(true);
        pill.setVisibility(View.GONE);
        assertEquals("the video takes the band", 0, sized());
        assertColour("nothing painted", NEXT_REEL, drawn().getPixel(5, ROW + 2));
    }

    @Test
    public void aOnePixelHeaderDoesNotStandInForTheCurrentReel() {
        // In the main activity the list starts with a 1 px LithoView, then the first video.
        list.addView(new View(screen), 0, new FrameLayout.LayoutParams(WIDTH, 1, Gravity.TOP));
        thisReel.setTranslationY(1);
        nextReel.setTranslationY(1);
        pill.setVisibility(View.GONE);
        assertEquals(BAND, sized());
        Bitmap shot = drawn();
        assertColour("last pixel of the video", THIS_REEL, shot.getPixel(4, ROW));
        assertColour("first pixel of the gap", Color.BLACK, shot.getPixel(4, ROW + 1));
        thisReel.setTranslationY(-8);
        nextReel.setTranslationY(-8);
        assertColour("leave a swipe alone", NEXT_REEL, drawn().getPixel(4, ROW + 2));
    }

    @Test
    public void aReelOverHomeCoversOnlyItsOwnBandEvenWithTheFeedBehindIt() {
        FbMainTabActivity main = Robolectric.buildActivity(FbMainTabActivity.class).setup().get();
        main.currentTab = new FeedTab();
        viewerOn(main);
        int id = 0x7f0a22a1;
        ReelsTabForTests.identifyList(id, null);
        list.setId(id);
        // The Home list is just as tall and is earlier in the view tree.
        RecyclerView feed = new RecyclerView(main, true);
        feed.setId(android.R.id.list);
        holder.addView(feed, 0, new FrameLayout.LayoutParams(WIDTH, LIST));
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        try {
            assertEquals(BAND, CommentSheetOptions.shortsVideoBand(BAND, viewer));
            CommentSheetOptions.pickingShortsBar();
            assertTrue(CommentSheetOptions.dropsShortsCommentBar());
            CommentSheetOptions.keptShortsBar(null, viewer, null);
            assertEquals(BAND, CommentSheetOptions.shortsSeekBarBand(BAND));
            idle();
            Bitmap shot = drawn();
            assertColour("Up next", PILL_COLOUR, shot.getPixel(4, LIST - 1));
            assertColour("current reel", THIS_REEL, shot.getPixel(4, ROW - 1));
            assertColour("no sliver behind Up next", Color.BLACK, shot.getPixel(4, ROW + 1));
            pill.setVisibility(View.GONE);
            assertColour("after Up next", Color.BLACK, drawn().getPixel(4, LIST - 1));
            thisReel.setTranslationY(-12);
            nextReel.setTranslationY(-12);
            assertColour("let the next reel slide in", NEXT_REEL, drawn().getPixel(4, ROW + 2));
            thisReel.setTranslationY(0);
            nextReel.setTranslationY(0);
            main.currentTab = new WatchTab();
            assertColour("no extra strip on the Reels tab", NEXT_REEL, drawn().getPixel(4, ROW + 1));
            main.currentTab = new FeedTab();
            Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(false);
            assertColour("Facebook owns the comment box", NEXT_REEL, drawn().getPixel(4, ROW + 1));
        } finally {
            ReelsTabForTests.identifyList(0, null);
            CommentSheetOptions.shown(null);
        }
    }

    @Test
    public void aViewerThatKeptItsBarLeavesTheRowsAsTheyAre() {
        pill.setVisibility(View.GONE);
        CommentSheetOptions.pickingShortsBar();
        CommentSheetOptions.keptShortsBar(new Object(), viewer, null);
        assertEquals(BAND, CommentSheetOptions.shortsVideoBand(BAND, viewer));
        idle();
        assertColour("the bar's band is Facebook's", NEXT_REEL, drawn().getPixel(5, ROW + 2));
    }

    @Test
    public void theSwitchOffLeavesTheRowsAsTheyAre() {
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(false);
        pill.setVisibility(View.GONE);
        assertEquals(BAND, CommentSheetOptions.shortsVideoBand(BAND, viewer));
        idle();
        assertColour("nothing painted", NEXT_REEL, drawn().getPixel(5, ROW + 2));
    }
}
