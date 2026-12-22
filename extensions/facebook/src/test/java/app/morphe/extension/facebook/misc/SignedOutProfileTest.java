/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.webkit.WebView;

import org.chromium.support_lib_glue.SupportLibReflectionUtil;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.shared.SettingsContextRule;

/** A web view with cookies of its own (D#336), or none at all: never one with Facebook's account. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SignedOutProfileTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before
    public void start() {
        SignedOutProfileForTests.installWebView();
    }

    @After
    public void restore() {
        SignedOutProfileForTests.removeWebView();
    }

    private static WebView webView() {
        return new WebView(RuntimeEnvironment.getApplication());
    }

    @Test
    public void aNewWebViewGetsTheSignedOutProfile() {
        WebView view = webView();
        assertEquals("Default", SupportLibReflectionUtil.profileOf(view));
        assertTrue(SignedOutProfile.offered());
        assertTrue(SignedOutProfile.wear(view));
        assertEquals("hushfacebook_signed_out", SupportLibReflectionUtil.profileOf(view));
        assertTrue("the second page of a session", SignedOutProfile.wear(webView()));
    }

    @Test
    public void aWebViewFromBeforeProfilesSaysNo() {
        SignedOutProfileForTests.installOldWebView();
        assertFalse(SignedOutProfile.offered());
        assertFalse(SignedOutProfile.wear(webView()));
    }

    /** No WebView on the phone, or one being updated: its class loader has no such entry. */
    @Test
    public void aMissingWebViewSaysNo() {
        SignedOutProfile.webView = () -> ClassLoader.getSystemClassLoader().getParent();
        assertFalse(SignedOutProfile.offered());
        assertFalse(SignedOutProfile.wear(webView()));
        SignedOutProfile.webView = () -> {
            throw new IllegalStateException("no WebView installed");
        };
        assertFalse(SignedOutProfile.offered());
        assertFalse(SignedOutProfile.wear(webView()));
    }

    @Test
    public void aRefusalIsANo() {
        SupportLibReflectionUtil.refusal = new IllegalStateException("not now");
        assertTrue(SignedOutProfile.offered());
        WebView view = webView();
        assertFalse(SignedOutProfile.wear(view));
        assertEquals("Default", SupportLibReflectionUtil.profileOf(view));

        SupportLibReflectionUtil.refusal = null;
        WebView used = webView();
        used.loadUrl("https://m.facebook.com/");
        assertFalse("one that has loaded something keeps Facebook's account", SignedOutProfile.wear(used));
    }
}
