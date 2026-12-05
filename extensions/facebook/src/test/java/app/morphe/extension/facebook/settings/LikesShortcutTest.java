/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.settings;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.net.Uri;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
 * The Likes and reactions shortcut (#677): off by default, a launcher entry for the Activity log's
 * Likes and reactions route while on and this build opens it, never in place of another entry,
 * gone while paused or off, and side by side with the Watch history one.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class LikesShortcutTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    @After public void restore() {
        Settings.LIKES_SHORTCUT.resetToDefault();
        Settings.WATCH_HISTORY_SHORTCUT.resetToDefault();
        PauseForTests.resume();
    }

    static boolean aStartPublishes() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        manager.removeDynamicShortcuts(Collections.singletonList(LikesShortcut.ID));
        addRoute(context, LikesShortcut.intent(context));
        LikesShortcut.refreshNow(context);
        return shortcut(manager, LikesShortcut.ID) != null;
    }

    private static void addRoute(Context context, Intent intent) {
        ResolveInfo info = new ResolveInfo();
        info.activityInfo = new ActivityInfo();
        info.activityInfo.packageName = context.getPackageName();
        info.activityInfo.name = context.getPackageName() + ".IntentUriHandler";
        shadowOf(context.getPackageManager()).addResolveInfoForIntent(intent, info);
    }

    private static ShortcutInfo shortcut(ShortcutManager manager, String id) {
        for (ShortcutInfo shortcut : manager.getDynamicShortcuts()) {
            if (id.equals(shortcut.getId())) return shortcut;
        }
        return null;
    }

    private static ShortcutInfo stock(Context context, String id, int rank) {
        return new ShortcutInfo.Builder(context, id).setShortLabel(id)
                .setIntent(new Intent(Intent.ACTION_MAIN).setPackage(context.getPackageName()))
                .setRank(rank).build();
    }

    @Test public void theRouteIsTheActivityLogFilteredToLikesAndReactions() {
        Context context = RuntimeEnvironment.getApplication();
        Intent route = LikesShortcut.intent(context);
        assertEquals(Intent.ACTION_VIEW, route.getAction());
        assertEquals("fb", route.getData().getScheme());
        assertEquals("activitylog", route.getData().getHost());
        assertEquals("LIKEDPOSTS", route.getData().getQueryParameter("category_key"));
        assertEquals(Uri.parse("fb://activitylog?category_key=LIKEDPOSTS"), route.getData());
        assertEquals("the route left this install", context.getPackageName(), route.getPackage());
    }

    @Test public void defaultOffLeavesFacebooksEntriesAlone() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        ShortcutInfo entry = stock(context, "notifications", 2);
        manager.addDynamicShortcuts(Collections.singletonList(entry));
        assertFalse(Settings.LIKES_SHORTCUT.savedValue());
        assertEquals(SavedShortcut.Result.OFF, LikesShortcut.refreshNow(context));
        assertEquals(Collections.singletonList(entry), manager.getDynamicShortcuts());
        assertTrue(PatchFamily.ENTRY_SWITCHES.contains(Settings.LIKES_SHORTCUT));
    }

    @Test public void publishedEntryOpensYourLikesAndReactionsInThisInstall() {
        Settings.LIKES_SHORTCUT.save(true);
        assertTrue(aStartPublishes());
        Context context = RuntimeEnvironment.getApplication();
        ShortcutInfo likes = shortcut(context.getSystemService(ShortcutManager.class), LikesShortcut.ID);
        assertEquals("fb://activitylog?category_key=LIKEDPOSTS", likes.getIntent().getDataString());
        assertEquals(Intent.ACTION_VIEW, likes.getIntent().getAction());
        assertEquals(context.getPackageName(), likes.getIntent().getComponent().getPackageName());
        assertEquals("Likes and reactions", String.valueOf(likes.getShortLabel()));
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, likes.getIntent().getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    @Test public void itSitsBesideTheWatchHistoryEntryWithoutTakingItsPlace() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        Settings.WATCH_HISTORY_SHORTCUT.save(true);
        Settings.LIKES_SHORTCUT.save(true);
        addRoute(context, WatchHistoryShortcut.intent(context));
        assertEquals(SavedShortcut.Result.PUBLISHED, WatchHistoryShortcut.refreshNow(context));
        assertTrue(aStartPublishes());
        ShortcutInfo watched = shortcut(manager, WatchHistoryShortcut.ID);
        ShortcutInfo likes = shortcut(manager, LikesShortcut.ID);
        assertNotNull(watched);
        assertNotNull(likes);
        assertNotEquals(watched.getRank(), likes.getRank());
        Settings.LIKES_SHORTCUT.save(false);
        assertEquals(SavedShortcut.Result.OFF, LikesShortcut.refreshNow(context));
        assertNull(shortcut(manager, LikesShortcut.ID));
        assertNotNull("turning Likes and reactions off took Watch history with it", shortcut(manager, WatchHistoryShortcut.ID));
    }

    @Test public void fullLauncherNeverEvictsFacebooksEntries() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        List<ShortcutInfo> entries = new ArrayList<>();
        for (int i = 0; i < manager.getMaxShortcutCountPerActivity(); i++) entries.add(stock(context, "stock" + i, i));
        manager.addDynamicShortcuts(entries);
        List<ShortcutInfo> before = new ArrayList<>(manager.getDynamicShortcuts());
        addRoute(context, LikesShortcut.intent(context));
        Settings.LIKES_SHORTCUT.save(true);
        assertEquals(SavedShortcut.Result.NO_ROOM, LikesShortcut.refreshNow(context));
        assertEquals(before, manager.getDynamicShortcuts());
        assertNull(shortcut(manager, LikesShortcut.ID));
    }

    @Test public void missingRouteLeavesOtherShortcutsIntact() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        ShortcutInfo entry = stock(context, "notifications", 0);
        manager.addDynamicShortcuts(Collections.singletonList(entry));
        Settings.LIKES_SHORTCUT.save(true);
        assertEquals(SavedShortcut.Result.UNAVAILABLE, LikesShortcut.refreshNow(context));
        assertEquals(Collections.singletonList(entry), manager.getDynamicShortcuts());
        assertFalse(LikesShortcut.wanted(context));
        assertFalse(LikesShortcut.open(context));
        assertEquals("Likes and reactions isn't available in this build.", LikesShortcut.unavailable());
    }

    @Test public void pauseRemovesTheEntryAndResumeKeepsTheChoice() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        Settings.LIKES_SHORTCUT.save(true);
        assertTrue(aStartPublishes());
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertEquals(SavedShortcut.Result.OFF, LikesShortcut.refreshNow(context));
        assertNull(shortcut(manager, LikesShortcut.ID));
        assertTrue(Settings.LIKES_SHORTCUT.savedValue());
        PauseForTests.resume();
        assertTrue(aStartPublishes());
    }

    @Test public void languageChangeRelabelsTheEntry() {
        Context context = RuntimeEnvironment.getApplication();
        ShortcutManager manager = context.getSystemService(ShortcutManager.class);
        Settings.LIKES_SHORTCUT.save(true);
        assertTrue(aStartPublishes());
        RuntimeEnvironment.setQualifiers("+es");
        assertEquals(SavedShortcut.Result.PUBLISHED, LikesShortcut.refreshNow(context));
        assertEquals("Me gusta y reacciones", String.valueOf(shortcut(manager, LikesShortcut.ID).getShortLabel()));
        assertEquals(1, manager.getDynamicShortcuts().size());
    }
}
