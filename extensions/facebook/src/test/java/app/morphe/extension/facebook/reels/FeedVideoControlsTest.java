/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;

import androidx.recyclerview.widget.RecyclerView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.RobolectricTestRunner;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.media.ReelSpeedForTests;
import app.morphe.extension.facebook.media.ResumePlaybackForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w1080dp-h2400dp-mdpi")
public class FeedVideoControlsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();
    private ActivityController<Activity> window;
    private Activity activity;
    private FrameLayout root;
    private RecyclerView list;
    private FrameLayout row;
    private final Player player = new Player();
    private final List<Boolean> commands = new ArrayList<>();
    private final List<String> casts = new ArrayList<>();
    private final List<String> opens = new ArrayList<>();
    private final List<Boolean> wides = new ArrayList<>();
    private final List<Integer> seeks = new ArrayList<>();
    /** Each mark of the player as behind live or not, and how many seeks had gone before it. */
    private final List<String> rewinds = new ArrayList<>();
    private boolean fail;

    private static final class Media { String id = "video"; boolean ordinary = true; boolean live; }
    private static final class Player {
        ViewGroup view;
        Media params = new Media();
        String origin = "newsfeed::feed_story";
        boolean playing;
        int position, length, positionReads;
        float speed = 1f;
    }
    private final List<Float> speeds = new ArrayList<>();

    @Before public void setUp() {
        FeedVideoControls.reset();
        FeedVideoControls.inBuildForTests = true;
        FeedVideoControls.access = new FeedVideoControls.Players() {
            public ViewGroup view(Object of) {
                if (fail) throw new IllegalStateException("unavailable player");
                return ((Player) of).view;
            }
            public Object params(Object of) { return ((Player) of).params; }
            public Object origin(Object of) { return ((Player) of).origin; }
            public String videoId(Object params) { return ((Media) params).id; }
            public boolean eligible(Object params) { return ((Media) params).ordinary; }
            public boolean live(Object params) { return ((Media) params).live; }
            public boolean playing(Object of) { return ((Player) of).playing; }
            public void command(Object of, boolean play) {
                assertEquals(Looper.getMainLooper(), Looper.myLooper());
                assertTrue(of == player);
                commands.add(play);
                ((Player) of).playing = play;
            }
            public void cast(View from, String videoId) {
                assertTrue(from == FeedVideoControls.showingCast(player));
                casts.add(videoId);
            }
            public void open(View from, String videoId, boolean wide) {
                assertTrue(from == FeedVideoControls.showingOpen(player));
                opens.add(videoId);
                wides.add(wide);
            }
            public int position(Object of) {
                if (fail) throw new IllegalStateException("unavailable player");
                ((Player) of).positionReads++;
                return ((Player) of).position;
            }
            public int length(Object of, Object params) { return ((Player) of).length; }
            public void seek(Object of, int positionMs) {
                assertEquals(Looper.getMainLooper(), Looper.myLooper());
                assertTrue(of == player);
                seeks.add(positionMs);
            }
            public void rewind(Object of, boolean rewound) {
                assertEquals(Looper.getMainLooper(), Looper.myLooper());
                assertTrue(of == player);
                rewinds.add(rewound + "@" + seeks.size());
            }
            public float speed(Object of) { return ((Player) of).speed; }
            public void speed(Object of, float speed) {
                assertEquals(Looper.getMainLooper(), Looper.myLooper());
                assertTrue(of == player);
                speeds.add(speed);
                ((Player) of).speed = speed;
            }
        };
        Settings.TAP_TO_PLAY.save(false);
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(true);
        window = Robolectric.buildActivity(Activity.class).setup();
        activity = window.get();
        root = new FrameLayout(activity);
        list = new RecyclerView(activity, true);
        place(root, list, 0, 100, 1080, 2100);
        row = new FrameLayout(activity);
        place(list, row, 0, 0, 1080, 1100);
        player.view = container(row, 300);
        place(player.view, new SurfaceView(activity), 0, 0, 1080, 600);
        activity.setContentView(root);
        layout();
        window.windowFocusChanged(true);
        attach(player);
    }

    @After public void restore() {
        FeedVideoControls.reset();
        app.morphe.extension.facebook.comments.OpenSheets.reset();
        Settings.RESUME_LONG_VIDEOS.resetToDefault();
        ResumePlaybackForTests.forget();
        Settings.INLINE_FEED_VIDEO_CONTROLS.resetToDefault();
        Settings.FEED_VIDEO_CAST_BUTTON.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_FADE.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_LOWER.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_EDGE.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_THIN.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS.resetToDefault();
        Settings.STORY_SEEK_BAR.resetToDefault();
        Settings.STORY_SEEK_BAR_FADE.resetToDefault();
        Settings.STORY_SEEK_BAR_TIMES.resetToDefault();
        Settings.FEED_VIDEO_FULL_PLAYER_BUTTON.resetToDefault();
        Settings.FEED_VIDEO_FULL_PLAYER_CORNER.resetToDefault();
        Settings.FEED_VIDEO_SKIP_BUTTONS.resetToDefault();
        Settings.FEED_VIDEO_SPEED_BUTTON.resetToDefault();
        Settings.KEEP_VIDEO_SPEED.resetToDefault();
        ReelSpeedForTests.forget();
        Settings.FEED_VIDEO_SEEK_BAR_TIMES.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_LENGTH.resetToDefault();
        Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER.resetToDefault();
        Settings.TAP_TO_PLAY.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        LogBufferManager.clearLogBuffer();
        PauseForTests.resume();
        HookStatus.clear();
        if (window != null) window.pause().stop().destroy();
    }

    private FrameLayout container(ViewGroup into, int top) {
        FrameLayout container = new FrameLayout(activity);
        place(into, container, 0, top, 1080, 600);
        return container;
    }

    private static void place(ViewGroup parent, View child, int left, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(width, height, Gravity.LEFT | Gravity.TOP);
        params.leftMargin = left;
        params.topMargin = top;
        parent.addView(child, params);
    }

    private void layout() {
        activity.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
    }

    private void attach(Player of) {
        FeedVideoControls.attached(of.view, of);
        drain();
    }

    private static void drain() { shadowOf(Looper.getMainLooper()).idle(); }

    private View button() { return FeedVideoControls.showing(player); }

    private View cast() { return FeedVideoControls.showingCast(player); }

    private void castOn() {
        FeedVideoControls.videoPatchInBuildForTests = true;
        Settings.FEED_VIDEO_CAST_BUTTON.save(true);
        FeedVideoControls.settingsChanged();
        drain();
    }

    private View open() { return FeedVideoControls.showingOpen(player); }

    private void openOn() {
        Settings.FEED_VIDEO_FULL_PLAYER_BUTTON.save(true);
        FeedVideoControls.settingsChanged();
        drain();
    }

    private View back() { return FeedVideoControls.showingSkip(player, false); }

    private View ahead() { return FeedVideoControls.showingSkip(player, true); }

    private void skipOn() {
        Settings.FEED_VIDEO_SKIP_BUTTONS.save(true);
        FeedVideoControls.settingsChanged();
        drain();
    }

    private FeedVideoControls.Button speed() { return (FeedVideoControls.Button) FeedVideoControls.showingSpeed(player); }

    private void speedOn() {
        FeedVideoControls.speedInBuildForTests = true;
        Settings.FEED_VIDEO_SPEED_BUTTON.save(true);
        FeedVideoControls.settingsChanged();
        drain();
    }

    private SeekBar bar() { return FeedVideoControls.showingBar(player); }

    /** A minute long video a quarter of the way through, and the bar laid out on it. */
    private void barOn() {
        player.length = 60000;
        player.position = 15000;
        Settings.FEED_VIDEO_SEEK_BAR.save(true);
        FeedVideoControls.settingsChanged();
        drain();
        layout();
    }

    private void refreshAfterLayout() {
        layout();
        FeedVideoControls.changed(player);
        drain();
    }

    private static void tick() { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300)); }

    private static void touch(View view, int action, int x) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, action, x, view.getHeight() / 2f, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static int[] on(View view) {
        int[] at = new int[2];
        view.getLocationInWindow(at);
        return at;
    }

    private View paint(ViewGroup into, int top, int height) {
        View view = new View(activity);
        view.setBackgroundColor(0xFF000000);
        place(into, view, 0, top, 1080, height);
        return view;
    }

    private static FrameLayout.LayoutParams at(View button) {
        return (FrameLayout.LayoutParams) button.getLayoutParams();
    }

    @Test public void seekBarRunsJustAboveTheVideosBottomEdgeAndFollowsThePlayer() {
        assertNull("it starts off", bar());
        barOn();
        SeekBar bar = bar();
        assertNotNull(bar);
        assertEquals("Feed video position", bar.getContentDescription());
        assertTrue(bar.getParent() == button().getParent());
        assertEquals(0, on(bar)[0]);
        assertEquals(1080, bar.getWidth());
        assertEquals(FeedVideoControls.BAR_DP, bar.getHeight());
        assertEquals("it leaves the video's bottom corners to Facebook's buttons",
                on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP, on(bar)[1] + bar.getHeight());
        assertEquals(60000, bar.getMax());
        assertEquals(15000, bar.getProgress());
        player.position = 30000;
        tick();
        assertEquals(30000, bar.getProgress());
        player.position = 90000;
        tick();
        assertEquals("a position past the end stays on the bar", 60000, bar.getProgress());
        assertTrue("following the player moves nothing", seeks.isEmpty());
        assertTrue(commands.isEmpty());
    }

    /** One of Facebook's buttons on the video, a 32 px image a screen reader names. */
    private View cornerButton(int left, int top, String said) {
        ImageView view = new ImageView(activity);
        view.setContentDescription(said);
        place(player.view, view, left, top, 32, 32);
        return view;
    }

    /** A playing video moving on for [ms], a tick at a time. */
    private void play(long ms) {
        for (long gone = 0; gone < ms; gone += 250) {
            if (player.playing) player.position += 250;
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250));
        }
    }

    private static void save(app.morphe.extension.shared.settings.BooleanSetting setting, boolean value) {
        setting.save(value);
        FeedVideoControls.settingsChanged();
        drain();
    }

    @Test public void lowerMovesTheBarAndFacebooksCornerButtonsDownTogetherAndPutsThemBack() {
        View speaker = cornerButton(1040, 540, "Unmute sound");
        View tagged = cornerButton(8, 540, "Tagged people");
        View caption = cornerButton(8, 480, "Above the strip the bar leaves");
        View middle = cornerButton(524, 540, "Not near a side");
        speaker.setTranslationY(3);
        layout();
        barOn();
        int edge = on(player.view)[1] + 600;
        assertEquals(edge - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());
        assertEquals("off, nothing of Facebook's moves", 3f, speaker.getTranslationY(), 0f);

        save(Settings.FEED_VIDEO_SEEK_BAR_LOWER, true);
        refreshAfterLayout();
        layout();
        assertEquals("the speaker keeps the offset Facebook gave it", 3f + FeedVideoControls.LOWER_DP, speaker.getTranslationY(), 0f);
        assertEquals((float) FeedVideoControls.LOWER_DP, tagged.getTranslationY(), 0f);
        assertEquals(0f, caption.getTranslationY(), 0f);
        assertEquals(0f, middle.getTranslationY(), 0f);
        assertEquals("the bar comes down with them", edge - FeedVideoControls.BAR_LIFT_DP + FeedVideoControls.LOWER_DP,
                on(bar())[1] + bar().getHeight());
        assertEquals(FeedVideoControls.BAR_DP, bar().getHeight());

        // Facebook moves the speaker 10 lower itself, which leaves 11 under it above the margin.
        speaker.setTranslationY(speaker.getTranslationY() + 10);
        tick();
        refreshAfterLayout();
        layout();
        assertEquals("all of them stop that much lower, clear of the edge", 13f + 11f, speaker.getTranslationY(), 0f);
        assertEquals(11f, tagged.getTranslationY(), 0f);
        assertEquals("and the bar stays clear of them", edge - FeedVideoControls.BAR_LIFT_DP + 11, on(bar())[1] + bar().getHeight());

        save(Settings.FEED_VIDEO_SEEK_BAR_LOWER, false);
        refreshAfterLayout();
        layout();
        assertEquals("off, Facebook's own offset is all that's left", 13f, speaker.getTranslationY(), 0f);
        assertEquals(0f, tagged.getTranslationY(), 0f);
        assertEquals(edge - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());

        save(Settings.FEED_VIDEO_SEEK_BAR_LOWER, true);
        refreshAfterLayout();
        assertEquals(11f, tagged.getTranslationY(), 0f);
        player.view.removeView(tagged);
        assertEquals("a button that leaves the screen goes back first, so a recycled view never keeps the move",
                0f, tagged.getTranslationY(), 0f);
        save(Settings.FEED_VIDEO_SEEK_BAR, false);
        assertEquals("without the bar nothing stays moved", 13f, speaker.getTranslationY(), 0f);
    }

    @Test public void edgePutsTheBarOnTheBottomEdgeAndLiftsFacebooksCornerButtonsClearOfIt() {
        View speaker = cornerButton(1040, 560, "Unmute sound");
        View tagged = cornerButton(8, 550, "Tagged people");
        View caption = cornerButton(8, 480, "Above the strip the bar leaves");
        speaker.setTranslationY(3);
        layout();
        barOn();
        int edge = on(player.view)[1] + 600;
        assertEquals(edge - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());

        save(Settings.FEED_VIDEO_SEEK_BAR_LOWER, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_EDGE, true);
        // The corners are looked for at most once a tick, and Lower's save just looked.
        tick();
        refreshAfterLayout();
        layout();
        assertEquals("the bar ends on the video's bottom edge, Lower or not", edge, on(bar())[1] + bar().getHeight());
        assertEquals(FeedVideoControls.BAR_DP, bar().getHeight());
        // The speaker ends at 595 with Facebook's 3, and the bar starts 20 above 600 with a 4 gap kept under the buttons.
        int lift = 595 - (600 - FeedVideoControls.BAR_DP - FeedVideoControls.MARGIN_DP);
        assertEquals("all of them go up by what the lowest needs, Facebook's own offset kept", 3f - lift, speaker.getTranslationY(), 0f);
        assertEquals((float) -lift, tagged.getTranslationY(), 0f);
        assertEquals(0f, caption.getTranslationY(), 0f);
        assertTrue("the speaker ends a gap above the bar",
                on(speaker)[1] + speaker.getHeight() <= on(bar())[1] - FeedVideoControls.MARGIN_DP);

        save(Settings.FEED_VIDEO_SEEK_BAR_EDGE, false);
        tick();
        refreshAfterLayout();
        layout();
        // Lower is still on: the speaker leaves 5 under it, 1 past the margin.
        assertEquals("off, Lower takes over again", 4f, speaker.getTranslationY(), 0f);
        assertEquals(1f, tagged.getTranslationY(), 0f);
        assertEquals(edge - FeedVideoControls.BAR_LIFT_DP + 1, on(bar())[1] + bar().getHeight());

        save(Settings.FEED_VIDEO_SEEK_BAR_EDGE, true);
        refreshAfterLayout();
        save(Settings.FEED_VIDEO_SEEK_BAR, false);
        assertEquals("without the bar nothing stays moved", 3f, speaker.getTranslationY(), 0f);
        assertEquals(0f, tagged.getTranslationY(), 0f);
    }

    @Test public void fadeDimsTheBarAndTheSpeakerWhileItPlaysAndATouchOrAPauseBringsThemBack() {
        View speaker = cornerButton(1040, 540, "Unmute sound");
        View tagged = cornerButton(8, 540, "Tagged people");
        layout();
        player.playing = true;
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_FADE, true);
        SeekBar bar = bar();
        long fade = FeedVideoControls.FADE_AFTER_MS + FeedVideoControls.FADE_ANIMATION_MS + 250;
        play(1000);
        assertEquals("it stays bright a few seconds after it starts", 1f, bar.getAlpha(), 0f);
        assertEquals(1f, speaker.getAlpha(), 0f);
        play(fade);
        assertEquals(FeedVideoControls.FADED_ALPHA, bar.getAlpha(), 0.01f);
        assertEquals("the speaker fades with it", FeedVideoControls.FADED_ALPHA, speaker.getAlpha(), 0.01f);
        assertEquals("the tagged people across from it don't", 1f, tagged.getAlpha(), 0f);
        assertEquals("fading moves nothing", 0f, speaker.getTranslationY(), 0f);

        touch(bar, MotionEvent.ACTION_DOWN, 270);
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals("a touch brings them back", 1f, bar.getAlpha(), 0.01f);
        assertEquals(1f, speaker.getAlpha(), 0.01f);
        play(fade);
        assertEquals("and they stay while it's held", 1f, bar.getAlpha(), 0.01f);
        touch(bar, MotionEvent.ACTION_UP, 270);
        play(fade);
        assertEquals("let go, they fade again", FeedVideoControls.FADED_ALPHA, bar.getAlpha(), 0.01f);

        speaker.setContentDescription("Mute sound");
        play(FeedVideoControls.FADE_ANIMATION_MS + 500);
        assertEquals("a tap on the speaker brings them back", 1f, speaker.getAlpha(), 0.01f);
        assertEquals(1f, bar.getAlpha(), 0.01f);
        play(fade);
        assertEquals(FeedVideoControls.FADED_ALPHA, speaker.getAlpha(), 0.01f);

        player.playing = false;
        FeedVideoControls.changed(player);
        drain();
        play(fade);
        assertEquals("a paused video keeps them bright", 1f, bar.getAlpha(), 0.01f);
        assertEquals(1f, speaker.getAlpha(), 0.01f);

        player.playing = true;
        FeedVideoControls.changed(player);
        drain();
        play(fade);
        assertEquals(FeedVideoControls.FADED_ALPHA, bar.getAlpha(), 0.01f);
        save(Settings.FEED_VIDEO_SEEK_BAR_FADE, false);
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals("off, they come back for good", 1f, bar.getAlpha(), 0.01f);
        assertEquals(1f, speaker.getAlpha(), 0.01f);
    }

    @Test public void fadeLeavesAButtonFacebookHidItselfHidden() {
        View speaker = cornerButton(1040, 540, "Unmute sound");
        layout();
        player.playing = true;
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_FADE, true);
        play(FeedVideoControls.FADE_AFTER_MS + FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals(FeedVideoControls.FADED_ALPHA, speaker.getAlpha(), 0.01f);
        speaker.setAlpha(0f);
        player.playing = false;
        FeedVideoControls.changed(player);
        drain();
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals(1f, bar().getAlpha(), 0.01f);
        assertEquals(0f, speaker.getAlpha(), 0f);
    }

    @Test public void aDragMovesOnlyTheBarUntilItsLetGoThenSeeksOnceAndLeavesPlaybackAlone() {
        barOn();
        Settings.RESUME_LONG_VIDEOS.save(true);
        SeekBar bar = bar();
        Bitmap frame = Bitmap.createBitmap(1080, 100, Bitmap.Config.ARGB_8888);
        bar.draw(new Canvas(frame));
        touch(bar, MotionEvent.ACTION_DOWN, 270);
        touch(bar, MotionEvent.ACTION_MOVE, 540);
        assertTrue("the video waits for the let go", seeks.isEmpty());
        assertEquals(30000, bar.getProgress());
        player.position = 16000;
        tick();
        assertEquals("the player's position leaves a drag alone", 30000, bar.getProgress());
        refreshAfterLayout();
        layout();
        assertEquals("a drag has room for its time", FeedVideoControls.BAR_DP + FeedVideoControls.TIME_DP, bar.getHeight());
        assertEquals("and the line stays where it was",
                on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP, on(bar)[1] + bar.getHeight());
        bar.draw(new Canvas(frame));
        touch(bar, MotionEvent.ACTION_UP, 810);
        assertEquals(java.util.Arrays.asList(45000), seeks);
        assertTrue("Resume long videos leaves a video you placed alone", ResumePlaybackForTests.placedBeforeStart(player));
        assertTrue("a paused video stays paused", commands.isEmpty());
        assertFalse(player.playing);
        refreshAfterLayout();
        layout();
        assertEquals(FeedVideoControls.BAR_DP, bar.getHeight());
    }

    @Test public void theButtonsAndBarStayOnTheVideoWhenTheContentFrameHasPadding() {
        castOn();
        barOn();
        assertEquals("below the channel picture", FeedVideoControls.TOP_DP, on(button())[1] - on(player.view)[1]);
        assertEquals(FeedVideoControls.TOP_DP, on(cast())[1] - on(player.view)[1]);
        ViewGroup content = activity.findViewById(android.R.id.content);
        content.setPadding(20, 128, 0, 0);
        refreshAfterLayout();
        layout();
        assertEquals("the status bar's padding changes nothing", FeedVideoControls.TOP_DP, on(button())[1] - on(player.view)[1]);
        assertEquals(FeedVideoControls.TOP_DP, on(cast())[1] - on(player.view)[1]);
        assertEquals(on(player.view)[0], on(bar())[0]);
        assertEquals(on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());
    }

    @Test public void aTapOnTheBarSeeksThereOnce() {
        barOn();
        touch(bar(), MotionEvent.ACTION_DOWN, 540);
        touch(bar(), MotionEvent.ACTION_UP, 540);
        assertEquals(java.util.Arrays.asList(30000), seeks);
    }

    /** One event of a touch on [view] that started at [downTime], at ([x], [y]) in the view. */
    private static void stroke(View view, long downTime, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    /** The feed's list takes every touch that reaches it, as a scrolling list does, and notes where each one landed. */
    private List<String> listTouches() {
        List<String> got = new ArrayList<>();
        list.setOnTouchListener((view, event) -> {
            got.add(event.getActionMasked() + "@" + Math.round(event.getX()) + "," + Math.round(event.getY()));
            return true;
        });
        return got;
    }

    @Test public void scrollPastTheSeekBarHandsASwipeUpOrDownToTheFeedFromItsFirstTouch() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS, true);
        List<String> got = listTouches();
        SeekBar bar = bar();
        int height = bar.getHeight();
        float y = height / 2f;
        // Where the bar's middle sits in the list, which is where the feed should feel the finger.
        int listY = Math.round(on(bar)[1] + y - on(list)[1]);
        int listX = on(bar)[0] + 270 - on(list)[0];
        long down = SystemClock.uptimeMillis();
        stroke(bar, down, MotionEvent.ACTION_DOWN, 270, y);
        assertTrue("the feed got the touch before it went anywhere", got.isEmpty());
        stroke(bar, down, MotionEvent.ACTION_MOVE, 272, y - 200);
        stroke(bar, down, MotionEvent.ACTION_MOVE, 275, y - 400);
        stroke(bar, down, MotionEvent.ACTION_UP, 275, y - 400);
        assertEquals("the swipe goes to the feed, from where it landed",
                java.util.Arrays.asList(MotionEvent.ACTION_DOWN + "@" + listX + "," + listY,
                        MotionEvent.ACTION_MOVE + "@" + (listX + 2) + "," + (listY - 200),
                        MotionEvent.ACTION_MOVE + "@" + (listX + 5) + "," + (listY - 400),
                        MotionEvent.ACTION_UP + "@" + (listX + 5) + "," + (listY - 400)),
                got);
        assertTrue("the video didn't move", seeks.isEmpty());
        refreshAfterLayout();
        layout();
        assertEquals("the bar didn't rise", height, bar.getHeight());
        assertEquals(15000, bar.getProgress());
    }

    @Test public void scrollPastTheSeekBarStillDragsSidewaysAndTaps() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS, true);
        List<String> got = listTouches();
        SeekBar bar = bar();
        int height = bar.getHeight();
        float y = height / 2f;
        long down = SystemClock.uptimeMillis();
        stroke(bar, down, MotionEvent.ACTION_DOWN, 270, y);
        stroke(bar, down, MotionEvent.ACTION_MOVE, 540, y + 3);
        refreshAfterLayout();
        layout();
        assertEquals("a sideways drag rises", FeedVideoControls.BAR_DP + FeedVideoControls.TIME_DP, bar.getHeight());
        assertEquals(30000, bar.getProgress());
        stroke(bar, down, MotionEvent.ACTION_UP, 810, y + 3);
        assertEquals("and seeks once, where it's let go", java.util.Arrays.asList(45000), seeks);

        down = SystemClock.uptimeMillis();
        stroke(bar(), down, MotionEvent.ACTION_DOWN, 540, y);
        stroke(bar(), down, MotionEvent.ACTION_UP, 540, y);
        assertEquals("a tap jumps there", java.util.Arrays.asList(45000, 30000), seeks);
        assertTrue("the feed felt none of it", got.isEmpty());
    }

    @Test public void offTheSeekBarTakesASwipeUpOrDownThatStartsOnIt() {
        barOn();
        List<String> got = listTouches();
        SeekBar bar = bar();
        float y = bar.getHeight() / 2f;
        long down = SystemClock.uptimeMillis();
        stroke(bar, down, MotionEvent.ACTION_DOWN, 270, y);
        stroke(bar, down, MotionEvent.ACTION_MOVE, 270, y - 200);
        stroke(bar, down, MotionEvent.ACTION_UP, 270, y - 400);
        assertTrue("Facebook's feed got a touch the bar took", got.isEmpty());
        assertEquals("the bar seeks where the finger was let go", java.util.Arrays.asList(15000), seeks);
    }

    @Test public void scrollPastTheSeekBarKeepsTheSwipeGoingWhenTheBarIsTakenOff() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_SIDEWAYS, true);
        List<String> got = listTouches();
        SeekBar bar = bar();
        float y = bar.getHeight() / 2f;
        long down = SystemClock.uptimeMillis();
        stroke(bar, down, MotionEvent.ACTION_DOWN, 270, y);
        stroke(bar, down, MotionEvent.ACTION_MOVE, 270, y - 200);
        ViewParent parent = bar.getParent();
        save(Settings.FEED_VIDEO_SEEK_BAR, false);
        assertNull("the seek bar is off", bar());
        assertEquals("but the one under the finger waits out of sight", parent, bar.getParent());
        assertEquals(View.GONE, bar.getVisibility());
        stroke(bar, down, MotionEvent.ACTION_MOVE, 270, y - 400);
        stroke(bar, down, MotionEvent.ACTION_UP, 270, y - 400);
        assertEquals("the feed got the whole swipe", 4, got.size());
        drain();
        assertNull("and the bar goes once it ends", bar.getParent());
    }

    @Test public void theBarWaitsForASeekToLandInsteadOfSpringingBack() {
        barOn();
        SeekBar bar = bar();
        touch(bar, MotionEvent.ACTION_DOWN, 270);
        touch(bar, MotionEvent.ACTION_UP, 810);
        assertEquals(java.util.Arrays.asList(45000), seeks);
        player.position = 16000;
        tick();
        assertEquals("the player still reads the old spot", 45000, bar.getProgress());
        player.position = 45300;
        tick();
        assertEquals(45300, bar.getProgress());
        player.position = 5000;
        tick();
        assertEquals("once landed it follows the player again", 5000, bar.getProgress());
    }

    @Test public void aSeekThatNeverLandsLetsTheBarGoBackToThePlayer() {
        barOn();
        SeekBar bar = bar();
        touch(bar, MotionEvent.ACTION_DOWN, 270);
        touch(bar, MotionEvent.ACTION_UP, 810);
        player.position = 16000;
        tick();
        assertEquals(45000, bar.getProgress());
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FeedVideoControls.LANDING_MS));
        assertEquals(16000, bar.getProgress());
    }

    @Test public void aCancelledDragDoesntSeekAndTheBarGoesBackToThePlayer() {
        barOn();
        SeekBar bar = bar();
        touch(bar, MotionEvent.ACTION_DOWN, 540);
        touch(bar, MotionEvent.ACTION_CANCEL, 540);
        assertTrue(seeks.isEmpty());
        tick();
        assertEquals(15000, bar.getProgress());
    }

    @Test public void aScreenReadersScrollSeeksOnce() {
        barOn();
        assertTrue(bar().performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
        assertEquals(java.util.Arrays.asList(18000), seeks);
    }

    @Test public void seekBarStandsAloneAndNeedsItsSwitchTheBuildAndNoPause() {
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        barOn();
        assertNull(button());
        assertNotNull(bar());
        Settings.FEED_VIDEO_SEEK_BAR.save(false);
        drain();
        assertNull(bar());
        int reads = player.positionReads;
        tick();
        assertEquals("the tick stops with it", reads, player.positionReads);
        barOn();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(bar());
        PauseForTests.resume();
        SettingsContextRule.beforeThePauseIsDecided(() -> {
            FeedVideoControls.settingsChanged();
            drain();
            assertNull(bar());
        });
        barOn();
        assertNotNull(bar());
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(bar());
        assertTrue(seeks.isEmpty());
    }

    @Test public void aLetGoAfterTheVideoChangedNeverSeeksTheNewOne() {
        barOn();
        SeekBar old = bar();
        touch(old, MotionEvent.ACTION_DOWN, 540);
        player.params = new Media();
        touch(old, MotionEvent.ACTION_UP, 540);
        assertTrue(seeks.isEmpty());
        assertNull(bar());
        FeedVideoControls.changed(player);
        drain();
        layout();
        SeekBar next = bar();
        assertNotNull(next);
        assertFalse(next == old);
        touch(next, MotionEvent.ACTION_DOWN, 540);
        FeedVideoControls.rebound(player);
        touch(next, MotionEvent.ACTION_UP, 540);
        assertTrue(seeks.isEmpty());
        drain();
        layout();
        touch(bar(), MotionEvent.ACTION_DOWN, 540);
        touch(bar(), MotionEvent.ACTION_UP, 540);
        assertEquals(java.util.Arrays.asList(30000), seeks);
    }

    @Test public void aVideoWithNoLengthYetHidesTheBarUntilItKnows() {
        barOn();
        SeekBar bar = bar();
        int[] at = on(bar);
        player.length = 0;
        tick();
        assertEquals(View.GONE, bar.getVisibility());
        assertFalse(FeedVideoControls.barAt(activity.getWindow().getDecorView(), at[0] + 540, at[1] + 12));
        player.length = 60000;
        tick();
        assertEquals(View.VISIBLE, bar.getVisibility());
        assertEquals(60000, bar.getMax());
    }

    @Test public void aPlayerThatFailsTakesTheBarOff() {
        barOn();
        fail = true;
        tick();
        assertNull(bar());
        assertTrue(seeks.isEmpty());
    }

    @Test public void liveVideosAdsAndOtherOriginsGetNoBar() {
        barOn();
        player.params.ordinary = false;
        FeedVideoControls.changed(player);
        drain();
        assertNull(bar());
        player.params.ordinary = true;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(bar());
        player.origin = "fb_shorts_tab::fb_shorts_viewer";
        FeedVideoControls.changed(player);
        drain();
        assertNull(bar());
    }

    private void originIs(String origin) {
        player.origin = origin;
        FeedVideoControls.changed(player);
        drain();
    }

    /** #505: a video opened from a feed keeps the feed in its origin, and the viewer has its own bar. */
    @Test public void aVideoInFacebooksViewerGetsNoSecondBarWhicheverFeedOpenedIt() {
        barOn();
        for (String viewer : new String[] {"newsfeed::fb_shorts_viewer", "group::fb_shorts_viewer",
                "profile::fb_shorts_profile_viewer"}) {
            originIs(viewer);
            assertNull(viewer, bar());
        }
        for (String feed : new String[] {"newsfeed::feed_story", "newsfeed::fb_shorts_native_in_feed_unit",
                "group::fb_shorts_reshare_feed_unit", "newsfeed"}) {
            originIs(feed);
            assertNotNull(feed, bar());
        }
    }

    /** #505: the viewer pages one video at a time, so its row starts at the list's top and nearly fills it. */
    @Test public void aRowNearlyFillingTheListFromItsTopIsTheViewerNotAPost() {
        barOn();
        assertNotNull(bar());
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) row.getLayoutParams();
        params.height = 2000;
        row.setLayoutParams(params);
        layout();
        FeedVideoControls.changed(player);
        drain();
        assertNull("a video paging in the viewer kept the feed's bar", bar());

        params.topMargin = 200;
        row.setLayoutParams(params);
        layout();
        FeedVideoControls.changed(player);
        drain();
        assertNotNull("a tall post scrolled partway lost its bar", bar());
    }

    @Test public void aVideoCutOffAtTheBottomKeepsItsButtonsAndGetsTheBarWhenItsEdgeShows() {
        barOn();
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) row.getLayoutParams();
        params.topMargin = 1500;
        row.setLayoutParams(params);
        refreshAfterLayout();
        assertNull(bar());
        assertNotNull("the buttons need only the top", button());
        params.topMargin = 0;
        row.setLayoutParams(params);
        refreshAfterLayout();
        assertNotNull(bar());
    }

    private static WindowInsets gestureStrip(int height) {
        return new WindowInsets.Builder().setInsets(WindowInsets.Type.mandatorySystemGestures(), Insets.of(0, 0, 0, height)).build();
    }

    @Test public void aBarInTheScreensGestureStripStepsAsideUntilItsEdgeIsClear() {
        barOn();
        int below = bar().getRootView().getHeight() - (on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP);
        FeedVideoControls.insetsForTests = gestureStrip(below);
        refreshAfterLayout();
        assertNotNull("ending right where the strip starts is fine", bar());
        FeedVideoControls.insetsForTests = gestureStrip(below + 1);
        refreshAfterLayout();
        assertNull("a pixel into it can't be dragged", bar());
        assertNotNull("the buttons need only the top", button());
        FeedVideoControls.insetsForTests = gestureStrip(below);
        refreshAfterLayout();
        assertNotNull(bar());
    }

    @Test public void theWholeBarKeepsADragFromTheSystemsSideSwipes() {
        barOn();
        SeekBar bar = bar();
        assertEquals(java.util.Collections.singletonList(new Rect(0, 0, 1080, FeedVideoControls.BAR_DP)), bar.getSystemGestureExclusionRects());
        touch(bar, MotionEvent.ACTION_DOWN, 270);
        touch(bar, MotionEvent.ACTION_MOVE, 540);
        refreshAfterLayout();
        layout();
        assertEquals("a drag's taller bar stays covered",
                java.util.Collections.singletonList(new Rect(0, 0, 1080, FeedVideoControls.BAR_DP + FeedVideoControls.TIME_DP)),
                bar.getSystemGestureExclusionRects());
    }

    @Test public void aSurfaceTallerThanItsContainerEndsAtTheContainersEdge() {
        player.view.removeAllViews();
        place(player.view, new TextureView(activity), 0, 0, 1080, 1067);
        layout();
        barOn();
        assertNotNull(bar());
        assertEquals(on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());
    }

    @Test public void anUprightVideoCroppedToAShorterSlotKeepsItsButtonsInsideTheSlot() {
        // A row that doesn't clip its children counts the cropped part of the surface as showing.
        row.setClipChildren(false);
        player.view.removeAllViews();
        place(player.view, new TextureView(activity), 0, -233, 1080, 1066);
        castOn();
        barOn();
        refreshAfterLayout();
        layout();
        assertEquals("below the slot's top, not the surface's", FeedVideoControls.TOP_DP, on(button())[1] - on(player.view)[1]);
        assertEquals(FeedVideoControls.TOP_DP, on(cast())[1] - on(player.view)[1]);
        assertEquals(on(player.view)[1] + 600 - FeedVideoControls.BAR_LIFT_DP, on(bar())[1] + bar().getHeight());
    }

    @Test public void somethingOverTheBottomEdgeTakesTheBarOffUntilItMoves() {
        barOn();
        View tabs = paint(root, on(bar())[1] - on(root)[1], 120);
        refreshAfterLayout();
        assertNull(bar());
        assertNotNull(button());
        tabs.setVisibility(View.GONE);
        refreshAfterLayout();
        assertNotNull(bar());
    }

    @Test public void aSheetDrawnOverTheVideoTakesTheButtonsOffUntilItGoes() {
        refreshAfterLayout();
        assertNotNull(button());
        // Share comes up over the feed in the same window, and the button showed on top of it (#795).
        View sheet = paint(root, 0, 2300);
        refreshAfterLayout();
        assertNull("the sheet covers the buttons' row", button());
        sheet.setVisibility(View.GONE);
        refreshAfterLayout();
        assertNotNull("closed", button());
    }

    @Test public void anOpenCommentSheetTakesTheBarOffUntilItCloses() {
        barOn();
        FrameLayout sheet = new FrameLayout(activity);
        app.morphe.extension.facebook.comments.OpenSheets.opened(sheet);
        refreshAfterLayout();
        assertNotNull("a sheet set up but not on screen yet", bar());
        // Away from the bar's edge, so only the sheet being open can take the bar off (#535).
        place(root, sheet, 0, 0, 1080, 100);
        layout();
        refreshAfterLayout();
        assertNull("the sheet shows", bar());
        assertNotNull("the buttons stay on the video", button());
        sheet.setVisibility(View.GONE);
        refreshAfterLayout();
        assertNotNull("closed", bar());
    }

    @Test public void onlyWhatShowsAcrossTheEdgeCountsNotAFrameAroundIt() {
        barOn();
        FrameLayout frame = new FrameLayout(activity);
        place(root, frame, 0, 0, 1080, 2300);
        place(root, new View(activity), 0, 0, 1080, 2300);
        paint(frame, 2000, 100);
        refreshAfterLayout();
        assertNotNull("an empty frame and a bare spacer", bar());
        paint(frame, 900, 200);
        refreshAfterLayout();
        assertNull("what the frame holds", bar());
    }

    @Test public void debugLoggingNamesWhatLiesOverTheEdgeOnce() {
        barOn();
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        paint(root, on(bar())[1] - on(root)[1], 120);
        for (int pass = 0; pass < 3; pass++) refreshAfterLayout();
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, "Feed video seek bar: none, something lies over its bottom edge android.view.View"));
    }

    @Test public void barAtAnswersForTheBarAndAHoldThereIsntAHoldOnTheVideo() {
        barOn();
        View decor = activity.getWindow().getDecorView();
        int[] at = new int[2];
        bar().getLocationOnScreen(at);
        assertTrue(FeedVideoControls.barAt(decor, at[0] + 540, at[1] + 12));
        assertFalse(FeedVideoControls.barAt(decor, at[0] + 540, at[1] - 1));
        assertFalse("another window", FeedVideoControls.barAt(root, at[0] + 540, at[1] + 12));
        FeedVideoHold.reset();
        try {
            FeedVideoHold.inBuildForTests = true;
            FeedVideoHold.access = new FeedVideoHold.Players() {
                @Override public ViewGroup view(Object of) { return player.view; }
                @Override public Object origin(Object of) { return null; }
                @Override public float speed(Object of) { return 1f; }
                @Override public void speed(Object of, float speed) { }
            };
            FeedVideoHold.attached(player.view, player);
            assertNull(FeedVideoHold.videoAt(decor, at[0] + 540, at[1] + 12));
            assertTrue("just above the bar it's the video", FeedVideoHold.videoAt(decor, at[0] + 540, at[1] - 1) == player);
        } finally {
            FeedVideoHold.reset();
        }
    }

    @Test public void castButtonSitsAcrossFromPlayAndHandsOverTheVideoOnScreen() {
        assertNull("the cast button starts off", cast());
        castOn();
        assertNotNull(cast());
        assertEquals("Cast this video", cast().getContentDescription());
        assertTrue(cast().getParent() == button().getParent());
        // 1080 px wide surface at mdpi: a 40 px button 4 px in from each side, same row (#301).
        assertEquals(4, at(button()).leftMargin);
        assertEquals(1080 - 4 - 40, at(cast()).leftMargin);
        assertEquals(40, at(cast()).width);
        assertEquals(40, at(button()).height);
        assertEquals(at(button()).topMargin, at(cast()).topMargin);
        cast().performClick();
        assertEquals(java.util.Arrays.asList("video"), casts);
        assertTrue("a cast tap never plays or pauses", commands.isEmpty());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
        assertEquals(1, casts.size());
    }

    @Test public void castButtonStandsAloneWhenPlayPauseIsOff() {
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        castOn();
        assertNull(button());
        assertNotNull(cast());
        cast().performClick();
        assertEquals(java.util.Arrays.asList("video"), casts);
    }

    @Test public void castButtonNeedsItsSwitchTheVideoPatchAndNoPause() {
        castOn();
        View old = cast();
        Settings.FEED_VIDEO_CAST_BUTTON.save(false);
        old.performClick();
        drain();
        assertNull(cast());
        assertNotNull("play/pause stays", button());
        castOn();
        FeedVideoControls.videoPatchInBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull("no player record to hand over without the video patch", cast());
        castOn();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(cast());
        PauseForTests.resume();
        castOn();
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(cast());
        assertTrue(casts.isEmpty());
    }

    @Test public void oldCastClickNeverSendsAnotherVideo() {
        castOn();
        View old = cast();
        player.params.id = "another video";
        old.performClick();
        assertTrue(casts.isEmpty());
        assertNull(cast());
        FeedVideoControls.changed(player);
        drain();
        View next = cast();
        assertNotNull(next);
        player.params = new Media();
        FeedVideoControls.rebound(player);
        next.performClick();
        assertTrue(casts.isEmpty());
        drain();
        cast().performClick();
        assertEquals(java.util.Arrays.asList("video"), casts);
    }

    /** Facebook's full screen video player, which the controls know by the end of its activity's name (#182). */
    public static final class FullscreenVideoPlayerActivity extends Activity { }

    /** Moves the video into the full screen player: a screen of its own, the video across its middle, no feed list. */
    private void openFullPlayer() {
        ActivityController<FullscreenVideoPlayerActivity> full =
                Robolectric.buildActivity(FullscreenVideoPlayerActivity.class).setup();
        Activity screen = full.get();
        FrameLayout top = new FrameLayout(screen);
        FrameLayout box = new FrameLayout(screen);
        place(top, box, 0, 0, 1080, 2300);
        place(box, new SurfaceView(screen), 0, 850, 1080, 600);
        screen.setContentView(top);
        screen.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        full.windowFocusChanged(true);
        player.view = box;
        attach(player);
    }

    @Test public void theFullPlayerGetsTheCastAndSpeedButtonsInItsTopRightCorner() {
        castOn();
        openOn();
        skipOn();
        speedOn();
        barOn();
        openFullPlayer();
        assertNotNull("a video in the full screen player gets the cast button", cast());
        assertTrue("on the full player's own screen", cast().getRootView() == player.view.getRootView());
        assertNull("Facebook's player has its own play button", button());
        assertNull(open());
        assertNull(back());
        assertNull(ahead());
        assertNull("and its own seek bar", bar());
        // 1080 px wide at mdpi: a 40 px button 4 px in from the right, 56 px below the player's top.
        assertEquals(1080 - 4 - 40, at(cast()).leftMargin);
        assertEquals(56, at(cast()).topMargin);
        cast().performClick();
        assertEquals(java.util.Arrays.asList("video"), casts);
        // The speed button sits next to cast, one button in (#749).
        assertNotNull("a video in the full screen player gets the speed button", speed());
        assertTrue(speed().getRootView() == player.view.getRootView());
        assertEquals(1080 - 4 - 40 - 44, at(speed()).leftMargin);
        assertEquals(56, at(speed()).topMargin);
        speed().performClick();
        assertEquals(java.util.Arrays.asList(1.25f), speeds);
        assertEquals("1.25x", speed().speed);
    }

    @Test public void theFullPlayersSpeedButtonTakesTheCornerWithoutCastAndSkipsLiveVideos() {
        openFullPlayer();
        assertNull("off until its switch is on", speed());
        speedOn();
        assertNotNull(speed());
        assertNull(cast());
        assertEquals("alone, it takes cast's corner", 1080 - 4 - 40, at(speed()).leftMargin);
        assertEquals(56, at(speed()).topMargin);
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull("a live video plays at its own pace", speed());
        player.params.live = false;
        FeedVideoControls.speedInBuildForTests = false;
        FeedVideoControls.changed(player);
        drain();
        assertNull("its patch is what sets the speed", speed());
    }

    @Test public void theFullPlayersCastButtonNeedsItsSwitchAndAVideoThatIsntLive() {
        openFullPlayer();
        assertNull("off until its switch is on", cast());
        castOn();
        assertNotNull(cast());
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull("a live video has no file to hand over", cast());
    }

    /** A feed video tapped open, as on 589 (#749): a screen of its own, one page as tall as it, a wide video letterboxed across its middle. */
    private Activity openViewer(String origin) {
        ActivityController<Activity> viewer = Robolectric.buildActivity(Activity.class).setup();
        Activity screen = viewer.get();
        FrameLayout top = new FrameLayout(screen);
        FrameLayout pager = new FrameLayout(screen);
        place(top, pager, 0, 0, 1080, 2300);
        FrameLayout page = new FrameLayout(screen);
        place(pager, page, 0, 0, 1080, 2300);
        place(page, new SurfaceView(screen), 0, 846, 1080, 608);
        screen.setContentView(top);
        screen.getWindow().getDecorView().requestLayout();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100));
        viewer.windowFocusChanged(true);
        player.origin = origin;
        player.view = page;
        attach(player);
        return screen;
    }

    /**
     * #749: a feed video tapped on 589 opens in Facebook's upright viewer, not the full screen player,
     * and the speed button never showed there. It goes in the viewer's top right, below Facebook's top
     * row, as in the full screen player, and the viewer keeps its own play, skip and seek controls.
     */
    @Test public void aFeedVideoOpenedInFacebooksViewerGetsTheSpeedButtonAtItsTopRight() {
        castOn();
        openOn();
        skipOn();
        speedOn();
        barOn();
        openViewer("newsfeed::fb_shorts_viewer");
        assertNotNull("the viewer a tapped feed video opens in has no speed button", speed());
        assertTrue("on the viewer's own screen", speed().getRootView() == player.view.getRootView());
        assertEquals(1080 - 4 - 40, at(speed()).leftMargin);
        assertEquals(56, at(speed()).topMargin);
        assertNull("the viewer has its own play button", button());
        assertNull(open());
        assertNull(back());
        assertNull(ahead());
        assertNull("and its own bar", bar());
        assertNull("and keeps its corner as it was", cast());
        speed().performClick();
        assertEquals(java.util.Arrays.asList(1.25f), speeds);
        assertEquals("1.25x", speed().speed);
        // A Page's or a group's videos open there too.
        for (String origin : new String[] {"user_timeline::fb_shorts_viewer", "group::fb_shorts_viewer"}) {
            originIs(origin);
            assertNotNull(origin, speed());
        }
        originIs("fb_shorts_tab::fb_shorts_viewer");
        assertNull("the Reels tab isn't a feed video", speed());
        originIs("fb_stories_video_view::fb_stories_viewer");
        assertNull("nor is a story", speed());
    }

    /** #749: in an edge to edge viewer the button stays clear of the status bar as well as Facebook's top row. */
    @Test public void theViewersSpeedButtonSitsBelowTheStatusBarAndSkipsLiveVideosAndSwipes() {
        speedOn();
        Activity viewer = openViewer("newsfeed::fb_shorts_viewer");
        // The test screen's content starts below its title bar: a status bar ending 30 px into it.
        int statusBar = on(viewer.findViewById(android.R.id.content))[1] + 30;
        FeedVideoControls.insetsForTests = new WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, statusBar, 0, 0)).build();
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(speed());
        assertEquals(30 + 56, at(speed()).topMargin);
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull("a live video plays at its own pace", speed());
        player.params.live = false;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(speed());
        // Half way through a swipe to the next video, neither page owns the corner.
        player.view.setTranslationY(-1150);
        FeedVideoControls.changed(player);
        drain();
        assertNull("a page half swiped away keeps no button", speed());
        player.view.setTranslationY(0);
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(speed());
        Settings.FEED_VIDEO_SPEED_BUTTON.save(false);
        drain();
        assertNull("its switch takes it off", speed());
    }

    @Test public void fullPlayerButtonSitsNextToPlayStopsTheFeedCopyAndOpensTheVideo() {
        assertNull("it starts off", open());
        openOn();
        assertNotNull(open());
        assertEquals("Open in the full player", open().getContentDescription());
        assertTrue(open().getParent() == button().getParent());
        // 40 px buttons 4 px apart at mdpi, play first (#239).
        assertEquals(4, at(button()).leftMargin);
        assertEquals(4 + 40 + 4, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(open()).topMargin);
        player.playing = true;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("Pause feed video", button().getContentDescription());
        open().performClick();
        assertEquals("the feed's copy stops first", java.util.Arrays.asList(false), commands);
        assertEquals("its play button shows the stop at once", "Play feed video", button().getContentDescription());
        assertEquals(java.util.Arrays.asList("video"), opens);
        open().performClick();
        assertEquals("a stopped video isn't told again", 1, commands.size());
        assertEquals(2, opens.size());
    }

    @Test public void fullPlayerButtonStandsAloneAndNeedsItsSwitchTheBuildAndNoPause() {
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        openOn();
        assertNull(button());
        assertNotNull(open());
        assertEquals("alone it takes play's spot", 4, at(open()).leftMargin);
        View old = open();
        Settings.FEED_VIDEO_FULL_PLAYER_BUTTON.save(false);
        old.performClick();
        drain();
        assertNull(open());
        openOn();
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(open());
        PauseForTests.resume();
        openOn();
        assertNotNull(open());
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(open());
        assertTrue(opens.isEmpty());
        assertTrue(commands.isEmpty());
    }

    @Test public void oldFullPlayerClickNeverOpensAnotherVideo() {
        openOn();
        View old = open();
        player.params.id = "another video";
        old.performClick();
        assertTrue(opens.isEmpty());
        FeedVideoControls.changed(player);
        drain();
        open().performClick();
        assertEquals(java.util.Arrays.asList("another video"), opens);
    }

    @Test public void aLiveVideoGetsPlayPauseAndTheFullPlayerButtonButNoCastOrSeekBar() {
        castOn();
        openOn();
        barOn();
        assertNotNull("an ordinary video gets the cast button", cast());
        assertNotNull("and the bar", bar());
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(button());
        assertNotNull(open());
        assertNull("a live video has no file to hand over", cast());
        assertNull("or an end to seek to", bar());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
        open().performClick();
        assertEquals(java.util.Arrays.asList("video"), opens);
        player.params.live = false;
        FeedVideoControls.changed(player);
        drain();
        layout();
        assertNotNull(cast());
        assertNotNull(bar());
    }

    @Test public void aLiveVideoNeedsRoomOnlyForTheButtonsItGets() {
        player.view.removeAllViews();
        // Room for two 40 px buttons and their three 4 px gaps, not three and four.
        place(player.view, new SurfaceView(activity), 0, 0, 100, 600);
        layout();
        castOn();
        openOn();
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertNull(open());
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(button());
        assertNotNull(open());
        assertNull(cast());
    }

    @Test public void fullPlayerByTheSpeakerTakesItsCornerAndTheButtonsThereMoveOverForIt() {
        View speaker = cornerButton(1040, 540, "Unmute sound");
        View tagged = cornerButton(8, 540, "Tagged people");
        speaker.setTranslationX(2);
        layout();
        openOn();
        assertEquals("off, it's in the row at the top", 4 + 40 + 4, at(open()).leftMargin);
        assertEquals("and nothing of Facebook's moves", 2f, speaker.getTranslationX(), 0f);

        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        refreshAfterLayout();
        layout();
        int[] video = on(player.view);
        assertEquals("the speaker moves in by a button, keeping the offset Facebook gave it",
                2f - FeedVideoControls.SIZE_DP, speaker.getTranslationX(), 0f);
        assertEquals("only across", 0f, speaker.getTranslationY(), 0f);
        assertEquals("the tagged people across from it stay", 0f, tagged.getTranslationX(), 0f);
        assertEquals("the button's outer edge is where the speaker's was", video[0] + 1040 + 2 + 32,
                on(open())[0] + open().getWidth());
        assertEquals("right beside the speaker", on(speaker)[0] + 32, on(open())[0]);
        assertEquals("and level with it", on(speaker)[1] + 16, on(open())[1] + open().getHeight() / 2);
        assertEquals("play stays up top", 4, at(button()).leftMargin);
        open().performClick();
        assertEquals(java.util.Arrays.asList("video"), opens);

        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, false);
        tick();
        refreshAfterLayout();
        assertEquals("off, the speaker goes back", 2f, speaker.getTranslationX(), 0f);
        assertEquals("and the button to the row at the top", 4 + 40 + 4, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(open()).topMargin);

        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        tick();
        refreshAfterLayout();
        assertEquals(2f - FeedVideoControls.SIZE_DP, speaker.getTranslationX(), 0f);
        save(Settings.FEED_VIDEO_FULL_PLAYER_BUTTON, false);
        assertNull(open());
        assertEquals("without the button nothing stays moved", 2f, speaker.getTranslationX(), 0f);
    }

    @Test public void fullPlayerByTheSpeakerStaysUpTopWithoutASpeakerOrOnALiveVideo() {
        openOn();
        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        refreshAfterLayout();
        assertEquals("no speaker, it stays with the other buttons", 4 + 40 + 4, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(open()).topMargin);

        View speaker = cornerButton(1040, 540, "Unmute sound");
        tick();
        refreshAfterLayout();
        layout();
        assertEquals("one showing up takes it down there", (float) -FeedVideoControls.SIZE_DP, speaker.getTranslationX(), 0f);
        assertEquals(on(speaker)[0] + 32, on(open())[0]);

        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("a live video leaves the speaker alone", 0f, speaker.getTranslationX(), 0f);
        assertEquals("and keeps the button up top", 4 + 40 + 4, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(open()).topMargin);
    }

    @Test public void fullPlayerByTheSpeakerTakesTheLeftCornerRightToLeft() {
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        View speaker = cornerButton(8, 540, "Unmute sound");
        View tagged = cornerButton(1040, 540, "Tagged people");
        layout();
        openOn();
        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        refreshAfterLayout();
        layout();
        assertEquals("the speaker moves in toward the middle", (float) FeedVideoControls.SIZE_DP, speaker.getTranslationX(), 0f);
        assertEquals(0f, tagged.getTranslationX(), 0f);
        assertEquals("the button takes its spot by the left edge", on(player.view)[0] + 8, on(open())[0]);
        assertEquals(on(open())[0] + open().getWidth(), on(speaker)[0]);
    }

    @Test public void fullPlayerByTheSpeakerFollowsItDownWithLowerAndFadesWithIt() {
        View speaker = cornerButton(1040, 540, "Unmute sound");
        layout();
        player.playing = true;
        openOn();
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_LOWER, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_FADE, true);
        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        tick();
        refreshAfterLayout();
        layout();
        assertEquals((float) FeedVideoControls.LOWER_DP, speaker.getTranslationY(), 0f);
        assertEquals((float) -FeedVideoControls.SIZE_DP, speaker.getTranslationX(), 0f);
        assertEquals("level with the speaker where Lower put it", on(speaker)[1] + 16, on(open())[1] + open().getHeight() / 2);
        assertEquals(on(speaker)[0] + 32, on(open())[0]);

        play(FeedVideoControls.FADE_AFTER_MS + FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals(FeedVideoControls.FADED_ALPHA, speaker.getAlpha(), 0.01f);
        assertEquals("it fades with the speaker", FeedVideoControls.FADED_ALPHA, open().getAlpha(), 0.01f);
        assertEquals("the buttons up top don't", 1f, button().getAlpha(), 0f);
        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, false);
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals("back up top it's bright again", 1f, open().getAlpha(), 0.01f);
        assertEquals(4 + 40 + 4, at(open()).leftMargin);
    }

    @Test public void theFullPlayerOpensTheVideosWatchLinkInFacebooksLinkHandler() {
        FeedVideoControls.openFullPlayer(activity, "10153038129956772", false);
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertNotNull(opened);
        assertEquals(android.content.Intent.ACTION_VIEW, opened.getAction());
        assertEquals("https://www.facebook.com/watch/?v=10153038129956772", opened.getDataString());
        assertEquals(FeedVideoControls.URI_HANDLER, opened.getComponent().getClassName());
        assertEquals(activity.getPackageName(), opened.getComponent().getPackageName());
        FeedVideoControls.openFullPlayer(activity, "not a video", false);
        assertNull("anything but a video id opens nothing", shadowOf(activity).getNextStartedActivity());
    }

    @Test public void aWideVideoOpensInTheFullScreenPlayerNotTheReelsViewer() {
        FeedVideoControls.openFullPlayer(activity, "10153038129956772", true);
        android.content.Intent opened = shadowOf(activity).getNextStartedActivity();
        assertNotNull(opened);
        // Facebook's link map needs a loop value to match the link at all (without one it lands on
        // Home), and force_fs=1 keeps its video link interceptor from sending it to the reels viewer (#239).
        assertEquals("fb://fullscreen_video/10153038129956772?loop=false&force_fs=1", opened.getDataString());
        assertEquals("false", opened.getData().getQueryParameter("loop"));
        assertEquals("1", opened.getData().getQueryParameter("force_fs"));
        assertEquals(FeedVideoControls.URI_HANDLER, opened.getComponent().getClassName());
        FeedVideoControls.openFullPlayer(activity, "1&x=2", true);
        assertNull("a wide video needs a real id too", shadowOf(activity).getNextStartedActivity());
    }

    @Test public void theFullPlayerButtonTellsAWideVideoFromAnUprightOne() {
        openOn();
        open().performClick();
        assertEquals("the 1080 by 600 video is wide", java.util.Arrays.asList(true), wides);
        player.view.removeAllViews();
        place(player.view, new SurfaceView(activity), 0, 0, 600, 600);
        layout();
        FeedVideoControls.changed(player);
        drain();
        open().performClick();
        assertEquals("a square one isn't", java.util.Arrays.asList(true, false), wides);
        player.view.removeAllViews();
        // A tall reel the feed crops to its container still counts as upright.
        place(player.view, new TextureView(activity), 0, 0, 540, 960);
        layout();
        FeedVideoControls.changed(player);
        drain();
        open().performClick();
        assertEquals(java.util.Arrays.asList(true, false, false), wides);
        assertEquals(3, opens.size());
    }

    @Test public void skipButtonsSitBetweenPlayAndTheFullPlayerAndJumpTenSeconds() {
        assertNull("they start off", back());
        skipOn();
        openOn();
        barOn();
        assertEquals("Back 10 seconds", back().getContentDescription());
        assertEquals("Ahead 10 seconds", ahead().getContentDescription());
        assertTrue(back().getParent() == button().getParent());
        // Play, back, ahead, then the full player, 40 px buttons 4 px apart (#239).
        assertEquals(4, at(button()).leftMargin);
        assertEquals(4 + 44, at(back()).leftMargin);
        assertEquals(4 + 2 * 44, at(ahead()).leftMargin);
        assertEquals(4 + 3 * 44, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(ahead()).topMargin);
        ahead().performClick();
        assertEquals(java.util.Arrays.asList(25000), seeks);
        assertEquals("the bar moves with it", 25000, bar().getProgress());
        tick();
        assertEquals("and doesn't spring back while the player catches up", 25000, bar().getProgress());
        ahead().performClick();
        ahead().performClick();
        assertEquals("quick taps add up while the player still reads 0:15",
                java.util.Arrays.asList(25000, 35000, 45000), seeks);
        player.position = 45200;
        back().performClick();
        assertEquals("once it lands a tap counts from the player", 35200, (int) seeks.get(3));
        assertTrue("playback is left alone", commands.isEmpty());
    }

    @Test public void skipsStayInsideTheVideo() {
        skipOn();
        player.length = 60000;
        player.position = 55000;
        ahead().performClick();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FeedVideoControls.LANDING_MS));
        player.position = 4000;
        back().performClick();
        assertEquals(java.util.Arrays.asList(60000, 0), seeks);
        player.length = 0;
        ahead().performClick();
        assertEquals("a video with no length yet doesn't move", 2, seeks.size());
    }

    @Test public void aSkipRightAfterADragCountsFromWhereTheBarWasLetGo() {
        skipOn();
        barOn();
        touch(bar(), MotionEvent.ACTION_DOWN, 810);
        touch(bar(), MotionEvent.ACTION_UP, 810);
        ahead().performClick();
        assertEquals(java.util.Arrays.asList(45000, 55000), seeks);
    }

    @Test public void skipButtonsStandAloneAndNeedTheirSwitchAndTheBuild() {
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        skipOn();
        assertNull(button());
        assertEquals("alone the first takes play's spot", 4, at(back()).leftMargin);
        assertEquals(4 + 44, at(ahead()).leftMargin);
        View old = ahead();
        player.length = 60000;
        Settings.FEED_VIDEO_SKIP_BUTTONS.save(false);
        old.performClick();
        drain();
        assertNull(back());
        assertNull(ahead());
        skipOn();
        assertNotNull(ahead());
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(ahead());
        assertTrue(seeks.isEmpty());
    }

    @Test public void speedButtonShowsThePlayersSpeedAndEachTapMovesToTheNext() {
        assertNull("it starts off", speed());
        speedOn();
        skipOn();
        openOn();
        assertEquals("Playback speed", speed().getContentDescription());
        // Play, the two skips, speed, then the full player (#239).
        assertEquals(4 + 3 * 44, at(speed()).leftMargin);
        assertEquals(4 + 4 * 44, at(open()).leftMargin);
        assertEquals("1x", speed().speed);
        assertEquals("1x", String.valueOf(speed().getStateDescription()));
        for (int i = 0; i < 5; i++) speed().performClick();
        assertEquals(java.util.Arrays.asList(1.25f, 1.5f, 2f, 0.5f, 1f), speeds);
        speed().performClick();
        assertEquals("1.25x", speed().speed);
        assertEquals("a screen reader hears it too", "1.25x", String.valueOf(speed().getStateDescription()));
        // Hold a reel for 2x, say.
        player.speed = 2f;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("it shows a speed set elsewhere", "2x", speed().speed);
        player.speed = 1.75f;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("1.75x", speed().speed);
        speed().performClick();
        assertEquals("one off the list goes back to 1x", 1f, player.speed, 0f);
        assertTrue("playback is left alone", commands.isEmpty() && seeks.isEmpty());
    }

    /**
     * With Keep the video speed on, a speed picked with the button stays for the next feed videos, as a
     * pick in the gear menu does, and 1x goes back to Facebook's speed. Off, it stays with that video (#749).
     */
    @Test public void aSpeedPickedWithTheButtonIsKeptWithKeepTheVideoSpeedOn() {
        ReelSpeedForTests.feedVideosIn("newsfeed");
        speedOn();
        speed().performClick();
        assertEquals("with Keep the video speed off, the pick stays with its video", 1f,
                ReelSpeedForTests.videoSpeedKept(), 0f);
        assertEquals(1f, ReelSpeedForTests.nextVideoStartedAt(), 0f);
        Settings.KEEP_VIDEO_SPEED.save(true);
        speed().performClick();
        assertEquals(1.5f, player.speed, 0f);
        assertEquals("the button's pick wasn't kept", 1.5f, ReelSpeedForTests.videoSpeedKept(), 0f);
        assertEquals("the next feed video started at Facebook's speed", 1.5f, ReelSpeedForTests.nextVideoStartedAt(), 0f);
        speed().performClick();
        assertEquals(2f, ReelSpeedForTests.videoSpeedKept(), 0f);
        speed().performClick();
        speed().performClick();
        assertEquals(1f, player.speed, 0f);
        assertEquals("1x didn't go back to Facebook's speed", 1f, ReelSpeedForTests.videoSpeedKept(), 0f);
        assertEquals(1f, ReelSpeedForTests.nextVideoStartedAt(), 0f);
    }

    @Test public void speedButtonNeedsHoldAReelFor2xInTheBuildAndLiveVideosGetNoSkipOrSpeed() {
        FeedVideoControls.speedInBuildForTests = false;
        Settings.FEED_VIDEO_SPEED_BUTTON.save(true);
        FeedVideoControls.settingsChanged();
        drain();
        assertNull("its patch is what sets the speed", speed());
        speedOn();
        skipOn();
        openOn();
        assertNotNull(speed());
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull("a live video plays at its own pace", speed());
        assertNull("and has no end to skip toward", back());
        assertNull(ahead());
        assertEquals("the full player moves up next to play", 4 + 44, at(open()).leftMargin);
        player.params.live = false;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(speed());
        assertNotNull(back());
    }

    @Test public void theSkipAndSpeedButtonsNeedRoomToo() {
        player.view.removeAllViews();
        // Five 40 px buttons and their six 4 px gaps take 224 px.
        place(player.view, new SurfaceView(activity), 0, 0, 220, 600);
        layout();
        skipOn();
        speedOn();
        openOn();
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertNull(speed());
        Settings.FEED_VIDEO_SPEED_BUTTON.save(false);
        drain();
        assertNotNull(button());
        assertNotNull(ahead());
        assertNull(speed());
    }

    @Test public void timesOnTheSeekBarShowAtItsEndsAndTheLineMakesRoomForThem() {
        barOn();
        SeekBar bar = bar();
        assertEquals("they start off", 0, bar.getPaddingLeft());
        Settings.FEED_VIDEO_SEEK_BAR_TIMES.save(true);
        drain();
        tick();
        int room = bar.getPaddingLeft();
        assertTrue("room for the text and a gap: " + room, room > 8);
        assertEquals("the line stays centered", room, bar.getPaddingRight());
        List<String> texts = new ArrayList<>();
        bar.draw(new android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1080, bar.getHeight(),
                android.graphics.Bitmap.Config.ARGB_8888)) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) { texts.add(text); }
        });
        assertEquals(java.util.Arrays.asList("0:15", "-0:45"), texts);
        touch(bar, MotionEvent.ACTION_DOWN, 540);
        touch(bar, MotionEvent.ACTION_UP, 540);
        touch(bar, MotionEvent.ACTION_DOWN, room / 2);
        touch(bar, MotionEvent.ACTION_UP, room / 2);
        assertEquals("a touch maps onto the shorter line, and one on a time takes that end",
                java.util.Arrays.asList(30000, 0), seeks);
        Settings.FEED_VIDEO_SEEK_BAR_TIMES.save(false);
        drain();
        tick();
        assertEquals(0, bar().getPaddingLeft());
    }

    @Test public void fullLengthOnTheSeekBarShowsTheWholeVideoInPlaceOfTheTimeLeft() {
        barOn();
        Settings.FEED_VIDEO_SEEK_BAR_LENGTH.save(true);
        drain();
        tick();
        assertEquals("it needs Times on the seek bar", 0, bar().getPaddingLeft());
        assertEquals(new ArrayList<String>(), drawnTexts(bar()));
        Settings.FEED_VIDEO_SEEK_BAR_TIMES.save(true);
        drain();
        tick();
        int room = bar().getPaddingLeft();
        assertTrue("room for the text and a gap: " + room, room > 8);
        assertEquals(java.util.Arrays.asList("0:15", "1:00"), drawnTexts(bar()));
        Settings.FEED_VIDEO_SEEK_BAR_LENGTH.save(false);
        drain();
        tick();
        assertEquals("the time left comes back", java.util.Arrays.asList("0:15", "-0:45"), drawnTexts(bar()));
        assertEquals("the line keeps the same room either way", room, bar().getPaddingLeft());
    }

    /** The text [bar] draws, in order. */
    private static List<String> drawnTexts(SeekBar bar) {
        List<String> texts = new ArrayList<>();
        bar.draw(new Canvas(Bitmap.createBitmap(1080, Math.max(1, bar.getHeight()), Bitmap.Config.ARGB_8888)) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) { texts.add(text); }
        });
        return texts;
    }

    /** What [bar] draws: its rectangles, its rounded ones, how many circles, and its text with where and how it's aligned. */
    private static final class Drawn {
        final List<android.graphics.RectF> rects = new ArrayList<>();
        final List<android.graphics.RectF> pills = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        final List<Float> textXs = new ArrayList<>();
        final List<Float> textYs = new ArrayList<>();
        final List<Integer> textColors = new ArrayList<>();
        final List<android.graphics.Paint.Align> aligns = new ArrayList<>();
        int circles;
    }

    private static Drawn drawn(SeekBar bar) {
        Drawn drawn = new Drawn();
        bar.draw(new Canvas(Bitmap.createBitmap(1080, Math.max(1, bar.getHeight()), Bitmap.Config.ARGB_8888)) {
            @Override public void drawRect(float left, float top, float right, float bottom, android.graphics.Paint paint) {
                drawn.rects.add(new android.graphics.RectF(left, top, right, bottom));
            }
            @Override public void drawRoundRect(android.graphics.RectF rect, float rx, float ry, android.graphics.Paint paint) {
                drawn.pills.add(new android.graphics.RectF(rect));
            }
            @Override public void drawCircle(float x, float y, float radius, android.graphics.Paint paint) { drawn.circles++; }
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                drawn.texts.add(text);
                drawn.textXs.add(x);
                drawn.textYs.add(y);
                drawn.textColors.add(paint.getColor());
                drawn.aligns.add(paint.getTextAlign());
            }
        });
        return drawn;
    }

    @Test public void thinLineRunsFlushAlongTheBottomEdgeWithNoDotUntilADrag() {
        View speaker = cornerButton(1040, 560, "Unmute sound");
        layout();
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        tick();
        refreshAfterLayout();
        layout();
        SeekBar bar = bar();
        assertEquals("it ends on the video's bottom edge", on(player.view)[1] + 600, on(bar)[1] + bar.getHeight());
        assertEquals("and keeps the bar's height to touch", FeedVideoControls.BAR_DP, bar.getHeight());
        assertEquals("it runs the whole width, with no room kept for times", 0, bar.getPaddingLeft());
        assertEquals(0, bar.getPaddingRight());
        Drawn drawn = drawn(bar);
        assertEquals("the times sit over its ends (#487)", java.util.Arrays.asList("0:15", "-0:45"), drawn.texts);
        assertEquals("no dot", 0, drawn.circles);
        List<android.graphics.RectF> line = new ArrayList<>();
        for (android.graphics.RectF rect : drawn.rects) {
            if (rect.top == bar.getHeight() - FeedVideoControls.THIN_DP && rect.bottom == bar.getHeight()) line.add(rect);
        }
        assertEquals("the track and the part played, flush with the bottom: " + drawn.rects, 2, line.size());
        assertEquals(1080f, line.get(0).right, 0f);
        assertEquals("a quarter played", 270f, line.get(1).right, 0f);
        assertTrue("the speaker goes up above the bar",
                on(speaker)[1] + speaker.getHeight() <= on(bar)[1] - FeedVideoControls.MARGIN_DP);

        touch(bar, MotionEvent.ACTION_DOWN, 540);
        drawn = drawn(bar);
        assertEquals("a drag shows the dot", 1, drawn.circles);
        assertEquals("the times follow it, and the pill says where the let go lands",
                java.util.Arrays.asList("0:30", "-0:30", "0:30"), drawn.texts);
        touch(bar, MotionEvent.ACTION_UP, 540);
        assertEquals(java.util.Arrays.asList(30000), seeks);
        assertTrue("an ordinary video is never marked behind live", rewinds.isEmpty());

        player.position = 30000;
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, false);
        tick();
        assertTrue("off, the times come back", bar().getPaddingLeft() > 0);
        assertEquals(java.util.Arrays.asList("0:30", "-0:30"), drawnTexts(bar()));
    }

    @Test public void dragAlongTheBottomEdgeKeepsTheThinLineFlatWhileItsDragged() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG, true);
        tick();
        refreshAfterLayout();
        layout();
        SeekBar bar = bar();
        int bottom = on(player.view)[1] + 600;
        assertEquals(bottom, on(bar)[1] + bar.getHeight());
        touch(bar, MotionEvent.ACTION_DOWN, 270);
        touch(bar, MotionEvent.ACTION_MOVE, 540);
        refreshAfterLayout();
        layout();
        assertEquals("the bar doesn't rise for the drag (#539)", FeedVideoControls.BAR_DP, bar.getHeight());
        assertEquals("and stays on the bottom edge", bottom, on(bar)[1] + bar.getHeight());
        Drawn drawn = drawn(bar);
        List<android.graphics.RectF> line = new ArrayList<>();
        for (android.graphics.RectF rect : drawn.rects) {
            if (rect.bottom == bar.getHeight()) line.add(rect);
        }
        assertEquals("the track and the part played, flush with the edge: " + drawn.rects, 2, line.size());
        assertEquals("a little thicker than the idle line", FeedVideoControls.FLAT_DP, line.get(0).height(), 0f);
        assertEquals("half way", 540f, line.get(1).right, 0f);
        assertEquals("nothing else is drawn as a bar", 2, drawn.rects.size());
        assertEquals("one dot", 1, drawn.circles);
        assertEquals("the time in the middle, out of the whole", java.util.Arrays.asList("0:30 / 1:00"), drawn.texts);
        touch(bar, MotionEvent.ACTION_UP, 540);
        assertEquals(java.util.Arrays.asList(30000), seeks);

        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        tick();
        touch(bar(), MotionEvent.ACTION_DOWN, 810);
        assertEquals("with Times on the seek bar the ends already say it",
                java.util.Arrays.asList("0:45", "-0:15"), drawn(bar()).texts);
        touch(bar(), MotionEvent.ACTION_UP, 810);

        save(Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG, false);
        tick();
        touch(bar(), MotionEvent.ACTION_DOWN, 270);
        refreshAfterLayout();
        layout();
        assertEquals("off, the drag rises as before", FeedVideoControls.BAR_DP + FeedVideoControls.TIME_DP, bar().getHeight());
        touch(bar(), MotionEvent.ACTION_UP, 270);
    }

    @Test public void dragAlongTheBottomEdgeNeedsTheThinLine() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_EDGE, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG, true);
        tick();
        refreshAfterLayout();
        layout();
        SeekBar bar = bar();
        touch(bar, MotionEvent.ACTION_DOWN, 540);
        refreshAfterLayout();
        layout();
        assertEquals("the full bar on the edge still rises for its time",
                FeedVideoControls.BAR_DP + FeedVideoControls.TIME_DP, bar.getHeight());
        assertEquals("with its time bubble", java.util.Arrays.asList("0:30"), drawn(bar).texts);
        touch(bar, MotionEvent.ACTION_UP, 540);
    }

    @Test public void timesTogetherShowTheTimeSoFarAndTheLengthAtTheLeftEnd() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER, true);
        tick();
        assertEquals("it needs Times on the seek bar", 0, bar().getPaddingLeft());
        assertEquals(new ArrayList<String>(), drawnTexts(bar()));
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        tick();
        SeekBar bar = bar();
        List<String> texts = new ArrayList<>();
        List<float[]> spots = new ArrayList<>();
        bar.draw(new Canvas(Bitmap.createBitmap(1080, bar.getHeight(), Bitmap.Config.ARGB_8888)) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                texts.add(text);
                spots.add(new float[] {x, paint.getTextAlign().ordinal()});
            }
        });
        assertEquals("both together, as Facebook writes them (#730)", java.util.Arrays.asList("0:15 / 1:00"), texts);
        assertTrue("by the left end", spots.get(0)[0] < 20);
        assertEquals(android.graphics.Paint.Align.LEFT.ordinal(), (int) spots.get(0)[1]);
        int room = bar.getPaddingLeft();
        assertTrue("the line makes room for them on the left: " + room, room > 8);
        assertEquals("and runs on to the right edge", 0, bar.getPaddingRight());
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER, false);
        tick();
        assertEquals("off, one at each end again", java.util.Arrays.asList("0:15", "-0:45"), drawnTexts(bar()));
        int split = bar().getPaddingLeft();
        assertEquals("with room at both ends", split, bar().getPaddingRight());
        assertTrue("the room together is wider than one time's: " + room + " vs " + split, room > split);
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER, true);
        tick();
        bar = bar();
        assertEquals("on again, the room comes back", room, bar.getPaddingLeft());
        seeks.clear();
        touch(bar, MotionEvent.ACTION_DOWN, room + (1080 - room) / 2);
        touch(bar, MotionEvent.ACTION_UP, room + (1080 - room) / 2);
        assertEquals(1, seeks.size());
        assertTrue("a touch maps onto the line beside them: " + seeks, Math.abs(seeks.get(0) - 30000) < 200);
    }

    @Test public void timesTogetherSitAboveTheThinLinesLeftEnd() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES_TOGETHER, true);
        tick();
        SeekBar bar = bar();
        assertEquals("the line keeps the whole width", 0, bar.getPaddingLeft());
        assertEquals(0, bar.getPaddingRight());
        List<String> texts = new ArrayList<>();
        List<float[]> spots = new ArrayList<>();
        bar.draw(new Canvas(Bitmap.createBitmap(1080, bar.getHeight(), Bitmap.Config.ARGB_8888)) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                texts.add(text);
                spots.add(new float[] {x, y + paint.descent(), paint.getTextAlign().ordinal()});
            }
        });
        assertEquals("both together above the left end (#730)", java.util.Arrays.asList("0:15 / 1:00"), texts);
        assertTrue("above the line: " + spots.get(0)[1], spots.get(0)[1] < bar.getHeight() - FeedVideoControls.THIN_DP);
        assertTrue("by the left end", spots.get(0)[0] < 20);
        assertEquals(android.graphics.Paint.Align.LEFT.ordinal(), (int) spots.get(0)[2]);
    }

    @Test public void fullLengthReachesTheThinLineAboveItsRightEnd() {
        barOn();
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_LENGTH, true);
        tick();
        assertEquals("it needs Times on the seek bar", new ArrayList<String>(), drawnTexts(bar()));
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        tick();
        SeekBar bar = bar();
        assertEquals("the line keeps the whole width", 0, bar.getPaddingLeft());
        List<String> texts = new ArrayList<>();
        List<float[]> spots = new ArrayList<>();
        bar.draw(new Canvas(Bitmap.createBitmap(1080, bar.getHeight(), Bitmap.Config.ARGB_8888)) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                texts.add(text);
                spots.add(new float[] {x, y + paint.descent(), paint.getTextAlign().ordinal()});
            }
        });
        assertEquals("the whole length at the right end (#487)", java.util.Arrays.asList("0:15", "1:00"), texts);
        float lineTop = bar.getHeight() - FeedVideoControls.THIN_DP;
        for (float[] spot : spots) assertTrue("each sits above the line: " + spot[1], spot[1] < lineTop);
        assertTrue("the time so far by the left end", spots.get(0)[0] < 20);
        assertEquals(android.graphics.Paint.Align.LEFT.ordinal(), (int) spots.get(0)[2]);
        assertTrue("the length by the right end", spots.get(1)[0] > 1060);
        assertEquals(android.graphics.Paint.Align.RIGHT.ordinal(), (int) spots.get(1)[2]);
        save(Settings.FEED_VIDEO_SEEK_BAR_LENGTH, false);
        tick();
        assertEquals("off, the time left", java.util.Arrays.asList("0:15", "-0:45"), drawnTexts(bar()));
    }

    @Test public void aLiveVideoGetsTheThinLineAndItsSeeksMarkThePlayerBehindLiveUntilALetGoAtTheEnd() {
        View speaker = cornerButton(1040, 560, "Unmute sound");
        layout();
        player.params.live = true;
        barOn();
        assertNull("without the thin line a live video gets no bar", bar());
        assertEquals("nor moves Facebook's speaker", 0f, speaker.getTranslationY(), 0f);
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        tick();
        refreshAfterLayout();
        layout();
        SeekBar bar = bar();
        assertNotNull("with it, a live video that can be rewound gets the line", bar);
        assertEquals(on(player.view)[1] + 600, on(bar)[1] + bar.getHeight());
        assertTrue("and the speaker goes up above it", speaker.getTranslationY() < 0f);

        touch(bar, MotionEvent.ACTION_DOWN, 100);
        touch(bar, MotionEvent.ACTION_MOVE, 540);
        touch(bar, MotionEvent.ACTION_UP, 540);
        assertEquals(java.util.Arrays.asList(30000), seeks);
        assertEquals("marked behind live before the seek", java.util.Arrays.asList("true@0"), rewinds);
        touch(bar, MotionEvent.ACTION_DOWN, 540);
        touch(bar, MotionEvent.ACTION_MOVE, 1080);
        touch(bar, MotionEvent.ACTION_UP, 1080);
        assertEquals(java.util.Arrays.asList(30000, 60000), seeks);
        assertEquals("a let go at the far end goes back to live after the seek",
                java.util.Arrays.asList("true@0", "true@1", "false@2"), rewinds);
        String report = String.join("\n", HookStatus.report());
        assertTrue(report, report.contains("feed video seek, live"));

        player.length = 0;
        tick();
        assertTrue("one that can't be rewound shows none", bar() == null || bar().getVisibility() == View.GONE);
    }

    @Test public void onALiveVideoTheThinLineLiftsTheSpeakerButTheFullPlayerStaysUpTop() {
        View speaker = cornerButton(1040, 560, "Unmute sound");
        layout();
        openOn();
        barOn();
        player.params.live = true;
        save(Settings.FEED_VIDEO_FULL_PLAYER_CORNER, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        tick();
        refreshAfterLayout();
        layout();
        assertNotNull(bar());
        assertEquals("the speaker keeps its corner", 0f, speaker.getTranslationX(), 0f);
        assertTrue("but goes up above the line", speaker.getTranslationY() < 0f);
        assertEquals("the full player stays in the row at the top", 4 + 40 + 4, at(open()).leftMargin);
        assertEquals(at(button()).topMargin, at(open()).topMargin);
    }

    @Test public void theThinLineLeavesAStorysBarAsItIs() {
        storyShows();
        save(Settings.FEED_VIDEO_SEEK_BAR_THIN, true);
        storyBarOn();
        assertEquals("a story's bar keeps its dot", 1, drawn(bar()).circles);
    }

    @Test public void aSurfaceTooNarrowForTwoButtonsGetsNeitherButOneFits() {
        player.view.removeAllViews();
        place(player.view, new SurfaceView(activity), 0, 0, 90, 600);
        layout();
        castOn();
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertNull(cast());
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        drain();
        assertNotNull(cast());
        assertEquals(90 - 4 - 40, at(cast()).leftMargin);
    }

    @Test public void buttonStartsPausesAndResumesWithoutChangingNativeTaps() {
        assertNotNull(button());
        assertEquals("Play feed video", button().getContentDescription());
        button().performClick();
        assertEquals("Pause feed video", button().getContentDescription());
        button().performClick();
        button().performClick();
        assertEquals(java.util.Arrays.asList(true, false, true), commands);
        List<String> nativeActions = new ArrayList<>();
        player.view.setOnClickListener(v -> nativeActions.add("fullscreen"));
        View comment = new View(activity);
        comment.setOnClickListener(v -> nativeActions.add("comments"));
        place(row, comment, 0, 950, 200, 100);
        player.view.performClick();
        comment.performClick();
        assertEquals(java.util.Arrays.asList("fullscreen", "comments"), nativeActions);
        assertEquals(3, commands.size());
    }

    @Test public void nativePlaybackChangesUpdateButtonWithAutoplaySettingIndependent() {
        Settings.TAP_TO_PLAY.save(true);
        player.playing = true;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("Pause feed video", button().getContentDescription());
        player.playing = false;
        FeedVideoControls.changed(player);
        drain();
        assertEquals("Play feed video", button().getContentDescription());
        assertTrue(commands.isEmpty());
    }

    @Test public void oldClickCannotControlAReboundVideoEvenBeforeRefresh() {
        View old = button();
        player.params = new Media();
        FeedVideoControls.rebound(player);
        old.performClick();
        assertTrue(commands.isEmpty());
        drain();
        assertNotNull(button());
        assertFalse(old == button());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
    }

    @Test public void paramsChangedWithoutANotificationStillRejectOldClick() {
        View old = button();
        player.params = new Media();
        old.performClick();
        assertTrue(commands.isEmpty());
        assertNull(button());
    }

    @Test public void changedMediaIdRejectsAClickEvenWithTheSameParamsObject() {
        View old = button();
        player.params.id = "another video";
        old.performClick();
        assertTrue(commands.isEmpty());
        assertNull(button());
    }

    @Test public void switchStartsOffAndRestoresTheNativeFeed() {
        Settings.INLINE_FEED_VIDEO_CONTROLS.resetToDefault();
        drain();
        assertFalse(Settings.INLINE_FEED_VIDEO_CONTROLS.get());
        assertNull(button());
    }

    @Test public void recycledPlayerUsesItsCurrentContainer() {
        View old = button();
        FrameLayout next = container(row, 100);
        place(next, new TextureView(activity), 0, 0, 1080, 500);
        FeedVideoControls.attached(next, player);
        player.view = next;
        old.performClick();
        assertTrue(commands.isEmpty());
        layout();
        drain();
        assertNotNull(button());
        assertFalse(old == button());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
    }

    @Test public void sameBoundPlayerRestoresItsButtonAfterScrollingOutAndBack() {
        View old = button();
        ViewGroup container = player.view;
        row.removeView(container);
        drain();
        assertNull(button());
        old.performClick();
        assertTrue(commands.isEmpty());
        place(row, container, 0, 300, 1080, 600);
        layout();
        drain();
        assertNotNull(button());
        assertFalse(old == button());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
    }

    @Test public void playerBoundBeforeWindowAttachmentGetsControlsWhenItAppears() {
        row.removeView(player.view);
        drain();
        FeedVideoControls.attached(player.view, player);
        drain();
        assertNull(button());
        place(row, player.view, 0, 300, 1080, 600);
        layout();
        drain();
        assertNotNull(button());
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
    }

    @Test public void releaseRetiresOldParamsUntilAnotherAttach() {
        View old = button();
        FeedVideoControls.released(player);
        old.performClick();
        drain();
        assertNull(button());
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        attach(player);
        assertNotNull(button());
        assertTrue(commands.isEmpty());
    }

    @Test public void offPauseUnreadyAndAbsentPatchRemoveControlsAndRejectOldClicks() {
        View old = button();
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(false);
        old.performClick();
        drain();
        assertNull(button());
        assertTrue(commands.isEmpty());
        Settings.INLINE_FEED_VIDEO_CONTROLS.save(true);
        drain();
        assertNotNull(button());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(button());
        PauseForTests.resume();
        SettingsContextRule.beforeThePauseIsDecided(() -> {
            FeedVideoControls.settingsChanged();
            drain();
            assertNull(button());
        });
        FeedVideoControls.inBuildForTests = false;
        FeedVideoControls.settingsChanged();
        drain();
        assertNull(button());
    }

    @Test public void aHeldPlayerWithNoSurfaceYetGetsItsButtonOnTheContainer() {
        // Tap to play holds a feed video before it draws, so its surface may not exist yet (#239).
        player.view.removeAllViews();
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(button());
        assertEquals(4, at(button()).leftMargin);
        button().performClick();
        assertEquals(java.util.Arrays.asList(true), commands);
        player.view.setAlpha(0f);
        FeedVideoControls.changed(player);
        drain();
        assertNull("a container that shows nothing", button());
    }

    @Test public void aContainerHoldingAnotherPlayerGetsNoButtonOfItsOwn() {
        player.view.removeAllViews();
        Player inner = new Player();
        inner.view = new FrameLayout(activity);
        place(player.view, inner.view, 0, 0, 1080, 600);
        layout();
        attach(inner);
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
    }

    @Test public void debugLoggingNamesWhyAVideoHasNoButtonOncePerReason() {
        player.origin = "fb_shorts_tab::fb_shorts_viewer";
        FeedVideoControls.changed(player);
        drain();
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        for (int pass = 0; pass < 3; pass++) {
            FeedVideoControls.changed(player);
            drain();
        }
        String log = LogBufferManager.buildExportText();
        assertEquals("a video already without one is named once Debug logging is on", 1,
                occurrences(log, "Inline feed button: none, origin fb_shorts_tab::fb_shorts_viewer"));
        player.origin = "newsfeed::feed_story";
        player.params.ordinary = false;
        FeedVideoControls.changed(player);
        drain();
        log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, "Inline feed button: none, no video id, or an ad, audio or GIF"));
        assertEquals(log, 1, occurrences(log, "Inline feed button: none, origin"));
    }

    @Test public void debugLoggingNamesAReleasedPlayerOnce() {
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        FeedVideoControls.released(player);
        drain();
        FeedVideoControls.changed(player);
        drain();
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, "Inline feed button: none, its player was released"));
        attach(player);
        assertNotNull(button());
    }

    @Test public void controlsComeBackWhenTheWindowGetsFocusBack() {
        barOn();
        assertNotNull(button());
        assertNotNull(bar());
        // The comment sheet takes the window's focus, and the feed draws once more under it.
        window.windowFocusChanged(false);
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertNull(bar());
        // Closing it gives the focus back without drawing a paused video again (#239).
        window.windowFocusChanged(true);
        drain();
        assertNotNull(button());
        assertNotNull(bar());
    }

    private static int occurrences(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + part.length())) count++;
        return count;
    }

    @Test public void ambiguousSurfacesGetNoButton() {
        player.view.removeAllViews();
        place(player.view, new TextureView(activity), 0, 0, 500, 500);
        place(player.view, new SurfaceView(activity), 500, 0, 500, 500);
        layout();
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertTrue(commands.isEmpty());
    }

    @Test public void twoCurrentPlayersCannotOwnTheSameSurface() {
        Player other = new Player();
        other.view = player.view;
        attach(other);
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        assertNull(FeedVideoControls.showing(other));
    }

    @Test public void wrongOriginAdsLiveAudioAndMissingMediaAreRefused() {
        player.origin = "fb_shorts_tab::fb_shorts_viewer";
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        player.origin = "newsfeed::feed_story";
        player.params.ordinary = false;
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        player.params.ordinary = true;
        player.params.id = "";
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        player.params = null;
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
    }

    @Test public void pageGroupAndProfileVideosGetTheButtonsLikeTheHomeFeed() {
        for (String origin : new String[] {"user_timeline::feed_story", "group::feed_story",
                "page_timeline::feed_story", "profile::feed_story"}) {
            player.origin = "fb_shorts_tab::fb_shorts_viewer";
            FeedVideoControls.changed(player);
            drain();
            assertNull(origin, button());
            player.origin = origin;
            FeedVideoControls.changed(player);
            drain();
            assertNotNull(origin, button());
        }
        player.origin = "search_results_page::feed_story";
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
    }

    @Test public void detachedHiddenAndFailedOwnershipRemoveAnExistingButton() {
        player.view.setVisibility(View.GONE);
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        player.view.setVisibility(View.VISIBLE);
        layout();
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(button());
        fail = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull(button());
        fail = false;
        attach(player);
        assertNotNull(button());
        row.removeView(player.view);
        drain();
        assertNull(button());
    }

    @Test public void aRowRecycledDuringALayoutPassTakesTheButtonsOffAfterThePass() {
        castOn();
        barOn();
        View play = button();
        View cast = cast();
        View bar = bar();
        assertNotNull(play);
        assertNotNull(cast);
        assertNotNull(bar);
        ViewGroup content = activity.findViewById(android.R.id.content);
        assertEquals(4, content.getChildCount());
        // Like the feed list recycling a video row in its own onLayout, while the content frame lays out its children.
        Runnable[] recycle = { () -> row.removeView(player.view) };
        View lister = new View(activity) {
            @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                Runnable now = recycle[0];
                recycle[0] = null;
                if (now != null) now.run();
            }
        };
        place(root, lister, 0, 0, 10, 10);
        layout();
        assertTrue(recycle[0] == null);
        assertNull(button());
        assertNull(cast());
        assertNull(bar());
        drain();
        assertTrue(play.getParent() == null);
        assertTrue(cast.getParent() == null);
        assertTrue(bar.getParent() == null);
        assertEquals(1, content.getChildCount());
    }

    @Test public void aWindowGoingAwayWithAVideoOnScreenTakesTheButtonsOffAfterItsDetach() {
        castOn();
        barOn();
        View play = button();
        View bar = bar();
        assertNotNull(play);
        assertNotNull(bar);
        ViewGroup content = activity.findViewById(android.R.id.content);
        // Back on a dialog or an activity closing: the content frame detaches its children in one
        // pass, from a count taken before the loop, and the player's view leaves inside it.
        ((ViewGroup) content.getParent()).removeView(content);
        assertNull(button());
        assertNull(bar());
        drain();
        assertTrue(play.getParent() == null);
        assertTrue(bar.getParent() == null);
        assertEquals(1, content.getChildCount());
    }

    private FrameLayout card;

    /** The story viewer in place of the feed: a card most of the window tall, its video filling it, half a minute long. */
    private void storyShows() {
        root.removeAllViews();
        card = new FrameLayout(activity);
        place(root, card, 0, 100, 1080, 1800);
        FrameLayout video = new FrameLayout(activity);
        place(card, video, 0, 0, 1080, 1800);
        place(video, new SurfaceView(activity), 0, 0, 1080, 1800);
        player.view = video;
        player.origin = "fb_stories_video_view";
        player.length = 30000;
        player.position = 3000;
        layout();
        attach(player);
        layout();
    }

    private void storyBarOn() {
        save(Settings.STORY_SEEK_BAR, true);
        layout();
    }

    private int cardBottom() { return on(card)[1] + 1800 - FeedVideoControls.STORY_ABOVE_DP; }

    @Test public void aStoryGetsOnlyItsOwnSeekBarAlongTheCardsBottom() {
        storyShows();
        save(Settings.FEED_VIDEO_SEEK_BAR, true);
        layout();
        assertNull("the feed's switch leaves stories alone", bar());
        assertNull("and so do the feed's buttons", button());
        assertFalse(FeedVideoControls.storyBarShowing());
        storyBarOn();
        SeekBar bar = bar();
        assertNotNull(bar);
        assertEquals("Story position", bar.getContentDescription());
        assertNull(button());
        assertNull(cast());
        assertNull(open());
        assertEquals(on(card)[0] + FeedVideoControls.STORY_SIDE_DP, on(bar)[0]);
        assertEquals(1080 - 2 * FeedVideoControls.STORY_SIDE_DP, bar.getWidth());
        assertEquals(FeedVideoControls.STORY_BAR_DP, bar.getHeight());
        assertEquals("its line sits where Progress bar at the bottom draws", cardBottom(), on(bar)[1] + bar.getHeight());
        assertEquals(30000, bar.getMax());
        assertEquals(3000, bar.getProgress());
        assertTrue("Progress bar at the bottom makes way", FeedVideoControls.storyBarShowing());
        player.position = 9000;
        tick();
        assertEquals(9000, bar.getProgress());
        assertTrue(seeks.isEmpty());
        assertTrue(commands.isEmpty());
        save(Settings.STORY_SEEK_BAR, false);
        assertNull(bar());
        assertFalse("and gets its spot back", FeedVideoControls.storyBarShowing());
    }

    @Test public void aStoryWhosePlayerDrawsTwoSurfacesStillGetsItsBar() {
        storyShows();
        // A Page's video story whose player holds two surfaces, one across the card and a smaller
        // one over it (#563).
        FrameLayout video = (FrameLayout) player.view;
        video.removeAllViews();
        place(video, new TextureView(activity), 0, 0, 1080, 1800);
        place(video, new TextureView(activity), 0, 596, 1080, 608);
        layout();
        storyBarOn();
        SeekBar bar = bar();
        assertNotNull("two surfaces in one story's player still make one story", bar);
        assertEquals("Story position", bar.getContentDescription());
        assertEquals(cardBottom(), on(bar)[1] + bar.getHeight());
        player.position = 9000;
        tick();
        assertEquals(9000, bar.getProgress());
    }

    @Test public void aFullReelOpenedFromAStoryGetsNoStoryBar() {
        storyShows();
        // A Page's story that shares a reel, tapped through to the full reel. The reel viewer plays it
        // under the story viewer's origin and draws its own bar, so a story bar there made two (#563).
        player.origin = "fb_stories_video_view::fb_shorts_viewer";
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        storyBarOn();
        save(Settings.FEED_VIDEO_SEEK_BAR, true);
        for (int pass = 0; pass < 3; pass++) {
            FeedVideoControls.changed(player);
            drain();
        }
        assertNull("the reel viewer's own bar is the only one", bar());
        assertFalse(FeedVideoControls.storyBarShowing());
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log,
                "Story seek bar: none, player origin fb_stories_video_view::fb_shorts_viewer isn't a story's"));
    }

    @Test public void debugLoggingNamesAStorysPlayerOriginWhenItsBarShowsOrMisses() {
        storyShows();
        player.origin = "fb_stories_video_view::fb_stories_viewer";
        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        storyBarOn();
        for (int pass = 0; pass < 3; pass++) {
            FeedVideoControls.changed(player);
            drain();
        }
        assertNotNull("a story keeps its bar", bar());
        assertEquals("Story position", bar().getContentDescription());
        String shown = "Story seek bar: shown, player origin fb_stories_video_view::fb_stories_viewer";
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, shown));
        player.params.ordinary = false;
        FeedVideoControls.changed(player);
        drain();
        assertNull(bar());
        player.params.ordinary = true;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(bar());
        log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, "Story seek bar: none, no video id, or an ad, audio or GIF,"
                + " player origin fb_stories_video_view::fb_stories_viewer"));
        assertEquals("and the bar coming back says so again", 2, occurrences(log, shown));
    }

    @Test public void theStorySwitchLeavesFeedVideosAlone() {
        save(Settings.STORY_SEEK_BAR, true);
        player.length = 60000;
        layout();
        assertNull(bar());
        barOn();
        assertEquals("Feed video position", bar().getContentDescription());
        assertFalse(FeedVideoControls.storyBarShowing());
    }

    @Test public void aDragHoldsAPlayingStoryAndTheLetGoSeeksThenPlaysItOn() {
        storyShows();
        player.playing = true;
        storyBarOn();
        SeekBar bar = bar();
        int middle = bar.getWidth() / 2;
        touch(bar, MotionEvent.ACTION_DOWN, 100);
        assertEquals("the story waits while it's dragged", java.util.Arrays.asList(false), commands);
        touch(bar, MotionEvent.ACTION_MOVE, middle);
        assertTrue("and moves on the let go", seeks.isEmpty());
        touch(bar, MotionEvent.ACTION_UP, middle);
        assertEquals(java.util.Arrays.asList(15000), seeks);
        assertEquals(java.util.Arrays.asList(false, true), commands);
        assertTrue(player.playing);

        commands.clear();
        seeks.clear();
        player.playing = false;
        FeedVideoControls.changed(player);
        drain();
        touch(bar, MotionEvent.ACTION_DOWN, 100);
        touch(bar, MotionEvent.ACTION_MOVE, middle / 2);
        touch(bar, MotionEvent.ACTION_UP, middle / 2);
        assertEquals(1, seeks.size());
        assertTrue("a paused story stays paused", commands.isEmpty());
        assertFalse(player.playing);

        seeks.clear();
        player.playing = true;
        FeedVideoControls.changed(player);
        drain();
        touch(bar, MotionEvent.ACTION_DOWN, 100);
        touch(bar, MotionEvent.ACTION_MOVE, middle);
        touch(bar, MotionEvent.ACTION_CANCEL, middle);
        assertTrue("a cancelled drag moves nothing", seeks.isEmpty());
        assertEquals("but the story plays on", java.util.Arrays.asList(false, true), commands);
    }

    /**
     * #563: Facebook writes a Page's name along a story's bottom left, across the middle of the bar, and
     * the white times drawn there ran into it (S22, Manorama News TV, 2026-11-29). They sit at the bar's
     * right end now. The reporter asked for them without the dark pill behind them (2026-12-03), so
     * they're white over the video, above the line, like the feed's times.
     */
    @Test public void aStorysTimesSitAtTheBarsRightEndWithNoPill() {
        storyShows();
        storyBarOn();
        save(Settings.STORY_SEEK_BAR_TIMES, true);
        tick();
        SeekBar bar = bar();
        float density = bar.getResources().getDisplayMetrics().density;
        Drawn drawn = drawn(bar);
        assertEquals(java.util.Arrays.asList("0:03 / 0:30"), drawn.texts);
        assertEquals(android.graphics.Paint.Align.RIGHT, drawn.aligns.get(0));
        float end = drawn.textXs.get(0);
        assertTrue("ends near the bar's right end: " + end + " of " + bar.getWidth(),
                end <= bar.getWidth() && end >= bar.getWidth() - 10 * density);
        assertTrue("no pill behind it: " + drawn.pills, drawn.pills.isEmpty());
        assertEquals("white", 0xFFFFFFFF, (int) drawn.textColors.get(0));
        float line = bar.getHeight() - 6 * density;
        assertTrue("above the line: " + drawn.textYs.get(0) + " over " + line, drawn.textYs.get(0) < line);
    }

    /** #563: the time so far and the story's length, as "0:03 / 0:15", on a story's bar. */
    @Test public void aStorysBarShowsItsTimeAndLengthOnlyWithItsOwnSwitch() {
        storyShows();
        save(Settings.FEED_VIDEO_SEEK_BAR_TIMES, true);
        storyBarOn();
        assertTrue("the feed's times leave a story's bar alone", drawn(bar()).texts.isEmpty());
        save(Settings.STORY_SEEK_BAR_TIMES, true);
        tick();
        assertEquals(java.util.Arrays.asList("0:03 / 0:30"), drawn(bar()).texts);
        player.position = 9000;
        tick();
        assertEquals(java.util.Arrays.asList("0:09 / 0:30"), drawn(bar()).texts);
        assertEquals("the line keeps its whole length", 0, bar().getPaddingLeft());
        save(Settings.STORY_SEEK_BAR_TIMES, false);
        tick();
        assertTrue(drawn(bar()).texts.isEmpty());
    }

    @Test public void aStorysTimesNeedItsSeekBar() {
        storyShows();
        save(Settings.STORY_SEEK_BAR_TIMES, true);
        layout();
        assertNull("the times alone add no bar", bar());
    }

    @Test public void aStorysBarFadesOnlyWithItsOwnSwitch() {
        storyShows();
        player.playing = true;
        storyBarOn();
        save(Settings.FEED_VIDEO_SEEK_BAR, true);
        save(Settings.FEED_VIDEO_SEEK_BAR_FADE, true);
        SeekBar bar = bar();
        long fade = FeedVideoControls.FADE_AFTER_MS + FeedVideoControls.FADE_ANIMATION_MS + 250;
        play(fade);
        assertEquals("the feed's fade leaves stories alone", 1f, bar.getAlpha(), 0f);
        save(Settings.STORY_SEEK_BAR_FADE, true);
        play(fade);
        assertEquals(FeedVideoControls.FADED_ALPHA, bar.getAlpha(), 0.01f);
        touch(bar, MotionEvent.ACTION_DOWN, 100);
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals("a touch brings it back", 1f, bar.getAlpha(), 0.01f);
        touch(bar, MotionEvent.ACTION_UP, 100);
        play(fade);
        assertEquals("it fades again as the story plays on", FeedVideoControls.FADED_ALPHA, bar.getAlpha(), 0.01f);
        save(Settings.STORY_SEEK_BAR_FADE, false);
        play(FeedVideoControls.FADE_ANIMATION_MS + 250);
        assertEquals(1f, bar.getAlpha(), 0.01f);
    }

    @Test public void liveStoriesAdsMovingCardsAndTheTraysPreviewsGetNoBar() {
        storyShows();
        storyBarOn();
        assertNotNull(bar());
        player.params.live = true;
        FeedVideoControls.changed(player);
        drain();
        assertNull("a live story has no end to seek to", bar());
        player.params.live = false;
        player.params.ordinary = false;
        FeedVideoControls.changed(player);
        drain();
        assertNull(bar());
        player.params.ordinary = true;
        FeedVideoControls.changed(player);
        drain();
        assertNotNull(bar());

        BaseSettings.DEBUG.save(true);
        LogBufferManager.clearLogBuffer();
        card.setTranslationX(400);
        refreshAfterLayout();
        assertNull("a card part way through a swipe", bar());
        String log = LogBufferManager.buildExportText();
        assertEquals(log, 1, occurrences(log, "Story seek bar: none, its card is moving (680 of 1080 px showing from x 400),"
                + " player origin fb_stories_video_view"));
        card.setTranslationX(0);
        refreshAfterLayout();
        assertNotNull(bar());

        FrameLayout.LayoutParams small = (FrameLayout.LayoutParams) player.view.getLayoutParams();
        small.width = 300;
        small.height = 500;
        player.view.setLayoutParams(small);
        refreshAfterLayout();
        assertNull("a narrow preview, like the feed's row of stories", bar());
        small.width = 1080;
        player.view.setLayoutParams(small);
        refreshAfterLayout();
        layout();
        assertNotNull("a wide video in the viewer still gets it", bar());
        assertEquals("along the card's bottom, not the video's", cardBottom(), on(bar())[1] + bar().getHeight());
    }

    @Test public void aStoryBarInTheGestureStripMovesUpOutOfIt() {
        storyShows();
        storyBarOn();
        int strip = bar().getRootView().getHeight() - (cardBottom() - 50);
        FeedVideoControls.insetsForTests = gestureStrip(strip);
        refreshAfterLayout();
        layout();
        assertNotNull("lifted, never dropped", bar());
        assertEquals(cardBottom() - 50, on(bar())[1] + bar().getHeight());
        assertEquals(FeedVideoControls.STORY_BAR_DP, bar().getHeight());
    }
}
