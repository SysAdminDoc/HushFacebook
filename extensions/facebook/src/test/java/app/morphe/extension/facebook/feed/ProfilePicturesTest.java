/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.feed;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Hide profile pictures (#400): each switch takes the picture off only its own place, and off,
 * paused or before the settings are ready, every post header and comment keeps its picture.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class ProfilePicturesTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Stand-ins for the header's person model and the comment's built picture. */
    private final Object actor = new Object();
    private final Object picture = new Object();

    @Before
    public void start() {
        HookStatus.clear();
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HIDE_FEED_PROFILE_PICTURES.resetToDefault();
        Settings.HIDE_COMMENT_PROFILE_PICTURES.resetToDefault();
        Settings.POST_PICTURE_SIZE.resetToDefault();
        Settings.COMMENT_PICTURE_SIZE.resetToDefault();
        Settings.SQUARE_PROFILE_PICTURES.resetToDefault();
        HookStatus.clear();
    }

    /** Stand-ins for Facebook's picture size and shape enums, named as 588's are. */
    enum Size { SIZE_20, SIZE_24, SIZE_28, SIZE_32, SIZE_40, SIZE_52, SIZE_60 }

    enum Shape { NON_ACTOR, ACTOR }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.PROFILE_PICTURES + ":")) return line;
        }
        return null;
    }

    @Test
    public void bothSwitchesStartOffAndBelongToTheirPatch() {
        assertFalse(Settings.HIDE_FEED_PROFILE_PICTURES.defaultValue);
        assertFalse(Settings.HIDE_COMMENT_PROFILE_PICTURES.defaultValue);
        assertTrue(PatchFamily.PROFILE_PICTURES.switches.contains(Settings.HIDE_FEED_PROFILE_PICTURES));
        assertTrue(PatchFamily.PROFILE_PICTURES.switches.contains(Settings.HIDE_COMMENT_PROFILE_PICTURES));
    }

    @Test
    public void eachSwitchTakesThePictureOffOnlyItsOwnPlace() {
        Settings.HIDE_FEED_PROFILE_PICTURES.save(true);
        assertNull("a post header kept its picture", ProfilePictures.feedPicture(actor));
        assertSame("the posts switch hid a comment's picture", picture, ProfilePictures.commentPicture(picture));

        Settings.HIDE_FEED_PROFILE_PICTURES.save(false);
        Settings.HIDE_COMMENT_PROFILE_PICTURES.save(true);
        assertSame("the comments switch hid a post header's picture", actor, ProfilePictures.feedPicture(actor));
        assertNull("a comment kept its picture", ProfilePictures.commentPicture(picture));

        String line = statusLine();
        assertTrue(line, line.endsWith("Counted: " + ProfilePictures.FEED_PICTURE_HIDDEN + " 1, "
                + ProfilePictures.COMMENT_PICTURE_HIDDEN + " 1"));
    }

    @Test
    public void aHeaderOrCommentWithNoPictureStaysThatWayAndIsntCounted() {
        Settings.HIDE_FEED_PROFILE_PICTURES.save(true);
        Settings.HIDE_COMMENT_PROFILE_PICTURES.save(true);
        assertNull(ProfilePictures.feedPicture(null));
        assertNull(ProfilePictures.commentPicture(null));
        String line = statusLine();
        assertFalse("a missing picture was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void offPausedOrColdEveryPictureStays() {
        assertSame("off, a post header's picture went", actor, ProfilePictures.feedPicture(actor));
        assertSame("off, a comment's picture went", picture, ProfilePictures.commentPicture(picture));

        Settings.HIDE_FEED_PROFILE_PICTURES.save(true);
        Settings.HIDE_COMMENT_PROFILE_PICTURES.save(true);
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertSame("paused by " + reason + ", a post header's picture went", actor, ProfilePictures.feedPicture(actor));
            assertSame("paused by " + reason + ", a comment's picture went", picture, ProfilePictures.commentPicture(picture));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> {
            assertSame("a post header's picture went before the settings were ready", actor,
                    ProfilePictures.feedPicture(actor));
            assertSame("a comment's picture went before the settings were ready", picture,
                    ProfilePictures.commentPicture(picture));
        });

        String line = statusLine();
        assertFalse("a picture left to Facebook was counted: " + line, line != null && line.contains("Counted"));
        assertNull("on again after the pause, the post header kept its picture", ProfilePictures.feedPicture(actor));
    }

    @Test
    public void theSizesStartBlankAndTheSquareOffInTheirPatch() {
        assertEquals("", Settings.POST_PICTURE_SIZE.defaultValue);
        assertEquals("", Settings.COMMENT_PICTURE_SIZE.defaultValue);
        assertFalse(Settings.SQUARE_PROFILE_PICTURES.defaultValue);
        assertTrue(PatchFamily.PROFILE_PICTURES.switches.contains(Settings.SQUARE_PROFILE_PICTURES));
    }

    @Test
    public void blankLeavesEverySizeAsFacebookSetIt() {
        assertEquals(40, ProfilePictures.postPictureDp(40));
        assertEquals(32, ProfilePictures.postPictureDp(32));
        Integer ring = 40;
        assertSame(ring, ProfilePictures.postPictureOverride(ring));
        assertEquals(40f, ProfilePictures.commentPictureDp(40f), 0f);
        assertEquals(24f, ProfilePictures.replyPictureDp(24f), 0f);
        assertSame(Size.SIZE_40, ProfilePictures.commentPictureSize(Size.SIZE_40, 52f));
        assertSame(Shape.ACTOR, ProfilePictures.postPictureShape(Shape.ACTOR));
        assertSame(Shape.ACTOR, ProfilePictures.commentPictureShape(Shape.ACTOR));
        String line = statusLine();
        assertFalse("a picture left to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void aTypedPostSizeGoesToTheNearestOfFacebooksAndOthersFollowInProportion() {
        Settings.POST_PICTURE_SIZE.save("50");
        assertEquals("the author's picture", 52, ProfilePictures.postPictureDp(40));
        assertEquals("a smaller picture keeps its share", 40, ProfilePictures.postPictureDp(32));
        assertEquals(Integer.valueOf(52), ProfilePictures.postPictureOverride(40));
        assertEquals("a bigger override keeps its share", Integer.valueOf(72), ProfilePictures.postPictureOverride(52));
        Settings.POST_PICTURE_SIZE.save("40");
        Integer same = 40;
        assertSame("an override the size leaves alone is the same one", same, ProfilePictures.postPictureOverride(same));
        Settings.POST_PICTURE_SIZE.save("50");
        assertEquals("the comments row isn't the posts row", 40f, ProfilePictures.commentPictureDp(40f), 0f);

        Settings.POST_PICTURE_SIZE.save("200");
        assertEquals("past the largest", 96, ProfilePictures.postPictureDp(40));
        Settings.POST_PICTURE_SIZE.save("1");
        assertEquals("under the smallest", 32, ProfilePictures.postPictureDp(40));
        assertEquals(40, ProfilePictures.postSizeOf(""));
        assertEquals(60, ProfilePictures.postSizeOf("61"));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SIZED));
    }

    @Test
    public void aTypedCommentSizeSizesRepliesInProportionAndIsLookedUpByName() {
        Settings.COMMENT_PICTURE_SIZE.save("52");
        assertEquals(52f, ProfilePictures.commentPictureDp(40f), 0f);
        assertEquals("24 of 40 is 31 of 52, so 32", 32f, ProfilePictures.replyPictureDp(24f), 0f);
        assertEquals("a size the theme set stays", 36f, ProfilePictures.commentPictureDp(36f), 0f);
        assertEquals("the posts row isn't the comments row", 40, ProfilePictures.postPictureDp(40));
        assertSame("Facebook draws a 52 at 40, so the hook names it", Size.SIZE_52, ProfilePictures.commentPictureSize(Size.SIZE_40, 52f));
        assertSame(Size.SIZE_32, ProfilePictures.commentPictureSize(Size.SIZE_32, 32f));
        assertSame("a size Facebook doesn't have keeps its pick", Size.SIZE_40, ProfilePictures.commentPictureSize(Size.SIZE_40, 33f));
        assertSame("not an enum", picture, ProfilePictures.commentPictureSize(picture, 52f));
        assertEquals(40, ProfilePictures.commentSizeOf(""));
        assertEquals(28, ProfilePictures.commentSizeOf("27"));
        String line = statusLine();
        assertFalse("a lookup threw: " + line, line.contains("threw") || line.contains("Threw"));
    }

    @Test
    public void theSquareSwitchDrawsBothShapesAsAPagesSquare() {
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        assertSame(Shape.NON_ACTOR, ProfilePictures.postPictureShape(Shape.ACTOR));
        assertSame(Shape.NON_ACTOR, ProfilePictures.commentPictureShape(Shape.ACTOR));
        assertSame("a Page's picture is already square", Shape.NON_ACTOR, ProfilePictures.postPictureShape(Shape.NON_ACTOR));
        assertSame("not an enum", actor, ProfilePictures.postPictureShape(actor));
        String line = statusLine();
        assertTrue(line, line.endsWith("Counted: " + ProfilePictures.PICTURE_SQUARED + " 2"));
    }

    @Test
    public void pausedOrColdEverySizeAndShapeIsFacebooks() {
        Settings.POST_PICTURE_SIZE.save("72");
        Settings.COMMENT_PICTURE_SIZE.save("60");
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(40, ProfilePictures.postPictureDp(40));
        assertEquals(40f, ProfilePictures.commentPictureDp(40f), 0f);
        assertSame(Size.SIZE_40, ProfilePictures.commentPictureSize(Size.SIZE_40, 60f));
        assertSame(Shape.ACTOR, ProfilePictures.postPictureShape(Shape.ACTOR));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertEquals(40, ProfilePictures.postPictureDp(40));
            assertEquals(24f, ProfilePictures.replyPictureDp(24f), 0f);
            assertSame(Shape.ACTOR, ProfilePictures.commentPictureShape(Shape.ACTOR));
        });
        assertEquals("on again after the pause", 72, ProfilePictures.postPictureDp(40));
    }
}
