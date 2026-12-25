/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.LogBufferManager;

/**
 * Which of Facebook's web addresses Android sends to this app, read for this app alone.
 *
 * <p>Android verifies an app's web links against the signing key the site names, so a re-signed
 * Facebook loses Meta's verification and facebook.com links can stop opening in it (Morphe Manager
 * #1028). From Android 12 a person can select the addresses for the app in its Open by default
 * page, and Android says which are selected. That sends the links here again without making the
 * build verified. Android 11 says nothing about it, so there the row only opens the app's page.
 */
final class SupportedLinks {
    enum State { VERIFIED, SELECTED, SOME, NONE, DISABLED, UNKNOWN, NOT_REPORTED }

    /**
     * Meta App Manager, which comes on many phones (#30). Android verifies it for facebook.com with
     * Meta's key, and while it holds an address Android won't let a person select that address for
     * another app: the switch on this app's Open by default page turns itself back off. Facebook's
     * manifest queries it by name, so this app can see whether it's there.
     */
    static final String APP_MANAGER = "com.facebook.appmanager";

    /**
     * Messenger, verified for facebook.com, www.facebook.com, m.me and www.m.me (#78). Messenger
     * 582's manifest also lists fb.me and www.fb.me (paths /msg), but only in a filter without
     * autoVerify, so Android never verifies Messenger for them and they stay this app's to select.
     */
    static final String MESSENGER = "com.facebook.orca";

    /** Instagram, verified for facebook.com, www.facebook.com and m.facebook.com (#78). */
    static final String INSTAGRAM = "com.instagram.android";

    /**
     * Meta's apps that Android verifies for some of Facebook's addresses with Meta's key. While one
     * holds an address, its switch on this app's Open by default page turns itself back off, so the
     * app has to let go first: its own Open supported links off. With Messenger and Instagram that
     * was every switch that wouldn't stay on (#78). Facebook's manifest queries App Manager by name,
     * and its bare MAIN intent query covers Messenger and Instagram, so this app can see all three.
     */
    enum Holder {
        APP_MANAGER(SupportedLinks.APP_MANAGER, "meta_app_manager", "action_app_manager_links"),
        MESSENGER(SupportedLinks.MESSENGER, "messenger", "action_messenger_links",
                "facebook.com", "www.facebook.com", "m.me", "www.m.me"),
        INSTAGRAM(SupportedLinks.INSTAGRAM, "instagram", "action_instagram_links",
                "facebook.com", "www.facebook.com", "m.facebook.com");

        final String packageName;
        final String reportKey;
        final String rowKey;
        /** The addresses it holds that this app declares too; empty for App Manager, read as any (#30). */
        final Set<String> hosts;

        Holder(String packageName, String reportKey, String rowKey, String... hosts) {
            this.packageName = packageName;
            this.reportKey = reportKey;
            this.rowKey = rowKey;
            this.hosts = new HashSet<>(Arrays.asList(hosts));
        }

        String title() {
            switch (this) {
                case MESSENGER: return L10n.t("Messenger");
                case INSTAGRAM: return L10n.t("Instagram");
                default: return L10n.t("Meta App Manager");
            }
        }

        /** What the row says while an address it may hold doesn't open here. */
        String holding() {
            switch (this) {
                case MESSENGER:
                    return L10n.t("Messenger can claim facebook.com and m.me links for itself, which turns this app's link switches "
                            + "back off. Tap, turn off Open supported links there (on newer Android, pick In your browser), then "
                            + "recheck Supported links above.");
                case INSTAGRAM:
                    return L10n.t("Instagram can claim facebook.com links for itself, which turns this app's link switches back off. "
                            + "Tap, turn off Open supported links there (on newer Android, pick In your browser), then recheck "
                            + "Supported links above.");
                default:
                    return L10n.t("Meta App Manager can claim Facebook's web addresses for itself, so their links skip this app. Tap, "
                            + "turn off Open supported links there, then recheck Supported links above.");
            }
        }

        /** What the row says once the addresses it may hold open here, while others still don't. */
        String released() {
            switch (this) {
                case MESSENGER: return L10n.t("facebook.com and m.me links open here now.");
                case INSTAGRAM: return L10n.t("facebook.com links open here now.");
                default: return L10n.t("Facebook's web addresses open here now.");
            }
        }

        String notOpened() {
            switch (this) {
                case MESSENGER:
                    return L10n.t("Settings didn't open. Try Messenger's App info.");
                case INSTAGRAM:
                    return L10n.t("Settings didn't open. Try Instagram's App info.");
                default:
                    return L10n.t("Didn't open. Find Meta App Manager among system apps.");
            }
        }
    }

    static final LogBufferManager.ReportSection REPORT = new LogBufferManager.ReportSection() {
        @Override public String title() { return "SUPPORTED LINKS"; }
        @Override public List<String> lines() { return reportLines(Utils.getContext()); }
        @Override public boolean isAppState() { return true; }
        @Override public Set<String> declaredDomainHosts(List<String> lines) {
            Set<String> hosts = new HashSet<>();
            for (String line : lines) {
                int arrow = line.lastIndexOf(" -> ");
                if (arrow >= 0) hosts.add(line.substring(0, arrow));
            }
            return hosts;
        }
    };

    private SupportedLinks() {}

    /**
     * Facebook's own web addresses. While none of them opens here, the settings page leads with a
     * card whose button opens Android's page for this app's links (#767): the Supported links row
     * under Links and sharing does the same, and people reported links opening the browser as a
     * bug without finding it.
     */
    static final List<String> MAIN_HOSTS = Collections.unmodifiableList(
            Arrays.asList("facebook.com", "www.facebook.com", "m.facebook.com"));

    /**
     * Whether the card was hidden for good. It's Hushfacebook's own state, so it keeps its value
     * while paused and never goes in a settings file. A class of its own, so nothing here loads a
     * setting before the context is set.
     */
    static final class Stored {
        static final BooleanSetting CARD_HIDDEN = new BooleanSetting("hushfacebook_links_card_hidden", false, false, false);

        static {
            Setting.keepWhenPaused(CARD_HIDDEN);
        }

        private Stored() {
        }
    }

    /**
     * Whether the card is owed for [snapshot]: Android 12 and newer said which addresses open here,
     * this app declares one of {@link #MAIN_HOSTS}, and none of them opens here, link handling off
     * included. An answer Android couldn't give, or Android 11's, is no reason for it.
     */
    static boolean cardOwed(Snapshot snapshot) {
        State state = snapshot.state;
        if (state != State.NONE && state != State.SOME && state != State.DISABLED) return false;
        if (Collections.disjoint(snapshot.declaredHosts, MAIN_HOSTS)) return false;
        return state == State.DISABLED || Collections.disjoint(snapshot.openHosts, MAIN_HOSTS);
    }

    /** The card's title. */
    static String cardTitle() {
        return L10n.t("Facebook links open in your browser");
    }

    /** What the card says. Its buttons read Open and Hide. */
    static String cardSummary() {
        return L10n.t("Android sends facebook.com links to your browser until this app's addresses are selected. Tap "
                + "Open, turn on Open supported links and add every address.");
    }

    /** One Android answer for the main row and every retained holder row. */
    static final class Snapshot {
        final State state;
        private final Set<String> openHosts = new HashSet<>();
        /** Every address this app declares, whatever its state. */
        private final Set<String> declaredHosts = new HashSet<>();
        /** The addresses that don't open here while link handling is on, which another app may hold. */
        private final Set<String> closedHosts = new TreeSet<>();

        private Snapshot(State state) {
            this.state = state;
        }

        @RequiresApi(Build.VERSION_CODES.S)
        private Snapshot(boolean allowed, @Nullable Map<String, Integer> hosts) {
            state = state(allowed, hosts);
            if (hosts != null) declaredHosts.addAll(hosts.keySet());
            if (allowed && hosts != null) {
                for (Map.Entry<String, Integer> host : hosts.entrySet()) {
                    Integer value = host.getValue();
                    if (value != null && (value == DomainVerificationUserState.DOMAIN_STATE_SELECTED
                            || value == DomainVerificationUserState.DOMAIN_STATE_VERIFIED)) {
                        openHosts.add(host.getKey());
                    } else if (value != null && value == DomainVerificationUserState.DOMAIN_STATE_NONE
                            && host.getKey() != null) {
                        closedHosts.add(host.getKey());
                    }
                }
            }
        }
    }

    /**
     * An app other than Meta App Manager, Messenger and Instagram that holds some of Facebook's
     * addresses, so their switches on this app's Open by default page turn themselves back off
     * (#644): Facebook Lite, or any app Android approved for one of them.
     */
    static final class OtherHolder {
        final String packageName;
        final String label;
        /** The addresses it held when the page was built. */
        final Set<String> hosts;

        OtherHolder(String packageName, String label, Set<String> hosts) {
            this.packageName = packageName;
            this.label = label;
            this.hosts = hosts;
        }
    }

    /**
     * A host no app declares (.invalid never resolves). Android answers it with browsers alone, so
     * they can be told apart from an app holding an address.
     */
    static final String NO_APP_HOST = "hushfacebook.invalid";

    /**
     * The app Android sends each of [hosts] to instead of this one, by host. From Android 12 a web
     * address goes to the one app approved or verified for it, or to browsers when no app is, so
     * what's left once browsers and this app are taken out holds it. Wildcard hosts aren't
     * addresses and are left out, and so is every host on a phone without a browser, where Android
     * offers every app that names an address. Never throws.
     */
    static Map<String, String> holders(@Nullable Context context, Collection<String> hosts) {
        Map<String, String> held = new TreeMap<>();
        if (context == null || hosts.isEmpty()) return held;
        try {
            PackageManager packages = context.getPackageManager();
            Set<String> browsers = handlers(packages, NO_APP_HOST);
            if (browsers.isEmpty()) return held;
            for (String host : hosts) {
                if (host == null || host.startsWith("*.")) continue;
                Set<String> apps = handlers(packages, host);
                apps.removeAll(browsers);
                apps.remove(context.getPackageName());
                if (!apps.isEmpty()) held.put(host, apps.iterator().next());
            }
        } catch (RuntimeException unreadable) {
            Logger.printInfo(() -> "Link holders unreadable: " + unreadable.getClass().getSimpleName());
        }
        return held;
    }

    /** The packages Android offers for an https link to [host], sorted. */
    private static Set<String> handlers(PackageManager packages, String host) {
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse("https://" + host + "/"));
        view.addCategory(Intent.CATEGORY_BROWSABLE);
        Set<String> apps = new TreeSet<>();
        List<ResolveInfo> found = packages.queryIntentActivities(view, PackageManager.MATCH_DEFAULT_ONLY);
        if (found == null) return apps;
        for (ResolveInfo info : found) {
            if (info != null && info.activityInfo != null && info.activityInfo.packageName != null) {
                apps.add(info.activityInfo.packageName);
            }
        }
        return apps;
    }

    /**
     * Whether [packageName] is one of Meta's apps, which the report may name. Any other holder is
     * "another app" there: the report doesn't say which apps a person has.
     */
    static boolean isMetas(String packageName) {
        if (packageName == null || !packageName.matches("[a-z0-9_.]+")) return false;
        return packageName.startsWith("com.facebook.") || packageName.startsWith("com.instagram.")
                || packageName.startsWith("com.meta.") || packageName.startsWith("com.oculus.")
                || packageName.equals("com.whatsapp") || packageName.startsWith("com.whatsapp.");
    }

    /**
     * The apps holding an address that doesn't open here, other than the ones {@link Holder} has rows
     * for, in package order, with what they hold. Read from the same answer as the rows. Never throws.
     */
    static List<OtherHolder> otherHolders(@Nullable Context context, Snapshot snapshot) {
        List<OtherHolder> others = new ArrayList<>();
        if (context == null || snapshot.closedHosts.isEmpty()) return others;
        Set<String> covered = new HashSet<>();
        for (Holder holder : Holder.values()) covered.add(holder.packageName);
        Map<String, Set<String>> byApp = new TreeMap<>();
        for (Map.Entry<String, String> held : holders(context, snapshot.closedHosts).entrySet()) {
            if (covered.contains(held.getValue())) continue;
            Set<String> hosts = byApp.get(held.getValue());
            if (hosts == null) byApp.put(held.getValue(), hosts = new TreeSet<>());
            hosts.add(held.getKey());
        }
        for (Map.Entry<String, Set<String>> app : byApp.entrySet()) {
            others.add(new OtherHolder(app.getKey(), label(context, app.getKey()), app.getValue()));
        }
        return others;
    }

    /** [packageName]'s name on the phone, or the package when it has none. Never throws. */
    private static String label(Context context, String packageName) {
        try {
            PackageManager packages = context.getPackageManager();
            CharSequence label = packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0));
            if (label != null && label.length() > 0) return label.toString();
        } catch (PackageManager.NameNotFoundException | RuntimeException unreadable) {
            // Gone since the lookup, or unreadable: the package still names it.
        }
        return packageName;
    }

    /** {@link #holderSummary} for an app {@link #otherHolders} found. */
    static String otherHolderSummary(OtherHolder holder, Snapshot snapshot) {
        if (snapshot.state == State.VERIFIED || snapshot.state == State.SELECTED) {
            return L10n.t("Facebook's web addresses open here now.");
        }
        String name = L10n.isolate(holder.label);
        if (snapshot.openHosts.containsAll(holder.hosts)) return L10n.f("The addresses %1$s held open here now.", name);
        return L10n.f("%1$s holds some of Facebook's web addresses for itself, which turns this app's link switches for "
                + "them back off. Tap, turn off Open supported links there (on newer Android, pick In your browser), then "
                + "recheck Supported links above.", name);
    }

    /**
     * What the toast says when another link holder's page didn't open. It follows a tap on that
     * app's own row, so "its" is enough; a long app name ran the toast past two lines.
     */
    static String otherHolderNotOpened() {
        return L10n.t("Settings didn't open. Try its App info.");
    }

    /** What Android says about this app's links, or UNKNOWN when it couldn't be read. */
    static Snapshot read(@Nullable Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return userState(context);
        return new Snapshot(State.NOT_REPORTED);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static Snapshot userState(@Nullable Context context) {
        try {
            DomainVerificationManager manager = context == null ? null : context.getSystemService(DomainVerificationManager.class);
            if (manager == null) return new Snapshot(State.UNKNOWN);
            DomainVerificationUserState user = manager.getDomainVerificationUserState(context.getPackageName());
            if (user == null) return new Snapshot(State.UNKNOWN);
            Map<String, Integer> hosts = user.getHostToStateMap();
            return new Snapshot(user.isLinkHandlingAllowed(), hosts == null ? null : new HashMap<>(hosts));
        } catch (PackageManager.NameNotFoundException | RuntimeException unreadable) {
            Logger.printInfo(() -> "Supported links unreadable: " + unreadable.getClass().getSimpleName());
            return new Snapshot(State.UNKNOWN);
        }
    }

    /**
     * Only manifest domains and their per-user selection, never visited links or verifier IDs, then
     * whether each of Meta's apps that can hold them is on the phone.
     */
    static List<String> reportLines(Context context) {
        List<String> lines = new ArrayList<>(domainLines(context));
        for (Holder holder : Holder.values()) lines.add(holder.reportKey + ": " + appState(context, holder.packageName));
        return lines;
    }

    private static List<String> domainLines(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Arrays.asList("availability: not_reported (API below 31)",
                    "link_handling_allowed: not_reported", "domains: not_reported");
        }
        try {
            DomainVerificationManager manager = context == null ? null : context.getSystemService(DomainVerificationManager.class);
            DomainVerificationUserState user = manager == null ? null : manager.getDomainVerificationUserState(context.getPackageName());
            if (user != null) {
                List<String> lines = new ArrayList<>();
                lines.add("availability: reported");
                lines.add("link_handling_allowed: " + user.isLinkHandlingAllowed());
                Map<String, Integer> hosts = user.getHostToStateMap();
                if (hosts == null) lines.add("domains: unknown");
                else if (hosts.isEmpty()) lines.add("domains: none_declared");
                else {
                    Map<String, String> sorted = new TreeMap<>();
                    boolean invalid = false;
                    for (Map.Entry<String, Integer> host : hosts.entrySet()) {
                        String name = host.getKey();
                        // Keep Unicode/wildcard manifest hosts, but refuse URLs, userinfo and line injection.
                        if (name == null || name.isEmpty() || !name.matches("[\\p{L}\\p{M}\\p{N}_.*-]+")) {
                            invalid = true;
                            continue;
                        }
                        Integer value = host.getValue();
                        String state = "unknown";
                        if (value != null) {
                            switch (value) {
                                case DomainVerificationUserState.DOMAIN_STATE_VERIFIED: state = "verified"; break;
                                case DomainVerificationUserState.DOMAIN_STATE_SELECTED: state = "selected"; break;
                                case DomainVerificationUserState.DOMAIN_STATE_NONE: state = "none"; break;
                            }
                        }
                        sorted.put(name, state);
                    }
                    if (invalid) lines.add("domains: unknown (invalid host data)");
                    // An address whose switch keeps turning back off is one another app holds (#644):
                    // say which, by package for Meta's apps and only as another app for the rest.
                    Map<String, String> held = new HashMap<>();
                    if (user.isLinkHandlingAllowed()) {
                        List<String> closed = new ArrayList<>();
                        for (Map.Entry<String, String> host : sorted.entrySet()) {
                            if ("none".equals(host.getValue())) closed.add(host.getKey());
                        }
                        held = holders(context, closed);
                    }
                    for (Map.Entry<String, String> host : sorted.entrySet()) {
                        String holder = held.get(host.getKey());
                        String state = holder == null ? host.getValue()
                                : host.getValue() + " (held by " + (isMetas(holder) ? holder : "another app") + ")";
                        lines.add(host.getKey() + " -> " + state);
                    }
                }
                return lines;
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException unreadable) {
            Logger.printInfo(() -> "Supported link report unreadable: " + unreadable.getClass().getSimpleName());
        }
        return Arrays.asList("availability: unknown", "link_handling_allowed: unknown", "domains: unknown");
    }

    /** The whole app's answer from each address's; a state this code doesn't know is UNKNOWN. */
    @RequiresApi(Build.VERSION_CODES.S)
    private static State state(boolean allowed, Map<String, Integer> hosts) {
        if (!allowed) return State.DISABLED;
        if (hosts == null || hosts.isEmpty()) return State.UNKNOWN;
        int verified = 0;
        int open = 0;
        for (Integer state : hosts.values()) {
            if (state == null) return State.UNKNOWN;
            switch (state) {
                case DomainVerificationUserState.DOMAIN_STATE_VERIFIED:
                    verified++;
                    open++;
                    break;
                case DomainVerificationUserState.DOMAIN_STATE_SELECTED:
                    open++;
                    break;
                case DomainVerificationUserState.DOMAIN_STATE_NONE:
                    break;
                default:
                    return State.UNKNOWN;
            }
        }
        if (verified == hosts.size()) return State.VERIFIED;
        if (open == hosts.size()) return State.SELECTED;
        return open == 0 ? State.NONE : State.SOME;
    }

    static String summary(State state) {
        switch (state) {
            case VERIFIED:
                return L10n.t("Android verified this app for Facebook's web addresses, so their links open here.");
            case SELECTED:
                return L10n.t("Facebook's web addresses are selected for this app in Android's settings, so their links open here.");
            case SOME:
                return L10n.t("Only some of Facebook's web addresses are selected for this app, and links to the rest open "
                        + "elsewhere. Tap to select them in Android's settings.");
            case NONE:
                return L10n.t("None of Facebook's web addresses are selected for this app, so their links open elsewhere. "
                        + "Tap to select them in Android's settings.");
            case DISABLED:
                return L10n.t("Opening supported links is off for this app in Android's settings. Tap to turn it on.");
            case NOT_REPORTED:
                return L10n.t("Android 11 doesn't say which links open here. Tap to open this app's settings, then Open by default.");
            default:
                return L10n.t("Android didn't say which links open here. Tap to check in Android's settings.");
        }
    }

    /** Whether [holder] is installed and enabled for this user. Never throws. */
    static boolean isOn(@Nullable Context context, Holder holder) {
        return "enabled".equals(appState(context, holder.packageName));
    }

    /** An app for this user: enabled, disabled, absent or unknown. Never throws. */
    private static String appState(@Nullable Context context, String packageName) {
        if (context == null) return "unknown";
        try {
            return context.getPackageManager().getApplicationInfo(packageName, 0).enabled ? "enabled" : "disabled";
        } catch (PackageManager.NameNotFoundException absent) {
            return "absent";
        } catch (RuntimeException unreadable) {
            return "unknown";
        }
    }

    /**
     * Whether [holder]'s row belongs on the page: it's on the phone, and Facebook's addresses don't
     * all open here, or Android 11 doesn't say whether they do. Once its own addresses open here,
     * the row isn't needed, so Instagram isn't sent for once only m.me is left.
     */
    static boolean mayHoldLinks(Holder holder, Snapshot snapshot, boolean on) {
        State state = snapshot.state;
        if (!on || !(state == State.NONE || state == State.SOME || state == State.NOT_REPORTED)) return false;
        return holder.hosts.isEmpty() || !snapshot.openHosts.containsAll(holder.hosts);
    }

    /**
     * The row's summary, read again on the way back from Android's pages: the row stays until the
     * page is rebuilt, so once the addresses its app may hold open here it says so.
     */
    static String holderSummary(Holder holder, Snapshot snapshot) {
        boolean allOpen = snapshot.state == State.VERIFIED || snapshot.state == State.SELECTED;
        boolean holderOpen = holder.hosts.isEmpty() ? allOpen : snapshot.openHosts.containsAll(holder.hosts);
        if (holderOpen) {
            return allOpen ? L10n.t("Facebook's web addresses open here now.") : holder.released();
        }
        return holder.holding();
    }

    /**
     * Android's pages for this app's links, to try in order: Open by default from Android 12, and the
     * app's own page, which leads there, as the fallback and as all Android 11 has.
     */
    static List<Intent> settingsIntents(Context context) {
        return linkPages(context.getPackageName());
    }

    /** The same pages for [holder]; Meta App Manager is a system app and so hidden from most app lists. */
    static List<Intent> holderIntents(Holder holder) {
        return linkPages(holder.packageName);
    }

    /** The same pages for an app {@link #otherHolders} found. */
    static List<Intent> otherHolderIntents(OtherHolder holder) {
        return linkPages(holder.packageName);
    }

    private static List<Intent> linkPages(String packageName) {
        Uri app = Uri.fromParts("package", packageName, null);
        List<Intent> intents = new ArrayList<>(2);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            intents.add(new Intent(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, app));
        }
        intents.add(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
        return intents;
    }
}
