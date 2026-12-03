/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postprompts

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.reels.GROUP_AUTHOR
import app.morphe.util.ControlFlow
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * The Join button after a group's name in the header of a post from a group you haven't joined
 * (#356). Read from 585, 2026-11-02, arm64 and armv7; the obfuscated names are for reviewers only.
 *
 * - The group header helper (GroupsFeedStoryHeaderTitleMenuHelperImpl, 585 `LX/02tg;->A00` on arm64)
 *   has one entry, (Context, SpannableStringBuilder, FbUserSession, props, story) -> V, named by the
 *   trace literal "...appendActionableForumJoinButton". It appends the separator dot to the title
 *   and then the Join button (`LX/02t3;->A04`, "...appendActionableGroupJoinButton") or the forum's.
 *   Its callers are the feed title plugin and one title builder, and nothing reads a result.
 * - Returning first thing leaves the title as Facebook builds it for a post with no such button,
 *   dot included. At the first instruction v0 is free: the method's first instruction is a move
 *   from a parameter register.
 *
 * The Join group bar under a group's video is a footer attachment (585 `LX/0NmJ;->A00` on arm64,
 * named by its trace literal "VideoJoinGroupAttachmentViewModelProvider"). Its one caller, the
 * video footer provider, hands back no footer at all when it answers null, which is what it
 * answers itself for a video with no group attachment. The hook makes it answer null first thing.
 *
 * The Join or Joined button beside a group's name on a group's reel (#649). Read from 588 and 589,
 * 2026-12-03, arm64 and armeabi-v7a.
 *
 * - A group's reel has an author line of its own, the class whose initializer names it GROUP_AUTHOR
 *   (588 `LX/0X81;`, v7 `LX/0X82;`, 589 `LX/0JEc;`). Its render sets a flag register from a feature
 *   check at the top, a constant on either side, and reads it once more, in an if-eqz that jumps over
 *   the whole button: the story's group, its join state made into the label through the render's one
 *   `Enum.ordinal()` and the `Context.getString(I)` after it, and the button added to the row
 *   (588 `if-eqz v23` at 645 to 707, 589 `if-eqz v21` at 697 to 759).
 * - The hook hands that flag to the extension right before the if-eqz and puts the answer back, so a 0
 *   gives the row Facebook draws when the flag is off. Nothing jumps onto the if-eqz.
 */

internal const val JOIN_BUTTON_ENTRY = "appendActionableForumJoinButton"
internal const val JOIN_BUTTON_TRACE = "GroupsFeedStoryHeaderTitleMenuHelperImpl.$JOIN_BUTTON_ENTRY"
internal const val HIDE_JOIN_BUTTON = "$POST_PROMPTS->hideJoinButton()Z"
internal const val VIDEO_JOIN_TRACE = "VideoJoinGroupAttachmentViewModelProvider"
internal const val HIDE_VIDEO_JOIN_BAR = "$POST_PROMPTS->hideVideoJoinBar()Z"
internal const val REEL_JOIN_BUTTON = "$POST_PROMPTS->reelJoinButton(I)I"
private const val SPANNABLE_BUILDER = "Landroid/text/SpannableStringBuilder;"
private val JOIN_GATE_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)

/** Whether [instruction] calls [owner]'s [name] taking [parameters] and answering [returns]. */
private fun invokesMethod(instruction: Instruction, owner: String, name: String, parameters: List<String>, returns: String): Boolean {
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return call.definingClass == owner && call.name == name && call.returnType == returns &&
        call.parameterTypes.map { it.toString() } == parameters
}

/**
 * The if-eqz in [method], a group reel's author line, that skips its Join button: the last one before
 * the method's one `Enum.ordinal()` whose register only int constants write and whose jump lands past
 * the label's `Context.getString(I)`. -1 unless the method has that shape.
 */
internal fun reelJoinGate(method: Method): Int {
    val code = method.implementation?.instructions?.toList() ?: return -1
    val ordinal = code.indices.filter { invokesMethod(code[it], "Ljava/lang/Enum;", "ordinal", emptyList(), "I") }
        .singleOrNull() ?: return -1
    val label = (ordinal + 1 until code.size).firstOrNull {
        invokesMethod(code[it], "Landroid/content/Context;", "getString", listOf("I"), "Ljava/lang/String;")
    } ?: return -1
    val flow = ControlFlow.of(method)
    return (0 until ordinal).lastOrNull { at ->
        if (code[at].opcode != Opcode.IF_EQZ) return@lastOrNull false
        val target = flow.normal[at].singleOrNull { it != at + 1 } ?: return@lastOrNull false
        val writers = method.writersReaching(at, (code[at] as OneRegisterInstruction).registerA)
        target > label && writers.isNotEmpty() && writers.all { it >= 0 && code[it].opcode in JOIN_GATE_CONSTANTS }
    } ?: -1
}

/** The render of a group reel's author line: the one method of a [GROUP_AUTHOR] class with a [reelJoinGate]. Changes nothing. */
internal fun BytecodePatchContext.findReelJoinLine(): Method {
    val renders = classDefByStrings(GROUP_AUTHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.distinctBy { it.type }
        .flatMap { classDef -> classDef.methods.filter { reelJoinGate(it) >= 0 } }
    return renders.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one \"$GROUP_AUTHOR\" render that gates a Join button, found ${renders.size}",
    )
}

/** Passes the group reel author line's Join flag through the extension right before the line reads it. */
internal fun BytecodePatchContext.hideReelJoinButton() {
    val line = findReelJoinLine()
    val method = mutableClassDefBy(line.definingClass).methods.single {
        it.name == line.name && it.parameterTypes.map(CharSequence::toString) == line.parameterTypes.map(CharSequence::toString)
    }
    val gate = reelJoinGate(method)
    if (gate < 0) throw PatchException("$PATCH: the group reel author line lost its Join gate to an earlier hook")
    if (gate in jumpTargets(method)) throw PatchException("$PATCH: something jumps onto the group reel's Join gate")
    val flag = (method.getInstruction<OneRegisterInstruction>(gate)).registerA
    method.addInstructions(
        gate,
        """
            invoke-static/range { v$flag .. v$flag }, $REEL_JOIN_BUTTON
            move-result v$flag
        """,
    )
}

/** Whether [method] is the header entry: an instance method taking a SpannableStringBuilder, answering nothing, with the trace literal. */
internal fun isJoinButtonEntry(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.size == 5 && method.parameterTypes.any { it.toString() == SPANNABLE_BUILDER } &&
        holdsString(method, JOIN_BUTTON_TRACE)

/** The header entry on whichever class holds it. Changes nothing. */
internal fun BytecodePatchContext.findJoinButtonEntry(): Method {
    val classes = classDefByStrings(JOIN_BUTTON_TRACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val entries = classes.flatMap { it.methods.filter(::isJoinButtonEntry) }
    return entries.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one header method with \"$JOIN_BUTTON_TRACE\", found ${entries.size}",
    )
}

/** Asks the extension first thing and returns before the dot and the button are appended when it says so. */
internal fun MutableMethod.skipWhen(hook: String) {
    requireLocals(PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_header
            return-void
        """,
        ExternalLabel("facebooks_header", getInstruction(0)),
    )
}

internal fun BytecodePatchContext.hidePostJoinButton() {
    val entry = findJoinButtonEntry()
    mutableClassDefBy(entry.definingClass).methods.single {
        it.name == entry.name && it.parameterTypes.map(CharSequence::toString) == entry.parameterTypes.map(CharSequence::toString)
    }.skipWhen(HIDE_JOIN_BUTTON)
    val bar = findVideoJoinBar()
    mutableClassDefBy(bar.definingClass).methods.single {
        it.name == bar.name && it.parameterTypes.map(CharSequence::toString) == bar.parameterTypes.map(CharSequence::toString)
    }.answerNullWhen(HIDE_VIDEO_JOIN_BAR)
}

/** Whether [method] is the Join group bar's provider: an instance method of four arguments answering an object, with the trace literal. */
internal fun isVideoJoinBar(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType.startsWith("L") &&
        method.parameterTypes.size == 4 && holdsString(method, VIDEO_JOIN_TRACE)

/** The Join group bar's provider on whichever class holds it. Changes nothing. */
internal fun BytecodePatchContext.findVideoJoinBar(): Method {
    val providers = classDefByStrings(VIDEO_JOIN_TRACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { it.methods.filter(::isVideoJoinBar) }
    return providers.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one video footer provider with \"$VIDEO_JOIN_TRACE\", found ${providers.size}",
    )
}

/** Asks the extension first thing and answers null, the provider's own answer for a video with no group, when it says so. */
internal fun MutableMethod.answerNullWhen(hook: String) {
    requireLocals(PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $hook
            move-result v0
            if-eqz v0, :facebooks_bar
            const/4 v0, 0x0
            return-object v0
        """,
        ExternalLabel("facebooks_bar", getInstruction(0)),
    )
}
