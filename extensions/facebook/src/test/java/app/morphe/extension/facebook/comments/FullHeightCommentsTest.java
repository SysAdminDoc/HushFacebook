/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.media.TapClock;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Open comments at full height (#179): with its switch on, a sheet asked to open part way up opens
 * at one, the full height, each split-screen launcher is told to answer no, and a full-height sheet
 * is told it fills the screen, each counted. Facebook's own full height, and any share that isn't a
 * fraction, come back as they were. A sheet's header holding a video, the reel above its comments,
 * is hidden, at once or at the first layout after the video lands, and so is a watch-and-comment
 * sheet's header over the reel playing behind it, while a post's header stays. With Tap a reel
 * above its comments on (#315), a part-height sheet opened from the reel viewer stays open on a tap
 * outside it and passes that tap on, counted, and one from anywhere else is left to Facebook. The
 * Reels tab's full-screen sheet keeps a tap on the reel showing through its header for the reel,
 * counted, while the sound button and a drag keep theirs, and with no reel found the tap closes it.
 * Off, paused, or before the settings are ready, nothing changes.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FullHeightCommentsTest {
    /** The share of the screen a reel's comment sheet asks for on 583. */
    private static final float REEL_SHEET = 0.66f;

    /** The header's id in 583, which the patch reads from Facebook's comments helper. */
    private static final int HEADER = 0x7f0a0612;

    private static Context context() {
        return RuntimeEnvironment.getApplication();
    }

    /** A sheet's views as Facebook's comments helper gets them: the header over the comment list. */
    private static ViewGroup sheet(View inHeader) {
        LinearLayout content = new LinearLayout(context());
        FrameLayout header = new FrameLayout(context());
        header.setId(HEADER);
        header.addView(inHeader);
        content.addView(header);
        content.addView(new FrameLayout(context()));
        return content;
    }

    /** A video a few hosts down, the way Litho mounts the reel's player in the header. */
    private static View hostedVideo() {
        FrameLayout outer = new FrameLayout(context());
        FrameLayout inner = new FrameLayout(context());
        inner.addView(new TextureView(context()));
        outer.addView(inner);
        return outer;
    }

    private static View header(ViewGroup sheet) {
        return sheet.findViewById(HEADER);
    }

    private static void layOut(ViewGroup sheet) {
        header(sheet).getViewTreeObserver().dispatchOnGlobalLayout();
    }

    /** A part-height sheet's dialog over a screen, set to close on a tap outside it the way Facebook's is. */
    private static Dialog sheetDialog() {
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        Dialog dialog = new Dialog(screen);
        dialog.setCanceledOnTouchOutside(true);
        return dialog;
    }

    private static boolean passesTouchesOn(Dialog dialog) {
        return (dialog.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0;
    }

    private static boolean leftToFacebook(Dialog dialog) {
        return shadowOf(dialog).isCancelableOnTouchOutside() && !passesTouchesOn(dialog);
    }

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private BooleanSupplier bridge;

    @Before
    public void start() {
        HookStatus.clear();
        FullHeightComments.screenDownAt = Long.MIN_VALUE;
        bridge = FullHeightComments.reelTap;
        FullHeightComments.reelTap = () -> {
            reelTaps++;
            return reelFound;
        };
    }

    @After
    public void restore() {
        FullHeightComments.reelTap = bridge;
        PauseForTests.resume();
        Settings.COMMENTS_HEIGHT.resetToDefault();
        Settings.TAP_REELS_ABOVE_COMMENTS.resetToDefault();
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.FULL_HEIGHT_COMMENTS + ":")) return line;
        }
        return null;
    }

    @Test
    public void onAPartSheetOpensAtFullHeightAndTheSplitScreenIsPassedOverEachCounted() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertEquals("a reel's sheet stayed part way up", 1f, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertEquals("a server share stayed part way up", 1f, FullHeightComments.sheetHeight(0.75f), 0f);
        assertEquals("Facebook's full height changed", 1f, FullHeightComments.sheetHeight(1f), 0f);
        assertEquals("a zero share was raised", 0f, FullHeightComments.sheetHeight(0f), 0f);
        assertEquals("a share over one was lowered", 1.5f, FullHeightComments.sheetHeight(1.5f), 0f);
        assertTrue("the split screen opened", FullHeightComments.skipSplitScreen());
        assertTrue("a full-height sheet was drawn as a box", FullHeightComments.fillsScreen(1f));
        assertFalse("a part sheet was made full screen", FullHeightComments.fillsScreen(REEL_SHEET));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 8, 3 found, 0 missing. Counted: "
                + FullHeightComments.SHEET_RAISED + " 2, " + FullHeightComments.SPLIT_SCREEN_SKIPPED + " 1, "
                + FullHeightComments.SCREEN_FILLED + " 1",
                statusLine());
    }

    /**
     * Half height: a sheet asked to open higher than half the screen opens at half, counted, a lower
     * one and Facebook's full height stay, the split screen is passed over for that sheet and the
     * description's "more" expands in place, while nothing is told it fills the screen.
     */
    @Test
    public void atHalfHeightATallSheetOpensAtHalfAndTheVideoAboveKeepsPlaying() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.HALF);
        assertEquals("a reel's sheet wasn't halved", 0.5f, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertEquals("a server share wasn't halved", 0.5f, FullHeightComments.sheetHeight(0.75f), 0f);
        assertEquals("a sheet already under half was changed", 0.4f, FullHeightComments.sheetHeight(0.4f), 0f);
        assertEquals("a half sheet was changed", 0.5f, FullHeightComments.sheetHeight(0.5f), 0f);
        assertEquals("a post's full sheet was halved", 1f, FullHeightComments.sheetHeight(1f), 0f);
        assertTrue("the split screen opened", FullHeightComments.skipSplitScreen());
        assertFalse("a reel description's more still opened the comments",
                FullHeightComments.descriptionOpensComments(true));
        assertFalse("a full sheet was drawn as a box at half height", FullHeightComments.fillsScreen(1f));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 8, 4 found, 0 missing. Counted: "
                + FullHeightComments.SHEET_HALVED + " 2, " + FullHeightComments.SPLIT_SCREEN_SKIPPED + " 1, "
                + FullHeightComments.DESCRIPTION_EXPANDED + " 1",
                statusLine());

        // The reel above the comments is what half height leaves room for, so its header stays.
        ViewGroup reel = sheet(hostedVideo());
        FullHeightComments.watchHeader(reel, HEADER, false);
        layOut(reel);
        assertEquals("the reel above a half sheet was hidden", View.VISIBLE, header(reel).getVisibility());
        ViewGroup watch = sheet(new FrameLayout(context()));
        FullHeightComments.watchHeader(watch, HEADER, true);
        layOut(watch);
        assertEquals("the Reels tab's reel behind a half sheet was hidden", View.VISIBLE, header(watch).getVisibility());
    }

    @Test
    public void atFacebooksHeightNothingChanges() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FACEBOOK);
        assertEquals(REEL_SHEET, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertFalse(FullHeightComments.skipSplitScreen());
        assertTrue(FullHeightComments.descriptionOpensComments(true));
        assertFalse(FullHeightComments.fillsScreen(1f));
    }

    /**
     * An ad's Comment button or comment bar (#586): at Facebook's height what the gate read about
     * the ad comes back empty, counted, so the gate checks it like any other post. A post that isn't
     * an ad read nothing and stays that way, uncounted. At full or half height the split screen is
     * passed over anyway, so the ad keeps what was read.
     */
    @Test
    public void atFacebooksHeightAnAdsCommentsGoToTheSplitScreenLikeAnyReels() {
        Object ad = new Object();
        assertNull("a post that isn't an ad was given an ad", FullHeightComments.sponsoredGate(null));
        assertNull("an ad kept the regular sheet", FullHeightComments.sponsoredGate(ad));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 2, 1 found, 0 missing. Counted: "
                + FullHeightComments.SPONSORED_SPLIT + " 1", statusLine());

        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertEquals("at full height an ad lost what was read", ad, FullHeightComments.sponsoredGate(ad));
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.HALF);
        assertEquals("at half height an ad lost what was read", ad, FullHeightComments.sponsoredGate(ad));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 4, 1 found, 0 missing. Counted: "
                + FullHeightComments.SPONSORED_SPLIT + " 1", statusLine());
    }

    @Test
    public void pausedOrBeforeTheSettingsAreReadyAnAdKeepsTheRegularSheet() {
        Object ad = new Object();
        SettingsContextRule.withoutContext(() ->
                assertEquals("an ad lost what was read before the settings were ready", ad, FullHeightComments.sponsoredGate(ad)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals("paused, an ad lost what was read", ad, FullHeightComments.sponsoredGate(ad));
    }

    /**
     * A reel swiped to from a long feed video's viewer (#586): at Facebook's height that viewer's
     * host comes back as the reel viewer's, counted, so the gate checks the flags every other reel
     * gets. The hosts the gate already checks, any other host and no host come back null, uncounted,
     * and at full or half height the long video's viewer keeps its own host too.
     */
    @Test
    public void atFacebooksHeightAReelInALongVideosViewerIsCheckedForTheSplitScreenLikeAnyReel() {
        assertEquals("the long video's viewer kept its host", FullHeightComments.REEL_VIEWER_HOST,
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
        for (String host : new String[]{FullHeightComments.REEL_VIEWER_HOST, "UNIFIED_PLAYER_VDD_IN_WARION",
                "FB_SHORTS_IN_WATCH_TAB", "SPLIT_SCREEN", "ENGAGEMENT_STATE", null}) {
            assertNull(host + " was given another host", FullHeightComments.splitScreenHost(host));
        }
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 7, 1 found, 0 missing. Counted: "
                + FullHeightComments.HOST_SPLIT + " 1", statusLine());

        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertNull("at full height the long video's viewer was given another host",
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.HALF);
        assertNull("at half height the long video's viewer was given another host",
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 9, 1 found, 0 missing. Counted: "
                + FullHeightComments.HOST_SPLIT + " 1", statusLine());
    }

    @Test
    public void pausedOrBeforeTheSettingsAreReadyALongVideosViewerKeepsItsHost() {
        SettingsContextRule.withoutContext(() ->
                assertNull("the long video's viewer was given another host before the settings were ready",
                        FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST)));
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertNull("paused, the long video's viewer was given another host",
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
    }

    /**
     * #686: Tap a reel above its comments works through the sheet that stops part way up, and the
     * split screen an ad's reel and a reel swiped to from a long feed video went to (#586) has no
     * such sheet, so a tap on the reel above the comments stopped reaching it on 0.27.0. With the
     * switch on, both keep what the gate read, uncounted, and the sheet Facebook opens for them.
     */
    @Test
    public void tapAReelAboveItsCommentsKeepsTheSheetItTapsThrough() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Object ad = new Object();
        assertEquals("an ad's reel went to the split screen", ad, FullHeightComments.sponsoredGate(ad));
        assertNull("a reel from a long video's viewer went to the split screen",
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 2, 2 found, 0 missing", statusLine());

        Settings.TAP_REELS_ABOVE_COMMENTS.save(false);
        assertNull("with the switch off an ad kept the regular sheet", FullHeightComments.sponsoredGate(ad));
        assertEquals("with the switch off the long video's viewer kept its host", FullHeightComments.REEL_VIEWER_HOST,
                FullHeightComments.splitScreenHost(FullHeightComments.LONG_VIDEO_HOST));
    }

    @Test
    public void pausedAtHalfHeightASheetKeepsFacebooksShare() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.HALF);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(REEL_SHEET, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertFalse(FullHeightComments.skipSplitScreen());
    }

    @Test
    public void onTheVideoAboveASheetsCommentsIsHiddenAndCounted() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        ViewGroup sheet = sheet(hostedVideo());
        FullHeightComments.watchHeader(sheet, HEADER, false);
        assertEquals("the reel above the comments still shows", View.GONE, header(sheet).getVisibility());
        assertEquals("the comment list was hidden", View.VISIBLE, sheet.getChildAt(1).getVisibility());
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullHeightComments.VIDEO_HIDDEN + " 1", statusLine());
    }

    @Test
    public void aVideoThatLandsAfterTheSetupIsHiddenAtTheNextLayout() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        FrameLayout host = new FrameLayout(context());
        ViewGroup sheet = sheet(host);
        FullHeightComments.watchHeader(sheet, HEADER, false);
        assertEquals("a header without a video was hidden", View.VISIBLE, header(sheet).getVisibility());
        host.addView(new SurfaceView(context()));
        layOut(sheet);
        assertEquals("the video that landed later still shows", View.GONE, header(sheet).getVisibility());
    }

    @Test
    public void aWatchAndCommentSheetsSeeThroughHeaderIsHiddenAndCounted() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        // The Reels tab's sheet: the header is an empty tap area over the reel playing behind it.
        ViewGroup sheet = sheet(new FrameLayout(context()));
        FullHeightComments.watchHeader(sheet, HEADER, true);
        assertEquals("the reel behind the sheet still shows above the comments", View.GONE, header(sheet).getVisibility());
        assertEquals("the comment list was hidden", View.VISIBLE, sheet.getChildAt(1).getVisibility());
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullHeightComments.VIDEO_HIDDEN + " 1", statusLine());
    }

    @Test
    public void aWatchAndCommentHeaderShownAgainIsHiddenAtTheNextLayout() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        ViewGroup sheet = sheet(new FrameLayout(context()));
        FullHeightComments.watchHeader(sheet, HEADER, true);
        header(sheet).setVisibility(View.VISIBLE);
        layOut(sheet);
        assertEquals("the header Facebook showed again stayed", View.GONE, header(sheet).getVisibility());
    }

    @Test
    public void offOrPausedAWatchAndCommentSheetKeepsItsHeader() {
        ViewGroup off = sheet(new FrameLayout(context()));
        FullHeightComments.watchHeader(off, HEADER, true);
        layOut(off);
        assertEquals("off, the header over the reel was hidden", View.VISIBLE, header(off).getVisibility());

        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ViewGroup paused = sheet(new FrameLayout(context()));
        FullHeightComments.watchHeader(paused, HEADER, true);
        layOut(paused);
        assertEquals("paused, the header over the reel was hidden", View.VISIBLE, header(paused).getVisibility());
    }

    @Test
    public void aPostsHeaderStays() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        TextView reactions = new TextView(context());
        reactions.setText("You and 23 others");
        ViewGroup sheet = sheet(reactions);
        FullHeightComments.watchHeader(sheet, HEADER, false);
        layOut(sheet);
        assertEquals("a post's reactions were hidden", View.VISIBLE, header(sheet).getVisibility());
    }

    @Test
    public void aSheetSetUpTwiceIsWatchedOnce() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        FrameLayout host = new FrameLayout(context());
        ViewGroup sheet = sheet(host);
        FullHeightComments.watchHeader(sheet, HEADER, false);
        host.addView(new TextureView(context()));
        // The second set-up stops at the header already watched, so the video it now holds waits
        // for the first watch's next layout instead of being hidden by a second one.
        FullHeightComments.watchHeader(sheet, HEADER, false);
        assertEquals(View.VISIBLE, header(sheet).getVisibility());
        layOut(sheet);
        assertEquals(View.GONE, header(sheet).getVisibility());
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 2, 1 found, 0 missing. Counted: "
                + FullHeightComments.VIDEO_HIDDEN + " 1", statusLine());
    }

    @Test
    public void aSheetWithoutTheHeaderOrViewsIsLeftAlone() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        FullHeightComments.watchHeader(null, HEADER, false);
        ViewGroup sheet = sheet(hostedVideo());
        FullHeightComments.watchHeader(sheet, HEADER + 1, false);
        assertEquals(View.VISIBLE, header(sheet).getVisibility());
    }

    @Test
    public void offOrPausedTheVideoAboveTheCommentsStays() {
        ViewGroup off = sheet(hostedVideo());
        FullHeightComments.watchHeader(off, HEADER, false);
        layOut(off);
        assertEquals("off, the reel above the comments was hidden", View.VISIBLE, header(off).getVisibility());

        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        ViewGroup paused = sheet(hostedVideo());
        FullHeightComments.watchHeader(paused, HEADER, false);
        layOut(paused);
        assertEquals("paused, the reel above the comments was hidden", View.VISIBLE, header(paused).getVisibility());
    }

    @Test
    public void pausedAfterTheSetupALaterVideoStays() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        FrameLayout host = new FrameLayout(context());
        ViewGroup sheet = sheet(host);
        FullHeightComments.watchHeader(sheet, HEADER, false);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        host.addView(new TextureView(context()));
        layOut(sheet);
        assertEquals(View.VISIBLE, header(sheet).getVisibility());
    }

    @Test
    public void notANumberIsNotFullScreen() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertFalse("NaN was made full screen", FullHeightComments.fillsScreen(Float.NaN));
    }

    @Test
    public void notANumberIsLeftAsItCame() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertTrue("NaN was changed", Float.isNaN(FullHeightComments.sheetHeight(Float.NaN)));
    }

    @Test
    public void onTappingAReelsDescriptionExpandsItInPlaceInsteadOfOpeningTheCommentsCounted() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        assertFalse("more on a reel's description opened the comments", FullHeightComments.descriptionOpensComments(true));
        assertFalse("a closed gate was opened", FullHeightComments.descriptionOpensComments(false));
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 2, 1 found, 0 missing. Counted: "
                + FullHeightComments.DESCRIPTION_EXPANDED + " 1", statusLine());
    }

    @Test
    public void offTheSheetKeepsFacebooksHeightAndTheSplitScreenRuns() {
        assertEquals(REEL_SHEET, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertFalse(FullHeightComments.skipSplitScreen());
        assertFalse(FullHeightComments.fillsScreen(1f));
        assertTrue("off, a reel's description stopped opening the comments", FullHeightComments.descriptionOpensComments(true));
    }

    @Test
    public void pausedTheSheetKeepsFacebooksHeightAndTheSplitScreenRuns() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(REEL_SHEET, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
        assertFalse(FullHeightComments.skipSplitScreen());
        assertFalse(FullHeightComments.fillsScreen(1f));
        assertTrue("paused, a reel's description stopped opening the comments", FullHeightComments.descriptionOpensComments(true));
    }

    @Test
    public void beforeTheSettingsAreReadyNothingChanges() {
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        ViewGroup sheet = sheet(hostedVideo());
        SettingsContextRule.withoutContext(() -> {
            assertEquals(REEL_SHEET, FullHeightComments.sheetHeight(REEL_SHEET), 0f);
            assertFalse(FullHeightComments.skipSplitScreen());
            assertFalse(FullHeightComments.fillsScreen(1f));
            assertTrue(FullHeightComments.descriptionOpensComments(true));
            FullHeightComments.watchHeader(sheet, HEADER, false);
        });
        assertEquals("a sheet set up before the context lost its header", View.VISIBLE, header(sheet).getVisibility());
    }

    @Test
    public void onASheetOverTheReelViewerPassesTapsToTheReelEachCounted() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        // 20 is the Reels tab, the one Facebook's own tap-through takes; 24 and 36 reach the same viewer.
        for (int source : new int[] {20, 24, 36}) {
            Dialog dialog = sheetDialog();
            assertTrue("a sheet from surface " + source + " was left to Facebook",
                    FullHeightComments.tapThrough(dialog, source));
            assertFalse("a sheet from surface " + source + " still closes on a tap above it",
                    shadowOf(dialog).isCancelableOnTouchOutside());
            assertTrue("a sheet from surface " + source + " still keeps the tap", passesTouchesOn(dialog));
        }
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 3, 1 found, 0 missing. Counted: "
                + FullHeightComments.TAPS_THROUGH + " 3", statusLine());
    }

    @Test
    public void aSheetOpenedAwayFromTheReelViewerIsLeftToFacebook() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        // 23 is a profile's chain of videos, 0 a feed post: neither has a reel behind the sheet.
        for (int source : new int[] {23, 0, 1}) {
            Dialog dialog = sheetDialog();
            assertFalse("a sheet from surface " + source + " was set up", FullHeightComments.tapThrough(dialog, source));
            assertTrue("a sheet from surface " + source + " was changed", leftToFacebook(dialog));
        }
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 3, 1 found, 0 missing", statusLine());
    }

    @Test
    public void offPausedOrBeforeTheSettingsAreReadyASheetOverAReelIsLeftToFacebook() {
        Dialog off = sheetDialog();
        assertFalse(FullHeightComments.tapThrough(off, 20));
        assertTrue("off, the sheet was changed", leftToFacebook(off));

        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        Dialog paused = sheetDialog();
        assertFalse(FullHeightComments.tapThrough(paused, 20));
        assertTrue("paused, the sheet was changed", leftToFacebook(paused));
        PauseForTests.resume();

        Dialog early = sheetDialog();
        SettingsContextRule.withoutContext(() -> assertFalse(FullHeightComments.tapThrough(early, 20)));
        assertTrue("a sheet set up before the context was changed", leftToFacebook(early));
    }

    @Test
    public void aMissingDialogIsLeftToFacebook() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        assertFalse(FullHeightComments.tapThrough(null, 20));
    }

    /**
     * The Reels tab's sheet as 585 draws it: a see-through header over the comment list, the reel's
     * tap area filling it, whose tap closes the sheet, with the small sound button inside.
     */
    private ViewGroup reelsTabSheet(Activity screen) {
        LinearLayout content = new LinearLayout(screen);
        content.setOrientation(LinearLayout.VERTICAL);
        FrameLayout header = new FrameLayout(screen);
        header.setId(HEADER);
        FrameLayout tapArea = new FrameLayout(screen);
        tapArea.setOnClickListener(view -> closed++);
        View sound = new View(screen);
        sound.setOnClickListener(view -> sounds++);
        tapArea.addView(sound, new FrameLayout.LayoutParams(20, 20, Gravity.BOTTOM | Gravity.END));
        header.addView(tapArea, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        content.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 200));
        content.addView(new FrameLayout(screen), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return content;
    }

    private static void show(Activity screen, ViewGroup sheet) {
        screen.setContentView(sheet);
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static Activity screen() {
        return Robolectric.buildActivity(Activity.class).setup().get();
    }

    /** A finger down at one spot and up at another, in the sheet's own coordinates. */
    private static void touch(ViewGroup sheet, float x, float y, float toX, float toY) {
        long now = SystemClock.uptimeMillis();
        sheet.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0));
        if (toX != x || toY != y) {
            sheet.dispatchTouchEvent(MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_MOVE, toX, toY, 0));
        }
        sheet.dispatchTouchEvent(MotionEvent.obtain(now, now + 100, MotionEvent.ACTION_UP, toX, toY, 0));
        shadowOf(Looper.getMainLooper()).idle();
    }

    private static void tapReel(ViewGroup sheet) {
        touch(sheet, 30, 30, 30, 30);
    }

    private int closed;
    private int sounds;
    private int reelTaps;
    private boolean reelFound = true;

    @Test
    public void onATapOnTheReelAboveTheReelsTabsCommentsPlaysOrPausesItAndTheSheetStays() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = screen();
        ViewGroup sheet = reelsTabSheet(screen);
        show(screen, sheet);
        FullHeightComments.watchHeader(sheet, HEADER, true);
        tapReel(sheet);
        tapReel(sheet);
        assertEquals("the taps didn't reach the reel", 2, reelTaps);
        assertEquals("a tap on the reel closed the sheet", 0, closed);
        assertEquals("the header over the reel was hidden", View.VISIBLE, header(sheet).getVisibility());
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 1, 1 found, 0 missing. Counted: "
                + FullHeightComments.REEL_TAPPED + " 2", statusLine());
    }

    @Test
    public void aReelsTabSheetSetUpBeforeItsFirstLayoutTakesTheTapsOnceLaidOut() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = screen();
        ViewGroup sheet = reelsTabSheet(screen);
        // Facebook sets the views up before the sheet is laid out, when every view is still 0 by 0.
        FullHeightComments.watchHeader(sheet, HEADER, true);
        show(screen, sheet);
        tapReel(sheet);
        assertEquals(1, reelTaps);
        assertEquals(0, closed);
    }

    @Test
    public void theSoundButtonAndADragAboveTheCommentsKeepTheirOwnTouches() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = screen();
        ViewGroup sheet = reelsTabSheet(screen);
        show(screen, sheet);
        FullHeightComments.watchHeader(sheet, HEADER, true);
        View header = header(sheet);
        touch(sheet, header.getWidth() - 10, header.getHeight() - 10, header.getWidth() - 10, header.getHeight() - 10);
        assertEquals("the sound button lost its tap", 1, sounds);
        touch(sheet, 30, 30, 30, 150);
        assertEquals("a tap on the sound button or a drag played or paused the reel", 0, reelTaps);
        assertEquals("a drag closed the sheet", 0, closed);
    }

    /** Holding the reel tab's sheet above its comments is no tap either, however still the finger stays. */
    @Test
    public void aLongHoldAboveTheReelsTabsCommentsIsNoTap() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = screen();
        ViewGroup sheet = reelsTabSheet(screen);
        show(screen, sheet);
        FullHeightComments.watchHeader(sheet, HEADER, true);
        long down = SystemClock.uptimeMillis();
        sheet.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 30, 30, 0));
        sheet.dispatchTouchEvent(MotionEvent.obtain(down, down + ViewConfiguration.getLongPressTimeout() + 50,
                MotionEvent.ACTION_UP, 30, 30, 0));
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("a hold played or paused the reel", 0, reelTaps);
    }

    @Test
    public void withNoReelFoundATapAboveTheCommentsClosesTheSheetAsBefore() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        reelFound = false;
        Activity screen = screen();
        ViewGroup sheet = reelsTabSheet(screen);
        show(screen, sheet);
        FullHeightComments.watchHeader(sheet, HEADER, true);
        tapReel(sheet);
        assertEquals(1, reelTaps);
        assertEquals("the tap was lost", 1, closed);
        assertEquals(FamilyNames.FULL_HEIGHT_COMMENTS + ": invoked 1, 1 found, 0 missing", statusLine());
    }

    @Test
    public void offPausedOrOnAPostsSheetATapAboveTheCommentsClosesTheSheet() {
        Activity screen = screen();
        ViewGroup off = reelsTabSheet(screen);
        show(screen, off);
        FullHeightComments.watchHeader(off, HEADER, true);
        tapReel(off);
        assertEquals("off, the tap went to the reel", 1, closed);

        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        ViewGroup post = reelsTabSheet(screen);
        show(screen, post);
        FullHeightComments.watchHeader(post, HEADER, false);
        tapReel(post);
        assertEquals("a sheet that isn't over a reel sent its tap to one", 2, closed);

        ViewGroup paused = reelsTabSheet(screen);
        show(screen, paused);
        FullHeightComments.watchHeader(paused, HEADER, true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        tapReel(paused);
        assertEquals("paused, the tap went to the reel", 3, closed);
        assertEquals(0, reelTaps);
    }

    /** The reel's screen, its page taking taps, under a part-height sheet [tapThrough] let taps through, as on 590 (#731). */
    private Activity reelUnderSheet() {
        return reelUnderSheet(Activity.class);
    }

    /** A screen sharing the display with another app. */
    public static final class InSplitScreen extends Activity {
        @Override
        public boolean isInMultiWindowMode() {
            return true;
        }
    }

    private Activity reelUnderSheet(Class<? extends Activity> type) {
        Activity screen = Robolectric.buildActivity(type).setup().get();
        FrameLayout page = new FrameLayout(screen);
        page.setClickable(true);
        buttonAbove = new View(screen);
        buttonAbove.setClickable(true);
        page.addView(buttonAbove, new FrameLayout.LayoutParams(60, 60, Gravity.TOP | Gravity.LEFT));
        screen.setContentView(page, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        shadowOf(Looper.getMainLooper()).idle();
        sheetOver = new Dialog(screen);
        sheetOver.setCanceledOnTouchOutside(true);
        sheetOver.show();
        assertTrue(FullHeightComments.tapThrough(sheetOver, 24));
        return screen;
    }

    private Dialog sheetOver;
    /** A small button on the reel's page, like the Reels top bar's. */
    private View buttonAbove;

    /**
     * A finger down and up on [screen] at [x],[y], [moved] pixels lower on the way up, through Tap to
     * play's hook at the start of every Facebook screen's touch dispatch, the way the window behind a
     * tap-through sheet gets a tap outside it. Answers the lift as Facebook goes on to see it.
     */
    private static int tapOn(Activity screen, float x, float y, float moved) {
        long down = SystemClock.uptimeMillis();
        MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        TapClock.touch(screen, press);
        press.recycle();
        if (moved != 0) {
            MotionEvent move = MotionEvent.obtain(down, down + 30, MotionEvent.ACTION_MOVE, x, y + moved, 0);
            TapClock.touch(screen, move);
            move.recycle();
        }
        MotionEvent lift = MotionEvent.obtain(down, down + 60, MotionEvent.ACTION_UP, x, y + moved, 0);
        TapClock.touch(screen, lift);
        int action = lift.getActionMasked();
        lift.recycle();
        return action;
    }

    /**
     * #731 on 590: a sheet from surface 24 let taps through, yet a tap on the reel above it neither
     * played nor paused the reel. Facebook's own tap on the reel did nothing while the sheet was up,
     * so the tap goes to the reel through the player bridge, and Facebook gets a cancel in its place.
     */
    @Test
    public void aTapOnTheReelAboveASheetThatLetsTapsThroughPlaysOrPausesIt() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        assertEquals("Facebook still got the lift", MotionEvent.ACTION_CANCEL, tapOn(screen, 200, 150, 0));
        assertEquals(1, reelTaps);
        assertEquals("Facebook still got the lift", MotionEvent.ACTION_CANCEL, tapOn(screen, 200, 150, 0));
        assertEquals(2, reelTaps);
        assertTrue(statusLine(), statusLine().contains(FullHeightComments.REEL_TAPPED + " 2"));
        sheetOver.dismiss();
    }

    /** A finger down at [x],[y] outside [sheetOver]'s window, the way Android tells a sheet watching for them, then the wait. */
    private void touchOutside(long down, float x, float y) {
        View decor = sheetOver.getWindow().getDecorView();
        MotionEvent outside = MotionEvent.obtain(down, down, MotionEvent.ACTION_OUTSIDE, x, y, 0);
        decor.dispatchTouchEvent(outside);
        outside.recycle();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FullHeightComments.OUTSIDE_WAIT_MS + 50));
    }

    /**
     * #731 on a Poco with Android 17: no touch above the half-height sheet reached the screen behind
     * it, so the sheet, told of a touch outside it, plays or pauses the reel itself. A touch on a
     * button there is left alone, and the sheet stays open.
     */
    @Test
    public void aTouchTheScreenNeverGetsGoesToTheReelThroughTheSheet() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        reelUnderSheet();
        assertTrue("the sheet isn't told of touches outside it",
                (sheetOver.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH) != 0);
        touchOutside(SystemClock.uptimeMillis(), 200, 150);
        assertEquals(1, reelTaps);
        assertTrue("the sheet closed", sheetOver.isShowing());
        int[] at = new int[2];
        buttonAbove.getLocationOnScreen(at);
        touchOutside(SystemClock.uptimeMillis(), at[0] + 30, at[1] + 30);
        assertEquals("a button above the sheet played or paused the reel", 1, reelTaps);
        assertTrue(statusLine(), statusLine().contains(FullHeightComments.REEL_TAPPED + " 1"));
        sheetOver.dismiss();
    }

    /**
     * The sheet is told of touches in other apps too, beside Facebook in split screen or on the
     * phone's own bars, and Android gives those no place, 0,0. None of them is a tap on the reel.
     */
    @Test
    public void aTouchInAnotherAppIsNoTapOnTheReel() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        touchOutside(SystemClock.uptimeMillis(), 0, 0);
        assertEquals("a touch Android gave no place played or paused the reel", 0, reelTaps);
        touchOutside(SystemClock.uptimeMillis(), 200, screen.getWindow().getDecorView().getHeight() + 40);
        assertEquals("a touch below Facebook's window played or paused the reel", 0, reelTaps);
        sheetOver.dismiss();

        reelUnderSheet(InSplitScreen.class);
        touchOutside(SystemClock.uptimeMillis(), 200, 150);
        assertEquals("a touch in split screen played or paused the reel", 0, reelTaps);
        sheetOver.dismiss();
    }

    /** Holding the reel above the sheet is Facebook's own hold, not a tap, so it neither plays nor pauses it. */
    @Test
    public void aLongHoldAboveTheSheetIsNoTap() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        long down = SystemClock.uptimeMillis();
        MotionEvent press = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 200, 150, 0);
        TapClock.touch(screen, press);
        press.recycle();
        MotionEvent lift = MotionEvent.obtain(down, down + ViewConfiguration.getLongPressTimeout() + 50, MotionEvent.ACTION_UP,
                200, 150, 0);
        TapClock.touch(screen, lift);
        assertEquals("Facebook lost the end of the hold", MotionEvent.ACTION_UP, lift.getActionMasked());
        lift.recycle();
        assertEquals("a hold played or paused the reel", 0, reelTaps);
        sheetOver.dismiss();
    }

    /** Where the screen behind the sheet gets the touch too, as on the S22, only the screen's own check decides. */
    @Test
    public void aTouchTheScreenGetsTooIsLeftToTheScreensCheck() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        long down = SystemClock.uptimeMillis();
        assertEquals("the reel moved under its comments", MotionEvent.ACTION_CANCEL, tapOn(screen, 200, 150, 200));
        assertEquals("the screen took a drag for a tap", 0, reelTaps);
        touchOutside(down, 200, 150);
        assertEquals("a drag the screen saw went to the reel through the sheet", 0, reelTaps);
        sheetOver.dismiss();
    }

    @Test
    public void aButtonAboveTheSheetKeepsItsTap() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        int[] at = new int[2];
        buttonAbove.getLocationInWindow(at);
        assertEquals("a button above the sheet lost its tap", MotionEvent.ACTION_UP, tapOn(screen, at[0] + 30, at[1] + 30, 0));
        assertEquals(0, reelTaps);
        sheetOver.dismiss();
    }

    /** One [action] of the touch that began at [down], with a finger at each x,y pair of [at], through the hook. Answers it as Facebook sees it. */
    private static int send(Activity screen, long down, int action, float... at) {
        int fingers = at.length / 2;
        MotionEvent.PointerProperties[] who = new MotionEvent.PointerProperties[fingers];
        MotionEvent.PointerCoords[] where = new MotionEvent.PointerCoords[fingers];
        for (int i = 0; i < fingers; i++) {
            who[i] = new MotionEvent.PointerProperties();
            who[i].id = i;
            who[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            where[i] = new MotionEvent.PointerCoords();
            where[i].x = at[i * 2];
            where[i].y = at[i * 2 + 1];
        }
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, fingers, who, where,
                0, 0, 1, 1, 0, 0, 0, 0);
        TapClock.touch(screen, event);
        int seen = event.getActionMasked();
        event.recycle();
        return seen;
    }

    private static final int SECOND_DOWN = MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
    private static final int SECOND_UP = MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT);

    /**
     * #731 on 591: the sheet lets a swipe above it through as well as a tap, so the next reel came in
     * while the last one's comments stayed. Facebook's own sheet takes every touch outside it. From the
     * moment the finger swipes, Facebook gets cancels until it lifts, a second finger included, and the
     * next touch starts afresh.
     */
    @Test
    public void aSwipeAboveTheSheetLeavesTheReelWithItsComments() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        long down = SystemClock.uptimeMillis();
        assertEquals(MotionEvent.ACTION_DOWN, send(screen, down, MotionEvent.ACTION_DOWN, 200, 150));
        assertEquals("a finger that hasn't moved was held", MotionEvent.ACTION_MOVE,
                send(screen, down, MotionEvent.ACTION_MOVE, 200, 149));
        assertEquals("the reel followed the swipe", MotionEvent.ACTION_CANCEL,
                send(screen, down, MotionEvent.ACTION_MOVE, 200, 80));
        assertEquals("back where it started, the swipe went on", MotionEvent.ACTION_CANCEL,
                send(screen, down, MotionEvent.ACTION_MOVE, 200, 150));
        assertEquals(MotionEvent.ACTION_CANCEL, send(screen, down, SECOND_DOWN, 200, 150, 250, 150));
        assertEquals(MotionEvent.ACTION_CANCEL, send(screen, down, SECOND_UP, 200, 150, 250, 150));
        assertEquals("the swipe's lift reached Facebook", MotionEvent.ACTION_CANCEL,
                send(screen, down, MotionEvent.ACTION_UP, 200, 150));
        assertEquals("a swipe played or paused the reel", 0, reelTaps);
        assertTrue(statusLine(), statusLine().contains(FullHeightComments.REEL_HELD + " 1"));

        // Sideways goes to the reel's page or another tab, so it's held too.
        down = SystemClock.uptimeMillis();
        send(screen, down, MotionEvent.ACTION_DOWN, 200, 150);
        assertEquals(MotionEvent.ACTION_CANCEL, send(screen, down, MotionEvent.ACTION_MOVE, 80, 150));
        assertEquals(MotionEvent.ACTION_CANCEL, send(screen, down, MotionEvent.ACTION_UP, 80, 150));

        assertEquals("the tap after a swipe was lost", MotionEvent.ACTION_CANCEL, tapOn(screen, 200, 150, 0));
        assertEquals(1, reelTaps);
        sheetOver.dismiss();
        assertEquals("with the comments closed a swipe was held", MotionEvent.ACTION_UP, tapOn(screen, 200, 150, 200));
    }

    /** A swipe up or down that starts on a button moves the reel as well, while a drag along a bar there is the bar's. */
    @Test
    public void aSwipeFromAButtonIsHeldAndADragAlongOneIsnt() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        int[] at = new int[2];
        buttonAbove.getLocationInWindow(at);
        float x = at[0] + 30;
        float y = at[1] + 30;
        assertEquals("a swipe from a button moved the reel", MotionEvent.ACTION_CANCEL, tapOn(screen, x, y, 200));
        long down = SystemClock.uptimeMillis();
        send(screen, down, MotionEvent.ACTION_DOWN, x, y);
        assertEquals("a drag along a button was held", MotionEvent.ACTION_MOVE,
                send(screen, down, MotionEvent.ACTION_MOVE, x + 120, y + 5));
        assertEquals(MotionEvent.ACTION_UP, send(screen, down, MotionEvent.ACTION_UP, x + 120, y + 5));
        assertEquals(0, reelTaps);
        sheetOver.dismiss();
    }

    /** Two fingers down before either moves are a pinch, Facebook's or Pinch to zoom's, and stay theirs. */
    @Test
    public void aPinchAboveTheSheetStaysFacebooks() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        long down = SystemClock.uptimeMillis();
        send(screen, down, MotionEvent.ACTION_DOWN, 200, 150);
        assertEquals(SECOND_DOWN & MotionEvent.ACTION_MASK, send(screen, down, SECOND_DOWN, 200, 150, 250, 150));
        assertEquals("a pinch was held", MotionEvent.ACTION_MOVE,
                send(screen, down, MotionEvent.ACTION_MOVE, 100, 50, 350, 250));
        assertEquals(SECOND_UP & MotionEvent.ACTION_MASK, send(screen, down, SECOND_UP, 100, 50, 350, 250));
        assertEquals(MotionEvent.ACTION_UP, send(screen, down, MotionEvent.ACTION_UP, 100, 50));
        assertEquals("a pinch played or paused the reel", 0, reelTaps);
        sheetOver.dismiss();
    }

    /**
     * #731 on 591 (0.29.0, Open comments at half height): the sheet's window took the bottom half of
     * the screen, so the reel's page in the room above it was less than half the window tall, and
     * every tap there was read as a button and left to Facebook, which did nothing with it. Measured
     * against the room the sheet leaves, the page is the reel; a row across the top is still a button.
     */
    @Test
    public void aReelPageInTheRoomAboveAHalfHeightSheetIsTheReelNotAButton() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = Robolectric.buildActivity(Activity.class).setup().get();
        FrameLayout root = new FrameLayout(screen);
        screen.setContentView(root, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        shadowOf(Looper.getMainLooper()).idle();
        int tall = screen.getWindow().getDecorView().getHeight();
        View row = new View(screen);
        row.setClickable(true);
        root.addView(row, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 40, Gravity.TOP));
        View page = new View(screen);
        page.setClickable(true);
        FrameLayout.LayoutParams fitted = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                tall / 2 - 40, Gravity.TOP);
        fitted.topMargin = 40;
        root.addView(page, fitted);
        shadowOf(Looper.getMainLooper()).idle();
        // The sheet's window as Facebook's popover sizes it once the dialog is up: the screen's width,
        // half its height, at the bottom. Sized before show(), a floating window's layout goes back
        // to wrapping its content as its decor is made.
        sheetOver = new Dialog(screen);
        sheetOver.show();
        sheetOver.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, tall / 2);
        sheetOver.getWindow().setGravity(Gravity.BOTTOM);
        assertTrue(FullHeightComments.tapThrough(sheetOver, 24));

        int[] at = new int[2];
        page.getLocationInWindow(at);
        assertEquals("the reel above a half-height sheet was read as a button", MotionEvent.ACTION_CANCEL,
                tapOn(screen, at[0] + page.getWidth() / 2f, at[1] + page.getHeight() / 2f, 0));
        assertEquals(1, reelTaps);
        row.getLocationInWindow(at);
        assertEquals("a row across the top lost its tap", MotionEvent.ACTION_UP, tapOn(screen, at[0] + 100, at[1] + 20, 0));
        assertEquals(1, reelTaps);
        sheetOver.dismiss();
    }

    @Test
    public void withNoSheetUpTheSwitchOffOrNoReelTheTapStaysFacebooks() {
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        Activity screen = reelUnderSheet();
        reelFound = false;
        assertEquals("with no reel found the tap was lost", MotionEvent.ACTION_UP, tapOn(screen, 200, 150, 0));
        reelFound = true;
        Settings.TAP_REELS_ABOVE_COMMENTS.save(false);
        assertEquals(MotionEvent.ACTION_UP, tapOn(screen, 200, 150, 0));
        Settings.TAP_REELS_ABOVE_COMMENTS.save(true);
        sheetOver.dismiss();
        assertEquals("a closed sheet still took the tap", MotionEvent.ACTION_UP, tapOn(screen, 200, 150, 0));
        assertEquals(MotionEvent.ACTION_UP, tapOn(Robolectric.buildActivity(Activity.class).setup().get(), 200, 150, 0));
        assertFalse(statusLine(), statusLine().contains(FullHeightComments.REEL_TAPPED));
    }

    @Test
    public void tappingThroughHasItsOwnSwitch() {
        // Open comments at full height on doesn't turn it on; a full-height sheet never reaches it anyway.
        Settings.COMMENTS_HEIGHT.save(CommentsHeight.FULL);
        Dialog dialog = sheetDialog();
        assertFalse(FullHeightComments.tapThrough(dialog, 20));
        assertTrue(leftToFacebook(dialog));
    }
}
