/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.watchhistory

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11n
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction11x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction21t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22c
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction23x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction35c
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableTypeReference
import com.android.tools.smali.dexlib2.immutable.value.ImmutableStringEncodedValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of Watch live videos without being counted that need no Facebook build: which poll and
 * which add the patch takes, what it refuses, and the question the hook puts in front of the add.
 */
class LiveViewerUnitsShapesTest {
    private val pollType = "Lfixture/Poll;"
    private val requestType = "Lfixture/Request;"
    private val unitType = "Lfixture/Unit;"
    private val list = "Ljava/util/List;"
    private val live = ImmutableFieldReference(unitType, "A08", "Z")
    private val add = ImmutableMethodReference(list, "add", listOf("Ljava/lang/Object;"), "Z")

    private val flags = AccessFlags.PUBLIC.value or AccessFlags.FINAL.value
    private val returnVoid = ImmutableInstruction10x(Opcode.RETURN_VOID)

    private fun string(register: Int, value: String) = ImmutableInstruction21c(Opcode.CONST_STRING, register, ImmutableStringReference(value))

    private fun read(opcode: Opcode, into: Int, from: Int, owner: String, name: String, type: String) =
        ImmutableInstruction22c(opcode, into, from, ImmutableFieldReference(owner, name, type))

    private fun run(owner: String, registers: Int, body: List<Instruction>, name: String = "run"): Method = ImmutableMethod(
        owner, name, emptyList<ImmutableMethodParameter>(), "V", flags, null, null, ImmutableMethodImplementation(registers, body, null, null),
    )

    /** The poll cut down: it builds the runnable, writes "ls" for a live unit and names the message. */
    private fun poll(
        message: String = VIEWER_COUNT_MESSAGE,
        flag: String = LIVE_FLAG,
        guard: List<Instruction> = listOf(
            ImmutableInstruction22c(Opcode.IGET_BOOLEAN, 0, 6, live),
            ImmutableInstruction11n(Opcode.CONST_4, 1, 1),
            // Past the two units of the branch and the two of the flag's name.
            ImmutableInstruction21t(Opcode.IF_EQZ, 0, 4),
        ),
        name: String = "run",
    ): Method = run(
        pollType, 11,
        listOf<Instruction>(ImmutableInstruction21c(Opcode.NEW_INSTANCE, 6, ImmutableTypeReference(requestType))) + guard +
            listOf(string(0, flag), string(8, message), returnVoid),
        name,
    )

    private fun addUnit() = ImmutableInstruction35c(Opcode.INVOKE_INTERFACE, 2, 1, 0, 0, 0, 0, add)

    /** The end of 591's request runnable, on its own registers: read the list and the unit, add it, answer true. */
    private fun requestBody(
        unit: String = unitType,
        adds: List<Instruction> = listOf(addUnit()),
    ): List<Instruction> = listOf<Instruction>(
        read(Opcode.IGET_OBJECT, 5, 8, requestType, "A03", "[Z"),
        read(Opcode.IGET_OBJECT, 7, 8, requestType, "A01", "Lfixture/Subscription;"),
        read(Opcode.IGET_OBJECT, 8, 8, requestType, "A00", "Lfixture/Message;"),
        ImmutableInstruction11n(Opcode.CONST_4, 6, 0),
        read(Opcode.IGET_OBJECT, 1, 8, "Lfixture/Message;", "A00", list),
        read(Opcode.IGET_OBJECT, 0, 7, "Lfixture/Subscription;", "A03", unit),
    ) + adds + listOf(
        ImmutableInstruction11n(Opcode.CONST_4, 0, 1),
        ImmutableInstruction23x(Opcode.APUT_BOOLEAN, 0, 5, 6),
        returnVoid,
    )

    private val addAt = 6

    /** The runnable's class, with [redexName] where Redex writes it, a Runnable unless [runnable] is false. */
    private fun request(
        body: List<Instruction> = requestBody(),
        redexName: String? = COUNT_REQUEST,
        runnable: Boolean = true,
    ): ClassDef {
        val fields = redexName?.let {
            listOf(
                ImmutableField(
                    requestType, "__redex_internal_original_name", "Ljava/lang/String;", flags or AccessFlags.STATIC.value,
                    ImmutableStringEncodedValue(it), null, null,
                ),
            )
        }
        return ImmutableClassDef(
            requestType, flags, "Ljava/lang/Object;", if (runnable) listOf(RUNNABLE) else null, null, null, fields,
            listOf(run(requestType, 9, body)),
        )
    }

    private fun find(poll: Method = poll(), request: ClassDef? = request()): LiveUnitAdd? =
        liveUnitAdd(poll) { type -> request?.takeIf { it.type == type } }

    @Test
    fun `the unit's add and its live flag are found`() {
        val found = find()
        assertNotNull(found)
        assertEquals(addAt, found!!.at)
        assertEquals(requestType, found.run.definingClass)
        assertEquals("$unitType->A08:Z", found.live.toString())
    }

    @Test
    fun `only the poll that publishes the viewer count is taken`() {
        assertNull("another message", find(poll(message = "uni_other")))
        assertNull("no live flag", find(poll(flag = "lx")))
        assertNull("not a runnable's run()", find(poll(name = "A00")))
    }

    @Test
    fun `the live flag has to be the boolean that decides whether it's written`() {
        val always = listOf<Instruction>(ImmutableInstruction22c(Opcode.IGET_BOOLEAN, 0, 6, live), ImmutableInstruction11n(Opcode.CONST_4, 1, 1))
        assertNull("written for every unit", find(poll(guard = always)))
        val text = listOf<Instruction>(
            read(Opcode.IGET_OBJECT, 0, 6, unitType, "A05", "Ljava/lang/String;"),
            ImmutableInstruction21t(Opcode.IF_EQZ, 0, 4),
        )
        assertNull("written for a unit with a text", find(poll(guard = text)))
    }

    @Test
    fun `the runnable has to be the one Redex named`() {
        assertNull("another runnable", find(request = request(redexName = "UnifiedSubscriptionManager\$processSubscriptionForResponse\$r\$1")))
        assertNull("no Redex name", find(request = request(redexName = null)))
        assertNull("not a Runnable", find(request = request(runnable = false)))
        assertNull("a class the build doesn't have", find(request = null))
    }

    @Test
    fun `the add has to be the one add of the flag's own unit, with an answer nobody reads`() {
        assertNull("no add", find(request = request(requestBody(adds = emptyList()))))
        assertNull("two adds", find(request = request(requestBody(adds = listOf(addUnit(), addUnit())))))
        assertNull("another class's object", find(request = request(requestBody(unit = "Lfixture/Other;"))))
        assertNull(
            "the add's answer is read",
            find(request = request(requestBody(adds = listOf(addUnit(), ImmutableInstruction11x(Opcode.MOVE_RESULT, 2))))),
        )
    }

    @Test
    fun `the hook hands over the unit's own flag and a yes jumps past the add`() {
        val method = MutableMethod(request().methods.single())
        val before = method.implementation!!.instructions.map { it.opcode }
        method.holdLiveUnitAt(addAt, live)
        val after = method.implementation!!.instructions.toList()
        assertEquals(before.size + 4, after.size)

        // The list, the unit and the answer's array and place are still wanted, so v2 is the first free local.
        val flag = after[addAt] as TwoRegisterInstruction
        assertEquals(Opcode.IGET_BOOLEAN, after[addAt].opcode)
        assertEquals(listOf(2, 0), listOf(flag.registerA, flag.registerB))
        assertEquals("$unitType->A08:Z", (after[addAt] as ReferenceInstruction).reference.toString())
        assertEquals(Opcode.INVOKE_STATIC, after[addAt + 1].opcode)
        assertEquals(HOLD_LIVE_UNIT, (after[addAt + 1] as ReferenceInstruction).reference.toString())
        assertEquals(listOf(2), after[addAt + 1].callRegisters())
        assertEquals(Opcode.MOVE_RESULT, after[addAt + 2].opcode)
        assertEquals(2, (after[addAt + 2] as OneRegisterInstruction).registerA)
        assertEquals(Opcode.IF_NEZ, after[addAt + 3].opcode)
        assertEquals(2, (after[addAt + 3] as OneRegisterInstruction).registerA)
        assertTrue("the add isn't right after the question", after[addAt + 4].isListAdd())
        // The branch is two code units and the add three, so a yes lands on the instruction after the add.
        assertEquals(5, (after[addAt + 3] as OffsetInstruction).codeOffset)
        assertEquals(before, after.map { it.opcode }.filterIndexed { index, _ -> index !in addAt until addAt + 4 })
    }

    @Test
    fun `an index that isn't the add stops the patch and changes nothing`() {
        val method = MutableMethod(request().methods.single())
        val size = method.implementation!!.instructions.count()
        val refusal = assertThrows(PatchException::class.java) { method.holdLiveUnitAt(addAt - 1, live) }
        assertTrue(refusal.message, refusal.message!!.contains(PATCH))
        assertEquals(size, method.implementation!!.instructions.count())
    }
}
