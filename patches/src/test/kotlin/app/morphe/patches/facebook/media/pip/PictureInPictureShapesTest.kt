/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.pip

import app.morphe.PatchContexts
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.search.branchTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The Video tab's inlined copy of the Reels surface gate, with and without lambda cases, beside the near misses refused. */
class PictureInPictureShapesTest {
    private val surface = "Lfixture/Surface;"
    private val settings = "Lfixture/Settings;"
    private val util = "Lfixture/Util;"
    private val fetch = "invoke-interface {p0}, $surface->settings()$settings"

    private val check: Method = ImmutableMethod(
        util, "check", listOf(ImmutableMethodParameter(ACTIVITY, null, null)), "Z", AccessFlags.PUBLIC.value, null, null, null,
    )

    private fun method(name: String, parameters: List<String>, returnType: String, body: String) = MutableMethod(
        ImmutableMethod(
            "Lfixture/Home;", name, parameters.map { ImmutableMethodParameter(it, null, null) }, returnType,
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(parameters.size + 3, emptyList(), null, null),
        ),
    ).apply { addInstructionsWithLabels(0, body.trimIndent()) }

    private fun gate(body: String) = method("gate", listOf(surface), "Z", body)

    /** The arming: its copy of the gate in [copy], then the check. */
    private fun home(copy: String) = method("arm", listOf(surface, ACTIVITY, util), "V", """
        $copy
        invoke-virtual {p2, p1}, $util->check($ACTIVITY)Z
        move-result v0
        :done
        return-void
    """)

    /** 586 (`LX/09vD;->A01`): the answer comes straight off the settings, no lambda cases. */
    private val caselessGate = """
        const/4 v2, 0x0
        if-eqz p0, :no
        $fetch
        move-result-object v0
        if-eqz v0, :no
        invoke-virtual {v0}, $settings->pip()Z
        move-result v1
        const/4 v0, 0x1
        if-ne v1, v0, :no
        return v0
        :no
        return v2
    """

    private fun caselessCopy(answer: String) = """
        $fetch
        move-result-object v0
        if-eqz v0, :done
        invoke-virtual {v0}, $settings->$answer()Z
        move-result v0
        const/4 v1, 0x1
        if-ne v0, v1, :done
    """

    /** Up to 585 (581 `LX/Cr0;->CKK()`) the gate reads through a lambda chosen by two case numbers. */
    private val casesGate = """
        $fetch
        move-result-object v0
        const/16 v1, 0x27
        const/16 v2, 0x28
        invoke-static {v0, v1, v2}, Lfixture/Lambdas;->read(${settings}II)Z
        move-result v0
        return v0
    """

    private fun casesCopy(second: Int) = """
        $fetch
        move-result-object v0
        const/16 v1, 0x27
        const/16 v2, $second
        invoke-static {v0, v1, v2}, Lfixture/Lambdas;->read(${settings}II)Z
        move-result v0
        if-eqz v0, :done
    """

    @Test
    fun `586's caseless copy is found at its answer`() {
        assertEquals(4, homeGateAt(home(caselessCopy("pip")), gate(caselessGate), check))
    }

    /** With no cases to compare, a copy reading another setting isn't the gate's. */
    @Test
    fun `a caseless copy asking another setting is refused`() {
        assertEquals(-1, homeGateAt(home(caselessCopy("other")), gate(caselessGate), check))
    }

    @Test
    fun `585's copy with the gate's cases is found at its answer`() {
        assertEquals(5, homeGateAt(home(casesCopy(0x28)), gate(casesGate), check))
    }

    @Test
    fun `a copy with other cases is refused`() {
        assertEquals(-1, homeGateAt(home(casesCopy(0x29)), gate(casesGate), check))
    }

    /** A gate with cases doesn't match a copy that has none. */
    @Test
    fun `a caseless copy of a gate with cases is refused`() {
        assertEquals(-1, homeGateAt(home(caselessCopy("pip")), gate(casesGate), check))
    }

    private val reelData = "Lfixture/ReelData;"
    private val ids = "Lfixture/Ids;"
    private val stepClass = "Lfixture/Step;"

    private val disarm: Method = ImmutableMethod(
        util, "disarm", listOf(ACTIVITY, "Z").map { ImmutableMethodParameter(it, null, null) }, "V",
        AccessFlags.PUBLIC.value, null, null, null,
    )

    /**
     * 590's arming step cut down (arm64 `LX/06sy;->A02`): the reel's data looked up by the video id
     * in its String parameter, the video id read back out of it, and a null read disarming.
     */
    private fun armingStep(onNull: String = "invoke-virtual {p0, p1, v3}, $util->disarm(${ACTIVITY}Z)V", parameters: List<String> =
        listOf(ACTIVITY, "Ljava/lang/String;")) = MutableMethod(
        ImmutableMethod(
            stepClass, "step", parameters.map { ImmutableMethodParameter(it, null, null) }, "V", AccessFlags.PUBLIC.value, null, null,
            ImmutableMethodImplementation(4 + 1 + parameters.size, emptyList(), null, null),
        ),
    ).apply {
        addInstructionsWithLabels(
            0,
            """
                const/4 v3, 0x0
                invoke-static {p2}, $ids->dataOf(Ljava/lang/String;)$reelData
                move-result-object v0
                invoke-static {v0}, $ids->videoId($reelData)Ljava/lang/String;
                move-result-object v1
                if-eqz v1, :off
                return-void
                :off
                $onNull
                return-void
            """.trimIndent(),
        )
    }

    /** #715: the read of the reel's video id whose null disarms, and the step's video id parameter, are found. */
    @Test
    fun `the arming step's video id read is found`() {
        val read = videoIdRead(armingStep(), listOf(disarm))
        assertNotNull(read)
        assertEquals(listOf(3, 1, 1), listOf(read!!.at, read.register, read.parameter))
    }

    @Test
    fun `a read whose null doesn't disarm, or a step with two Strings, is refused`() {
        assertNull("a null that returns", videoIdRead(armingStep(onNull = "nop"), listOf(disarm)))
        assertNull("two String parameters", videoIdRead(armingStep(parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;")), listOf(disarm)))
    }

    /** #715: the step hands its video id over first, and the read goes through the extension into its own register before the null test. */
    @Test
    fun `the arming step asks the extension for a reel with no data`() {
        val step = armingStep()
        val original = step.implementation!!.instructions.toList()
        val classDef = ImmutableClassDef(stepClass, AccessFlags.PUBLIC.value, "Ljava/lang/Object;", null, null, null, null, listOf(step))
        val context = PatchContexts.of(listOf(classDef))
        context.applyArmingVideo(step, videoIdRead(step, listOf(disarm))!!)
        val code = context.mutableClassDefBy(stepClass).methods.single { it.name == "step" }.implementation!!.instructions.toList()
        fun call(index: Int) = ((code[index] as? ReferenceInstruction)?.reference as? MethodReference)?.toString()
        assertEquals("the step's first call", ARMING_FOR, call(0))
        val handOver = code[0] as RegisterRangeInstruction
        assertEquals("the video id parameter handed over", listOf(4 + 1 + 1, 1), listOf(handOver.startRegister, handOver.registerCount))
        assertEquals("Facebook's read", "$ids->videoId($reelData)Ljava/lang/String;", call(4))
        assertEquals("the extension's answer", ARMING_VIDEO, call(6))
        assertEquals("handed the read", 1, (code[6] as FiveRegisterInstruction).registerC)
        assertEquals("its answer back in the read's register", listOf(Opcode.MOVE_RESULT_OBJECT, 1),
            listOf(code[7].opcode, (code[7] as OneRegisterInstruction).registerA))
        assertEquals("Facebook's null test follows", listOf(Opcode.IF_EQZ, 1), listOf(code[8].opcode, (code[8] as OneRegisterInstruction).registerA))
        assertEquals("a null still disarms", "$util->disarm(${ACTIVITY}Z)V", call(branchTarget(code, 8)!!))
        assertEquals("the rest of the step", original.size + 3, code.size)
    }
}
