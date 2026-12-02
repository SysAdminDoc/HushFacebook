/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package com.facebook.breakpad;

import android.os.Process;

import org.robolectric.shadows.ShadowProcess;

/**
 * A stand-in for Facebook's native crash reporter, under its kept name: whether it's running, and
 * what happened when it was uninstalled.
 */
public final class BreakpadManager {
    /** What {@link #isActive} answers. */
    public static boolean active;

    /** Whether {@link #uninstall} fails the way a native method missing its library does. */
    public static boolean failing;

    /** How many times {@link #uninstall} ran. */
    public static int uninstalls;

    /** Whether this process had already been killed the last time {@link #uninstall} ran. */
    public static boolean killedFirst;

    private BreakpadManager() {
    }

    public static boolean isActive() {
        return active;
    }

    public static void uninstall() {
        uninstalls++;
        killedFirst = ShadowProcess.wasKilled(Process.myPid());
        if (failing) throw new UnsatisfiedLinkError("uninstall");
    }

    /** Puts the stand-in back as it starts. */
    public static void reset() {
        active = false;
        failing = false;
        uninstalls = 0;
        killedFirst = false;
    }
}
