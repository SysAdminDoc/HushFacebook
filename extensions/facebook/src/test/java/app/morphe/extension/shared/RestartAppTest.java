/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Looper;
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

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The settings screen's restart (#612). Facebook's native crash reporter takes over
 * Process.sendSignal, where Process.killProcess ends: a process sending itself SIGKILL gets a crash
 * dump first, and the sending thread waits on the dump's child. On the main thread that ran past
 * Android's five seconds, so the restart hung on "isn't responding", in 0.26.0 and in 0.27.0, which
 * uninstalled the reporter first. The restart now sends SIGKILL through libcore's kill from a thread
 * of its own, and falls back to Process.killProcess only when that fails.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class RestartAppTest {
    private Application app;
    private Executor killer;
    private Utils.ProcessKiller kill;
    private final List<Runnable> queued = new ArrayList<>();
    private final List<Integer> signalled = new ArrayList<>();

    @Before
    public void launchEntry() {
        app = RuntimeEnvironment.getApplication();
        ComponentName main = new ComponentName(app.getPackageName(), app.getPackageName() + ".Main");
        ShadowPackageManager packages = shadowOf(app.getPackageManager());
        packages.addActivityIfNotPresent(main);
        IntentFilter launcher = new IntentFilter(Intent.ACTION_MAIN);
        launcher.addCategory(Intent.CATEGORY_LAUNCHER);
        packages.addIntentFilterForActivity(main, launcher);
        killer = Utils.restartKiller;
        kill = Utils.processKiller;
        Utils.restartKiller = queued::add;
        Utils.processKiller = signalled::add;
    }

    @After
    public void reset() {
        Utils.restartKiller = killer;
        Utils.processKiller = kill;
    }

    @Test
    public void theMainThreadStartsTheAppAgainAndLeavesTheKillToAnotherThread() {
        Utils.restartApp(app);
        Intent started = shadowOf(app).getNextStartedActivity();
        assertEquals(app.getPackageName(), started.getPackage());
        assertEquals("the restart's kill wasn't handed off", 1, queued.size());
        assertTrue("the main thread sent the kill itself", signalled.isEmpty());
        assertFalse("the main thread killed the process itself", ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void theKillIsAPlainSignalNotProcessKillProcess() {
        Utils.restartApp(app);
        queued.get(0).run();
        assertEquals(Collections.singletonList(Process.myPid()), signalled);
        assertFalse("the kill went through Process.sendSignal, which the crash reporter takes over",
                ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void aSignalThatFailsStillRestarts() {
        Utils.processKiller = pid -> {
            throw new ErrnoException("kill", OsConstants.EPERM);
        };
        Utils.restartApp(app);
        queued.get(0).run();
        assertTrue("a failed signal stopped the restart", ShadowProcess.wasKilled(Process.myPid()));
    }

    @Test
    public void theKillRunsOnAThreadOfItsOwn() throws InterruptedException {
        Utils.restartKiller = killer;
        AtomicReference<Thread> sender = new AtomicReference<>();
        CountDownLatch sent = new CountDownLatch(1);
        Utils.processKiller = pid -> {
            sender.set(Thread.currentThread());
            sent.countDown();
        };
        Utils.restartApp(app);
        assertTrue("the kill never ran", sent.await(5, TimeUnit.SECONDS));
        assertNotSame(Looper.getMainLooper().getThread(), sender.get());
        assertNotSame(Thread.currentThread(), sender.get());
        assertEquals("Hushfacebook restart", sender.get().getName());
    }
}
