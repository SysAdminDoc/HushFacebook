/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.graphics.drawable.ShapeDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.SeekBar;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Tap the bar to seek (#125) on a real SeekBar, laid out 1000 px wide with a 40 px thumb and the
 * track starting 20 px in, so x maps to progress as (x - 20) / 960 of 1000. Each touch goes to the
 * hook first, as the patch has it, and only a touch the hook leaves goes on to the bar, which
 * stands in for Facebook's handler. The bar's own handler is what the hook plays a tap into.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class TapToSeekTest {
    private static final int Y = 30;

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private long downTime;

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        ProgressBar.liveStreamForTests = null;
        ProgressBar.liveRewoundForTests = null;
        ProgressBar.forgetLiveSeeksForTests();
        PauseForTests.resume();
        Settings.TAP_TO_SEEK.resetToDefault();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.resetToDefault();
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.resetToDefault();
        HookStatus.clear();
    }

    private static SeekBar bar(int max, int progress) {
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(40);
        thumb.setIntrinsicHeight(40);
        bar.setThumb(thumb);
        bar.setThumbOffset(20);
        bar.setPadding(20, 0, 20, 0);
        bar.setMax(max);
        bar.setProgress(progress);
        bar.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 1000, 60);
        return bar;
    }

    /** The touch through the hook, then on to the bar when the hook leaves it. Answers the hook. */
    private boolean touch(SeekBar bar, int action, float x, float y) {
        if (action == MotionEvent.ACTION_DOWN) downTime += 1000;
        MotionEvent event = MotionEvent.obtain(downTime, downTime + 10, action, x, y, 0);
        try {
            boolean taken = TapToSeek.takesTouch(bar, event);
            if (!taken) bar.onTouchEvent(event);
            return taken;
        } finally {
            event.recycle();
        }
    }

    private static int progressAt(float x) {
        return Math.round((x - 20) / 960f * 1000);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PROGRESS_BAR + ":")) return line;
        }
        return null;
    }

    private static void assertNear(String message, int expected, int actual) {
        assertTrue(message + ": expected about " + expected + ", got " + actual, Math.abs(expected - actual) <= 25);
    }

    /** #729: a press on the time beside the bar, past the end of the track, is no tap on the bar. */
    @Test
    public void aPressOnTheTimeBesideTheBarIsNoTap() {
        Settings.TAP_TO_SEEK.save(true);
        Settings.KEEP_PROGRESS_BAR.save(true);
        SeekBar bar = bar(1000, 100);
        bar.setPadding(20, 0, 300, 0);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        assertFalse("a press on the time was taken for a tap", touch(bar, MotionEvent.ACTION_DOWN, 850, Y));
        touch(bar, MotionEvent.ACTION_UP, 850, Y);
        assertTrue("a press on the track was left alone", touch(bar, MotionEvent.ACTION_DOWN, 600, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 600, Y));

        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(false);
        assertTrue("with the time above the bar a press past its track stopped seeking", touch(bar, MotionEvent.ACTION_DOWN, 850, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 850, Y));
    }

    @Test
    public void aTapOffTheThumbJumpsThereAsADragFromTheThumb() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        assertTrue("the press off the thumb went on to Facebook", touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertEquals("the bar moved before the finger lifted", 100, bar.getProgress());
        assertTrue("the lift went on to Facebook", touch(bar, MotionEvent.ACTION_UP, 800, Y));
        assertNear("the tap didn't seek there", progressAt(800), bar.getProgress());

        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 200, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 200, Y));
        assertNear("a tap back behind the thumb didn't seek there", progressAt(200), bar.getProgress());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TapToSeek.TAPPED + " 2"));
    }

    /** A bar [width] px wide with its track [padding] px in on each side and a thumb [thumbWidth] wide, offset [thumbOffset]. */
    private static SeekBar bar(int max, int progress, int width, int padding, int thumbWidth, int thumbOffset) {
        SeekBar bar = new SeekBar(RuntimeEnvironment.getApplication());
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(thumbWidth);
        thumb.setIntrinsicHeight(40);
        bar.setThumb(thumb);
        bar.setThumbOffset(thumbOffset);
        bar.setPadding(padding, 0, padding, 0);
        bar.setMax(max);
        bar.setProgress(progress);
        bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, width, 60);
        return bar;
    }

    /** Taps [bar] at each x and checks the seek lands under the finger: (x - padding) / track of the max. */
    private void assertTapsLandUnderTheFinger(SeekBar bar, int padding, int... xs) {
        int track = bar.getWidth() - 2 * padding;
        for (int x : xs) {
            assertTrue(touch(bar, MotionEvent.ACTION_DOWN, x, Y));
            assertTrue(touch(bar, MotionEvent.ACTION_UP, x, Y));
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
            int expected = Math.round((x - padding) / (float) track * bar.getMax());
            assertTrue("a tap at " + x + " of " + bar.getWidth() + " should seek to about " + expected + " of " + bar.getMax()
                    + ", got " + bar.getProgress(), Math.abs(expected - bar.getProgress()) <= bar.getMax() / 100);
        }
    }

    /**
     * Pass 31 on 590 (S22): taps at 80% and 50% of the reel bar landed at 70% and 40%. The bar's thumb
     * drawable is far wider than the dot it shows and its track starts 6 px in, so the drawable's
     * middle sits about 110 px right of where the bar measures its thumb, and Android's SeekBar keeps
     * that gap for the whole drag a tap is played as.
     */
    @Test
    public void aTapLandsUnderTheFingerOnABarWhoseThumbIsWiderThanItsPadding() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(10_000, 0, 1080, 6, 232, 116);
        assertTapsLandUnderTheFinger(bar, 6, 864, 540, 200, 1000, 60);
    }

    /** The 590 scrubber hands its millisecond request to the seek handler on release. */
    private SeekBar playerBar() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(15_900, 2_000, 1080, 34, 40, 20);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {}
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {
                Object request = new Object();
                ProgressBar.scrubberSeek(request, bar.getProgress());
                assertFalse(ProgressBar.liveSeekRefused(0, request, new Object()));
            }
        });
        return bar;
    }

    private int tap(SeekBar bar, int x) {
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, x, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, x, Y));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        return bar.getProgress();
    }

    /** 590 on a 1080 px phone. Model the player's previous-sync branch after the thumb moved correctly. */
    @Test
    public void playbackFollowsTheTapEvenBetweenKeyframes() {
        SeekBar bar = playerBar();
        for (int x : new int[]{540, 844, 200}) {
            int target = tap(bar, x);
            int previous = target >= 10_950 ? 10_950 : target >= 5_950 ? 5_950 : 0;
            int played = ProgressBar.exactSeek("seek_controller", target, false) ? target : previous;
            assertNear("playback at x=" + x, Math.round((x - 34) * 15_900f / 1012), played);
        }
    }

    @Test
    public void onlyTheMatchingTapChangesThePlayerPolicyOnce() {
        SeekBar bar = playerBar();
        int target = tap(bar, 540);
        assertFalse(ProgressBar.exactSeek("resume", target, false));
        assertTrue(ProgressBar.exactSeek("resume", target, true));
        assertFalse(ProgressBar.exactSeek("seek_controller", target + 1, false));
        assertTrue(ProgressBar.exactSeek("seek_controller", target, false));
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));

        target = tap(bar, 200);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 540, Y));
        assertFalse(touch(bar, MotionEvent.ACTION_MOVE, 780, Y));
        assertFalse(touch(bar, MotionEvent.ACTION_UP, 780, Y));
        assertFalse(ProgressBar.exactSeek("seek_controller", bar.getProgress(), false));

        target = tap(bar, 540);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
        PauseForTests.resume();

        target = tap(bar, 200);
        Settings.TAP_TO_SEEK.save(false);
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
    }

    @Test
    public void anEarlierDragStillInFlightKeepsTheNativePolicyForAnAmbiguousTarget() {
        Object drag = new Object();
        ProgressBar.scrubberSeek(drag, 7950);
        int target = tap(playerBar(), 540);
        assertEquals(7950, target);
        ProgressBar.liveSeekRefused(0, drag, new Object());
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertTrue(ProgressBar.exactSeek("seek_controller", tap(playerBar(), 540), false));
    }

    @Test
    public void aLateTapCallbackCannotGrantAnExactSeekToAnOverlappingDrag() {
        SeekBar bar = playerBar();
        Object tapRequest = new Object();
        Object dragRequest = new Object();
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar view, int progress, boolean user) {}
            @Override public void onStartTrackingTouch(SeekBar view) {}
            @Override public void onStopTrackingTouch(SeekBar view) {
                ProgressBar.scrubberSeek(tapRequest, view.getProgress());
            }
        });
        int target = tap(bar, 540);
        ProgressBar.scrubberSeek(dragRequest, target);
        ProgressBar.liveSeekRefused(0, tapRequest, new Object());
        ProgressBar.liveSeekRefused(0, dragRequest, new Object());
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
    }

    @Test
    public void anIndependentDragDoesNotEraseAWaitingTapAtAnotherPosition() {
        int target = tap(playerBar(), 540);
        Object drag = new Object();
        ProgressBar.scrubberSeek(drag, target + 50);
        ProgressBar.liveSeekRefused(0, drag, new Object());
        assertFalse(ProgressBar.exactSeek("seek_controller", target + 50, false));
        assertTrue(ProgressBar.exactSeek("seek_controller", target, false));
    }

    @Test
    public void aLiveStreamWithAnOffsetKeepsItsOwnSeekPolicy() {
        SeekBar bar = playerBar();
        ProgressBar.liveStreamForTests = new ProgressBar.LiveStream() {
            @Override public long offset(Object player) { return 5000; }
            @Override public AtomicBoolean shift(Object player) { return null; }
        };
        ProgressBar.liveRewoundForTests = (player, rewound) -> {};
        int target = tap(bar, 540);
        assertFalse(ProgressBar.exactSeek("seek_controller", target, false));
        assertFalse(ProgressBar.exactSeek("seek_controller", target + 5000, false));
    }

    /** A thumb drawn left of the spot the bar measures it at, by its padding: the drag makes up the gap the bar keeps. */
    @Test
    public void aTapLandsUnderTheFingerOnABarWhosePaddingIsWiderThanItsThumb() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(10_000, 2_000, 1080, 60, 40, 20);
        assertTapsLandUnderTheFinger(bar, 60, 864, 540, 200, 1000);
    }

    /**
     * 583's listener can post its start of a scrub as the drag starts, and a lift played before
     * that ran seeked first, then the start put the video back (#120). The lift waits for it.
     */
    @Test
    public void theLiftWaitsForWhatFacebookPostsAsTheDragStarts() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        List<String> steps = new ArrayList<>();
        int[] seekedTo = {-1};
        Handler main = new Handler(Looper.getMainLooper());
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                steps.add("drag");
                main.post(() -> steps.add("scrub started"));
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                steps.add("seek");
                seekedTo[0] = seekBar.getProgress();
            }
        });
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 800, Y));
        assertEquals("the drag lifted before Facebook's start ran", Arrays.asList("drag"), steps);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        assertEquals(Arrays.asList("drag", "scrub started", "seek"), steps);
        assertNear("the lift didn't seek where the tap was", progressAt(800), seekedTo[0]);
    }

    /** A press that comes before the last tap's lift finishes that drag first, where it was going. */
    @Test
    public void aPressBeforeTheLiftFinishesTheDragFirst() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        List<Integer> seeks = new ArrayList<>();
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                seeks.add(seekBar.getProgress());
            }
        });
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 800, Y));
        assertTrue("the drag finished before its lift", seeks.isEmpty());
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 200, Y));
        assertEquals("the next press didn't finish the last drag", 1, seeks.size());
        assertNear("the finished drag didn't seek where its tap was", progressAt(800), seeks.get(0));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 200, Y));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        assertEquals("each drag lifted once", 2, seeks.size());
        assertNear("the second tap didn't seek there", progressAt(200), seeks.get(1));
    }

    @Test
    public void offAPressOffTheThumbIsFacebooks() {
        assertFalse("Tap the bar to seek doesn't start off", Settings.TAP_TO_SEEK.get());
        SeekBar bar = bar(1000, 100);
        assertFalse("off, the press was held", touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertFalse("off, the lift was held", touch(bar, MotionEvent.ACTION_UP, 800, Y));
        String line = statusLine();
        assertFalse("off, something was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void aPressOnTheThumbIsFacebooks() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 500);
        float thumb = bar.getThumb().getBounds().exactCenterX();
        assertFalse("a press on the thumb was held", touch(bar, MotionEvent.ACTION_DOWN, thumb, Y));
        assertFalse("its drag was held", touch(bar, MotionEvent.ACTION_MOVE, thumb + 200, Y));
        assertFalse("its lift was held", touch(bar, MotionEvent.ACTION_UP, thumb + 200, Y));
    }

    /**
     * 588's saved video viewer (S22, 2026-11-19) runs the bar's 118 px touch area up over the
     * bottom of the reel's three dots, so a tap on the dots seeked instead of opening the menu.
     * Here the bar's 60 px sit at 300 on a 1000 x 400 page, a button 135 x 50 at 865, 280 runs
     * down over its top 30, and the reel's own full width press area runs under the bar's top.
     * The window is made wide enough to hold the page, as a phone's screen holds the viewer.
     */
    @Test
    @Config(qualifiers = "w1100dp-h800dp-mdpi")
    public void aPressOnAButtonUnderTheBarIsTheButtons() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout page = new FrameLayout(screen);
        View reel = new View(page.getContext());
        reel.setClickable(true);
        place(page, reel, 0, 0, 1000, 330);
        View dots = new View(page.getContext());
        dots.setClickable(true);
        place(page, dots, 865, 280, 135, 50);
        View time = new View(page.getContext());
        place(page, time, 20, 290, 200, 30);
        place(page, bar, 0, 300, 1000, 60);
        // Only views in a window have a place on the screen; a detached one reads 0, 0.
        screen.setContentView(page, new ViewGroup.LayoutParams(1000, 400));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertTrue("the page never reached a window", bar.isAttachedToWindow());
        assertEquals("the bar wasn't laid out at 1000 x 60", 1000, bar.getWidth());
        assertTrue("the window is narrower than the page", bar.getRootView().getWidth() >= 1000);

        assertFalse("a press on the dots was held for the bar", touch(bar, MotionEvent.ACTION_DOWN, 930, 15));
        assertFalse(touch(bar, MotionEvent.ACTION_UP, 930, 15));
        // The stand-in for Facebook's handler drags from anywhere, so put the thumb back.
        bar.setProgress(100);

        assertTrue("a press on the line under the dots wasn't held", touch(bar, MotionEvent.ACTION_DOWN, 930, 45));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 930, 45));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        assertNear("the line under the dots didn't seek there", progressAt(930), bar.getProgress());

        assertTrue("the reel's own press area kept the bar from seeking", touch(bar, MotionEvent.ACTION_DOWN, 500, 15));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 500, 15));
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        assertNear("a press over the reel's area didn't seek there", progressAt(500), bar.getProgress());

        assertTrue("a label that takes no press kept the bar from seeking", touch(bar, MotionEvent.ACTION_DOWN, 150, 5));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 150, 5));

        dots.setVisibility(View.GONE);
        assertTrue("dots Facebook hid kept the bar from seeking", touch(bar, MotionEvent.ACTION_DOWN, 930, 15));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 930, 15));
        // That tap took the thumb to 930, so put it back where a press there misses it.
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
        bar.setProgress(100);
        dots.setVisibility(View.VISIBLE);
        dots.setAlpha(0f);
        assertTrue("dots faded out kept the bar from seeking", touch(bar, MotionEvent.ACTION_DOWN, 930, 15));
        assertTrue(touch(bar, MotionEvent.ACTION_UP, 930, 15));
    }

    /**
     * #759. The S22's speaker ends at y=2008, 54 px into the seek bar and only 5 px above its
     * line. With the native thumb-only handler, a refused down falls through to the speaker.
     */
    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    public void aDragAlongTheKeptLineDoesNotTapTheOverlappingSpeaker() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        Settings.HIDE_VIDEO_COMMENT_COMPOSER.save(true);
        Settings.TAP_TO_SEEK.save(true);
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout page = new FrameLayout(screen);
        View speaker = new View(screen);
        int[] taps = {0};
        speaker.setOnClickListener(v -> taps[0]++);
        place(page, speaker, 900, 1884, 124, 124);
        SeekBar bar = new SeekBar(screen) {
            @Override public boolean onTouchEvent(MotionEvent event) {
                if (TapToSeek.takesTouch(this, event)) return true;
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && !getThumb().getBounds().contains((int) event.getX(), (int) event.getY())) return false;
                return super.onTouchEvent(event);
            }
        };
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(40);
        thumb.setIntrinsicHeight(40);
        bar.setThumb(thumb);
        bar.setThumbOffset(20);
        bar.setPadding(20, 0, 20, 0);
        bar.setMax(1000);
        bar.setProgress(100);
        place(page, bar, 0, 1954, 1080, 118);
        screen.setContentView(page, new ViewGroup.LayoutParams(1080, 2316));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2008, speaker.getBottom());
        assertEquals(2013, bar.getTop() + bar.getHeight() / 2);

        dispatch(page, MotionEvent.ACTION_DOWN, 962, 1960);
        dispatch(page, MotionEvent.ACTION_UP, 962, 1960);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the speaker lost its own tap", 1, taps[0]);
        assertEquals(100, bar.getProgress());

        // A short drag stays inside the speaker. The longer one is the S22 swipe.
        for (int end : new int[] {910, 285}) {
            bar.setProgress(100);
            dispatch(page, MotionEvent.ACTION_DOWN, 962, 2004);
            dispatch(page, MotionEvent.ACTION_MOVE, end, 2004);
            dispatch(page, MotionEvent.ACTION_UP, end, 2004);
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals("the drag reached the speaker", 1, taps[0]);
            assertNear("the drag never sought to its release", Math.round((end - 20) * 1000f / 1040), bar.getProgress());
        }

        // A shift of two dp puts the button's lower edge just across the line.
        speaker.offsetTopAndBottom(6);
        bar.setProgress(100);
        dispatch(page, MotionEvent.ACTION_DOWN, 962, 2013);
        dispatch(page, MotionEvent.ACTION_MOVE, 910, 2013);
        dispatch(page, MotionEvent.ACTION_UP, 910, 2013);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the shifted speaker took the drag", 1, taps[0]);
        assertNear("the line still seeks", Math.round(890 * 1000f / 1040), bar.getProgress());
    }

    private void dispatch(View page, int action, int x, int y) {
        if (action == MotionEvent.ACTION_DOWN) downTime += 1000;
        MotionEvent event = MotionEvent.obtain(downTime, downTime + 10, action, x, y, 0);
        try {
            assertTrue(page.dispatchTouchEvent(event));
        } finally {
            event.recycle();
        }
    }

    private static void place(FrameLayout page, View child, int left, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        page.addView(child, params);
    }

    @Test
    public void aSidewaysDragOffTheThumbIsHandedToTheBarFromItsThumb() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        int slop = ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertTrue("a move inside the touch slop wasn't held", touch(bar, MotionEvent.ACTION_MOVE, 800 - slop / 2f, Y));
        assertFalse("the drag wasn't handed on", touch(bar, MotionEvent.ACTION_MOVE, 800 - 3 * slop, Y));
        assertFalse(touch(bar, MotionEvent.ACTION_MOVE, 600, Y));
        assertFalse("the drag's lift was held", touch(bar, MotionEvent.ACTION_UP, 600, Y));
        assertNear("the drag didn't end where the finger lifted", progressAt(600), bar.getProgress());
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TapToSeek.DRAGGED + " 1"));
        assertFalse("the drag was counted as a tap: " + line, line.contains(TapToSeek.TAPPED));
    }

    @Test
    public void aSwipeUpOrDownFromTheBarSeeksNothing() {
        Settings.TAP_TO_SEEK.save(true);
        SeekBar bar = bar(1000, 100);
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertTrue("the swipe went to the bar", touch(bar, MotionEvent.ACTION_MOVE, 805, Y - 200));
        assertTrue(touch(bar, MotionEvent.ACTION_MOVE, 810, Y - 400));
        assertTrue("the swipe's lift went to the bar", touch(bar, MotionEvent.ACTION_UP, 810, Y - 400));
        assertEquals("the swipe moved the bar", 100, bar.getProgress());

        // The pager taking the swipe away ends it the same way.
        assertTrue(touch(bar, MotionEvent.ACTION_DOWN, 800, Y));
        assertTrue(touch(bar, MotionEvent.ACTION_CANCEL, 800, Y));
        assertEquals("a cancelled press moved the bar", 100, bar.getProgress());
        String line = statusLine();
        assertFalse("a swipe was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void aBarThatCantSeekIsFacebooks() {
        Settings.TAP_TO_SEEK.save(true);
        assertFalse("a bar with no length yet held the press", touch(bar(0, 0), MotionEvent.ACTION_DOWN, 800, Y));
        SeekBar off = bar(1000, 100);
        off.setEnabled(false);
        assertFalse("a bar Facebook turned off held the press", touch(off, MotionEvent.ACTION_DOWN, 800, Y));
        SeekBar bare = bar(1000, 100);
        bare.setThumb(null);
        assertFalse("a bar with no thumb held the press", touch(bare, MotionEvent.ACTION_DOWN, 800, Y));
        assertFalse("no bar held the press", TapToSeek.takesTouch(null, null));
    }

    @Test
    public void pausedOrNotReadyAPressIsFacebooks() {
        Settings.TAP_TO_SEEK.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertFalse("a Hushfacebook paused by " + reason + " held the press",
                    touch(bar(1000, 100), MotionEvent.ACTION_DOWN, 800, Y));
            PauseForTests.resume();
        }
        SeekBar bar = bar(1000, 100);
        SettingsContextRule.withoutContext(() ->
                assertFalse("the press was held before the settings were ready", touch(bar, MotionEvent.ACTION_DOWN, 800, Y)));
        assertTrue("on again after the pause, the press wasn't held", touch(bar(1000, 100), MotionEvent.ACTION_DOWN, 800, Y));
    }

    /**
     * Facebook's bar with the patch's accessibility override on it, and a video that moves as
     * Facebook moves it: when a drag ends, never on a bare progress change. Thumb-only turns away a
     * press that misses the thumb, as Facebook's handler does for the accounts it's on for.
     */
    private static final class PatchedBar extends SeekBar {
        final boolean thumbOnly;
        int video = -1;
        int taps;
        private float pressedAt;
        private boolean moved;

        PatchedBar(boolean thumbOnly) {
            super(RuntimeEnvironment.getApplication());
            this.thumbOnly = thumbOnly;
            setOnSeekBarChangeListener(new OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int progress, boolean user) {}
                @Override public void onStartTrackingTouch(SeekBar bar) {}
                @Override public void onStopTrackingTouch(SeekBar bar) {
                    if (moved) video = bar.getProgress();
                }
            });
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                if (thumbOnly && !getThumb().getBounds().contains((int) event.getX(), getThumb().getBounds().centerY())) return false;
                pressedAt = event.getX();
                moved = false;
            }
            if (Math.abs(event.getX() - pressedAt) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) moved = true;
            if (event.getActionMasked() == MotionEvent.ACTION_UP && !moved) taps++;
            return super.onTouchEvent(event);
        }

        @Override
        public boolean performAccessibilityAction(int action, Bundle arguments) {
            return TapToSeek.takesAction(this, action, arguments) || super.performAccessibilityAction(action, arguments);
        }

        boolean setsTo(float progress) {
            Bundle arguments = new Bundle();
            arguments.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, progress);
            boolean answered = performAccessibilityAction(android.R.id.accessibilityActionSetProgress, arguments);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
            return answered;
        }

        boolean steps(boolean forward) {
            boolean answered = performAccessibilityAction(forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null);
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(TapToSeek.LIFT_DELAY_MS));
            return answered;
        }
    }

    private static PatchedBar patchedBar(boolean thumbOnly, int progress) {
        PatchedBar bar = new PatchedBar(thumbOnly);
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(40);
        thumb.setIntrinsicHeight(40);
        bar.setThumb(thumb);
        bar.setThumbOffset(20);
        bar.setPadding(20, 0, 20, 0);
        bar.setMax(1000);
        bar.setProgress(progress);
        bar.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
        bar.layout(0, 0, 1000, 60);
        return bar;
    }

    @Test
    public void talkBacksSeekMovesTheVideoAndNotOnlyTheBar() {
        Settings.TAP_TO_SEEK.save(true);
        for (boolean thumbOnly : new boolean[]{false, true}) {
            PatchedBar bar = patchedBar(thumbOnly, 0);
            assertTrue("the seek wasn't answered", bar.setsTo(420));
            assertTrue("thumb only " + thumbOnly + ": the video went to " + bar.video, Math.abs(420 - bar.video) <= 2);
            assertEquals("the bar shows another spot", bar.video, bar.getProgress());
            assertTrue("back wasn't answered", bar.setsTo(100));
            assertTrue("thumb only " + thumbOnly + ": back went to " + bar.video, Math.abs(100 - bar.video) <= 2);
            assertTrue(bar.setsTo(1000));
            assertTrue("the end wasn't reached: " + bar.video, bar.video >= 998);
            assertEquals("a seek reached the video as a tap", 0, bar.taps);
        }
        String line = statusLine();
        assertTrue(line, line != null && line.contains(TapToSeek.ACTED + " 6"));
    }

    @Test
    public void talkBacksStepMovesTheVideoATwentiethAtATime() {
        Settings.TAP_TO_SEEK.save(true);
        PatchedBar bar = patchedBar(true, 500);
        assertTrue(bar.steps(true));
        assertTrue("forward went to " + bar.video, Math.abs(550 - bar.video) <= 2);
        assertTrue(bar.steps(false));
        assertTrue(bar.steps(false));
        assertTrue("back went to " + bar.video, Math.abs(450 - bar.video) <= 4);
        PatchedBar atEnd = patchedBar(true, 1000);
        assertFalse("a step past the end was answered", atEnd.steps(true));
        assertEquals("a step past the end seeked", -1, atEnd.video);
    }

    @Test
    public void aVeryShortSeekIsStillADragAndNotATapOnTheVideo() {
        Settings.TAP_TO_SEEK.save(true);
        for (int from : new int[]{0, 500, 1000}) {
            PatchedBar bar = patchedBar(true, from);
            int to = from == 1000 ? 995 : from + 5;
            assertTrue(bar.setsTo(to));
            assertTrue("from " + from + " it went to " + bar.video, Math.abs(to - bar.video) <= 2);
            assertEquals("it reached the video as a tap", 0, bar.taps);
        }
    }

    @Test
    public void talkBacksSeekRunsTheRightWayOnARightToLeftBar() {
        Settings.TAP_TO_SEEK.save(true);
        PatchedBar bar = patchedBar(false, 0);
        bar.getContext().getApplicationInfo().flags |= android.content.pm.ApplicationInfo.FLAG_SUPPORTS_RTL;
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        bar.layout(0, 0, 999, 60);
        bar.layout(0, 0, 1000, 60);
        assertTrue(bar.setsTo(300));
        assertTrue("it went to " + bar.video, Math.abs(300 - bar.video) <= 25);
    }

    @Test
    public void offPausedOrDisabledTalkBacksSeekStaysFacebooks() {
        PatchedBar off = patchedBar(false, 0);
        assertTrue(off.setsTo(420));
        assertEquals("off, Android still moves the bar", 420, off.getProgress());
        assertEquals("off, the video moved", -1, off.video);

        Settings.TAP_TO_SEEK.save(true);
        PatchedBar disabled = patchedBar(false, 0);
        disabled.setEnabled(false);
        assertFalse(disabled.setsTo(420));
        assertEquals(-1, disabled.video);

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        PatchedBar paused = patchedBar(false, 0);
        assertTrue(paused.setsTo(420));
        assertEquals("paused, the video moved", -1, paused.video);
    }
}
