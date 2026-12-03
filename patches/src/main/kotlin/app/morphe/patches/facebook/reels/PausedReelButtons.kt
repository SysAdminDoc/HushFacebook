/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.search.branchTarget
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * The buttons over a paused reel or Watch video (#665), read from 588 (arm64, armv7, the Android 9
 * build) and 589, 2026-12-03. The obfuscated names are arm64 588's, for reviewers; the code never
 * writes one down.
 *
 * - The video controls (LX/08n7;, the class loading "FbShortsVideoControlComponent") build each
 *   skip (5 or 10 seconds) in one static builder (A0G(Drawable, ..., I ms, Z, Z, Z forward)), called once for
 *   rewind and once for forward, which loads "rewind_component_transition_key" and
 *   "fast_forward_component_transition_key". Its first two flags are checked with if-eqz straight
 *   into a const/4 0 and return-object: no skip. The render takes that null as no button. So the hook
 *   hands the first such flag to the extension at the builder's entry (Redex reuses parameter
 *   registers later on, so it's read before anything else runs) and puts its answer back.
 * - The gray circle behind the play button, the skips and the controls' speaker is a GradientDrawable
 *   the render builds twice (memoized under two keys): setColor with a theme gray, then setShape oval.
 *   588 builds it in a static the render calls (LX/09IA;->A00(FbUserSession, ...)GradientDrawable),
 *   589 inline in the render (LX/06d7;->A18). Either way the setColor that a setShape follows within a
 *   few instructions is swapped for the extension's circleColor with the same registers, which sets
 *   Facebook's color or clear. 588's builder has two other callers, which draw the same circle.
 * - The controls build the speaker only when a static check says so (see ReelSoundButton.kt), and the
 *   corner under the side column builds it otherwise. [hideReelSoundButton] hands that check to the
 *   extension's controlsSpeaker before Hide the speaker sees it, and fills the stub that tells the
 *   corner the controls can be told.
 */

internal const val PAUSED_REEL_BUTTONS = "$EXTENSION_PACKAGE/reels/PausedReelButtons;"
internal const val VIDEO_BUTTON_CIRCLE = "$PAUSED_REEL_BUTTONS->circleColor(Landroid/graphics/drawable/GradientDrawable;I)V"
internal const val VIDEO_SKIP_BUTTONS = "$PAUSED_REEL_BUTTONS->showsSkipButtons(I)Z"
internal const val VIDEO_CONTROLS_SPEAKER = "$PAUSED_REEL_BUTTONS->controlsSpeaker(I)Z"
internal const val CONTROLS_SPEAKER_STUB = "controlsSpeakerHooked"
internal const val REWIND_KEY = "rewind_component_transition_key"
internal const val FORWARD_KEY = "fast_forward_component_transition_key"
private const val GRADIENT_DRAWABLE = "Landroid/graphics/drawable/GradientDrawable;"

/** How far after a circle's setColor its setShape may come (589 moves the drawable between them). */
private const val SHAPE_WITHIN = 4

private const val PATCH = "Clean up Reels"

/** The first register of [method]'s parameters, and each parameter register's type. */
private fun parameterRegisters(method: Method): Map<Int, String> {
    val code = method.implementation ?: return emptyMap()
    val types = method.parameterTypes.map(CharSequence::toString)
    val total = types.sumOf { if (it == "J" || it == "D") 2 else 1 } + if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
    var register = code.registerCount - total + if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
    return buildMap {
        for (type in types) {
            put(register, type)
            register += if (type == "J" || type == "D") 2 else 1
        }
    }
}

/**
 * The parameter register of [method] holding the skip builder's first flag: a Z parameter checked with
 * if-eqz into a return of null, before any other branch on a parameter. Null when [method] isn't the
 * skip builder: not static, missing either skip key, or no such check.
 */
internal fun skipButtonFlag(method: Method): Int? {
    if (!AccessFlags.STATIC.isSet(method.accessFlags)) return null
    if (!holdsString(method, REWIND_KEY) || !holdsString(method, FORWARD_KEY)) return null
    val code = method.implementation?.instructions?.toList() ?: return null
    val parameters = parameterRegisters(method)
    val check = code.indices.firstOrNull { at ->
        code[at].opcode == Opcode.IF_EQZ && (code[at] as OneRegisterInstruction).registerA in parameters
    } ?: return null
    val register = (code[check] as OneRegisterInstruction).registerA
    if (parameters[register] != "Z") return null
    val target = branchTarget(code, check) ?: return null
    if (!returnsNullAt(code, target)) return null
    // Read at the entry: nothing may branch back there.
    if (0 in branchTargets(code)) return null
    return register
}

/** Whether [call] is a virtual call on a GradientDrawable named [name] taking one int. */
private fun callsGradient(call: Instruction, name: String): Boolean {
    if (call.opcode != Opcode.INVOKE_VIRTUAL && call.opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val reference = (call as ReferenceInstruction).reference as MethodReference
    return reference.definingClass == GRADIENT_DRAWABLE && reference.name == name &&
        reference.parameterTypes.map(CharSequence::toString) == listOf("I") && reference.returnType == "V"
}

/** The setColor(int) calls in [method] that a setShape(int) on a GradientDrawable follows within [SHAPE_WITHIN]. */
internal fun circleColorCalls(method: Method): List<Int> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.filter { at ->
        callsGradient(code[at], "setColor") &&
            (at + 1..minOf(at + SHAPE_WITHIN, code.size - 1)).any { callsGradient(code[it], "setShape") }
    }
}

/** The classes of the video controls: those loading [SPEAKER_CONTROLS] with a method that builds a skip. */
private fun BytecodePatchContext.videoControls(): List<ClassDef> =
    classDefByStrings(SPEAKER_CONTROLS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .filter { owner -> methodsHolding(owner, REWIND_KEY).any { skipButtonFlag(it) != null } }

/**
 * Hands the skip builder's first flag to the extension at its entry. Refuses unless exactly one method
 * of the video controls builds the skips that way.
 */
internal fun BytecodePatchContext.hideSkipButtons() {
    val found = videoControls().flatMap { owner -> methodsHolding(owner, REWIND_KEY).filter { skipButtonFlag(it) != null }.map { owner.type to it } }
    val (owner, holder) = found.singleOrNull()
        ?: throw PatchException("$PATCH: expected one builder of the rewind and forward buttons, found ${found.size}")
    val method = mutableClassDefBy(owner).methods.single {
        it.name == holder.name && it.parameterTypes.map(CharSequence::toString) == holder.parameterTypes.map(CharSequence::toString)
    }
    val flag = skipButtonFlag(method) ?: throw PatchException("$PATCH: $owner->${holder.name} lost its skip flag before it was hooked")
    method.addInstructions(
        0,
        """
            invoke-static/range { v$flag .. v$flag }, $VIDEO_SKIP_BUTTONS
            move-result v$flag
        """,
    )
}

/**
 * The methods drawing the controls' gray circle: the controls' own (589 builds it inline) and the
 * statics answering a GradientDrawable they call (588's builder), each with the setColor calls to swap.
 */
internal fun BytecodePatchContext.buttonCircles(): List<Pair<String, Method>> {
    val controls = videoControls()
    val own = controls.flatMap { owner -> owner.methods.filter { circleColorCalls(it).isNotEmpty() }.map { owner.type to it } }
    val called = controls.flatMap { it.methods }.flatMap { method ->
        method.implementation?.instructions?.toList().orEmpty().mapNotNull { call ->
            if (call.opcode != Opcode.INVOKE_STATIC && call.opcode != Opcode.INVOKE_STATIC_RANGE) return@mapNotNull null
            ((call as ReferenceInstruction).reference as MethodReference).takeIf { it.returnType == GRADIENT_DRAWABLE }
        }
    }.distinctBy { it.toString() }.flatMap { call ->
        classDefByOrNull(call.definingClass)?.takeIf { !it.type.startsWith(EXTENSION_PACKAGE) }?.methods
            ?.filter { isCalledBy(it, call) && circleColorCalls(it).isNotEmpty() }?.map { call.definingClass to it }.orEmpty()
    }
    return (own + called).distinctBy { (type, method) -> type + "->" + method.name + method.parameterTypes.joinToString("") }
}

/** Swaps each circle's setColor for the extension's. Refuses when the controls draw no circle. */
internal fun BytecodePatchContext.hideButtonCircles() {
    val found = buttonCircles()
    if (found.isEmpty()) throw PatchException("$PATCH: the video controls draw no circle behind their buttons")
    for ((owner, holder) in found) {
        val method = mutableClassDefBy(owner).methods.single {
            it.name == holder.name && it.parameterTypes.map(CharSequence::toString) == holder.parameterTypes.map(CharSequence::toString)
        }
        val code = method.implementation!!.instructions.toList()
        for (at in circleColorCalls(method)) {
            val call = code[at]
            val smali = if (call is RegisterRangeInstruction) {
                "invoke-static/range { v${call.startRegister} .. v${call.startRegister + 1} }, $VIDEO_BUTTON_CIRCLE"
            } else {
                val registers = call as FiveRegisterInstruction
                "invoke-static { v${registers.registerC}, v${registers.registerD} }, $VIDEO_BUTTON_CIRCLE"
            }
            method.replaceInstruction(at, smali)
        }
    }
}

/** Fills the extension's stub saying the controls' speaker check is hooked on this build. */
internal fun BytecodePatchContext.markControlsSpeakerHooked() {
    val stub = mutableClassDefBy(PAUSED_REEL_BUTTONS).methods.singleOrNull {
        it.name == CONTROLS_SPEAKER_STUB && it.returnType == "Z" && it.parameterTypes.isEmpty() &&
            AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: throw PatchException("$PAUSED_REEL_BUTTONS has no static Z $CONTROLS_SPEAKER_STUB()")
    stub.addInstructions(
        0,
        """
            const/4 v0, 0x1
            return v0
        """,
    )
}
