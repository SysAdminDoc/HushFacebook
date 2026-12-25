/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.hdr

import app.morphe.PatchContexts
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22x
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The color space of an SDR video dav1d decoded (#308): the server's skip flag is stored as no, the
 * other flags keep what they were given, and a settings class of another shape stops the patch.
 */
class Dav1dColorsTest {
    /** A settings class whose constructor stores each of [flags] the way 589's does, through v0. */
    private fun setting(vararg flags: String): ClassDef {
        val body = flags.flatMapIndexed { index, flag ->
            listOf(
                ImmutableInstruction22x(Opcode.MOVE_FROM16, 0, 2 + index),
                ImmutableInstruction22c(Opcode.IPUT_BOOLEAN, 0, 1, ImmutableFieldReference(DAV1D_SETTING, flag, "Z")),
            )
        } + ImmutableInstruction10x(Opcode.RETURN_VOID)
        val constructor = ImmutableMethod(
            DAV1D_SETTING, "<init>", flags.map { ImmutableMethodParameter("Z", null, null) }, "V",
            AccessFlags.PUBLIC.value or AccessFlags.CONSTRUCTOR.value, null, null,
            ImmutableMethodImplementation(2 + flags.size, body, null, null),
        )
        return ImmutableClassDef(
            DAV1D_SETTING, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(constructor),
        )
    }

    @Test
    fun `the skip flag is stored as no and nothing else changes`() {
        val context = PatchContexts.of(listOf(setting("applyGrain", SKIP_SDR_DATASPACE, "enableScopeGuard")))
        val write = skipFlagWrite()
        keepSdrDataspace(write)

        val code = context.mutableClassDefBy(DAV1D_SETTING).methods.single().implementation!!.instructions.toList()
        assertEquals(
            listOf(
                Opcode.MOVE_FROM16, Opcode.IPUT_BOOLEAN,
                Opcode.MOVE_FROM16, Opcode.CONST_4, Opcode.IPUT_BOOLEAN,
                Opcode.MOVE_FROM16, Opcode.IPUT_BOOLEAN,
                Opcode.RETURN_VOID,
            ),
            code.map { it.opcode },
        )
        assertEquals(0, (code[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("the register the write takes", write.register, (code[3] as OneRegisterInstruction).registerA)
    }

    @Test
    fun `a missing class, no write and two writes each stop the patch`() {
        PatchContexts.of(emptyList())
        assertThrows(PatchException::class.java) { skipFlagWrite() }
        PatchContexts.of(listOf(setting("applyGrain")))
        assertThrows(PatchException::class.java) { skipFlagWrite() }
        PatchContexts.of(listOf(setting(SKIP_SDR_DATASPACE, SKIP_SDR_DATASPACE)))
        assertThrows(PatchException::class.java) { skipFlagWrite() }
    }
}
