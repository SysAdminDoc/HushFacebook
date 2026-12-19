/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.reels;

import android.app.Activity;
import android.content.Context;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import app.morphe.extension.facebook.misc.WindowsAbove;
import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * A video opened from Saved (#404).
 *
 * <p>Tapping a video in Saved opens it in the Reels viewer, and swiping up from there brings a
 * suggested reel, not the next video you saved. The dashboard asks {@link #staysInPlayer} about
 * its channel first. The native Saved page goes straight to the viewer, where {@link #openSaved}
 * can hand the selected video to the dashboard's player instead.
 *
 * <p>Off, paused, settings that aren't ready yet or a failure in here, and Facebook opens it where
 * it would have.
 */
public final class SavedVideos {
    /** The channel Facebook gives a video opened from Saved. */
    static final String SAVED_CHANNEL = "vod_watchfeed_saved";

    /** Counted each time a saved video stays in the video player instead of opening Reels. */
    static final String KEPT = "Saved video kept in the player";

    /** The hook's name in the diagnostics report. */
    static final String HOOK = "Saved videos";

    private SavedVideos() {
    }

    interface Launcher {
        boolean play(Activity activity, Object session, String videoId);
    }

    /** Patched to read the selected video id or the first story's media id, as the viewer does. */
    public static String savedId(Object payload) {
        return null;
    }

    /** Patched to use the same activity, session and video player as the Saved dashboard. */
    public static boolean startPlayer(Activity activity, Object session, String id) {
        return false;
    }

    public static boolean openSaved(Context context, Object session, Object origin, Object payload) {
        return openSaved(context, session, origin, payload, SavedVideos::savedId, SavedVideos::startPlayer);
    }

    static boolean openSaved(Context context, Object session, Object origin, Object payload,
                             Function<Object, String> id, Launcher launcher) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (!Utils.settingsReady() || !Settings.SAVED_VIDEOS_IN_PLAYER.get() || origin == null
                    || !SavedChain.fromSaved(origin.toString()) || session == null || payload == null) return false;
            Activity screen = WindowsAbove.activityOf(context);
            if (screen == null || screen.isFinishing() || screen.isDestroyed()) return false;
            String video = id.apply(payload);
            if (video == null || video.trim().isEmpty() || !launcher.play(screen, session, video)) return false;
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, KEPT);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return false;
        }
    }

    /** Patched to call the getter the native collection row uses for its title. */
    public static String collectionName(Object row) {
        return null;
    }

    /** The save sheet builds its keys and click handlers from these models, before laying out the rows. */
    public static List<?> collections(List<?> rows) {
        return collections(rows, SavedVideos::collectionName);
    }

    static <T> List<T> collections(List<T> rows, Function<? super T, String> name) {
        try {
            if (!Utils.settingsReady() || !Settings.SAVED_COLLECTIONS_AZ.get() || rows == null || rows.size() < 2) {
                return rows;
            }
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, "Saved collections");
            // Read each name just once. Leave unlabelled slots alone and never mutate Facebook's
            // list, which is also used by the rest of the sheet and may be immutable.
            String[] labels = new String[rows.size()];
            List<Integer> named = new ArrayList<>();
            int index = 0;
            for (T row : rows) {
                String label = row == null ? null : name.apply(row);
                if (label != null && !label.trim().isEmpty()) {
                    labels[index] = label.trim();
                    named.add(index);
                }
                index++;
            }
            Collator byName = Collator.getInstance();
            byName.setStrength(Collator.SECONDARY);
            named.sort((a, b) -> byName.compare(labels[a], labels[b]));
            List<T> result = null;
            int next = 0;
            for (int slot = 0; slot < labels.length; slot++) {
                if (labels[slot] == null) continue;
                int source = named.get(next++);
                if (slot == source) continue;
                if (result == null) result = new ArrayList<>(rows);
                result.set(slot, rows.get(source));
            }
            return result == null ? rows : result;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, "Saved collections", failure);
            return rows;
        }
    }

    /**
     * Injection point, right after Facebook names the channel a video tap opens in: whether to play
     * it in the video player instead of asking on. Never throws.
     */
    public static boolean staysInPlayer(String channel) {
        try {
            HookStatus.invoked(FamilyNames.REEL_DECLUTTER);
            HookStatus.bound(FamilyNames.REEL_DECLUTTER, HOOK);
            if (!SAVED_CHANNEL.equals(channel) || !Utils.settingsReady() || !Settings.SAVED_VIDEOS_IN_PLAYER.get()) {
                return false;
            }
            HookStatus.counted(FamilyNames.REEL_DECLUTTER, KEPT);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.REEL_DECLUTTER, HOOK, failure);
            return false;
        }
    }
}
