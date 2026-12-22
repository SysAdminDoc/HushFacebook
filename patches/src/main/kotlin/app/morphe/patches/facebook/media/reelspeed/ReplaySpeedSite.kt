/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.reelspeed

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.isStringTable
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.ControlFlow
import app.morphe.util.RegisterLiveness
import app.morphe.util.findMutableMethodOf
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Speed on finished live videos (#238). The gear menu's rows are built by one static method of
 * the player's settings plugin (0dSr.A00 on 585 arm64, 0dSD.A00 on armeabi-v7a), the one method
 * holding ENGAGEMENT_STATE that casts to the speed row's click handler, the class holding
 * GEAR_SPEED_TAP. Its Playback speed row is always there for the inline and Watch players. For the
 * full-screen player, the one a live video and its replay open in, a video that is live gets its
 * own test, and one that isn't gets the row only when a MobileConfig flag is on or the unified
 * player's engagement state is set:
 *
 *     if-nez vFlag, :speedRow       # the MobileConfig flag, read or cached
 *     if-eqz vEngaged, :noSpeedRow  # the engagement state
 *     goto/16 :speedRow
 *
 * Facebook's live player passes neither, so a live video that has ended shows no speed row. The
 * hook goes in front of the if-eqz, which only that if-nez falls into: Facebook's own yes still
 * jumps first, and otherwise the extension is asked with the video's isSponsored and a yes jumps to
 * the row, which opens Facebook's own speed sheet.
 */

/** Kept literal. The speed row's click handler logs a tap under it. */
internal const val GEAR_SPEED_TAP = "video_player_control_gear_playback_speed_tap"

/** Kept literal. The gear menu's builder compares the unified player's state with it. */
internal const val ENGAGEMENT_STATE = "UNIFIED_PLAYER_VDD_ENGAGEMENT_STATE"

internal const val OFFER_SPEED = "$EXTENSION_PACKAGE/media/ReplaySpeed;->offerSpeed(I)Z"

private fun refuseReplay(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/** Where [offerReplaySpeed] goes in, as [replaySpeedSite] found it. All are register numbers but the two indexes. */
internal class ReplaySpeedSite(
    /** The if-eqz on the engagement state, where the hook goes in front. */
    val test: Int,
    /** The speed row's first instruction, where Facebook's yes and the hook's yes jump. */
    val speedRow: Int,
    /** The video's isSponsored, read by the speed row too. */
    val sponsored: Int,
    /** The engagement state the if-eqz tests. */
    val engaged: Int,
    /** A register nothing reads after the test, the flag's through 589: the hook takes the extension's answer in it. */
    val scratch: Int,
    /** The register the if-nez in front of the test reads: the MobileConfig flag, or 591's live check. */
    val flag: Int,
    /** The row's own if-nez on [sponsored]. */
    val sponsoredTest: Int,
)

private val ROW_GOTOS = setOf(Opcode.GOTO, Opcode.GOTO_16, Opcode.GOTO_32)
private val SPONSORED_MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

private fun Method.label() = "$definingClass->$name"

private fun sameField(read: FieldReference, field: FieldReference) =
    read.definingClass == field.definingClass && read.name == field.name && read.type == field.type

/**
 * The engagement test in [method], the gear menu's builder: an if-nez to the speed row, then the
 * if-eqz on the engagement state, then a goto to the same row, where the row opens with a call
 * whose result is cast to [rowType] and then tests the video's isSponsored ([sponsoredField]).
 * Only the if-nez may come into the if-eqz, the if-nez's register must be free there, and every
 * value the isSponsored register can hold there must be read from [sponsoredField], straight or
 * through one move. Throws, naming what differs, otherwise.
 *
 * 591 (arm64 `LX/10po;->A00`, read 2026-12-22) lays the row straight after the test: an if-nez on
 * the video being live and the if-eqz on the engagement state both jump past the row, which the
 * if-eqz falls into. Its row null-checks the call's result before the cast. The live check can be
 * read again later, so the hook takes its answer in a register nothing reads there.
 */
internal fun replaySpeedSite(method: Method, rowType: String, sponsoredField: FieldReference): ReplaySpeedSite {
    val flow = try {
        ControlFlow.of(method)
    } catch (broken: IllegalArgumentException) {
        refuseReplay("${method.label()} can't be read: ${broken.message}")
    }
    val code = flow.instructions
    fun target(index: Int) = flow.normal[index].first()
    fun register(index: Int) = (code[index] as OneRegisterInstruction).registerA
    // The row's if-nez on isSponsored, or null where [row] doesn't start the speed row.
    fun sponsoredTest(row: Int): Int? {
        if (code.getOrNull(row + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) return null
        val made = register(row + 1)
        val cast = if (code.getOrNull(row + 2)?.isNullCheckOf(made) == true) row + 3 else row + 2
        return (cast + 1).takeIf {
            it < code.size && code[it].opcode == Opcode.IF_NEZ &&
                code[cast].opcode == Opcode.CHECK_CAST && register(cast) == made &&
                ((code[cast] as ReferenceInstruction).reference as TypeReference).type == rowType
        }
    }
    fun isRow(row: Int) = sponsoredTest(row) != null

    val tests = (0 until code.size - 2).filter { at ->
        code[at].opcode == Opcode.IF_NEZ && code[at + 1].opcode == Opcode.IF_EQZ && code[at + 2].opcode in ROW_GOTOS &&
            target(at) == target(at + 2) && target(at + 1) != target(at)
    }
    val fallInto = (0 until code.size - 2).filter { at ->
        code[at].opcode == Opcode.IF_NEZ && code[at + 1].opcode == Opcode.IF_EQZ &&
            target(at) == target(at + 1) && target(at) != at + 2 && isRow(at + 2)
    }
    val rows = tests.filter { isRow(target(it)) }.map { it to target(it) } + fallInto.map { it to it + 2 }
    val (at, speedRow) = rows.singleOrNull() ?: refuseReplay(
        "expected one if-nez, if-eqz, goto to a row cast to $rowType in ${method.label()}, found ${rows.size} " +
            "(${tests.size} without the row)",
    )
    val test = at + 1

    val into = code.indices.filter { test in flow.normal[it] }
    if (into != listOf(at)) refuseReplay("${method.label()}'s engagement test at $test is reached from $into, not only from ${at}")
    if (code.indices.any { test in flow.exceptional[it] }) refuseReplay("${method.label()}'s engagement test at $test starts a handler")

    val engaged = register(test)
    val flag = register(at)
    val sponsoredTest = sponsoredTest(speedRow)!!
    val sponsored = register(sponsoredTest)
    val live = RegisterLiveness.of(method).liveInto(test)
    fun free(register: Int) = register != engaged && register != sponsored && register !in live
    val scratch = if (speedRow != test + 1 || free(flag)) flag else {
        (0 until minOf(method.implementation!!.registerCount, 256)).firstOrNull(::free)
            ?: refuseReplay("${method.label()} has no register free at the engagement test at $test")
    }
    if (!free(scratch)) {
        refuseReplay("${method.label()}'s v$scratch is still read after the engagement test at $test")
    }

    fun readsSponsored(writer: Int): Boolean {
        if (writer < 0) return false
        val instruction = code[writer]
        if (instruction.opcode == Opcode.IGET_BOOLEAN) {
            return sameField((instruction as ReferenceInstruction).reference as FieldReference, sponsoredField)
        }
        return false
    }
    val writers = method.writersReaching(test, sponsored)
    val fed = writers.isNotEmpty() && writers.all { writer ->
        if (readsSponsored(writer)) return@all true
        if (writer < 0 || code[writer].opcode !in SPONSORED_MOVES) return@all false
        val sources = method.writersReaching(writer, (code[writer] as TwoRegisterInstruction).registerB)
        sources.isNotEmpty() && sources.all(::readsSponsored)
    }
    if (!fed) refuseReplay("${method.label()}'s v$sponsored at $test isn't always $sponsoredField, written at $writers")

    return ReplaySpeedSite(test, speedRow, sponsored, engaged, scratch, flag, sponsoredTest)
}

/** Whether this is a static call taking only [register] and answering nothing: Kotlin's null check. */
private fun Instruction.isNullCheckOf(register: Int): Boolean {
    val call = (this as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return (opcode == Opcode.INVOKE_STATIC || opcode == Opcode.INVOKE_STATIC_RANGE) && call.returnType == "V" &&
        call.parameterTypes.map { it.toString() } == listOf("Ljava/lang/Object;") && namedRegisters() == listOf(register)
}

/** The speed row's click handler types the gear menu's builder casts to in [method]. */
private fun rowCasts(method: Method, rowTypes: Set<String>): List<String> =
    method.implementation?.instructions?.toList().orEmpty()
        .filter { it.opcode == Opcode.CHECK_CAST }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }
        .filter { it in rowTypes }
        .distinct()

/** Whether [method] could be the player state's engagement getter: an instance `()Z`. */
private fun isStateGetter(method: Method) =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.isEmpty() && method.returnType == "Z"

/**
 * The methods casting to one of [rowTypes] that call a getter holding ENGAGEMENT_STATE
 * ([isStateGetter]). 587 moved the builder's live test and its compare with the state into such a
 * getter of the player's state (04vF.A1D on arm64), so the builder names the state only by calling it.
 */
private fun methodsAskingState(rowTypes: Set<String>): List<Method> {
    val getters = classDefByStrings(ENGAGEMENT_STATE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { owner -> owner.methods.filter { isStateGetter(it) && holdsString(it, ENGAGEMENT_STATE) } }
        .mapTo(HashSet()) { it.definingClass to it.name }
    if (getters.isEmpty()) return emptyList()
    fun asksState(method: Method) = method.implementation?.instructions?.any { instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        call != null && call.parameterTypes.isEmpty() && call.returnType == "Z" && (call.definingClass to call.name) in getters
    } == true
    val found = mutableListOf<Method>()
    classDefForEachReferencing(types = rowTypes) { owner ->
        if (owner.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        owner.methods.filterTo(found) { rowCasts(it, rowTypes).isNotEmpty() && asksState(it) }
    }
    return found
}

/**
 * Speed on finished live videos, the fourth switch: the gear menu of a full-screen video that isn't
 * live asks the extension before it leaves Playback speed out. [sponsoredField] is
 * VideoPlayerParams' isSponsored, which the anchors found in the params' debug dump. Refuses before
 * anything changes.
 */
internal fun offerReplaySpeed(sponsoredField: FieldReference) {
    // 586 moved the tap's name into a string table (01AE.A00 on arm64), so the row asks it for the name.
    val rowTypes = methodsNaming(GEAR_SPEED_TAP) { !isStringTable(it) }
        .map { it.definingClass }
        .filterNot { it.startsWith(EXTENSION_CLASSES) }
        .toSet()
    // 585's Android 9+ build asks a string table (04Uy.A00) for the state instead of holding it (#102).
    val builders = methodsNaming(ENGAGEMENT_STATE) { rowCasts(it, rowTypes).isNotEmpty() }
        .ifEmpty { methodsAskingState(rowTypes) }
        .flatMap { method -> rowCasts(method, rowTypes).map { method to it } }
    val (builder, rowType) = builders.singleOrNull() ?: refuseReplay(
        "expected one method naming \"$ENGAGEMENT_STATE\" that casts to a class holding \"$GEAR_SPEED_TAP\", " +
            "found ${builders.map { (method, row) -> "${method.label()} to $row" }}",
    )
    val method = mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder)
    val site = replaySpeedSite(method, rowType, sponsoredField)
    method.addInstructions(
        site.test,
        """
            if-nez v${site.engaged}, :speed
            invoke-static/range { v${site.sponsored} .. v${site.sponsored} }, $OFFER_SPEED
            move-result v${site.scratch}
            if-nez v${site.scratch}, :speed
        """,
        ExternalLabel("speed", method.getInstruction(site.speedRow)),
    )
}
