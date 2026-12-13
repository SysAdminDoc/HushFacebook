/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.audiodelay

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.media.buffer.sameMethod
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Audio delay on each declared Facebook build (#696): every audio renderer's clock read is found,
 * its getPositionUs among them, and each hands the position it read to the extension right after
 * moving it out, before the compare with Long.MIN_VALUE. Everything else stays as Facebook wrote it.
 */
class AudioDelayFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * The bundle's classes holding a clock read, found once per bundle for all three tests: the ones
     * calling isEnded by name, then those asking the audio output what those ask with a renamed
     * isEnded of their own (590's two players' renderers, arm64 `LX/06pd;` and `LX/0glz;`).
     */
    private fun renderers(bundle: File): List<ClassDef> = found.getOrPut(bundle.path) {
        val classes = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.stringSection.none { it == IS_ENDED }) return@forEach
            for (classDef in dex.classes) {
                if (clockReads(classDef).isNotEmpty()) classes += ImmutableClassDef.of(classDef)
            }
        }
        val asks = classes.flatMap { clockReads(it) }.map(::audioOutputAsk).toSet()
        asked[bundle.path] = asks
        val named = classes.map { it.type }.toSet()
        FixtureDex.forEach(bundle) { dex ->
            for (classDef in dex.classes) {
                if (classDef.type !in named && clockReads(classDef, asks).isNotEmpty()) classes += ImmutableClassDef.of(classDef)
            }
        }
        classes
    }

    /** Every clock read of [classDef], a renderer of [bundle], the patch's way. */
    private fun readsOf(bundle: File, classDef: ClassDef): List<ClockRead> {
        renderers(bundle)
        return clockReads(classDef, asked.getValue(bundle.path))
    }

    private fun BytecodePatchContext.mutable(method: Method) =
        mutableClassDefBy(method.definingClass).methods.single { sameMethod(it, method) }

    private fun calls(instruction: Instruction) = (instruction as? ReferenceInstruction)?.reference as? MethodReference

    @Test
    fun `each declared build's audio renderers read their clock where the hook goes`() = bundles { bundle ->
        val classes = renderers(bundle)
        assertTrue("${bundle.name}: audio renderers found: ${classes.map { it.type }}", classes.size >= 2)
        for (classDef in classes) {
            val where = "${bundle.name}: ${classDef.type}"
            val reads = readsOf(bundle, classDef)
            val holding = reads.map { it.method.name }.toSet()
            // The renderer's clock answer itself is moved, directly or through the one helper it calls.
            val position = classDef.methods.single { it.name == "getPositionUs" && it.parameterTypes.isEmpty() }
            val helpers = position.implementation!!.instructions.mapNotNull { calls(it) }
                .filter { it.definingClass == classDef.type }.map { it.name }
            assertTrue("$where: its getPositionUs is moved ($holding)", "getPositionUs" in holding || helpers.any { it in holding })
            for (read in reads) {
                assertTrue("$where->${read.method.name}: a kept renderer method",
                    read.method.name in setOf("getPositionUs", "onStopped", "updateCurrentPosition"))
                val code = read.method.implementation!!.instructions.toList()
                assertEquals("$where->${read.method.name}: the move", Opcode.MOVE_RESULT_WIDE, code[read.at].opcode)
                assertTrue("$where->${read.method.name}: nothing jumps past the move", read.at + 1 !in jumpTargets(read.method))
            }
        }
    }

    @Test
    fun `each clock read hands its position to the extension and keeps the answer`() = bundles { bundle ->
        val context = PatchContexts.of(renderers(bundle) + ExtensionDex.classDef(SETTINGS_STATUS))
        val reads = renderers(bundle).flatMap { readsOf(bundle, it) }
        audioDelayPatch.execute(context)
        for (read in reads) {
            val where = "${bundle.name}: ${read.method.definingClass}->${read.method.name}"
            val code = read.method.implementation!!.instructions.toList()
            val body = context.mutable(read.method).implementation!!.instructions.toList()
            assertEquals("$where: instructions added", code.size + 2, body.size)
            for (index in code.indices) {
                val shifted = if (index <= read.at) index else index + 2
                assertEquals("$where: instruction $index", code[index].opcode, body[shifted].opcode)
            }
            val ask = body[read.at + 1]
            assertEquals("$where: the ask's form", Opcode.INVOKE_STATIC_RANGE, ask.opcode)
            assertEquals("$where: the ask", SHIFT, calls(ask).toString())
            val range = ask as RegisterRangeInstruction
            assertEquals("$where: the ask's registers", listOf(read.position, 2),
                listOf(range.startRegister, range.registerCount))
            val answer = body[read.at + 2]
            assertEquals("$where: the answer's form", Opcode.MOVE_RESULT_WIDE, answer.opcode)
            assertEquals("$where: the answer's register", read.position, (answer as OneRegisterInstruction).registerA)
            val compare = body[read.at + 4] as ThreeRegisterInstruction
            assertEquals("$where: the compare reads the answer", read.position, compare.registerB)
        }
        val asks = reads.groupBy { it.method.definingClass }
        for ((type, held) in asks) {
            val made = context.mutableClassDefBy(type).methods.sumOf { method ->
                method.implementation?.instructions?.count { calls(it)?.toString() == SHIFT } ?: 0
            }
            assertEquals("${bundle.name}: $type asks once per read", held.size, made)
        }
        val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "audioDelay" }
            .implementation!!.instructions.toList()
        assertEquals("${bundle.name}: the status answers yes", 1, (status[0] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(Opcode.RETURN, status[1].opcode)
    }

    @Test
    fun `a read something jumps into is refused`() = bundles { bundle ->
        val context = PatchContexts.of(renderers(bundle) + ExtensionDex.classDef(SETTINGS_STATUS))
        val read = renderers(bundle).flatMap { readsOf(bundle, it) }.first()
        val method = context.mutable(read.method)
        // A jump from the top of the method onto the compare's constant, past the move.
        method.addInstructionsWithLabels(0, "goto :into", ExternalLabel("into", method.implementation!!.instructions.elementAt(read.at + 1)))
        try {
            checkRead(ClockRead(method, read.at + 1, read.position))
            fail("${bundle.name}: a read with a jump into it was hooked")
        } catch (refused: PatchException) {
            assertTrue(refused.message.orEmpty(), refused.message.orEmpty().contains("jumps into its clock read"))
        }
    }

    private companion object {
        val found = java.util.concurrent.ConcurrentHashMap<String, List<ClassDef>>()

        /** The audio output questions the named renderers of each bundle ask, from [renderers]. */
        val asked = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    }
}
