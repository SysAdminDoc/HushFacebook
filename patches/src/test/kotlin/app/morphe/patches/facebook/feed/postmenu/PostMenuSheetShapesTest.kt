/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The part of the post menu sheet's search that needs no Facebook build: the holder's flag for a
 * sheet in two steps (#629) is the one boolean of the holder the sorting method writes, and a
 * method writing none, or two of them, names none.
 */
class PostMenuSheetShapesTest {
    private val sorterClass = "Lfixture/MenuSorter;"
    private val holder = "Lfixture/MenuSheet;"
    private val twoSteps = ImmutableFieldReference(holder, "A05", "Z")
    private val other = ImmutableFieldReference(holder, "A04", "Z")
    private val elsewhere = ImmutableFieldReference("Lfixture/Elsewhere;", "A00", "Z")

    private fun write(field: ImmutableFieldReference): Instruction = ImmutableInstruction22c(Opcode.IPUT_BOOLEAN, 0, 1, field)

    private fun sorter(vararg writes: Instruction): Method = ImmutableMethod(
        sorterClass, "A02", listOf("Lcom/facebook/common/callercontext/CallerContext;", "Lfixture/Menu;", "Z")
            .map { ImmutableMethodParameter(it, null, null) },
        holder, AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
        ImmutableMethodImplementation(
            5,
            listOf(ImmutableInstruction11n(Opcode.CONST_4, 0, 1)) + writes.toList() +
                listOf<Instruction>(ImmutableInstruction11x(Opcode.RETURN_OBJECT, 1)),
            null, null,
        ),
    )

    @Test
    fun `the flag the sorter writes on its holder is the two step flag`() {
        assertEquals("A05", twoStepFlag(sorter(write(twoSteps))))
        // Written on each branch that sorts for two steps, it's still the one flag.
        assertEquals("A05", twoStepFlag(sorter(write(twoSteps), write(twoSteps))))
        // A boolean of another class isn't the holder's.
        assertEquals("A05", twoStepFlag(sorter(write(elsewhere), write(twoSteps))))
    }

    @Test
    fun `a sorter writing no flag or two of them names none`() {
        assertNull(twoStepFlag(sorter()))
        assertNull(twoStepFlag(sorter(write(elsewhere))))
        assertNull(twoStepFlag(sorter(write(twoSteps), write(other))))
        assertNull(twoStepFlag(sorter(ImmutableInstruction10x(Opcode.NOP))))
    }
}
