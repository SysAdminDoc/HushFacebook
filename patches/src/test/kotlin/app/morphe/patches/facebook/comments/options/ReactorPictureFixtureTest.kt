/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Hold a profile picture to see it bigger on reaction lists (#796) on every Facebook build the
 * bundle declares. The list's kept base class gets its onViewCreated hook first thing, and every
 * load of reactors_profile_image_size has its boxed size go through the extension right after the
 * call that boxes it (591's Integer.valueOf, 589's own static), with nothing landing between.
 * Nothing here names an obfuscated class. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReactorPictureFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.filter { it.opcode != Opcode.NOP }

    private fun Method.raw(): List<Instruction> = implementation!!.instructions.toList()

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

    @Test
    fun `each declared build's reaction list and picture size are found and hooked`() = bundles { bundle ->
        val name = bundle.name
        val list = FixtureDex.classes(bundle, setOf(REACTORS_LIST)).values.single()
        val shown = reactorsListShown(list)
        val shownBefore = shown.code()
        val methods = FixtureDex.methodsWhere(bundle, { dex -> dex.stringSection.any { it == REACTORS_IMAGE_SIZE } }) {
            it.definingClass.startsWith(EXTENSION_CLASSES).not() && holdsString(it, REACTORS_IMAGE_SIZE)
        }
        assertTrue("$name: the reaction list's queries ask for a picture size, found ${methods.size}", methods.size >= 2)
        val sizes = reactorsImageSizes(methods)
        assertEquals("$name: every query's size is taken", methods.size, sizes.size)
        val before = sizes.associate { it.method.descriptor() to it.method.raw() }

        val owners = FixtureDex.classes(bundle, (sizes.map { it.method.definingClass } + REACTORS_LIST).toSet()).values.toList()
        val context = PatchContexts.of(owners)
        hookReactorPictures(shown, sizes) { type -> context.mutableClassDefBy(type) }

        val code = context.mutableClassDefBy(REACTORS_LIST).methods.single { it.descriptor() == shown.descriptor() }.code()
        assertEquals("$name: the list's hook is the first instruction", LIST_SHOWN, code[0].reference())
        val range = code[0] as RegisterRangeInstruction
        val registers = shown.implementation!!.registerCount
        assertEquals("$name: it takes this and the view", listOf(registers - 3, 2), listOf(range.startRegister, range.registerCount))
        assertEquals("$name: and Facebook's own code follows unchanged", shownBefore.map { it.opcode }, code.drop(1).map { it.opcode })

        for (site in sizes) {
            val stock = before.getValue(site.method.descriptor())
            val hooked = context.mutableClassDefBy(site.method.definingClass).methods
                .single { it.descriptor() == site.method.descriptor() }.raw()
            val boxing = (stock[site.at - 2] as ReferenceInstruction).reference as MethodReference
            assertEquals("$name: the size was just boxed, by $boxing", "Ljava/lang/Integer;", boxing.returnType)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, stock[site.at - 1].opcode)
            assertEquals("$name: into the register the hook takes", site.register, (stock[site.at - 1] as OneRegisterInstruction).registerA)
            assertEquals("$name: the size goes to the extension", IMAGE_SIZE, hooked[site.at].reference())
            assertEquals(site.register, (hooked[site.at] as RegisterRangeInstruction).startRegister)
            assertEquals(Opcode.MOVE_RESULT_OBJECT, hooked[site.at + 1].opcode)
            assertEquals("$name: and comes back in the same register", site.register, (hooked[site.at + 1] as OneRegisterInstruction).registerA)
            assertEquals(
                "$name: then the name loads and the pair goes in, as before",
                REACTORS_IMAGE_SIZE,
                ((hooked[site.at + 2] as ReferenceInstruction).reference as StringReference).string,
            )
            assertTrue("$name: nothing lands between the boxing and the hook", !landsOn(site.method, site.at))
            assertEquals("$name: two instructions more", stock.count { it.opcode != Opcode.NOP } + 2 * sizes.count { it.method.descriptor() == site.method.descriptor() },
                hooked.count { it.opcode != Opcode.NOP })
        }
    }

    @Test
    fun `a build with no reaction list or size refuses`() {
        assertThrows(PatchException::class.java) { reactorsImageSizes(emptyList()) }
    }

    @Test
    fun `the extension has the hooks`() {
        val methods = ExtensionDex.classDef(CLASS).methods.associateBy { it.name }
        fun signature(name: String) = methods[name]?.let { "(" + it.parameterTypes.joinToString("") + ")" + it.returnType }
        assertEquals("(Ljava/lang/Object;Landroid/view/View;)V", signature("listShown"))
        assertEquals("(Ljava/lang/Integer;)Ljava/lang/Integer;", signature("imageSize"))
    }

    private companion object {
        const val CLASS = "Lapp/morphe/extension/facebook/download/ReactorPictures;"
        const val LIST_SHOWN = "$CLASS->listShown(Ljava/lang/Object;Landroid/view/View;)V"
        const val IMAGE_SIZE = "$CLASS->imageSize(Ljava/lang/Integer;)Ljava/lang/Integer;"
    }
}
