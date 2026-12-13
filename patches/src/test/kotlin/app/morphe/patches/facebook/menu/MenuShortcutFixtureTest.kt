/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.menu

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * The Meta AI shortcut's anchor on every Facebook build the bundle declares: one Menu bookmarks
 * folder section whose children builder reads one bookmark list of its own class. Then the hook:
 * a list that's there goes through the extension and back through ImmutableList.copyOf into the
 * same register, a missing one skips straight to the builder's own next instruction, and the rest
 * of the builder is untouched. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips
 * without it.
 */
class MenuShortcutFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.call(): String = ((this as ReferenceInstruction).reference as MethodReference).toString()

    @Test
    fun `each declared build hands the Menu's shortcut bookmarks to the extension as the section reads them`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, FOLDER_SECTION)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val builders = folderSectionBuilders(holders)
                assertEquals("$name: folder section builders loading \"$FOLDER_SECTION\"", 1, builders.size)
                val builder = builders.single()
                val section = holders.single { it.type == builder.definingClass }
                val read = bookmarkListRead(builder)
                assertNotNull("$name: no bookmark list read in ${builder.definingClass}->${builder.name}", read)
                val original = builder.code()

                val context = PatchContexts.of(listOf(section))
                val mutable = context.mutableClassDefBy(section.type).methods.single {
                    it.name == builder.name && it.parameterTypes.map(Any::toString) == builder.parameterTypes.map(Any::toString)
                }
                mutable.passBookmarksThroughShortcuts(read!!)
                val patched = mutable.code()

                assertEquals("$name: five instructions added", original.size + 5, patched.size)
                assertEquals("$name: the read stays where it was", original[read.index].opcode, patched[read.index].opcode)
                val check = patched[read.index + 1]
                assertEquals("$name: a missing list is left alone", Opcode.IF_EQZ, check.opcode)
                assertEquals("$name: the check reads the list", read.register, (check as OneRegisterInstruction).registerA)
                assertEquals("$name: and skips to the builder's own next instruction", read.index + 6,
                    (check as BuilderOffsetInstruction).target.location.index)
                val kept = patched[read.index + 2]
                assertEquals("$name: the extension", SHORTCUTS_KEPT, kept.call())
                assertEquals("$name: is handed the list", read.register, (kept as RegisterRangeInstruction).startRegister)
                assertEquals("$name: its answer", read.register, (patched[read.index + 3] as OneRegisterInstruction).registerA)
                val copy = patched[read.index + 4]
                assertEquals("$name: goes back into an ImmutableList", LIST_COPY_OF, copy.call())
                assertEquals("$name: from the same register", read.register, (copy as RegisterRangeInstruction).startRegister)
                assertEquals("$name: into the list's register", read.register,
                    (patched[read.index + 5] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest of the builder is untouched",
                    original.drop(read.index + 1).map { it.opcode }, patched.drop(read.index + 6).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * #721: the same builder reads how many tiles show above See more from an int field of its own
     * and checks it right after taking the list's size, so the count goes to the extension right
     * after it's read, into the same register, beside the list hook.
     */
    @Test
    fun `each declared build hands the count of tiles above See more to the extension as the section reads it`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val holders = FixtureDex.classesHolding(bundle, FOLDER_SECTION)
                    .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
                val builder = folderSectionBuilders(holders).single()
                val section = holders.single { it.type == builder.definingClass }
                val list = bookmarkListRead(builder)!!
                val count = tileCountRead(builder, list)
                assertNotNull("$name: no count of tiles above See more in ${builder.definingClass}->${builder.name}", count)
                count!!
                val original = builder.code()
                // The count is an int field of the section's own, and the size check takes it as read.
                val field = (original[count.index] as ReferenceInstruction).reference as FieldReference
                assertEquals("$name: the count's field type", "I", field.type)
                assertEquals("$name: the count's field class", builder.definingClass, field.definingClass)
                val checks = original.indices.filter { at ->
                    ((original[at] as? ReferenceInstruction)?.reference as? MethodReference)?.name == "size" &&
                        (original[at] as? FiveRegisterInstruction)?.registerC == list.register &&
                        original.getOrNull(at + 2)?.opcode == Opcode.IF_LEZ
                }
                assertEquals("$name: one size check right before 0 or less shows every tile", 1, checks.size)
                assertEquals("$name: the check reads the count", count.register,
                    (original[checks.single() + 2] as OneRegisterInstruction).registerA)

                val context = PatchContexts.of(listOf(section))
                val mutable = context.mutableClassDefBy(section.type).methods.single {
                    it.name == builder.name && it.parameterTypes.map(Any::toString) == builder.parameterTypes.map(Any::toString)
                }
                mutable.hookFolderSection(list, count)
                val patched = mutable.code()
                assertEquals("$name: two instructions for the count, five for the list", original.size + 7, patched.size)
                // When the list is read first, its five go in above the count's read.
                val at = count.index + if (list.index < count.index) 5 else 0
                assertEquals("$name: the count's read stays", Opcode.IGET, patched[at].opcode)
                val ask = patched[at + 1]
                assertEquals("$name: the extension", TILES_SHOWN, ask.call())
                assertEquals("$name: is handed the count", listOf(count.register, 1),
                    (ask as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
                assertEquals("$name: its answer", Opcode.MOVE_RESULT, patched[at + 2].opcode)
                assertEquals("$name: into the count's register", count.register, (patched[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$name: the rest of the builder is untouched",
                    original.drop(count.index + 1).map { it.opcode }, patched.drop(at + 3).map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
