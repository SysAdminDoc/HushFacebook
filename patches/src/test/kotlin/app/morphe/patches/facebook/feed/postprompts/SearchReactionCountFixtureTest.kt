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
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The reaction count on post cards in search results (#778), on every declared Facebook build: each
 * builder a search card hands its post to reads one text beside an icon's name for the item under
 * the post, and Hide post prompts hands that text to the extension right after it's read, keeping
 * the answer where the builder reads it next. The video and reel cards in the same results come
 * from another builder that puts a fixed thumbs-up beside the count it formats, and that count is
 * handed to the extension the same way.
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

    /** Hands [check] each bundle of every declared Facebook build, and fails when a build has none. */
    private fun forEachDeclaredBundle(check: (String, File) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle.name, bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** The search cards in [bundle], the classes that build them and the classes they call statically, by type. */
    private fun searchPool(bundle: File): Map<String, ClassDef> {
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
        return (cards + makers + builderClasses.values).distinctBy { it.type }.associateBy { it.type }
    }

    /** Where each branch of [code] lands, by index, switches left out. */
    private fun landings(code: List<Instruction>): List<Int> {
        val address = IntArray(code.size)
        var next = 0
        code.forEachIndexed { at, instruction ->
            address[at] = next
            next += instruction.codeUnits
        }
        val indexAt = address.withIndex().associate { (at, codeAddress) -> codeAddress to at }
        return code.indices.filter {
            code[it] is OffsetInstruction && code[it].opcode != Opcode.PACKED_SWITCH && code[it].opcode != Opcode.SPARSE_SWITCH
        }.map { indexAt.getValue(address[it] + (code[it] as OffsetInstruction).codeOffset) }
    }

    @Test
    fun `the item under a search post card asks the extension for its text, on each declared build`() = forEachDeclaredBundle { name, bundle ->
        val pool = searchPool(bundle)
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
    }

    @Test
    fun `the count beside a fixed thumbs-up on video and reel cards asks the extension too, on each declared build`() = forEachDeclaredBundle { name, bundle ->
        val posts = searchPool(bundle)
        val builders = with(PatchContexts.of(posts.values)) { searchPostBuilders() }
        val card = builders.map { it.returnType }.distinct().single()
        val pool = (posts.values + FixtureDex.classesNaming(bundle, card)).distinctBy { it.type }.associateBy { it.type }
        val context = PatchContexts.of(pool.values)

        val slots = builders.map { builder ->
            val method = matching(pool.getValue(builder.definingClass), builder)
            searchCardSlots(method, searchCountTextResult(method)!!)
        }
        assertTrue("$name: a post builder's card slots weren't found", slots.none { it == null })
        val slot = slots.filterNotNull().distinctBy { "${it.card} ${it.text} ${it.icon}" }.single()
        assertEquals("$name: the slots are the post builders' card's", card, slot.card)

        val postKeys = builders.map { it.toString() }.toSet()
        val others = pool.values.flatMap { classDef ->
            classDef.methods.mapNotNull { method ->
                if (method.toString() in postKeys) return@mapNotNull null
                searchCardCountResults(method, slot)?.let { method to it }
            }
        }
        assertEquals("$name: one other builder puts a fixed icon beside a count (${others.map { it.first }})", 1, others.size)
        val (other, results) = others.single()
        assertEquals("$name: one count reaches the card's text", 1, results.size)
        val code = other.implementation!!.instructions.toList()
        val result = results.single()
        val formatter = (code[result - 1] as ReferenceInstruction).reference as MethodReference
        assertTrue("$name: the count comes from a static formatter", code[result - 1].opcode in setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE))
        assertEquals("$name: the formatter answers a String", "Ljava/lang/String;", formatter.returnType)
        val text = (code[result] as OneRegisterInstruction).registerA
        val landedOn = landings(code)

        with(context) { hideSearchCardCount(builders) }
        val after = matching(mutableClassDefBy(other.definingClass), other).implementation!!.instructions.toList()
        assertEquals("$name: instructions added", code.size + 2, after.size)
        assertEquals("$name: the hook, right after the count is formatted", SEARCH_REACTION_COUNT, called(after[result + 1]))
        assertEquals("$name: the hook reads the count", listOf(text), after[result + 1].namedRegisters())
        assertEquals("$name: its answer goes back", Opcode.MOVE_RESULT_OBJECT, after[result + 2].opcode)
        assertEquals("$name: into the same register", text, (after[result + 2] as OneRegisterInstruction).registerA)
        assertEquals("$name: one hook in the builder", 1, after.count { called(it) == SEARCH_REACTION_COUNT })
        val landings = after.filterIsInstance<BuilderOffsetInstruction>()
            .filter { it.opcode != Opcode.PACKED_SWITCH && it.opcode != Opcode.SPARSE_SWITCH }
            .map { it.target.location.index }
        assertEquals("$name: a branch that landed after the count lands on the hook",
            landedOn.count { it == result + 1 }, landings.count { it == result + 1 })
        assertEquals("$name: no branch skips the hook", 0, landings.count { it == result + 3 })
        for (builder in builders) {
            val post = matching(mutableClassDefBy(builder.definingClass), builder).implementation!!.instructions
            assertEquals("$name: the post builders are left to their own hook", 0, post.count { called(it) == SEARCH_REACTION_COUNT })
        }
    }

    /**
     * The video tiles in "You may also like" kept their thumbs-up count on the S22 (#778, the second
     * pass): a lambda holding the result builds each tile's overlay from the result's reaction count,
     * an int, so there's no text for the hooks above. The count is the int field the fixed-icon builder
     * boxes for its formatter; the overlay built from it goes to the extension right after it's built.
     */
    @Test
    fun `the overlay a video tile builds from a result's reaction count asks the extension, on each declared build`() = forEachDeclaredBundle { name, bundle ->
        val posts = searchPool(bundle)
        val builders = with(PatchContexts.of(posts.values)) { searchPostBuilders() }
        val card = builders.map { it.returnType }.distinct().single()
        val withCard = (posts.values + FixtureDex.classesNaming(bundle, card)).distinctBy { it.type }
        val slots = with(PatchContexts.of(withCard)) { searchSlotsOf(builders) }
        assertNotNull("$name: the post builders don't agree on their card's slots", slots)
        val postKeys = builders.map { it.toString() }.toSet()
        val counts = withCard.flatMap { classDef ->
            classDef.methods.filter { it.toString() !in postKeys }.mapNotNull { searchReactionField(it, slots!!) }
        }.distinctBy { "${it.definingClass}->${it.name}:${it.type}" }
        assertEquals("$name: one reaction count field ($counts)", 1, counts.size)
        val count = counts.single()
        assertEquals("$name: the count is an int", "I", count.type)

        val pool = (withCard + FixtureDex.classesNaming(bundle, count.definingClass)).distinctBy { it.type }.associateBy { it.type }
        val sites = pool.values.flatMap { owner ->
            owner.methods.mapNotNull { method -> searchTileOverlays(owner, method, count).takeIf { it.isNotEmpty() }?.let { method to it } }
        }
        assertEquals("$name: one method builds a tile overlay from the count (${sites.map { it.first }})", 1, sites.size)
        val (tile, overlays) = sites.single()
        assertEquals("$name: one overlay", 1, overlays.size)
        val (made, overlayType) = overlays.single()
        val overlayClass = FixtureDex.classes(bundle, setOf(overlayType))[overlayType]
        assertNotNull("$name: the overlay class is in the bundle", overlayClass)
        assertTrue("$name: the overlay holds an icon of the card's icon type", overlayClass!!.fields.any { it.type == slots!!.iconType })
        val code = tile.implementation!!.instructions.toList()
        assertEquals("$name: the overlay is built by its constructor", "<init>",
            ((code[made] as ReferenceInstruction).reference as MethodReference).name)
        val overlay = code[made].namedRegisters().first()
        val landedOn = landings(code)

        val context = PatchContexts.of(pool.values)
        with(context) { hideSearchTileCount(builders) }
        val after = matching(mutableClassDefBy(tile.definingClass), tile).implementation!!.instructions.toList()
        assertEquals("$name: instructions added", code.size + 3, after.size)
        assertEquals("$name: the hook, right after the overlay is built", SEARCH_TILE_COUNT, called(after[made + 1]))
        assertEquals("$name: the hook reads the overlay", listOf(overlay), after[made + 1].namedRegisters())
        assertEquals("$name: its answer goes back", Opcode.MOVE_RESULT_OBJECT, after[made + 2].opcode)
        assertEquals("$name: into the same register", overlay, (after[made + 2] as OneRegisterInstruction).registerA)
        assertEquals("$name: cast back", Opcode.CHECK_CAST, after[made + 3].opcode)
        assertEquals("$name: to the overlay", overlayType, ((after[made + 3] as ReferenceInstruction).reference as TypeReference).type)
        assertEquals("$name: in the same register", overlay, (after[made + 3] as OneRegisterInstruction).registerA)
        assertEquals("$name: one hook in the tile", 1, after.count { called(it) == SEARCH_TILE_COUNT })
        val landings = after.filterIsInstance<BuilderOffsetInstruction>()
            .filter { it.opcode != Opcode.PACKED_SWITCH && it.opcode != Opcode.SPARSE_SWITCH }
            .map { it.target.location.index }
        assertEquals("$name: a branch that landed after the overlay lands on the hook",
            landedOn.count { it == made + 1 }, landings.count { it == made + 1 })
        assertEquals("$name: no branch skips the hook", 0, landings.count { it == made + 4 })
    }
}
