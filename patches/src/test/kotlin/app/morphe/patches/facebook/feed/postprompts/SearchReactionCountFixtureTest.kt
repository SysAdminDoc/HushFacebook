/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.words.SEARCH_CARD_KEY
import app.morphe.patches.facebook.feed.words.builds
import app.morphe.patches.facebook.feed.words.searchPostBuilders
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reaction count on post cards in search results (#778), on every declared Facebook build: each
 * builder a search card hands its post to reads one text beside an icon's name for the item under
 * the post, and Hide post prompts hands that text to the extension right after it's read, keeping
 * the answer where the builder reads it next.
 */
class SearchReactionCountFixtureTest {
    /** The classes [methods] call statically. */
    private fun calledStatically(methods: List<Method>): Set<String> = methods.flatMap { method ->
        method.implementation?.instructions?.filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
            ?.map { ((it as ReferenceInstruction).reference as MethodReference).definingClass } ?: emptyList()
    }.toSet()

    private fun called(instruction: Instruction): String? {
        if (instruction.opcode != Opcode.INVOKE_STATIC_RANGE && instruction.opcode != Opcode.INVOKE_STATIC) return null
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        return "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}"
    }

    private fun matching(classDef: ClassDef, wanted: MethodReference): Method = classDef.methods.single {
        it.name == wanted.name && it.returnType == wanted.returnType &&
            it.parameterTypes.map(CharSequence::toString) == wanted.parameterTypes.map(CharSequence::toString)
    }

    @Test
    fun `the item under a search post card asks the extension for its text, on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val cards = FixtureDex.classesHolding(bundle, SEARCH_CARD_KEY)
                val cardTypes = cards.map { it.type }.toSet()
                val makers = mutableListOf<ClassDef>()
                FixtureDex.forEach(bundle) { dex ->
                    for (classDef in dex.classes) {
                        if (classDef.methods.any { builds(it, cardTypes) }) makers += ImmutableClassDef.of(classDef)
                    }
                }
                val cardMethods = cards.flatMap { card -> card.methods.filter { holdsString(it, SEARCH_CARD_KEY) } } +
                    makers.flatMap { maker -> maker.methods.filter { builds(it, cardTypes) } }
                val builderClasses = FixtureDex.classes(bundle, calledStatically(cardMethods))
                val pool = (cards + makers + builderClasses.values).distinctBy { it.type }.associateBy { it.type }
                val context = PatchContexts.of(pool.values)

                val builders = with(context) { searchPostBuilders() }
                assertTrue("$name: no search card hands its post to a builder", builders.isNotEmpty())
                val before = builders.associateWith { builder ->
                    val method = matching(pool.getValue(builder.definingClass), builder)
                    val result = searchCountTextResult(method)
                    assertNotNull("$name: ${builder.definingClass}->${builder.name} reads no item text beside an icon", result)
                    val code = method.implementation!!.instructions.toList()
                    val getter = (code[result!! - 1] as ReferenceInstruction).reference as MethodReference
                    assertTrue("$name: the text comes from an interface getter", code[result - 1].opcode in setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE))
                    assertEquals("$name: the getter answers a String", "Ljava/lang/String;", getter.returnType)
                    assertTrue("$name: the builder turns an icon name into its enum",
                        code.any { (it as? ReferenceInstruction)?.reference.let { r -> r is MethodReference && r.name == "valueOf" } })
                    Triple(code, result, (code[result] as OneRegisterInstruction).registerA)
                }

                with(context) { hideSearchReactionCount() }
                for ((builder, seen) in before) {
                    val (code, result, text) = seen
                    val after = matching(mutableClassDefBy(builder.definingClass), builder)
                        .implementation!!.instructions.toList()
                    assertEquals("$name: instructions added", code.size + 2, after.size)
                    assertEquals("$name: the hook, right after the text is read", SEARCH_REACTION_COUNT, called(after[result + 1]))
                    assertEquals("$name: the hook reads the text", listOf(text), after[result + 1].namedRegisters())
                    assertEquals("$name: its answer goes back", Opcode.MOVE_RESULT_OBJECT, after[result + 2].opcode)
                    assertEquals("$name: into the same register", text, (after[result + 2] as OneRegisterInstruction).registerA)
                    assertEquals("$name: one hook per builder", 1, after.count { called(it) == SEARCH_REACTION_COUNT })
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
