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

    @Test
    public void aTapAfterTheSwitchWentOffDoesNothing() {
        PostDownloadButton button = click(VideoMenuItemForTests.videoPost());
        assertNotNull(button);
        Settings.POST_DOWNLOAD_BUTTON.save(false);
        assertNull(button.invoke(null));
    }
}
