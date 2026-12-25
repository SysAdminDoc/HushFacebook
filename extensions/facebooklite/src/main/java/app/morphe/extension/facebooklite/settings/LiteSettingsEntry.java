/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.settings;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.Collections;

/**
 * How Lite's Hushfacebook settings page opens. Lite draws its own screens, with no room for a row
 * of ours, so the way in is a launcher shortcut: hold Lite's icon on the home screen and tap
 * Hushfacebook. It starts Lite's launcher activity with {@link #EXTRA_OPEN_SETTINGS}, and the page
 * opens over Lite once that activity is on screen. The patch calls {@link #onCreate} at the top of
 * that activity's onCreate and {@link #onNewIntent} from its onNewIntent, since Lite keeps one
 * instance of it.
 */
public final class LiteSettingsEntry {
    private static final String TAG = "morphe: LiteSettings";

    /** Asks Lite's launcher activity to open the settings page. */
    public static final String EXTRA_OPEN_SETTINGS = "app.morphe.extension.facebooklite.OPEN_SETTINGS";

    static final String SHORTCUT_ID = "hushfacebook_lite_settings";

    /** A request is waiting for Lite's launcher activity to come on screen. */
    private static volatile boolean pending;
    private static volatile boolean watching;
    private static volatile boolean published;

    private LiteSettingsEntry() {
    }

    /** Called first thing in Lite's launcher activity's onCreate, before Lite's own code runs. */
    public static void onCreate(Activity activity) {
        if (activity == null) return;
        try {
            LiteSettings.attach(activity);
            watch(activity);
            take(activity.getIntent());
            if (!published) {
                published = true;
                Context app = activity.getApplicationContext();
                new Thread(() -> publishShortcut(app), "HushLiteShortcut").start();
            }
        } catch (RuntimeException failure) {
            Log.w(TAG, "The settings entry didn't start (" + failure.getClass().getSimpleName() + ")");
        }
    }

    /** Called from Lite's launcher activity's onNewIntent, when the shortcut finds Lite open. */
    public static void onNewIntent(Activity activity, Intent intent) {
        if (activity == null) return;
        try {
            LiteSettings.attach(activity);
            watch(activity);
            take(intent);
        } catch (RuntimeException failure) {
            Log.w(TAG, "The settings entry missed a new intent (" + failure.getClass().getSimpleName() + ")");
        }
    }

    /**
     * Whether [intent] asks for the settings page. The request comes off the intent, so Lite
     * building its screen again from the same intent doesn't open the page a second time.
     */
    static boolean take(Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_OPEN_SETTINGS, false)) return false;
        intent.removeExtra(EXTRA_OPEN_SETTINGS);
        pending = true;
        return true;
    }

    /** Whether a request waits for the screen, for tests. */
    static boolean pending() {
        return pending;
    }

    /** Opens the page over the first Lite screen that comes up after a request. */
    private static void watch(Activity activity) {
        if (watching) return;
        Application application = activity.getApplication();
        if (application == null) return;
        watching = true;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity resumed) {
                if (!pending) return;
                pending = false;
                new Handler(Looper.getMainLooper()).post(() -> LiteSettingsPage.show(resumed));
            }

            @Override
            public void onActivityCreated(Activity created, Bundle state) {
            }

            @Override
            public void onActivityStarted(Activity started) {
            }

            @Override
            public void onActivityPaused(Activity paused) {
            }

            @Override
            public void onActivityStopped(Activity stopped) {
            }

            @Override
            public void onActivitySaveInstanceState(Activity saving, Bundle state) {
            }

            @Override
            public void onActivityDestroyed(Activity destroyed) {
            }
        });
    }

    /** Adds the Hushfacebook shortcut beside Lite's own, on Android 7.1 and newer. */
    private static void publishShortcut(Context app) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1 || app == null) return;
        try {
            ShortcutManager manager = app.getSystemService(ShortcutManager.class);
            Intent launch = app.getPackageManager().getLaunchIntentForPackage(app.getPackageName());
            if (manager == null || launch == null || launch.getComponent() == null) return;
            Intent open = new Intent(Intent.ACTION_MAIN)
                    .setComponent(launch.getComponent())
                    .putExtra(EXTRA_OPEN_SETTINGS, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ShortcutInfo shortcut = new ShortcutInfo.Builder(app, SHORTCUT_ID)
                    .setShortLabel("Hushfacebook")
                    .setLongLabel("Hushfacebook settings")
                    .setIcon(Icon.createWithResource(app, app.getApplicationInfo().icon))
                    .setIntent(open)
                    .build();
            // Adds it, or updates the one already there, and leaves Lite's own shortcuts alone.
            manager.addDynamicShortcuts(Collections.singletonList(shortcut));
        } catch (RuntimeException failure) {
            // IllegalArgumentException: Lite's own shortcuts fill the launcher's limit.
            Log.w(TAG, "The settings shortcut wasn't added (" + failure.getClass().getSimpleName() + ")");
        }
    }
}
