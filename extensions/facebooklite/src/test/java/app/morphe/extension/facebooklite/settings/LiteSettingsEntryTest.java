/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Intent;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class LiteSettingsEntryTest {
    // android.jar's Intent keeps no extras. These are the calls take() makes.
    private static final class Shortcut extends Intent {
        final Map<String, Boolean> extras = new HashMap<>();

        @Override public boolean getBooleanExtra(String name, boolean fallback) {
            Boolean value = extras.get(name);
            return value != null ? value : fallback;
        }

        @Override public void removeExtra(String name) {
            extras.remove(name);
        }
    }

    @Test
    public void theShortcutsRequestIsTakenOnce() {
        Shortcut intent = new Shortcut();
        intent.extras.put(LiteSettingsEntry.EXTRA_OPEN_SETTINGS, true);
        assertTrue(LiteSettingsEntry.take(intent));
        assertTrue("the page waits for Lite's screen", LiteSettingsEntry.pending());
        assertFalse("the request comes off the intent", intent.extras.containsKey(LiteSettingsEntry.EXTRA_OPEN_SETTINGS));
        assertFalse("Lite building its screen again from the same intent opens nothing", LiteSettingsEntry.take(intent));
    }

    @Test
    public void litesOwnLaunchesOpenNoPage() {
        assertFalse(LiteSettingsEntry.take(null));
        assertFalse(LiteSettingsEntry.take(new Shortcut()));
        Shortcut off = new Shortcut();
        off.extras.put(LiteSettingsEntry.EXTRA_OPEN_SETTINGS, false);
        assertFalse(LiteSettingsEntry.take(off));
    }

    @Test
    public void launchersWithoutShortcutsGetAHomeScreenIconOnce() {
        assertTrue("Android 6.0 has no app shortcuts", LiteSettingsEntry.pinsHomeScreenIcon(23, false));
        assertTrue("nor has 7.0", LiteSettingsEntry.pinsHomeScreenIcon(24, false));
        assertFalse("the icon is placed once, and a removed one stays removed", LiteSettingsEntry.pinsHomeScreenIcon(24, true));
        assertFalse("7.1 has the shortcut instead", LiteSettingsEntry.pinsHomeScreenIcon(25, false));
        assertFalse(LiteSettingsEntry.pinsHomeScreenIcon(36, false));
        assertTrue(LiteSettingsEntry.PINNED_KEY.startsWith("hushfacebook_"));
    }

    @Test
    public void theRequestNamesHushfacebooksPackage() {
        assertTrue(LiteSettingsEntry.EXTRA_OPEN_SETTINGS.startsWith("app.morphe.extension.facebooklite."));
        assertTrue(LiteSettingsEntry.SHORTCUT_ID.startsWith("hushfacebook_"));
    }
}
