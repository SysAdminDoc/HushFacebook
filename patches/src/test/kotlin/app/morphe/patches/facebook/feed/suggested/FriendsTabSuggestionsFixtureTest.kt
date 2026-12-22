/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.suggested

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Friends tab's People you may know hook (#600) on every Facebook build the bundle declares: the
 * section naming itself "FriendingJewelContentSection" reads its rows off a load result once, in the
 * method that sorts them by type and reads a header's section type by "type".hashCode(). Right after
 * that read the list goes through the extension and back through ImmutableList.copyOf into the same
 * register, and a null list skips both and lands on Facebook's next instruction. Reads the fixture
 * bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class FriendsTabSuggestionsFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

    private fun Instruction.call() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.let {
        "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}"
    }

    @Test
    fun `each declared build hands the Friends tab's rows to the extension`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val sections = FixtureDex.classesHolding(bundle, FRIENDS_TAB_SECTION)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                // The load results the section reads lists off, so the patch can see their Throwable.
                val owners = sections.flatMap { methodsHolding(it, FRIENDS_TAB_HEADER) }
                    .flatMap { it.code() }
                    .filter { it.opcode == Opcode.IGET_OBJECT }
                    .mapNotNull { ((it as ReferenceInstruction).reference as FieldReference).takeIf { field ->
                        field.type == "Lcom/google/common/collect/ImmutableList;" }?.definingClass }
                    .toSet()
                val context = PatchContexts.of(sections + FixtureDex.classes(bundle, owners).values
                    .filter { owner -> sections.none { it.type == owner.type } })
                val reads = friendsTabRowsReads()
                assertEquals("$name: reads of the tab's rows", 1, reads.size)
                val read = reads.single()
                val code = read.method.code()
                // Positive control: the method sorts the rows by type and reads a header's section type
                // with the key the extension uses.
                assertTrue("$name: ${read.method.name} doesn't know the suggestions' rows",
                    code.any { it.string() == "PeopleYouMayKnowFriendingTabRow" })
                val typeAt = code.indexOfFirst { it.string() == "GraphQLFriendingTabSectionType" }
                assertTrue("$name: no section type read", typeAt > 0)
                assertTrue("$name: the section type isn't read by \"type\".hashCode()",
                    code.subList(0, typeAt).any { (it as? NarrowLiteralInstruction)?.narrowLiteral == "type".hashCode() })
                val register = (code[read.index] as TwoRegisterInstruction).registerA
                assertEquals("$name: the read's register", register, read.register)

                hookFriendsTabSuggestions()
                val method = context.mutableClassDefBy(read.method.definingClass).methods.single { patched ->
                    patched.name == read.method.name &&
                        patched.parameterTypes.map(CharSequence::toString) == read.method.parameterTypes.map(CharSequence::toString)
                }
                val patched = method.code()
                val at = read.index
                assertEquals("$name: five instructions added", code.size + 5, patched.size)
                assertEquals("$name: Facebook's read stays first", Opcode.IGET_OBJECT, patched[at].opcode)
                val skip = patched[at + 1]
                assertEquals("$name: a null list skips the hook", listOf(Opcode.IF_EQZ, register),
                    listOf(skip.opcode, (skip as OneRegisterInstruction).registerA))
                assertEquals("$name: and lands on Facebook's next instruction", at + 6,
                    (skip as BuilderOffsetInstruction).target.location.index)
                for ((offset, hook) in listOf(2 to FRIENDS_TAB_ROWS,
                    4 to "Lcom/google/common/collect/ImmutableList;->copyOf(Ljava/util/Collection;)Lcom/google/common/collect/ImmutableList;")) {
                    val call = patched[at + offset]
                    assertEquals("$name: calls $hook", hook, call.call())
                    assertEquals("$name: with the rows", listOf(Opcode.INVOKE_STATIC_RANGE, register, 1),
                        listOf(call.opcode, (call as RegisterRangeInstruction).startRegister, call.registerCount))
                    val answer = patched[at + offset + 1]
                    assertEquals("$name: its answer back in the rows' register", listOf(Opcode.MOVE_RESULT_OBJECT, register),
                        listOf(answer.opcode, (answer as OneRegisterInstruction).registerA))
                }
                val jumps = method.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                assertTrue("$name: nothing jumps into the hook",
                    jumps.none { it.target.location.index in at + 1..at + 5 })
                assertEquals("$name: the rest is Facebook's", code.map { it.opcode },
                    patched.filterIndexed { index, _ -> index !in at + 1..at + 5 }.map { it.opcode })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /**
     * The tab's paginated list goes through the extension right after the section gets it from the
     * cache and before it's stored in Facebook's paging section, and the section's "has rows" answer to
     * the tab's screen goes through it right before the callback (#600). Both hooks go in after the rows
     * hook, as the patch puts them, and the paging hook shares the rows hook's method on 588.
     */
    @Test
    fun `each declared build stops the Friends tab's paging and answers whether it has rows`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val sections = FixtureDex.classesHolding(bundle, FRIENDS_TAB_SECTION)
                    .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
                // Every class the section reads a list off or stores something in: the load results and
                // Facebook's paging section among them.
                val owners = sections.flatMap { it.methods }.flatMap { it.implementation?.instructions?.toList() ?: emptyList() }
                    .filter { it.opcode == Opcode.IGET_OBJECT || it.opcode == Opcode.IPUT_OBJECT }
                    .map { ((it as ReferenceInstruction).reference as FieldReference).definingClass }
                    .filter { owner -> sections.none { it.type == owner } }
                    .toSet()
                // The paging section says its name itself, or (591) asks a string table for it.
                val tables = FixtureDex.classesHolding(bundle, FRIENDS_TAB_PAGING_SECTION)
                    .filter { owner -> owner.type !in owners && owner.methods.any(::isStringTable) }
                val context = PatchContexts.of(sections + FixtureDex.classes(bundle, owners).values + tables)
                val rowsRead = friendsTabRowsReads().single()
                val sites = friendsTabPagingSites()
                assertEquals("$name: lists handed to the paging section", 1, sites.size)
                val site = sites.single()
                val code = site.method.code()
                // Positive control: the list is the cache's, asked for by the tab's own key just before.
                val ask = code[site.index - 1]
                assertEquals("$name: the list comes from the cache", "getCachedPaginableTreeList",
                    ((ask as ReferenceInstruction).reference as MethodReference).name)
                assertTrue("$name: by the tab's key",
                    code.subList(maxOf(0, site.index - 4), site.index).any { it.string() == FRIENDS_TAB_LIST })
                val answers = friendsTabRowsAnswers()
                assertEquals("$name: calls telling the tab's screen whether it has rows", 1, answers.size)
                val answer = answers.single()
                val answerCode = answer.method.code()
                val shared = site.method.sameAs(rowsRead.method)

                hookFriendsTabSuggestions()
                hookFriendsTabPaging()
                hookFriendsTabRowsAnswer()

                val paged = context.mutableClassDefBy(site.method.definingClass).methods.single { it.sameAs(site.method) }
                val pagedCode = paged.code()
                assertEquals("$name: three instructions added to the paging site's method",
                    code.size + 3 + (if (shared) 5 else 0), pagedCode.size)
                val hookAt = pagedCode.indexOfFirst { it.call() == FRIENDS_TAB_PAGING }
                assertTrue("$name: the paging hook is in", hookAt > 1)
                assertEquals("$name: right after the list is kept", Opcode.MOVE_RESULT_OBJECT, pagedCode[hookAt - 1].opcode)
                assertEquals("$name: into the list's register", site.register,
                    (pagedCode[hookAt - 1] as OneRegisterInstruction).registerA)
                assertEquals("$name: the cache's call before it", "getCachedPaginableTreeList",
                    ((pagedCode[hookAt - 2] as ReferenceInstruction).reference as MethodReference).name)
                val hook = pagedCode[hookAt]
                assertEquals("$name: the paging hook takes the list", listOf(Opcode.INVOKE_STATIC_RANGE, site.register, 1),
                    listOf(hook.opcode, (hook as RegisterRangeInstruction).startRegister, hook.registerCount))
                assertEquals("$name: and its answer is the list", listOf(Opcode.MOVE_RESULT_OBJECT, site.register),
                    listOf(pagedCode[hookAt + 1].opcode, (pagedCode[hookAt + 1] as OneRegisterInstruction).registerA))
                val cast = pagedCode[hookAt + 2]
                assertEquals("$name: cast back to the list's type",
                    listOf(Opcode.CHECK_CAST, site.register, "Lcom/facebook/graphservice/interfaces/PaginableList;"),
                    listOf(cast.opcode, (cast as OneRegisterInstruction).registerA,
                        ((cast as ReferenceInstruction).reference as TypeReference).type))
                assertEquals("$name: Facebook's next instruction follows", code[site.index + 1].opcode, pagedCode[hookAt + 3].opcode)
                assertTrue("$name: nothing jumps into the paging hook",
                    paged.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                        .none { it.target.location.index in hookAt + 1..hookAt + 2 })

                val answered = context.mutableClassDefBy(answer.method.definingClass).methods.single { it.sameAs(answer.method) }
                val answeredCode = answered.code()
                val sharedAnswer = answer.method.sameAs(rowsRead.method) || answer.method.sameAs(site.method)
                if (!sharedAnswer) assertEquals("$name: two instructions added before the callback", answerCode.size + 2, answeredCode.size)
                val callAt = answeredCode.indexOfFirst { it.call()?.endsWith("(Ljava/lang/String;Ljava/lang/String;IIZZZZ)V") == true }
                val call = answeredCode[callAt]
                val slot = (call as RegisterRangeInstruction).startRegister + 5
                assertEquals("$name: the hooked register is the callback's has rows boolean", answer.register, slot)
                val asked = answeredCode[callAt - 2]
                assertEquals("$name: calls the has rows hook", FRIENDS_TAB_HAS_ROWS, asked.call())
                assertEquals("$name: with the answer", listOf(Opcode.INVOKE_STATIC_RANGE, slot, 1),
                    listOf(asked.opcode, (asked as RegisterRangeInstruction).startRegister, asked.registerCount))
                assertEquals("$name: and keeps its answer", listOf(Opcode.MOVE_RESULT, slot),
                    listOf(answeredCode[callAt - 1].opcode, (answeredCode[callAt - 1] as OneRegisterInstruction).registerA))
                assertTrue("$name: nothing jumps past the has rows hook",
                    answered.implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>()
                        .none { it.target.location.index in callAt - 1..callAt })
                // Positive control: the answer is the state flag the rows method sets.
                val setByRows = rowsRead.method.code().filter { it.opcode == Opcode.IPUT_BOOLEAN }
                    .map { ((it as ReferenceInstruction).reference as FieldReference).let { field -> "${field.definingClass}->${field.name}" } }
                    .toSet()
                val flag = answeredCode.subList(0, callAt - 2).lastOrNull { read ->
                    read.opcode == Opcode.IGET_BOOLEAN &&
                        ((read as ReferenceInstruction).reference as FieldReference).let { "${it.definingClass}->${it.name}" } in setByRows
                }
                assertNotNull("$name: the has rows flag the rows method sets is read before the callback", flag)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun Method.sameAs(other: Method) = name == other.name && definingClass == other.definingClass &&
        parameterTypes.map(CharSequence::toString) == other.parameterTypes.map(CharSequence::toString)

    @Test
    fun `the extension has the hook`() {
        val type = FRIENDS_TAB_ROWS.substringBefore("->")
        for (shape in listOf(FRIENDS_TAB_ROWS, FRIENDS_TAB_PAGING, FRIENDS_TAB_HAS_ROWS)) {
            val wanted = shape.substringAfter("->").substringBefore("(")
            val hook = ExtensionDex.classDef(type).methods.singleOrNull { it.name == wanted }
            assertNotNull("the extension has no FriendsTabSuggestions.$wanted", hook)
            assertEquals("$wanted's shape", shape,
                "${hook!!.definingClass}->${hook.name}(${hook.parameterTypes.joinToString("")})${hook.returnType}")
            assertTrue("$wanted isn't static", AccessFlags.STATIC.isSet(hook.accessFlags))
        }
    }
}
