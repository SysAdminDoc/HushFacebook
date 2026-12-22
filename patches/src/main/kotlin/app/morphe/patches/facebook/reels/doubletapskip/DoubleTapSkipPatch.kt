/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.doubletapskip

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.playerControlsPatch
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.reels.doubletap.GESTURE_LISTENER
import app.morphe.patches.facebook.reels.doubletap.GESTURE_REACTION
import app.morphe.patches.facebook.reels.doubletap.isGestureReactionComponent
import app.morphe.patches.facebook.reels.doubletap.mountedView
import app.morphe.patches.facebook.reels.doubletap.typesMadeBy
import app.morphe.patches.facebook.shared.MOBILE_CONFIG
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import java.util.EnumSet

/*
 * Facebook's own double-tap skip on reels and videos, read from 584 (#225, 2026-10-24). The
 * obfuscated names here are for reviewers; the code never writes one down.
 *
 * The gesture view over a reel or video player (GestureReactionComponent's view, see
 * TurnOffDoubleTapLikePatch) hands each double tap to the player's interceptor before its heart
 * and like. One interceptor is a Kotlin lambda whose captured values keep their names:
 * $edgeWidthPercent, $skipDuration and $videoDurationInMs among them (584 LX/8ab;). Its
 * invoke(Object, Object) takes the MotionEvent and the view. A double tap on the left or right
 * edgeWidthPercent of the view, on a player that isn't an ad, asks one MobileConfig flag:
 *
 *     const-wide vId, <flag>
 *     check-cast vConfig, MobileConfigUnsafeContext
 *     invoke-interface {vConfig, vId, vId+1}, MobileConfigUnsafeContext->B61(J)Z
 *     move-result vOn
 *     if-eqz vOn, :not_handled
 *
 * With it on, the lambda seeks back on the left and forward on the right by skipDuration, shows
 * the player's skip overlay and takes the tap, so no heart or like follows. The component that
 * builds the lambda reads the same flag to pick the skip and the edge: 10 seconds on a video of 30
 * seconds or more and 5 on a shorter one, and an edge of a fifth of the player unless another
 * MobileConfig value gives one (584 LX/8bK;->A0l). One more player builder reads it too (584
 * LX/8XQ;->A00). Most accounts don't get the flag, so a double tap on the edge likes the video.
 *
 * The patch takes the flag's id from the lambda's one read, finds every read of that id in the
 * classes naming MobileConfigUnsafeContext, and hands each answer to the extension, which says yes
 * while the switch is on. Every load of the id there has to be a read the patch knows, and at
 * least one has to sit outside the lambda, or it refuses before it changes anything.
 *
 * The edge (#648, read from 588 on 2026-11-30): the lambda's invoke reads $edgeWidthPercent once
 * (588 arm64 LX/09In;). Its builder (LX/08n7;->A1B, FbShortsVideoControlComponent) sets it from a
 * MobileConfig double over 100, held to half, or a fifth when that reads 0 or less. On the S22 the
 * account's value made it under a sixth: a double tap 40 pixels in from either side of a 1080 wide
 * reel skipped, 140 in from the left or 180 in from the right went on to the like. On the right that
 * strip sits under the like, comment and share buttons, so a report's Reels tab only ever skipped
 * back. The patch hands that read to the extension's edge(F)F, which widens a narrower edge to a
 * third while the switch is on. When the read can't be found, it warns and the skip keeps
 * Facebook's edge.
 *
 * The skip seconds (#476, read from 587 on 2026-11-14): the lambda's invoke checks the view it's
 * handed against one type with instance-of, the player's gesture view (587 arm64 LX/0CXf;, armv7
 * LX/0CX8;, a FrameLayout), and keeps it in a static WeakReference for the overlay. That view holds
 * one TextView, the "+5s" or "-10s" label. The overlay's lambda arm (587 LX/0On1;->invoke, a merged
 * lambda) reads the label, makes it the first time (setVisibility(GONE), addView, then stores it),
 * sets its text, places it and calls setVisibility(VISIBLE) before the scale animation and the hide
 * 500 ms later. The gesture view's unbind writes null there and shows nothing. The patch swaps each
 * setVisibility on the label, from its read of the field to the next write of that register, for
 * the extension's label(View, int), which passes Facebook's visibility through unless the switch is
 * on. When the label can't be found, it warns and the skip still works.
 *
 * 591 (read 2026-12-22) has none of it: no lambda, no flag, no overlay. Its gesture view still asks an
 * interceptor before the heart and the like, but the only one it's given always says no (arm64
 * LX/09nd;->invoke). So there the extension does the whole skip. The view's gesture listener
 * (LX/0AGx;->onDoubleTap) reads the interceptor, and with none or a no goes on to the heart:
 *
 *     iget-object vAsk, vView, <the view's interceptor>
 *     if-eqz vAsk, :not_taken
 *     invoke-static {pEvent, vView, vAsk}, <asks it and unboxes the answer>
 *     move-result vTaken
 *     if-eqz vTaken, :not_taken
 *     <notes when, for the taps that follow>
 *     return true
 *     :not_taken
 *
 * The patch puts the extension's takes(View, MotionEvent)Z at :not_taken, and a yes goes to the code
 * after the interceptor's yes. The extension finds the player under the view and seeks it with what
 * Tap to play's player controls bring ([playerControlsPatch]).
 *
 * That note of the time is what makes Facebook drop single taps and long presses at the sides for the
 * next second, but it doesn't hold for ours: both of the listener's single-tap calls ask one static of
 * the view (LX/0A8m;->A08), which counts only the outer quarter on each side, and the component's
 * unmount (LX/09nU;->A0x) puts the time back to 0 whenever the reel is drawn again. A third quick tap
 * paused the reel on a phone, 3 of 3. So the extension's holds(View, MotionEvent)Z answers that static
 * first, from the time and the player it kept itself, and Facebook's own check follows a no.
 */

internal const val SKIP_PATCH = "Double tap to skip"

internal const val SKIP_FLAG_CALL = "$EXTENSION_PACKAGE/reels/DoubleTapSkip;->flag(Z)Z"

private const val OBJECT = "Ljava/lang/Object;"

/** Captured values of the double-tap skip lambda, by name and type. Kotlin keeps these names. */
internal val SKIP_FIELDS = mapOf("\$edgeWidthPercent" to "F", "\$skipDuration" to "I", "\$videoDurationInMs" to "J")

/** The most instructions from the id's load to the read taking it: the config's cast between them. */
private const val READ_REACH = 3

private val WIDE_CONSTS = EnumSet.of(Opcode.CONST_WIDE, Opcode.CONST_WIDE_32, Opcode.CONST_WIDE_16, Opcode.CONST_WIDE_HIGH16)

private fun refuse(detail: String): Nothing = throw PatchException("$SKIP_PATCH: $detail")

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.wideLiteral(): Long? = if (opcode in WIDE_CONSTS) (this as WideLiteralInstruction).wideLiteral else null

/** The registers a call passes, in order. */
private fun Instruction.registers(): List<Int> = when (this) {
    is RegisterRangeInstruction -> (startRegister until startRegister + registerCount).toList()
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    else -> emptyList()
}

/** The lambda's invoke: invoke(Object, Object)Object with code that casts its first argument to a MotionEvent. */
internal fun skipInvoke(classDef: ClassDef): Method? = classDef.methods.singleOrNull {
    it.name == "invoke" && it.returnType == OBJECT && it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT, OBJECT) &&
        it.code().any { instruction ->
            instruction.opcode == Opcode.CHECK_CAST &&
                ((instruction as ReferenceInstruction).reference as TypeReference).type == MOTION_EVENT
        }
}

/** Whether [classDef] is the double-tap skip lambda: it holds [SKIP_FIELDS] and a [skipInvoke]. */
internal fun isDoubleTapSkip(classDef: ClassDef): Boolean =
    SKIP_FIELDS.all { (name, type) -> classDef.fields.any { it.name == name && it.type == type } } && skipInvoke(classDef) != null

/** One read of a MobileConfig flag: where its id loads and where the answer lands. */
internal class FlagRead(val method: Method, val load: Int, val result: Int, val register: Int)

/**
 * The read that takes the id [code] loads at [load]: a MobileConfig read answering a boolean
 * within [READ_REACH] instructions, passing that id's register pair last, its move-result right
 * after. Null when there's none.
 */
private fun readAt(method: Method, code: List<Instruction>, load: Int): FlagRead? {
    val id = (code[load] as OneRegisterInstruction).registerA
    val ask = (load + 1..minOf(load + READ_REACH, code.size - 2)).firstOrNull { readsMobileConfig(code[it], "Z") } ?: return null
    if (code[ask].registers().takeLast(2) != listOf(id, id + 1)) return null
    val result = code[ask + 1]
    if (result.opcode != Opcode.MOVE_RESULT) return null
    return FlagRead(method, load, ask + 1, (result as OneRegisterInstruction).registerA)
}

/** Where [method] loads [flag]. Read in one pass with nothing copied: every MobileConfig reader is asked (#216). */
internal fun loadsOf(method: Method, flag: Long): List<Int> {
    val loads = mutableListOf<Int>()
    method.implementation?.instructions?.forEachIndexed { at, instruction ->
        if (instruction.opcode in WIDE_CONSTS && (instruction as WideLiteralInstruction).wideLiteral == flag) loads += at
    }
    return loads
}

/** [method]'s reads of [flag], or a refusal when one of its loads of [flag] isn't a read the patch knows. */
internal fun readsOf(method: Method, flag: Long): List<FlagRead> {
    val loads = loadsOf(method, flag)
    if (loads.isEmpty()) return emptyList()
    val code = method.code()
    return loads.map { load ->
        readAt(method, code, load) ?: refuse("${method.definingClass}->${method.name} loads the skip flag at $load without reading it")
    }
}

/** The skip flag's id: what the lambda's one MobileConfig boolean read asks. */
internal fun skipFlag(lambda: ClassDef): Long {
    val invoke = skipInvoke(lambda) ?: refuse("${lambda.type} has no invoke taking a MotionEvent")
    val code = invoke.code()
    val reads = code.indices.mapNotNull { at -> if (code[at].wideLiteral() != null) readAt(invoke, code, at) else null }
    val read = reads.singleOrNull() ?: refuse("expected one MobileConfig read in ${lambda.type}->invoke, found ${reads.size}")
    return code[read.load].wideLiteral()!!
}

/** Facebook's double-tap skip lambda, or null on a build without one. More than one is refused. */
internal fun findSkipLambda(): ClassDef? {
    val lambdas = mutableListOf<ClassDef>()
    classDefForEachReferencing(names = SKIP_FIELDS.keys) { classDef ->
        if (!classDef.type.startsWith(EXTENSION_CLASSES) && isDoubleTapSkip(classDef)) lambdas += classDef
    }
    if (lambdas.size > 1) {
        refuse("expected one lambda holding ${SKIP_FIELDS.keys.joinToString()}, found ${lambdas.joinToString { it.type }}")
    }
    return lambdas.singleOrNull()
}

/** Every read of the skip flag, [lambda]'s first, found before anything changes. */
internal fun findSkipFlagReads(lambda: ClassDef): List<FlagRead> {
    val flag = skipFlag(lambda)

    val reads = mutableListOf<FlagRead>()
    classDefForEachReferencing(types = listOf(MOBILE_CONFIG)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.forEach { method -> reads += readsOf(method, flag) }
    }
    val inLambda = reads.count { it.method.definingClass == lambda.type }
    if (inLambda != 1) refuse("expected the skip flag read once in ${lambda.type}, found $inLambda")
    if (reads.size < 2) refuse("only ${lambda.type} reads the skip flag, so no player would set up its skip")
    return reads.sortedBy { if (it.method.definingClass == lambda.type) 0 else 1 }
}

/** Hands each read's answer to the extension, the later ones in a method first so the earlier indices still hold. */
internal fun askAfterSkipFlagReads(reads: List<FlagRead>) {
    for (read in reads.sortedByDescending { it.result }) {
        mutableClassDefBy(read.method.definingClass).findMutableMethodOf(read.method).addInstructions(
            read.result + 1,
            """
                invoke-static/range { v${read.register} .. v${read.register} }, $SKIP_FLAG_CALL
                move-result v${read.register}
            """,
        )
    }
}

internal const val SKIP_EDGE_CALL = "$EXTENSION_PACKAGE/reels/DoubleTapSkip;->edge(F)F"

private const val EDGE_FIELD = "\$edgeWidthPercent"

/** Where [invoke], the lambda's, reads its [EDGE_FIELD]: its one iget of it, or a refusal. */
internal fun edgeRead(invoke: Method): Int {
    val code = invoke.code()
    val reads = code.indices.filter { at ->
        val field = (code[at] as? ReferenceInstruction)?.reference as? FieldReference
        code[at].opcode == Opcode.IGET && field != null && field.definingClass == invoke.definingClass &&
            field.name == EDGE_FIELD && field.type == "F"
    }
    return reads.singleOrNull() ?: refuse("expected one read of $EDGE_FIELD in ${invoke.definingClass}->invoke, found ${reads.size}")
}

/** Hands the edge [invoke] reads at [at] to the extension, into the same register, before anything uses it. */
internal fun askAfterEdgeRead(invoke: Method, at: Int) {
    val register = (invoke.code()[at] as TwoRegisterInstruction).registerA
    mutableClassDefBy(invoke.definingClass).findMutableMethodOf(invoke).addInstructions(
        at + 1,
        """
            invoke-static/range { v$register .. v$register }, $SKIP_EDGE_CALL
            move-result v$register
        """,
    )
}

internal const val SKIP_LABEL_CALL = "$EXTENSION_PACKAGE/reels/DoubleTapSkip;->label(Landroid/view/View;I)V"

private const val VIEW = "Landroid/view/View;"

private const val TEXT_VIEW = "Landroid/widget/TextView;"

/** One setVisibility on the skip label: where it is and the registers it passes, label first. */
internal class LabelShow(val method: Method, val index: Int, val registers: List<Int>, val range: Boolean)

private fun Instruction.isField(field: FieldReference): Boolean {
    val reference = (this as? ReferenceInstruction)?.reference as? FieldReference ?: return false
    return reference.definingClass == field.definingClass && reference.name == field.name && reference.type == field.type
}

/** A View.setVisibility(int) call, named through View or TextView. */
private fun Instruction.isSetVisibility(): Boolean {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val call = (this as ReferenceInstruction).reference as? MethodReference ?: return false
    return call.name == "setVisibility" && call.returnType == "V" && call.definingClass in setOf(VIEW, TEXT_VIEW) &&
        call.parameterTypes.map(CharSequence::toString) == listOf("I")
}

/** Whether this puts something new in [register]. Making the label (new-instance TextView) doesn't count. */
private fun Instruction.writes(register: Int): Boolean {
    if (!opcode.setsRegister() || this !is OneRegisterInstruction) return false
    if (registerA != register && !(opcode.setsWideRegister() && registerA + 1 == register)) return false
    return !(opcode == Opcode.NEW_INSTANCE && ((this as ReferenceInstruction).reference as TypeReference).type == TEXT_VIEW)
}

/** The most instructions from a read of the gesture view's field to the cast to the label's helper. */
private const val HELPER_REACH = 3

private fun ClassDef.textViews() = fields.filter { it.type == TEXT_VIEW && !AccessFlags.STATIC.isSet(it.accessFlags) }

/**
 * The classes keeping the label for [gestureView] where it keeps none itself: each type cast within
 * [HELPER_REACH] of a read of one of the gesture view's fields that has one TextView of its own.
 * 589 makes the label on a helper the gesture view holds behind a Lazy (arm64 LX/0A2J;, read as
 * `iget-object LX/09jL;->A0x`, `getValue()`, `check-cast LX/0A2J;` in the overlay arm LX/0AS1;->invoke).
 */
private fun labelHelpers(gestureView: String): List<ClassDef> {
    val cast = mutableSetOf<String>()
    classDefForEachReferencing(types = listOf(gestureView)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.forEach { method ->
            val code = method.code()
            code.forEachIndexed { at, instruction ->
                val read = (instruction as? ReferenceInstruction)?.reference as? FieldReference
                if (instruction.opcode != Opcode.IGET_OBJECT || read?.definingClass != gestureView) return@forEachIndexed
                code.subList(at + 1, minOf(code.size, at + 1 + HELPER_REACH)).filter { it.opcode == Opcode.CHECK_CAST }
                    .mapTo(cast) { ((it as ReferenceInstruction).reference as TypeReference).type }
            }
        }
    }
    return cast.filter { it != gestureView }.mapNotNull { classDefByOrNull(it) }.filter { it.textViews().size == 1 }
}

/**
 * The skip label: the one TextView field of the one type [invoke] (the lambda's) checks with
 * instance-of, the player's gesture view, or of the one helper keeping it for that view ([labelHelpers]).
 */
internal fun skipLabelField(invoke: Method): FieldReference {
    val types = invoke.code().filter { it.opcode == Opcode.INSTANCE_OF }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }.distinct()
    val view = types.singleOrNull()
        ?: refuse("expected one instance-of in ${invoke.definingClass}->invoke, found ${types.ifEmpty { listOf("none") }.joinToString()}")
    val gestureView = classDefByOrNull(view) ?: refuse("$view, the skip lambda's view, isn't in the app")
    val labels = gestureView.textViews()
    if (labels.isNotEmpty()) return labels.singleOrNull() ?: refuse("expected one TextView in $view, found ${labels.size}")
    val helpers = labelHelpers(view)
    return helpers.singleOrNull()?.textViews()?.single()
        ?: refuse("expected one TextView in $view or one helper keeping it, found ${helpers.size} helpers")
}

/**
 * The setVisibility calls on [label] in [method]: for each write of the field, from the read of
 * the field into the same register (when there's one) and from the write itself, to the next
 * instruction that puts something else there, can't fall through or ends the method.
 *
 * Walking from the write too covers a read that's null-checked first: 588's Android 9 build
 * (`LX/0p28;->invoke`) reads the label, makes one into the same register when it's null (which
 * ends the walk from the read), stores it, and only shows it after the store.
 */
internal fun labelShowsIn(method: Method, label: FieldReference): List<LabelShow> {
    val code = method.code()
    val shows = mutableListOf<LabelShow>()
    code.forEachIndexed { put, instruction ->
        if (instruction.opcode != Opcode.IPUT_OBJECT || !instruction.isField(label)) return@forEachIndexed
        val view = (instruction as TwoRegisterInstruction).registerA
        val read = (put - 1 downTo 0).firstOrNull {
            code[it].opcode == Opcode.IGET_OBJECT && code[it].isField(label) && (code[it] as OneRegisterInstruction).registerA == view
        }
        for (start in listOfNotNull(read, put)) {
            for (at in start + 1 until code.size) {
                val next = code[at]
                if (next.isSetVisibility() && next.registers().firstOrNull() == view) {
                    shows += LabelShow(method, at, next.registers(), next.opcode == Opcode.INVOKE_VIRTUAL_RANGE)
                }
                if (!next.opcode.canContinue() || next.writes(view)) break
            }
        }
    }
    return shows.distinctBy { it.index }
}

/** Every setVisibility on the skip label outside the extension, found before anything changes. */
internal fun findSkipLabelShows(invoke: Method): List<LabelShow> {
    val label = skipLabelField(invoke)
    val shows = mutableListOf<LabelShow>()
    classDefForEachReferencing(types = listOf(label.definingClass)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.forEach { method -> shows += labelShowsIn(method, label) }
    }
    if (shows.isEmpty()) refuse("nothing shows ${label.definingClass}'s TextView")
    return shows
}

/** Hands each setVisibility on the label to the extension. Same size, so no index moves. */
internal fun askBeforeShowingSkipLabel(shows: List<LabelShow>) {
    for (show in shows) {
        val (view, visibility) = show.registers
        val call = if (show.range) "invoke-static/range { v$view .. v$visibility }, $SKIP_LABEL_CALL"
        else "invoke-static { v$view, v$visibility }, $SKIP_LABEL_CALL"
        mutableClassDefBy(show.method.definingClass).findMutableMethodOf(show.method).replaceInstruction(show.index, call)
    }
}

internal const val SKIP_TAKES_CALL = "$EXTENSION_PACKAGE/reels/DoubleTapSkip;->takes($VIEW$MOTION_EVENT)Z"

/**
 * Where [method], the gesture listener's onDoubleTap, goes on when no interceptor took the tap
 * ([insertAt]), where it goes when one did ([taken]), and the register holding the gesture [view].
 */
internal class OwnSkip(val method: Method, val insertAt: Int, val taken: Int, val view: Int)

/** Whether [type] is Kotlin's function of two arguments, whatever Redex calls it: an interface with invoke(Object, Object)Object. */
internal fun isTwoArgumentFunction(type: ClassDef?): Boolean = type != null && AccessFlags.INTERFACE.isSet(type.accessFlags) &&
    type.methods.any {
        it.name == "invoke" && it.returnType == OBJECT && it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT, OBJECT)
    }

/**
 * The [OwnSkip] in [doubleTap], an onDoubleTap of the gesture view [view]: it reads one of the view's
 * fields holding a function ([isFunction]), a null check and the check of its answer both leave for the
 * same place, and what's between the second check and there returns true. Null unless there's exactly
 * one, with the view and all that the way out reads still in their registers where the two checks meet.
 */
internal fun ownSkip(doubleTap: Method, view: String, isFunction: (String) -> Boolean): OwnSkip? {
    val flow = ControlFlow.of(doubleTap)
    val code = flow.instructions
    // The first instruction from [from] on that can go anywhere but the next one.
    fun leaves(from: Int): Int? = (from until code.size).firstOrNull { flow.normal[it] != listOf(it + 1) }
    fun skipsTo(branch: Int): Int? = if (code[branch].opcode != Opcode.IF_EQZ) null else flow.normal[branch].singleOrNull { it != branch + 1 }
    fun same(register: Int, at: Int, other: Int) =
        doubleTap.writersReaching(at, register).toSet() == doubleTap.writersReaching(other, register).toSet()

    val liveness by lazy { RegisterLiveness.of(doubleTap) }
    return code.indices.mapNotNull { read ->
        val field = (code[read] as? ReferenceInstruction)?.reference as? FieldReference
        if (code[read].opcode != Opcode.IGET_OBJECT || field?.definingClass != view || !isFunction(field.type)) return@mapNotNull null
        val interceptor = (code[read] as TwoRegisterInstruction).registerA
        val missing = leaves(read + 1) ?: return@mapNotNull null
        val on = skipsTo(missing) ?: return@mapNotNull null
        if ((code[missing] as OneRegisterInstruction).registerA != interceptor) return@mapNotNull null
        val declined = leaves(missing + 1) ?: return@mapNotNull null
        val asked = code.subList(missing + 1, declined).any {
            (it as? ReferenceInstruction)?.reference is MethodReference && interceptor in it.namedRegisters()
        }
        if (!asked || skipsTo(declined) != on) return@mapNotNull null
        val taken = declined + 1
        val answer = leaves(taken)?.takeIf { code[it].opcode == Opcode.RETURN } ?: return@mapNotNull null
        val yes = doubleTap.writersReaching(answer, (code[answer] as OneRegisterInstruction).registerA)
        if (yes.isEmpty() || !yes.all { it >= 0 && (code[it] as? NarrowLiteralInstruction)?.narrowLiteral == 1 }) return@mapNotNull null
        val holder = (code[read] as TwoRegisterInstruction).registerB
        if (!same(holder, on, read) || !liveness.liveInto(taken).all { same(it, on, taken) }) return@mapNotNull null
        OwnSkip(doubleTap, on, taken, holder)
    }.singleOrNull()
}

/** The [ownSkip] of GestureReactionComponent's view, found before anything changes. */
internal fun findOwnSkip(): OwnSkip {
    val component = classDefByStrings(GESTURE_REACTION, StringComparisonType.EQUALS).filter(::isGestureReactionComponent).singleOrNull()
        ?: refuse("this build has no skip of Facebook's, nor one class whose constructor holds \"$GESTURE_REACTION\"")
    val view = mountedView(component)?.let { classDefByOrNull(it) }
        ?: refuse("$GESTURE_REACTION's onCreateMountContent doesn't make one view")
    val skips = typesMadeBy(view).mapNotNull { classDefByOrNull(it) }.filter { it.superclass == GESTURE_LISTENER }
        .flatMap { listener ->
            listener.methods.filter {
                it.name == "onDoubleTap" && it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == listOf(MOTION_EVENT)
            }
        }.mapNotNull { doubleTap -> ownSkip(doubleTap, view.type) { isTwoArgumentFunction(classDefByOrNull(it)) } }
    return skips.singleOrNull()
        ?: refuse("expected one onDoubleTap of ${view.type}'s listener asking an interceptor of the view first, found ${skips.size}")
}

/** Asks the extension where [skip]'s double tap would go on to the heart and the like, and leaves as a taken one on a yes. */
internal fun askBeforeHeart(skip: OwnSkip) {
    val method = skip.method
    method.requireParameterIntact(SKIP_PATCH, 0, listOf(skip.insertAt))
    val free = method.freeLocalsAt(SKIP_PATCH, skip.insertAt, 1, targets = listOf(skip.taken)).single()
    if (skip.view > 15 || method.parameterRegisterNumber(0) > 15) {
        refuse("${method.definingClass}->${method.name} keeps its view or its event past v15")
    }
    val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
    mutable.addInstructionsAtControlFlowLabel(
        skip.insertAt,
        """
            invoke-static { v${skip.view}, ${method.parameterRegister(0)} }, $SKIP_TAKES_CALL
            move-result v$free
            if-nez v$free, :taken
        """,
        ExternalLabel("taken", mutable.getInstruction(skip.taken)),
    )
}

internal const val SKIP_HOLDS_CALL = "$EXTENSION_PACKAGE/reels/DoubleTapSkip;->holds($VIEW$MOTION_EVENT)Z"

/** The field [skip]'s way out notes the time of a taken double tap in. Null unless it writes exactly one. */
internal fun notedTime(skip: OwnSkip): FieldReference? = skip.method.code().subList(skip.taken, skip.insertAt)
    .filter { it.opcode == Opcode.IPUT_WIDE }.mapNotNull { (it as ReferenceInstruction).reference as? FieldReference }.singleOrNull()

/**
 * What the listener's single taps ask about the last taken double tap: the one static of [view], the
 * gesture view, that takes the tap and the view, answers yes or no and reads the time noted in [noted].
 */
internal fun sideTapCheck(view: ClassDef, noted: FieldReference): Method? = view.methods.filter { method ->
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "Z" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(MOTION_EVENT, view.type) &&
        method.code().any { it.opcode == Opcode.IGET_WIDE && (it as ReferenceInstruction).reference == noted }
}.singleOrNull()

/** Has the extension answer [check] first, and leaves with true on a yes. */
internal fun askAfterSkip(check: Method) {
    val mutable = mutableClassDefBy(check.definingClass).findMutableMethodOf(check)
    mutable.requireLocals(SKIP_PATCH, 1)
    if (check.parameterRegisterNumber(1) > 15) refuse("${check.definingClass}->${check.name} takes its view past v15")
    mutable.addInstructionsWithLabels(
        0,
        """
            invoke-static { ${check.parameterRegister(1)}, ${check.parameterRegister(0)} }, $SKIP_HOLDS_CALL
            move-result v0
            if-eqz v0, :facebook
            return v0
        """,
        ExternalLabel("facebook", mutable.getInstruction(0)),
    )
}

/**
 * A double tap on the left or right edge of a reel or video skips back or forward. See the notes
 * above for where, and the extension's DoubleTapSkip for when.
 *
 * In Morphe Manager's default selection with the switch off, so nothing changes until it's turned on.
 */
@Suppress("unused")
val doubleTapSkipPatch = patch(
    name = "Double tap to skip",
    description = "A double tap on the left or right edge of a reel or video skips back or forward 10 seconds, or 5 " +
        "on one under 30 seconds. Starts off. Turn it on in Hushfacebook settings > Reels and Watch. Hide the skip " +
        "seconds there, also off, keeps the +5s or -10s off the screen while the skip still works.",
) {
    category("Reels")
    dependsOn(settingsPatch, playerControlsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("doubleTapSkip")
        val lambda = findSkipLambda()
        if (lambda == null) {
            val skip = findOwnSkip()
            val check = notedTime(skip)?.let { noted -> classDefByOrNull(noted.definingClass)?.let { sideTapCheck(it, noted) } }
            askBeforeHeart(skip)
            if (check == null) patchLog.warning("$SKIP_PATCH: no single check of the last skip found, so a third quick tap can pause.")
            else askAfterSkip(check)
            enableStatus("doubleTapSkip")
            return@execute
        }
        val reads = findSkipFlagReads(lambda)
        val invoke = reads.first().method
        val labelShows = try {
            findSkipLabelShows(invoke)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a skip still shows its seconds.")
            emptyList()
        }
        val edge = try {
            edgeRead(invoke)
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a double tap skips only from Facebook's own edge.")
            null
        }
        // The label calls keep their size, so the reads' indices still hold after them. The lambda's
        // edge read and its flag read share a method, so the later of the two goes in first.
        askBeforeShowingSkipLabel(labelShows)
        val flagInInvoke = reads.first().result
        if (edge != null && edge > flagInInvoke) askAfterEdgeRead(invoke, edge)
        askAfterSkipFlagReads(reads)
        if (edge != null && edge < flagInInvoke) askAfterEdgeRead(invoke, edge)
        enableStatus("doubleTapSkip")
    }
}
