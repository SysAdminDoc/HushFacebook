/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.downloads.story.STORY_VIEWER_MORE_MENU
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_COPY
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_LIST
import app.morphe.patches.facebook.misc.upsells.isEnumNaming
import app.morphe.util.readsAfter
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A story's 3-dot menu under Post menu items (#475) on every Facebook build the bundle declares:
 * the menu's builder has one place where every path meets with its item list, every write that
 * reaches it keeps a call's ImmutableList, the items are one class with one icon enum and one int
 * as the extension reads them, and the patch puts the extension and Guava's copy at that place so
 * every branch onto it runs them and the stock code is kept. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class StoryMenuFixtureTest {
    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called() = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    private fun ClassDef.method(like: Method): Method = methods.single {
        it.name == like.name && it.returnType == like.returnType &&
            it.parameterTypes.map(CharSequence::toString) == like.parameterTypes.map(CharSequence::toString)
    }

    /** dexlib2 widens a goto an insert pushes out of reach, so the three gotos read as one. */
    private fun Opcode.kind() = if (this == Opcode.GOTO_16 || this == Opcode.GOTO_32) Opcode.GOTO else this

    /**
     * Each branch's index and the index it lands on, a switch's cases from the switch. A switch's and
     * fill-array-data's own offset name their tables, which an insert moves, so they're left out.
     */
    private fun landings(code: List<Instruction>): List<Pair<Int, Int>> {
        val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
        val indexAt = addresses.withIndex().associate { (index, address) -> address to index }
        val found = mutableListOf<Pair<Int, Int>>()
        code.forEachIndexed { index, instruction ->
            if (instruction !is OffsetInstruction || instruction.opcode == Opcode.FILL_ARRAY_DATA) return@forEachIndexed
            val target = addresses[index] + instruction.codeOffset
            if (instruction.opcode == Opcode.PACKED_SWITCH || instruction.opcode == Opcode.SPARSE_SWITCH) {
                (code[indexAt.getValue(target)] as SwitchPayload).switchElements.forEach {
                    found += index to indexAt.getValue(addresses[index] + it.offset)
                }
            } else {
                found += index to indexAt.getValue(target)
            }
        }
        return found.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun `each declared build's story menu hands its items to the extension where every path meets`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val found = FixtureDex.classes(bundle, setOf(STORY_VIEWER_MORE_MENU, IMMUTABLE_LIST))
                assertEquals("$name: the story menu's and Guava's classes", 2, found.size)
                val menuClass = found.getValue(STORY_VIEWER_MORE_MENU)
                val builders = methodsHolding(menuClass, "more_button_clicked")
                assertEquals("$name: story menu builders", 1, builders.size)
                val builder = builders.single()
                val original = builder.code()

                val meets = storyMenuMeets(builder)
                assertEquals("$name: places where every path meets: $meets", 1, meets.size)
                val (meet, list) = meets.single()
                // Read from the stock code, never pinned: the ABIs' builds differ.
                assertEquals("$name: the list kept just before the meet", listOf(Opcode.MOVE_RESULT_OBJECT, list),
                    listOf(original[meet - 1].opcode, (original[meet - 1] as OneRegisterInstruction).registerA))
                val writers = builder.writersReaching(meet, list)
                assertTrue("$name: only ${writers.size} ways into the meet", writers.size >= 3)
                for (writer in writers) {
                    assertEquals("$name: v$list written at $writer", Opcode.MOVE_RESULT_OBJECT, original[writer].opcode)
                    assertEquals("$name: the call before $writer answers a list", IMMUTABLE_LIST,
                        ((original[writer - 1] as ReferenceInstruction).reference as MethodReference).returnType)
                }
                assertTrue("$name: nothing reads the list after the meet", builder.readsAfter(meet, list).isNotEmpty())

                // The items: one class the builder makes over and over, with one icon enum and one int.
                val created = original.filter { it.opcode == Opcode.NEW_INSTANCE }
                    .map { ((it as ReferenceInstruction).reference as TypeReference).type }
                val createdClasses = FixtureDex.classes(bundle, created.toSet())
                val fieldTypes = createdClasses.values.flatMap { classDef -> classDef.fields.map { it.type } }
                    .filter { it.startsWith("L") }.toSet()
                val enums = FixtureDex.classes(bundle, fieldTypes).values
                    .filter { AccessFlags.ENUM.isSet(it.accessFlags) }.map { it.type }.toSet()
                val items = createdClasses.values.filter { classDef ->
                    val own = classDef.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) }
                    own.count { it.type == "I" } == 1 && own.count { it.type in enums } == 1
                }
                assertEquals("$name: story menu item classes", 1, items.size)
                assertTrue("$name: the builder makes too few items", created.count { it == items.single().type } >= 5)

                val kind = FixtureDex.classesHolding(bundle, SEE_MORE).single { isEnumNaming(it, POST_MENU_KINDS) }
                val sorter = FixtureDex.methodsWhere(bundle, { dex -> dex.typeSection.any { it.toString() == kind.type } }) {
                    isPostMenuSorter(it, kind.type)
                }.single()
                val pool = (listOf(kind, menuClass, found.getValue(IMMUTABLE_LIST), ExtensionDex.classDef(SETTINGS_STATUS)) +
                    FixtureDex.classes(bundle, setOf(sorter.definingClass, sorter.returnType)).values).associateBy { it.type }.values
                val context = PatchContexts.of(pool)
                // execute() runs only the patch it's called on, so the shared hook goes first.
                postMenuSheetHookPatch.execute(context)
                postMenuItemsPatch.execute(context)

                val patched = context.mutableClassDefBy(STORY_VIEWER_MORE_MENU).method(builder).code()
                assertEquals("$name: four instructions at the meet", original.size + 4, patched.size)
                listOf(POST_MENU_STORY_ROWS, IMMUTABLE_COPY).forEachIndexed { step, hook ->
                    val call = patched[meet + 2 * step]
                    assertEquals("$name: $hook at the meet", hook, call.called())
                    assertEquals("$name: $hook handed v$list", listOf(list, 1),
                        listOf((call as RegisterRangeInstruction).startRegister, call.registerCount))
                    val result = patched[meet + 1 + 2 * step]
                    assertEquals("$name: $hook's answer in v$list", listOf(Opcode.MOVE_RESULT_OBJECT, list),
                        listOf(result.opcode, (result as OneRegisterInstruction).registerA))
                }
                assertEquals("$name: the meet's own instruction follows the hook",
                    original[meet].opcode.kind(), patched[meet + 4].opcode.kind())

                // Every branch onto the meet now lands on the hook's first instruction, none inside it.
                fun from(index: Int) = if (index < meet) index else index + 4
                fun onto(index: Int) = if (index <= meet) index else index + 4
                val stockLandings = landings(original)
                assertTrue("$name: no branch lands on the meet", stockLandings.any { it.second == meet })
                val patchedLandings = landings(patched)
                assertEquals("$name: where the branches land",
                    stockLandings.map { (source, target) -> from(source) to onto(target) }, patchedLandings)
                assertTrue("$name: a branch lands inside the hook", patchedLandings.none { it.second in meet + 1..meet + 3 })

                val kept = patched.filterIndexed { index, _ -> index !in meet until meet + 4 }
                    .filter { it.opcode != Opcode.NOP }.map { it.opcode.kind() }
                assertEquals("$name: the stock code is kept", original.filter { it.opcode != Opcode.NOP }.map { it.opcode.kind() }, kept)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the story menu's hook`() {
        val hook = ExtensionDex.classDef(POST_MENU_ITEMS).methods.singleOrNull { it.name == "storyRows" }
        assertTrue("the extension has no PostMenuItems.storyRows", hook != null)
        assertEquals("storyRows' shape", POST_MENU_STORY_ROWS, hook!!.descriptor())
    }
}
