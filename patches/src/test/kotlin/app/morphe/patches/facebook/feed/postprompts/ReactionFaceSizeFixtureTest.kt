/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.layout.theme.INLINE_REACTIONS
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide post prompts' Reaction face size hooks (#721) on every Facebook build the bundle declares:
 * the facepile factory's face size in pixels and the token pile's both pass through the extension
 * right after Facebook works them out, in the register Facebook keeps them in, and nothing else in
 * either method moves. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class ReactionFaceSizeFixtureTest {
    private fun Instruction.call(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun same(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
        a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    @Test
    fun `each declared build's reaction faces are sized through the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val component = FixtureDex.classesHolding(bundle, INLINE_REACTIONS)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }.single()
                val candidates = facepileTypes(component) { true }
                val loaded = FixtureDex.classes(bundle, candidates.toSet())
                val facepileType = facepileTypes(component) { type ->
                    loaded[type]?.let { it.superclass == DRAWABLE && it.methods.any { m -> isDrawMethod(m, "draw") } } == true
                }.single()
                val facepile = loaded.getValue(facepileType)
                val factory = component.methods.single { AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == facepileType }
                val faceSite = facepileSizeSite(factory)
                assertNotNull("$name: ${component.type}->${factory.name} has no face size where the hook goes", faceSite)

                val bar = FixtureDex.classes(bundle, setOf(PILLS_BLING_BAR)).getValue(PILLS_BLING_BAR)
                val (pick, set) = bar.methods.flatMap { method ->
                    val code = method.implementation?.instructions?.toList() ?: emptyList()
                    code.indices.mapNotNull { pickerHandOff(code, it) }
                }.distinctBy { (pick, set) -> "$pick $set" }.single()
                val pile = FixtureDex.classes(bundle, setOf(set.definingClass)).getValue(set.definingClass)
                val pileSite = pileSizeSite(pile)
                assertNotNull("$name: ${pile.type} reads no face size where the hook goes", pileSite)
                // Negative control: the pile's constructor reads a second dimension that isn't taken.
                val dimensions = pileSite!!.method.implementation!!.instructions.count {
                    (it as? ReferenceInstruction)?.reference.let { r -> r is MethodReference && r.name == "getDimensionPixelSize" }
                }
                assertTrue("$name: ${pile.type} reads one dimension, so the first-read check proves nothing", dimensions > 1)

                val setter = pile.methods.single { it.name == set.name && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/util/List;") }
                val face = setter.implementation!!.instructions.filter { it.opcode == Opcode.INVOKE_VIRTUAL }
                    .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
                    .single { it.parameterTypes.isEmpty() && it.returnType == DRAWABLE }
                val more = FixtureDex.classes(bundle, setOf(pick.definingClass, face.definingClass))
                val context = PatchContexts.of(listOf(component, facepile, bar, pile) + more.values)
                sizeReactionFaces()

                for (site in listOf(faceSite!!, pileSite)) {
                    val before = site.method.implementation!!.instructions.toList()
                    val patched = context.mutableClassDefBy(site.method.definingClass).methods.single { same(it, site.method) }
                        .implementation!!.instructions.toList()
                    val where = "$name: ${site.method.definingClass}->${site.method.name}"
                    val hook = site.result + 1
                    assertEquals("$where: the size goes to the extension right after Facebook takes it", FACE_SIZE, patched[hook].call())
                    val handed = patched[hook] as RegisterRangeInstruction
                    assertEquals("$where: handed the size's own register", site.register to 1, handed.startRegister to handed.registerCount)
                    assertEquals("$where: and takes the answer back into it", Opcode.MOVE_RESULT to site.register,
                        patched[hook + 1].opcode to (patched[hook + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$where: the rest is Facebook's", before.map { it.opcode.kind() },
                        patched.filterIndexed { at, _ -> at != hook && at != hook + 1 }.map { it.opcode.kind() })
                }
                checked += name
            }
        }
        assertTrue("no declared build was checked", checked.isNotEmpty())
    }

    /** Reads a widened goto as the goto it was, since an insert can push a branch past a short one's reach. */
    private fun Opcode.kind(): Opcode = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this
}
