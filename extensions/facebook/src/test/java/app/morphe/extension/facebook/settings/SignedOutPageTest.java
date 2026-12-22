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
import android.content.Intent;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowToast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;

import app.morphe.extension.facebook.misc.AppLockForTests;
import app.morphe.extension.facebook.misc.SignedOutProfileForTests;
import app.morphe.extension.shared.SettingsContextRule;

/**
 * A comment on Facebook's website, signed out (D#336): the page loads with cookies of its own or not
 * at all, its jump back to the app goes nowhere, a sign-in page closes it and says why, and a link
 * to another site leaves for the browser.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class SignedOutPageTest {
    private static final String ADDRESS = "https://m.facebook.com/111?comment_id=222";
    private static final String ONLY_PUBLIC = "Only public posts show replies on the web.";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private ActivityController<Activity> controller;
    private Activity screen;

    @Before
    public void start() {
        SignedOutProfileForTests.installWebView();
        ShadowToast.reset();
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        screen = controller.get();
    }

    @After
    public void restore() {
        SignedOutProfileForTests.removeWebView();
        AppLockForTests.disarm();
        controller.close();
    }

    private WebView shown() {
        assertTrue(SignedOutPage.open(screen, ADDRESS));
        WebView web = SignedOutPageForTests.web(screen);
        assertNotNull("no page", web);
        return web;
    }

    private static WebResourceRequest request(String link, boolean wholePage, boolean tapped) {
        return new WebResourceRequest() {
            @Override public Uri getUrl() { return Uri.parse(link); }
            @Override public boolean isForMainFrame() { return wholePage; }
            @Override public boolean isRedirect() { return false; }
            @Override public boolean hasGesture() { return tapped; }
            @Override public String getMethod() { return "GET"; }
            @Override public Map<String, String> getRequestHeaders() { return Collections.emptyMap(); }
        };
    }

    /** Whether [web] would load [link] itself. */
    private static boolean loads(WebView web, String link, boolean wholePage, boolean tapped) {
        return !web.getWebViewClient().shouldOverrideUrlLoading(web, request(link, wholePage, tapped));
    }

    @Test
    public void theCommentLoadsSignedOut() {
        WebView web = shown();
        assertEquals(ADDRESS, shadowOf(web).getLastLoadedUrl());
        assertTrue("it loaded with Facebook's account", SignedOutProfileForTests.signedOut(web));
        assertTrue(web.getSettings().getJavaScriptEnabled());
        assertFalse(web.getSettings().getAllowFileAccess());
        assertFalse(web.getSettings().getAllowContentAccess());

        ArrayList<View> titles = new ArrayList<>();
        View page = SignedOutPageForTests.over(screen).getDialog().getWindow().getDecorView();
        page.findViewsWithText(titles, "Facebook's website, signed out", View.FIND_VIEWS_WITH_TEXT);
        assertEquals(1, titles.size());
        assertTrue(titles.get(0) instanceof TextView);

        assertTrue("a second tap while it's open", SignedOutPage.open(screen, "https://m.facebook.com/3"));
        assertEquals(ADDRESS, shadowOf(SignedOutPageForTests.web(screen)).getLastLoadedUrl());

        ArrayList<View> close = new ArrayList<>();
        page.findViewsWithText(close, "Close", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        close.get(0).performClick();
        assertNull(SignedOutPageForTests.over(screen));
        assertTrue("its web view lives on", shadowOf(web).wasDestroyCalled());
    }

    /** Anything loaded without the profile would load as the account Facebook is signed in to. */
    @Test
    public void withNoProfileNothingLoads() {
        SignedOutProfileForTests.installOldWebView();
        assertTrue(SignedOutPage.open(screen, ADDRESS));
        assertNull("the page stayed", SignedOutPageForTests.over(screen));
    }

    @Test
    public void thePagesJumpToTheAppGoesNowhere() {
        WebView web = shown();
        assertFalse(loads(web, "fb://native_post/111?comment_id=222", true, false));
        assertFalse(loads(web, "intent://post/#Intent;scheme=fb;end", false, true));
        assertNotNull("its own jump closed it", SignedOutPageForTests.over(screen));
        assertNull("it opened something", shadowOf(screen).getNextStartedActivity());

        assertFalse("a tap on Open app", loads(web, "fb://native_post/111?comment_id=222", true, true));
        assertNull("the reader wanted the app", SignedOutPageForTests.over(screen));
        assertNull(shadowOf(screen).getNextStartedActivity());
    }

    @Test
    public void aPostThatIsntPublicSaysSoAndCloses() {
        WebView web = shown();
        assertFalse(loads(web, "https://m.facebook.com/login/?next=https%3A%2F%2Fm.facebook.com%2F111", true, false));
        assertNull(SignedOutPageForTests.over(screen));
        assertEquals(ONLY_PUBLIC, ShadowToast.getTextOfLatestToast());

        ShadowToast.reset();
        web = shown();
        assertFalse(loads(web, "https://m.facebook.com/login/", true, true));
        assertNull("a tap on Log in stayed on the page", SignedOutPageForTests.over(screen));
        assertNull("nobody asked why", ShadowToast.getTextOfLatestToast());
    }

    @Test
    public void signInPagesAreToldFromPosts() {
        for (String page : new String[]{"/login/", "/login.php", "/login/?next=https%3A%2F%2Fm.facebook.com%2F1",
                "/unified/login_via/app/?next=x", "/?next=https%3A%2F%2Fm.facebook.com%2F1", "/login/device-based/regular/login/"}) {
            assertTrue(page, SignedOutPage.signsIn(Uri.parse("https://m.facebook.com" + page)));
        }
        for (String page : new String[]{"/111?comment_id=222", "/story.php?story_fbid=1&id=2", "/login.shop/posts/5", "/", "/some.page/posts/login"}) {
            assertFalse(page, SignedOutPage.signsIn(Uri.parse("https://m.facebook.com" + page)));
        }
    }

    @Test
    public void facebooksOwnLinksStayAndOthersLeave() {
        WebView web = shown();
        assertTrue(loads(web, "https://www.facebook.com/some.page/posts/5", true, true));
        assertTrue("a frame inside the page", loads(web, "https://example.org/frame", false, false));
        assertNull(shadowOf(screen).getNextStartedActivity());

        assertFalse(loads(web, "https://lm.facebook.com/l.php?u=https%3A%2F%2Fexample.org%2Fa%3Fb%3D1%26fbclid%3Dx&h=AT0x", true, true));
        Intent browser = shadowOf(screen).getNextStartedActivity();
        assertEquals("https://example.org/a?b=1", browser.getDataString());
        assertTrue(browser.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertFalse("a look-alike host counted as Facebook", loads(web, "https://notfacebook.com/", true, true));
        assertEquals("https://notfacebook.com/", shadowOf(screen).getNextStartedActivity().getDataString());
        assertNotNull("the page went with the link", SignedOutPageForTests.over(screen));
        assertFalse("Facebook's screen closed with it", screen.isFinishing());
    }

    /** The page moves through a few addresses of its own before the reader does anything. */
    @Test
    public void backClosesItFromTheCommentAndGoesBackFromAPageAfter() {
        WebView web = shown();
        // The address asked for, then the one Facebook sends it on to: Back leaves out both.
        shadowOf(web).pushEntryToHistory(ADDRESS);
        shadowOf(web).pushEntryToHistory("https://m.facebook.com/story.php?story_fbid=111&id=9&comment_id=222");
        web.getWebViewClient().doUpdateVisitedHistory(web, web.getUrl(), false);
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 5, 5, 0);
        web.dispatchTouchEvent(down);
        down.recycle();
        shadowOf(web).pushEntryToHistory("https://m.facebook.com/some.page");
        web.getWebViewClient().doUpdateVisitedHistory(web, web.getUrl(), false);

        int there = web.copyBackForwardList().getCurrentIndex();
        SignedOutPageForTests.over(screen).getDialog().onBackPressed();
        assertNotNull("Back closed it from the page after", SignedOutPageForTests.over(screen));
        assertEquals(there - 1, web.copyBackForwardList().getCurrentIndex());

        SignedOutPageForTests.over(screen).getDialog().onBackPressed();
        assertNull("Back went to the addresses before the comment", SignedOutPageForTests.over(screen));
    }

    @Test
    public void aLockedOrClosingScreenOpensNothing() {
        AppLockForTests.arm();
        Settings.APP_LOCK.save(true);
        try {
            AppLockForTests.started(screen);
            AppLockForTests.resumed(screen);
            assertFalse("it opened over the lock", SignedOutPage.open(screen, ADDRESS));
        } finally {
            Settings.APP_LOCK.resetToDefault();
            AppLockForTests.disarm();
        }
        assertNull(SignedOutPageForTests.over(screen));
        screen.finish();
        assertFalse(SignedOutPage.open(screen, ADDRESS));
    }
}
