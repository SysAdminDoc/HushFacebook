/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.upload

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Upload photos in HD on each declared Facebook build (#725): the Spectrum resizer's entry names the
 * upload settings class, one builder makes it with both the 6144 HD side and the 2048 plain one, and
 * the builder asks the extension first, handing over its mode, scale, size and HD flag and keeping
 * the answer in the flag. The rest of the builder stays as Facebook wrote it. SettingsStatus says
 * the patch is in.
 */
class UploadPhotosInHdFixtureTest {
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

    private fun same(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
        a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    /** A goto at any width: the two added instructions can push a goto past its reach. */
    private fun Opcode.normal() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this

    @Test
    fun `each declared build's photo upload settings ask the extension about HD first`() = bundles { bundle ->
        // Probed on the arm64 589 and 590 builds (2026-12-13): the resizer's entry is the only
        // method of SpectrumImageResizerImpl that can skip the encode.
        val resizerClasses = FixtureDex.classesHolding(bundle, TRANSCODING_SKIPPED).filter { it.type == SPECTRUM_RESIZER }
        val resizers = resizerClasses.flatMap { owner -> owner.methods.filter(::isResizerEntry) }
        assertEquals("${bundle.name}: the resizer's entry", 1, resizers.size)
        val settings = settingsClassOf(resizers.single())

        val builders = FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
            dex.typeSection.any { it.toString() == settings }
        }) { isSizeBuilder(it, settings) }
        assertEquals("${bundle.name}: the builder of $settings", 1, builders.size)
        val builder = builders.single()
        val owner = FixtureDex.classes(bundle, setOf(builder.definingClass)).getValue(builder.definingClass)
        val code = builder.implementation!!.instructions.toList()

        val context = PatchContexts.of(resizerClasses + owner + ExtensionDex.classDef(SETTINGS_STATUS))
        assertEquals("${bundle.name}: the patch finds the same builder", builder.definingClass,
            context.findSizeBuilder().definingClass)
        uploadPhotosInHdPatch.execute(context)

        val body = context.mutableClassDefBy(builder.definingClass).methods.single { same(it, builder) }
            .implementation!!.instructions.toList()
        val where = "${bundle.name}: ${builder.definingClass}->${builder.name}"
        assertEquals("$where: two instructions added", code.size + 2, body.size)

        // The mode is p2: this and the session come first, then the mode, scale, width, height and flag.
        val mode = builder.implementation!!.registerCount - 11 + 2
        val ask = body[0]
        assertEquals("$where: the ask's form", Opcode.INVOKE_STATIC_RANGE, ask.opcode)
        assertEquals("$where: the ask", PHOTO_HD_CALL, (ask as ReferenceInstruction).reference.toString())
        assertEquals("$where: the ask starts at the mode", mode, (ask as RegisterRangeInstruction).startRegister)
        assertEquals("$where: the ask reads mode, scale, width, height and flag", 5, ask.registerCount)
        val answer = body[1]
        assertEquals("$where: the answer's form", Opcode.MOVE_RESULT, answer.opcode)
        assertEquals("$where: the answer goes in the flag", mode + 4, (answer as OneRegisterInstruction).registerA)
        for (at in code.indices) {
            assertEquals("$where: instruction $at", code[at].opcode.normal(), body[at + 2].opcode.normal())
        }
        assertTrue("$where: the builder still picks the HD side",
            body.any { (it as? com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction)?.narrowLiteral == HD_SIDE })

        val status = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "photoUploadHd" }
            .implementation!!.instructions.toList()
        assertEquals("${bundle.name}: SettingsStatus answers first", listOf(Opcode.CONST_4, Opcode.RETURN),
            status.take(2).map { it.opcode })
        assertEquals("${bundle.name}: SettingsStatus says the patch is in", 1L,
            (status.first() as WideLiteralInstruction).wideLiteral)
    }
}
