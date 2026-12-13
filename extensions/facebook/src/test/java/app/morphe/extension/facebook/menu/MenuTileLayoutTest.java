/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.menu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.facebook.graphservice.tree.TreeJNI;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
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

/**
 * The Menu's tiles laid out the person's way (#721): the tiles picked in Menu tile order come first
 * in their order with the rest in Facebook's, Menu tiles before See more answers the count typed
 * there, and Open See more in the Menu answers more tiles than any Menu has, so Facebook shows every
 * one. Off, blank or paused, the Menu is Facebook's own.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MenuTileLayoutTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The count 590's Menu took from the server on the S22 is unknown here, so any will do. */
    private static final int FACEBOOKS = 8;

    @Before
    public void start() {
        HookStatus.clear();
        MenuTiles.forgetForTests();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.MENU_TILE_ORDER.resetToDefault();
        Settings.MENU_TILES_SHOWN.resetToDefault();
        Settings.OPEN_MENU_SEE_MORE.resetToDefault();
        Settings.HIDE_MENU_META_AI.resetToDefault();
        Settings.HIDDEN_MENU_TILES.resetToDefault();
        Settings.SEEN_MENU_TILES.resetToDefault();
        MenuTiles.forgetForTests();
        HookStatus.clear();
    }

    private static TreeJNI tile(String name, String link) {
        return new TreeJNI().with("name", name).with("url", link);
    }

    private static List<Object> menu() {
        return new ArrayList<>(Arrays.asList(tile("Feeds", "fb://recent_feed"), tile("Marketplace", "fb://marketplace_tab"),
                tile("Reels", "fb://reels_tab"), tile("Groups", "fb://groups/tab?source=bookmark"),
                tile("Meta AI", "fb://meta_ai"), tile("Saved", "fb://saved/?section_name=ALL"),
                tile("Events", "fb://events")));
    }

    private static List<String> names(List<?> bookmarks) {
        List<String> names = new ArrayList<>();
        for (Object bookmark : bookmarks) names.add(((TreeJNI) bookmark).getString(MenuShortcuts.NAME));
        return names;
    }

    @Test
    public void everythingStartsAsFacebookHasIt() {
        assertTrue(MenuTiles.order().isEmpty());
        assertEquals("", Settings.MENU_TILES_SHOWN.get());
        assertEquals(false, Settings.OPEN_MENU_SEE_MORE.get());
        List<Object> menu = menu();
        assertSame(menu, MenuShortcuts.kept(menu));
        assertEquals(FACEBOOKS, MenuShortcuts.shown(FACEBOOKS));
    }

    @Test
    public void pickedTilesComeFirstInTheirOrderAndTheRestKeepFacebooks() {
        assertEquals(MenuTiles.Hidden.SAVED, MenuTiles.putFirst(Arrays.asList("saved", "groups", "events")));
        assertEquals(Arrays.asList("Saved", "Groups", "Events", "Feeds", "Marketplace", "Reels", "Meta AI"),
                names(MenuShortcuts.kept(menu())));
        String line = statusLine();
        assertTrue("the order wasn't counted: " + line, line.contains(MenuShortcuts.TILES_ORDERED));
    }

    @Test
    public void theOrderWorksBesideTheTilesKeptOut() {
        Settings.HIDE_MENU_META_AI.save(true);
        MenuTiles.hide(Arrays.asList("groups"));
        MenuTiles.putFirst(Arrays.asList("events", "recent_feed", "marketplace"));
        assertEquals(Arrays.asList("Events", "Feeds", "Marketplace", "Reels", "Saved"), names(MenuShortcuts.kept(menu())));
    }

    @Test
    public void anOrderThatMovesNothingLeavesTheListAlone() {
        MenuTiles.putFirst(Arrays.asList("recent_feed", "marketplace"));
        List<Object> menu = menu();
        assertSame(menu, MenuShortcuts.kept(menu));
        MenuTiles.putFirst(Arrays.asList("dating"));
        assertSame(menu, MenuShortcuts.kept(menu));
    }

    @Test
    public void theTypedCountIsAnswered() {
        Settings.MENU_TILES_SHOWN.save("4");
        assertEquals(4, MenuShortcuts.shown(FACEBOOKS));
        Settings.MENU_TILES_SHOWN.save("150");
        assertEquals(MenuTiles.MAX_SHOWN, MenuShortcuts.shown(FACEBOOKS));
        for (String blank : new String[] {"", "0", " ", "4a", "-3"}) {
            Settings.MENU_TILES_SHOWN.save(blank);
            assertEquals("'" + blank + "' isn't Facebook's count", FACEBOOKS, MenuShortcuts.shown(FACEBOOKS));
        }
    }

    @Test
    public void openSeeMoreShowsEveryTileWhateverTheCount() {
        Settings.OPEN_MENU_SEE_MORE.save(true);
        assertEquals(MenuShortcuts.ALL_TILES, MenuShortcuts.shown(FACEBOOKS));
        Settings.MENU_TILES_SHOWN.save("4");
        assertEquals(MenuShortcuts.ALL_TILES, MenuShortcuts.shown(FACEBOOKS));
        // Facebook adds one to the count and takes the smaller of it and the list's size.
        assertTrue(MenuShortcuts.ALL_TILES > 100 && MenuShortcuts.ALL_TILES < Integer.MAX_VALUE - 1);
    }

    @Test
    public void pausedTheMenuIsFacebooks() {
        Settings.OPEN_MENU_SEE_MORE.save(true);
        Settings.MENU_TILES_SHOWN.save("4");
        MenuTiles.putFirst(Arrays.asList("saved"));
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP}) {
            PauseForTests.pause(reason);
            assertEquals("paused by " + reason, FACEBOOKS, MenuShortcuts.shown(FACEBOOKS));
            List<Object> menu = menu();
            assertSame("paused by " + reason, menu, MenuShortcuts.kept(menu));
            PauseForTests.resume();
        }
    }

    @Test
    public void theOrderListOffersTilesOnly() {
        Settings.SEEN_MENU_TILES.save("marketplace=Marketplace\nhelp_118=Help Center\ngroups=Groups");
        MenuTiles.forgetForTests();
        assertEquals(Arrays.asList("marketplace", "groups"), MenuTiles.orderChoices());
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.MENU_PROMOTIONS + ":")) return line;
        }
        return "";
    }
}
