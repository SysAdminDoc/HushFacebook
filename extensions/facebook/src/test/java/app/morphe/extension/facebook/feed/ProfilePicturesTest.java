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

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;

import java.util.function.Consumer;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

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
        Settings.SQUARE_REEL_PROFILE_PICTURES.resetToDefault();
        ProfilePictures.reelLiveRing(null); // drops a LIVE ring mark a test left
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
    public void theSquareSwitchSquaresAFriendsListRowAndOffLeavesItsOwnShape() {
        assertNull("off, the row keeps its own shape", ProfilePictures.friendPictureShape(Shape.class));
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        assertSame(Shape.NON_ACTOR, ProfilePictures.friendPictureShape(Shape.class));
        assertNull("no enum to name the square from", ProfilePictures.friendPictureShape(Object.class));
        assertNull("no type at all", ProfilePictures.friendPictureShape(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused", ProfilePictures.friendPictureShape(Shape.class));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertNull("cold", ProfilePictures.friendPictureShape(Shape.class)));
        assertSame("on again", Shape.NON_ACTOR, ProfilePictures.friendPictureShape(Shape.class));
        String line = statusLine();
        assertFalse("the hook threw: " + line, line.contains("threw") || line.contains("Threw"));
        assertTrue(line, line.endsWith("Counted: " + ProfilePictures.PICTURE_SQUARED + " 2"));
    }

    @Test
    public void theSquareSwitchSquaresAProfilesFriendsTileAndOffLeavesItRound() {
        assertSame("off, the tile stays round", Shape.ACTOR, ProfilePictures.friendTileShape(Shape.ACTOR));
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        assertSame(Shape.NON_ACTOR, ProfilePictures.friendTileShape(Shape.ACTOR));
        assertSame("already square", Shape.NON_ACTOR, ProfilePictures.friendTileShape(Shape.NON_ACTOR));
        assertNull("no shape at all", ProfilePictures.friendTileShape(null));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", Shape.ACTOR, ProfilePictures.friendTileShape(Shape.ACTOR));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame("cold", Shape.ACTOR, ProfilePictures.friendTileShape(Shape.ACTOR)));
        assertSame("on again", Shape.NON_ACTOR, ProfilePictures.friendTileShape(Shape.ACTOR));
        String line = statusLine();
        assertFalse("the hook threw: " + line, line.contains("threw") || line.contains("Threw"));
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

    /** A stand-in for the design system's corner tokens, named as 588's are. */
    enum Corner {
        PROFILE_PHOTO_ACTOR_CORNER_RADIUS,
        PROFILE_PHOTO_NON_ACTOR_SMALL_CORNER_RADIUS,
        PROFILE_PHOTO_NON_ACTOR_MEDIUM_CORNER_RADIUS,
    }

    /** A Page's picture corner, 8 dp in the design system's default theme, and the story ring's 4 dp gap. */
    private static final int PAGE_CORNER_DP = 8;
    private static final int STORY_GAP_DP = 4;

    /** A story ring as 588 draws one: a 6 px line centered 47 px from the middle of a 100 px square. */
    private static final float MIDDLE = 50;
    private static final float RADIUS = 47;
    private static final float LINE = 6;

    private static float density() {
        return Resources.getSystem().getDisplayMetrics().density;
    }

    private static Paint line() {
        Paint paint = new Paint();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(LINE);
        paint.setColor(Color.BLACK);
        return paint;
    }

    private static RectF box() {
        return new RectF(MIDDLE - RADIUS, MIDDLE - RADIUS, MIDDLE + RADIUS, MIDDLE + RADIUS);
    }

    private static Bitmap drawn(Consumer<Canvas> draw) {
        Bitmap bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        draw.accept(new Canvas(bitmap));
        return bitmap;
    }

    private static boolean painted(Bitmap bitmap, float x, float y) {
        return Color.alpha(bitmap.getPixel((int) x, (int) y)) != 0;
    }

    private static float length(Path path) {
        PathMeasure measure = new PathMeasure(path, false);
        float total = 0;
        do {
            total += measure.getLength();
        } while (measure.nextContour());
        return total;
    }

    private static GradientDrawable oval() {
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        return ring;
    }

    @Test
    public void theReelSquareSwitchStartsOffInItsPatch() {
        assertFalse(Settings.SQUARE_REEL_PROFILE_PICTURES.defaultValue);
        assertTrue(PatchFamily.PROFILE_PICTURES.switches.contains(Settings.SQUARE_REEL_PROFILE_PICTURES));
        assertFalse("the extension says it squares reels before the patch says so", ProfilePictures.reelSquareInBuild());
    }

    @Test
    public void theReelSquareSwitchGivesAReelsPictureAndItsBorderAPagesShape() {
        assertSame("off, a reel's picture was squared", Shape.ACTOR, ProfilePictures.reelPictureShape(Shape.ACTOR));
        assertSame("off, a reel's border was squared", Corner.PROFILE_PHOTO_ACTOR_CORNER_RADIUS,
                ProfilePictures.reelPictureCorners(Corner.PROFILE_PHOTO_ACTOR_CORNER_RADIUS));
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        assertSame("the posts and comments switch squared a reel", Shape.ACTOR, ProfilePictures.reelPictureShape(Shape.ACTOR));

        Settings.SQUARE_PROFILE_PICTURES.save(false);
        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        assertSame(Shape.NON_ACTOR, ProfilePictures.reelPictureShape(Shape.ACTOR));
        assertSame("a square picture changed", Shape.NON_ACTOR, ProfilePictures.reelPictureShape(Shape.NON_ACTOR));
        assertSame(Corner.PROFILE_PHOTO_NON_ACTOR_MEDIUM_CORNER_RADIUS,
                ProfilePictures.reelPictureCorners(Corner.PROFILE_PHOTO_ACTOR_CORNER_RADIUS));
        assertSame("another corner changed", Corner.PROFILE_PHOTO_NON_ACTOR_SMALL_CORNER_RADIUS,
                ProfilePictures.reelPictureCorners(Corner.PROFILE_PHOTO_NON_ACTOR_SMALL_CORNER_RADIUS));
        assertSame("something that isn't a shape changed", actor, ProfilePictures.reelPictureShape(actor));
        assertSame("the reels switch squared a post", Shape.ACTOR, ProfilePictures.postPictureShape(Shape.ACTOR));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SQUARED + " 1"));
        assertFalse("a shape threw: " + line, line.contains("threw") || line.contains("Threw"));
    }

    @Test
    public void theStoryAndLiveRingsStandOffThePicturesCornerByTheirGap() {
        // The picture's corner plus the gap, less half the line, drawn centered on it.
        assertEquals(PAGE_CORNER_DP + STORY_GAP_DP - LINE / 2, ProfilePictures.storyRingCorner(RADIUS, LINE, 1), 0.001f);
        assertEquals(2 * (PAGE_CORNER_DP + STORY_GAP_DP) - LINE / 2, ProfilePictures.storyRingCorner(RADIUS, LINE, 2), 0.001f);
        assertEquals("never rounder than a circle", 10, ProfilePictures.storyRingCorner(10, LINE, 3), 0.001f);
        assertEquals("never less than square", 0, ProfilePictures.storyRingCorner(RADIUS, 30, 1), 0.001f);
        // 588's LIVE ring: 10 px of padding and a 6 px line, both in pixels.
        assertEquals(PAGE_CORNER_DP * 3 + 10 - 3, ProfilePictures.liveRingCorner(3), 0.001f);
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void theStoryRingAroundAReelsPictureIsARoundedSquareWithTheSwitchOn() {
        float corner = ProfilePictures.storyRingCorner(RADIUS, LINE, density());
        float rounded = MIDDLE - RADIUS + corner - corner / (float) Math.sqrt(2);
        float circle = MIDDLE - RADIUS / (float) Math.sqrt(2);

        Bitmap off = drawn(canvas -> ProfilePictures.reelStoryRing(canvas, MIDDLE, MIDDLE, RADIUS, line()));
        assertTrue("off, the ring isn't Facebook's circle", painted(off, circle, circle));
        assertFalse("off, the ring has a corner", painted(off, rounded, rounded));

        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        Bitmap on = drawn(canvas -> ProfilePictures.reelStoryRing(canvas, MIDDLE, MIDDLE, RADIUS, line()));
        assertTrue("on, the ring has no rounded corner", painted(on, rounded, rounded));
        assertTrue("on, the ring has no bottom right corner", painted(on, 100 - rounded, 100 - rounded));
        assertTrue("on, the ring lost its top", painted(on, MIDDLE, MIDDLE - RADIUS));
        assertFalse("on, the ring is still a circle", painted(on, circle, circle));

        // The colored arc: the same share of the rounded outline, from the same place, either way round.
        Bitmap quarter = drawn(canvas -> ProfilePictures.reelStoryRingArc(canvas, box(), -90, 90, 0, line()));
        assertTrue("a quarter from the top missed the top right corner", painted(quarter, 100 - rounded, rounded));
        assertFalse("a quarter from the top reached the top left corner", painted(quarter, rounded, rounded));
        assertFalse("a quarter from the top reached the bottom", painted(quarter, rounded, 100 - rounded));
        Bitmap back = drawn(canvas -> ProfilePictures.reelStoryRingArc(canvas, box(), -90, -90, 0, line()));
        assertTrue("a quarter back from the top missed the top left corner", painted(back, rounded, rounded));
        assertFalse("a quarter back from the top went right", painted(back, 100 - rounded, rounded));
        Bitmap whole = drawn(canvas -> ProfilePictures.reelStoryRingArc(canvas, box(), -90, 360, 0, line()));
        assertTrue("a whole ring missed a corner", painted(whole, rounded, 100 - rounded) && painted(whole, 100 - rounded, 100 - rounded));

        Settings.SQUARE_REEL_PROFILE_PICTURES.save(false);
        Bitmap arc = drawn(canvas -> ProfilePictures.reelStoryRingArc(canvas, box(), -90, 90, 0, line()));
        assertTrue("off, the arc isn't Facebook's", painted(arc, 100 - circle, circle));
        assertFalse("off, the arc has a corner", painted(arc, 100 - rounded, rounded));
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SQUARED + " 1"));
        assertFalse("a ring threw: " + line, line.contains("threw") || line.contains("Threw"));
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void anArcsShareOfTheOutlineWrapsPastTwelveOClock() {
        RectF box = box();
        float corner = PAGE_CORNER_DP + STORY_GAP_DP - LINE / 2;
        float whole = length(ProfilePictures.outlinePart(box, corner, -90, 360));
        assertEquals("the outline", 4 * (2 * RADIUS - 2 * corner) + 2 * Math.PI * corner, whole, 0.5);
        assertEquals(whole / 4, length(ProfilePictures.outlinePart(box, corner, -90, 90)), 0.5);
        assertEquals("from nine o'clock past twelve", whole * 3 / 4, length(ProfilePictures.outlinePart(box, corner, 180, 270)), 0.5);
        assertEquals("back from three o'clock", whole / 8, length(ProfilePictures.outlinePart(box, corner, 0, -45)), 0.5);
        assertEquals("back from three o'clock past twelve", whole / 2, length(ProfilePictures.outlinePart(box, corner, 0, -180)), 0.5);
    }

    @Test
    public void onlyAReelAuthorsLiveRingTurnsSquare() {
        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        GradientDrawable elsewhere = oval();
        ProfilePictures.reelLiveRing(elsewhere);
        assertEquals("a LIVE ring off reels was squared", GradientDrawable.OVAL, elsewhere.getShape());

        GradientDrawable reel = oval();
        ProfilePictures.reelLiveRingNext();
        ProfilePictures.reelLiveRing(reel);
        assertEquals("a reel author's LIVE ring stayed round", GradientDrawable.RECTANGLE, reel.getShape());
        assertEquals(ProfilePictures.liveRingCorner(density()), reel.getCornerRadius(), 0.001f);
        GradientDrawable next = oval();
        ProfilePictures.reelLiveRing(next);
        assertEquals("the reel's mark carried over to the next ring", GradientDrawable.OVAL, next.getShape());

        Settings.SQUARE_REEL_PROFILE_PICTURES.save(false);
        GradientDrawable off = oval();
        ProfilePictures.reelLiveRingNext();
        ProfilePictures.reelLiveRing(off);
        assertEquals("off, a reel author's LIVE ring was squared", GradientDrawable.OVAL, off.getShape());
        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        GradientDrawable later = oval();
        ProfilePictures.reelLiveRing(later);
        assertEquals("the mark outlived its ring", GradientDrawable.OVAL, later.getShape());
        String line = statusLine();
        assertTrue(line, line.contains("Counted: " + ProfilePictures.PICTURE_SQUARED + " 1"));
    }

    @Test
    public void aGroupReelsMemberPictureGetsAPagesCornerWithTheSwitchOn() {
        assertEquals("off, a group reel's picture got a corner", 0, ProfilePictures.reelGroupPictureCorner());
        Settings.SQUARE_PROFILE_PICTURES.save(true);
        assertEquals("the posts and comments switch cut a group reel's picture", 0, ProfilePictures.reelGroupPictureCorner());
        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        assertEquals(Math.max(1, Math.round(PAGE_CORNER_DP * density())), ProfilePictures.reelGroupPictureCorner());
    }

    @Test
    public void pausedOrColdAReelKeepsItsRoundPicture() {
        Settings.SQUARE_REEL_PROFILE_PICTURES.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertRound("paused");
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertRound("cold"));
        assertSame("on again after the pause", Shape.NON_ACTOR, ProfilePictures.reelPictureShape(Shape.ACTOR));
        assertTrue("on again after the pause", ProfilePictures.reelGroupPictureCorner() > 0);
    }

    private static void assertRound(String when) {
        assertSame(when + ", a reel's picture was squared", Shape.ACTOR, ProfilePictures.reelPictureShape(Shape.ACTOR));
        assertSame(when + ", a reel's border was squared", Corner.PROFILE_PHOTO_ACTOR_CORNER_RADIUS,
                ProfilePictures.reelPictureCorners(Corner.PROFILE_PHOTO_ACTOR_CORNER_RADIUS));
        assertEquals(when + ", a group reel's picture got a corner", 0, ProfilePictures.reelGroupPictureCorner());
        GradientDrawable ring = oval();
        ProfilePictures.reelLiveRingNext();
        ProfilePictures.reelLiveRing(ring);
        assertEquals(when + ", a reel author's LIVE ring was squared", GradientDrawable.OVAL, ring.getShape());
    }
}
