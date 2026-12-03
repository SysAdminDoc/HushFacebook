/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebook.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSensor;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.facebook.settings.FamilyNames;
import app.morphe.extension.facebook.settings.PatchFamily;
import app.morphe.extension.facebook.settings.Settings;
import app.morphe.extension.shared.SettingsContextRule;
import app.morphe.extension.shared.diagnostics.FeedFilterCounters;
import app.morphe.extension.shared.diagnostics.HookStatus;
import app.morphe.extension.shared.settings.HushfacebookPause;
import app.morphe.extension.shared.settings.PauseForTests;

/**
 * The stand-ins for SensorManager.registerListener (#660): while the motion sensor switch is on they
 * leave Facebook's two marked always-on listeners unregistered and answer that they started, and every
 * other listener, or any listener with the switch off, registers as before.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MotionSensorsTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    /** Like shake to report's and the device-signal collector's listeners once the patch marks them. */
    private static final class AlwaysOn implements SensorEventListener, MotionSensors.Held {
        @Override public void onSensorChanged(SensorEvent event) {
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }

    /** Like a camera or 360 video listener, which the patch doesn't mark. */
    private static final class Unmarked implements SensorEventListener {
        @Override public void onSensorChanged(SensorEvent event) {
        }

        @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }

    private SensorManager manager;
    private Sensor accelerometer;
    private Handler handler;

    @Before
    public void turnTheSwitchOn() {
        Settings.HOLD_MOTION_SENSORS.save(true);
        manager = (SensorManager) RuntimeEnvironment.getApplication().getSystemService(Context.SENSOR_SERVICE);
        accelerometer = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER);
        shadowOf(manager).addSensor(accelerometer);
        handler = new Handler(Looper.getMainLooper());
    }

    @After
    public void restore() {
        PauseForTests.resume();
        Settings.HOLD_MOTION_SENSORS.resetToDefault();
        Settings.HOLD_ANALYTICS_UPLOADS.resetToDefault();
        FeedFilterCounters.clear();
        HookStatus.clear();
    }

    private static String counterLine() {
        for (String line : FeedFilterCounters.report()) {
            if (line.startsWith(MotionSensors.ROUTE + ":")) return line;
        }
        return null;
    }

    private static String statusLine() {
        for (String line : HookStatus.report("")) {
            if (line.startsWith(FamilyNames.ANALYTICS_UPLOADS + ":")) return line;
        }
        return null;
    }

    /** Each overload once, the way Facebook's call sites reach the stand-ins. */
    private List<Boolean> registerThroughEveryOverload(SensorEventListener listener) {
        List<Boolean> answers = new ArrayList<>();
        answers.add(MotionSensors.register(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL));
        answers.add(MotionSensors.registerOn(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, handler));
        answers.add(MotionSensors.registerBatched(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, 0));
        answers.add(MotionSensors.registerBatchedOn(manager, listener, accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL, 0, handler));
        return answers;
    }

    @Test
    public void theSwitchStartsOffBelongsToTheAnalyticsPatchAndOnHoldsEveryOverload() {
        assertFalse("the switch starts off", Settings.HOLD_MOTION_SENSORS.defaultValue);
        assertTrue("Pause and the settings page reach it through the analytics family",
                PatchFamily.ANALYTICS_UPLOADS.switches.contains(Settings.HOLD_MOTION_SENSORS));
        AlwaysOn listener = new AlwaysOn();
        assertEquals("Facebook was told each listener started", java.util.Arrays.asList(true, true, true, true),
                registerThroughEveryOverload(listener));
        assertFalse("a held listener was registered", shadowOf(manager).hasListener(listener));
        assertEquals(MotionSensors.ROUTE + ": 4 lists, 4 items, 4 removed. Last reason: " + MotionSensors.HELD
                + ". Removed: " + MotionSensors.HELD + " 4", counterLine());
        assertEquals(FamilyNames.ANALYTICS_UPLOADS + ": invoked 4, 0 found, 0 missing", statusLine());
    }

    /** Camera, AR and 360 video listeners aren't marked, so they register whatever the switch says. */
    @Test
    public void unmarkedListenersRegisterAsBefore() {
        Unmarked listener = new Unmarked();
        assertEquals(java.util.Arrays.asList(true, true, true, true), registerThroughEveryOverload(listener));
        assertTrue(shadowOf(manager).hasListener(listener, accelerometer));
        assertNull("an unmarked listener was counted", counterLine());
        assertNull("an unmarked listener reached the analytics family's status", statusLine());
    }

    @Test
    public void offFacebookRegisters() {
        Settings.HOLD_MOTION_SENSORS.save(false);
        AlwaysOn listener = new AlwaysOn();
        assertTrue(MotionSensors.registerOn(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, handler));
        assertTrue(shadowOf(manager).hasListener(listener, accelerometer));
        assertEquals(MotionSensors.ROUTE + ": 1 lists, 1 items, 0 removed", counterLine());
    }

    /** The switches are separate: the analytics one alone leaves the sensors running. */
    @Test
    public void theAnalyticsSwitchAloneLeavesTheSensorsAlone() {
        Settings.HOLD_MOTION_SENSORS.save(false);
        Settings.HOLD_ANALYTICS_UPLOADS.save(true);
        AlwaysOn listener = new AlwaysOn();
        assertTrue(MotionSensors.register(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL));
        assertTrue(shadowOf(manager).hasListener(listener, accelerometer));
    }

    @Test
    public void pausedFacebookRegisters() {
        for (HushfacebookPause.Reason why : new HushfacebookPause.Reason[]{
                HushfacebookPause.Reason.SWITCH, HushfacebookPause.Reason.CRASH_LOOP,
                HushfacebookPause.Reason.MARKER_FILE}) {
            PauseForTests.pause(why);
            AlwaysOn listener = new AlwaysOn();
            assertTrue(MotionSensors.registerBatchedOn(manager, listener, accelerometer,
                    SensorManager.SENSOR_DELAY_NORMAL, 0, handler));
            assertTrue("paused by " + why, shadowOf(manager).hasListener(listener, accelerometer));
        }
        PauseForTests.resume();
        AlwaysOn listener = new AlwaysOn();
        assertTrue(MotionSensors.registerBatchedOn(manager, listener, accelerometer,
                SensorManager.SENSOR_DELAY_NORMAL, 0, handler));
        assertFalse(shadowOf(manager).hasListener(listener));
    }

    /** Before Facebook hands Hushfacebook its context, the listener registers as Facebook asked. */
    @Test
    public void beforeTheSettingsAreReadyFacebookRegisters() {
        AlwaysOn listener = new AlwaysOn();
        List<Boolean> answers = new ArrayList<>();
        SettingsContextRule.withoutContext(() -> answers.add(
                MotionSensors.registerBatched(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL, 0)));
        assertEquals(java.util.Collections.singletonList(true), answers);
        assertTrue(shadowOf(manager).hasListener(listener, accelerometer));
    }

    /** Facebook's unregister of a listener that was held back finds nothing to remove and goes on. */
    @Test
    public void unregisteringAHeldListenerIsHarmless() {
        AlwaysOn listener = new AlwaysOn();
        assertTrue(MotionSensors.register(manager, listener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL));
        manager.unregisterListener(listener);
        assertFalse(shadowOf(manager).hasListener(listener));
    }
}
