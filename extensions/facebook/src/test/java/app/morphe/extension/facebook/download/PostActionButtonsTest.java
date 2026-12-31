/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.facebook.graphql.model.GraphQLStory;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.facebook.feed.PostButtonIcons;
import app.morphe.extension.facebook.feed.PostRowTaps;
import app.morphe.extension.facebook.feed.PostSaveButton;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Post action buttons: Save joins a row's types only while its switch is on, once, and never in an
 * empty row; Download is offered for a post with a video or photos whose download patch is in the
 * build, labeled the way the menu row is, and never for a post with neither.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class PostActionButtonsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String SAVE = PostActionButtonsForTests.SAVE;

    /** Like, Comment, Repost, Share, Send and Stars' hide switches, in the order of {@link #ROW}. Read once Settings can load. */
    private static BooleanSetting[] hides() {
        return new BooleanSetting[] {Settings.HIDE_POST_LIKE_BUTTON, Settings.HIDE_POST_COMMENT_BUTTON,
                Settings.HIDE_POST_REPOST_BUTTON, Settings.HIDE_POST_SHARE_BUTTON, Settings.HIDE_POST_SEND_BUTTON,
                Settings.HIDE_POST_STARS_BUTTON};
    }

    /**
     * Facebook's types as its row hands them: enum constants, Like being REACT, Repost REPOST (587,
     * #450) and the Stars and gifts button STARS (588, #483).
     */
    private enum Type { REACT, COMMENT, REPOST, SHARE, SEND, STARS, SAVE, OVERFLOW }

    private static final List<Type> ROW =
            Arrays.asList(Type.REACT, Type.COMMENT, Type.REPOST, Type.SHARE, Type.SEND, Type.STARS);

    @Before
    public void startClean() {
        HookStatus.clear();
        Settings.POST_SAVE_BUTTON.save(true);
        Settings.POST_DOWNLOAD_BUTTON.save(true);
        Settings.DOWNLOAD_VIDEOS.save(true);
        Settings.DOWNLOAD_PHOTOS.save(true);
        PostDownloadButton.videoInBuildForTests = true;
        PostDownloadButton.photoInBuildForTests = true;
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.POST_SAVE_BUTTON.resetToDefault();
        Settings.POST_DOWNLOAD_BUTTON.resetToDefault();
        Settings.DOWNLOAD_VIDEOS.resetToDefault();
        Settings.DOWNLOAD_PHOTOS.resetToDefault();
        for (BooleanSetting hide : hides()) hide.resetToDefault();
        Settings.HIDE_POST_SAVE_BUTTON.resetToDefault();
        Settings.IGNORE_POST_ROW_TAPS.resetToDefault();
        Settings.POST_BUTTON_ICONS.resetToDefault();
        Settings.POST_BUTTON_ICONS_ONLY.resetToDefault();
        Settings.POST_SAVE_COUNT.resetToDefault();
        Settings.HIDE_POST_COUNTS.resetToDefault();
        Settings.SHORT_POST_COUNTS.resetToDefault();
        Settings.SHORT_POST_COUNTS_WHOLE.resetToDefault();
        PostDownloadButton.videoInBuildForTests = null;
        PostDownloadButton.photoInBuildForTests = null;
        HookStatus.clear();
    }

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    private static PostDownloadButton click(GraphQLStory post) {
        return PostDownloadButton.click(post, context(), VideoMenuItemForTests.ATTACHMENTS, VideoMenuItemForTests.MEDIA,
                VideoMenuItemForTests.ATTACHED_STORY, PhotoMenuItemForTests.SUBATTACHMENTS);
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.POST_ACTION_BUTTONS + ":")) return line;
        }
        return null;
    }

    @Test
    public void bothSwitchesStartOff() {
        Settings.POST_SAVE_BUTTON.resetToDefault();
        Settings.POST_DOWNLOAD_BUTTON.resetToDefault();
        assertFalse(Settings.POST_SAVE_BUTTON.get());
        assertFalse(Settings.POST_DOWNLOAD_BUTTON.get());
        assertFalse(PostActionButtonsForTests.addsSave());
        assertFalse(PostActionButtonsForTests.addsDownload());
        for (BooleanSetting hide : hides()) assertFalse(hide.key, hide.get());
        assertFalse(Settings.HIDE_POST_SAVE_BUTTON.get());
        Settings.POST_SAVE_BUTTON.save(false);
        assertSame(ROW, PostSaveButton.types(ROW, Type.SAVE));
    }

    @Test
    public void eachHideSwitchTakesOutOnlyItsButton() {
        Settings.POST_SAVE_BUTTON.save(false);
        for (int i = 0; i < hides().length; i++) {
            hides()[i].save(true);
            List<Type> expected = new ArrayList<>(ROW);
            expected.remove(i);
            assertEquals(hides()[i].key, expected, PostSaveButton.types(ROW, Type.SAVE));
            hides()[i].save(false);
        }
    }

    @Test
    public void hiddenButtonsGoAndSaveStillJoins() {
        Settings.HIDE_POST_LIKE_BUTTON.save(true);
        Settings.HIDE_POST_SHARE_BUTTON.save(true);
        List<Type> row = Arrays.asList(Type.REACT, Type.COMMENT, Type.SHARE, Type.OVERFLOW);
        assertEquals(Arrays.asList(Type.COMMENT, Type.OVERFLOW, Type.SAVE), PostSaveButton.types(row, Type.SAVE));
        assertTrue(statusLine(), statusLine().startsWith(FamilyNames.POST_ACTION_BUTTONS + ": invoked 1"));
    }

    @Test
    public void everyButtonHiddenLeavesAnEmptyRowOrJustSave() {
        for (BooleanSetting hide : hides()) hide.save(true);
        assertEquals(Collections.singletonList(Type.SAVE), PostSaveButton.types(ROW, Type.SAVE));
        Settings.POST_SAVE_BUTTON.save(false);
        assertTrue(PostSaveButton.types(ROW, Type.SAVE).isEmpty());
    }

    /** #541: Facebook sends some accounts Save on its own, and its hide switch takes it out. */
    @Test
    public void facebooksOwnSaveGoesWithItsHideSwitch() {
        Settings.POST_SAVE_BUTTON.save(false);
        List<Type> row = Arrays.asList(Type.REACT, Type.COMMENT, Type.SAVE, Type.SHARE);
        assertSame("off, Facebook's Save stays", row, PostSaveButton.types(row, Type.SAVE));
        Settings.HIDE_POST_SAVE_BUTTON.save(true);
        assertEquals(Arrays.asList(Type.REACT, Type.COMMENT, Type.SHARE), PostSaveButton.types(row, Type.SAVE));
    }

    /** #541: with both switches on, hiding Save wins, and a row without it gets none added. */
    @Test
    public void hidingSaveWinsOverAddingIt() {
        Settings.HIDE_POST_SAVE_BUTTON.save(true);
        assertSame(ROW, PostSaveButton.types(ROW, Type.SAVE));
        List<Type> withSave = Arrays.asList(Type.REACT, Type.SAVE);
        assertEquals(Collections.singletonList(Type.REACT), PostSaveButton.types(withSave, Type.SAVE));
        Settings.HIDE_POST_SAVE_BUTTON.save(false);
        assertEquals("the control: Save joins again", Type.SAVE,
                PostSaveButton.types(ROW, Type.SAVE).get(ROW.size()));
    }

    @Test
    public void pausedNothingIsHidden() {
        for (BooleanSetting hide : hides()) hide.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame(ROW, PostSaveButton.types(ROW, Type.SAVE));
    }

    @Test
    public void onlySaveIsCountedAndOnlyWithItsSwitchOn() {
        assertFalse("starts off", Settings.POST_SAVE_COUNT.get());
        assertFalse(PostSaveButton.countsSaves("Save"));
        Settings.POST_SAVE_COUNT.save(true);
        assertTrue(PostSaveButton.countsSaves("Save"));
        // Facebook's own picker answers these three, and anything else stays its own.
        for (String name : new String[] {"Like", "Comment", "Share", "Overflow", "save", "", null}) {
            assertFalse(String.valueOf(name), PostSaveButton.countsSaves(name));
        }
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused", PostSaveButton.countsSaves("Save"));
    }

    @Test
    public void theSaveCountReadsLikeTheOtherButtons() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            assertEquals("1 save", PostSaveButton.saveCountText(1));
            assertEquals("12 saves", PostSaveButton.saveCountText(12));
            assertEquals("43,878 saves", PostSaveButton.saveCountText(43_878));
            assertTrue(statusLine(), statusLine().contains("Save count shown"));
            // No count, or none yet, leaves the button its word.
            assertNull(PostSaveButton.saveCountText(null));
            assertNull(PostSaveButton.saveCountText(0));
            assertNull(PostSaveButton.saveCountText(-3));
            Settings.SHORT_POST_COUNTS.save(true);
            assertEquals("43.8K saves", PostSaveButton.saveCountText(43_878));
            assertEquals("under a thousand stays whole", "999 saves", PostSaveButton.saveCountText(999));
            Settings.SHORT_POST_COUNTS_WHOLE.save(true);
            assertEquals("43K saves", PostSaveButton.saveCountText(43_878));
            Settings.HIDE_POST_COUNTS.save(true);
            assertNull("Hide counts on posts hides it too", PostSaveButton.saveCountText(12));
        } finally {
            Locale.setDefault(before);
        }
    }

    /**
     * The label candidates the row with the counts inside its buttons tries in order, as 591 and 589
     * build them: every count, then the first two, the first one and none, each a button's count where
     * it has one and its word after that.
     */
    private static List<List<String>> facebooksCandidates(List<String> texts, List<String> counts, List<String> labels) {
        List<Integer> kept = new ArrayList<>();
        for (int k : new int[] {texts.size(), 2, 1, 0}) {
            if (k <= texts.size() && !kept.contains(k)) kept.add(k);
        }
        List<List<String>> candidates = new ArrayList<>();
        for (int k : kept) {
            List<String> candidate = new ArrayList<>();
            for (int i = 0; i < texts.size(); i++) {
                candidate.add(i < k ? (counts.get(i) != null ? counts.get(i) : texts.get(i)) : labels.get(i));
            }
            candidates.add(candidate);
        }
        return candidates;
    }

    private static final List<String> FIVE_WORDS = Arrays.asList("Like", "Comment", "Share", "Save", "Download");

    @Test
    public void addedButtonsGiveUpTheirWordsBeforeACountGoes() {
        List<String> counts = Arrays.asList("12 likes", "3 comments", "5 shares", null, null);
        List<List<String>> facebook = facebooksCandidates(FIVE_WORDS, counts, FIVE_WORDS);
        List<List<String>> row = PostSaveButton.labelCandidates(facebook, FIVE_WORDS, counts, FIVE_WORDS);
        assertEquals("every count first, as Facebook tries it", facebook.get(0), row.get(0));
        // With Save and Download added, Facebook's next try drops Share's and Comment's counts (#721).
        assertEquals("then the counts with Save and Download as icons",
                Arrays.asList("12 likes", "3 comments", "5 shares", "", ""), row.get(1));
        assertTrue("Facebook's two counts come only after", row.indexOf(facebook.get(1)) > 1);
        assertEquals("words alone stay the last try", facebook.get(facebook.size() - 1), row.get(row.size() - 1));
        for (List<String> candidate : row) {
            assertFalse("never a row of icons alone: " + candidate, String.join("", candidate).isEmpty());
        }
        assertTrue(statusLine(), statusLine().contains("counts kept before words"));
    }

    @Test
    public void theSaveCountGoesBeforeShares() {
        List<String> words = FIVE_WORDS.subList(0, 4);
        List<String> counts = Arrays.asList("12 likes", "3 comments", "5 shares", "8 saves");
        Settings.POST_SAVE_BUTTON.save(false);
        Settings.POST_DOWNLOAD_BUTTON.save(false);
        Settings.POST_SAVE_COUNT.save(true);
        List<List<String>> row = PostSaveButton.labelCandidates(facebooksCandidates(words, counts, words), words, counts, words);
        assertEquals(counts, row.get(0));
        assertEquals("Save's count goes first", Arrays.asList("12 likes", "3 comments", "5 shares", "Save"), row.get(1));
        assertEquals("then its word", Arrays.asList("12 likes", "3 comments", "5 shares", ""), row.get(2));
    }

    @Test
    public void facebooksOwnRowsAndPausedRowsKeepFacebooksTries() {
        List<String> words = FIVE_WORDS.subList(0, 3);
        List<String> counts = Arrays.asList("12 likes", "3 comments", "5 shares");
        List<List<String>> three = facebooksCandidates(words, counts, words);
        assertSame("Like, Comment and Share alone", three, PostSaveButton.labelCandidates(three, words, counts, words));

        List<String> five = Arrays.asList("12 likes", "3 comments", "5 shares", null, null);
        List<List<String>> facebook = facebooksCandidates(FIVE_WORDS, five, FIVE_WORDS);
        Settings.POST_SAVE_BUTTON.save(false);
        Settings.POST_DOWNLOAD_BUTTON.save(false);
        assertSame("nothing added to the row", facebook, PostSaveButton.labelCandidates(facebook, FIVE_WORDS, five, FIVE_WORDS));
        Settings.POST_SAVE_BUTTON.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", facebook, PostSaveButton.labelCandidates(facebook, FIVE_WORDS, five, FIVE_WORDS));
        PauseForTests.resume();
        assertSame("lists that don't line up", facebook,
                PostSaveButton.labelCandidates(facebook, FIVE_WORDS, counts, FIVE_WORDS));
    }

    @Test
    public void saveJoinsTheEndOfTheRow() {
        List<?> types = PostSaveButton.types(Arrays.asList("LIKE", "COMMENT", "SHARE"), SAVE);
        assertEquals(Arrays.asList("LIKE", "COMMENT", "SHARE", SAVE), types);
        assertTrue(statusLine(), statusLine().startsWith(FamilyNames.POST_ACTION_BUTTONS + ": invoked 1"));
    }

    @Test
    public void aRowWithSaveOrWithNothingIsLeftAlone() {
        List<String> saved = Arrays.asList("LIKE", SAVE, "SHARE");
        assertSame(saved, PostSaveButton.types(saved, SAVE));
        List<String> empty = Collections.emptyList();
        assertSame(empty, PostSaveButton.types(empty, SAVE));
        assertNull(PostSaveButton.types(null, SAVE));
    }

    @Test
    public void pausedTheRowIsFacebooks() {
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        List<String> row = Arrays.asList("LIKE", "SHARE");
        assertSame(row, PostSaveButton.types(row, SAVE));
        assertNull(click(VideoMenuItemForTests.videoPost()));
    }

    @Test
    public void aVideoPostGetsDownload() {
        PostDownloadButton button = click(VideoMenuItemForTests.videoPost());
        assertNotNull(button);
        assertEquals("Download", button.label());
        assertTrue(statusLine(), statusLine().startsWith(FamilyNames.POST_ACTION_BUTTONS + ": invoked 1, 1 found"));
    }

    @Test
    public void aPhotoPostGetsDownload() {
        assertNotNull(click(PhotoMenuItemForTests.photoPost()));
    }

    @Test
    public void aPostWithNeitherGetsNoButton() {
        assertNull(click(new GraphQLStory()));
        assertNull(PostDownloadButton.click(null, context(), "a", "b", "c", "d"));
    }

    @Test
    public void withoutItsDownloadPatchAPostGetsNoButton() {
        PostDownloadButton.videoInBuildForTests = false;
        assertNull(click(VideoMenuItemForTests.videoPost()));
        PostDownloadButton.photoInBuildForTests = false;
        assertNull(click(PhotoMenuItemForTests.photoPost()));
    }

    @Test
    public void downloadVideosOffMeansNoButtonForAVideo() {
        Settings.DOWNLOAD_VIDEOS.save(false);
        assertNull(click(VideoMenuItemForTests.videoPost()));
    }

    @Test
    public void theRowKeepsItsTapUntilTheSwitchIsOn() {
        assertFalse(Settings.IGNORE_POST_ROW_TAPS.get());
        assertFalse(PostRowTaps.ignoreRowTaps());
        Settings.IGNORE_POST_ROW_TAPS.save(true);
        assertTrue(PostRowTaps.ignoreRowTaps());
        // The switch changes no button: the row's types pass through untouched.
        Settings.POST_SAVE_BUTTON.save(false);
        assertSame(ROW, PostSaveButton.types(ROW, Type.SAVE));
        assertTrue(statusLine(), statusLine().contains("post row tap left off"));
        Settings.IGNORE_POST_ROW_TAPS.save(false);
        assertFalse(PostRowTaps.ignoreRowTaps());
    }

    /**
     * #778: a row whose words fit alone, but not with their icons, shows its words unless the switch
     * is on; with it on the row is told its words don't fit, so it goes on to its icons. A row whose
     * words don't fit anyway is left alone, and so is everything while the switch is off.
     */
    @Test
    public void aRowKeepsItsIconsInsteadOfItsWordsWhileTheSwitchIsOn() {
        assertFalse(Settings.POST_BUTTON_ICONS.get());
        assertEquals(300, PostButtonIcons.wordsWidth(300, 360));
        assertEquals(400, PostButtonIcons.wordsWidth(400, 360));
        Settings.POST_BUTTON_ICONS.save(true);
        assertTrue("the row's compare (if-ge) has to send it to the icons", PostButtonIcons.wordsWidth(300, 360) >= 360);
        assertEquals(400, PostButtonIcons.wordsWidth(400, 360));
        assertEquals(360, PostButtonIcons.wordsWidth(360, 360));
        assertTrue(statusLine(), statusLine().contains("row kept its icons instead of its words 1"));
        Settings.POST_BUTTON_ICONS.save(false);
        assertEquals(300, PostButtonIcons.wordsWidth(300, 360));
    }

    /**
     * #778: `Icons only on post buttons` sends the classic row to its icons whatever fits, and leaves
     * the row with counts in its buttons no word to try: its counts, one fewer each time, then icons.
     */
    @Test
    public void iconsOnlyTakesTheWordsOffBothRows() {
        List<String> words = FIVE_WORDS.subList(0, 3);
        List<String> counts = Arrays.asList("12 likes", null, "5 shares");
        List<List<String>> facebook = facebooksCandidates(words, counts, words);
        assertFalse(Settings.POST_BUTTON_ICONS_ONLY.get());
        assertFalse(PostButtonIcons.iconsOnly());
        assertSame(facebook, PostSaveButton.labelCandidates(facebook, words, counts, words));

        Settings.POST_BUTTON_ICONS_ONLY.save(true);
        assertTrue(PostButtonIcons.iconsOnly());
        assertTrue(statusLine(), statusLine().contains("row showed icons only 1"));
        assertEquals(Arrays.asList(Arrays.asList("12 likes", "", "5 shares"), Arrays.asList("12 likes", "", ""),
                Arrays.asList("", "", "")), PostSaveButton.labelCandidates(facebook, words, counts, words));
        assertSame("lists that don't line up", facebook,
                PostSaveButton.labelCandidates(facebook, words, FIVE_WORDS, words));

        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse(PostButtonIcons.iconsOnly());
        assertSame("paused", facebook, PostSaveButton.labelCandidates(facebook, words, counts, words));
    }

    @Test
    public void aTapAfterTheSwitchWentOffDoesNothing() {
        PostDownloadButton button = click(VideoMenuItemForTests.videoPost());
        assertNotNull(button);
        Settings.POST_DOWNLOAD_BUTTON.save(false);
        assertNull(button.invoke(null));
    }
}
