/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.feedsound

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val PATCH = "Keep feed videos muted"
internal const val FEED_SOUND = "$EXTENSION_PACKAGE/media/FeedSound;"
internal const val OWN_SESSION_SOUND = "$FEED_SOUND->sessionSound(Z)Z"
internal const val OWN_SOUND_CHANGE = "$FEED_SOUND->soundChange(Ljava/lang/Object;ZZ)Z"
internal const val OWN_SOUND_SET = "$FEED_SOUND->soundSet(Ljava/lang/Object;Ljava/lang/Object;Z)V"

/** The feed sound state's session start, a name Facebook keeps. */
internal const val NEW_SESSION = "startNewSession"

/**
 * Keeps videos in the feed muted until the user turns their sound on (a Reddit request,
 * 2026-10-21). Facebook holds the feed's sound in one flag on a sound state, the one class with a
 * [NEW_SESSION] method. Each new session, as Facebook comes back after a while away, works that
 * flag out again from Facebook's own sound setting and the headphones, so a sound the user had
 * muted plays again. Ringer changes, other apps' audio ending and the state's own recomputes then
 * turn it on through the state's setter that takes a reason.
 *
 * Both setters ask the extension's FeedSound first: the session setter's flag goes to
 * sessionSound before anything reads it, and the reasoned setter's flag goes to soundChange with
 * its reason and the flag the state holds now, right after the setter reads that. A tap on a
 * video's speaker, the volume up key and every mute pass as Facebook sent them.
 *
 * Then both hand soundSet the state, the reason and the flag they set. A session starts only on a
 * cold start or after a long time away, so a sound turned on stayed on across a quick trip Home
 * (#465): when Facebook comes back with the flag on, the extension calls the state's own
 * [NEW_SESSION], and the session setter's ask mutes it.
 *
 * Its Mute stories switch (#261) asks the extension's StorySound for each story video's volume in
 * the story viewer's volume setter ([storyVolume]), which works its answer out apart from the
 * feed's flag on most builds. The story viewer builds a story's player from its own mute decision
 * before that setter is asked, so a video story that plays as it opens asks StorySound there too
 * ([storyMuteSites], #651).
 *
 * Its Restore feed sound after opened videos switch (#350) asks the extension's FeedSound for the
 * time an opened video played with its sound, in the step that runs as it closes
 * ([viewerExitSound]). Past a threshold from Facebook's servers, that step turns the feed's sound on
 * as the user's own pick, so a feed muted before the video comes back loud.
 *
 * The Reels tab shares the flag and asks for sound with a reason of its own as each reel shows, so
 * with the switch on its reels played silent (#593). The tab bar restyle tells FeedSound each tab
 * picked ([feedSoundTabSite]): on the Reels tab that ask goes through, and the next tab mutes again.
 * A video's speaker button works its sound out from the flag as it's built and only listens once
 * it's on screen, so the first reels missed that sound-on and kept putting the sound back off:
 * its listener now reads the flag as it starts listening ([speakerListener]).
 *
 * In the default selection with its switch off: a feed that stays quiet after the user turned
 * its sound on would be a surprise nobody asked for.
 */
@Suppress("unused")
val keepFeedVideosMutedPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Keep feed videos muted",
    description = "Feed videos start with the sound off every time you open Facebook, and only a tap on a " +
        "video's speaker or the volume up key turns it on. It can also keep a long watch of a video you open from " +
        "turning the feed's sound on. Starts off. Turn it on in Hushfacebook settings > Video and audio.",
) {
    category("Playback")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val state = feedSoundState()
        askFeedSound(state)
        // Mute stories (#261) asks in the story viewer's volume setter. A moved story viewer
        // costs that switch, not the feed's.
        try {
            val volume = storyVolume()
            askStorySound(volume)
            // A video story that plays as it opens takes its sound from the mute decision as its
            // player is built, before the setter is asked (#651). A moved decision costs only that.
            try {
                askStoryMuted(storyMuteSites(storyMuteDecision(volume.method)))
            } catch (moved: PatchException) {
                patchLog.warning("${moved.message}. The patch goes on, and a story that plays as it opens may start with its sound.")
            }
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on without muting stories.")
        }
        // Restore feed sound after opened videos (#350) asks in the opened video's close step. A
        // moved close step costs that switch, not the feed's.
        try {
            askViewerSoundTime(viewerExitSound())
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on without restoring the feed's sound after opened videos.")
        }
        // The Reels tab's own sound goes through and goes off again on the next tab picked (#593).
        // A moved tab bar restyle leaves a sound the Reels tab turned on playing in the feed too.
        try {
            tellTabShown(feedSoundTabSite())
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on without muting the feed again after the Reels tab.")
        }
        // A reel's speaker button reads the flag as it starts listening, so the Reels tab's own
        // sound-on that came in while it was being built doesn't leave it muting the reel (#593).
        try {
            speakerCatchesUp(speakerListener(state))
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. The patch goes on, and the first reels on the Reels tab may play muted until their speaker is tapped.")
        }
        enableStatus("keepFeedVideosMuted")
    }
}

/**
 * Facebook's feed sound state [owner], whose sound flag is [field]. Its [session] setter takes the
 * flag a new session works out in [sessionFlag]. Its [change] setter takes a reason in [reason]
 * and a flag in [changeFlag], and reads the flag the state holds into [current], which the next
 * instruction compares with [changeFlag]. Its registers from [reason] - 1 on are the state, the
 * reason, a String and the flag, whether it's one of the state's own methods or, from 591, the
 * static the reasoned setter hands all of them to.
 */
internal class FeedSoundState(
    val owner: String,
    val field: FieldReference,
    val session: Method,
    val sessionFlag: Int,
    val change: Method,
    val reason: Int,
    val changeFlag: Int,
    val current: Int,
    val askAt: Int,
)

private fun same(a: Method, b: MethodReference) = a.name == b.name && a.returnType == b.returnType &&
    a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

private fun same(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
    a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

internal fun startsSession(method: Method) = method.name == NEW_SESSION && method.returnType == "V" &&
    method.parameterTypes.isEmpty() && method.implementation != null

private fun stores(instruction: Instruction, field: FieldReference) =
    instruction.opcode == Opcode.IPUT_BOOLEAN && (instruction as ReferenceInstruction).reference == field

/** The static of [owner] with a body that [instruction] calls, or null for anything else. */
private fun ownStatic(owner: ClassDef, instruction: Instruction): Method? {
    if (instruction.opcode != Opcode.INVOKE_STATIC && instruction.opcode != Opcode.INVOKE_STATIC_RANGE) return null
    val called = (instruction as ReferenceInstruction).reference as MethodReference
    if (called.definingClass != owner.type) return null
    return owner.methods.singleOrNull { same(it, called) && it.implementation != null }
}

/**
 * The static of [owner] that [setter] hands itself, its reason, its String and its flag to, in that
 * order and as the static's first four. 591's reasoned setter (`LX/02Og;->LyR`) only counts an
 * unmute and leaves the rest to one, which Facebook's own toggles call as well. Null when there's
 * none, or more than one.
 */
private fun handedSetter(owner: ClassDef, setter: Method): Method? {
    val self = setter.localRegisterCount()
    val takes = listOf(owner.type) + setter.parameterTypes.map(CharSequence::toString)
    return setter.implementation!!.instructions.mapNotNull { instruction ->
        ownStatic(owner, instruction)?.takeIf { static ->
            static.returnType == "V" && static.parameterTypes.map(CharSequence::toString).take(takes.size) == takes &&
                instruction.namedRegisters().take(takes.size) == (self until self + takes.size).toList()
        }
    }.singleOrNull()
}

/**
 * Whether [method] stores the value in register [flag], or any value when that's null, in [field]:
 * itself, or by handing it to a static of [owner] that does, as 591's setters do.
 */
private fun storesFlag(owner: ClassDef, method: Method, field: FieldReference, flag: Int?): Boolean =
    method.implementation!!.instructions.any { instruction ->
        if (stores(instruction, field)) return@any flag == null || (instruction as TwoRegisterInstruction).registerA == flag
        val static = ownStatic(owner, instruction) ?: return@any false
        val first = static.localRegisterCount()
        instruction.namedRegisters().withIndex().any { (place, register) ->
            (flag == null || register == flag) && static.implementation!!.instructions.any {
                stores(it, field) && (it as TwoRegisterInstruction).registerA == first + place
            }
        }
    }

/**
 * The sound state in [owner]: [NEW_SESSION] hands its flag to one setter of its own taking a
 * reason and a flag, and that reason's type also goes, with a String and a flag, to one other
 * setter. That one compares the flag the state holds with the one it's asked for, itself or in the
 * static it hands them to ([handedSetter]), and both store it. Throws for any other shape.
 */
internal fun feedSoundState(owner: ClassDef): FeedSoundState {
    val type = owner.type
    val start = owner.methods.single(::startsSession)
    val handed = start.implementation!!.instructions.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter { it.definingClass == type && it.returnType == "V" && it.parameterTypes.size == 2 && it.parameterTypes[1].toString() == "Z" }
    val called = handed.singleOrNull()
        ?: throw PatchException("$PATCH: $type->$NEW_SESSION hands its flag to ${handed.size} setters")
    val session = owner.methods.singleOrNull { same(it, called) && it.implementation != null }
        ?: throw PatchException("$PATCH: $type has no body for $called")
    val reasonType = called.parameterTypes[0].toString()
    val changes = owner.methods.filter {
        it.returnType == "V" && it.implementation != null &&
            it.parameterTypes.map(CharSequence::toString) == listOf(reasonType, "Ljava/lang/String;", "Z")
    }
    val setter = changes.singleOrNull()
        ?: throw PatchException("$PATCH: $type has ${changes.size} sound setters taking a reason")
    val change = handedSetter(owner, setter) ?: setter
    val where = "$type->${change.name}"

    // The reasoned setter reads the flag it holds and compares it with the one it's asked for, first.
    // Up to 584 the read is the first instruction. 585 puts a counter bump for the unmute reason in
    // front of it (a branch lands on the read), so it's the first read of the state's own boolean
    // field whose very next instruction compares it, not the first instruction.
    val code = change.implementation!!.instructions.toList()
    val self = change.localRegisterCount()
    val reason = self + 1
    val changeFlag = self + 3
    val readAt = code.indices.firstOrNull { at ->
        val candidate = code[at] as? TwoRegisterInstruction
        val candidateField = (candidate as? ReferenceInstruction)?.reference as? FieldReference
        val next = code.getOrNull(at + 1) as? TwoRegisterInstruction
        candidate != null && candidate.opcode == Opcode.IGET_BOOLEAN && candidate.registerB == self &&
            candidateField?.definingClass == type && next != null &&
            (next.opcode == Opcode.IF_EQ || next.opcode == Opcode.IF_NE) &&
            setOf(next.registerA, next.registerB) == setOf(candidate.registerA, changeFlag)
    } ?: throw PatchException("$PATCH: $where doesn't read its sound flag and compare it with the one it's asked for")
    val read = code[readAt] as TwoRegisterInstruction
    val field = (read as ReferenceInstruction).reference as FieldReference
    val current = read.registerA
    val compare = code[readAt + 1] as TwoRegisterInstruction
    if (compare == null || (compare.opcode != Opcode.IF_EQ && compare.opcode != Opcode.IF_NE) ||
        setOf(compare.registerA, compare.registerB) != setOf(current, changeFlag)
    ) {
        throw PatchException("$PATCH: $where doesn't compare its sound flag with the one it's asked for")
    }
    if (!storesFlag(owner, change, field, changeFlag)) {
        throw PatchException("$PATCH: $where doesn't store the flag it's asked for")
    }
    if (!storesFlag(owner, session, field, null)) {
        throw PatchException("$PATCH: $type->${session.name} doesn't store the sound flag")
    }

    // The ask goes in between the read and the comparison, so nothing may jump to the comparison.
    val flow = ControlFlow.of(change)
    for (index in code.indices) {
        if (index != readAt && (readAt + 1) in flow.normal[index] + flow.exceptional[index]) {
            throw PatchException("$PATCH: $where has a jump to its sound flag's comparison")
        }
    }
    if (maxOf(reason, changeFlag, current) >= 16) throw PatchException("$PATCH: $where has registers past v15")
    return FeedSoundState(type, field, session, session.localRegisterCount() + 2, change, reason, changeFlag, current, readAt + 1)
}

/** The one sound state outside the extension. Throws when there's none, or more than one. */
internal fun feedSoundState(): FeedSoundState {
    val owners = mutableListOf<ClassDef>()
    classDefForEach { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEach
        if (classDef.methods.any(::startsSession)) owners += classDef
    }
    val owner = owners.singleOrNull()
        ?: throw PatchException("$PATCH: found ${owners.size} classes with a $NEW_SESSION method, expected one")
    return feedSoundState(owner)
}

/**
 * Asks FeedSound for the session setter's flag before anything reads it, and for the reasoned
 * setter's right after that setter reads the flag the state holds. Each answer goes back in the
 * flag's own register, so the rest of both methods runs as Facebook wrote it, and then goes to
 * soundSet with the state and the reason.
 */
internal fun askFeedSound(state: FeedSoundState) {
    val owner = mutableClassDefBy(state.owner)
    // The reasoned setter's registers all sit under v16 (feedSoundState checks), its own just under its reason's.
    val changeSelf = state.reason - 1
    owner.methods.single { same(it, state.change) }.addInstructions(
        state.askAt,
        """
            invoke-static { v${state.reason}, v${state.changeFlag}, v${state.current} }, $OWN_SOUND_CHANGE
            move-result v${state.changeFlag}
            invoke-static { v$changeSelf, v${state.reason}, v${state.changeFlag} }, $OWN_SOUND_SET
        """,
    )
    // The session setter's own, its reason and its flag are its three parameters, in a row.
    val sessionSelf = state.sessionFlag - 2
    owner.methods.single { same(it, state.session) }.addInstructions(
        0,
        """
            invoke-static/range { v${state.sessionFlag} .. v${state.sessionFlag} }, $OWN_SESSION_SOUND
            move-result v${state.sessionFlag}
            invoke-static/range { v$sessionSelf .. v${state.sessionFlag} }, $OWN_SOUND_SET
        """,
    )
}
