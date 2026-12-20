/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.patches.facebook.shared.readsMobileConfig
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where Facebook decides to run its camera roll cloud processing, on 582.
 *
 * The processing behind camera roll sharing suggestions looks through the phone's photos and
 * videos, runs models on them and uploads photos, video details and the model output. No local
 * preference gates it: the opt-in on the Camera roll sharing suggestions page is applied on
 * Facebook's server. One static config check, `(FbUserSession)Z` on a renamed class, decides
 * whether it runs: the scheduling app job cancels all its workers when the check says no, and the
 * pipeline's run, the media insights and the photo upload each stop on a no. The pipeline's run
 * keeps its coroutine name (583 moved it into `advancedpro/pipeline/core`) and loads the kept reason
 * `adv_pro_app_job_disabled` next to its one call to the check, which is how the check is found.
 * The hook goes first in the check and answers no. A second path jumps past the check
 * immediately after opt-in. It needs the same guard without changing the opt-in itself.
 *
 * MediaCountUploadAppJob (a kept name) schedules the worker that reports how many photos, videos and
 * motion photos the phone holds. Its first config read is a kill switch whose yes branch cancels
 * that worker's unique work, so the hook passes the read's answer through the extension and a held
 * job takes that branch.
 */
internal const val RUN_PIPELINE = "Lcom/facebook/camerarollprocessor/advancedpro/pipeline/core/PipelineManager\$runPipeline\$2;"
internal const val MEDIA_COUNT_JOB = "Lcom/facebook/camerarollprocessor/appjob/MediaCountUploadAppJob;"
internal const val SCHEDULING_JOB = "Lcom/facebook/camerarollprocessor/advancedpro/appjob/AdvancedProAppJob;"

/** The reason the pipeline's run gives when the processing check says no. */
internal const val PROCESSING_OFF = "adv_pro_app_job_disabled"

/** The unique work name of the media count worker, which the kill switch's branch cancels. */
internal const val MEDIA_COUNT_WORK = "MediaCountUploadWorker"

private const val USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"

private const val CAMERA_ROLL = "$EXTENSION_PACKAGE/misc/CameraRollProcessing;"
internal const val HOLD_PROCESSING = "$CAMERA_ROLL->holdProcessing()Z"
internal const val STOP_MEDIA_COUNT = "$CAMERA_ROLL->stopMediaCount(Z)Z"

/** The method [instruction] calls when it has the processing check's shape, a static `(FbUserSession)Z`. */
private fun sessionCheck(instruction: Instruction): MethodReference? {
    if (instruction.opcode != Opcode.INVOKE_STATIC && instruction.opcode != Opcode.INVOKE_STATIC_RANGE) return null
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    return call.takeIf { it.returnType == "Z" && it.parameterTypes.map(Any::toString) == listOf(USER_SESSION) }
}

/** Every static `(FbUserSession)Z` call in [method], as written. */
internal fun sessionChecks(method: Method): List<MethodReference> =
    method.implementation?.instructions?.mapNotNull(::sessionCheck).orEmpty()

/**
 * The processing check: the one static `(FbUserSession)Z` the pipeline's run calls, in the
 * invokeSuspend of [runPipeline] that names [PROCESSING_OFF]. 584 asks a Redex string table for it
 * (`LX/l2E;->A00`), which [resolve] finds. Null when that isn't exactly one.
 */
internal fun processingCheck(runPipeline: ClassDef, resolve: (MethodReference) -> Method? = { null }): MethodReference? {
    val runs = runPipeline.methods.filter { it.name == "invokeSuspend" && namesString(it, PROCESSING_OFF, resolve) }
    val checks = runs.singleOrNull()?.let(::sessionChecks)?.distinctBy { "${it.definingClass}->${it.name}" }
    return checks?.singleOrNull()
}

/** Whether [method] is the check [call] names, with a body to hook. */
internal fun isProcessingCheck(method: Method, call: MethodReference): Boolean =
    method.definingClass == call.definingClass && method.name == call.name && method.returnType == "Z" &&
        method.parameterTypes.map(Any::toString) == listOf(USER_SESSION) &&
        AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null

private val ENDS = setOf(
    Opcode.RETURN_VOID, Opcode.RETURN, Opcode.RETURN_WIDE, Opcode.RETURN_OBJECT, Opcode.THROW,
    Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH,
)

private val RETURNS = setOf(Opcode.RETURN_VOID, Opcode.RETURN, Opcode.RETURN_WIDE, Opcode.RETURN_OBJECT)

/**
 * The index of the move-result that takes the media count job's kill switch in [method], or null
 * when [method] isn't the job's void run. The switch is the method's first boolean config read.
 * After its move-result, nothing branches or writes the answer before an if-nez on it whose target
 * cancels the unique work named [MEDIA_COUNT_WORK]: a call taking one String that reads a register
 * holding that name, before the method returns. 586 asks a string table for the name
 * (`LX/0AZU;->A00` on arm64) between the read and the test, and its cancel answers the work's
 * operation (`LX/049i;->A0B(String)LX/05LX;`) instead of nothing.
 */
internal fun mediaCountSwitch(method: Method, classOf: (String) -> ClassDef?): Int? {
    if (method.returnType != "V" || method.parameterTypes.isNotEmpty()) return null
    val resolve: (MethodReference) -> Method? = { call -> classOf(call.definingClass)?.let { resolveStatic(it, call) } }
    if (!namesString(method, MEDIA_COUNT_WORK, resolve)) return null
    val code = method.implementation?.instructions?.toList() ?: return null
    val read = code.indexOfFirst { readsMobileConfig(it, "Z", classOf) }
    if (read < 0 || code.getOrNull(read + 1)?.opcode != Opcode.MOVE_RESULT) return null
    val answer = (code[read + 1] as OneRegisterInstruction).registerA
    val test = (read + 2 until code.size).firstOrNull { index ->
        val instruction = code[index]
        instruction is OffsetInstruction || instruction.opcode in ENDS ||
            (instruction.opcode.setsRegister() && (instruction as? OneRegisterInstruction)?.registerA == answer)
    } ?: return null
    if (code[test].opcode != Opcode.IF_NEZ || (code[test] as OneRegisterInstruction).registerA != answer) return null
    val cancel = branchTarget(code, test) ?: return null
    val work = workRegisters(code.subList(0, test), resolve)
    val block = code.drop(cancel).takeWhile { it.opcode !in RETURNS }
    val cancels = block.any { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        call != null && call.parameterTypes.map(Any::toString) == listOf("Ljava/lang/String;") &&
            instruction.callRegisters().any { it in work }
    }
    return if (cancels) read + 1 else null
}

/** The registers [code] leaves holding the string [MEDIA_COUNT_WORK], loaded or answered by a string table. */
private fun workRegisters(code: List<Instruction>, resolve: (MethodReference) -> Method?): Set<Int> {
    val holding = mutableSetOf<Int>()
    for ((index, instruction) in code.withIndex()) {
        val register = (instruction as? OneRegisterInstruction)?.registerA ?: continue
        if (!instruction.opcode.setsRegister()) continue
        val string = ((instruction as? ReferenceInstruction)?.reference as? StringReference)?.string
        val asked = instruction.opcode == Opcode.MOVE_RESULT_OBJECT && index > 0 && tableStringAt(code, index - 1, resolve) == MEDIA_COUNT_WORK
        if (string == MEDIA_COUNT_WORK || asked) holding += register else holding -= register
    }
    return holding
}

/**
 * A fresh opt-in jumps to the instruction setting "run" to true, bypassing the session check.
 * Join the existing disabled path when held. Leave the field and the normal check alone.
 */
internal fun MutableMethod.holdProcessingFirst(pipeline: MutableMethod) {
    val code = pipeline.implementation!!.instructions.toList()
    val read = code.indices.singleOrNull { i ->
        val field = (code[i] as? ReferenceInstruction)?.reference as? FieldReference
        code[i].opcode == Opcode.IGET_BOOLEAN && field?.definingClass == RUN_PIPELINE &&
            field.name == "\$didJustUserOptedIn"
    } ?: throw PatchException("$PATCH: expected the camera roll opt-in read")
    val flag = (code[read] as OneRegisterInstruction).registerA
    val skip = read + 3
    val config = skip + 3
    val run = config + 3
    val disabled = run + 1
    fun literal(i: Int, value: Int) = (code.getOrNull(i) as? NarrowLiteralInstruction)?.narrowLiteral == value
    fun register(i: Int) = (code.getOrNull(i) as? OneRegisterInstruction)?.registerA
    if (code.getOrNull(disabled)?.opcode != Opcode.IF_NEZ ||
        !literal(read + 1, 0) || register(read + 1) != register(disabled) || register(disabled) == flag ||
        code[skip].opcode != Opcode.IF_NEZ || register(skip) != flag || branchTarget(code, skip) != run ||
        sessionCheck(code[config])?.let { isProcessingCheck(this, it) } != true ||
        code[config + 1].opcode != Opcode.MOVE_RESULT || register(config + 1) != flag ||
        code[config + 2].opcode != Opcode.IF_EQZ || register(config + 2) != flag ||
        branchTarget(code, config + 2) != disabled || !literal(run, 1) || register(run) != register(disabled)
    ) throw PatchException("$PATCH: unexpected camera roll opt-in branch")
    pipeline.addInstructions(
        skip,
        """
            if-eqz v$flag, :stock
            invoke-static { }, $HOLD_PROCESSING
            move-result v$flag
            if-nez v$flag, :disabled
            const/4 v$flag, 1
        """,
        ExternalLabel("stock", pipeline.getInstruction(skip)),
        ExternalLabel("disabled", pipeline.getInstruction(disabled)),
    )

    // All scheduled paths share this check.
    requireLocals(PATCH, 1)
    addInstructions(
        0,
        """
            invoke-static { }, $HOLD_PROCESSING
            move-result v0
            if-eqz v0, :check
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("check", getInstruction(0)),
    )
}

/** Passes the media count kill switch's answer, taken by the move-result at [index], through [STOP_MEDIA_COUNT]. */
internal fun MutableMethod.passMediaCountSwitch(index: Int) {
    val answer = (getInstruction(index) as? OneRegisterInstruction)?.takeIf { getInstruction(index).opcode == Opcode.MOVE_RESULT }
        ?.registerA ?: throw PatchException("$PATCH: instruction $index of $definingClass->$name isn't the kill switch's move-result")
    addInstructions(
        index + 1,
        """
            invoke-static/range { v$answer .. v$answer }, $STOP_MEDIA_COUNT
            move-result v$answer
        """,
    )
}
