/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * GmsCore support's answers to Play services' availability check, to androidx Credential
 * Manager's framework provider and to Facebook's push receiver. The patch points every Play services name at the MicroG its option
 * picked, so the check passes only while that MicroG is installed. Without it Facebook carries on
 * the way it does on a phone with no Play services at all, instead of going on to ask the package
 * manager for MicroG's version, which closed the signed-out login screen.
 */
public final class GmsCore {
    /**
     * Morphe MicroG's vendor, MicroG 8 and newer, which installs beside microG-RE instead of updating
     * it (#782). The patch leaves Hushfacebook's own classes alone, so these stay as written.
     */
    static final String MORPHE_VENDOR = "app.morphe";
    /** microG-RE's vendor, MicroG 7 and older. */
    static final String MICROG_RE_VENDOR = "app.revanced";
    /** Morphe MicroG's package. */
    static final String MORPHE_PACKAGE = MORPHE_VENDOR + ".android.gms";
    /** microG-RE's package. */
    static final String MICROG_RE_PACKAGE = MICROG_RE_VENDOR + ".android.gms";
    /** Cloud Messaging's send permission after the vendor, the one a push sender has to hold. */
    static final String SEND_PERMISSION = ".android.c2dm.permission.SEND";
    /** Play services' ConnectionResult.SUCCESS. */
    static final int SUCCESS = 0;
    /** Play services' ConnectionResult.SERVICE_MISSING. */
    static final int SERVICE_MISSING = 1;

    /** Where Facebook's Firebase client keeps its push registrations, each under a key holding {@link #TOKEN_KEY}. */
    static final String TOKEN_STORE = "com.google.android.gms.appid";
    static final String TOKEN_KEY = "|T|";
    /** Our own note of the MicroG those registrations came from. */
    static final String OWN_STORE = "hushfacebook_microg";
    /** That MicroG's package and when it was installed. An update in place leaves both as they were. */
    static final String ISSUER = "issuer";
    /** How often a registration from an earlier MicroG was dropped, for the report. */
    static final String RENEWED = "renewed";

    /** Stands in for the patch's MicroG choice in tests. */
    @Nullable
    static volatile String vendorForTests;

    private GmsCore() {
    }

    /**
     * The vendor of the MicroG this build talks to: Morphe MicroG's as built. GmsCore support
     * rewrites this text to the vendor its MicroG option picked, so it has to stay a single
     * {@code return} of a literal.
     */
    public static String vendor() {
        return "app.morphe";
    }

    private static String chosenVendor() {
        String forced = vendorForTests;
        return forced != null ? forced : vendor();
    }

    /** The package of the MicroG this build talks to. */
    static String microG() {
        return chosenVendor() + ".android.gms";
    }

    /** That MicroG's name, the one Manager's MicroG option lists. */
    static String microGName() {
        return MORPHE_VENDOR.equals(chosenVendor()) ? "Morphe MicroG (MicroG 8)" : "microG-RE (MicroG 7)";
    }

    /** The name of the MicroG this build talks to, as Manager's MicroG option lists it. */
    public static String name() {
        return microGName();
    }

    /** Whether the phone has the MicroG this build talks to, which push notifications go through. */
    public static boolean present(Context context) {
        return installed(context, microG());
    }

    /**
     * The name of the other MicroG when the phone has that one instead, or null. 0.30.0 moved the
     * default to Morphe MicroG (#782), so a phone that kept microG-RE and patched again with the
     * default has the wrong one.
     */
    @Nullable
    public static String otherPresent(Context context) {
        boolean morphe = MORPHE_VENDOR.equals(chosenVendor());
        if (!installed(context, morphe ? MICROG_RE_PACKAGE : MORPHE_PACKAGE)) return null;
        return morphe ? "microG-RE (MicroG 7)" : "Morphe MicroG (MicroG 8)";
    }

    private static boolean installed(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    /** Runs in place of Play services' availability check: success with this build's MicroG, missing without. */
    public static int availability(Context context) {
        return installed(context, microG()) ? SUCCESS : SERVICE_MISSING;
    }

    /**
     * Runs first in androidx Credential Manager's framework provider. True while this build's MicroG
     * is installed: the provider then answers unavailable, because Android hands Google's requests to
     * Google's own Play services, and androidx falls back to the Play services provider the patch
     * points at MicroG. False without it, so the provider answers for itself and a password manager
     * can still offer a saved login. The provider is handed no Context, so this reads the
     * application's, and answers false before the application has set it.
     */
    public static boolean signsInThroughMicroG() {
        return Utils.settingsReady() && availability(Utils.getContext()) == SUCCESS;
    }

    /**
     * Runs in Facebook's push receiver right before it compares the certificate of the app that
     * owns Cloud Messaging's send permission with Google's own two. The patch renames that
     * permission to this build's MicroG's, so the owner is MicroG, its certificate is never
     * Google's, and every push MicroG delivered was dropped (#801). True when that permission
     * belongs to this build's MicroG package and only apps signed like it can hold it: Android
     * then let the push in only from MicroG, and it goes on to the Firebase receiver the way Play
     * services' does. False otherwise, and Facebook's own check decides as before.
     */
    public static boolean trustsPush(@Nullable Context context) {
        if (context == null) return false;
        try {
            PermissionInfo send = context.getPackageManager().getPermissionInfo(chosenVendor() + SEND_PERMISSION, 0);
            return microG().equals(send.packageName)
                    && (send.protectionLevel & PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_SIGNATURE;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    /** Called once per Facebook start with GmsCore support in the build. Reads two small files, on a worker. */
    public static void onFacebookStart(Context context) {
        Utils.runOnBackgroundThread(() -> renewPushToken(context));
    }

    /**
     * Drops the push registrations Facebook saved when they came from another MicroG than the one
     * the phone has now. Firebase hands a saved registration out again for seven days, or until
     * Facebook itself is updated, and never looks at who issued it. So after MicroG was uninstalled
     * and installed again, or the build moved to the other MicroG, pushes went to a registration
     * nobody listens to and none arrived for up to a week. With nothing saved, Firebase asks this
     * MicroG for a new one the next time it starts or is asked. The first start with this in the
     * build does it once too, since nothing says which MicroG the saved one came from.
     */
    static void renewPushToken(Context context) {
        try {
            PackageInfo microG = context.getPackageManager().getPackageInfo(microG(), 0);
            String issuer = microG.packageName + " " + microG.firstInstallTime;
            SharedPreferences own = context.getSharedPreferences(OWN_STORE, Context.MODE_PRIVATE);
            if (issuer.equals(own.getString(ISSUER, null))) return;
            SharedPreferences saved = context.getSharedPreferences(TOKEN_STORE, Context.MODE_PRIVATE);
            SharedPreferences.Editor without = saved.edit();
            int dropped = 0;
            for (String key : saved.getAll().keySet()) {
                if (!key.contains(TOKEN_KEY)) continue;
                without.remove(key);
                dropped++;
            }
            // Noted only once they're gone, so a start cut short here does it again.
            if (dropped > 0 && !without.commit()) return;
            SharedPreferences.Editor note = own.edit().putString(ISSUER, issuer);
            if (dropped > 0) note.putInt(RENEWED, own.getInt(RENEWED, 0) + 1);
            note.apply();
            int count = dropped;
            Logger.printDebug(() -> "GmsCore: another MicroG than before, dropped " + count + " saved push registrations");
        } catch (PackageManager.NameNotFoundException missing) {
            // No MicroG to ask for a new one. The one installed later is another one, so it's done then.
        } catch (RuntimeException ex) {
            Logger.printException(() -> "GmsCore: could not renew the push registration", ex);
        }
    }

    /** What the report adds after an installed MicroG: how often a push registration was renewed for it. */
    private static String renewed(Context context) {
        try {
            int times = context.getSharedPreferences(OWN_STORE, Context.MODE_PRIVATE).getInt(RENEWED, 0);
            return times == 0 ? "" : ", push registration renewed after a MicroG change: " + times;
        } catch (RuntimeException unreadable) {
            return "";
        }
    }

    /**
     * The diagnostic report's readiness line: which MicroG this build talks to, whether the phone has
     * it, and what to install when it doesn't. The two install side by side and a build answers to
     * one of them, so a phone with only the other one is also told it can patch again for that one.
     */
    public static String readiness(@Nullable Context context) {
        String name = microGName();
        String line = "talks to " + name + ", " + microG();
        if (context == null) return line;
        if (installed(context, microG())) return line + ", installed" + renewed(context);
        line += ", not installed: install " + name + " for push notifications";
        String other = otherPresent(context);
        if (other == null) return line;
        return line + ", or patch again with GmsCore support's MicroG option on " + other + ", which this phone has";
    }
}
