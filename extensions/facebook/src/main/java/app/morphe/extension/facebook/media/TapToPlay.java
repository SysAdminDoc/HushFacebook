/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.facebook.reels.FeedVideoAlone;
import app.morphe.extension.facebook.reels.FeedVideoControls;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Tap to play: videos, reels and songs wait for a tap, and video stories with a switch of their own.
 *
 * <p>Nearly every Facebook surface starts its media through FbGrootPlayer's play, and the older
 * Rich Video Player through its playback controller's. The patch asks {@link #allowStart} first
 * thing in the one and {@link #allowLegacyStart} in the other, and a no makes the player return
 * before it does anything. Facebook's autoplay asks {@link #allowStart} too before it puts a start off
 * until the video's refreshed link is in, since that start never goes through the play (#715). Each start carries Facebook's EventTriggerType, an enum whose constant
 * names Facebook keeps. The name alone can't tell a tap from an automatic start: Marketplace's React
 * Native screens start with BY_USER whenever their script decides to, and a Story opened with a tap
 * or a paused note's song start with BY_AUTOPLAY. So a start goes ahead when one of these holds:
 *
 * <ul>
 *   <li>The player is armed: it made a start this gate let through, and it hasn't been paused or
 *       given a new video since. That keeps what a tap started going through Facebook's own
 *       restarts, such as a play it replays once the video is bound.</li>
 *   <li>The trigger is one only something you did sends: {@link #CONTROLS}.</li>
 *   <li>Keep playing in the background is carrying on a video you started, and this is Facebook's
 *       background player or its notification starting it ({@link BackgroundPlay#allowsStart}).</li>
 *   <li>A tap ended no more than {@link #TAP_WINDOW_MS} ago ({@link TapClock}) and the trigger isn't
 *       one Facebook sends because something came into view or came back ({@link #visibilityDriven}).
 *       BY_AUTOPLAY is let through here, since the Story you tap starts with it, unless a reel's
 *       player sends it: 581's Reels tab starts the reel it lands on with BY_AUTOPLAY. From a player
 *       in a feed ({@link #inFeed}), or a post's song ({@link #isPostSong}), it doesn't count either:
 *       a tap on the video or the song's sound button says BY_USER, so the feed started this one by
 *       itself, and the tap was the one that stopped the scroll or opened the group (#715).</li>
 *   <li>A link another app handed Facebook opened a screen no more than {@link #LINK_WINDOW_MS}
 *       ago, the trigger is BY_USER, and nothing else has let a start through or moved on since
 *       ({@link #activityCreated}). Facebook's video player opens a shared video from a browser
 *       with BY_USER and no tap, and it has no play button of its own to tap. Its fullscreen player
 *       opening fresh counts as such a link: a video in a comment opens there from a sheet whose taps
 *       never reach {@link TapClock} (#242).</li>
 *   <li>The start is a reel's (BY_SHORT_FORM_VIDEO_FULLY_VISIBLE, or BY_AUTOPLAY on a reel's
 *       player), it's the first one on a Facebook screen a tap opened no more than
 *       {@link #TAPPED_SCREEN_WINDOW_MS} ago, that screen is in front, and nothing has been swiped
 *       since ({@link #activityCreated}). A tile in Home's Reels row, or a reel in the feed, opens
 *       its reel in a screen of its own, so the tap on it is the tap for that reel (#106). The
 *       Reels tab opens no screen, so its first reel still waits, and so do the tiles in the feed.
 *       With {@link Settings#TAP_TO_PLAY_REELS_AFTER_FIRST} on, the reel a tap opened is the first
 *       reel, and it waits like the Reels tab's (#91).</li>
 *   <li>It's the first start since a video tapped in a feed opened Facebook's player no more than
 *       {@link #TAPPED_SCREEN_WINDOW_MS} ago ({@link #feedVideoOpening}), the trigger isn't one Facebook
 *       sends because something came into view or came back unless a reel's, and nothing has been
 *       swiped since. A plain video's player isn't a reel's, and it starts once the viewer has
 *       loaded, past the tap window, so the rule above never let it through (#239).</li>
 *   <li>The Facebook screen last brought to the front shows in a picture-in-picture window
 *       ({@link #inPictureInPicture}). Android keeps every tap on that window for its own buttons,
 *       and Facebook pauses the player on its way in and starts it again in the window, so a start
 *       held there could never be tapped into playing.</li>
 *   <li>With {@link Settings#TAP_TO_PLAY_REELS_AFTER_FIRST} on, the start is a reel coming into
 *       view (BY_SHORT_FORM_VIDEO_FULLY_VISIBLE, or BY_AUTOPLAY on a reel's player) while a run of
 *       reels is going ({@link #noteReelRun}): a tap or a control played the reel that was waiting,
 *       and nothing has been held since. A reel that starts right after a tap, with no swipe in
 *       between, came from that tap, like the Reels tab's, and waits.</li>
 * </ul>
 *
 * <p>A video story's start skips the rules above. With {@link Settings#TAP_TO_PLAY_STORIES} on it
 * follows a rule of its own, whether this switch is on or off ({@link #decideStory}): the tap that
 * opened the story, or moved to it, doesn't count, so it waits for a touch on the story itself
 * (#261). With it off the story plays as Facebook plays it. A story has no play button and a tap on
 * it moves on, so the next story after one ends, or one after a swipe, never played (#521).
 *
 * <p>Every other start is held, and the player stays where it was, showing its first frame or its
 * cover. Facebook's own Autoplay setting reads Off while the switch is on and Inline feed video
 * controls is off ({@link #autoplaySetting}), so the surfaces that ask it draw their play button,
 * and the Reels controls show theirs up front ({@link #showReelPlayButton}). Off, paused, before
 * the settings are ready, or
 * when anything here throws, every start goes ahead and the setting reads what you chose, as it
 * would unpatched.
 */
public final class TapToPlay {
    /** How long after a tap ends a start still counts as that tap's. */
    static final long TAP_WINDOW_MS = 1000;

    /**
     * How long a start keeps its player armed through a new bind. FbGrootPlayer can bind its video
     * inside the very play the gate let through, or replay a bind it put off, and neither should
     * disarm that play. A non-tap gesture expires this grace before another video can bind.
     */
    static final long BIND_GRACE_MS = 2000;

    /**
     * How long after a link from another app opens a Facebook screen the first BY_USER start still
     * counts as the one that link asked for. A cold start and a slow network both fit.
     */
    static final long LINK_WINDOW_MS = 15_000;

    /** How long after a tap ends a Facebook screen made fresh still counts as the one that tap opened. */
    static final long SCREEN_AFTER_TAP_MS = 2000;

    /**
     * How long after a tap opens a screen the first reel start on it still counts as the one the
     * tap asked for. A cold reel viewer and a slow network both fit.
     */
    static final long TAPPED_SCREEN_WINDOW_MS = 10_000;

    /**
     * How long after the picture-in-picture window opens back out into Facebook the reel it played
     * may start again with no tap. Facebook pauses it on the way out and starts it again about half a
     * second later (#90).
     */
    static final long BACK_FROM_WINDOW_MS = 3000;

    /** No window closed back into Facebook since the last start it let through. */
    private static final long NOT_BACK = Long.MIN_VALUE;

    /**
     * The screen Facebook plays a video full screen in, opened by a tap on a video, a comment's
     * included, or by a link. It starts the video with BY_USER and draws no play button to tap.
     */
    static final String FULLSCREEN_PLAYER = "FullscreenVideoPlayerActivity";

    /** The trigger Facebook's player gets when it opens a video a link asked for. */
    private static final String BY_USER = "BY_USER";

    /** No link waiting: none came, or a BY_USER start took it. */
    private static final long NO_LINK = Long.MIN_VALUE;

    /** The trigger Facebook starts each reel you land on with, before 581. */
    private static final String REEL_IN_VIEW = "BY_SHORT_FORM_VIDEO_FULLY_VISIBLE";

    /** What 581's Reels tab starts each reel you land on with, and the feed a video it scrolls to. */
    private static final String BY_AUTOPLAY = "BY_AUTOPLAY";

    /** What the triggers of a reel's own starts begin with: coming into view, and coming back. */
    private static final String REEL_TRIGGERS = "BY_SHORT_FORM_VIDEO_";

    /**
     * Triggers that go ahead with no tap, because only something you did sends them: the media
     * controls in the notification and on the lock screen, the seek bar, whose drag moves too far to
     * be a tap, and BY_MUSIC_PLAYER, which only the music picker you open while making a post or a
     * story sends, to loop the song you picked (no other start in 580 or 577 carries it).
     */
    static final Set<String> CONTROLS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "BY_MEDIA_SESSION_CONTROLS", "BY_SEEKBAR_CONTROLLER", "BY_MUSIC_PLAYER")));

    /** How many decisions get a line of their own before the log sums them up. */
    static final int LOGGED_ONE_BY_ONE = 40;

    /** How many decisions each summary line covers after that. */
    static final int SUMMED_UP_BY = 50;

    private static final String SOURCE = "TapToPlay";
    private static final String OFF = "OFF";

    /** What {@link #position} answers until the patch fills it. */
    static final int NO_POSITION = Integer.MIN_VALUE;
    /** How far in, in ms, a reel's player has to be when its start comes to count as partway (#90). */
    static final int PARTWAY_MS = 500;
    /** How many partway starts are logged one by one. Hook status counts them all. */
    static final int PARTWAY_LOGGED = 20;
    static final String REEL_PARTWAY = "Reel start with the player partway in";
    private static int partwayLogged;
    private static boolean userResumeLogged;

    /**
     * The pauses Facebook sends a reel's or a feed video's player when a menu or sheet opens over it,
     * which Keep reels playing under their menu turns down (#475). BY_DIALOG is the one 588's feed
     * story menu sends every player as it shows, and BY_PLAYER_FOOTER_SETTINGS the one a reel's footer
     * sheet resumes with when it closes.
     */
    static final Set<String> MENU_PAUSES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "BY_DIALOG", "BY_PLAYER_FOOTER_SETTINGS")));
    static final String MENU_PAUSE = "player pause gate";
    static final String KEPT_PLAYING = "Reel kept playing under its menu";
    /** How many of a reel's other pauses are logged one by one, so a device run can name a menu's. */
    static final int REEL_PAUSES_LOGGED = 30;
    private static int reelPausesLogged;

    private static final ArmedPlayers ARMED = new ArmedPlayers();
    /**
     * What a PlayerOrigin says after "::" for a video that plays where it sits in a feed, from 591's
     * table of them. A video a tap opened names the viewer it opened in instead (fb_shorts_viewer,
     * fullscreen, media_gallery).
     */
    private static final Set<String> IN_FEED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "", "unknown", "feed_story", "shared_video_feed_story", "multimedia_post", "carousel_video")));
    /** How the rest of them end: fb_shorts_reshare_feed_unit, fb_shorts_native_in_feed_unit and so on. */
    private static final String FEED_UNIT = "_feed_unit";
    /**
     * How a post's song says where it plays, after "::" and on whatever surface shows the post:
     * MAPLE_SINGLE_PHOTO_POST, MAPLE_MULTIMEDIA_POST, MAPLE_TEXT_POST, MAPLE_MEDIA_GALLERY and the
     * rest of 591's table. The song has an FbGrootPlayer of its own beside the post's photos.
     */
    private static final String POST_SONG = "MAPLE_";
    static final String SONG_HELD = "Song on a post held";
    /** When a link from another app last opened a Facebook screen, on the uptime clock. */
    private static final AtomicLong LINK_OPENED_AT = new AtomicLong(NO_LINK);
    /** The Facebook screen last brought to the front. */
    private static volatile WeakReference<Activity> front = new WeakReference<>(null);
    /** The Facebook screen a tap last opened, weakly, until its first reel start takes it. */
    private static volatile WeakReference<Activity> tappedScreen = new WeakReference<>(null);
    /** When a tap opened {@link #tappedScreen}, on the uptime clock. */
    private static volatile long tappedScreenAt;
    /** When a video tapped in a feed last opened Facebook's player, on the uptime clock, until a start takes it. */
    private static final AtomicLong FEED_VIDEO_OPENED_AT = new AtomicLong(NO_LINK);
    /** When a tap last opened a post's comments with no video playing, on the uptime clock (#655). */
    private static final AtomicLong COMMENTS_OPENED_AT = new AtomicLong(NO_LINK);
    /** The player whose last held start was a reel's own, weakly. A tap that plays it starts a run. */
    private static volatile WeakReference<Object> heldReel = new WeakReference<>(null);
    /** Whether a run of reels is going: a tap played a waiting reel, and nothing was held since. */
    private static volatile boolean reelRun;
    /** The player whose story start was last held, weakly, until a tap of its own plays it. */
    private static volatile WeakReference<Object> heldStory = new WeakReference<>(null);
    /** When {@link #heldStory} was first held, on the uptime clock. */
    private static volatile long heldStoryAt;
    /** The player last let through while Facebook showed in the picture-in-picture window, weakly. */
    private static volatile WeakReference<Object> windowPlayer = new WeakReference<>(null);
    /** The screen that player's video showed on in the window, weakly, or null when it wasn't known. */
    private static volatile WeakReference<Activity> windowScreen = new WeakReference<>(null);
    /** When the screen came back from that window, on the uptime clock, or {@link #NOT_BACK}. */
    private static volatile long backFromWindowAt = NOT_BACK;
    private static final Object LOG_LOCK = new Object();
    private static int decisions;
    private static int allowedSinceSummary;
    private static int heldSinceSummary;
    private static boolean reelButtonLogged;
    private static boolean playingReelLogged;
    /** The hook status name of {@link #playingReelHidesButton}. */
    static final String PLAYING_REEL_BUTTON = "Reels play button over a playing reel";
    private static final Set<String> SETTINGS_LOGGED = new HashSet<>();
    private static final Map<Class<?>, Object> OFF_BY_TYPE = new HashMap<>();

    /** Makes the next decision throw, once. For tests. */
    @Nullable
    static volatile RuntimeException failNext;

    private TapToPlay() { }

    /** The hook, first thing in FbGrootPlayer's play. False, and the play returns at once. */
    public static boolean allowStart(Object player, Object trigger) {
        // A reel waits while its comments are open, whatever this switch says (#266).
        boolean comments = PauseUnderComments.holdsStart(player, trigger);
        // So does a reel you paused, as Clean mode ends (#770).
        boolean clean = !comments && PauseUnderComments.holdsAfterClean(player, trigger);
        boolean allowed = !comments && !clean && allow(player, trigger, "player start", "", true);
        VideoStarts.started(player, trigger, allowed ? VideoStarts.PLAYED
                : comments ? VideoStarts.HELD_COMMENTS : clean ? VideoStarts.HELD_CLEAN : VideoStarts.HELD_TAP);
        FeedVideoControls.changed(player);
        // A reel can play with the kept bar left on another one (#575).
        if (allowed) {
            ProgressBar.reelPlays(player);
            watchReel(player);
        } else {
            ProgressBar.reelHeld(player);
        }
        return allowed;
    }

    /** The hook, first thing in the older Rich Video Player's playback controller play. */
    public static boolean allowLegacyStart(Object player, Object trigger) {
        boolean allowed = allow(player, trigger, "older player start", " (older player)", false);
        VideoStarts.startedOlder(trigger, allowed ? VideoStarts.PLAYED : VideoStarts.HELD_TAP);
        return allowed;
    }

    /** Filled in by the patch: FbGrootPlayer's VideoPlayerParams getter. Only a player may be passed. */
    @Nullable
    public static Object playerParams(Object player) {
        return null;
    }

    /** Filled in by the patch: the field VideoPlayerParams' debug dump reports as isFbShorts. Only params may be passed. */
    public static boolean fbShorts(Object params) {
        return false;
    }

    /** Filled in by the patch: FbGrootPlayer's position reader, in ms, or {@link #NO_POSITION}. Only a player may be passed. */
    public static int position(Object player) {
        return NO_POSITION;
    }

    /**
     * Where a reel's player stood, at [at] ms, when Facebook asked it to start (#90). Some reels
     * showed time gone on their seekbar before anyone played them. A start that comes with the
     * player already {@link #PARTWAY_MS} or more in is counted in Hook status, and the first
     * {@link #PARTWAY_LOGGED} are logged with the trigger and the decision, so a report says whether
     * Facebook began those reels partway, or only the seekbar showed time that wasn't played.
     */
    static void notePosition(int at, @Nullable String trigger, boolean allowed) {
        if (at == NO_POSITION) return;
        HookStatus.bound(FamilyNames.TAP_TO_PLAY, "reel position");
        if (at < PARTWAY_MS) return;
        HookStatus.counted(FamilyNames.TAP_TO_PLAY, REEL_PARTWAY);
        synchronized (LOG_LOCK) {
            if (partwayLogged >= PARTWAY_LOGGED) return;
            partwayLogged++;
        }
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a reel's "
                + (trigger == null ? "start" : trigger + " start") + " came " + at + " ms in, "
                + (allowed ? "allowed" : "held"));
    }

    /** How many frames under the hook {@link #noteUserResume} names. */
    static final int USER_RESUME_FRAMES = 10;

    /**
     * An allowed BY_USER start on a reel whose player wasn't armed and was already partway in: a
     * paused reel going again with no start the gate let through before (D#655, a reporter's paused
     * reel played again as its comments opened, 126 ms after the tap). Facebook's own tap on the
     * video sends the same start, so the first one in a process is logged with the frames that sent
     * it, under this class's own, and a report names what started the reel.
     */
    static void noteUserResume(@Nullable String trigger, boolean armedBefore, boolean allowed, int at,
                               Supplier<StackTraceElement[]> frames) {
        if (!"BY_USER".equals(trigger) || armedBefore || !allowed || at == NO_POSITION || at < PARTWAY_MS) return;
        synchronized (LOG_LOCK) {
            if (userResumeLogged) return;
            userResumeLogged = true;
        }
        String sent = senders(frames.get(), USER_RESUME_FRAMES);
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a paused reel's BY_USER start came "
                + at + " ms in, sent by " + sent);
    }

    /** How many pauses Facebook sends by itself a process logs with the frames that sent them. */
    static final int PAUSES_LOGGED = 12;
    /** How many frames under the hook {@link #notePause} names. */
    static final int PAUSE_FRAMES = 16;
    /** A BY_USER pause this soon after a tap ended is most likely that tap's, and has a count of its own. */
    static final long USER_PAUSE_TAP_MS = 1_000;
    /** The pauses logged so far: Facebook's own, BY_USER ones and BY_USER ones a tap explains, videos then reels. */
    private static final int[] PAUSES = new int[6];

    /**
     * A pause a player got while diagnostic logging is on. The first {@link #PAUSES_LOGGED} of each
     * kind in a process are logged with the trigger, where the player stood, the frames that sent it
     * and what took a video off display just before ({@link #displaySwitched}), so a report names
     * what stopped a reel nobody touched (#800: reels opened from Home stopped a second or two in,
     * and no Hush line came before Facebook's pause).
     *
     * <p>BY_USER doesn't mean a person: Facebook's video controller pauses a video it takes off
     * display with the trigger the player last had, and with BY_USER when it had none (591). So
     * those are logged too, on a count of their own. One that comes within {@link #USER_PAUSE_TAP_MS}
     * of a tap can still be Facebook's, since the tap that opens a reel ends a few hundred ms before
     * the reel stops, so it's logged on a third count, which the person's own pauses can't take from
     * the others. A reel's pauses are counted apart from other videos', which a scroll through Home
     * would use up first.
     */
    static void notePause(Object player, @Nullable String trigger, Supplier<StackTraceElement[]> frames) {
        if (!Utils.settingsReady() || !Settings.DEBUG.get()) return;
        long now = SystemClock.uptimeMillis();
        boolean byUser = BY_USER.equals(trigger);
        long sinceTap = byUser ? TapClock.msSinceTap(now) : -1;
        boolean tapped = sinceTap >= 0 && sinceTap <= USER_PAUSE_TAP_MS;
        boolean reel = playsReel(player);
        int kind = (tapped ? 2 : byUser ? 1 : 0) + (reel ? 3 : 0);
        synchronized (LOG_LOCK) {
            if (PAUSES[kind] >= PAUSES_LOGGED) return;
            PAUSES[kind]++;
        }
        String sent = senders(frames.get(), PAUSE_FRAMES);
        int at = position(player);
        String tap = !byUser ? "" : sinceTap < 0 ? " with no tap before it" : " " + sinceTap + " ms after a tap";
        String offDisplay = offDisplayNote(now);
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: " + (reel ? "reel" : "video") + " player "
                + System.identityHashCode(player) + " got a " + (trigger == null ? "pause" : trigger + " pause")
                + tap + (at == NO_POSITION ? "" : " " + at + " ms in") + ", sent by " + sent + offDisplay);
    }

    /** The hook status name of {@link #displaySwitched}. */
    static final String DISPLAY_SWITCH = "video display switch";
    /** How long before a pause a video can have gone off display and still be named in its line. */
    static final long OFF_DISPLAY_MS = 1_000;
    /** How long after going off display a video coming back on still gets a line. */
    static final long BACK_ON_DISPLAY_MS = 5_000;
    /** How many of the last videos taken off display are remembered: Home and a viewer each switch their own. */
    static final int OFF_DISPLAY_KEPT = 3;
    /** The last videos taken off display while diagnostic logging is on, newest first. */
    private static final ArrayDeque<OffDisplay> OFF_DISPLAY = new ArrayDeque<>();

    /** One video taken off display: when, on which thread and by whom, and what went on instead. */
    private static final class OffDisplay {
        final long at;
        final String thread;
        final StackTraceElement[] frames;
        final WeakReference<Object> view;
        final String instead;
        /** Whether a pause's line named it, so its coming back on display is worth a line too. */
        boolean named;

        OffDisplay(long at, String thread, StackTraceElement[] frames, Object view, String instead) {
            this.at = at;
            this.thread = thread;
            this.frames = frames;
            this.view = new WeakReference<>(view);
            this.instead = instead;
        }
    }

    /**
     * The hook, first thing where Facebook's VideoDisplayedCoordinator takes the video in [off] off
     * display and puts the one in [on] on, either of them null for none. Taking one off pauses it,
     * and Facebook can hand that work to another thread, where the pause's own frames no longer say
     * who asked for it (#800: one report's pause came on a handler thread). So with diagnostic
     * logging on, who asked is kept here for the pause's line. Only reads. Never throws.
     */
    public static void displaySwitched(@Nullable View off, @Nullable View on) {
        try {
            if (!Utils.settingsReady() || !Settings.DEBUG.get()) return;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, DISPLAY_SWITCH);
            noteDisplaySwitch(off, on, () -> new Throwable().getStackTrace());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, DISPLAY_SWITCH, failure);
        }
    }

    static void noteDisplaySwitch(@Nullable Object off, @Nullable Object on, Supplier<StackTraceElement[]> frames) {
        long now = SystemClock.uptimeMillis();
        OffDisplay gone = off == null ? null : new OffDisplay(now, Thread.currentThread().getName(), frames.get(), off,
                on == null ? "with nothing in its place" : on == off ? "with the same view put back" : "with another in its place");
        long back = -1;
        synchronized (LOG_LOCK) {
            for (OffDisplay before : OFF_DISPLAY) {
                if (on == null || !before.named || before.view.get() != on) continue;
                before.named = false;
                if (now - before.at <= BACK_ON_DISPLAY_MS) back = now - before.at;
            }
            if (gone != null) {
                OFF_DISPLAY.addFirst(gone);
                if (OFF_DISPLAY.size() > OFF_DISPLAY_KEPT) OFF_DISPLAY.removeLast();
            }
        }
        if (back < 0) return;
        long later = back;
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                () -> "Tap to play: a video that paused as it went off display is back on display " + later + " ms later");
    }

    /** Each video that went off display in the {@link #OFF_DISPLAY_MS} before [now] and who asked, for a pause's line. */
    private static String offDisplayNote(long now) {
        StringBuilder note = new StringBuilder();
        synchronized (LOG_LOCK) {
            for (OffDisplay gone : OFF_DISPLAY) {
                long ago = now - gone.at;
                if (ago > OFF_DISPLAY_MS) continue;
                gone.named = true;
                note.append(". A video went off display ").append(ago).append(" ms before, ").append(gone.instead)
                        .append(", asked on ").append(gone.thread).append(" by ").append(senders(gone.frames, PAUSE_FRAMES));
            }
        }
        return note.toString();
    }

    /** How often {@link #watchStart} looks at a reel that started, and how many times: its first five seconds. */
    static final long STOP_LOOK_MS = 500;
    static final int STOP_LOOKS = 10;
    /** How many reels that stopped with no pause a process logs. */
    static final int STOPS_LOGGED = 12;
    private static int stopsLogged;
    /** The reels watched since a start, until a pause comes through the hook or another video is bound. */
    private static final ArmedPlayers WATCHED = new ArmedPlayers();

    /** Reads whether a player plays, from the reader the patch fills. Tests put a stand-in here. */
    interface Playing {
        boolean now(Object player);
    }

    static volatile Playing playing = FeedVideoControls::isPlaying;

    /** With diagnostic logging on, a reel whose start went ahead is watched for a stop no pause explains. */
    private static void watchReel(Object player) {
        try {
            if (player == null || !Utils.settingsReady() || !Settings.DEBUG.get() || !playsReel(player)) return;
            watchStart(player);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "reel stop watch", failure);
        }
    }

    /**
     * Looks at [player] every {@link #STOP_LOOK_MS} for its first seconds. A stop sent straight to
     * what plays the video never comes through FbGrootPlayer's pause, so {@link #notePause} would
     * say nothing and a report would look as if the reel had played on (#800). A reel seen playing
     * and then not on two looks in a row, with no pause through the hook in between, gets a line. One
     * look can fall where a short reel starts over.
     */
    static void watchStart(Object player) {
        synchronized (LOG_LOCK) {
            if (stopsLogged >= STOPS_LOGGED) return;
        }
        long started = SystemClock.uptimeMillis();
        WATCHED.arm(player, started);
        look(new WeakReference<>(player), started, NOT_SEEN_PLAYING, 1);
    }

    /** What {@link #look} starts from: the reel wasn't seen playing yet, so its not playing says nothing. */
    private static final int NOT_SEEN_PLAYING = -1;

    /** [stopped] counts the looks in a row that found the reel stopped after it was seen playing. */
    private static void look(WeakReference<Object> watched, long started, int stopped, int turn) {
        Utils.runOnMainThreadDelayed(() -> {
            Object player = watched.get();
            // A pause, another video or a newer start ended this watch.
            if (player == null || WATCHED.since(player) != started) return;
            int found = playing.now(player) ? 0 : stopped == NOT_SEEN_PLAYING ? NOT_SEEN_PLAYING : stopped + 1;
            if (found < 2) {
                if (turn < STOP_LOOKS) look(watched, started, found, turn + 1);
                else WATCHED.disarm(player);
                return;
            }
            WATCHED.disarm(player);
            synchronized (LOG_LOCK) {
                if (stopsLogged >= STOPS_LOGGED) return;
                stopsLogged++;
            }
            long now = SystemClock.uptimeMillis();
            String offDisplay = offDisplayNote(now);
            Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: reel player "
                    + System.identityHashCode(player) + " stopped by " + (now - started)
                    + " ms after its start, and no pause came through its player" + offDisplay);
        }, STOP_LOOK_MS);
    }

    /** The first [limit] of [frames] outside the extension, nearest first, joined with " < ". */
    static String senders(StackTraceElement[] frames, int limit) {
        StringBuilder sent = new StringBuilder();
        int named = 0;
        for (StackTraceElement frame : frames) {
            if (named >= limit) break;
            if (frame.getClassName().startsWith("app.morphe.extension.")) continue;
            if (named++ > 0) sent.append(" < ");
            sent.append(frame.getClassName()).append('.').append(frame.getMethodName());
        }
        return sent.toString();
    }

    /**
     * Whether FbGrootPlayer [player] plays a reel, as its VideoPlayerParams say. False when the patch
     * couldn't fill the stubs above, and a reel's BY_AUTOPLAY start then counts as any other's.
     */
    private static boolean playsReel(Object player) {
        Object params = playerParams(player);
        if (params == null) return false;
        HookStatus.bound(FamilyNames.TAP_TO_PLAY, "reel check");
        return fbShorts(params);
    }

    /**
     * The hook, first thing in each player's pause. A paused player waits for a tap again. The
     * window's player paused inside the window was paused there by the person, so it waits too when
     * the window opens back out. Paused outside it, the window is opening back out, and Facebook's
     * start right after may go ahead ({@link #backFromWindow}).
     */
    public static void paused(Object player) {
        FeedVideoControls.changed(player);
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "player pause");
            ARMED.disarm(player);
            WATCHED.disarm(player);
            if (player != null && player == windowPlayer.get()) {
                if (inPictureInPicture(windowScreen.get())) forgetWindow();
                else backFromWindowAt = SystemClock.uptimeMillis();
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "player pause", failure);
        }
    }

    /**
     * The hook, first thing in FbGrootPlayer's pause, ahead of {@link #paused}. False, and the pause
     * returns before it does anything: with Keep reels playing under their menu on, a reel's player
     * paused because a menu opened over it plays on (#475). With diagnostic logging on, the pause is
     * noted first ({@link #notePause}).
     */
    public static boolean allowPause(Object player, Object trigger) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            String name = trigger instanceof Enum ? ((Enum<?>) trigger).name() : null;
            notePause(player, name, () -> new Throwable().getStackTrace());
            if (!keepsReelsPlaying()) return true;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, MENU_PAUSE);
            return !refusesPause(name, name != null && playsReel(player));
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, MENU_PAUSE, failure);
            return true;
        }
    }

    private static boolean keepsReelsPlaying() {
        return Utils.settingsReady() && Settings.KEEP_REELS_PLAYING_UNDER_MENU.get();
    }

    /**
     * Whether a pause sent with [trigger] is turned down, [reel] saying whether its player plays a
     * reel. A reel shown in the feed plays in a feed video's player, which isn't marked as a reel, and
     * its post's three-dot menu pauses it the same way, so a menu's pause is turned down for any player.
     */
    static boolean refusesPause(@Nullable String trigger, boolean reel) {
        if (trigger == null || !keepsReelsPlaying()) return false;
        String video = reel ? "reel" : "video";
        if (!MENU_PAUSES.contains(trigger)) {
            synchronized (LOG_LOCK) {
                if (reelPausesLogged >= REEL_PAUSES_LOGGED) return false;
                reelPausesLogged++;
            }
            Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                    () -> "Keep reels playing under their menu: a " + video + " paused with " + trigger + ", which isn't a menu's");
            return false;
        }
        HookStatus.counted(FamilyNames.TAP_TO_PLAY, KEPT_PLAYING);
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                () -> "Keep reels playing under their menu: turned down a " + video + "'s " + trigger + " pause");
        return true;
    }

    /** The hook, first thing where FbGrootPlayer binds a video. A new video waits for a tap. */
    public static void rebound(Object player) {
        FeedVideoControls.rebound(player);
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "player rebind");
            long since = SystemClock.uptimeMillis() - BIND_GRACE_MS;
            ARMED.disarmUnlessArmedSince(player, since);
            WATCHED.disarmUnlessArmedSince(player, since);
            // The story viewer can bind the next story to the same player: it waits on its own.
            if (player != null && player == heldStory.get()) heldStory = new WeakReference<>(null);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "player rebind", failure);
        }
    }

    /**
     * Hushfacebook's activity watcher, as each Facebook screen is created. A screen made fresh, not
     * brought back, for a link (a VIEW intent with a link in it) that some app other than Facebook
     * sent records that link, so the first BY_USER start within {@link #LINK_WINDOW_MS} that would
     * otherwise be held plays. One link plays one start, and only before anything else happens: a
     * start a tap or a control let through, or a swipe, drops it, so a link the opened video didn't
     * need can't reach the next one. Facebook's fullscreen player made fresh counts the same way,
     * whoever opened it: it opens only for a video someone asked for.
     */
    public static void activityCreated(Activity activity, @Nullable Bundle state) {
        try {
            if (state != null || !on()) return;
            screenCreated(activity, SystemClock.uptimeMillis());
            if (FULLSCREEN_PLAYER.equals(activity.getClass().getSimpleName())) {
                // Only a video someone asked for opens it, often from a comment sheet whose taps
                // the tap clock never hears, and it starts that video with BY_USER (#242).
                linkOpened(SystemClock.uptimeMillis());
                Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: Facebook's fullscreen player"
                        + " opened, so its first BY_USER start in the next " + LINK_WINDOW_MS / 1000 + " s plays");
                return;
            }
            Intent intent = activity.getIntent();
            if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction()) || intent.getData() == null) return;
            Uri referrer = activity.getReferrer();
            if (referrer != null && activity.getPackageName().equals(referrer.getHost())) return;
            linkOpened(SystemClock.uptimeMillis());
            // The referrer can be a website's address, so the log leaves it out.
            String screen = activity.getClass().getSimpleName();
            Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a link from another app opened "
                    + screen + ", so the first BY_USER start in the next " + LINK_WINDOW_MS / 1000 + " s plays");
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "link opened", failure);
        }
    }

    /**
     * Records [activity], made fresh at [now], as the screen a tap opened when a tap ended no more
     * than {@link #SCREEN_AFTER_TAP_MS} before. A tile in Home's Reels row and a reel in the feed
     * open their reel in a screen of its own, so the first reel start there can be that tap's.
     */
    static void screenCreated(Activity activity, long now) {
        long sinceTap = TapClock.msSinceTap(now);
        if (activity == null || sinceTap < 0 || sinceTap > SCREEN_AFTER_TAP_MS) return;
        String screen = activity.getClass().getSimpleName();
        if (openedComments(now, sinceTap)) {
            Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: the tap that opened " + screen
                    + " was for a post's comments, so its reel waits");
            return;
        }
        tappedScreen = new WeakReference<>(activity);
        tappedScreenAt = now;
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a tap opened " + screen
                + ", so its first reel in the next " + TAPPED_SCREEN_WINDOW_MS / 1000 + " s plays");
    }

    /**
     * Whether the screen a tap opened is in front at [now] and its first reel start is still
     * waiting. Taking it leaves none, and so does a screen past its window.
     */
    private static boolean takeTappedScreen(long now) {
        Activity screen = tappedScreen.get();
        if (screen == null || screen != front.get()) return false;
        long at = tappedScreenAt;
        dropTappedScreen();
        return now >= at && now - at <= TAPPED_SCREEN_WINDOW_MS;
    }

    /** Forgets the screen a tap opened: its reel started, or the person moved on. */
    private static void dropTappedScreen() {
        tappedScreen = new WeakReference<>(null);
    }

    /**
     * The feed video opening hooks Tap to play and Clean up Reels both bring, as a video tapped in a
     * feed opens Facebook's player: its Warion step, and the reels viewer reading a feed as where the
     * video opens from. Called whatever Clean up Reels' own switches say (#239), and with Tap to play
     * patched alone (#393).
     */
    public static void feedVideoOpening() {
        try {
            if (!on()) return;
            feedVideoOpened(SystemClock.uptimeMillis());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "feed video opened", failure);
        }
    }

    /**
     * Records a feed video's player opening at [now] when a tap ended no more than
     * {@link #SCREEN_AFTER_TAP_MS} before, so that player's first start within
     * {@link #TAPPED_SCREEN_WINDOW_MS} plays, a plain video's BY_AUTOPLAY included.
     */
    static void feedVideoOpened(long now) {
        long sinceTap = TapClock.msSinceTap(now);
        if (sinceTap < 0 || sinceTap > SCREEN_AFTER_TAP_MS || openedComments(now, sinceTap)) return;
        FEED_VIDEO_OPENED_AT.set(now);
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a tap opened a feed video's"
                + " player, so its first start in the next " + TAPPED_SCREEN_WINDOW_MS / 1000 + " s plays");
    }

    /**
     * Whether a feed video's player opened by a tap is waiting at [now] for its first start. Taking
     * it leaves none, and so does one past its window.
     */
    private static boolean takeFeedVideo(long now) {
        long at = FEED_VIDEO_OPENED_AT.get();
        if (at == NO_LINK || now < at || !FEED_VIDEO_OPENED_AT.compareAndSet(at, NO_LINK)) return false;
        return now - at <= TAPPED_SCREEN_WINDOW_MS;
    }

    /** Forgets a feed video's player waiting for its start: it started, or the person moved on. */
    private static void dropFeedVideo() {
        FEED_VIDEO_OPENED_AT.set(NO_LINK);
    }

    /**
     * The hook Open comments at full height brings, first thing as a Comment button, a comment bar
     * or a reel's description opens a post's comments. Facebook can open them in a split screen of
     * its own, the video above the comments, and start the video there with BY_AUTOPLAY. The tap
     * was for the comments, so that start waits like the feed's did, unless a video was already
     * playing, which the split screen carries on (#655).
     */
    public static void commentsOpening() {
        try {
            if (!on()) return;
            commentsOpened(SystemClock.uptimeMillis(), aVideoPlays());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "comments opened", failure);
        }
    }

    /**
     * Records a post's comments opening at [now] when a tap ended no more than
     * {@link #SCREEN_AFTER_TAP_MS} before and no video was [playing], so the screen or player that
     * tap opens isn't taken as one it asked to play. What that tap already left waiting goes too.
     */
    static void commentsOpened(long now, boolean playing) {
        long sinceTap = TapClock.msSinceTap(now);
        if (playing || sinceTap < 0 || sinceTap > SCREEN_AFTER_TAP_MS) return;
        COMMENTS_OPENED_AT.set(now);
        long tapEnd = now - sinceTap;
        if (tappedScreen.get() != null && tappedScreenAt >= tapEnd) dropTappedScreen();
        long video = FEED_VIDEO_OPENED_AT.get();
        if (video != NO_LINK && video >= tapEnd) dropFeedVideo();
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> "Tap to play: a tap opened a post's comments"
                + " with no video playing, so a video that opens with them waits");
    }

    /** Whether the tap that ended [sinceTap] before [now] opened a post's comments, before [now]. */
    private static boolean openedComments(long now, long sinceTap) {
        long at = COMMENTS_OPENED_AT.get();
        return at != NO_LINK && at >= now - sinceTap && at <= now;
    }

    /** Whether a video Facebook knows is playing with its view shown. */
    private static boolean aVideoPlays() {
        for (Object player : FeedVideoControls.knownPlayers()) {
            if (!FeedVideoControls.isPlaying(player)) continue;
            View view = views.of(player);
            if (view != null && view.isShown()) return true;
        }
        return false;
    }

    /** Records a link from another app opening a screen at [now]. */
    static void linkOpened(long now) {
        LINK_OPENED_AT.set(now);
    }

    /**
     * Whether a link is waiting at [now] for a BY_USER start. Taking it leaves none, and so does a
     * link past its window. A start whose clock was read before the link came isn't the link's.
     */
    private static boolean takeLink(long now) {
        long at = LINK_OPENED_AT.get();
        if (at == NO_LINK || now < at || !LINK_OPENED_AT.compareAndSet(at, NO_LINK)) return false;
        return now - at <= LINK_WINDOW_MS;
    }

    /** Forgets a waiting link: something else started, or the person moved on. */
    private static void dropLink() {
        LINK_OPENED_AT.set(NO_LINK);
    }

    /**
     * A swipe keeps the current video armed, but the next bind must wait for its own start, and a
     * link or a tapped screen still waiting is dropped: the person moved on from what it opened.
     */
    static void nonTapGesture() {
        ARMED.expireBindGrace();
        dropLink();
        dropTappedScreen();
        dropFeedVideo();
    }

    /**
     * The hook at each return of Facebook's Autoplay setting reader (VideoAutoPlaySettingsChecker).
     * While the switch is on it answers Off, the constant of the same enum named OFF, so the
     * surfaces that ask Facebook's setting draw their own play button. The stored setting is never
     * written, so turning the switch off shows what you chose again. With Inline feed video controls
     * on it answers what you chose: the feed gives a video a player only while autoplay is allowed,
     * and that button needs one to start. The gate still holds every start (#239).
     */
    public static Object autoplaySetting(Object answer) {
        Object given = answer;
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            if (!(answer instanceof Enum) || !on()) return answer;
            Enum<?> chosen = (Enum<?>) answer;
            Object off = offConstant(chosen.getDeclaringClass());
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "Autoplay setting");
            if (Settings.INLINE_FEED_VIDEO_CONTROLS.get()) return answer;
            logSettingOnce(chosen.name());
            given = off;
            return off;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "Autoplay setting", failure);
            given = answer;
            return answer;
        } finally {
            // The report's VIDEO STARTS section says what Facebook chose and what it was told (#602).
            VideoStarts.autoplayRead(answer, given);
        }
    }

    /**
     * The hook, first thing in the Reels controls' check of whether a reel starts with autoplay off,
     * which decides whether the reel shows its play button before anything plays. While the switch
     * is on it answers yes, so a reel the gate holds shows that button and one tap on it plays the
     * reel (the button's tap starts the player with BY_USER). [excluded] is the flag Facebook hands
     * the check first, which makes Facebook's own answer no whatever the setting (an ad break's
     * video), and it stays no. False lets Facebook's own check run.
     */
    public static boolean showReelPlayButton(boolean excluded) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            RuntimeException failure = failNext;
            if (failure != null) {
                failNext = null;
                throw failure;
            }
            if (excluded || !on()) return false;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "Reels play button");
            logReelButtonOnce();
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "Reels play button", failure);
            return false;
        }
    }

    /**
     * Runs only in the Reels PLAYING event branch. Facebook normally clears the initial overlay
     * only for certain viewer configurations. Our forced autoplay-off state needs that same
     * cleanup for every viewer once playback actually starts. Other control states stay native.
     */
    public static boolean clearReelPlayButton(boolean original, Object control) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            if (original || !on() || !(control instanceof Enum)) return original;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "Reels playback controls");
            return "AUTOPLAY_OFF_INIT_STATE".equals(((Enum<?>) control).name());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "Reels playback controls", failure);
            return original;
        }
    }

    /**
     * Runs where the Reels controls take Facebook's "autoplay disabled" event, which a reel's
     * autoplay check posts when it fails. The controls only listen for it on accounts where a
     * Facebook server flag turns that listener on, and there the event can land after the reel
     * started playing, past {@link #clearReelPlayButton}, so the play button comes back over the
     * playing reel until a tap (#91). True drops the event when [playerState] is PLAYING.
     */
    public static boolean keepReelPlaying(Object playerState) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            if (!on() || !(playerState instanceof Enum)) return false;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, "Reels autoplay check");
            return "PLAYING".equals(((Enum<?>) playerState).name());
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, "Reels autoplay check", failure);
            return false;
        }
    }

    /**
     * Runs after the Reels controls' autoplay-off check said yes, where the controls are built and
     * where they bind. A viewer a tap opened has often started its reel by the time it builds the
     * reel's controls, before they listen for the PLAYING event that clears the play button, so that
     * yes left the button over a reel that was already playing until a tap or Facebook's hide timer
     * (#655). True turns the yes into a no: the switch is on and [playerState], the controls' own
     * read of their player, is PLAYING.
     */
    public static boolean playingReelHidesButton(Object playerState) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            if (!on() || !(playerState instanceof Enum)) return false;
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, PLAYING_REEL_BUTTON);
            if (!"PLAYING".equals(((Enum<?>) playerState).name())) return false;
            HookStatus.counted(FamilyNames.TAP_TO_PLAY, PLAYING_REEL_BUTTON);
            logPlayingReelOnce();
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, PLAYING_REEL_BUTTON, failure);
            return false;
        }
    }

    private static void logPlayingReelOnce() {
        synchronized (LOG_LOCK) {
            if (playingReelLogged) return;
            playingReelLogged = true;
        }
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                () -> "Tap to play: a reel already playing when its controls were built gets no play button");
    }

    private static void logReelButtonOnce() {
        synchronized (LOG_LOCK) {
            if (reelButtonLogged) return;
            reelButtonLogged = true;
        }
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                () -> "Tap to play: Reels show their play button until a tap");
    }

    /** [groot] says [player] is an FbGrootPlayer, the only player the reel check may be handed. */
    private static boolean allow(Object player, Object trigger, String hook, String path, boolean groot) {
        try {
            HookStatus.invoked(FamilyNames.TAP_TO_PLAY);
            RuntimeException failure = failNext;
            if (failure != null) {
                failNext = null;
                throw failure;
            }
            boolean storiesWait = storiesWait();
            if (groot && player != null && (storiesWait || on()) && playsStory(player)) {
                HookStatus.bound(FamilyNames.TAP_TO_PLAY, "story start");
                // A story has no play button and a tap on it moves on, so with Video stories wait
                // for a tap off it plays as Facebook plays it, Tap to play on or off (#521).
                if (!storiesWait) return true;
                String name = trigger instanceof Enum ? ((Enum<?>) trigger).name() : null;
                boolean allowed = decideStory(player, name, SystemClock.uptimeMillis(), path);
                if (!allowed) PictureInPicture.startHeld(player);
                return allowed;
            }
            // A player on a search results surface follows the rules below even with Tap to play off (#363).
            boolean search = !on() && groot && player != null && searchWaits() && playsSearch(player);
            if (search) {
                path += " (search results)";
                if (!searchLogged) {
                    searchLogged = true;
                    Logger.printDebug(() -> "Tap to play: videos in search results wait for a tap");
                }
            }
            if (!on() && !search) {
                // Starts going ahead with the switch off aren't a run of reels the person started.
                reelRun = false;
                heldReel = new WeakReference<>(null);
                return true;
            }
            HookStatus.bound(FamilyNames.TAP_TO_PLAY, hook);
            String name = trigger instanceof Enum ? ((Enum<?>) trigger).name() : null;
            boolean reel = groot && playsReel(player);
            boolean armedBefore = player != null && ARMED.armed(player);
            boolean autoplayed = BY_AUTOPLAY.equals(name);
            String origin = groot && player != null ? originText(player) : null;
            boolean song = isPostSong(origin);
            boolean allowed = decide(player, name, reel && autoplayed, SystemClock.uptimeMillis(), path,
                    groot && player != null ? screenOf(player) : null, autoplayed && (song || inFeed(origin)));
            if (song && !allowed) HookStatus.counted(FamilyNames.TAP_TO_PLAY, SONG_HELD);
            if (reel) {
                int at = position(player);
                notePosition(at, name, allowed);
                noteUserResume(name, armedBefore, allowed, at, () -> new Throwable().getStackTrace());
            }
            // A held FbGrootPlayer start mustn't open in Picture-in-picture's window when Facebook is left (#90).
            if (groot && !allowed) PictureInPicture.startHeld(player);
            return allowed;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.TAP_TO_PLAY, hook, failure);
            return true;
        }
    }

    private static boolean on() {
        return Utils.settingsReady() && Settings.TAP_TO_PLAY.get();
    }

    private static volatile boolean searchLogged;

    /** Whether videos in search results wait for a tap, with Tap to play on or off (#363). */
    private static boolean searchWaits() {
        return Utils.settingsReady() && Settings.TAP_TO_PLAY_SEARCH.get();
    }

    /** Whether [player] plays on a search results surface: its PlayerOrigin is one of search's. */
    private static boolean playsSearch(Object player) {
        Object origin = origins.of(player);
        return origin != null && isSearchOrigin(origin.toString());
    }

    /**
     * Whether a PlayerOrigin's text, "origin::subOrigin" or just "origin", is search's. Facebook's
     * search origins are search_results_page, search_results_bloks, search_results_legacy and
     * search_result, and the rest of the search screens (search_typeahead, search_nullstate) begin
     * the same way. A reel or story opened from search carries search as its sub-origin and keeps
     * the reel or story rules instead.
     */
    static boolean isSearchOrigin(@Nullable String origin) {
        if (origin == null) return false;
        int split = origin.indexOf("::");
        String main = split < 0 ? origin : origin.substring(0, split);
        return main.toLowerCase(java.util.Locale.US).startsWith("search");
    }

    /** [player]'s PlayerOrigin as text, or null when it has none or the patch couldn't fill the reader. */
    @Nullable
    private static String originText(Object player) {
        Object origin = origins.of(player);
        return origin == null ? null : origin.toString();
    }

    /**
     * Whether a PlayerOrigin's text is a post's song. Facebook starts one with BY_AUTOPLAY as its post
     * comes into view or its photo opens, and the post's sound button plays it with BY_USER.
     */
    static boolean isPostSong(@Nullable String origin) {
        int split = origin == null ? -1 : origin.indexOf("::");
        return split >= 0 && origin.startsWith(POST_SONG, split + 2);
    }

    /**
     * Whether a PlayerOrigin's text, "origin::subOrigin" or just "origin", is a player in a feed (home,
     * a group, a profile, a page or a single post), as "group::feed_story" and "group::multimedia_post"
     * are. A viewer opened from one keeps the feed's origin and names itself after "::", so a name this
     * doesn't know leaves the start to the tap rule.
     */
    static boolean inFeed(@Nullable String origin) {
        if (origin == null || !FeedVideoAlone.fromFeed(origin)) return false;
        int split = origin.indexOf("::");
        String sub = split < 0 ? "" : origin.substring(split + 2);
        return IN_FEED.contains(sub) || sub.endsWith(FEED_UNIT);
    }

    /** Whether video stories wait for a tap of their own, with Tap to play on or off (#261). */
    private static boolean storiesWait() {
        return Utils.settingsReady() && Settings.TAP_TO_PLAY_STORIES.get();
    }

    /** Reads a player's PlayerOrigin, from the getter the patch fills. Tests put a stand-in here. */
    interface Origins {
        @Nullable Object of(Object player);
    }

    static volatile Origins origins = FeedVideoControls::playerOrigin;

    /** Reads the view an FbGrootPlayer's video is attached to, from the getter the patch fills. Tests put a stand-in here. */
    interface Views {
        @Nullable View of(Object player);
    }

    static volatile Views views = FeedVideoControls::playerView;

    /**
     * The Facebook screen [player]'s video is attached to, or null when no view is known or its
     * screen can't be read. Only an FbGrootPlayer may be passed.
     */
    @Nullable
    private static Activity screenOf(Object player) {
        View view = views.of(player);
        return view == null ? null : PictureInPicture.activityOf(view.getContext());
    }

    /** Whether [player] plays a story: its PlayerOrigin is the story viewer's. */
    private static boolean playsStory(Object player) {
        Object origin = origins.of(player);
        return origin != null && isStoryOrigin(origin.toString());
    }

    /**
     * Whether a PlayerOrigin's text, "origin::subOrigin" or just "origin", is a story's. The story
     * viewer's players say fb_stories_video_view, and a story opened from somewhere else carries
     * the story viewer as its sub-origin. A reel's sub-origin makes it a reel, and the reel viewer's
     * does even under the story viewer's origin, as the full reel opened from a story plays (#563).
     */
    public static boolean isStoryOrigin(@Nullable String origin) {
        if (origin == null) return false;
        int split = origin.indexOf("::");
        String main = split < 0 ? origin : origin.substring(0, split);
        String sub = split < 0 ? null : origin.substring(split + 2);
        return QualityChoice.surfaceOf(main, sub) == QualityChoice.Surface.STORY;
    }

    /**
     * Whether a PlayerOrigin's text, "origin::subOrigin" or just "origin", is a reel viewer's (#707):
     * either half names one, as fb_shorts_viewer, fb_shorts_profile_viewer or a search's
     * fb_shorts_viewer origin do, wherever the reel was opened from. A reel unit in the feed isn't one.
     */
    public static boolean isReelViewerOrigin(@Nullable String origin) {
        if (origin == null) return false;
        int split = origin.indexOf("::");
        String main = split < 0 ? origin : origin.substring(0, split);
        String sub = split < 0 ? null : origin.substring(split + 2);
        return QualityChoice.reelViewer(main) || QualityChoice.reelViewer(sub);
    }

    /**
     * The story rule, with the clock passed in. A story's start goes ahead when its player is
     * armed, for a media control, or when it's the player last held for a story and a tap ended
     * after that hold, no more than {@link #TAP_WINDOW_MS} ago. The tap that opened the story, or
     * moved to it, ended before its first start, so the story waits for one of its own: touch and
     * hold it, then let go, and the story viewer asks to play again. Arms the player when it lets
     * the start through.
     */
    static boolean decideStory(Object player, @Nullable String trigger, long now, String path) {
        boolean armed = ARMED.armed(player);
        long sinceTap = TapClock.msSinceTap(now);
        boolean control = trigger != null && CONTROLS.contains(trigger);
        boolean waiting = player == heldStory.get();
        boolean tapped = waiting && sinceTap >= 0 && sinceTap <= TAP_WINDOW_MS && now - sinceTap > heldStoryAt;
        boolean allowed = armed || control || tapped;
        if (allowed && (!armed || control)) ARMED.arm(player, now);
        if (allowed && waiting) {
            heldStory = new WeakReference<>(null);
            StoryPicturePrompt.played(player);
        }
        if (!allowed && !waiting) {
            heldStory = new WeakReference<>(player);
            heldStoryAt = now;
            // A profile picture that opened this story shows its prompt next time (#651).
            StoryPicturePrompt.held(player, now);
        }
        logDecision(allowed, trigger, sinceTap, armed, path + (tapped ? " (a story you tapped)" : " (a story)"));
        return allowed;
    }

    /**
     * The rule, with the clock passed in. Arms the player when it lets the start through.
     * [autoplayedReel] says the start is BY_AUTOPLAY on a player that plays a reel ({@link #playsReel}).
     * Facebook 581's Reels tab starts each reel it lands on that way, so it counts as the reel coming
     * into view: a tap on the tab doesn't let it through, and a run of reels does (#91). A start Keep
     * playing in the background asked for counts as a control: Facebook's background player carrying
     * on a video you started, or its notification's play ({@link BackgroundPlay#allowsStart}).
     */
    static boolean decide(Object player, @Nullable String trigger, boolean autoplayedReel, long now, String path) {
        return decide(player, trigger, autoplayedReel, now, path, null, false);
    }

    /**
     * The rule, with [screen], the Facebook screen [player]'s video shows on, when it's known.
     * That screen being in the picture-in-picture window is what makes a start the window's
     * ({@link #inPictureInPicture(Activity)}). [feedStart] says the start is BY_AUTOPLAY on a player in
     * a feed ({@link #inFeed}) or on a post's song ({@link #isPostSong}), which no tap ever asked for.
     */
    static boolean decide(Object player, @Nullable String trigger, boolean autoplayedReel, long now, String path,
            @Nullable Activity screen, boolean feedStart) {
        boolean armed = ARMED.armed(player);
        long sinceTap = TapClock.msSinceTap(now);
        boolean control = trigger != null && CONTROLS.contains(trigger) || BackgroundPlay.allowsStart(trigger);
        boolean recentTap = sinceTap >= 0 && sinceTap <= TAP_WINDOW_MS;
        boolean afterTap = recentTap && !visibilityDriven(trigger) && !autoplayedReel;
        boolean tapped = afterTap && !feedStart;
        // A tap or a control is the person at work, so a link waiting is no longer what started
        // this. An armed player's own restart leaves it for the player the link opened. A tapped
        // screen stays: the tap that opened it can start a player behind it on its way out.
        if (afterTap || control) dropLink();
        boolean inWindow = inPictureInPicture(screen);
        boolean window = !armed && !control && !tapped && inWindow;
        boolean back = !armed && !control && !tapped && !inWindow && backFromWindow(player, now);
        boolean linked = !armed && !control && !tapped && !window && !back && BY_USER.equals(trigger) && takeLink(now);
        boolean reelStart = REEL_IN_VIEW.equals(trigger) || autoplayedReel;
        boolean free = !armed && !control && !tapped && !window && !back && !linked;
        // With Only the first reel waits on, the reel a tap opened is that first reel, so it waits for
        // a tap of its own. The tap is still taken, so no later reel gets it (#91).
        boolean firstWaits = reelStart && Settings.TAP_TO_PLAY_REELS_AFTER_FIRST.get();
        // A tile in Home's Reels row opens its reel in a screen of its own: that tap was for this reel (#106).
        boolean opened = free && reelStart && takeTappedScreen(now) && !firstWaits;
        // A video tapped in a feed opens Facebook's player, and a plain one's start isn't a reel's (#239).
        boolean feedVideo = free && !opened && (reelStart || !visibilityDriven(trigger)) && takeFeedVideo(now)
                && !firstWaits;
        // One tap opens one video: whichever rule played it, the other has nothing left to wait for.
        if (opened || feedVideo) {
            dropTappedScreen();
            dropFeedVideo();
        }
        // A swipe forgets the last tap, so a reel that starts right after one came from that tap, on
        // the Reels tab say, not from swiping through Reels, and it waits.
        boolean run = free && !opened && !feedVideo && reelRun && !recentTap
                && reelStart && Settings.TAP_TO_PLAY_REELS_AFTER_FIRST.get();
        boolean allowed = armed || control || linked || tapped || window || back || opened || feedVideo || run;
        if (allowed && (!armed || control)) ARMED.arm(player, now);
        if (allowed && inWindow && player != null) {
            windowPlayer = new WeakReference<>(player);
            windowScreen = new WeakReference<>(screen);
        }
        noteReelRun(player, autoplayedReel || trigger != null && trigger.startsWith(REEL_TRIGGERS), allowed,
                tapped || control);
        // The tile's tap played this reel, as a tap on a waiting reel does, so the reels after it can follow.
        if (opened || feedVideo) reelRun = true;
        logDecision(allowed, trigger, sinceTap, armed, linked ? path + " (a link asked for it)"
                : window ? path + " (in picture-in-picture)" : back ? path + " (back from picture-in-picture)"
                : opened ? path + " (a reel a tap opened)"
                : feedVideo ? path + " (a feed video a tap opened)"
                : run ? path + " (a reel after one you played)"
                : autoplayedReel ? path + " (a reel)"
                : !allowed && afterTap ? path + " (the feed started it)" : path);
        return allowed;
    }

    /**
     * Whether [player] is the one the picture-in-picture window played and the window opened back
     * out into Facebook no more than {@link #BACK_FROM_WINDOW_MS} before [now]. Facebook pauses the
     * reel as the window opens out and starts it again with BY_AUTOPLAY, and held there it sat with
     * its play button over the time it had played in the window (#90). One start takes it.
     */
    private static boolean backFromWindow(Object player, long now) {
        long at = backFromWindowAt;
        if (player == null || player != windowPlayer.get() || at == NOT_BACK || now < at
                || now - at > BACK_FROM_WINDOW_MS) {
            return false;
        }
        forgetWindow();
        return true;
    }

    /** Forgets the window's player: it played on, was paused in the window, or the window went away. */
    private static void forgetWindow() {
        windowPlayer = new WeakReference<>(null);
        windowScreen = new WeakReference<>(null);
        backFromWindowAt = NOT_BACK;
    }

    /**
     * Keeps track of the run of reels {@link Settings#TAP_TO_PLAY_REELS_AFTER_FIRST} lets play. A
     * held reel start remembers its player, and a tap or a control that plays that player starts a
     * run (#91). Any held start ends it: a reel coming back from a sheet or another tab, or the feed
     * trying to start a video, means the person isn't swiping through Reels anymore, so the next
     * reel waits again. Tracked whatever the switch says; only the decision reads it.
     */
    private static void noteReelRun(Object player, boolean reelStart, boolean allowed, boolean yours) {
        if (!allowed) {
            reelRun = false;
            heldReel = new WeakReference<>(reelStart ? player : null);
        } else if (yours && player != null && player == heldReel.get()) {
            reelRun = true;
        }
    }

    /**
     * Whether Facebook sends [trigger] because something came into view or came back, never
     * because of a tap: BY_SHORT_FORM_VIDEO_FULLY_VISIBLE, which starts every reel you land on, and
     * the other _VISIBLE ones; BY_SHORT_FORM_VIDEO_ONRESUME, BY_SURFACE_ON_RESUME and the other
     * resume ones; BY_FRAGMENT_RESUME; and BY_FLYOUT, which Facebook's onResume and visibility hint
     * paths pass. A tap on the Reels tab, say, must not start the reel it lands on.
     */
    static boolean visibilityDriven(@Nullable String trigger) {
        if (trigger == null) return false;
        return trigger.endsWith("_VISIBLE") || trigger.endsWith("_ONRESUME") || trigger.endsWith("_ON_RESUME")
                || trigger.equals("BY_FRAGMENT_RESUME") || trigger.equals("BY_FLYOUT");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object offConstant(Class<?> type) {
        synchronized (OFF_BY_TYPE) {
            Object off = OFF_BY_TYPE.get(type);
            if (off == null) {
                off = Enum.valueOf((Class) type, OFF);
                OFF_BY_TYPE.put(type, off);
            }
            return off;
        }
    }

    private static void logSettingOnce(String chosen) {
        synchronized (LOG_LOCK) {
            if (!SETTINGS_LOGGED.add(chosen)) return;
        }
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE,
                () -> "Tap to play: Facebook's Autoplay setting " + chosen + " reads " + OFF);
    }

    private static void logDecision(boolean allowed, @Nullable String trigger, long sinceTap, boolean armed, String path) {
        String line;
        synchronized (LOG_LOCK) {
            decisions++;
            if (decisions <= LOGGED_ONE_BY_ONE) {
                line = "Tap to play: " + (allowed ? "allowed " : "held ") + (trigger == null ? "no trigger" : trigger)
                        + " " + (sinceTap < 0 ? "no tap" : sinceTap + " ms") + " armed " + (armed ? "yes" : "no") + path;
            } else {
                if (allowed) allowedSinceSummary++;
                else heldSinceSummary++;
                if (allowedSinceSummary + heldSinceSummary < SUMMED_UP_BY) return;
                line = "Tap to play: " + SUMMED_UP_BY + " more starts, " + allowedSinceSummary + " allowed, "
                        + heldSinceSummary + " held";
                allowedSinceSummary = 0;
                heldSinceSummary = 0;
            }
        }
        final String logged = line;
        Logger.diagnosticDebug(DiagnosticCategory.OTHER, SOURCE, () -> logged);
    }

    /** Screen for a reel menu action whose click carries no Context. */
    @Nullable
    static Activity currentScreen() {
        return front.get();
    }

    /**
     * Hushfacebook's activity watcher, as each Facebook screen comes to the front. A screen that
     * comes back full size while the window's player is remembered is the window opening back out:
     * a screen in the window is paused, not stopped, and resumes when it fills the screen again.
     */
    public static void activityResumed(Activity activity) {
        front = new WeakReference<>(activity);
        if (activity != null && windowPlayer.get() != null && !activity.isInPictureInPictureMode()) {
            backFromWindowAt = SystemClock.uptimeMillis();
        }
    }

    /**
     * Hushfacebook's activity watcher, as each Facebook screen is stopped. A window closed with its
     * X stops its screen, as leaving Facebook does, so its reel waits for a tap when you come back.
     * That's the window's own screen when it's known. The window's button leaves another screen in
     * front beside it, and Home stopping that one keeps the window's reel (#495). With no screen
     * known, the one in front is the window's.
     */
    public static void activityStopped(Activity activity) {
        Activity windowed = windowScreen.get();
        if (activity != null && activity == (windowed != null ? windowed : front.get())) forgetWindow();
    }

    /**
     * Whether [screen], the screen a player's video shows on, is in the picture-in-picture window.
     * With no screen known, whether the Facebook screen last brought to the front is. That one
     * stays the last there while the window is up when you leave Facebook, since a screen in the
     * window is paused, not replaced. The window's button and the More sheet's row open the window
     * with Facebook still on screen, though, and Android brings the screen under the viewer to the
     * front, a feed or a page, so by that one the window's reel was never in it and stayed held.
     * The window showed a frozen frame, and its play did nothing (#495).
     */
    static boolean inPictureInPicture(@Nullable Activity screen) {
        Activity activity = screen != null ? screen : front.get();
        return activity != null && activity.isInPictureInPictureMode();
    }

    /** Forgets every armed player and the log's counts. For tests. */
    static void forget() {
        ARMED.clear();
        WATCHED.clear();
        front = new WeakReference<>(null);
        heldReel = new WeakReference<>(null);
        reelRun = false;
        heldStory = new WeakReference<>(null);
        heldStoryAt = 0;
        StoryPicturePrompt.forget();
        origins = FeedVideoControls::playerOrigin;
        views = FeedVideoControls::playerView;
        playing = FeedVideoControls::isPlaying;
        forgetWindow();
        LINK_OPENED_AT.set(NO_LINK);
        dropTappedScreen();
        dropFeedVideo();
        COMMENTS_OPENED_AT.set(NO_LINK);
        tappedScreenAt = 0;
        synchronized (LOG_LOCK) {
            decisions = 0;
            allowedSinceSummary = 0;
            heldSinceSummary = 0;
            SETTINGS_LOGGED.clear();
            reelButtonLogged = false;
            partwayLogged = 0;
            userResumeLogged = false;
            reelPausesLogged = 0;
            Arrays.fill(PAUSES, 0);
            stopsLogged = 0;
            OFF_DISPLAY.clear();
        }
        failNext = null;
        VideoStarts.forget();
    }

    static boolean armed(Object player) {
        return ARMED.armed(player);
    }

    /**
     * Arms [player] for the start Pause reels while comments are open sends when the sheet closes.
     * The reel was playing before the sheet paused it, so it plays on with no tap.
     */
    static void armForResume(Object player) {
        ARMED.arm(player, SystemClock.uptimeMillis());
    }

    static int armedCount() {
        return ARMED.size();
    }

    /**
     * The players a start was let through on, by identity and weakly: a player Facebook drops is
     * forgotten with it, and one whose equals says it's another player is still itself.
     */
    static final class ArmedPlayers {
        private final Map<Key, Long> armedAt = new HashMap<>();
        private final ReferenceQueue<Object> gone = new ReferenceQueue<>();

        synchronized void arm(Object player, long now) {
            purge();
            if (player != null) armedAt.put(new Key(player, gone), now);
        }

        synchronized boolean armed(Object player) {
            purge();
            return player != null && armedAt.containsKey(new Key(player, null));
        }

        /** When [player] was armed, or Long.MIN_VALUE when it isn't. */
        synchronized long since(Object player) {
            purge();
            Long at = player == null ? null : armedAt.get(new Key(player, null));
            return at == null ? Long.MIN_VALUE : at;
        }

        synchronized void disarm(Object player) {
            purge();
            if (player != null) armedAt.remove(new Key(player, null));
        }

        synchronized void expireBindGrace() {
            purge();
            armedAt.replaceAll((player, at) -> Long.MIN_VALUE);
        }

        /** Disarms [player] unless its start came at or after [since]. */
        synchronized void disarmUnlessArmedSince(Object player, long since) {
            purge();
            if (player == null) return;
            Key key = new Key(player, null);
            Long at = armedAt.get(key);
            if (at != null && at < since) armedAt.remove(key);
        }

        synchronized int size() {
            purge();
            return armedAt.size();
        }

        synchronized void clear() {
            armedAt.clear();
            purge();
        }

        private void purge() {
            Reference<?> cleared;
            while ((cleared = gone.poll()) != null) {
                armedAt.remove(cleared);
            }
        }

        private static final class Key extends WeakReference<Object> {
            private final int hash;

            Key(Object player, @Nullable ReferenceQueue<Object> queue) {
                super(player, queue);
                hash = System.identityHashCode(player);
            }

            @Override
            public int hashCode() {
                return hash;
            }

            @Override
            public boolean equals(Object other) {
                if (other == this) return true;
                if (!(other instanceof Key)) return false;
                Object mine = get();
                return mine != null && mine == ((Key) other).get();
            }
        }
    }
}
