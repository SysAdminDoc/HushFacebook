/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Process;
import android.system.ErrnoException;
import android.system.OsConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowProcess;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The settings screen's restart (#612). It starts the app again, then ends the process, and the
 * order matters. Facebook's crash reporter catches a kill this process sends itself and writes a
 * crash report first, which takes most of a second. When that kill ran on a thread of its own, the
 * main thread was free all that time, Android handed it the new screen, and the kill then took the
 * new screen with the old process: Facebook closed to the home screen. The process now ends on the
 * thread that asked for the restart, before the restart returns, so the new screen opens in a new
 * process. The kill comes from a child process first, where the crash reporter can't catch it,
 * then from the process's own signal, and Process.killProcess only when both fail.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RestartAppTest {
    private Application app;
    private Utils.ProcessKiller outside;
    private Utils.ProcessKiller signal;
    private final List<String> steps = Collections.synchronizedList(new ArrayList<>());
    private final List<Thread> senders = Collections.synchronizedList(new ArrayList<>());
    private final CountDownLatch triedToKill = new CountDownLatch(1);

    @Before
    public void launchEntry() {
        app = RuntimeEnvironment.getApplication();
        ComponentName main = new ComponentName(app.getPackageName(), app.getPackageName() + ".Main");
        ShadowPackageManager packages = shadowOf(app.getPackageManager());
        packages.addActivityIfNotPresent(main);
        IntentFilter launcher = new IntentFilter(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        packages.addIntentFilterForActivity(main, launcher);
        outside = Utils.processKiller;
        signal = Utils.signalKiller;
        Utils.processKiller = pid -> tried("outside", pid);
        Utils.signalKiller = pid -> tried("signal", pid);
    }

    @After
    public void reset() throws InterruptedException {
        // A kill handed to another thread reaches its stand-in before the real one is put back.
        triedToKill.await(5, TimeUnit.SECONDS);
        Utils.processKiller = outside;
        Utils.signalKiller = signal;
    }

    /** A stand-in kill: notes which way ran, for which process, from where, and whether the app was started first. */
    private void tried(String way, int pid) {
        senders.add(Thread.currentThread());
        boolean started = shadowOf(app).peekNextStartedActivity() != null;
        steps.add(way + " " + pid + (started ? " after the start" : " before the start"));
        triedToKill.countDown();
    }

    @Test
    public void theProcessEndsBeforeTheRestartReturns() throws InterruptedException {
        Utils.restartApp(app);
        List<String> atReturn = new ArrayList<>(steps);
        List<Thread> sentFrom = new ArrayList<>(senders);
        triedToKill.await(5, TimeUnit.SECONDS);
        assertEquals("the kill was left for later, so the main thread was free to open the new screen in the process about to die",
                Collections.singletonList("outside " + Process.myPid() + " after the start"), atReturn);
        assertEquals("the kill ran away from the thread that asked for the restart",
                Collections.singletonList(Thread.currentThread()), sentFrom);
    }

    @Test
    public void theAppIsStartedAgainAsANewTaskBeforeTheProcessEnds() {
        Utils.restartApp(app);
        Intent started = shadowOf(app).getNextStartedActivity();
        assertEquals(app.getPackageName(), started.getPackage());
        assertEquals(app.getPackageName() + ".Main", started.getComponent().getClassName());
        assertNotEquals("the old task stayed under the new screen", 0, started.getFlags() & Intent.FLAG_ACTIVITY_CLEAR_TASK);
        assertTrue(started.hasCategory(Intent.CATEGORY_LAUNCHER));
        assertFalse("a working kill still went on to Process.killProcess", ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void anOutsideKillThatFailsFallsBackToTheProcesssOwnSignalOnTheSameThread() {
        Utils.processKiller = pid -> {
            tried("outside", pid);
            throw new IOException("no kill command");
        };
        Utils.restartApp(app);
        int pid = Process.myPid();
        assertEquals(Arrays.asList("outside " + pid + " after the start", "signal " + pid + " after the start"), steps);
        assertEquals(Arrays.asList(Thread.currentThread(), Thread.currentThread()), senders);
        assertFalse("a working signal still went on to Process.killProcess", ShadowProcess.wasKilled(pid));
    }

    @Test
    public void whenNeitherKillWorksProcessKillsIt() {
        Utils.processKiller = pid -> {
            tried("outside", pid);
            throw new IOException("no kill command");
        };
        Utils.signalKiller = pid -> {
            tried("signal", pid);
            throw new ErrnoException("kill", OsConstants.EPERM);
        };
        Utils.restartApp(app);
        assertEquals(2, steps.size());
        assertTrue("two failed kills stopped the restart", ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void aKillCommandThatComesBackCountsAsFailed() {
        File bin = new File(System.getProperty("java.home"), "bin");
        File java = new File(bin, "java.exe").isFile() ? new File(bin, "java.exe") : new File(bin, "java");
        String[] command = {java.getPath(), "-version"};
        Exception finished = failureOf(command, 60_000);
        assertTrue("a command that finished with this process alive: " + finished, finished instanceof IllegalStateException);
        Exception late = failureOf(command, 0);
        assertTrue("a command still running at the deadline: " + late, late instanceof TimeoutException);
    }

    @Test
    public void noKillGoesToAWholeProcessGroup() {
        for (int pid : new int[]{0, -1}) {
            for (Utils.ProcessKiller way : new Utils.ProcessKiller[]{Utils::killFromAnotherProcess, Utils::signalThisProcess}) {
                try {
                    way.kill(pid);
                    throw new AssertionError("a kill went to " + pid);
                } catch (IllegalArgumentException refused) {
                    // 0 is the whole process group, -1 every process; never sent.
                } catch (Exception other) {
                    throw new AssertionError("a kill to " + pid + " got past the check: " + other);
                }
            }
        }
    }

    private static Exception failureOf(String[] command, long waitMillis) {
        try {
            Utils.runKill(command, waitMillis);
        } catch (Exception failure) {
            return failure;
        }
        throw new AssertionError("the kill came back without failing");
    }
}
