/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.watchhistory

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #722 on every Facebook build the bundle declares: one poll publishes the viewer count, one add puts
 * a player's unit in it, the hook leaves a live out by jumping past that add alone, and a message
 * with no units is one Facebook doesn't send. Reads the fixture bundles from
 * HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class LiveViewerUnitsFixtureTest {
    private val Instruction.call: MethodReference?
        get() = (this as? ReferenceInstruction)?.reference as? MethodReference

    /** An instruction as text, without branch offsets: its opcode, registers, reference and any literal. */
    private fun render(instruction: Instruction): String = buildString {
        append(instruction.opcode).append(' ').append(instruction.namedRegisters())
        (instruction as? ReferenceInstruction)?.let { append(' ').append(it.reference) }
        (instruction as? NarrowLiteralInstruction)?.let { append(" #").append(it.narrowLiteral) }
    }

    /** The index the branch at [index] jumps to. */
    private fun target(code: List<Instruction>, index: Int): Int {
        var address = 0
        val addresses = code.map { instruction -> address.also { address += instruction.codeUnits } }
        return addresses.indexOf(addresses[index] + (code[index] as OffsetInstruction).codeOffset)
    }

    private fun polls(bundle: File): List<Method> =
        FixtureDex.classesHolding(bundle, VIEWER_COUNT_MESSAGE).flatMap { it.methods }.filter(::sendsViewerCount)

    private fun Method.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun eachBuild(check: (name: String, bundle: File, poll: Method) -> Unit) {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val found = polls(bundle)
                assertEquals("${bundle.name}: polls publishing \"$VIEWER_COUNT_MESSAGE\"", 1, found.size)
                check(bundle.name, bundle, found.single())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `each declared build adds a live's unit in one place, and the hook jumps past that add alone`() = eachBuild { name, bundle, poll ->
        val built = poll.code().filter { it.opcode == Opcode.NEW_INSTANCE }
            .mapTo(HashSet()) { ((it as ReferenceInstruction).reference as TypeReference).type }
        val classes = FixtureDex.classes(bundle, built)
        val add = liveUnitAdd(poll) { classes[it] }
        assertTrue("$name: no unit's add", add != null)
        val site = add!!

        // The flag is the unit's one boolean, so it can't be taken for another.
        val unit = FixtureDex.classes(bundle, setOf(site.live.definingClass)).getValue(site.live.definingClass)
        assertEquals("$name: the unit's booleans", listOf(site.live.name), unit.fields.filter { it.type == "Z" }.map { it.name })

        // After the add the runnable answers true, which keeps the player subscribed. A unit left out
        // goes on from there, so the poll doesn't drop its player.
        val code = site.run.code()
        assertEquals("$name: the answer after the add", 1, (code[site.at + 1] as NarrowLiteralInstruction).narrowLiteral)

        val patched = MutableMethod(site.run)
        patched.holdLiveUnitAt(site.at, site.live)
        val after = patched.code()
        assertEquals("$name: instructions added", code.size + 4, after.size)
        assertEquals("$name: the flag read", Opcode.IGET_BOOLEAN, after[site.at].opcode)
        assertEquals("$name: the flag", site.live.toString(), (after[site.at] as ReferenceInstruction).reference.toString())
        assertEquals("$name: the flag's unit", code[site.at].callRegisters()[1], after[site.at].namedRegisters()[1])
        assertEquals("$name: the question", HOLD_LIVE_UNIT, (after[site.at + 1] as ReferenceInstruction).reference.toString())
        assertEquals("$name: the answer", Opcode.MOVE_RESULT, after[site.at + 2].opcode)
        assertEquals("$name: the branch", Opcode.IF_NEZ, after[site.at + 3].opcode)
        assertEquals("$name: where a yes lands", site.at + 5, target(after, site.at + 3))
        for (index in code.indices) {
            val moved = if (index < site.at) index else index + 4
            assertEquals("$name: instruction $index changed", render(code[index]), render(after[moved]))
        }
        // Branches to the code around the add still land where they did.
        for (index in code.indices) {
            if (code[index] !is OffsetInstruction) continue
            val moved = if (index < site.at) index else index + 4
            val to = target(code, index)
            assertEquals("$name: the branch at $index", if (to <= site.at) to else to + 4, target(after, moved))
        }
    }

    /** With no units the poll jumps over the publish to the check that sets its next turn. */
    @Test
    fun `each declared build sends nothing for an empty message and keeps polling`() = eachBuild { name, _, poll ->
        val code = poll.code()
        val empties = code.indices.filter { code[it].call?.let { c -> c.definingClass == "Ljava/util/List;" && c.name == "isEmpty" } == true }
        assertEquals("$name: empty checks", 2, empties.size)
        val published = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIEWER_COUNT_MESSAGE }
        assertTrue("$name: the message isn't published between the two checks", published in empties[0]..empties[1])
        val skip = (empties[0] until published).first { code[it].opcode == Opcode.IF_EQZ || code[it].opcode == Opcode.IF_NEZ }
        assertEquals("$name: where an empty message goes", empties[1], target(code, skip))
    }
}
