/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.watchhistory

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.shared.redexOriginalName
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Where Facebook says you're watching a live video, on both 591 builds (#722).
 *
 * CVCSubscriptionManager (CVC is the count of people watching at once) runs a poll every 15 seconds,
 * or as often as the last answer asked for, while a player shows a live video.
 * CVCSubscriptionManager$poll$1 asks each player for a unit, puts the units in one message of the
 * type "uni_cvc" and publishes it on the MQTT topic /video_rt_pipe.
 * A unit holds the video's id, a random id for this viewing, where the player sits, its state now and
 * at the last poll, and "ls", whether the video is live. The answer carries the viewer count, which
 * the live's own count label then draws.
 *
 * Only a live video, or a video in a watch party, gets a unit. UnifiedSubscriptionManager's request
 * runnable adds it to the message's list, and with an empty list the poll sends nothing and sets
 * its next turn, so a live left out takes a path Facebook has already. The player stays subscribed. A
 * watch party video that isn't live has "ls" off and is still added.
 *
 * The live's end doesn't hang on the answer: the player's own end marks it stopped, and the
 * broadcast status and the comments have subscriptions of their own.
 *
 * The classes are renamed, so the poll is found by the message's type, the flag by the name it's
 * written under, and the runnable by the name Redex keeps on it.
 */

/** The message's type: the poll loads it to publish the units. */
internal const val VIEWER_COUNT_MESSAGE = "uni_cvc"

/** What the poll writes a unit's "is live" flag under. */
internal const val LIVE_FLAG = "ls"

/** The name Redex keeps on the runnable that adds one player's unit to the message. */
internal const val COUNT_REQUEST = "UnifiedSubscriptionManager\$processSubscriptionForRequest\$r\$1"

/** The extension's answer for a unit, handed whether its video is live: true leaves it out. */
internal const val HOLD_LIVE_UNIT = "$EXTENSION_PACKAGE/media/LiveViewerCount;->hold(Z)Z"

private const val LIST = "Ljava/util/List;"
private const val OBJECT = "Ljava/lang/Object;"

/** Where a unit joins the message: [run]'s `List.add` at [at], and the unit's [live] flag. */
internal class LiveUnitAdd(val run: Method, val at: Int, val live: FieldReference)

/** Whether [method] is a runnable's run(). */
private fun isRun(method: Method): Boolean =
    method.name == "run" && method.returnType == "V" && method.parameterTypes.isEmpty() &&
        !AccessFlags.STATIC.isSet(method.accessFlags)

/** Whether this adds an element to a list: `List.add(Object)`. */
internal fun Instruction.isListAdd(): Boolean {
    if (opcode != Opcode.INVOKE_INTERFACE && opcode != Opcode.INVOKE_INTERFACE_RANGE) return false
    val call = (this as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return call.definingClass == LIST && call.name == "add" && call.returnType == "Z" &&
        call.parameterTypes.map { it.toString() } == listOf(OBJECT)
}

/** Whether [method] is the poll that writes the units and publishes them as [VIEWER_COUNT_MESSAGE]. */
internal fun sendsViewerCount(method: Method): Boolean =
    isRun(method) && holdsString(method, VIEWER_COUNT_MESSAGE) && holdsString(method, LIVE_FLAG)

/** The field [poll] reads to decide whether to write [LIVE_FLAG], or null when it isn't one flag read right there. */
private fun liveFlag(poll: Method): FieldReference? {
    val code = poll.implementation?.instructions?.toList() ?: return null
    val written = code.indices.singleOrNull {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == LIVE_FLAG
    } ?: return null
    val check = code.getOrNull(written - 1)?.takeIf { it.opcode == Opcode.IF_EQZ } ?: return null
    val writer = poll.writersReaching(written - 1, (check as OneRegisterInstruction).registerA).singleOrNull() ?: return null
    val read = code.getOrNull(writer)?.takeIf { it.opcode == Opcode.IGET_BOOLEAN } ?: return null
    return (read as ReferenceInstruction).reference as FieldReference
}

/**
 * Where one player's unit joins the message [poll] sends, or null when [poll] isn't that poll or the
 * runnable it builds doesn't add one unit of the class [LIVE_FLAG] is read from. [classOf] looks a
 * class up by its type. Nothing may read the add's answer, since the hook jumps past it.
 */
internal fun liveUnitAdd(poll: Method, classOf: (String) -> ClassDef?): LiveUnitAdd? {
    if (!sendsViewerCount(poll)) return null
    val live = liveFlag(poll) ?: return null
    val request = poll.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }.distinct()
        .mapNotNull(classOf)
        .singleOrNull { made -> redexOriginalName(made) == COUNT_REQUEST && made.interfaces.any { it.toString() == RUNNABLE } }
        ?: return null
    val run = request.methods.singleOrNull(::isRun) ?: return null
    val code = run.implementation?.instructions?.toList() ?: return null
    val at = code.indices.singleOrNull { code[it].isListAdd() } ?: return null
    val unit = code[at].callRegisters().getOrNull(1) ?: return null
    val writer = run.writersReaching(at, unit).singleOrNull() ?: return null
    val read = code.getOrNull(writer)?.takeIf { it.opcode == Opcode.IGET_OBJECT } ?: return null
    if (((read as ReferenceInstruction).reference as FieldReference).type != live.definingClass) return null
    val next = code.getOrNull(at + 1) ?: return null
    if (next.opcode == Opcode.MOVE_RESULT) return null
    return LiveUnitAdd(run, at, live)
}

/**
 * Asks the extension about the unit just before the `List.add` at [at], handing it the unit's own
 * [live] flag, and jumps past the add on a yes. The runnable goes on to answer that its player is
 * still there, as it does after an add, so the poll keeps it. The flag and the answer share one
 * local nothing reads afterwards.
 */
internal fun MutableMethod.holdLiveUnitAt(at: Int, live: FieldReference) {
    val add = getInstruction(at)
    if (!add.isListAdd()) throw PatchException("$PATCH: instruction $at of $definingClass->$name isn't List.add")
    val unit = add.callRegisters()[1]
    val answer = freeLocalsAt(PATCH, at, 1, listOf(at + 1)).single()
    addInstructionsAtControlFlowLabel(
        at,
        """
            iget-boolean v$answer, v$unit, $live
            invoke-static { v$answer }, $HOLD_LIVE_UNIT
            move-result v$answer
            if-nez v$answer, :left_out
        """,
        ExternalLabel("left_out", getInstruction(at + 1)),
    )
}
