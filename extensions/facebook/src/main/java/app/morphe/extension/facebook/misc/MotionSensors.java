/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import android.hardware.Sensor;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;

import androidx.annotation.Nullable;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;

/**
 * Where the Hold back analytics uploads patch sends Facebook's sensor registrations, for its motion
 * sensor switch (#660).
 *
 * <p>From its first seconds Facebook keeps motion sensors running for as long as it's open: two for
 * shake to report a problem, registered whether or not that's turned off in Facebook's settings (one
 * at the start, one each screen registers as it resumes), and one for the device-signal collector
 * that records how the phone is held and moved. A phone gesture that needs the same sensor (Moto's
 * chop for the flashlight) stops working while Facebook holds it. The patch marks those listener
 * classes {@link Held} and sends every registerListener call here.
 * Only a {@link Held} listener is held back: camera, AR and 360 video listeners register as before.
 *
 * <p>Each method stands in for one SensorManager.registerListener overload: the manager first, then
 * that overload's own parameters, and the same answer. While the switch holds a marked listener, it
 * answers true without registering, so Facebook takes the listener as started and doesn't try again,
 * and its later unregister of a listener that was never registered does nothing. It fails open: the
 * switch off, a pause, settings that aren't ready yet, or a failure in here, and Facebook registers as
 * it would have.
 */
public final class MotionSensors {
    /**
     * What the patch adds to the listener classes it holds back: shake to report's two and the
     * device-signal collector's. It declares nothing.
     */
    public interface Held {
    }

    /** The diagnostic counter route: each marked registration Facebook asked for, and the ones held back. */
    static final String ROUTE = "Motion sensors";

    /** What a held registration is counted under. */
    static final String HELD = "Listeners not registered";

    private MotionSensors() {
    }

    /** Stands in for {@code registerListener(SensorEventListener, Sensor, int)}. */
    public static boolean register(SensorManager manager, SensorEventListener listener, @Nullable Sensor sensor,
                                   int period) {
        if (held(listener, sensor)) return true;
        return manager.registerListener(listener, sensor, period);
    }

    /** Stands in for {@code registerListener(SensorEventListener, Sensor, int, Handler)}. */
    public static boolean registerOn(SensorManager manager, SensorEventListener listener, @Nullable Sensor sensor,
                                     int period, @Nullable Handler handler) {
        if (held(listener, sensor)) return true;
        return manager.registerListener(listener, sensor, period, handler);
    }

    /** Stands in for {@code registerListener(SensorEventListener, Sensor, int, int)}. */
    public static boolean registerBatched(SensorManager manager, SensorEventListener listener, @Nullable Sensor sensor,
                                          int period, int latency) {
        if (held(listener, sensor)) return true;
        return manager.registerListener(listener, sensor, period, latency);
    }

    /** Stands in for {@code registerListener(SensorEventListener, Sensor, int, int, Handler)}. */
    public static boolean registerBatchedOn(SensorManager manager, SensorEventListener listener,
                                            @Nullable Sensor sensor, int period, int latency,
                                            @Nullable Handler handler) {
        if (held(listener, sensor)) return true;
        return manager.registerListener(listener, sensor, period, latency, handler);
    }

    /** True when the switch holds back [listener], one of the marked always-on ones. Never throws. */
    static boolean held(@Nullable SensorEventListener listener, @Nullable Sensor sensor) {
        if (!(listener instanceof Held)) return false;
        try {
            HookStatus.invoked(FamilyNames.ANALYTICS_UPLOADS);
            FeedFilterCounters.sawList(ROUTE, 1);
            if (!Utils.settingsReady() || !Settings.HOLD_MOTION_SENSORS.get()) return false;
            FeedFilterCounters.removed(ROUTE, 1, HELD);
            Logger.printDebug(() -> "Motion sensors: didn't start Facebook's "
                    + (sensor == null ? "missing sensor" : sensor.getStringType()) + " listener");
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.ANALYTICS_UPLOADS, "motion sensor registration", failure);
            return false;
        }
    }
}
