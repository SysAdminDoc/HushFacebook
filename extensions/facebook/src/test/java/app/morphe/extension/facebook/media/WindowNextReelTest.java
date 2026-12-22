/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import static android.os.Looper.getMainLooper;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLog;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.facebook.media.BackgroundPlayButtonTest.Screen;
import app.morphe.extension.facebook.media.NextReelTest.PlayerOrigin;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Next reel in the window (#578): a reel that ends in the picture-in-picture window used to play
 * again and again. With the switch on, the Reels viewer hidden behind the window's viewer is moved on
 * a page, and the next reel Facebook binds on the page now on top is armed for the window, the window's
 * viewer closed and opened again for it and the reel started. No reel bound within the wait, or one the
 * window won't take, moves the viewer back. Off, or with no window, nothing moves.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class WindowNextReelTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final PlayerOrigin REELS = new PlayerOrigin("fb_shorts_tab::reels_tab");
    private static final int WIDTH = 720;
    private static final int HEIGHT = 1600;

    /**
     * Stands in for the Reels viewer's pager: pages its own height, or [pageHeight] tall, stacked
     * down, moved by a scroll.
     */
    static final class Pager extends RecyclerView {
        final List<Integer> scrolls = new ArrayList<>();
        /** What Facebook binds as the pager scrolls, as its own pager binds the pages it brings in. */
        Runnable bindsOnScroll;
        /**
         * As RecyclerView: a scroll moves the pages without laying them out, and a measure of the
         * pager measures its pages.
         */
        boolean likeRecyclerView;
        private int offset;
        private int pageHeight;
        /**
         * The height of the last page, Facebook's loading page after the last reel it loaded, once
         * measured, and the scroll stops at its bottom as RecyclerView's does (#750); 0 for pages
         * going on for good.
         */
        private int footer;
        /** Whether the loading page keeps a whole page's height until the pager is measured (S22, 590). */
        private boolean footerStale;
        private boolean measured;

        Pager(Context context) {
            super(context, true);
        }

        /** Ends the pages with a loading page [height] high, a page high till the pager is measured when [stale]. */
        void endsWith(int height, boolean stale) {
            footer = height;
            footerStale = stale;
            measured = false;
        }

        int offset() {
            return offset;
        }

        private int heightOf(int index, int pager) {
            if (footer > 0 && index == getChildCount() - 1 && (measured || !footerStale)) return footer;
            return pageHeight > 0 ? pageHeight : pager;
        }

        /** How far the pages scroll at most, the last one's bottom on the pager's. */
        private int most(int pager) {
            int total = 0;
            for (int i = 0; i < getChildCount(); i++) total += heightOf(i, pager);
            return Math.max(0, total - pager);
        }

        @Override
        public boolean canScrollVertically(int direction) {
            if (footer <= 0) return super.canScrollVertically(direction);
            return direction > 0 ? offset < most(getHeight()) : offset > 0;
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec, heightSpec);
            measured = true;
            if (!likeRecyclerView) return;
            int height = pageHeight > 0 ? pageHeight : getMeasuredHeight();
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }
        }

        /** Lays the pages out [height] tall, the next page's top showing under each one shorter than the pager. */
        void pagesOf(int height) {
            pageHeight = height;
            onLayout(true, getLeft(), getTop(), getRight(), getBottom());
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int pager = bottom - top;
            // A loading page laid out shorter leaves no gap under it: the pages come down to close it.
            if (footer > 0) offset = Math.max(0, Math.min(offset, most(pager)));
            int pageTop = -offset;
            for (int i = 0; i < getChildCount(); i++) {
                int height = heightOf(i, pager);
                getChildAt(i).layout(0, pageTop, right - left, pageTop + height);
                pageTop += height;
            }
        }

        @Override
        public void scrollBy(int x, int y) {
            scrolls.add(y);
            int moved = footer > 0 ? Math.max(-offset, Math.min(y, most(getHeight()) - offset)) : y;
            offset += moved;
            if (likeRecyclerView) {
                for (int i = 0; i < getChildCount(); i++) getChildAt(i).offsetTopAndBottom(-moved);
            } else {
                onLayout(true, getLeft(), getTop(), getRight(), getBottom());
            }
            if (bindsOnScroll != null) bindsOnScroll.run();
        }
    }

    /**
     * Stands in for the views Facebook builds a reel's page in: once ready they ask for a layout,
     * and the reel is bound in it.
     */
    static final class Mount extends View {
        private Runnable bindsOnLayout;

        Mount(Context context) {
            super(context);
        }

        void ready(Runnable bind) {
            bindsOnLayout = bind;
            requestLayout();
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            Runnable bind = bindsOnLayout;
            bindsOnLayout = null;
            if (bind != null) bind.run();
        }
    }

    /** Stands in for Facebook's window: what was asked of it, in order. */
    static final class Facebook implements WindowNextReel.Window {
        final List<String> calls = new ArrayList<>();
        boolean arms = true;
        boolean hands = true;
        double shapeRead = 1.25;
        float opened;
        /** What the video end's loop check answered: yes, no, or null when it wasn't heard. */
        Boolean loops = true;
        final Set<Object> playing = Collections.newSetFromMap(new IdentityHashMap<>());

        @Override
        public boolean arm(Object player) {
            calls.add("arm " + name(player));
            // The arming reads the next reel's shape, as ReelsPipUtil's does through shape().
            if (arms) PictureInPicture.shape(shapeRead);
            return arms;
        }

        /** The player handed to the window's viewer last, whose video it moves in as it opens. */
        Object handed;

        @Override
        public boolean close(Activity screen) {
            calls.add("close");
            // As Facebook's, the video the viewer held goes back to its page.
            FrameLayout viewer = running.windowViewer;
            while (viewer.getChildCount() > 0) {
                View video = viewer.getChildAt(0);
                viewer.removeView(video);
                running.homes.get(video).addView(video);
            }
            return true;
        }

        @Override
        public boolean open(Activity screen, float aspect) {
            calls.add("open");
            opened = aspect;
            View video = handed == null ? null : running.videos.get(handed);
            if (video != null && video.getParent() != running.windowViewer) {
                ((ViewGroup) video.getParent()).removeView(video);
                running.windowViewer.addView(video);
            }
            return true;
        }

        @Override
        public void play(Object player) {
            calls.add("play " + name(player));
        }

        @Override
        public boolean hand(Object player) {
            calls.add("hand " + name(player));
            if (hands) handed = player;
            return hands;
        }

        @Override
        public boolean playing(Object player) {
            return playing.contains(player);
        }

        @Override
        public void replay(Object player) {
            calls.add("replay " + name(player));
        }

        @Override
        public Boolean loops(long endedAt) {
            return loops;
        }

        final List<String> resizes = new ArrayList<>();
        final Map<Object, String> ids = new IdentityHashMap<>();

        /** As Facebook's: the video gets the page's size and stands in its middle. */
        @Override
        public boolean resize(Object player, int height, int width) {
            resizes.add(name(player) + " " + width + "x" + height);
            View video = running.videos.get(player);
            video.setLayoutParams(new FrameLayout.LayoutParams(width, height));
            video.setTranslationX(0f);
            video.setTranslationY(0f);
            return true;
        }

        @Override
        public String videoId(Object player) {
            return ids.get(player);
        }
    }

    private final Map<Object, View> videos = new IdentityHashMap<>();
    /** The page each video was put on. */
    private final Map<View, FrameLayout> homes = new IdentityHashMap<>();
    private final Map<Object, String> names = new IdentityHashMap<>();
    private FrameLayout windowViewer;
    private final List<FrameLayout> pages = new ArrayList<>();
    private static WindowNextReelTest running;
    private final Facebook facebook = new Facebook();
    private WindowNextReel.Window window;
    private PictureInPicture.Views views;
    private PictureInPicture.Views videoViews;
    private Screen screen;
    private Pager pager;
    private int page;
    private Object first;

    private static String name(Object player) {
        String name = running.names.get(player);
        return name == null ? "?" : name;
    }

    /** A player named [name], its video on page [page], or nowhere with -1. */
    private Object player(String name, int page) {
        Object player = new Object();
        names.put(player, name);
        if (page >= 0) {
            View video = new View(screen);
            pages.get(page).addView(video, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
            videos.put(player, video);
            homes.put(video, pages.get(page));
        }
        return player;
    }

    @Before
    public void start() {
        running = this;
        SystemClock.sleep(60_000);
        NextReel.forget();
        PictureInPicture.forget();
        HookStatus.clear();
        Settings.PICTURE_IN_PICTURE.save(true);
        Settings.NEXT_REEL_IN_WINDOW.save(true);
        window = WindowNextReel.window;
        views = PictureInPicture.views;
        videoViews = PictureInPicture.videoViews;
        WindowNextReel.window = facebook;
        PictureInPicture.views = player -> null;
        PictureInPicture.videoViews = videos::get;

        screen = Robolectric.buildActivity(Screen.class).setup().get();
        FrameLayout root = new FrameLayout(screen);
        FrameLayout main = new FrameLayout(screen);
        pager = new Pager(screen);
        for (int i = 0; i < 3; i++) {
            FrameLayout page = new FrameLayout(screen);
            pager.addView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            pages.add(page);
        }
        main.addView(pager, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(main, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        windowViewer = new FrameLayout(screen);
        root.addView(windowViewer, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        screen.setContentView(root);
        first = player("first", 0);
        View decor = screen.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, WIDTH, HEIGHT);
        // A page is the pager's height, what the decor leaves of the screen.
        page = pager.getHeight();
        assertTrue("the pager wasn't laid out", page > 0);
        // The window's viewer hides the rest of the screen, the Reels viewer with it.
        main.setVisibility(View.GONE);
        PictureInPicture.armed(screen, first, null);
        idle(0);
    }

    @After
    public void restore() {
        WindowNextReel.window = window;
        PictureInPicture.views = views;
        PictureInPicture.videoViews = videoViews;
        Settings.NEXT_REEL_IN_WINDOW.resetToDefault();
        Settings.PICTURE_IN_PICTURE.resetToDefault();
        PictureInPicture.forget();
        NextReel.forget();
        ProgressBar.handOverAgainForTests = null;
        ProgressBar.forgetHandOversForTests();
        HookStatus.clear();
        running = null;
    }

    private static void idle(long millis) {
        shadowOf(getMainLooper()).idleFor(Duration.ofMillis(millis));
        shadowOf(getMainLooper()).idle();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PICTURE_IN_PICTURE + ":")) return line;
        }
        return null;
    }

    private static boolean counted(String what) {
        String line = statusLine();
        return line != null && line.contains(what + " 1");
    }

    @Test
    public void theSwitchStartsOff() {
        assertFalse(Settings.NEXT_REEL_IN_WINDOW.defaultValue);
    }

    @Test
    public void theHiddenReelsViewerIsFoundOnlyWhenAskedForHiddenOnes() {
        assertNull("the viewer behind the window was taken for a visible one", NextReel.pagerIn(screen));
        assertSame(pager, NextReel.pagerIn(screen, true));
    }

    /**
     * The window's viewer opening around [player]'s video, as Facebook's does: it hides the screen,
     * then moves the video into the window.
     */
    private void viewerOpensAround(Object player) {
        PictureInPicture.hiding((View) pager.getParent());
        View video = videos.get(player);
        ((ViewGroup) video.getParent()).removeView(video);
        windowViewer.addView(video);
    }

    /** The pager's pages a sixteenth shorter than it, as the full-screen viewer lays them out. */
    private int nextReelsTopShowing() {
        int shorter = page - page / 16;
        pager.pagesOf(shorter);
        return shorter;
    }

    /**
     * #626, S22 2026-12-01: the full-screen viewer a reel opens in from Home's Reels tray or a Page
     * shows the next reel's top under each page (2147 in 2274), and the look through the screen
     * takes no list with pages shorter than it for a viewer, so a reel ending in the window from
     * there stood at its end. The viewer the reel showed in as the window opened is moved on.
     */
    @Test
    public void theViewerTheWindowOpenedFromMovesOnWithTheNextReelsTopUnderEachPage() {
        int shorter = nextReelsTopShowing();
        assertNull("the look through the screen took a list with pages shorter than it", NextReel.pagerIn(screen, true));
        viewerOpensAround(first);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals("the Reels viewer behind the window wasn't moved on a page", List.of(shorter), pager.scrolls);
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        assertTrue(statusLine(), counted(WindowNextReel.MOVED_ON));
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the viewer went back after the window took the next reel", List.of(shorter), pager.scrolls);
    }

    @Test
    public void withNoViewerSeenAsTheWindowOpenedTheOneTheReelBoundAheadShowsInMovesOn() {
        int shorter = nextReelsTopShowing();
        Object ahead = player("ahead", 1);
        NextReel.bound(ahead, REELS, null);
        idle(0);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals("the Reels viewer behind the window wasn't moved on a page", List.of(shorter), pager.scrolls);
        assertEquals(List.of("arm ahead", "hand ahead", "close", "open", "play ahead"), facebook.calls);
    }

    @Test
    public void aReelEndingWithNoViewerToMoveOnSaysWhy() {
        nextReelsTopShowing();
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            PictureInPicture.playerEnded(first);
            idle(0);
            assertTrue("a viewer was moved on: " + pager.scrolls, pager.scrolls.isEmpty());
            String lines = windowLines();
            assertTrue("the log didn't say why no viewer was moved on: " + lines,
                    lines.contains("no Reels viewer behind it to move on (none seen as the window opened, none on Screen)"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    @Test
    public void theReelEndingInTheWindowMovesOnToTheNextOne() {
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals("the Reels viewer behind the window wasn't moved on a page", List.of(page), pager.scrolls);
        Object next = player("next", 1);
        NextReel.bound(next, REELS, null);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        assertEquals("the window's viewer opened in another shape than the next reel's", 1.25f, facebook.opened, 0.001f);
        assertTrue(statusLine(), counted(WindowNextReel.MOVED_ON));
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the viewer went back after the window took the next reel", List.of(page), pager.scrolls);
    }

    @Test
    public void theNextReelsVideoTakenBackByItsPageIsMovedInAgain() {
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        assertSame("the window's viewer didn't move the next reel's video in", windowViewer, video.getParent());
        // The next reel's page binds after the viewer opened and takes its video back (S22, 588):
        // the window stayed black while the reel played behind it.
        windowViewer.removeView(video);
        pages.get(1).addView(video);
        idle(WindowNextReel.TAKEN_BACK_MS);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next", "hand next", "close", "open", "play next"),
                facebook.calls);
        assertSame("the next reel's video wasn't moved back into the window", windowViewer, video.getParent());
        assertTrue(statusLine(), counted(WindowNextReel.TAKEN_BACK));
        idle(WindowNextReel.TAKEN_BACK_MS * WindowNextReel.TAKEN_BACK_TRIES);
        assertEquals("the window opened again with the video already in it", 9, facebook.calls.size());
    }

    /**
     * #626, S22 2026-11-29: the next reel's video came into the window at its page's size, 1303x2316
     * in a 333x594 window, so the window showed it cut off on the right, or a 4:5 reel as a thin line.
     * Facebook's own move in sizes it to the window's frame (412x515 in 412x516). It's fitted to the
     * frame at the reel's shape, again when its page sizes it after, and its page's size comes back
     * once the window closes.
     */
    @Test
    public void theNextReelsVideoIsFittedToTheWindowsFrame() {
        facebook.shapeRead = 0.8;
        windowViewer.setLayoutParams(new FrameLayout.LayoutParams(400, 600));
        layOut();
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        assertSame(windowViewer, video.getParent());
        layOut();
        idle(0);
        layOut();
        assertEquals("the next reel's video kept its page's width in the window", 400, video.getWidth());
        assertEquals("the next reel's video isn't the reel's shape", 500, video.getHeight());
        assertEquals("the next reel's video isn't in the middle of the window", 50, video.getTop());

        // Its page binds after and sizes it for the page again.
        video.setLayoutParams(new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        layOut();
        idle(0);
        layOut();
        assertEquals("the page's size stuck after the video was fitted", 400, video.getWidth());
        assertEquals(500, video.getHeight());

        // The window opens back up into the app: the video goes back to its page, the screen shows again.
        screen.inWindow = false;
        facebook.close(screen);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        layOut();
        idle(0);
        assertSame(homes.get(video), video.getParent());
        assertEquals("the page's own width didn't come back", WIDTH, video.getLayoutParams().width);
        assertEquals("the page's own height didn't come back", HEIGHT, video.getLayoutParams().height);
    }

    /**
     * #626, S22 2026-11-29: the page that sized the video for the page again also moved it 111 px left
     * and could scale it, the way it centres a video wider than the page, and that move stayed on the
     * video once it was fitted, so the window showed the reel's left side cut off and black down its
     * right third. The fitted video shows where it's laid out, and the page gets its move back.
     */
    @Test
    public void thePagesMoveIsTakenOffTheFittedVideoAndGivenBack() {
        facebook.shapeRead = 0.5625;
        windowViewer.setLayoutParams(new FrameLayout.LayoutParams(334, 593));
        layOut();
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        layOut();
        idle(0);
        layOut();

        // Its page binds after: the page's size, wider than the page, moved left to centre it there.
        video.setLayoutParams(new FrameLayout.LayoutParams(WIDTH + 222, HEIGHT));
        video.setTranslationX(-111f);
        video.setScaleY(1.05f);
        layOut();
        idle(0);
        layOut();
        assertEquals(334, video.getWidth());
        assertEquals(593, video.getHeight());
        assertEquals("the page's move stayed on the fitted video", 0f, video.getTranslationX(), 0f);
        assertEquals("the page's scale stayed on the fitted video", 1f, video.getScaleY(), 0f);

        // The window opens back up into the app: the page gets its size and its move back.
        screen.inWindow = false;
        facebook.close(screen);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        layOut();
        idle(0);
        assertSame(homes.get(video), video.getParent());
        assertEquals(WIDTH + 222, video.getLayoutParams().width);
        assertEquals("the page's own move didn't come back", -111f, video.getTranslationX(), 0f);
        assertEquals("the page's own scale didn't come back", 1.05f, video.getScaleY(), 0f);
    }

    /**
     * #578, S22 2026-12-07 (589): the window went on to the second reel and fitted it, 334x593 from
     * the 1080x1920 its page gave it. At that reel's end no third reel was bound, so it played again
     * in the window, and the move on that ended the fit gave the video its page's size back while it
     * was still in the window: from about 36 s on the window showed a third of the reel, about 3x
     * zoomed, through 16 more ends. The fit holds while the reel plays again in the window.
     */
    @Test
    public void theFitHoldsWhileTheReelPlaysAgainInTheWindowAfterNoNextReelWasBound() {
        facebook.shapeRead = 0.5625;
        windowViewer.setLayoutParams(new FrameLayout.LayoutParams(334, 593));
        layOut();
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        layOut();
        idle(0);
        layOut();
        assertEquals(334, video.getWidth());
        assertEquals(593, video.getHeight());

        // Facebook's arming makes it the reel in the window, and it ends there with nothing bound after it.
        PictureInPicture.armed(screen, next, null);
        idle(0);
        PictureInPicture.playerEnded(next);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        assertTrue(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertSame("the reel left the window", windowViewer, video.getParent());

        // It plays again in the window, laid out there again, and its page sizes it for the page once more.
        video.requestLayout();
        layOut();
        idle(0);
        layOut();
        assertEquals("the reel playing again in the window lost its fit", 334, video.getWidth());
        assertEquals(593, video.getHeight());
        video.setLayoutParams(new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        layOut();
        idle(0);
        layOut();
        assertEquals("the page's size stuck on the reel playing again in the window", 334, video.getWidth());
        assertEquals(593, video.getHeight());

        // The window opens back up into the app: the page gets its own size back.
        screen.inWindow = false;
        facebook.close(screen);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        layOut();
        idle(0);
        assertSame(homes.get(video), video.getParent());
        assertEquals("the page's own width didn't come back", WIDTH, video.getLayoutParams().width);
        assertEquals(HEIGHT, video.getLayoutParams().height);
    }

    /** The video of a reel already the window frame's size is left as it is. */
    @Test
    public void aVideoAlreadyTheWindowsSizeIsLeftAlone() {
        facebook.shapeRead = 0.8;
        windowViewer.setLayoutParams(new FrameLayout.LayoutParams(400, 600));
        layOut();
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        videos.get(next).setLayoutParams(new FrameLayout.LayoutParams(400, 500));
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        layOut();
        idle(0);
        layOut();
        assertEquals(400, video.getWidth());
        assertEquals(500, video.getHeight());
        assertEquals("a video already the window's size was moved", 0, video.getTop());
        assertEquals(FrameLayout.LayoutParams.UNSPECIFIED_GRAVITY, ((FrameLayout.LayoutParams) video.getLayoutParams()).gravity);
    }

    /** Measures and lays out the screen at its size, as a frame does. */
    private void layOut() {
        View decor = screen.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, WIDTH, HEIGHT);
    }

    @Test
    public void aStartOfTheNextReelHandsItToTheWindowToo() {
        PictureInPicture.playerEnded(first);
        idle(0);
        Object next = player("next", 1);
        PictureInPicture.playerPlaying(next);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
    }

    @Test
    public void aReelWithNoKnownShapeOpensPortrait() {
        facebook.shapeRead = 0;
        PictureInPicture.playerEnded(first);
        idle(0);
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(WindowNextReel.PORTRAIT, facebook.opened, 0.001f);
    }

    @Test
    public void aReelReadyOnTheNextPageButOneLeavesTheWindowWaiting() {
        PictureInPicture.playerEnded(first);
        idle(0);
        Object ahead = player("ahead", 2);
        NextReel.bound(ahead, REELS, null);
        idle(0);
        assertTrue("the reel two pages on was taken: " + facebook.calls, facebook.calls.isEmpty());
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
    }

    @Test
    public void theReelBoundAPageAheadBeforeTheEndIsTakenOnceItsPageIsOnTop() {
        // Facebook binds the reel a page ahead while the one in the window still plays, so nothing
        // binds for that page after the move on (S22, 588: the second reel in the window played again).
        Object ahead = player("ahead", 1);
        NextReel.bound(ahead, REELS, null);
        idle(0);
        assertTrue("a reel bound before the end was taken: " + facebook.calls, facebook.calls.isEmpty());
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals(List.of("arm ahead", "hand ahead", "close", "open", "play ahead"), facebook.calls);
        assertTrue(statusLine(), counted(WindowNextReel.MOVED_ON));
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the viewer went back after the window took the reel bound ahead", List.of(page), pager.scrolls);
    }

    @Test
    public void theReelBoundAheadIsTakenOverTheOneBoundForThePageAfterIt() {
        Object ahead = player("ahead", 1);
        NextReel.bound(ahead, REELS, null);
        Object after = player("after", 2);
        pager.bindsOnScroll = () -> NextReel.bound(after, REELS, null);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals(List.of("arm ahead", "hand ahead", "close", "open", "play ahead"), facebook.calls);
        idle(WindowNextReel.WAIT_MS);
        assertEquals(List.of(page), pager.scrolls);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
    }

    @Test
    public void aReelBoundAheadOnAPageNotOnTopIsLeftWaiting() {
        NextReel.bound(player("further", 2), REELS, null);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("a reel two pages on was taken: " + facebook.calls, facebook.calls.isEmpty());
        idle(WindowNextReel.WAIT_MS);
        assertEquals(List.of(page, -page, page, 1, -1, -page), pager.scrolls);
    }

    /**
     * The second reel's end in the window (S22, 588, #626): a reel was bound after the move on and
     * nothing more was heard until the wait ran out. A reel the window couldn't look at had taken
     * the wait with it, so the reel bound for the page on top next was never taken.
     */
    @Test
    public void aReelThatCantBeLookedAtLeavesTheWindowWaiting() {
        Object broken = player("broken", -1);
        PictureInPicture.Views lookup = PictureInPicture.videoViews;
        PictureInPicture.videoViews = player -> {
            if (player == broken) throw new ClassCastException("not a player");
            return lookup.of(player);
        };
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            PictureInPicture.playerEnded(first);
            idle(0);
            NextReel.bound(broken, REELS, null);
            idle(0);
            assertTrue("a reel that couldn't be looked at was taken: " + facebook.calls, facebook.calls.isEmpty());
            String lines = windowLines();
            assertTrue("a reel that couldn't be looked at went by without a word: " + lines,
                    lines.contains("couldn't be looked at") && lines.contains("ClassCastException"));
            NextReel.bound(player("next", 1), REELS, null);
            idle(0);
            assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    @Test
    public void aReelSeenOnceTheWindowClosedSaysWhyItWasntTaken() {
        BaseSettings.DEBUG.save(true);
        ShadowLog.clear();
        try {
            PictureInPicture.playerEnded(first);
            idle(0);
            screen.inWindow = false;
            NextReel.bound(player("next", 1), REELS, null);
            idle(0);
            assertTrue("a reel was taken with no window: " + facebook.calls, facebook.calls.isEmpty());
            String lines = windowLines();
            assertTrue("the window leaving the next reel went by without a word: " + lines,
                    lines.contains("isn't in the window"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
        }
    }

    private static String windowLines() {
        StringBuilder lines = new StringBuilder();
        for (ShadowLog.LogItem item : ShadowLog.getLogs()) {
            if (item.msg != null && item.msg.startsWith("Picture-in-picture:")) lines.append(item.msg).append('\n');
        }
        return lines.toString();
    }

    @Test
    public void theEndedReelPlayingAgainIsNotTaken() {
        PictureInPicture.playerEnded(first);
        idle(0);
        NextReel.bound(first, REELS, null);
        idle(0);
        assertTrue(facebook.calls.isEmpty());
    }

    /**
     * The second reel's end in the window (S22, 588, #626): the viewer behind hadn't built the page
     * after it, so the scroll bound nothing. Going back a page and on again puts the page the scroll
     * built back as one built ahead, and Facebook binds its reel then.
     */
    @Test
    public void aNextReelBoundOnlyOnceTheViewerWentBackAndOnAgainIsTaken() {
        Object next = player("next", 1);
        pager.bindsOnScroll = () -> {
            if (pager.scrolls.equals(List.of(page, -page, page))) NextReel.bound(next, REELS, null);
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("a reel was taken before any bind: " + facebook.calls, facebook.calls.isEmpty());
        idle(WindowNextReel.NUDGE_MS);
        assertEquals("the viewer didn't go back a page and on again", List.of(page, -page, page), pager.scrolls);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        assertTrue(statusLine(), counted(WindowNextReel.MOVED_ON));
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the viewer moved after the window took the next reel", List.of(page, -page, page), pager.scrolls);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
    }

    /**
     * #626, S22 2026-12-02 (Home's Reels row and the Reels tab): at the second reel's end in the
     * window nothing was bound after the move on, and as the viewer went back a page and on again
     * Facebook bound the page it passed on the way back again, the reel the window had first. Its
     * page was gone again by the time it was looked at, so the window took it as a reel whose video
     * shows nowhere yet and that first reel played again, while the viewer behind went on to the
     * third one. The reel on the page on top once the viewer is on is the one taken.
     */
    @Test
    public void aReelBoundForThePagePassedOnTheWayBackIsNotTakenForTheNextOne() {
        // Its page was built again on the way back and let go once the viewer was on again.
        Object passed = player("passed", -1);
        pager.bindsOnScroll = () -> {
            if (pager.scrolls.equals(List.of(page, -page))) NextReel.bound(passed, REELS, null);
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.NUDGE_MS);
        assertEquals("the viewer didn't go back a page and on again", List.of(page, -page, page), pager.scrolls);
        assertTrue("the reel bound for the page passed on the way back was taken: " + facebook.calls,
                facebook.calls.isEmpty());
        // It starting again later, still on no page, doesn't take the window either.
        NextReel.bound(passed, REELS, null);
        idle(0);
        assertTrue("the reel bound for the page passed on the way back was taken: " + facebook.calls,
                facebook.calls.isEmpty());
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the viewer moved after the window took the next reel", List.of(page, -page, page), pager.scrolls);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
    }

    /** As above, with the next reel's page on top already laid out as the viewer is on again: it's taken then. */
    @Test
    public void theReelOnThePageOnTopIsTakenOverTheOnePassedOnTheWayBack() {
        Object passed = player("passed", -1);
        Object next = player("next", 1);
        pager.bindsOnScroll = () -> {
            if (pager.scrolls.equals(List.of(page, -page))) NextReel.bound(passed, REELS, null);
            if (pager.scrolls.equals(List.of(page, -page, page))) NextReel.bound(next, REELS, null);
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.NUDGE_MS);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        idle(WindowNextReel.WAIT_MS);
        assertEquals(List.of(page, -page, page), pager.scrolls);
    }

    @Test
    public void aNextReelBoundOnlyOnceTheViewerWasLaidOutIsTaken() {
        Object next = player("next", 1);
        pager.bindsOnScroll = () -> {
            if (pager.scrolls.size() == 5 && pager.scrolls.get(3) == 1) NextReel.bound(next, REELS, null);
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.NUDGE_MS);
        assertTrue("a reel was taken before any bind: " + facebook.calls, facebook.calls.isEmpty());
        idle(WindowNextReel.NUDGE_MS);
        assertEquals("the viewer wasn't laid out and scrolled a pixel there and back",
                List.of(page, -page, page, 1, -1), pager.scrolls);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
        idle(WindowNextReel.WAIT_MS);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
    }

    /**
     * #626, emulator 2026-12-02 (Reels tab, Home's Reels row and a Page's reel): from the second
     * reel's end on, the viewer behind the window bound nothing through the move on, the way back
     * and on again and the layout by hand, and the reel in the window played again each time. The
     * window's viewer hides the screen (GONE): the page the move on built there asks for a layout
     * once its reel's views are ready, Android's passes and the root laid out by hand pass over a
     * hidden branch, and a scroll only moves the pages. The layout by hand lays the pager out itself.
     */
    @Test
    public void aPageBuiltUnderTheWindowGetsTheLayoutItAsksForAndItsReelIsTaken() {
        pager.likeRecyclerView = true;
        Object next = player("next", 1);
        Mount mount = new Mount(screen);
        pages.get(1).addView(mount, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
        pager.bindsOnScroll = () -> {
            if (pager.scrolls.equals(List.of(page))) mount.ready(() -> NextReel.bound(next, REELS, null));
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.NUDGE_MS);
        assertTrue("a reel was taken before the page was laid out: " + facebook.calls, facebook.calls.isEmpty());
        idle(WindowNextReel.NUDGE_MS);
        assertEquals(List.of(page, -page, page, 1, -1), pager.scrolls);
        assertEquals("the page built under the window never got its layout", List.of("arm next", "hand next", "close", "open", "play next"),
                facebook.calls);
        idle(WindowNextReel.WAIT_MS);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertEquals("the viewer moved after the window took the next reel", List.of(page, -page, page, 1, -1), pager.scrolls);
    }

    @Test
    public void noReelBoundMovesTheViewerBackAndTheReelPlaysAgain() {
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        assertEquals(List.of(page, -page, page, 1, -1, -page), pager.scrolls);
        assertTrue(facebook.calls.isEmpty());
        assertTrue(statusLine(), counted(WindowNextReel.NONE_BOUND));
        // #626: the reel stood still at its end (S22, 588: "the reel plays again", and nothing played).
        idle(WindowNextReel.REPLAY_MS);
        assertEquals("the reel left in the window wasn't started again", List.of("replay first"), facebook.calls);
        assertTrue(statusLine(), counted(WindowNextReel.REPLAYED));
        NextReel.bound(player("late", 1), REELS, null);
        idle(0);
        assertEquals("a reel bound after the viewer went back was taken", List.of("replay first"), facebook.calls);
    }

    /**
     * #578, S22 2026-12-07 (589): from the second reel's end in the window on, nothing was bound for
     * the next page, and the way back a page and on again bound the page of the reel in the window,
     * which took its video back from the window. That reel played again on its page behind the
     * window, which stayed black with the sound going. Its video is moved into the window again.
     */
    @Test
    public void theReelPlayingAgainIsMovedBackIntoTheWindowWhenItsPageTookItsVideo() {
        viewerOpensAround(first);
        View video = videos.get(first);
        pager.bindsOnScroll = () -> {
            // The way back binds the page passed, the window's reel's, and its page takes the video back.
            if (pager.scrolls.get(pager.scrolls.size() - 1) < 0 && video.getParent() == windowViewer) {
                windowViewer.removeView(video);
                pages.get(0).addView(video);
            }
        };
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        assertTrue(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertSame("the reel playing again stayed on its page behind the window", windowViewer, video.getParent());
        assertTrue(facebook.calls.toString(), facebook.calls.size() >= 4);
        assertEquals(List.of("hand first", "close", "open", "play first"), facebook.calls.subList(0, 4));
    }

    /**
     * #626, S22 2026-12-02 (a Page's reels, the third reel's end in the window): the viewer had no
     * reel after the last one Facebook had loaded, only its loading page, and Facebook loads more only
     * when that page shows, which it never does behind the window's viewer. Nothing was bound through
     * the move on, the way back and the layout by hand, and the reel in the window stayed at its end.
     * Facebook is asked as the page showing would, and the reel it loads a while later is taken.
     */
    @Test
    public void withNoReelLoadedAfterTheEndFacebookIsAskedForMoreAndTheReelItLoadsIsTaken() {
        Object next = player("next", 1);
        NextReelTest.ShownHandler shown = new NextReelTest.ShownHandler();
        boolean[] loaded = {false};
        // The reels come over the network a while after the ask, past the wait for a bind ahead.
        shown.loads = () -> new Handler(getMainLooper()).postDelayed(() -> loaded[0] = true, WindowNextReel.WAIT_MS);
        // The page they fill binds its reel in the next layout after.
        pager.bindsOnScroll = () -> {
            if (loaded[0] && pager.scrolls.get(pager.scrolls.size() - 1) == 1) NextReel.bound(next, REELS, null);
        };
        NextReel.loadingPage(shown);
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.NUDGE_MS);
        assertEquals("Facebook wasn't asked for more reels", 1, shown.runs);
        assertTrue(statusLine(), counted(WindowNextReel.ASKED_MORE));
        idle(WindowNextReel.WAIT_MS + 2 * WindowNextReel.NUDGE_MS);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertEquals("the reel Facebook loaded wasn't taken", List.of("arm next", "hand next", "close", "open", "play next"),
                facebook.calls);
        int moves = pager.scrolls.size();
        idle(WindowNextReel.MORE_WAIT_MS);
        assertEquals("the viewer moved after the window took the next reel", moves, pager.scrolls.size());
        assertEquals("Facebook was asked again", 1, shown.runs);
    }

    /** Asked for more and nothing loaded: the reel plays again after the longer wait, and the same loading page isn't run twice. */
    @Test
    public void askedForMoreAndNothingLoadedTheReelPlaysAgainOnceTheLongerWaitIsOver() {
        NextReelTest.ShownHandler shown = new NextReelTest.ShownHandler();
        NextReel.loadingPage(shown);
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        assertEquals(1, shown.runs);
        assertFalse("gave up before the reels Facebook was asked for could come: " + statusLine(),
                counted(WindowNextReel.NONE_BOUND));
        idle(WindowNextReel.MORE_WAIT_MS - WindowNextReel.WAIT_MS);
        assertTrue(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertEquals("the viewer didn't go back to the reel in the window", -page,
                (int) pager.scrolls.get(pager.scrolls.size() - 1));
        assertEquals(1, shown.runs);
    }

    /**
     * The reel in the window on the viewer's second page, the last reel Facebook loaded, with a reel
     * before it on the first page and Facebook's loading page [footer] high after it, a page high till
     * the pager is measured when [stale]. True is kept in [passed] each time the reel before comes up
     * on top.
     */
    private void onTheLastReelLoaded(int footer, boolean stale, boolean[] passed) {
        View video = videos.get(first);
        pages.get(0).removeView(video);
        pages.get(1).addView(video);
        homes.put(video, pages.get(1));
        player("before", 0);
        pager.endsWith(footer, stale);
        pager.scrollBy(0, page);
        pager.scrolls.clear();
        assertEquals(0, pages.get(1).getTop());
        viewerOpensAround(first);
        pager.bindsOnScroll = () -> {
            if (Math.abs(pages.get(0).getTop()) < page / 2) passed[0] = true;
        };
    }

    /**
     * #750, S22 590 2026-12-18 (Reels tab): the second reel in the window was the last one Facebook
     * had loaded. The move on went a whole page while the loading page after it still had a page's
     * height, the layout by hand left that page 436 high and the viewer came down to close the gap,
     * the reel's page 436 up, and the way back went a whole page from there: the reel before came up
     * on top, 436 up, with the window's reel's top under it. Every end after went back and on through
     * the reel before, the window went black, and back in the app the viewer stood half a page off.
     * The way back puts the window's reel's page where it was, and at the end of what's loaded the
     * viewer doesn't go back a page and on again.
     */
    @Test
    public void theViewerGoesBackToTheWindowsReelWhenItWasTheLastOneLoaded() {
        int footer = page / 5;
        boolean[] passed = {false};
        onTheLastReelLoaded(footer, true, passed);
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        assertTrue(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertEquals("the way back didn't put the window's reel's page on top again", 0, pages.get(1).getTop());
        assertFalse("the reel before the window's came up on top", passed[0]);

        // The reel plays again in the window and ends again, at the end of what's loaded now.
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals("the viewer didn't go down to the loading page", -footer, pages.get(1).getTop());
        idle(WindowNextReel.WAIT_MS);
        assertEquals("the way back didn't put the window's reel's page on top again", 0, pages.get(1).getTop());
        assertFalse("the reel before the window's came up on top", passed[0]);
        idle(WindowNextReel.REPLAY_MS);
        assertTrue(facebook.calls.toString(), facebook.calls.contains("replay first"));
    }

    /**
     * #750: with the window's reel the last one loaded and the loading page after it shorter than a
     * page, the reels Facebook loads after the ask fill pages under the window's reel's, a page less
     * the loading page down, never on top, so the reel bound there was left as one on another page and
     * the window's reel played again. The viewer goes on to the page after the window's reel once there
     * is one, and its reel is taken.
     */
    @Test
    public void aReelLoadedAfterTheLastOneIsMovedOnToAndTaken() {
        int footer = page / 5;
        boolean[] passed = {false};
        onTheLastReelLoaded(footer, false, passed);
        Object next = player("next", -1);
        FrameLayout loaded = new FrameLayout(screen);
        boolean[] bound = {false};
        NextReelTest.ShownHandler shown = new NextReelTest.ShownHandler();
        shown.loads = () -> new Handler(getMainLooper()).postDelayed(() -> {
            // The reels come over the network: the next one's page goes in before the loading page.
            pager.addView(loaded, 2, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View video = new View(screen);
            loaded.addView(video, new FrameLayout.LayoutParams(WIDTH, HEIGHT));
            videos.put(next, video);
            homes.put(video, loaded);
        }, WindowNextReel.WAIT_MS);
        // The page binds its reel as the viewer is scrolled with it laid out.
        pager.bindsOnScroll = () -> {
            if (Math.abs(pages.get(0).getTop()) < page / 2) passed[0] = true;
            if (loaded.getParent() == pager && loaded.getHeight() > 0 && !bound[0]) {
                bound[0] = true;
                NextReel.bound(next, REELS, null);
            }
        };
        NextReel.loadingPage(shown);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals("the viewer didn't go down to the loading page", -footer, pages.get(1).getTop());
        idle(WindowNextReel.NUDGE_MS);
        assertEquals("Facebook wasn't asked for more reels", 1, shown.runs);
        idle(WindowNextReel.WAIT_MS + 2 * WindowNextReel.NUDGE_MS);
        assertTrue("the loaded reel's page was never laid out and bound", bound[0]);
        assertEquals("the reel Facebook loaded wasn't taken", List.of("arm next", "hand next", "close", "open", "play next"),
                facebook.calls);
        assertEquals("the loaded reel's page isn't on top", 0, loaded.getTop());
        idle(WindowNextReel.MORE_WAIT_MS);
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertEquals("the viewer moved off the loaded reel", 0, loaded.getTop());
        assertFalse("the reel before the window's came up on top", passed[0]);
    }

    /**
     * #750: back in the app while the window still waited for the next reel, the viewer stood where
     * the move on left it, the window's reel's page 436 up over the loading page. It goes back to the
     * window's reel's page, and the wait is over.
     */
    @Test
    public void theWindowClosingWhileItWaitsPutsTheViewerBackOnItsReel() {
        int footer = page / 5;
        boolean[] passed = {false};
        onTheLastReelLoaded(footer, false, passed);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertEquals(-footer, pages.get(1).getTop());
        screen.inWindow = false;
        PictureInPicture.shownAgain((View) pager.getParent(), View.VISIBLE);
        idle(0);
        assertEquals("the viewer stayed where the move on left it", 0, pages.get(1).getTop());
        int moves = pager.scrolls.size();
        idle(WindowNextReel.MORE_WAIT_MS);
        assertEquals("the viewer moved after the window closed: " + pager.scrolls, moves, pager.scrolls.size());
        assertFalse(statusLine(), counted(WindowNextReel.NONE_BOUND));
        assertFalse("the reel before the window's came up on top", passed[0]);
    }

    /**
     * The window closing over a viewer whose pages were built at the window's height: the reel before on
     * the first page, the window's reel on the second, and the list come down over both.
     */
    private void closesOverTwoReels(boolean videoBack) {
        View video = videos.get(first);
        pages.get(0).removeView(video);
        pages.get(1).addView(video);
        homes.put(video, pages.get(1));
        player("before", 0);
        viewerOpensAround(first);
        pager.pagesOf(page / 5);
        pager.scrollBy(0, page * 6 / 10);
        pager.scrolls.clear();
        frame();
        assertEquals("the viewer moved in the window", List.of(), pager.scrolls);
        screen.inWindow = false;
        PictureInPicture.shownAgain((View) pager.getParent(), View.VISIBLE);
        if (videoBack) facebook.close(screen);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        // The frame that asks for lays the screen out at the test display's size, so it's put back.
        idle(50);
        layOut();
        frame();
        assertEquals("the viewer moved before its pages filled the screen", List.of(), pager.scrolls);
    }

    private void frame() {
        pager.getViewTreeObserver().dispatchOnGlobalLayout();
    }

    /**
     * #750, S22 590 2026-12-21: two reels had come up at 436 high in the window. Back in the app the
     * pages got the screen's height where they stood, at -872 and 1369 in a list of 2241, and the reel
     * before stayed over the window's reel until a swipe. The viewer goes to the window's reel once.
     */
    @Test
    public void theViewerIsLinedUpOnTheWindowsReelOnceItsPageFillsTheScreen() {
        closesOverTwoReels(true);
        pager.pagesOf(page);
        assertEquals(page - page * 6 / 10, pages.get(1).getTop());
        frame();
        assertEquals("the window's reel isn't at the top", 0, pages.get(1).getTop());
        assertEquals(List.of(page - page * 6 / 10), pager.scrolls);
        assertTrue(statusLine(), counted(WindowNextReel.LINED_UP));
        assertEquals("a video the window never fitted was sized", List.of(), facebook.resizes);

        // From then on the viewer is the user's.
        pager.scrollBy(0, page / 3);
        frame();
        idle(WindowNextReel.LINE_UP_MS);
        frame();
        assertEquals("the viewer was pulled back from a swipe", 2, pager.scrolls.size());
    }

    /** [player]'s reel goes on to one named [name] on page [to], fitted, and its page then binds as one [small] high. */
    private Object goesOnTo(Object player, String name, int to, int small) {
        PictureInPicture.playerEnded(player);
        idle(0);
        Object next = player(name, to);
        NextReel.bound(next, REELS, null);
        idle(0);
        View video = videos.get(next);
        assertSame("the window didn't go on to " + name, windowViewer, video.getParent());
        layOut();
        idle(0);
        layOut();
        // Facebook sizes the video for the page as it stands behind the window.
        video.setLayoutParams(new FrameLayout.LayoutParams(WIDTH, small));
        video.setTranslationY(-small);
        layOut();
        idle(0);
        layOut();
        assertEquals("the video isn't fitted to the window", 334, video.getWidth());
        PictureInPicture.armed(screen, next, null);
        idle(0);
        return next;
    }

    /** The window opening back up into the app, the pages still the window's height. */
    private void opensBackUp() {
        pager.pagesOf(page / 5);
        screen.inWindow = false;
        PictureInPicture.shownAgain((View) pager.getParent(), View.VISIBLE);
        facebook.close(screen);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        idle(50);
        layOut();
        idle(0);
        frame();
    }

    /**
     * #750, S22 591 2026-12-22: the reel after next came up on a page 436 high behind the window, so
     * Facebook gave its video 1080x1920 and moved it 742 px up. Back in the app the page grew to 2241
     * and the video stayed there, the lower half of the screen black, until a swipe away and back.
     * Facebook sizes it for the full page once that fills the screen, and the reel before it too,
     * which a swipe back shows without binding its page again.
     */
    @Test
    public void theReelsThatWereInTheWindowAreSizedForTheirFullPagesOnceItCloses() {
        facebook.shapeRead = 0.5625;
        windowViewer.setLayoutParams(new FrameLayout.LayoutParams(334, 593));
        layOut();
        Object second = goesOnTo(first, "second", 1, page / 5);
        Object third = goesOnTo(second, "third", 2, page / 5);
        opensBackUp();
        assertSame(homes.get(videos.get(third)), videos.get(third).getParent());
        assertEquals("a video was sized before its page filled the screen", List.of(), facebook.resizes);

        pager.pagesOf(page);
        frame();
        assertEquals("the reels weren't sized for their full pages",
                List.of("second " + WIDTH + "x" + page, "third " + WIDTH + "x" + page), facebook.resizes);
        layOut();
        idle(0);
        layOut();
        for (Object reel : List.of(second, third)) {
            View video = videos.get(reel);
            assertEquals("the video kept the small page's height", page, video.getHeight());
            assertEquals("the video kept the small page's place", 0f, video.getTranslationY(), 0f);
        }

        // Once: from then on the page is Facebook's.
        frame();
        idle(WindowNextReel.LINE_UP_MS);
        frame();
        assertEquals(2, facebook.resizes.size());
    }

    /** Facebook's registry for the bar at the bottom of the viewer: which reel each call handed it to. */
    private static final class Bar implements ProgressBar.HandOverAgain {
        final Object registry = new Object();
        final LinearLayout label;
        final SeekBar bar;
        final List<Object> again = new ArrayList<>();
        String held;

        Bar(Context context) {
            label = new LinearLayout(context);
            bar = new SeekBar(context);
            FrameLayout both = new FrameLayout(context);
            both.addView(label);
            both.addView(bar);
        }

        /** Facebook asking for the bar for the reel with [id], as its page shows. */
        void asks(String id) {
            ProgressBar.asksHandOver(registry, this, this, id, this, this, this, 1, 0);
            ProgressBar.handsOver(label, bar, held, id);
            if (!id.equals(held)) ProgressBar.mounts(label, null);
            held = id;
            ProgressBar.leftOnLastReel();
        }

        @Override
        public Object swapBarInfo(Object scrubber, Object info) {
            return null;
        }

        @Override
        public void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                             Object origin, Integer key, int index) {
            again.add(reel);
            asks((String) reel);
        }
    }

    /**
     * #750, S22 591 2026-12-22: as the window closed, three pages its height showed at once and each
     * asked for the progress bar. The reel after the window's asked last and kept it: 0:00 of 0:31,
     * standing still, over a reel of 3:46 that played on.
     */
    @Test
    public void theProgressBarGoesToTheWindowsReelOnceItsPageFillsTheScreen() {
        Bar bar = new Bar(screen);
        ProgressBar.handOverAgainForTests = bar;
        facebook.ids.put(first, "windows");
        closesOverTwoReels(true);
        bar.asks("windows");
        bar.asks("before");
        bar.asks("after");
        pager.pagesOf(page);
        frame();
        assertEquals("the bar moved while Facebook was still handing it on", List.of(), bar.again);
        idle(WindowNextReel.BAR_LOOK_MS);
        assertEquals("the bar stayed with another reel", "windows", bar.held);
        assertEquals(List.of("windows"), bar.again);
        assertTrue(statusLine(), counted(WindowNextReel.BAR_BACK));

        // Facebook hands it on once more, late.
        bar.asks("after");
        idle(WindowNextReel.BAR_LOOK_MS);
        assertEquals("windows", bar.held);
        idle(WindowNextReel.LINE_UP_MS);
        assertEquals("the bar was handed over with the right reel holding it", 2, bar.again.size());
    }

    @Test
    public void theProgressBarIsLeftWithTheReelSwipedToAfterTheWindowClosed() {
        Bar bar = new Bar(screen);
        ProgressBar.handOverAgainForTests = bar;
        facebook.ids.put(first, "windows");
        closesOverTwoReels(true);
        bar.asks("windows");
        pager.pagesOf(page);
        frame();
        pager.scrollBy(0, page);
        bar.asks("after");
        idle(WindowNextReel.LINE_UP_MS);
        assertEquals("the bar was taken from the reel swiped to", "after", bar.held);
        assertEquals(List.of(), bar.again);
    }

    @Test
    public void aHandOverIsKeptOnlyForAMomentAndOnlyWithTheSwitchOn() {
        Bar bar = new Bar(screen);
        ProgressBar.handOverAgainForTests = bar;
        bar.asks("one");
        bar.asks("two");
        idle(ProgressBar.ASKED_KEPT_MS);
        assertFalse("a hand-over was kept for good, its screen with it", ProgressBar.handsTo("one"));

        Settings.NEXT_REEL_IN_WINDOW.save(false);
        bar.asks("one");
        bar.asks("two");
        assertFalse("a hand-over was kept with the switch off", ProgressBar.handsTo("one"));
        assertEquals(List.of(), bar.again);
    }

    @Test
    public void withTheWindowsReelOnNoPageTheLowestOneOnTheScreenIsItsReel() {
        closesOverTwoReels(false);
        pager.pagesOf(page);
        frame();
        assertEquals("a page was picked before the reel had time to show", List.of(), pager.scrolls);
        idle(WindowNextReel.GUESS_MS);
        assertEquals("the window's reel isn't at the top", 0, pages.get(1).getTop());
        assertEquals(1, pager.scrolls.size());
    }

    @Test
    public void aSwipeToAnotherReelIsLeftWhereItWent() {
        closesOverTwoReels(true);
        pager.pagesOf(page);
        pager.scrollBy(0, 2 * page - pager.offset());
        pager.scrolls.clear();
        assertEquals(0, pages.get(2).getTop());
        frame();
        idle(WindowNextReel.LINE_UP_MS);
        assertEquals("the viewer left the reel swiped to", List.of(), pager.scrolls);
    }

    @Test
    public void withTheSwitchOffTheViewerIsLeftAsFacebookHasIt() {
        closesOverTwoReels(true);
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        pager.pagesOf(page);
        frame();
        idle(WindowNextReel.LINE_UP_MS);
        assertEquals("the viewer moved with the switch off", List.of(), pager.scrolls);
    }

    /** The window's viewer closes and opens again around each next reel, with the screen still in the window. */
    @Test
    public void theViewerIsntLinedUpWhileTheWindowIsOpen() {
        PictureInPicture.hiding((View) pager.getParent());
        PictureInPicture.shownAgain((View) pager.getParent(), View.VISIBLE);
        ((View) pager.getParent()).setVisibility(View.VISIBLE);
        pager.scrollBy(0, page / 3);
        pager.scrolls.clear();
        frame();
        idle(WindowNextReel.LINE_UP_MS);
        assertEquals("the viewer moved in the window", List.of(), pager.scrolls);
    }

    @Test
    public void aReelTheWindowWontTakeMovesTheViewerBack() {
        facebook.arms = false;
        PictureInPicture.playerEnded(first);
        idle(0);
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(List.of("arm next"), facebook.calls);
        assertEquals(List.of(page, -page), pager.scrolls);
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of("arm next", "replay first"), facebook.calls);
    }

    @Test
    public void theNextReelIsHandedToTheWindowsViewerBeforeItOpens() {
        // #626: Facebook's window viewer moves in the video of the player ReelsPipUtil armed, and its
        // arming changes nothing while the window is open, so the viewer opened again around the reel
        // that ended, black, while the next reel played behind it (S22, 588).
        PictureInPicture.playerEnded(first);
        idle(0);
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        List<String> calls = facebook.calls;
        assertTrue(calls.toString(), calls.indexOf("hand next") >= 0 && calls.indexOf("hand next") < calls.indexOf("open"));
        assertTrue(calls.toString(), calls.indexOf("hand next") < calls.indexOf("close"));
    }

    @Test
    public void aViewerThatCantTakeTheNextReelKeepsTheOneThatEnded() {
        facebook.hands = false;
        PictureInPicture.playerEnded(first);
        idle(0);
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals("the window wasn't armed for its own reel again", List.of("arm next", "hand next", "arm first"), facebook.calls);
        assertEquals(List.of(page, -page), pager.scrolls);
        assertFalse(statusLine(), counted(WindowNextReel.MOVED_ON));
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of("arm next", "hand next", "arm first", "replay first"), facebook.calls);
    }

    @Test
    public void offAReelThatStandsStillAtItsEndInTheWindowPlaysAgainFromItsStart() {
        // #626: Facebook's loop took the reel back to its first frame and it stopped there, with no sound.
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("the switch off moved the viewer", pager.scrolls.isEmpty());
        assertTrue(facebook.calls.isEmpty());
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of("replay first"), facebook.calls);
        assertTrue(statusLine(), counted(WindowNextReel.REPLAYED));
        assertTrue("the switch off moved the viewer", pager.scrolls.isEmpty());
    }

    @Test
    public void aReelThatLoopsOnItsOwnIsLeftPlaying() {
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        facebook.playing.add(first);
        PictureInPicture.playerEnded(first);
        idle(WindowNextReel.REPLAY_MS);
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());
        assertFalse(statusLine(), counted(WindowNextReel.REPLAYED));
    }

    @Test
    public void aReelWithNoLoopCheckHeardIsTakenForOneThatLoops() {
        // Without Clean up Reels the loop check isn't hooked, and a reel loops as Facebook has it.
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        facebook.loops = null;
        PictureInPicture.playerEnded(first);
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of("replay first"), facebook.calls);
    }

    @Test
    public void aVideoWhoseEndAsksNoLoopStaysAtItsEnd() {
        // Play reels once tells the end no, as on the Reels tab, and so does Facebook for a video
        // that isn't a reel. It stays on its last frame, with or without the switch.
        facebook.loops = false;
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        PictureInPicture.playerEnded(first);
        idle(WindowNextReel.REPLAY_MS);
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());

        Settings.NEXT_REEL_IN_WINDOW.save(true);
        PictureInPicture.playerEnded(first);
        idle(0);
        idle(WindowNextReel.WAIT_MS);
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of(page, -page, page, 1, -1, -page), pager.scrolls);
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());
        assertFalse(statusLine(), counted(WindowNextReel.REPLAYED));
    }

    @Test
    public void aReelNoLongerInTheWindowIsNotStartedAgain() {
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        PictureInPicture.playerEnded(first);
        idle(0);
        screen.inWindow = false;
        idle(WindowNextReel.REPLAY_MS);
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());
    }

    @Test
    public void aReelThatEndedAsTheWindowOpenedMovesOn() {
        // Home as a reel ended: its end came before the window was open, and the window stayed black (S22, 590, #750).
        screen.inWindow = false;
        PictureInPicture.playerEnded(first);
        idle(WindowNextReel.REPLAY_MS);
        assertTrue("a reel ending full screen moved the viewer", pager.scrolls.isEmpty());
        screen.inWindow = true;
        idle(WindowNextReel.REPLAY_MS);
        assertEquals("the viewer behind the window wasn't moved on", List.of(page), pager.scrolls);
        assertTrue(statusLine(), counted(WindowNextReel.ENDED_EARLY));
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertEquals(List.of("arm next", "hand next", "close", "open", "play next"), facebook.calls);
    }

    @Test
    public void offAReelThatEndedAsTheWindowOpenedPlaysAgain() {
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        screen.inWindow = false;
        PictureInPicture.playerEnded(first);
        idle(0);
        screen.inWindow = true;
        idle(WindowNextReel.REPLAY_MS);
        idle(WindowNextReel.REPLAY_MS);
        assertEquals(List.of("replay first"), facebook.calls);
        assertTrue("the switch off moved the viewer", pager.scrolls.isEmpty());
    }

    @Test
    public void aReelPlayingAgainAfterItsEndOpensTheWindowAsItIs() {
        screen.inWindow = false;
        PictureInPicture.playerEnded(first);
        facebook.playing.add(first);
        idle(WindowNextReel.REPLAY_MS);
        facebook.playing.clear();
        screen.inWindow = true;
        idle(WindowNextReel.EARLY_LOOKS * WindowNextReel.REPLAY_MS);
        assertTrue("a reel that played on moved the viewer", pager.scrolls.isEmpty());
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());
    }

    @Test
    public void aReelThatStoodAtItsEndLongBeforeTheWindowIsLeft() {
        screen.inWindow = false;
        PictureInPicture.playerEnded(first);
        idle((WindowNextReel.EARLY_LOOKS + 1) * WindowNextReel.REPLAY_MS);
        screen.inWindow = true;
        idle(WindowNextReel.EARLY_LOOKS * WindowNextReel.REPLAY_MS);
        assertTrue(pager.scrolls.toString(), pager.scrolls.isEmpty());
        assertTrue(facebook.calls.toString(), facebook.calls.isEmpty());
    }

    @Test
    public void offOrWithNoWindowNothingMoves() {
        Settings.NEXT_REEL_IN_WINDOW.save(false);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("the switch off moved the viewer", pager.scrolls.isEmpty());

        Settings.NEXT_REEL_IN_WINDOW.save(true);
        PictureInPicture.playerEnded(player("elsewhere", -1));
        idle(0);
        assertTrue("a reel not in the window moved the viewer", pager.scrolls.isEmpty());

        screen.inWindow = false;
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("a reel ending full screen moved the viewer", pager.scrolls.isEmpty());

        screen.inWindow = true;
        Settings.PICTURE_IN_PICTURE.save(false);
        PictureInPicture.playerEnded(first);
        idle(0);
        assertTrue("Picture-in-picture off moved the viewer", pager.scrolls.isEmpty());
        NextReel.bound(player("next", 1), REELS, null);
        idle(0);
        assertTrue(facebook.calls.isEmpty());
    }
}
