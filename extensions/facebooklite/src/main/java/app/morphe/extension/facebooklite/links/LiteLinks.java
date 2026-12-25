/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.links;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import app.morphe.extension.facebooklite.settings.LiteSettings;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.util.Locale;

/**
 * Open links in external browser in Lite. Lite opens a tapped link in Facebook's browser, whose
 * activity the patch calls this from, right after its superclass onCreate or onNewIntent and before
 * the browser is built. With the switch on, a link to another website goes to the phone's browser.
 * Facebook's own pages, which need Facebook's browser to sign in, stay, and so does every host
 * Lite's manifest claims, so the browser intent can't come back to Lite.
 */
public final class LiteLinks {
    private static final String TAG = "morphe: LiteLinks";

    /** Facebook's hosts, a subdomain of each included, and its short links. */
    private static final String[] FACEBOOK_HOSTS = {
        "facebook.com", "fb.com", "messenger.com", "meta.com",
        "fb.watch", "fbwat.ch", "fb.me", "fb.gg", "fb.audio", "m.me",
    };

    /** How many link shims deep a link is followed. */
    private static final int MAX_SHIMS = 8;

    private LiteLinks() {
    }

    /**
     * Called from the browser activity's onCreate. True when the link went to the phone's browser:
     * Lite's browser then closes before it draws, and onCreate returns. A browser Android builds
     * again from saved state keeps its page.
     */
    public static boolean onCreate(Activity activity, Bundle state) {
        if (activity == null || state != null) return false;
        if (!redirect(activity, activity.getIntent())) return false;
        activity.finish();
        return true;
    }

    /**
     * Called from the browser activity's onNewIntent, when a link comes to the browser already open.
     * True when it went to the phone's browser: onNewIntent returns and the open page stays.
     */
    public static boolean onNewIntent(Activity activity, Intent intent) {
        return activity != null && redirect(activity, intent);
    }

    private static boolean redirect(Activity activity, Intent intent) {
        if (intent == null) return false;
        LiteSettings.attach(activity);
        if (!LiteSettings.get(LiteSettings.Toggle.LINKS_IN_BROWSER)) return false;
        Uri data = intent.getData();
        if (data == null) return false;
        String target = destination(data.toString());
        if (target == null) return false;
        try {
            Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(target))
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(view);
        } catch (RuntimeException refused) {
            // No browser, or the one that answered refused. The link stays in Lite. Only the class
            // is logged, since the exception's text quotes the link.
            Log.w(TAG, "No browser took the link (" + refused.getClass().getSimpleName() + ")");
            return false;
        }
        return true;
    }

    /**
     * The address to give the browser for [link], out of Facebook's link shim, or null when the
     * link stays in Lite: not a web link, or one of Facebook's own pages.
     */
    static String destination(String link) {
        String target = link;
        for (int depth = 0; depth < MAX_SHIMS && target != null; depth++) {
            String inner = shimTarget(target);
            if (inner == null) break;
            target = inner;
        }
        URI uri = parse(target);
        if (uri == null || !isWeb(uri) || isFacebook(uri.getHost())) return null;
        return target;
    }

    /**
     * Where a link shim leads: {@code /l.php?u=<address>} on one of Facebook's hosts, the way Lite's
     * feed wraps every outside link so Facebook sees the click. Null for anything else.
     */
    static String shimTarget(String link) {
        URI uri = parse(link);
        if (uri == null || !isWeb(uri) || !isFacebook(uri.getHost())) return null;
        if (!"/l.php".equals(uri.getRawPath())) return null;
        String query = uri.getRawQuery();
        if (query == null) return null;
        for (String pair : query.split("&")) {
            if (!pair.startsWith("u=")) continue;
            try {
                String inner = URLDecoder.decode(pair.substring(2), "UTF-8");
                URI wrapped = parse(inner);
                return wrapped != null && isWeb(wrapped) ? inner : null;
            } catch (UnsupportedEncodingException | IllegalArgumentException malformed) {
                return null;
            }
        }
        return null;
    }

    private static URI parse(String link) {
        if (link == null) return null;
        try {
            return new URI(link);
        } catch (URISyntaxException malformed) {
            return null;
        }
    }

    private static boolean isWeb(URI uri) {
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null) return false;
        String lower = scheme.toLowerCase(Locale.ROOT);
        return "https".equals(lower) || "http".equals(lower);
    }

    private static boolean isFacebook(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) lower = lower.substring(0, lower.length() - 1);
        for (String own : FACEBOOK_HOSTS) {
            if (lower.equals(own) || lower.endsWith("." + own)) return true;
        }
        return false;
    }
}
