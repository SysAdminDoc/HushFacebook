/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.media.taptoplay.FRAGMENT_ACTIVITY
import app.morphe.patches.facebook.media.taptoplay.MOTION_EVENT
import app.morphe.patches.facebook.media.taptoplay.touchDispatches
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.builder.BuilderSwitchPayload
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/*
 * Fill the screen with reels (#453). Read from 587 (arm64 and armv7), 2026-11-13; the obfuscated
 * names here are for reviewers, the code never writes one down.
 *
 * - One static helper (arm64 LX/09Jf;->A02, armv7 LX/09JS;->A02), traced as DERIVE_SIZE, works out
 *   how big a video should be in its container: it takes the video's aspect ratio, the container's
 *   width and height, a scale mode and a flag, and answers with the video's size.
 * - Its mode 2 fits the video inside the container, leaving bars above and below a 9:16 reel on a
 *   taller screen. Mode 1 fills it, cropping the sides, unless the flag is set. Mode 3 keeps the
 *   container's size. The Reels tab and the full-screen viewers ask for mode 2.
 * - Three places ask it on 587 (arm64): the method that sizes a player view (LX/08QI;->A00, traced as
 *   VideoResizeUtils.updateSizeAndTranslation), the reel video's binder (LX/04C0;->A0B), and the
 *   video surface's own resize of its SurfaceControl (LX/08jI;->A0E). The first hook went in front of
 *   the player view's call only, so closing a reel's comment sheet, which resizes the surface, sized
 *   the picture to fit again inside a view that still filled the screen, and the bars came back
 *   above and below it until the reel was swiped away (#456).
 * - The hook goes first thing in the helper: the extension is asked with the helper's own six
 *   parameter registers and, on a yes, the mode becomes 1 and the flag 0, so every caller gets the
 *   same answer.
 * - A reel or video shared into a story (#563, read from 589 arm64, 2026-12-13) is sized by the
 *   video component's render (LX/069n;->A0B, which takes the overlay enum holding
 *   BY_FB_STORIES_RESHARED_VIDEO_CONTENT_OVERLAY), asking mode 1 or 2 by a boolean it's given, so
 *   the shared reel's player fills its frame itself. The helper reads mode 2 without the flag (fit),
 *   and mode 1 with the flag set as the container's own size. So the extension answers the mode
 *   itself, 0 for Facebook's, and a non-zero answer goes into the mode with the flag cleared.
 */

/*
 * A pinch on a reel shows it whole or fills it (#466). Read from 587, 2026-11-14: Facebook has no
 * relayout of its own to ask the helper again for one reel (the only global layout listener that
 * sizes a video belongs to another player, LX/0QO1 case 0), so the extension scales the reel's video
 * view instead, from the touch hook every screen shares.
 */

internal const val REEL_FILL = "$EXTENSION_PACKAGE/reels/ReelFill;"

/** The extension's first look at each touch, for a pinch on a reel. */
internal const val REEL_FIT_PINCH_TOUCH = "$EXTENSION_PACKAGE/reels/ReelFitPinch;->touch(Landroid/app/Activity;$MOTION_EVENT)Z"
/**
 * The flag goes in as an int, read non-zero as set, so the hook takes the boolean register as it is.
 * The answer is the mode the helper uses, its flag cleared, or 0 for Facebook's own (#563).
 */
internal const val REEL_FILL_MODE = "$REEL_FILL->sizeMode(DIIII)I"

/** Kept literal. Facebook's trace section for working out a video's size in its container. */
internal const val DERIVE_SIZE = "VideoResizeUtils.deriveSizeWithAspectRatio"

/** Kept literal. Facebook's trace section for working out where a sized video sits in its container. */
internal const val DERIVE_TRANSLATION = "VideoResizeUtils.deriveTranslation"

/** The extension's answer for the placement Facebook picks, an int in and out. */
internal const val REEL_FILL_PLACES = "$REEL_FILL->places(I)I"

private const val PATCH = "Clean up Reels"

private val SIZE_PARAMETERS = listOf("D", "I", "I", "I", "Z")

/** The helper's parameters take six registers: two for the aspect, one each for the rest. */
internal const val SIZE_PARAMETER_REGISTERS = 6

private fun refuseFill(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.label() = "$definingClass->$name"

/** Whether [method] has the size helper's shape: static `(DIIIZ)[I`. */
internal fun isSizeHelper(method: Method) =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "[I" &&
        method.parameterTypes.map(CharSequence::toString) == SIZE_PARAMETERS

/**
 * The first register of [helper]'s parameters, the aspect's; the mode is four past it and the flag
 * five. v0 takes the extension's answer, so the helper needs a register of its own below them, and
 * the flag has to sit low enough for a const to set it. Throws, naming what differs, otherwise.
 */
internal fun reelFillFirst(helper: Method): Int {
    val registers = helper.implementation?.registerCount ?: refuseFill("${helper.label()} has no body")
    val first = registers - SIZE_PARAMETER_REGISTERS
    if (first < 1) refuseFill("${helper.label()} has no register of its own for the answer")
    if (first + 5 > 255) refuseFill("${helper.label()}'s flag sits at v${first + 5}, too high to set")
    return first
}

/**
 * Fill the screen with reels, the twenty-eighth switch: the size helper asks the extension first
 * thing, and a yes has it fill the container instead of fitting the video inside it, whoever asked.
 * Refuses before anything changes.
 */
internal fun BytecodePatchContext.fillReels() {
    val owners = classDefByStrings(DERIVE_SIZE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val helpers = owners.flatMap { owner -> owner.methods.filter { isSizeHelper(it) && holdsString(it, DERIVE_SIZE) } }
    val helper = helpers.singleOrNull()
        ?: refuseFill("expected one static (DIIIZ)[I holding \"$DERIVE_SIZE\", found ${helpers.map { it.label() }}")
    val first = reelFillFirst(helper)
    val method = mutableClassDefBy(helper.definingClass).findMutableMethodOf(helper)
    method.addInstructionsWithLabels(
        0,
        """
            invoke-static/range { v$first .. v${first + 5} }, $REEL_FILL_MODE
            move-result v0
            if-eqz v0, :size
            move/16 v${first + 4}, v0
            const/16 v${first + 5}, 0x0
        """,
        ExternalLabel("size", method.getInstruction(0)),
    )
}

private val OTHER_MOVES = setOf(
    Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16, Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16,
)

/**
 * The index of the switch in [method] that picks a sized video's placement: its only switch, right
 * after an int read off the class of one of its parameters into the register it switches on, with
 * only moves of other registers between. Null when [method] has no such switch.
 */
internal fun placementSwitch(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val switches = code.indices.filter { code[it].opcode == Opcode.PACKED_SWITCH || code[it].opcode == Opcode.SPARSE_SWITCH }
    val at = switches.singleOrNull()?.takeIf { it > 0 } ?: return null
    val register = (code[at] as OneRegisterInstruction).registerA
    // 589's Android 9 build moves two other parameters between the read and the switch.
    var readAt = at - 1
    while (readAt > 0 && code[readAt].opcode in OTHER_MOVES &&
        (code[readAt] as TwoRegisterInstruction).let { it.registerA != register && it.registerB != register }
    ) readAt--
    val read = code[readAt]
    if (read.opcode != Opcode.IGET) return null
    val field = (read as ReferenceInstruction).reference as FieldReference
    val owners = method.parameterTypes.map(CharSequence::toString)
    return at.takeIf { field.type == "I" && field.definingClass in owners && (read as TwoRegisterInstruction).registerA == register }
}

/**
 * A reel filled taller than its container sits in the middle (#654). Read from 588 (arm64 and
 * armv7), 2026-12-03: right after the size helper, the method that sizes a player view asks one
 * method (traced as DERIVE_TRANSLATION, its only caller) where the video goes. That method switches
 * on a placement number from the video's own settings: 1 is the middle both ways, others follow a
 * focal point, the top, the bottom or a percentage, and none at all leaves the video at the top
 * left. They were made for cutting a reel's sides off, so once Fill every reel makes a 9:16 reel
 * taller than a nearly square screen, some reels sat against the top. The extension is asked for
 * the number right before the switch reads it. Refuses before anything changes.
 */
internal fun BytecodePatchContext.centerFilledReels() {
    val owners = classDefByStrings(DERIVE_TRANSLATION, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val placers = owners.flatMap { owner -> owner.methods.filter { holdsString(it, DERIVE_TRANSLATION) && placementSwitch(it) != null } }
    val placer = placers.singleOrNull()
        ?: refuseFill("expected one method holding \"$DERIVE_TRANSLATION\" to switch on a placement, found ${placers.map { it.label() }}")
    val at = placementSwitch(placer)!!
    val method = mutableClassDefBy(placer.definingClass).findMutableMethodOf(placer)
    val register = (method.getInstruction(at) as OneRegisterInstruction).registerA
    // A branch onto the switch would skip the call. (Moving its label up clones the switch, and two
    // switches can't share one payload.)
    val landing = method.implementation!!.instructions.any { instruction ->
        when (instruction) {
            is BuilderSwitchPayload -> instruction.switchElements.any { it.target.location.index == at }
            is BuilderOffsetInstruction -> instruction.opcode != Opcode.PACKED_SWITCH && instruction.opcode != Opcode.SPARSE_SWITCH &&
                instruction.target.location.index == at
            else -> false
        }
    }
    if (landing) refuseFill("${placer.label()} branches onto its placement switch")
    // The range form takes any register.
    method.addInstructions(
        at,
        """
            invoke-static/range { v$register .. v$register }, $REEL_FILL_PLACES
            move-result v$register
        """,
    )
}

/**
 * A pinch on a reel (#466): FbFragmentActivity.dispatchTouchEvent asks the extension first thing,
 * and a yes returns true before Facebook sees the event. Refuses before anything changes.
 */
internal fun BytecodePatchContext.pinchReels() {
    val activity = classDefByOrNull(FRAGMENT_ACTIVITY) ?: refuseFill("this build has no $FRAGMENT_ACTIVITY")
    val dispatch = touchDispatches(activity).singleOrNull()
        ?: refuseFill("expected $FRAGMENT_ACTIVITY to declare one dispatchTouchEvent($MOTION_EVENT)Z")
    // The screen and the event are p0 and p1, next to each other, so the range form passes both.
    // The answer borrows v0, which holds nothing before the method's own first instruction.
    val touches = mutableClassDefBy(FRAGMENT_ACTIVITY).findMutableMethodOf(dispatch)
    touches.requireLocals(PATCH, 1)
    touches.addInstructionsWithLabels(
        0,
        """
            invoke-static/range { p0 .. p1 }, $REEL_FIT_PINCH_TOUCH
            move-result v0
            if-eqz v0, :facebook
            return v0
        """,
        ExternalLabel("facebook", touches.getInstruction(0)),
    )
}
