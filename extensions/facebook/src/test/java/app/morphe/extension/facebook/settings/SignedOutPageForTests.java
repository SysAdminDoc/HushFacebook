/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;

import org.robolectric.shadows.ShadowLooper;

/** What the signed-out page shows, for tests in other packages. */
@SuppressWarnings("deprecation") // Framework fragments, as the page.
public final class SignedOutPageForTests {
    private SignedOutPageForTests() {
    }

    /** The page over [screen], or null when none is open. */
    static SignedOutPage over(Activity screen) {
        ShadowLooper.idleMainLooper();
        screen.getFragmentManager().executePendingTransactions();
        SignedOutPage page = (SignedOutPage) screen.getFragmentManager().findFragmentByTag(SignedOutPage.TAG);
        return page == null || page.getDialog() == null || !page.getDialog().isShowing() ? null : page;
    }

    /** The web view of the page over [screen], or null when there's no page or it has none. */
    static WebView web(Activity screen) {
        SignedOutPage page = over(screen);
        return page == null ? null : web(page.getDialog().getWindow().getDecorView());
    }

    private static WebView web(View from) {
        if (from instanceof WebView) return (WebView) from;
        if (!(from instanceof ViewGroup)) return null;
        for (int i = 0; i < ((ViewGroup) from).getChildCount(); i++) {
            WebView found = web(((ViewGroup) from).getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    /** The address the page over [screen] loaded, closing it, or null when none is open. */
    public static String takeOpened(Activity screen) {
        WebView web = web(screen);
        if (web == null) return null;
        String address = shadowOf(web).getLastLoadedUrl();
        over(screen).dismissAllowingStateLoss();
        over(screen);
        return address;
    }
}
