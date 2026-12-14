/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.buffer

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.util.MethodUtil

internal const val PATCH = "Video buffer"
internal const val VIDEO_BUFFER = "$EXTENSION_PACKAGE/media/VideoBuffer;"
internal const val START_AT = "$VIDEO_BUFFER->startAt(JZ)J"
internal const val AHEAD_LOW = "$VIDEO_BUFFER->aheadLow(J)J"
internal const val AHEAD_HIGH = "$VIDEO_BUFFER->aheadHigh(JJ)J"
internal const val REST = "$VIDEO_BUFFER->rest(Landroid/os/Message;Z)Z"

/** The tag ExoPlayer's playback thread logs under, which the class holding its message handler loads. */
internal const val PLAYBACK_TAG = "ExoPlayerImplInternal"

/** The trace ExoPlayer's playback thread opens each run of a player's work with. */
internal const val DO_SOME_WORK = "doSomeWork"

/** The call ExoPlayer's work scheduler queues the next run with. */
private const val SEND_AT = "Landroid/os/Handler;->sendEmptyMessageAtTime(IJ)Z"

/** The trace HeroPlayer's own load control opens its keep-loading check with. */
internal const val HERO_LOADING = "shouldContinueLoading"

/** The warning ExoPlayer's DefaultLoadControl gives from its keep-loading check. */
internal const val EXO_LOADING = "Target buffer size reached with less than 500ms of buffered media data."

/** ExoPlayer's C.TIME_UNSET, the duration a start check sees for a video of unknown length. */
internal const val TIME_UNSET = Long.MIN_VALUE + 1

private val WIDE_CONSTANTS = setOf(Opcode.CONST_WIDE_16, Opcode.CONST_WIDE_32, Opcode.CONST_WIDE, Opcode.CONST_WIDE_HIGH16)

/**
 * Lets people pick how much of a video loads before it starts and while it plays (#526). Facebook
 * plays videos through two load controls, each asked over and over by its player: HeroPlayer's
 * own, which most videos get and which works its numbers out from its settings and the server's,
 * and ExoPlayer's DefaultLoadControl, which some get and which keeps fixed ones. Both answer the
 * same two questions with the same two methods, a start check (whether enough has loaded to start
 * or to play on after a stall) and a keep-loading check (whether to load more).
 *
 * Each start check settles on the time it waits for along a few ways, all of which meet before
 * the check caps that wait at half a short clip's length. The extension's VideoBuffer gets the
 * wait right there with whether it's after a stall ([askStart]), so the cap and everything after
 * it stay Facebook's. Each keep-loading check settles on a low mark, under which it always loads,
 * and a high mark, past which it stops; VideoBuffer gets both once they're final ([askAhead]).
 * Facebook's memory cap on what a player may hold still applies on top of all of it.
 *
 * Starts at Facebook's choice, which hands every number back as it came.
 *
 * Whatever the choice, each ExoPlayer playback thread asks VideoBuffer before a run of a player's
 * work ([askRest], #548). ExoPlayer runs that work every 10 ms while a video loads, playing or not,
 * and Facebook stops loading in the background, so a paused video it hadn't finished woke its
 * thread a hundred times a second after you left. With no Facebook screen started and the player
 * not meant to play, VideoBuffer has the run wait until a second after the last one.
 */
@Suppress("unused")
val videoBufferPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Video buffer",
    description = "Picks how much of a video loads before it starts and while it plays. Low starts videos sooner " +
        "and uses less data. Medium and Maximum wait a little longer to start and keep more loaded ahead, which can " +
        "help on a slow connection. Starts at Facebook's choice. Pick a size in Hushfacebook settings > Video and audio. " +
        "Whatever the size, a paused video that's still loading when you leave Facebook stops waking your phone " +
        "a hundred times a second.",
) {
    category("Playback")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        // Every check is found and checked before any is changed. The fixture tests hold all four on
        // every declared build; on another one, a check of a new shape keeps Facebook's numbers and
        // the rest still take the choice, so a miss is a warning until nothing at all is found.
        val hooks = mutableListOf<Pair<Method, MutableMethod.() -> Unit>>()
        val missed = mutableListOf<String>()
        for (player in Player.entries) {
            val control = try {
                loadControl(player)
            } catch (exception: PatchException) {
                missed += exception.message.orEmpty()
                continue
            }
            try {
                val hook = startHook(control.start)
                hooks += hook.method to { askStart(hook) }
            } catch (exception: PatchException) {
                missed += exception.message.orEmpty()
            }
            try {
                val hook = player.ahead(control.loading)
                hooks += hook.method to { askAhead(hook) }
            } catch (exception: PatchException) {
                missed += exception.message.orEmpty()
            }
        }
        if (hooks.isEmpty()) throw PatchException(missed.joinToString("; "))
        missed.forEach { patchLog.warning("$it, so that check keeps Facebook's numbers.") }
        val rests = try {
            restHooks()
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so paused videos in the background keep Facebook's timing.")
            emptyList()
        }
        if (rests.isEmpty()) patchLog.warning("$PATCH: no ExoPlayer playback thread found, so paused videos in the background keep Facebook's timing.")
        rests.forEach { rest -> hooks += rest.handler to { askRest(rest) } }
        hooks.forEach { (method, apply) ->
            mutableClassDefBy(method.definingClass).methods.single { sameMethod(it, method) }.apply()
        }
        enableStatus("videoBuffer")
    }
}

/** The two load controls, each found by a string its keep-loading check carries. */
internal enum class Player(val label: String, val marker: String, val ahead: (Method) -> AheadHook) {
    HERO("HeroPlayer", HERO_LOADING, ::heroAhead),
    EXO("ExoPlayer", EXO_LOADING, ::exoAhead),
}

/** One player's load control: its keep-loading check [loading] and its start check [start]. */
internal class LoadControl(val loading: Method, val start: Method)

/**
 * A start check's hook at [at], where every way to the wait meets: [wait] (and the register past
 * it) holds the wait in microseconds, [parameters] the check's parameters object, whose
 * [rebuffering] says it's after a stall, and [scratch] is a register nothing reads there.
 */
internal class StartHook(
    val method: Method,
    val at: Int,
    val wait: Int,
    val parameters: Int,
    val rebuffering: FieldReference,
    val scratch: Int,
)

/**
 * A keep-loading check's hooks: at [lowAt], [low] (and the register past it) holds the final low
 * mark, and at [highAt] the final high mark is in [high]. The same index when both are final at
 * once. [kept] is the field the check stores its low mark in, which gets the answer too, on [self].
 */
internal class AheadHook(
    val method: Method,
    val lowAt: Int,
    val low: Int,
    val highAt: Int,
    val high: Int,
    val kept: FieldReference? = null,
    val self: Int = -1,
)

internal fun sameMethod(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
    a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

private fun loadsString(method: Method, string: String) = method.readOnly().implementation?.instructions?.any {
    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string
} == true

internal fun isTimeUnset(instruction: Instruction) =
    instruction.opcode == Opcode.CONST_WIDE && (instruction as WideLiteralInstruction).wideLiteral == TIME_UNSET

private fun callsMath(instruction: Instruction, name: String): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val called = (instruction as ReferenceInstruction).reference as MethodReference
    return called.definingClass == "Ljava/lang/Math;" && called.name == name && called.returnType == "J" &&
        called.parameterTypes.map(CharSequence::toString) == listOf("J", "J")
}

private fun compares(instruction: Instruction) = instruction.opcode == Opcode.CMP_LONG

/** Every instruction a branch, a switch or a handler lands on, as opposed to one only fallen into. */
internal fun jumpTargets(method: Method): Set<Int> {
    val flow = ControlFlow.of(method)
    val targets = mutableSetOf<Int>()
    for (from in flow.normal.indices) {
        flow.normal[from].filterTo(targets) { it != from + 1 }
        targets += flow.exceptional[from]
    }
    return targets
}

private fun where(method: Method) = "$PATCH: ${method.definingClass}->${method.name}"

/**
 * [player]'s load control: the one class outside the extension whose method loads its marker, the
 * keep-loading check, beside a sibling taking the same parameters that loads [TIME_UNSET], the
 * start check. Throws when there isn't exactly one such pair.
 */
internal fun BytecodePatchContext.loadControl(player: Player): LoadControl {
    val found = mutableListOf<LoadControl>()
    classDefForEachReferencing(strings = listOf(player.marker)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        for (loading in classDef.methods.filter { loadsString(it, player.marker) }) {
            val starts = classDef.methods.filter { other ->
                !sameMethod(other, loading) && other.returnType == "Z" &&
                    other.parameterTypes.map(CharSequence::toString) == loading.parameterTypes.map(CharSequence::toString) &&
                    other.implementation?.instructions?.any(::isTimeUnset) == true
            }
            // A class that only logs the marker has no start check beside it, and isn't a load control.
            if (starts.isEmpty()) continue
            val start = starts.singleOrNull()
                ?: throw PatchException("$PATCH: ${player.label}'s load control ${classDef.type} has ${starts.size} start checks")
            found += LoadControl(loading, start)
        }
    }
    return found.singleOrNull() ?: throw PatchException("$PATCH: found ${found.size} ${player.label} load controls")
}

/**
 * The start check's hook. The check reads the unknown-duration constant only where it caps the
 * wait at half a short clip, and every way to the wait meets right before that: the hook goes on
 * the nearest instruction at or before the constant that something jumps to. The wait is the
 * register that cap's Math.min answers into, which nothing between the hook and the cap may write.
 */
internal fun startHook(method: Method): StartHook {
    val where = where(method)
    val code = method.implementation?.instructions?.toList() ?: throw PatchException("$where has no body")
    if (method.parameterTypes.size != 1) throw PatchException("$where takes ${method.parameterTypes.size} parameters")
    val unset = code.indexOfFirst(::isTimeUnset)
    val targets = jumpTargets(method)
    val at = (unset downTo 0).firstOrNull { it in targets }
        ?: throw PatchException("$where has no meeting point before its duration check")
    val cap = (unset until code.size).firstOrNull { callsMath(code[it], "min") }
        ?: throw PatchException("$where caps nothing after its duration check")
    val answer = code.getOrNull(cap + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_WIDE } as? OneRegisterInstruction
        ?: throw PatchException("$where keeps no answer from its cap")
    val wait = answer.registerA
    val call = code[cap] as FiveRegisterInstruction
    if (call.registerC != wait && call.registerE != wait) throw PatchException("$where caps something other than its wait")
    for (register in listOf(wait, wait + 1)) {
        val writes = method.writersReaching(cap, register).filter { it in at until cap }
        if (writes.isNotEmpty()) throw PatchException("$where writes its wait at ${writes.joinToString()} after the meeting point")
    }
    val parameters = method.parameterRegisterNumber(0)
    val flag = code.firstOrNull { it.opcode == Opcode.IGET_BOOLEAN && (it as TwoRegisterInstruction).registerB == parameters }
        ?: throw PatchException("$where reads no flag from its parameters")
    val rebuffering = (flag as ReferenceInstruction).reference as FieldReference
    if (rebuffering.definingClass != method.parameterTypes[0].toString()) {
        throw PatchException("$where reads its first flag from ${rebuffering.definingClass}")
    }
    method.requireParameterIntact(where, 0, listOf(at))
    if (wait + 1 > 15 || parameters > 15) throw PatchException("$where keeps its wait or parameters past v15")
    val scratch = method.freeLocalsAt(where, at, 1).single()
    return StartHook(method, at, wait, parameters, rebuffering, scratch)
}

/** Whether the instruction at [index] is a cmp-long of anything against [mark]. */
private fun comparesAgainst(code: List<Instruction>, index: Int, mark: Int): Boolean {
    val instruction = code[index]
    return compares(instruction) && (instruction as ThreeRegisterInstruction).registerC == mark
}

/** Throws unless nothing from [from] up to [to] writes the mark in [register] (a pair) that [to] reads. */
private fun requireUnwritten(method: Method, what: String, register: Int, from: Int, to: Int) {
    for (half in listOf(register, register + 1)) {
        val writes = method.writersReaching(to, half).filter { it in from until to }
        if (writes.isNotEmpty()) throw PatchException("${where(method)} writes its $what at ${writes.joinToString()} before comparing it")
    }
}

/** Whether [loaded] puts ExoPlayer's high mark in a register: a wide constant, or a wide field of [method]'s own class. */
private fun loadsHighMark(method: Method, loaded: Instruction) = loaded.opcode in WIDE_CONSTANTS ||
    (loaded.opcode == Opcode.IGET_WIDE && ((loaded as ReferenceInstruction).reference as FieldReference).definingClass == method.definingClass)

/** Whether anything from [from] up to [to] writes the pair in [register] that [to] reads. */
private fun writesBetween(method: Method, register: Int, from: Int, to: Int) =
    listOf(register, register + 1).any { half -> method.writersReaching(to, half).any { it in from until to } }

/** Whether anything outside [from] until [to] goes on to an instruction past [from], up to [to]. */
private fun enteredBetween(method: Method, from: Int, to: Int): Boolean {
    val flow = ControlFlow.of(method)
    return flow.normal.indices.any { source ->
        source !in from until to && (flow.normal[source] + flow.exceptional[source]).any { it in from + 1..to }
    }
}

/**
 * HeroPlayer's keep-loading check stores its final low mark in a wide field of its own, once,
 * right before comparing what's loaded against it and then against the high mark. Both go to the
 * extension in the gap after the store, and the store is made again with the answer.
 *
 * 588's Android 9+ build (#102, read 2026-11-19) stores a second wide field further down, a start
 * time it reads the clock into (`LX/08nx;->LC6` stores `A04` at 275), which no compare reads next.
 * Only a store whose value the next cmp-long compares against is the low mark's.
 *
 * 590 (`LX/06sq;->Ly6`, read 2026-12-12) stores the mark in `A0h`, then, on the first check only,
 * in `A0g` too, behind branches that jump past that store to the compare. The asks go after the
 * last store of the mark's register in a wide field of its own that nothing jumps past: here the
 * one in `A0h`, so the store in `A0g` keeps the answer as well.
 */
internal fun heroAhead(method: Method): AheadHook {
    val where = where(method)
    val code = method.implementation?.instructions?.toList() ?: throw PatchException("$where has no body")
    fun storesOwn(index: Int) = code[index].opcode == Opcode.IPUT_WIDE &&
        ((code[index] as ReferenceInstruction).reference as FieldReference).definingClass == method.definingClass
    val stores = code.indices.filter { index ->
        storesOwn(index) && (index + 1 until code.size).firstOrNull { compares(code[it]) }
            ?.let { comparesAgainst(code, it, (code[index] as TwoRegisterInstruction).registerA) } == true
    }
    val compared = stores.singleOrNull()
        ?: throw PatchException("$where stores ${stores.size} wide fields of its own that it compares against next")
    val low = (code[compared] as TwoRegisterInstruction).registerA
    val lowCompare = (compared + 1 until code.size).firstOrNull { comparesAgainst(code, it, low) }
        ?: throw PatchException("$where never compares against its low mark")
    val targets = jumpTargets(method)
    val store = (compared downTo 0).firstOrNull { index ->
        storesOwn(index) && (code[index] as TwoRegisterInstruction).registerA == low && index + 1 !in targets &&
            !writesBetween(method, low, index + 1, lowCompare) && !enteredBetween(method, index + 1, lowCompare)
    } ?: throw PatchException("$where can be jumped into after its low mark")
    val put = code[store] as TwoRegisterInstruction
    val at = store + 1
    val buffered = (code[lowCompare] as ThreeRegisterInstruction).registerB
    val highCompare = (lowCompare + 1 until code.size).firstOrNull { index ->
        compares(code[index]) && (code[index] as ThreeRegisterInstruction).let { it.registerB == buffered && it.registerC != low }
    } ?: throw PatchException("$where never compares against a high mark")
    val high = (code[highCompare] as ThreeRegisterInstruction).registerC
    requireUnwritten(method, "low mark", low, at, lowCompare)
    requireUnwritten(method, "high mark", high, at, highCompare)
    if (maxOf(low, high) + 1 > 15 || put.registerB > 15) throw PatchException("$where keeps its marks past v15")
    val kept = (code[store] as ReferenceInstruction).reference as FieldReference
    return AheadHook(method, at, low, at, high, kept, put.registerB)
}

/**
 * ExoPlayer's keep-loading check raises its low mark to half a second with its one Math.max,
 * compares what's loaded against it, and further down against the high mark, loaded right before
 * that compare: a constant up to 589, a wide field of its own on 590 (`LX/16eO;->Ly6` reads `A06`,
 * read 2026-12-12). The low mark goes to the extension after the Math.max, the high one right at
 * its compare, which reads the low mark's answer.
 */
internal fun exoAhead(method: Method): AheadHook {
    val where = where(method)
    val code = method.implementation?.instructions?.toList() ?: throw PatchException("$where has no body")
    val raises = code.indices.filter { callsMath(code[it], "max") }
    val raise = raises.singleOrNull() ?: throw PatchException("$where raises ${raises.size} marks")
    val answer = code.getOrNull(raise + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_WIDE } as? OneRegisterInstruction
        ?: throw PatchException("$where keeps no low mark from its raise")
    val low = answer.registerA
    val lowAt = raise + 2
    val targets = jumpTargets(method)
    if (lowAt >= code.size || lowAt in targets) throw PatchException("$where can be jumped into after its low mark")
    val lowCompare = (lowAt until code.size).firstOrNull { comparesAgainst(code, it, low) }
        ?: throw PatchException("$where never compares against its low mark")
    val buffered = (code[lowCompare] as ThreeRegisterInstruction).registerB
    val highCompare = (lowCompare + 1 until code.size).firstOrNull { index ->
        val loaded = code.getOrNull(index - 1)
        compares(code[index]) && (code[index] as ThreeRegisterInstruction).let { compare ->
            compare.registerB == buffered && compare.registerC != low &&
                loaded != null && loadsHighMark(method, loaded) &&
                (loaded as OneRegisterInstruction).registerA == compare.registerC
        }
    } ?: throw PatchException("$where never compares against a high mark")
    if (highCompare in targets) throw PatchException("$where can be jumped into at its high mark's compare")
    val high = (code[highCompare] as ThreeRegisterInstruction).registerC
    requireUnwritten(method, "low mark", low, lowAt, lowCompare)
    requireUnwritten(method, "low mark", low, lowAt, highCompare)
    if (maxOf(low, high) + 1 > 15) throw PatchException("$where keeps its marks past v15")
    return AheadHook(method, lowAt, low, highCompare, high)
}

/**
 * Hands the start check's wait and its after-a-stall flag to the extension where every way to the
 * wait meets, under that spot's own label so the jumps there run it too, and goes on with the answer.
 */
internal fun MutableMethod.askStart(hook: StartHook) {
    addInstructionsAtControlFlowLabel(
        hook.at,
        """
            iget-boolean v${hook.scratch}, v${hook.parameters}, ${hook.rebuffering}
            invoke-static { v${hook.wait}, v${hook.wait + 1}, v${hook.scratch} }, $START_AT
            move-result-wide v${hook.wait}
        """,
    )
}

/**
 * Hands the keep-loading check's low mark, then its high mark with the answered low one, to the
 * extension, and goes on with the answers. Neither spot is jumped to, so plain inserts do, the
 * later one first so the earlier index still holds.
 */
internal fun MutableMethod.askAhead(hook: AheadHook) {
    val high = """
        invoke-static { v${hook.low}, v${hook.low + 1}, v${hook.high}, v${hook.high + 1} }, $AHEAD_HIGH
        move-result-wide v${hook.high}
    """
    val low = buildString {
        appendLine("invoke-static { v${hook.low}, v${hook.low + 1} }, $AHEAD_LOW")
        appendLine("move-result-wide v${hook.low}")
        if (hook.highAt == hook.lowAt) append(high).append('\n')
        hook.kept?.let { appendLine("iput-wide v${hook.low}, v${hook.self}, $it") }
    }
    if (hook.highAt != hook.lowAt) {
        if (hook.highAt < hook.lowAt) throw PatchException("${where(this)} has its high mark before its low one")
        addInstructions(hook.highAt, high)
    }
    addInstructions(hook.lowAt, low)
}

/**
 * One ExoPlayer playback thread: its message handler [handler], and [playing], the private check of
 * its own class that its work scheduler asks whether the player is meant to be playing (set to play,
 * with nothing holding it back).
 */
internal class RestHook(val handler: Method, val playing: MethodReference)

/** Whether [method] is ExoPlayer's work scheduler: takes the run's start time, queues the next run at a time, and picks 10 ms or 1 s. */
internal fun isWorkScheduler(method: Method): Boolean {
    if (method.returnType != "V" || method.parameterTypes.map(CharSequence::toString) != listOf("J")) return false
    val code = method.implementation?.instructions?.toList() ?: return false
    val sends = code.any { it.opcode == Opcode.INVOKE_VIRTUAL && ((it as ReferenceInstruction).reference as MethodReference).toString() == SEND_AT }
    val wides = code.filter { it.opcode in WIDE_CONSTANTS }.map { (it as WideLiteralInstruction).wideLiteral }.toSet()
    return sends && 10L in wides && 1000L in wides
}

/**
 * Whether [method] has the playing check's shape: private, no parameters, a boolean answer, reading
 * one boolean (set to play) and one int (what holds it back) of the playback state.
 */
private fun isPlayingCheck(method: Method): Boolean {
    if (method.returnType != "Z" || method.parameterTypes.isNotEmpty()) return false
    if (!AccessFlags.PRIVATE.isSet(method.accessFlags)) return false
    val code = method.implementation?.instructions?.toList() ?: return false
    return code.size <= 12 && code.count { it.opcode == Opcode.IGET_BOOLEAN } == 1 && code.count { it.opcode == Opcode.IGET } == 1
}

/**
 * Every ExoPlayer playback thread the patch can rest: each class outside the extension that loads
 * [PLAYBACK_TAG] and that [restHook] takes.
 */
internal fun BytecodePatchContext.restHooks(): List<RestHook> {
    val found = mutableListOf<RestHook>()
    classDefForEachReferencing(strings = listOf(PLAYBACK_TAG)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        restHook(classDef)?.let(found::add)
    }
    return found
}

/**
 * [classDef]'s rest hook, when it's an ExoPlayer playback thread with a work scheduler: its
 * handleMessage(Message) opens [DO_SOME_WORK], and its work scheduler ([isWorkScheduler]) makes one
 * direct call of a playing check ([isPlayingCheck]) of the same class. Null for a class without that
 * handler or a scheduler, like Facebook's older V101 copy. Throws when the schedulers call no such
 * check or more than one, or when something jumps to the handler's first instruction.
 */
internal fun restHook(classDef: ClassDef): RestHook? {
    val handler = classDef.methods.singleOrNull {
        it.name == "handleMessage" && it.returnType == "Z" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Message;") && loadsString(it, DO_SOME_WORK)
    } ?: return null
    val schedulers = classDef.methods.filter(::isWorkScheduler)
    if (schedulers.isEmpty()) return null
    val checks = schedulers.flatMap { scheduler ->
        scheduler.implementation!!.instructions.mapNotNull { instruction ->
            if (instruction.opcode != Opcode.INVOKE_DIRECT) return@mapNotNull null
            val called = (instruction as ReferenceInstruction).reference as MethodReference
            if (called.definingClass != classDef.type) return@mapNotNull null
            val target = classDef.methods.firstOrNull { MethodUtil.methodSignaturesMatch(it, called) } ?: return@mapNotNull null
            if (isPlayingCheck(target)) called else null
        }
    }.distinctBy { it.toString() }
    val playing = checks.singleOrNull()
        ?: throw PatchException("$PATCH: ${classDef.type}'s work scheduler calls ${checks.size} playing checks")
    if (0 in jumpTargets(handler)) throw PatchException("${where(handler)} can be jumped to at its start")
    return RestHook(handler, playing)
}

/**
 * Asks VideoBuffer, first thing in the playback thread's message handler, whether this message is a
 * run of a paused video's work that should wait, with the playing check's answer, and takes the
 * message as handled when it should. Uses two locals, which nothing has written yet; `this` and the
 * message are still in their registers, which a range call and a 16-bit move reach wherever they are.
 */
internal fun MutableMethod.askRest(hook: RestHook) {
    val locals = localRegisterCount()
    if (locals < 2) throw PatchException("${where(this)} has $locals locals, the hook needs 2")
    val self = locals
    val message = locals + 1
    addInstructionsWithLabels(
        0,
        """
            invoke-direct/range { v$self .. v$self }, ${hook.playing}
            move-result v0
            move-object/from16 v1, v$message
            invoke-static { v1, v0 }, $REST
            move-result v0
            if-eqz v0, :work
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("work", getInstruction(0)),
    )
}
