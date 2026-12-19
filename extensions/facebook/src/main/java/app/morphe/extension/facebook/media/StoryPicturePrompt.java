/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.media;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A tap on a profile picture whose stories Video stories wait for a tap held (#651). Facebook opens a
 * profile's stories straight from its picture while one of them is unseen, and shows its prompt (view
 * the story or the profile picture) once they're all seen. A video story that waits for a tap never
 * plays, so it never counts as seen, and every tap on the picture opened that story again: the
 * picture couldn't be reached.
 *
 * <p>So the stories a picture opens are followed for a moment: when the first one is a video held for
 * a tap, the next tap on that picture shows Facebook's prompt instead, and the story stays unseen,
 * since nothing here marks a story seen (the owner would see a view). Playing the held video takes
 * the prompt back off, as Facebook would once that story is seen, and the next held video puts it on
 * again. Off, paused, before the settings are ready, or for a profile whose stories weren't held, the
 * picture does what Facebook does.
 */
public final class StoryPicturePrompt {
    /** The hook's name in the diagnostics report. */
    static final String HOOK = "profile picture prompt";
    /** Counted each time the prompt shows in place of a held story. */
    static final String PROMPTED = "Profile picture prompt shown over a held video story";
    /** How soon after a picture opens its stories the first one has to be held to count as its. */
    static final long OPEN_WINDOW_MS = 5_000;
    /** How many profiles are followed. Past that, the one tapped longest ago is dropped. */
    static final int OWNERS = 64;
    private static final String FAMILY = FamilyNames.TAP_TO_PLAY;

    /** A profile whose stories a picture opened: the player its held story waits on, if it's waiting. */
    private static final class Opened {
        WeakReference<Object> player = new WeakReference<>(null);
        boolean waiting;
    }

    private static final Object LOCK = new Object();
    private static final Map<String, Opened> owners = new LinkedHashMap<String, Opened>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Opened> eldest) {
            return size() > OWNERS;
        }
    };
    @Nullable private static String opening;
    private static long openedAt;
    private static volatile boolean logged;

    private StoryPicturePrompt() {
    }

    /** Whether Video stories wait for a tap is on and ready. */
    private static boolean on() {
        return Utils.settingsReady() && Settings.TAP_TO_PLAY_STORIES.get();
    }

    /**
     * The hook where a tap on a profile's ringed picture picks between opening its stories and the
     * prompt, handed the profile's id, the picture's ring and the ring Facebook shows the prompt for
     * (its stories all seen). Answers the ring the tap goes by: the seen one for a profile whose
     * stories this picture opened last time with a video held for a tap that never played, else the
     * picture's own.
     */
    @Nullable
    public static Object pictureRing(@Nullable String owner, @Nullable Object ring, @Nullable Object seen) {
        try {
            HookStatus.invoked(FAMILY);
            HookStatus.bound(FAMILY, HOOK);
            return seen != null && ring != seen && prompt(owner) ? seen : ring;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return ring;
        }
    }

    /** Whether a tap on [owner]'s picture shows the prompt in place of its held story. */
    static boolean prompt(@Nullable String owner) {
        try {
            if (owner == null || !on()) return false;
            boolean held;
            synchronized (LOCK) {
                Opened opened = owners.get(owner);
                held = opened != null && opened.waiting;
            }
            if (!held) return false;
            HookStatus.counted(FAMILY, PROMPTED);
            if (!logged) {
                logged = true;
                Logger.printDebug(() -> "Video stories wait for a tap: a profile picture shows its prompt over a held story");
            }
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return false;
        }
    }

    /** The native profile header opens stories by bucket id without consulting a ring. */
    public static boolean headerPrompt(@Nullable String bucket) {
        HookStatus.invoked(FAMILY);
        HookStatus.bound(FAMILY, HOOK);
        if (!prompt(bucket)) {
            opened(bucket);
            return false;
        }
        // View story in the menu can create a new player without another header tap. Keep the
        // previous player until a new hold arrives, in case the user only looked at the picture.
        synchronized (LOCK) {
            opening = bucket;
            openedAt = SystemClock.uptimeMillis();
        }
        return true;
    }

    /** The hook where a tap on [owner]'s picture opens its stories. */
    public static void opened(@Nullable String owner) {
        openedAt(owner, SystemClock.uptimeMillis());
    }

    static void openedAt(@Nullable String owner, long now) {
        try {
            if (owner == null || !on()) return;
            synchronized (LOCK) {
                opening = owner;
                openedAt = now;
                owners.put(owner, new Opened());
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
        }
    }

    /**
     * From Video stories wait for a tap, as it holds [player]'s story: the first story of the stories
     * a picture just opened, or a later one on the player that profile's story waited on.
     */
    static void held(Object player, long now) {
        synchronized (LOCK) {
            String owner = opening;
            if (owner != null && now >= openedAt && now - openedAt <= OPEN_WINDOW_MS) {
                opening = null;
                Opened opened = owners.get(owner);
                if (opened != null) {
                    opened.player = new WeakReference<>(player);
                    opened.waiting = true;
                }
                return;
            }
            for (Opened opened : owners.values()) {
                if (opened.player.get() == player) opened.waiting = true;
            }
        }
    }

    /** From Video stories wait for a tap, as [player]'s held story plays after a tap of its own. */
    static void played(Object player) {
        synchronized (LOCK) {
            for (Opened opened : owners.values()) {
                if (opened.player.get() == player) opened.waiting = false;
            }
        }
    }

    /** Forgets every profile followed. Tests only. */
    static void forget() {
        synchronized (LOCK) {
            owners.clear();
            opening = null;
            openedAt = 0;
        }
        logged = false;
    }
}
