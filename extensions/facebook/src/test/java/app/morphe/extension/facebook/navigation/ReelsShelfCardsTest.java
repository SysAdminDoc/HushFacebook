/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.navigation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * The Home feed's Reels shelf on a big screen (#531, #680): Facebook 589 sizes the shelf's cards
 * from the screen's width in dp, two and a quarter across less 12 dp of padding and 8 dp per gap,
 * each 16 by 9 tall. With the feed centered on a tablet or an unfolded phone, the width it gets is
 * a phone's, so the cards are a phone's. A phone, upright or on its side, keeps Facebook's width,
 * and so does a tablet with the switch off. The display decides, not the window, so a tablet in
 * split screen keeps a phone's cards too.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ReelsShelfCardsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private Context context;

    @Before
    public void start() {
        context = RuntimeEnvironment.getApplication();
        CenteredFeed.watch(context);
        HookStatus.clear();
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(true);
    }

    @After
    public void restore() {
        Settings.CENTER_FEED_ON_BIG_SCREENS.resetToDefault();
        HookStatus.clear();
    }

    /** A shelf card's width in dp, as 589 works it out from a shelf [width] dp wide with two and a quarter cards across. */
    private static float cardWidth(int width) {
        return (width - 12 - 8 * 2) / 2.25f;
    }

    /** A shelf card's height in dp: 16 by 9 tall. */
    private static float cardHeight(int width) {
        return cardWidth(width) / 0.5625f;
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.BOTTOM_TAB_BAR + ":")) return line;
        }
        return "";
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-xxhdpi")
    public void aPhoneUprightKeepsFacebooksWidth() {
        assertEquals(411, CenteredFeed.shelfWidth(context, 411));
        // A smaller display size makes a phone wider in dp, and it still keeps its own cards.
        assertEquals(480, CenteredFeed.shelfWidth(context, 480));
        assertFalse(statusLine(), statusLine().contains(CenteredFeed.SHELF_AS_ON_A_PHONE));
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    public void aPhoneOnItsSideKeepsFacebooksWidth() {
        assertEquals(891, CenteredFeed.shelfWidth(context, 891));
    }

    /**
     * The Xiaomi Pad 8 in #531 is 2136 pixels across upright. At density 2 Facebook's helper makes
     * that 1068 dp, and its cards came out 462 by 822 dp, half the screen's height for one card.
     */
    @Test
    @Config(qualifiers = "w1068dp-h1600dp-xhdpi")
    public void theReportersTabletUprightGetsAPhonesCards() {
        int width = Math.round(2136 / context.getResources().getDisplayMetrics().density);
        assertEquals(1068, width);
        assertEquals(462.2f, cardWidth(width), 0.1f);
        int sized = CenteredFeed.shelfWidth(context, width);
        assertEquals(CenteredFeed.SHELF_PHONE_DP, sized);
        assertEquals("a phone's card", cardWidth(411), cardWidth(sized), 0.01f);
        assertEquals(170.2f, cardWidth(sized), 0.1f);
        assertEquals(302.6f, cardHeight(sized), 0.1f);
        assertTrue(statusLine(), statusLine().contains(CenteredFeed.SHELF_AS_ON_A_PHONE + " 1"));
    }

    /** On its side Facebook's card was 1242 dp tall in a window 1068 dp tall, so its bottom never showed. */
    @Test
    @Config(qualifiers = "w1600dp-h1068dp-xhdpi")
    public void theTabletOnItsSideGetsCardsThatFitTheWindow() {
        assertTrue("Facebook's card ran past the window", cardHeight(1600) > 1068);
        int sized = CenteredFeed.shelfWidth(context, 1600);
        assertEquals(CenteredFeed.SHELF_PHONE_DP, sized);
        assertTrue("a phone's card fits", cardHeight(sized) < 1068 / 2f);
    }

    /**
     * Split screen on the same tablet: side by side each app gets about 534 dp of its width, and
     * one above the other on its side about 1600 by 530. The display is still the tablet's.
     */
    @Test
    @Config(qualifiers = "w1068dp-h1600dp-xhdpi")
    public void aTabletInSplitScreenKeepsAPhonesCards() {
        assertEquals("side by side", 411, CenteredFeed.shelfWidth(context, 534));
        assertEquals("one above the other, on its side", 411, CenteredFeed.shelfWidth(context, 1600));
        assertEquals("a window narrower than a phone", 400, CenteredFeed.shelfWidth(context, 400));
        assertEquals("on its side, one above the other", 411, CenteredFeed.shelfWidthOn(1600, 1068));
        assertEquals("a phone in split screen", 891, CenteredFeed.shelfWidthOn(891, 411));
        assertEquals("an unfolded phone", 411, CenteredFeed.shelfWidthOn(673, 673));
    }

    @Test
    @Config(qualifiers = "w1068dp-h1600dp-xhdpi")
    public void switchedOffATabletKeepsFacebooksWidth() {
        Settings.CENTER_FEED_ON_BIG_SCREENS.save(false);
        assertEquals(1068, CenteredFeed.shelfWidth(context, 1068));
        assertEquals(1068, CenteredFeed.shelfWidth(null, 1068));
    }
}
