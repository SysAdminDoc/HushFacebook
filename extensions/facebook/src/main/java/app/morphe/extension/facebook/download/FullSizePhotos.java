/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Open photos at full size (#725). A photo you open loads from the address its post already has,
 * which asks Meta's CDN for a copy about as wide as the screen, however big the photo is. The same
 * address says how big the CDN's own copy is. While the switch is on, the photo page loads that one
 * instead, with Facebook's copy shown first so the page is never blank for longer than it was.
 *
 * <p>The full copy's address is Facebook's without its {@code ctp}, the size asked for. The CDN
 * answers any size that isn't on its own short list with an error, and one with no size at all with
 * the whole picture. The app's address modifier also leaves such an address alone, where it would
 * shrink one that names a size back to the screen's.
 *
 * <p>The app's image decoder halves any picture past 2048 pixels on its longest side until it fits,
 * unless the request says otherwise, so {@link #room} tells the page's request how long a side to
 * let through.
 *
 * <p>Off, paused, settings that aren't ready yet, an address with no bigger copy behind it or a
 * failure in here, and the page loads what Facebook would.
 */
public final class FullSizePhotos {
    /**
     * The side of the biggest square let through whole. A decoded photo takes four bytes a pixel and
     * Android refuses to draw one past 100 MB: this one is 64 MB. A photo with more pixels than that
     * is halved until its longest side fits this.
     */
    static final int SIDE = 4096;

    /** Counted for each photo page that loads the CDN's own copy. */
    static final String LOADED = "photos opened at full size";

    private static final String FAMILY = FamilyNames.PHOTO_DOWNLOAD;
    private static final String HOOK = "photo page";

    /** The size an address asks for when it only scales the picture, with no part of it cut away. */
    private static final Pattern SCALED = Pattern.compile("^[sp](\\d+)x(\\d+)");

    /** What {@link #room} answers next. The page asks both on the main thread, in one method. */
    private static int room;

    private FullSizePhotos() {
    }

    /** Whether the photo page asks {@link #shown}. The patch answers false on a build where it doesn't. */
    public static boolean inBuild() {
        return true;
    }

    /**
     * Injection point, as the photo page starts loading: the picture it shows until the one at
     * [address] is in. That's Facebook's own copy when {@link #shown} is about to answer a bigger
     * one, and [facebooks] otherwise. Never throws.
     */
    @Nullable
    public static Uri first(@Nullable Uri facebooks, @Nullable Uri address) {
        return full(address) == null ? facebooks : address;
    }

    /**
     * Injection point, right after {@link #first}: the address the photo page loads, the CDN's own
     * copy where there's a bigger one, else [facebooks]. Never throws.
     */
    @Nullable
    public static Uri shown(@Nullable Uri facebooks) {
        room = 0;
        Uri full = full(facebooks);
        if (full == null) return facebooks;
        int[] most = size(full, PhotoSave.MOST, PhotoSave.MOST_SIZE);
        room = longestLetThrough(most[0], most[1]);
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, LOADED);
        Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, "FullSizePhotos",
            () -> "a photo opens at " + most[0] + "x" + most[1] + ", where Facebook asked for "
                + facebooks.getQueryParameter(PhotoSave.ASKED));
        return full;
    }

    /**
     * Injection point, as the photo page puts its request together: the longest side the decoder may
     * keep, or 0 to leave the request as Facebook made it.
     */
    public static int room() {
        int answer = room;
        room = 0;
        return answer;
    }

    /** The longest side let through whole for a photo of [width] by [height]. */
    static int longestLetThrough(int width, int height) {
        return (long) width * height <= (long) SIDE * SIDE ? Math.max(width, height) : SIDE;
    }

    /** The address of the CDN's own copy of [address]'s photo when it's the bigger one and the switch is on, else null. */
    @Nullable
    private static Uri full(@Nullable Uri address) {
        try {
            if (address == null || !Utils.settingsReady() || !Settings.FULL_SIZE_PHOTOS.get()) return null;
            if (!address.isHierarchical()) return null;
            int[] most = size(address, PhotoSave.MOST, PhotoSave.MOST_SIZE);
            int[] asked = size(address, PhotoSave.ASKED, SCALED);
            if (most == null || asked == null || (asked[0] >= most[0] && asked[1] >= most[1])) return null;
            return without(address, PhotoSave.ASKED);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return null;
        }
    }

    @Nullable
    private static int[] size(Uri address, String parameter, Pattern pattern) {
        return PhotoSave.size(address.getQueryParameter(parameter), pattern);
    }

    /** [address] with [parameter] gone and every other one left as it's written. */
    private static Uri without(Uri address, String parameter) {
        StringBuilder kept = new StringBuilder();
        for (String pair : address.getEncodedQuery().split("&")) {
            if (pair.startsWith(parameter + "=")) continue;
            if (kept.length() > 0) kept.append('&');
            kept.append(pair);
        }
        return address.buildUpon().encodedQuery(kept.toString()).build();
    }
}
