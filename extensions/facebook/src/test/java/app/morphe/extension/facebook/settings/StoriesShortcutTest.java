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

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;

import java.util.Collections;

import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * The Stories shortcut (#764): off by default, a launcher entry for Facebook's own page with only
 * stories while on and this build has that screen, gone while paused or off. What it shares with the
 * other route shortcuts (room, rank, other entries) is LikesShortcutTest's to see.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class StoriesShortcutTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    @After public void restore() {
        Settings.STORIES_SHORTCUT.resetToDefault();
        PauseForTests.resume();
    }

    static boolean aStartPublishes() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        manager.removeDynamicShortcuts(Collections.singletonList(StoriesShortcut.ID));
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = StoriesShortcut.SCREEN;
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(StoriesShortcut.intent(context), info);
        StoriesShortcut.refreshNow(context);
        return shortcut(manager) != null;
    }

    private static ShortcutInfo shortcut(ShortcutManager manager) {
        for (ShortcutInfo shortcut : manager.getDynamicShortcuts()) {
            if (StoriesShortcut.ID.equals(shortcut.getId())) return shortcut;
        }
        return null;
    }

    /** The screen has no link of its own and ends on a request without extras, so the request names it and carries one. */
    @Test public void theRequestNamesFacebooksStoriesScreenAndCarriesAnExtra() {
        Context context = RuntimeEnvironment.getApplication();
        Intent request = StoriesShortcut.intent(context);
        assertEquals("com.facebook.audience.snacks.storysurface.activity.StoriesSurfaceActivity",
                request.getComponent().getClassName());
        assertEquals("the request left this install", context.getPackageName(), request.getComponent().getPackageName());
        assertNotNull(request.getExtras());
        assertTrue(request.getBooleanExtra(StoriesShortcut.MARK, false));
        assertNull(request.getData());
    }

    @Test public void itStartsOffAndIsTheEntrysOwnSwitch() {
        Context context = RuntimeEnvironment.getApplication();
        assertFalse(Settings.STORIES_SHORTCUT.savedValue());
        assertFalse(aStartPublishes());
        assertEquals(SavedShortcut.Result.OFF, StoriesShortcut.refreshNow(context));
        assertFalse(StoriesShortcut.wanted(context));
        assertTrue(PatchFamily.ENTRY_SWITCHES.contains(Settings.STORIES_SHORTCUT));
    }

    @Test public void thePublishedEntryOpensThePageAndKeepsItsExtra() {
        Settings.STORIES_SHORTCUT.save(true);
        assertTrue(aStartPublishes());
        Context context = RuntimeEnvironment.getApplication();
        assertTrue(StoriesShortcut.wanted(context));
        ShortcutInfo stories = shortcut(context.getSystemService(ShortcutManager.class));
        assertEquals("Stories", String.valueOf(stories.getShortLabel()));
        Intent opened = stories.getIntent();
        assertEquals(StoriesShortcut.SCREEN, opened.getComponent().getClassName());
        assertEquals(context.getPackageName(), opened.getComponent().getPackageName());
        assertTrue("the launcher's request lost its extra", opened.getBooleanExtra(StoriesShortcut.MARK, false));
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, opened.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Test public void aBuildWithoutTheScreenGetsNoEntryAndSaysSo() {
        Context context = RuntimeEnvironment.getApplication();
        Settings.STORIES_SHORTCUT.save(true);
        assertEquals(SavedShortcut.Result.UNAVAILABLE, StoriesShortcut.refreshNow(context));
        assertNull(shortcut(context.getSystemService(ShortcutManager.class)));
        assertFalse(StoriesShortcut.wanted(context));
        assertFalse(StoriesShortcut.open(context));
        assertEquals("Stories isn't available in this build.", StoriesShortcut.unavailable());
    }

    @Test public void aPauseTakesTheEntryAwayAndKeepsTheChoice() {
        Context context = RuntimeEnvironment.getApplication();
        Settings.STORIES_SHORTCUT.save(true);
        assertTrue(aStartPublishes());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(SavedShortcut.Result.OFF, StoriesShortcut.refreshNow(context));
        assertNull(shortcut(context.getSystemService(ShortcutManager.class)));
        assertTrue(Settings.STORIES_SHORTCUT.savedValue());
        PauseForTests.resume();
        assertTrue(aStartPublishes());
    }
}
