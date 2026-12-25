/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #778: the comment title's plugin picker on each declared build has one InlineFollowInlinePlugin
 * case, which moves a static boolean answer into a register and leaves by a goto. The hook goes
 * right after that move and answers into the same register, so the case leaves with the hook's
 * answer.
 */
class CommentFollowFixtureTest {
    @Test
    fun `the comment title's Follow answer goes through the extension, on each declared build`() {
        val versions = Fixtures.versions()
        assertTrue("the bundle declares no Facebook build", versions.isNotEmpty())
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                val name = bundle.name
                val pickers = FixtureDex.classesHolding(bundle, COMMENT_FOLLOW_TRACE).flatMap { it.methods }
                    .filter { holdsString(it, COMMENT_FOLLOW_TRACE) }
                assertEquals("$name: methods loading \"$COMMENT_FOLLOW_TRACE\"", 1, pickers.size)
                val picker = pickers.single()
                assertEquals("$name: the picker answers a boolean", "Z", picker.returnType)
                val move = commentFollowAnswer(picker)
                assertNotNull("$name: no static boolean answer moved after the trace name", move)
                val before = picker.implementation!!.instructions.toList()
                val answer = (before[move!!] as OneRegisterInstruction).registerA

                val after = MutableMethod(picker).apply { askCommentFollow(move) }.implementation!!.instructions.toList()
                assertEquals("$name: instructions added", before.size + 2, after.size)
                val hook = after[move + 1]
                val call = (hook as ReferenceInstruction).reference as MethodReference
                assertEquals("$name: the hook", SHOW_COMMENT_FOLLOW,
                    "${call.definingClass}->${call.name}(${call.parameterTypes.joinToString("")})${call.returnType}")
                assertEquals("$name: the hook reads the answer", answer, hook.namedRegisters().single())
                assertEquals("$name: its answer goes back there", Opcode.MOVE_RESULT, after[move + 2].opcode)
                assertEquals("$name: into the same register", answer, (after[move + 2] as OneRegisterInstruction).registerA)
                assertTrue("$name: and the case leaves after it", after[move + 3].opcode.name.startsWith("goto"))
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }
}
