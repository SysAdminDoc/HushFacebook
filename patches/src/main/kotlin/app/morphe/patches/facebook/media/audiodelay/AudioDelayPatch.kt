/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.audiodelay

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.downloads.photo.SUBATTACHMENTS_FIELD
import app.morphe.patches.facebook.downloads.reel.MoreSheet
import app.morphe.patches.facebook.downloads.reel.moreSheet
import app.morphe.patches.facebook.downloads.video.GRAPHQL_STORY_ATTACHMENT
import app.morphe.patches.facebook.downloads.video.IMMUTABLE_LIST
import app.morphe.patches.facebook.downloads.video.callAfterMenuFill
import app.morphe.patches.facebook.downloads.video.graphQlGetter
import app.morphe.patches.facebook.downloads.video.postMenu
import app.morphe.patches.facebook.downloads.video.postMenuHelper
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.media.buffer.sameMethod
import app.morphe.patches.facebook.media.resume.videoStartsPatch
import app.morphe.patches.facebook.media.silence.SILENCE_CHANGED
import app.morphe.patches.facebook.media.silence.addVideoSettingRow
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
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

internal const val PATCH = "Audio delay"
internal const val AUDIO_DELAY = "$EXTENSION_PACKAGE/media/AudioDelay;"
internal const val SHIFT = "$AUDIO_DELAY->shift(Ljava/lang/String;J)J"
private const val HERO = "Lcom/facebook/video/heroplayer/service/heroexoplayer2/HeroExoPlayer2EventListener;"
private const val INIT = "Lcom/facebook/video/heroplayer/service/heroexoplayer2/HeroExoPlayer2InitHelper;"
private const val NO_VIDEO = "request.mVideoSource.mVideoId is null"

internal fun BytecodePatchContext.addDelayRow(sheet: MoreSheet) =
    addVideoSettingRow(PATCH, sheet, AUDIO_DELAY, "hushfacebookAudioDelayRow", "hushfacebook_audio_delay")

/** A post's menu in the feed or Watch and a reel's More sheet share one playback-specific choice. */
private val delayMenusPatch = patch {
    dependsOn(videoStartsPatch)
    executeBytecode {
        val menu = postMenu()
        val sub = graphQlGetter(GRAPHQL_STORY_ATTACHMENT, IMMUTABLE_LIST, SUBATTACHMENTS_FIELD, "subattachments")
        val add = "$EXTENSION_PACKAGE/download/VideoMenuItem;->addAudioDelay(" +
            "Landroid/view/Menu;Landroid/view/View;Ljava/lang/Object;I" +
            "Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V"
        val getters = listOf(menu.attachments, menu.media, menu.attachedStory, sub)
        callAfterMenuFill(menu, postMenuHelper(menu, "hushfacebookAudioDelay", add, getters))
        addDelayRow(moreSheet(PATCH))
    }
}

/** The kept name an audio renderer asks right before it reads how far its sound has played. */
internal const val IS_ENDED = "isEnded"

/**
 * One audio renderer's read of its clock: in [method], the instruction at [at] moves the position
 * its audio output answered into [position] (and the register past it).
 */
internal class ClockRead(val method: Method, val at: Int, val position: Int)

/**
 * Lets people move the sound of a video earlier or later than its picture (#696), for videos whose
 * sound doesn't match. Facebook's players time the picture by the sound: each audio renderer is the
 * player's clock, and every way it works out the time (its getPositionUs, and the read its
 * onStopped makes on the way to a stop) asks its audio output how far the sound has played and
 * then keeps that number unless the output has none yet (Long.MIN_VALUE). Right after each ask, the
 * number goes to the extension's AudioDelay, which moves it by the delay, so the picture's renderer
 * shows each frame that much earlier or later while the sound plays as it did.
 *
 * Each read is found by its shape, in the classes calling isEnded, a name the renderers keep: the
 * renderer asks isEnded, hands the answer to an interface method taking a boolean and answering a
 * long, moves the long into a register and compares it with Long.MIN_VALUE. A forwarding output,
 * which hands its own answer straight back, has no compare and is left alone, so no read is moved
 * twice. Every read is checked before any is changed. 590's Redex renames the isEnded call in the
 * renderers its players use most (each calls a copy of its own under another name), so the classes
 * asking the audio output the same question the named renderers ask are read as well, with the
 * renderer's own no-argument boolean standing in for isEnded.
 */
@Suppress("unused")
val audioDelayPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Audio delay",
    description = "Plays the sound of videos and reels later or earlier than the picture, by the number of " +
        "milliseconds you type, for videos whose sound doesn't match the picture. Starts off. Turn it on in " +
        "Hushfacebook settings > Video and audio.",
) {
    category("Playback")
    dependsOn(settingsPatch, facebookExtensionPatch, delayMenusPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val reads = mutableListOf<ClockRead>()
        classDefForEachReferencing(names = listOf(IS_ENDED)) { classDef ->
            if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
            reads += clockReads(classDef)
        }
        if (reads.isEmpty()) throw PatchException("$PATCH: no audio renderer reads its clock from an audio output")
        val asks = reads.map(::audioOutputAsk).toSet()
        val named = reads.map { it.method.definingClass }.toSet()
        classDefForEachReferencing(names = asks.map { it.substringAfter("->").substringBefore("(") }) { classDef ->
            if (classDef.type.startsWith(EXTENSION_CLASSES) || classDef.type in named) return@classDefForEachReferencing
            reads += clockReads(classDef, asks)
        }
        reads.forEach(::checkRead)
        val paths = reads.map { it.method.definingClass }.distinct().associateWith { videoPath(it) }
        // Last first within a method, so an earlier read's index still holds.
        for (read in reads.sortedByDescending { it.at }) {
            val type = read.method.definingClass
            mutableClassDefBy(type).methods.single { sameMethod(it, read.method) }.moveClock(read, paths[type])
        }
        enableStatus("audioDelay")
    }
}

/**
 * Every clock read in [classDef]'s methods, in order. With [asks] (the audio output questions of
 * [audioOutputAsk]), a read asking one of them may take its ended flag from any no-argument boolean
 * of [classDef]'s own, for renderers whose isEnded call Redex renamed.
 */
internal fun clockReads(classDef: ClassDef, asks: Set<String> = emptySet()): List<ClockRead> {
    val found = mutableListOf<ClockRead>()
    for (method in classDef.methods) {
        val code = method.implementation?.instructions?.toList() ?: continue
        if (code.none { callsMax(it) }) continue
        for (index in 2 until code.size - 3) {
            val position = positionAt(code, index, classDef.type, asks) ?: continue
            found += ClockRead(method, index + 1, position)
        }
    }
    return found
}

/** The audio output question [read] asks, as `Ltype;->name(Z)J`: the interface call right before its move. */
internal fun audioOutputAsk(read: ClockRead): String {
    val asked = (read.method.implementation!!.instructions.elementAt(read.at - 1) as ReferenceInstruction).reference as MethodReference
    return "${asked.definingClass}->${asked.name}(Z)J"
}

/**
 * The register the read at [index] moves its position into, when [code] reads a clock there: the
 * renderer's isEnded answer handed to an interface method answering a long, which is moved out and
 * compared with Long.MIN_VALUE. Where [code]'s class, [owner], asks one of [asks], its own renamed
 * no-argument boolean counts as isEnded. Null for any other instruction.
 */
private fun positionAt(code: List<Instruction>, index: Int, owner: String, asks: Set<String>): Int? {
    val ask = code[index]
    if (ask.opcode != Opcode.INVOKE_INTERFACE) return null
    val asked = (ask as ReferenceInstruction).reference as MethodReference
    if (asked.returnType != "J" || asked.parameterTypes.map(CharSequence::toString) != listOf("Z")) return null
    val ended = code[index - 2]
    if (ended.opcode != Opcode.INVOKE_VIRTUAL && ended.opcode != Opcode.INVOKE_DIRECT) return null
    val endedCall = (ended as ReferenceInstruction).reference as MethodReference
    val named = ended.opcode == Opcode.INVOKE_VIRTUAL && endedCall.name == IS_ENDED
    val renamed = endedCall.definingClass == owner && "${asked.definingClass}->${asked.name}(Z)J" in asks
    if (!named && !renamed || endedCall.returnType != "Z" || endedCall.parameterTypes.isNotEmpty()) return null
    val answer = code[index - 1]
    if (answer.opcode != Opcode.MOVE_RESULT || (answer as OneRegisterInstruction).registerA != (ask as FiveRegisterInstruction).registerD) {
        return null
    }
    val moved = code[index + 1]
    if (moved.opcode != Opcode.MOVE_RESULT_WIDE) return null
    val position = (moved as OneRegisterInstruction).registerA
    val unset = code[index + 2]
    if (unset.opcode != Opcode.CONST_WIDE_HIGH16 || (unset as WideLiteralInstruction).wideLiteral != Long.MIN_VALUE) return null
    val compare = code[index + 3]
    if (compare.opcode != Opcode.CMP_LONG) return null
    val read = compare as ThreeRegisterInstruction
    if (read.registerB != position || read.registerC != (unset as OneRegisterInstruction).registerA) return null
    return position
}

private fun callsMax(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val called = (instruction as ReferenceInstruction).reference as MethodReference
    return called.definingClass == "Ljava/lang/Math;" && called.name == "max" && called.returnType == "J"
}

/** Throws when [read]'s hook can't go in: something jumps to the instruction after its move. */
internal fun checkRead(read: ClockRead) {
    if (read.at + 1 in jumpTargets(read.method)) {
        throw PatchException("$PATCH: ${read.method.definingClass}->${read.method.name} jumps into its clock read")
    }
}

/**
 * Each audio renderer has an event dispatcher. Its listener, when it is Hero's, holds the playback
 * request even during onStopped. Find the audio callback among Hero's interfaces and the source
 * and video id by the two reads at the start of the factory that checks for a missing id.
 */
private fun videoPath(renderer: String): List<FieldReference>? {
    val hero = classDefByOrNull(HERO) ?: return null
    val request = hero.fields.singleOrNull { it.name == "mVideoPlayRequest" } ?: return null
    val callback = hero.interfaces.singleOrNull { face ->
        classDefByOrNull(face)?.methods?.any { it.name == SILENCE_CHANGED } == true
    } ?: return null
    val (dispatcher, listener) = classDefBy(renderer).fields.mapNotNull { field ->
        if (!field.type.startsWith("L")) return@mapNotNull null
        val owner = classDefByOrNull(field.type) ?: return@mapNotNull null
        val listener = owner.fields.singleOrNull { it.type == callback } ?: return@mapNotNull null
        field to listener
    }.singleOrNull() ?: return null
    val factory = classDefByOrNull(INIT)?.methods?.singleOrNull { holdsString(it, NO_VIDEO) } ?: return null
    val reads = factory.implementation?.instructions?.take(2) ?: return null
    if (reads.size != 2 || reads.any { it.opcode != Opcode.IGET_OBJECT }
        || (reads[0] as TwoRegisterInstruction).registerA != (reads[1] as TwoRegisterInstruction).registerB) return null
    val (source, id) = reads.map { (it as ReferenceInstruction).reference as FieldReference }
    if (source.definingClass != request.type || id.definingClass != source.type || id.type != "Ljava/lang/String;") return null
    val path = listOf(dispatcher, listener, request, source, id)
    for (reference in path) {
        val owner = classDefByOrNull(reference.definingClass) ?: return null
        val field = owner.fields.singleOrNull { it.name == reference.name && it.type == reference.type } ?: return null
        if (!AccessFlags.PUBLIC.isSet(owner.accessFlags) || !AccessFlags.PUBLIC.isSet(field.accessFlags)
            || AccessFlags.STATIC.isSet(field.accessFlags)) return null
    }
    return path
}

/** The following Long.MIN_VALUE write replaces both temporary registers before Facebook reads them. */
private fun MutableMethod.moveClock(read: ClockRead, path: List<FieldReference>?) {
    checkRead(read.copyFor(this))
    val body = implementation!!
    val temporary = (body.instructions.elementAt(read.at + 1) as OneRegisterInstruction).registerA
    val renderer = body.registerCount - 1
    val position = read.position
    val receiver = body.instructions.elementAt(read.at - 3) as FiveRegisterInstruction
    val ended = body.instructions.elementAt(read.at - 2) as OneRegisterInstruction
    if (path == null || AccessFlags.STATIC.isSet(accessFlags) || parameterTypes.isNotEmpty()
        || renderer != receiver.registerC || renderer == ended.registerA || renderer > 15
        || renderer in position..position + 1 || renderer in temporary..temporary + 1
        || temporary > 14 || position > 14 || temporary in position - 1..position + 1) {
        patchLog.warning("$PATCH: no video identity for $definingClass->$name, using the saved delay.")
        addInstructions(read.at + 1, """
            invoke-static/range { v$position .. v${position + 1} }, $AUDIO_DELAY->shift(J)J
            move-result-wide v$position
        """)
        return
    }
    val id = "v$temporary"
    val known = "v${temporary + 1}"
    addInstructions(read.at + 1, """
        iget-object $id, p0, ${path[0]}
        if-eqz $id, :unknown
        iget-object $id, $id, ${path[1]}
        instance-of $known, $id, $HERO
        if-eqz $known, :unknown
        check-cast $id, $HERO
        iget-object $id, $id, ${path[2]}
        if-eqz $id, :unknown
        iget-object $id, $id, ${path[3]}
        if-eqz $id, :unknown
        iget-object $id, $id, ${path[4]}
        goto :shift
        :unknown
        const/4 $id, 0x0
        :shift
        invoke-static { $id, v$position, v${position + 1} }, $SHIFT
        move-result-wide v$position
    """)
}

private fun ClockRead.copyFor(method: MutableMethod) = ClockRead(method, at, position)
