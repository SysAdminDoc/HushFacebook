/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.feedsound

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.util.ControlFlow
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val VIEWER_PATCH = "Keep feed videos muted (opened videos)"
internal const val OWN_VIEWER_SOUND_TIME = "$FEED_SOUND->viewerSoundTime(J)J"

/** The name Facebook logs for the step that runs as a video opened from the feed closes. */
internal const val RESTORE_STEP = "WarionSoundStateManager.restoreSoundToggleState"

/** The marker point that step logs when the video played with its sound past Facebook's threshold. */
internal const val SOUND_ON_WHEN_EXIT = "sound_on_when_exit"

/** The call that takes the video's time with sound out of its counter, leaving the counter empty. */
private const val TAKE_TIME = "Ljava/util/concurrent/atomic/AtomicLong;->getAndSet(J)J"

/**
 * The close step [method] in [owner]: it takes how long the opened video played with its sound on
 * into the register pair starting at [time], with the move-result-wide right before [askAt], then
 * weighs that against a threshold Facebook's servers set.
 */
internal class ViewerExitSound(val owner: String, val method: Method, val askAt: Int, val time: Int)

/** Whether [method] takes a time out of a counter ([TAKE_TIME]) exactly once. */
private fun takesTimeOnce(method: Method): Boolean = method.implementation?.instructions?.count {
    it.opcode == Opcode.INVOKE_VIRTUAL && ((it as ReferenceInstruction).reference as? MethodReference)?.toString() == TAKE_TIME
} == 1

/**
 * The methods of [owner] that can be its close step: those holding [RESTORE_STEP] and naming
 * [SOUND_ON_WHEN_EXIT], or, where none names it (590 logs no marker point there), those holding
 * [RESTORE_STEP] and taking one time out of a counter.
 */
private fun closeSteps(owner: ClassDef, resolve: (MethodReference) -> Method?): List<Method> {
    val holding = owner.methods.filter { holdsString(it, RESTORE_STEP) }
    return holding.filter { namesString(it, SOUND_ON_WHEN_EXIT, resolve) }.ifEmpty { holding.filter(::takesTimeOnce) }
}

/** The branches a weighing's answer can go to. */
private val WEIGH_BRANCHES = setOf(Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_LTZ, Opcode.IF_GEZ, Opcode.IF_GTZ, Opcode.IF_LEZ)

/**
 * The close step in [owner]: its one method holding [RESTORE_STEP] and naming [SOUND_ON_WHEN_EXIT]
 * ([closeSteps]), with one [TAKE_TIME] call whose result is the first number its next cmp-long
 * weighs, right before it logs [SOUND_ON_WHEN_EXIT]. 590's step names no marker point, and on a
 * yes its weighing raises a flag instead: a 1 put in a register right past the branch on the
 * cmp-long. Throws for any other shape. 586's Android 9 build asks a name table for the marker
 * point's name, which [resolve] finds ([namesString]).
 */
internal fun viewerExitSound(owner: ClassDef, resolve: (MethodReference) -> Method? = { null }): ViewerExitSound {
    val steps = closeSteps(owner, resolve)
    val method = steps.singleOrNull()
        ?: throw PatchException("$VIEWER_PATCH: ${owner.type} has ${steps.size} methods holding $RESTORE_STEP and $SOUND_ON_WHEN_EXIT")
    val marked = namesString(method, SOUND_ON_WHEN_EXIT, resolve)
    val where = "${owner.type}->${method.name}"
    val code = method.implementation!!.instructions.toList()
    val takes = code.indices.filter {
        code[it].opcode == Opcode.INVOKE_VIRTUAL && ((code[it] as ReferenceInstruction).reference as? MethodReference)?.toString() == TAKE_TIME
    }
    val take = takes.singleOrNull()
        ?: throw PatchException("$VIEWER_PATCH: $where takes ${takes.size} times out of a counter, expected one")
    val result = code.getOrNull(take + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_WIDE) throw PatchException("$VIEWER_PATCH: $where doesn't keep the time it takes")
    val time = (result as OneRegisterInstruction).registerA

    val compare = (take + 2 until code.size).firstOrNull { code[it].opcode == Opcode.CMP_LONG }
        ?: throw PatchException("$VIEWER_PATCH: $where never weighs the time it takes")
    if ((code[compare] as ThreeRegisterInstruction).registerB != time) {
        throw PatchException("$VIEWER_PATCH: $where weighs something other than the time it takes")
    }
    // 589 branches on the weighing and names the marker point on either arm, one of them past a
    // goto, so the log is looked for along the flow, up to four steps past the cmp-long.
    val flow = ControlFlow.of(method)
    val near = mutableSetOf<Int>()
    var front = listOf(compare)
    repeat(4) { front = front.flatMap { flow.normal[it] }.filter { near.add(it) } }
    val logs = near.any {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == SOUND_ON_WHEN_EXIT ||
            tableStringAt(code, it, resolve) == SOUND_ON_WHEN_EXIT
    }
    if (marked && !logs) throw PatchException("$VIEWER_PATCH: $where doesn't log $SOUND_ON_WHEN_EXIT after weighing the time")
    if (!marked) {
        val branch = code.getOrNull(compare + 1)
        val flags = branch != null && branch.opcode in WEIGH_BRANCHES &&
            (branch as OneRegisterInstruction).registerA == (code[compare] as ThreeRegisterInstruction).registerA &&
            flow.normal[compare + 1].any { next ->
                (code[next].opcode == Opcode.CONST_4 || code[next].opcode == Opcode.CONST_16) &&
                    (code[next] as NarrowLiteralInstruction).narrowLiteral == 1
            }
        if (!flags) throw PatchException("$VIEWER_PATCH: $where raises no flag after weighing the time")
    }

    // The ask goes right after the move-result-wide, so only that may lead there.
    val askAt = take + 2
    for (index in code.indices) {
        if (index != take + 1 && askAt in flow.normal[index] + flow.exceptional[index]) {
            throw PatchException("$VIEWER_PATCH: $where has a jump past the time it takes")
        }
    }
    return ViewerExitSound(owner.type, method, askAt, time)
}

/**
 * The close step, from the one class outside the extension with a method holding [RESTORE_STEP]
 * and naming [SOUND_ON_WHEN_EXIT]. 585 has a second class holding the marker point's name, a table
 * of names with no [RESTORE_STEP], and 586's Android 9 build's step asks such a table for it. 590
 * names the marker point nowhere, so there the class is the one whose [RESTORE_STEP] method takes
 * one time out of a counter (arm64 `LX/0BI2;`, the Watch tab's fragment, read 2026-12-13).
 */
internal fun viewerExitSound(): ViewerExitSound {
    val tables = classDefByStrings(SOUND_ON_WHEN_EXIT, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.associateBy { it.type }
    val resolve: (MethodReference) -> Method? = { call -> tables[call.definingClass]?.let { resolveStatic(it, call) } }
    val restoring = classDefByStrings(RESTORE_STEP, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val owners = restoring
        .filter { owner -> owner.methods.any { holdsString(it, RESTORE_STEP) && namesString(it, SOUND_ON_WHEN_EXIT, resolve) } }
        .ifEmpty { restoring.filter { owner -> owner.methods.any { holdsString(it, RESTORE_STEP) && takesTimeOnce(it) } } }
    val owner = owners.singleOrNull()
        ?: throw PatchException("$VIEWER_PATCH: found ${owners.size} classes logging $RESTORE_STEP's $SOUND_ON_WHEN_EXIT, expected one")
    return viewerExitSound(owner, resolve)
}

/**
 * Asks FeedSound for the opened video's time with sound right after the close step takes it, and
 * puts the answer back in the same register pair, so the threshold check and the rest of the step
 * run as Facebook wrote them.
 */
internal fun askViewerSoundTime(close: ViewerExitSound) {
    mutableClassDefBy(close.owner).findMutableMethodOf(close.method).addInstructions(
        close.askAt,
        """
            invoke-static/range { v${close.time} .. v${close.time + 1} }, $OWN_VIEWER_SOUND_TIME
            move-result-wide v${close.time}
        """,
    )
}
