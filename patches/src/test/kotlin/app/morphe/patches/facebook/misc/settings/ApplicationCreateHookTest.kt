/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.settings

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The settings patch calls the entry's onApplicationCreate before each return of the application's
 * onCreate. A branch that jumps straight to a return has to reach the call too, not land past it.
 */
class ApplicationCreateHookTest {
    private val call = "$ENTRY->onApplicationCreate(Landroid/content/Context;)V"

    private fun onCreate(body: String): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lfixture/App;", "onCreate", emptyList(), "V", AccessFlags.PUBLIC.value,
            null, null, ImmutableMethodImplementation(2, emptyList(), null, null),
        ),
    ).apply { addInstructionsWithLabels(0, body.trimIndent()) }

    private fun MutableMethod.code(): List<Instruction> = implementation!!.instructions.toList()

    private fun Instruction.called(): String? = (this as? ReferenceInstruction)?.reference?.toString()

    private fun MutableMethod.jumpTargets(): List<Int> =
        implementation!!.instructions.filterIsInstance<BuilderOffsetInstruction>().map { it.target.location.index }

    @Test
    fun aBranchToTheReturnLandsOnTheCall() {
        val method = onCreate(
            """
                iget-boolean v0, p0, Lfixture/App;->ready:Z
                if-eqz v0, :done
                invoke-virtual { p0 }, Lfixture/App;->start()V
                :done
                return-void
            """,
        )

        hookApplicationCreateReturns(method)

        val code = method.code()
        assertEquals(5, code.size)
        assertEquals(call, code[3].called())
        assertEquals(Opcode.RETURN_VOID, code[4].opcode)
        assertEquals("the skip over start() reaches the call", listOf(3), method.jumpTargets())
    }

    @Test
    fun everyReturnGetsTheCall() {
        val method = onCreate(
            """
                iget-boolean v0, p0, Lfixture/App;->ready:Z
                if-nez v0, :started
                return-void
                :started
                invoke-virtual { p0 }, Lfixture/App;->start()V
                goto :done
                :done
                return-void
            """,
        )

        hookApplicationCreateReturns(method)

        val code = method.code()
        val calls = code.indices.filter { code[it].called() == call }
        assertEquals(listOf(2, 6), calls)
        assertEquals(listOf(3, 7), code.indices.filter { code[it].opcode == Opcode.RETURN_VOID })
        assertEquals("the branch to start() and the goto to the last call", listOf(4, 6), method.jumpTargets())
    }

    @Test
    fun anOnCreateThatNeverReturnsIsRefused() {
        val method = onCreate(
            """
                new-instance v0, Ljava/lang/IllegalStateException;
                invoke-direct { v0 }, Ljava/lang/IllegalStateException;-><init>()V
                throw v0
            """,
        )

        assertThrows(PatchException::class.java) { hookApplicationCreateReturns(method) }
    }
}
