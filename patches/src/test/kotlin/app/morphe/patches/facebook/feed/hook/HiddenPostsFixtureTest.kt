/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.hook

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.resolveStatic
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hidden-post hooks on every Facebook build the bundle declares (#444): the two publishes of a
 * post's local visibility, one by id and one by story, each get one call handing the extension the
 * post's id and Facebook's visibility value, in the registers that hold them there, and nothing else
 * changes. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class HiddenPostsFixtureTest {
    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.call(): String? = ((this as? ReferenceInstruction)?.reference)?.toString()

    /**
     * Where the publishes found without the string table read the post's id, per build that loads the
     * visibility's name in place: 590 does in both, the by id one at 0 and the by story one at 13.
     */
    private val namedInPlace = mapOf("590.1.0.55.111" to listOf(0, 13))

    @Test
    fun `each declared build hands every hide and Undo to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val naming = FixtureDex.classesHolding(bundle, LOCAL_STORY_VISIBILITY).associateBy { it.type }
                val owners = (naming.values + FixtureDex.classesHolding(bundle, VISIBILITY_BUILDER_CAST)).distinctBy { it.type }
                val resolve = { call: MethodReference -> naming[call.definingClass]?.let { resolveStatic(it, call) } }
                val publishes = owners.flatMap { owner -> owner.methods.mapNotNull { hidePublish(it, resolve) } }
                assertEquals("$name: publishes ${publishes.map { "${it.method.definingClass}->${it.method.name}" }}",
                    2, publishes.size)
                assertEquals("$name: the publishes' classes", 1, publishes.map { it.method.definingClass }.distinct().size)
                publishes.single { it.at == 0 }
                val byStory = publishes.single { it.at > 0 }
                // Negative control: up to 589 the by story publish is only found through the string table.
                // 590 loads the visibility's name in place, so both are found without it.
                assertEquals("$name: publishes found with no string table", (namedInPlace[version] ?: listOf(0)).sorted(),
                    owners.flatMap { owner -> owner.methods.mapNotNull { hidePublish(it) { null } } }.map { it.at }.sorted())
                assertEquals("$name: the id's read", Opcode.MOVE_RESULT_OBJECT, byStory.method.body()[byStory.at - 1].opcode)
                assertTrue("$name: registers a plain call reaches", publishes.all { it.id <= 15 && it.visibility <= 15 })

                val context = PatchContexts.of(owners)
                hiddenPostsPatch.execute(context)
                for (publish in publishes) {
                    val before = publish.method.body()
                    val after = context.mutableClassDefBy(publish.method.definingClass).methods.single {
                        it.name == publish.method.name &&
                            it.parameterTypes.map(CharSequence::toString) == publish.method.parameterTypes.map(CharSequence::toString)
                    }.body()
                    val added = after[publish.at]
                    assertEquals("$name ${publish.method.name}: the hook", PUBLISHED, added.call())
                    val registers = (added as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD) }
                    assertEquals("$name ${publish.method.name}: id and visibility", listOf(publish.id, publish.visibility), registers)
                    assertEquals("$name ${publish.method.name}: one hook", 1, after.count { it.call() == PUBLISHED })
                    assertEquals("$name ${publish.method.name}: the rest", before.map { it.opcode },
                        after.filterIndexed { index, _ -> index != publish.at }.map { it.opcode })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
