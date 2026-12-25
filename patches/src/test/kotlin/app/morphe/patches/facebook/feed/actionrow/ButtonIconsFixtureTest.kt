/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.actionrow

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #778: on each declared build, the classic bar under posts asks one picker for its layout, and
 * that picker has one words-only layout behind an if-ge of the words' width against the room that
 * goes to an icons-only layout. The hook goes right before that compare and writes the width back
 * into the register the compare reads, and the compare still lands where it did.
 */
class ButtonIconsFixtureTest {
    @Test
    fun `the classic bar asks the extension before it settles on words alone, on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val bars = FixtureDex.methodsNaming(bundle, BUTTON_BAR) { it.implementation != null }
                assertTrue("$name: no method names $BUTTON_BAR", bars.isNotEmpty())
                val types = bars.flatMap { it.implementation!!.instructions }
                    .mapNotNull { ((it as? ReferenceInstruction)?.reference as? TypeReference)?.type }.toSet()
                val classes = FixtureDex.classes(bundle, types)
                val guards = bars.flatMap { bar -> wordsOnlyGuards(bar) { classes[it] } }
                    .distinctBy { "${it.picker.definingClass}->${it.picker.name}@${it.guard}" }
                assertEquals("$name: words-only tries in the bars' pickers", 1, guards.size)
                val guard = guards.single()

                val before = guard.picker.implementation!!.instructions.toList()
                val compare = before[guard.guard]
                assertEquals("$name: the guard", Opcode.IF_GE, compare.opcode)
                assertEquals("$name: it compares the width", guard.width, (compare as TwoRegisterInstruction).registerA)
                assertEquals("$name: with the room", guard.room, compare.registerB)

                val after = MutableMethod(guard.picker).apply { askWordsWidth(guard) }.implementation!!.instructions.toList()
                assertEquals("$name: instructions added", before.size + 2, after.size)
                val hook = after[guard.guard]
                val call = (hook as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: the hook", WORDS_WIDTH,
                    "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}")
                assertEquals("$name: the hook reads the width and the room", listOf(guard.width, guard.room), hook.namedRegisters())
                assertEquals("$name: its answer goes back", Opcode.MOVE_RESULT, after[guard.guard + 1].opcode)
                assertEquals("$name: into the width", guard.width, (after[guard.guard + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: then the compare", Opcode.IF_GE, after[guard.guard + 2].opcode)
                assertEquals("$name: which still lands on the icons-only layout",
                    branchTarget(before, guard.guard)!! + 2, branchTarget(after, guard.guard + 2))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
