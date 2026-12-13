/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.layout.theme.branchTargets
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #717: the Stories tray stayed a row of gray placeholder tiles after paging stopped. On every
 * declared build the tray controller's two tile list builders, the one setting the list and the one
 * adding a page at the end, add the three placeholders behind an if-eqz on the tray model's "has
 * next page" boolean. The patch hands that boolean to StoriesTrayPaging.placeholderTiles just before
 * each test and tests its answer, and changes nothing else in either builder.
 */
class TrayPlaceholdersFixtureTest {
    /**
     * The tray controller, its list and tail builders and the model's "has next page" field, from
     * dex dumps of these bundles (the Android 9 build wasn't dumped, so only its shape is checked).
     */
    private val dumped = mapOf(
        "589.0.0.103.55" to mapOf(
            "arm64-v8a" to listOf("LX/021o;", "A07", "A08", "LX/024q;->A0D"),
        ),
        "590.1.0.55.111" to mapOf(
            "arm64-v8a" to listOf("LX/029L;", "A08", "A09", "LX/02Dk;->A0D"),
            "armeabi-v7a" to listOf("LX/029L;", "A08", "A09", "LX/02Dk;->A0D"),
        ),
    )

    private fun body(method: Method): List<Instruction> = method.implementation!!.instructions.toList()

    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    private fun target(code: List<Instruction>, index: Int): Int {
        val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
        return addresses.indexOf(addresses[index] + (code[index] as OffsetInstruction).codeOffset)
    }

    @Test
    fun `the extension answers the placeholder test the patch calls`() {
        val tray = ExtensionDex.classDef(TRAY_PAGING)
        val name = PLACEHOLDER_TILES.substringAfter("->").substringBefore("(")
        val answer = tray.methods.single { it.name == name }
        assertEquals(listOf("I") to "Z", answer.parameterTypes.map { it.toString() } to answer.returnType)
        assertTrue("public static", AccessFlags.STATIC.isSet(answer.accessFlags) && AccessFlags.PUBLIC.isSet(answer.accessFlags))
    }

    @Test
    fun `each declared build's tile list builders ask the extension before adding the gray tiles`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(version, bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun check(version: String, bundle: File) {
        val name = bundle.name
        val controllers = FixtureDex.classesHolding(bundle, APPEND_TAIL_TILES)
        val context = PatchContexts.of(controllers + ExtensionDex.classDef(TRAY_PAGING))
        val gates = with(context) { placeholderGates() }
        assertEquals("$name: the list builder and the tail builder", 2, gates.size)
        val (list, tail) = gates
        assertEquals("$name: one controller", list.method.definingClass, tail.method.definingClass)
        assertEquals("$name: one flag", list.field, tail.field)
        assertEquals("$name: one placeholder tile", list.tile, tail.tile)
        dumped[version]?.get(name.substringAfter("-$version-").substringBefore(".apkm"))?.let { (controller, listName, tailName, field) ->
            assertEquals("$name: the controller", controller, list.method.definingClass)
            assertEquals("$name: the builders", listName to tailName, list.method.name to tail.method.name)
            assertEquals("$name: the has-next-page field", field, list.field)
        }
        if (version == "589.0.0.103.55" && name.contains("arm64")) {
            // 589's list builder skips the gray tiles by jumping back to its build (a real patch run
            // of 0.28.0's main warned "the gray tiles' test doesn't skip them" and left them in).
            assertEquals("$name: the list builder tests v21", 21, list.register)
            assertTrue("$name: and skips back", target(body(list.method), list.index) < list.index)
        }
        // The tail builder takes the placeholders off the end before it adds a page, which is how
        // the tile class is known to be the gray tile apart from the shape the patch reads.
        assertTrue("$name: the tail builder strips that tile class", body(tail.method).any { instruction ->
            instruction.opcode == Opcode.INSTANCE_OF && ((instruction as ReferenceInstruction).reference as TypeReference).type == list.tile
        })

        val stock = gates.associate { it.method.name to body(it.method) }
        with(context) { leaveOutStuckPlaceholders(gates) }
        val controller = with(context) { mutableClassDefBy(list.method.definingClass) }
        for (gate in gates) {
            val before = stock.getValue(gate.method.name)
            val hooked = body(controller.methods.single {
                it.name == gate.method.name && it.parameterTypes.map { p -> p.toString() } == gate.method.parameterTypes.map { p -> p.toString() }
            })
            val where = "$name: ${gate.method.name}"
            assertEquals("$where: two instructions more", before.size + 2, hooked.size)
            val asked = hooked[gate.index]
            assertEquals("$where: the call", Opcode.INVOKE_STATIC_RANGE, asked.opcode)
            val called = (asked as ReferenceInstruction).reference as MethodReference
            assertEquals(PLACEHOLDER_TILES, "${called.definingClass}->${called.name}(${called.parameterTypes.joinToString("")})${called.returnType}")
            assertEquals("$where: the tested register in", gate.register to 1, (asked as RegisterRangeInstruction).startRegister to asked.registerCount)
            val answer = hooked[gate.index + 1]
            assertEquals(Opcode.MOVE_RESULT, answer.opcode)
            assertEquals("$where: the answer back in it", gate.register, (answer as OneRegisterInstruction).registerA)
            val test = hooked[gate.index + 2]
            assertEquals("$where: Facebook's test follows", Opcode.IF_EQZ, test.opcode)
            assertEquals("$where: on the answer", gate.register, (test as OneRegisterInstruction).registerA)
            assertEquals("$where: Facebook's own code before", before.subList(0, gate.index).map { kind(it.opcode) },
                hooked.subList(0, gate.index).map { kind(it.opcode) })
            assertEquals("$where: Facebook's own code after", before.drop(gate.index).map { kind(it.opcode) },
                hooked.drop(gate.index + 2).map { kind(it.opcode) })
            // A forward skip lands two further on after the insert; 589's list builder skips back.
            val skip = target(before, gate.index)
            assertEquals("$where: the test still skips to the same instruction", if (skip > gate.index) skip + 2 else skip,
                target(hooked, gate.index + 2))
            val landings = branchTargets(hooked)
            assertFalse("$where: no branch skips the call", gate.index + 1 in landings || gate.index + 2 in landings)
            assertFalse("$where: no branch lands on the call either", gate.index in landings)
        }
    }
}
