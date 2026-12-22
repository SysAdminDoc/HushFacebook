/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.taptoplay

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import app.morphe.util.ControlFlow
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * The one autoplay start that never reaches FbGrootPlayer's play (#715). The feeds' video controller
 * makes its autoplay in one static method taking the session, the player, a view and itself (591
 * LX/06Fd;->A0A, 589 LX/06AP;->A07). When the video's link isn't being refreshed it calls the play
 * with the controller's own trigger. When one is, it only marks the player to play and logs
 * "deferred_attempt": once the fresh link or the surface is there, the player starts its inner player
 * by itself (591 LX/05Eq;->A2Q and LX/06Gc;->Ksp, 589 LX/05n2;->A2C and LX/06Bx;->KaM), and a video in
 * a group's feed played with no tap. The mark is the moment the play would have been asked for, so the
 * extension is asked there, with the same player and trigger.
 */

internal const val DEFERRED_ATTEMPT = "deferred_attempt"
private const val MARK = "Ljava/util/concurrent/atomic/AtomicBoolean;->set(Z)V"

/**
 * Where an autoplay is put off: [at], the first instruction only a put-off start runs, the parameters
 * holding the player and its controller, and the controller's field with the start's [trigger].
 */
internal class PutOffStart(val at: Int, val player: Int, val controller: Int, val trigger: FieldReference)

private val Instruction.reference get() = (this as? ReferenceInstruction)?.reference

/** [method]'s put-off start of the player [play] belongs to, or null when [method] isn't shaped like the one that has it. */
internal fun putOffStart(method: Method, play: Method): PutOffStart? {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "V") return null
    if (!holdsString(method, DEFERRED_ATTEMPT)) return null
    val code = method.implementation?.instructions?.toList() ?: return null
    val parameters = method.parameterTypes.map(CharSequence::toString)
    val player = parameters.indexOf(play.definingClass).takeIf { it >= 0 } ?: return null

    // The start it makes when nothing is put off says which field keeps the trigger.
    val played = code.indexOfFirst { instruction ->
        (instruction.reference as? MethodReference)?.let {
            it.definingClass == play.definingClass && it.name == play.name && it.returnType == "V" &&
                it.parameterTypes.map(CharSequence::toString) == play.parameterTypes.map(CharSequence::toString)
        } == true
    }
    if (played < 0) return null
    val trigger = code.subList(0, played).lastOrNull {
        it.opcode == Opcode.IGET_OBJECT && (it.reference as? FieldReference)?.type == play.parameterTypes.single().toString()
    }?.reference as? FieldReference ?: return null
    val controller = parameters.indexOf(trigger.definingClass).takeIf { it >= 0 } ?: return null

    // The mark comes ahead of the log line, straight after the branch only a put-off start takes.
    val logged = code.indexOfFirst { (it.reference as? StringReference)?.string == DEFERRED_ATTEMPT }
    if (logged < 0) return null
    val mark = code.subList(0, logged).indexOfFirst { it.reference?.toString() == MARK }
    if (mark < 0) return null
    val branch = (mark downTo 0).firstOrNull { code[it] is OffsetInstruction } ?: return null
    if (code[branch].opcode != Opcode.IF_NE && code[branch].opcode != Opcode.IF_EQ) return null
    val at = branch + 1
    val flow = ControlFlow.of(method)
    val jumpedInto = code.indices.any { from -> flow.normal[from].any { it in at..mark && it != from + 1 } }
    return if (jumpedInto) null else PutOffStart(at, player, controller, trigger)
}

/** Asks [ALLOW_START] before Facebook puts an autoplay off. A no returns, and the player isn't marked to play. */
internal fun hookPutOffStart(play: Method) {
    val sites = classDefByStrings(DEFERRED_ATTEMPT, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.mapNotNull { method -> putOffStart(method, play)?.let { method to it } } }
    val (method, site) = sites.singleOrNull()
        ?: throw PatchException("$PATCH: expected one autoplay holding \"$DEFERRED_ATTEMPT\", found ${sites.size}")
    mutableClassDefBy(method.definingClass).findMutableMethodOf(method).askBeforePuttingOff(site)
}

private fun MutableMethod.askBeforePuttingOff(site: PutOffStart) {
    listOf(site.player, site.controller).forEach { requireParameterIntact(PATCH, it, listOf(site.at)) }
    val (player, trigger) = freeLocalsAt(PATCH, site.at, 2)
    addInstructions(
        site.at,
        """
            move-object/from16 v$trigger, v${parameterRegisterNumber(site.controller)}
            iget-object v$trigger, v$trigger, ${site.trigger}
            move-object/from16 v$player, v${parameterRegisterNumber(site.player)}
            invoke-static { v$player, v$trigger }, $ALLOW_START
            move-result v$player
            if-nez v$player, :mark
            return-void
        """.trimIndent(),
        ExternalLabel("mark", getInstruction(site.at)),
    )
}
