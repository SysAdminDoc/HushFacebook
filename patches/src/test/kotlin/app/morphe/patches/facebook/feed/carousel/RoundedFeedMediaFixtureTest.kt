/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.carousel

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.layout.theme.COMPONENT_HOST
import app.morphe.patches.facebook.layout.theme.isHostDraw
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rounded feed photos and videos (#690) on every Facebook build the bundle declares (arm64 and
 * armv7): Litho's ComponentHost declares one dispatchDraw(Canvas), and the patch hands the host to
 * RoundedFeedMedia.frame first thing in it, with p0, so every host asks before it draws and the
 * rest of the method stays Facebook's. Reads the fixture bundles from HUSHFACEBOOK_FIXTURE_DIR and
 * skips without it.
 */
class RoundedFeedMediaFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

    private fun Instruction.calls(): String? = ((this as? ReferenceInstruction)?.reference as? MethodReference)?.toString()

    /** The code-unit address of each instruction of [code]. */
    private fun addresses(code: List<Instruction>): List<Int> {
        var address = 0
        return code.map { instruction -> address.also { address += instruction.codeUnits } }
    }

    @Test
    fun `each declared build's Litho hosts hand themselves to the extension before they draw`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val host = FixtureDex.classes(bundle, setOf(COMPONENT_HOST))[COMPONENT_HOST]
                assertNotNull("$name: no $COMPONENT_HOST", host)
                val draws = host!!.methods.filter(::isHostDraw)
                assertEquals("$name: dispatchDraw(Canvas) methods on the host", 1, draws.size)
                val stock = draws.single().body().filter { it.opcode != Opcode.NOP }
                val registers = draws.single().implementation!!.registerCount
                // Nothing branches back onto the first instruction, so every draw passes the hook.
                val stockCode = draws.single().body()
                val stockAddresses = addresses(stockCode)
                val landings = stockCode.indices.filter { stockCode[it] is OffsetInstruction }
                    .map { stockAddresses[it] + (stockCode[it] as OffsetInstruction).codeOffset }
                assertTrue("$name: a branch lands on dispatchDraw's first instruction", 0 !in landings)

                val context = PatchContexts.of(listOf(host))
                hookRoundedMedia()
                val after = context.mutableClassDefBy(COMPONENT_HOST).methods.single(::isHostDraw).body()
                    .filter { it.opcode != Opcode.NOP }

                val hooks = after.indices.filter { after[it].calls() == ROUNDED_MEDIA_FRAME }
                assertEquals("$name: hooks in dispatchDraw", listOf(0), hooks)
                val hook = after[0]
                assertEquals("$name: the hook is a range call", Opcode.INVOKE_STATIC_RANGE, hook.opcode)
                assertEquals("$name: from p0, the host", registers - 2, (hook as RegisterRangeInstruction).startRegister)
                assertEquals("$name: and nothing else", 1, hook.registerCount)
                assertEquals("$name: the rest is Facebook's", stock.map { it.opcode }, after.drop(1).map { it.opcode })
                assertEquals("$name: with Facebook's calls", stock.map { it.calls() }, after.drop(1).map { it.calls() })
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions.toSet(), checked)
    }

    @Test
    fun `the extension has the hook`() {
        val type = ROUNDED_MEDIA_FRAME.substringBefore("->")
        val hook = ExtensionDex.classDef(type).methods.singleOrNull {
            "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == ROUNDED_MEDIA_FRAME
        }
        assertNotNull("the extension has no $ROUNDED_MEDIA_FRAME", hook)
        assertTrue("$ROUNDED_MEDIA_FRAME isn't static", AccessFlags.STATIC.isSet(hook!!.accessFlags))
        assertTrue("$ROUNDED_MEDIA_FRAME isn't public", AccessFlags.PUBLIC.isSet(hook.accessFlags))
    }
}
