/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.coexist;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowApplicationPackageManager;
import org.robolectric.shadows.ShadowPackageManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * Instagram links Facebook opens go to the Instagram picked in settings, or else the one Android
 * opens instagram.com links in, and to Instagram's own app otherwise (#679).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class InstagramAppTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String OFFICIAL = InstagramApp.OFFICIAL;
    /** A patched Instagram under its own package, keeping Instagram's links. */
    private static final String CLONE = "com.instagram.android.hush";
    private static final String OTHER_CLONE = "com.instagram.android.second";
    private static final String BROWSER = "com.android.chrome";
    private static final String SELF = "com.facebook.katana";

    private static final String STORY_PROFILE = "instagram://user?username=someone.here&ref=story";

    private static Context app() {
        return RuntimeEnvironment.getApplication();
    }

    @Before
    @After
    public void reset() {
        Settings.INSTAGRAM_APP.resetToDefault();
        ShadowPackageManager packages = shadowOf(app().getPackageManager());
        for (String app : Arrays.asList(OFFICIAL, CLONE, OTHER_CLONE, BROWSER)) packages.removePackage(app);
        HookStatus.clear();
    }

    private static String statusLine() {
        for (String line : HookStatus.report()) {
            if (line.startsWith(FamilyNames.RESTORE_TRUST + ":")) return line;
        }
        return null;
    }

    /** Instagram's link filter: instagram.com and www.instagram.com, as its manifest declares them. */
    private static IntentFilter instagramWeb() {
        IntentFilter filter = browsable();
        filter.addDataScheme("http");
        filter.addDataScheme("https");
        filter.addDataAuthority("instagram.com", null);
        filter.addDataAuthority("www.instagram.com", null);
        return filter;
    }

    /** Instagram's own profile link, instagram://user. */
    private static IntentFilter instagramScheme() {
        IntentFilter filter = browsable();
        filter.addDataScheme("instagram");
        filter.addDataAuthority("user", null);
        return filter;
    }

    /** A browser's filter: every web address. */
    private static IntentFilter anyWeb() {
        IntentFilter filter = browsable();
        filter.addDataScheme("http");
        filter.addDataScheme("https");
        return filter;
    }

    private static IntentFilter browsable() {
        IntentFilter filter = new IntentFilter(Intent.ACTION_VIEW);
        filter.addCategory(Intent.CATEGORY_DEFAULT);
        filter.addCategory(Intent.CATEGORY_BROWSABLE);
        return filter;
    }

    private static ComponentName links(String app) {
        return new ComponentName(app, "com.instagram.url.UrlHandlerActivity");
    }

    /** Installs [app] named [label] with one exported activity taking [filters]. */
    private static void install(String app, String label, IntentFilter... filters) {
        PackageInfo info = new PackageInfo();
        info.packageName = app;
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = app;
        info.applicationInfo.enabled = true;
        info.applicationInfo.nonLocalizedLabel = label;
        ActivityInfo activity = new ActivityInfo();
        activity.packageName = app;
        activity.name = links(app).getClassName();
        activity.exported = true;
        activity.enabled = true;
        activity.applicationInfo = info.applicationInfo;
        ShadowPackageManager packages = shadowOf(app().getPackageManager());
        packages.installPackage(info);
        // Added after the package, so the shadow keeps a filter list for it (an activity installed
        // with the package has none, and taking filters fails).
        packages.addOrUpdateActivity(activity);
        for (IntentFilter filter : filters) packages.addIntentFilterForActivity(links(app), filter);
    }

    private static void installInstagram(String app, String label) {
        install(app, label, instagramWeb(), instagramScheme());
    }

    /** Facebook's launch for [link]: aimed at Instagram's own package, with Facebook's own extras. */
    private static Intent facebooksLaunch(String link) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
        intent.setPackage(OFFICIAL);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra("access_token", "private-token");
        intent.setClipData(ClipData.newRawUri("clip", Uri.parse("content://com.facebook.katana/private")));
        return intent;
    }

    @Test
    public void theChoiceIsThePickThenAndroidsThenInstagramsOwn() {
        List<String> takers = Arrays.asList(OFFICIAL, CLONE, OTHER_CLONE);
        assertNull("with no pick and no default, a clone got the link", InstagramApp.choose("", null, takers, SELF));
        assertNull("Android's pick of Instagram's own was overridden", InstagramApp.choose("", OFFICIAL, takers, SELF));
        assertEquals("Android's pick of a clone was passed over", CLONE, InstagramApp.choose("", CLONE, takers, SELF));
        assertEquals("the pick lost to Android's", OTHER_CLONE, InstagramApp.choose(OTHER_CLONE, CLONE, takers, SELF));
        assertNull("Instagram's own as the pick lost to Android's clone", InstagramApp.choose(OFFICIAL, CLONE, takers, SELF));
        assertEquals("a pick that's gone didn't fall back to Android's", CLONE,
                InstagramApp.choose("com.gone.instagram", CLONE, takers, SELF));
        assertNull("a pick that's gone went to Instagram's own by name", InstagramApp.choose("com.gone.instagram", null, takers, SELF));
        assertNull("Android's own chooser got the link", InstagramApp.choose("", "android", takers, SELF));
        assertNull("a browser Android opens Instagram in got the link", InstagramApp.choose("", BROWSER, takers, SELF));
        assertNull("Facebook sent the link to itself", InstagramApp.choose(SELF, SELF, Arrays.asList(OFFICIAL, SELF), SELF));
        assertEquals("spaces around the pick stopped it", CLONE, InstagramApp.choose(" " + CLONE + " ", null, takers, SELF));
        assertNull(InstagramApp.choose(null, null, Collections.<String>emptyList(), SELF));
    }

    @Test
    public void theListHasEveryInstagramAndNoBrowserWithInstagramsOwnFirst() {
        installInstagram(CLONE, "HushGram");
        install(BROWSER, "Chrome", anyWeb());
        installInstagram(OFFICIAL, "Instagram");
        assertEquals(Arrays.asList(OFFICIAL, CLONE), InstagramApp.installed(app()));
        assertEquals("a clone keeps Instagram's name, so its package shows", "HushGram (" + CLONE + ")",
                InstagramApp.label(app().getPackageManager(), CLONE));
        assertEquals("an app that's gone shows its package", "com.gone.instagram",
                InstagramApp.label(app().getPackageManager(), "com.gone.instagram"));
    }

    @Test
    public void withOnlyACloneAStoryProfileOpensInItWithOnlyTheLink() {
        installInstagram(CLONE, "HushGram");
        Intent handoff = InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE));
        assertNotNull("the story's profile link stayed with Instagram's own package", handoff);
        assertEquals(links(CLONE), handoff.getComponent());
        assertEquals(Intent.ACTION_VIEW, handoff.getAction());
        assertEquals(Uri.parse(STORY_PROFILE), handoff.getData());
        assertTrue(handoff.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertNull("Facebook's extras went with it", handoff.getExtras());
        assertNull("Facebook's clip data went with it", handoff.getClipData());
        assertEquals("only the new-task flag carries over", Intent.FLAG_ACTIVITY_NEW_TASK, handoff.getFlags());
        String line = statusLine();
        assertTrue("the handoff wasn't counted: " + line, line != null && line.contains("Counted: " + InstagramApp.OPENED + " 1"));
    }

    @Test
    public void aCloneWithoutInstagramsSchemeGetsTheProfilesAddress() {
        install(CLONE, "HushGram", instagramWeb());
        Intent handoff = InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE));
        assertNotNull(handoff);
        assertEquals(links(CLONE), handoff.getComponent());
        assertEquals(Uri.parse("https://www.instagram.com/someone.here/"), handoff.getData());
        assertNull("a name that isn't a username made an address",
                InstagramApp.webProfile(Uri.parse("instagram://user?username=../x")));
    }

    @Test
    public void theStoryViewersProfileAndAFeedLinkOpenInThePickedApp() {
        installInstagram(OFFICIAL, "Instagram");
        installInstagram(CLONE, "HushGram");
        Settings.INSTAGRAM_APP.save(CLONE);
        for (String link : Arrays.asList("https://instagram.com/_u/someone.here", "https://www.instagram.com/p/ABC123/")) {
            Intent plain = new Intent(Intent.ACTION_VIEW, Uri.parse(link));
            Intent handoff = InstagramApp.open(app(), plain);
            assertNotNull(link + " stayed with Facebook", handoff);
            assertEquals(link, links(CLONE), handoff.getComponent());
            assertEquals(Uri.parse(link), handoff.getData());
            assertEquals("a launch with no new task gained one", 0, handoff.getFlags());
        }
    }

    /** What Android's getLaunchIntentForPackage answers for Instagram's own app. */
    private static Intent instagramsLaunch() {
        Intent launch = new Intent(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LAUNCHER);
        launch.setClassName(OFFICIAL, "com.instagram.mainactivity.InstagramMainActivity");
        launch.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return launch;
    }

    /**
     * #679, a story's link to an Instagram post or profile (591's story viewer, story text and photo
     * links): Facebook takes Instagram's own launch intent from Android, a MAIN naming its launcher
     * activity, puts the link on it and starts that. It goes to the pick as a link-only VIEW too. A
     * launch with no link still opens Instagram's own app, and a link Facebook aims at another app,
     * its own browser included, stays where Facebook sent it.
     */
    @Test
    public void aStorysLaunchOfInstagramWithTheLinkOpensInThePick() {
        installInstagram(OFFICIAL, "Instagram");
        installInstagram(CLONE, "HushGram");
        Settings.INSTAGRAM_APP.save(CLONE);
        String post = "https://www.instagram.com/p/ABC123/?autologin=1&utm_source=storyviewer";
        Intent launch = instagramsLaunch().setData(Uri.parse(post));
        launch.putExtra("autologin", "1");
        Intent handoff = InstagramApp.open(app(), launch);
        assertNotNull("the story's launch of Instagram's own app kept its link", handoff);
        assertEquals(links(CLONE), handoff.getComponent());
        assertEquals(Intent.ACTION_VIEW, handoff.getAction());
        assertEquals(Uri.parse(post), handoff.getData());
        assertNull("Facebook's extras went with it", handoff.getExtras());
        assertEquals("only the new-task flag carries over", Intent.FLAG_ACTIVITY_NEW_TASK, handoff.getFlags());

        assertNull("a plain launch of Instagram was taken over", InstagramApp.open(app(), instagramsLaunch()));
        Intent ownBrowser = new Intent(Intent.ACTION_VIEW, Uri.parse(post))
                .setClassName(SELF, "com.facebook.browser.lite.BrowserLiteActivity");
        assertNull("a link for Facebook's own browser was taken over", InstagramApp.open(app(), ownBrowser));
    }

    @Test
    public void instagramsOwnAsThePickOrAsTheOnlyOneLeavesTheLinkToFacebook() {
        installInstagram(OFFICIAL, "Instagram");
        assertNull("with only Instagram's own, the link was taken over",
                InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE)));
        installInstagram(CLONE, "HushGram");
        Settings.INSTAGRAM_APP.save(OFFICIAL);
        assertNull("Instagram's own as the pick was passed over", InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE)));
        String line = statusLine();
        assertFalse("a link left to Facebook was counted: " + line, line != null && line.contains("Counted"));
    }

    @Test
    public void aBrowserIsNeverAnInstagram() {
        install(BROWSER, "Chrome", anyWeb(), instagramScheme());
        assertTrue(InstagramApp.installed(app()).isEmpty());
        assertNull("a browser got Instagram's link", InstagramApp.open(app(), facebooksLaunch("https://www.instagram.com/p/ABC123/")));
        Settings.INSTAGRAM_APP.save(BROWSER);
        assertNull("a browser picked by hand got Instagram's link",
                InstagramApp.open(app(), facebooksLaunch("https://www.instagram.com/p/ABC123/")));
    }

    /**
     * The S22 of #679 (Android 16): Instagram's Open supported links is off, a clone's links are never
     * verified, and Chrome is the browser. The list still names both Instagrams, and the clone picked
     * by hand still gets the story's profile link.
     */
    @Test
    @Config(sdk = 34, shadows = UnverifiedLinksPackageManager.class)
    public void instagramsWhoseLinksArentApprovedStillMakeTheList() {
        installInstagram(CLONE, "HushGram");
        install(BROWSER, "Chrome", anyWeb());
        installInstagram(OFFICIAL, "Instagram");
        try {
            UnverifiedLinksPackageManager.on = true;
            assertEquals("Android's approved-apps filter emptied the list",
                    Arrays.asList(OFFICIAL, CLONE), InstagramApp.installed(app()));
            Settings.INSTAGRAM_APP.save(CLONE);
            Intent handoff = InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE));
            assertNotNull("the picked clone lost the link to Instagram's own", handoff);
            assertEquals(links(CLONE), handoff.getComponent());
        } finally {
            UnverifiedLinksPackageManager.on = false;
        }
    }

    /**
     * Robolectric's package manager with Android 12's rule for unverified web links on top: a query
     * for a browsable http(s) address with MATCH_DEFAULT_ONLY and no package answers only browsers
     * when no app is approved for that address (no app is, here). A query aimed at one package, or
     * without MATCH_DEFAULT_ONLY, is answered in full, as on a phone.
     */
    @Implements(className = "android.app.ApplicationPackageManager", isInAndroidSdk = false)
    public static class UnverifiedLinksPackageManager extends ShadowApplicationPackageManager {
        static volatile boolean on;

        @Implementation
        @Override
        protected List<ResolveInfo> queryIntentActivities(Intent intent, int flags) {
            List<ResolveInfo> found = super.queryIntentActivities(intent, flags);
            if (!on || !approvalApplies(intent, flags)) return found;
            Intent anyWeb = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"));
            anyWeb.addCategory(Intent.CATEGORY_BROWSABLE);
            Set<String> browsers = new HashSet<>();
            for (ResolveInfo browser : super.queryIntentActivities(anyWeb, 0)) browsers.add(browser.activityInfo.packageName);
            List<ResolveInfo> kept = new ArrayList<>();
            for (ResolveInfo taker : found) {
                if (browsers.contains(taker.activityInfo.packageName)) kept.add(taker);
            }
            return kept;
        }

        /** Android's DomainVerificationUtils.isDomainVerificationIntent, for a query with no package. */
        private static boolean approvalApplies(Intent intent, int flags) {
            Uri data = intent.getData();
            if (intent.getPackage() != null || intent.getComponent() != null || data == null) return false;
            String scheme = data.getScheme();
            if (!Intent.ACTION_VIEW.equals(intent.getAction()) || data.getHost() == null
                    || !("http".equals(scheme) || "https".equals(scheme))) return false;
            Set<String> categories = intent.getCategories();
            int count = categories == null ? 0 : categories.size();
            if (count > 2) return false;
            if (count == 2) return intent.hasCategory(Intent.CATEGORY_DEFAULT) && intent.hasCategory(Intent.CATEGORY_BROWSABLE);
            boolean defaultOnly = (flags & PackageManager.MATCH_DEFAULT_ONLY) != 0;
            return count == 1 ? intent.hasCategory(Intent.CATEGORY_BROWSABLE) && defaultOnly : defaultOnly;
        }
    }

    @Test
    public void otherLinksAndOtherIntentsAreLeftAlone() {
        installInstagram(CLONE, "HushGram");
        assertNull(InstagramApp.open(app(), new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.facebook.com/someone"))));
        assertNull(InstagramApp.open(app(), new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.threads.net/@someone"))));
        assertNull("Facebook's share to Instagram was taken over",
                InstagramApp.open(app(), new Intent(Intent.ACTION_SEND).setPackage(OFFICIAL)));
        assertNull(InstagramApp.open(app(), new Intent(Intent.ACTION_VIEW)));
        assertNull(InstagramApp.open(null, facebooksLaunch(STORY_PROFILE)));
        assertNull(InstagramApp.open(app(), null));
        assertNull("nothing Instagram's reached the pick", statusLine());
    }

    @Test
    public void pausedOrColdTheLinkStaysWithFacebook() {
        installInstagram(CLONE, "HushGram");
        for (HushfacebookPause.Reason reason : new HushfacebookPause.Reason[] {
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(reason);
            assertNull("a Hushfacebook paused by " + reason + " sent the link to a clone",
                    InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE)));
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertNull("the link went to a clone before the settings were ready",
                InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE))));
        assertNotNull("on again after the pause, the link stayed with Facebook",
                InstagramApp.open(app(), facebooksLaunch(STORY_PROFILE)));
    }
}
