/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.facebook.download.StoryPhoto;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * A story's 3-dot menu under Post menu items (#475): the hook gets the menu's item list where every
 * way the builder takes meets, learns each item's kind from its icon and number, and leaves out
 * only the kinds ticked in 3-dot menu items to hide. A post's or a reel's kind never takes a story
 * row, Hushfacebook's own Save photo stays, and out of the build or paused the menu is Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoryMenuRowsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** The story menu's icons, as 590's 01Vs names them. */
    enum Icon { SHARE, MINUS_CIRCLE, DOWNLOAD, REPORT, HIDE }

    /** A story menu item, shaped as 590's 0YFs: one int (its number), one icon enum and the rest boxed or text. */
    @SuppressWarnings("unused")
    static final class Item {
        int A00;
        Object A01;
        Icon A02;
        CharSequence A03;
        Integer A04;
        Integer A05;
        Integer A06;
        String A07;
        String A08;
        boolean A09;

        Item(Icon icon, int number, String title) {
            A02 = icon;
            A00 = number;
            A03 = title;
        }
    }

    /** An item of another shape: two enum fields, so nothing says which is its icon. */
    @SuppressWarnings("unused")
    static final class TwoIcons {
        int A00 = 67;
        Icon A01 = Icon.SHARE;
        Icon A02 = Icon.HIDE;
    }

    private final Item share = new Item(Icon.SHARE, 67, "Share this story");
    private final Item notInterested = new Item(Icon.MINUS_CIRCLE, 104, "Not interested");
    private final Item save = new Item(Icon.DOWNLOAD, 2, "Save photo");
    private final Item report = new Item(Icon.REPORT, 1, "Find Support or Report");

    private List<Object> menu() {
        return Arrays.asList(share, notInterested, save, report);
    }

    @After
    public void restore() {
        PatchFamilyForTests.reset();
        PauseForTests.resume();
        Settings.HIDDEN_POST_MENU_ITEMS.resetToDefault();
        Settings.SEEN_POST_MENU_ITEMS.resetToDefault();
        PostMenuItems.forgetForTests();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.POST_MENU_ITEMS + ":")) return line;
        }
        return null;
    }

    @Test
    public void nothingPickedTheMenuIsFacebooksAndItsKindsAreWrittenDown() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        List<Object> items = menu();
        assertSame(items, PostMenuItems.storyRows(items));
        assertEquals("STORY_SHARE_67,STORY_MINUS_CIRCLE_104,STORY_DOWNLOAD_2,STORY_REPORT_1",
                Settings.SEEN_POST_MENU_ITEMS.savedValue());
    }

    @Test
    public void aPickedStoryKindLeavesAndEveryOtherRowStaysInOrder() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        PostMenuItems.hide(Arrays.asList("STORY_SHARE_67", "STORY_REPORT_1"));
        List<?> shown = PostMenuItems.storyRows(menu());
        assertEquals(Arrays.asList(notInterested, save), shown);
        String line = statusLine();
        assertNotNull(String.join("\n", HookStatus.report()), line);
        assertTrue(line, line.contains(PostMenuItems.STORY_HIDDEN + " 2"));
    }

    @Test
    public void aPostsOrAReelsKindNeverTakesAStoryRow() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        PostMenuItems.hide(Arrays.asList("REPORT", "SEE_LESS", "COPY_LINK", "SAVE", "SHARE_67", "MINUS_CIRCLE_104"));
        List<Object> items = menu();
        assertSame(items, PostMenuItems.storyRows(items));
    }

    /** Facebook's Save goes when picked, and the Save photo item Save any story adds beside it stays. */
    @Test
    public void hushfacebooksSavePhotoStaysWhenFacebooksSaveGoes() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        // Made as the story menu's builder makes it: a copy of Save with a title of its own.
        Item savePhoto = new Item(Icon.DOWNLOAD, 2, "Save photo");
        StoryPhoto.offered(savePhoto);
        PostMenuItems.hide(Collections.singletonList("STORY_DOWNLOAD_2"));
        List<?> shown = PostMenuItems.storyRows(Arrays.asList(share, save, savePhoto, report));
        assertEquals(Arrays.asList(share, savePhoto, report), shown);
    }

    @Test
    public void anItemOfAnotherShapeHasNoKindAndStays() throws Exception {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        TwoIcons odd = new TwoIcons();
        Item blank = new Item(null, 67, "No icon");
        assertNull(PostMenuItems.storyKind(odd));
        assertNull(PostMenuItems.storyKind(blank));
        assertNull(PostMenuItems.storyKind("a string"));
        PostMenuItems.hide(Collections.singletonList("STORY_SHARE_67"));
        List<?> shown = PostMenuItems.storyRows(Arrays.asList(odd, blank, share, report));
        assertEquals(Arrays.asList(odd, blank, report), shown);
        assertEquals("STORY_SHARE_67,STORY_REPORT_1", Settings.SEEN_POST_MENU_ITEMS.savedValue());
    }

    @Test
    public void outOfTheBuildOrPausedTheMenuIsFacebooks() {
        PostMenuItems.hide(Collections.singletonList("STORY_SHARE_67"));
        PatchFamilyForTests.carry();
        List<Object> items = menu();
        assertSame(items, PostMenuItems.storyRows(items));
        assertEquals("a build without the patch wrote kinds down", "", Settings.SEEN_POST_MENU_ITEMS.savedValue());

        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, Share stayed", items, PostMenuItems.storyRows(items));
        PauseForTests.resume();
        assertEquals("the control: running, Share goes", Arrays.asList(notInterested, save, report),
                PostMenuItems.storyRows(items));
    }

    @Test
    public void anEmptyOrMissingMenuComesBackAsItIs() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        List<Object> none = Collections.emptyList();
        assertSame(none, PostMenuItems.storyRows(none));
        assertNull(PostMenuItems.storyRows(null));
    }

    @Test
    public void storyKindsReadAsAStorysRows() {
        assertEquals("Stories: Share", PostMenuItems.label("STORY_SHARE_67"));
        assertEquals("Stories: Not interested", PostMenuItems.label("STORY_MINUS_CIRCLE_104"));
        assertEquals("Stories: Save photo or video", PostMenuItems.label("STORY_DOWNLOAD_2"));
        assertEquals("Stories: Mute", PostMenuItems.label("STORY_HIDE_7"));
        assertEquals("Stories: Create a story", PostMenuItems.label("STORY_PLUS_CIRCLE_54"));
        assertEquals("an unknown story row reads its icon and number",
                "Stories: Clock 98", PostMenuItems.label("STORY_CLOCK_98"));
        assertEquals("a post's kind keeps its own words", "Report", PostMenuItems.label("REPORT"));
        assertTrue(PostMenuItems.isStoryKind("STORY_SHARE_67"));
        assertFalse(PostMenuItems.isStoryKind("SHARE"));
    }

    /** The list offers a story's rows once Facebook showed them, and the 3-dot menu order lists don't. */
    @Test
    public void theHideListOffersStoryRowsAndTheOrderListsDont() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.SEEN_POST_MENU_ITEMS.save("CAST");
        PostMenuItems.forgetForTests();
        PostMenuItems.storyRows(menu());
        assertTrue(PostMenuItems.choices().contains("STORY_SHARE_67"));
        for (boolean reel : new boolean[]{false, true}) {
            List<String> order = MenuOrder.choices(reel);
            for (String kind : order) assertFalse(reel + ": " + kind, PostMenuItems.isStoryKind(kind));
        }
        assertTrue(MenuOrder.choices(false).contains("CAST"));
    }
}
