/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Process;

import com.facebook.breakpad.BreakpadManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowProcess;

/**
 * The settings screen's restart (#612). Facebook's native crash reporter hooks the kill a restart
 * ends with and writes a dump first, while the main thread waits; on a slow phone that ran past
 * Android's five seconds and the restart hung on "isn't responding". The reporter is uninstalled
 * before the kill, when it's running, and a failure there never stops the restart.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RestartAppTest {
    private Application app;

    @Before
    public void launchEntry() {
        BreakpadManager.reset();
        app = RuntimeEnvironment.getApplication();
        ComponentName main = new ComponentName(app.getPackageName(), app.getPackageName() + ".Main");
        ShadowPackageManager packages = shadowOf(app.getPackageManager());
        packages.addActivityIfNotPresent(main);
        IntentFilter launcher = new IntentFilter(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        packages.addIntentFilterForActivity(main, launcher);
    }

    @After
    public void reset() {
        BreakpadManager.reset();
    }

    @Test
    public void theCrashReporterIsUninstalledBeforeTheKill() {
        BreakpadManager.active = true;
        Utils.restartApp(app);
        assertEquals("the crash reporter was left hooked into the kill", 1, BreakpadManager.uninstalls);
        assertFalse("the kill came before the crash reporter was uninstalled", BreakpadManager.killedFirst);
        assertTrue("the restart didn't end the process", ShadowProcess.wasKilled(Process.myPid()));
        Intent started = shadowOf(app).getNextStartedActivity();
        assertEquals(app.getPackageName(), started.getPackage());
    }

    @Test
    public void aCrashReporterThatIsntRunningIsLeftAlone() {
        Utils.restartApp(app);
        assertEquals(0, BreakpadManager.uninstalls);
        assertTrue(ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void anUninstallThatFailsStillRestarts() {
        BreakpadManager.active = true;
        BreakpadManager.failing = true;
        Utils.restartApp(app);
        assertEquals(1, BreakpadManager.uninstalls);
        assertTrue("a failed uninstall stopped the restart", ShadowProcess.wasKilled(Process.myPid()));
    }
}
