/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.SystemClock;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Keep my place in the stories row (#764): Facebook's own trips back to the start of Home's stories
 * row are held while the switch is on, except for a moment after the person refreshes Home, whose
 * new stories take the row to the start as they always did. Off, paused or before the settings are
 * ready, every trip goes ahead.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoriesRowPlaceTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Why Home's feed loads, by the names Facebook's kept enum has. */
    private enum FeedCause {
        PULL_TO_REFRESH, TAB_CLICK, BADGED_TAB_CLICK, BACK_BUTTON_MANUAL, INITIALIZATION, AUTO_REFRESH, SCROLLING, PREFETCH
    }

    @Before
    public void startClean() {
        HookStatus.clear();
        StoriesRowPlace.forgetForTests();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.KEEP_STORIES_PLACE.resetToDefault();
        StoriesRowPlace.forgetForTests();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.SUGGESTED_STORIES + ":")) return line;
        }
        return null;
    }

    @Test
    public void offTheRowGoesBackToTheStartAsFacebookHasIt() {
        assertFalse("a new switch starts off", Settings.KEEP_STORIES_PLACE.savedValue());
        assertEquals(0, StoriesRowPlace.hold());
    }

    @Test
    public void onEveryTripFacebookMakesOnItsOwnIsHeld() {
        Settings.KEEP_STORIES_PLACE.save(true);
        assertEquals(1, StoriesRowPlace.hold());
        assertEquals("a second story closed", 1, StoriesRowPlace.hold());
        String line = statusLine();
        assertTrue(line, line.startsWith(FamilyNames.SUGGESTED_STORIES + ": invoked 2, 1 found, 0 missing"));
    }

    /** The stories a refresh brings arrive through the same road, so for a moment the trips go ahead. */
    @Test
    public void aRefreshThePersonAsksForTakesTheRowToTheStart() {
        Settings.KEEP_STORIES_PLACE.save(true);
        for (FeedCause cause : Arrays.asList(FeedCause.PULL_TO_REFRESH, FeedCause.TAB_CLICK,
                FeedCause.BADGED_TAB_CLICK, FeedCause.BACK_BUTTON_MANUAL)) {
            StoriesRowPlace.forgetForTests();
            assertEquals(cause.name(), 1, StoriesRowPlace.hold());
            SuggestedStories.feedRequested(cause);
            assertEquals(cause.name(), 0, StoriesRowPlace.hold());
            SystemClock.sleep(StoriesRowPlace.REFRESH_MS - 1);
            assertEquals(cause.name() + ", its stories still arriving", 0, StoriesRowPlace.hold());
            SystemClock.sleep(1);
            assertEquals(cause.name() + ", long done", 1, StoriesRowPlace.hold());
        }
    }

    /** Facebook loads Home on its own as well, and none of those loads is a reason to lose the place. */
    @Test
    public void aLoadFacebookMakesOnItsOwnKeepsThePlace() {
        Settings.KEEP_STORIES_PLACE.save(true);
        for (FeedCause cause : Arrays.asList(FeedCause.INITIALIZATION, FeedCause.AUTO_REFRESH,
                FeedCause.SCROLLING, FeedCause.PREFETCH)) {
            SuggestedStories.feedRequested(cause);
            assertEquals(cause.name(), 1, StoriesRowPlace.hold());
        }
    }

    @Test
    public void pausedOrBeforeTheSettingsAreReadyEveryTripGoesAhead() {
        Settings.KEEP_STORIES_PLACE.save(true);
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{HushfacebookPause.Reason.SWITCH,
                HushfacebookPause.Reason.CRASH_LOOP, HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            assertEquals("paused by " + why, 0, StoriesRowPlace.hold());
            PauseForTests.resume();
            assertEquals(1, StoriesRowPlace.hold());
        }
        SettingsContextRule.withoutContext(() -> assertEquals(0, StoriesRowPlace.hold()));
        assertEquals(1, StoriesRowPlace.hold());
    }
}
