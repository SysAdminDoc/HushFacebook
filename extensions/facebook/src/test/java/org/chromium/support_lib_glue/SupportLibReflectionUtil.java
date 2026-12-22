/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package org.chromium.support_lib_glue;

import android.webkit.WebView;

import org.chromium.support_lib_boundary.ProfileBoundaryInterface;
import org.chromium.support_lib_boundary.ProfileStoreBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderBoundaryInterface;
import org.chromium.support_lib_boundary.WebViewProviderFactoryBoundaryInterface;

import java.lang.reflect.InvocationHandler;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import static org.robolectric.Shadows.shadowOf;

/**
 * The entry Android's WebView has for androidx.webkit, over profiles kept in here. As in WebView,
 * the call comes by a method of the caller's interface and is looked up by name and parameters, a
 * profile has to exist before a web view takes it, and one that has loaded something keeps its own.
 */
public final class SupportLibReflectionUtil {
    public static String[] features = {"MULTI_PROFILE"};
    /** Set for a WebView that lists profiles and then won't hand one out. */
    public static RuntimeException refusal;
    private static final List<String> profiles = new ArrayList<>();
    private static final Map<WebView, String> worn = new WeakHashMap<>();

    private SupportLibReflectionUtil() {
    }

    public static void reset() {
        features = new String[]{"MULTI_PROFILE"};
        refusal = null;
        profiles.clear();
        worn.clear();
    }

    /** The profile [view] loads with: "Default", the app's own, until it's given another. */
    public static String profileOf(WebView view) {
        return worn.getOrDefault(view, "Default");
    }

    public static InvocationHandler createWebViewProviderFactory() {
        return handler(new WebViewProviderFactoryBoundaryInterface() {
            @Override
            public InvocationHandler createWebView(WebView view) {
                return handler(provider(view));
            }

            @Override
            public InvocationHandler getProfileStore() {
                return handler((ProfileStoreBoundaryInterface) name -> {
                    if (refusal != null) throw refusal;
                    if (!profiles.contains(name)) profiles.add(name);
                    return handler((ProfileBoundaryInterface) () -> name);
                });
            }

            @Override
            public String[] getSupportedFeatures() {
                return features;
            }
        });
    }

    private static WebViewProviderBoundaryInterface provider(WebView view) {
        return new WebViewProviderBoundaryInterface() {
            @Override
            public InvocationHandler getProfile() {
                return handler((ProfileBoundaryInterface) () -> profileOf(view));
            }

            @Override
            public void setProfile(String name) {
                if (!profiles.contains(name)) throw new IllegalArgumentException("no profile " + name);
                if (shadowOf(view).getLastLoadedUrl() != null) throw new IllegalStateException("the web view has been used");
                worn.put(view, name);
            }
        };
    }

    private static InvocationHandler handler(Object behind) {
        Map<String, java.lang.reflect.Method> calls = new HashMap<>();
        for (Class<?> each : behind.getClass().getInterfaces()) {
            for (java.lang.reflect.Method method : each.getMethods()) calls.put(method.getName(), method);
        }
        return (proxy, asked, values) -> calls.get(asked.getName()).invoke(behind, values);
    }
}
