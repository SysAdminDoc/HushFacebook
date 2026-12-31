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
