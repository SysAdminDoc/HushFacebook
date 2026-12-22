/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.download;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.regex.Pattern;

/**
 * The biggest copy of a photo Meta's CDN says it has, and the address that gets it (#725).
 *
 * <p>A photo's four images don't all lead to the same picture. Read 2026-12-22 on Facebook 591, one
 * photo's {@code imageHigh} was a newer AVIF address that goes up to 1080x2341, while its
 * {@code imageMedium} and {@code imageLow} still carried the older address, which goes up to the
 * 2580x5592 original. So every image is asked how far it goes, and the furthest one wins.
 *
 * <p>The two kinds of address take the size asked for, their {@code ctp}, differently:
 * <ul>
 * <li>The older one ({@code ctp=s810x810}) answers with the whole picture, as a JPEG, once its
 * {@code ctp} is gone. The app's address modifier leaves such an address alone, where it would shrink
 * one that names a size back to the screen's.
 * <li>The newer one ({@code ctp=d2_q65_s960x960}) answers an error without its {@code ctp}, and one
 * for any size off the CDN's own list, so Facebook's modifier picks the size
 * ({@link PhotoSave#resized}).
 * </ul>
 *
 * <p>An address whose {@code stp} cuts a part out of the picture, as a profile's photo grid asks for,
 * goes only as far as that part and is never taken.
 */
final class WholeCopy {
    /** The size at the front of the older address's {@code ctp}. */
    private static final Pattern OLDER = Pattern.compile("^[sp]\\d+x\\d+");
    /** A cut in an {@code stp} or {@code ctp}: its left, top, width and height. */
    private static final Pattern CUT = Pattern.compile("(?:^|_)c\\d+\\.\\d+\\.\\d+\\.\\d+");

    final Uri address;
    final int width;
    final int height;
    /** Whether it comes as a JPEG, which every Android reads, where the newer kind comes as AVIF. */
    final boolean jpeg;

    private WholeCopy(Uri address, int[] size, boolean jpeg) {
        this.address = address;
        this.width = size[0];
        this.height = size[1];
        this.jpeg = jpeg;
    }

    long area() {
        return (long) width * height;
    }

    /**
     * The biggest copy any of [photo]'s images leads to, or null when none says how far it goes. With
     * [avif] false only one that comes as a JPEG counts. Of two the same size the older kind goes,
     * since nothing shrinks it on the way.
     */
    @Nullable
    static WholeCopy of(@Nullable Object photo, boolean avif) {
        if (!PostDetails.isLiveTree(photo)) return null;
        WholeCopy best = null;
        for (int field : PhotoSave.IMAGES) {
            WholeCopy copy = at(PostDetails.string(PostDetails.tree(photo, field), PhotoSave.URI), avif);
            if (copy == null) continue;
            if (best == null || copy.area() > best.area() || (copy.area() == best.area() && copy.jpeg && !best.jpeg)) best = copy;
        }
        return best;
    }

    /** The biggest copy [address] leads to, or null when it doesn't say how far it goes or shows only a part. */
    @Nullable
    static WholeCopy at(@Nullable String address, boolean avif) {
        if (address == null || address.isEmpty()) return null;
        Uri uri = Uri.parse(address);
        if (!isWeb(uri) || isCut(uri)) return null;
        int[] most = PhotoSave.size(uri.getQueryParameter(PhotoSave.MOST), PhotoSave.MOST_SIZE);
        if (most == null) return null;
        String stp = uri.getQueryParameter("stp");
        boolean jpeg = stp != null && stp.contains("dst-jpg");
        String asked = uri.getQueryParameter(PhotoSave.ASKED);
        if (asked != null && OLDER.matcher(asked).find()) {
            return jpeg || avif ? new WholeCopy(without(uri, PhotoSave.ASKED), most, jpeg) : null;
        }
        if (asked == null) return jpeg ? new WholeCopy(uri, most, true) : null;
        if (!avif) return null;
        String resized = PhotoSave.resized(address);
        int[] got = resized == null ? null : PhotoSave.askedDimensions(resized);
        // It can't come bigger than its most, whatever box the modifier fits it in.
        return got == null ? null : new WholeCopy(Uri.parse(resized),
                new int[] {Math.min(got[0], most[0]), Math.min(got[1], most[1])}, false);
    }

    /** Whether [address] already asks for all of this copy, so loading it instead would bring nothing. */
    boolean isHeldBy(Uri address) {
        if (this.address.equals(address)) return true;
        if (isCut(address)) return false;
        int[] most = PhotoSave.size(address.getQueryParameter(PhotoSave.MOST), PhotoSave.MOST_SIZE);
        int[] asked = PhotoSave.askedDimensions(address.toString());
        if (asked == null) asked = most;
        if (asked == null) return false;
        if (most != null) asked = new int[] {Math.min(asked[0], most[0]), Math.min(asked[1], most[1])};
        return asked[0] >= width && asked[1] >= height;
    }

    /** Whether [address] is one a server answers, so its query can be read. */
    static boolean isWeb(Uri address) {
        return address.isHierarchical() && ("https".equals(address.getScheme()) || "http".equals(address.getScheme()));
    }

    private static boolean isCut(Uri address) {
        for (String parameter : new String[] {"stp", PhotoSave.ASKED}) {
            String value = address.getQueryParameter(parameter);
            if (value != null && CUT.matcher(value).find()) return true;
        }
        return false;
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
