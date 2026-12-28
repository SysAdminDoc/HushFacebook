/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.content.res.Resources;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.facebook.comments.CommentSheetOptions;
import app.morphe.extension.facebook.comments.OpenSheets;
import app.morphe.extension.facebook.navigation.TranslucentBars;
import app.morphe.extension.facebook.reels.CaptionRoom;
import app.morphe.extension.facebook.reels.SeekPreviewRoom;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Keeps the progress bar of a video on screen. Two players hide theirs a few seconds in.
 *
 * <p>The Reels viewer's bar on 581 is the unified video scrubber (VDDScrubberPlugin). It has an
 * active look and a passive one, a thin line, and the patch asks {@link #keepsReelBar} first in the
 * passive one: a yes runs the active look instead, then {@link #hideTimeLabel} hides the elapsed
 * and total time the active look shows, so it appears only while you drag, as stock. The patch hides
 * the "most replayed" graph over the bar there too, as the passive look does, and {@link
 * #clearsLastReel} has it clear the graph and the chapter marks as the scrubber takes the next reel,
 * so one reel's doesn't stay over the next. When Facebook's Reels registry returns from a hand-over
 * without giving the scrubber the reel on screen, {@link #handsOver} and {@link #leftOnLastReel} hide
 * the bar and its time instead of leaving the last reel's stopped there, until a reel takes the
 * scrubber ({@link #mounts}). When the switch changes with Reels open, {@link #looksAgain} has the
 * scrubber's next progress update give the bar the look the switch now asks for, and turned on, it
 * lifts a playing reel's caption above the bar ({@link #liftFooters}). While a comment sheet shows, the
 * kept bar and its time step aside ({@link #stepsAsideForSheet}). Older builds' viewer used a bottom bar
 * (FbShortsViewerBottomSeekBarPlugin), which has two sizes. Facebook
 * makes it full size, with the thumb showing and the bar taking drags, when it shows a reel's
 * controls or while you scrub, and shrinks it to a line 2 dp high with the thumb hidden and drags
 * turned off when the controls go away or the reel plays on. The patch asks {@link #keepsReelBar}
 * first in the method that shrinks it, and a yes makes it full size instead, so the bar can be
 * read and dragged at any time. The time labels stay Facebook's: they show while you scrub.
 *
 * <p>A full-screen video's controls (the plugins built on the controls class
 * FeedFullscreenVideoControlsPlugin extends) set a timer to fade out each time they show or you
 * touch them. The patch asks {@link #keepsControls} first in the method that sets that timer, and
 * a yes sets none, so the controls and their progress bar stay until you tap the video, which
 * hides them as before. The newer Litho player hides its controls from its video controls
 * extension, 3 seconds after they show or are touched, and the player that Enter fullscreen
 * landscape mode opens runs on the Reels controls component, whose controller posts a runnable that
 * hides them about 3 seconds after a tap. The patch asks {@link #keepsControls} first in that
 * runnable, and the extension's post of its hide goes through {@link #postsControlsHide}, so a yes
 * hides nothing. A tap still hides them.
 *
 * <p>Tap the bar to seek, in the same family, is {@link TapToSeek}.
 *
 * <p>Off, paused, before the settings are ready, or when anything here fails, both answer no and
 * Facebook carries on with its own code.
 */
public final class ProgressBar {
    /** Counted under the patch's name each time the reel's bar is kept full size. */
    static final String REEL_BAR_KEPT = "Reel progress bar kept";
    /** Counted each time the kept bar drops the last reel's graph and chapter marks for the next reel. */
    static final String NEXT_REEL_CLEARED = "Reel bar cleared for the next reel";
    /** Counted each time the bar goes back to the start as the scrubber takes the next reel. */
    static final String NEXT_REEL_STARTED_OVER = "Reel bar started over for the next reel";
    /** Counted each time the next reel's time label shows 0:00 and its length as the scrubber takes it. */
    static final String NEXT_REEL_TIME_SHOWN = "Reel time shown from the start of the next reel";
    /** Counted each time a full-screen video's fade timer isn't set. */
    static final String CONTROLS_KEPT = "Video controls kept";

    /** Counted each time the time label is hidden after the active look. */
    static final String TIME_LABEL_HIDDEN = "Reel time label hidden";

    /** Counted each time a reel's length check for a bar is answered yes, whatever the reel's length. */
    static final String SHORT_REEL_BAR = "Reel passed the bar's length check";

    /** Counted each time a reel Facebook gave no bar at all gets one. */
    static final String NO_BAR_REEL = "Reel without a bar given one";

    /** Counted each time the time label is shown after the active look. */
    static final String TIME_LABEL_SHOWN = "Reel time label shown";

    /** Counted each time a time label Facebook left hidden is put back while the bar shows. */
    static final String TIME_LABEL_BACK = "Reel time label put back";

    /** Counted each time the kept bar's next move is set by {@link #barWaitMs} instead of Facebook's wait. */
    static final String BAR_SMOOTHED = "Reel bar moved smoothly";

    /** Counted each time the kept bar and its time step aside for a comment sheet ({@link #stepsAsideForSheet}). */
    static final String BAR_UNDER_SHEET = "Reel bar hidden under comments";

    /**
     * How long after a reel's window loses or gets back its focus the kept bar looks at the comment
     * sheets again, in ms: once as the sheet starts to slide, once after it has.
     */
    static final long[] SHEET_LOOK_MS = {120, 600};

    /** The kept bars hidden for a comment sheet, each with how it and its time label were. */
    private static final Map<View, SheetHold> sheetHolds = new WeakHashMap<>();

    /** Every bar a progress update has drawn, with its time label, for the windows' focus to look at. */
    private static final Map<View, WeakReference<ViewGroup>> sheetBars = new WeakHashMap<>();

    /** The reel windows watched for a comment sheet's window opening or closing over them. */
    private static final Set<ViewTreeObserver> sheetWindows = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The kept bar's shortest wait between moves, in ms, so it moves at most 30 times a second.
     * Every move redraws the Reels window: at a frame's wait (16 ms) the window drew about 55 times a
     * second for as long as a reel played on the S22, where Pause and Facebook's own bar draw it a
     * few times a second (#364).
     */
    static final long BAR_WAIT_MIN_MS = 33;

    /** The kept bar's longest wait between moves, in ms: Facebook's own. */
    static final long BAR_WAIT_MAX_MS = 100;

    /** The length, in ms, of the reel Facebook's bar info builder ran for last, or 0. Never taken. */
    private static volatile int barLengthMs;

    /** Counted each time a reel's footer is kept in its paused layout, with the caption above the bar. */
    static final String FOOTER_LIFTED = "Reel caption kept above the bar";

    /**
     * Counted each time a playing reel's footer is left to drop by the kept bar, with Show a reel's
     * time off, so there's no empty row where the time would go (#649).
     */
    static final String FOOTER_LEFT_DOWN = "Reel caption left down by the bar with the time off";

    /**
     * Counted each time a playing reel's caption or buttons get room above the kept bar, with Show a
     * reel's time off (#649).
     */
    static final String FOOTER_BAR_ROOM = "Reel caption given room above the bar with the time off";

    /**
     * Counted each time a reel's caption or buttons get Facebook's paused lift with Show a reel's
     * time on, where Facebook left them its playing layout under the kept time (#646).
     */
    static final String FOOTER_TIME_ROOM = "Reel caption given room above the bar and its time";

    /** The hook {@link #playingRoom} is reported under. */
    static final String FOOTER_ROOM_HOOK = "playing reel caption room";

    /** The name of the footer status a playing reel's footer has: Facebook's enum value. */
    static final String STATUS_HIDDEN = "HIDDEN";

    /** The name of the footer status a dragged bar's footer has, kept for a frame or two after the drag ends (#690). */
    static final String STATUS_DRAGGING = "DRAGGING";

    /** The name of the footer status a paused reel's footer has, which Facebook lifts itself. */
    static final String STATUS_VISIBLE = "VISIBLE";

    /** What {@link #footerStatus} records for a footer handed no status. */
    private static final String NO_STATUS = "none";

    /**
     * The least room {@link #playingRoom} gives, in dp: Facebook's playing layout ends the caption
     * 12 dp above the reel's foot, and the kept bar's box starts 34 dp above it (emulator, 1080 by
     * 2400 at 420 dpi: caption to 2158 over the bar from 2101, the reel's foot at 2190).
     */
    static final float BAR_ROOM_DP = 24f;

    /**
     * The row the time takes under a paused reel's caption, in dp (emulator: 2039 to 2096). A
     * playing reel's room is Facebook's paused lift less this row, so the caption ends where the
     * time would and the bar keeps the gap it has paused.
     */
    static final float TIME_ROW_DP = 21f;

    /**
     * The name of the footer status {@link #footerStatus} last saw on this thread, {@link #NO_STATUS}
     * for none, or null when it hasn't run since {@link #playingRoom} last read it.
     */
    private static final ThreadLocal<String> footerSeen = new ThreadLocal<>();

    /** The paused lift, status, time switch and room {@link #playingRoom} last logged, so each change logs once. */
    private static volatile String loggedRoom;

    /** Counted each time the scrubber looks for the reel's video on another player. */
    static final String BORROWED_VIDEO = "Reel scrubber looked for the reel on another player";

    /** Counted each time a bar drawn on another player's video data is given a key of its own. */
    static final String LENT_KEYED = "Reel scrubber keyed apart on another player's video";

    /** Counted each time a bar is drawn on the viewer's own video data after one was lent some. */
    static final String OWN_AFTER_LENT = "Reel scrubber drawn on the viewer's own video after another's";

    /** The key of a bar drawn on another player's video data. */
    static final String LENT_REEL_KEY = "hushfacebookLentReel";

    /** How many lent video data are remembered: the viewer renders the reel on screen and its neighbours. */
    private static final int MAX_LENT = 4;

    /** The video data lent to bars lately, oldest first. */
    private static final List<WeakReference<Object>> LENT = new ArrayList<>();

    /** Counted each time a footer laid out for a playing reel is lifted above the bar after the switch went on. */
    static final String FOOTER_LIFTED_AGAIN = "Reel caption lifted above the bar after the switch went on";

    /** Counted each time a short reel's check for the faded bar look is answered no. */
    static final String FADED_LOOK_SKIPPED = "Short reel kept from the faded bar";

    /** Counted each time the bar, while kept, is still set to the look that fades it out. */
    static final String FADED_LOOK = "Reel bar set to the faded look";

    /** Counted each time the bar, while kept, is still set to the look that hides it. */
    static final String INVISIBLE_LOOK = "Reel bar set to the invisible look";

    /** Counted each time the bar, while kept, takes back the place of a look Facebook parked to hide it. */
    static final String PARKED_HIDE_REPLACED = "Reel bar kept over a parked hide";

    /** Counted each time a reel hand-over ends with the scrubber still on the last reel, so the kept bar is hidden. */
    static final String LAST_REEL_HIDDEN = "Reel bar hidden while it holds the last reel";

    /** Counted each time a look that would show the bar is dropped while the bar holds the last reel. */
    static final String LAST_REEL_LOOK = "Reel bar kept from showing the last reel";

    /**
     * Counted each time a reel settles on screen with no hand-over, load or light mount of the kept
     * bar's scrubber, so the bar still holding the reel swiped away from is hidden (#738).
     */
    static final String STRANDED_HIDDEN = "Reel bar hidden while it holds a reel swiped away from";

    /** Counted each time a bar hidden that way shows again because the reel it holds is back on screen. */
    static final String STRANDED_BACK = "Reel bar back with the reel it holds";

    /**
     * Counted each time a reel plays while the registry's last pick is another reel, and the
     * hand-over Facebook asked for that reel earlier runs again (#575, #738).
     */
    static final String PLAYING_HANDED = "Reel bar handed to the reel playing after Facebook left it on another";

    /**
     * How long after a player starts {@link #playsWithoutBar} looks at it. Facebook's own hand-over
     * comes before the reel plays on the S22, and one that waits for the reel's player within a second.
     */
    static final long PLAY_LOOK_MS = 1000;

    /** The hook name {@link #reelPlays} and {@link #playsWithoutBar} report under. */
    private static final String PLAY_HOOK = "reel bar for the reel playing";

    /** How many reels' hand-overs {@link #keptAsks} holds. */
    static final int ASKS_KEPT = 12;

    /** Counted each time Facebook's Reels scrubber registry, its hide flag set, hides every bar instead of handing one over. */
    static final String REGISTRY_HID_EVERY_BAR = "Reel bar hidden on every reel by Facebook's registry";

    /** Counted each time the registry has no scrubber for a reel, so the kept bar left on the last reel is hidden. */
    static final String NO_SCRUBBER_HIDDEN = "Reel bar hidden for a reel the registry has no scrubber for";

    /** Counted each time a hand-over the registry had no scrubber for runs again once a scrubber has loaded. */
    static final String HAND_OVER_AGAIN = "Reel bar handed over again after a scrubber's load";

    /**
     * How long a hand-over with no scrubber waits for one to load. The S22 saw 3 to 210 ms on warm
     * hand-overs, and 1,184 to 1,338 ms on a cold Reels tab visit (#575, #715).
     */
    static final long MISSED_HAND_OVER_MS = 2500;

    /** Counted each time the scrubber skips Facebook's cold-start first-reel defer (#575, #715). */
    static final String FIRST_REEL_SHOWN = "First reel bar shown without waiting for playback";

    /** Counted each time the registry stops short of a hand-over because the reel's player isn't made yet. */
    static final String REGISTRY_NO_PLAYER = "Reel bar hand-over stopped by Facebook's registry for a reel with no player yet";

    /** Counted each time the registry stops short of a hand-over because the reel has no id. */
    static final String REGISTRY_NO_ID = "Reel bar hand-over stopped by Facebook's registry for a reel with no id";

    /** Counted each time a hand-over stopped for want of the reel's player runs again. */
    static final String NO_PLAYER_AGAIN = "Reel bar handed over again once the reel's player could be made";

    /**
     * How long a hand-over stopped for want of the reel's player waits before it runs again, and how
     * many times it does. The S22 saw Facebook ask again 450 ms later on its own; the phone in #505
     * never asked again, and the bar stayed on the first video.
     */
    static final long NO_PLAYER_MS = 250;
    static final int NO_PLAYER_TRIES = 8;

    /** Counted each time an older scrubber unloading leaves the registry's default holder with the scrubber that loaded after it. */
    static final String DEFAULT_HOLDER_KEPT = "Reel bar's scrubber kept in the registry past an older one's unload";

    /** Counted each time a press of the bar leaves a reel's name and buttons up instead of Facebook's seek look. */
    static final String OVERLAY_KEPT = "Reel overlay kept on a press of the bar";

    /** Events of one press come closer together than this, so a longer gap starts another press for the log. */
    static final long OVERLAY_LOG_GAP_MS = 1000;

    private static volatile long overlayKeptAt;

    /** Counted each time a bar still in Facebook's thin look is made full size, after the switch went on. */
    static final String KEPT_LOOK_AGAIN = "Reel bar made full size after the switch went on";

    /** Counted each time a bar still in the kept look goes back to Facebook's look, after the switch went off. */
    static final String FACEBOOK_LOOK_AGAIN = "Reel bar given back to Facebook after the switch went off";

    /** Counted each time a bar hidden for holding the last reel comes back once a reel takes it. */
    static final String LAST_REEL_BACK = "Reel bar back once a reel takes it";

    /** Counted each time a reel's bar update is run again because nothing had drawn the reel since its light mount. */
    static final String UPDATE_AGAIN = "Reel bar update run again after a hand-over";

    /** Counted each time a scrubber reloaded on its reel, with nothing drawn since, is handed that reel again by Facebook's registry (#632). */
    static final String HELD_HAND_OVER = "Reel bar handed its reel again after a reload that drew nothing";

    /**
     * The watch's run at which a scrubber reloaded on the reel it held, with nothing drawn since, is
     * handed that reel again: the second, about a second after the reload, once one more run of the
     * update has had its chance to draw (#632).
     */
    static final int HELD_HAND_OVER_RUN = 2;

    /** Counted each time a reel's bar still marked as hidden for a scroll is shown, the scroll having ended long before. */
    static final String SCROLL_ENDED = "Reel bar shown after a scroll that never reported its end";

    /**
     * The watch's run from which a bar still marked as hidden for a scroll is shown: the second, about
     * a second after the light mount, well after any swipe that brought the reel in has settled.
     */
    static final int SCROLL_END_RUN = 2;

    /** Counted each time a reel's bar update is run again because a press on the bar let go. */
    static final String BAR_RELEASE = "Reel bar update run again after a press";

    /** How long after the bar is let go its update runs again, so a seek Facebook started has landed. */
    static final long BAR_RELEASE_MS = 300;

    /** Counted each time a live video's bar is let go part way and its seek is let through (#482). */
    static final String LIVE_SEEK = "Live video bar let go, seek let through";

    /** Counted each time a live video's bar is let go at its end, which takes it back to live (#482). */
    static final String LIVE_EDGE = "Live video bar let go at its end, back to live";

    /** Counted each time the scrubber's bar seeks a live video and the player is marked rewound for it (#482). */
    static final String LIVE_BAR_SEEK = "Live video scrubber seek let through";

    /**
     * Counted each time the bar is let go part way on a live stream whose settings say it isn't live,
     * and the player is marked rewound so the seek moves it (#482).
     */
    static final String LIVE_STREAM_SEEK = "Live stream bar let go, marked rewound";

    /** How long after a light mount, and then between checks, a kept bar is checked for having drawn its reel. */
    static final long UPDATE_CHECK_MS = 500;

    /** The most checks after one light mount: about 30 seconds of a reel that doesn't start. */
    static final int UPDATE_CHECKS = 60;

    /** The scrubber's looks that leave no bar on screen: 2 fades it out, 4 hides it. */
    static final int FADED = 2;
    static final int INVISIBLE = 4;

    /**
     * The least time between two refreshes of one time label. Facebook updates the bar many times a
     * second and each write lays the label out again, so the time is written about four times a
     * second, often enough for a seconds readout.
     */
    static final long TIME_REFRESH_MS = 250;

    private static final String FAMILY = FamilyNames.PROGRESS_BAR;

    /**
     * Each label's last refresh. Two scrubbers can update at once (the reel on screen and the next
     * one being readied), and each is held to {@link #TIME_REFRESH_MS} on its own.
     */
    private static final Map<View, Long> lastRefresh = new WeakHashMap<>();

    /**
     * The time labels of the scrubbers that have the kept look: {@link #hideTimeLabel} ran for them,
     * from the passive look's hook. Facebook's own passive look running anywhere ({@link
     * #keepsReelBar} answering no) empties it. Facebook asks for a look only on a touch or a change
     * of look, so a switch flipped with Reels open left each scrubber in the look it had, and
     * {@link #looksAgain} compares the two.
     */
    private static final Set<View> keptLooks = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The Reels footers' seek bar status holders Facebook made, each reported by {@link #footerMade}
     * and held no longer than Facebook holds it. Facebook sets a footer's status only on a player
     * event, so the reel on screen when the switch went on kept its playing layout, with the caption
     * where the kept bar and its time go (#73), and {@link #looksAgain} lifts these.
     */
    private static final Set<Object> footers = Collections.newSetFromMap(new WeakHashMap<>());

    /** Forgets every footer {@link #footerMade} reported, for tests, which share one process. */
    static void forgetFootersForTests() {
        synchronized (footers) {
            footers.clear();
        }
    }

    /** Ends every watch {@link #mounts} started, for tests, which share one process. */
    static void forgetWatchesForTests() {
        watches.clear();
        releasedBar = null;
        takenBars.clear();
        checkedBar = null;
    }

    /** Facebook's footer lift in its place, for tests, where the stub has nothing behind it. */
    @Nullable
    static volatile FooterLift footerLiftForTests;

    interface FooterLift {
        boolean lift(Object footer);
    }

    /**
     * A reel hand-over Facebook may leave unfinished: the reel the scrubber holds, the one on screen,
     * and what the extension did about it.
     */
    private static final class HandOver {
        final WeakReference<View> bar;
        @Nullable final String held;
        @Nullable final String shown;
        /** Facebook ran the scrubber's light mount, which takes the reel on, during the hand-over. */
        boolean mounted;
        /** The extension hid the bar and its time, and the bar's visibility before that. */
        boolean hidden;
        int barWas = View.VISIBLE;
        /** Facebook hid the bar itself afterwards, so its looks own the bar again. */
        boolean facebookHid;
        boolean dropLogged;
        /**
         * Noted by {@link #strandedOn}, not a hand-over: a reel settled on screen and Facebook handed
         * the scrubber nothing, so it holds the reel swiped away from (#738).
         */
        boolean stranded;

        HandOver(@Nullable View bar, @Nullable String held, @Nullable String shown) {
            this.bar = new WeakReference<>(bar);
            this.held = held;
            this.shown = shown;
        }
    }

    /**
     * Each scrubber's time label while that scrubber holds a reel other than the one on screen: from
     * a hand-over to another reel until Facebook's light mount takes the reel on, or the reel the
     * scrubber holds is back on screen.
     */
    private static final Map<View, HandOver> handOvers = new WeakHashMap<>();

    /**
     * Each time label's scrubber, from that scrubber's last load or light mount, so a hand-over's
     * debug line can say which scrubber Facebook's registry picked (#505).
     */
    private static final Map<View, WeakReference<Object>> scrubbers = new WeakHashMap<>();

    /**
     * A scrubber Facebook's light mount just handed a reel, watched from the mount until its progress
     * update draws that reel past its start ({@link #refreshesTime} is reached), the next mount, or
     * {@link #UPDATE_CHECKS} checks. A draw at the start alone doesn't end it: a reel still loading
     * draws once at 0:00, and an update that then finds the player not ready stops for good (#575).
     */
    private static final class Watch {
        final WeakReference<Object> scrubber;
        @Nullable final String reel;
        int checks;
        int runs;
        /** Started by a load, not a light mount. */
        boolean loaded;
        /** Started by a load of the reel the scrubber's last load took, which nothing drew since (#632). */
        boolean reloaded;
        /** Started as the bar was let go, by {@link #updateAfterRelease}, not by a reel taken (#575). */
        boolean released;
        /** When the update last drew the reel with its bar still at the start, or 0. */
        long drewStartAt;
        /** The bar it drew then. */
        @Nullable WeakReference<View> startBar;

        /** Whether the update needs no help: it drew just now, or a finger is on the bar. */
        boolean busy() {
            if (drewStartAt == 0) return false;
            if (SystemClock.uptimeMillis() - drewStartAt < UPDATE_CHECK_MS) return true;
            View bar = startBar == null ? null : startBar.get();
            return bar != null && bar.isPressed();
        }

        Watch(Object scrubber, @Nullable String reel) {
            this.scrubber = new WeakReference<>(scrubber);
            this.reel = reel;
        }
    }

    /** Each time label's watch, from {@link #mounts} until its scrubber's update draws the reel. */
    private static final Map<View, Watch> watches = new WeakHashMap<>();

    /** Facebook's progress update in its place, for tests, where the stub has nothing behind it. */
    @Nullable
    static volatile UpdateAgain updateAgainForTests;

    interface UpdateAgain {
        void run(Object scrubber);
    }

    /**
     * The seek requests the scrubber's bar release made, each with whether the bar was let go at its
     * end. Facebook's seek handler asks {@link #liveSeekRefused} about each once (#482).
     */
    private static final Map<Object, BarSeek> seeks = Collections.synchronizedMap(new WeakHashMap<>());

    /** The player can dispatch a seek on another thread. Never retain a request, view or player there. */
    private static final Map<Long, BarSeek> pendingTaps = new HashMap<>();

    private static final class BarSeek {
        final boolean atEnd = releasedAtEnd;
        final long releasedAt = SystemClock.uptimeMillis();
        final int tapMs;
        boolean ready;

        BarSeek(int targetMs) {
            tapMs = TapToSeek.playingLift() ? targetMs : -1;
        }
    }

    /** Whether the bar last let go sat at its end, for the seek request its release goes on to make. */
    private static volatile boolean releasedAtEnd;

    /** No release at the bar's end for {@link #liveBarSeek} to read. */
    private static final long NO_END_RELEASE = Long.MIN_VALUE;

    /**
     * When the bar was last let go at its end, for the scrubber's own bar seek that release queues
     * after the seek handler's, or {@link #NO_END_RELEASE}. {@link #liveBarSeek} reads it once.
     */
    private static volatile long endReleaseAt = NO_END_RELEASE;

    /** Facebook's live latency setter in its place, for tests, where the stub has nothing behind it. */
    @Nullable
    static volatile LiveRewind liveRewoundForTests;

    interface LiveRewind {
        void run(Object player, boolean rewound);
    }

    /** The player's playback engine in its place, for tests, where the stubs have nothing behind them. */
    @Nullable
    static volatile LiveStream liveStreamForTests;

    interface LiveStream {
        /** The engine's live offset, non-zero only while it plays a live stream. */
        long offset(Object player);

        /** The player's flag that has its seeks add that offset, or null. */
        @Nullable
        AtomicBoolean shift(Object player);
    }

    /** The trigger name of a seek the bar sends, Facebook's EventTriggerType constant. */
    static final String BAR_SEEK_TRIGGER = "BY_SEEKBAR_CONTROLLER";

    /** How long after the bar is let go the scrubber's own bar seek still counts as that release's. */
    static final long BAR_SEEK_AFTER_RELEASE_MS = 3000;

    /**
     * The player {@link #liveSeekRefused} just marked rewound and let a seek through for, on the thread
     * that goes on into the player's seek, so {@link #liveBarSeek} doesn't mark it a second time.
     */
    private static final ThreadLocal<Object> handedOn = new ThreadLocal<>();

    /** Forgets the seek requests the bar's release made, for tests, which share one process. */
    static void forgetLiveSeeksForTests() {
        seeks.clear();
        synchronized (pendingTaps) { pendingTaps.clear(); }
        releasedAtEnd = false;
        endReleaseAt = NO_END_RELEASE;
        handedOn.remove();
    }

    /** Facebook's end of a scroll in its place, for tests, where the stub has nothing behind it. */
    @Nullable
    static volatile EndScroll endScrollForTests;

    interface EndScroll {
        boolean run(Object scrubber);
    }

    /** Facebook's side of a hand-over run again, in its place for tests, where the stubs have nothing behind them. */
    @Nullable
    static volatile HandOverAgain handOverAgainForTests;

    interface HandOverAgain {
        @Nullable
        Object swapBarInfo(Object scrubber, @Nullable Object info);

        @Nullable
        default String uploadVideoId(Object model) {
            return null;
        }

        void handOver(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                      Object origin, @Nullable Integer key, int index);

        /** Facebook's registry handing [scrubber] the reel it holds again, as {@link #handOverHeld} does. */
        default void handOverHeld(Object scrubber) {
        }
    }

    /** The hand-over {@link #missesHandOver} is holding for a scrubber's load. */
    @Nullable
    private static Runnable missedHandOver;

    /** The registry call running now, from {@link #asksHandOver} until it hides, finds no scrubber or ends. */
    @Nullable
    private static Runnable currentAsk;

    /** The call {@link #asksHandOver} was just handed, until {@link #handsOver} says which reel it's for. */
    @Nullable
    private static Asked askNow;

    /**
     * How long a hand-over Facebook asked for is kept for {@link #handsTo}: as long as the viewer may
     * take to line up after the window closed, and the looks at the bar after that. No longer, as it
     * keeps the Activity's context.
     */
    static final long ASKED_KEPT_MS = WindowNextReel.LINE_UP_MS + 2000;

    /** The hand-overs asked for lately, by their reel's id, for the reel back from the window (#750). */
    private static final Map<String, Asked> asked = new HashMap<>();

    private static final class Asked {
        final WeakReference<Object> registry;
        final Runnable run;

        Asked(@Nullable Object registry, Runnable run) {
            this.registry = new WeakReference<>(registry);
            this.run = run;
        }
    }

    /** The call {@link #asksHandOver} was just handed while the bar is kept, until {@link #handsOver} says which reel it's for. */
    @Nullable
    private static KeptAsk keptNow;

    /**
     * The hand-overs Facebook's registry was asked for while the bar is kept, the newest {@link
     * #ASKS_KEPT}, by their reel's id, for {@link #playsWithoutBar} (#575). Main thread only.
     */
    private static final Map<String, KeptAsk> keptAsks = new LinkedHashMap<String, KeptAsk>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, KeptAsk> eldest) {
            return size() > ASKS_KEPT;
        }
    };

    /**
     * One registry call's arguments, held weakly, so a kept call never keeps a closed viewer's
     * Activity. One that has lost any of them runs no more.
     */
    private static final class KeptAsk {
        final WeakReference<Object> registry;
        private final WeakReference<?>[] parts;
        @Nullable private final Integer key;
        private final int index;

        KeptAsk(@Nullable Object registry, @Nullable Object context, @Nullable Object session, @Nullable Object reel,
                @Nullable Object host, @Nullable Object surface, @Nullable Object origin, @Nullable Integer key, int index) {
            this.registry = new WeakReference<>(registry);
            Object[] held = {registry, context, session, reel, host, surface, origin};
            parts = new WeakReference<?>[held.length];
            for (int i = 0; i < held.length; i++) parts[i] = held[i] == null ? null : new WeakReference<>(held[i]);
            this.key = key;
            this.index = index;
        }

        /** The hand-over on these arguments, or null once one of them is gone. */
        @Nullable
        Runnable call() {
            Object[] held = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) {
                if (parts[i] == null) continue;
                held[i] = parts[i].get();
                if (held[i] == null) return null;
            }
            return () -> handOverWith(held[0], held[1], held[2], held[3], held[4], held[5], held[6], key, index);
        }
    }

    /** The unit requested by the registry. Only consulted on its missing-ID branch. */
    @Nullable private static WeakReference<Object> requestedReel;

    /** The player origin the registry was last asked with, for the debug lines of a stopped hand-over. */
    @Nullable private static WeakReference<Object> askedOrigin;

    /** The origin of the last player Tap to play held, for the same lines. */
    @Nullable private static volatile WeakReference<Object> heldOrigin;

    /** A load retry clears the bar info for the duration of the call. Keep its ID with its own label. */
    @Nullable private static Pick retryingLoad;

    /** The main-thread retry is valid only until that scrubber or its time label is reused. */
    private static final Map<Object, Pick> queuedLoads = new IdentityHashMap<>();

    /** The hand-over {@link #registryNoPlayer} runs again, and how many times it has. */
    @Nullable
    private static Runnable noPlayerAsk;
    private static int noPlayerTries;

    /** Whether the registry runs now because {@link #registryNoPlayer} ran its hand-over again. */
    private static boolean askingAgain;

    /** Whether the registry runs now because {@link #handOverHeldAgain} asked it to hand a reloaded scrubber its reel. */
    private static boolean handingHeld;

    /** The label of the hand-over running now, between {@link #handsOver} and {@link #leftOnLastReel}. */
    @Nullable
    private static WeakReference<View> handingOver;

    /** The registry making the current request, from {@link #asksHandOver}. */
    private static WeakReference<Object> askingRegistry = new WeakReference<>(null);

    /**
     * Each registry's last pick. Opening a Page reel starts another registry before its scrubber
     * loads. Hiding the tab's bar then would block its passive look when Back resumes the tab.
     */
    private static final Map<Object, Pick> lastPicks = new WeakHashMap<>();

    private static final class Pick {
        final WeakReference<View> label;
        final WeakReference<View> bar;
        @Nullable final String shown;

        Pick(View label, @Nullable View bar, @Nullable String shown) {
            this.label = new WeakReference<>(label);
            this.bar = new WeakReference<>(bar);
            this.shown = shown;
        }
    }

    /**
     * The reel length the bar info builder last logged, so a bar info built again for the same reel
     * doesn't log again. Only the debug log reads it.
     */
    private static volatile int lastLoggedLengthMs = -1;

    /**
     * The bar info Facebook's builder made last: the reel's length, when, and on which thread. As the
     * scrubber takes another reel, the builder runs for that reel about a millisecond before {@link
     * #nextReel} (seen on the S22 on every swipe, #120), so nextReel can show the reel's length right
     * away instead of hiding the time until the reel plays. Whether Facebook gave the reel a bar of
     * its own goes along, so a reel it gave none, an ad mostly, gets its footer clear of the kept bar.
     */
    private static final class BarInfo {
        final int lengthMs;
        final boolean facebook;
        final long at;
        final Thread thread;

        BarInfo(int lengthMs, boolean facebook, long at, Thread thread) {
            this.lengthMs = lengthMs;
            this.facebook = facebook;
            this.at = at;
            this.thread = thread;
        }

        /** Whether this was built on this thread at most {@link #BAR_INFO_FRESH_MS} ago, so it's the next reel's. */
        boolean fresh() {
            if (thread != Thread.currentThread()) return false;
            long age = SystemClock.uptimeMillis() - at;
            return age >= 0 && age <= BAR_INFO_FRESH_MS;
        }
    }

    @Nullable
    private static volatile BarInfo lastBarInfo;

    /** How old the last bar info can be for {@link #nextReel} to take it as the next reel's. */
    static final long BAR_INFO_FRESH_MS = 50;

    /** Forgets every hand-over and the scrubber last picked, for tests, which share one process. */
    static void forgetHandOversForTests() {
        handOvers.clear();
        scrubbers.clear();
        queuedLoads.clear();
        handingOver = null;
        askingRegistry.clear();
        requestedReel = null;
        retryingLoad = null;
        lastPicks.clear();
        lastBarInfo = null;
        barLengthMs = 0;
        missedHandOver = null;
        currentAsk = null;
        askNow = null;
        asked.clear();
        keptNow = null;
        keptAsks.clear();
        noPlayerAsk = null;
        noPlayerTries = 0;
        askingAgain = false;
        handingHeld = false;
    }

    private ProgressBar() {
    }

    /** While dragging, let the scrubber update the preview and send only its final player seek.
     * Repeated seeks can leave the loading timer waiting for playback after it already resumed. */
    public static boolean seekOnRelease(boolean live) {
        try {
            return !live && Utils.settingsReady() && !HushfacebookPause.isPaused() && Settings.KEEP_PROGRESS_BAR.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "seek while dragging", failure);
            return false;
        }
    }

    /**
     * The hook, first thing in the Reels viewer's method that shrinks its progress bar. True makes
     * the bar full size instead; false lets Facebook shrink it.
     */
    public static boolean keepsReelBar() {
        boolean kept = keeps("reel progress bar", REEL_BAR_KEPT);
        // Facebook's own look goes on: no scrubber can be counted on to keep the kept look past it.
        if (!kept) keptLooks.clear();
        return kept;
    }

    /**
     * The hook in the scrubber's progress update, ahead of the time refresh, with the scrubber's time
     * label. True has the patch run the scrubber's passive look, which the hook in it turns into the
     * active one while the bar is kept and leaves as Facebook's otherwise. That happens once the look
     * the scrubber has stops matching the switch: turned on with Reels open, the bar stayed Facebook's
     * thin line, and turned off, it stayed full size with its time stopped there and carried onto the
     * next reel, until a touch or a restart. While a hand-over hides the bar for holding the last reel,
     * nothing changes. Turned on, the footers laid out for a playing reel are lifted too ({@link
     * #liftFooters}), so the bar and its time don't sit on that reel's caption.
     */
    public static boolean looksAgain(@Nullable ViewGroup label) {
        try {
            if (label == null) return false;
            boolean kept = Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get();
            if (kept == keptLooks.contains(label)) return false;
            HandOver over = handOvers.get(label);
            if (over != null && over.hidden) return false;
            HookStatus.invoked(FAMILY);
            if (kept) {
                HookStatus.bound(FAMILY, "reel bar look again");
                // The passive look's hook adds it too. Added here, a hook that didn't run isn't asked
                // for again on every update.
                keptLooks.add(label);
                HookStatus.counted(FAMILY, KEPT_LOOK_AGAIN);
                Logger.printDebug(() -> "Reel bar: the switch is on, so the bar takes the kept look");
                liftFooters();
            } else {
                keptLooks.remove(label);
                HookStatus.counted(FAMILY, FACEBOOK_LOOK_AGAIN);
                Logger.printDebug(() -> "Reel bar: the switch is off, so the bar goes back to Facebook's look");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar look again", failure);
            return false;
        }
    }

    /**
     * The hook, as the scrubber takes another video. Facebook keeps one scrubber for the Reels
     * viewer and hands it reel after reel without asking for a look again, and the passive
     * look, which the kept bar never takes, is what took the last reel's "most replayed" graph and
     * chapter marks away. True has the patch hide the graph and run Facebook's own reset of the
     * chapter marks, which also brings back a bar the marks drew over; a reel with its own marks gets
     * them again from Facebook. False loads the reel as Facebook does.
     */
    public static boolean clearsLastReel() {
        return keeps("reel bar reset", NEXT_REEL_CLEARED);
    }

    /**
     * The hook, as the scrubber takes another video, with its time label and its bar. Facebook
     * leaves both where the last reel stopped, and only a playing reel's progress update moves them.
     * A reel that waits, held by Tap to play or for a player that's slow to start, showed the last
     * reel's position and time until it played, with Facebook's thin line as much as with the kept
     * bar (#90, #120). While the bar is kept or Tap to play is on, this puts the bar back at the
     * start. A time label that stays up shows 0:00 and the reel's own length right away when the
     * reel's bar info was just built ({@link #startsTime}), and otherwise goes invisible until {@link
     * #refreshesTime} puts it back with the reel's own time, which waits for the reel to play (0.7 s
     * on the S22, a second or more on a slow connection, #120). Otherwise Facebook's code runs as it
     * would. {@link ReelBarFollow} hears of the hand-over first, with whether that bar info said
     * Facebook gave the reel no bar of its own, as it does an ad.
     */
    public static void nextReel(@Nullable ViewGroup label, @Nullable View bar) {
        try {
            HookStatus.invoked(FAMILY);
            BarInfo info = lastBarInfo;
            ReelBarFollow.handedOver(label, info != null && !info.facebook && info.fresh());
            // The scrubber takes a reel, so a bar hidden for holding the one swiped away from is its again (#738).
            HandOver stranded = label == null ? null : handOvers.get(label);
            if (stranded != null && stranded.stranded) {
                handOvers.remove(label);
                showBarAgain(stranded);
            }
            if (!Utils.settingsReady() || !(Settings.KEEP_PROGRESS_BAR.get() || Settings.TAP_TO_PLAY.get())) return;
            HookStatus.bound(FAMILY, "reel bar start over");
            if (bar instanceof android.widget.ProgressBar && ((android.widget.ProgressBar) bar).getProgress() != 0) {
                ((android.widget.ProgressBar) bar).setProgress(0);
                HookStatus.counted(FAMILY, NEXT_REEL_STARTED_OVER);
            }
            if (label != null && showsTime()) {
                lastRefresh.remove(label);
                String length = startsTime(label, bar);
                if (length != null) {
                    HookStatus.counted(FAMILY, NEXT_REEL_TIME_SHOWN);
                    Logger.printDebug(() -> "Reel bar: the scrubber takes another reel, its time starts at 0:00 of " + length);
                } else {
                    label.setVisibility(View.INVISIBLE);
                    Logger.printDebug(() -> "Reel bar: the scrubber takes another reel, its time is hidden until the reel plays");
                }
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar start over", failure);
        }
    }

    /**
     * Writes 0:00 and the next reel's length into [label]'s elapsed and total time, its first and
     * last children, the way Facebook's time writer does, and keeps the label up. Only when the bar
     * info Facebook built last is the next reel's: built on this thread at most {@link
     * #BAR_INFO_FRESH_MS} ago, and not taken already. A label hidden for holding the last reel stays
     * hidden, and one Facebook made invisible comes back only while the bar shows and nobody drags
     * it, as in {@link #refreshesTime}. Answers the length when the label shows it, or null when it
     * stays hidden.
     */
    @Nullable
    private static String startsTime(ViewGroup label, @Nullable View bar) {
        BarInfo info = lastBarInfo;
        if (info == null || !info.fresh()) return null;
        HandOver over = handOvers.get(label);
        if (over != null && over.hidden) return null;
        int count = label.getChildCount();
        if (count < 2) return null;
        View elapsed = label.getChildAt(0);
        View total = label.getChildAt(count - 1);
        if (!(elapsed instanceof TextView) || !(total instanceof TextView)) return null;
        lastBarInfo = null;
        String length = time(info.lengthMs);
        ((TextView) elapsed).setText(time(0));
        ((TextView) total).setText(length);
        if (label.getVisibility() == View.INVISIBLE && bar != null && !bar.isPressed() && visible(bar)) {
            label.setVisibility(View.VISIBLE);
        }
        return label.getVisibility() == View.VISIBLE ? length : null;
    }

    /**
     * A time as Facebook's time writer puts it: whole seconds, m:ss, or h:mm:ss from an hour on,
     * with the app's locale's digits.
     */
    public static String time(long ms) {
        long seconds = ms / 1000;
        long hours = seconds / 3600;
        long minutes = seconds / 60 % 60;
        return hours > 0
                ? String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, seconds % 60)
                : String.format(Locale.getDefault(), "%d:%02d", minutes, seconds % 60);
    }

    /**
     * A reel as the debug lines name it: "reel" and the first six characters of its id's SHA-256,
     * so the lines of one hand-over still pair up without the reel's Facebook id in logcat.
     */
    static String reelName(@Nullable String reel) {
        if (reel == null || reel.isEmpty()) return "no reel";
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(reel.getBytes(StandardCharsets.UTF_8));
            return String.format(Locale.ROOT, "reel %02x%02x%02x", digest[0], digest[1], digest[2]);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * The hook first thing in Facebook's Reels scrubber registry as a new reel shows, with whether its
     * hide flag is set and the reel's key. With the flag set, which the Watch tab's controller does,
     * the registry asks every scrubber it holds for the look that hides the bar and returns. With no
     * scrubber for the reel it returns too ({@link #noScrubber}). Both come before {@link #handsOver},
     * so a reel that arrived with the last reel's spot and no hand-over logged (#120) couldn't tell
     * which way it went, or whether the registry ran at all. While the bar is kept this logs each
     * ask and counts the hide. Facebook's code goes on as it would.
     */
    public static void registryAsks(boolean hidesAll, @Nullable Integer reel) {
        try {
            if (hidesAll) currentAsk = null;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "reel registry");
            if (hidesAll) HookStatus.counted(FAMILY, REGISTRY_HID_EVERY_BAR);
            Logger.printDebug(() -> "Reel bar: Facebook's registry shows reel " + reel
                    + (hidesAll ? " and hides every bar, its hide flag is set" : ""));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /**
     * The hook in the registry's hand-over where it has found no scrubber for the reel on screen,
     * neither the reel's own nor the one it falls back on, just before it returns without handing
     * one over. The scrubber on screen then still holds the last reel, its bar and time stopped
     * where that reel was (#120). While the bar is kept, this hides the bar and time of the scrubber
     * this registry last picked, as {@link #leftOnLastReel} does, until a reel takes it, and has a
     * scrubber Facebook drew nothing for drawn again ({@link ReelBarRedraw}).
     */
    public static void noScrubber() {
        try {
            currentAsk = null;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "reel registry");
            ReelBarRedraw.noScrubber();
            Pick pick = lastPicks.get(askingRegistry.get());
            View label = pick == null ? null : pick.label.get();
            if (label == null) {
                Logger.printDebug(() -> "Reel bar: Facebook's registry has no scrubber for the reel on screen, and none was picked before");
                return;
            }
            HandOver over = handOvers.get(label);
            if (over == null) {
                over = new HandOver(pick.bar.get(), pick.shown, null);
                handOvers.put(label, over);
            }
            hide(label, over);
            HookStatus.counted(FAMILY, NO_SCRUBBER_HIDDEN);
            String held = over.held;
            Logger.printDebug(() -> "Reel bar: Facebook's registry has no scrubber for the reel on screen, so the bar of "
                    + reelName(held) + " is hidden until a reel takes it");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /**
     * The hook right after {@link #noScrubber}, with every argument of the hand-over the registry is
     * about to return from. A refresh unloads the scrubber, and its holder leaves the registry with
     * it, so the hand-over for the reel on screen can land in the gap before the scrubber's next load.
     * The load takes the reel's id and length but no player, so the scrubber goes on asking the last
     * reel's: with that player gone its update stops for good, the bar frozen and the time missing,
     * and with it alive the bar reads that player's place (#120). The other order works, so while
     * the bar is kept this holds the hand-over for {@link #MISSED_HAND_OVER_MS}, and a load in that
     * time runs it again ({@link #loads}). Nothing is held longer, as it keeps the Activity's context.
     */
    public static void missesHandOver(@Nullable Object registry, @Nullable Object context, @Nullable Object session,
                                      @Nullable Object reel, @Nullable Object host, @Nullable Object surface,
                                      @Nullable Object origin, @Nullable Integer key, int index) {
        try {
            missedHandOver = null;
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            Runnable again = () -> {
                HandOverAgain forced = handOverAgainForTests;
                if (forced != null) {
                    forced.handOver(registry, context, session, reel, host, surface, origin, key, index);
                } else {
                    handOverAgain(registry, context, session, reel, host, surface, origin, key, index);
                }
            };
            missedHandOver = again;
            Utils.runOnMainThreadDelayed(() -> {
                if (missedHandOver == again) missedHandOver = null;
            }, MISSED_HAND_OVER_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /**
     * The hook in the registry, right ahead of {@link #registryAsks}, with every argument of the call
     * as Facebook got it. Kept as the hand-over to run again until the call hides every bar, finds no
     * scrubber or ends, so {@link #registryNoPlayer} can run it once the reel's player can be made.
     * A call {@link #handOverHeldAgain} made keeps nothing, and leaves one of Facebook's own waiting
     * for its player as it was.
     */
    public static void asksHandOver(@Nullable Object registry, @Nullable Object context, @Nullable Object session,
                                    @Nullable Object reel, @Nullable Object host, @Nullable Object surface,
                                    @Nullable Object origin, @Nullable Integer key, int index) {
        try {
            currentAsk = null;
            askNow = null;
            keptNow = null;
            askingRegistry = new WeakReference<>(registry);
            requestedReel = reel == null ? null : new WeakReference<>(reel);
            askedOrigin = origin == null ? null : new WeakReference<>(origin);
            if (handingHeld) return;
            if (!askingAgain) {
                noPlayerAsk = null;
                noPlayerTries = 0;
            }
            if (!Utils.settingsReady()) return;
            boolean kept = Settings.KEEP_PROGRESS_BAR.get();
            boolean window = WindowNextReel.on();
            if (!kept && !window) return;
            Runnable ask = () -> handOverWith(registry, context, session, reel, host, surface, origin, key, index);
            if (kept) {
                currentAsk = ask;
                keptNow = new KeptAsk(registry, context, session, reel, host, surface, origin, key, index);
            }
            if (window) askNow = new Asked(registry, ask);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /**
     * The hook where the registry's hand-over stops short because the reel's player isn't made yet,
     * right before it returns. Facebook asks again on its own on most phones, about half a second
     * later on the S22. One that never asks leaves the scrubber on the first video, its bar and time
     * stuck there over every video after it (#505). While the bar is kept this runs the hand-over
     * again {@link #NO_PLAYER_MS} later, up to {@link #NO_PLAYER_TRIES} times, unless Facebook asks
     * the registry anything first.
     */
    public static void registryNoPlayer() {
        try {
            Runnable ask = currentAsk;
            currentAsk = null;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "reel registry");
            HookStatus.counted(FAMILY, REGISTRY_NO_PLAYER);
            if (ask == null) return;
            // A registry asked with another origin than the player's never finds it (bare reels viewer link, ROADMAP P3).
            Object origin = askedOrigin == null ? null : askedOrigin.get();
            if (noPlayerTries >= NO_PLAYER_TRIES) {
                noPlayerAsk = null;
                WeakReference<Object> held = heldOrigin;
                Object waiting = held == null ? null : held.get();
                Logger.printDebug(() -> "Reel bar: the reel's player still wasn't made after " + NO_PLAYER_TRIES
                        + " more hand-overs for origin " + origin + ", so the bar is left as Facebook has it"
                        + " (the last player Tap to play held has origin " + waiting + ")");
                return;
            }
            int tries = ++noPlayerTries;
            noPlayerAsk = ask;
            Logger.printDebug(() -> "Reel bar: Facebook's registry stopped short, the reel's player isn't made yet for origin "
                    + origin + ", so its hand-over runs again in " + NO_PLAYER_MS + " ms (" + tries + " of " + NO_PLAYER_TRIES + ")");
            Utils.runOnMainThreadDelayed(() -> handOverForPlayer(ask), NO_PLAYER_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /** Facebook's registry hand-over on these arguments, or a test's stand-in for it. */
    private static void handOverWith(Object registry, Object context, Object session, Object reel, Object host,
                                     Object surface, Object origin, @Nullable Integer key, int index) {
        HandOverAgain forced = handOverAgainForTests;
        if (forced != null) {
            forced.handOver(registry, context, session, reel, host, surface, origin, key, index);
        } else {
            handOverAgain(registry, context, session, reel, host, surface, origin, key, index);
        }
    }

    /** Keeps the registry call running now as the one for [shown], for {@link #playsWithoutBar}. */
    private static void keepsForPlay(@Nullable String shown) {
        KeptAsk ask = keptNow;
        keptNow = null;
        if (ask != null && shown != null && !shown.isEmpty()) keptAsks.put(shown, ask);
    }

    /**
     * From Tap to play's hook, first in every player's start, on any thread: while the bar is kept,
     * the player is looked at again {@link #PLAY_LOOK_MS} later ({@link #playsWithoutBar}). Never throws.
     */
    static void reelPlays(@Nullable Object player) {
        try {
            if (player == null || !barKept()) return;
            WeakReference<Object> held = new WeakReference<>(player);
            Utils.runOnMainThreadDelayed(() -> playsWithoutBar(held), PLAY_LOOK_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, PLAY_HOOK, failure);
        }
    }

    /**
     * From Tap to play's hook, for a player it holds, on any thread: while the bar is kept, the
     * player's origin is kept for the debug line of a hand-over that gave up. With Tap to play on,
     * the bare reels viewer link's reels after the first never play, so no other line names the
     * origin their players have (ROADMAP P3). Any held player counts, since a player whose origin
     * isn't a Reels viewer's one is just what that line looks for. Never throws.
     */
    static void reelHeld(@Nullable Object player) {
        try {
            if (player == null || !barKept()) return;
            Object origin = TapToPlay.origins.of(player);
            heldOrigin = origin == null ? null : new WeakReference<>(origin);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, PLAY_HOOK, failure);
        }
    }

    /**
     * {@link #PLAY_LOOK_MS} after [held] started. A reel can play while Facebook's registry is left on
     * another one: after a drag of a reel's bar and a swipe back and on again, Facebook never asked the
     * registry for the reel swiped back to, and the scrubber kept the reel swiped away from, its time
     * and length over the reel playing and standing still once that reel paused (#575). Hidden by
     * {@link #strandedOn}, the bar was gone instead (#738). So a Reels player still playing on screen,
     * whose reel the registry was asked for before while its last pick is another reel, has the
     * registry hand the scrubber that reel again, on the arguments Facebook asked with. A hand-over
     * Facebook is still waiting on for the reel's player or a scrubber's load goes first.
     */
    private static void playsWithoutBar(WeakReference<Object> held) {
        try {
            Object player = held.get();
            if (player == null || !barKept()) return;
            BackgroundPlay.PlayerReader reader = BackgroundPlay.reader;
            if (!reader.playing(player) || !BackgroundPlay.inReels(player) || PictureInPicture.offScreen(player)) return;
            String id = reader.videoId(player);
            KeptAsk ask = id == null ? null : keptAsks.get(id);
            if (ask == null) {
                // Whether Facebook gave this reel a scrubber at all (bare reels viewer link, ROADMAP P3).
                if (id != null) {
                    Logger.printDebug(() -> "Reel bar: " + reelName(id) + " plays from origin " + TapToPlay.origins.of(player)
                            + " and Facebook's registry handed it no scrubber lately");
                }
                return;
            }
            Pick pick = lastPicks.get(ask.registry.get());
            View label = pick == null ? null : pick.label.get();
            if (label == null || id.equals(pick.shown) || !label.isAttachedToWindow()) return;
            if (noPlayerAsk != null || missedHandOver != null) return;
            Runnable call = ask.call();
            if (call == null) {
                keptAsks.remove(id);
                Logger.printDebug(() -> "Reel bar: " + reelName(id) + " plays on another reel's bar, and what Facebook asked "
                        + "its registry with for it is gone, so its hand-over can't run again");
                return;
            }
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, PLAY_HOOK);
            HookStatus.counted(FAMILY, PLAYING_HANDED);
            Logger.printDebug(() -> "Reel bar: " + reelName(id) + " plays and Facebook's registry last picked the scrubber for "
                    + reelName(pick.shown) + ", so its hand-over for " + reelName(id) + " runs again");
            call.run();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, PLAY_HOOK, failure);
        }
    }

    /** Keeps the call running now for {@link #handsTo}, as the one for [shown], for {@link #ASKED_KEPT_MS}. */
    private static void keepsAsk(@Nullable String shown) {
        Asked ask = askNow;
        askNow = null;
        if (ask == null || shown == null || shown.isEmpty()) return;
        asked.put(shown, ask);
        Utils.runOnMainThreadDelayed(() -> asked.remove(shown, ask), ASKED_KEPT_MS);
    }

    /**
     * Has Facebook's registry hand the bar to the reel with [id] again, true once it was asked, when it
     * asked for that lately and picked the bar for another reel since. Main thread only.
     */
    static boolean handsTo(String id) {
        Asked ask = asked.get(id);
        if (ask == null) return false;
        Pick pick = lastPicks.get(ask.registry.get());
        if (pick == null || id.equals(pick.shown)) return false;
        Logger.printDebug(() -> "Reel bar: the reel on screen is " + reelName(id) + " and the bar went to " + reelName(pick.shown)
                + ", so its hand-over runs again");
        ask.run.run();
        return true;
    }

    /** Runs [ask], the hand-over {@link #registryNoPlayer} kept, unless Facebook asked the registry anything since. */
    private static void handOverForPlayer(Runnable ask) {
        try {
            if (noPlayerAsk != ask) return;
            noPlayerAsk = null;
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.counted(FAMILY, NO_PLAYER_AGAIN);
            askingAgain = true;
            try {
                ask.run();
            } finally {
                askingAgain = false;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over again", failure);
        }
    }

    /** Filled by the patch with the attachment fallback Facebook uses to find the player of an upload. */
    @Nullable
    public static String uploadVideoId(Object model) {
        return null;
    }

    /** The hook where the registry's hand-over stops short for a reel with no id, right before it returns. */
    public static void registryNoId() {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "reel registry");
            HookStatus.counted(FAMILY, REGISTRY_NO_ID);
            View label = handingOver == null ? null : handingOver.get();
            HandOver over = label == null ? null : handOvers.get(label);
            Object model = requestedReel == null ? null : requestedReel.get();
            if (over != null && model != null && currentAsk != null) {
                String held = over.held;
                if (held == null && retryingLoad != null && retryingLoad.label.get() == label) held = retryingLoad.shown;
                if (held != null && !held.isEmpty()) {
                    HandOverAgain forced = handOverAgainForTests;
                    String media = forced == null ? uploadVideoId(model) : forced.uploadVideoId(model);
                    if (held.equals(media)) {
                        handOvers.remove(label);
                        handingOver = null;
                        showBarAgain(over);
                        Logger.printDebug(() -> "Reel bar: the upload's attachment matches the loaded video");
                        return;
                    }
                    Logger.printDebug(() -> "Reel bar: the attachment " + reelName(media) + " is not the loaded video");
                }
            }
            Logger.printDebug(() -> "Reel bar: Facebook's registry stopped short, the reel on screen has no id");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel registry", failure);
        }
    }

    /**
     * Filled in by the patch: Facebook's registry hand-over on these arguments, which {@link
     * #missesHandOver} kept. Does nothing until filled.
     */
    public static void handOverAgain(Object registry, Object context, Object session, Object reel, Object host, Object surface,
                                     Object origin, @Nullable Integer key, int index) {
    }

    /**
     * Filled in by the patch: Facebook's registry hand-over of the reel [scrubber] holds, on the
     * scrubber's own session, reel, surface and origin, with the scrubber as the registry's pick.
     * Does nothing until filled.
     */
    public static void handOverHeld(Object scrubber) {
    }

    /** Filled in by the patch: [scrubber]'s bar info. Answers null until filled. */
    @Nullable
    public static Object heldBarInfo(Object scrubber) {
        return null;
    }

    /** Filled in by the patch: stores [info] as [scrubber]'s bar info. Does nothing until filled. */
    public static void setBarInfo(Object scrubber, @Nullable Object info) {
    }

    @Nullable
    private static Object barInfoSwapped(Object scrubber, @Nullable Object info) {
        HandOverAgain forced = handOverAgainForTests;
        if (forced != null) return forced.swapBarInfo(scrubber, info);
        Object held = heldBarInfo(scrubber);
        setBarInfo(scrubber, info);
        return held;
    }

    /**
     * Runs a hand-over {@link #missesHandOver} kept, on [scrubber], which has just loaded. The
     * registry skips a reel the scrubber's bar info already holds, and the load stored that, so the
     * info is taken away for the call, which handles having none and builds it again. If the
     * hand-over stopped short or went to another scrubber, the info goes back.
     */
    private static void runHandOverAgain(Object scrubber, Runnable again, Pick load) {
        try {
            if (queuedLoads.get(scrubber) != load) return;
            queuedLoads.remove(scrubber);
            if (load.label.get() == null) return;
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "reel hand-over again");
            HookStatus.counted(FAMILY, HAND_OVER_AGAIN);
            Logger.printDebug(() -> "Reel bar: the hand-over the registry had no scrubber for runs again on scrubber "
                    + Integer.toHexString(System.identityHashCode(scrubber)));
            Object info = barInfoSwapped(scrubber, null);
            try {
                if (info != null) retryingLoad = load;
                again.run();
            } finally {
                retryingLoad = null;
                Object built = barInfoSwapped(scrubber, info);
                if (built != null) barInfoSwapped(scrubber, built);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over again", failure);
        }
    }

    /**
     * Has Facebook's registry hand [scrubber] the reel it holds again. The full-screen viewer binds a
     * feed video's scrubber to the player's event bus with no hand-over, and when Facebook then moves
     * the player to another view it reloads the scrubber on that same bus, which has no player left:
     * the bar never draws, its time stays at 0:00, and a drag moves the thumb and seeks nothing
     * (#632). Only the registry's hand-over takes the bus the reel's player has now, which is why
     * swiping to another video and back fixed the bar. As in {@link #runHandOverAgain}, the bar info is
     * taken away for the call and comes back unless the hand-over built another.
     */
    private static void handOverHeldAgain(Object scrubber, @Nullable String reel) {
        try {
            HookStatus.counted(FAMILY, HELD_HAND_OVER);
            Logger.printDebug(() -> "Reel bar: scrubber " + Integer.toHexString(System.identityHashCode(scrubber)) + " reloaded "
                    + reelName(reel) + " and nothing drew it since, so Facebook's registry hands it that reel again");
            handingHeld = true;
            Object info = barInfoSwapped(scrubber, null);
            try {
                HandOverAgain forced = handOverAgainForTests;
                if (forced != null) {
                    forced.handOverHeld(scrubber);
                } else {
                    handOverHeld(scrubber);
                }
            } finally {
                handingHeld = false;
                Object built = barInfoSwapped(scrubber, info);
                if (built != null) barInfoSwapped(scrubber, built);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over again", failure);
        }
    }

    /**
     * The hook in Facebook's Reels scrubber registry as a new reel shows, once it has picked the
     * scrubber, with that scrubber's time label and bar, the id of the reel the scrubber holds (its
     * bar info's) and the id of the reel on screen. Facebook goes on to hand the scrubber the reel,
     * through the light mount that {@link #mounts} reports, but returns before that when the reel's
     * player isn't ready or the reel has no id, and the scrubber stays on the last reel: its bar and
     * time stopped where that reel was, and a touch showed 0:00 over the last reel's length (#90,
     * #120). While the bar is kept, this notes a hand-over to another reel for
     * {@link #leftOnLastReel}. The reel the scrubber holds coming back on screen ends any such hold
     * and shows the bar again.
     *
     * <p>While the bar is kept, a pick that goes no further says so in the debug log, naming the
     * scrubber and whether it's on screen: one with no time label, or one already holding the reel
     * shown, which Facebook hands nothing (#505).
     */
    public static void handsOver(@Nullable ViewGroup label, @Nullable View bar, @Nullable String held, @Nullable String shown) {
        try {
            handingOver = null;
            missedHandOver = null;
            if (label == null) {
                if (barKept()) {
                    Logger.printDebug(() -> "Reel bar: Facebook's registry picked a scrubber with no time label for "
                            + reelName(shown) + " (it holds " + reelName(held) + "), so the bar can't follow");
                }
                return;
            }
            // Facebook's registry saw the reel on screen and picked this scrubber for it (#738).
            ReelBarFollow.taken(label);
            lastPicks.put(askingRegistry.get(), new Pick(label, bar, shown));
            keepsAsk(shown);
            keepsForPlay(shown);
            if (shown != null && !shown.isEmpty() && shown.equals(held)) {
                HandOver over = handOvers.remove(label);
                if (over != null && showBarAgain(over)) {
                    Logger.printDebug(() -> "Reel bar: " + reelName(shown) + " is back on screen, the bar shows again");
                } else if (barKept()) {
                    Logger.printDebug(() -> "Reel bar: " + scrubberSeen(label) + " already holds " + reelName(shown)
                            + ", so Facebook hands nothing over");
                }
                return;
            }
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) {
                HandOver over = handOvers.remove(label);
                if (over != null) showBarAgain(over);
                return;
            }
            HookStatus.bound(FAMILY, "reel hand-over");
            HandOver before = handOvers.get(label);
            HandOver over = new HandOver(bar, held, shown);
            if (before != null && before.hidden) {
                // Still hidden from an earlier hand-over: what to put back stays the same.
                over.hidden = true;
                over.barWas = before.barWas;
                over.facebookHid = before.facebookHid;
            }
            handOvers.put(label, over);
            handingOver = new WeakReference<>(label);
            Logger.printDebug(() -> "Reel bar: handing the bar from " + reelName(held) + " to " + reelName(shown)
                    + " on " + scrubberSeen(label));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over", failure);
        }
    }

    /**
     * A load or light mount of a scrubber whose views hold no time label. Either one makes the
     * scrubber the registry's pick, and a pick with no label hands the next reel to a bar no one sees
     * while the one on screen stays on the last reel, so while the bar is kept this says which (#505).
     */
    private static void noLabel(@Nullable Object scrubber, String what) {
        if (scrubber == null || !barKept()) return;
        Logger.printDebug(() -> "Reel bar: scrubber " + Integer.toHexString(System.identityHashCode(scrubber)) + " "
                + what + " with no time label, so no bar can show it");
    }

    /** Unmounting the first Search reel's scrubber can leave no player to rebuild it on return. */
    public static boolean suppressForWindow(boolean hidden, @Nullable Object session) {
        if (!hidden) return false;
        try {
            if (barKept() && PictureInPicture.keepsScrubber(session)) {
                HookStatus.counted(FAMILY, "Reel bar kept behind the floating window");
                return false;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "floating window bar", failure);
        }
        return true;
    }

    /** Whether Keep the progress bar is on, once settings can be read. */
    private static boolean barKept() {
        return Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get();
    }

    /** The scrubber that last loaded or mounted with {@code label}, and whether it's on screen, for a debug line. */
    private static String scrubberSeen(ViewGroup label) {
        WeakReference<Object> held = scrubbers.get(label);
        Object scrubber = held == null ? null : held.get();
        String name = scrubber == null ? "an unseen scrubber" : "scrubber " + Integer.toHexString(System.identityHashCode(scrubber));
        return name + (label.isShown() ? " (on screen)" : " (off screen)");
    }

    /**
     * The hook, first thing in the scrubber base's light mount, with the scrubber's time label and
     * the scrubber. Facebook runs the mount as it hands the scrubber a reel, so the scrubber holds the
     * reel it's given from here on: a hand-over noted by {@link #handsOver} is done, and a bar hidden
     * for holding the last reel shows again, unless Facebook hid it meanwhile.
     *
     * <p>While the bar is kept, the scrubber is also watched until its progress update draws the
     * reel. The mount starts that update, but the update stops for good when it can't draw yet: the
     * pager still scrolling, no player ready, or no position or length yet, the last leaving the
     * update marked as running with nothing scheduled. Only the scroll settling and a change in the
     * player's state start it again, and after a fast double swipe both can come too early. The reel
     * swiped past starts playing and loses the scrubber before it pauses, so the scrubber still has
     * its PLAYING when the reel on screen plays, and a play event that changes nothing, or one sent
     * before the scrubber listens to that reel, starts nothing. The reel played with its bar at the
     * start and no time (#120). So every {@link #UPDATE_CHECK_MS} until a first draw, {@link
     * #updateAgain} runs the update once more, which goes on by itself once it draws.
     *
     * <p>Whatever the switches, the label also hands {@link CaptionRoom} the reel's page, so the
     * footer's caption draws its last line whole (#96).
     */
    public static void mounts(@Nullable ViewGroup label, @Nullable Object scrubber) {
        try {
            takesReel(label, scrubber);
            if (label == null) {
                noLabel(scrubber, "took a reel");
                return;
            }
            if (scrubber != null) scrubbers.put(label, new WeakReference<>(scrubber));
            CaptionRoom.mounted(label);
            ReelBarFollow.mounted(label);
            TranslucentBars.controlsMounted();
            SeekPreviewRoom.updated(label);
            HandOver over = handOvers.remove(label);
            watch(label, scrubber, over == null ? null : over.shown);
            if (over == null) return;
            over.mounted = true;
            boolean back = showBarAgain(over);
            Logger.printDebug(() -> "Reel bar: Facebook handed the bar to " + reelName(over.shown) + (back ? ", which shows again" : ""));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over", failure);
        }
    }

    /**
     * The hook in the scrubber base's load, once it has built the bar info of the reel it takes, with
     * the scrubber's time label, the scrubber and that reel's id. A scrubber can take a reel this way
     * with no hand-over and no light mount, as after a feed refresh (#120), so a hold on its bar ends
     * here as it does at a mount, and the scrubber is watched until its update draws the reel. A
     * hand-over that came just too early for this scrubber runs again once the load is through.
     * A load of the reel the scrubber's last load took, with nothing drawn since, is a reload, which
     * {@link #check} looks at again if it draws nothing either (#632).
     */
    public static void loads(@Nullable ViewGroup label, @Nullable Object scrubber, @Nullable String reel) {
        try {
            ReelBarRedraw.loaded();
            takesReel(label, scrubber);
            if (label == null) {
                noLabel(scrubber, "loaded " + reelName(reel));
                return;
            }
            if (scrubber != null) scrubbers.put(label, new WeakReference<>(scrubber));
            ReelBarFollow.loaded(label);
            TranslucentBars.controlsMounted();
            HandOver over = handOvers.remove(label);
            Watch before = watches.get(label);
            Watch watch = watch(label, scrubber, reel);
            if (watch != null) {
                watch.loaded = true;
                watch.reloaded = before != null && before.loaded && reel != null && reel.equals(before.reel)
                        && before.scrubber.get() == scrubber;
            }
            boolean back = over != null && showBarAgain(over);
            Logger.printDebug(() -> "Reel bar: scrubber " + Integer.toHexString(System.identityHashCode(scrubber))
                    + " loaded " + reelName(reel) + (back ? ", so its bar shows again" : ""));
            Runnable again = missedHandOver;
            missedHandOver = null;
            if (again != null && scrubber != null) {
                Pick load = new Pick(label, null, reel);
                queuedLoads.put(scrubber, load);
                Utils.runOnMainThread(() -> runHandOverAgain(scrubber, again, load));
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrubber load", failure);
        }
    }

    /**
     * Asked as a press of the bar is about to clear the reel's name, caption and buttons for
     * Facebook's seek look, and to drop its footer out of the lifted layout. Both hooks ask on every
     * event of the press, so only the first of a run of them logs. A kept press tells {@link
     * SeekPreviewRoom}, which raises Facebook's preview frame off the footer.
     */
    public static boolean keepsOverlayWhileSeeking() {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_REEL_OVERLAY.get()) return false;
            HookStatus.bound(FAMILY, "bar press");
            HookStatus.counted(FAMILY, OVERLAY_KEPT);
            long now = SystemClock.uptimeMillis();
            if (now - overlayKeptAt > OVERLAY_LOG_GAP_MS) Logger.printDebug(() -> "Reel bar: a press leaves the name and buttons up");
            overlayKeptAt = now;
            SeekPreviewRoom.pressed();
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "bar press", failure);
            return false;
        }
    }

    /**
     * The hook in the scrubber base's unload, where it clears the registry's default holder, with
     * what the registry holds and the unloading scrubber's own holder. Facebook clears it whichever
     * scrubber it belongs to, so an older scrubber unloading late takes the holder of the one that
     * loaded after it, and the registry has no scrubber for the reel on screen until another load
     * (#120). While the bar is kept, true keeps a holder that isn't the unloading scrubber's.
     */
    public static boolean keepsDefaultHolder(@Nullable Object current, @Nullable Object own) {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return false;
            HookStatus.bound(FAMILY, "scrubber unload");
            boolean keep = current != null && current != own;
            if (keep) HookStatus.counted(FAMILY, DEFAULT_HOLDER_KEPT);
            Logger.printDebug(() -> "Reel bar: holder " + Integer.toHexString(System.identityHashCode(own))
                    + " unloaded" + (keep ? ", another scrubber's stays in the registry" : ""));
            return keep;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "scrubber unload", failure);
            return false;
        }
    }

    /**
     * Starts watching [label]'s scrubber after a light mount or a load while the bar is kept, in place
     * of any earlier watch, and answers the new watch, or null when there's none.
     */
    @Nullable
    private static Watch watch(View label, @Nullable Object scrubber, @Nullable String reel) {
        if (scrubber == null || !Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) {
            watches.remove(label);
            return null;
        }
        Watch watch = new Watch(scrubber, reel);
        watches.put(label, watch);
        WeakReference<View> held = new WeakReference<>(label);
        Utils.runOnMainThreadDelayed(() -> check(held, watch), UPDATE_CHECK_MS);
        return watch;
    }

    /**
     * One check of a watch {@link #watch} started: unless its scrubber's update drew the reel, another
     * mount took the label or the switch went off, runs the update again and checks again later.
     * While the bar is hidden for holding the last reel there's nothing of the reel's own to draw, so
     * only the next check comes. A reload on screen that still drew nothing at the {@link
     * #HELD_HAND_OVER_RUN}th run has the registry hand the scrubber its reel again first (#632).
     */
    private static void check(WeakReference<View> held, Watch watch) {
        try {
            View label = held.get();
            if (label == null || watches.get(label) != watch) return;
            Object scrubber = watch.scrubber.get();
            if (scrubber == null || ++watch.checks > UPDATE_CHECKS || !Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) {
                watches.remove(label);
                return;
            }
            HandOver over = handOvers.get(label);
            if ((over == null || !over.hidden) && !watch.busy()) {
                HookStatus.invoked(FAMILY);
                HookStatus.bound(FAMILY, "reel bar update again");
                watch.runs++;
                if (watch.runs == HELD_HAND_OVER_RUN && watch.reloaded && watch.drewStartAt == 0
                        && over == null && label.isShown()) {
                    handOverHeldAgain(scrubber, watch.reel);
                    // A hand-over that went through ran the light mount, which started a watch of its own.
                    if (watches.get(label) != watch) return;
                }
                HookStatus.counted(FAMILY, UPDATE_AGAIN);
                if (watch.runs == 1) {
                    Logger.printDebug(() -> watch.drewStartAt != 0
                            ? "Reel bar: " + watched(watch) + " drew only its start, so its update runs again"
                            : watch.released
                            ? "Reel bar: nothing drew since the bar was let go, so its update runs again"
                            : "Reel bar: nothing drew " + reelName(watch.reel) + " since Facebook handed over the bar, so its update runs again");
                }
                // A list that never reported its scroll ended leaves the scrubber marked as hidden for
                // it, and the update returns at once until that list scrolls again (#426).
                if (watch.runs >= SCROLL_END_RUN) {
                    EndScroll ending = endScrollForTests;
                    if (ending != null ? ending.run(scrubber) : endScroll(scrubber)) {
                        HookStatus.counted(FAMILY, SCROLL_ENDED);
                        Logger.printDebug(() -> "Reel bar: " + watched(watch) + " was still marked as scrolling, so the scroll is ended for it");
                    }
                }
                UpdateAgain forced = updateAgainForTests;
                if (forced != null) {
                    forced.run(scrubber);
                } else {
                    updateAgain(scrubber);
                }
                // A run that drew ended the watch in refreshesTime.
                if (watches.get(label) != watch) return;
            }
            Utils.runOnMainThreadDelayed(() -> check(held, watch), UPDATE_CHECK_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar update again", failure);
        }
    }

    /** The reel a watch is for, as the debug lines name it; a watch from a release knows no reel. */
    private static String watched(Watch watch) {
        return watch.released && watch.reel == null ? "the reel" : reelName(watch.reel);
    }

    /**
     * Filled in by the patch: runs [scrubber]'s own progress update once, as Facebook's frame
     * callback does. The update moves the bar and schedules the next one when it finds the reel's
     * position and length, and stops again otherwise. Does nothing until filled.
     */
    public static void updateAgain(Object scrubber) {
    }

    /**
     * Filled in by the patch: when [scrubber] is still marked as hidden for a scroll, does what
     * Facebook does as the scroll ends (shows the bar, applies any look held back meanwhile and
     * schedules the update) and answers true. Facebook marks every scrubber that loads while any list
     * counts as scrolling, and a list that never reports its scroll stopped keeps that up to a minute.
     * Answers false until filled.
     */
    public static boolean endScroll(Object scrubber) {
        return false;
    }

    /**
     * The hook, first in the bar's release, with the scrubber and its bar. A press stops the scrubber's
     * update, and on a bar that takes a touch anywhere only a seek starts it again. A tap in the look
     * this switch keeps doesn't seek, so the bar and its time stood still until the reel looped (#120).
     * While the bar is kept this runs the update again just after the release: one more ordinary run
     * after a real seek, and on a paused reel the update stops itself. Whatever the switch, it notes
     * whether the bar was let go at its end, for the seek request the release goes on to make and the
     * scrubber's own bar seek after it (#482).
     */
    public static void barReleased(Object scrubber, View bar) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "reel bar release");
            releasedAtEnd = bar instanceof SeekBar && ((SeekBar) bar).getMax() > 0
                    && ((SeekBar) bar).getProgress() >= ((SeekBar) bar).getMax();
            boolean end = releasedAtEnd;
            endReleaseAt = end ? SystemClock.uptimeMillis() : NO_END_RELEASE;
            Logger.printDebug(() -> "Reel bar: let go" + (end ? " at its end" : "") + " on " + bar.getClass().getName());
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            releasedBar = new ReleasedBar(scrubber, bar);
            Utils.runOnMainThreadDelayed(() -> updateAfterRelease(scrubber, bar), BAR_RELEASE_MS);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar release", failure);
        }
    }

    /**
     * The run {@link #barReleased} leaves for later, unless a new press took over and its own release
     * is still to come. A run that draws nothing stops the update for good, as after a mount, so the
     * bar and time sat at 0:00 while the video played on (#575). For a scrubber seen loading or
     * mounting with its time label, the label is watched from here until the update draws, as
     * {@link #mounts} watches it.
     */
    private static void updateAfterRelease(Object scrubber, View bar) {
        try {
            if (bar.isPressed()) return;
            HookStatus.counted(FAMILY, BAR_RELEASE);
            View label = labelOf(scrubber);
            Watch running = label == null ? null : watches.get(label);
            if (label != null && (running == null || running.scrubber.get() != scrubber)) {
                Watch watch = watch(label, scrubber, null);
                if (watch != null) watch.released = true;
            }
            UpdateAgain forced = updateAgainForTests;
            if (forced != null) {
                forced.run(scrubber);
            } else {
                updateAgain(scrubber);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar release", failure);
        }
    }

    // Search can report playback not ready on every update after a seek until the video
    // loops. Its own playback position still advances. Follow the last released bar, and the
    // bar of each reel just taken: one only swiped to can sit at 0:00 the same way (#575).
    private static final class ReleasedBar {
        final WeakReference<Object> scrubber;
        /** Null on a reel just taken, until its first draw. */
        @Nullable WeakReference<View> bar;
        final long after = SystemClock.uptimeMillis() + BAR_RELEASE_MS;
        int previous = -1;
        long movedAt;
        boolean counted;

        ReleasedBar(Object scrubber, @Nullable View bar) {
            this.scrubber = new WeakReference<>(scrubber);
            this.bar = bar == null ? null : new WeakReference<>(bar);
        }

        boolean isOf(View other) {
            return bar != null && bar.get() == other;
        }
    }

    /** Counted each time a reel only swiped to has its bar follow playback the player calls not ready. */
    static final String TAKEN_FOLLOWED = "Reel bar followed playback on a new reel";

    @Nullable private static ReleasedBar releasedBar;
    /** The reels just taken, by scrubber, until their bar is pressed. Main thread only. */
    private static final Map<Object, ReleasedBar> takenBars = new WeakHashMap<>();
    /** The one {@link #checkReleasedBar} last answered yes for, whose position comes next. */
    @Nullable private static ReleasedBar checkedBar;

    static void barPressed(View bar) {
        if (releasedBar != null && releasedBar.isOf(bar)) releasedBar = null;
        takenBars.values().removeIf(taken -> taken.isOf(bar));
    }

    private static void takesReel(@Nullable ViewGroup label, @Nullable Object scrubber) {
        queuedLoads.remove(scrubber);
        if (label != null && !queuedLoads.isEmpty()) {
            queuedLoads.values().removeIf(load -> load.label.get() == label);
        }
        if (releasedBar != null && releasedBar.scrubber.get() == scrubber) releasedBar = null;
        if (scrubber != null) takenBars.put(scrubber, new ReleasedBar(scrubber, null));
    }

    /** Called on the main thread after the scroll and visibility guards, before the player test. */
    public static boolean checkReleasedBar(Object scrubber) {
        try {
            ReleasedBar last = releasedBar;
            if (last == null || last.scrubber.get() != scrubber) last = takenBars.get(scrubber);
            checkedBar = last;
            if (last == null) return false;
            View bar = last.bar == null ? null : last.bar.get();
            if (last.bar != null && (bar == null || bar.isPressed())) return false;
            return SystemClock.uptimeMillis() >= last.after
                    && Utils.settingsReady() && !HushfacebookPause.isPaused() && Settings.KEEP_PROGRESS_BAR.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "released bar", failure);
            return false;
        }
    }

    /** Only an advancing position proves playback. Allow repeated samples of the same frame
     * between ticks, but give a paused player its normal stop condition back. */
    public static boolean movingAfterRelease(int positionMs) {
        try {
            ReleasedBar last = checkedBar;
            if (last == null) return false;
            int previous = last.previous;
            last.previous = positionMs;
            if (previous < 0 || positionMs < previous) {
                last.movedAt = 0;
                return false;
            }
            long now = SystemClock.uptimeMillis();
            if (positionMs == previous) return last.movedAt != 0 && now - last.movedAt < UPDATE_CHECK_MS;
            last.movedAt = now;
            if (!last.counted) {
                last.counted = true;
                HookStatus.counted(FAMILY, last == releasedBar ? "Reel bar followed playback after a seek" : TAKEN_FOLLOWED);
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "playback position after release", failure);
            return false;
        }
    }

    /** The time label [scrubber] last loaded or mounted with, or null for a scrubber not seen with one. */
    @Nullable
    private static View labelOf(Object scrubber) {
        for (Map.Entry<View, WeakReference<Object>> entry : scrubbers.entrySet()) {
            if (entry.getValue().get() == scrubber) return entry.getKey();
        }
        return null;
    }

    /**
     * The hook in the bar's release, right after it builds the seek request for the spot the bar was
     * let go at. Notes [request] with whether that spot was the bar's end, for {@link #liveSeekRefused}.
     */
    public static void scrubberSeek(Object request, int targetMs) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "reel bar seek request");
            BarSeek seek = new BarSeek(targetMs);
            synchronized (pendingTaps) {
                // Reserve at release. A delayed handler must never rearm a tap after a drag.
                pendingTaps.values().removeIf(old -> seek.releasedAt - old.releasedAt > 1000);
                // The last callback carries a target but no request identity. If a drag and
                // a tap overlap at that target in either order, leave both to the player.
                BarSeek previous = pendingTaps.get((long) targetMs);
                if (request == null) pendingTaps.remove((long) targetMs);
                else if (seek.tapMs < 0 || previous == null || previous.tapMs >= 0)
                    pendingTaps.put((long) targetMs, seek);
            }
            if (request != null) seeks.put(request, seek);
            boolean end = releasedAtEnd;
            Logger.printDebug(() -> "Reel bar: seek request noted" + (end ? " at the bar's end" : ""));
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar seek request", failure);
        } finally {
            releasedAtEnd = false;
        }
    }

    /**
     * The hook in Facebook's seek handler, in front of its test of whether the video is live, which
     * skips the seek for a live one. [refused] is that test's answer, non-zero for live. Facebook's
     * full player marks a live video as rewound while its bar is dragged back, so the seek goes
     * through there. The scrubber that search results open a live video with never does, so dragging
     * its bar did nothing (#482). For a seek request the scrubber's release made, this does what the
     * full player does: marks the video rewound and lets the seek through, or, let go at the bar's
     * end, marks it live again and leaves the seek skipped, which takes it back to live.
     *
     * <p>Search results also open some live videos with settings that say they aren't live, so the
     * handler lets the seek through, but the player never left the live edge and the seek did
     * nothing. For a seek request the scrubber's release made on a video whose engine reports a live
     * offset, this marks the video rewound (live again at the bar's end) and has the seek add that
     * offset, as the player does for a live video, so it lands where the bar was let go. Any other
     * request, a throw, Pause, or settings that aren't ready yet keep Facebook's answer.
     */
    public static boolean liveSeekRefused(int refused, Object request, Object player) {
        try {
            BarSeek seek = seeks.remove(request);
            if (seek != null || refused != 0) {
                Logger.printDebug(() -> "Seek handler: " + (refused != 0 ? "live video" : "not live") + ", "
                        + (seek == null ? "not from the reel bar" : "from the reel bar"));
            }
            if (refused == 0) {
                if (seek != null && player != null && Utils.settingsReady() && !HushfacebookPause.isPaused()) {
                    liveStreamSeek(player, seek);
                }
                return false;
            }
            HookStatus.invoked(FAMILY);
            if (seek == null || player == null || !Utils.settingsReady() || HushfacebookPause.isPaused()) return true;
            boolean atEnd = seek.atEnd;
            HookStatus.bound(FAMILY, "live seek");
            LiveRewind forced = liveRewoundForTests;
            if (forced != null) {
                forced.run(player, !atEnd);
            } else {
                liveRewound(player, !atEnd);
            }
            if (!atEnd) handedOn.set(player);
            HookStatus.counted(FAMILY, atEnd ? LIVE_EDGE : LIVE_SEEK);
            return atEnd;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "live seek", failure);
            return refused != 0;
        }
    }

    /**
     * Filled in by the patch: Facebook's live latency setter on [player], which marks a live video
     * as rewound behind its live edge, or back at it, as Facebook's full player does while its bar
     * is dragged. Only a rewound live video takes a seek. Does nothing until filled.
     */
    public static void liveRewound(Object player, boolean rewound) {
    }

    /**
     * The reel bar's seek on a video the seek handler calls not live: when the player's engine
     * reports a live offset, marks it rewound, or live again at the bar's end, and sets the player's
     * flag that has the seek add that offset. A throw leaves the seek as Facebook made it.
     */
    private static void liveStreamSeek(Object player, BarSeek seek) {
        try {
            LiveStream forced = liveStreamForTests;
            long offset = forced != null ? forced.offset(player) : liveOffset(player);
            Logger.printDebug(() -> "Seek handler: live offset " + offset);
            if (offset == 0) {
                if (seek.tapMs >= 0) {
                    synchronized (pendingTaps) {
                        if (pendingTaps.get((long) seek.tapMs) != seek) return;
                        seek.ready = true;
                    }
                    HookStatus.counted(FAMILY, "Seek bar tap sent to player");
                }
                return;
            }
            boolean atEnd = seek.atEnd;
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "live stream seek");
            LiveRewind rewind = liveRewoundForTests;
            if (rewind != null) {
                rewind.run(player, !atEnd);
            } else {
                liveRewound(player, !atEnd);
            }
            AtomicBoolean shift = forced != null ? forced.shift(player) : (AtomicBoolean) liveSeekShift(player);
            if (shift != null) shift.set(true);
            HookStatus.counted(FAMILY, atEnd ? LIVE_EDGE : LIVE_STREAM_SEEK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "live stream seek", failure);
        }
    }

    /**
     * The video player can land a non-exact seek on the preceding keyframe even when the bar
     * sent the correct position. Request an exact frame only for the matching non-live tap.
     * A real drag, another trigger, or a target Facebook adjusted near the end keeps its policy.
     */
    public static boolean exactSeek(@Nullable String trigger, long targetMs, boolean exact) {
        try {
            if (!"seek_controller".equals(trigger)) return exact;
            synchronized (pendingTaps) {
                BarSeek tap = pendingTaps.get(targetMs);
                if (tap == null || !tap.ready) return exact;
                pendingTaps.remove(targetMs);
                if (SystemClock.uptimeMillis() - tap.releasedAt > 1000) return exact;
            }
            if (!Utils.settingsReady() || HushfacebookPause.isPaused() || !Settings.TAP_TO_SEEK.get()) return exact;
            HookStatus.counted(FAMILY, "Seek bar tap requested an exact frame");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "exact bar seek", failure);
            return exact;
        }
    }

    /**
     * Filled in by the patch: the live offset of [player]'s playback engine, which is non-zero only
     * while it plays a live stream. Zero until filled.
     */
    public static long liveOffset(Object player) {
        return 0;
    }

    /**
     * Filled in by the patch: [player]'s flag that has its seeks add the engine's live offset, as it
     * does for a live video. Null until filled.
     */
    public static Object liveSeekShift(Object player) {
        return null;
    }

    /**
     * The hook in the player's own seek, on a live video, right before it asks whether the video was
     * rewound, a no to which skips the seek. The scrubber search results open a live video with sends
     * its bar's seek ([trigger] {@link #BAR_SEEK_TRIGGER}) straight there, past the seek handler
     * {@link #liveSeekRefused} sits in, so dragging its bar did nothing (#482). For that seek this
     * marks the video rewound, as Facebook's full player does while its bar is dragged back, and the
     * seek goes through. The first bar seek within {@link #BAR_SEEK_AFTER_RELEASE_MS} of the bar
     * being let go at its end marks the video live again instead, so the player skips it and the video
     * stays live, as the seek handler does for that release. A seek the handler already let through,
     * any other seek, Pause, or settings that aren't ready keep Facebook's answer.
     */
    public static void liveBarSeek(Object trigger, Object player) {
        try {
            Object letThrough = handedOn.get();
            handedOn.remove();
            if (!(trigger instanceof Enum) || !BAR_SEEK_TRIGGER.equals(((Enum<?>) trigger).name())) return;
            long endAt = endReleaseAt;
            endReleaseAt = NO_END_RELEASE;
            boolean atEnd = endAt != NO_END_RELEASE && SystemClock.uptimeMillis() - endAt <= BAR_SEEK_AFTER_RELEASE_MS;
            HookStatus.invoked(FAMILY);
            boolean handled = player != null && letThrough == player;
            Logger.printDebug(() -> "Player: the bar's seek on a live video"
                    + (handled ? ", let through by the seek handler" : atEnd ? ", let go at the bar's end" : ""));
            if (handled || player == null || !Utils.settingsReady() || HushfacebookPause.isPaused()) return;
            HookStatus.bound(FAMILY, "live scrubber seek");
            LiveRewind forced = liveRewoundForTests;
            if (forced != null) {
                forced.run(player, !atEnd);
            } else {
                liveRewound(player, !atEnd);
            }
            HookStatus.counted(FAMILY, atEnd ? LIVE_EDGE : LIVE_BAR_SEEK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "live scrubber seek", failure);
        }
    }

    /**
     * The hook at the end of the registry's hand-over, on every way out past the one {@link #handsOver}
     * saw begin. When that hand-over was to another reel and Facebook ran no light mount, the scrubber
     * still holds the last reel, so while the bar is kept this hides the bar and its time label
     * (invisible, which keeps the layout) instead of leaving them stopped on the last reel, and
     * {@link #lookFor} keeps Facebook's looks from showing them until a reel takes the scrubber.
     * A hand-over {@link #handOverHeldAgain} asked for was of the reel the scrubber still holds, so
     * one that stops short leaves the bar as it was.
     */
    public static void leftOnLastReel() {
        try {
            currentAsk = null;
            requestedReel = null;
            WeakReference<View> current = handingOver;
            handingOver = null;
            View label = current == null ? null : current.get();
            if (label == null) return;
            HandOver over = handOvers.get(label);
            if (over == null || over.mounted) return;
            if (handingHeld) {
                handOvers.remove(label);
                Logger.printDebug(() -> "Reel bar: Facebook's registry stopped short of handing " + reelName(over.shown)
                        + " again, so the bar stays as it was");
                return;
            }
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            hide(label, over);
            HookStatus.counted(FAMILY, LAST_REEL_HIDDEN);
            Logger.printDebug(() -> "Reel bar: Facebook left the bar on " + reelName(over.held) + " with " + reelName(over.shown)
                    + " on screen, so it's hidden until a reel takes it");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over", failure);
        }
    }

    /**
     * The hook, first thing in the scrubber's look selector, with the scrubber's time label and the
     * look asked for, answering the look the selector goes on with. While {@link #leftOnLastReel}
     * or {@link #noScrubber} keeps the bar hidden, a look that would show it (a player event of the last reel, or a parked
     * one) answers null, which the selector ignores, so the last reel's bar and time don't come back
     * over the reel on screen. A look that fades or hides the bar goes through, and Facebook's looks
     * then own the bar again. Every other look goes through as asked.
     */
    @Nullable
    public static Integer lookFor(@Nullable ViewGroup label, @Nullable Integer look) {
        try {
            if (label == null || look == null) return look;
            HandOver over = handOvers.get(label);
            if (over == null || !over.hidden) return look;
            if (look == FADED || look == INVISIBLE) {
                over.facebookHid = true;
                return look;
            }
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) {
                handOvers.remove(label);
                showBarAgain(over);
                return look;
            }
            HookStatus.counted(FAMILY, LAST_REEL_LOOK);
            if (!over.dropLogged) {
                over.dropLogged = true;
                Logger.printDebug(() -> "Reel bar: kept look " + look + " from showing the bar of " + reelName(over.held));
            }
            return null;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel hand-over", failure);
            return look;
        }
    }

    /**
     * Hides [label] and the bar of [over] (invisible, which keeps the layout), noting the bar's
     * visibility the first time, so {@link #lookFor} keeps Facebook's looks from showing them until
     * a reel takes the scrubber.
     */
    private static void hide(View label, HandOver over) {
        View bar = over.bar.get();
        if (!over.hidden) {
            over.hidden = true;
            if (bar != null) over.barWas = bar.getVisibility();
        }
        if (bar != null && bar.getVisibility() == View.VISIBLE) bar.setVisibility(View.INVISIBLE);
        if (label.getVisibility() == View.VISIBLE) label.setVisibility(View.INVISIBLE);
        lastRefresh.remove(label);
    }

    /**
     * Puts back the bar {@link #leftOnLastReel} hid, as it was before, unless Facebook hid it since.
     * The time label stays hidden for {@link #refreshesTime} to bring back with the reel's own time.
     * Whether the bar came back.
     */
    private static boolean showBarAgain(HandOver over) {
        if (!over.hidden || over.facebookHid || over.barWas != View.VISIBLE) return false;
        View bar = over.bar.get();
        if (bar == null || bar.getVisibility() != View.INVISIBLE) return false;
        bar.setVisibility(over.barWas);
        HookStatus.counted(FAMILY, LAST_REEL_BACK);
        return true;
    }

    /**
     * From {@link ReelBarFollow}, a moment after a reel settled on screen in place of the one the
     * scrubber [label] belongs to holds, when Facebook's registry, a load and a light mount all left
     * the scrubber alone. Seen on a reel opened from the feed after a drag of its bar and a swipe:
     * the bar stood still over the reel on screen and a press previewed and sought the reel swiped
     * away from (#738). While the bar is kept and shows, this hides [bar] and the time the way
     * {@link #leftOnLastReel} does, until a reel takes the scrubber or {@link #backOnItsReel}. A bar
     * a hand-over already hid stays the hand-over's. True when it hid them.
     */
    static boolean strandedOn(View label, @Nullable View bar) {
        View drawn = barDrawnWith(label);
        if (drawn != null) bar = drawn;
        if (bar == null || !barKept() || bar.getVisibility() != View.VISIBLE) return false;
        HandOver before = handOvers.get(label);
        if (before != null && before.hidden) return false;
        HandOver over = new HandOver(bar, before == null ? null : before.held, null);
        over.stranded = true;
        handOvers.put(label, over);
        hide(label, over);
        HookStatus.counted(FAMILY, STRANDED_HIDDEN);
        Logger.printDebug(() -> "Reel bar: a reel settled on screen and Facebook handed the scrubber nothing, "
                + "so the bar of the reel swiped away from is hidden until a reel takes it");
        return true;
    }

    /** The bar Facebook's progress update last drew with [label] ({@link #refreshesTime}), or null. */
    @Nullable
    private static View barDrawnWith(View label) {
        for (Map.Entry<View, WeakReference<ViewGroup>> entry : sheetBars.entrySet()) {
            if (entry.getValue().get() == label) return entry.getKey();
        }
        return null;
    }

    /** From {@link ReelBarFollow}: the reel a bar {@link #strandedOn} hid holds is back on screen, so the bar shows again. */
    static void backOnItsReel(View label) {
        HandOver over = handOvers.get(label);
        if (over == null || !over.stranded) return;
        handOvers.remove(label);
        if (showBarAgain(over)) {
            HookStatus.counted(FAMILY, STRANDED_BACK);
            Logger.printDebug(() -> "Reel bar: the reel the bar holds is back on screen, so it shows again");
        }
    }

    /**
     * The hook, first thing in the methods that set a full-screen video's fade timer, in the older
     * player and the newer one, and in the landscape player's hide runnable. True sets no timer or
     * runs no hide, so the controls stay; false lets Facebook's code run.
     */
    public static boolean keepsControls() {
        return keeps("video controls", CONTROLS_KEPT);
    }

    /**
     * The hook in place of the newer player's one post of its controls hide, in its video controls
     * extension. Posts {@code hide} on {@code handler} after {@code delayMs} as Facebook does, unless {@link
     * #keepsControls} says yes, so the controls stay. It takes that one call rather than the top of
     * the method because on 586 the method is shared with fifteen other video extensions, and a
     * return there stopped all of them, which left a live video's chat folded away (#447).
     */
    public static boolean postsControlsHide(Handler handler, Runnable hide, long delayMs) {
        if (keepsControls()) return false;
        return handler.postDelayed(hide, delayMs);
    }

    /**
     * The hook, right after the active look runs in place of the passive one. The active look shows
     * the scrubber's time label, the elapsed and total time. With the time switch on it stays, and
     * {@link #refreshesTime} keeps it current. Otherwise this hides it the way the passive look does
     * (invisible, not gone, which keeps the layout), as Facebook's update only writes it during a
     * drag, and a drag shows it again. The first time a bar takes the kept look this way, the playing
     * footers are lifted too ({@link #liftFooters}), as {@link #looksAgain} does when it gets there
     * first.
     */
    public static void hideTimeLabel(ViewGroup label) {
        try {
            if (label == null) return;
            boolean newlyKept = keptLooks.add(label);
            if (showsTime()) {
                if (label.getVisibility() != View.VISIBLE) {
                    label.setVisibility(View.VISIBLE);
                    HookStatus.counted(FAMILY, TIME_LABEL_SHOWN);
                }
            } else if (label.getVisibility() != View.INVISIBLE) {
                label.setVisibility(View.INVISIBLE);
                HookStatus.counted(FAMILY, TIME_LABEL_HIDDEN);
            }
            // Facebook's own look can be the first to give a bar the kept look after the switch went
            // on: the reel on screen asks for its look again as it plays on or loops once the
            // settings close, before its next progress update, so looksAgain then finds the look
            // already kept and lifts nothing. That reel's footer, and the next reel's already laid
            // out, stayed HIDDEN, and a play event changes nothing (HIDDEN again), so the bar's time
            // sat on their captions (#73).
            if (newlyKept && liftFooters() > 0) {
                Logger.printDebug(() -> "Reel bar: Facebook's look gave the bar the kept look, so the playing footers lift too");
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel time label", failure);
        }
    }

    /**
     * The hook, first thing in the scrubber's check that a reel is long enough for a bar. Facebook
     * gives a reel under its minimum length no bar at all. True answers yes for every reel, so the
     * short ones get the bar too; false lets Facebook check.
     */
    public static boolean barsEveryReel() {
        return keeps("short reel bar", SHORT_REEL_BAR);
    }

    /**
     * The hook in the scrubber's bar info builder, with Facebook's answer to whether the reel has a
     * bar at all and the reel's length in ms. Facebook answers no for an ad, for what the viewer's
     * config rules out and for some reels it flags on its servers, and the scrubber then hides the bar
     * (#73). While the bar is kept, a reel with a known length gets one; otherwise Facebook's answer
     * stands. A known length is noted for {@link #nextReel}, which comes right after for a reel the
     * scrubber takes.
     */
    public static boolean hasBar(boolean facebook, int lengthMs) {
        if (lengthMs > 0) {
            try {
                lastBarInfo = new BarInfo(lengthMs, facebook, SystemClock.uptimeMillis(), Thread.currentThread());
                barLengthMs = lengthMs;
                if (lengthMs != lastLoggedLengthMs && Utils.settingsReady()) {
                    lastLoggedLengthMs = lengthMs;
                    Logger.printDebug(() -> "Reel bar: bar info built for a reel of " + lengthMs + " ms");
                }
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "reel bar info", failure);
            }
        }
        if (facebook || lengthMs <= 0) return facebook;
        return keeps("reel without a bar", NO_BAR_REEL);
    }

    /**
     * The hook in the scrubber's progress update, with the scrubber's time label and its bar, once
     * Facebook has moved the bar and just before it checks for a drag. True has Facebook's own time
     * writer put the current elapsed and total time into it: only while the time is shown, the label
     * is on screen and {@link #TIME_REFRESH_MS} has passed since that label's last refresh. The writer
     * moves the bar as well, so it's asked only where Facebook found the position and length usable
     * (#120).
     *
     * <p>Facebook hides the label (invisible) when a touch starts, at a reel's end and while a drag
     * shows preview frames, and only its looks show it again. A look that doesn't change leaves it
     * hidden, so a reel could play on with no time until the next drag (#73). While the time is shown,
     * the bar is on screen and nobody is dragging it, this puts such a label back first.
     *
     * <p>While the bar is hidden for holding the last reel ({@link #leftOnLastReel}), the label stays
     * hidden and nothing is written, as the scrubber's position and length are the last reel's.
     *
     * <p>Being asked at all means the update drew the reel, which ends the label's watch from {@link
     * #mounts}, whatever the switches. It also hands {@link CaptionRoom} the label, since the first
     * reel after a start gets no light mount (#96).
     */
    public static boolean refreshesTime(ViewGroup label, @Nullable View bar) {
        try {
            if (label == null) return false;
            CaptionRoom.updated(label);
            ReelBarFollow.updated(label);
            SeekPreviewRoom.updated(label, bar);
            // Facebook found the reel's position and length and moved the bar: the update draws.
            Watch watch = watches.get(label);
            WeakReference<Object> on = scrubbers.get(label);
            ReleasedBar taken = on == null ? null : takenBars.get(on.get());
            if (taken != null && bar != null) taken.bar = new WeakReference<>(bar);
            if (watch != null && bar instanceof SeekBar && ((SeekBar) bar).getProgress() == 0) {
                watch.drewStartAt = SystemClock.uptimeMillis();
                watch.startBar = new WeakReference<>(bar);
                watch = null;
            } else {
                watches.remove(label);
            }
            if (watch != null && watch.runs > 0) {
                Watch drew = watch;
                Logger.printDebug(() -> "Reel bar: " + watched(drew) + " drew after its update ran again " + drew.runs + " time(s)");
            }
            if (bar != null) {
                sheetBars.put(bar, new WeakReference<>(label));
                watchSheets(bar);
                if (stepsAsideForSheet(label, bar)) return false;
                // The comment box's button can lie over the kept bar's lower half (#505, #631).
                if (Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get()) BarOnTop.check(bar);
            }
            if (!showsTime()) return false;
            HandOver over = handOvers.get(label);
            if (over != null && over.hidden) return false;
            if (label.getVisibility() == View.INVISIBLE && bar != null && !bar.isPressed() && visible(bar)) {
                label.setVisibility(View.VISIBLE);
                HookStatus.counted(FAMILY, TIME_LABEL_BACK);
            }
            if (!visible(label)) return false;
            long now = SystemClock.uptimeMillis();
            Long last = lastRefresh.get(label);
            if (last != null && now - last < TIME_REFRESH_MS) return false;
            lastRefresh.put(label, now);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel time", failure);
            return false;
        }
    }

    /**
     * Hides the kept bar and its time while a comment sheet shows, and puts both back as they were once
     * none does, unless Facebook changed them since. A comment sheet is a window of its own, and it can
     * end above a three-button navigation bar: the kept bar, along the bottom of the reel behind it,
     * showed in the strip between the two and moved as the reel played, right where a tap meant for the
     * sheet or the back button lands (#535). Asked on every progress update, and by {@link #watchSheets}
     * as a sheet opens or closes, since a reel paused under its comments has no updates. A bar a
     * hand-over hid ({@link #leftOnLastReel}) is the hand-over's. True while the bar is hidden.
     */
    static boolean stepsAsideForSheet(ViewGroup label, View bar) {
        HandOver over = handOvers.get(label);
        if (over != null && over.hidden) {
            sheetHolds.remove(bar);
            return false;
        }
        boolean aside = Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get() && OpenSheets.anyShown();
        SheetHold hold = sheetHolds.get(bar);
        if (aside) {
            if (hold == null) {
                sheetHolds.put(bar, new SheetHold(bar.getVisibility(), label.getVisibility()));
                HookStatus.counted(FAMILY, BAR_UNDER_SHEET);
                Logger.printDebug(() -> "Reel bar: hidden while a comment sheet shows");
            }
            // Facebook's looks can show either again while the sheet is up.
            if (bar.getVisibility() == View.VISIBLE) bar.setVisibility(View.INVISIBLE);
            if (label.getVisibility() == View.VISIBLE) label.setVisibility(View.INVISIBLE);
            return true;
        }
        if (hold == null) return false;
        sheetHolds.remove(bar);
        if (bar.getVisibility() == View.INVISIBLE) bar.setVisibility(hold.barWas);
        if (label.getVisibility() == View.INVISIBLE) label.setVisibility(hold.labelWas);
        Logger.printDebug(() -> "Reel bar: back, no comment sheet shows");
        return false;
    }

    /**
     * Has [bar]'s window look at the comment sheets {@link #SHEET_LOOK_MS} after it loses or gets
     * back its focus, which a comment sheet's own window takes as it opens and gives back as it
     * closes. One watch per window, for every bar drawn in it.
     */
    private static void watchSheets(View bar) {
        if (!bar.isAttachedToWindow()) return;
        ViewTreeObserver window = bar.getViewTreeObserver();
        if (!window.isAlive() || !sheetWindows.add(window)) return;
        window.addOnWindowFocusChangeListener(focused -> {
            for (long delay : SHEET_LOOK_MS) Utils.runOnMainThreadDelayed(ProgressBar::lookAtSheets, delay);
        });
    }

    /** Asks {@link #stepsAsideForSheet} about every bar drawn, for a sheet that opened or closed. */
    static void lookAtSheets() {
        try {
            for (Map.Entry<View, WeakReference<ViewGroup>> drawn : new ArrayList<>(sheetBars.entrySet())) {
                View bar = drawn.getKey();
                ViewGroup label = drawn.getValue().get();
                if (bar != null && label != null) stepsAsideForSheet(label, bar);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar under comments", failure);
        }
    }

    /** Forgets the bars hidden for a sheet and the windows watched. For tests. */
    static void forgetSheetsForTests() {
        sheetHolds.clear();
        sheetBars.clear();
        sheetWindows.clear();
    }

    /** How a kept bar and its time label were before a comment sheet hid them. */
    private static final class SheetHold {
        final int barWas;
        final int labelWas;

        SheetHold(int barWas, int labelWas) {
            this.barWas = barWas;
            this.labelWas = labelWas;
        }
    }

    /** Whether [view] and every view above it are visible. A view not in a window yet counts by its own. */
    private static boolean visible(View view) {
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) {
            if (((View) at).getVisibility() != View.VISIBLE) return false;
        }
        return true;
    }

    /**
     * The hook, first thing in the wait before the scrubber's next progress update. Facebook waits
     * 100 ms, so the bar jumps along in steps. True has the patch wait {@link #barWaitMs} instead, so
     * the kept bar moves smoothly; false keeps Facebook's wait.
     */
    public static boolean smoothsBar() {
        return keeps("smooth reel bar", BAR_SMOOTHED);
    }

    /**
     * The hook right after a yes from {@link #smoothsBar}: how long the kept bar waits before its
     * next move. About as long as the reel takes to move a full-width bar by one pixel, so a long
     * reel isn't redrawn more often than its bar can show it, held between {@link #BAR_WAIT_MIN_MS}
     * and {@link #BAR_WAIT_MAX_MS}.
     */
    public static long barWaitMs() {
        try {
            return barWaitMs(barLengthMs, Resources.getSystem().getDisplayMetrics().widthPixels);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "smooth reel bar", failure);
            return BAR_WAIT_MAX_MS;
        }
    }

    static long barWaitMs(int lengthMs, int widthPx) {
        if (lengthMs <= 0 || widthPx <= 0) return BAR_WAIT_MIN_MS;
        return Math.max(BAR_WAIT_MIN_MS, Math.min(BAR_WAIT_MAX_MS, (long) lengthMs / widthPx));
    }

    /**
     * The hook in the Reels footer's seek bar status, when it starts a reel and each time it would
     * go to HIDDEN, which a playing reel gets. Only VISIBLE, a paused reel's status, lifts the
     * caption above where the bar and its time go, so while playing the kept bar and its time sat on
     * the caption (#73). True keeps the status VISIBLE; false lets Facebook hide it.
     *
     * <p>With Show a reel's time off there's no time to make room for, and the paused layout kept
     * an empty row between the caption and the bar (#649, S22: caption ending at 1914 over a bar
     * at 2016, where Facebook's playing layout ends it at 2041, just over the bar's line). So the
     * caption sits down by the bar while a reel plays and rises with the time when a tap pauses
     * it, as Facebook has it. Facebook's playing layout leaves the caption no room for a bar, though,
     * so its last line sat on the kept one (emulator, 1080 by 2400: caption to 2158 over a bar from
     * 2101), and {@link #playingRoom} gives the caption and the buttons that room.
     *
     * <p>Over another tab with the comment box gone, 589 drops the corner speaker from the footer
     * when it goes HIDDEN (#759). Keep that layout VISIBLE for the button. The time label still
     * follows its own switch, as do speakers moved to the side column or the center controls.
     */
    public static boolean liftsFooter() {
        try {
            if (Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get() && !timeRow() && !keepsCornerSpeaker()) {
                HookStatus.invoked(FAMILY);
                HookStatus.bound(FAMILY, "reel caption lift");
                HookStatus.counted(FAMILY, FOOTER_LEFT_DOWN);
                return false;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel caption lift", failure);
            return false;
        }
        return keeps("reel caption lift", FOOTER_LIFTED);
    }

    private static boolean keepsCornerSpeaker() {
        return Settings.HIDE_VIDEO_COMMENT_COMPOSER.get() && !Settings.HIDE_REEL_SOUND_BUTTON.get()
                && !Settings.REEL_SPEAKER_ABOVE_MENU.get() && !Settings.VIDEO_SPEAKER_ABOVE_PLAY.get()
                && CommentSheetOptions.reelOverTab();
    }

    /**
     * The hook ahead of each Reels footer column's test of its status against VISIBLE, the caption's
     * and the buttons', and ahead of the footer builder's own, with that status. Its name is
     * remembered on this thread for {@link #playingRoom}.
     */
    public static void footerStatus(@Nullable Object status) {
        footerSeen.set(status instanceof Enum ? ((Enum<?>) status).name() : NO_STATUS);
    }

    /**
     * The hook where a Reels footer column adds no lift, which Facebook does for any status but
     * VISIBLE: what to add instead, with [lift], Facebook's lift for a paused reel (45 dp on the
     * emulator). With Show a reel's time off a playing reel's footer stays HIDDEN ({@link
     * #liftsFooter}), and that layout ended the caption's last line, and the reel's date after it,
     * across the kept bar (#649). So while the bar is kept and the time is off, a playing reel's
     * caption and buttons get {@link #playingRoomDp} of it. With the time on a long reel's footer
     * stays VISIBLE and Facebook lifts it, but a short reel's never turns VISIBLE, so its caption
     * kept the playing layout and the kept time drew over its last line (#646, S22: reels of 30 s or
     * less). Any status there but VISIBLE, none included, gets the whole paused lift. A dragged bar's
     * gets it with the time off too, since a drag shows Facebook's time either way: let go of the
     * bar and the footer comes back in its DRAGGING layout for a frame or two before it settles, and
     * with no lift there the time drew over the caption (#690, S22: "0:00 / 1:06" over its last line).
     * Anything else, Facebook's 0.
     *
     * <p>The footer builder asks too, for its own pause caption lift, which is the one the S22's
     * layout shows (the columns' room never moved its caption). Facebook's own tests of that lift
     * drop it while a reel plays, so the answer goes straight on the way a kept paused lift does.
     */
    public static float playingRoom(float lift) {
        String status = footerSeen.get();
        footerSeen.remove();
        try {
            HookStatus.invoked(FAMILY);
            if (status == null || !Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) {
                return 0f;
            }
            boolean time = timeRow();
            float room = 0f;
            if (time || STATUS_DRAGGING.equals(status)) {
                if (!STATUS_VISIBLE.equals(status)) {
                    HookStatus.bound(FAMILY, FOOTER_ROOM_HOOK);
                    HookStatus.counted(FAMILY, FOOTER_TIME_ROOM);
                    room = lift;
                }
            } else if (STATUS_HIDDEN.equals(status)) {
                HookStatus.bound(FAMILY, FOOTER_ROOM_HOOK);
                HookStatus.counted(FAMILY, FOOTER_BAR_ROOM);
                room = playingRoomDp(lift);
            }
            logRoom(status, time, lift, room);
            return room;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, FOOTER_ROOM_HOOK, failure);
            return 0f;
        }
    }

    /**
     * One debug line each time a footer column's status, the time switch, the paused lift or the
     * room handed back differs from the last call's, so a device check can follow a reel's footer
     * through its statuses (a VISIBLE or none column gets a line too, with its 0).
     */
    private static void logRoom(String status, boolean time, float lift, float room) {
        String logged = lift + " " + status + " " + time + " " + room;
        if (logged.equals(loggedRoom)) return;
        loggedRoom = logged;
        Logger.printDebug(() -> "Progress bar: a reel's caption, footer " + status + ", gets " + room
                + " dp above the kept bar" + (time ? " and its time" : "") + ", of the paused lift of " + lift + " dp");
    }

    /**
     * The room under a playing reel's caption for the kept bar alone: [lift], Facebook's paused lift
     * for the bar and its time, less the time's row, and never under {@link #BAR_ROOM_DP}.
     */
    static float playingRoomDp(float lift) {
        return Math.max(BAR_ROOM_DP, lift - TIME_ROW_DP);
    }

    /**
     * Asked by the helper the patch adds to the Reels scrubber's render, with the reel's video id,
     * when the viewer's own player has no video data yet. The scrubber renders nothing until it has,
     * so on opening a reel from the feed the bar faded in about a second after the reel was playing
     * (#359). True while the bar is kept and there's an id: the helper then takes the video data
     * from another player holding the same video, the feed's, until the viewer's own has it
     * ({@link #scrubberKey}). False leaves the render as Facebook wrote it.
     */
    public static boolean borrowsVideo(@Nullable String video) {
        if (video == null || video.isEmpty()) return false;
        return keeps("reel scrubber video from another player", BORROWED_VIDEO);
    }

    /**
     * Whether the Reels scrubber's render treats this reel as the cold-start first reel whose bar
     * Facebook defers until playback transitions (#575, #715). Facebook initializes the scrubber
     * hidden when {@code ReelsViewStatePosition == 0} and playback is still uninitialized or
     * attempting to play, waiting for an event bus subscription that can miss on a cold start
     * (leaving no bar) or delay the bar past {@link #MISSED_HAND_OVER_MS}. While Keep the progress
     * bar is on, returning false renders the scrubber right away.
     */
    public static boolean deferFirstReelBar(boolean isFirst) {
        if (!isFirst) return false;
        return !keeps("first reel scrubber", FIRST_REEL_SHOWN);
    }

    /**
     * Called by the same helper with the video data it found on another player, before handing it
     * to the scrubber. Remembered by identity, without holding it, so {@link #scrubberKey} can tell
     * a bar drawn on it from one drawn on the viewer's own.
     */
    public static void lent(@Nullable Object data) {
        if (data == null) return;
        synchronized (LENT) {
            for (int i = LENT.size() - 1; i >= 0; i--) {
                Object held = LENT.get(i).get();
                if (held == null || held == data) LENT.remove(i);
            }
            LENT.add(new WeakReference<>(data));
            while (LENT.size() > MAX_LENT) LENT.remove(0);
        }
    }

    /**
     * Asked by the helper the patch adds to the scrubber's render, with the video data of the bar
     * it's about to return. A bar drawn on another player's data follows that player, which stopped
     * as the reel was handed over, so it sat at 0:00 and dimmed even after the viewer's own data came
     * (#359). So a bar drawn on lent data gets a key of its own, {@link #LENT_REEL_KEY}, and the next
     * render, on the viewer's own data, keeps Facebook's usual key: Litho takes it for a new bar, with
     * its own state, and mounts it on the viewer's player. Null, the usual key, for anything else.
     * Never throws.
     */
    @Nullable
    public static String scrubberKey(@Nullable Object data) {
        if (data == null) return null;
        try {
            HookStatus.invoked(FAMILY);
            synchronized (LENT) {
                if (LENT.isEmpty()) return null;
                for (WeakReference<Object> held : LENT) {
                    if (held.get() == data) {
                        HookStatus.counted(FAMILY, LENT_KEYED);
                        return LENT_REEL_KEY;
                    }
                }
                LENT.clear();
            }
            HookStatus.counted(FAMILY, OWN_AFTER_LENT);
            Logger.printDebug(() -> "Reel bar: the scrubber has the viewer's own video now, so it's drawn again on its player");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel scrubber key", failure);
        }
        return null;
    }

    static void forgetLentForTests() {
        synchronized (LENT) {
            LENT.clear();
        }
    }

    /**
     * The hook in the Reels footer's seek bar status holder, as Facebook makes one, with the holder.
     * Changes nothing: it's remembered, whatever the switch, so {@link #liftFooters} can reach it.
     */
    public static void footerMade(@Nullable Object footer) {
        if (footer == null) return;
        try {
            synchronized (footers) {
                footers.add(footer);
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel caption lift", failure);
        }
    }

    /**
     * Lifts every footer Facebook still holds whose status is the playing one, HIDDEN, through
     * {@link #liftFooter}, as the switch goes on with Reels open. Facebook sets the status only on a
     * player event, so the reel on screen kept the caption where the kept bar and its time now go
     * (#73) until it was paused or played again. A footer that's paused, dragged or already lifted
     * stays as it is. Answers how many were lifted.
     */
    static int liftFooters() {
        Object[] held;
        synchronized (footers) {
            held = footers.toArray();
        }
        int lifted = 0;
        for (Object footer : held) {
            if (footer == null) continue;
            try {
                FooterLift forced = footerLiftForTests;
                if (forced != null ? forced.lift(footer) : liftFooter(footer)) lifted++;
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "reel caption lift", failure);
            }
        }
        for (int i = 0; i < lifted; i++) HookStatus.counted(FAMILY, FOOTER_LIFTED_AGAIN);
        if (lifted > 0) {
            int count = lifted;
            Logger.printDebug(() -> "Reel bar: the switch is on, so " + count + " playing reel footer(s) lift the caption above the bar");
        }
        return lifted;
    }

    /**
     * Filled in by the patch: runs [footer]'s own status update with no player event, which the
     * patch turns into Facebook's change from HIDDEN to VISIBLE while the bar is kept, and answers
     * whether the status changed. False until filled.
     */
    public static boolean liftFooter(Object footer) {
        return false;
    }

    /**
     * The hook, first thing in the scrubber's check that a reel is short enough for the look that
     * fades the bar out, which Facebook asks before the length check {@link #barsEveryReel} answers.
     * True answers no, so a short reel keeps its bar; false lets Facebook check.
     */
    public static boolean noFadedBar() {
        return keeps("short reel faded bar", FADED_LOOK_SKIPPED);
    }

    /**
     * The hook, first thing in the scrubber's look selector, with the look. Changes nothing: while
     * the bar is kept it counts the looks that still leave no bar, so a report shows which way a
     * reel without one went.
     */
    public static void look(@Nullable Integer look) {
        try {
            if (look == null || (look != FADED && look != INVISIBLE)) return;
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return;
            HookStatus.bound(FAMILY, "reel bar look");
            HookStatus.counted(FAMILY, look == FADED ? FADED_LOOK : INVISIBLE_LOOK);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar look", failure);
        }
    }

    /**
     * The hook in the scrubber's look selector, when the look asked for is the one the bar already
     * has, with the look Facebook parked to apply once a reel's player change ends. Facebook skips a
     * look the bar has, so a hide parked as one reel left the screen still landed on the next reel to
     * use the same scrubber, after that reel's own look had been skipped, and it played with no bar
     * (#73). True, while the bar is kept, for a look that shows the bar over a parked hide: the
     * selector goes on as for a new look and parks it in the hide's place. False keeps the skip.
     */
    public static boolean replacesParkedLook(@Nullable Integer look, @Nullable Integer parked) {
        if (!visibleOverHide(look, parked)) return false;
        try {
            return Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "reel bar parked hide", failure);
            return false;
        }
    }

    /** The selector can still refuse the look after the skip. Count only a successful swap of a look it would skip. */
    public static void parkedLookWritten(@Nullable Integer current, @Nullable Integer look, @Nullable Integer parked) {
        // Match the selector's if-eq on the boxed looks.
        if (current == look && visibleOverHide(look, parked)) keeps("reel bar parked hide", PARKED_HIDE_REPLACED);
    }

    private static boolean visibleOverHide(@Nullable Integer look, @Nullable Integer parked) {
        return look != null && parked != null && look != FADED && look != INVISIBLE && (parked == FADED || parked == INVISIBLE);
    }

    /** Whether the reel's time label stays up: the bar is kept and the time switch is on. */
    static boolean showsTime() {
        return Utils.settingsReady() && Settings.KEEP_PROGRESS_BAR.get() && Settings.KEEP_PROGRESS_BAR_TIME.get();
    }

    /** Whether the kept time stays up in a row of its own above the bar. */
    static boolean showsTimeAbove() {
        return showsTime() && !Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.get();
    }

    /**
     * Whether the kept time stays up at the end of the bar, on its line (#729). Once it sits there the
     * footer needs no row for it, as with the time off ({@link #timeRow}).
     */
    public static boolean timeBeside() {
        return showsTime() && Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.get();
    }

    /**
     * With the settings ready: whether the time needs a row above the bar ({@link #liftsFooter},
     * {@link #playingRoom}). With Put the time beside the bar on, that's until a time sits beside its
     * bar ({@link SeekPreviewRoom#timeSitsBeside}): a reel loaded paused kept its time above the bar
     * until it played, and its caption, laid out from the switch alone, ended under the time (#729).
     */
    private static boolean timeRow() {
        return Settings.KEEP_PROGRESS_BAR_TIME.get()
                && (!Settings.KEEP_PROGRESS_BAR_TIME_BESIDE.get() || !SeekPreviewRoom.timeSitsBeside());
    }

    private static boolean keeps(String hook, String counted) {
        try {
            HookStatus.invoked(FAMILY);
            if (!Utils.settingsReady() || !Settings.KEEP_PROGRESS_BAR.get()) return false;
            HookStatus.bound(FAMILY, hook);
            HookStatus.counted(FAMILY, counted);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, hook, failure);
            return false;
        }
    }
}
