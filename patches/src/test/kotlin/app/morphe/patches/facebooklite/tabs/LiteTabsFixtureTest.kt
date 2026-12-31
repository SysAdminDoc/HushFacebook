/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.tabs

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebooklite.code
import app.morphe.patches.facebooklite.liteClasses
import app.morphe.patches.facebooklite.liteExtensionClasses
import app.morphe.patches.facebooklite.smali
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide the Reels tab and tab badges in Lite on each declared Lite build: in the method that builds the
 * tab bar's data, the counts go through the extension first thing and the tab list right after Lite
 * reads it, each answer lands in the register it came from, and the rest of the method is as it was.
 */
class LiteTabsFixtureTest {
    @Test
    fun `the tab bar's data goes through the extension on every declared build`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val context = PatchContexts.of(liteClasses(apk) + liteExtensionClasses())
            val stock = findLiteTabSites()
            val before = stock.builder.code()
            val registers = stock.builder.implementation!!.registerCount
            val counts = registers - 1
            val read = stock.listRead
            val list = (before[read + 1] as OneRegisterInstruction).registerA
            assertEquals("$name: the Reels tab's surface id", REELS_TAB, stock.reelsTab)
            assertStockShape(name, before, read, counts)

            hookLiteTabs()
            val method = context.mutableClassDefBy(stock.builder.definingClass).methods.single {
                it.name == stock.builder.name && it.returnType == stock.builder.returnType &&
                    it.parameterTypes.map(CharSequence::toString) == stock.builder.parameterTypes.map(CharSequence::toString)
            }
            val after = method.code()
            assertEquals("$name: no registers added", registers, method.implementation!!.registerCount)
            assertHook("$name: the counts", after, 0, LITE_TABS_BADGES, counts)
            assertEquals("$name: the read moved by the first hook", before[read].called(), after[read + 2].called())
            assertHook("$name: the tab list", after, read + 4, LITE_TABS_SHOWN, list)
            assertEquals("$name: the rest as it was", kinds(before),
                kinds(after.subList(2, read + 4) + after.subList(read + 6, after.size)))

            val stub = context.mutableClassDefBy(LITE_TABS).methods.single { it.name == "reelsTab" }.code()
            assertEquals("$name: the extension knows the Reels tab", REELS_TAB, stub[0].string())
            assertEquals("$name: the extension knows the Reels tab", Opcode.RETURN_OBJECT, stub[1].opcode)
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    @Test
    fun `an app without Lite's tab bar data is refused`() {
        PatchContexts.of(liteExtensionClasses())
        val refusal = assertThrows(PatchException::class.java) { findLiteTabSites() }.message.orEmpty()
        assertTrue(refusal, refusal.contains("0 methods build Lite's tab bar data"))
    }

    /**
     * What the extension counts on: Lite tests the list it read for null next, reads each tab's
     * surface id as a number, answers the counts it was handed under "badgeData", and reaches the
     * instruction after the read from the read alone.
     */
    private fun assertStockShape(name: String, code: List<Instruction>, read: Int, counts: Int) {
        val list = (code[read + 1] as OneRegisterInstruction).registerA
        assertEquals("$name: a missing list is Lite's to answer", Opcode.IF_EQZ, code[read + 2].opcode)
        assertEquals("$name: a missing list is Lite's to answer", list, (code[read + 2] as OneRegisterInstruction).registerA)
        assertTrue("$name: the tabs' ids", code.any { it.string() == "surfaceId" })
        assertTrue("$name: the ids are numbers", code.any { it.called() == "Lorg/json/JSONObject;->getLong(Ljava/lang/String;)J" })
        val badges = code.indexOfFirst { it.string() == LITE_BADGE_DATA }
        assertEquals("$name: the counts go out as they came", counts, (code[badges + 1] as TwoRegisterInstruction).registerB)
        val landing = code.indices.filter { code[it] is OffsetInstruction && target(code, it) == read + 2 }
        assertEquals("$name: nothing jumps past the read", emptyList<Int>(), landing)
    }

    private fun assertHook(what: String, code: List<Instruction>, at: Int, hook: String, register: Int) {
        assertEquals(what, Opcode.INVOKE_STATIC_RANGE, code[at].opcode)
        assertEquals(what, hook, code[at].called())
        val range = code[at] as RegisterRangeInstruction
        assertEquals("$what handed over", register to 1, range.startRegister to range.registerCount)
        assertEquals("$what taken back", Opcode.MOVE_RESULT_OBJECT, code[at + 1].opcode)
        assertEquals("$what taken back", register, (code[at + 1] as OneRegisterInstruction).registerA)
    }

    private fun Instruction.called(): String? =
        ((this as? ReferenceInstruction)?.reference as? MethodReference)?.smali()

    private fun Instruction.string(): String? =
        ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    /** The opcodes, a goto an insert widened read as the goto it was, and a payload's padding left out. */
    private fun kinds(code: List<Instruction>): List<Opcode> = code.map { it.opcode }.filter { it != Opcode.NOP }
        .map { if (it == Opcode.GOTO_16 || it == Opcode.GOTO_32) Opcode.GOTO else it }

    /** The index an offset instruction at [index] jumps to. */
    private fun target(code: List<Instruction>, index: Int): Int {
        val address = code.take(index).sumOf { it.codeUnits } + (code[index] as OffsetInstruction).codeOffset
        var at = 0
        for ((i, instruction) in code.withIndex()) {
            if (at == address) return i
            at += instruction.codeUnits
        }
        return -1
    }

    private companion object {
        const val REELS_TAB = "2392950137"
    }
}
