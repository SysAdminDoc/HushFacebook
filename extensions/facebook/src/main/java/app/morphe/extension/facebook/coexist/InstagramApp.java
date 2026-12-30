/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.coexist;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;

/**
 * Opens the Instagram links Facebook sends to Instagram in the Instagram app the person uses (#679).
 *
 * <p>Facebook opens an Instagram profile, post or story link in Instagram's own package,
 * {@code com.instagram.android}: a profile from a story by {@code instagram://user?username=} aimed
 * at that package (588 {@code LX/0Kxh}), the story viewer's profile link as
 * {@code https://instagram.com/_u/} (588 {@code LX/0azn}), a story's Open in Instagram as
 * Instagram's own launch intent with the link as its data (591 {@code LX/03qc}), and feed links as
 * instagram.com addresses. A patched or cloned Instagram under another package never gets them,
 * even when Android opens instagram.com links in it. Those launches go out through different
 * intent scopes (the story's Open in Instagram through the external intent handler's, which never
 * reaches the family filter), and every scope's activity resolver asks {@link #open} before
 * anything else. For an Instagram link it answers an intent for the Instagram picked under Links and
 * sharing, or with no pick for the app Android opens instagram.com links in, when either is an app
 * other than Instagram's own and other than a browser. The intent carries the link and nothing else,
 * like {@link FamilyLinkHandoff}'s: no extras, no clip data, no permissions. Anything else, Instagram's
 * own app as the pick, a pick that can't take the link, a paused or cold start and any error leave
 * the launch to Facebook, which opens Instagram's own app as before. Nothing goes to Meta: the link
 * opens in an app on the phone.
 */
@SuppressWarnings("unused")
public final class InstagramApp {
    private InstagramApp() {
    }

    /** Instagram's own package, where Facebook sends every Instagram link. */
    public static final String OFFICIAL = FamilyLinkHandoff.INSTAGRAM;

    /** Instagram's own link scheme, which Facebook opens profiles with. */
    static final String SCHEME = "instagram";

    /** Instagram's address, what Android is asked about to learn which apps take Instagram links. */
    static final Uri INSTAGRAM_WEB = Uri.parse("https://www.instagram.com/");

    /** An address no Instagram claims: an app that takes it too is a browser, not an Instagram. */
    static final Uri ANY_WEB = Uri.parse("https://example.com/");

    /** Counted each time an Instagram link opens in an app other than Instagram's own. */
    static final String OPENED = "Instagram link opened in the picked app";

    /** Counted each time the picked app has no activity for the link, so Facebook opens it. */
    static final String CANT_OPEN = "Instagram link the picked app can't open";

    private static final String PICKS = "Instagram link pick";

    /** An Instagram username: letters, digits, dots and underscores, 30 at most. */
    private static final Pattern USERNAME = Pattern.compile("[A-Za-z0-9._]{1,30}");

    /**
     * The hook, first thing in every one of Facebook's intent scopes' activity resolvers:
     * {@code intent} is the launch Facebook asks about, from {@code context}. The intent to start
     * instead, or null to leave it to Facebook. It runs for every activity Facebook starts, so
     * anything that isn't an Instagram link is turned away before any lookup.
     */
    @Nullable
    public static Intent open(@Nullable Context context, @Nullable Intent intent) {
        try {
            if (context == null || intent == null) return null;
            Uri link = intent.getData();
            if (link == null || !opensALink(intent) || !forInstagram(intent, link)) return null;
            HookStatus.invoked(FamilyNames.RESTORE_TRUST);
            HookStatus.bound(FamilyNames.RESTORE_TRUST, PICKS);
            if (!Utils.settingsReady() || HushfacebookPause.isPaused()) return null;
            PackageManager packages = context.getPackageManager();
            String self = context.getPackageName();
            String app = choose(Settings.INSTAGRAM_APP.get(), androidsPick(packages), apps(packages, self), self);
            if (app == null) {
                Logger.printDebug(() -> "Instagram link: left to Facebook, which opens " + OFFICIAL);
                return null;
            }
            Intent handoff = handoff(packages, app, link);
            if (handoff == null) {
                HookStatus.counted(FamilyNames.RESTORE_TRUST, CANT_OPEN);
                Logger.printDebug(() -> "Instagram link: " + app + " can't open it, so Facebook opens " + OFFICIAL);
                return null;
            }
            handoff.addFlags(intent.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
            HookStatus.counted(FamilyNames.RESTORE_TRUST, OPENED);
            Logger.printDebug(() -> "Instagram link: opening in " + app);
            return handoff;
        } catch (Throwable failure) {
            // Fail closed: Facebook's own launch stands.
            HookStatus.threw(FamilyNames.RESTORE_TRUST, PICKS, failure);
            return null;
        }
    }

    /**
     * Whether {@code intent} opens its link: a view, or Instagram's own launch intent with the link
     * as its data, which is how a story's Open in Instagram sends it (591 {@code LX/03qc}). A share,
     * or a launch of any other app, isn't a link to open.
     */
    static boolean opensALink(Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) return true;
        return Intent.ACTION_MAIN.equals(action) && OFFICIAL.equals(target(intent));
    }

    /** The package {@code intent} is aimed at, by its component first, or null when Android picks. */
    @Nullable
    static String target(Intent intent) {
        if (intent.getComponent() != null) return intent.getComponent().getPackageName();
        return intent.getPackage();
    }

    /**
     * Whether Facebook is opening an Instagram link: any link aimed at Instagram's own package, or,
     * aimed at no app, an instagram.com or instagr.am address or an instagram:// link. A link aimed
     * at any other app, Facebook's own browser or its Instagram account pages included, stays there.
     */
    static boolean forInstagram(Intent intent, Uri link) {
        String target = target(intent);
        if (target != null) return OFFICIAL.equals(target);
        String scheme = link.getScheme();
        if (SCHEME.equalsIgnoreCase(scheme)) return true;
        boolean web = "https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme);
        return web && OFFICIAL.equals(FamilyLinkHandoff.appFor(link.getHost()));
    }

    /**
     * The app Instagram links go to, or null for Instagram's own, which Facebook opens anyway.
     * {@code picked} is the setting, empty for the app Android picks; {@code android} is the app
     * Android opens instagram.com links in, or null with no default; {@code takers} are the apps
     * that take instagram.com links, browsers left out. A pick that's installed and takes them wins,
     * then Android's, unless either is Instagram's own or Facebook itself ({@code self}).
     */
    @Nullable
    static String choose(@Nullable String picked, @Nullable String android, List<String> takers, String self) {
        String chosen = picked == null ? "" : picked.trim();
        if (OFFICIAL.equals(chosen)) return null;
        if (!chosen.isEmpty() && !chosen.equals(self) && takers.contains(chosen)) return chosen;
        if (android == null || OFFICIAL.equals(android) || android.equals(self) || !takers.contains(android)) return null;
        return android;
    }

    /**
     * The app Android opens instagram.com links in, or null. With no default Android answers its own
     * chooser, which takes no Instagram links, so {@link #choose} passes over it.
     */
    @Nullable
    static String androidsPick(PackageManager packages) {
        ResolveInfo pick = packages.resolveActivity(view(INSTAGRAM_WEB), PackageManager.MATCH_DEFAULT_ONLY);
        return pick == null || pick.activityInfo == null ? null : pick.activityInfo.packageName;
    }

    /**
     * How the list asks Android for every app that takes instagram.com links. Never with
     * {@code MATCH_DEFAULT_ONLY}: since Android 12 a browsable web query with it answers only the apps
     * approved for that address, plus browsers, so an Instagram whose Open supported links is off, and
     * every clone (Android never verifies one), went missing and the list stayed empty on the S22
     * (#679). {@code MATCH_ALL} asks Android not to filter; each app found is then asked by its package,
     * which Android answers without that filter.
     */
    static final int EVERY_TAKER = PackageManager.MATCH_ALL;

    /**
     * The installed apps that take instagram.com links, browsers and Facebook ({@code self}) left
     * out: Instagram's own first, then the rest in Android's order.
     */
    static List<String> apps(PackageManager packages, String self) {
        List<ResolveInfo> takers = packages.queryIntentActivities(view(INSTAGRAM_WEB), EVERY_TAKER);
        if (takers == null) return Collections.emptyList();
        Set<String> found = new LinkedHashSet<>();
        for (ResolveInfo taker : takers) {
            String app = taker.activityInfo == null ? null : taker.activityInfo.packageName;
            if (app == null || app.equals(self) || found.contains(app)) continue;
            // A browser takes every address; an Instagram takes only its own.
            if (opens(packages, app, INSTAGRAM_WEB) != null && opens(packages, app, ANY_WEB) == null) found.add(app);
        }
        List<String> apps = new ArrayList<>(found);
        if (apps.remove(OFFICIAL)) apps.add(0, OFFICIAL);
        return apps;
    }

    /** The settings list's apps, by package, for this phone. */
    public static List<String> installed(Context context) {
        return apps(context.getPackageManager(), context.getPackageName());
    }

    /** What the settings list calls {@code app}: its name and its package, since a clone keeps Instagram's name. */
    public static String label(PackageManager packages, String app) {
        CharSequence name = null;
        try {
            ApplicationInfo info = packages.getApplicationInfo(app, 0);
            name = info.loadLabel(packages);
        } catch (PackageManager.NameNotFoundException gone) {
            // Shown by its package alone.
        }
        String shown = name == null ? "" : name.toString().trim();
        return shown.isEmpty() || shown.equals(app) ? app : shown + " (" + app + ")";
    }

    /**
     * The link-only intent opening {@code link} in {@code app}, or null when it has no activity for
     * it. An instagram://user link {@code app} doesn't take goes as that profile's instagram.com address.
     */
    @Nullable
    static Intent handoff(PackageManager packages, String app, Uri link) {
        List<Uri> tries = new ArrayList<>(2);
        tries.add(link);
        Uri profile = webProfile(link);
        if (profile != null) tries.add(profile);
        for (Uri address : tries) {
            ActivityInfo activity = opens(packages, app, address);
            if (activity == null) continue;
            Intent handoff = view(address);
            handoff.setClassName(activity.packageName, activity.name);
            return handoff;
        }
        return null;
    }

    /** The instagram.com address of an instagram://user?username= link's profile, or null. */
    @Nullable
    static Uri webProfile(Uri link) {
        if (!SCHEME.equalsIgnoreCase(link.getScheme()) || !"user".equalsIgnoreCase(link.getHost())) return null;
        String name = link.getQueryParameter("username");
        if (name == null || !USERNAME.matcher(name).matches()) return null;
        // The pattern leaves nothing to escape.
        return Uri.parse("https://www.instagram.com/" + name + "/");
    }

    /** {@code app}'s exported activity that takes {@code address} from a browser, or null. */
    @Nullable
    private static ActivityInfo opens(PackageManager packages, String app, Uri address) {
        Intent probe = view(address);
        probe.setPackage(app);
        List<ResolveInfo> takers = packages.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY);
        if (takers == null) return null;
        for (ResolveInfo taker : takers) {
            ActivityInfo activity = taker.activityInfo;
            if (activity != null && app.equals(activity.packageName) && activity.name != null && activity.exported) return activity;
        }
        return null;
    }

    private static Intent view(Uri address) {
        Intent intent = new Intent(Intent.ACTION_VIEW, address);
        intent.addCategory(Intent.CATEGORY_BROWSABLE);
        return intent;
    }
}
