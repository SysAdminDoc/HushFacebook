/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.coexist;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import app.morphe.extension.facebooklite.settings.LiteSettings;

/**
 * A Lite copy patched before #798 kept its device ID under Lite's name: the first open moves each
 * key it lacks into the file named after the copy, once, and Lite itself is left alone.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 32)
public class LiteClonePreferencesTest {
    @After
    public void forget() {
        LiteClonePreferences.forgetForTests();
    }

    private static SharedPreferences file(Context context, String name) {
        return context.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    @Test
    public void aCopyMovesWhatItKeptUnderLitesNameOnce() {
        Application copy = RuntimeEnvironment.getApplication();
        String own = copy.getPackageName();
        assertNotEquals("the test app stands in for a copy", LiteClonePreferences.LITE, own);
        assertTrue(file(copy, LiteClonePreferences.LITE).edit()
                .putString("device_id", "old-device")
                .putLong("device_id_generated_timestamp", 5L)
                .putBoolean("phone_id_synced", true)
                .putString("early_socket_connection_host", "old-host")
                .commit());
        assertTrue(file(copy, own).edit()
                .putLong("current_user_id", 42L)
                .putString("early_socket_connection_host", "kept-host")
                .commit());

        LiteClonePreferences.moveOnce(copy);

        SharedPreferences moved = file(copy, own);
        assertEquals("old-device", moved.getString("device_id", null));
        assertEquals(5L, moved.getLong("device_id_generated_timestamp", 0L));
        assertTrue(moved.getBoolean("phone_id_synced", false));
        assertEquals("a key the copy holds stays", "kept-host", moved.getString("early_socket_connection_host", null));
        assertEquals(42L, moved.getLong("current_user_id", 0L));
        assertTrue(file(copy, LiteSettings.FILE).getBoolean(LiteClonePreferences.MOVED_KEY, false));

        // Once done, a later start leaves the copy's file alone.
        assertTrue(moved.edit().remove("device_id").commit());
        LiteClonePreferences.forgetForTests();
        LiteClonePreferences.moveOnce(copy);
        assertFalse(moved.contains("device_id"));
    }

    @Test
    public void liteItselfIsLeftAlone() {
        Application app = RuntimeEnvironment.getApplication();
        Context lite = new ContextWrapper(app) {
            @Override
            public String getPackageName() {
                return LiteClonePreferences.LITE;
            }
        };
        assertTrue(file(app, LiteClonePreferences.LITE).edit().putString("device_id", "lite-device").commit());

        LiteClonePreferences.moveOnce(lite);

        assertFalse(file(app, app.getPackageName()).contains("device_id"));
        assertFalse(file(app, LiteSettings.FILE).contains(LiteClonePreferences.MOVED_KEY));
    }
}
