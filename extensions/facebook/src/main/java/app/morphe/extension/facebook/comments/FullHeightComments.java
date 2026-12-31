/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.comments;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;

import app.morphe.extension.facebook.media.PauseUnderComments;
import app.morphe.extension.facebook.media.TapToPlay;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Open comments at full height (#179): the comment sheet fills the screen instead of opening part
 * way up.
 *
 * <p>The sheet's height is a fraction of the screen that its parameters carry from their
 * constructor to the popover fragment: one, Facebook's default, makes a phone's sheet full screen,
 * and anything less sizes the window to that share of the screen's height at the bottom. Reels ask
 * for two thirds, videos and some posts for a share a server value sets. The patch hands
 * {@link #sheetHeight} that fraction first thing in the constructor, and while Open comments at is
 * set to full height a share below one comes back as one. Set to half height, a share above a half
 * comes back as a half, so a reel's sheet stops at the middle of the screen with the reel playing
 * above it, and everything below about the video above the comments being hidden is full height's
 * alone.
 *
 * <p>A reel's or a feed video's Comment button first tries Facebook's split screen, the video on
 * top and the comments under it, through six launchers that each answer whether they opened it.
 * The sixth, which the Reels tab tries last, shrinks the reel into the top of the screen (#501).
 * Each already answers no when its server gate is off, and the button then opens the regular
 * sheet. The patch asks {@link #skipSplitScreen} first in each, so with the switch on they answer
 * no and the regular sheet, at full height, opens instead.
 *
 * <p>Facebook kept ads out of the split screen (#586). Before a Comment button or a comment bar
 * shrinks the video, it asks a gate that reads whether the post is an ad and checks one pair of
 * server flags for an ad and another for every other post. The ad pair was off, so an ad reel's
 * comments opened in the regular sheet over the video. The patch hands {@link #sponsoredGate} what
 * the gate read, and at Facebook's height it comes back empty, so an ad is checked like the rest.
 * The same gate checks those flags only for the Reels tab's and the reel viewer's hosts, and the
 * viewer a long feed video opens in has a host of its own, so a reel swiped to from there opened
 * the regular sheet too. The patch hands {@link #splitScreenHost} the viewer's host, and at
 * Facebook's height that one comes back as the reel viewer's.
 *
 * <p>A tap on a feed video reel's description goes through one of those launchers too, behind a
 * server gate, and falls back to the regular sheet when it answers no, so with the switch on "more"
 * opened the comments instead of the text (#269). The patch hands {@link #descriptionOpensComments}
 * that gate's answer, and while the switch is on it comes back closed, so the description expands
 * in place.
 *
 * <p>A share of one still has to pass the sheet fragment's "fill the screen?" check, which can say
 * no from the screen's size against a server value and then draws a centered box 80% of the screen
 * tall. The patch hands {@link #fillsScreen} the share where that check starts (on 584, right after
 * the check makes sure the sheet is the comment one), and while the switch is on a share of one
 * fills the screen.
 *
 * <p>A full-screen sheet on a reel still shows the reel above the comments, in the sheet's header,
 * so the list starts a third of the way down. Either the header holds the video, or, on the Reels
 * tab's watch-and-comment sheet, it's a see-through strip over the reel still playing behind the
 * sheet. The patch hands {@link #watchHeader} the sheet's views, the header's id and whether the
 * sheet is a watch-and-comment one first thing where Facebook sets them up, and while the switch is
 * on such a header is hidden, at once or at the first layout after the video lands in it. A post's
 * header, its reactions, holds no video and stays.
 *
 * <p>A sheet that stops part way up takes a tap on the reel above it as a tap outside and closes
 * (#315). Facebook already lets taps through for a part-height sheet opened from the reel viewer,
 * behind a server gate: the sheet stays on an outside tap and its window passes outside touches
 * on, so the reel gets the tap and plays or pauses. The patch hands {@link #tapThrough} the sheet's
 * dialog and the surface it was opened from right where Facebook reads that surface, and while Tap
 * a reel above its comments is on, a sheet over the reel viewer does the same.
 *
 * <p>The Reels tab's watch-and-comment sheet never gets that far: its window fills the screen, so
 * the reel shows through the sheet's see-through header and a tap there lands inside the sheet,
 * where the header's own tap closes it. While Tap a reel above its comments is on, {@link
 * #watchHeader} hands each view in such a header that covers most of it a touch listener, which
 * plays or pauses the reel on a tap through Pause reels while comments are open's player bridge
 * instead. Smaller views in the header, the sound button, keep their taps, a drag is left alone,
 * and with no reel found the tap closes the sheet as before.
 */
public final class FullHeightComments {
    /** The member the report names once a comment sheet's height has been asked about. */
    static final String SHEET = "comment sheet height";

    /** The member the report names once a split-screen launcher has been asked about. */
    static final String SPLIT_SCREEN = "split-screen comments";

    /** What the report counts each time a sheet opens at full height instead of part way. */
    static final String SHEET_RAISED = "Comment sheet opened at full height";

    /** What the report counts each time a sheet opens at half height instead of higher up. */
    static final String SHEET_HALVED = "Comment sheet opened at half height";

    /** The share of the screen's height a sheet opens to with Open comments at set to half height. */
    static final float HALF = 0.5f;

    /** What the report counts each time the split screen is passed over for the regular sheet. */
    static final String SPLIT_SCREEN_SKIPPED = "Split screen passed over";

    /** The member the report names once a split-screen gate has asked whether its post is an ad. */
    static final String SPONSORED = "split screen on ads";

    /** What the report counts each time an ad is checked for the split screen like any other post. */
    static final String SPONSORED_SPLIT = "Ad's comments opened in the split screen";

    /** The member the report names once a split-screen gate has asked about the viewer's host. */
    static final String HOST = "split screen in a long video's viewer";

    /** What the report counts each time a reel in a long video's viewer is checked like a Reels tab reel. */
    static final String HOST_SPLIT = "Long video viewer's reel checked for the split screen";

    /** The host of the reel viewer opened from a long feed video, which Facebook's gate always answers no. */
    static final String LONG_VIDEO_HOST = "UNIFIED_PLAYER_VDD_ENGAGEMENT_STATE";

    /** The reel viewer's own host, whose split screen follows the server flags every other reel gets. */
    static final String REEL_VIEWER_HOST = "UNIFIED_PLAYER_VDD";

    /** The hosts the gate already checks the flags for, so they aren't logged as kept out. */
    private static final Set<String> SPLIT_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            REEL_VIEWER_HOST, "UNIFIED_PLAYER_VDD_IN_WARION", "FB_SHORTS_IN_WATCH_TAB")));

    /** The hosts already logged as kept out of the split screen, each once a process. */
    private static final Set<String> LOGGED_HOSTS = Collections.synchronizedSet(new HashSet<>());

    /** The member the report names once a reel description's tap has asked whether it opens the comments. */
    static final String DESCRIPTION = "reel description tap";

    /** What the report counts each time a reel description grows in place instead of opening the comments. */
    static final String DESCRIPTION_EXPANDED = "Reel description expanded in place";

    /** The member the report names once the sheet's "fill the screen?" check has been asked about. */
    static final String FILLS = "comment sheet fills the screen";

    /** What the report counts each time that check is answered yes instead of Facebook's own way. */
    static final String SCREEN_FILLED = "Comment sheet kept full screen";

    /** The member the report names once a comment sheet's views have been handed over. */
    static final String HEADER = "comment sheet header";

    /** What the report counts each time the video above a sheet's comments is hidden. */
    static final String VIDEO_HIDDEN = "Video above the comments hidden";

    /** The member the report names once a part-height sheet's dialog has been handed over. */
    static final String TAP_THROUGH = "comment sheet over a reel";

    /** What the report counts each time a sheet lets the taps above it through to the reel. */
    static final String TAPS_THROUGH = "Taps above the comments go to the reel";

    /** What the report counts each time a tap on a watch-and-comment sheet's header plays or pauses the reel. */
    static final String REEL_TAPPED = "Reel above the comments played or paused";

    /** What the report counts each time a swipe above a part-height sheet is kept from moving to the next reel. */
    static final String REEL_HELD = "Reel above the comments held still";

    /**
     * The surfaces Facebook logs as "tap_fb_shorts_viewer" when a comment sheet opens from them
     * (585 {@code LX/09ru;->A00}): the reel viewer, however it was reached. Facebook's own
     * tap-through takes only 20.
     */
    static final Set<Integer> REEL_VIEWER = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(20, 24, 36, 37, 38, 39)));

    /** How many levels into a header a video is looked for. */
    private static final int VIDEO_DEPTH = 12;

    private static final String FAMILY = FamilyNames.FULL_HEIGHT_COMMENTS;

    /** The headers being watched, so a sheet whose views are set up twice is watched once. */
    private static final Map<View, Boolean> WATCHED = Collections.synchronizedMap(new WeakHashMap<>());

    /** The views over the reel whose taps play or pause it, so each gets its listener once. */
    private static final Map<View, Boolean> OVER_REEL = Collections.synchronizedMap(new WeakHashMap<>());

    /** Plays or pauses the reel under a sheet, true when there was one. The tests hand in their own. */
    static volatile BooleanSupplier reelTap = PauseUnderComments::tapReel;

    /** The part-height sheets {@link #tapThrough} let taps through, while they last (#731). */
    private static final Map<Dialog, Boolean> THROUGH = Collections.synchronizedMap(new WeakHashMap<>());

    /** What the touch going on is, as far as such a sheet goes. */
    private enum Above {
        /** Facebook's: no such sheet is up, or a second finger came down before the first one moved. */
        FACEBOOKS,
        /** One finger down on the reel above the sheet, not moved yet. */
        ON_REEL,
        /** One finger down on a button above the sheet, which hasn't swiped up or down. */
        ON_BUTTON,
        /** A swipe above the sheet, which Facebook gets cancels for until the finger lifts. */
        HELD
    }

    /** What the touch going on is, and where it started. Main thread. */
    private static Above above = Above.FACEBOOKS;
    private static float aboveX;
    private static float aboveY;

    /**
     * The down time of the last finger the screen behind a sheet got, so a sheet told of a touch
     * outside it ({@link Outside}) can see whether the screen got that touch too. Main thread; the
     * tests reset it.
     */
    static long screenDownAt = Long.MIN_VALUE;

    /**
     * How long a sheet told of a touch outside it waits to see whether the screen got the same
     * touch, and how far apart in time the two copies of one touch may be. A tap's own timeout.
     */
    static final long OUTSIDE_WAIT_MS = 100;
    private static final long SAME_TOUCH_MS = 20;

    private FullHeightComments() {
    }

    /**
     * The hook, first thing where a comment sheet's parameters are built, handed the share of the
     * screen's height the sheet opens to. A share between zero and one comes back as one while Open
     * comments at is set to full height, and as a half while it's set to half height and the share
     * is more than that. Otherwise, and for a throw, Facebook's own share comes back, so a post's
     * sheet, which fills the screen, stays as it is at half height.
     */
    public static float sheetHeight(float height) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SHEET);
            if (!(height > 0f && height < 1f) || !Utils.settingsReady()) return height;
            CommentsHeight chosen = Settings.COMMENTS_HEIGHT.get();
            if (chosen == CommentsHeight.FULL) {
                HookStatus.counted(FAMILY, SHEET_RAISED);
                return 1f;
            }
            if (chosen != CommentsHeight.HALF || !(height > HALF)) return height;
            HookStatus.counted(FAMILY, SHEET_HALVED);
            return HALF;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "sheet height", failure);
            return height;
        }
    }

    /**
     * The hook, first thing in each launcher of Facebook's split-screen comments. True makes the
     * launcher answer that it didn't open, so the button opens the regular sheet, while Open
     * comments at is set to full or half height; false lets the launcher run. Tap to play hears
     * of it first, so a video the split screen opens with waits for a tap of its own (#655).
     */
    public static boolean skipSplitScreen() {
        TapToPlay.commentsOpening();
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SPLIT_SCREEN);
            if (!Utils.settingsReady() || !resized()) return false;
            HookStatus.counted(FAMILY, SPLIT_SCREEN_SKIPPED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "split screen", failure);
            return false;
        }
    }

    /**
     * The hook, where a split-screen gate has read whether its post is an ad, handed what it read
     * (#586). For an ad Facebook checks server flags that were off, so an ad's comments opened in
     * the regular sheet over the video while every other reel's opened in the split screen. While
     * Open comments at is left at Facebook's height, null comes back, so the gate checks the flags
     * every other post gets and an ad opens like the rest. At full or half height every launcher
     * passes the split screen over anyway, so what was read comes back, as it does paused, before
     * the settings are ready and on a throw. So it does while Tap a reel above its comments is on
     * ({@link #keepsTappedSheet}).
     */
    @Nullable
    public static Object sponsoredGate(@Nullable Object sponsored) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, SPONSORED);
            if (sponsored == null || !Utils.settingsReady() || HushfacebookPause.isPaused() || resized()
                    || keepsTappedSheet()) return sponsored;
            HookStatus.counted(FAMILY, SPONSORED_SPLIT);
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, SPONSORED, failure);
            return sponsored;
        }
    }

    /**
     * The hook, where a split-screen gate has the viewer's config, handed that config's host
     * (#586). The gate checks the server flags only for the Reels tab's and the reel viewer's hosts
     * and answers no for any other, so a reel reached by swiping on from a long feed video, whose
     * viewer has its own host, opened its comments in the regular sheet. While Open comments at is
     * left at Facebook's height that host comes back as the reel viewer's, and the patch hands the
     * gate a config with it, so the reel is checked like any other. Otherwise null comes back and
     * the gate keeps its config, as it does paused, before the settings are ready, on a throw and
     * while Tap a reel above its comments is on ({@link #keepsTappedSheet}). Any other host the
     * gate keeps out is logged once.
     */
    @Nullable
    public static String splitScreenHost(@Nullable String host) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HOST);
            if (host == null || !Utils.settingsReady() || HushfacebookPause.isPaused() || resized()
                    || keepsTappedSheet()) return null;
            if (!LONG_VIDEO_HOST.equals(host)) {
                if (!SPLIT_HOSTS.contains(host) && LOGGED_HOSTS.add(host)) {
                    Logger.printDebug(() -> "Split screen: Facebook keeps the " + host + " viewer out");
                }
                return null;
            }
            HookStatus.counted(FAMILY, HOST_SPLIT);
            return REEL_VIEWER_HOST;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOST, failure);
            return null;
        }
    }

    /**
     * The hook, where a reel description's tap reads the server gate that sends it to the comments
     * on a feed video's reel, handed that gate's answer (#269). Facebook tries its split screen
     * there, and when a launcher answers no it opens the whole comment sheet instead of growing the
     * text. While Open comments at is set to full or half height, the launchers always answer no, so
     * a tap on "more" would land in the comments: the gate comes back closed and the description
     * expands in place, the way it does wherever the gate is off. Otherwise, and for a throw,
     * Facebook's answer comes back.
     */
    public static boolean descriptionOpensComments(boolean opens) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, DESCRIPTION);
            if (!opens || !Utils.settingsReady() || !resized()) return opens;
            HookStatus.counted(FAMILY, DESCRIPTION_EXPANDED);
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "description tap", failure);
            return opens;
        }
    }

    /**
     * The hook, where the comment sheet's "fill the screen?" check starts, handed the share of the
     * screen's height the sheet opens to. True, while Open comments at is set to full height and
     * the share is one or more, answers that the sheet fills the screen; false lets Facebook's check
     * decide.
     */
    public static boolean fillsScreen(float height) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, FILLS);
            if (!(height >= 1f) || !Utils.settingsReady() || !full()) return false;
            HookStatus.counted(FAMILY, SCREEN_FILLED);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "fills screen", failure);
            return false;
        }
    }

    /**
     * The hook, first thing where Facebook sets up a comment sheet's views, handed those views, the
     * id of the sheet's header and whether the sheet is a watch-and-comment one, the reel playing on
     * behind it. While Open comments at is set to full height, the header of a watch-and-comment
     * sheet is hidden, and any other header once it holds a video, now or after a later layout; a
     * header without one is left as it is. At half height the video is the point, so it stays.
     * While Tap a reel above its comments is on, a watch-and-comment header that stays takes taps on
     * the reel for the reel.
     */
    public static void watchHeader(@Nullable View content, int headerId, boolean overVideo) {
        // Pause reels while comments are open has its own switch and reads this sheet either way (#266).
        PauseUnderComments.sheetOpened(content);
        // So has Search comments (#420).
        CommentSearch.sheetOpened(content);
        // And the feed video seek bar steps aside while a sheet shows (#535).
        OpenSheets.opened(content);
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HEADER);
            if (content == null || !Utils.settingsReady()) return;
            boolean taps = overVideo && Settings.TAP_REELS_ABOVE_COMMENTS.get();
            if (!taps && !full()) return;
            View header = content.findViewById(headerId);
            if (header == null || WATCHED.put(header, Boolean.TRUE) != null) return;
            hideVideo(header, overVideo);
            if (taps) catchReelTaps(header, header, VIDEO_DEPTH);
            // Watched for as long as the sheet's window lives, since Facebook can show it again.
            header.getViewTreeObserver().addOnGlobalLayoutListener(new Header(header, overVideo, taps));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "comment sheet header", failure);
        }
    }

    /**
     * The hook, where a comment sheet that stops part way up has read which surface opened it,
     * handed the sheet's dialog and that surface. While Tap a reel above its comments is on and the
     * surface is the reel viewer, the sheet stays open on a tap outside it and its window passes
     * that tap on to the reel, and true tells Facebook the dialog is set up; otherwise, and for a
     * throw, false lets Facebook's own check run.
     */
    public static boolean tapThrough(@Nullable Dialog dialog, int source) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, TAP_THROUGH);
            if (dialog == null || !Utils.settingsReady() || !Settings.TAP_REELS_ABOVE_COMMENTS.get()) return false;
            Logger.printDebug(() -> "Tap a reel above its comments: a part-height sheet from surface " + source);
            if (!REEL_VIEWER.contains(source)) return false;
            Window window = dialog.getWindow();
            if (window == null) return false;
            dialog.setCanceledOnTouchOutside(false);
            // On the reporter's Poco (HyperOS, Android 17) no touch above the sheet reached the screen
            // behind it, though its window was 1080x1201 and passed them on (#731). Told of a touch
            // outside it, the sheet plays or pauses the reel itself when the screen never got that touch.
            window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
            THROUGH.put(dialog, Boolean.TRUE);
            HookStatus.counted(FAMILY, TAPS_THROUGH);
            View sheet = window.getDecorView();
            sheet.setOnTouchListener(new Outside(dialog));
            // Once it has settled: a window as tall as the screen keeps every tap for itself (#731).
            sheet.postDelayed(() -> Logger.printDebug(() -> "Tap a reel above its comments: the sheet's window is "
                    + sheet.getWidth() + "x" + sheet.getHeight() + ", flags "
                    + Integer.toHexString(window.getAttributes().flags)), 1000);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAP_THROUGH, failure);
            return false;
        }
    }

    /**
     * Handed every touch on a Facebook screen, first thing, by the screen's touch hook ({@link
     * app.morphe.extension.facebook.media.TapClock#touch}), which this patch puts in too. While Tap a reel above its comments is on
     * and a part-height sheet {@link #tapThrough} set up is open over [activity], a touch the screen
     * gets is outside the sheet, on the reel above it. On 590 such a tap reached the reel and neither
     * played nor paused it (#731), so a tap there plays or pauses the reel through the player bridge,
     * as a tap on the Reels tab sheet's header does, and Facebook gets a cancel in place of the lift.
     *
     * <p>Facebook's own sheet takes every touch outside it, so nothing moves the reel under its
     * comments. A sheet that lets taps through lets swipes through too, and on 591 a swipe there
     * brought in the next reel under the last one's comments. So once a finger that came down above
     * the sheet swipes, Facebook gets cancels until it lifts, and the reel stays. A tap on a button
     * (a view taking taps that covers less than half the screen's width or of the room above the
     * sheet), a sideways drag on one, like the video bar's, a second finger that comes down before
     * the first one moves, a hold, and a tap with no reel found stay Facebook's.
     */
    public static void touchAboveSheet(@Nullable Activity activity, @Nullable MotionEvent event) {
        try {
            if (activity == null || event == null) return;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    screenDownAt = event.getDownTime();
                    above = Above.FACEBOOKS;
                    aboveX = event.getX();
                    aboveY = event.getY();
                    if (THROUGH.isEmpty() || !Utils.settingsReady() || !Settings.TAP_REELS_ABOVE_COMMENTS.get()
                            || !sheetOver(activity)) break;
                    above = onButton(activity, aboveX, aboveY) ? Above.ON_BUTTON : Above.ON_REEL;
                    if (above == Above.ON_BUTTON) logButton(activity, aboveX, aboveY);
                    break;
                case MotionEvent.ACTION_MOVE:
                    holdSwipe(activity, event);
                    break;
                case MotionEvent.ACTION_UP:
                    holdSwipe(activity, event);
                    boolean tap = above == Above.ON_REEL && !held(event);
                    above = Above.FACEBOOKS;
                    if (!tap) break;
                    if (!reelTap.getAsBoolean()) {
                        Logger.printDebug(() -> "Tap a reel above its comments: a tap above a part-height sheet found no reel");
                    } else {
                        HookStatus.counted(FAMILY, REEL_TAPPED);
                        event.setAction(MotionEvent.ACTION_CANCEL);
                        Logger.printDebug(() -> "Tap a reel above its comments: a tap above a part-height sheet went to the reel");
                    }
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (above == Above.HELD) event.setAction(MotionEvent.ACTION_CANCEL);
                    else above = Above.FACEBOOKS;
                    break;
                case MotionEvent.ACTION_CANCEL:
                    above = Above.FACEBOOKS;
                    break;
                default:
                    if (above == Above.HELD) event.setAction(MotionEvent.ACTION_CANCEL);
                    break;
            }
        } catch (Throwable failure) {
            above = Above.FACEBOOKS;
            HookStatus.threw(FAMILY, TAP_THROUGH, failure);
        }
    }

    /**
     * Turns [event] into a cancel once the finger that came down above a sheet has swiped: past the
     * touch slop from the reel, and up or down past it from a button, so dragging along a bar there
     * still works.
     */
    private static void holdSwipe(Activity activity, MotionEvent event) {
        if (above == Above.FACEBOOKS) return;
        if (above != Above.HELD) {
            int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
            float across = Math.abs(event.getX() - aboveX);
            float along = Math.abs(event.getY() - aboveY);
            if (above == Above.ON_REEL ? across <= slop && along <= slop : along <= slop || along <= across) return;
            above = Above.HELD;
            HookStatus.counted(FAMILY, REEL_HELD);
            Logger.printDebug(() -> "Tap a reel above its comments: a swipe above a part-height sheet was kept from the reel");
        }
        event.setAction(MotionEvent.ACTION_CANCEL);
    }

    /** Whether the finger lifting with [event] rested as long as a hold, which Facebook has its own uses for. */
    private static boolean held(MotionEvent event) {
        return event.getEventTime() - event.getDownTime() > ViewConfiguration.getLongPressTimeout();
    }

    /** Whether a sheet {@link #tapThrough} let taps through is open over [activity]. */
    private static boolean sheetOver(Activity activity) {
        synchronized (THROUGH) {
            for (Dialog dialog : THROUGH.keySet()) {
                if (dialog != null && dialog.isShowing() && activityOf(dialog.getContext()) == activity) return true;
            }
        }
        return false;
    }

    /**
     * On a sheet {@link #tapThrough} set up, told of a finger coming down outside it. The screen
     * behind gets that touch too on most phones, and {@link #touchAboveSheet} tells a tap from a
     * drag there, so this waits {@link #OUTSIDE_WAIT_MS} and acts only when the screen never got it.
     * Android tells the sheet only where the finger came down, so here a drag counts as a tap; on a
     * phone that drops those touches nothing else gets them either. Every touch stays the sheet's own.
     */
    private static final class Outside implements View.OnTouchListener {
        private final Dialog dialog;

        Outside(Dialog dialog) {
            this.dialog = dialog;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            try {
                if (event.getActionMasked() != MotionEvent.ACTION_OUTSIDE) return false;
                long downAt = event.getEventTime();
                float rawX = event.getRawX();
                float rawY = event.getRawY();
                view.postDelayed(() -> outsideTouch(dialog, downAt, rawX, rawY), OUTSIDE_WAIT_MS);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, TAP_THROUGH, failure);
            }
            return false;
        }
    }

    /**
     * A finger came down at [rawX],[rawY] on the screen at [downAt], outside [dialog]'s sheet. When
     * the screen behind never got that touch, a touch on the reel there plays or pauses it, and one
     * on a button is left alone, as {@link #touchAboveSheet} does with the touches it gets.
     *
     * <p>Android tells the sheet of touches in other apps too, beside Facebook in split screen or on
     * the phone's own bars. Those come without a place, as 0,0, and never count, nor does anything
     * while Facebook shares the display or outside its window.
     */
    static void outsideTouch(Dialog dialog, long downAt, float rawX, float rawY) {
        try {
            if (Math.abs(screenDownAt - downAt) <= SAME_TOUCH_MS) return;
            if (rawX == 0 && rawY == 0) return;
            if (!dialog.isShowing() || !Utils.settingsReady() || !Settings.TAP_REELS_ABOVE_COMMENTS.get()) return;
            Activity activity = activityOf(dialog.getContext());
            Window window = activity == null || activity.isInMultiWindowMode() ? null : activity.getWindow();
            if (window == null) return;
            View behind = window.getDecorView();
            int[] at = new int[2];
            behind.getLocationOnScreen(at);
            float x = rawX - at[0];
            float y = rawY - at[1];
            if (x < 0 || y < 0 || x >= behind.getWidth() || y >= behind.getHeight()) return;
            Logger.printDebug(() -> "Tap a reel above its comments: the screen behind a part-height sheet got no touch at "
                    + Math.round(x) + "," + Math.round(y) + ", so the sheet takes it");
            if (onButton(activity, x, y)) {
                logButton(activity, x, y);
            } else if (!reelTap.getAsBoolean()) {
                Logger.printDebug(() -> "Tap a reel above its comments: a tap above a part-height sheet found no reel");
            } else {
                HookStatus.counted(FAMILY, REEL_TAPPED);
                Logger.printDebug(() -> "Tap a reel above its comments: a tap above a part-height sheet went to the reel");
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, TAP_THROUGH, failure);
        }
    }

    @Nullable
    private static Activity activityOf(@Nullable Context context) {
        for (int depth = 0; context != null && depth < 10; depth++) {
            if (context instanceof Activity) return (Activity) context;
            if (!(context instanceof ContextWrapper)) return null;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    /**
     * Whether [x],[y] in [activity]'s window lands on a button rather than the reel: the topmost view
     * there that takes taps covers less than half the window's width, or less than half the room the
     * sheet leaves above it. Against the whole window's height, the reel's page in the room above a
     * half-height sheet read as a button, so its taps stayed Facebook's (#731). With nothing laid out
     * to tell, it counts as a button.
     */
    private static boolean onButton(Activity activity, float x, float y) {
        Window window = activity.getWindow();
        View root = window == null ? null : window.getDecorView();
        if (root == null || root.getWidth() == 0 || root.getHeight() == 0) return true;
        View hit = clickableAt(root, x, y);
        if (hit == null) return false;
        int room = roomAbove(activity, root.getHeight());
        return hit.getWidth() * 2 < root.getWidth() || Math.min(hit.getHeight(), room) * 2 < room;
    }

    /**
     * How much of [activity]'s window, [tall] pixels high, the sheets {@link #tapThrough} let taps
     * through leave above them: the window less the tallest sheet window, sized in pixels as
     * Facebook sizes one that stops part way up, or else as laid out. The whole window when none says.
     */
    private static int roomAbove(Activity activity, int tall) {
        int sheet = 0;
        synchronized (THROUGH) {
            for (Dialog dialog : THROUGH.keySet()) {
                if (dialog == null || !dialog.isShowing() || activityOf(dialog.getContext()) != activity) continue;
                Window window = dialog.getWindow();
                if (window == null) continue;
                int height = window.getAttributes().height;
                View decor = height > 0 ? null : window.peekDecorView();
                if (decor != null) height = decor.getHeight();
                if (height > sheet && height < tall) sheet = height;
            }
        }
        return tall - sheet;
    }

    /** Names the view a tap above a sheet was left to (#731). */
    private static void logButton(Activity activity, float x, float y) {
        Logger.printDebug(() -> {
            View root = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
            View hit = root == null ? null : clickableAt(root, x, y);
            return "Tap a reel above its comments: a tap above a part-height sheet was left to "
                    + (hit == null ? "a screen with nothing laid out" : hit.getClass().getName() + " "
                    + hit.getWidth() + "x" + hit.getHeight() + ", with " + roomAbove(activity, root.getHeight())
                    + " of " + root.getHeight() + " above the sheet");
        });
    }

    /** The topmost shown view under [x],[y], in [view]'s own coordinates, that takes taps, or null. */
    @Nullable
    static View clickableAt(View view, float x, float y) {
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            float inX = x + group.getScrollX();
            float inY = y + group.getScrollY();
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child == null || child.getVisibility() != View.VISIBLE) continue;
                float childX = inX - child.getLeft() - child.getTranslationX();
                float childY = inY - child.getTop() - child.getTranslationY();
                if (childX < 0 || childY < 0 || childX >= child.getWidth() || childY >= child.getHeight()) continue;
                View found = clickableAt(child, childX, childY);
                if (found != null) return found;
            }
        }
        return view.isClickable() || view.isLongClickable() ? view : null;
    }

    /** Whether Open comments at is set to full height. */
    private static boolean full() {
        return Settings.COMMENTS_HEIGHT.get() == CommentsHeight.FULL;
    }

    /** Whether Open comments at is set to full or half height, either of which skips the split screen. */
    private static boolean resized() {
        return Settings.COMMENTS_HEIGHT.get() != CommentsHeight.FACEBOOK;
    }

    /**
     * Whether an ad's reel and a reel swiped to from a long feed video keep the sheet that stops part
     * way up, as Facebook opens it for them, rather than going to the split screen: while Tap a reel
     * above its comments is on (#686). That switch works through the sheet ({@link #tapThrough}),
     * and the split screen 0.26.0 and 0.27.0 sent those reels to (#586) has no sheet over the reel,
     * so a tap on the reel above the comments no longer reached it there.
     */
    private static boolean keepsTappedSheet() {
        return Settings.TAP_REELS_ABOVE_COMMENTS.get();
    }

    /**
     * Hides [header] while Open comments at is set to full height and it shows a video, its own or,
     * on a watch-and-comment sheet ([overVideo]), the reel behind it; true when it did.
     */
    static boolean hideVideo(View header, boolean overVideo) {
        if (header.getVisibility() == View.GONE || !Utils.settingsReady() || !full()
                || !(overVideo || holdsVideo(header, VIDEO_DEPTH))) {
            return false;
        }
        header.setVisibility(View.GONE);
        HookStatus.counted(FAMILY, VIDEO_HIDDEN);
        Logger.printDebug(() -> "Open comments at full height: the video above a sheet's comments was hidden");
        return true;
    }

    /** Whether [view], or a view in it at most [depth] levels down, draws a video. */
    static boolean holdsVideo(View view, int depth) {
        if (view instanceof TextureView || view instanceof SurfaceView) return true;
        if (depth == 0 || !(view instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (holdsVideo(group.getChildAt(i), depth - 1)) return true;
        }
        return false;
    }

    /**
     * Hands each view that takes taps and covers at least half of [header] both ways, from [view]
     * down [depth] levels, the listener that sends its taps to the reel. A header that's hidden or
     * not laid out yet waits for a later layout, so a small view isn't taken for a big one.
     */
    static void catchReelTaps(View header, View view, int depth) {
        if (header.getWidth() == 0 || header.getHeight() == 0 || view.getVisibility() != View.VISIBLE) return;
        if (view.isClickable() && view.getWidth() * 2 >= header.getWidth() && view.getHeight() * 2 >= header.getHeight()
                && OVER_REEL.put(view, Boolean.TRUE) == null) {
            view.setOnTouchListener(new ReelTaps());
        }
        if (depth == 0 || !(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            catchReelTaps(header, group.getChildAt(i), depth - 1);
        }
    }

    /** One sheet's header, looked at after each layout. */
    private static final class Header implements ViewTreeObserver.OnGlobalLayoutListener {
        private final View header;
        private final boolean overVideo;
        private final boolean taps;

        Header(View header, boolean overVideo, boolean taps) {
            this.header = header;
            this.overVideo = overVideo;
            this.taps = taps;
        }

        @Override
        public void onGlobalLayout() {
            try {
                hideVideo(header, overVideo);
                // Litho mounts the header's views again as the sheet settles.
                if (taps) catchReelTaps(header, header, VIDEO_DEPTH);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "comment sheet header", failure);
            }
        }
    }

    /**
     * A view over the reel in a watch-and-comment sheet's header. While Tap a reel above its
     * comments is on when a touch starts, the touch is its own: a tap plays or pauses the reel, or
     * with no reel found does the view's own tap, and a drag does nothing. Off, the view has it.
     */
    private static final class ReelTaps implements View.OnTouchListener {
        private boolean mine;
        private boolean tap;
        private float downX;
        private float downY;

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            try {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        mine = tap = Utils.settingsReady() && Settings.TAP_REELS_ABOVE_COMMENTS.get();
                        downX = event.getX();
                        downY = event.getY();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (tap && moved(view, event)) tap = false;
                        break;
                    case MotionEvent.ACTION_UP:
                        if (tap && !held(event) && !moved(view, event)) tapped(view);
                        tap = false;
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        tap = false;
                        break;
                    default:
                        break;
                }
                return mine;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, TAP_THROUGH, failure);
                return false;
            }
        }

        private boolean moved(View view, MotionEvent event) {
            int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
            return Math.abs(event.getX() - downX) > slop || Math.abs(event.getY() - downY) > slop;
        }

        private static void tapped(View view) {
            if (reelTap.getAsBoolean()) {
                HookStatus.counted(FAMILY, REEL_TAPPED);
                return;
            }
            // Without Tap to play's bridge there's no reel to play or pause, so the tap closes the sheet as before.
            view.performClick();
        }
    }
}
