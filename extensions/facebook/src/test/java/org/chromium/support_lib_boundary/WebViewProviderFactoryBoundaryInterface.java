/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package org.chromium.support_lib_boundary;

import android.webkit.WebView;

import java.lang.reflect.InvocationHandler;

/** The calls Hushfacebook makes of the interface Facebook 589 to 591 carry under this name. */
public interface WebViewProviderFactoryBoundaryInterface {
    InvocationHandler createWebView(WebView view);

    InvocationHandler getProfileStore();

    String[] getSupportedFeatures();
}
