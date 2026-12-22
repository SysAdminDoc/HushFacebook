/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.shared.redexOriginalName
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.util.MethodUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Open photos at full size on every declared build (#725): the photo page loads its photo in one
 * method, that method asks the extension for both addresses before anything else, and the image
 * options get their decode size right before they're built. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 *
 * Read 2026-12-22: the page is 589 `LX/0CDc;` and 591 `LX/0D5P;`, its loader `A04` on both.
 */
class FullSizePhotoFixtureTest {
    private val versions = Fixtures.versions()

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

    private fun photoPage(bundle: File): ClassDef {
        val pages = mutableListOf<ClassDef>()
        FixtureDex.forEach(bundle) { dex ->
            if (dex.stringSection.none { it == PHOTO_PAGE }) return@forEach
            dex.classes.filter { redexOriginalName(it) == PHOTO_PAGE }.mapTo(pages) { ImmutableClassDef.of(it) }
        }
        assertEquals("${bundle.name}: classes named $PHOTO_PAGE", 1, pages.size)
        return pages.single()
    }

    /** Where each branch of [code] lands, by index. */
    private fun landings(code: List<Instruction>): Set<Int> {
        val offsets = code.runningFold(0) { at, instruction -> at + instruction.codeUnits }
        return code.indices.mapNotNull { (code[it] as? OffsetInstruction)?.let { jump -> offsets.indexOf(offsets[it] + jump.codeOffset) } }.toSet()
    }

    /** The bits of the constants [type]'s own factory builds one from, in the places of the two floats. */
    private fun factoryFloats(type: ClassDef): Pair<Int?, Int?>? = type.methods
        .filter { AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null && it.returnType == type.type }
        .firstNotNullOfOrNull { factory ->
            val code = factory.code()
            val held = code.filter { it is NarrowLiteralInstruction && it is OneRegisterInstruction }
                .associate { (it as OneRegisterInstruction).registerA to (it as NarrowLiteralInstruction).narrowLiteral }
            code.firstOrNull { it.called()?.name == "<init>" && it.called()?.parameterTypes?.size == 4 }
                ?.let { it as FiveRegisterInstruction }?.let { held[it.registerF] to held[it.registerG] }
        }

    @Test
    fun `each declared build's photo page asks the extension which copy to load and how big to decode it`() {
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val page = photoPage(bundle)
                val stock = photoLoader(page)
                assertNotNull("$name: ${page.type} has no single loader", stock)
                val code = stock!!.code()
                assertTrue("$name: nothing in the photo page calls its loader",
                    page.methods.filter { it.implementation != null && it.name != stock.name }
                        .any { method -> method.code().any { it.called()?.toString() == stock.toString() } })

                val made = code.filter { it.opcode == Opcode.INVOKE_DIRECT }
                    .flatMap { it.called()!!.parameterTypes.map(CharSequence::toString) }.filter { it != page.type }.toSet()
                val builders = FixtureDex.classes(bundle, made)
                val held = FixtureDex.classes(bundle, builders.values.flatMap { it.instanceFields }.map { it.type }.toSet())
                val load = photoPageLoad(page) { builders[it] ?: held[it] }
                assertNotNull("$name: the image options' builder isn't found in $stock", load)
                val decodeSize = held.getValue(load!!.size.type)
                assertEquals("$name: ${decodeSize.type} isn't Fresco's decode size, 2048 at most and rounded up by 2/3",
                    2048f.toRawBits() to 0x3f2aaaab, factoryFloats(decodeSize))
                val jumps = landings(code)
                assertFalse("$name: a branch lands on a hook in $stock", 0 in jumps || load.at in jumps)

                val context = PatchContexts.of(builders.values + held.values + page + ExtensionDex.classDef(FULL_SIZE_PHOTOS))
                openPhotosAtFullSize()

                val patched = context.mutableClassDefBy(page.type)
                val loader = patched.methods.single { MethodUtil.methodSignaturesMatch(it, stock) }.code()
                assertEquals("$name: the loader doesn't ask for both addresses first",
                    listOf(FULL_SIZE_FIRST, FULL_SIZE_SHOWN), loader.take(6).mapNotNull { it.called()?.toString() })
                val registers = stock.implementation!!.registerCount
                assertEquals("$name: the loader's addresses aren't replaced with the answers", listOf(registers - 3, registers - 2),
                    loader.subList(4, 6).map { (it as OneRegisterInstruction).registerA })
                val room = load.at + 6
                assertEquals("$name: the options aren't handed to the helper right before they're built",
                    "${page.type}->$FULL_SIZE_HELPER(${load.size.definingClass})V", loader[room].called().toString())
                assertEquals("$name: the helper gets another register than the options' builder",
                    (loader[room + 2] as FiveRegisterInstruction).registerD, (loader[room] as FiveRegisterInstruction).registerC)
                assertEquals("$name: the loader's own code changed", code.map { it.opcode },
                    (loader.drop(6).take(load.at) + loader.drop(room + 1)).map { it.opcode })

                val helper = patched.methods.single { it.name == FULL_SIZE_HELPER }
                assertTrue("$name: the helper is public and static",
                    AccessFlags.PUBLIC.isSet(helper.accessFlags) && AccessFlags.STATIC.isSet(helper.accessFlags))
                assertEquals("$name: the helper asks once and makes one decode size",
                    listOf(FULL_SIZE_ROOM, "${decodeSize.type}-><init>(IIFF)V"), helper.code().mapNotNull { it.called()?.toString() })
                assertEquals("$name: the helper writes another field", load.size.toString(),
                    ((helper.code().single { it.opcode == Opcode.IPUT_OBJECT } as ReferenceInstruction).reference as FieldReference).toString())

                val inBuild = context.mutableClassDefBy(FULL_SIZE_PHOTOS).methods.single { it.name == "inBuild" }.code()
                assertEquals("$name: the switch is left out of a build that has it", 1,
                    (inBuild.first { it.opcode == Opcode.CONST_4 } as NarrowLiteralInstruction).narrowLiteral)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
