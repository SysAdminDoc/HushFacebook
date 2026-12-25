/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.view.MotionEvent;
import android.view.View;
import android.widget.MediaController;
import android.widget.ProgressBar;

import app.morphe.extension.facebooklite.settings.LiteSettings;
import app.morphe.extension.facebooklite.settings.LiteSettingsForTests;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class LiteVideoTest {
    private static final String SOURCE = "https://video.xx.fbcdn.net/v/t1/video.mp4?key=1%2B2&x=3";

    // android.jar's mock JSONObject stores nothing. Use the same getters Lite calls.
    private static final class Config extends JSONObject {
        final Map<String, Object> fields = new HashMap<>();

        Config with(String name, Object value) {
            fields.put(name, value);
            return this;
        }

        @Override public boolean optBoolean(String name) {
            return Boolean.TRUE.equals(fields.get(name));
        }

        @Override public String optString(String name) {
            return String.valueOf(fields.getOrDefault(name, ""));
        }

        @Override public JSONObject put(String name, boolean value) {
            return with(name, value);
        }
    }

    @After
    public void switchesBackToDefaults() {
        LiteSettingsForTests.reset();
    }

    // Records the listener the hook leaves on the bar, which android.jar's ProgressBar doesn't keep.
    private static final class Bar extends ProgressBar {
        View.OnTouchListener listener;
        int cleared;

        Bar() {
            super(null);
        }

        @Override public void setOnTouchListener(View.OnTouchListener touch) {
            if (touch == null) cleared++;
            listener = touch;
        }
    }

    @Test
    public void theSwitchOffLeavesLitesVideoOptionsAlone() {
        LiteSettingsForTests.set(LiteSettings.Toggle.VIDEO_CONTROLS, false);
        Config reel = new Config().with("is_reels", true).with("force_enable_double_tap_skip", false);
        LiteVideo.skip(reel);
        LiteVideo.seekBar(reel);
        assertEquals(Boolean.FALSE, reel.fields.get("force_enable_double_tap_skip"));
        assertEquals(2, reel.fields.size());
    }

    @Test
    public void theSwitchOffTakesTheSeekOffABarLiteReuses() {
        LiteSettingsForTests.set(LiteSettings.Toggle.VIDEO_CONTROLS, false);
        Bar bar = new Bar();
        bar.listener = (view, event) -> true;
        LiteVideo.bindProgress(bar, new Control(), "{}");
        assertNull("the last row's seek doesn't carry over", bar.listener);
        assertEquals(1, bar.cleared);
    }

    private static final class Control implements MediaController.MediaPlayerControl {
        @Override public void start() {}
        @Override public void pause() {}
        @Override public int getDuration() { return 6000; }
        @Override public int getCurrentPosition() { return 0; }
        @Override public void seekTo(int position) {}
        @Override public boolean isPlaying() { return true; }
        @Override public int getBufferPercentage() { return 0; }
        @Override public boolean canPause() { return true; }
        @Override public boolean canSeekBackward() { return true; }
        @Override public boolean canSeekForward() { return true; }
        @Override public int getAudioSessionId() { return 0; }
    }

    @Test
    public void doubleTapUsesLitesOwnSkipWithoutChangingFeedControls() {
        Config post = new Config().with("player_format", "inline").with("force_enable_double_tap_skip", false);
        LiteVideo.skip(post);
        LiteVideo.seekBar(post);
        assertEquals(Boolean.TRUE, post.fields.get("force_enable_double_tap_skip"));
        assertEquals(2, post.fields.size());
    }

    @Test
    public void shortVideosExposeTheNativeSeekControls() {
        for (Config reel : new Config[] {
                new Config().with("is_reels", true),
                new Config().with("player_format", "INLINE").with("player_suborigin", "FB_SHORTS_VIEWER"),
                new Config().with("player_suborigin", "fb_shorts_viewer"),
                new Config().with("player_suborigin", "fb_shorts_chaining_viewer"),
                new Config().with("player_suborigin", "watch_feed_short_videos"),
        }) {
            LiteVideo.seekBar(reel);
            assertTrue(reel.optBoolean("show_progress_bar"));
            assertTrue(reel.optBoolean("show_video_overlay"));
            assertTrue(reel.optBoolean("tap_to_toggle_overlay"));
            assertTrue(reel.optBoolean("trigger_show_video_overlay_on_first_play"));
        }
    }

    @Test
    public void storiesAndLiveStreamsKeepTheirGesturesAndLongPress() {
        for (Config config : new Config[] {
                new Config().with("is_live_streaming", true),
                new Config().with("player_format", "stories"),
                new Config().with("player_suborigin", "stories_in_feed"),
        }) {
            config.with("is_reels", true).with("video_url", SOURCE);
            LiteVideo.skip(config);
            LiteVideo.seekBar(config);
            assertEquals(3, config.fields.size());
            assertNull(LiteVideo.download(config, 800, 30));
        }
    }

    @Test
    public void theProgressLineSeeksEvenWhenLiteOmitsTheThumb() {
        assertEquals(3000, LiteVideo.position(6000, 600, 300f, false));
        assertEquals(0, LiteVideo.position(6000, 600, -1f, false));
        assertEquals(6000, LiteVideo.position(6000, 600, 610f, false));
        assertEquals(4500, LiteVideo.position(6000, 600, 150f, true));
        assertEquals(-1, LiteVideo.position(0, 600, 200f, false));
        assertEquals(-1, LiteVideo.position(6000, 0, 0f, false));
    }

    public static final class Player {
        Object row = new Object();

        public Object getExtraConfig() {
            return row;
        }
    }

    @Test
    public void theMenuExpiresWhenTheSameVisiblePlayerGetsADifferentVideo() {
        Player player = new Player();
        Object held = LiteVideo.binding(player);
        assertSame(held, LiteVideo.binding(player));
        player.row = new Object();
        assertNotSame(held, LiteVideo.binding(player));
        assertSame(player.row, LiteVideo.binding(player));
        player.row = null;
        assertNull(LiteVideo.binding(player));
        assertNull(LiteVideo.binding(new Object()));
    }

    @Test
    public void aReleaseFromThePreviousBindingCannotSeekTheNewVideo() {
        LiteVideo.Drag first = new LiteVideo.Drag();
        assertTrue(first.accepts(MotionEvent.ACTION_DOWN, 10, 6000));
        LiteVideo.Drag rebound = new LiteVideo.Drag();
        assertFalse(rebound.accepts(MotionEvent.ACTION_MOVE, 10, 6000));
        assertFalse(rebound.accepts(MotionEvent.ACTION_UP, 10, 6000));
        assertTrue(rebound.accepts(MotionEvent.ACTION_DOWN, 20, 6000));
        assertFalse(rebound.accepts(MotionEvent.ACTION_UP, 10, 6000));
        assertTrue(rebound.accepts(MotionEvent.ACTION_MOVE, 20, 6000));
        assertTrue(rebound.accepts(MotionEvent.ACTION_UP, 20, 6000));
        assertFalse(rebound.accepts(MotionEvent.ACTION_UP, 20, 6000));
    }

    @Test
    public void cancelledOrRejectedDragsCannotSeek() {
        LiteVideo.Drag drag = new LiteVideo.Drag();
        assertTrue(drag.accepts(MotionEvent.ACTION_DOWN, 1, 6000));
        assertTrue(drag.accepts(MotionEvent.ACTION_CANCEL, 1, 6000));
        assertFalse(drag.accepts(MotionEvent.ACTION_UP, 1, 6000));
        assertFalse(drag.accepts(MotionEvent.ACTION_DOWN, 2, 0));
        assertFalse(drag.accepts(MotionEvent.ACTION_UP, 2, 6000));
    }

    @Test
    public void onlyALeftHoldCanOfferTheExactDirectSource() {
        Config video = new Config().with("video_url", SOURCE);
        assertEquals(SOURCE, LiteVideo.download(video, 800, 50));
        assertNull(LiteVideo.download(video, 800, 400));
        assertNull(LiteVideo.download(video, 800, 799));
        assertNull(LiteVideo.download(video, 800, -1));
        assertNull(LiteVideo.download(video, 0, 0));
        assertNull(LiteVideo.download(video, 800, Float.NaN));
    }

    @Test
    public void missingSourcesAndPlaylistsFallThroughToTheNormalHold() {
        assertNull(LiteVideo.download(new Config(), 500, 25));
        for (String other : new String[] {
                "http://video.xx.fbcdn.net/a.mp4", "https://video.xx.fbcdn.net/a.m3u8",
                "https://video.xx.fbcdn.net/a.jpg?ext=.mp4", "https://notfbcdn.net/a.mp4",
                "https://video.xx.fbcdn.net@example.org/a.mp4", "https://example.org@video.xx.fbcdn.net/a.mp4",
                "https://video.xx.fbcdn.net:9999/a.mp4", "file:///a.mp4", "video.mp4",
        }) assertNull(other, LiteVideo.download(new Config().with("video_url", other), 500, 25));
    }
}
