/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #737: on every declared build one component draws a row of several people's stories. The
 * list its tiles come from goes through the extension, while the count that decides whether the row
 * is drawn stays Facebook's own, and each tile hands its bucket over as it comes into view.
 */
class MixedStoryRowsFixtureTest {
    private fun body(method: Method): List<Instruction> = method.implementation?.instructions?.toList().orEmpty()

    private fun reference(instruction: Instruction) = (instruction as ReferenceInstruction).reference.toString()

    private fun call(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference as? MethodReference

    @Test
    fun `each declared build's rows of several people ask the extension and tell it which tiles were in view`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val namers = FixtureDex.classesNaming(bundle, ROW_UNIT)
                val models = namers.flatMap { it.methods }.flatMap(::body).mapNotNull(::call)
                    .filter { it.parameterTypes.map { type -> type.toString() } == listOf(ROW_UNIT) }
                    .map { it.returnType }.filter { it.startsWith("L") }.toSet()
                val context = PatchContexts.of(
                    (namers + FixtureDex.classes(bundle, models).values + FixtureDex.classesHolding(bundle, TILE_FOCUS) +
                        ExtensionDex.classDef(FEED_STORIES)).distinctBy { it.type },
                )
                val row = with(context) { rowList() }
                assertNotNull("${bundle.name}: no row list", row)
                row!!
                val tile = with(context) { rowTile() }
                assertNotNull("${bundle.name}: no row tile", tile)
                tile!!
                val render = body(row.render)
                val shown = body(tile.shown)
                assertTrue("${bundle.name}: the row's items lead to the bucket its tiles hold",
                    render.mapNotNull(::call).any { it.parameterTypes.isEmpty() && it.returnType == tile.bucket.type })

                with(context) { filterMixedStoryRows() }

                val parameters = row.render.parameterTypes.map { it.toString() }
                val drawn = body(with(context) { mutableClassDefBy(row.render.definingClass) }.methods.single { method ->
                    method.name == "render" && method.parameterTypes.map { it.toString() } == parameters
                })
                val which = "${bundle.name}: ${row.render.definingClass}->render"
                val hook = row.read + 2
                assertEquals("$which: Facebook's own code up to the list", render.take(hook).map { it.opcode },
                    drawn.take(hook).map { it.opcode })
                assertEquals("$which: one hook", listOf(hook), drawn.indices.filter { call(drawn[it])?.definingClass == FEED_STORIES })
                assertEquals(which, KEPT_IN_ROW, reference(drawn[hook]))
                val handed = drawn[hook] as RegisterRangeInstruction
                assertEquals("$which: the list handed over", row.register to 1, handed.startRegister to handed.registerCount)
                assertEquals("$which: read just before", row.register, (drawn[hook - 1] as OneRegisterInstruction).registerA)
                assertEquals(which, listOf(Opcode.MOVE_RESULT_OBJECT, Opcode.CHECK_CAST), drawn.subList(hook + 1, hook + 3).map { it.opcode })
                assertEquals("$which: the answer takes its place", listOf(row.register, row.register),
                    drawn.subList(hook + 1, hook + 3).map { (it as OneRegisterInstruction).registerA })
                assertEquals(which, IMMUTABLE_LIST, ((drawn[hook + 2] as ReferenceInstruction).reference as TypeReference).type)
                // Inserted code can add or drop the padding before a switch payload.
                assertEquals("$which: Facebook's own code after it", render.drop(hook).map { it.opcode }.filter { it != Opcode.NOP },
                    drawn.drop(hook + 3).map { it.opcode }.filter { it != Opcode.NOP })
                val list = reference(render[row.read])
                val reads = render.indices.filter { (render[it] as? ReferenceInstruction)?.reference?.toString() == list }
                assertEquals("$which: the count and the tiles", 2, reads.size)
                assertEquals("$which: the count comes first", row.read, reads.last())
                assertEquals("$which: and only counts", "size", call(render[reads.first() + 3])?.name)

                val seen = body(with(context) { mutableClassDefBy(tile.shown.definingClass) }.methods.single { it.name == tile.shown.name })
                val tileName = "${bundle.name}: ${tile.shown.definingClass}->${tile.shown.name}"
                assertFalse("$tileName isn't the focus step", shown.any { (it as? ReferenceInstruction)?.reference.toString() == TILE_FOCUS })
                assertEquals(tileName, listOf(Opcode.MOVE_OBJECT_FROM16, Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC),
                    seen.take(3).map { it.opcode })
                assertEquals("$tileName: its own bucket", tile.bucket.name,
                    ((seen[1] as ReferenceInstruction).reference as FieldReference).name)
                assertEquals(tileName, TILE_IN_VIEW, reference(seen[2]))
                assertEquals("$tileName: Facebook's own step follows whole", shown.map { it.opcode }.filter { it != Opcode.NOP },
                    seen.drop(3).map { it.opcode }.filter { it != Opcode.NOP })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
