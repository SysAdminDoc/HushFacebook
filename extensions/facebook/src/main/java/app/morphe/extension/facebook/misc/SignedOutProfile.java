/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.webkit.WebView;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.Callable;

import app.morphe.extension.shared.Logger;

/**
 * A web view with cookies of its own, so a page in it doesn't know the account Facebook's app is
 * signed in to. Android's WebView keeps such profiles since version 110 or so, and hands them out
 * through the boundary interfaces androidx.webkit is built on. Facebook ships those under their own
 * names (589 to 591), and its androidx.webkit under changed ones, so this asks the way that library
 * does: WebView's own class loader makes the provider factory, and each answer is a handler that
 * takes calls by the interface's method.
 */
public final class SignedOutProfile {
    static final String NAME = "hushfacebook_signed_out";
    /** The name WebView lists the feature under. */
    static final String FEATURE = "MULTI_PROFILE";

    private static final String GLUE = "org.chromium.support_lib_glue.SupportLibReflectionUtil";
    private static final String BOUNDARY = "org.chromium.support_lib_boundary.";
    private static final String FACTORY = "WebViewProviderFactoryBoundaryInterface";
    private static final String STORE = "ProfileStoreBoundaryInterface";
    private static final String PROVIDER = "WebViewProviderBoundaryInterface";
    private static final String PROFILE = "ProfileBoundaryInterface";

    /** Where WebView's own classes come from. Replaced in tests, which have no WebView. */
    static Callable<ClassLoader> webView = WebView::getWebViewClassLoader;

    private SignedOutProfile() {
    }

    /** Whether this phone's WebView keeps more than one profile. On the main thread. */
    public static boolean offered() {
        try {
            return offers(factory());
        } catch (Throwable missing) {
            Logger.printInfo(() -> "Signed-out page: this WebView couldn't be asked for a profile (" + kind(missing) + ")");
            return false;
        }
    }

    /**
     * Gives [view], new and not yet used for anything, the signed-out profile. False when it still
     * has the app's own, and nothing may load in it then.
     */
    public static boolean wear(WebView view) {
        try {
            InvocationHandler factory = factory();
            if (!offers(factory)) return false;
            InvocationHandler store = (InvocationHandler) ask(factory, FACTORY, "getProfileStore", new Class<?>[0]);
            ask(store, STORE, "getOrCreateProfile", new Class<?>[]{String.class}, NAME);
            InvocationHandler provider = (InvocationHandler) ask(factory, FACTORY, "createWebView", new Class<?>[]{WebView.class}, view);
            ask(provider, PROVIDER, "setProfile", new Class<?>[]{String.class}, NAME);
            InvocationHandler worn = (InvocationHandler) ask(provider, PROVIDER, "getProfile", new Class<?>[0]);
            return NAME.equals(ask(worn, PROFILE, "getName", new Class<?>[0]));
        } catch (Throwable refused) {
            Logger.printInfo(() -> "Signed-out page: this WebView gave it no profile of its own (" + kind(refused) + ")");
            return false;
        }
    }

    private static boolean offers(InvocationHandler factory) throws Throwable {
        String[] features = (String[]) ask(factory, FACTORY, "getSupportedFeatures", new Class<?>[0]);
        return features != null && Arrays.asList(features).contains(FEATURE);
    }

    private static InvocationHandler factory() throws Throwable {
        Method create = Class.forName(GLUE, false, webView.call()).getDeclaredMethod("createWebViewProviderFactory");
        return (InvocationHandler) create.invoke(null);
    }

    /** Calls [name] of the boundary interface [owner] on what [whom] stands for. */
    private static Object ask(InvocationHandler whom, String owner, String name, Class<?>[] types, Object... values) throws Throwable {
        Method method = Class.forName(BOUNDARY + owner, false, SignedOutProfile.class.getClassLoader()).getMethod(name, types);
        return whom.invoke(null, method, values);
    }

    private static String kind(Throwable failure) {
        Throwable cause = failure instanceof InvocationTargetException && failure.getCause() != null ? failure.getCause() : failure;
        return cause.getClass().getSimpleName();
    }
}
