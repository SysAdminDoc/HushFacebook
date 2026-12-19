/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.app.Activity;
import android.content.ContextWrapper;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import app.morphe.extension.shared.settings.SettingReadsForTests;

/**
 * A video tapped in Saved (#404): Facebook names the channel it opens in, and once Open saved
 * videos in the video player is on, Saved's channel stays in the player instead of opening Reels.
 * Every other channel, a missing one, a paused Hushfacebook, settings that aren't ready and a
 * switch that can't be read all leave Facebook to decide.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SavedVideosTest {
    private static final String SAVED = "vod_watchfeed_saved";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.SAVED_VIDEOS_IN_PLAYER.resetToDefault();
        Settings.SAVED_COLLECTIONS_AZ.resetToDefault();
        HookStatus.clear();
    }

    private static final class Collection {
        final String name;
        final int id;

        Collection(String name, int id) {
            this.name = name;
            this.id = id;
        }
    }

    @Test
    public void thePickerSortsWholeCollectionsOnlyAndKeepsTheOriginalTapTargets() {
        Collection z = new Collection("Zoo", 43);
        Collection a = new Collection("  alpine", 28);
        Collection b = new Collection("Books", 41);
        Collection otherB = new Collection("BOOKS", 77);
        Collection unknown = new Collection("  ", 7);
        List<Collection> recent = Arrays.asList(z, b, unknown, null, a, otherB);
        assertFalse(Settings.SAVED_COLLECTIONS_AZ.defaultValue);
        assertSame(recent, SavedVideos.collections(recent, row -> { throw new AssertionError("off"); }));
        Settings.SAVED_COLLECTIONS_AZ.save(true);
        List<Collection> sorted = SavedVideos.collections(recent, row -> row.name);
        assertEquals(Arrays.asList(a, b, unknown, null, otherB, z), sorted);
        assertSame("first collection still has its own click target", a, sorted.get(0));
        assertEquals(77, sorted.get(4).id);
        assertEquals("Facebook's own recent order changed", Arrays.asList(z, b, unknown, null, a, otherB), recent);
        assertSame("already sorted", sorted, SavedVideos.collections(sorted, row -> row.name));
        Settings.SAVED_COLLECTIONS_AZ.save(false);
        assertSame(recent, SavedVideos.collections(recent, row -> row.name));
    }

    @Test
    public void aPausedOrUnreadablePickerLeavesTheListAlone() {
        Settings.SAVED_COLLECTIONS_AZ.save(true);
        List<String> recent = List.of("Zoo", "Books", "Ants");
        assertSame(recent, SavedVideos.collections(recent, row -> {
            if (row.equals("Ants")) throw new IllegalStateException();
            return row;
        }));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(recent, SavedVideos.collections(recent, row -> row));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame(recent, SavedVideos.collections(recent, row -> row)));
    }

    @Test
    public void nativeSavedPlaysOnlyTheSelectedVideoAfterOptIn() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        ContextWrapper context = new ContextWrapper(activity);
        Object session = new Object();
        Object payload = new Object();
        String saved = "saved::fb_shorts_viewer";
        List<Object> seen = new ArrayList<>();
        SavedVideos.Launcher player = (screen, user, id) -> seen.addAll(List.of(screen, user, id));
        assertFalse(SavedVideos.openSaved(context, session, saved, payload, seenId(seen), player));
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        for (String other : new String[]{"feed::fb_shorts_viewer", "video_home::fb_shorts_viewer",
                "saved_dashboard", "unsaved::fb_shorts_viewer", null}) {
            assertFalse(SavedVideos.openSaved(context, session, other, payload, seenId(seen), player));
        }
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(SavedVideos.openSaved(context, session, saved, payload, seenId(seen), player));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse(SavedVideos.openSaved(context, session, saved, payload, seenId(seen), player)));
        assertTrue("unexpected payload read or player launch", seen.isEmpty());
        assertNull(line());
        assertTrue(SavedVideos.openSaved(context, session, saved, payload, seenId(seen), player));
        assertEquals(List.of(payload, activity, session, "98765"), seen);
        assertTrue(line().contains(SavedVideos.KEPT + " 1"));
    }

    private static java.util.function.Function<Object, String> seenId(List<Object> seen) {
        return payload -> {
            seen.add(payload);
            return "98765";
        };
    }

    @Test
    public void aMissingIdOrFailedLaunchLeavesTheNativeViewerAvailable() {
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        String saved = "saved::fb_shorts_viewer";
        Object source = new Object();
        List<String> launches = new ArrayList<>();
        SavedVideos.Launcher player = (activity, session, id) -> launches.add(id);
        for (String id : new String[]{null, "", "  "}) {
            assertFalse(SavedVideos.openSaved(screen, source, saved, source, p -> id, player));
        }
        assertFalse(SavedVideos.openSaved(screen, source, saved, source, p -> "21", (a, s, id) -> false));
        assertFalse(SavedVideos.openSaved(screen, source, saved, source, p -> "21", (a, s, id) -> {
            throw new IllegalStateException();
        }));
        screen.finish();
        assertFalse(SavedVideos.openSaved(screen, source, saved, source, p -> "21", player));
        assertTrue(launches.isEmpty());
        assertNull(line());
    }

    @Test
    public void savedVideosOpenReelsUntilTheSwitchIsOn() {
        assertFalse("the switch starts on", Settings.SAVED_VIDEOS_IN_PLAYER.defaultValue);
        assertFalse("a saved video stayed in the player with the switch off", SavedVideos.staysInPlayer(SAVED));
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        assertTrue("a saved video still opens Reels with the switch on", SavedVideos.staysInPlayer(SAVED));
        Settings.SAVED_VIDEOS_IN_PLAYER.save(false);
        assertFalse("turning the switch off kept saved videos in the player", SavedVideos.staysInPlayer(SAVED));
    }

    /** The feed, Watch again and the other channels the same ask names are Facebook's to decide. */
    @Test
    public void otherChannelsAreLeftAlone() {
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        for (String channel : new String[]{"vod_newsfeed_unit_end_card_watch_again",
                "vod_newsfeed_unit_end_card_watch_more", "permalink_vod_multi_media_video",
                "group_vod_multi_media_video", "", null}) {
            assertFalse(channel + " stayed in the player", SavedVideos.staysInPlayer(channel));
        }
        assertNull("a channel left alone was counted", line());
    }

    @Test
    public void facebookDecidesWhilePausedOrBeforeTheSettingsAreReady() {
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("a saved video stayed in the player while paused", SavedVideos.staysInPlayer(SAVED));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() ->
                assertFalse("a saved video stayed in the player before the settings were ready",
                        SavedVideos.staysInPlayer(SAVED)));
    }

    @Test
    public void eachKeptVideoIsCounted() {
        Settings.SAVED_VIDEOS_IN_PLAYER.save(true);
        SavedVideos.staysInPlayer(SAVED);
        SavedVideos.staysInPlayer(SAVED);
        String line = line();
        assertNotNull("no " + FamilyNames.REEL_DECLUTTER + " line: " + HookStatus.report(), line);
        assertTrue(line, line.contains(SavedVideos.KEPT + " 2"));
    }

    /** A switch that can't be read leaves Facebook to decide, and the report names the hook. */
    @Test
    public void aSwitchThatCantBeReadLeavesFacebookToDecide() {
        SettingReadsForTests.breakReads(Settings.SAVED_VIDEOS_IN_PLAYER);
        try {
            assertFalse(SavedVideos.staysInPlayer(SAVED));
        } finally {
            SettingReadsForTests.mend(Settings.SAVED_VIDEOS_IN_PLAYER);
        }
        String missing = HookStatus.missing(FamilyNames.REEL_DECLUTTER).toString();
        assertTrue(missing, missing.contains("a working '" + SavedVideos.HOOK + "' hook (it threw "
                + NullPointerException.class.getName() + ")"));
    }

    private static String line() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.REEL_DECLUTTER + ":") && line.contains(SavedVideos.KEPT)) return line;
        }
        return null;
    }
}
