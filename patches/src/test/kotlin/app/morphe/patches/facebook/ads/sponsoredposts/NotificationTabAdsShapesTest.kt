/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredposts

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of the Notifications tab's ad hook (#163) that need no Facebook build: which method
 * builds the tab's rows, which getter is an ad's token, and the question put first in the factory.
 */
class NotificationTabAdsShapesTest {
    private val row = "Lfixture/NotifRow;"
    private val metadata = "Lfixture/RowLogging;"
    private val string = "Ljava/lang/String;"

    private fun method(
        name: String, code: String, parameter: String, returnType: String, registers: Int = 6, static: Boolean = true,
    ): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lfixture/Rows;", name, listOf(ImmutableMethodParameter(parameter, null, null)), returnType,
            AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0), null, null,
            ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, code) }

    private fun factory(types: List<String> = TAB_ROW_TYPES, static: Boolean = true, registers: Int = 6, extra: String = "nop") =
        method("A00", buildString {
            appendLine("invoke-interface { p${if (static) 0 else 1} }, $row->type()$string")
            appendLine("move-result-object v1")
            types.forEach { appendLine("const-string v0, \"$it\"") }
            appendLine(extra)
            appendLine("const/4 v0, 0x0")
            append("return-object v0")
        }, row, "Lfixture/DrawnRow;", registers, static)

    private fun MutableMethod.body(): List<Instruction> = implementation!!.instructions.toList()

    @Test
    fun `the factory is the static naming every row type the tab builds`() {
        assertTrue(isTabRowFactory(factory()))
        // Negative controls: the factory behind the seen list names no BLOKS row, and an instance method isn't it.
        assertFalse(isTabRowFactory(factory(TAB_ROW_TYPES - "BLOKS")))
        assertFalse(isTabRowFactory(factory(static = false)))
        assertEquals(listOf("$row->type()$string"), rowTypeGetters(factory()).map { it.toString() })
        assertEquals(2, rowTypeGetters(factory(extra = "invoke-interface { p0 }, $row->tracking()$string")).size)
    }

    /** The row wrapper's logging: the token into a map under its name, when there is one. */
    private fun wrapper(checked: Boolean = true, name: String = AD_CLIENT_TOKEN, call: String = "invoke-interface") = method("render", """
        const-string v0, "$JEWEL_SURFACE"
        $call { p0 }, $metadata->token()$string
        move-result-object v1
        ${if (checked) "if-eqz v1, :none" else "nop"}
        const-string v0, "$name"
        invoke-virtual { v2, v0, v1 }, Ljava/util/AbstractMap;->put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
        :none
        const/4 v0, 0x0
        return-object v0
    """, metadata, "Lfixture/Component;")

    @Test
    fun `the ad token is the getter logged under its name only when it answers one`() {
        assertEquals("$metadata->token()$string", adTokenGetter(wrapper()).toString())
        assertNull("logged for every row", adTokenGetter(wrapper(checked = false)))
        assertNull("another name", adTokenGetter(wrapper(name = "jewel_session_id")))
        assertNull("not a model's getter", adTokenGetter(wrapper(call = "invoke-virtual")))
    }

    @Test
    fun `a row's logging model is the getter answering it`() {
        fun getter(name: String, type: String) = ImmutableMethod(
            row, name, emptyList(), type, AccessFlags.PUBLIC.value or AccessFlags.ABSTRACT.value, null, null, null,
        )
        val classDef = ImmutableClassDef(row, AccessFlags.PUBLIC.value or AccessFlags.INTERFACE.value, "Ljava/lang/Object;",
            null, null, null, null, listOf(getter("A", string), getter("B", metadata), getter("C", "Lfixture/Other;")))
        assertEquals(listOf("B"), gettersOf(classDef, metadata).map { it.name })
    }

    @Test
    fun `the factory asks the extension first and answers null for an ad`() {
        val method = factory(registers = 20)
        val own = method.body()
        method.skipNotificationTabAds()
        val body = method.body()
        assertEquals(own.size + 5, body.size)
        assertEquals(HIDE_NOTIFICATION_TAB_AD, (body[0] as ReferenceInstruction).reference.toString())
        assertEquals("the row, in the last register", listOf(19, 1),
            (body[0] as RegisterRangeInstruction).let { listOf(it.startRegister, it.registerCount) })
        assertEquals(listOf(Opcode.MOVE_RESULT, Opcode.IF_EQZ, Opcode.CONST_4, Opcode.RETURN_OBJECT), body.subList(1, 5).map { it.opcode })
        assertEquals("null, as for a type it doesn't know", 0, (body[3] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals("the factory's own code follows", own.map { it.opcode }, body.drop(5).map { it.opcode })
        var address = 0
        val addresses = body.map { val at = address; address += it.codeUnits; at }
        assertEquals(addresses[5], addresses[2] + (body[2] as OffsetInstruction).codeOffset)

        val tight = method("A00", "return-object p0", row, row, registers = 1)
        assertThrows(PatchException::class.java) { tight.skipNotificationTabAds() }
    }
}
