/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/*
 * The reply threads the first hooks missed (#740). Read from 589 and 591, 2026-12-21, arm64 and
 * armeabi; the obfuscated names here are for reviewers, the code never writes one down.
 *
 * Sponsored posts: the comment list picks a second section for a comment when the post carries an ad
 * id, one naming itself [ADS_COMMENT_SECTION] (589 `LX/0DEj`, 591 `LX/0GSa`). It keeps the same
 * open flag in a state class of its own (589 `LX/0DEI;->A07`) and starts it false the same way, so
 * Open every reply thread never reached it. Its expand update can't be numbered from the sender as
 * the other section's is, because 591 makes the update in a factory with no arguments (`LX/0cJN;->A0g`).
 * The flag is told apart by the state's update method instead: expanding ORs true into it, so it's
 * the one boolean that method both reads and writes. The other one, whether the comment is folded
 * away, is only written.
 *
 * Replies sent along: for some comments the server's answer already holds a reply or two. The
 * section then draws the thread as open whatever its flag says, but the ExpandedReplySection it
 * draws hasn't been told to load (589 `LX/0Aqt`'s A0L is the flag's), so in place of the paginated
 * list it draws those replies and a View more replies row under them, the row a closed thread uses.
 * A tap on it sends [LOAD_MORE_REPLIES], and only then does the list with its pager take over. Load
 * whole reply threads runs the pager and never saw that row. The row keeps its listener in a field,
 * and the listener an open thread gives it is the one class sending that update (589 `LX/0DQK`, 591
 * `LX/0GaX`). So first thing in the row's render the extension gets the row and that class.
 */

/** The name a sponsored post's comment section gives itself in its constructor. */
internal const val ADS_COMMENT_SECTION = "AdsCommentSection"

/** The update a tap on View more replies sends under replies the server sent along. */
internal const val LOAD_MORE_REPLIES = "updateState:ExpandedReplySection.onUserTriggerLoadMoreReplies"

internal const val LOAD_REST_OF_PREVIEW =
    "$EXTENSION_PACKAGE/comments/CommentSheetOptions;->loadRestOfPreview(Ljava/lang/Object;Ljava/lang/Class;)V"

private const val PATCH = "Comment sheet options"

private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

/**
 * The boolean of [state] its one update method, an instance (update)V method with a switch, both
 * reads and writes: what expanding the thread ORs true into. Refuses unless it's exactly one.
 */
internal fun expandedFlag(state: ClassDef): FieldReference {
    fun refuse(why: String): Nothing = throw PatchException("$PATCH: $why")
    val updates = state.methods.filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" && method.parameterTypes.size == 1 &&
            method.implementation?.instructions?.any { it.opcode == Opcode.PACKED_SWITCH || it.opcode == Opcode.SPARSE_SWITCH } == true
    }
    val update = updates.singleOrNull() ?: refuse("expected one update method on ${state.type}, found ${updates.size}")
    fun touched(opcode: Opcode) = update.implementation!!.instructions.filter { it.opcode == opcode }
        .mapNotNull { it.field() }.filter { it.definingClass == state.type }.associateBy { it.name }
    val written = touched(Opcode.IPUT_BOOLEAN)
    val both = touched(Opcode.IGET_BOOLEAN).filterKeys { it in written }.values
    return both.singleOrNull() ?: refuse("${update.descriptor()} reads and writes ${both.size} booleans of its state, not one")
}

/**
 * Where a sponsored post's comment starts its reply thread closed, from [sections], the classes
 * loading [ADS_COMMENT_SECTION]. [classes] reads its state. Null, with a warning, on a build this
 * doesn't fit, which keeps the rest of the patch.
 */
internal fun adsReplyThreads(sections: List<ClassDef>, classes: (Set<String>) -> Map<String, ClassDef>): ReplyThreads? = try {
    val section = sectionNamed(sections, ADS_COMMENT_SECTION)
    threadStart(section, expandedFlag(sectionState(section, classes)))
} catch (failure: PatchException) {
    patchLog.warning("${failure.message}. Open every reply thread leaves the comments of sponsored posts closed in this build")
    null
}

/**
 * The class of the listener an open thread gives its View more replies row, from [holders], the
 * classes loading [LOAD_MORE_REPLIES]: the one with an instance ()V method sending it and no other
 * like it, since the extension picks the method by that shape. Null, with a warning, otherwise.
 */
internal fun previewListener(holders: List<ClassDef>): ClassDef? {
    fun taps(method: Method) = !AccessFlags.STATIC.isSet(method.accessFlags) && method.name != "<init>" &&
        method.returnType == "V" && method.parameterTypes.isEmpty()
    val listener = holders.singleOrNull { owner ->
        val taps = owner.methods.filter(::taps)
        taps.size == 1 && methodsHolding(owner, LOAD_MORE_REPLIES).singleOrNull()?.descriptor() == taps.single().descriptor()
    }
    if (listener == null) {
        patchLog.warning(
            "$PATCH: expected one listener sending \"$LOAD_MORE_REPLIES\" among ${holders.size} classes. " +
                "Load whole reply threads leaves the first View more replies row for a tap in this build",
        )
    }
    return listener
}

/**
 * First thing in the View more replies row's render, hand the extension the row and the class of the
 * listener an open thread gives it. Nothing's in the locals yet, so v0 and v1 are free, and the row
 * is copied down first, its own register being past what the call can name.
 */
internal fun MutableMethod.loadRestOfPreview(listener: ClassDef) {
    if (AccessFlags.STATIC.isSet(accessFlags)) throw PatchException("$PATCH: ${descriptor()} is static, with no row to hand on")
    if (localRegisterCount() < 2) throw PatchException("$PATCH: ${descriptor()} has no two local registers for the hook")
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            const-class v1, ${listener.type}
            invoke-static { v0, v1 }, $LOAD_REST_OF_PREVIEW
        """,
    )
}
