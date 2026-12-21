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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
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

    /** Include the real listener, dispatcher, request and source the renderer follows. */
    private fun playbackClasses(bundle: File): Collection<ClassDef> {
        val prefix = "Lcom/facebook/video/heroplayer/service/heroexoplayer2/"
        val hero = prefix + "HeroExoPlayer2EventListener;"
        val init = prefix + "HeroExoPlayer2InitHelper;"
        val classes = renderers(bundle).associateBy { it.type }.toMutableMap()
        classes += FixtureDex.classes(bundle, setOf(hero, init))
        val listener = classes.getValue(hero)
        val request = listener.fields.single { it.name == "mVideoPlayRequest" }.type
        val service = listener.fields.single { it.name == "mHeroServicePlayer" }.type
        classes += FixtureDex.classes(bundle, renderers(bundle).flatMap { renderer ->
            renderer.fields.map { it.type }
        }.toSet() + listener.interfaces + request + service)
        classes += FixtureDex.classes(bundle, classes.getValue(request).fields.map { it.type }.toSet())
        return classes.values
    }

    private fun Instruction.field() = (this as ReferenceInstruction).reference as FieldReference

    /** The player can switch requests before the old renderer gets its last clock read. */
    private fun BytecodePatchContext.capturedOwner(renderer: ClassDef): FieldReference {
        val original = renderer.methods.single { it.name == "onEnabled" }
        val enabled = mutable(original).implementation!!
        val added = enabled.instructions.take(enabled.instructions.size - original.implementation!!.instructions.count())
        val reads = added.filter { it.opcode == Opcode.IGET_OBJECT }
        assertEquals("${renderer.type}: renderer, listener, both request paths, source and id", 6, reads.size)
        assertEquals("this renderer", enabled.registerCount - 3, (reads.first() as TwoRegisterInstruction).registerB)
        assertEquals(renderer.type, reads.first().field().definingClass)
        val request = reads[2].field()
        val service = reads[3].field()
        assertEquals("mVideoPlayRequest", request.name)
        assertEquals("mHeroServicePlayer", service.name)
        val getter = added.single { it.opcode == Opcode.INVOKE_INTERFACE }
        assertEquals("the renderer listener's player supplies the request",
            "${service.type}->getVideoPlayRequest()${request.type}", calls(getter).toString())
        assertEquals(request.type, reads[4].field().definingClass)
        assertEquals(reads[4].field().type, reads[5].field().definingClass)
        assertEquals("Ljava/lang/String;", reads.last().field().type)
        val guarded = enabled.tryBlocks.single()
        val address = added.takeWhile { it !== getter }.sumOf { it.codeUnits }
        assertEquals("guard only the service call", address, guarded.startCodeAddress)
        assertEquals("a detached service cannot keep an old id", listOf(Opcode.CONST_4, Opcode.IPUT_OBJECT),
            added.takeLast(2).map { it.opcode })
        assertEquals(0, (added[added.lastIndex - 1] as NarrowLiteralInstruction).narrowLiteral)
        val stored = added.last().field()
        val owner = mutableClassDefBy(renderer.type).instanceFields.single { it.name == stored.name }
        assertTrue(AccessFlags.PRIVATE.isSet(owner.accessFlags))
        assertEquals("Ljava/lang/String;", owner.type)
        return stored
    }

    @Test
    fun `each clock read hands its position to the extension and keeps the answer`() = bundles { bundle ->
        val context = PatchContexts.of(playbackClasses(bundle) + ExtensionDex.classDef(SETTINGS_STATUS))
        val reads = renderers(bundle).flatMap { readsOf(bundle, it) }
        audioDelayPatch.execute(context)
        val owners = renderers(bundle).associate { it.type to context.capturedOwner(it) }
        for (read in reads) {
            val where = "${bundle.name}: ${read.method.definingClass}->${read.method.name}"
            val code = read.method.implementation!!.instructions.toList()
            val body = context.mutable(read.method).implementation!!.instructions.toList()
            val extra = body.size - code.size
            for (index in code.indices) {
                val shifted = if (index <= read.at) index else index + extra
                assertEquals("$where: instruction $index", code[index].opcode, body[shifted].opcode)
            }
            val hook = body.subList(read.at + 1, read.at + 1 + extra)
            val ask = hook[hook.size - 2]
            assertEquals("$where: id and position", "$AUDIO_DELAY->shift(Ljava/lang/String;J)J", calls(ask).toString())
            val unused = (code[read.at + 1] as OneRegisterInstruction).registerA
            val registers = ask as FiveRegisterInstruction
            assertEquals("$where: the ask's registers", listOf(3, unused, read.position, read.position + 1),
                listOf(registers.registerCount, registers.registerC, registers.registerD, registers.registerE))
            assertEquals("$where: no live player lookup even at stop",
                listOf(Opcode.IGET_OBJECT, Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_WIDE), hook.map { it.opcode })
            assertEquals("$where: captured id", owners.getValue(read.method.definingClass), hook.first().field())
            val owner = hook.first() as TwoRegisterInstruction
            assertEquals("$where: starts at this renderer", read.method.implementation!!.registerCount - 1, owner.registerB)
            assertEquals("$where: sends this id", unused, owner.registerA)
            val answer = hook.last()
            assertEquals("$where: the answer's form", Opcode.MOVE_RESULT_WIDE, answer.opcode)
            assertEquals("$where: the answer's register", read.position, (answer as OneRegisterInstruction).registerA)
            val compare = body[read.at + extra + 2] as ThreeRegisterInstruction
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
    fun `an unrecognized renderer still gets the saved delay`() = bundles { bundle ->
        val context = PatchContexts.of(renderers(bundle) + ExtensionDex.classDef(SETTINGS_STATUS))
        audioDelayPatch.execute(context)
        for (read in renderers(bundle).flatMap { readsOf(bundle, it) }) {
            val ask = context.mutable(read.method).implementation!!.instructions.elementAt(read.at + 1)
            assertEquals("$AUDIO_DELAY->shift(J)J", calls(ask).toString())
        }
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
