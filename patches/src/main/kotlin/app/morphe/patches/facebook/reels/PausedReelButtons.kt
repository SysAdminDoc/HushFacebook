/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.returnEarly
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
 *   591 is back to a static the render calls (LX/09nG;->A00), and it hands the drawable to a shared
 *   static that looks the gray up and sets it (LX/04pP;->A16). The color never passes through the
 *   builder there, so the hook goes right after that call and paints the circle over.
 * - The controls build the speaker only when a static check says so (see ReelSoundButton.kt), and the
 *   corner under the side column builds it otherwise. [hideReelSoundButton] hands that check to the
 *   extension's controlsSpeaker before Hide the speaker sees it, and fills the stub that tells the
 *   corner the controls can be told.
 * - The controls' speaker comes in one of two looks, picked by a server flag (589's LX/06d7;->A18,
 *   read 2026-12-07, v55 there). Off, it's the sound toggle's bare icon (style ICON_BUTTON) on the
 *   controls' gray circle, which circleColor clears. On, it's a dark action chip (style
 *   ACTION_CHIP_DARK) drawing its own gray background, so the circle hook never reaches it (#665,
 *   12-04). The style is an enum (589 LX/06CZ;, its names kept in <clinit>) the controls hand the
 *   toggle's constructor (LX/06Cb;-><init>, invoke-direct/range, fifth parameter). [hideSpeakerChip]
 *   hands that argument to the extension's speakerStyle right before the constructor, which swaps
 *   the dark chip for the bare icon while the switch is on. The toggle's other builders (eight more
 *   on 589) are left alone.
 */

internal const val PAUSED_REEL_BUTTONS = "$EXTENSION_PACKAGE/reels/PausedReelButtons;"
internal const val VIDEO_BUTTON_CIRCLE = "$PAUSED_REEL_BUTTONS->circleColor(Landroid/graphics/drawable/GradientDrawable;I)V"
internal const val VIDEO_BUTTON_CIRCLE_PAINTED = "$PAUSED_REEL_BUTTONS->circlePainted(Landroid/graphics/drawable/GradientDrawable;)V"
internal const val VIDEO_SKIP_BUTTONS = "$PAUSED_REEL_BUTTONS->showsSkipButtons(I)Z"
internal const val VIDEO_CONTROLS_SPEAKER = "$PAUSED_REEL_BUTTONS->controlsSpeaker(I)Z"
internal const val CONTROLS_SPEAKER_STUB = "controlsSpeakerHooked"
internal const val VIDEO_SPEAKER_STYLE = "$PAUSED_REEL_BUTTONS->speakerStyle(Ljava/lang/Object;)Ljava/lang/Object;"
/** The sound toggle's style names: the dark chip with its own background, and the bare icon. */
internal const val DARK_CHIP_STYLE = "ACTION_CHIP_DARK"
internal const val ICON_BUTTON_STYLE = "ICON_BUTTON"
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

private fun firstRegister(call: Instruction): Int =
    if (call is RegisterRangeInstruction) call.startRegister else (call as FiveRegisterInstruction).registerC

/**
 * The calls in [method] that leave a circle's color to a shared static, each with the circle's
 * register: the static takes the GradientDrawable first and calls setColor(int) on it, and a
 * setShape(int) on the same drawable follows the call within [SHAPE_WITHIN]. [resolve] finds the static.
 */
internal fun circlesColoredElsewhere(method: Method, resolve: (MethodReference) -> Method?): List<Pair<Int, Int>> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        val call = code[at]
        if (call.opcode != Opcode.INVOKE_STATIC && call.opcode != Opcode.INVOKE_STATIC_RANGE) return@mapNotNull null
        val reference = (call as ReferenceInstruction).reference as MethodReference
        if (reference.returnType != "V" || reference.parameterTypes.firstOrNull()?.toString() != GRADIENT_DRAWABLE) return@mapNotNull null
        val circle = firstRegister(call)
        val shaped = (at + 1..minOf(at + SHAPE_WITHIN, code.size - 1)).any { callsGradient(code[it], "setShape") && firstRegister(code[it]) == circle }
        if (!shaped) return@mapNotNull null
        val setter = resolve(reference) ?: return@mapNotNull null
        val own = parameterRegisters(setter).keys.minOrNull() ?: return@mapNotNull null
        (at to circle).takeIf {
            setter.implementation!!.instructions.any { callsGradient(it, "setColor") && firstRegister(it) == own }
        }
    }
}

private fun circlesColoredElsewhere(method: Method) = circlesColoredElsewhere(method) { call ->
    classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) }
}

private fun drawsCircle(method: Method) = circleColorCalls(method).isNotEmpty() || circlesColoredElsewhere(method).isNotEmpty()

/** The classes of the video controls: those loading [SPEAKER_CONTROLS] with a method that builds a skip. */
private fun videoControls(): List<ClassDef> =
    classDefByStrings(SPEAKER_CONTROLS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .filter { owner -> methodsHolding(owner, REWIND_KEY).any { skipButtonFlag(it) != null } }

/**
 * Hands the skip builder's first flag to the extension at its entry. Refuses unless exactly one method
 * of the video controls builds the skips that way.
 */
internal fun hideSkipButtons() {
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
 * statics answering a GradientDrawable they call (588's and 591's builder).
 */
internal fun buttonCircles(): List<Pair<String, Method>> {
    val controls = videoControls()
    val own = controls.flatMap { owner -> owner.methods.filter(::drawsCircle).map { owner.type to it } }
    val called = controls.flatMap { it.methods }.flatMap { method ->
        method.implementation?.instructions?.toList().orEmpty().mapNotNull { call ->
            if (call.opcode != Opcode.INVOKE_STATIC && call.opcode != Opcode.INVOKE_STATIC_RANGE) return@mapNotNull null
            ((call as ReferenceInstruction).reference as MethodReference).takeIf { it.returnType == GRADIENT_DRAWABLE }
        }
    }.distinctBy { it.toString() }.flatMap { call ->
        classDefByOrNull(call.definingClass)?.takeIf { !it.type.startsWith(EXTENSION_PACKAGE) }?.methods
            ?.filter { isCalledBy(it, call) && drawsCircle(it) }?.map { call.definingClass to it }.orEmpty()
    }
    return (own + called).distinctBy { (type, method) -> type + "->" + method.name + method.parameterTypes.joinToString("") }
}

/**
 * Swaps each circle's setColor for the extension's, or hands the extension the circle right after the
 * shared static that colors it. Refuses when the controls draw no circle.
 */
internal fun hideButtonCircles() {
    val found = buttonCircles()
    if (found.isEmpty()) throw PatchException("$PATCH: the video controls draw no circle behind their buttons")
    for ((owner, holder) in found) {
        val method = mutableClassDefBy(owner).methods.single {
            it.name == holder.name && it.parameterTypes.map(CharSequence::toString) == holder.parameterTypes.map(CharSequence::toString)
        }
        for ((at, circle) in circlesColoredElsewhere(method).asReversed()) {
            method.addInstructions(at + 1, "invoke-static/range { v$circle .. v$circle }, $VIDEO_BUTTON_CIRCLE_PAINTED")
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

/** A sound toggle's constructor call at [call], and the [register] holding its style argument, of [type]. */
internal data class ToggleStyle(val call: Int, val register: Int, val type: String)

/**
 * The constructor calls in [method] on one of [toggles] that take exactly one argument of a type in
 * [styles], with the register holding it.
 */
internal fun toggleStyleArguments(method: Method, toggles: Set<String>, styles: Set<String>): List<ToggleStyle> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        val call = code[at]
        if (call.opcode != Opcode.INVOKE_DIRECT && call.opcode != Opcode.INVOKE_DIRECT_RANGE) return@mapNotNull null
        val reference = (call as ReferenceInstruction).reference as MethodReference
        if (reference.name != "<init>" || reference.definingClass !in toggles) return@mapNotNull null
        val types = reference.parameterTypes.map(CharSequence::toString)
        val place = types.indices.singleOrNull { types[it] in styles } ?: return@mapNotNull null
        // The new instance comes first, then each parameter, a long or double taking two.
        val offset = 1 + types.take(place).sumOf { if (it == "J" || it == "D") 2 else 1 }
        val register = if (call is RegisterRangeInstruction) {
            call.startRegister + offset
        } else {
            val five = call as FiveRegisterInstruction
            listOf(five.registerC, five.registerD, five.registerE, five.registerF, five.registerG)[offset]
        }
        ToggleStyle(at, register, types[place])
    }
}

/** Whether [owner] is the sound toggle's style: an enum whose static initializer names both the dark chip and the bare icon. */
internal fun isToggleStyle(owner: ClassDef): Boolean =
    owner.superclass == "Ljava/lang/Enum;" && owner.methods.any {
        it.name == "<clinit>" && holdsString(it, DARK_CHIP_STYLE) && holdsString(it, ICON_BUTTON_STYLE)
    }

/** The sound toggle's classes: those loading [SOUND_TOGGLE_STRING], outside the extension. */
private fun soundToggles(): Set<String> =
    classDefByStrings(SOUND_TOGGLE_STRING, StringComparisonType.EQUALS)
        .map { it.type }.filterNot { it.startsWith(EXTENSION_PACKAGE) }.toSet()

/** The style types [toggles]' constructors take. */
private fun toggleStyles(toggles: Set<String>): Set<String> =
    toggles.mapNotNull { classDefByOrNull(it) }.flatMap { it.methods }.filter { it.name == "<init>" }
        .flatMap { it.parameterTypes.map(CharSequence::toString) }.toSet()
        .filter { type -> type.startsWith("L") && classDefByOrNull(type)?.let(::isToggleStyle) == true }.toSet()

/** The video controls' methods building the sound toggle with a style, each with its owner. */
internal fun speakerChips(): List<Pair<String, Method>> {
    val toggles = soundToggles()
    val styles = toggleStyles(toggles)
    if (styles.isEmpty()) return emptyList()
    return videoControls().flatMap { owner ->
        owner.methods.filter { toggleStyleArguments(it, toggles, styles).isNotEmpty() }.map { owner.type to it }
    }
}

/**
 * Hands the style of each sound toggle the video controls build to the extension right before its
 * constructor, cast back to the style's type. Refuses when the controls build none, or a style sits
 * in a register a check-cast can't take.
 */
internal fun hideSpeakerChip() {
    val found = speakerChips()
    if (found.isEmpty()) throw PatchException("$PATCH: the video controls build no sound toggle with a style")
    val toggles = soundToggles()
    val styles = toggleStyles(toggles)
    // Every build is read and checked before any of them changes.
    val builds = found.map { (owner, holder) ->
        val method = mutableClassDefBy(owner).findMutableMethodOf(holder)
        val calls = toggleStyleArguments(method, toggles, styles)
        calls.firstOrNull { it.register > 0xFF }?.let {
            throw PatchException("$PATCH: ${holder.definingClass}->${holder.name} hands the sound toggle its style in v${it.register}, past what a check-cast takes")
        }
        method to calls
    }
    for ((method, calls) in builds) {
        for (call in calls.asReversed()) {
            method.addInstructionsAtControlFlowLabel(
                call.call,
                """
                    invoke-static/range { v${call.register} .. v${call.register} }, $VIDEO_SPEAKER_STYLE
                    move-result-object v${call.register}
                    check-cast v${call.register}, ${call.type}
                """,
            )
        }
    }
}

/** Fills the extension's stub saying the controls' speaker check is hooked on this build. */
internal fun markControlsSpeakerHooked() {
    val stub = mutableClassDefBy(PAUSED_REEL_BUTTONS).methods.singleOrNull {
        it.name == CONTROLS_SPEAKER_STUB && it.returnType == "Z" && it.parameterTypes.isEmpty() &&
            AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: throw PatchException("$PAUSED_REEL_BUTTONS has no static Z $CONTROLS_SPEAKER_STUB()")
    stub.returnEarly(true)
}
