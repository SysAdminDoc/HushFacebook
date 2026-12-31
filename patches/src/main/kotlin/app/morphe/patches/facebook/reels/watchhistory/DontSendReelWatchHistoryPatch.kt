/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.watchhistory

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.analytics.analyticsEventsPatch
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Holds back the batches of watched reels Facebook's Reels viewer sends for its own ranking. See
 * SeenStateSend.kt for what the batch is and where the hook goes.
 *
 * The hook takes the place of the flush's hand-over to its executor, after the queue has been
 * emptied and the mutation built, and before anything reaches the GraphQL layer, so a batch held
 * back is gone rather than kept for a later send. The extension hands the
 * runnable to the executor as Facebook would unless the switch is on and the runnable is the one
 * Redex named as the seen-state send.
 *
 * In the default selection with its switch off: it trades Facebook's record of what you've
 * watched for reels you've seen coming back, which is a choice to make, not a fix.
 */
/** Puts [hold] at the start of the one method holding [literal] that [isSender] picks. */
private fun holdSender(literal: String, isSender: (Method) -> Boolean, hold: String) {
    val senders = classDefByStrings(literal, StringComparisonType.EQUALS).flatMap { owner -> owner.methods.filter(isSender) }
    val sender = senders.singleOrNull()
        ?: throw PatchException("$PATCH: expected one static void method holding \"$literal\", found ${senders.size}")
    mutableClassDefBy(sender.definingClass).methods.single {
        it.name == sender.name && it.returnType == sender.returnType &&
            it.parameterTypes.map(Any::toString) == sender.parameterTypes.map(Any::toString)
    }.holdAtStart(hold)
}

@Suppress("unused")
val dontSendReelWatchHistoryPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Don't send reel watch history",
    description = "Stops sending Facebook the reels and videos you've watched, where you stopped in a video and how " +
        "long you watched it, so they stay out of Videos you've watched in your activity log and Facebook learns less " +
        "about what you watch. Videos you've already seen may come back. With Hide seen posts and Clean up Reels, " +
        "Hide reels you've already watched keeps the ones you played out of Reels. A second switch leaves live videos " +
        "out of the message Facebook counts viewers with. Both start off. Turn them on in Hushfacebook settings > " +
        "Reels and Watch.",
) {
    category("Privacy")
    dependsOn(settingsPatch, analyticsEventsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val points = classDefByStrings(SEEN_STATE_MUTATION, StringComparisonType.EQUALS).flatMap { owner ->
            owner.methods.mapNotNull { method -> sendPoint(method) { classDefByOrNull(it) }?.let { method to it } }
        }
        val (flush, index) = points.singleOrNull() ?: throw PatchException(
            "$PATCH: expected one method holding \"$SEEN_STATE_MUTATION\" and filling \"$VIDEO_IDS\" that hands the runnable " +
                "Redex names $SEEN_STATE_SEND to an Executor after naming the mutation, found ${points.size}",
        )
        // #722: a live video joins a message of its own, one that says you're still watching. See
        // LiveViewerUnits.kt.
        val units = classDefByStrings(VIEWER_COUNT_MESSAGE, StringComparisonType.EQUALS).flatMap { owner ->
            owner.methods.mapNotNull { method -> liveUnitAdd(method) { classDefByOrNull(it) } }
        }
        val unit = units.singleOrNull() ?: throw PatchException(
            "$PATCH: expected one method publishing \"$VIEWER_COUNT_MESSAGE\" whose runnable Redex names $COUNT_REQUEST " +
                "adds a unit with a \"$LIVE_FLAG\" flag, found ${units.size}",
        )
        mutableClassDefBy(flush.definingClass).methods.single {
            it.name == flush.name && it.returnType == flush.returnType &&
                it.parameterTypes.map(Any::toString) == flush.parameterTypes.map(Any::toString)
        }.withholdSendAt(index)
        mutableClassDefBy(unit.run.definingClass).methods.single {
            it.name == unit.run.name && it.returnType == unit.run.returnType && it.parameterTypes.isEmpty()
        }.holdLiveUnitAt(unit.at, unit.live)

        // #408: the position mutation and the view-time logger record the videos watched outside
        // the Reels viewer. See WatchedVideoSends.kt. "Videos you've watched" in the activity log is
        // filled from the players' media_playback_compound analytics events instead, which
        // analyticsEventsPatch asks the extension about.
        val inTable: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
        holdSender(POSITION_MUTATION, { positionSend(it, inTable) }, HOLD_POSITION)
        holdSender(VIEW_TIME_POSITION, ::viewTimeLog, HOLD_VIEW_TIME)
        enableStatus("reelWatchHistory")
    }
}
