/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.app.Activity;
import android.preference.Preference;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.PauseForTests;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
@SuppressWarnings("deprecation")
public class SettingsSearchIndexTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();
    private ActivityController<Activity> controller;
    private HushfacebookPreferenceFragment page;
    private Preference row;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PauseForTests.resume();
        controller = Robolectric.buildActivity(Activity.class).setup();
        page = SettingsL10nTest.pageOf(SettingsL10nTest.show(controller.get()));
        row = page.findPreference(Settings.TAP_TO_PLAY.key);
        assertNotNull(row);
    }

    @After public void close() {
        controller.close();
        ShadowLooper.idleMainLooper();
        PatchFamily.inBuildForTests = null;
        ScreenColors.shown = null;
        PauseForTests.resume();
    }

    @Test public void anAbsentSummaryDoesntBecomeASearchTerm() {
        row.setTitle("Résumé discovery");
        row.setSummary(null);
        page.navigation.search("null");
        assertFalse(containsRow());
        page.navigation.search("playback RESUME discovery");
        assertTrue("the category and accented title still match", containsRow());
    }

    @Test public void anAbsentTitleDoesntHideTheSummaryOrBecomeASearchTerm() {
        row.setTitle(null);
        row.setSummary("Résumé discovery");
        page.navigation.search("resume discovery");
        assertTrue(containsRow());
        page.navigation.search("null");
        assertFalse(containsRow());
    }

    /** Search can list No time limit without the switch it works under above it, so the row names it (#130). */
    @Test public void aGreyedChildNamesItsSwitchInSearch() {
        Preference noLimit = page.findPreference(Settings.RETURN_REFRESH_NO_LIMIT.key);
        assertNotNull(noLimit);
        row = noLimit;
        page.navigation.search("no time limit");
        assertTrue(containsRow());
        assertFalse("No time limit is open in search with its switch off", noLimit.isEnabled());
        assertTrue("the search result doesn't name the switch: " + noLimit.getSummary(),
                String.valueOf(noLimit.getSummary()).contains(SwitchLabels.title(Settings.BLOCK_RETURN_REFRESH)));
    }

    /**
     * What people type for the two things #681 asked for finds them: the Reels tab some accounts call
     * Video, and a feed video that plays one at a time with nothing after it.
     */
    @Test public void theReelsTabAndOneVideoAtATimeAreFoundByTheWordsPeopleUse() {
        row = page.findPreference(Settings.HIDE_REELS_TAB.key);
        assertNotNull(row);
        for (String words : new String[] {"reels tab", "hide reels", "video tab"}) {
            page.navigation.search(words);
            assertTrue("\"" + words + "\" didn't find Hide the Reels tab", containsRow());
        }
        row = page.findPreference(Settings.FEED_VIDEOS_ALONE.key);
        assertNotNull(row);
        for (String words : new String[] {"one video at a time", "up next", "scroll"}) {
            page.navigation.search(words);
            assertTrue("\"" + words + "\" didn't find Open feed videos on their own", containsRow());
        }
    }

    /**
     * A Reddit user asked how to remove "the comment bar below Reels/Watch" and couldn't find the
     * switch by its name in the settings (2026-12-04). Each word they might type finds it.
     */
    @Test public void theVideoCommentBoxIsFoundAsTheCommentBarOrComposer() {
        row = page.findPreference(Settings.HIDE_VIDEO_COMMENT_COMPOSER.key);
        assertNotNull(row);
        for (String words : new String[] {"comment bar", "bar", "composer", "video comment"}) {
            page.navigation.search(words);
            assertTrue("\"" + words + "\" didn't find Hide the video comment box", containsRow());
        }
    }

    /**
     * The nouns in the last 30 days of issue titles (the 200 newest issues, 2026-11-14 to 2026-12-07)
     * that found nothing, each beside the row it names. A noun for something no row does (spoof,
     * overlap, tampermonkey, cold start, audio delay, interactions, sharpened, injected, completed,
     * multi-media) is left out, since a search for it should say there's nothing.
     */
    @Test public void theNounsFromRecentIssueTitlesFindTheRowsTheyName() {
        Object[][] nouns = {
                {"recents", Settings.APP_ICON_IN_RECENTS.key},
                {"gradient", "Top bar second color"},
                {"anonymity", Settings.VIEW_STORIES_ANONYMOUSLY.key},
                {"subscription", Settings.HIDE_META_VERIFIED_UPSELLS.key},
                {"subscriptions", "Menu tiles to hide"},
                {"seekbar", Settings.FEED_VIDEO_SEEK_BAR.key},
                {"seekbar", Settings.STORY_SEEK_BAR.key},
                {"timestamp", Settings.FEED_VIDEO_SEEK_BAR_TIMES.key},
                {"smileys", "Emoji font file"},
                {"hamburger", "Menu tiles to hide"},
                {"confirmation", Settings.ASK_BEFORE_DOWNLOAD.key},
                {"confirm", Settings.ASK_BEFORE_REACTING_TO_STORIES.key},
                {"trash", FavoriteSwitchesScreen.ROW},
                {"bulgarian", "Settings language"},
                {"french", "Settings language"},
                {"rewatch", Settings.LOOP_STORIES.key},
                {"lift", Settings.FEED_VIDEO_SEEK_BAR_FLAT_DRAG.key},
                {"grey", Settings.GRAY_WATCHED_STORIES.key},
                {"criteria", Settings.HIDE_FEW_LIKE_REELS.key},
                {"minimum", Settings.HIDE_FEW_LIKE_REELS.key},
                {"unfollowed", Settings.HIDE_GROUP_POSTS_NOT_JOINED.key},
                {"fullscreen", Settings.FEED_VIDEO_TAP_SHOWS_PAUSE.key},
                {"viewer", Settings.FEED_VIDEO_TAP_SHOWS_PAUSE.key},
                {"bio", Settings.SELECT_HELD_TEXT.key},
        };
        List<String> missed = new ArrayList<>();
        for (Object[] noun : nouns) {
            String typed = (String) noun[0];
            String wanted = (String) noun[1];
            page.navigation.search(typed);
            if (!found(wanted)) missed.add(typed + " -> " + wanted);
        }
        assertTrue("found nothing they name: " + missed, missed.isEmpty());
    }

    /**
     * #690 asked for a tray of friends' stories only, without the Pages', which Hide stories from
     * Pages already does. What they'd type for it finds that switch.
     */
    @Test public void friendsStoriesOnlyFindsHideStoriesFromPages() {
        row = page.findPreference(Settings.HIDE_PAGE_STORIES.key);
        assertNotNull(row);
        for (String words : new String[] {"friends stories", "only friends", "stories from friends", "friend"}) {
            page.navigation.search(words);
            assertTrue("\"" + words + "\" didn't find Hide stories from Pages", containsRow());
        }
    }

    /** Whether the results hold the row keyed or titled [wanted]. */
    private boolean found(String wanted) {
        for (int i = 0; i < page.navigation.getCount(); i++) {
            Preference item = page.navigation.getItem(i);
            if (wanted.equals(item.getKey()) || wanted.contentEquals(String.valueOf(item.getTitle()))) return true;
        }
        return false;
    }

    private boolean containsRow() {
        for (int i = 0; i < page.navigation.getCount(); i++) {
            if (page.navigation.getItem(i) == row) return true;
        }
        return false;
    }
}
