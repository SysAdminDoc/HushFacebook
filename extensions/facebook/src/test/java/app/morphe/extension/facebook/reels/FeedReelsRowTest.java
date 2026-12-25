/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static android.os.Looper.getMainLooper;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EdgeEffect;
import android.widget.FrameLayout;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.misc.AppLockForTests;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Play the feed's Reels row in order (#599): a reel opened from a tile in a Reels row in the feed,
 * once it ends or is swiped up, closes and the next tile in that row is tapped, scrolled into view
 * sideways first when it's past the row's edge, and a swipe down taps the one before. The last tile
 * ends the chain on the feed. A reel posted in the feed on its own, the switch off, and Saved's own
 * switch each leave Facebook's viewer alone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w360dp-h800dp")
public class FeedReelsRowTest {
    private static final String FEED = "newsfeed::fb_shorts_viewer";
    private static final String SAVED = "saved::fb_shorts_viewer";
    private static final int TILE_W = 150;
    private static final int TILE_H = 200;
    private static final int POST_H = 150;
    private static final int FEED_H = 600;
    private static final List<Integer> TAP = List.of(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP);
    private static final long SLIDE_STEP_MS = 40;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final SavedChain.Screens screens = new SavedChain.Screens();
    private ActivityController<FeedPage> feedController;
    private FeedPage feed;
    private final List<ActivityController<SavedChainTest.ReelsViewer>> viewers = new ArrayList<>();

    /** The feed: a post, a Reels row of tiles going sideways, then more posts, its touches read first as the patch does. */
    public static final class FeedPage extends Activity {
        FeedRecyclerView list;
        RowRecyclerView row;
        View post;

        @Override
        protected void onCreate(Bundle state) {
            super.onCreate(state);
            requestWindowFeature(Window.FEATURE_NO_TITLE);
            FrameLayout root = new FrameLayout(this);
            list = new FeedRecyclerView(this);
            post = new FrameLayout(this);
            post.setContentDescription("a reel posted on its own");
            list.addView(post, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, POST_H));
            FrameLayout holder = new FrameLayout(this);
            row = new RowRecyclerView(this, getIntent().getIntExtra("tiles", 6), getIntent().getIntExtra("gap", 0),
                    getIntent().getIntExtra("endCard", 0));
            holder.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TILE_H));
            list.addView(holder, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, TILE_H));
            for (int i = 0; i < 4; i++) {
                FrameLayout more = new FrameLayout(this);
                more.setContentDescription("post " + i);
                list.addView(more, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, POST_H));
            }
            root.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FEED_H));
            if (getIntent().getBooleanExtra("covered", false)) {
                // 588 lays an empty frame over most of Home, above the feed, that takes no touches (#599).
                root.addView(new FrameLayout(this), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FEED_H));
            }
            setContentView(root);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (SavedChain.touched(this, event)) return true;
            return super.dispatchTouchEvent(event);
        }
    }

    /** The feed's posts, one under the other, scrolling up and down by moving them as a RecyclerView does. */
    static final class FeedRecyclerView extends ViewGroup {
        int offset;

        FeedRecyclerView(Context context) {
            super(context);
        }

        int contentHeight() {
            int height = 0;
            for (int i = 0; i < getChildCount(); i++) height += getChildAt(i).getLayoutParams().height;
            return height;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int width = getDefaultSize(0, widthSpec);
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(child.getLayoutParams().height, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(width, getDefaultSize(0, heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int top = -offset;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                int height = child.getLayoutParams().height;
                child.layout(0, top, r - l, top + height);
                top += height;
            }
        }

        @Override
        public boolean canScrollVertically(int direction) {
            return direction > 0 ? offset + getHeight() < contentHeight() : offset > 0;
        }

        @Override
        public void scrollBy(int x, int y) {
            int dy = Math.max(-offset, Math.min(y, contentHeight() - getHeight() - offset));
            offset += dy;
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).offsetTopAndBottom(-dy);
        }
    }

    /**
     * A Reels row: tiles side by side that scroll left and right by moving them, keeping every touch they get.
     * With a [gap], every tile after the first starts with that much space, so the first is narrower, the
     * way 588 lays its feed's Reels row out (683 pixels, then 706 for each tile after it, #599).
     * With an [endCard] width, the row ends in a card that wide after its tiles, as tall as them, whose
     * button inside says "See more reels", the way 588 ends it (478 pixels on the S22, #599).
     */
    static final class RowRecyclerView extends ViewGroup {
        final List<List<Integer>> touches = new ArrayList<>();
        /** Every tile and the end card in row order, laid out or not. */
        final List<View> all = new ArrayList<>();
        final int tiles;
        final int gap;
        final int endCard;
        int offset;
        /**
         * Lays out only the children that show from the next scroll on, the way a RecyclerView fills: one
         * past the row's edge comes in as a scroll reaches it, and one scrolled off goes (#599).
         */
        boolean recycles;
        /**
         * With [stretches], a slide that meets the row's end with distance left stops there and its edge
         * stretches, as a RecyclerView on Android 12 and later draws it, and a press while it still
         * stretches only catches the stretch: no tile gets it (591's onInterceptTouchEvent, #599).
         */
        boolean stretches;
        final EdgeEffect endEdge = new EdgeEffect(getContext());
        int stretched;

        RowRecyclerView(Context context, int tiles, int gap, int endCard) {
            super(context);
            this.tiles = tiles;
            this.gap = gap;
            this.endCard = endCard;
            for (int i = 0; i < tiles; i++) {
                FrameLayout tile = new FrameLayout(context);
                FrameLayout.LayoutParams shown = new FrameLayout.LayoutParams(TILE_W - gap, TILE_H);
                shown.leftMargin = i == 0 ? 0 : gap;
                tile.addView(new View(context), shown);
                tile.setContentDescription("View reel by author " + i);
                addTile(tile);
            }
            if (endCard > 0) {
                FrameLayout end = new FrameLayout(context);
                View button = new View(context);
                button.setContentDescription(SavedChain.ROW_END_LABEL);
                end.addView(button, new FrameLayout.LayoutParams(endCard / 2, TILE_H, Gravity.CENTER_HORIZONTAL));
                addTile(end);
            }
        }

        private void addTile(View tile) {
            List<Integer> got = new ArrayList<>();
            touches.add(got);
            tile.setOnTouchListener((view, event) -> got.add(event.getActionMasked()));
            all.add(tile);
            addView(tile);
        }

        int widthOf(int index) {
            if (index >= tiles) return endCard;
            return index == 0 ? TILE_W - gap : TILE_W;
        }

        int leftOf(int index) {
            return index == 0 ? 0 : index * TILE_W - gap;
        }

        int contentWidth() {
            return tiles * TILE_W - gap + endCard;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(widthOf(all.indexOf(getChildAt(i))), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(TILE_H, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(getDefaultSize(0, widthSpec), getDefaultSize(0, heightSpec));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                int index = all.indexOf(getChildAt(i));
                int left = leftOf(index) - offset;
                getChildAt(i).layout(left, 0, left + widthOf(index), TILE_H);
            }
        }

        /** With [recycles], lays out the children that show and lets go of the rest. */
        private void fill() {
            for (int i = 0; i < all.size(); i++) {
                View child = all.get(i);
                int left = leftOf(i) - offset;
                boolean shows = left < getWidth() && left + widthOf(i) > 0;
                if (shows && child.getParent() != this) {
                    addView(child);
                    child.measure(MeasureSpec.makeMeasureSpec(widthOf(i), MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(TILE_H, MeasureSpec.EXACTLY));
                    child.layout(left, 0, left + widthOf(i), TILE_H);
                } else if (!shows && child.getParent() == this) {
                    removeView(child);
                }
            }
        }

        @Override
        public boolean canScrollHorizontally(int direction) {
            return direction > 0 ? offset + getWidth() < contentWidth() : offset > 0;
        }

        @Override
        public void scrollBy(int x, int y) {
            int dx = Math.max(-offset, Math.min(x, contentWidth() - getWidth() - offset));
            offset += dx;
            for (int i = 0; i < getChildCount(); i++) getChildAt(i).offsetLeftAndRight(-dx);
            if (recycles) fill();
        }

        private int slideBy;
        private int slideSteps;
        private final Runnable slideStep = () -> {
            if (slideSteps <= 0) return;
            int before = offset;
            scrollBy(slideBy, 0);
            if (stretches && offset - before != slideBy) {
                // The slide met the row's end with speed left, and Android draws the edge stretching.
                slideSteps = 0;
                stretched++;
                endEdge.onAbsorb(4000);
                return;
            }
            if (--slideSteps > 0) postDelayed(this.slideStep, SLIDE_STEP_MS);
        };

        /** The row sliding along by itself, [steps] moves of [by] pixels, as 588's does when its viewer closes (#599). */
        void slide(int by, int steps) {
            slideBy = by;
            slideSteps = steps;
            postDelayed(slideStep, SLIDE_STEP_MS);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            // A press on a row still sliding only stops it, as on a RecyclerView: no tile gets it.
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && slideSteps > 0) {
                slideSteps = 0;
                removeCallbacks(slideStep);
                return true;
            }
            // A press on an edge still stretching catches the stretch, and no tile gets it.
            return event.getActionMasked() == MotionEvent.ACTION_DOWN && !endEdge.isFinished();
        }
    }

    @Before
    public void start() {
        HookStatus.clear();
        SavedChain.resetForTests();
        AppLockForTests.disarm();
        RuntimeEnvironment.getApplication().registerActivityLifecycleCallbacks(screens);
        Settings.FEED_REELS_ROW_IN_ORDER.save(true);
    }

    @After
    public void restore() {
        RuntimeEnvironment.getApplication().unregisterActivityLifecycleCallbacks(screens);
        Settings.FEED_REELS_ROW_IN_ORDER.resetToDefault();
        Settings.SAVED_VIDEOS_IN_ORDER.resetToDefault();
        Settings.SAVED_VIDEOS_STAY_ON_END.resetToDefault();
        Settings.PLAY_REELS_ONCE.resetToDefault();
        SavedChain.resetForTests();
        HookStatus.clear();
    }

    private void openFeed(int tiles) {
        openFeed(tiles, false);
    }

    private void openFeed(int tiles, boolean covered) {
        openFeed(tiles, covered, 0);
    }

    private void openFeed(int tiles, boolean covered, int gap) {
        openFeed(tiles, covered, gap, 0);
    }

    private void openFeed(int tiles, boolean covered, int gap, int endCard) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), FeedPage.class)
                .putExtra("tiles", tiles).putExtra("covered", covered).putExtra("gap", gap)
                .putExtra("endCard", endCard);
        feedController = Robolectric.buildActivity(FeedPage.class, intent).setup();
        feed = feedController.get();
        idle(0);
    }

    private View tile(int index) {
        return feed.row.getChildAt(index);
    }

    private List<Integer> touchesOf(int index) {
        return feed.row.touches.get(index);
    }

    /** A finger pressing and lifting off [view], [inX] pixels in from its left, down through the feed's window. */
    private void press(View view, float inX) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        float x = at[0] + inX;
        float y = at[1] + 10;
        long down = SystemClock.uptimeMillis();
        MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        feed.dispatchTouchEvent(press);
        press.recycle();
        MotionEvent lift = MotionEvent.obtain(down, down + 40, MotionEvent.ACTION_UP, x, y, 0);
        feed.dispatchTouchEvent(lift);
        lift.recycle();
        for (List<Integer> got : feed.row.touches) got.clear();
    }

    private void press(int tile) {
        press(tile(tile), TILE_W / 2f);
    }

    /** Facebook's Reels viewer opening from [origin] over the feed, in front with nothing over it. */
    private SavedChainTest.ReelsViewer openViewer(String origin) {
        feedController.pause();
        SavedChain.viewerOpening(origin);
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), SavedChainTest.ReelsViewer.class);
        ActivityController<SavedChainTest.ReelsViewer> viewer =
                Robolectric.buildActivity(SavedChainTest.ReelsViewer.class, intent).setup();
        viewer.windowFocusChanged(true);
        viewers.add(viewer);
        idle(0);
        return viewer.get();
    }

    /** A reel opened from [origin] with its player bound, past the guard for an early end. */
    private SavedChainTest.ReelsViewer playing(String origin, Object player) {
        SavedChainTest.ReelsViewer viewer = openViewer(origin);
        SavedChain.bound(player);
        idle(SavedChain.OPEN_GUARD_MS + 100);
        return viewer;
    }

    /** The viewer closing and the feed back in front. */
    private void backToFeed() {
        ActivityController<SavedChainTest.ReelsViewer> viewer = viewers.get(viewers.size() - 1);
        viewer.pause();
        feedController.resume();
        viewer.stop().destroy();
    }

    private static void idle(long millis) {
        shadowOf(getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** A finger on [viewer] from [fromY] to [toY] down its middle, in ten moves 16 ms apart. */
    private static void swipe(SavedChainTest.ReelsViewer viewer, float fromY, float toY) {
        float x = 180;
        long down = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, fromY, 0);
        viewer.dispatchTouchEvent(event);
        event.recycle();
        for (int i = 1; i <= 10; i++) {
            event = MotionEvent.obtain(down, down + i * 16, MotionEvent.ACTION_MOVE, x, fromY + (toY - fromY) * i / 10, 0);
            viewer.dispatchTouchEvent(event);
            event.recycle();
        }
        event = MotionEvent.obtain(down, down + 164, MotionEvent.ACTION_UP, x, toY, 0);
        viewer.dispatchTouchEvent(event);
        event.recycle();
    }

    /** A swipe up on [viewer], let slide off. */
    private static void swipeUp(SavedChainTest.ReelsViewer viewer) {
        swipe(viewer, 600, 300);
        idle(SavedChain.SLIDE_MS + 50);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":")) return line;
        }
        return "";
    }

    private void noTileTapped() {
        for (int i = 0; i < feed.row.getChildCount(); i++) {
            assertTrue("tile " + i + " was tapped", touchesOf(i).isEmpty());
        }
    }

    /** Facebook's own viewer never goes on by itself, so a reel from the row stays where it ended (#599, 0.26.0). */
    @Test
    public void aReelFromTheRowThatEndsStays() {
        Settings.PLAY_REELS_ONCE.save(true);
        openFeed(6);
        press(0);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        assertNotNull("a reel opened from the row's first tile started no chain", SavedChain.chainForTests());

        SavedChain.ended(player);
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertFalse("a reel from the row that ended closed its viewer and went on", viewer.isFinishing());
        noTileTapped();
        assertNotNull("the reel's end dropped the chain, so a swipe wouldn't go on", SavedChain.chainForTests());
        assertFalse(statusLine(), statusLine().contains(SavedChain.ROW_NEXT));

        Settings.PLAY_REELS_ONCE.save(false);
        SavedChain.ended(player);
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertFalse("a reel from the row that ended and started over closed its viewer", viewer.isFinishing());
        noTileTapped();
    }

    @Test
    public void aSwipeUpOnAReelFromTheRowOpensTheNextTile() {
        assertFalse("the switch starts on", Settings.FEED_REELS_ROW_IN_ORDER.defaultValue);
        assertFalse("Saved's switch is on too", Settings.SAVED_VIDEOS_IN_ORDER.get());
        openFeed(6);
        press(0);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("a reel opened from the row's first tile started no chain", chain);
        assertTrue("the chain isn't the feed's", chain.feed);
        assertTrue("the tile wasn't taken for a row", chain.card.row);
        assertEquals("the chain's tile", "View reel by author 0", chain.card.label);

        swipeUp(viewer);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("the next tile wasn't tapped", TAP, touchesOf(1));
        touchesOf(1).clear();
        noTileTapped();
        assertEquals("the feed scrolled up or down", 0, feed.list.offset);
        assertTrue(statusLine(), statusLine().contains(SavedChain.ROW_NEXT + " 1"));
        assertFalse(statusLine(), statusLine().contains(SavedChain.NEXT + " "));
    }

    /** On 588 an empty frame lies over Home's feed: the press goes through it, so the tile under it counts (#599). */
    @Test
    public void aTileUnderAnEmptyLayerStillStartsTheChain() {
        openFeed(6, true);
        press(0);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("a tile under an empty layer started no chain", chain);
        assertTrue("the tile wasn't taken for a row", chain.card.row);
        assertEquals("the chain's tile", "View reel by author 0", chain.card.label);

        swipeUp(viewer);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("the next tile wasn't tapped through the layer", TAP, touchesOf(1));
    }

    @Test
    public void aRowWhoseFirstTileIsNarrowerStillPlaysOn() {
        openFeed(6, true, 23);
        press(tile(0), (TILE_W - 23) / 2f);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the row's narrower first tile started no chain", chain);
        assertTrue("the narrower first tile wasn't taken for a row", chain.card.row);
        assertEquals("the chain's tile", "View reel by author 0", chain.card.label);

        swipeUp(viewer);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("the wider tile after the first wasn't tapped", TAP, touchesOf(1));

        SavedChainTest.ReelsViewer next = playing(FEED, new Object());
        swipeUp(next);
        assertTrue("a swipe up on the second reel left the viewer", next.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("the third tile wasn't tapped", TAP, touchesOf(2));
    }

    /** 588 slides the row along by itself as the viewer closes, and a press then only stops it, so the chain waits it out (#599). */
    @Test
    public void theNextTileIsTappedOnceTheRowStopsSliding() {
        openFeed(6);
        press(0);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        assertNotNull("a reel opened from the row started no chain", SavedChain.chainForTests());
        swipeUp(viewer);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        feed.row.slide(8, 15);
        idle(SavedChain.SETTLE_MS + 50);
        assertTrue("the next tile was tapped while the row was still sliding", touchesOf(1).isEmpty());
        idle(15 * SLIDE_STEP_MS + 2 * SavedChain.ROW_STILL_MS + SavedChain.PRESS_MS + 100);
        assertEquals("a press stopped the row's slide", 8 * 15, feed.row.offset);
        assertEquals("the next tile wasn't tapped once the row sat still", TAP, touchesOf(1));
        assertEquals("the feed scrolled up or down", 0, feed.list.offset);
    }

    @Test
    public void theNextTilePastTheRowsEdgeIsScrolledIntoViewSideways() {
        openFeed(6);
        press(1);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + 50);
        assertTrue("the row wasn't scrolled sideways to the next tile", feed.row.offset > 0);
        assertTrue("the next tile was tapped while it was still past the row's edge", touchesOf(2).isEmpty());
        idle(SavedChain.SCROLL_SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("the next tile wasn't tapped once in view", TAP, touchesOf(2));
        int[] at = new int[2];
        tile(2).getLocationInWindow(at);
        assertTrue("the next tile is still off the row: " + at[0], at[0] >= 0 && at[0] + TILE_W <= feed.row.getWidth());
        assertEquals("the feed scrolled up or down instead", 0, feed.list.offset);
    }

    @Test
    public void aSwipeUpOpensTheNextTileAndASwipeDownTheOneBefore() {
        openFeed(6);
        press(0);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipe(viewer, 600, 300);
        idle(SavedChain.SLIDE_MS + 50);
        assertTrue("a swipe up left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("a swipe up didn't tap the next tile", TAP, touchesOf(1));
        touchesOf(1).clear();

        viewer = playing(FEED, new Object());
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the tile the chain tapped started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 1", chain.card.label);
        swipe(viewer, 300, 600);
        idle(SavedChain.SLIDE_MS + 50);
        assertTrue("a swipe down left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.PRESS_MS + 100);
        assertEquals("a swipe down didn't tap the tile before", TAP, touchesOf(0));
        assertTrue(statusLine(), statusLine().contains(SavedChain.ROW_PREVIOUS + " 1"));
    }

    @Test
    public void aSwipeDownOnTheRowsFirstTileStays() {
        openFeed(6);
        press(0);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipe(viewer, 300, 600);
        idle(SavedChain.SLIDE_MS + 50);
        assertFalse("a swipe down on the row's first tile left it", viewer.isFinishing());
    }

    /**
     * Past the row's last reel a swipe up is Facebook's: its viewer goes on to its suggested reels,
     * where closing it left the feed with nothing to open (#599, 2026-12-04). The chain ends there.
     */
    @Test
    public void aSwipeUpOnTheRowsLastReelGoesOnToFacebooksSuggestedReels() {
        openFeed(3);
        feed.row.scrollBy(90, 0);
        press(2);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        assertNotNull("the row's last tile started no chain", SavedChain.chainForTests());
        assertFalse("the row still scrolls on", feed.row.canScrollHorizontally(1));
        swipeUp(viewer);
        assertFalse("a swipe up on the row's last reel closed its viewer", viewer.isFinishing());
        assertFalse("Facebook's pager lost the swipe", viewer.facebook.contains(MotionEvent.ACTION_CANCEL));
        assertEquals("Facebook's pager didn't get the lift", MotionEvent.ACTION_UP,
                (int) viewer.facebook.get(viewer.facebook.size() - 1));

        // Facebook's pager plays a suggested reel.
        SavedChain.bound(new Object());
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + 500);
        assertFalse("the suggested reel's viewer was closed", viewer.isFinishing());
        assertNull("the chain went on past the row's last tile", SavedChain.chainForTests());
        noTileTapped();
        assertEquals("the feed scrolled looking for more", 0, feed.list.offset);
        assertFalse("the feed was left covered", SettleCover.blackedOut(feed.getWindow().getDecorView()));
    }

    /**
     * 588 ends the row with a "See more reels" card as tall as a tile and about two thirds as wide. It's
     * no reel: the chain closed the last reel's viewer and tapped it, which dropped into Facebook's Reels
     * tab with its first reel paused (#599, S22 2026-12-04). A swipe up on the reel before it goes on to
     * Facebook's suggested reels, the way it does on a row with no end card.
     */
    @Test
    public void theRowsEndCardIsNoReelSoTheLastReelGoesOnToFacebooksSuggestedReels() {
        openFeed(3, false, 0, TILE_W * 2 / 3);
        feed.row.scrollBy(TILE_W * 2 / 3 + 90, 0);
        assertFalse("the row still scrolls on", feed.row.canScrollHorizontally(1));
        press(2);
        lastReelGoesOnToFacebook();
    }

    /**
     * An end card as wide as a tile is known by its description, and one laid out partly past the row's
     * edge ends the row even though the row still scrolls on to show the rest of it (#599).
     */
    @Test
    public void aTileWideEndCardPartlyPastTheEdgeEndsTheRowToo() {
        openFeed(3, false, 0, TILE_W);
        feed.row.scrollBy(TILE_W, 0);
        assertTrue("the row doesn't scroll on, nothing to check", feed.row.canScrollHorizontally(1));
        press(2);
        lastReelGoesOnToFacebook();
    }

    /**
     * A RecyclerView lays out only what shows, so with the last reel's tile flush with the row's right
     * edge the end card after it wasn't laid out: the row still scrolled on, the chain took the last
     * reel for one with more after it, and a swipe up there closed the viewer onto the feed (#599 on
     * 0.28.0, the reporter's recording). The press looks past the row's edge, and the row stays put.
     */
    @Test
    public void anEndCardNotLaidOutYetStillEndsTheRow() {
        openFeed(3, false, 0, TILE_W * 2 / 3);
        feed.row.recycles = true;
        int flush = 3 * TILE_W - feed.row.getWidth();
        feed.row.scrollBy(flush, 0);
        View last = feed.row.all.get(2);
        assertEquals("the last reel's tile isn't flush with the row's edge", feed.row.getWidth(), last.getRight());
        assertNotSame("the end card is laid out already", feed.row, feed.row.all.get(3).getParent());
        assertTrue("the row doesn't scroll on, nothing to check", feed.row.canScrollHorizontally(1));
        press(last, TILE_W / 2f);
        assertEquals("the press left the row moved", flush, feed.row.offset);
        assertNotSame("the press left the end card laid out", feed.row, feed.row.all.get(3).getParent());
        lastReelGoesOnToFacebook();
    }

    /** The same row with a reel past the edge in place of the end card: the reel before it still goes on to that one. */
    @Test
    public void aReelNotLaidOutYetPastTheEdgeStillComesNext() {
        openFeed(4);
        feed.row.recycles = true;
        int flush = 3 * TILE_W - feed.row.getWidth();
        feed.row.scrollBy(flush, 0);
        assertNotSame("the fourth tile is laid out already", feed.row, feed.row.all.get(3).getParent());
        press(feed.row.all.get(2), TILE_W / 2f);
        assertEquals("the press left the row moved", flush, feed.row.offset);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("a swipe up on a reel with one after it stayed", viewer.isFinishing());
    }

    /** A swipe up on the reel the row's last tile opened, left to Facebook's viewer, which plays a suggested reel. */
    private void lastReelGoesOnToFacebook() {
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the row's last tile started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 2", chain.card.label);
        swipeUp(viewer);
        assertFalse("a swipe up on the reel before the end card closed its viewer", viewer.isFinishing());
        assertFalse("Facebook's pager lost the swipe", viewer.facebook.contains(MotionEvent.ACTION_CANCEL));
        assertEquals("Facebook's pager didn't get the lift", MotionEvent.ACTION_UP,
                (int) viewer.facebook.get(viewer.facebook.size() - 1));

        SavedChain.bound(new Object());
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + 500);
        assertFalse("the suggested reel's viewer was closed", viewer.isFinishing());
        assertNull("the chain went on past the row's last reel", SavedChain.chainForTests());
        noTileTapped();
        assertFalse(statusLine(), statusLine().contains(SavedChain.ROW_NEXT));
    }

    /** The row's last reel still goes back one on a swipe down, and a swipe taken down but let go up stays. */
    @Test
    public void theRowsLastReelStillGoesBackOne() {
        openFeed(3);
        feed.row.scrollBy(90, 0);
        press(2);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());

        // Down past the touch slop, so the swipe is taken, then up past the share that moves on.
        float x = 180;
        long down = SystemClock.uptimeMillis();
        float[] path = {300, 340, 380, 300, 200, 100, 0};
        for (int i = 0; i < path.length; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_MOVE;
            MotionEvent event = MotionEvent.obtain(down, down + i * 16L, action, x, path[i], 0);
            viewer.dispatchTouchEvent(event);
            event.recycle();
        }
        MotionEvent lift = MotionEvent.obtain(down, down + path.length * 16L, MotionEvent.ACTION_UP, x, 0, 0);
        viewer.dispatchTouchEvent(lift);
        lift.recycle();
        idle(SavedChain.SLIDE_MS + 50);
        assertFalse("a swipe up on the row's last reel, taken going down, closed its viewer", viewer.isFinishing());
        assertNotNull("the chain ended", SavedChain.chainForTests());

        swipe(viewer, 300, 600);
        idle(SavedChain.SLIDE_MS + 50);
        assertTrue("a swipe down on the row's last reel stayed", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("a swipe down didn't tap the tile before", TAP, touchesOf(1));
    }

    /**
     * The reel before the row's last one, opened by the chain's own tap, goes on to the last one on a
     * swipe up, with the end card after it and the row sliding along by itself as the viewer closes
     * (#599, a reporter on 0.27.0: the player closed and the last reel never played).
     */
    @Test
    public void theReelBeforeTheLastGoesOnToTheLastOne() {
        openFeed(4, false, 0, TILE_W * 2 / 3);
        press(1);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("a swipe up on the second reel left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("the tile before the last wasn't tapped", TAP, touchesOf(2));
        touchesOf(2).clear();

        viewer = playing(FEED, new Object());
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the tile the chain tapped started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 2", chain.card.label);
        swipeUp(viewer);
        assertTrue("a swipe up on the reel before the last stayed", viewer.isFinishing());
        backToFeed();
        feed.row.slide(5, 15);
        idle(SavedChain.SETTLE_MS + 15 * SLIDE_STEP_MS + 2 * SavedChain.ROW_STILL_MS
                + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("the row's last tile wasn't tapped", TAP, touchesOf(3));
        assertTrue("the row's end card was tapped", touchesOf(4).isEmpty());
        assertTrue(statusLine(), statusLine().contains(SavedChain.ROW_NEXT + " 2"));

        viewer = playing(FEED, new Object());
        chain = SavedChain.chainForTests();
        assertNotNull("the row's last tile started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 3", chain.card.label);
        assertFalse("the last reel's viewer was closed", viewer.isFinishing());
    }

    /** The row's last reel opened first goes back one on a swipe down, and a swipe up there opens the last one again (#599). */
    @Test
    public void theLastReelOpenedFirstGoesBackOneAndOnAgain() {
        openFeed(4, false, 0, TILE_W * 2 / 3);
        feed.row.scrollBy(TILE_W * 4, 0);
        assertFalse("the row still scrolls on", feed.row.canScrollHorizontally(1));
        press(3);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the row's last tile started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 3", chain.card.label);
        swipe(viewer, 300, 600);
        idle(SavedChain.SLIDE_MS + 50);
        assertTrue("a swipe down on the row's last reel stayed", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("a swipe down didn't tap the tile before the last", TAP, touchesOf(2));
        touchesOf(2).clear();

        viewer = playing(FEED, new Object());
        chain = SavedChain.chainForTests();
        assertNotNull("the tile the chain tapped started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 2", chain.card.label);
        swipeUp(viewer);
        assertTrue("a swipe up on the reel before the last stayed", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("a swipe up didn't open the row's last tile again", TAP, touchesOf(3));
        assertTrue("the row's end card was tapped", touchesOf(4).isEmpty());
        viewer = playing(FEED, new Object());
        chain = SavedChain.chainForTests();
        assertNotNull("the row's last tile started no chain the second time", chain);
        assertEquals("the chain's tile", "View reel by author 3", chain.card.label);
    }

    /**
     * 589 describes a row's tile as "View reel by" its author, and as its viewer closes it slides the row
     * so the reel the viewer ended on sits where the pressed tile was (S22 589: a tile opened at 34 and
     * the next one tapped at 187, then one opened at 187 and the next tapped at 187). With reels by one
     * author, the tile nearest the pressed one's place carrying its description was then the next reel
     * itself, so the chain skipped a reel, and on the reel before the last found nothing after it and
     * ended with the player closed and the last reel never played (#599, a reporter on 0.27.0).
     */
    @Test
    public void reelsByOneAuthorGoOnOneByOneToTheLastAsTheRowRecenters() {
        openFeed(4, false, 0, TILE_W * 2 / 3);
        for (int i = 0; i < 4; i++) tile(i).setContentDescription("View reel by one author");
        press(1);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("a swipe up on the second reel left the viewer", viewer.isFinishing());
        backToFeed();
        recenter();
        assertEquals("the reel after the second wasn't tapped", TAP, touchesOf(2));
        assertTrue("the chain skipped a reel", touchesOf(3).isEmpty());
        touchesOf(2).clear();

        viewer = playing(FEED, new Object());
        assertNotNull("the tile the chain tapped started no chain", SavedChain.chainForTests());
        swipeUp(viewer);
        assertTrue("a swipe up on the reel before the last stayed", viewer.isFinishing());
        backToFeed();
        recenter();
        assertEquals("the row's last tile wasn't tapped", TAP, touchesOf(3));
        assertTrue("the row's end card was tapped", touchesOf(4).isEmpty());
        assertTrue(statusLine(), statusLine().contains(SavedChain.ROW_NEXT + " 2"));
        viewer = playing(FEED, new Object());
        assertNotNull("the row's last tile started no chain", SavedChain.chainForTests());
        assertFalse("the last reel's viewer was closed", viewer.isFinishing());
    }

    /**
     * On the way to the row's last reel, Facebook's slide as the viewer closes meets the row's end with
     * speed left, and Android 12 and later draw that end stretching. RecyclerView takes a press while
     * its edge still stretches as a catch of the stretch and keeps it from the tile, so the chain's tap
     * on the last reel opened nothing and the last reel's picture sat over the feed until the cover gave
     * up (#599, a reporter's recording on 0.28.0: a four-reel row with no end card, the reel before the
     * last swiped up, six seconds of the last reel's picture, then the feed with the row at its end).
     */
    @Test
    public void theLastReelOpensWhenTheRowsSlideStretchesItsEnd() {
        openFeed(4);
        feed.row.stretches = true;
        press(1);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("a swipe up on the second reel left the viewer", viewer.isFinishing());
        backToFeed();
        idle(SavedChain.SETTLE_MS + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("the tile before the last wasn't tapped", TAP, touchesOf(2));
        touchesOf(2).clear();

        viewer = playing(FEED, new Object());
        assertEquals("the chain's tile", "View reel by author 2", SavedChain.chainForTests().card.label);
        swipeUp(viewer);
        assertTrue("a swipe up on the reel before the last stayed", viewer.isFinishing());
        backToFeed();
        feed.row.slide(TILE_W / 3, 15);
        idle(SavedChain.SETTLE_MS + 15 * SLIDE_STEP_MS + 2 * SavedChain.ROW_STILL_MS
                + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
        assertEquals("the row's slide never met its end", 1, feed.row.stretched);
        assertFalse("the row still scrolls on", feed.row.canScrollHorizontally(1));
        assertEquals("the row's last tile wasn't tapped while its end stretched", TAP, touchesOf(3));
        assertTrue(statusLine(), statusLine().contains(SavedChain.ROW_NEXT + " 2"));

        viewer = playing(FEED, new Object());
        SavedChain.Chain chain = SavedChain.chainForTests();
        assertNotNull("the row's last tile started no chain", chain);
        assertEquals("the chain's tile", "View reel by author 3", chain.card.label);
        assertFalse("the last reel's viewer was closed", viewer.isFinishing());
    }

    /** Facebook sliding the row one tile along as its viewer closes, then the chain's wait for it and its tap. */
    private void recenter() {
        feed.row.slide(TILE_W / 15, 15);
        idle(SavedChain.SETTLE_MS + 15 * SLIDE_STEP_MS + 2 * SavedChain.ROW_STILL_MS
                + SavedChain.SCROLL_SETTLE_MS * SavedChain.MAX_SCROLLS + SavedChain.PRESS_MS + 100);
    }

    @Test
    public void aReelPostedOnItsOwnInTheFeedStartsNoChain() {
        openFeed(6);
        press(feed.post, 180);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        assertNull("a feed post's reel started a chain", SavedChain.chainForTests());
        SavedChain.ended(player);
        idle(SavedChain.SETTLE_MS);
        assertFalse("a feed post's reel was closed as it ended", viewer.isFinishing());
    }

    @Test
    public void withTheSwitchOffTheRowIsLeftToFacebook() {
        Settings.FEED_REELS_ROW_IN_ORDER.save(false);
        Settings.SAVED_VIDEOS_IN_ORDER.save(true);
        openFeed(6);
        press(0);
        Object player = new Object();
        SavedChainTest.ReelsViewer viewer = playing(FEED, player);
        assertNull("Saved's switch alone chained the feed's row", SavedChain.chainForTests());
        SavedChain.ended(player);
        idle(SavedChain.SETTLE_MS);
        assertFalse("the row's reel was closed with its switch off", viewer.isFinishing());
    }

    @Test
    public void theRowsSwitchAloneLeavesSavedToFacebook() {
        openFeed(6);
        press(0);
        playing(SAVED, new Object());
        assertNull("the row's switch alone chained a Saved video", SavedChain.chainForTests());
    }

    @Test
    public void stayingOnASavedVideoAtItsEndLeavesTheRowGoing() {
        Settings.SAVED_VIDEOS_IN_ORDER.save(true);
        Settings.SAVED_VIDEOS_STAY_ON_END.save(true);
        openFeed(6);
        press(0);
        SavedChainTest.ReelsViewer viewer = playing(FEED, new Object());
        swipeUp(viewer);
        assertTrue("Stay on a saved video when it ends held the row's reel on a swipe", viewer.isFinishing());
    }
}
