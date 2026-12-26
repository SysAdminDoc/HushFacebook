/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.actionrow

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Save button's count (#721) on every declared build: 591's count picker asks the extension where
 * it reads the item's name, after its own check of the item's label, and the Save plugin gets a copy
 * of its count reader that starts from the post's props; 589's plugin keeps no count, so it gets none.
 */
class SaveCountFixtureTest {
    private val versions = Fixtures.versions()

    /** The builds whose Save plugin reads a count; the others have none. */
    private val counts = mapOf("589.0.0.103.55" to false, "591.1.0.61.56" to true)

    private fun Method.signature() = "$name${parameterTypes.joinToString("", "(", ")")}$returnType"

    private fun reference(instruction: com.android.tools.smali.dexlib2.iface.instruction.Instruction) =
        (instruction as? ReferenceInstruction)?.reference?.toString()

    @Test
    fun `591 builds ask the extension for Save's count and 589 builds have none`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val plugin = FixtureDex.classes(bundle, setOf(SAVE_BUTTON_PLUGIN)).values.toList()
                assertEquals("$name: the Save plugin", 1, plugin.size)
                val holders = FixtureDex.classesHolding(bundle, COUNTED_ITEMS[1])
                val context = PatchContexts.of(
                    (plugin + holders + ExtensionDex.classDef(POST_SAVE_BUTTON)).distinctBy { it.type },
                )
                val found = findSaveCount()
                if (!counts.getValue(version)) {
                    assertNull("$name: its Save plugin keeps no count", found)
                    checked += version
                    continue
                }
                assertNotNull("$name: the Save count", found)
                found!!
                val stock = found.picker.implementation!!.instructions.toList()
                // Facebook's own check of the item's label returns before the name read, and stays in front.
                assertTrue("$name: a return before the name read", stock.take(found.index).any { it.opcode == Opcode.RETURN_OBJECT })
                assertEquals("$name: the name read writes the scratch register",
                    found.scratch, (stock[found.index] as TwoRegisterInstruction).registerA)
                val countCode = found.count.implementation!!.instructions.toList()

                PatchContexts.within(context) { addSaveCount(found) }

                val helper = context.mutableClassDefBy(SAVE_BUTTON_PLUGIN).methods.single { it.name == SAVE_COUNT_HELPER }
                assertTrue("$name: a static helper", AccessFlags.STATIC.isSet(helper.accessFlags))
                assertEquals("$name: from the post's props to the count",
                    "$SAVE_COUNT_HELPER(${found.props.type})Ljava/lang/Integer;", helper.signature())
                val helperCode = helper.implementation!!.instructions.toList()
                val handed = helperCode.first()
                assertEquals("$name: the props go where Facebook's read put them", Opcode.MOVE_OBJECT_FROM16, handed.opcode)
                assertEquals("$name: the props go where Facebook's read put them",
                    listOf(found.propsRegister, helper.implementation!!.registerCount - 1),
                    listOf((handed as TwoRegisterInstruction).registerA, handed.registerB))
                assertEquals("$name: then Facebook's reader from its third instruction on",
                    countCode.drop(2).map { it.opcode to reference(it) }, helperCode.drop(1).map { it.opcode to reference(it) })

                val picker = context.mutableClassDefBy(found.picker.definingClass).methods
                    .single { it.signature() == found.picker.signature() }
                val after = picker.implementation!!.instructions.toList()
                val at = found.index
                assertEquals("$name: twelve instructions in", stock.count { it.opcode != Opcode.NOP } + 12,
                    after.count { it.opcode != Opcode.NOP })
                assertEquals("$name: the item's name goes to the extension", COUNTS_SAVES, reference(after[at + 2]))
                assertEquals("$name: the count from the post's props",
                    "$SAVE_BUTTON_PLUGIN->$SAVE_COUNT_HELPER(${found.props.type})Ljava/lang/Integer;", reference(after[at + 6]))
                assertEquals("$name: the count's text from the extension", SAVE_COUNT_TEXT, reference(after[at + 8]))
                assertEquals("$name: is the answer", Opcode.RETURN_OBJECT, after[at + 11].opcode)
                listOf(at + 4, at + 10).forEach { branch ->
                    assertEquals("$name: a no goes on to Facebook's name read", at + 12,
                        (after[branch] as BuilderOffsetInstruction).target.location.index)
                }
                assertEquals("$name: Facebook's name read follows", stock[at].opcode to reference(stock[at]),
                    after[at + 12].opcode to reference(after[at + 12]))
                assertEquals("$name: Facebook's code before the hook is untouched",
                    stock.take(at).map { it.opcode to reference(it) }, after.take(at).map { it.opcode to reference(it) })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
