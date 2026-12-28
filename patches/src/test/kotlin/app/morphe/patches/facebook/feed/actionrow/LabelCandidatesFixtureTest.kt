/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.actionrow

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the row with the counts inside its buttons tries until one fits (#721), on every declared
 * build: the builder of its label candidates hands its answer and its three lists to the extension
 * before each return, so Save, Download and Save's count give way before Facebook's counts do.
 */
class LabelCandidatesFixtureTest {
    private val versions = Fixtures.versions()

    private fun Method.signature() = "$name${parameterTypes.joinToString("", "(", ")")}$returnType"

    private fun reference(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference?.toString()

    @Test
    fun `the label candidates go through the extension before the row tries them`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, COUNTED_ITEMS[1]) + FixtureDex.classesHolding(bundle, COUNTED_ITEMS[0])
                val context = PatchContexts.of((holders + ExtensionDex.classDef(POST_SAVE_BUTTON)).distinctBy { it.type })
                val picker = findCountPicker()
                val found = findLabelCandidates(picker)
                val stock = found.builder.implementation!!.instructions.toList()
                // Facebook's own tries: the sizes it keeps counts for, size, 2, 1 and 0, in an array.
                assertTrue("$name: Arrays.asList of the counts kept", stock.any { reference(it) == "Ljava/util/Arrays;->asList([Ljava/lang/Object;)Ljava/util/List;" })
                assertEquals("$name: one answer", 1, found.returns.size)
                val first = found.builder.implementation!!.registerCount - 3

                PatchContexts.within(context) { keepCountsBeforeWords(found) }

                val builder = context.mutableClassDefBy(found.builder.definingClass).methods
                    .single { it.signature() == found.builder.signature() }
                val after = builder.implementation!!.instructions.toList()
                val (at, answer) = found.returns.single()
                assertEquals("$name: two instructions in", stock.count { it.opcode != Opcode.NOP } + 2, after.count { it.opcode != Opcode.NOP })
                val ask = after[at] as FiveRegisterInstruction
                assertEquals("$name: the answer goes to the extension", LABEL_CANDIDATES, reference(after[at]))
                assertEquals("$name: with the three lists",
                    listOf(answer, first, first + 1, first + 2), listOf(ask.registerC, ask.registerD, ask.registerE, ask.registerF))
                assertEquals("$name: its answer comes back", Opcode.MOVE_RESULT_OBJECT, after[at + 1].opcode)
                assertEquals("$name: into the returned register", answer, (after[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: then Facebook's return", Opcode.RETURN_OBJECT, after[at + 2].opcode)
                val landings = after.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }
                assertTrue("$name: the loop's way out lands on the question", at in landings)
                assertTrue("$name: nothing jumps past it to the return", at + 2 !in landings)
                assertEquals("$name: Facebook's code before it is untouched",
                    stock.take(at).map { it.opcode to reference(it) }, after.take(at).map { it.opcode to reference(it) })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
