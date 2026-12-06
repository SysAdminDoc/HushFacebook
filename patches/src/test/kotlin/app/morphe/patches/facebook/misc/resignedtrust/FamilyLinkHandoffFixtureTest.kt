/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.resignedtrust

import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Facebook's family scope filter on each declared build asks the extension before it answers its
 * null refusal, with the intent and target list it was given, and keeps its fail-open answer after
 * it; a filter shaped so the call can't be placed is refused with a reason (#287). Before all that,
 * at its first instruction, it asks which Instagram an Instagram link goes to (#679).
 */
class FamilyLinkHandoffFixtureTest {
    @Before
    @After
    fun forgetTheMatch() = FamilyScopeFilterFingerprint.clearMatch()

    @Test
    fun `each declared build's scope filter asks the extension before refusing`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetTheMatch()
                val context = PatchContexts.of(FixtureDex.classesHolding(bundle, FAMILY_SCOPE_DROP))
                val method = with(context) { FamilyScopeFilterFingerprint.method }
                val stock = method.implementation!!.instructions.toList()
                val (at, refusal) = method.familyScopeRefusal()
                val base = method.implementation!!.registerCount - 5

                method.handOffDroppedFamilyLinks()
                val body = method.implementation!!.instructions.toList()
                val call = body[at]
                assertEquals(bundle.name, Opcode.INVOKE_STATIC, call.opcode)
                assertEquals(bundle.name, FAMILY_LINK_HANDOFF, (call as ReferenceInstruction).reference.toString())
                assertEquals("${bundle.name}: the intent", base + 2, (call as FiveRegisterInstruction).registerC)
                assertEquals("${bundle.name}: the targets", base + 4, call.registerD)
                assertEquals(bundle.name, Opcode.MOVE_RESULT_OBJECT, body[at + 1].opcode)
                assertEquals(bundle.name, refusal, (body[at + 1] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: the refusal", Opcode.RETURN_OBJECT, body[at + 2].opcode)
                assertEquals("${bundle.name}: the refusal register", refusal, (body[at + 2] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: the fail-open answer", base + 2, (body[at + 3] as OneRegisterInstruction).registerA)
                assertEquals("${bundle.name}: nothing else moved", stock.size + 2, body.size)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    /** No drop line, nothing returned after it, or a refusal without its fail-open answer has no safe place for the call. */
    @Test
    fun `a filter the call can't be placed in is refused with the reason`() {
        val noLine = filter("const/4 v0, 0x0\nreturn-object v0")
        assertTrue(assertThrows(PatchException::class.java) { noLine.handOffDroppedFamilyLinks() }.message!!.contains("no drop log line"))
        val noReturn = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nthrow v0")
        assertTrue(assertThrows(PatchException::class.java) { noReturn.handOffDroppedFamilyLinks() }.message!!.contains("nothing returns"))
        val noFailOpen = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nconst/4 v0, 0x0\nreturn-object v0")
        assertTrue(assertThrows(PatchException::class.java) { noFailOpen.handOffDroppedFamilyLinks() }.message!!.contains("fail-open"))
    }

    @Test
    fun `a well-shaped filter gets the call before its refusal`() {
        val method = filter("const-string v0, \"$FAMILY_SCOPE_DROP\"\nconst/4 v0, 0x0\nreturn-object v0\nreturn-object p2")
        method.handOffDroppedFamilyLinks()
        val body = method.implementation!!.instructions.toList()
        assertEquals(Opcode.INVOKE_STATIC, body[2].opcode)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, body[3].opcode)
        assertEquals(0, (body[3] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.RETURN_OBJECT, body[4].opcode)
    }

    /**
     * #679: the filter asks which Instagram first, with its context and intent, and runs as it was on
     * a null answer, the #287 handoff at its refusal included. Nothing in the stock filter jumps back
     * to its first instruction or dispatches on a switch, so the call at index 0 runs once, for
     * every launch, and a return there skips only this filter.
     */
    @Test
    fun `each declared build's scope filter asks which Instagram first`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                forgetTheMatch()
                val context = PatchContexts.of(FixtureDex.classesHolding(bundle, FAMILY_SCOPE_DROP))
                val method = with(context) { FamilyScopeFilterFingerprint.method }
                val where = bundle.name
                val stock = method.implementation!!.instructions.toList()
                val landings = stock.mapNotNull { (it as? BuilderOffsetInstruction)?.target?.location?.index }
                assertFalse("$where: something branches onto the filter's first instruction", 0 in landings)
                assertTrue("$where: the filter dispatches on a switch", stock.none {
                    it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH
                })
                val base = method.implementation!!.registerCount - 5
                val (at, _) = method.familyScopeRefusal()

                // In the patch's order: the handoff at the refusal, then the pick at the top.
                method.handOffDroppedFamilyLinks()
                method.pickInstagramApp()
                val body = method.implementation!!.instructions.toList()
                val call = body[0]
                assertEquals(where, Opcode.INVOKE_STATIC, call.opcode)
                assertEquals(where, INSTAGRAM_APP_PICK, (call as ReferenceInstruction).reference.toString())
                assertEquals("$where: the context", base + 1, (call as FiveRegisterInstruction).registerC)
                assertEquals("$where: the intent", base + 2, call.registerD)
                assertEquals(where, Opcode.MOVE_RESULT_OBJECT, body[1].opcode)
                assertEquals(where, 0, (body[1] as OneRegisterInstruction).registerA)
                assertEquals(where, Opcode.IF_EQZ, body[2].opcode)
                assertEquals(where, 0, (body[2] as OneRegisterInstruction).registerA)
                assertEquals("$where: a null answer runs the filter from its own first instruction", 4,
                    (body[2] as BuilderOffsetInstruction).target.location.index)
                assertEquals(where, Opcode.RETURN_OBJECT, body[3].opcode)
                assertEquals(where, 0, (body[3] as OneRegisterInstruction).registerA)
                assertEquals("$where: the handoff still asks at the refusal", FAMILY_LINK_HANDOFF,
                    (body[at + 4] as ReferenceInstruction).reference.toString())
                val kept = body.drop(4).filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) }
                val refusalKept = stock.take(at).count { it.opcode != Opcode.NOP }
                val expected = stock.filter { it.opcode != Opcode.NOP }.map { kind(it.opcode) }.toMutableList()
                    .apply { addAll(refusalKept, listOf(Opcode.INVOKE_STATIC, Opcode.MOVE_RESULT_OBJECT)) }
                assertEquals("$where: the filter stays as it was", expected, kept)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    @Test
    fun `a filter the pick can't be placed in is refused with the reason`() {
        val noLocals = filter("return-object p2", registers = 5)
        assertTrue(assertThrows(PatchException::class.java) { noLocals.pickInstagramApp() }.message!!.contains("local register"))
        val high = filter("return-object p2", registers = 20)
        assertTrue(assertThrows(PatchException::class.java) { high.pickInstagramApp() }.message!!.contains("can't name"))
    }

    @Test
    fun `a static filter hands over its first two parameters`() {
        val method = filter("return-object p1", static = true)
        method.pickInstagramApp()
        val call = method.implementation!!.instructions.first() as FiveRegisterInstruction
        assertEquals(listOf(2, 3), listOf(call.registerC, call.registerD))
    }

    /** A goto the insert pushed out of reach is widened; it's still the same goto. */
    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode

    /** A private filter shaped like Facebook's, one local unless [registers] says otherwise, with [code] as its body. */
    private fun filter(code: String, registers: Int = 6, static: Boolean = false): MutableMethod = MutableMethod(
        ImmutableMethod(
            "Lfixture/Scope;",
            "A00",
            listOf("Landroid/content/Context;", "Landroid/content/Intent;", "Ljava/lang/String;", "Ljava/util/List;")
                .map { ImmutableMethodParameter(it, null, null) },
            "Landroid/content/Intent;",
            AccessFlags.PRIVATE.value or (if (static) AccessFlags.STATIC.value else 0),
            null,
            null,
            ImmutableMethodImplementation(registers, emptyList(), null, null),
        ),
    ).apply { addInstructions(0, code) }
}
