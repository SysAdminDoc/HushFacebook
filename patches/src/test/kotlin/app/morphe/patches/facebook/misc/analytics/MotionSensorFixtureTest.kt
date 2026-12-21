/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.shared.redexOriginalName
import app.morphe.util.bodyIsBuilt
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The motion sensor switch's anchors in Hold back analytics uploads (#660), on every declared Facebook
 * build and the next one: shake to report's listener, the accelerometer originator's and the one each
 * screen's shake fragment registers as it resumes, one each, all registered by Facebook's own code,
 * then the patch's marker on all three and every registerListener call sent to MotionSensors on the
 * real classes, on the same registers with its result still read.
 */
class MotionSensorFixtureTest {
    @Test
    fun `the sensor hook leaves unrelated bodies alone and sees a registration added later`() {
        val types = listOf(SENSOR_MANAGER, SENSOR_LISTENER, "Landroid/hardware/Sensor;", "I")
        val method = MutableMethod(
            ImmutableMethod("Lfixture/Motion;", "start", types.map { ImmutableMethodParameter(it, null, null) },
                "V", AccessFlags.STATIC.value, null, null,
                ImmutableMethodImplementation(4, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null)),
        )
        assertEquals(0, method.rerouteSensorRegistrations())
        assertEquals(false, bodyIsBuilt(method))

        val args = types.drop(1).joinToString("")
        method.addInstruction(0, "invoke-virtual { v0, v1, v2, v3 }, $SENSOR_MANAGER->registerListener($args)Z")
        assertEquals(1, method.rerouteSensorRegistrations())
        val sent = method.implementation!!.instructions.first()
        assertEquals(Opcode.INVOKE_STATIC, sent.opcode)
        assertEquals("$MOTION_SENSORS->register($SENSOR_MANAGER$args)Z", sent.reference().toString())
    }

    @Test
    fun `each build has both always-on listeners and every registration goes to MotionSensors`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a build has no fixture", versions, checked)
    }

    /** The classes the patch reads: sensor listeners, their owners and the classes that register one. */
    private fun sensorClasses(bundle: File): List<ClassDef> {
        val kept = mutableMapOf<String, ClassDef>()
        val wanted = setOf(SENSOR_LISTENER, SENSOR_MANAGER, ACCELEROMETER_START, RAGE_SHAKE_DISPATCHER, RAGE_SHAKE_FRAGMENT)
        FixtureDex.forEach(bundle) { dex ->
            if (dex.stringSection.none { it in wanted }) return@forEach
            for (classDef in dex.classes) {
                if (classDef.type in kept) continue
                val keep = SENSOR_LISTENER in classDef.interfaces ||
                    redexOriginalName(classDef) == ACCELEROMETER_START ||
                    redexOriginalName(classDef) == RAGE_SHAKE_FRAGMENT ||
                    classDef.methods.any { isRageShakeStart(it) || it.registrations().isNotEmpty() }
                if (keep) kept[classDef.type] = ImmutableClassDef.of(classDef)
            }
        }
        return kept.values.toList()
    }

    private fun check(bundle: File) {
        val name = bundle.name
        val classes = sensorClasses(bundle)
        val byType = classes.associateBy { it.type }
        val context = PatchContexts.of(classes)

        val motion = motionListeners()
        assertEquals("$name: shake to report's listener", 1, motion.shake.size)
        assertEquals("$name: the accelerometer originator's listener", 1, motion.accelerometer.size)
        // Probed on 589 (2026-12-06): RageShakeListenerFragment (0dGy) registers its 13mA at the game
        // rate from onResume on every screen it's added to, for as long as that screen is open.
        assertEquals("$name: the shake fragment's listener", 1, motion.shakeScreen.size)
        val shake = motion.shake.single()
        val accelerometer = motion.accelerometer.single()
        val screen = motion.shakeScreen.single()
        assertNotEquals("$name: one class for both", shake, accelerometer)
        assertEquals("$name: one class for two kinds", 3, setOf(shake, accelerometer, screen).size)
        assertEquals("$name: every kind marked", listOf(shake, accelerometer, screen), motion.all)

        // Shake to report's start registers the listener its field holds, at every call.
        val start = classes.flatMap { it.methods }.single(::isRageShakeStart)
        val startCalls = start.registrations()
        assertTrue("$name: shake to report's start registers nothing", startCalls.isNotEmpty())
        startCalls.forEach { index ->
            assertEquals("$name: the listener ${start.definingClass}->${start.name} registers at $index",
                shake, listenerLoadedBefore(start, index))
        }
        // The originator's listener is registered by a method that reads it from a field or takes it.
        val registersAccelerometer = classes.flatMap { it.methods }.filter { it.registrations().isNotEmpty() }.any { method ->
            accelerometer in method.parameterTypes.map { it.toString() } ||
                method.implementation!!.instructions.any { (it.reference() as? FieldReference)?.type == accelerometer }
        }
        assertTrue("$name: nothing registers $accelerometer", registersAccelerometer)

        val callers = sensorRegistrationCallers()
        // The fragment reads its listener from its own field and hands it to a registration MotionSensors stands in for.
        val fragment = classes.single { redexOriginalName(it) == RAGE_SHAKE_FRAGMENT }
        val registersScreen = fragment.methods.any { method ->
            val code = method.implementation?.instructions?.toList().orEmpty()
            code.any { (it.reference() as? FieldReference)?.type == screen } &&
                code.any { call -> (call.reference() as? MethodReference)?.definingClass?.let { it in callers } == true || call.registerCall() != null }
        }
        assertTrue("$name: ${fragment.type} doesn't register $screen", registersScreen)
        val before = callers.associateWith { type -> byType.getValue(type).methods.associate { it.key() to it.registrations() } }
        val sites = before.values.sumOf { methods -> methods.values.sumOf { it.size } }
        assertTrue("$name: registerListener calls found: $sites", sites >= 2)

        markHeld(motion.all)
        assertEquals("$name: sent", sites, rerouteSensorRegistrations(callers))
        for (type in listOf(shake, accelerometer, screen)) {
            assertTrue("$name: $type isn't marked", HELD_LISTENER in context.mutableClassDefBy(type).interfaces)
        }

        for ((type, methods) in before) {
            val stock = byType.getValue(type).methods.associateBy { it.key() }
            for (method in context.mutableClassDefBy(type).methods) {
                val indexes = methods.getValue(method.key())
                if (indexes.isEmpty()) {
                    assertEquals("$name: ${method.key()} registers no listener", false, bodyIsBuilt(method))
                }
                val patched = method.implementation?.instructions?.toList() ?: continue
                val original = stock.getValue(method.key()).implementation!!.instructions.toList()
                assertEquals("$name: ${method.key()} length", original.size, patched.size)
                assertTrue("$name: ${method.key()} still registers itself", patched.none { it.registerCall() != null })
                for (index in indexes) {
                    val call = original[index].registerCall()!!
                    val sent = patched[index].reference() as MethodReference
                    assertEquals("$name: ${method.key()} at $index", MOTION_SENSORS, sent.definingClass)
                    assertEquals("$name: ${method.key()} at $index", sensorStandIn(call),
                        "${sent.definingClass}->${sent.name}(${sent.parameterTypes.joinToString("")})${sent.returnType}")
                    assertEquals("$name: registers at $index", registers(original[index]), registers(patched[index]))
                    assertEquals("$name: what follows $index", original.getOrNull(index + 1)?.opcode, patched.getOrNull(index + 1)?.opcode)
                }
            }
        }
    }

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference

    private fun Method.key() = "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

    private fun Method.registrations(): List<Int> =
        implementation?.instructions?.withIndex()?.filter { it.value.registerCall() != null }?.map { it.index }.orEmpty()

    private fun registers(instruction: Instruction): List<Int> = when (instruction) {
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        is FiveRegisterInstruction -> listOf(
            instruction.registerC, instruction.registerD, instruction.registerE, instruction.registerF, instruction.registerG,
        ).take(instruction.registerCount)
        else -> error("not a call: ${instruction.opcode}")
    }

    /** The field type the call at [index] hands registerListener as its listener, read just before it. */
    private fun listenerLoadedBefore(method: Method, index: Int): String? {
        val code = method.implementation!!.instructions.toList()
        val listener = registers(code[index])[1]
        val load = (index - 1 downTo 0).map { code[it] }.firstOrNull {
            it.opcode.setsRegister() && it is OneRegisterInstruction && it.registerA == listener
        } ?: return null
        if (load.opcode != Opcode.IGET_OBJECT) return null
        return (load.reference() as FieldReference).type
    }
}
