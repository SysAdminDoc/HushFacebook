/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.drawable.ShapeDrawable;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import com.facebook.litho.ComponentHost;
import com.facebook.litho.LithoView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Duration;

import app.morphe.extension.facebook.media.ProgressBar;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Facebook's seek preview clears a kept name and caption. The tree copies the S22's Reels viewer
 * mid-drag on 586 (2026-11-10): the footer block from 1771 on screen, and the scrubber's host beside
 * the list of reels with the preview inflated into its frame on the first drag, its box from 1614 to
 * 2024.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w384dp-h823dp-xxhdpi")
public class SeekPreviewRoomTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Activity activity;
    private ComponentHost overlay;
    private FrameLayout frame;
    private FrameLayout label;
    private FrameLayout preview;
    private LinearLayout box;

    @Before
    public void setUp() {
        SeekPreviewRoom.reset();
        HookStatus.clear();
        Settings.KEEP_REEL_OVERLAY.save(true);
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(activity);
        LithoView viewer = new LithoView(activity);
        place(root, viewer, 0, 0, 1080, 2200);
        FrameLayout list = new FrameLayout(activity);
        place(viewer, list, 0, 0, 1080, 2200);
        LithoView reel = new LithoView(activity);
        place(list, reel, 0, 0, 1080, 2200);
        overlay = new ComponentHost(activity);
        place(reel, overlay, 0, 916, 1080, 2105);
        ComponentHost row = new ComponentHost(activity);
        place(overlay, row, 0, 0, 1080, 1091);
        ComponentHost column = new ComponentHost(activity);
        place(row, column, 0, 872, 945, 1057);
        place(column, new ComponentHost(activity), 0, -17, 945, 202);
        ComponentHost actions = new ComponentHost(activity);
        place(row, actions, 945, 0, 1080, 1057);
        FrameLayout host = new FrameLayout(activity);
        place(viewer, host, 0, 1085, 1080, 2165);
        frame = new FrameLayout(activity);
        place(host, frame, 0, 0, 1080, 1080);
        label = new FrameLayout(activity);
        place(frame, label, 0, 918, 291, 1080);
        place(frame, new FrameLayout(activity), 0, 984, 1080, 1080);
        activity.setContentView(root);
        layOut();
    }

    @After
    public void tearDown() {
        Settings.KEEP_REEL_OVERLAY.resetToDefault();
        Settings.KEEP_PROGRESS_BAR.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME.resetToDefault();
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.resetToDefault();
        SeekPreviewRoom.reset();
        HookStatus.clear();
    }

    /** #706: the caption ends exactly where the elapsed digits begin, with 140 px to the bar. */
    @Test
    public void aTallTimeClearsTheCaptionEvenWhenOnlyShownDuringSeeking() {
        Settings.KEEP_REEL_OVERLAY.save(false);
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        View bar = frame.getChildAt(1);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
        params.topMargin += 13; // Footer bottom 2003. Scrubber label top 2003.
        overlay.setLayoutParams(params);
        place(label, new TextView(activity), 0, 0, 133, 60);
        place(label, new TextView(activity), 145, 0, 285, 60);
        FrameLayout.LayoutParams barParams = (FrameLayout.LayoutParams) bar.getLayoutParams();
        barParams.topMargin = 1036;
        barParams.height = 44;
        bar.setLayoutParams(barParams);
        layOut();
        ProgressBar.refreshesTime(label, bar);
        frame();
        float gap = 8 * activity.getResources().getDisplayMetrics().density;
        assertEquals(gap, label.getTranslationY(), 0f);
        frame();
        assertEquals("no drift", gap, label.getTranslationY(), 0f);
        overlay.setTranslationY(30);
        frame();
        assertEquals("translated caption", gap + 30, label.getTranslationY(), 0f);
        overlay.setTranslationY(0);
        frame();
        assertEquals("caption returned", gap, label.getTranslationY(), 0f);
        label.setVisibility(View.INVISIBLE);
        frame();
        assertEquals("Facebook hid the time", 0f, label.getTranslationY(), 0f);
        label.setVisibility(View.VISIBLE);
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        frame();
        assertEquals("also when the time stays up", gap, label.getTranslationY(), 0f);
        params.topMargin -= 90;
        overlay.setLayoutParams(params);
        layOut();
        frame();
        assertEquals("the incoming reel has room", 0f, label.getTranslationY(), 0f);
    }

    /**
     * #729: with Put the time beside the bar on, the time ends where the bar's track ended, centered on
     * the bar's line, and the track ends before it, clear by the thumb's overhang and the gap. Wider
     * digits widen the room, narrower ones keep it, and with the switch off both go back.
     */
    @Test
    public void theTimeBesideTheBarEndsTheTrackBeforeIt() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        // The caption well clear of the time, so the time above the bar stays where Facebook put it.
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
        params.topMargin -= 90;
        overlay.setLayoutParams(params);
        frame.removeViewAt(1);
        SeekBar bar = new SeekBar(activity);
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(36);
        thumb.setIntrinsicHeight(36);
        bar.setThumb(thumb);
        bar.setThumbOffset(18);
        bar.setProgressDrawable(new ShapeDrawable());
        bar.setPadding(45, 0, 45, 0);
        place(frame, bar, 0, 984, 1080, 1080);
        place(label, new TextView(activity), 0, 0, 133, 60);
        TextView total = new TextView(activity);
        place(label, total, 145, 0, 285, 60);
        layOut();
        ProgressBar.refreshesTime(label, bar);
        frame();

        int gap = Math.round(8 * activity.getResources().getDisplayMetrics().density) + 18;
        assertEquals("the track runs under the time", 45 + 285 + gap, bar.getPaddingRight());
        assertEquals("the track wasn't sized again", 1080 - 45 - (45 + 285 + gap),
                bar.getProgressDrawable().getBounds().width());
        // The text ends at the track's old end, 1035, its middle (30 into the label) on the bar's line, 48 into it.
        assertEquals(750f, label.getTranslationX(), 0f);
        assertEquals(984 + 48 - 918 - 30, label.getTranslationY(), 0f);
        frame();
        assertEquals("no drift", 750f, label.getTranslationX(), 0f);
        assertEquals("no drift", 84f, label.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(SeekPreviewRoom.BESIDE + " 1"));

        total.layout(145, 0, 315, 60);
        frame();
        assertEquals("wider digits", 45 + 315 + gap, bar.getPaddingRight());
        assertEquals(720f, label.getTranslationX(), 0f);
        total.layout(145, 0, 285, 60);
        frame();
        assertEquals("the track's end moved back for narrower digits", 45 + 315 + gap, bar.getPaddingRight());
        assertEquals(750f, label.getTranslationX(), 0f);

        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(false);
        frame();
        assertEquals("the switch off kept the time beside the bar", 0f, label.getTranslationX(), 0f);
        assertEquals(0f, label.getTranslationY(), 0f);
        assertEquals("the switch off kept the track short", 45, bar.getPaddingRight());
        assertEquals(1080 - 90, bar.getProgressDrawable().getBounds().width());

        // Facebook's own translation stays under the move and comes back as it was.
        label.setTranslationY(-15);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        frame();
        assertEquals(84f, label.getTranslationY(), 0f);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        frame();
        assertEquals("with the time off nothing sits beside the bar", -15f, label.getTranslationY(), 0f);
        assertEquals(0f, label.getTranslationX(), 0f);
        assertEquals(45, bar.getPaddingRight());
    }

    @Test
    public void movingBelowOneBlockCannotPutTheTimeInsideTheNextOne() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(false);
        place(label, new TextView(activity), 0, 0, 133, 16);
        place(label, new TextView(activity), 145, 0, 285, 16);
        overlay.setTranslationY(13);
        ComponentHost second = new ComponentHost(activity);
        place((ViewGroup) overlay.getParent(), second, 0, 1990, 1080, 2105);
        ComponentHost holder = new ComponentHost(activity);
        place(second, holder, 0, 32, 945, 44);
        place(holder, new ComponentHost(activity), 0, 0, 945, 18);
        second.setTranslationX(300);
        layOut();
        ProgressBar.refreshesTime(label, frame.getChildAt(1));
        float gap = 8 * activity.getResources().getDisplayMetrics().density;
        frame();
        assertEquals(gap, label.getTranslationY(), 0f);
        second.setTranslationX(0);
        frame();
        assertEquals("clear the second block too", 37 + gap, label.getTranslationY(), 0f);
        frame();
        assertEquals("no drift", 37 + gap, label.getTranslationY(), 0f);
    }

    @Test
    public void keptTimeAndColumnLiftSettleWithoutDriftingAcrossFrames() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME.save(true);
        place(label, new TextView(activity), 0, 0, 133, 16);
        place(label, new TextView(activity), 145, 0, 285, 16);
        overlay.setTranslationY(13);
        // A second child under the reel page matches a real player + overlay branch so column lift runs too.
        place((ViewGroup) overlay.getParent(), new FrameLayout(activity), 0, 0, 1080, 1800);
        layOut();
        ProgressBar.refreshesTime(label, frame.getChildAt(1));
        frame();
        float settledOverlay = overlay.getTranslationY();
        float settledLabel = label.getTranslationY();
        float density = activity.getResources().getDisplayMetrics().density;
        assertEquals("column lift raised the overlay by its 4dp gap", 13f - 4f * density, settledOverlay, 0f);
        assertEquals("seek time took the remaining 4dp to reach its 8dp gap", 4f * density, settledLabel, 0f);
        for (int i = 0; i < 4; i++) {
            frame();
            assertEquals("overlay stays settled on frame " + i, settledOverlay, overlay.getTranslationY(), 0f);
            assertEquals("label stays settled on frame " + i, settledLabel, label.getTranslationY(), 0f);
        }
    }

    @Test
    public void aCaptionCanSlideUnderTheTimeWithoutALayoutOrAVerticalMove() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        place(label, new TextView(activity), 0, 0, 133, 60);
        place(label, new TextView(activity), 145, 0, 285, 60);
        overlay.setTranslationY(13); // Caption bottom and time top are both 2003.
        overlay.setTranslationX(300);
        layOut();
        ProgressBar.refreshesTime(label, frame.getChildAt(1));
        frame();
        assertEquals("caption starts beside the digits", 0f, label.getTranslationY(), 0f);
        float gap = 8 * activity.getResources().getDisplayMetrics().density;
        overlay.setTranslationX(0);
        frame();
        assertEquals("caption slid under the digits", gap, label.getTranslationY(), 0f);
        label.setTranslationX(960);
        frame();
        assertEquals("time moved past the caption", 0f, label.getTranslationY(), 0f);
        label.setTranslationX(0);
        frame();
        assertEquals("time returned", gap, label.getTranslationY(), 0f);
        overlay.setTranslationX(300);
        frame();
        assertEquals("caption slid away", 0f, label.getTranslationY(), 0f);
    }

    @Test
    public void theTimeNeverMovesOntoTheThumbAndGivesBackFacebooksTranslation() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        View bar = frame.getChildAt(1);
        place(label, new TextView(activity), 0, 0, 133, 100);
        place(label, new TextView(activity), 145, 0, 285, 100);
        label.setTranslationY(-15);
        layOut();
        ProgressBar.refreshesTime(label, bar);
        frame();
        // Bar center 2117. Label ends at 2088, leaving 5 px to move before its 24 px gap.
        assertEquals(-10f, label.getTranslationY(), 0f);
        Settings.KEEP_PROGRESS_BAR.save(false);
        frame();
        assertEquals(-15f, label.getTranslationY(), 0f);
    }

    @Test
    public void aKeptPressRaisesThePreviewOffTheFooterUntilTheBoxGoes() {
        SeekPreviewRoom.updated(label);
        frame();

        showPreview();
        frame();

        float lift = 2024 + 8 * activity.getResources().getDisplayMetrics().density - 1771;
        assertEquals(-lift, preview.getTranslationY(), 0f);
        frame();
        assertEquals("and it doesn't keep rising", -lift, preview.getTranslationY(), 0f);
        assertTrue(HookStatus.report().toString().contains(SeekPreviewRoom.LIFTED + " 1"));

        box.setVisibility(View.GONE);
        frame();
        assertEquals("the release puts it back", 0f, preview.getTranslationY(), 0f);

        SeekPreviewRoom.pressed();
        box.setVisibility(View.VISIBLE);
        layOut();
        frame();
        assertEquals("and the next press raises it again", -lift, preview.getTranslationY(), 0f);
    }

    @Test
    public void aTranslationFacebookSetsMidPressGetsTheRiseOnTopAndStaysAfter() {
        SeekPreviewRoom.updated(label);
        showPreview();
        preview.setTranslationY(-10);
        frame();

        float lift = 2024 + 8 * activity.getResources().getDisplayMetrics().density - 1771;
        assertEquals(-10 - lift, preview.getTranslationY(), 0f);

        box.setVisibility(View.GONE);
        frame();
        assertEquals(-10f, preview.getTranslationY(), 0f);
    }

    @Test
    public void aPreviewWithNoKeptPressStaysWhereFacebookPutsIt() {
        SeekPreviewRoom.updated(label);
        showPreviewWithoutPress();
        frame();

        assertEquals(0f, preview.getTranslationY(), 0f);
        assertFalse(HookStatus.report().toString().contains(SeekPreviewRoom.LIFTED));
    }

    @Test
    public void withTheSwitchOffThePreviewStays() {
        Settings.KEEP_REEL_OVERLAY.save(false);
        SeekPreviewRoom.updated(label);
        showPreview();
        frame();

        assertEquals(0f, preview.getTranslationY(), 0f);
    }

    @Test
    public void aFooterAboveTheBoxLeavesItAlone() {
        // A footer laid out higher: it ends above where the box starts.
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlay.getLayoutParams();
        params.topMargin -= 500;
        overlay.setLayoutParams(params);
        layOut();
        SeekPreviewRoom.updated(label);
        showPreview();
        frame();

        assertEquals(0f, preview.getTranslationY(), 0f);
    }

    /** Facebook inflates the preview from its stub at the press, then lays it out. */
    private void showPreview() {
        SeekPreviewRoom.pressed();
        showPreviewWithoutPress();
    }

    private void showPreviewWithoutPress() {
        preview = new FrameLayout(activity);
        place(frame, preview, 45, 529, 1035, 1080);
        box = new LinearLayout(activity);
        place(preview, box, 349, 0, 630, 410);
        layOut();
    }

    private void frame() {
        label.getViewTreeObserver().dispatchOnPreDraw();
    }

    private static void place(ViewGroup parent, View child, int left, int top, int right, int bottom) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layOut() {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }
}
