/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Fix dark text in dark mode (#806) on every Facebook build the bundle declares, both ABIs: React
 * Native's kept picker manager makes one adapter, whose row method inflates Android's own spinner
 * rows and keeps the color each came with as its tag, and the patch hands each row to the extension
 * right before it's returned. Facebook's base Activity still answers isDarkMode by that name.
 * Nothing here names an obfuscated class. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR
 * and skips without it.
 */
class PickerTextFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference?.toString()

    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The picker's manager, and the classes it creates by type. */
    private fun picker(bundle: File): Pair<ClassDef, Map<String, ClassDef>> {
        val manager = FixtureDex.classes(bundle, setOf(REACT_PICKER_MANAGER)).values.single()
        val made = manager.methods.flatMap { it.implementation?.instructions?.toList().orEmpty() }
            .filter { it.opcode == Opcode.NEW_INSTANCE }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type }.toSet()
        return manager to FixtureDex.classes(bundle, made)
    }

    @Test
    fun `each declared build's picker hands both of its rows to the extension`() = bundles { bundle ->
        val name = bundle.name
        val (manager, made) = picker(bundle)
        val adapter = pickerAdapter(manager) { made[it] }
        val rows = pickerRows(adapter)
        val context = PatchContexts.of(listOf(manager) + made.values)
        pickerTextPatch.execute(context)

        for ((stock, target) in listOf(rows.closed to PICKER_CLOSED_ROW, rows.list to PICKER_LIST_ROW)) {
            val before = stock.code()
            val after = context.mutableClassDefBy(adapter.type).methods
                .single { it.name == stock.name && it.parameterTypes.map(CharSequence::toString) == stock.parameterTypes.map(CharSequence::toString) }.code()
            assertEquals("$name: ${stock.name} got one instruction", before.size + 1, after.size)
            assertEquals("$name: ${stock.name} is otherwise as it was", before.map { it.opcode }, after.filterIndexed { at, _ -> at != after.size - 2 }.map { it.opcode })
            val hook = after[after.size - 2]
            assertEquals("$name: ${stock.name} hands its row over last thing", target, hook.reference())
            hook as FiveRegisterInstruction
            assertEquals("$name: the row it returns", (after.last() as OneRegisterInstruction).registerA, hook.registerC)
            assertEquals("$name: and the view it's for", stock.parameterRegisterNumber(2), hook.registerD)
        }
    }

    /** What the extension reads: a row's own color is its tag, and the screen says whether it's dark. */
    @Test
    fun `each declared build keeps a row's own color as its tag and says which screens are dark`() = bundles { bundle ->
        val name = bundle.name
        val (manager, made) = picker(bundle)
        val adapter = pickerAdapter(manager) { made[it] }
        val calls = adapter.methods.single { method -> method.implementation?.instructions?.any { it.reference()?.contains("LayoutInflater;->inflate(") == true } == true }
            .code().mapNotNull { it.reference() }
        val color = calls.indexOf("Landroid/widget/TextView;->getTextColors()Landroid/content/res/ColorStateList;")
        assertTrue("$name: a new row's color is read right after it's inflated",
            color > calls.indexOfFirst { it.startsWith("Landroid/view/LayoutInflater;->inflate(") } && color >= 0)
        assertEquals("$name: and kept as its tag", "Landroid/view/View;->setTag(Ljava/lang/Object;)V", calls[color + 1])

        val base = FixtureDex.classes(bundle, setOf(BASE_ACTIVITY)).values.single()
        val dark = base.methods.singleOrNull { it.name == "isDarkMode" && it.parameterTypes.isEmpty() && it.returnType == "Z" }
        assertNotNull("$name: Facebook's base Activity has no isDarkMode", dark)
        assertTrue("$name: isDarkMode is public", AccessFlags.PUBLIC.isSet(dark!!.accessFlags) && AccessFlags.PUBLIC.isSet(base.accessFlags))
    }

    @Test
    fun `the extension has the hooks`() {
        val methods = ExtensionDex.classDef("Lapp/morphe/extension/facebook/theme/PickerText;").methods.associateBy { it.name }
        for (target in listOf(PICKER_CLOSED_ROW, PICKER_LIST_ROW)) {
            val method = methods[target.substringAfter("->").substringBefore("(")]
            assertNotNull("the extension has no $target", method)
            assertEquals(target, "${method!!.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
        }
    }

    private companion object {
        const val BASE_ACTIVITY = "Lcom/facebook/base/activity/FbFragmentActivity;"
    }
}
