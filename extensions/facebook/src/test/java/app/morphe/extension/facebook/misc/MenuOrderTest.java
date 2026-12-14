/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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

import app.morphe.extension.facebook.download.MenuTopForTests;
import app.morphe.extension.facebook.media.PostMenuSpeed;
import app.morphe.extension.facebook.media.ReelSpeedForTests;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.HeldRow;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.Kind;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.ReelModel;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.ReelRow;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.Row;
import app.morphe.extension.facebook.misc.PostMenuItemsTest.Sheet;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.PatchFamilyForTests;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * 3-dot menu order (#705): the rows a person lists go first in a post's menu and a reel's More
 * sheet, in the list's order, each within its own part of the menu, and every other row keeps
 * Facebook's order after them. Hushfacebook's own rows are placed too. Nothing listed, paused or
 * out of the build, every menu is Facebook's.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MenuOrderTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String META = PostMenuItemsTest.Meta.class.getName();
    private static final String REEL_MODEL = ReelModel.class.getName();

    private final Row interested = new Row("Interested", Kind.SEE_MORE);
    private final Row notInterested = new Row("Not interested", Kind.SEE_LESS);
    private final Row manage = new Row("Manage your Feed", Kind.TUNE_YOUR_ALGORITHM);
    private final Row save = new Row("Save", Kind.SAVE);
    private final Row report = new Row("Report", Kind.REPORT);
    private final Row cast = new Row("Cast", Kind.CAST);
    private final Row why = new Row("Why am I seeing this post?", Kind.WAIST);
    private final Row speed = new Row("Playback speed", null);
    private final Row download = new Row("Download to phone", null);
    private final Row openElsewhere = new Row("Open in another app", null);
    private final Row stranger = new Row("A row with no kind", null);

    /** A video post's sheet: Save and Report on the first page, the rest under More options. */
    private Sheet sheet() {
        Sheet sheet = new Sheet();
        sheet.A00 = notInterested;
        sheet.A01 = interested;
        sheet.A02 = manage;
        sheet.A08.addAll(Arrays.asList(save, report));
        sheet.A07.addAll(Arrays.asList(cast, download, openElsewhere, why, stranger, speed));
        return sheet;
    }

    /** Download's two rows and Playback speed, as the menu call that adds them keeps them. */
    private void addOwnRows() {
        MenuOrder.ownRow(download, MenuOrder.DOWNLOAD);
        MenuOrder.ownRow(openElsewhere, MenuOrder.DOWNLOAD);
        PostMenuSpeed.remember(speed);
    }

    private static void arrange(Object holder) {
        PostMenuItems.arrange(holder, META, "A01", "A08", "A05");
    }

    private final ReelRow reelSpeed = new ReelRow("Playback speed", "fds_control_playback_speed");
    private final ReelRow reelDownload = new ReelRow("Download", "hushfacebook_download_reel");
    private final ReelRow copyCaption = new ReelRow("Copy caption", "hushfacebook_copy_caption");
    private final ReelRow clearMode = new ReelRow("Clear mode", "fds_control_clear_mode");
    private final ReelRow captions = new ReelRow("Captions", "fds_control_type_captions_and_translations");
    private final ReelRow reelInterested = new ReelRow("Interested", "fds_control_type_preference_signal_positive");
    private final HeldRow saveReel = new HeldRow("fds_control_type_save");

    /** The reporter's reel More sheet group, in Facebook's order with Hushfacebook's rows in it. */
    private List<Object> reelGroup() {
        return Collections.unmodifiableList(Arrays.asList(reelSpeed, reelDownload, clearMode, copyCaption, captions));
    }

    @After
    public void restore() {
        PatchFamilyForTests.reset();
        PauseForTests.resume();
        Settings.MENU_ORDER.resetToDefault();
        Settings.HIDDEN_POST_MENU_ITEMS.resetToDefault();
        Settings.SEEN_POST_MENU_ITEMS.resetToDefault();
        Settings.POST_MENU_SPEED.resetToDefault();
        Settings.POST_MENU_SPEED_ON_TOP.resetToDefault();
        Settings.POST_MENU_DOWNLOAD_FIRST.resetToDefault();
        Settings.SKIP_SILENT_PARTS.resetToDefault();
        PostMenuItems.forgetForTests();
        MenuOrder.forgetForTests();
        ReelSpeedForTests.forgetPostMenuRows();
        MenuTopForTests.forget();
        HookStatus.clear();
    }

    @Test
    public void bothListsLiveInOneSettingAndOnlyCleanOnesRoundTrip() {
        assertEquals("DOWNLOAD,SAVE;COPY_CAPTION", MenuOrder.stored(Arrays.asList("DOWNLOAD", "SAVE"),
                Collections.singletonList("COPY_CAPTION")));
        assertEquals("a reel list alone keeps its place", ";COPY_CAPTION",
                MenuOrder.stored(Collections.emptyList(), Collections.singletonList("COPY_CAPTION")));
        assertEquals("DOWNLOAD", MenuOrder.stored(Collections.singletonList("DOWNLOAD"), Collections.emptyList()));
        assertEquals("", MenuOrder.stored(Collections.emptyList(), Collections.emptyList()));
        assertEquals("Manage your Feed, junk and repeats are dropped", "SAVE,SEE_MORE,REPORT;DOWNLOAD",
                MenuOrder.stored(Arrays.asList("SAVE", "SEE_MORE", "lower", "REPORT", "SAVE"),
                        Arrays.asList("TUNE_YOUR_ALGORITHM", "DOWNLOAD", "DOWNLOAD")));

        assertEquals(Arrays.asList("DOWNLOAD", "SAVE"), MenuOrder.post("DOWNLOAD,SAVE;COPY_CAPTION"));
        assertEquals(Collections.singletonList("COPY_CAPTION"), MenuOrder.reel("DOWNLOAD,SAVE;COPY_CAPTION"));
        assertEquals(Collections.emptyList(), MenuOrder.post(";COPY_CAPTION"));
        assertEquals(Collections.emptyList(), MenuOrder.reel("DOWNLOAD"));
        assertEquals(Collections.emptyList(), MenuOrder.post(null));
        assertEquals(3, MenuOrder.count("DOWNLOAD,SAVE;COPY_CAPTION"));

        assertTrue(MenuOrder.isClean(""));
        assertTrue(MenuOrder.isClean("DOWNLOAD,SAVE;COPY_CAPTION"));
        assertTrue(MenuOrder.isClean(";COPY_CAPTION"));
        assertTrue("a newer Facebook's kind is carried like any other", MenuOrder.isClean("ASK_META_AI"));
        assertFalse(MenuOrder.isClean("SAVE,SAVE"));
        assertFalse(MenuOrder.isClean("save"));
        assertTrue("Interested can be listed (#705)", MenuOrder.isClean("SEE_MORE"));
        assertFalse(MenuOrder.isClean("TUNE_YOUR_ALGORITHM"));
        assertFalse(MenuOrder.isClean("SAVE;"));
        assertFalse(MenuOrder.isClean(null));

        List<String> many = new ArrayList<>();
        for (int i = 0; i < 400; i++) many.add("KIND_" + i);
        String full = MenuOrder.stored(many, many);
        assertTrue(full, full.length() <= MenuOrder.MAX_CHARS);
        assertTrue("the setting's own value stays clean", MenuOrder.isClean(full));
    }

    @Test
    public void listedRowsGoFirstInTheListsOrderAndTheRestKeepFacebooks() {
        List<String> rows = Arrays.asList("a", "b", "c", "d", "e");
        List<String> kinds = Arrays.asList("SAVE", null, "REPORT", "CAST", "SEE_LESS");
        assertEquals(Arrays.asList("e", "d", "a", "b", "c"),
                MenuOrder.sorted(rows, kinds, Arrays.asList("CAST", "SAVE")));
        assertNull("nothing listed is in the part", MenuOrder.sorted(rows, kinds, Collections.singletonList("COPY_LINK")));
        assertNull("nothing listed", MenuOrder.sorted(rows, kinds, Collections.emptyList()));
        assertNull("already in that order", MenuOrder.sorted(Arrays.asList("a", "b"), Arrays.asList("SAVE", "REPORT"),
                Arrays.asList("SAVE", "REPORT")));
    }

    @Test
    public void aTapPutsARowOnTopAndASecondMovesItUp() {
        List<String> shown = new ArrayList<>(Arrays.asList("SAVE", "DOWNLOAD", "REPORT", "CAST"));
        int listed = MenuOrder.tap(shown, 1, 3);
        assertEquals(2, listed);
        assertEquals(Arrays.asList("SAVE", "CAST", "DOWNLOAD", "REPORT"), shown);
        listed = MenuOrder.tap(shown, listed, 1);
        assertEquals(2, listed);
        assertEquals(Arrays.asList("CAST", "SAVE", "DOWNLOAD", "REPORT"), shown);
        assertEquals("the first stays first", 2, MenuOrder.tap(shown, listed, 0));
        assertEquals(Arrays.asList("CAST", "SAVE", "DOWNLOAD", "REPORT"), shown);
        assertEquals(2, MenuOrder.tap(shown, listed, 9));
        assertEquals(Arrays.asList("DOWNLOAD", "SAVE", "CAST"),
                MenuOrder.shown(Collections.singletonList("DOWNLOAD"), Arrays.asList("SAVE", "DOWNLOAD", "CAST")));
    }

    @Test
    public void eachListOffersHushfacebooksRowsFirstAndNeverManageYourFeedOrAHiddenRow() {
        PostMenuItems.hide(Collections.singletonList("CAST"));
        List<String> post = MenuOrder.choices(false);
        assertEquals(Arrays.asList(MenuOrder.DOWNLOAD, MenuOrder.PLAYBACK_SPEED), post.subList(0, 2));
        assertFalse(post.contains("TUNE_YOUR_ALGORITHM"));
        assertFalse("a hidden row isn't offered", post.contains("CAST"));
        assertTrue(post.contains("SAVE"));
        List<String> reel = MenuOrder.choices(true);
        assertEquals(Arrays.asList(MenuOrder.PLAYBACK_SPEED, MenuOrder.DOWNLOAD, MenuOrder.COPY_CAPTION,
                MenuOrder.PICTURE_IN_PICTURE), reel.subList(0, 4));
        assertEquals(1, Collections.frequency(reel, "PLAYBACK_SPEED"));

        assertEquals("Download", MenuOrder.label(MenuOrder.DOWNLOAD, true));
        assertEquals("Download, Save photo, Search photo and Open in another app",
                MenuOrder.label(MenuOrder.DOWNLOAD, false));
        assertEquals("Copy caption", MenuOrder.label(MenuOrder.COPY_CAPTION, true));
        assertEquals("Picture-in-picture", MenuOrder.label(MenuOrder.PICTURE_IN_PICTURE, true));
        assertEquals("Save", MenuOrder.label("SAVE", false));
    }

    /**
     * #705, S22 pass 30: both lists offered "Generic action" and "Something went wrong", and the post
     * list "Remix this reel". Neither list offers a placeholder or an error row, the post list no reel
     * More sheet row, and a saved order naming one of them still loads and shows on top.
     */
    @Test
    public void noListOffersAPlaceholderOrAnErrorRowAndThePostListNoReelRow() {
        Settings.SEEN_POST_MENU_ITEMS.save("SAVE,GENERIC_ACTION,BUG,REMIX,CLEAR_MODE,AUTO_ADVANCE,REPORT");
        List<String> post = MenuOrder.choices(false);
        List<String> reel = MenuOrder.choices(true);
        for (String kind : Arrays.asList("GENERIC_ACTION", "BUG")) {
            assertFalse(kind + " is in the post list", post.contains(kind));
            assertFalse(kind + " is in the reel list", reel.contains(kind));
        }
        for (String kind : Arrays.asList("REMIX", "CLEAR_MODE", "AUTO_ADVANCE")) {
            assertFalse(kind + " is in the post list", post.contains(kind));
            assertTrue(kind + " is missing from the reel list", reel.contains(kind));
        }
        assertTrue(post.contains("SAVE") && post.contains("REPORT") && reel.contains("SAVE"));

        String saved = MenuOrder.stored(Arrays.asList("REMIX", "SAVE", "GENERIC_ACTION"),
                Arrays.asList("BUG", "COPY_CAPTION"));
        assertTrue(saved, MenuOrder.isClean(saved));
        assertEquals(Arrays.asList("REMIX", "SAVE", "GENERIC_ACTION"), MenuOrder.post(saved));
        assertEquals(Arrays.asList("BUG", "COPY_CAPTION"), MenuOrder.reel(saved));
        assertEquals("a saved row the list no longer offers still shows on top",
                Arrays.asList("REMIX", "SAVE", "GENERIC_ACTION"),
                MenuOrder.shown(MenuOrder.post(saved), post).subList(0, 3));
    }

    /**
     * #705 (12-13): Skip silent parts is offered only while its switch is on, the only time a menu has
     * its row, wherever the list learned the kind from.
     */
    @Test
    public void skipSilentPartsIsOfferedOnlyWhileItsRowCanShow() {
        Settings.SEEN_POST_MENU_ITEMS.save("SAVE," + PostMenuItems.SKIP_SILENT_PARTS);
        assertFalse("the post list offers Skip silent parts with its switch off",
                MenuOrder.choices(false).contains(PostMenuItems.SKIP_SILENT_PARTS));
        assertFalse("the reel list offers Skip silent parts with its switch off",
                MenuOrder.choices(true).contains(PostMenuItems.SKIP_SILENT_PARTS));
        assertTrue(MenuOrder.choices(false).contains("SAVE"));

        Settings.SKIP_SILENT_PARTS.save(true);
        assertTrue(MenuOrder.choices(false).contains(PostMenuItems.SKIP_SILENT_PARTS));
        assertTrue(MenuOrder.choices(true).contains(PostMenuItems.SKIP_SILENT_PARTS));
    }

    /**
     * #705 (12-13): Not interested, and Interested, can be listed. In a group of a reel's More sheet
     * a listed one takes its place in the order, and one not listed stays ahead of the rest as before.
     */
    @Test
    public void notInterestedCanBeListedAndTakesItsPlaceInTheOrder() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        assertTrue("the reel list doesn't offer Not interested", MenuOrder.choices(true).contains("SEE_LESS"));
        assertTrue("the post list doesn't offer Not interested", MenuOrder.choices(false).contains("SEE_LESS"));
        assertEquals("Not interested", MenuOrder.label("SEE_LESS", true));
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Arrays.asList("COPY_CAPTION", "SEE_LESS")));
        assertEquals(Arrays.asList("COPY_CAPTION", "SEE_LESS"), MenuOrder.reel(Settings.MENU_ORDER.get()));
        ReelRow reelNotInterested = new ReelRow("Not interested", "fds_control_type_preference_signal_negative");
        List<Object> group = Arrays.asList(reelInterested, saveReel, reelNotInterested, copyCaption);
        assertEquals(Arrays.asList(reelInterested, copyCaption, reelNotInterested, saveReel),
                PostMenuItems.reelRows(group, REEL_MODEL, "A04"));
    }

    /**
     * #705: a post's menu puts the listed rows first in each part, Hushfacebook's Download and
     * Playback speed rows among them, and the top card stays as Facebook built it.
     */
    @Test
    public void aPostMenuTakesTheListsOrderInEachPart() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        addOwnRows();
        Settings.MENU_ORDER.save(MenuOrder.stored(Arrays.asList("PLAYBACK_SPEED", "DOWNLOAD", "REPORT", "WAIST"),
                Collections.singletonList("SAVE")));
        Sheet sheet = sheet();
        arrange(sheet);
        assertEquals(Arrays.asList(report, save), sheet.A08);
        assertEquals(Arrays.asList(speed, download, openElsewhere, why, cast, stranger), sheet.A07);
        assertSame(notInterested, sheet.A00);
        assertSame(interested, sheet.A01);
        assertSame(manage, sheet.A02);
        String line = null;
        for (String status : HookStatus.report()) {
            if (status.contains(PostMenuItems.ORDERED)) line = status;
        }
        assertTrue(String.join("\n", HookStatus.report()), line != null && line.contains(PostMenuItems.ORDERED + " 2"));
    }

    /**
     * #705 with #603 and #473: Download first and Playback speed on top move their rows to the end of
     * the first page, and the list's order then places them there. Interested, alone after Not
     * interested was picked, stays on top of the first page.
     */
    @Test
    public void rowsMovedToTheFirstPageTakeTheirPlaceInTheListAndTheTopCardsRowStaysFirst() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.POST_MENU_DOWNLOAD_FIRST.save(true);
        Settings.POST_MENU_SPEED.save(true);
        Settings.POST_MENU_SPEED_ON_TOP.save(true);
        MenuTopForTests.putOnTop(download);
        addOwnRows();
        PostMenuItems.hide(Collections.singletonList("SEE_LESS"));
        Settings.MENU_ORDER.save(MenuOrder.stored(Arrays.asList("DOWNLOAD", "SAVE"), Collections.emptyList()));
        Sheet sheet = sheet();
        arrange(sheet);
        assertEquals(Arrays.asList(interested, download, save, report, speed), sheet.A08);
        assertEquals("a Download row left under More options leads it", Arrays.asList(openElsewhere, cast, why, stranger),
                sheet.A07);
    }

    @Test
    public void nothingListedPausedOrOutOfTheBuildAPostMenuIsFacebooks() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        addOwnRows();
        Sheet sheet = sheet();
        arrange(sheet);
        assertEquals(Arrays.asList(save, report), sheet.A08);
        assertEquals(Arrays.asList(cast, download, openElsewhere, why, stranger, speed), sheet.A07);

        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.singletonList("REPORT"),
                Collections.singletonList("SAVE")));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        sheet = sheet();
        arrange(sheet);
        assertEquals("paused", Arrays.asList(save, report), sheet.A08);
        PauseForTests.resume();

        PatchFamilyForTests.carry();
        sheet = sheet();
        arrange(sheet);
        assertEquals("out of the build", Arrays.asList(save, report), sheet.A08);

        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        sheet = sheet();
        arrange(sheet);
        assertEquals("the control: running, Report goes first", Arrays.asList(report, save), sheet.A08);
    }

    /**
     * #705, the reporter's reel menu: Download and Copy caption, Hushfacebook's rows, go first in
     * their group, Playback speed after them, and the rest keep Facebook's order. Facebook's own
     * list is left alone.
     */
    @Test
    public void aReelGroupTakesTheListsOrderWithHushfacebooksRows() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.singletonList("CAST"),
                Arrays.asList("DOWNLOAD", "COPY_CAPTION", "PLAYBACK_SPEED")));
        List<Object> rows = reelGroup();
        assertEquals(Arrays.asList(reelDownload, copyCaption, reelSpeed, clearMode, captions),
                PostMenuItems.reelRows(rows, REEL_MODEL, "A04"));
        assertEquals("Facebook's own list is left alone", Arrays.asList(reelSpeed, reelDownload, clearMode, copyCaption,
                captions), rows);
        List<Object> card = Arrays.asList(reelInterested, saveReel, copyCaption);
        assertEquals("Interested stays on top of its group", Arrays.asList(reelInterested, copyCaption, saveReel),
                PostMenuItems.reelRows(card, REEL_MODEL, "A04"));
    }

    @Test
    public void aReelGroupHidesFirstAndThenTakesTheOrder() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        PostMenuItems.hide(Collections.singletonList("CLEAR_MODE"));
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Arrays.asList("CAPTIONS_AND_TRANSLATIONS",
                "DOWNLOAD")));
        assertEquals(Arrays.asList(captions, reelDownload, reelSpeed, copyCaption),
                PostMenuItems.reelRows(reelGroup(), REEL_MODEL, "A04"));
    }

    /** Stands in for 589's LX/0J5L, the row a reel sheet builds from each model, holding it in a field. */
    static final class BuiltRow {
        final Object A00 = new Object();
        ReelModel A01;

        BuiltRow(ReelModel model) {
            A01 = model;
        }
    }

    /** A reel More sheet laid out the way 589's LX/0J7L;->A0p does it: its hook, each row built in turn, its end. */
    private static List<BuiltRow> layOut(ReelModel... models) {
        PostMenuItems.reelSheetStarts(REEL_MODEL, "A04");
        List<BuiltRow> built = new ArrayList<>();
        for (ReelModel model : models) {
            BuiltRow row = new BuiltRow(model);
            PostMenuItems.reelRowBuilt(row);
            built.add(row);
        }
        PostMenuItems.reelSheetEnds();
        return built;
    }

    private static List<Object> modelsOf(List<BuiltRow> rows) {
        List<Object> models = new ArrayList<>();
        for (BuiltRow row : rows) models.add(row.A01);
        return models;
    }

    private final ReelRow reelReport = new ReelRow("Report", "fds_control_type_report");
    private final ReelRow yourAlgorithm = new ReelRow("Your algorithm", "fds_control_type_tune_your_algorithm");

    /**
     * #705 (12-13), "the order doesn't apply on reels": the sheet builds each card from a group of its
     * own, so Report, listed first, stayed at the bottom of the second card. The rows the list names
     * now go first across the cards, in its order, the rest follow in Facebook's order, and the top
     * card's Your algorithm keeps its place.
     */
    @Test
    public void aListedRowGoesAboveTheOtherCardsRowsOnAReel() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Arrays.asList("REPORT", "DOWNLOAD")));
        // The top card's row, a card of Playback speed, Download and Clear mode, then one of Captions and Report.
        List<BuiltRow> rows = layOut(yourAlgorithm, reelSpeed, reelDownload, clearMode, captions, reelReport);
        assertEquals(Arrays.asList(yourAlgorithm, reelReport, reelDownload, reelSpeed, clearMode, captions), modelsOf(rows));
        String line = null;
        for (String status : HookStatus.report()) {
            if (status.contains(PostMenuItems.REEL_SHEET_ORDERED)) line = status;
        }
        assertTrue(String.join("\n", HookStatus.report()), line != null && line.contains(PostMenuItems.REEL_SHEET_ORDERED + " 1"));

        // Each group comes in its order first, which the sheet's order then keeps.
        assertEquals(Arrays.asList(reelDownload, reelSpeed, clearMode),
                PostMenuItems.reelRows(Arrays.asList(reelSpeed, reelDownload, clearMode), REEL_MODEL, "A04"));
        rows = layOut(yourAlgorithm, reelDownload, reelSpeed, clearMode, captions, reelReport);
        assertEquals(Arrays.asList(yourAlgorithm, reelReport, reelDownload, reelSpeed, clearMode, captions), modelsOf(rows));
    }

    @Test
    public void nothingListedPausedOrOutOfTheBuildAReelSheetIsFacebooks() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        List<Object> facebook = Arrays.asList(reelSpeed, clearMode, reelReport);
        assertEquals("nothing listed", facebook, modelsOf(layOut(reelSpeed, clearMode, reelReport)));
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.singletonList("REPORT"), Collections.emptyList()));
        assertEquals("only the post menu's list", facebook, modelsOf(layOut(reelSpeed, clearMode, reelReport)));

        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Collections.singletonList("REPORT")));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused", facebook, modelsOf(layOut(reelSpeed, clearMode, reelReport)));
        PauseForTests.resume();
        PatchFamilyForTests.carry();
        assertEquals("out of the build", facebook, modelsOf(layOut(reelSpeed, clearMode, reelReport)));
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);

        // A row built while no sheet is being laid out is left alone, and so is the next sheet's end.
        BuiltRow alone = new BuiltRow(clearMode);
        PostMenuItems.reelRowBuilt(alone);
        PostMenuItems.reelSheetEnds();
        assertSame(clearMode, alone.A01);
        assertEquals("the control: running, Report goes first", Arrays.asList(reelReport, reelSpeed, clearMode),
                modelsOf(layOut(reelSpeed, clearMode, reelReport)));
    }

    @Test
    public void nothingListedPausedOrOutOfTheBuildAReelGroupIsFacebooks() {
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        List<Object> rows = reelGroup();
        assertSame(rows, PostMenuItems.reelRows(rows, REEL_MODEL, "A04"));
        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.singletonList("COPY_CAPTION"), Collections.emptyList()));
        assertSame("only the post menu's list", rows, PostMenuItems.reelRows(rows, REEL_MODEL, "A04"));

        Settings.MENU_ORDER.save(MenuOrder.stored(Collections.emptyList(), Collections.singletonList("COPY_CAPTION")));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", rows, PostMenuItems.reelRows(rows, REEL_MODEL, "A04"));
        PauseForTests.resume();
        PatchFamilyForTests.carry();
        assertSame("out of the build", rows, PostMenuItems.reelRows(rows, REEL_MODEL, "A04"));
        PatchFamilyForTests.carry(PatchFamily.POST_MENU_ITEMS);
        assertEquals("the control: running, Copy caption goes first", copyCaption,
                PostMenuItems.reelRows(rows, REEL_MODEL, "A04").get(0));
    }

    @Test
    public void hushfacebooksOwnRowsAreKnownByIdOnAReelAndByTheObjectInAPostMenu() {
        assertEquals(MenuOrder.DOWNLOAD, MenuOrder.reelOwnKind("hushfacebook_download_reel"));
        // A reel's Save photo (#715) moves with its Download, below it.
        assertEquals(MenuOrder.DOWNLOAD, MenuOrder.reelOwnKind("hushfacebook_save_reel_photo"));
        assertEquals(MenuOrder.COPY_CAPTION, MenuOrder.reelOwnKind("hushfacebook_copy_caption"));
        assertEquals(MenuOrder.PICTURE_IN_PICTURE, MenuOrder.reelOwnKind("hushfacebook_picture_in_picture"));
        assertNull(MenuOrder.reelOwnKind("fds_control_type_save"));
        assertNull(MenuOrder.reelOwnKind(null));

        Object row = new Object();
        assertNull(MenuOrder.ownKindOf(row));
        MenuOrder.ownRow(row, MenuOrder.DOWNLOAD);
        assertEquals(MenuOrder.DOWNLOAD, MenuOrder.ownKindOf(row));
        MenuOrder.ownRow(row, PostMenuItems.SKIP_SILENT_PARTS);
        assertEquals("kept once, as the last kind given", PostMenuItems.SKIP_SILENT_PARTS, MenuOrder.ownKindOf(row));
        // Held here, so the rows that push it out can't be collected first.
        List<Object> newer = new ArrayList<>();
        for (int i = 0; i < MenuOrder.REMEMBERED; i++) {
            newer.add(new Object());
            MenuOrder.ownRow(newer.get(i), MenuOrder.DOWNLOAD);
        }
        assertNull("only the newest few are kept", MenuOrder.ownKindOf(row));
        assertEquals(MenuOrder.DOWNLOAD, MenuOrder.ownKindOf(newer.get(0)));
    }
}
