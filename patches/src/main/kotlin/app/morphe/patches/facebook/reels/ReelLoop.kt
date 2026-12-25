/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.media.resume.VIDEO_PLAYER_PARAMS
import app.morphe.patches.facebook.media.resume.reportedValues
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.util.ControlFlow
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * Where a video starts over at its end, read from 581 on 2026-10-09. The obfuscated names here are
 * for reviewers; the code finds each by a kept string, a kept class and the params' debug dump.
 *
 * FbGrootPlayer's listener (581 LX/5FE;->EFu(J)V, the one method holding "Unable to
 * grootPlayer.onVideoComplete") runs when a video reaches its end. A live video completes. Any
 * other one, while the player is playing, has its VideoPlayerParams read: first
 * shouldPreventExcessiveLooping, then shouldLoopVideo (581 A2L). With shouldLoopVideo set and the
 * loop count under the params' limit, the player seeks back to the start and plays again. Without
 * it, the player takes its completion path: it tells its listeners the video completed and the
 * video stays on its last frame. Facebook takes that same path when it stops a reel that has looped
 * too often.
 *
 * The hook goes right after the shouldLoopVideo read, on the same register, with the params'
 * register beside it. The extension answers no for a reel, which the params' isFbShorts (581 A1e)
 * marks, while the switch is on, and Facebook's own answer for everything else. The params' one
 * public isFbShorts field is read through a stub the patch fills, as Tap to play's reel check is.
 *
 * A Page's reels opened from its All tab play in the Reels viewer with params that don't say
 * isFbShorts (#136, 589 and 591, read 2026-12-25), so they looped on. The step reads the player's
 * PlayerOrigin a little before the loop flag (589 LX/05n2;->FzM, 591 LX/05Eq;->G8r) to keep a video
 * in that viewer from looping while it isn't playing, and the hook hands the extension the player
 * from that call's register too, with a stub filled with the same getter. The extension then takes
 * a video whose origin names the viewer ("user_timeline::fb_shorts_viewer") as a reel. Where the
 * player can't be handed over safely the hook goes in without it, as before.
 */

/** The extension class the hook asks. */
internal const val REEL_LOOP = "$EXTENSION_PACKAGE/reels/ReelLoop;"
internal const val LOOPS = "$REEL_LOOP->loops(ZLjava/lang/Object;)Z"
internal const val LOOPS_WITH_PLAYER = "$REEL_LOOP->loops(ZLjava/lang/Object;Ljava/lang/Object;)Z"

/** The extension's stub the patch fills with the player's PlayerOrigin getter (#136). */
internal const val REEL_LOOP_ORIGIN = "playerOrigin"

/** The extension's stub the patch fills with the params' isFbShorts read. */
internal const val REEL_LOOP_FB_SHORTS = "fbShorts"

/** A log string only FbGrootPlayer's end-of-video step holds. */
internal const val VIDEO_COMPLETE_ANCHOR = "Unable to grootPlayer.onVideoComplete"

/** The names VideoPlayerParams' debug dump reports the two flags under. */
internal const val SHOULD_LOOP_VIDEO = "shouldLoopVideo"
internal const val IS_FB_SHORTS = "isFbShorts"

private const val OBJECT = "Ljava/lang/Object;"

private const val PATCH = "Clean up Reels (play reels once)"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/**
 * The end-of-video step's loop check answers through the extension's ReelLoop. Nameless, so Clean
 * up Reels carries it and its fixture test runs it on its own. Refuses unless the params report
 * each flag from one public boolean, and the one method holding the completion string reads
 * shouldLoopVideo once.
 */
internal val reelLoopPatch = patch {
    dependsOn(facebookExtensionPatch)

    execute {
        hookReelLoops()
    }
}

/** One read of the loop flag: the index of its `iget-boolean`, the register it lands in and the params' register. */
internal data class LoopRead(val at: Int, val answer: Int, val params: Int)

/** Each `iget-boolean` of [field] in [method]. */
internal fun loopReads(method: Method, field: FieldReference): List<LoopRead> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.withIndex().mapNotNull { (at, instruction) ->
        if (instruction.opcode != Opcode.IGET_BOOLEAN) return@mapNotNull null
        val read = (instruction as ReferenceInstruction).reference as FieldReference
        if (read.definingClass != field.definingClass || read.name != field.name || read.type != field.type) {
            return@mapNotNull null
        }
        val registers = instruction as TwoRegisterInstruction
        LoopRead(at, registers.registerA, registers.registerB)
    }
}

/**
 * The field [params]' debug dumps report [name] from, when it's one public instance boolean of
 * [params] itself, or null.
 */
internal fun reportedFlag(params: ClassDef, name: String): FieldReference? {
    val fields = params.methods.filter { holdsString(it, name) }
        .mapNotNull { reportedValues(it)[name] }.distinctBy(FieldReference::toString)
    val field = fields.singleOrNull() ?: return null
    val declared = params.fields.singleOrNull {
        it.name == field.name && it.type == "Z" && !AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: return null
    return if (field.definingClass == params.type && AccessFlags.PUBLIC.isSet(declared.accessFlags)) field else null
}

/**
 * Why the hook can't go after [read], or null when it can. It hands the extension the flag and the
 * params from the registers they're in straight after the read, so both have to be below v16, and
 * the read can't have landed the flag on the register the params were in: `iget-boolean v5, v5`
 * leaves no params to hand over, and passing the flag as the params' object is a VerifyError that
 * stops Facebook's player class from loading at all.
 */
internal fun loopHookRefusal(read: LoopRead): String? = when {
    read.answer > 15 || read.params > 15 ->
        "the loop flag is in v${read.answer} and the params in v${read.params}; the hook needs both below v16"
    read.answer == read.params ->
        "the loop flag is read into v${read.answer}, the register that held the params, so the hook can't hand them over"
    else -> null
}

/** The player at the loop read: the register a PlayerOrigin getter was last called on before it, and that getter. */
internal data class PlayerAt(val register: Int, val getter: MethodReference)

/** The zero-argument PlayerOrigin getter [instruction] calls on one register, or null. */
private fun originGetter(instruction: Instruction): MethodReference? {
    if (instruction.opcode != Opcode.INVOKE_VIRTUAL || (instruction as FiveRegisterInstruction).registerCount != 1) return null
    val called = (instruction as ReferenceInstruction).reference as? MethodReference ?: return null
    return called.takeIf { it.returnType == PLAYER_ORIGIN && it.parameterTypes.isEmpty() }
}

/** Whether [instruction] writes [register], as one register or as the top half of a pair. */
private fun writes(instruction: Instruction, register: Int): Boolean {
    if (!instruction.opcode.setsRegister()) return false
    val written = (instruction as OneRegisterInstruction).registerA
    return written == register || instruction.opcode.setsWideRegister() && written + 1 == register
}

/**
 * The player the end-of-video step [method] works on at [read], or null: the receiver of the step's
 * last zero-argument PlayerOrigin call before the read. The hook passes that register on, so every
 * way back from the read, handlers included, has to meet the call before anything writes the
 * register or the method starts, and the register has to be below v16 and apart from the flag and
 * the params.
 */
internal fun playerAt(method: Method, read: LoopRead): PlayerAt? {
    val flow = ControlFlow.of(method)
    val code = flow.instructions
    val call = (read.at - 1 downTo 0).firstOrNull { originGetter(code[it]) != null } ?: return null
    val getter = originGetter(code[call])!!
    val register = (code[call] as FiveRegisterInstruction).registerC
    if (register > 15 || register == read.answer || register == read.params) return null
    val before = Array(code.size) { mutableListOf<Int>() }
    for (from in code.indices) {
        for (to in flow.normal[from] + flow.exceptional[from]) before[to] += from
    }
    val seen = BooleanArray(code.size)
    val left = ArrayDeque(listOf(read.at))
    seen[read.at] = true
    while (left.isNotEmpty()) {
        val at = left.removeFirst()
        if (at == 0 || writes(code[at], register)) return null
        for (from in before[at]) {
            if (from == call || seen[from]) continue
            seen[from] = true
            left += from
        }
    }
    return PlayerAt(register, getter)
}

/** The methods of [holders] holding the completion string. */
internal fun videoCompletes(holders: List<ClassDef>): List<Method> =
    holders.flatMap { it.methods }.filter { holdsString(it, VIDEO_COMPLETE_ANCHOR) }

internal fun hookReelLoops() {
    val params = classDefByOrNull(VIDEO_PLAYER_PARAMS) ?: refuse("this build has no $VIDEO_PLAYER_PARAMS")
    // The stub reads the params from the extension's package.
    if (!AccessFlags.PUBLIC.isSet(params.accessFlags)) refuse("$VIDEO_PLAYER_PARAMS isn't public")
    val loop = reportedFlag(params, SHOULD_LOOP_VIDEO)
        ?: refuse("expected $VIDEO_PLAYER_PARAMS to report $SHOULD_LOOP_VIDEO from one public boolean field")
    val shorts = reportedFlag(params, IS_FB_SHORTS)
        ?: refuse("expected $VIDEO_PLAYER_PARAMS to report $IS_FB_SHORTS from one public boolean field")

    val holders = classDefByStrings(VIDEO_COMPLETE_ANCHOR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val completes = videoCompletes(holders)
    val complete = completes.singleOrNull()
        ?: refuse("expected one method holding \"$VIDEO_COMPLETE_ANCHOR\", found ${completes.size}")
    val reads = loopReads(complete, loop)
    val read = reads.singleOrNull()
        ?: refuse("expected one read of $SHOULD_LOOP_VIDEO in ${complete.definingClass}->${complete.name}, found ${reads.size}")
    loopHookRefusal(read)?.let(::refuse)
    // The stub calls the getter from the extension's package, so both have to be public.
    val player = playerAt(complete, read)?.takeIf { at ->
        val owner = classDefByOrNull(at.getter.definingClass) ?: return@takeIf false
        AccessFlags.PUBLIC.isSet(owner.accessFlags) && owner.methods.any {
            it.name == at.getter.name && it.parameterTypes.isEmpty() && it.returnType == PLAYER_ORIGIN &&
                AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags)
        }
    }

    if (classDefByOrNull(REEL_LOOP) == null) refuse("the extension has no $REEL_LOOP")
    val stub = mutableClassDefBy(REEL_LOOP).methods.singleOrNull {
        it.name == REEL_LOOP_FB_SHORTS && it.returnType == "Z" && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT)
    } ?: refuse("$REEL_LOOP has no static Z $REEL_LOOP_FB_SHORTS($OBJECT)")
    val reader = mutableClassDefBy(REEL_LOOP).methods.singleOrNull {
        it.name == REEL_LOOP_ORIGIN && it.returnType == OBJECT && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT)
    } ?: refuse("$REEL_LOOP has no static $OBJECT $REEL_LOOP_ORIGIN($OBJECT)")
    stub.addInstructions(
        0,
        """
            check-cast p0, $VIDEO_PLAYER_PARAMS
            iget-boolean p0, p0, $VIDEO_PLAYER_PARAMS->${shorts.name}:Z
            return p0
        """,
    )

    if (player != null) {
        reader.addInstructions(
            0,
            """
                check-cast p0, ${player.getter.definingClass}
                invoke-virtual { p0 }, ${player.getter.definingClass}->${player.getter.name}()$PLAYER_ORIGIN
                move-result-object p0
                return-object p0
            """,
        )
    }

    mutableClassDefBy(complete.definingClass).findMutableMethodOf(complete).addInstructions(
        read.at + 1,
        if (player != null) {
            """
                invoke-static { v${read.answer}, v${read.params}, v${player.register} }, $LOOPS_WITH_PLAYER
                move-result v${read.answer}
            """
        } else {
            """
                invoke-static { v${read.answer}, v${read.params} }, $LOOPS
                move-result v${read.answer}
            """
        },
    )
}
