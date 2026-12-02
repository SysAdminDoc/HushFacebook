/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.reels.ReelDeclutter;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.FailingStore;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Share sheet items: the picked types come out of every list in Facebook's order, Hide Meta upsells'
 * Threads switch runs first only when that patch is in, the types a sheet offers are written down
 * once each and capped, and off, paused or with nothing picked the list goes through as it came.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ShareSheetItemsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stands in for Facebook's enum of share sheet items, which names its constants the same way. */
    private enum ShareItem { SHARE_NOW, SHARE_TO_THREADS, OFF_PLATFORM_WHATSAPP, COPY_LINK }
    private enum SidebarIcon { APP_WHATSAPP }

    private static final List<ShareItem> ITEMS = Collections.unmodifiableList(Arrays.asList(ShareItem.values()));

    @After
    public void restore() {
        PatchFamilyForTests.reset();
        PauseForTests.resume();
        Settings.HIDDEN_SHARE_ITEMS.resetToDefault();
        Settings.SEEN_SHARE_ITEMS.resetToDefault();
        Settings.HIDE_THREADS_SHARE_BUTTON.resetToDefault();
        Settings.HIDE_REEL_WHATSAPP_BUTTON.resetToDefault();
        ShareSheetItems.forgetForTests();
        HookStatus.clear();
        FeedFilterCounters.clear();
    }

    @Test
    public void nothingPickedTheSheetIsFacebooksAndItsTypesAreWrittenDown() {
        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        assertSame(ITEMS, ShareSheetItems.targets(ITEMS));
        assertEquals("SHARE_NOW,SHARE_TO_THREADS,OFF_PLATFORM_WHATSAPP,COPY_LINK",
                Settings.SEEN_SHARE_ITEMS.savedValue());
    }

    @Test
    public void theDirectWhatsAppSwitchAndShareSheetPicksAreIndependent() {
        PatchFamilyForTests.carry(PatchFamily.REEL_DECLUTTER, PatchFamily.SHARE_SHEET_ITEMS);
        Settings.HIDE_REEL_WHATSAPP_BUTTON.save(true);
        assertTrue(ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        assertSame("the direct-button switch changed Share", ITEMS, ShareSheetItems.targets(ITEMS));
        ShareSheetItems.hide(Collections.singletonList("OFF_PLATFORM_WHATSAPP"));
        Settings.HIDE_REEL_WHATSAPP_BUTTON.save(false);
        assertFalse("a share-sheet pick hid the direct button", ReelDeclutter.hideSidebarButton(SidebarIcon.APP_WHATSAPP));
        assertEquals(Arrays.asList(ShareItem.SHARE_NOW, ShareItem.SHARE_TO_THREADS, ShareItem.COPY_LINK),
                ShareSheetItems.targets(ITEMS));
    }

    @Test
    public void pickedItemsComeOutAndTheRestKeepTheirOrder() {
        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        ShareSheetItems.hide(Arrays.asList("COPY_LINK", "SHARE_NOW"));
        assertEquals(Arrays.asList(ShareItem.SHARE_TO_THREADS, ShareItem.OFF_PLATFORM_WHATSAPP),
                ShareSheetItems.targets(ITEMS));
        ShareSheetItems.hide(Collections.singletonList("SEND_IN_SMS"));
        assertSame("a sheet with none of the picked items was copied", ITEMS, ShareSheetItems.targets(ITEMS));
    }

    /** The Threads switch belongs to Hide Meta upsells, and the picks to Share sheet items. */
    @Test
    public void eachPatchRunsOnlyItsOwnRule() {
        Settings.HIDE_THREADS_SHARE_BUTTON.save(true);
        ShareSheetItems.hide(Collections.singletonList("COPY_LINK"));

        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        assertEquals(Arrays.asList(ShareItem.SHARE_NOW, ShareItem.SHARE_TO_THREADS, ShareItem.OFF_PLATFORM_WHATSAPP),
                ShareSheetItems.targets(ITEMS));

        PatchFamilyForTests.carry(PatchFamily.META_UPSELLS);
        assertEquals(Arrays.asList(ShareItem.SHARE_NOW, ShareItem.OFF_PLATFORM_WHATSAPP, ShareItem.COPY_LINK),
                ShareSheetItems.targets(ITEMS));

        PatchFamilyForTests.carry(PatchFamily.META_UPSELLS, PatchFamily.SHARE_SHEET_ITEMS);
        assertEquals(Arrays.asList(ShareItem.SHARE_NOW, ShareItem.OFF_PLATFORM_WHATSAPP),
                ShareSheetItems.targets(ITEMS));
    }

    @Test
    public void outOfTheBuildOrPausedTheSheetIsFacebooks() {
        ShareSheetItems.hide(Collections.singletonList("COPY_LINK"));
        PatchFamilyForTests.carry();
        assertSame(ITEMS, ShareSheetItems.targets(ITEMS));
        assertEquals("a build without the patch wrote types down", "", Settings.SEEN_SHARE_ITEMS.savedValue());

        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(ITEMS, ShareSheetItems.targets(ITEMS));
        PauseForTests.resume();
        assertEquals(3, ShareSheetItems.targets(ITEMS).size());
    }

    @Test
    public void emptyOrMissingListsGoThrough() {
        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        List<ShareItem> none = Collections.emptyList();
        assertSame(none, ShareSheetItems.targets(none));
        assertEquals(null, ShareSheetItems.targets(null));
    }

    @Test
    public void theWrittenDownTypesStayInOrderOnceEachAndStopAtTheLimit() {
        PatchFamilyForTests.carry(PatchFamily.SHARE_SHEET_ITEMS);
        ShareSheetItems.targets(Arrays.asList(ShareItem.COPY_LINK, ShareItem.SHARE_NOW));
        ShareSheetItems.targets(ITEMS);
        assertEquals("COPY_LINK,SHARE_NOW,SHARE_TO_THREADS,OFF_PLATFORM_WHATSAPP", Settings.SEEN_SHARE_ITEMS.savedValue());

        List<String> full = new ArrayList<>();
        for (int i = 0; i < ShareSheetItems.SEEN_LIMIT; i++) full.add("TYPE_" + i);
        Settings.SEEN_SHARE_ITEMS.save(String.join(",", full));
        ShareSheetItems.forgetForTests();
        ShareSheetItems.targets(ITEMS);
        assertEquals(String.join(",", full), Settings.SEEN_SHARE_ITEMS.savedValue());
    }

    @Test
    public void theListShowsSeenTypesThenCommonOnesThenEarlierPicksEachOnce() {
        Settings.SEEN_SHARE_ITEMS.save("SHARE_TO_COWATCH,COPY_LINK");
        ShareSheetItems.hide(Arrays.asList("SHARE_TO_HATCH", "COPY_LINK"));
        List<String> choices = ShareSheetItems.choices();
        assertEquals(Arrays.asList("SHARE_TO_COWATCH", "COPY_LINK"), choices.subList(0, 2));
        assertEquals("SHARE_TO_HATCH", choices.get(choices.size() - 1));
        assertEquals(2 + ShareSheetItems.COMMON.size(), choices.size());
    }

    @Test
    public void savedListsKeepOnlyTypes() {
        assertEquals(Arrays.asList("COPY_LINK", "SHARE_NOW"),
                new ArrayList<>(ShareSheetItems.parse(" COPY_LINK, ,lower,SHARE_NOW,COPY_LINK,A-B")));
        ShareSheetItems.hide(Arrays.asList("nope", "COPY_LINK", "COPY_LINK"));
        assertEquals("COPY_LINK", Settings.HIDDEN_SHARE_ITEMS.savedValue());
    }

    /**
     * A settings file can fill the list's room with types this build doesn't name. A pick past that
     * room saves nothing rather than dropping a type in silence, and one within it keeps them all.
     */
    @Test
    public void aPickPastTheListsRoomSavesNothing() {
        StringBuilder one = new StringBuilder("A");
        while (one.length() < ShareSheetItems.MAX_HIDDEN_CHARS) one.append('B');
        String longType = one.toString();
        assertTrue(ShareSheetItems.isClean(longType));
        Settings.HIDDEN_SHARE_ITEMS.save(longType);
        assertSame(ShareSheetItems.Hidden.NO_ROOM, ShareSheetItems.hide(Arrays.asList("COPY_LINK", longType)));
        assertEquals(longType, Settings.HIDDEN_SHARE_ITEMS.savedValue());

        // 128 short types of 15 letters fill 2,047 of the 2,048 characters.
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 128; i++) many.add(String.format(Locale.ROOT, "UNKNOWN_%07d", i));
        String saved = String.join(",", many);
        assertTrue(ShareSheetItems.isClean(saved));
        Settings.HIDDEN_SHARE_ITEMS.save(saved);
        List<String> withCopyLink = new ArrayList<>(many);
        withCopyLink.add(0, "COPY_LINK");
        assertSame(ShareSheetItems.Hidden.NO_ROOM, ShareSheetItems.hide(withCopyLink));
        assertEquals(saved, Settings.HIDDEN_SHARE_ITEMS.savedValue());

        many.remove(many.size() - 1);
        many.add(0, "COPY_LINK");
        assertSame(ShareSheetItems.Hidden.SAVED, ShareSheetItems.hide(many));
        assertEquals(new ArrayList<>(many), new ArrayList<>(ShareSheetItems.hidden()));
    }

    /**
     * A pick the phone doesn't keep says so, and isn't taken for a save: the old list stands, live
     * and on disk, and the same pick saved again once the phone keeps writes holds every type.
     */
    @Test
    public void aPickThePhoneDoesntKeepSaysSoAndSavesOnRetry() {
        assertSame(ShareSheetItems.Hidden.SAVED, ShareSheetItems.hide(Collections.singletonList("COPY_LINK")));
        List<String> picked = Arrays.asList("COPY_LINK", "SHARE_NOW");
        try (FailingStore ignored = FailingStore.install(FailingStore.Fault.COMMIT_THROWS)) {
            assertSame(ShareSheetItems.Hidden.NOT_STORED, ShareSheetItems.hide(picked));
        }
        assertEquals("COPY_LINK", Settings.HIDDEN_SHARE_ITEMS.get());
        assertEquals("COPY_LINK", Settings.HIDDEN_SHARE_ITEMS.savedValue());
        assertSame(ShareSheetItems.Hidden.SAVED, ShareSheetItems.hide(picked));
        assertEquals(picked, new ArrayList<>(ShareSheetItems.hidden()));
    }

    @Test
    public void labelsUseFacebooksWordsTheAppsOwnNamesOrTheTypeInWords() {
        assertEquals("Copy link", ShareSheetItems.label("COPY_LINK"));
        assertEquals("WhatsApp", ShareSheetItems.label("SEND_IN_WHATSAPP"));
        assertEquals("WhatsApp", ShareSheetItems.label("OFF_PLATFORM_WHATSAPP"));
        assertEquals("Muse", ShareSheetItems.label("SHARE_TO_HATCH"));
        assertEquals("Share to cowatch", ShareSheetItems.label("SHARE_TO_COWATCH"));
    }

    /**
     * Each button along a post's share sheet can be picked before Facebook has shown a sheet, under
     * a name the sheet's own label is in: Text is the SMS share and More is Android's share menu (#647).
     */
    @Test
    public void everyButtonAlongThePostShareSheetCanBePickedByItsName() {
        List<String> names = new ArrayList<>();
        for (String type : ShareSheetItems.choices()) names.add(ShareSheetItems.label(type));
        for (String button : Arrays.asList("Share to your story", "Send in Messenger", "WhatsApp", "WhatsApp Status",
                "Share to a group", "Text (SMS)", "Telegram", "X", "More (Android share menu)")) {
            assertTrue(button + " isn't in the list: " + names, names.contains(button));
        }
        assertEquals("More (Android share menu)", ShareSheetItems.label("SHARE_EXTERNAL"));
        assertEquals("Text (SMS)", ShareSheetItems.label("SEND_IN_SMS"));
    }
}
