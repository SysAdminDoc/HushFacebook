/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.facebook.reels.FollowedReelsForTests.FollowStatus;
import app.morphe.extension.facebook.reels.ReelLanguagesTest.Reel;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide reels with few likes on the Reels tab (#693): on, a reel whose story has fewer likes than the
 * Fewest likes row comes off its page, 100 when the row is blank. A reel whose story carries no like
 * count, or one with no story, stays, each counted under why. Off or paused, the tab is stock.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelLikesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Each story's like count; a story missing here carries none. */
    private final Map<Object, Long> likes = new IdentityHashMap<>();

    private final ReelWords.Readers readers = new ReelWords.Readers(
            story -> { throw new AssertionError("the language rule is off"); },
            story -> { throw new AssertionError("the words rule is off"); },
            story -> { throw new AssertionError("the link rule is off"); },
            story -> likes.getOrDefault(story, -1L));

    @Before
    public void viewers() {
        // A player another test opened would keep the next page's first reel.
        FollowedReels.forgetViewers();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_FEW_LIKE_REELS.resetToDefault();
        Settings.REEL_LIKE_FLOOR.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private Reel reel(long count) {
        Reel reel = new Reel(FollowStatus.CAN_SUBSCRIBE);
        if (count >= 0) likes.put(reel.story, count);
        return reel;
    }

    private Collection<?> filter(Collection<?> page) {
        return FollowedReels.followedOnly(page, FollowedReelsForTests.MODEL, FollowedReelsForTests.STATUSES,
                readers, FollowedReels.PAGES_ROUTE);
    }

    private static String line(String route) {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(route + ": ")) return line;
        }
        return null;
    }

    /** Off, which is how it ships, every reel stays and no like count is read. */
    @Test
    public void offEveryReelStays() {
        assertFalse(Settings.HIDE_FEW_LIKE_REELS.defaultValue);
        List<Object> page = Arrays.asList(reel(3), reel(5000));

        assertSame(page, filter(page));
        assertEquals(null, line(ReelLikes.ROUTE));
    }

    /** On with the row blank, reels under 100 likes go; 100 and more, a reel with no count and a card stay. */
    @Test
    public void onReelsUnderTheFloorComeOff() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        Reel none = reel(0);
        Reel few = reel(99);
        Reel enough = reel(100);
        Reel many = reel(25_000);
        Reel unknown = reel(-1);
        Object card = new Object();

        Collection<?> kept = filter(Arrays.asList(none, few, enough, many, unknown, card));

        assertEquals(Arrays.asList(enough, many, unknown, card), new ArrayList<>(kept));
        String reels = line(ReelLikes.ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), reels);
        assertTrue(reels, reels.contains("Removed: " + ReelLikes.FEW + " 2"));
        assertTrue(reels, reels.contains(ReelLikes.ENOUGH + " 2"));
        assertTrue(reels, reels.contains(ReelLikes.NO_COUNT + " 1"));
        assertTrue(reels, reels.contains(ReelLanguages.NO_STORY + " 1"));
        String pages = line(FollowedReels.PAGES_ROUTE);
        assertNotNull(FeedFilterCounters.report().toString(), pages);
        assertTrue(pages, pages.contains(FollowedReels.FEW_LIKES_REASON + " 2"));
    }

    /** The Fewest likes row sets the floor. */
    @Test
    public void theFewestLikesRowSetsTheFloor() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        Settings.REEL_LIKE_FLOOR.save("1000");
        Reel under = reel(999);
        Reel at = reel(1000);
        Reel over = reel(1200);

        assertEquals(Arrays.asList(at, over), new ArrayList<>(filter(Arrays.asList(under, at, over))));
    }

    /** Blank, zero, too long or not a number reads as 100; anything from 1 to 999,999 is taken as typed. */
    @Test
    public void theFloorReadsDigitsFromOneTo999999() {
        assertEquals(100, ReelLikes.floor(""));
        assertEquals(100, ReelLikes.floor(null));
        assertEquals(100, ReelLikes.floor("0"));
        assertEquals(100, ReelLikes.floor("1000000"));
        assertEquals(100, ReelLikes.floor("5k"));
        assertEquals(1, ReelLikes.floor("1"));
        assertEquals(250, ReelLikes.floor(" 250 "));
        assertEquals(1000, ReelLikes.floor("1000"));
        assertEquals(999_999, ReelLikes.floor("999999"));
    }

    /** Paused, the switch reads off and the tab is stock. */
    @Test
    public void pausedEveryReelStays() {
        Settings.HIDE_FEW_LIKE_REELS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<Object> page = Arrays.asList(reel(1), reel(2));

        assertSame(page, filter(page));
    }
}
