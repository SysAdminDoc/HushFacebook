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

import java.util.EnumSet;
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
    public void theFirstThreeSwitchesStartOnAndTheTabSwitchesOff() {
        // The first three patches worked before they had a switch. Nobody's tab bar changes unasked.
        Set<LiteSettings.Toggle> on = EnumSet.of(LiteSettings.Toggle.HIDE_SPONSORED,
                LiteSettings.Toggle.VIDEO_CONTROLS, LiteSettings.Toggle.LINKS_IN_BROWSER);
        for (LiteSettings.Toggle toggle : LiteSettings.Toggle.values()) {
            assertEquals(toggle.name(), on.contains(toggle), toggle.defaultValue);
            assertEquals(toggle.name() + " before Lite hands over a context", on.contains(toggle), LiteSettings.get(toggle));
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
        assertEquals(5, keys.size());
    }

    @Test
    public void aMarkIsKeptOnceThereIsAFileForIt() {
        assertFalse("no file before Lite's first screen", LiteSettings.mark("a_mark"));
        assertFalse(LiteSettings.marked("a_mark"));
        LiteSettings.useForTests(new HashMap<>());
        assertFalse(LiteSettings.marked("a_mark"));
        assertTrue(LiteSettings.mark("a_mark"));
        assertTrue(LiteSettings.marked("a_mark"));
        assertFalse(LiteSettings.marked("another_mark"));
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
