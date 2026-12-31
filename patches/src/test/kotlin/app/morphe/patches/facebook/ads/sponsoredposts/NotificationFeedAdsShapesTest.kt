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
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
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
 * The parts of the notification feed's ad hook (#163) that need no Facebook build: which method is
 * the row's render, where it settles on its unit, how the list's name is followed to the row, and
 * the question put in front of the unit's test.
 */
class NotificationFeedAdsShapesTest {
    private val row = "Lfixture/MiniFeedRow;"
    private val section = "Lfixture/MiniFeedSection;"
    private val unit = "Lfixture/FeedUnit;"
    private val node = "Lfixture/Node;"
    private val component = "Lfixture/Component;"

    private fun method(
        owner: String,
        name: String,
        code: String,
        registers: Int = 8,
        returnType: String = component,
        flags: Int = AccessFlags.PUBLIC.value or AccessFlags.FINAL.value,
    ): MutableMethod = MutableMethod(
        ImmutableMethod(
            owner, name, listOf(ImmutableMethodParameter("Lfixture/ComponentContext;", null, null)), returnType, flags,
            null, null, ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, code) }

    /** 591's render cut down: the unit off the row or converted from its node, tested twice, then drawn. */
    private fun render(
        converted: String = unit,
        skipsConversion: Boolean = true,
        between: String = "const/4 v4, 0x0",
        names: List<String> = listOf(MINI_FEED_ROW_NAME, MINI_FEED_LOG_NAME),
        registers: Int = 8,
    ) = method(row, "A17", buildString {
        appendLine("const/4 v0, 0x1")
        names.forEach { appendLine("const-string v1, \"$it\"") }
        appendLine("iget-object v2, p0, $row->A02:$unit")
        if (skipsConversion) appendLine("if-nez v2, :have")
        appendLine("iget-object v1, p0, $row->A06:$node")
        appendLine("invoke-static { v1 }, Lfixture/TreeConverter;->A00($node)$converted")
        appendLine("move-result-object v2")
        appendLine(":have")
        appendLine(between)
        appendLine("if-nez v2, :draw")
        appendLine("const/4 v1, 0x0")
        appendLine("return-object v1")
        appendLine(":draw")
        appendLine("invoke-static { v0, v2 }, Lfixture/Draw;->A00(I$unit)$component")
        appendLine("move-result-object v1")
        append("return-object v1")
    }, registers)

    private fun MutableMethod.body(): List<Instruction> = implementation!!.instructions.toList()

    private fun field(owner: String, name: String, type: String, static: Boolean = false) = ImmutableField(
        owner, name, type, AccessFlags.PUBLIC.value or (if (static) AccessFlags.STATIC.value else 0), null, null, null,
    )

    @Test
    fun `the row's render holds both its names and answers an object`() {
        assertTrue(isMiniFeedRowRender(render()))
        // Negative controls: the constructor holds the row's name alone, and a static has no row.
        assertFalse(isMiniFeedRowRender(render(names = listOf(MINI_FEED_ROW_NAME))))
        assertFalse(isMiniFeedRowRender(render(names = listOf(MINI_FEED_LOG_NAME))))
        assertFalse(isMiniFeedRowRender(method(
            row, "A00", "const-string v0, \"$MINI_FEED_ROW_NAME\"\nconst-string v0, \"$MINI_FEED_LOG_NAME\"\nreturn-object v0",
            flags = AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
        )))
    }

    @Test
    fun `the unit is settled where the converted one and the ready one meet`() {
        val method = render()
        val test = unitTests(method, setOf(unit)).single()
        assertEquals(2, test.register)
        assertEquals("the second test of the unit", method.body().indexOfLast { it.opcode == Opcode.IF_NEZ }, test.at)
        // Negative controls: another type converted, a conversion nothing skips, and a register written over before the test.
        assertEquals(emptyList<UnitTest>(), unitTests(render(converted = "Lfixture/Other;"), setOf(unit)))
        assertEquals(emptyList<UnitTest>(), unitTests(render(skipsConversion = false), setOf(unit)))
        assertEquals(emptyList<UnitTest>(), unitTests(render(between = "const/4 v2, 0x0"), setOf(unit)))
    }

    @Test
    fun `the render asks the extension about the unit it settled on and answers no component for an ad`() {
        val method = render()
        val own = method.body()
        val test = unitTests(method, setOf(unit)).single()
        method.skipNotificationFeedAds(test)
        val body = method.body()
        assertEquals("six instructions more", own.size + 6, body.size)

        val copy = body[test.at] as TwoRegisterInstruction
        val borrowed = copy.registerA
        // this is v6 of 8 registers. v0 is still read when the row is drawn, so it can't be borrowed.
        assertEquals(listOf(Opcode.MOVE_OBJECT_FROM16, 6), listOf(body[test.at].opcode, copy.registerB))
        assertFalse("v$borrowed is read further down", borrowed == 0 || borrowed == 2)
        val ask = body[test.at + 1]
        assertEquals(HIDE_NOTIFICATION_FEED_AD, (ask as ReferenceInstruction).reference.toString())
        ask as FiveRegisterInstruction
        assertEquals("the row, then its unit", listOf(2, borrowed, 2), listOf(ask.registerCount, ask.registerC, ask.registerD))
        assertEquals(Opcode.MOVE_RESULT, body[test.at + 2].opcode)
        assertEquals(Opcode.IF_EQZ, body[test.at + 3].opcode)
        assertEquals("no component is null", 0, (body[test.at + 4] as NarrowLiteralInstruction).narrowLiteral)
        assertEquals(Opcode.RETURN_OBJECT, body[test.at + 5].opcode)
        assertEquals(borrowed, (body[test.at + 5] as OneRegisterInstruction).registerA)
        // A row that stays goes on to the render's own test, and what follows is all Facebook's.
        assertEquals(test.at + 6, target(body, test.at + 3))
        assertEquals(own.drop(test.at).map { it.opcode }, body.drop(test.at + 6).map { it.opcode })
        // Both ways of getting a unit reach the question.
        val skip = own.indexOfFirst { it.opcode == Opcode.IF_NEZ }
        assertTrue("a ready unit jumps past the question", target(body, skip) <= test.at)
    }

    @Test
    fun `a jump straight to the unit's test lands on the question`() {
        val method = render(between = "")
        val test = unitTests(method, setOf(unit)).single()
        val skip = method.body().indexOfFirst { it.opcode == Opcode.IF_NEZ }
        method.skipNotificationFeedAds(test)
        assertTrue(target(method.body(), skip) <= test.at)
    }

    @Test
    fun `a unit past v15 stops the hook`() {
        val refusal = assertThrows(PatchException::class.java) { render(registers = 30).skipNotificationFeedAds(UnitTest(16, 5)) }
        assertTrue(refusal.message, refusal.message!!.contains("v16"))
    }

    @Test
    fun `the row's place is its one int field`() {
        fun owner(vararg fields: ImmutableField) =
            ImmutableClassDef(row, AccessFlags.PUBLIC.value, component, null, null, null, fields.toList(), emptyList())
        val place = field(row, "A00", "I")
        assertEquals("A00", positionField(owner(place, field(row, "A02", unit), field(row, "A0D", "Z"), field(row, "A09", "I", true))).name)
        assertThrows(PatchException::class.java) { positionField(owner(place, field(row, "A01", "I"))) }
        assertThrows(PatchException::class.java) { positionField(owner(field(row, "A02", unit))) }
    }

    @Test
    fun `the list's name is followed from the section it's given to into the row`() {
        val string = "Ljava/lang/String;"
        val given = method("Lfixture/AdsSection;", "A0m", """
            new-instance v1, $section
            const-string v0, "$ADS_SUBFEED_SURFACE"
            iput-object v0, v1, $section->A06:$string
            return-object v1
        """)
        val from = fieldGiven(given, ADS_SUBFEED_SURFACE)!!
        assertEquals("$section->A06:$string", from.toString())
        assertNull("another literal", fieldGiven(given, "fb_minifeed"))

        fun handing(overwritten: Boolean) = method(section, "A0n", """
            iget-object v3, p0, $section->A06:$string
            iget-object v4, p0, $section->A09:$string
            new-instance v1, $row
            ${if (overwritten) "const/4 v3, 0x0" else "nop"}
            iput-object v4, v1, $row->A0A:$string
            iput-object v3, v1, $row->A08:$string
            return-object v1
        """)
        assertEquals(listOf("A08"), fieldsHanded(handing(overwritten = false), from, row).map(FieldReference::getName))
        assertEquals(emptyList<FieldReference>(), fieldsHanded(handing(overwritten = true), from, row))
    }

    /** The instruction index a branch at [index] lands on. */
    private fun target(instructions: List<Instruction>, index: Int): Int {
        var address = 0
        val addresses = instructions.map { val at = address; address += it.codeUnits; at }
        return addresses.indexOf(addresses[index] + (instructions[index] as OffsetInstruction).codeOffset)
    }
}
