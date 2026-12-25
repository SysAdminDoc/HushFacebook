/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class LiteSettingsTest {
    @After
    public void backToThePreferenceFile() {
        LiteSettings.useForTests(null);
    }

    @Test
    public void everySwitchStartsOnSoAPatchDoesWhatItDidBeforeItHadOne() {
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
            assertTrue(toggle.name(), toggle.defaultValue);
            assertTrue(toggle.name() + " before Lite hands over a context", LiteSettings.get(toggle));
        }
        assertFalse("nothing is kept before Lite's first screen", LiteSettings.ready());
    }

    @Test
    public void aSwitchKeepsWhatItWasSetTo() {
        Map<String, Boolean> values = new HashMap<>();
        LiteSettings.useForTests(values);
        assertTrue(LiteSettings.ready());
        LiteSettings.set(LiteSettings.Toggle.LINKS_IN_BROWSER, false);
        assertFalse(LiteSettings.get(LiteSettings.Toggle.LINKS_IN_BROWSER));
        assertTrue("the others keep their defaults", LiteSettings.get(LiteSettings.Toggle.HIDE_SPONSORED));
        assertTrue(LiteSettings.get(LiteSettings.Toggle.VIDEO_CONTROLS));
        LiteSettings.set(LiteSettings.Toggle.LINKS_IN_BROWSER, true);
        assertTrue(LiteSettings.get(LiteSettings.Toggle.LINKS_IN_BROWSER));
    }

    @Test
    public void eachSwitchHasItsOwnKeyAndARowThatSaysWhatItDoes() {
        Set<String> keys = new HashSet<>();
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
            assertTrue(toggle.name(), keys.add(toggle.key));
            assertTrue(toggle.key, toggle.key.matches("lite_[a-z_]+"));
            String key = toggle.key.toLowerCase(Locale.ROOT);
            for (String secret : new String[] {"sid", "token", "session", "password", "cookie"}) {
                assertFalse(toggle.key + " reads like it holds a " + secret, key.contains(secret));
            }
            assertFalse(toggle.name(), toggle.title.isEmpty());
            assertTrue(toggle.name(), toggle.summary.endsWith("."));
        }
        assertEquals(3, keys.size());
    }

    @Test
    public void anUnpatchedLiteListsNoSwitch() {
        // Each patch rewrites its own answer to true. Unpatched, the page has no row to show.
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
            assertFalse(toggle.name(), toggle.patched());
        }
    }

    @Test
    public void thePreferenceFileIsHushfacebooksOwn() {
        assertEquals("hushfacebook_lite", LiteSettings.FILE);
    }
}
