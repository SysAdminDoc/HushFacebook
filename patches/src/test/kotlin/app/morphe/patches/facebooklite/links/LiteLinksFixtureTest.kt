/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.links

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebooklite.code
import app.morphe.patches.facebooklite.liteClasses
import app.morphe.patches.facebooklite.liteExtensionClasses
import app.morphe.patches.facebooklite.own
import app.morphe.patches.facebooklite.smali
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Open links in external browser in Lite on each declared Lite build: in Facebook's browser
 * activity, right after its own superclass onCreate and onNewIntent, a call that hands over the
 * activity and the method's parameter, and a return when the link went to the phone's browser.
 * Kept, the method goes on from the instruction after the superclass call, as before.
 */
class LiteLinksFixtureTest {
    @Test
    fun `the browser activity asks before it builds the browser on every declared build`() {
        val checked = mutableListOf<String>()
        for (apk in Fixtures.liteApks()) {
            val name = apk.name
            val classes = liteClasses(apk)
            val browser = classes.single { it.type == LITE_BROWSER_ACTIVITY }
            val onCreate = browser.own("onCreate", "Landroid/os/Bundle;")
            val onNewIntent = browser.own("onNewIntent", "Landroid/content/Intent;")
            val context = PatchContexts.of(classes + liteExtensionClasses())
            val hooks = hookLiteBrowser()

            val patched = context.mutableClassDefBy(LITE_BROWSER_ACTIVITY)
            for ((original, at, descriptor) in listOf(
                Triple(onCreate, hooks.onCreate, "onCreate(Landroid/app/Activity;Landroid/os/Bundle;)Z"),
                Triple(onNewIntent, hooks.onNewIntent, "onNewIntent(Landroid/app/Activity;Landroid/content/Intent;)Z"),
            )) {
                val what = "$name ${original.name}"
                val method = patched.own(original.name, original.parameterTypes.single().toString())
                val registers = original.implementation!!.registerCount
                assertEquals("$what: no registers added", registers, method.implementation!!.registerCount)
                val before = original.code()
                val after = method.code()
                val superCall = after[at - 1]
                assertTrue("$what: the hook follows the superclass call", superCall.opcode == Opcode.INVOKE_SUPER || superCall.opcode == Opcode.INVOKE_SUPER_RANGE)
                assertEquals(what, original.name, ((superCall as ReferenceInstruction).reference as MethodReference).name)
                assertEquals("$what: four instructions in, and a nop if a payload needed padding", before.size + 4,
                    after.size - (after.count { it.opcode == Opcode.NOP } - before.count { it.opcode == Opcode.NOP }))
                assertEquals("$what: the rest as it was", before.map { it.opcode }.filter { it != Opcode.NOP },
                    (after.take(at) + after.drop(at + 4)).map { it.opcode }.filter { it != Opcode.NOP })

                val call = after[at]
                assertEquals(what, Opcode.INVOKE_STATIC_RANGE, call.opcode)
                assertEquals(what, "$LITE_LINKS->$descriptor", (call as ReferenceInstruction).reference.smali())
                assertEquals("$what: from p0", registers - 2, (call as RegisterRangeInstruction).startRegister)
                assertEquals("$what: p0 and p1", 2, call.registerCount)

                assertEquals(what, Opcode.MOVE_RESULT, after[at + 1].opcode)
                val answer = (after[at + 1] as OneRegisterInstruction).registerA
                assertTrue("$what: the answer goes in a local, v$answer", answer < registers - 2)
                assertEquals(what, Opcode.IF_EQZ, after[at + 2].opcode)
                assertEquals(what, answer, (after[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("$what: kept, it goes on where it did", at + 4, target(after, at + 2))
                assertEquals(what, Opcode.RETURN_VOID, after[at + 3].opcode)
                assertEquals("$what: the instruction after the superclass call", before[at].opcode, after[at + 4].opcode)
                // Nothing but the hook's own skip lands on the instruction it kept.
                val landing = after.indices.filter { it != at + 2 && after[it] is OffsetInstruction && target(after, it) == at + 4 }
                assertEquals("$what: nothing else jumps past the hook", emptyList<Int>(), landing)
            }
            checked += name
        }
        assertEquals("both declared ABIs", 2, checked.size)
    }

    /** The index an offset instruction at [index] jumps to. */
    private fun target(code: List<Instruction>, index: Int): Int {
        val address = code.take(index).sumOf { it.codeUnits } + (code[index] as OffsetInstruction).codeOffset
        var at = 0
        for ((i, instruction) in code.withIndex()) {
            if (at == address) return i
            at += instruction.codeUnits
        }
        return -1
    }
}
