/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #795 on every declared build: AndroidX's RecyclerView keeps its name and its own
 * onInterceptTouchEvent, the hook asks the extension with the list and the touch before its first
 * instruction, a yes answers true, and a no runs Facebook's code from its first instruction.
 */
class NextRowTapsFixtureTest {
    private fun Method.body(): List<Instruction> = implementation?.instructions?.toList().orEmpty()
    private fun Instruction.target() = (this as? ReferenceInstruction)?.reference?.toString()
    private fun List<Instruction>.shape() = filter { it.opcode != Opcode.NOP }.map { it.opcode to it.target() }

    @Test
    fun `each declared build's list asks the extension first thing in onInterceptTouchEvent`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val classes = FixtureDex.classes(bundle, setOf(REEL_LIST_CLASS))
                val list = classes[REEL_LIST_CLASS] ?: throw AssertionError("$name: no $REEL_LIST_CLASS")
                val intercept = recyclerIntercept(list)
                val stock = intercept.body()
                val method = PatchContexts.of(classes.values).mutableClassDefBy(list.type).findMutableMethodOf(intercept)
                method.asksNextRowTaps()

                val hooked = method.body()
                assertEquals("$name: the question", listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN),
                    hooked.take(5).map { it.opcode })
                assertEquals("$name: asks the extension", TAKES_TOUCH, hooked[0].target())
                val p0 = intercept.implementation!!.registerCount - 2
                assertEquals("$name: with the list and the touch", listOf(p0, 2),
                    (hooked[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
                assertEquals("$name: a yes answers true", 0, (hooked[4] as OneRegisterInstruction).registerA)
                assertEquals("$name: a no is Facebook's first instruction", 5, (hooked[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals("$name: Facebook's code follows", stock.shape(), hooked.drop(5).shape())
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
