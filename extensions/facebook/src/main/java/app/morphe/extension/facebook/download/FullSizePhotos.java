/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.DiagnosticCategory;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Open photos at full size (#725). A photo you open loads from the address its post already has,
 * which asks Meta's CDN for a copy about as wide as the screen, however big the photo is. While the
 * switch is on, the photo page loads the biggest copy the CDN has instead ({@link WholeCopy}), with
 * Facebook's copy shown first so the page is never blank for longer than it was.
 *
 * <p>The address the page loads often doesn't lead to the biggest copy, but one of the photo's other
 * images does. The page is handed its photo right before it loads, so {@link #photo} looks through
 * them then and the load takes what it found.
 *
 * <p>The app's image decoder halves any picture past 2048 pixels on its longest side until it fits,
 * unless the request says otherwise, so {@link #room} tells the page's request how long a side to
 * let through.
 *
 * <p>Off, paused, settings that aren't ready yet, a photo with no bigger copy behind it or a failure
 * in here, and the page loads what Facebook would.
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

    /** What {@link #room} answers next. The page asks both on the main thread, in one method. */
    private static int room;

    /** The biggest copy each open photo page's photo leads to. Main thread only, as the pages are. */
    private static final Map<Object, Found> FOUND = new WeakHashMap<>();

    /** A photo, by its id, and its biggest copy. */
    private static final class Found {
        final String id;
        final WholeCopy copy;

        Found(String id, WholeCopy copy) {
            this.id = id;
            this.copy = copy;
        }
    }

    private FullSizePhotos() {
    }

    /** Whether the photo page asks {@link #shown}. The patch answers false on a build where it doesn't. */
    public static boolean inBuild() {
        return true;
    }

    /**
     * Injection point, as [page] is handed its [photo], before it loads: remembers the biggest copy
     * the photo's images lead to. Answers 1 when that's news to the page, which then has to load even
     * where Facebook's own addresses are the ones it had, else 0. Never throws.
     */
    public static int photo(@Nullable Object page, @Nullable Object photo) {
        try {
            if (page == null || !Utils.settingsReady() || !Settings.FULL_SIZE_PHOTOS.get()) return 0;
            WholeCopy copy = WholeCopy.of(photo, true);
            String id = String.valueOf(PostDetails.string(photo, PostDetails.ID));
            Found before = FOUND.get(page);
            boolean same = before != null && before.id.equals(id);
            if (copy == null || (same && copy.area() <= before.copy.area())) {
                // A photo that comes again with fewer images keeps what it had. Another photo doesn't.
                if (!same) FOUND.remove(page);
                return 0;
            }
            FOUND.put(page, new Found(id, copy));
            return 1;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return 0;
        }
    }

    /**
     * Injection point, as the photo [page] starts loading: the picture it shows until the one at
     * [address] is in. That's Facebook's own copy when {@link #shown} is about to answer a bigger
     * one, and [facebooks] otherwise. Never throws.
     */
    @Nullable
    public static Uri first(@Nullable Uri facebooks, @Nullable Uri address, @Nullable Object page) {
        return whole(address, page) == null ? facebooks : address;
    }

    /**
     * Injection point, right after {@link #first}: the address the photo [page] loads, the CDN's own
     * copy where there's a bigger one, else [facebooks]. Never throws.
     */
    @Nullable
    public static Uri shown(@Nullable Uri facebooks, @Nullable Object page) {
        room = 0;
        WholeCopy whole = whole(facebooks, page);
        if (whole == null) return facebooks;
        room = longestLetThrough(whole.width, whole.height);
        HookStatus.bound(FAMILY, HOOK);
        HookStatus.counted(FAMILY, LOADED);
        Logger.diagnosticDebug(DiagnosticCategory.DOWNLOADS, "FullSizePhotos",
            () -> "a photo opens at " + whole.width + "x" + whole.height + (whole.jpeg ? " as a JPEG" : "")
                + ", where Facebook asked for " + facebooks.getQueryParameter(PhotoSave.ASKED)
                + " of " + facebooks.getQueryParameter(PhotoSave.MOST));
        return whole.address;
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

    /**
     * The copy [page] loads in place of [address]: the biggest its photo leads to, or [address] does
     * for a page whose photo named none. Null with the switch off or when [address] is as big already.
     */
    @Nullable
    private static WholeCopy whole(@Nullable Uri address, @Nullable Object page) {
        try {
            if (address == null || !Utils.settingsReady() || !Settings.FULL_SIZE_PHOTOS.get()) return null;
            if (!WholeCopy.isWeb(address)) return null;
            Found found = FOUND.get(page);
            WholeCopy copy = found != null ? found.copy : WholeCopy.at(address.toString(), true);
            return copy == null || copy.isHeldBy(address) ? null : copy;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, HOOK, failure);
            return null;
        }
    }
}
