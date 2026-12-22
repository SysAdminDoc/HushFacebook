/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_COPY
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_LIST
import app.morphe.patches.facebook.misc.upsells.filterReturnedList
import app.morphe.patches.facebook.misc.upsells.isEnumNaming
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The buttons under a held reel (D#763) on every Facebook build the bundle declares: one method of
 * the whole app lists them, and each of its returns hands the list to the extension and back through
 * Guava's copy on the returned register, with the rest of the method Facebook's own. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class LongPressRowsFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    /** The code without a payload's alignment nops, a goto read as one however far it reaches. */
    private fun List<Instruction>.kinds() = map { it.opcode }.filter { it != Opcode.NOP }
        .map { if (it == Opcode.GOTO_16 || it == Opcode.GOTO_32) Opcode.GOTO else it }

    @Test
    fun `each declared build's long press buttons go through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val enums = FixtureDex.classesHolding(bundle, LONG_PRESS_BUTTONS.first()).filter { isEnumNaming(it, LONG_PRESS_BUTTONS) }
                assertEquals("$name: enums of long press buttons", 1, enums.size)
                val enum = enums.single().type
                val lists = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it == enum } }) { listsLongPressButtons(it, enum) }
                assertEquals("$name: methods listing the buttons", 1, lists.size)
                val list = lists.single()

                val pool = enums + FixtureDex.classes(bundle, setOf(list.definingClass, IMMUTABLE_LIST)).values
                val context = PatchContexts.of(pool)
                val patched = with(context) { findLongPressRows().apply { filterReturnedList(POST_MENU_LONG_PRESS_ROWS) } }.code()

                val original = list.code()
                val returns = original.count { it.opcode == Opcode.RETURN_OBJECT }
                assertTrue("$name: the method answers nowhere", returns > 0)
                val added = mutableSetOf<Int>()
                patched.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }.forEach { (at, ret) ->
                    val answer = (ret as OneRegisterInstruction).registerA
                    listOf(POST_MENU_LONG_PRESS_ROWS, IMMUTABLE_COPY).forEachIndexed { step, hook ->
                        val call = patched[at - 4 + 2 * step]
                        assertEquals("$name: $hook before return v$answer", hook, call.called())
                        assertEquals("$name: $hook handed v$answer", listOf(answer, 1),
                            listOf((call as RegisterRangeInstruction).startRegister, call.registerCount))
                        val result = patched[at - 3 + 2 * step]
                        assertEquals("$name: $hook's answer in v$answer", listOf(Opcode.MOVE_RESULT_OBJECT, answer),
                            listOf(result.opcode, (result as OneRegisterInstruction).registerA))
                    }
                    added += at - 4 until at
                }
                assertEquals("$name: each return has its four instructions", 4 * returns, added.size)
                assertEquals("$name: the rest is Facebook's own code", original.kinds(),
                    patched.withIndex().filter { it.index !in added }.map { it.value }.kinds())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the list's hook`() {
        val hook = ExtensionDex.classDef(POST_MENU_ITEMS).methods.singleOrNull { it.name == "longPressRows" }
        assertTrue("the extension has no PostMenuItems.longPressRows", hook != null)
        assertEquals("longPressRows' shape", POST_MENU_LONG_PRESS_ROWS, hook!!.descriptor())
    }
}
