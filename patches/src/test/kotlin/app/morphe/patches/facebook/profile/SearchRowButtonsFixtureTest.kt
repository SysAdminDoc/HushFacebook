/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Add friend and Follow on people in search results (#778), on every declared Facebook build. Where
 * search draws a person with its native row (591), the Add friend button and both follow buttons
 * pass through the extension right after they're built, cast back to the row's button type, and
 * the kinds that jump to the merge after Add friend still land on Facebook's own instruction. A
 * build with no such row (589 lists people as native templates) names none of the follow tags.
 */
class SearchRowButtonsFixtureTest {
    private fun called(instruction: Instruction): String? {
        if (instruction.opcode != Opcode.INVOKE_STATIC_RANGE && instruction.opcode != Opcode.INVOKE_STATIC) return null
        val call = (instruction as ReferenceInstruction).reference as MethodReference
        return "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}"
    }

    @Test
    fun `search People rows ask before drawing Add friend and Follow, on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        val withRow = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val owners = FixtureDex.classesHolding(bundle, SEARCH_CAN_FOLLOW_TAG)
                val rows = owners.flatMap { it.methods }.filter { holdsString(it, SEARCH_CAN_FOLLOW_TAG) }
                if (rows.isEmpty()) {
                    assertTrue("$name: \"$SEARCH_IS_FOLLOWING_TAG\" without a row naming \"$SEARCH_CAN_FOLLOW_TAG\"",
                        FixtureDex.classesHolding(bundle, SEARCH_IS_FOLLOWING_TAG).isEmpty())
                    checked += version
                    continue
                }
                assertEquals("$name: methods naming \"$SEARCH_CAN_FOLLOW_TAG\"", 1, rows.size)
                val row = rows.single()
                val button = searchRowButtonType(row)
                assertNotNull("$name: the row builds no Follow button with a static call handed the tag", button)
                val built = SEARCH_ROW_HOOKS.map { (tag, hook) ->
                    val found = buttonBuiltAfter(row, tag, button!!)
                    assertNotNull("$name: no $button built right after \"$tag\"", found)
                    found!! to hook
                }
                assertEquals("$name: three buttons in three places", 3, built.map { it.first.at }.toSet().size)
                val before = row.implementation!!.instructions.toList()

                val context = PatchContexts.of(owners)
                with(context) { hideSearchRowButtons() }
                val patched = mutableClassDefBy(row.definingClass).methods.single {
                    it.name == row.name && it.returnType == row.returnType &&
                        it.parameterTypes.map(CharSequence::toString) == row.parameterTypes.map(CharSequence::toString)
                }
                val after = patched.implementation!!.instructions.toList()
                assertEquals("$name: instructions added", before.size + 3 * built.size, after.size)
                // Each hook moves the ones after it on by three, the patch working from the last up.
                val ordered = built.sortedBy { it.first.at }
                val hookAt = ordered.mapIndexed { shift, (place, _) -> place.at + 3 * shift }
                for ((pair, at) in ordered.zip(hookAt)) {
                    val (place, hook) = pair
                    assertEquals("$name: the hook after the button", hook, called(after[at]))
                    assertEquals("$name: the hook reads the button", listOf(place.register), after[at].namedRegisters())
                    assertEquals("$name: its answer goes back", Opcode.MOVE_RESULT_OBJECT, after[at + 1].opcode)
                    assertEquals("$name: into the same register", place.register, (after[at + 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: cast back", Opcode.CHECK_CAST, after[at + 2].opcode)
                    assertEquals("$name: to the row's button", button,
                        ((after[at + 2] as ReferenceInstruction).reference as TypeReference).type)
                    assertEquals("$name: the button's own register", place.register, (after[at + 2] as OneRegisterInstruction).registerA)
                    assertEquals("$name: Facebook's instruction follows", before[place.at].opcode, after[at + 3].opcode)
                }
                assertEquals("$name: one Add friend hook", 1, after.count { called(it) == SEARCH_ADD_FRIEND })
                assertEquals("$name: two follow hooks", 2, after.count { called(it) == SEARCH_FOLLOW })
                // A jump into a merge point lands on Facebook's instruction, never on a hook.
                val targets = after.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }.toSet()
                assertTrue("$name: a jump lands on a hook", hookAt.flatMap { listOf(it, it + 1, it + 2) }.none { it in targets })
                checked += version
                withRow += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
        assertTrue("no declared build draws a person with its own row", withRow.isNotEmpty())
    }
}
