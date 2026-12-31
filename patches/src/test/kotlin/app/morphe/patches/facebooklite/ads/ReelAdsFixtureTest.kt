/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.ads

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebooklite.code
import app.morphe.patches.facebooklite.liteClasses
import app.morphe.patches.facebooklite.liteExtensionClasses
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The count of reels Lite marks as ads, on each declared Lite build: four instructions at the top of the
 * action that reports where a reel ad sits, handing over its arguments, and the action as it was.
 * The two builds write the action differently (static or not, its parameters swapped), so the
 * hook has to follow the arguments, not a place.
 */
class ReelAdsFixtureTest {
    @Test
    fun `the reel ad report hands over its arguments first on every declared build`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val classes = liteClasses(apk)
            assertReelAction(name, classes)
            val context = PatchContexts.of(classes + liteExtensionClasses())
            val stock = findLiteReelAds()
            assertNotNull("$name: the action wasn't found", stock)
            val sites = stock!!
            val before = sites.action.code()
            val registers = sites.action.implementation!!.registerCount
            assertEquals("$name: the values", "[Ljava/lang/Object;", sites.values.type)
            assertEquals("$name: the values are the arguments' own", sites.action.parameterTypes[sites.argumentsAt].toString(),
                sites.values.definingClass)

            hookLiteReelAds()
            val method = context.mutableClassDefBy(sites.action.definingClass).methods.single {
                it.name == sites.action.name && it.returnType == sites.action.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == sites.action.parameterTypes.map(CharSequence::toString)
            }
            val after = method.code()
            assertEquals("$name: no registers added", registers, method.implementation!!.registerCount)
            assertEquals("$name: four instructions in front, the rest as it was", kinds(before), kinds(after.drop(HOOK)))

            // The two parameters are the last two registers, whether or not `this` comes before them.
            val arguments = registers - 2 + sites.argumentsAt
            assertEquals("$name: the arguments", Opcode.MOVE_OBJECT_FROM16, after[0].opcode)
            assertEquals("$name: the arguments", 0 to arguments, (after[0] as TwoRegisterInstruction).let { it.registerA to it.registerB })
            assertEquals("$name: none is Lite's to handle", Opcode.IF_EQZ, after[1].opcode)
            assertEquals("$name: none is Lite's to handle", 0, (after[1] as OneRegisterInstruction).registerA)
            assertEquals("$name: the skip lands on the action's own code", after.subList(1, HOOK).sumOf { it.codeUnits },
                (after[1] as OffsetInstruction).codeOffset)
            assertEquals("$name: their values", Opcode.IGET_OBJECT, after[2].opcode)
            assertEquals("$name: their values", 0 to 0, (after[2] as TwoRegisterInstruction).let { it.registerA to it.registerB })
            val read = (after[2] as ReferenceInstruction).reference as FieldReference
            assertEquals("$name: their values", sites.values.smali(), read.smali())
            assertEquals("$name: the hook", LITE_REEL_AD_REPORTED, after[3].methodCall()?.descriptor())
            val call = after[3] as FiveRegisterInstruction
            assertEquals("$name: the hook's argument", 0 to 1, call.registerC to call.registerCount)
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    @Test
    fun `an app without the action is left as it is`() {
        PatchContexts.of(liteExtensionClasses())
        assertNull(findLiteReelAds())
        assertNull(hookLiteReelAds())
    }

    /** Lite still lists the action under its name, which is what says these are reel ads. */
    private fun assertReelAction(name: String, classes: List<ClassDef>) {
        val listed = classes.sumOf { classDef ->
            classDef.methods.count { method -> method.name == "<clinit>" && method.loads(REEL_AD_ACTION) }
        }
        assertEquals("$name: tables listing $REEL_AD_ACTION", 1, listed)
    }

    private fun Method.loads(string: String) =
        code().any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string }

    /** The opcodes, a goto an insert widened read as the goto it was, and a payload's padding left out. */
    private fun kinds(code: List<Instruction>): List<Opcode> = code.map { it.opcode }.filter { it != Opcode.NOP }
        .map { if (it == Opcode.GOTO_16 || it == Opcode.GOTO_32) Opcode.GOTO else it }

    private companion object {
        const val HOOK = 4
        const val REEL_AD_ACTION = "bk.action.fblite.ads.ReportReelsClientVpvScrollPosition"
    }
}
