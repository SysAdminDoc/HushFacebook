/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.navigation.StartTabRoute;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Keep feed videos muted. Facebook keeps one sound flag for the videos that play by themselves in
 * the feed: off, each one starts silent, and on, each one starts with its sound. A tap on a
 * video's speaker button flips it, and so does a lot that isn't you. Every new app session sets it
 * again from Facebook's own pick ({@link #sessionSound}), which can turn it back on after you leave
 * Facebook for a while and come back, and Facebook asks for sound for reasons of its own as well
 * ({@link #soundChange}): on a phone, twice with BY_ANDROID as it starts, and with
 * BY_NF_TO_VH_DEEPLINK when a feed video is opened full screen.
 *
 * <p>While the switch is on, each session starts muted, and only you turn the sound on: a tap or
 * gesture on a video's sound (Facebook's reasons starting with {@link #BY_USER}) or the volume up
 * key, which Facebook handles inside an activity's onKeyUp or, for a volume change from outside the
 * app, in a method it names {@link #VOLUME_INCREASE}. Anything else asking for sound gets the flag
 * it already has, so a sound you turned on stays on and a muted feed stays muted. A video opened
 * from the feed starts muted too, its speaker showing: letting the open turn the sound on would
 * leave it on for the feed after it. Muting always goes through. Restore feed sound after opened
 * videos works apart from that switch ({@link #viewerSoundTime}). Nothing here may throw into
 * Facebook's player: off, paused, before the settings are ready or when anything here fails,
 * Facebook's own answer goes through.
 *
 * <p>Facebook starts a new session only on a cold start or after a long time away, so a sound you
 * turned on stayed on when you went Home and came back a minute later (#465). Both setters tell
 * {@link #soundSet} which sound state they ran on and the flag they're setting, and when Facebook
 * comes back after all its screens stopped, with that flag on, the state starts a new session of
 * its own ({@link #NEW_SESSION}), which {@link #sessionSound} mutes. A rotation isn't leaving,
 * nor is the screen going off with Facebook in front, nor a picture-in-picture window, and a video
 * carried on in the background keeps its sound.
 *
 * <p>The Reels tab shares the flag, and as it shows a reel its player asks for sound with a reason
 * of its own (BY_PLAYER), which kept every reel there silent until a tap on its speaker (#593).
 * While the main screen shows the Reels tab, a sound-on that isn't yours goes through, and once
 * another tab is picked ({@link #tabShown}) a sound the Reels tab turned on itself starts a new,
 * muted session, so the feed is as quiet as before. Coming back to Facebook on the Reels tab keeps
 * that sound. A sound you turn on or off yourself is yours from then on, on any tab.
 */
public final class FeedSound {
    /** Counted under the patch's name each time a new session's sound starts off instead of on. */
    static final String SESSION_MUTED = "Session started muted";

    /** Counted each time Facebook came back with the sound on and its feed went quiet again. */
    static final String RETURN_MUTED = "Sound off again on return";

    /** The sound state's session start, a name Facebook keeps. */
    static final String NEW_SESSION = "startNewSession";

    /** Counted each time a video opened from the feed closed after playing with its sound on. */
    static final String SOUND_PUT_BACK = "Feed sound put back";

    /** Counted each time a sound-on that wasn't yours left the flag as it was. */
    static final String KEPT_MUTED = "Sound kept off";

    /** Counted each time the Reels tab's own sound-on went through (#593). */
    static final String REELS_SOUND = "Reels tab sound let through";

    /** Counted each time another tab was picked after the Reels tab turned the sound on, and the feed went quiet again. */
    static final String REELS_LEFT = "Sound off again after Reels";

    /** Counted each time a video's speaker button took the sound as it was when it started listening (#593). */
    static final String SPEAKER_CAUGHT_UP = "Speaker caught up";

    /** The start of the names of Facebook's reasons for a tap, swipe or gesture of yours. */
    static final String BY_USER = "BY_USER";

    /** The kept name of the method that turns the sound on after a volume change from outside the app. */
    static final String VOLUME_INCREASE = "maybeUnmuteOnDeviceVolumeIncrease";

    /** The activity method a volume key reaches Facebook through. */
    static final String KEY_UP = "onKeyUp";

    private static final String FAMILY = FamilyNames.KEEP_FEED_VIDEOS_MUTED;

    /** How many asks for the feed's sound flag the report keeps (#593). */
    static final int ASKS_KEPT = 8;

    /** The reason an ask names when a new session works the flag out. */
    static final String NEW_SESSION_ASK = "new session";

    /** The switch an ask names when Restore feed sound after opened videos changed it. */
    static final String RESTORE_SWITCH = "Restore feed sound after opened videos";

    /**
     * One ask for the feed's sound flag, which the Reels tab's players read too (#593): when, in
     * {@link VideoStarts}' order, for what reason, the flag Facebook asked for, the flag it got, and
     * the switch that made the two differ, or null when none did. A reason is the name of Facebook's
     * enum constant or one of the fixed names here, never anything else read from Facebook.
     */
    static final class Ask {
        final long at;
        final long order;
        final String reason;
        final boolean asked;
        final boolean given;
        @Nullable
        final String by;

        Ask(long at, long order, String reason, boolean asked, boolean given, @Nullable String by) {
            this.at = at;
            this.order = order;
            this.reason = reason;
            this.asked = asked;
            this.given = given;
            this.by = by;
        }
    }

    /** The last asks, newest first, kept whatever the switches say and with Debug logging off. */
    private static final ArrayDeque<Ask> ASKS = new ArrayDeque<>();

    /** Why Hushfacebook is starting a session itself, while it does, so its ask says so. */
    @Nullable
    private static volatile String ownSession;

    /** The sound state Facebook's setters last ran on, and whether the flag they set was on. */
    private static volatile WeakReference<Object> state = new WeakReference<>(null);
    private static volatile boolean soundOn;

    /** The screen last resumed, read for the tab it shows. */
    private static volatile WeakReference<Activity> front = new WeakReference<>(null);
    /** Whether the Reels tab turned the sound on itself, and nothing of yours set it since. */
    private static volatile boolean reelsSound;

    /** Main process screens between their start and their stop. */
    private static int started;
    /** Whether all of them stopped with the phone in use since the last start. */
    private static boolean left;
    /** The application this process's callbacks went on, so a second start of the hook adds none. */
    private static WeakReference<Application> watching = new WeakReference<>(null);

    private FeedSound() {
    }

    /**
     * Injection point, first thing in the sound manager's session start, which sets the flag to
     * [asked]. Answers the flag it sets: off while the switch is on, else [asked].
     */
    public static boolean sessionSound(boolean asked) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "session start");
            StorySound.newSession();
            String why = ownSession != null ? ownSession : NEW_SESSION_ASK;
            if (!asked || !on()) {
                noteAsk(why, asked, asked, null);
                return asked;
            }
            noteAsk(why, true, false, FAMILY);
            HookStatus.counted(FAMILY, SESSION_MUTED);
            Logger.printDebug(() -> "Keep feed videos muted: a new session starts muted");
            return false;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "session start", failure);
            return asked;
        }
    }

    /**
     * Injection point, in the sound manager's setter right after it reads the flag it holds,
     * [current], which it then sets to [asked] for [reason], one of Facebook's enum of reasons.
     * Answers the flag it sets: while the switch is on, a sound-on that isn't yours gets
     * [current], which changes nothing, unless the main screen shows the Reels tab. Everything
     * else gets [asked]. While Mute stories is on, a sound change of yours also tells
     * {@link StorySound} whether you want stories heard.
     */
    public static boolean soundChange(@Nullable Object reason, boolean asked, boolean current) {
        boolean given = changeAnswer(reason, asked, current);
        String named = name(reason);
        noteAsk(named == null ? "unnamed reason" : named, asked, given, given == asked ? null : FAMILY);
        return given;
    }

    /** {@link #soundChange}'s answer. */
    private static boolean changeAnswer(@Nullable Object reason, boolean asked, boolean current) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "sound change");
            boolean feed = asked && !current && on();
            boolean stories = StorySound.on();
            if (!feed && !stories) return asked;
            boolean yours = yours(reason);
            if (stories && yours) StorySound.yoursSound(asked);
            if (!feed) return asked;
            if (yours) {
                reelsSound = false;
                return asked;
            }
            if (onReels()) {
                reelsSound = true;
                HookStatus.counted(FAMILY, REELS_SOUND);
                Logger.printDebug(() -> "Keep feed videos muted: the Reels tab turned the sound on for " + name(reason));
                return asked;
            }
            HookStatus.counted(FAMILY, KEPT_MUTED);
            Logger.printDebug(() -> "Keep feed videos muted: kept the sound off for " + name(reason));
            return current;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "sound change", failure);
            return asked;
        }
    }

    /**
     * Injection point, in the step that runs as a video opened from the feed closes, right after it
     * takes how long, in milliseconds, the video played with its sound on: [soundOn], negative when
     * it never did. Facebook compares that with a time its servers set. Within it, the feed gets back
     * the sound it had before the video opened. Past it, Facebook turns the feed's sound on as if
     * you had tapped the speaker, and keeps it that way (#350). While Restore feed sound after opened
     * videos is on, a video that played with its sound answers a time no threshold is under, so the
     * feed always gets its own sound back. Everything else gets [soundOn].
     */
    public static long viewerSoundTime(long soundOn) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, "opened video close");
            if (soundOn < 0 || !Utils.settingsReady() || !Settings.RESTORE_FEED_SOUND.get()) return soundOn;
            HookStatus.counted(FAMILY, SOUND_PUT_BACK);
            // Past the time, Facebook turns the feed's sound on; the feed keeps what it had instead.
            noteAsk("opened video closed", true, FeedSound.soundOn, RESTORE_SWITCH);
            Logger.printDebug(() -> "Restore feed sound: an opened video played " + soundOn
                    + " ms with sound, the feed gets its own sound back");
            return Long.MIN_VALUE;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "opened video close", failure);
            return soundOn;
        }
    }

    /**
     * Injection point, in both of the sound state's setters right after the asks above, with the
     * state itself ([manager]), the setter's [reason] and the flag it's about to set ([sound]).
     */
    public static void soundSet(@Nullable Object manager, @Nullable Object reason, boolean sound) {
        try {
            if (manager == null) return;
            if (state.get() != manager) state = new WeakReference<>(manager);
            if (sound != soundOn && on()) {
                Logger.printDebug(() -> "Keep feed videos muted: the sound goes " + (sound ? "on" : "off")
                        + " for " + name(reason));
            }
            soundOn = sound;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "sound set", failure);
        }
    }

    /**
     * Injection point, as a video's speaker button starts listening to the sound flag. Answers
     * whether the button takes the flag as it is now: while the switch is on, yes. The button
     * works its sound out as it's built, and a reel on the Reels tab is built before the tab
     * turns its sound on, so the first reels' buttons showed the sound off and kept putting it
     * back off until a tap (#593). Never throws.
     */
    public static boolean speakerCatchesUp() {
        try {
            HookStatus.bound(FAMILY, "speaker listens");
            if (!on()) return false;
            HookStatus.counted(FAMILY, SPEAKER_CAUGHT_UP);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "speaker listens", failure);
            return false;
        }
    }

    /**
     * Injection point, first thing in the tab bar's restyle for the tab just picked, [tab] being
     * Facebook's TabTag. Off the Reels tab, a sound the Reels tab turned on itself starts a new,
     * muted session, so the feed is quiet again. Never throws.
     */
    public static void tabShown(@Nullable Object tab) {
        try {
            HookStatus.bound(FAMILY, "tab picked");
            if (tab == null || !reelsSound || StartTabRoute.isReelsTab(tab.getClass().getName())) return;
            reelsSound = false;
            Object manager = state.get();
            if (!soundOn || manager == null || !on()) {
                Logger.printDebug(() -> "Keep feed videos muted: off the Reels tab, the sound was already off");
                return;
            }
            startMuted(manager, "new session after the Reels tab");
            HookStatus.counted(FAMILY, REELS_LEFT);
            Logger.printDebug(() -> "Keep feed videos muted: off the Reels tab, the sound starts off again");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "tab picked", failure);
        }
    }

    /** From the settings entry's application hook, in the main process. */
    public static void watch(Context context) {
        if (!(context instanceof Application)) return;
        Application application = (Application) context;
        if (watching.get() == application) return;
        application.registerActivityLifecycleCallbacks(new Watcher());
        watching = new WeakReference<>(application);
    }

    static final class Watcher implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityCreated(Activity activity, @Nullable Bundle saved) { }
        @Override public void onActivityStarted(Activity activity) { started(activity); }
        @Override public void onActivityResumed(Activity activity) { resumed(activity); }
        @Override public void onActivityPaused(Activity activity) { }
        @Override public void onActivityStopped(Activity activity) { stopped(activity); }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle saved) { }
        @Override public void onActivityDestroyed(Activity activity) { }
    }

    static void started(Activity activity) {
        started++;
        if (started != 1 || !left) return;
        left = false;
        muteOnReturn();
    }

    static void resumed(Activity activity) {
        if (front.get() != activity) front = new WeakReference<>(activity);
    }

    static void stopped(Activity activity) {
        try {
            if (started > 0) started--;
            if (started > 0 || activity.isChangingConfigurations()) return;
            PowerManager power = activity.getSystemService(PowerManager.class);
            if (power != null && !power.isInteractive()) return;
            left = true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "leaving Facebook", failure);
        }
    }

    /** Facebook is back after you left it: a sound left on starts a new, muted session. */
    static void muteOnReturn() {
        try {
            Object manager = state.get();
            if (!soundOn || manager == null || !on()) return;
            if (BackgroundPlay.playingOn()) {
                Logger.printDebug(() -> "Keep feed videos muted: back with a video playing in the background, its sound stays");
                return;
            }
            if (reelsSound && onReels()) {
                Logger.printDebug(() -> "Keep feed videos muted: back on the Reels tab, its sound stays");
                return;
            }
            reelsSound = false;
            startMuted(manager, "new session on return");
            HookStatus.bound(FAMILY, "return to Facebook");
            HookStatus.counted(FAMILY, RETURN_MUTED);
            Logger.printDebug(() -> "Keep feed videos muted: back in Facebook, the sound starts off again");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "return to Facebook", failure);
        }
    }

    /** Starts a new session on the sound state [manager], which {@link #sessionSound} mutes, its ask saying [why]. */
    private static void startMuted(Object manager, String why) throws ReflectiveOperationException {
        Method start = manager.getClass().getMethod(NEW_SESSION);
        start.setAccessible(true);
        ownSession = why;
        try {
            start.invoke(manager);
        } finally {
            ownSession = null;
        }
        soundOn = false;
    }

    /** Keeps an ask for the report. Never throws. */
    private static void noteAsk(String reason, boolean asked, boolean given, @Nullable String by) {
        try {
            Ask ask = new Ask(SystemClock.elapsedRealtime(), VideoStarts.next(), reason, asked, given, by);
            synchronized (ASKS) {
                ASKS.addFirst(ask);
                while (ASKS.size() > ASKS_KEPT) ASKS.removeLast();
            }
        } catch (Throwable ignored) {
            // An ask that can't be kept is not worth failing Facebook's sound over.
        }
    }

    /** The asks kept, newest first. */
    static List<Ask> asks() {
        synchronized (ASKS) {
            return new ArrayList<>(ASKS);
        }
    }

    /** Forgets the sound state, the screens, a leave and the Reels tab's sound, for tests. */
    static void forget() {
        synchronized (ASKS) {
            ASKS.clear();
        }
        ownSession = null;
        state = new WeakReference<>(null);
        soundOn = false;
        started = 0;
        left = false;
        front = new WeakReference<>(null);
        reelsSound = false;
    }

    /** Whether feed videos are kept muted: the switch on, not paused, and the settings ready. */
    private static boolean on() {
        return Utils.settingsReady() && Settings.KEEP_FEED_VIDEOS_MUTED.get();
    }

    /** Whether the screen last resumed is the main screen showing the Reels tab. */
    private static boolean onReels() {
        Activity screen = front.get();
        return screen != null && StartTabRoute.isReelsTab(StartTabRoute.shownTab(screen));
    }

    /** Whether a sound-on for [reason] is yours: a tap, swipe or gesture, or the volume up key. */
    static boolean yours(@Nullable Object reason) {
        String name = name(reason);
        if (name != null && name.startsWith(BY_USER)) return true;
        for (StackTraceElement frame : new Throwable().getStackTrace()) {
            String method = frame.getMethodName();
            if (KEY_UP.equals(method) || VOLUME_INCREASE.equals(method)) return true;
        }
        return false;
    }

    /** The enum constant's name of [reason], which Facebook keeps, or null when it isn't one. */
    @Nullable
    private static String name(@Nullable Object reason) {
        return reason instanceof Enum ? ((Enum<?>) reason).name() : null;
    }
}
