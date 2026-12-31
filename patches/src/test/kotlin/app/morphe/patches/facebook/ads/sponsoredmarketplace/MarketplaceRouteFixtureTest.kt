/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredmarketplace

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The debug line on how a Marketplace search opens (#805), on every Facebook build the bundle
 * declares: React Native's navigation module is handed an address by openURL and reads one from
 * navigate's map for each kind that opens one, and the patch hands each to the extension, leaving
 * the rest of both methods as it was. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class MarketplaceRouteFixtureTest {
    private fun Method.body(): List<Instruction> = implementation!!.instructions.toList()

    /** GOTO_16 and GOTO_32 read as GOTO, and alignment NOPs drop out: an insert can move either. */
    private fun shape(body: List<Instruction>): List<Opcode> = body.map {
        when (it.opcode) {
            Opcode.GOTO_16, Opcode.GOTO_32 -> Opcode.GOTO
            else -> it.opcode
        }
    }.filter { it != Opcode.NOP }

    private fun tells(instruction: Instruction) =
        (instruction as? ReferenceInstruction)?.reference?.toString() == ROUTE_OPENED

    @Test
    fun `each declared build opens an address through openURL and navigate, and the patch tells the extension each one`() {
        val versions = AppCompatibilities.facebook().single().targets.mapNotNull { it.version }.toSet()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val module = FixtureDex.classes(bundle, setOf(REACT_NAVIGATION))[REACT_NAVIGATION]
                assertNotNull("$name: no $REACT_NAVIGATION", module)
                val opens = openUrl(module!!.methods)
                assertNotNull("$name: no one $OPEN_URL", opens)
                val navigates = navigate(module.methods)
                assertNotNull("$name: no one $NAVIGATE", navigates)
                val stock = navigates!!.body()
                val reads = addressReads(navigates)
                assertEquals("$name: the kinds that open an address, SearchURL and URL", 2, reads.size)

                val context = PatchContexts.of(listOf(module))
                assertEquals("$name: what couldn't be hooked", emptyList<String>(), watchSearchRoutes())
                val patched = context.mutableClassDefBy(REACT_NAVIGATION)

                val opened = openUrl(patched.methods)!!.body()
                assertTrue("$name: openURL tells first thing", tells(opened.first()))
                assertEquals("$name: about its address", listOf(opens!!.parameterRegisterNumber(1)), opened.first().namedRegisters())
                assertEquals("$name: the rest of openURL stays", shape(opens.body()), shape(opened.drop(1)))

                val after = navigate(patched.methods)!!.body()
                val told = after.indices.filter { tells(after[it]) }
                assertEquals("$name: each read is told", reads.size, told.size)
                for ((read, at) in reads.zip(told)) {
                    assertEquals("$name: right after the read", Opcode.MOVE_RESULT_OBJECT, after[at - 1].opcode)
                    val address = (stock[read] as OneRegisterInstruction).registerA
                    assertEquals("$name: the address", address, (after[at - 1] as OneRegisterInstruction).registerA)
                    assertEquals("$name: about the address", listOf(address), after[at].namedRegisters())
                }
                assertEquals("$name: the rest of navigate stays", shape(stock), shape(after.filterNot(::tells)))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `the extension has the hook`() {
        val type = ROUTE_OPENED.substringBefore("->")
        val method = ExtensionDex.classDef(type).methods.singleOrNull { it.name == ROUTE_OPENED.substringAfter("->").substringBefore("(") }
        assertNotNull("the extension has no $ROUTE_OPENED", method)
        assertEquals(ROUTE_OPENED, "${method!!.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}")
    }
}
