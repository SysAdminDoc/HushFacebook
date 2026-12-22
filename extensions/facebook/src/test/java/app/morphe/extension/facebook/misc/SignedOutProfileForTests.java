/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.webkit.WebView;

import org.chromium.support_lib_glue.SupportLibReflectionUtil;

/** A phone whose WebView keeps profiles, which Robolectric's doesn't. */
public final class SignedOutProfileForTests {
    private SignedOutProfileForTests() {
    }

    public static void installWebView() {
        SupportLibReflectionUtil.reset();
        SignedOutProfile.webView = SupportLibReflectionUtil.class::getClassLoader;
    }

    /** A WebView from before profiles: it answers, and lists no such feature. */
    public static void installOldWebView() {
        installWebView();
        SupportLibReflectionUtil.features = new String[]{"SAFE_BROWSING_ENABLE"};
    }

    public static void removeWebView() {
        SupportLibReflectionUtil.reset();
        SignedOutProfile.webView = WebView::getWebViewClassLoader;
    }

    public static boolean signedOut(WebView view) {
        return SignedOutProfile.NAME.equals(SupportLibReflectionUtil.profileOf(view));
    }
}
