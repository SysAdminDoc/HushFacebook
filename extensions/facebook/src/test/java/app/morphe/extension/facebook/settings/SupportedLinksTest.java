/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.os.Process;
import android.os.RemoteException;
import android.os.UserHandle;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ListView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowContextImpl;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowToast;
import org.robolectric.util.ReflectionHelpers;
import org.robolectric.util.ReflectionHelpers.ClassParameter;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.morphe.extension.shared.L10n;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.Setting;

/**
 * The Supported links row under Links: what Android says about sending Facebook's web addresses to
 * this app, read for this app only, and the way to Android's own page for them. A re-signed build
 * loses Meta's link verification (Morphe Manager #1028), so the row is in every build.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 31)
@SuppressWarnings("deprecation")
public class SupportedLinksTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String KEY = "action_supported_links";
    private static final int NONE = 0;
    private static final int SELECTED = 1;
    private static final int VERIFIED = 2;
    /** The report's last lines on a phone without Meta App Manager, Messenger or Instagram, as Robolectric's is. */
    private static final List<String> ABSENT = Arrays.asList("meta_app_manager: absent", "messenger: absent", "instagram: absent");
    private static final String APP_MANAGER_KEY = "action_app_manager_links";
    private static final String APP_MANAGER_SUMMARY = "Meta App Manager can claim Facebook's web addresses for itself, so their links skip this app. Tap, "
            + "turn off Open supported links there, then recheck Supported links above.";

    private ActivityController<Activity> controller;
    /** The settings dialog, for the tests of what the main page leads with. */
    private SettingsDialog dialog;
    /** The card at the top of the page while none of Facebook's main addresses opens here (#767). */
    private static final String CARD = "action_links_card";
    /** Where hiding the card is kept. */
    private static final String CARD_HIDDEN = "hushfacebook_links_card_hidden";
    /** What the fake service answers, or throws. */
    private Object answer;
    /** The package the row asked about. */
    private final List<String> askedFor = new ArrayList<>();

    @Before
    public void noPatches() {
        PatchFamily.inBuildForTests = EnumSet.noneOf(PatchFamily.class);
        ShadowToast.reset();
    }

    @After
    public void restore() {
        if (dialog != null && dialog.isAdded()) dialog.dismissAllowingStateLoss();
        dialog = null;
        if (controller != null) controller.close();
        PatchFamily.inBuildForTests = null;
        Setting<?> hidden = Setting.getSettingFromPath(CARD_HIDDEN);
        if (hidden != null) hidden.resetToDefault();
        ScreenColors.shown = null;
        Settings.OPEN_LINKS_EXTERNALLY.resetToDefault();
        Settings.SANITIZE_SHARING_LINKS.resetToDefault();
        Settings.SHARE_POST_OWN_LINK.resetToDefault();
    }

    private static Map<String, Integer> hosts(int facebook, int mobile) {
        Map<String, Integer> hosts = new LinkedHashMap<>();
        hosts.put("www.facebook.com", facebook);
        hosts.put("m.facebook.com", mobile);
        return hosts;
    }

    private static DomainVerificationUserState state(boolean allowed, Map<String, Integer> hosts) {
        return ReflectionHelpers.callConstructor(DomainVerificationUserState.class,
                ClassParameter.from(UUID.class, UUID.randomUUID()),
                ClassParameter.from(String.class, RuntimeEnvironment.getApplication().getPackageName()),
                ClassParameter.from(UserHandle.class, Process.myUserHandle()),
                ClassParameter.from(boolean.class, allowed),
                ClassParameter.from(Map.class, hosts));
    }

    /** Android's own manager over a fake of the system service behind it, on [context]. */
    private void installService(Context context) throws ClassNotFoundException {
        Class<?> binder = Class.forName("android.content.pm.verify.domain.IDomainVerificationManager");
        Object service = Proxy.newProxyInstance(binder.getClassLoader(), new Class<?>[]{binder}, (proxy, method, args) -> {
            if (!method.getName().equals("getDomainVerificationUserState")) {
                throw new UnsupportedOperationException(method.getName());
            }
            askedFor.add((String) args[0]);
            if (answer instanceof Throwable) throw (Throwable) answer;
            return answer;
        });
        DomainVerificationManager manager = ReflectionHelpers.callConstructor(DomainVerificationManager.class,
                ClassParameter.from(Context.class, context), ClassParameter.from(binder, service));
        ShadowContextImpl shadow = Shadow.extract(context);
        shadow.setSystemService(Context.DOMAIN_VERIFICATION_SERVICE, manager);
    }

    /** The screen, with the fake service on the activity when [withService]. */
    private HushfacebookPreferenceFragment show(boolean withService) throws ClassNotFoundException {
        controller = Robolectric.buildActivity(Activity.class).setup();
        if (withService) installService(controller.get().getBaseContext());
        HushfacebookPreferenceFragment fragment = new HushfacebookPreferenceFragment();
        controller.get().getFragmentManager().beginTransaction()
                .add(android.R.id.content, fragment)
                .commitNow();
        return fragment;
    }

    private String summaryFor(Object answer) throws ClassNotFoundException {
        this.answer = answer;
        Preference row = show(true).findPreference(KEY);
        assertNotNull("no Supported links row", row);
        return String.valueOf(row.getSummary());
    }

    /** Meta App Manager on the phone, enabled or not, as a system app it can't be uninstalled from. */
    private static void installAppManager(boolean enabled) {
        install(SupportedLinks.APP_MANAGER, enabled);
    }

    private static void install(String packageName, boolean enabled) {
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = packageName;
        info.applicationInfo.enabled = enabled;
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).installPackage(info);
    }

    /** [lines], then the lines for a phone without any of Meta's apps that can hold the addresses. */
    private static List<String> report(String... lines) {
        List<String> all = new ArrayList<>(Arrays.asList(lines));
        all.addAll(ABSENT);
        return all;
    }

    private List<String> reportFor(Object answer) throws ClassNotFoundException {
        this.answer = answer;
        controller = Robolectric.buildActivity(Activity.class).setup();
        installService(controller.get().getBaseContext());
        return SupportedLinks.reportLines(controller.get());
    }

    @Test public void reportsEveryDomainInStableOrderWithExplicitUnknownStates() throws Exception {
        Map<String, Integer> hosts = new LinkedHashMap<>();
        hosts.put("z.facebook.com", null);
        hosts.put("www.facebook.com", SELECTED);
        hosts.put("*.fbsbx.com", VERIFIED);
        hosts.put("m.facebook.com", NONE);
        hosts.put("future.facebook.com", 99);
        hosts.put("münchen.facebook.com", SELECTED);
        hosts.put("ki\u0301.facebook.com", SELECTED);
        assertEquals(report("availability: reported", "link_handling_allowed: true",
                "*.fbsbx.com -> verified", "future.facebook.com -> unknown", "ki\u0301.facebook.com -> selected", "m.facebook.com -> none",
                "münchen.facebook.com -> selected", "www.facebook.com -> selected", "z.facebook.com -> unknown"),
                reportFor(state(true, hosts)));
        for (String name : askedFor) assertEquals(RuntimeEnvironment.getApplication().getPackageName(), name);
    }

    @Test public void disabledLinkHandlingDoesNotEraseDomainSelectionsOrChangeOwnership() throws Exception {
        Map<String, Integer> hosts = hosts(SELECTED, NONE);
        Map<String, Integer> before = new LinkedHashMap<>(hosts);
        assertEquals(report("availability: reported", "link_handling_allowed: false",
                "m.facebook.com -> none", "www.facebook.com -> selected"), reportFor(state(false, hosts)));
        assertEquals(before, hosts);
    }

    @Test public void anEmptyDomainMapIsDistinctFromAnUnreadableService() throws Exception {
        assertEquals(report("availability: reported", "link_handling_allowed: true", "domains: none_declared"),
                reportFor(state(true, new LinkedHashMap<>())));
    }

    @Test public void aNullServiceAnswerIsExplicitlyUnknown() throws Exception {
        assertEquals(report("availability: unknown", "link_handling_allowed: unknown", "domains: unknown"), reportFor(null));
    }

    @Test public void serviceFailuresDoNotPutTheirSensitiveMessageInReports() throws Exception {
        List<String> report = reportFor(new IllegalStateException("https://www.facebook.com/private?account_id=999000111 certificate:AA:BB"));
        assertEquals(report("availability: unknown", "link_handling_allowed: unknown", "domains: unknown"), report);
    }

    @Test public void invalidHostDataCannotInjectUrlsAccountFieldsOrCertificateFields() throws Exception {
        Map<String, Integer> hosts = hosts(SELECTED, NONE);
        hosts.put("https://www.facebook.com/private?account_id=999000111", VERIFIED);
        hosts.put("certificate:AA:BB", VERIFIED);
        hosts.put("account_id=999000111", VERIFIED);
        hosts.put("host\nvisited-url", VERIFIED);
        assertEquals(report("availability: reported", "link_handling_allowed: true",
                "domains: unknown (invalid host data)", "m.facebook.com -> none", "www.facebook.com -> selected"),
                reportFor(state(true, hosts)));
    }

    @Test @Config(sdk = 30) public void android11ReportsThatTheStateCannotBeRead() {
        assertEquals(report("availability: not_reported (API below 31)", "link_handling_allowed: not_reported",
                "domains: not_reported"), SupportedLinks.reportLines(RuntimeEnvironment.getApplication()));
        assertTrue(askedFor.isEmpty());
    }

    @Test
    public void everyAddressSelectedByHandOpensHere() throws Exception {
        assertEquals("Facebook's web addresses are selected for this app in Android's settings, so their links open here.",
                summaryFor(state(true, hosts(SELECTED, SELECTED))));
        // This app's package and no other.
        assertFalse(askedFor.isEmpty());
        for (String name : askedFor) assertEquals(RuntimeEnvironment.getApplication().getPackageName(), name);
    }

    @Test
    public void someAddressesSelected() throws Exception {
        assertEquals("Only some of Facebook's web addresses are selected for this app, and links to the rest open "
                + "elsewhere. Tap to select them in Android's settings.", summaryFor(state(true, hosts(SELECTED, NONE))));
    }

    @Test
    public void noAddressSelected() throws Exception {
        assertEquals("None of Facebook's web addresses are selected for this app, so their links open elsewhere. Tap to "
                + "select them in Android's settings.", summaryFor(state(true, hosts(NONE, NONE))));
    }

    /** What a build with Meta's own signature, such as a Root Mount install, gets. */
    @Test
    public void verifiedAddresses() throws Exception {
        assertEquals("Android verified this app for Facebook's web addresses, so their links open here.",
                summaryFor(state(true, hosts(VERIFIED, VERIFIED))));
    }

    /** Open supported links switched off wins over any address's state. */
    @Test
    public void linkHandlingOff() throws Exception {
        assertEquals("Opening supported links is off for this app in Android's settings. Tap to turn it on.",
                summaryFor(state(false, hosts(SELECTED, VERIFIED))));
    }

    /** Every read that doesn't give a clear answer says so, and none of them guesses one. */
    @Test
    public void anUnreadableStateIsUnknown() throws Exception {
        String unknown = "Android didn't say which links open here. Tap to check in Android's settings.";
        assertEquals("no answer", unknown, summaryFor(null));
        controller.close();
        assertEquals("refused", unknown, summaryFor(new SecurityException("no")));
        controller.close();
        assertEquals("system server gone", unknown, summaryFor(new RemoteException("gone")));
        controller.close();
        assertEquals("no addresses", unknown, summaryFor(state(true, new LinkedHashMap<>())));
        controller.close();
        assertEquals("a state newer than this code", unknown, summaryFor(state(true, hosts(SELECTED, 7))));
        controller.close();
        controller = null;
        Preference row = show(false).findPreference(KEY);
        assertEquals("no service", unknown, String.valueOf(row.getSummary()));
    }

    /** Coming back from Android's page shows what was chosen there. */
    @Test
    public void comingBackReadsTheStateAgain() throws Exception {
        answer = state(true, hosts(NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        answer = state(true, hosts(SELECTED, SELECTED));
        controller.pause().resume();
        assertEquals("Facebook's web addresses are selected for this app in Android's settings, so their links open here.",
                String.valueOf(page.findPreference(KEY).getSummary()));
    }

    @Test
    public void aTapOpensOpenByDefaultForThisApp() throws Exception {
        answer = state(true, hosts(NONE, NONE));
        Preference row = show(true).findPreference(KEY);
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:" + RuntimeEnvironment.getApplication().getPackageName(), started.getDataString());
    }

    /** A phone without the Open by default page gets the app's own page, which leads there. */
    @Test
    public void withoutOpenByDefaultTheAppsPageOpens() throws Exception {
        answer = state(true, hosts(NONE, NONE));
        Preference row = show(true).findPreference(KEY);
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true);
        Intent details = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", RuntimeEnvironment.getApplication().getPackageName(), null));
        ResolveInfo settings = new ResolveInfo();
        settings.activityInfo = new android.content.pm.ActivityInfo();
        settings.activityInfo.packageName = "com.android.settings";
        settings.activityInfo.name = "com.android.settings.AppInfo";
        shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).addResolveInfoForIntent(details, settings);
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.getAction());
        assertEquals(details.getDataString(), started.getDataString());
    }

    /** Android 11 has no selection to read: the row says so and opens the app's own page. */
    @Test
    @Config(sdk = 30)
    public void android11OpensTheAppsPage() throws Exception {
        Preference row = show(false).findPreference(KEY);
        assertEquals("Android 11 doesn't say which links open here. Tap to open this app's settings, then Open by default.",
                String.valueOf(row.getSummary()));
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.getAction());
        assertEquals("package:" + RuntimeEnvironment.getApplication().getPackageName(), started.getDataString());
    }

    /** With no settings page at all, a tap says so instead of closing Facebook. */
    @Test
    @Config(sdk = 30)
    public void withNoSettingsPageATapSaysSo() throws Exception {
        Preference row = show(false).findPreference(KEY);
        shadowOf(RuntimeEnvironment.getApplication()).checkActivities(true);
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        ShadowLooper.idleMainLooper();
        assertNull(shadowOf(controller.get()).getNextStartedActivity());
        assertEquals("Settings didn't open. Try Facebook's App info.",
                ShadowToast.getTextOfLatestToast());
    }

    /**
     * The row sits under the three link switches and changes none of them: selecting addresses in
     * Android decides which app gets a link, and the switches decide what Facebook does with one.
     */
    @Test
    public void theLinkSwitchesStayAsTheyAre() throws Exception {
        PatchFamily.inBuildForTests = EnumSet.of(PatchFamily.EXTERNAL_BROWSER, PatchFamily.SANITIZE_SHARING_LINKS);
        boolean external = !Settings.OPEN_LINKS_EXTERNALLY.defaultValue;
        boolean sanitize = !Settings.SANITIZE_SHARING_LINKS.defaultValue;
        boolean ownLink = !Settings.SHARE_POST_OWN_LINK.defaultValue;
        Settings.OPEN_LINKS_EXTERNALLY.save(external);
        Settings.SANITIZE_SHARING_LINKS.save(sanitize);
        Settings.SHARE_POST_OWN_LINK.save(ownLink);
        answer = state(true, hosts(NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        Preference row = page.findPreference(KEY);
        PreferenceGroup links = row.getParent();
        assertEquals("Links and sharing", String.valueOf(links.getTitle()));
        assertEquals(Settings.OPEN_LINKS_EXTERNALLY.key, links.getPreference(0).getKey());
        assertEquals(Settings.SANITIZE_SHARING_LINKS.key, links.getPreference(1).getKey());
        assertEquals(Settings.SHARE_POST_OWN_LINK.key, links.getPreference(2).getKey());
        assertEquals(row, links.getPreference(3));
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        assertEquals(external, Settings.OPEN_LINKS_EXTERNALLY.get());
        assertEquals(sanitize, Settings.SANITIZE_SHARING_LINKS.get());
        assertEquals(ownLink, Settings.SHARE_POST_OWN_LINK.get());
    }

    /**
     * The last row says why Android won't verify a patched build, what selecting the addresses does
     * instead, and that the other link settings stay (theLinkSwitchesStayAsTheyAre holds it to that).
     * Its title reads like a way to choose them, so a tap opens Open by default like Supported links
     * does, never nothing (#792).
     */
    @Test
    public void theScreenExplainsWhyAndroidWontVerifyThisBuild() throws Exception {
        answer = state(true, hosts(NONE, NONE));
        PreferenceGroup links = show(true).findPreference(KEY).getParent();
        Preference explanation = links.getPreference(links.getPreferenceCount() - 1);
        assertEquals("Choose which links open here", String.valueOf(explanation.getTitle()));
        assertEquals("Android can't verify a patched Facebook for Facebook links. Selecting the addresses yourself "
                + "sends those links here. Your other link settings stay.", String.valueOf(explanation.getSummary()));
        assertTrue(explanation.isSelectable());
        assertNotNull(explanation.getOnPreferenceClickListener());
        assertTrue(explanation.getOnPreferenceClickListener().onPreferenceClick(explanation));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:" + RuntimeEnvironment.getApplication().getPackageName(), started.getDataString());
    }

    /**
     * Meta App Manager keeps Facebook's addresses on many phones, and Android then won't let them be
     * selected here (#30). Its row opens its own link page, and says so once the addresses open here.
     */
    @Test
    public void appManagerOnThePhoneGetsARowToItsLinkPage() throws Exception {
        installAppManager(true);
        answer = state(true, hosts(NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        Preference row = page.findPreference(APP_MANAGER_KEY);
        assertNotNull("no Meta App Manager row", row);
        assertEquals("Meta App Manager", String.valueOf(row.getTitle()));
        assertEquals(APP_MANAGER_SUMMARY, String.valueOf(row.getSummary()));
        PreferenceGroup links = row.getParent();
        int at = -1;
        for (int i = 0; i < links.getPreferenceCount(); i++) if (links.getPreference(i) == row) at = i;
        assertTrue("not under Supported links", at > 0);
        assertEquals("not right under Supported links", page.findPreference(KEY), links.getPreference(at - 1));
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:" + SupportedLinks.APP_MANAGER, started.getDataString());

        answer = state(true, hosts(SELECTED, SELECTED));
        controller.pause().resume();
        assertEquals("Facebook's web addresses open here now.",
                String.valueOf(page.findPreference(APP_MANAGER_KEY).getSummary()));
    }

    /** Only while an address doesn't open here: this app's own Open supported links switch is its own row's job. */
    @Test
    public void theAppManagerRowShowsOnlyWhileAnAddressOpensElsewhere() throws Exception {
        installAppManager(true);
        answer = state(true, hosts(SELECTED, NONE));
        assertNotNull("some selected", show(true).findPreference(APP_MANAGER_KEY));
        controller.close();
        answer = state(true, hosts(SELECTED, SELECTED));
        assertNull("all selected", show(true).findPreference(APP_MANAGER_KEY));
        controller.close();
        answer = state(true, hosts(VERIFIED, VERIFIED));
        assertNull("verified", show(true).findPreference(APP_MANAGER_KEY));
        controller.close();
        answer = state(false, hosts(NONE, NONE));
        assertNull("link handling off", show(true).findPreference(APP_MANAGER_KEY));
    }

    @Test
    public void noAppManagerRowWithoutAppManagerOrWithItDisabled() throws Exception {
        answer = state(true, hosts(NONE, NONE));
        assertNull("not installed", show(true).findPreference(APP_MANAGER_KEY));
        controller.close();
        installAppManager(false);
        assertNull("disabled", show(true).findPreference(APP_MANAGER_KEY));
    }

    @Test
    public void theReportSaysWhetherAppManagerIsThere() throws Exception {
        installAppManager(true);
        List<String> on = reportFor(state(true, hosts(NONE, NONE)));
        assertEquals("meta_app_manager: enabled", on.get(on.size() - 3));
        controller.close();
        installAppManager(false);
        List<String> off = reportFor(state(true, hosts(NONE, NONE)));
        assertEquals("meta_app_manager: disabled", off.get(off.size() - 3));
    }

    @Test
    public void theReportSaysWhetherMessengerAndInstagramAreThere() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, false);
        List<String> lines = reportFor(state(true, hosts(NONE, NONE)));
        assertEquals(Arrays.asList("meta_app_manager: absent", "messenger: enabled", "instagram: disabled"),
                lines.subList(lines.size() - 3, lines.size()));
    }

    private static Map<String, Integer> facebookHosts(int facebook, int www, int mobile, int mMe, int wwwMMe, int fbWatch) {
        Map<String, Integer> hosts = new LinkedHashMap<>();
        hosts.put("facebook.com", facebook);
        hosts.put("www.facebook.com", www);
        hosts.put("m.facebook.com", mobile);
        hosts.put("m.me", mMe);
        hosts.put("www.m.me", wwwMMe);
        hosts.put("fb.watch", fbWatch);
        return hosts;
    }

    /**
     * Messenger and Instagram are verified for some of Facebook's addresses with Meta's key, and on a
     * phone with both those were every switch that turned itself back off (#78). Each gets a row to
     * its own link page while one of its addresses doesn't open here.
     */
    @Test
    public void messengerAndInstagramGetRowsToTheirLinkPages() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, SELECTED));
        HushfacebookPreferenceFragment page = show(true);
        assertNull("App Manager isn't on this phone", page.findPreference(APP_MANAGER_KEY));
        Preference messenger = page.findPreference("action_messenger_links");
        Preference instagram = page.findPreference("action_instagram_links");
        assertNotNull("no Messenger row", messenger);
        assertNotNull("no Instagram row", instagram);
        assertEquals("Messenger", String.valueOf(messenger.getTitle()));
        assertEquals("Instagram", String.valueOf(instagram.getTitle()));
        assertTrue(String.valueOf(messenger.getSummary()), String.valueOf(messenger.getSummary())
                .contains("turn off Open supported links there"));
        PreferenceGroup links = messenger.getParent();
        int at = -1;
        for (int i = 0; i < links.getPreferenceCount(); i++) if (links.getPreference(i) == messenger) at = i;
        assertEquals("not right under Supported links", page.findPreference(KEY), links.getPreference(at - 1));
        assertEquals("Instagram not right under Messenger", instagram, links.getPreference(at + 1));

        assertTrue(messenger.getOnPreferenceClickListener().onPreferenceClick(messenger));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:" + SupportedLinks.MESSENGER, started.getDataString());
        assertTrue(instagram.getOnPreferenceClickListener().onPreferenceClick(instagram));
        started = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals("package:" + SupportedLinks.INSTAGRAM, started.getDataString());

        answer = state(true, facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, SELECTED));
        controller.pause().resume();
        assertEquals("Facebook's web addresses open here now.",
                String.valueOf(page.findPreference("action_messenger_links").getSummary()));
    }

    /** A row only for an app that holds one of the addresses still left: Instagram never held m.me. */
    @Test
    public void eachRowShowsOnlyWhileOneOfItsOwnAddressesOpensElsewhere() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(SELECTED, SELECTED, SELECTED, NONE, SELECTED, SELECTED));
        HushfacebookPreferenceFragment page = show(true);
        assertNotNull("m.me left: Messenger", page.findPreference("action_messenger_links"));
        assertNull("m.me left: not Instagram", page.findPreference("action_instagram_links"));
        controller.close();
        answer = state(true, facebookHosts(SELECTED, SELECTED, NONE, SELECTED, SELECTED, SELECTED));
        page = show(true);
        assertNull("m.facebook.com left: not Messenger", page.findPreference("action_messenger_links"));
        assertNotNull("m.facebook.com left: Instagram", page.findPreference("action_instagram_links"));
        controller.close();
        answer = state(true, facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, NONE));
        page = show(true);
        assertNull("only fb.watch left", page.findPreference("action_messenger_links"));
        assertNull("only fb.watch left", page.findPreference("action_instagram_links"));
        controller.close();
        answer = state(false, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        page = show(true);
        assertNull("link handling off", page.findPreference("action_messenger_links"));
        assertNull("link handling off", page.findPreference("action_instagram_links"));
    }

    /**
     * The rows stay until the page is rebuilt, so on the way back from Android's pages each says
     * whether its own app's addresses open here now. Seen on a phone: Instagram's row kept asking
     * to turn its links off after its three addresses were selected.
     */
    @Test
    public void onTheWayBackARowSaysItsOwnAddressesOpenHere() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        answer = state(true, facebookHosts(SELECTED, SELECTED, SELECTED, NONE, NONE, SELECTED));
        controller.pause().resume();
        assertEquals("facebook.com links open here now.",
                String.valueOf(page.findPreference("action_instagram_links").getSummary()));
        assertTrue(String.valueOf(page.findPreference("action_messenger_links").getSummary())
                .startsWith("Messenger can claim facebook.com and m.me links"));
        answer = state(true, facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, NONE));
        controller.pause().resume();
        assertEquals("facebook.com and m.me links open here now.",
                String.valueOf(page.findPreference("action_messenger_links").getSummary()));
    }

    @Test
    public void retainedRowsNeverDeclareDisabledOrUnreadableLinksOpen() throws Exception {
        installAppManager(true);
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        DomainVerificationUserState nullMap = state(true, new LinkedHashMap<>());
        ReflectionHelpers.setField(nullMap, "mHostToStateMap", null);
        Map<String, Integer> unknown = facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, SELECTED);
        unknown.put("facebook.com", 99);
        Map<String, Integer> nullValue = new LinkedHashMap<>(unknown);
        nullValue.put("facebook.com", null);
        Object[] unreadable = {
                state(false, facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, SELECTED)),
                null, nullMap, state(true, new LinkedHashMap<>()),
                state(true, unknown), state(true, nullValue), new SecurityException("unavailable")
        };
        for (Object value : unreadable) {
            answer = value;
            controller.pause().resume();
            for (SupportedLinks.Holder holder : SupportedLinks.Holder.values()) {
                Preference row = page.findPreference(holder.rowKey);
                assertNotNull("retained " + holder, row);
                assertFalse("unreadable " + holder + ": " + row.getSummary(),
                        String.valueOf(row.getSummary()).contains("open here now"));
            }
        }
    }

    @Test
    public void retainedRowsRequirePositiveStateForEveryRelevantHost() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        Map<String, Integer> incomplete = facebookHosts(SELECTED, SELECTED, SELECTED, SELECTED, SELECTED, SELECTED);
        incomplete.remove("facebook.com");
        answer = state(true, incomplete);
        controller.pause().resume();
        for (String key : Arrays.asList("action_messenger_links", "action_instagram_links")) {
            assertFalse(String.valueOf(page.findPreference(key).getSummary()).contains("open here now"));
        }
        incomplete.put("facebook.com", VERIFIED);
        incomplete.put("fb.watch", 99);
        answer = state(true, incomplete);
        controller.pause().resume();
        assertEquals("facebook.com and m.me links open here now.",
                String.valueOf(page.findPreference("action_messenger_links").getSummary()));
        assertEquals("facebook.com links open here now.",
                String.valueOf(page.findPreference("action_instagram_links").getSummary()));
    }

    @Test
    public void resumeReadsOneSnapshotForTheMainRowAndEveryHolder() throws Exception {
        installAppManager(true);
        install(SupportedLinks.MESSENGER, true);
        install(SupportedLinks.INSTAGRAM, true);
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        answer = state(true, facebookHosts(VERIFIED, SELECTED, SELECTED, VERIFIED, SELECTED, SELECTED));
        askedFor.clear();
        controller.pause().resume();
        assertEquals("one Android answer must govern the whole refresh", 1, askedFor.size());
        assertTrue(String.valueOf(page.findPreference(KEY).getSummary()).contains("selected for this app"));
        for (SupportedLinks.Holder holder : SupportedLinks.Holder.values()) {
            assertEquals("Facebook's web addresses open here now.",
                    String.valueOf(page.findPreference(holder.rowKey).getSummary()));
        }
    }

    @Test
    public void noRowForMessengerOrInstagramDisabledOrAbsent() throws Exception {
        answer = state(true, facebookHosts(NONE, NONE, NONE, NONE, NONE, NONE));
        HushfacebookPreferenceFragment page = show(true);
        assertNull("absent", page.findPreference("action_messenger_links"));
        assertNull("absent", page.findPreference("action_instagram_links"));
        controller.close();
        install(SupportedLinks.MESSENGER, false);
        install(SupportedLinks.INSTAGRAM, false);
        page = show(true);
        assertNull("disabled", page.findPreference("action_messenger_links"));
        assertNull("disabled", page.findPreference("action_instagram_links"));
    }

    /** Android 11 doesn't say which addresses open here, so every one of the apps on the phone gets its row. */
    @Test
    @Config(sdk = 30)
    public void android11ShowsMessengerWithoutKnowingTheAddresses() throws Exception {
        install(SupportedLinks.MESSENGER, true);
        Preference row = show(false).findPreference("action_messenger_links");
        assertNotNull(row);
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.getAction());
        assertEquals("package:" + SupportedLinks.MESSENGER, started.getDataString());
    }

    /**
     * An app with a page for https links to [hosts], or to any address when none are given, as a
     * browser has. Android answers an address another app holds with that app alone, and one no app
     * holds with browsers, which Robolectric doesn't model, so a test lists every handler.
     */
    private static void installLinkApp(String packageName, String label, String... hosts) {
        PackageInfo info = new PackageInfo();
        info.packageName = packageName;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = packageName;
        info.applicationInfo.enabled = true;
        info.applicationInfo.nonLocalizedLabel = label;
        ShadowPackageManager packages = shadowOf(RuntimeEnvironment.getApplication().getPackageManager());
        packages.installPackage(info);
        ComponentName links = new ComponentName(packageName, packageName + ".LinkActivity");
        packages.addActivityIfNotPresent(links);
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addCategory(Intent.CATEGORY_BROWSABLE);
        filter.addDataScheme("https");
        for (String host : hosts) filter.addDataAuthority(host, null);
        packages.addIntentFilterForActivity(links, filter);
    }

    /** The row titled [title] in the group under Supported links, or null. */
    private static Preference linkRowTitled(HushfacebookPreferenceFragment page, String title) {
        PreferenceGroup links = page.findPreference(KEY).getParent();
        for (int i = 0; i < links.getPreferenceCount(); i++) {
            if (title.equals(String.valueOf(links.getPreference(i).getTitle()))) return links.getPreference(i);
        }
        return null;
    }

    /**
     * #644: an address whose switch keeps turning back off is one another app holds. The report
     * names that app when it's one of Meta's, and says only "another app" for anything else. A
     * browser takes every address and holds none of them, and an address that opens here isn't
     * looked up.
     */
    @Test
    public void theReportNamesTheAppHoldingAnAddressThatDoesntOpenHere() throws Exception {
        installLinkApp("com.android.chrome", "Chrome");
        installLinkApp("com.facebook.lite", "Facebook Lite", "fb.audio", "m.me");
        installLinkApp("com.example.links", "Links", "work.meta.com");
        Map<String, Integer> hosts = new LinkedHashMap<>();
        hosts.put("fb.audio", NONE);
        hosts.put("m.me", SELECTED);
        hosts.put("work.meta.com", NONE);
        hosts.put("www.facebook.com", NONE);
        assertEquals(report("availability: reported", "link_handling_allowed: true",
                "fb.audio -> none (held by com.facebook.lite)", "m.me -> selected",
                "work.meta.com -> none (held by another app)", "www.facebook.com -> none"),
                reportFor(state(true, hosts)));
    }

    /**
     * #644: Facebook Lite, which the rows for Meta App Manager, Messenger and Instagram don't cover,
     * holds addresses that don't open here. It gets a row by its own name, right under Supported
     * links, that says so and opens its link page, and on the way back the row says when those
     * addresses open here. A browser gets no row.
     */
    @Test
    public void anotherAppHoldingAddressesGetsARowToItsLinkPage() throws Exception {
        installLinkApp("com.android.chrome", "Chrome");
        installLinkApp("com.facebook.lite", "Facebook Lite", "fb.audio", "fb.watch");
        Map<String, Integer> hosts = facebookHosts(SELECTED, SELECTED, SELECTED, NONE, SELECTED, NONE);
        hosts.put("fb.audio", NONE);
        answer = state(true, hosts);
        HushfacebookPreferenceFragment page = show(true);
        Preference lite = linkRowTitled(page, "Facebook Lite");
        assertNotNull("no row for the app holding fb.audio and fb.watch", lite);
        assertNull("a browser got a row", linkRowTitled(page, "Chrome"));
        assertEquals(L10n.isolate("Facebook Lite") + " holds some of Facebook's web addresses for itself, which turns this app's link "
                + "switches for them back off. Tap, turn off Open supported links there (on newer Android, pick In your "
                + "browser), then recheck Supported links above.", String.valueOf(lite.getSummary()));
        PreferenceGroup links = lite.getParent();
        int at = -1;
        for (int i = 0; i < links.getPreferenceCount(); i++) if (links.getPreference(i) == lite) at = i;
        assertEquals("not right under Supported links", page.findPreference(KEY), links.getPreference(at - 1));

        assertTrue(lite.getOnPreferenceClickListener().onPreferenceClick(lite));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:com.facebook.lite", started.getDataString());

        hosts.put("fb.audio", SELECTED);
        hosts.put("fb.watch", SELECTED);
        answer = state(true, hosts);
        controller.pause().resume();
        assertEquals("The addresses " + L10n.isolate("Facebook Lite") + " held open here now.", String.valueOf(linkRowTitled(page, "Facebook Lite").getSummary()));
        hosts.put("m.me", SELECTED);
        answer = state(true, hosts);
        controller.pause().resume();
        assertEquals("Facebook's web addresses open here now.", String.valueOf(linkRowTitled(page, "Facebook Lite").getSummary()));
    }

    /** Android 11 doesn't say where the links go, so with App Manager there the row shows and opens its page. */
    @Test
    @Config(sdk = 30)
    public void android11WithAppManagerShowsTheRow() throws Exception {
        installAppManager(true);
        Preference row = show(false).findPreference(APP_MANAGER_KEY);
        assertNotNull(row);
        assertTrue(row.getOnPreferenceClickListener().onPreferenceClick(row));
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.getAction());
        assertEquals("package:" + SupportedLinks.APP_MANAGER, started.getDataString());
    }

    /** The settings dialog over a new activity, with the fake service answering [answer] unless it's Android 11. */
    private void showDialog(Object answer) throws ClassNotFoundException {
        this.answer = answer;
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        if (android.os.Build.VERSION.SDK_INT >= 31) installService(controller.get().getBaseContext());
        dialog = SettingsL10nTest.show(controller.get());
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    /** Where the main page shows [key], or -1. */
    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(((Preference) list().getItemAtPosition(i)).getKey())) return i;
        }
        return -1;
    }

    /** The button on the card's row that reads [text]. */
    private Button cardButton(String text) {
        int at = position(CARD);
        assertTrue("no card on the main page", at >= 0);
        View row = list().getAdapter().getView(at, null, list());
        ViewGroup frame = row.findViewById(android.R.id.widget_frame);
        assertNotNull(frame);
        for (int i = 0; i < frame.getChildCount(); i++) {
            View child = frame.getChildAt(i);
            if (child instanceof Button && text.contentEquals(((Button) child).getText())) return (Button) child;
        }
        throw new AssertionError("no " + text + " button on the card");
    }

    private boolean hiddenForGood() {
        return Setting.preferences.preferences.getBoolean(CARD_HIDDEN, false);
    }

    /**
     * With none of facebook.com, www.facebook.com and m.facebook.com opening here, the main page
     * leads with one card, and its button opens Android's page for this app's links (#767).
     */
    @Test
    public void noMainAddressOpeningHereLeadsThePageWithACard() throws Exception {
        Map<String, Integer> hosts = hosts(NONE, NONE);
        hosts.put("facebook.com", NONE);
        hosts.put("fb.me", SELECTED);
        showDialog(state(true, hosts));
        assertEquals(0, position(CARD));
        Preference card = (Preference) list().getItemAtPosition(0);
        assertEquals("Facebook links open in your browser", String.valueOf(card.getTitle()));
        assertEquals("Android sends facebook.com links to your browser until this app's addresses are selected. Tap "
                + "Open, turn on Open supported links and add every address.", String.valueOf(card.getSummary()));
        assertTrue("the card is one of the rows under the status card", position(HushfacebookPreferenceFragment.MISSING_DEFAULTS) > 0);
        assertTrue(cardButton("Open").performClick());
        Intent started = shadowOf(controller.get()).getNextStartedActivity();
        assertNotNull(started);
        assertEquals(android.provider.Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, started.getAction());
        assertEquals("package:" + RuntimeEnvironment.getApplication().getPackageName(), started.getDataString());
        assertFalse("opening isn't hiding", hiddenForGood());
    }

    /**
     * The card's how-to waits behind its "?" while descriptions do, so the card is its title and
     * its two buttons and the categories start right under it.
     */
    @Test
    public void theCardKeepsItsHowToBehindItsQuestionMark() throws Exception {
        Settings.DESCRIPTIONS_BEHIND_INFO.save(true);
        try {
            showDialog(state(true, hosts(NONE, NONE)));
            View row = list().getAdapter().getView(position(CARD), null, list());
            android.widget.TextView title = row.findViewById(android.R.id.title);
            android.widget.TextView summary = row.findViewById(android.R.id.summary);
            assertEquals("the how-to is under the title", View.GONE, summary.getVisibility());
            assertEquals("the card's title has no \"?\"", DescriptionInfo.TAG, title.getTag());
            assertNotNull(title.getCompoundDrawablesRelative()[2]);
            assertNotNull("Open left the card", cardButton("Open"));
        } finally {
            Settings.DESCRIPTIONS_BEHIND_INFO.resetToDefault();
        }
    }

    /** Link handling off for the app opens none of them, whatever is selected. */
    @Test
    public void linkHandlingOffGetsTheCardToo() throws Exception {
        showDialog(state(false, hosts(SELECTED, SELECTED)));
        assertEquals(0, position(CARD));
    }

    /** Once any of the main addresses opens here, coming back from Android's page takes the card away. */
    @Test
    public void theCardGoesOnceAnyMainAddressOpensHere() throws Exception {
        showDialog(state(true, hosts(NONE, NONE)));
        assertEquals(0, position(CARD));
        answer = state(true, hosts(NONE, SELECTED));
        controller.pause().resume();
        ShadowLooper.idleMainLooper();
        assertEquals(-1, position(CARD));
        assertNull(SettingsL10nTest.pageOf(dialog).findPreference(CARD));
        assertFalse(hiddenForGood());
    }

    /** One main address open, verified or selected, and there's no card. */
    @Test
    public void noCardWhileAMainAddressOpensHere() throws Exception {
        showDialog(state(true, hosts(SELECTED, NONE)));
        assertEquals(-1, position(CARD));
        dialog.dismissAllowingStateLoss();
        controller.close();
        showDialog(state(true, hosts(VERIFIED, VERIFIED)));
        assertEquals(-1, position(CARD));
    }

    /** Only other addresses closed, or an answer Android couldn't give, is no reason for the card. */
    @Test
    public void noCardWithoutAMainAddressOrAnAnswer() throws Exception {
        Map<String, Integer> others = new LinkedHashMap<>();
        others.put("fb.me", NONE);
        others.put("fb.com", NONE);
        showDialog(state(true, others));
        assertEquals(-1, position(CARD));
        dialog.dismissAllowingStateLoss();
        controller.close();
        showDialog(new IllegalStateException("unreadable"));
        assertEquals(-1, position(CARD));
    }

    /** Hide takes the card away at once, and it stays gone when the settings open again. */
    @Test
    public void aHiddenCardStaysGone() throws Exception {
        showDialog(state(true, hosts(NONE, NONE)));
        assertTrue(cardButton("Hide").performClick());
        ShadowLooper.idleMainLooper();
        assertEquals(-1, position(CARD));
        assertTrue(hiddenForGood());
        dialog.dismissAllowingStateLoss();
        controller.close();
        showDialog(state(true, hosts(NONE, NONE)));
        assertEquals(-1, position(CARD));
        assertNull(SettingsL10nTest.pageOf(dialog).findPreference(CARD));
    }

    /**
     * In a row too narrow for its text beside Open and Hide, the buttons go under the text, which
     * gets the row's whole width; in a normal one they stay beside it. Polish at the largest font
     * left the text a column so narrow that words broke in the middle (#775).
     */
    @Test
    public void theCardsButtonsGoUnderItsTextWhenTheRowIsNarrow() throws Exception {
        showDialog(state(true, hosts(NONE, NONE)));
        int at = position(CARD);
        assertTrue("no card on the main page", at >= 0);
        View row = list().getAdapter().getView(at, null, list());
        View frame = row.findViewById(android.R.id.widget_frame);
        View text = (View) row.findViewById(android.R.id.summary).getParent();
        assertTrue("the text and the buttons share a parent", frame.getParent() == text.getParent());
        View parts = (View) frame.getParent();

        layOutRow(row, 220);
        assertTrue("buttons under the text: text ends " + text.getBottom() + ", buttons start " + frame.getTop(),
                frame.getTop() >= text.getBottom());
        assertEquals("the text gets the whole row", parts.getWidth() - parts.getPaddingLeft() - parts.getPaddingRight(),
                text.getWidth());

        layOutRow(row, 1080);
        assertTrue("buttons beside the text: text ends at " + text.getRight() + ", buttons start at " + frame.getLeft(),
                frame.getLeft() >= text.getRight());
        assertTrue("on the text's line", frame.getTop() < text.getBottom());
    }

    private static void layOutRow(View row, int width) {
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        row.layout(0, 0, width, row.getMeasuredHeight());
    }

    /** Android 11 doesn't say which addresses open here, so nothing shows. */
    @Test
    @Config(sdk = 30)
    public void android11ShowsNoCard() throws Exception {
        showDialog(null);
        assertEquals(-1, position(CARD));
        assertNull(SettingsL10nTest.pageOf(dialog).findPreference(CARD));
    }
}
