/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.links;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import app.morphe.extension.facebooklite.settings.LiteSettings;
import app.morphe.extension.facebooklite.settings.LiteSettingsForTests;

import org.junit.After;
import org.junit.Test;

public class LiteLinksTest {
    private static final String SITE = "https://example.com/news/story?id=7&ref=a%20b";

    @After
    public void switchesBackToDefaults() {
        LiteSettingsForTests.reset();
    }

    @Test
    public void aLinkToAnotherWebsiteGoesToTheBrowserAsItIs() {
        assertEquals(SITE, LiteLinks.destination(SITE));
        assertEquals("http://example.org/", LiteLinks.destination("http://example.org/"));
        assertEquals("https://EXAMPLE.com/A", LiteLinks.destination("https://EXAMPLE.com/A"));
    }

    @Test
    public void facebooksLinkRedirectIsTakenOff() {
        String shim = "https://l.facebook.com/l.php?u=" + encoded(SITE) + "&h=AT0abc&s=1";
        assertEquals(SITE, LiteLinks.destination(shim));
        assertEquals(SITE, LiteLinks.destination("https://lm.facebook.com/l.php?h=AT1&u=" + encoded(SITE)));
        String twice = "https://l.facebook.com/l.php?u=" + encoded("https://lm.facebook.com/l.php?u=" + encoded(SITE));
        assertEquals(SITE, LiteLinks.destination(twice));
    }

    @Test
    public void facebooksOwnPagesStayInLite() {
        for (String own : new String[] {
                "https://www.facebook.com/groups/1", "https://m.facebook.com/story.php?id=1", "https://facebook.com",
                "https://web.facebook.com/x", "https://familycenter.facebook.com/", "https://FACEBOOK.COM./x",
                "https://fb.com/x", "https://www.fb.me/x", "https://fb.watch/abc", "https://m.fbwat.ch/x",
                "https://fb.audio/x", "https://m.me/someone", "https://www.messenger.com/t/1", "https://about.meta.com/",
                "https://fb.gg/x",
                // A redirect to Facebook stays too.
                "https://l.facebook.com/l.php?u=" + encoded("https://www.facebook.com/events/1"),
        }) {
            assertNull(own, LiteLinks.destination(own));
        }
    }

    @Test
    public void namesThatOnlyLookLikeFacebooksGoToTheBrowser() {
        for (String other : new String[] {
                "https://notfacebook.com/x", "https://facebook.com.example.net/x", "https://fbcom.example/x",
                "https://example.com/l.php?u=" + encoded("https://www.facebook.com/"),
        }) {
            assertEquals(other, LiteLinks.destination(other));
        }
    }

    @Test
    public void anythingButAWebLinkStaysInLite() {
        for (String other : new String[] {
                null, "", "fblite://profile/1", "intent://x#Intent;scheme=https;end", "mailto:someone@example.com",
                "javascript:alert(1)", "ftp://example.com/x", "file:///sdcard/x", "https:///nohost", "https://exa mple.com/",
                "/l.php?u=" + encoded(SITE),
                // A redirect whose address isn't a web link stays on Facebook's own host.
                "https://l.facebook.com/l.php?u=" + encoded("javascript:alert(1)"),
                "https://l.facebook.com/l.php?u=%E0%A4%A",
        }) {
            assertNull(String.valueOf(other), LiteLinks.destination(other));
        }
    }

    @Test
    public void aRedirectIsFollowedOnlySoDeep() {
        String link = SITE;
        for (int depth = 0; depth < 9; depth++) link = "https://l.facebook.com/l.php?u=" + encoded(link);
        assertNull("nine deep, the eighth unwrap still names Facebook", LiteLinks.destination(link));
    }

    @Test
    public void theBrowserKeepsItsPageWhenTheSwitchIsOffOrAndroidRestoresIt() {
        LiteSettingsForTests.set(LiteSettings.Toggle.LINKS_IN_BROWSER, false);
        assertFalse(LiteLinks.onNewIntent(new Activity(), new Intent()));
        assertFalse(LiteLinks.onCreate(new Activity(), null));
        LiteSettingsForTests.reset();
        assertFalse("a browser built again from saved state", LiteLinks.onCreate(new Activity(), new Bundle()));
        assertFalse(LiteLinks.onNewIntent(null, new Intent()));
        assertFalse(LiteLinks.onNewIntent(new Activity(), null));
    }

    private static String encoded(String link) {
        try {
            return java.net.URLEncoder.encode(link, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
