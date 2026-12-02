/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Hide the Marketplace feed's hold on a home answer fetched ahead of time (#643), on every Facebook
 * build the bundle declares: React Native's RelayPrefetcher module has its three ways in, each
 * answering "nothing fetched under this key" the way the hook answers for a held one, and the patch
 * asks the extension about the key first thing in the two that hand an answer over, and right
 * before a key goes in the list in the third, leaving the rest of each method as it was. Reads the
 * fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and skips without it.
 */
class MarketplacePrefetchFixtureTest {
    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    private fun Method.parameters() = parameterTypes.map { it.toString() }

    /** GOTO_16 and GOTO_32 read as GOTO: an insert can push a branch past a plain goto's reach. */
    private fun kind(instruction: Instruction): Opcode = when (instruction.opcode) {
        Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
        else -> instruction.opcode
    }

    private fun calls(instruction: Instruction, reference: String) =
        (instruction as? ReferenceInstruction)?.reference?.toString() == reference

    @Test
    fun `each declared build hands Relay what it fetched ahead the way the patch reads it, and the patch asks about each key`() {
        val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val module = FixtureDex.classes(bundle, setOf(RELAY_PREFETCHER))[RELAY_PREFETCHER]
                assertNotNull("$name: no $RELAY_PREFETCHER", module)
                module!!
                val ways = PrefetchWay.entries.associateWith { way -> prefetchWay(module.methods, way) }
                for ((way, method) in ways) {
                    assertNotNull("$name: no one $way method", method)
                    assertNull("$name: $way", prefetchRefusal(method!!, way))
                }

                val context = PatchContexts.of(listOf(module))
                assertEquals("$name: what couldn't be hooked", emptyList<String>(), context.holdBackPrefetchedHomes())
                val patched = context.mutableClassDefBy(RELAY_PREFETCHER)
                for ((way, original) in ways) {
                    original!!
                    val stock = original.body()
                    val after = patched.methods.single { it.name == original.name && it.parameters() == original.parameters() }.body()
                    assertEquals("$name $way: calls to the extension", 1, after.count { calls(it, way.hook) })
                    when (way) {
                        PrefetchWay.SYNC, PrefetchWay.ASYNC -> {
                            val added = if (way == PrefetchWay.SYNC) 6 else 7
                            assertTrue("$name $way: asks first thing", calls(after[0], HOLDS_PREFETCH))
                            assertEquals("$name $way: about the key", listOf(original.parameterRegisterNumber(0)), after[0].namedRegisters())
                            val answer = (after[1] as OneRegisterInstruction).registerA
                            assertEquals("$name $way: reads the answer", Opcode.MOVE_RESULT, after[1].opcode)
                            assertEquals("$name $way: a no goes on", listOf(Opcode.IF_EQZ, answer),
                                listOf(after[2].opcode, (after[2] as OneRegisterInstruction).registerA))
                            assertSame("$name $way: to the method's own start", after[added],
                                (after[2] as BuilderOffsetInstruction).target.location.instruction)
                            if (way == PrefetchWay.SYNC) {
                                assertTrue("$name $way: an empty map", calls(after[3], WRITABLE_NATIVE_MAP))
                                assertEquals(Opcode.RETURN_OBJECT, after[5].opcode)
                            } else {
                                assertTrue("$name $way: rejects", calls(after[5], REJECT))
                                assertEquals("$name $way: the promise", original.parameterRegisterNumber(1),
                                    after[5].namedRegisters().first())
                                assertEquals(Opcode.RETURN_VOID, after[6].opcode)
                            }
                            assertEquals("$name $way: the rest of it", stock.map(::kind), after.drop(added).map(::kind))
                        }
                        PrefetchWay.IDS -> {
                            val push = pushOf(original)!!
                            val key = (stock[push] as FiveRegisterInstruction).registerD
                            assertTrue("$name $way: asks right before the key goes in", calls(after[push], PREFETCHED_ID))
                            assertEquals("$name $way: about the key", listOf(key), after[push].namedRegisters())
                            assertEquals("$name $way: the answer takes its place", listOf(Opcode.MOVE_RESULT_OBJECT, key),
                                listOf(after[push + 1].opcode, (after[push + 1] as OneRegisterInstruction).registerA))
                            assertEquals("$name $way: the rest of it", stock.map(::kind),
                                after.filterIndexed { index, _ -> index != push && index != push + 1 }.map(::kind))
                        }
                    }
                }
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
