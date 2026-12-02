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
        Settings.HIDE_REEL_PROFILE_PICTURES.resetToDefault();
        Settings.REEL_PICTURE_SIZE.resetToDefault();
        HookStatus.clear();
    }

    /** Stand-ins for Facebook's picture size and shape enums, named as 588's are. */
    enum Size { SIZE_20, SIZE_24, SIZE_28, SIZE_32, SIZE_40, SIZE_52, SIZE_60 }

    enum Shape { NON_ACTOR, ACTOR }

    /** A stand-in for the size a post header's kind or model holds, named and ordered as 588's are. */
    enum ActorSize { SIZE_16, SIZE_20, SIZE_24, SIZE_28, SIZE_32, SIZE_40, SIZE_52, SIZE_54, SIZE_60, SIZE_72, SIZE_96, SIZE_132, SIZE_172 }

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
        assertSame(ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_40));
        assertSame(ActorSize.SIZE_32, ProfilePictures.postActorSize(ActorSize.SIZE_32));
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
        assertSame("the author's picture", ActorSize.SIZE_52, ProfilePictures.postActorSize(ActorSize.SIZE_40));
        assertSame("a smaller picture keeps its share", ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_32));
        assertEquals(Integer.valueOf(52), ProfilePictures.postPictureOverride(40));
        assertEquals("a bigger override keeps its share", Integer.valueOf(72), ProfilePictures.postPictureOverride(52));
        Settings.POST_PICTURE_SIZE.save("40");
        Integer same = 40;
        assertSame("an override the size leaves alone is the same one", same, ProfilePictures.postPictureOverride(same));
        Settings.POST_PICTURE_SIZE.save("50");
        assertEquals("the comments row isn't the posts row", 40f, ProfilePictures.commentPictureDp(40f), 0f);

        Settings.POST_PICTURE_SIZE.save("200");
        assertSame("past the largest", ActorSize.SIZE_96, ProfilePictures.postActorSize(ActorSize.SIZE_40));
        Settings.POST_PICTURE_SIZE.save("1");
        assertSame("under the smallest", ActorSize.SIZE_32, ProfilePictures.postActorSize(ActorSize.SIZE_40));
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
        assertSame("the posts row isn't the comments row", ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_40));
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
        assertSame(ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_40));
        assertEquals(40f, ProfilePictures.commentPictureDp(40f), 0f);
        assertSame(Size.SIZE_40, ProfilePictures.commentPictureSize(Size.SIZE_40, 60f));
        assertSame(Shape.ACTOR, ProfilePictures.postPictureShape(Shape.ACTOR));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertSame(ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_40));
            assertEquals(24f, ProfilePictures.replyPictureDp(24f), 0f);
            assertSame(Shape.ACTOR, ProfilePictures.commentPictureShape(Shape.ACTOR));
        });
        assertSame("on again after the pause", ActorSize.SIZE_72, ProfilePictures.postActorSize(ActorSize.SIZE_40));
    }

    @Test
    public void everyKindOfPostHeaderTakesItsShareOfTheTypedSize() {
        Settings.POST_PICTURE_SIZE.save("72");
        // 588's header kinds: DEFAULT holds SIZE_40, SMALL SIZE_32, INNER SIZE_28, RESPONSIVE_POST SIZE_20.
        assertSame("a post's author", ActorSize.SIZE_72, ProfilePictures.postActorSize(ActorSize.SIZE_40));
        assertSame("32 of 40 is 57.6 of 72, so 60", ActorSize.SIZE_60, ProfilePictures.postActorSize(ActorSize.SIZE_32));
        assertSame("28 of 40 is 50.4 of 72, so 52", ActorSize.SIZE_52, ProfilePictures.postActorSize(ActorSize.SIZE_28));
        assertSame("20 of 40 is 36 of 72, the larger on a tie", ActorSize.SIZE_40, ProfilePictures.postActorSize(ActorSize.SIZE_20));
        assertSame("a size the enum lacks picks the nearest it has", ActorSize.SIZE_132, ProfilePictures.postActorSize(ActorSize.SIZE_72));
        assertSame("not an enum", actor, ProfilePictures.postActorSize(actor));
        assertSame("a constant not named for a size", Shape.ACTOR, ProfilePictures.postActorSize(Shape.ACTOR));
        assertNull(ProfilePictures.postActorSize(null));
        assertEquals(0, ProfilePictures.dpOf("SIZE_"));
        assertEquals(0, ProfilePictures.dpOf("SIZE_4O"));
        assertEquals(172, ProfilePictures.dpOf("SIZE_172"));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SIZED + " 5"));
        assertFalse("a lookup threw: " + line, line.contains("threw") || line.contains("Threw"));
    }

    @Test
    public void theReelSwitchAndSizeStartOffInTheirPatch() {
        assertFalse(Settings.HIDE_REEL_PROFILE_PICTURES.defaultValue);
        assertEquals("", Settings.REEL_PICTURE_SIZE.defaultValue);
        assertTrue(PatchFamily.PROFILE_PICTURES.switches.contains(Settings.HIDE_REEL_PROFILE_PICTURES));
        assertFalse("the extension says it reaches reels before the patch says so", ProfilePictures.reelPicturesInBuild());
    }

    @Test
    public void theReelSwitchLeavesThePictureOffReelsOnly() {
        assertFalse("off, a reel lost its picture", ProfilePictures.reelPictureHidden(false));
        assertTrue("Facebook's own no-picture answer was overruled", ProfilePictures.reelPictureHidden(true));

        Settings.HIDE_REEL_PROFILE_PICTURES.save(true);
        assertTrue("a reel kept its picture", ProfilePictures.reelPictureHidden(false));
        assertSame("the reels switch hid a post header's picture", actor, ProfilePictures.feedPicture(actor));
        assertSame("the reels switch hid a comment's picture", picture, ProfilePictures.commentPicture(picture));

        Settings.HIDE_REEL_PROFILE_PICTURES.save(false);
        Settings.HIDE_FEED_PROFILE_PICTURES.save(true);
        Settings.HIDE_COMMENT_PROFILE_PICTURES.save(true);
        assertFalse("the posts and comments switches hid a reel's picture", ProfilePictures.reelPictureHidden(false));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.REEL_PICTURE_HIDDEN + " 1"));
    }

    @Test
    public void aTypedReelSizeIsDrawnAsTypedWithinTheRowsEnds() {
        assertEquals("blank keeps Facebook's", 40, ProfilePictures.reelPictureDp(40));
        Settings.REEL_PICTURE_SIZE.save("72");
        assertEquals(72, ProfilePictures.reelPictureDp(40));
        assertEquals("every place a reel plays takes the one size", 72, ProfilePictures.reelPictureDp(32));
        assertEquals("no size stays no size", 0, ProfilePictures.reelPictureDp(0));
        Settings.REEL_PICTURE_SIZE.save("500");
        assertEquals(ProfilePictures.REEL_SIZES_MAX, ProfilePictures.reelPictureDp(40));
        Settings.REEL_PICTURE_SIZE.save("1");
        assertEquals(ProfilePictures.REEL_SIZES_MIN, ProfilePictures.reelPictureDp(40));
        Settings.REEL_PICTURE_SIZE.save("4000");
        assertEquals("too many digits keeps Facebook's", 40, ProfilePictures.reelPictureDp(40));
        assertEquals(0, ProfilePictures.reelChosen(null));
        assertEquals(0, ProfilePictures.reelChosen("4x"));
        assertEquals(48, ProfilePictures.reelChosen(" 48 "));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SIZED + " 4"));
        assertFalse("a size threw: " + line, line.contains("threw") || line.contains("Threw"));
    }

    @Test
    public void pausedOrColdEveryReelKeepsFacebooksPicture() {
        Settings.HIDE_REEL_PROFILE_PICTURES.save(true);
        Settings.REEL_PICTURE_SIZE.save("72");
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertFalse("paused, a reel lost its picture", ProfilePictures.reelPictureHidden(false));
        assertEquals("paused, a reel's picture was sized", 40, ProfilePictures.reelPictureDp(40));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> {
            assertFalse("cold, a reel lost its picture", ProfilePictures.reelPictureHidden(false));
            assertEquals("cold, a reel's picture was sized", 36, ProfilePictures.reelPictureDp(36));
        });
        assertTrue("on again after the pause", ProfilePictures.reelPictureHidden(false));
        assertEquals("on again after the pause", 72, ProfilePictures.reelPictureDp(40));
    }
}
