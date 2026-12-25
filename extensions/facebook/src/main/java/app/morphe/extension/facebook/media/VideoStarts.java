/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;

import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * The diagnostic report's look at video starts (#602): the last starts Facebook asked its players
 * for, newest first, each with its trigger, the player's origin and whether it played or
 * Hushfacebook held it, and what Facebook's Autoplay setting last answered. When feed videos stop
 * starting by themselves, a report sent right then tells a start Hushfacebook held from one
 * Facebook never asked for. Kept whatever the switches say and with Debug logging off, since the
 * moment it's needed can't be planned. An origin is a surface name; no video id or text is kept.
 *
 * <p>For the last reel started, it also says the sound it got (#593): reels play by the feed's one
 * sound flag, so that's the asks for the flag {@link FeedSound} kept from the one in force as it
 * started to the next start, with which Hush switch changed one, if any, and what Facebook asked.
 */
public final class VideoStarts {
    /** How many starts the report lists. */
    static final int KEPT = 24;
    static final String PLAYED = "played";
    static final String HELD_TAP = "held by Tap to play";
    static final String HELD_COMMENTS = "held while comments are open";
    static final String HELD_CLEAN = "held as Clean mode ended";
    static final String OLDER_PLAYER = "older player";

    private static final ArrayDeque<Start> STARTS = new ArrayDeque<>();
    /** How many of the last reel's asks the report lists. */
    static final int REEL_ASKS_LISTED = 6;
    /** One count for every start and every ask for the feed's sound, so two in one millisecond keep their order. */
    private static final AtomicLong ORDER = new AtomicLong();
    /** The last start of a reel viewer's player, or null. */
    @Nullable
    private static Start lastReel;
    /** Whether Keep feed videos muted was on as it started, a pause reading off. */
    private static boolean reelMuting;
    /** The order of the first start after it, or 0 while none came. */
    private static long afterReel;
    private static int seen;
    private static int held;
    @Nullable
    private static String autoplay;
    private static long autoplayAt;

    /** The report's section; empty, and so left out, before any start or Autoplay read. */
    public static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override public String title() { return "VIDEO STARTS"; }
        @Override public List<String> lines() { return report(SystemClock.elapsedRealtime()); }
        @Override public boolean isAppState() { return true; }
    };

    private static final class Start {
        final long at;
        final String trigger;
        final String origin;
        final String answer;
        final long order;

        Start(long at, String trigger, String origin, String answer) {
            this.at = at;
            this.trigger = trigger;
            this.origin = origin;
            this.answer = answer;
            this.order = next();
        }
    }

    private VideoStarts() {
    }

    /** Notes a start of [player] Facebook asked for with [trigger], and [answer], what came of it. Never throws. */
    static void started(@Nullable Object player, @Nullable Object trigger, String answer) {
        try {
            String origin;
            if (player == null) {
                origin = "no player";
            } else {
                Object read = TapToPlay.origins.of(player);
                origin = read != null ? read.toString() : "no origin";
            }
            note(nameOf(trigger), origin, answer, SystemClock.elapsedRealtime());
        } catch (Throwable unreadable) {
            note(nameOf(trigger), "origin unreadable", answer, SystemClock.elapsedRealtime());
        }
    }

    /** Notes a start of the older Rich Video Player, which has no origin to read. */
    static void startedOlder(@Nullable Object trigger, String answer) {
        note(nameOf(trigger), OLDER_PLAYER, answer, SystemClock.elapsedRealtime());
    }

    /** Notes what Facebook's Autoplay setting answered, [chosen], and [given], what the hook gave back. Never throws. */
    static synchronized void autoplayRead(@Nullable Object chosen, @Nullable Object given) {
        try {
            String read = nameOf(chosen);
            String back = nameOf(given);
            autoplay = read.equals(back) ? read : read + ", answered " + back;
            autoplayAt = SystemClock.elapsedRealtime();
        } catch (Throwable unreadable) {
            autoplay = "unreadable";
            autoplayAt = SystemClock.elapsedRealtime();
        }
    }

    static synchronized void note(String trigger, String origin, String answer, long now) {
        seen++;
        if (!PLAYED.equals(answer)) held++;
        Start start = new Start(now, trigger, origin, answer);
        STARTS.addFirst(start);
        while (STARTS.size() > KEPT) STARTS.removeLast();
        if (isReel(origin)) {
            lastReel = start;
            reelMuting = keepsFeedMuted();
            afterReel = 0;
        } else if (lastReel != null && afterReel == 0) {
            afterReel = start.order;
        }
    }

    /** Whether a PlayerOrigin's text, "origin::subOrigin" or just "origin", is a reel's, on the Reels tab, in its viewer or in the feed. */
    static boolean isReel(@Nullable String origin) {
        if (origin == null) return false;
        int split = origin.indexOf("::");
        String main = split < 0 ? origin : origin.substring(0, split);
        String sub = split < 0 ? null : origin.substring(split + 2);
        return QualityChoice.surfaceOf(main, sub) == QualityChoice.Surface.REEL;
    }

    /** The next number in the order starts and sound asks came in. */
    static long next() {
        return ORDER.incrementAndGet();
    }

    private static boolean keepsFeedMuted() {
        try {
            return Utils.settingsReady() && Settings.KEEP_FEED_VIDEOS_MUTED.get();
        } catch (Throwable unreadable) {
            return false;
        }
    }

    /** What the last reel's sound was, or nothing before one started. */
    private static List<String> reelLines(long now) {
        Start reel = lastReel;
        List<String> lines = new ArrayList<>();
        if (reel == null) return lines;
        lines.add("Last reel: " + ago(now, reel.at) + ", " + reel.trigger + ", " + reel.origin + ", " + reel.answer
                + "; Keep feed videos muted " + (reelMuting ? "on" : "off"));
        List<FeedSound.Ask> its = new ArrayList<>();
        FeedSound.Ask before = null;
        for (FeedSound.Ask ask : FeedSound.asks()) {
            if (ask.order > reel.order) {
                if ((afterReel == 0 || ask.order < afterReel) && its.size() < REEL_ASKS_LISTED - 1) its.add(ask);
            } else if (before == null) {
                before = ask;
            }
        }
        if (before != null) its.add(before);
        if (its.isEmpty()) {
            lines.add("  Its sound: not seen, no ask for the feed's sound reached Hushfacebook");
            return lines;
        }
        FeedSound.Ask decided = its.get(0);
        lines.add("  Its sound: " + sound(decided.given) + ", "
                + (decided.by == null ? "no Hush switch set it" : "set by " + decided.by)
                + "; Facebook asked for " + sound(decided.asked) + " (" + decided.reason + ")");
        lines.add("  Sound asks for it, newest first:");
        for (FeedSound.Ask ask : its) {
            boolean after = ask.order > reel.order;
            String when = span(after ? ask.at - reel.at : reel.at - ask.at) + (after ? " after it started, " : " before it started, ");
            lines.add("    " + when + ask.reason + ": asked " + sound(ask.asked) + ", got " + sound(ask.given)
                    + (ask.by == null ? "" : ", set by " + ask.by));
        }
        return lines;
    }

    private static String sound(boolean on) {
        return on ? "on" : "muted";
    }

    static synchronized List<String> report(long now) {
        if (seen == 0 && autoplay == null) return Collections.emptyList();
        List<String> lines = new ArrayList<>();
        lines.add(autoplay == null
                ? "Facebook's Autoplay setting: not read yet"
                : "Facebook's Autoplay setting: " + autoplay + ", read " + ago(now, autoplayAt));
        lines.add("Starts asked for: " + seen + ", held by Hushfacebook: " + held);
        if (STARTS.isEmpty()) return lines;
        lines.add("Last starts, newest first:");
        for (Start start : STARTS) {
            lines.add("  " + ago(now, start.at) + ", " + start.trigger + ", " + start.origin + ", " + start.answer);
        }
        lines.addAll(reelLines(now));
        return lines;
    }

    private static String ago(long now, long at) {
        return span(now - at) + " ago";
    }

    private static String span(long ms) {
        long seconds = Math.max(0, ms) / 1000;
        if (seconds < 120) return seconds + " s";
        return (seconds / 60) + " min";
    }

    private static String nameOf(@Nullable Object value) {
        if (value == null) return "none";
        if (value instanceof Enum) return ((Enum<?>) value).name();
        return value.toString();
    }

    /** Forgets every start and the Autoplay read. For tests. */
    static synchronized void forget() {
        STARTS.clear();
        seen = 0;
        held = 0;
        autoplay = null;
        autoplayAt = 0;
        lastReel = null;
        reelMuting = false;
        afterReel = 0;
    }
}
