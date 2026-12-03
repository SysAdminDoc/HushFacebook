/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.recyclerview.widget.RecyclerView;

import com.facebook.inspiration.activity.InspirationCameraActivity;
import com.facebook.stories.viewer.activity.StoryViewerActivity;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSystemClock;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Burn-in guard (#288): with a video filling the screen, what sits beside it on the way up to the
 * content frame dims after the Dim after wait, the video and the views holding it don't, a tap on the
 * video leaves the dim and a tap on a button or a swipe ends it. Off, Pause and a video that doesn't
 * fill the screen leave Facebook's views as they were.
 *
 * <p>The page is laid out like a reel: the TextureView, a layer over it the size of the video that
 * takes the taps that pause it, the button column at the right and the caption at the bottom, all
 * in one page in a pager, with a top bar beside the pager.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
public class BurnInGuardTest {
    /** The Dim after choice to start with. */
    private static final long IDLE = BurnInWait.FIVE_SECONDS.millis;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private int W, H;
    private ActivityController<Activity> controller;
    private Activity activity;
    private FrameLayout root;
    private FrameLayout pager;
    private FrameLayout page;
    private TextureView video;
    private View tapLayer;
    private FrameLayout column;
    private View like;
    private View caption;
    private View topBar;

    @Before
    public void setUp() {
        Settings.BURN_IN_GUARD.resetToDefault();
        Settings.BURN_IN_WAIT.resetToDefault();
        Settings.BURN_IN_STAY_DIM.resetToDefault();
        Settings.BURN_IN_LEVEL.resetToDefault();
        Settings.BURN_IN_FADE.resetToDefault();
        Settings.BURN_IN_TAP_BACK.resetToDefault();
        PauseForTests.resume();
        BurnInGuard.resetForTests();
        HookStatus.clear();
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        W = activity.getWindow().getDecorView().getWidth();
        H = activity.getWindow().getDecorView().getHeight();
        assertTrue("the test window has a size", W > 0 && H > 0);

        root = new FrameLayout(activity);
        activity.setContentView(root);
        pager = new FrameLayout(activity);
        root.addView(pager, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page = new FrameLayout(activity);
        pager.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        video = new TextureView(activity);
        page.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tapLayer = new View(activity);
        tapLayer.setOnClickListener(view -> { });
        page.addView(tapLayer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        column = new FrameLayout(activity);
        place(page, column, W - 140, 1500, W - 20, 1860);
        like = button(column, 0, 0, 120, 120);
        caption = new View(activity);
        caption.setOnClickListener(view -> { });
        place(page, caption, 30, 1950, 630, 2050);
        topBar = new View(activity);
        place(root, topBar, 0, 0, W, 150);
        layout();
        controller.windowFocusChanged(true);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the window has focus", activity.getWindow().getDecorView().hasWindowFocus());
    }

    @After
    public void tearDown() {
        BurnInGuard.resetForTests();
        controller.close();
        Settings.BURN_IN_GUARD.resetToDefault();
        Settings.BURN_IN_WAIT.resetToDefault();
        Settings.BURN_IN_STAY_DIM.resetToDefault();
        Settings.BURN_IN_LEVEL.resetToDefault();
        Settings.BURN_IN_FADE.resetToDefault();
        Settings.BURN_IN_TAP_BACK.resetToDefault();
        animationScale(1f);
        PauseForTests.resume();
        HookStatus.clear();
    }

    @Test
    public void offToStartAndNothingDimsOrListens() {
        assertEquals(BurnInMode.OFF, Settings.BURN_IN_GUARD.get());
        Object before = activity.getWindow().getCallback();
        BurnInGuard.resumed(activity);
        after(IDLE * 3);
        assertUp("off");
        assertFalse("no layout listener while off", BurnInGuard.watchingLayoutsForTests());
        assertSame("no touch watcher while off", before, activity.getWindow().getCallback());
        assertEquals(-1L, BurnInGuard.nextPassAtForTests());
    }

    @Test
    public void whatSitsBesideTheVideoDimsAndTheVideosOwnBranchDoesnt() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        assertTrue(BurnInGuard.watchingLayoutsForTests());
        after(IDLE - 100);
        assertUp("before five seconds");
        after(200);
        assertDimmed("after five seconds");
        assertEquals("the video's page", 1f, page.getAlpha(), 0f);
        assertEquals("the pager", 1f, pager.getAlpha(), 0f);
        assertEquals("the screen", 1f, root.getAlpha(), 0f);
        assertEquals("a button inside the column isn't dimmed twice", 1f, like.getAlpha(), 0f);
        assertEquals("the layer that takes the video's taps", BurnInGuard.IDLE_LEVEL, tapLayer.getAlpha(), 0f);
        assertEquals("Dim alone never moves the screen", 0f, root.getTranslationX(), 0f);
        assertTrue(reported(BurnInGuard.COUNT_DIMMED));
    }

    /** A feed video that takes 58% of the window isn't the Reels screen. */
    @Test
    public void aVideoThatDoesntFillTheScreenIsLeftAlone() {
        page.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (H * 0.58f)));
        layout();
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Object before = activity.getWindow().getCallback();
        BurnInGuard.resumed(activity);
        assertNull(BurnInGuard.reelOf(activity.getWindow().getDecorView()));
        after(IDLE * 3);
        assertUp("a 58% video");
        assertSame("touches aren't watched off the Reels screen", before, activity.getWindow().getCallback());
        assertEquals(-1L, BurnInGuard.nextPassAtForTests());
    }

    /** The camera's preview fills the screen as a reel does, and its shutter stays as it is (S22, 585). */
    @Test
    public void theCameraIsLeftAlone() {
        ActivityController<InspirationCameraActivity> camera = Robolectric.buildActivity(InspirationCameraActivity.class).setup();
        try {
            Activity screen = camera.get();
            FrameLayout frame = new FrameLayout(screen);
            screen.setContentView(frame);
            frame.addView(new TextureView(screen), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View shutter = new View(screen);
            shutter.setOnClickListener(view -> { });
            place(frame, shutter, W / 2 - 90, H - 400, W / 2 + 90, H - 220);
            View decor = screen.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, W, H);
            camera.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNotNull("the preview fills the screen", BurnInGuard.reelOf(decor));
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM_AND_SHIFT);

            BurnInGuard.resumed(screen);
            after(IDLE * 3);

            assertEquals("the shutter", 1f, shutter.getAlpha(), 0f);
            assertEquals("the screen stays put", 0f, frame.getTranslationX(), 0f);
            assertEquals(-1L, BurnInGuard.nextPassAtForTests());
        } finally {
            camera.close();
        }
    }

    /** The story viewer's window shows the feed through it, so a step would uncover a strip of the feed (#369). */
    @Test
    public void aSeeThroughScreenDimsButNeverMoves() {
        ActivityController<Activity> story = Robolectric.buildActivity(Activity.class);
        story.get().setTheme(android.R.style.Theme_Translucent_NoTitleBar);
        story.setup();
        try {
            Activity screen = story.get();
            assertTrue(BurnInGuard.seeThrough(screen));
            assertFalse("the Reels screen isn't see-through", BurnInGuard.seeThrough(activity));
            FrameLayout frame = new FrameLayout(screen);
            screen.setContentView(frame);
            frame.addView(new TextureView(screen), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View reply = new View(screen);
            reply.setOnClickListener(view -> { });
            place(frame, reply, 30, H - 300, W - 30, H - 150);
            View decor = screen.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, W, H);
            story.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertNotNull("the story's video fills the screen", BurnInGuard.reelOf(decor));
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM_AND_SHIFT);

            BurnInGuard.resumed(screen);
            View content = screen.findViewById(android.R.id.content);
            // Once around the nine places the Reels screen would move to.
            for (int place = 0; place < 9; place++) {
                after(BurnInGuard.SHIFT_EVERY_MS);
                assertEquals("the story stays put", 0f, content.getTranslationX(), 0f);
                assertEquals("the story stays put", 0f, content.getTranslationY(), 0f);
            }
            assertEquals("its reply bar still dims", BurnInGuard.IDLE_LEVEL, reply.getAlpha(), 0f);
        } finally {
            story.close();
        }
    }

    /**
     * A photo story has no video surface: the photo and the layer over it holding the story's button
     * stand in for one, so the header, the tap zones and the reply bar dim, and the photo and what its
     * layer holds don't (#401, laid out as 585's story card on an S22; #523). The same screen outside
     * the story viewer is left alone.
     */
    @Test
    public void aPhotoStoryDimsAroundThePhotoAndOnlyInTheStoryViewer() {
        ActivityController<StoryViewerActivity> story = Robolectric.buildActivity(StoryViewerActivity.class).setup();
        try {
            Activity screen = story.get();
            View[] card = photoStory(screen);
            View decor = screen.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, W, H);
            story.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

            BurnInGuard.resumed(screen);
            assertNotNull("the photo stands in for the video", BurnInGuard.reelOf(decor));
            after(IDLE + 100);
            assertEquals("the photo", 1f, card[0].getAlpha(), 0f);
            assertEquals("the layer over it", 1f, card[1].getAlpha(), 0f);
            assertEquals("the card", 1f, card[6].getAlpha(), 0f);
            assertEquals("the story's button", 1f, shownAlpha(card[2]), 0f);
            assertEquals("the header", BurnInGuard.IDLE_LEVEL, card[3].getAlpha(), 0f);
            assertEquals("the next tap zone", BurnInGuard.IDLE_LEVEL, card[4].getAlpha(), 0f);
            assertEquals("the reply bar", BurnInGuard.IDLE_LEVEL, card[5].getAlpha(), 0f);

            // A tap on the story's button brings them back.
            tapOnIn(screen, card[2]);
            assertEquals("the header after a tap", 1f, card[3].getAlpha(), 0f);
            BurnInGuard.paused(screen);
        } finally {
            story.close();
        }

        View[] card = photoStory(activity);
        layout();
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        assertNull("no stand-in outside the story viewer", BurnInGuard.reelOf(activity.getWindow().getDecorView()));
        after(IDLE * 3);
        assertEquals("the header", 1f, card[3].getAlpha(), 0f);
        assertEquals("the reply bar", 1f, card[5].getAlpha(), 0f);
    }

    /**
     * With Debug logging on, the Debug report says what a story's dim pass kept bright and what it
     * dimmed, biggest first, each with its box and whether it takes taps (#523: a note story came
     * out blurred, and the report shows which of its views the guard took for controls). Off,
     * nothing is kept.
     */
    @Test
    public void theDebugReportSaysWhatAStoryKeptAndDimmed() {
        ActivityController<StoryViewerActivity> story = Robolectric.buildActivity(StoryViewerActivity.class).setup();
        try {
            Activity screen = story.get();
            View[] card = photoStory(screen);
            View decor = screen.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, W, H);
            story.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

            BurnInGuard.resumed(screen);
            after(IDLE + 100);
            assertEquals("dimmed", BurnInGuard.IDLE_LEVEL, card[3].getAlpha(), 0f);
            assertTrue("nothing kept with Debug logging off", BurnInGuard.REPORT.lines().isEmpty());

            BaseSettings.DEBUG.save(true);
            after(BurnInGuard.KEEP_MS + 100);
            List<String> lines = BurnInGuard.REPORT.lines();
            assertEquals("BURN-IN GUARD", BurnInGuard.REPORT.title());
            assertTrue(BurnInGuard.REPORT.isAppState());
            assertTrue(lines.get(0), lines.get(0).startsWith("story viewer, last dimmed 0 s before this report"));
            assertEquals("window " + W + "x" + H, lines.get(1));
            List<String> kept = new ArrayList<>();
            List<String> dimmed = new ArrayList<>();
            for (String line : lines) {
                if (line.startsWith("kept: ")) kept.add(line);
                if (line.startsWith("dimmed: ")) dimmed.add(line);
            }
            long window = (long) W * H;
            assertEquals("the photo and the layer over it: " + lines, 2, kept.size());
            assertTrue(lines.toString(), kept.contains("kept: " + BurnInGuard.describe(card[0], window)));
            assertTrue(lines.toString(), kept.contains("kept: " + BurnInGuard.describe(card[1], window)));
            assertTrue("the layer holds the button", BurnInGuard.describe(card[1], window).startsWith("FrameLayout [0,"));
            assertTrue("the layer holds the button", BurnInGuard.describe(card[1], window).endsWith(", 1 children"));
            assertEquals("the header, the tap zone and the reply bar: " + lines, 3, dimmed.size());
            for (String line : dimmed) assertTrue(line, line.endsWith(", takes taps"));
            assertEquals("the tall tap zone first", "dimmed: " + BurnInGuard.describe(card[4], window), dimmed.get(0));
            assertEquals("the reply bar last", "dimmed: " + BurnInGuard.describe(card[5], window), dimmed.get(2));
            BurnInGuard.paused(screen);
        } finally {
            BaseSettings.DEBUG.resetToDefault();
            story.close();
        }
    }

    /**
     * A story card with a photo and no video: the photo, the layer over it, the button on that layer,
     * the header, the next tap zone, the reply bar under the card, and the card.
     */
    private View[] photoStory(Activity screen) {
        FrameLayout frame = new FrameLayout(screen);
        screen.setContentView(frame);
        FrameLayout card = new FrameLayout(screen);
        int bottom = H * 83 / 100;
        place(frame, card, 0, 50, W, bottom);
        View photo = new View(screen);
        card.addView(photo, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout layer = new FrameLayout(screen);
        card.addView(layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View learnMore = clickable(screen);
        place(layer, learnMore, W / 3, bottom - 450, W * 2 / 3, bottom - 330);
        View header = clickable(screen);
        place(card, header, 0, 0, W, 200);
        View next = clickable(screen);
        place(card, next, W - 160, 0, W, bottom - 50);
        View reply = clickable(screen);
        place(frame, reply, 0, bottom + 20, W, bottom + 200);
        return new View[]{photo, layer, learnMore, header, next, reply, card};
    }

    /**
     * A note story (#523): the note's bubble with the friend's picture and the note's text, on a
     * layer over the story. The header, the next tap zone and the reply bar dim, and the note never
     * does, a text note's or a song note's, whose song plays on a video the card's size.
     */
    @Test
    public void aTextNoteStaysBrightAndOnlyTheStoryControlsDim() {
        noteStoryDims(false);
    }

    @Test
    public void aSongNoteStaysBrightOverItsVideoAndOnlyTheStoryControlsDim() {
        noteStoryDims(true);
    }

    private void noteStoryDims(boolean song) {
        String kind = song ? "a song note's " : "a text note's ";
        ActivityController<StoryViewerActivity> story = Robolectric.buildActivity(StoryViewerActivity.class).setup();
        try {
            Activity screen = story.get();
            View[] note = noteStory(screen, song);
            View decor = screen.getWindow().getDecorView();
            decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, W, H);
            story.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

            BurnInGuard.resumed(screen);
            assertNotNull(kind + "story is guarded", BurnInGuard.reelOf(decor));
            after(IDLE + 100);
            assertEquals(kind + "bubble", 1f, shownAlpha(note[0]), 0f);
            assertEquals(kind + "picture", 1f, shownAlpha(note[1]), 0f);
            assertEquals(kind + "text", 1f, shownAlpha(note[2]), 0f);
            assertEquals(kind + "story", 1f, shownAlpha(note[6]), 0f);
            assertEquals(kind + "header", BurnInGuard.IDLE_LEVEL, shownAlpha(note[3]), 0f);
            assertEquals(kind + "next tap zone", BurnInGuard.IDLE_LEVEL, shownAlpha(note[4]), 0f);
            assertEquals(kind + "reply bar", BurnInGuard.IDLE_LEVEL, shownAlpha(note[5]), 0f);
            BurnInGuard.paused(screen);
        } finally {
            story.close();
        }
    }

    /**
     * A note story's card: the note's bubble, the picture and the text in it, the header, the next tap
     * zone, the reply bar under the card, and what the story shows under the note, a video the card's
     * size for a song note or a plain background for a text one. The bubble sits on a layer the
     * card's size, as Facebook's note sticker overlay does.
     */
    private View[] noteStory(Activity screen, boolean song) {
        FrameLayout frame = new FrameLayout(screen);
        screen.setContentView(frame);
        FrameLayout card = new FrameLayout(screen);
        int bottom = H * 83 / 100;
        place(frame, card, 0, 50, W, bottom);
        View under = song ? new TextureView(screen) : new View(screen);
        card.addView(under, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout layer = new FrameLayout(screen);
        card.addView(layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout bubble = new FrameLayout(screen);
        bubble.setOnClickListener(clicked -> { });
        place(layer, bubble, W / 6, bottom / 3, W * 5 / 6, bottom / 2);
        View picture = new View(screen);
        place(bubble, picture, 20, 20, 140, 140);
        View text = new View(screen);
        place(bubble, text, 160, 20, W * 2 / 3 - 20, 200);
        View header = clickable(screen);
        place(card, header, 0, 0, W, 200);
        View next = clickable(screen);
        place(card, next, W - 160, 0, W, bottom - 50);
        View reply = clickable(screen);
        place(frame, reply, 0, bottom + 20, W, bottom + 200);
        return new View[]{bubble, picture, text, header, next, reply, card};
    }

    /**
     * #523 on 0.26.0, a note story on a 1080x2400 phone laid out the way its Debug report saw it:
     * the note's parts sit beside the story's layers in one host, not in a layer, every box here
     * the report's. The note's picture, its text, the part that takes taps and the small icon
     * between the header and the reply bar stay bright. The header, the button in it, the two tap
     * zones running the story's height, the strip over the reply bar and the reply bar dim, and so
     * does Hushfacebook's story eye, though it sits in the middle.
     */
    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    public void aTextNoteBesideTheStoryLayersStaysBright() {
        storyBesideItsLayers(true, false);
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    public void aSongNoteBesideTheStoryLayersStaysBright() {
        storyBesideItsLayers(true, true);
    }

    /** The same story with no note, a photo's, dims as it always did: the header, the tap zones, the strip and the reply bar. */
    @Test
    @Config(qualifiers = "w360dp-h800dp-xxhdpi")
    public void aPhotoStoryLaidOutTheSameWayKeepsItsLook() {
        storyBesideItsLayers(false, false);
    }

    private void storyBesideItsLayers(boolean note, boolean song) {
        String kind = !note ? "a photo story's " : song ? "a song note's " : "a text note's ";
        ActivityController<StoryViewerActivity> story = Robolectric.buildActivity(StoryViewerActivity.class).setup();
        try {
            Activity screen = story.get();
            FrameLayout frame = new FrameLayout(screen);
            screen.setContentView(frame);
            FrameLayout page = new FrameLayout(screen);
            place(frame, page, 0, 0, 1080, 2356);
            FrameLayout host = new FrameLayout(screen);
            page.addView(host, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout media = new FrameLayout(screen);
            place(host, media, 0, 130, 1080, 2050);
            View under = song ? new TextureView(screen) : new View(screen);
            media.addView(under, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            place(host, new View(screen), 0, 130, 1080, 2050);
            place(host, new View(screen), 0, 130, 1080, 2050);
            View back = clickable(screen);
            place(host, back, 0, 130, 162, 2050);
            View next = clickable(screen);
            place(host, next, 918, 130, 1080, 2050);
            View header = holding(screen, 1);
            place(host, header, 0, 130, 1080, 412);
            View button = clickable(screen);
            place(host, button, 717, 226, 827, 336);
            List<View> parts = new ArrayList<>();
            if (note) {
                View picture = new View(screen);
                place(host, picture, 304, 912, 777, 1385);
                View text = holding(screen, 1);
                place(host, text, 244, 595, 756, 816);
                View tapped = holding(screen, 2);
                tapped.setOnClickListener(clicked -> { });
                place(host, tapped, 701, 1488, 976, 1754);
                View icon = new View(screen);
                place(host, icon, 386, 803, 419, 836);
                parts.add(picture);
                parts.add(text);
                parts.add(tapped);
                parts.add(icon);
            }
            View strip = holding(screen, 1);
            place(host, strip, 0, 2017, 1080, 2050);
            View reply = holding(screen, 1);
            place(host, reply, 0, 2050, 1080, 2226);
            FrameLayout decor = (FrameLayout) screen.getWindow().getDecorView();
            View eye = clickable(screen);
            place(decor, eye, 920, 1680, 1040, 1800);
            BurnInGuard.overlay(eye);
            decor.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY));
            decor.layout(0, 0, 1080, 2400);
            story.windowFocusChanged(true);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

            BurnInGuard.resumed(screen);
            assertNotNull(kind + "story is guarded", BurnInGuard.reelOf(decor));
            after(IDLE + 100);
            assertEquals("the reporter's window", 1080, decor.getWidth());
            assertEquals("the reporter's window", 2400, decor.getHeight());
            assertEquals(kind + "picture", 1f, shownAlpha(under), 0f);
            String[] names = {"picture", "text", "part that takes taps", "icon"};
            for (int i = 0; i < parts.size(); i++) {
                assertEquals(kind + names[i], 1f, shownAlpha(parts.get(i)), 0f);
            }
            assertEquals(kind + "header", BurnInGuard.IDLE_LEVEL, shownAlpha(header), 0f);
            assertEquals(kind + "button in the header", BurnInGuard.IDLE_LEVEL, shownAlpha(button), 0f);
            assertEquals(kind + "back tap zone", BurnInGuard.IDLE_LEVEL, shownAlpha(back), 0f);
            assertEquals(kind + "next tap zone", BurnInGuard.IDLE_LEVEL, shownAlpha(next), 0f);
            assertEquals(kind + "strip over the reply bar", BurnInGuard.IDLE_LEVEL, shownAlpha(strip), 0f);
            assertEquals(kind + "reply bar", BurnInGuard.IDLE_LEVEL, shownAlpha(reply), 0f);
            assertEquals(kind + "story eye", BurnInGuard.IDLE_LEVEL, shownAlpha(eye), 0f);
            BurnInGuard.paused(screen);
        } finally {
            story.close();
        }
    }

    /** A Litho host stand-in holding [children] views. */
    private static View holding(Activity screen, int children) {
        FrameLayout host = new FrameLayout(screen);
        for (int i = 0; i < children; i++) host.addView(new View(screen));
        return host;
    }

    /** The share of its own drawing [view] shows at: its alpha times every parent's. */
    private static float shownAlpha(View view) {
        float alpha = 1f;
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) alpha *= ((View) at).getAlpha();
        return alpha;
    }

    private static View clickable(Activity screen) {
        View view = new View(screen);
        view.setOnClickListener(clicked -> { });
        return view;
    }

    private static void tapOnIn(Activity screen, View view) {
        float[] at = middleOf(view);
        long now = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(now, now, action, at[0], at[1], 0);
            try {
                screen.getWindow().getDecorView().dispatchTouchEvent(event);
            } finally {
                event.recycle();
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /**
     * A wide video opened from the feed plays small on a page of Facebook's full-screen viewer, a page
     * the pager's own size, and the same video in a post of the feed is left alone (#370). The pager
     * is a list holding just that video, so it doesn't scroll (585 on the emulator).
     */
    @Test
    public void aWideVideoOnAFullScreenViewerPageDimsAndInAPostDoesnt() {
        FrameLayout screen = new FrameLayout(activity);
        activity.setContentView(screen);
        RecyclerView pagerView = new RecyclerView(activity, false);
        screen.addView(pagerView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout onePage = new FrameLayout(activity);
        pagerView.addView(onePage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextureView wide = new TextureView(activity);
        place(onePage, wide, 0, H / 3, W, H / 3 + W * 9 / 16);
        View share = button(onePage, W - 140, H - 600, W - 20, H - 480);
        View bar = new View(activity);
        place(screen, bar, 0, 0, W, 150);
        layout();
        View decor = activity.getWindow().getDecorView();
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

        assertSame("the page is the viewer's own size", wide, BurnInGuard.reelOf(decor));
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertEquals("the viewer's buttons", BurnInGuard.IDLE_LEVEL, share.getAlpha(), 0f);
        assertEquals("the viewer's top bar", BurnInGuard.IDLE_LEVEL, bar.getAlpha(), 0f);
        assertEquals("the video", 1f, wide.getAlpha(), 0f);

        // A post in the feed: a page of the list, shorter than it.
        BurnInGuard.paused(activity);
        onePage.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (H * 0.8f)));
        layout();
        assertNull(BurnInGuard.reelOf(decor));
        BurnInGuard.resumed(activity);
        after(IDLE * 3);
        assertEquals("a post's buttons", 1f, share.getAlpha(), 0f);
        assertEquals("the feed's top bar", 1f, bar.getAlpha(), 0f);

        // The same page in a frame that's neither a list nor scrolls isn't a viewer's page.
        BurnInGuard.paused(activity);
        screen.removeView(pagerView);
        pagerView.removeView(onePage);
        FrameLayout frame = new FrameLayout(activity);
        screen.addView(frame, 0, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(onePage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        layout();
        assertNull("a frame the page's size", BurnInGuard.reelOf(decor));
    }

    /**
     * A sideways reel plays small in the middle of its row on the Reels tab, on a page that is a
     * row of the Reels list. Made for another setup, the row runs past the list and the caption
     * hides below the screen until a drag (#620), and as the row wasn't the list's exact height
     * the reel never dimmed (#642). A row of the Reels list counts once it's settled, taller or
     * shorter than the list; the same row in another list, or halfway out of view, doesn't.
     */
    @Test
    public void aSidewaysReelOnAReelsRowThatIsntTheListsHeightDims() {
        int reelsListId = 0x7f0a22bb;
        FrameLayout screen = new FrameLayout(activity);
        activity.setContentView(screen);
        RecyclerView list = new RecyclerView(activity, true);
        list.setId(reelsListId);
        screen.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout row = new FrameLayout(activity);
        list.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H + 160));
        TextureView wide = new TextureView(activity);
        place(row, wide, 0, H / 3, W, H / 3 + W * 9 / 16);
        View share = button(row, W - 140, H - 600, W - 20, H - 480);
        layout();
        View decor = activity.getWindow().getDecorView();
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);

        assertNull("a taller row of a list that isn't the Reels list", BurnInGuard.reelOf(decor));
        BurnInGuard.reelsListIdForTests = reelsListId;
        assertSame("a row of the Reels list taller than it", wide, BurnInGuard.reelOf(decor));
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertEquals("the reel's buttons", BurnInGuard.IDLE_LEVEL, share.getAlpha(), 0f);
        assertEquals("the reel", 1f, wide.getAlpha(), 0f);

        BurnInGuard.paused(activity);
        list.scrollTo(0, H / 2);
        assertNull("a row halfway out of the list", BurnInGuard.reelOf(decor));
        list.scrollTo(0, 0);
        row.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H - 275));
        layout();
        assertSame("a row of the Reels list shorter than it", wide, BurnInGuard.reelOf(decor));
    }

    /**
     * With Debug logging on, the guard says why the screen in front is or isn't the Reels screen, once
     * each time the reason changes and again when a screen comes to the front, so a reel that never
     * dims on someone's phone says which test it missed (#642). With it off, nothing is logged.
     */
    @Test
    public void debugLoggingSaysOnceWhyTheScreenIsOrIsntTheReelsScreen() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        long window = (long) W * H;
        String sizes = ", window " + W + "x" + H + ", Reels list id ";
        try {
            LogBufferManager.clearLogBuffer();
            BurnInGuard.resumed(activity);
            after(IDLE + 100);
            assertEquals("Debug logging off", 0, count(LogBufferManager.buildExportText(), "Burn-in guard on "));
            BurnInGuard.paused(activity);

            BaseSettings.DEBUG.save(true);
            BurnInGuard.resumed(activity);
            after(IDLE + BurnInGuard.KEEP_MS * 3);
            String log = LogBufferManager.buildExportText();
            assertEquals(log, 1, count(log, "Burn-in guard on "));
            assertEquals(log, 1, count(log, "Burn-in guard on Activity: Reels screen, the video fills 70% of the window or more; video "
                    + BurnInGuard.describe(video, window) + sizes + "not found"));

            BurnInGuard.paused(activity);
            page.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (H * 0.58f)));
            layout();
            BurnInGuard.resumed(activity);
            after(IDLE * 2);
            log = LogBufferManager.buildExportText();
            assertEquals(log, 2, count(log, "Burn-in guard on "));
            assertEquals(log, 1, count(log, "Burn-in guard on Activity: not the Reels screen, the video fills under 70% "
                    + "of the window with no list above it; video " + BurnInGuard.describe(video, window) + sizes + "not found"));

            // A sideways reel on a Reels row taller than the list, before the Reels list is known (#642).
            BurnInGuard.paused(activity);
            FrameLayout screen = new FrameLayout(activity);
            activity.setContentView(screen);
            RecyclerView list = new RecyclerView(activity, true);
            list.setId(0x7f0a22bb);
            screen.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout row = new FrameLayout(activity);
            list.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, H + 160));
            TextureView wide = new TextureView(activity);
            place(row, wide, 0, H / 3, W, H / 3 + W * 9 / 16);
            layout();
            BurnInGuard.resumed(activity);
            after(IDLE * 2);
            log = LogBufferManager.buildExportText();
            assertEquals(log, 3, count(log, "Burn-in guard on "));
            assertEquals(log, 1, count(log, "Burn-in guard on Activity: not the Reels screen, the video's page isn't its list's size; video "
                    + BurnInGuard.describe(wide, window) + ", on page " + BurnInGuard.describe(row, window)
                    + " of list " + BurnInGuard.describe(list, window) + sizes + "not found"));

            BurnInGuard.paused(activity);
            BurnInGuard.reelsListIdForTests = 0x7f0a22bb;
            BurnInGuard.resumed(activity);
            after(IDLE * 2);
            log = LogBufferManager.buildExportText();
            assertEquals(log, 4, count(log, "Burn-in guard on "));
            assertEquals(log, 1, count(log, "Burn-in guard on Activity: Reels screen, the video is on a row of the Reels list; video "
                    + BurnInGuard.describe(wide, window) + ", on page " + BurnInGuard.describe(row, window)
                    + " of list " + BurnInGuard.describe(list, window) + sizes + "0x7f0a22bb"));
        } finally {
            BaseSettings.DEBUG.resetToDefault();
            LogBufferManager.clearLogBuffer();
        }
    }

    private static int count(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) found++;
        return found;
    }

    @Test
    public void aTapOnTheVideoLeavesThemDimmedAndATapOnAButtonBringsThemBack() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertDimmed("idle");

        tapOn(video);
        assertDimmed("a tap on the video to pause it");
        tapOn(video);
        tapOn(video);
        assertDimmed("a double tap on the video to like it");
        assertTrue(reported(BurnInGuard.COUNT_QUIET));
        tapLayer.setClickable(false);
        tapOn(video);
        assertDimmed("a tap where nothing takes taps");
        tapLayer.setClickable(true);

        tapOn(like);
        assertUp("Like");
        after(IDLE + 100);
        assertDimmed("idle again");
        tapOn(caption);
        assertUp("the caption");
    }

    @Test
    public void aTapOnTheVideoDoesntStartTheWaitOver() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE - 1_000);
        tapOn(video);
        assertUp("still waiting");
        after(1_100);
        assertDimmed("the wait the tap didn't start over ran out");
    }

    /**
     * Tap the video to bring them back (#523): while dimmed, a tap on the video brings the controls
     * back and the layer that pauses the video never sees it. Before the dim, after it, with the
     * switch off and with Stay dim when I tap on, a tap goes to the video as always, and a hold
     * (Facebook's 2x) isn't a tap.
     */
    @Test
    public void tapTheVideoBringsThemBackWithoutPausingIt() {
        int[] pauses = new int[1];
        tapLayer.setOnClickListener(view -> pauses[0]++);
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_TAP_BACK.save(true);
        BurnInGuard.resumed(activity);
        after(IDLE - 1_000);
        tapOn(video);
        assertEquals("a tap before the dim pauses the video", 1, pauses[0]);
        after(1_100);
        assertDimmed("the wait that tap didn't start over ran out");

        tapOn(video);
        assertUp("a tap on the video while dimmed");
        assertEquals("the video didn't get that tap", 1, pauses[0]);
        assertTrue(reported(BurnInGuard.COUNT_TAP_BACK));
        tapOn(video);
        assertEquals("the next tap pauses it", 2, pauses[0]);
        after(IDLE - 100);
        assertUp("the wait runs from the tap that brought them back");
        after(IDLE);
        assertDimmed("idle again");

        float[] at = middleOf(video);
        long down = SystemClock.uptimeMillis();
        sendAt(MotionEvent.ACTION_DOWN, at[0], at[1], down);
        after(ViewConfiguration.getLongPressTimeout() + 100);
        sendAt(MotionEvent.ACTION_UP, at[0], at[1], down);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertDimmed("a hold on the video");
        // The hold reached the video whole. This stand-in has no 2x, so its lift reads as a click.
        assertEquals("the hold went to the video", 3, pauses[0]);

        Settings.BURN_IN_TAP_BACK.save(false);
        tapOn(video);
        assertDimmed("switch off");
        assertEquals("and the tap paused the video", 4, pauses[0]);

        Settings.BURN_IN_TAP_BACK.save(true);
        Settings.BURN_IN_STAY_DIM.save(true);
        tapOn(video);
        assertDimmed("Stay dim when I tap wins");
        assertEquals(5, pauses[0]);
    }

    /** A swipe to the next reel counts from the moment it moves farther than a tap does. */
    @Test
    public void aSwipeOnTheVideoBringsThemBack() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        float[] at = middleOf(video);
        sendAt(MotionEvent.ACTION_DOWN, at[0], at[1]);
        sendAt(MotionEvent.ACTION_MOVE, at[0], at[1] + 1);
        assertDimmed("a finger that hasn't moved past a tap");
        sendAt(MotionEvent.ACTION_MOVE, at[0], at[1] - 150);
        assertUp("a swipe");
        after(IDLE * 2);
        assertUp("a held swipe is a touch");
        sendAt(MotionEvent.ACTION_UP, at[0], at[1] - 150);
        after(IDLE - 100);
        assertUp("the wait starts at the lift");
        after(200);
        assertDimmed("the wait after the swipe ran out");
    }

    /**
     * Stay dim when I tap: Like, the caption, a swipe and a sheet closing all leave the controls
     * dimmed, and no tap starts the wait over. With the switch off a tap on Like brings them back
     * again, and leaving the Reels screen always does.
     */
    @Test
    public void stayDimKeepsThemDimmedWhateverYouTapOrSwipe() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_STAY_DIM.save(true);
        BurnInGuard.resumed(activity);
        after(IDLE - 1_000);
        tapOn(like);
        assertUp("still waiting");
        after(1_100);
        assertDimmed("the wait a tap on Like didn't start over ran out");

        tapOn(like);
        assertDimmed("Like");
        tapOn(caption);
        assertDimmed("the caption");
        float[] at = middleOf(video);
        sendAt(MotionEvent.ACTION_DOWN, at[0], at[1]);
        sendAt(MotionEvent.ACTION_MOVE, at[0], at[1] - 150);
        assertDimmed("a swipe to the next reel");
        sendAt(MotionEvent.ACTION_UP, at[0], at[1] - 150);
        after(IDLE * 2);
        assertDimmed("after the swipe");
        focusBack();
        assertDimmed("a sheet closing");
        assertTrue(reported(BurnInGuard.COUNT_STAY_DIM));

        Settings.BURN_IN_STAY_DIM.save(false);
        tapOn(like);
        assertUp("switch off, Like brings them back");
        after(IDLE + 100);
        assertDimmed("idle again");
        Settings.BURN_IN_STAY_DIM.save(true);

        root.removeView(pager);
        relayout();
        assertEquals("a moment off the Reels screen keeps the dim", BurnInGuard.IDLE_LEVEL, topBar.getAlpha(), 0f);
        after(BurnInGuard.SETTLE_MS);
        assertEquals("leaving the Reels screen brings the top bar back", 1f, topBar.getAlpha(), 0f);
        after(IDLE * 2);
        assertEquals("and nothing dims off it", 1f, topBar.getAlpha(), 0f);
    }

    /**
     * While dimmed, a page the pager brings in is dimmed as the layout that adds it ends, before
     * it's drawn: whole when it holds no video yet, and only its buttons when it holds one.
     */
    @Test
    public void aPageScrolledInWhileDimmedIsDimmedBeforeItsFirstFrame() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertDimmed("idle");

        FrameLayout bare = new FrameLayout(activity);
        place(pager, bare, 0, H, W, 2 * H);
        FrameLayout next = new FrameLayout(activity);
        place(pager, next, 0, H, W, 2 * H);
        TextureView nextVideo = new TextureView(activity);
        next.addView(nextVideo, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View nextButtons = new View(activity);
        place(next, nextButtons, W - 140, 1500, W - 20, 1860);
        layout();
        activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
        assertEquals("a page with no video yet", BurnInGuard.IDLE_LEVEL, bare.getAlpha(), 0f);
        assertEquals("a page with its video stays", 1f, next.getAlpha(), 0f);
        assertEquals("its video", 1f, nextVideo.getAlpha(), 0f);
        assertEquals("its buttons", BurnInGuard.IDLE_LEVEL, nextButtons.getAlpha(), 0f);

        tapOn(like);
        assertEquals("a touch brings the bare page back", 1f, bare.getAlpha(), 0f);
        assertEquals("and the next page's buttons", 1f, nextButtons.getAlpha(), 0f);
    }

    @Test
    public void offOrPauseInTheSettingsPutsEverythingBack() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM_AND_SHIFT);
        BurnInGuard.resumed(activity);
        after(BurnInGuard.SHIFT_EVERY_MS);
        assertDimmed("idle");

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        focusBack();
        assertUp("paused");
        View content = activity.findViewById(android.R.id.content);
        assertEquals(0f, content.getTranslationX(), 0f);
        assertEquals(0f, content.getTranslationY(), 0f);
        assertFalse(BurnInGuard.watchingLayoutsForTests());
        after(BurnInGuard.SHIFT_EVERY_MS);
        assertUp("still paused");

        PauseForTests.resume();
        focusBack();
        assertTrue("on again after the pause", BurnInGuard.watchingLayoutsForTests());
        assertNotSame("touches are watched", activity, activity.getWindow().getCallback());
        after(IDLE + 100);
        assertDimmed("idle after the pause");

        Settings.BURN_IN_GUARD.save(BurnInMode.OFF);
        focusBack();
        assertUp("off");
        assertEquals(0f, content.getTranslationX(), 0f);
        assertEquals(0f, content.getTranslationY(), 0f);
        assertFalse(BurnInGuard.watchingLayoutsForTests());
        after(IDLE * 3);
        assertUp("still off");
    }

    @Test
    public void facebooksOwnAlphaIsWhatTheDimIsTakenFromAndAChangeItMakesIsKept() {
        column.setAlpha(0.8f);
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertEquals(0.8f * BurnInGuard.IDLE_LEVEL, column.getAlpha(), 0f);
        tapOn(like);
        assertEquals("back to Facebook's own", 0.8f, column.getAlpha(), 0f);

        after(IDLE + 100);
        column.setAlpha(0.5f);
        tapOn(like);
        assertEquals("Facebook's change while dimmed stays", 0.5f, column.getAlpha(), 0f);
    }

    /** What Facebook brings back while dimmed is dimmed again before the next frame, so it never flashes. */
    @Test
    public void whatFacebookBringsBackIsDimmedBeforeTheNextFrame() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertDimmed("idle");
        column.setAlpha(1f);
        assertFalse("the frame is still drawn",
                activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnPreDraw());
        assertDimmed("the frame Facebook's alpha would show in");
        tapOn(like);
        assertUp("a touch still brings it back to Facebook's own");
    }

    @Test
    public void dimAndShiftMovesTheScreenAStepEveryTwoMinutesAndPutsItBack() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM_AND_SHIFT);
        float step = BurnInGuard.STEP_DP * activity.getResources().getDisplayMetrics().density;
        // Start right at a place's first moment, so the next one is two minutes away.
        long now = SystemClock.uptimeMillis();
        after(BurnInGuard.SHIFT_EVERY_MS - now % BurnInGuard.SHIFT_EVERY_MS);
        BurnInGuard.resumed(activity);
        View content = activity.findViewById(android.R.id.content);
        int[] at = BurnInGuard.placeAt(SystemClock.uptimeMillis());
        assertEquals(at[0] * step, content.getTranslationX(), 0.01f);
        assertEquals(at[1] * step, content.getTranslationY(), 0.01f);

        after(BurnInGuard.SHIFT_EVERY_MS);
        int[] next = BurnInGuard.placeAt(SystemClock.uptimeMillis());
        assertTrue("a different place", next[0] != at[0] || next[1] != at[1]);
        assertEquals(next[0] * step, content.getTranslationX(), 0.01f);
        assertEquals(next[1] * step, content.getTranslationY(), 0.01f);
        assertDimmed("two minutes untouched");

        BurnInGuard.paused(activity);
        assertEquals("leaving the front puts it back", 0f, content.getTranslationX(), 0f);
        assertEquals(0f, content.getTranslationY(), 0f);
        assertUp("leaving the front");
        assertFalse(BurnInGuard.watchingLayoutsForTests());
        assertEquals(-1L, BurnInGuard.nextPassAtForTests());
    }

    @Test
    public void theShiftKeepsATranslationSomethingElseWrote() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM_AND_SHIFT);
        View content = activity.findViewById(android.R.id.content);
        BurnInGuard.resumed(activity);
        content.setTranslationY(40f);
        BurnInGuard.paused(activity);
        assertEquals("not Hushfacebook's to put back", 40f, content.getTranslationY(), 0f);
    }

    @Test
    public void atOnceDimsThemAsSoonAsTheFingerLifts() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_WAIT.save(BurnInWait.AT_ONCE);
        BurnInGuard.resumed(activity);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertDimmed("at once");
        float[] at = middleOf(like);
        sendAt(MotionEvent.ACTION_DOWN, at[0], at[1]);
        assertUp("a finger on Like");
        after(IDLE);
        assertUp("held");
        sendAt(MotionEvent.ACTION_UP, at[0], at[1]);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertDimmed("lifted");
    }

    /**
     * The story eye sits on the decor view beside the content frame (HushGram#479's screenshot): it
     * dims and comes back with the rest, and a view of Facebook's or the system's there is left alone.
     */
    @Test
    public void hushfacebooksOwnButtonOnTheDecorDimsWithTheControls() {
        FrameLayout decor = (FrameLayout) activity.getWindow().getDecorView();
        View eye = new View(activity);
        eye.setOnClickListener(view -> { });
        place(decor, eye, W - 160, 200, W - 40, 320);
        View systemBar = new View(activity);
        place(decor, systemBar, 0, 0, W, 60);
        BurnInGuard.overlay(eye);
        layout();
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertDimmed("idle");
        assertEquals("the eye", BurnInGuard.IDLE_LEVEL, eye.getAlpha(), 0f);
        assertEquals("a decor child that isn't Hushfacebook's", 1f, systemBar.getAlpha(), 0f);
        tapOn(like);
        assertUp("a tap on Like");
        assertEquals("the eye comes back", 1f, eye.getAlpha(), 0f);
        eye.setVisibility(View.INVISIBLE);
        after(IDLE + 100);
        assertDimmed("idle again");
        eye.setVisibility(View.VISIBLE);
        assertEquals("a hidden eye isn't dimmed", 1f, eye.getAlpha(), 0f);
    }

    /**
     * Dim to (#523): the controls dim to the percent picked, blank or a typo keeping the quarter they
     * always dimmed to, 0 hiding them and 100 leaving them be. A tap on a button brings them back from
     * any of those, and with Stay dim when I tap on, a new level shows once the settings close.
     */
    @Test
    public void dimToPicksHowMuchOfTheControlsStillShows() {
        assertEquals("blank", BurnInGuard.IDLE_LEVEL, BurnInGuard.level(), 0f);
        Settings.BURN_IN_LEVEL.save("abc");
        assertEquals("not a number", BurnInGuard.IDLE_LEVEL, BurnInGuard.level(), 0f);
        Settings.BURN_IN_LEVEL.save("250");
        assertEquals("over 100 is 100", 1f, BurnInGuard.level(), 0f);

        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_LEVEL.save("40");
        BurnInGuard.resumed(activity);
        after(IDLE + 100);
        assertDimmedTo("40", 0.4f);
        tapOn(like);
        assertUp("a tap on Like at 40");

        Settings.BURN_IN_LEVEL.save("0");
        after(IDLE + 100);
        assertDimmedTo("0", 0f);
        tapOn(like);
        assertUp("a tap where the hidden Like is");

        Settings.BURN_IN_LEVEL.save("100");
        after(IDLE + 100);
        assertUp("100 leaves them as Facebook draws them");

        Settings.BURN_IN_STAY_DIM.save(true);
        Settings.BURN_IN_LEVEL.save("");
        after(IDLE + 100);
        assertDimmed("blank again");
        Settings.BURN_IN_LEVEL.save("10");
        focusBack();
        assertDimmedTo("a new level as the settings close, Stay dim on", 0.1f);
    }

    /**
     * Smooth fade (#523): the controls ease down over {@link BurnInGuard#FADE_DIM_MS} and back up
     * over {@link BurnInGuard#FADE_BACK_MS}, a change Facebook makes on the way back up is kept,
     * leaving the screen mid fade puts them back at once, and with the phone's animations off they
     * change in one frame as they always did.
     */
    @Test
    public void smoothFadeEasesThemDownAndBackUp() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_FADE.save(true);
        BurnInGuard.resumed(activity);
        after(IDLE + BurnInGuard.FADE_DIM_MS / 3);
        float early = column.getAlpha();
        assertTrue("a third of the way down: " + early, early > BurnInGuard.IDLE_LEVEL && early < 1f);
        assertEquals("the caption fades with the column", early, caption.getAlpha(), 0f);
        assertEquals("and the top bar", early, topBar.getAlpha(), 0f);
        assertEquals("the video never fades", 1f, video.getAlpha(), 0f);
        after(BurnInGuard.FADE_DIM_MS);
        assertDimmed("the fade down done");

        tapOn(like);
        assertTrue("a tap starts them back up, not at once: " + column.getAlpha(), column.getAlpha() < 1f);
        after(BurnInGuard.FADE_BACK_MS / 2);
        float half = column.getAlpha();
        assertTrue("half way back: " + half, half > BurnInGuard.IDLE_LEVEL && half < 1f);
        after(BurnInGuard.FADE_BACK_MS);
        assertUp("the fade back done");

        after(IDLE + BurnInGuard.FADE_DIM_MS);
        assertDimmed("idle again");
        tapOn(like);
        after(BurnInGuard.FADE_BACK_MS / 2);
        column.setAlpha(0.5f);
        after(BurnInGuard.FADE_BACK_MS);
        assertEquals("Facebook's change on the way back up is kept", 0.5f, column.getAlpha(), 0f);
        assertEquals("the rest came all the way back", 1f, caption.getAlpha(), 0f);

        column.setAlpha(1f);
        tapOn(like);
        after(IDLE + BurnInGuard.FADE_DIM_MS / 3);
        assertTrue("fading down again: " + caption.getAlpha(),
                caption.getAlpha() > BurnInGuard.IDLE_LEVEL && caption.getAlpha() < 1f);
        BurnInGuard.paused(activity);
        assertUp("leaving the screen mid fade");
        after(BurnInGuard.FADE_DIM_MS);
        assertUp("and the fade doesn't carry on after");

        animationScale(0f);
        BurnInGuard.resumed(activity);
        after(IDLE + 1);
        assertDimmed("the phone's animations off: one frame");
        tapOn(like);
        assertUp("and back in one frame");
    }

    /** A main thread busy for longer than the whole fade moves it on by one frame, not to its end. */
    @Test
    public void aBusyMainThreadDoesNotMakeTheFadeJump() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        Settings.BURN_IN_FADE.save(true);
        BurnInGuard.resumed(activity);
        after(IDLE + BurnInGuard.FADE_DIM_MS / 3);
        float before = column.getAlpha();
        ShadowSystemClock.advanceBy(Duration.ofMillis(BurnInGuard.FADE_DIM_MS * 2));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        float gapped = column.getAlpha();
        assertTrue("one frame on, not the rest of the fade: " + before + " then " + gapped,
                gapped < before && gapped > BurnInGuard.IDLE_LEVEL);
        after(BurnInGuard.FADE_DIM_MS);
        assertDimmed("then it finishes");
    }

    @Test
    public void theWatcherPassesTouchesOnToTheActivity() {
        Settings.BURN_IN_GUARD.save(BurnInMode.DIM);
        int[] seen = new int[1];
        root.setOnTouchListener((view, event) -> {
            seen[0]++;
            return true;
        });
        tapLayer.setClickable(false);
        BurnInGuard.resumed(activity);
        assertNotSame("touches are watched", activity, activity.getWindow().getCallback());
        tapOn(video);
        assertEquals("the down and the up both reached the screen", 2, seen[0]);
    }

    private void assertDimmed(String why) {
        assertEquals(why + ": the button column", BurnInGuard.IDLE_LEVEL, column.getAlpha(), 0f);
        assertEquals(why + ": the caption", BurnInGuard.IDLE_LEVEL, caption.getAlpha(), 0f);
        assertEquals(why + ": the top bar", BurnInGuard.IDLE_LEVEL, topBar.getAlpha(), 0f);
        assertEquals(why + ": the video itself", 1f, video.getAlpha(), 0f);
    }

    private void assertDimmedTo(String why, float level) {
        assertEquals(why + ": the button column", level, column.getAlpha(), 0f);
        assertEquals(why + ": the caption", level, caption.getAlpha(), 0f);
        assertEquals(why + ": the top bar", level, topBar.getAlpha(), 0f);
        assertEquals(why + ": the video itself", 1f, video.getAlpha(), 0f);
    }

    /**
     * The phone's animator duration scale, 0 being animations off in the developer options: the
     * setting, which the guard reads up to Android 12 (this runs at 30), and ValueAnimator's copy of
     * it, which 13 and newer read.
     */
    private static void animationScale(float scale) {
        android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, scale);
        ReflectionHelpers.callStaticMethod(ValueAnimator.class, "setDurationScale",
                ReflectionHelpers.ClassParameter.from(float.class, scale));
    }

    private void assertUp(String why) {
        assertEquals(why + ": the button column", 1f, column.getAlpha(), 0f);
        assertEquals(why + ": the caption", 1f, caption.getAlpha(), 0f);
        assertEquals(why + ": the top bar", 1f, topBar.getAlpha(), 0f);
        assertEquals(why + ": the tap layer", 1f, tapLayer.getAlpha(), 0f);
    }

    private boolean reported(String counted) {
        for (String line : HookStatus.report()) {
            if (line.contains(FamilyNames.REEL_DECLUTTER) && line.contains(counted)) return true;
        }
        return false;
    }

    private View button(ViewGroup parent, int left, int top, int right, int bottom) {
        View button = new View(activity);
        button.setOnClickListener(view -> { });
        place(parent, button, left, top, right, bottom);
        return button;
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layout() {
        View decor = activity.getWindow().getDecorView();
        decor.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
        decor.layout(0, 0, W, H);
    }

    /** Lets [millis] go by, running whatever the main thread had due in them. */
    private static void after(long millis) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** A finger event at [x, y] in the window, delivered to the decor view, which hands it to the window's callback. */
    private void sendAt(int action, float x, float y) {
        sendAt(action, x, y, SystemClock.uptimeMillis());
    }

    /** The same, for a finger that went down at [downTime]. */
    private void sendAt(int action, float x, float y, long downTime) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(downTime, now, action, x, y, 0);
        try {
            activity.getWindow().getDecorView().dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static float[] middleOf(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return new float[]{at[0] + view.getWidth() / 2f, at[1] + view.getHeight() / 2f};
    }

    private void tapOn(View view) {
        float[] at = middleOf(view);
        sendAt(MotionEvent.ACTION_DOWN, at[0], at[1]);
        sendAt(MotionEvent.ACTION_UP, at[0], at[1]);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    /** The window getting focus back, the way a sheet or the settings closing gives it. */
    private void focusBack() {
        ViewTreeObserver observer = activity.getWindow().getDecorView().getViewTreeObserver();
        ReflectionHelpers.callInstanceMethod(observer, "dispatchOnWindowFocusChange",
                ReflectionHelpers.ClassParameter.from(boolean.class, true));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
    }

    private void relayout() {
        layout();
        activity.getWindow().getDecorView().getViewTreeObserver().dispatchOnGlobalLayout();
        after(BurnInGuard.LOOK_MS + 10);
    }
}
