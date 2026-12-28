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
    private View moreOptions;
    private FrameLayout screen;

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

    /**
     * #729 on 591: the time beside the bar ended where the track did, at 1046, and the side column's
     * last button, More options at 945,2007 to 1080,2083, lay over its digits from 823 to 1046 on
     * every reel of the S22's Reels tab. The text now ends {@link SeekPreviewRoom#GAP_DP} short of that
     * button, on the bar's line still, and the track ends before the text.
     */
    @Test
    @Config(qualifiers = "w360dp-h772dp-xxhdpi")
    public void theTimeBesideTheBarStopsShortOfTheSideColumnsLastButton() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        SeekBar bar = build591();
        int[] at = onScreen(moreOptions);
        assertEquals("the S22's More options", 945, at[0]);
        assertEquals("the S22's More options", 2007, at[1]);
        ProgressBar.refreshesTime(label, bar);
        frame();

        // The digits, 34 to 257 of the label, end at 945 less 24, on the bar's line at 2062.
        assertEquals("the time ran under More options", 921 - 257, label.getTranslationX(), 0f);
        assertEquals("the time left the bar's line", 2032, onScreen(label)[1]);
        assertEquals("the track ran under the time", 698 - 24 - 18, 1080 - bar.getPaddingRight());
        frame();
        assertEquals("no drift", 921 - 257, label.getTranslationX(), 0f);

        // With nothing down the side there, the time ends at the track's old end again.
        moreOptions.setVisibility(View.GONE);
        frame();
        assertEquals(1046 - 257, label.getTranslationX(), 0f);
        assertEquals(823 - 24 - 18, 1080 - bar.getPaddingRight());
    }

    /**
     * #729: a reel loaded paused, as with Tap to play, gets the scrubber's light mount but no progress
     * update until it plays. On the S22 its time stayed above the bar at 34,1954 to 257,2015, over the
     * caption's last row from 1990, while the caption had only the 24 dp meant for a time beside the
     * bar. The mount now puts the time beside the bar, and until a time sits there the caption keeps
     * the time's row.
     */
    @Test
    @Config(qualifiers = "w360dp-h772dp-xxhdpi")
    public void aReelLoadedPausedHasItsTimeBesideTheBarFromTheMount() {
        Settings.KEEP_PROGRESS_BAR.save(true);
        Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.save(true);
        build591();
        // Facebook lays the footer out before the scrubber's light mount (S22 log, 2026-12-28).
        assertTrue("the caption lost the time's row while the time sat above the bar", ProgressBar.liftsFooter());
        ProgressBar.footerStatus(FooterStatus.HIDDEN);
        assertEquals("the caption got only the bar's room under the time above it", 45f, ProgressBar.playingRoom(45f), 0f);

        assertEquals("the S22's time above the bar", 1954, onScreen(label)[1]);
        SeekPreviewRoom.updated(label);
        frame();
        assertEquals("the time stayed above the bar until the reel played", 2032, onScreen(label)[1]);
        assertEquals(921 - 257, label.getTranslationX(), 0f);
        assertFalse("the time beside the bar kept a row for it", ProgressBar.liftsFooter());
        ProgressBar.footerStatus(FooterStatus.HIDDEN);
        assertEquals("a playing reel's caption was left on the bar", 24f, ProgressBar.playingRoom(45f), 0f);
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

    /** Stands in for Facebook's footer status enum: the hook goes by the value's name. */
    private enum FooterStatus { HIDDEN }

    /**
     * The S22's Reels tab on 591 (dumpsys, 2026-12-28), at its 1080 by 2316: the reel's details 200 px
     * up for the tab bar, so the side column runs from 1139 and its last button, More options, covers
     * 945,2007 to 1080,2083. The scrubber's host is lifted 225 px: the time label from 1954, its digits
     * 34 to 257 wide and 61 tall, and the bar from 2023 with its line at 2062 and its track from 34 to 1046.
     */
    private SeekBar build591() {
        screen = new FrameLayout(activity);
        LithoView viewer = new LithoView(activity);
        place(screen, viewer, 0, 75, 1080, 2316);
        FrameLayout list = new FrameLayout(activity);
        place(viewer, list, 0, 0, 1080, 2241);
        LithoView reel = new LithoView(activity);
        place(list, reel, 0, 1, 1080, 2242);
        ComponentHost details = new ComponentHost(activity);
        place(reel, details, 0, 1263, 1080, 2241);
        details.setTranslationY(-200);
        ComponentHost row = new ComponentHost(activity);
        place(details, row, 0, 0, 1080, 978);
        place(row, new ComponentHost(activity), 0, 633, 945, 876);
        ComponentHost side = new ComponentHost(activity);
        place(row, side, 945, 0, 1080, 944);
        int[] tops = {0, 174, 348, 522, 696, 868, 944};
        for (int i = 0; i + 1 < tops.length; i++) {
            ComponentHost button = new ComponentHost(activity);
            button.setClickable(true);
            place(side, button, 0, tops[i], 135, tops[i + 1]);
            moreOptions = button;
        }
        ComponentHost host = new ComponentHost(activity);
        place(viewer, host, 0, 1186, 1080, 2266);
        host.setTranslationY(-225);
        frame = new FrameLayout(activity);
        place(host, frame, 0, 0, 1080, 1080);
        label = new FrameLayout(activity);
        place(frame, label, 0, 918, 291, 1080);
        place(label, new TextView(activity), 34, 0, 125, 61);
        place(label, new TextView(activity), 136, 0, 155, 61);
        place(label, new TextView(activity), 166, 0, 257, 61);
        FrameLayout barRow = new FrameLayout(activity);
        place(frame, barRow, 0, 984, 1080, 1080);
        SeekBar bar = new SeekBar(activity);
        ShapeDrawable thumb = new ShapeDrawable();
        thumb.setIntrinsicWidth(36);
        thumb.setIntrinsicHeight(36);
        bar.setThumb(thumb);
        bar.setThumbOffset(18);
        bar.setProgressDrawable(new ShapeDrawable());
        bar.setPadding(34, 0, 34, 0);
        place(barRow, bar, 0, 3, 1080, 81);
        activity.setContentView(screen);
        layOut();
        return bar;
    }

    /** Where [view] is on the S22's screen: its spot in the window less the test window's own bar above it. */
    private int[] onScreen(View view) {
        int[] origin = new int[2];
        screen.getLocationInWindow(origin);
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return new int[] {at[0] - origin[0], at[1] - origin[1]};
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
