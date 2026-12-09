/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.theme;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.content.res.Resources;
import android.content.res.loader.ResourcesLoader;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Issue #704: the AMOLED black theme has a switch, so going back to Facebook's own dark gray needs no
 * new patch. Off, every route answers the colour Facebook gave it, route three's fields hold
 * Facebook's greys, and the resources route two wrote over take Facebook's colours back as Facebook
 * starts. The Light background color row keeps working either way.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class AmoledSwitchTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int BLACK = 0xFF000000;
    private static final int CREAM = 0xFFFFF8E7;
    private static final int ROUTE_TWO_ID = 0x7f060002;
    private static final AmoledResources.LoaderMaker MAKER = AmoledResources.maker;
    private final ResourcesLoader loader = new ResourcesLoader();

    /** Stands in for AmoledTheme once the patch has added route three's fields, each holding the patch's colour. */
    static final class Greys {
        public static volatile int GREY_FF242526 = BLACK;
        public static volatile long GREY_WIDE_FF1D1B20 = BLACK;
        public static volatile int GREY_NOTACOLOUR = BLACK;
        public static volatile int OTHER = 7;
    }

    @Before
    public void inTheBuild() {
        AmoledSwitch.forgetForTests();
        AmoledSwitch.inBuildForTests = true;
        AmoledTheme.useBackground(BLACK);
        AmoledTheme.useRouteTwo(Integer.toHexString(ROUTE_TWO_ID) + "=ff242526");
        DarkMode.answer(true);
    }

    @After
    public void restore() {
        AccentResources.onAssets(RuntimeEnvironment.getApplication().getResources()).removeLoaders(loader);
        AmoledResources.useOriginals(null);
        AmoledResources.useTable(null);
        AmoledResources.maker = MAKER;
        PauseForTests.resume();
        Settings.AMOLED_BLACK.resetToDefault();
        Settings.AMOLED_FLAT_CARDS.resetToDefault();
        Settings.AMOLED_FEED_GAPS.resetToDefault();
        Settings.AMOLED_LIGHT_BACKGROUND.resetToDefault();
        AmoledTheme.useLight(0);
        AmoledTheme.useBackground(BLACK);
        AmoledTheme.useRouteTwo(AmoledTheme.routeTwoColours());
        AmoledSwitch.forgetForTests();
        DarkMode.answer(true);
    }

    private static void switchOff() {
        Settings.AMOLED_BLACK.save(false);
        AmoledSwitch.forgetForTests();
        AmoledSwitch.inBuildForTests = true;
    }

    /** Each route with a colour the theme takes when it's on, so an answer left alone means the switch did it. */
    private static Map<String, Integer> given() {
        Map<String, Integer> given = new LinkedHashMap<>();
        given.put("page", 0xFF18191A);
        given.put("card", 0xFF333334);
        given.put("server colour", 0xFF252728);
        given.put("Flex banner", 0xFF242526);
        given.put("dark branch", 0xFF333334);
        given.put("status bar", 0xFF252728);
        given.put("navigation bar", 0xFF252728);
        given.put("route two's black read back", BLACK);
        given.put("reaction pile", 0xFFFFFFFF);
        return given;
    }

    private static Map<String, IntSupplier> routes() {
        Map<String, IntSupplier> routes = new LinkedHashMap<>();
        routes.put("page", () -> AmoledTheme.apply(0xFF18191A, AmoledThemeTest.Token.WASH));
        routes.put("card", () -> AmoledTheme.apply(0xFF333334, AmoledThemeTest.Token.CARD_BACKGROUND));
        routes.put("server colour", () -> AmoledTheme.parseColor("#252728"));
        routes.put("Flex banner", () -> AmoledTheme.flexBanner(0xFF242526));
        routes.put("dark branch", () -> AmoledTheme.darkBranch(0xFF333334));
        routes.put("status bar", () -> AmoledTheme.statusBar(0xFF252728, true));
        routes.put("navigation bar", () -> AmoledTheme.navigationBar(0xFF252728, true));
        routes.put("route two's black read back", () -> AmoledTheme.resourceColour(BLACK, ROUTE_TWO_ID));
        routes.put("reaction pile", () -> ReactionRing.pile(0xFFFFFFFF));
        return routes;
    }

    @Test
    public void switchedOffEveryRouteAnswersFacebooksColour() {
        Settings.AMOLED_FLAT_CARDS.save(true);
        Map<String, Integer> given = given();
        for (Map.Entry<String, IntSupplier> route : routes().entrySet()) {
            if (route.getKey().startsWith("route two")) continue;
            assertNotEquals(route.getKey() + " is a colour the theme takes when it's on", given.get(route.getKey()).intValue(),
                    route.getValue().getAsInt());
        }
        assertEquals("on, route two's black stands in dark mode", BLACK, AmoledTheme.resourceColour(BLACK, ROUTE_TWO_ID));
        assertTrue(AmoledTheme.ownsWithoutToken(0xFF252728));

        switchOff();
        for (Map.Entry<String, IntSupplier> route : routes().entrySet()) {
            int expected = route.getKey().startsWith("route two") ? 0xFF242526 : given.get(route.getKey());
            assertEquals(route.getKey() + " kept AMOLED's colour with the switch off", expected, route.getValue().getAsInt());
        }
        assertFalse(AmoledTheme.ownsWithoutToken(0xFF252728));
    }

    /** Lines between posts sit on the black page, so they go with the theme. */
    @Test
    public void switchedOffTheLinesBetweenPostsGoToo() {
        Settings.AMOLED_FEED_GAPS.save(true);
        assertTrue(FeedGaps.on());
        switchOff();
        assertFalse(FeedGaps.on());
    }

    /** The Light background color row is light mode's, which the switch never touches. */
    @Test
    public void switchedOffTheLightRowStillWorks() {
        switchOff();
        Settings.AMOLED_LIGHT_BACKGROUND.save("#FFF8E7");
        AmoledTheme.load();
        DarkMode.answer(false);
        assertEquals(CREAM, AmoledTheme.apply(0xFFFFFFFF, AmoledThemeTest.Token.CARD_BACKGROUND));
        assertEquals("light mode's own grey, as before", 0xFF242526, AmoledTheme.resourceColour(BLACK, ROUTE_TWO_ID));
    }

    /** One answer per start: the routes and the resources taken as Facebook started have to agree. */
    @Test
    public void theSwitchIsReadOncePerStart() {
        assertTrue(AmoledSwitch.switchedOn());
        Settings.AMOLED_BLACK.save(false);
        assertTrue("a change waits for the restart", AmoledSwitch.switchedOn());
        AmoledSwitch.forgetForTests();
        assertFalse(AmoledSwitch.switchedOn());
    }

    /** The theme stays in while paused, as it did before it had a switch: a pause reads the saved choice. */
    @Test
    public void pausedTheSavedChoiceStands() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        AmoledSwitch.forgetForTests();
        assertTrue(AmoledSwitch.switchedOn());
        Settings.AMOLED_BLACK.save(false);
        AmoledSwitch.forgetForTests();
        assertFalse(AmoledSwitch.switchedOn());
    }

    /** Before the settings are ready it reads on, as the patch's resources and code are, and keeps no answer. */
    @Test
    public void untilTheSettingsAreReadyItReadsOnAndKeepsNoAnswer() {
        Settings.AMOLED_BLACK.save(false);
        AmoledSwitch.forgetForTests();
        SettingsContextRule.withoutContext(() -> assertTrue(AmoledSwitch.switchedOn()));
        assertFalse("read once they're ready", AmoledSwitch.switchedOn());
    }

    /** Material You recolours AMOLED's greys and hides the switch, so it keeps AMOLED on. */
    @Test
    public void materialYouKeepsItOn() {
        Settings.AMOLED_BLACK.save(false);
        AmoledSwitch.forgetForTests();
        MaterialYouSwitch.forgetForTests();
        MaterialYouSwitch.inBuildForTests = true;
        try {
            assertTrue(AmoledSwitch.switchedOn());
        } finally {
            MaterialYouSwitch.forgetForTests();
        }
    }

    /**
     * Route three's fields, one for each grey the patch found in code: the row's colour while it's
     * on, and the grey each one's name gives once it's off. A long holds it as const-wide/32 did.
     */
    @Test
    public void routeThreesFieldsHoldTheRowsColourOrFacebooksGrey() {
        int navy = 0xFF0D1117;
        assertEquals(2, AmoledTheme.setGreys(Greys.class, navy, false));
        assertEquals(navy, Greys.GREY_FF242526);
        assertEquals((long) navy, Greys.GREY_WIDE_FF1D1B20);

        assertEquals(2, AmoledTheme.setGreys(Greys.class, 0, true));
        assertEquals(0xFF242526, Greys.GREY_FF242526);
        assertEquals((long) 0xFF1D1B20, Greys.GREY_WIDE_FF1D1B20);
        assertEquals("a name that isn't a colour is left", BLACK, Greys.GREY_NOTACOLOUR);
        assertEquals(7, Greys.OTHER);
    }

    /** The patch's list of Facebook's colours where route two wrote, read sorted, an unreadable entry left out. */
    @Test
    public void theOriginalsAreReadSortedAndAnUnreadableEntryIsLeftOut() {
        int[][] originals = AmoledResources.parseOriginals(
                "7f060010=ff3a3b3c;7f060002=ff242526/ff18191a;zz=ff000000;7f060005=ff000000/x;7f060006=p");
        assertArrayEquals(new int[] {0x7f060002, 0x7f060010}, originals[0]);
        assertArrayEquals(new int[] {0xFF242526, 0xFF3A3B3C}, originals[1]);
        assertArrayEquals(new int[] {0xFF18191A, 0}, originals[2]);
        assertArrayEquals(new int[] {1, 0}, originals[3]);
        assertEquals(0, AmoledResources.parseOriginals(null)[0].length);
    }

    /**
     * Switched off, the application's resources take Facebook's colours back as Facebook starts,
     * by default and at night, where route two wrote the patch's colour.
     */
    @Test
    public void switchedOffTheResourcesTakeFacebooksColoursBackAsFacebookStarts() throws Exception {
        AmoledResources.useOriginals("7f060002=ff242526/ff18191a;7f060010=ff3a3b3c");
        byte[][] made = new byte[1][];
        AmoledResources.maker = table -> {
            made[0] = table;
            return loader;
        };
        Resources application = RuntimeEnvironment.getApplication().getResources();
        AmoledTheme.load();
        assertFalse("on, nothing to put back", loaders(application).contains(loader));

        switchOff();
        AmoledTheme.load();
        assertTrue(loaders(application).contains(loader));
        assertArrayEquals(ColourTable.write(RuntimeEnvironment.getApplication().getPackageName(),
                new int[] {0x7f060002, 0x7f060010}, new int[] {0xFF242526, 0xFF3A3B3C}, new int[] {0xFF18191A, 0},
                new boolean[] {true, false}), made[0]);
    }

    /** The loaders on {@code resources}' assets: hidden in the SDK, public in the framework Robolectric runs. */
    @SuppressWarnings("unchecked")
    private static List<ResourcesLoader> loaders(Resources resources) throws ReflectiveOperationException {
        return (List<ResourcesLoader>) Resources.class.getMethod("getLoaders").invoke(resources);
    }
}
