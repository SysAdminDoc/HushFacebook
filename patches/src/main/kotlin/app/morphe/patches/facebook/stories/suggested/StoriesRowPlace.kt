/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Keep my place in the stories row (issue #764). Home's Stories tray has one static method that
 * scrolls its row back to the first tile (591 LX/01wr;->A0K, 589 LX/021o;->A0G). Pressing Back on
 * Home, tapping Home and Facebook's own scroll to the top call it because the person asked. Three
 * more callers go off on their own: two runs the tray's onDataChange posts whenever its stories
 * change, which watching one does, and the feed's resume step, which runs when a story closes and
 * Home shows again. Only those three ask the extension first.
 */

internal const val STORIES_ROW_PLACE = "$EXTENSION_PACKAGE/stories/StoriesRowPlace;"
internal const val HOLD_ROW = "$STORIES_ROW_PLACE->hold()I"

/** The tray adapter's trace around the method that takes new stories in. */
internal const val TRAY_DATA_CHANGE = "StoriesTrayCoreAdapter.onDataChange"

/** The feed controller's own note about a refresh on a warm start, which only that class holds. */
internal const val FEED_HOT_START = "maybeRefreshForHotStart(set hot start refreshing flag)"

private const val STRING_EQUALS = "Ljava/lang/String;->equals(Ljava/lang/Object;)Z"

/** The callers of the row's scroll to the start that Facebook makes on its own. */
internal class StoriesRowAnchors(
    /** The runs the tray's onDataChange posts. Neither does anything but that scroll. */
    val posted: List<Method>,
    /** The feed's resume step, and where it calls the scroll. */
    val resumed: Method,
    val resumedCall: Int,
)

private fun code(method: Method): List<Instruction> = method.implementation?.instructions?.toList() ?: emptyList()

private fun called(instruction: Instruction): MethodReference? =
    (instruction as? ReferenceInstruction)?.reference as? MethodReference

/** Whether [instruction] calls a static (tray, boolean, boolean) method of the [tray] adapter itself. */
private fun scrollsToStart(instruction: Instruction, tray: String): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC && instruction.opcode != Opcode.INVOKE_STATIC_RANGE) return false
    val target = called(instruction) ?: return false
    return target.definingClass == tray && target.returnType == "V" &&
        target.parameterTypes.map { it.toString() } == listOf(tray, "Z", "Z")
}

/** Whether [run] does nothing but work out the scroll's two flags and scroll, so skipping it loses nothing else. */
private fun onlyScrolls(run: Method, tray: String): Boolean {
    val body = code(run)
    return body.count { scrollsToStart(it, tray) } == 1 && 0 !in branchTargets(body) && run.localRegisterCount() > 0 &&
        body.none { it.opcode.name.startsWith("iput") || it.opcode.name.startsWith("sput") || it.opcode.name.startsWith("aput") } &&
        body.filter { called(it) != null }.all { scrollsToStart(it, tray) || called(it).toString() == STRING_EQUALS }
}

/** The callers to hold, or null with the reason in the log when this build scrolls its row another way. */
internal fun storiesRowAnchors(): StoriesRowAnchors? {
    fun skip(why: String): StoriesRowAnchors? {
        patchLog.warning("$PATCH: $why. Keep my place in the stories row does nothing in this build")
        return null
    }

    val tray = classDefByStrings(TRAY_DATA_CHANGE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.singleOrNull()
        ?: return skip("no one class holds \"$TRAY_DATA_CHANGE\"")
    val change = tray.methods.singleOrNull { holdsString(it, TRAY_DATA_CHANGE) }
        ?: return skip("no one method of ${tray.type} holds \"$TRAY_DATA_CHANGE\"")
    val posted = code(change).filter { it.opcode == Opcode.NEW_INSTANCE }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }.distinct()
        .mapNotNull(::classDefByOrNull)
        .mapNotNull { made -> made.methods.singleOrNull { it.name == "run" && it.parameterTypes.isEmpty() && it.returnType == "V" } }
        .filter { run -> code(run).any { scrollsToStart(it, tray.type) } }
    if (posted.size != 2) return skip("${change.definingClass}->${change.name} posts ${posted.size} runs that scroll the row, not two")
    posted.firstOrNull { !onlyScrolls(it, tray.type) }?.let {
        return skip("${it.definingClass}->run does more than scroll the row")
    }

    val feed = classDefByStrings(FEED_HOT_START, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.singleOrNull()
        ?: return skip("no one class holds \"$FEED_HOT_START\"")
    val resumed = feed.methods.filter { method ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
            method.parameterTypes.map { it.toString() } == listOf(feed.type) &&
            code(method).any { scrollsToStart(it, tray.type) }
    }.singleOrNull() ?: return skip("${feed.type} has no one resume step that scrolls the row")
    val body = code(resumed)
    val call = body.indexOfFirst { scrollsToStart(it, tray.type) }
    val targets = branchTargets(body)
    // The constant before the call is overwritten there, so its register is free for the answer.
    if (call < 1 || body.getOrNull(call - 1)?.opcode != Opcode.CONST_4 || body.getOrNull(call + 1)?.opcode != Opcode.RETURN_VOID ||
        call in targets || call - 1 in targets || body.count { scrollsToStart(it, tray.type) } != 1
    ) {
        return skip("${resumed.definingClass}->${resumed.name} doesn't end on the scroll")
    }
    return StoriesRowAnchors(posted, resumed, call)
}

/** Makes Facebook's own three trips back to the row's start ask the extension first. */
internal fun holdStoriesRow() {
    val anchors = storiesRowAnchors() ?: return
    for (run in anchors.posted) {
        mutableClassDefBy(run.definingClass).methods
            .single { it.name == "run" && it.parameterTypes.isEmpty() && it.returnType == "V" }
            .apply {
                addInstructionsWithLabels(
                    0,
                    """
                        invoke-static { }, $HOLD_ROW
                        move-result v0
                        if-eqz v0, :scroll
                        return-void
                    """,
                    ExternalLabel("scroll", getInstruction(0)),
                )
            }
    }
    val step = anchors.resumed
    val parameters = step.parameterTypes.map { it.toString() }
    mutableClassDefBy(step.definingClass).methods
        .single { it.name == step.name && it.returnType == step.returnType && it.parameterTypes.map { p -> p.toString() } == parameters }
        .apply {
            val constant = anchors.resumedCall - 1
            val free = getInstruction<OneRegisterInstruction>(constant).registerA
            addInstructionsWithLabels(
                constant,
                """
                    invoke-static { }, $HOLD_ROW
                    move-result v$free
                    if-nez v$free, :stay
                """,
                ExternalLabel("stay", getInstruction(anchors.resumedCall + 1)),
            )
        }
}
