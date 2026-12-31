/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PermissionInfo;

import app.morphe.extension.shared.SettingsContextRule;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class GmsCoreTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private final Context context = RuntimeEnvironment.getApplication();

    @After public void removeMicroG() {
        GmsCore.vendorForTests = null;
        shadowOf(context.getPackageManager()).removePackage(GmsCore.MORPHE_PACKAGE);
        shadowOf(context.getPackageManager()).removePackage(GmsCore.MICROG_RE_PACKAGE);
        saved().edit().clear().commit();
        context.getSharedPreferences(GmsCore.OWN_STORE, Context.MODE_PRIVATE).edit().clear().commit();
    }

    private static final String TOKEN = "|T|622912139302|*";

    private SharedPreferences saved() {
        return context.getSharedPreferences(GmsCore.TOKEN_STORE, Context.MODE_PRIVATE);
    }

    private void installAt(String packageName, long firstInstall, long lastUpdate) {
        PackageInfo microG = new PackageInfo();
        microG.packageName = packageName;
        microG.firstInstallTime = firstInstall;
        microG.lastUpdateTime = lastUpdate;
        shadowOf(context.getPackageManager()).installPackage(microG);
    }

    /** Facebook registers through the MicroG that's there: Firebase saves what it got, as it does in 591. */
    private void register() {
        saved().edit().putString(TOKEN, "{\"token\":\"t\",\"appVersion\":\"708120120\",\"timestamp\":1}")
                .putString("|S|cre", "1").commit();
    }

    /** One Facebook start, and whether the saved push registration is still there after it. */
    private boolean keptByAStart() {
        GmsCore.renewPushToken(context);
        assertEquals("the app's own identity went too", "1", saved().getString("|S|cre", null));
        return saved().contains(TOKEN);
    }

    /**
     * Firebase reuses a saved push registration for seven days whoever issued it, so one from a
     * MicroG that's gone meant no notifications for up to a week. Installing MicroG again or moving
     * to the other one drops it. A later start, or an update of MicroG in place, leaves it alone.
     */
    @Test public void aPushRegistrationGoesOnlyWhenItsMicroGDoes() {
        installAt(GmsCore.MORPHE_PACKAGE, 1_000, 1_000);
        register();
        assertFalse("nothing says which MicroG it came from", keptByAStart());
        register();
        assertTrue("a plain start dropped it", keptByAStart());
        installAt(GmsCore.MORPHE_PACKAGE, 1_000, 2_000);
        assertTrue("an update in place dropped it", keptByAStart());
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms, installed, push registration "
                + "renewed after a MicroG change: 1", GmsCore.readiness(context));

        shadowOf(context.getPackageManager()).removePackage(GmsCore.MORPHE_PACKAGE);
        assertTrue("without a MicroG there's nobody to ask for another", keptByAStart());
        installAt(GmsCore.MORPHE_PACKAGE, 3_000, 3_000);
        assertFalse("MicroG installed again kept the old registration", keptByAStart());
        register();
        assertTrue(keptByAStart());

        // The other MicroG was on the phone all along, and the build was patched again for it.
        installAt(GmsCore.MICROG_RE_PACKAGE, 500, 500);
        assertTrue("another MicroG beside it is no change", keptByAStart());
        GmsCore.vendorForTests = GmsCore.MICROG_RE_VENDOR;
        assertFalse("a build for the other MicroG kept the old registration", keptByAStart());
        assertTrue(GmsCore.readiness(context), GmsCore.readiness(context).endsWith("renewed after a MicroG change: 3"));
    }

    /** With nothing saved yet a start only notes the MicroG, and the report has nothing to add. */
    @Test public void aStartWithNoRegistrationCountsNothing() {
        installAt(GmsCore.MORPHE_PACKAGE, 1_000, 1_000);
        GmsCore.renewPushToken(context);
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms, installed", GmsCore.readiness(context));
        register();
        assertTrue("the registration made after it went", keptByAStart());
    }

    private void install(String packageName) {
        PackageInfo microG = new PackageInfo();
        microG.packageName = packageName;
        shadowOf(context.getPackageManager()).installPackage(microG);
    }

    private void installMicroG() {
        install(GmsCore.MORPHE_PACKAGE);
    }

    @Test public void withMicroGTheCheckPassesSoFacebookUsesIt() {
        installMicroG();
        assertEquals("ConnectionResult.SUCCESS", 0, GmsCore.availability(context));
    }

    @Test public void withMicroGTheFrameworkProviderStepsAsideForIt() {
        installMicroG();
        assertTrue("sign-in goes to MicroG's provider", GmsCore.signsInThroughMicroG());
    }

    @Test public void withoutMicroGTheFrameworkProviderAnswersForItself() {
        assertFalse("a password manager can still offer a saved login", GmsCore.signsInThroughMicroG());
    }

    @Test public void beforeTheApplicationHasAContextTheFrameworkProviderAnswersForItself() {
        installMicroG();
        SettingsContextRule.withoutContext(() -> assertFalse(GmsCore.signsInThroughMicroG()));
    }

    private void sendPermission(String owner, int protection) {
        PermissionInfo send = new PermissionInfo();
        send.name = GmsCore.MORPHE_VENDOR + GmsCore.SEND_PERMISSION;
        send.packageName = owner;
        send.protectionLevel = protection;
        shadowOf(context.getPackageManager()).addPermissionInfo(send);
    }

    /** #801: Facebook's push receiver lets MicroG's pushes through only when MicroG itself owns the send permission. */
    @Test public void pushesAreTrustedOnlyFromTheMicroGThatOwnsTheSendPermission() {
        assertFalse("no send permission at all", GmsCore.trustsPush(context));
        sendPermission(GmsCore.MORPHE_PACKAGE, PermissionInfo.PROTECTION_SIGNATURE);
        assertTrue("Morphe MicroG owns it, signature only", GmsCore.trustsPush(context));
        assertFalse("before Facebook hands over a Context", GmsCore.trustsPush(null));
        sendPermission(GmsCore.MORPHE_PACKAGE, PermissionInfo.PROTECTION_NORMAL);
        assertFalse("any app could hold it", GmsCore.trustsPush(context));
        sendPermission("com.example.first", PermissionInfo.PROTECTION_SIGNATURE);
        assertFalse("another app defined it first", GmsCore.trustsPush(context));
        sendPermission(GmsCore.MORPHE_PACKAGE, PermissionInfo.PROTECTION_SIGNATURE);
        GmsCore.vendorForTests = GmsCore.MICROG_RE_VENDOR;
        assertFalse("a MicroG 7 build asks about microG-RE's permission", GmsCore.trustsPush(context));
    }

    @Test public void withoutMicroGTheCheckSaysPlayServicesIsMissing() {
        assertEquals("ConnectionResult.SERVICE_MISSING", 1, GmsCore.availability(context));
    }

    @Test public void realPlayServicesAloneDoesNotCount() {
        install("com.google.android.gms");
        try {
            assertEquals("the reroute only talks to MicroG", 1, GmsCore.availability(context));
        } finally {
            shadowOf(context.getPackageManager()).removePackage("com.google.android.gms");
        }
    }

    /** #782: as built, the extension talks to Morphe MicroG, MicroG 8's app.morphe package, and microG-RE doesn't count. */
    @Test public void asBuiltOnlyMorpheMicroGCounts() {
        assertEquals("app.morphe", GmsCore.vendor());
        install(GmsCore.MICROG_RE_PACKAGE);
        assertEquals("microG-RE doesn't stand in for Morphe MicroG", 1, GmsCore.availability(context));
        install("app.morphe.android.gms");
        assertEquals(0, GmsCore.availability(context));
    }

    /** #782: patched for microG-RE (MicroG 7), only its app.revanced package counts. */
    @Test public void patchedForMicroG7OnlyMicroGReCounts() {
        GmsCore.vendorForTests = GmsCore.MICROG_RE_VENDOR;
        install(GmsCore.MORPHE_PACKAGE);
        assertEquals(1, GmsCore.availability(context));
        assertFalse(GmsCore.signsInThroughMicroG());
        install("app.revanced.android.gms");
        assertEquals(0, GmsCore.availability(context));
        assertTrue(GmsCore.signsInThroughMicroG());
    }

    /** #782: the report names the MicroG the build talks to, and what to install when the phone lacks it. */
    @Test public void readinessNamesTheMicroGAndWhatToInstall() {
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms, not installed: install Morphe MicroG "
                + "(MicroG 8) for push notifications", GmsCore.readiness(context));
        install(GmsCore.MICROG_RE_PACKAGE);
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms, not installed: install Morphe MicroG "
                + "(MicroG 8) for push notifications, or patch again with GmsCore support's MicroG option on microG-RE "
                + "(MicroG 7), which this phone has", GmsCore.readiness(context));
        install(GmsCore.MORPHE_PACKAGE);
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms, installed", GmsCore.readiness(context));
        assertEquals("talks to Morphe MicroG (MicroG 8), app.morphe.android.gms", GmsCore.readiness(null));
    }

    /** #782: a MicroG 7 build says so, and points at Morphe MicroG when that's what the phone has. */
    @Test public void readinessOfAMicroG7Build() {
        GmsCore.vendorForTests = GmsCore.MICROG_RE_VENDOR;
        install(GmsCore.MORPHE_PACKAGE);
        assertEquals("talks to microG-RE (MicroG 7), app.revanced.android.gms, not installed: install microG-RE "
                + "(MicroG 7) for push notifications, or patch again with GmsCore support's MicroG option on Morphe "
                + "MicroG (MicroG 8), which this phone has", GmsCore.readiness(context));
        install(GmsCore.MICROG_RE_PACKAGE);
        assertEquals("talks to microG-RE (MicroG 7), app.revanced.android.gms, installed", GmsCore.readiness(context));
    }
}
