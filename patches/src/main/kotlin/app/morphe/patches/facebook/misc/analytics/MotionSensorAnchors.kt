/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.settings.EXTENSION_ROOT
import app.morphe.patches.facebook.misc.settings.sendToStandIn
import app.morphe.patches.facebook.shared.redexOriginalName
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Facebook's always-on motion listeners, on 588 and 589 (#660).
 *
 * From its first seconds Facebook keeps motion sensors registered for as long as it's open, and a
 * phone gesture that needs the same sensor (Moto's chop for the flashlight) stops working:
 *
 * - Shake to report a problem. Its dispatcher's start (588 `02Xd.A00`, 589 `02Xs.A00`) registers the
 *   listener its own field holds (588 `02Xe`, 589 `02Xv`), whether or not shake to report is turned
 *   off in Facebook's settings. The start loads the kept names [RAGE_SHAKE_DISPATCHER] and
 *   [RAGE_SHAKE_START], which is how it's found.
 * - The device-signal collector's accelerometer originator. Its listener (588 `05ee`, 589 `09Pl`) is
 *   registered from the runnable Redex left named [ACCELEROMETER_START], whose field holds it, and
 *   again from the collector itself (588 `05e7.A01`, 589 the static `09Pl.A00` its callers share).
 * - Shake to report on each screen. A screen's RageShakeListenerFragment (589 `0dGy`, the name Redex
 *   left is [RAGE_SHAKE_FRAGMENT]) registers the listener its own field holds (589 `13mA`) for the
 *   accelerometer at the game rate every time the screen resumes. With the first two held, this one
 *   still kept Moto's fast flashlight off while Facebook was open (#660, 2026-12-06).
 *
 * The patch adds [HELD_LISTENER] to those listener classes and sends every `registerListener` call
 * in Facebook to MotionSensors, which holds back only a listener that carries it. Camera, AR and 360
 * video listeners keep registering as before. Marking the listener rather than choosing call sites
 * catches each place a build registers it from, the collector's shared ones included.
 */
internal const val RAGE_SHAKE_DISPATCHER = "RageShakeSensorEventDispatcher"
internal const val RAGE_SHAKE_START = "[start] isListenerRegistered: "
internal const val ACCELEROMETER_START = "FBAccelerometerOriginator\$onActivated\$1"
internal const val RAGE_SHAKE_FRAGMENT = "RageShakeListenerFragment"

internal const val SENSOR_MANAGER = "Landroid/hardware/SensorManager;"
internal const val SENSOR_LISTENER = "Landroid/hardware/SensorEventListener;"
internal const val MOTION_SENSORS = "$EXTENSION_PACKAGE/misc/MotionSensors;"

/** The marker MotionSensors holds back. It declares nothing. */
internal const val HELD_LISTENER = "$EXTENSION_PACKAGE/misc/MotionSensors\$Held;"

/** The registerListener overloads MotionSensors stands in for, by their parameters and answer. */
internal val REGISTER_STAND_INS = mapOf(
    "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;I)Z" to "register",
    "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;ILandroid/os/Handler;)Z" to "registerOn",
    "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;II)Z" to "registerBatched",
    "(Landroid/hardware/SensorEventListener;Landroid/hardware/Sensor;IILandroid/os/Handler;)Z" to "registerBatchedOn",
)

/** The registerListener call this instruction makes when MotionSensors stands in for it, or null. */
internal fun Instruction.registerCall(): MethodReference? {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return null
    val call = (this as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    if (call.definingClass != SENSOR_MANAGER || call.name != "registerListener") return null
    return call.takeIf { it.shape() in REGISTER_STAND_INS }
}

private fun MethodReference.shape() = parameterTypes.joinToString("", "(", ")") { it.toString() } + returnType

/** The MotionSensors method that stands in for [call]: static, the manager first, the same answer. */
internal fun sensorStandIn(call: MethodReference): String =
    "$MOTION_SENSORS->${REGISTER_STAND_INS.getValue(call.shape())}($SENSOR_MANAGER" +
        call.parameterTypes.joinToString("") { it.toString() } + ")${call.returnType}"

/** True for shake to report's start: it loads both kept names. */
internal fun isRageShakeStart(method: Method): Boolean {
    val loaded = method.implementation?.instructions
        ?.mapNotNull { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string }
        ?.toSet() ?: return false
    return RAGE_SHAKE_DISPATCHER in loaded && RAGE_SHAKE_START in loaded
}

/** The listener types [owner]'s own fields hold, of [listeners]. */
internal fun heldListenerFields(owner: ClassDef, listeners: Set<String>): List<String> =
    owner.instanceFields.map { it.type }.filter { it in listeners }.distinct()

/** The always-on listener kinds a build has, each the listener classes found for it. */
internal data class MotionListeners(
    val shake: List<String>,
    val accelerometer: List<String>,
    val shakeScreen: List<String>,
) {
    /** Every listener class the switch holds back, each kind in turn. */
    val all: List<String> get() = shake + accelerometer + shakeScreen
}

/**
 * Finds shake to report's listener (a field of the class whose method is [isRageShakeStart]), the
 * accelerometer originator's (a field of the runnable named [ACCELEROMETER_START]) and each screen's
 * shake listener (a field of the fragment named [RAGE_SHAKE_FRAGMENT]). Only classes that implement
 * SensorEventListener themselves count.
 */
internal fun motionListeners(): MotionListeners {
    val listeners = mutableSetOf<String>()
    classDefForEachReferencing(types = listOf(SENSOR_LISTENER)) { classDef ->
        if (SENSOR_LISTENER in classDef.interfaces && !classDef.type.startsWith(EXTENSION_ROOT)) listeners += classDef.type
    }
    val shake = mutableListOf<String>()
    val accelerometer = mutableListOf<String>()
    val shakeScreen = mutableListOf<String>()
    if (listeners.isEmpty()) return MotionListeners(shake, accelerometer, shakeScreen)
    classDefForEachReferencing(types = listeners) { classDef ->
        if (classDef.type.startsWith(EXTENSION_ROOT)) return@classDefForEachReferencing
        val name = redexOriginalName(classDef)
        if (name == ACCELEROMETER_START) accelerometer += heldListenerFields(classDef, listeners)
        if (name == RAGE_SHAKE_FRAGMENT) shakeScreen += heldListenerFields(classDef, listeners)
        if (classDef.methods.any(::isRageShakeStart)) shake += heldListenerFields(classDef, listeners)
    }
    return MotionListeners(shake.distinct(), accelerometer.distinct(), shakeScreen.distinct())
}

/** Adds [HELD_LISTENER] to each of [types]. */
internal fun markHeld(types: Collection<String>) {
    types.forEach { type ->
        val listener = mutableClassDefBy(type)
        if (HELD_LISTENER !in listener.interfaces) listener.interfaces.add(HELD_LISTENER)
    }
}

private fun registersSensorListener(method: Method): Boolean =
    method.implementation?.instructions?.any { it.registerCall() != null } == true

/** Sends each of this method's registerListener calls to MotionSensors. Answers how many it sent. */
internal fun MutableMethod.rerouteSensorRegistrations(): Int {
    if (!registersSensorListener(readOnly())) return 0
    val sites = (implementation ?: return 0).instructions.withIndex().mapNotNull { (index, instruction) ->
        instruction.registerCall()?.let { index to it }
    }
    sites.asReversed().forEach { (index, call) -> sendToStandIn(index, sensorStandIn(call)) }
    return sites.size
}

/** The classes in Facebook that make a registerListener call MotionSensors stands in for. Only reads. */
internal fun sensorRegistrationCallers(): List<String> {
    val callers = mutableListOf<String>()
    // A registerListener call names the manager.
    classDefForEachReferencing(types = listOf(SENSOR_MANAGER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_ROOT)) return@classDefForEachReferencing
        if (classDef.methods.any(::registersSensorListener)) callers += classDef.type
    }
    return callers
}

/** Sends every registerListener call in [callers] to MotionSensors. Answers how many it sent. */
internal fun rerouteSensorRegistrations(callers: List<String>): Int =
    callers.sumOf { type -> mutableClassDefBy(type).methods.sumOf { it.rerouteSensorRegistrations() } }
