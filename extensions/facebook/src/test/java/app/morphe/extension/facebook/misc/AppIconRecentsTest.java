/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityManager.TaskDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowPackageManager;

import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * App icon in recent apps (#697): Facebook's task description takes the home screen icon in place
 * of its gray logo, the icon of whichever launcher entry is on, at the size Android gives a task's
 * icon. Off, paused or before the settings are read, Facebook's picture stays.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class AppIconRecentsTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    private Context context;
    private PackageManager manager;
    private ComponentName entry;
    private ComponentName picked;
    private Bitmap facebooks;

    @Before public void prepare() {
        Settings.APP_ICON.resetToDefault();
        Settings.APP_ICON_IN_RECENTS.resetToDefault();
        PauseForTests.resume();
        AppIcon.forgetForTests();
        context = RuntimeEnvironment.getApplication();
        manager = context.getPackageManager();
        String owner = context.getPackageName();
        entry = AppIcon.alias(owner, AppIconChoice.AS_PATCHED);
        picked = AppIcon.alias(owner, AppIconChoice.HUSHFACEBOOK);
        ShadowPackageManager packages = shadowOf(manager);
        IntentFilter main = new IntentFilter(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ComponentName launcher : new ComponentName[] {entry, picked}) {
            packages.addActivityIfNotPresent(launcher);
            packages.addIntentFilterForActivity(launcher, main);
        }
        // The one Morphe drew in red, the picked one in blue.
        packages.addActivityIcon(entry, new ColorDrawable(Color.RED));
        packages.addActivityIcon(picked, new ColorDrawable(Color.BLUE));
        manager.setComponentEnabledSetting(picked, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        facebooks = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        facebooks.eraseColor(Color.GRAY);
    }

    @After public void restore() {
        AppIcon.forgetForTests();
        PauseForTests.resume();
        Settings.APP_ICON.resetToDefault();
        Settings.APP_ICON_IN_RECENTS.resetToDefault();
    }

    /** For PausedHooksTest: with the switch on, Facebook's task picture becomes the home screen icon. */
    public static boolean aTaskTakesTheHomeScreenIcon() {
        AppIcon.forgetForTests();
        Context context = RuntimeEnvironment.getApplication();
        ComponentName entry = AppIcon.alias(context.getPackageName(), AppIconChoice.AS_PATCHED);
        ShadowPackageManager packages = shadowOf(context.getPackageManager());
        IntentFilter main = new IntentFilter(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        packages.addActivityIfNotPresent(entry);
        packages.addIntentFilterForActivity(entry, main);
        packages.addActivityIcon(entry, new ColorDrawable(Color.RED));
        Bitmap facebooks = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        try {
            return AppIcon.taskIcon(facebooks) != facebooks;
        } finally {
            AppIcon.forgetForTests();
        }
    }

    private int size() {
        return ((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getLauncherLargeIconSize();
    }

    private static int middle(Bitmap picture) {
        return picture.getPixel(picture.getWidth() / 2, picture.getHeight() / 2);
    }

    @Test public void offFacebooksLogoStays() {
        assertSame(facebooks, AppIcon.taskIcon(facebooks));
    }

    @Test public void onTheHomeScreenIconTakesItsPlace() {
        Settings.APP_ICON_IN_RECENTS.save(true);
        Bitmap icon = AppIcon.taskIcon(facebooks);
        assertNotSame("Facebook's logo stayed", facebooks, icon);
        assertEquals("the size Android gives a task's icon", size(), icon.getWidth());
        assertEquals(size(), icon.getHeight());
        assertEquals("the icon Morphe drew", Color.RED, middle(icon));
        assertSame("drawn once for the same icon", icon, AppIcon.taskIcon(facebooks));
        assertEquals("a task with no picture of Facebook's gets one too", Color.RED, middle(AppIcon.taskIcon(null)));
    }

    /** The picked icon's alias, once it's on, is the home screen icon, and the card follows it back. */
    @Test public void thePickedIconFollowsTheLauncherEntryThatsOn() {
        Settings.APP_ICON_IN_RECENTS.save(true);
        manager.setComponentEnabledSetting(picked, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
        manager.setComponentEnabledSetting(entry, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        assertEquals("the picked icon", Color.BLUE, middle(AppIcon.taskIcon(facebooks)));

        manager.setComponentEnabledSetting(entry, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
        manager.setComponentEnabledSetting(picked, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        assertEquals("back to the one Morphe drew", Color.RED, middle(AppIcon.taskIcon(facebooks)));
    }

    public static final class CardActivity extends Activity {
        TaskDescription card;
        ComponentName launchedAs;

        @Override public ComponentName getComponentName() {
            return launchedAs == null ? super.getComponentName() : launchedAs;
        }

        @Override public void setTaskDescription(TaskDescription description) {
            card = description;
        }
    }

    @SuppressWarnings("deprecation") // Facebook supplies a bitmap, not a resource id.
    private ActivityManager.RecentTaskInfo openTask(CardActivity activity) {
        ActivityManager.RecentTaskInfo info = CloseWhenLeftForTests.task(activity.getComponentName()).getTaskInfo();
        info.taskId = activity.getTaskId();
        info.taskDescription = new TaskDescription("Hush Book", AppIcon.taskIcon(facebooks), Color.MAGENTA);
        activity.setTaskDescription(info.taskDescription);
        return info;
    }

    private void leaveWithNewIcon(CardActivity activity) throws Exception {
        AppIcon.started();
        Settings.APP_ICON.save(AppIconChoice.HUSHFACEBOOK);
        AppIcon.stopped(activity);
        Utils.awaitBackgroundTasksForTests();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("the drawer changed", picked, AppIcons.launcher(context));
    }

    /** Android can bring this very task back from Home without another task description from Facebook. */
    @Test @SuppressWarnings("deprecation")
    public void aLauncherChangeRefreshesTheExistingCardAndKeepsItsLabelAndColor() throws Exception {
        Settings.APP_ICON_IN_RECENTS.save(true);
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            openTask(activity);
            assertEquals(Color.RED, middle(activity.card.getIcon()));
            leaveWithNewIcon(activity);
            assertEquals("the existing task still has the old icon", Color.BLUE, middle(activity.card.getIcon()));
            assertEquals("Hush Book", activity.card.getLabel());
            assertEquals(Color.MAGENTA, activity.card.getPrimaryColor());
        }
    }

    @Test @SuppressWarnings("deprecation")
    public void switchingOnAloneUpdatesTheCardWhenReturningToTheSameScreen() throws Exception {
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            openTask(activity);
            assertEquals(Color.GRAY, middle(activity.card.getIcon()));
            AppIcon.started();
            Settings.APP_ICON_IN_RECENTS.save(true);
            AppIcon.stopped(activity);
            Utils.awaitBackgroundTasksForTests();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Color.RED, middle(activity.card.getIcon()));
            TaskDescription updated = activity.card;
            AppIcon.started();
            AppIcon.stopped(activity);
            Utils.awaitBackgroundTasksForTests();
            shadowOf(Looper.getMainLooper()).idle();
            assertSame("one refresh per change", updated, activity.card);
        }
    }

    @Test @SuppressWarnings("deprecation")
    public void retryWhenAnotherActivityWasOnTopDuringAnAliasChange() throws Exception {
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            ActivityManager.RecentTaskInfo task = openTask(activity);
            AppIcon.started();
            Settings.APP_ICON_IN_RECENTS.save(true);
            AppIcon.stopped(activity);
            Utils.awaitBackgroundTasksForTests();
            shadowOf(Looper.getMainLooper()).idle();
            task.topActivity = new ComponentName(activity, Activity.class);
            leaveWithNewIcon(activity);
            assertEquals(Color.RED, middle(activity.card.getIcon()));
            task.topActivity = activity.getComponentName();
            AppIcon.started();
            AppIcon.stopped(activity);
            Utils.awaitBackgroundTasksForTests();
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals(Color.BLUE, middle(activity.card.getIcon()));
        }
    }

    @Test @SuppressWarnings("deprecation")
    public void theStockIconCanReplaceTheCardBetweenTripsHome() throws Exception {
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            openTask(activity);
            for (int i = 0; i < 2; i++) {
                AppIcon.started();
                Settings.APP_ICON_IN_RECENTS.save(true);
                AppIcon.stopped(activity);
                Utils.awaitBackgroundTasksForTests();
                shadowOf(Looper.getMainLooper()).idle();
                assertEquals(Color.RED, middle(activity.card.getIcon()));
                Settings.APP_ICON_IN_RECENTS.save(false);
                activity.setTaskDescription(new TaskDescription("Hush Book", AppIcon.taskIcon(facebooks), Color.MAGENTA));
                assertEquals(Color.GRAY, middle(activity.card.getIcon()));
            }
        }
    }

    /** The launch intent names the alias, but Android can list the activity it points to on top. */
    @Test @SuppressWarnings("deprecation")
    public void theLauncherAliasAndItsTargetAreTheSameScreen() throws Exception {
        Settings.APP_ICON_IN_RECENTS.save(true);
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            activity.launchedAs = entry;
            openTask(activity).topActivity = new ComponentName(activity, CardActivity.class);
            leaveWithNewIcon(activity);
            assertEquals("the task reports the alias target", Color.BLUE, middle(activity.card.getIcon()));
        }
    }

    @Test public void anotherScreenOnTopOfTheSameTaskKeepsItsOwnCard() throws Exception {
        Settings.APP_ICON_IN_RECENTS.save(true);
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            ActivityManager.RecentTaskInfo task = openTask(activity);
            task.topActivity = new ComponentName(activity, Activity.class);
            leaveWithNewIcon(activity);
            assertSame(task.taskDescription, activity.card);
        }
    }

    @Test public void changingTheLauncherAloneLeavesTheCardAlone() throws Exception {
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            TaskDescription original = openTask(activity).taskDescription;
            leaveWithNewIcon(activity);
            assertSame(original, activity.card);
        }
    }

    @Test public void aPauseStillChangesTheLauncherButLeavesTheCardAlone() throws Exception {
        Settings.APP_ICON_IN_RECENTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            TaskDescription original = openTask(activity).taskDescription;
            leaveWithNewIcon(activity);
            assertSame(original, activity.card);
        }
    }

    @Test public void aDifferentTaskWithTheSameActivityCannotSupplyTheLabelOrColor() throws Exception {
        Settings.APP_ICON_IN_RECENTS.save(true);
        try (ActivityController<CardActivity> controller = Robolectric.buildActivity(CardActivity.class).setup()) {
            CardActivity activity = controller.get();
            ActivityManager.RecentTaskInfo other = openTask(activity);
            other.taskId++;
            leaveWithNewIcon(activity);
            assertSame(other.taskDescription, activity.card);
        }
    }

    @Test public void pausedOrBeforeTheSettingsFacebooksLogoStays() {
        Settings.APP_ICON_IN_RECENTS.save(true);
        PauseForTests.pause(HushfacebookPause.Reason.SWITCH);
        assertSame("paused", facebooks, AppIcon.taskIcon(facebooks));
        PauseForTests.resume();
        SettingsContextRule.withoutContext(() -> assertSame("before the context is set", facebooks, AppIcon.taskIcon(facebooks)));
        assertNotNull(AppIcon.taskIcon(facebooks));
    }
}
