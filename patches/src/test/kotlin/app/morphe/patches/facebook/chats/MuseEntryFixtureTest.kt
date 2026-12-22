/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Muse's two ways into Chats in one bundle: the button's mount, the row's insert and the classes they sit in. */
internal class MuseEntries(bundle: File) {
    val buttons: List<Method> = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == MUSE_BUTTON_HOST } }, ::mountsMuseButton)

    /** The gate and what calls it: the patch finds the helper by those calls, so they come along. */
    private val gates: List<Method> = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == MUSE_ROW_GATE } }) {
        museRowHelper(it) != null
    }
    val helpers: Set<String> = gates.mapNotNull(::museRowHelper).toSet()
    val rows: List<Method> = helpers.flatMap { helper ->
        FixtureDex.methodsWhere(bundle, { dex -> dex.methodSection.any { it.definingClass == helper } }) { insertsMuseRow(it, helper) }
    }
    val classes: List<ClassDef> =
        FixtureDex.classes(bundle, (buttons + rows + gates).map { it.definingClass }.toSet() + helpers).values.toList()
}

/**
 * Muse's floating button and row in Chats (#715) on every declared build: one method of the chat
 * list's controller mounts the button, one method puts the row among the chats, and each asks the
 * extension before its first instruction. With a yes the first returns and the second goes on with
 * no row and the flag that takes the server's Muse chats out, so the read of both after the hook is
 * Facebook's own code from its first instruction.
 */
class MuseEntryFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()
    private fun Instruction.target() = (this as? ReferenceInstruction)?.reference?.toString()
    private fun List<Instruction>.shape() = filter { it.opcode != Opcode.NOP }.map { it.opcode to it.target() }

    @Test
    fun `each declared build mounts one Muse button and inserts one Muse row, and both ask first`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val muse = MuseEntries(bundle)
                assertEquals("$name: methods mounting Muse's button", 1, muse.buttons.size)
                assertEquals("$name: classes with the Muse row's gate", 1, muse.helpers.size)
                assertEquals("$name: methods putting the Muse row in the list", 1, muse.rows.size)
                val button = muse.buttons.single()
                val row = muse.rows.single()

                // Facebook's own ways through the insert with no row: the flag picks between the list
                // as it came and the list without the server's Muse chats.
                val stockRow = row.body()
                val list = row.implementation!!.registerCount - 2
                assertTrue("$name: a list with no row and no flag comes back as it is", stockRow.any {
                    it.opcode == Opcode.RETURN_OBJECT && (it as OneRegisterInstruction).registerA == list
                })
                assertTrue("$name: the row and the flag are tested",
                    listOf(list - 1, list + 1).all { register -> stockRow.any { it.opcode == Opcode.IF_EQZ && (it as OneRegisterInstruction).registerA == register } })

                val context = PatchContexts.of(muse.classes)
                val mount = context.mutableClassDefBy(button.definingClass).findMutableMethodOf(button)
                val insert = context.mutableClassDefBy(row.definingClass).findMutableMethodOf(row)
                val stockButton = button.body()
                mount.leaveMuseButtonOutWhileHidden()
                insert.leaveMuseRowOutWhileHidden()

                val mounted = mount.body()
                assertEquals("$name: the button's question", listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.RETURN_VOID),
                    mounted.take(4).map { it.opcode })
                assertEquals("$name: asks the button hook", MUSE_BUTTON_HOOK, mounted[0].target())
                assertEquals("$name: a no is Facebook's first instruction", 4, (mounted[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: Facebook's mount follows", stockButton.shape(), mounted.drop(4).shape())

                val inserted = insert.body()
                val p0 = row.implementation!!.registerCount - 3
                assertEquals("$name: the row's question",
                    listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.MOVE_FROM16, Opcode.CONST_4, Opcode.MOVE_OBJECT_FROM16),
                    inserted.take(6).map { it.opcode }.map { if (it == Opcode.MOVE_16) Opcode.MOVE_FROM16 else if (it == Opcode.MOVE_OBJECT_16) Opcode.MOVE_OBJECT_FROM16 else it })
                assertEquals("$name: asks the row hook", MUSE_ROW_HOOK, inserted[0].target())
                assertEquals("$name: with the row", listOf(p0, 1), (inserted[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
                assertEquals("$name: a no is Facebook's first instruction", 6, (inserted[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: the yes goes into the flag", listOf(p0 + 2, 0), (inserted[3] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: then nothing", listOf(0, 0), listOf((inserted[4] as OneRegisterInstruction).registerA, (inserted[4] as NarrowLiteralInstruction).narrowLiteral))
                assertEquals("$name: is the row", listOf(p0, 0), (inserted[5] as TwoRegisterInstruction).let { listOf(it.registerA, it.registerB) })
                assertEquals("$name: Facebook's insert follows", stockRow.shape(), inserted.drop(6).shape())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
