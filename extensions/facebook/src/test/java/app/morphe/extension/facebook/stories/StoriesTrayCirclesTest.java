/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.stories;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Outline;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;

import app.morphe.extension.facebook.navigation.CenteredFeed;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.stories.SuggestedStoriesForTests.Bucket;
import app.morphe.extension.shared.SettingsContextRule;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoriesTrayCirclesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void startClean() {
        StoriesTrayCircles.forgetForTests();
        Settings.STORIES_TRAY_CIRCLES.save(true);
        Settings.STORIES_TRAY_SIZE.save("");
    }

    @After
    public void restore() {
        Settings.STORIES_TRAY_CIRCLES.resetToDefault();
        Settings.STORIES_TRAY_SIZE.resetToDefault();
        StoriesTrayCircles.forgetForTests();
    }

    @Test
    public void aTileInTheStoriesRowComesOutRoundAtTheChosenSize() {
        Settings.STORIES_TRAY_SIZE.save("80");
        View tile = StoriesTrayCirclesForTests.tileInRow(StoriesTrayCirclesForTests.TRAY);
        float density = tile.getResources().getDisplayMetrics().density;
        assertTrue(tile.getClipToOutline());
        assertEquals(Math.min(1f, 80 * density / 332f), tile.getScaleX(), 0.001f);
        assertEquals(tile.getScaleX(), tile.getScaleY(), 0f);
        assertEquals(166f, tile.getPivotX(), 0.01f);
        assertEquals(317f, tile.getPivotY(), 0.01f);
    }

    @Test
    public void theCircleIsCutFromTheCardNotTheWiderTile() {
        Settings.STORIES_TRAY_SIZE.save("80");
        ViewGroup tile = StoriesTrayCirclesForTests.tileWithCard();
        float density = tile.getResources().getDisplayMetrics().density;
        Outline outline = new Outline();
        tile.getOutlineProvider().getOutline(tile, outline);
        Rect circle = new Rect();
        assertTrue("the outline is a circle", outline.getRect(circle));
        // The card is 320 by 590 at 6, 23: the circle is 320 across, inside the card's sides.
        assertEquals(new Rect(6, 158, 326, 478), circle);
        assertEquals(Math.min(1f, 80 * density / 320f), tile.getScaleX(), 0.001f);
        assertEquals(166f, tile.getPivotX(), 0.01f);
        assertEquals(318f, tile.getPivotY(), 0.01f);
    }

    @Test
    public void tilesComeOutOneCircleWideAndTall() {
        Settings.STORIES_TRAY_SIZE.save("80");
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        float density = context.getResources().getDisplayMetrics().density;
        assertEquals(Math.round(80 * density), StoriesTrayCircles.tileWidth(context, 320));
        // Facebook's tiles are about 1.84 times as tall as wide: a round tile is square, so the row loses its blank band.
        assertEquals(203, StoriesTrayCircles.tileHeight(203, 374));
    }

    @Test
    public void switchedOffTilesKeepFacebooksSize() {
        Settings.STORIES_TRAY_CIRCLES.save(false);
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        assertEquals(320, StoriesTrayCircles.tileWidth(context, 320));
        assertEquals(590, StoriesTrayCircles.tileHeight(320, 590));
        assertEquals(320, StoriesTrayCircles.tileWidth(null, 320));
    }

    /**
     * #680 on a Xiaomi Pad 8: with the feed centered, Facebook still sized the tiles from the whole
     * window's width, so they came out far bigger than the column holds well, and bigger again with
     * the tablet on its side. They're sized for a 600 dp screen now, the same either way up.
     */
    @Test
    @Config(qualifiers = "w1000dp-h1400dp-mdpi")
    public void withTheFeedCenteredATabletsTilesAreSizedForA600DpScreen() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        CenteredFeed.watch(context);
        Settings.STORIES_TRAY_CIRCLES.save(false);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        try {
            assertEquals("a 1000 dp window", 180, StoriesTrayCircles.tileWidth(context, 300));
            Settings.STORIES_TRAY_CIRCLES.save(true);
            assertEquals("Round stories tray still wins", StoriesTrayCircles.DEFAULT_DP, StoriesTrayCircles.tileWidth(context, 300));
            Settings.STORIES_TRAY_CIRCLES.save(false);
            Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
            assertEquals("the feed not centered", 300, StoriesTrayCircles.tileWidth(context, 300));
        } finally {
            Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        }
    }

    @Test
    @Config(qualifiers = "w1600dp-h1000dp-mdpi")
    public void onItsSideATabletsTilesKeepTheirSize() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        CenteredFeed.watch(context);
        Settings.STORIES_TRAY_CIRCLES.save(false);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        try {
            assertEquals("Facebook's 480 for a 1600 dp window", 180, StoriesTrayCircles.tileWidth(context, 480));
        } finally {
            Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    public void aPhoneUprightKeepsFacebooksTileWithTheFeedCentered() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        CenteredFeed.watch(context);
        Settings.STORIES_TRAY_CIRCLES.save(false);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        try {
            assertEquals(330, StoriesTrayCircles.tileWidth(context, 330));
        } finally {
            Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        }
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    public void aPhoneOnItsSideKeepsFacebooksTileWithTheFeedCentered() {
        android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
        CenteredFeed.watch(context);
        Settings.STORIES_TRAY_CIRCLES.save(false);
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
        try {
            assertEquals(330, StoriesTrayCircles.tileWidth(context, 330));
        } finally {
            Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        }
    }

    @Test
    public void anotherListIsLeftAlone() {
        View tile = StoriesTrayCirclesForTests.tileInRow(7);
        assertFalse(tile.getClipToOutline());
        assertEquals(1f, tile.getScaleX(), 0f);
    }

    @Test
    public void switchedOffTheRowIsUnchanged() {
        Settings.STORIES_TRAY_CIRCLES.save(false);
        View tile = StoriesTrayCirclesForTests.tileInRow(StoriesTrayCirclesForTests.TRAY);
        assertFalse(tile.getClipToOutline());
        assertEquals(1f, tile.getScaleX(), 0f);
    }

    @Test
    public void sizesStayInRange() {
        assertEquals(StoriesTrayCircles.DEFAULT_DP, StoriesTrayCircles.diameterDp(""));
        assertEquals(StoriesTrayCircles.DEFAULT_DP, StoriesTrayCircles.diameterDp(null));
        assertEquals(StoriesTrayCircles.DEFAULT_DP, StoriesTrayCircles.diameterDp("abc"));
        assertEquals(StoriesTrayCircles.MIN_DP, StoriesTrayCircles.diameterDp("5"));
        assertEquals(StoriesTrayCircles.MAX_DP, StoriesTrayCircles.diameterDp("999"));
        assertEquals(64, StoriesTrayCircles.diameterDp(" 64 "));
        assertEquals(1f, StoriesTrayCircles.scale(500, 332), 0f);
        assertEquals(0.5f, StoriesTrayCircles.scale(100, 200), 0f);
        assertEquals(1f, StoriesTrayCircles.scale(100, 0), 0f);
    }

    /**
     * Gray out watched stories (#666): the view a tile reads its story out with comes out faded and
     * gray when the tray said you watched that story, by the longest name its label holds, and a
     * recycled tile showing one you haven't gets Facebook's look back on its next layout. The tile
     * keeps its own alpha, which the list's add animation sets, and Round stories tray stays off.
     */
    @Test
    public void aWatchedStorysTileComesOutFadedAndGrayAndAnUnwatchedOneAsFacebookDrewIt() {
        Settings.STORIES_TRAY_CIRCLES.save(false);
        Settings.GRAY_WATCHED_STORIES.save(true);
        try {
            SuggestedStoriesForTests.keptBuckets(Arrays.asList(
                    new Bucket(false, null).ownedBy("User").named("Kate"),
                    new Bucket(false, null).ownedBy("User").named("Kate Smith").watched()));

            ViewGroup watched = StoriesTrayCirclesForTests.labelledTile("Open Kate Smith's story again, story");
            View label = watched.getChildAt(0);
            assertEquals(StoriesTrayCircles.GRAY_ALPHA, label.getAlpha(), 0f);
            assertEquals(View.LAYER_TYPE_HARDWARE, label.getLayerType());
            assertEquals("the tile keeps the alpha the list sets", 1f, watched.getAlpha(), 0f);
            assertFalse("Round stories tray is off", watched.getClipToOutline());
            assertEquals(1f, watched.getScaleX(), 0f);

            ViewGroup fresh = StoriesTrayCirclesForTests.labelledTile("Open Kate's story, unseen story");
            assertEquals(1f, fresh.getChildAt(0).getAlpha(), 0f);
            assertEquals(View.LAYER_TYPE_NONE, fresh.getChildAt(0).getLayerType());

            // Recycled for Kate's story, the tile is drawn as Facebook does on its next layout.
            label.setContentDescription("Open Kate's story, unseen story");
            watched.layout(0, 0, 332, 636);
            assertEquals(1f, label.getAlpha(), 0f);
            assertEquals(View.LAYER_TYPE_NONE, label.getLayerType());
            // And back for Kate Smith's.
            label.setContentDescription("Open Kate Smith's story again, story");
            watched.layout(0, 0, 332, 635);
            assertEquals(StoriesTrayCircles.GRAY_ALPHA, label.getAlpha(), 0f);
        } finally {
            Settings.GRAY_WATCHED_STORIES.resetToDefault();
            SuggestedStories.forgetTileNamesForTests();
        }
    }

    /** Switched off after the tray came in, a watched story's tile is drawn as Facebook does, rounded or not. */
    @Test
    public void grayOutSwitchedOffLeavesTheTileAlone() {
        Settings.GRAY_WATCHED_STORIES.save(true);
        try {
            SuggestedStoriesForTests.keptBuckets(Arrays.asList(new Bucket(false, null).ownedBy("User").named("Kate Smith").watched()));
            Settings.GRAY_WATCHED_STORIES.save(false);
            ViewGroup tile = StoriesTrayCirclesForTests.labelledTile("Open Kate Smith's story again, story");
            assertEquals(1f, tile.getChildAt(0).getAlpha(), 0f);
            assertEquals(View.LAYER_TYPE_NONE, tile.getChildAt(0).getLayerType());
            assertTrue("Round stories tray still rounds it", tile.getClipToOutline());
        } finally {
            Settings.GRAY_WATCHED_STORIES.resetToDefault();
            SuggestedStories.forgetTileNamesForTests();
        }
    }

    @Test
    public void aTileIsNotGivenTwoListeners() {
        View tile = StoriesTrayCirclesForTests.tileInRow(StoriesTrayCirclesForTests.TRAY);
        tile.layout(0, 0, 300, 600);
        tile.layout(0, 0, 332, 635);
        assertTrue(tile.getClipToOutline());
    }
}
