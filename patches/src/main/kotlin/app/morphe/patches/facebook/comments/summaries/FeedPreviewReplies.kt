/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.summaries

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil

/*
 * The reply under the comment a feed post previews, for Hide Meta AI comment summaries (#460).
 * Read from 588, 2026-12-02, arm64; the obfuscated names here are for reviewers, the code never
 * writes one down.
 *
 * The socket under a post's buttons asks its plugins in order, and the inline summary comes right
 * before the inline comment plugins. Held, it lets the socket go on to one of those, which draws
 * one comment and under it a reply the server picked for it, with a "View N more replies" row.
 * Stock Facebook shows the summary there and no reply; the reply's commenter pictures, each with
 * its green active dot, squeeze into the comment's. So while the switch is on, that comment is
 * drawn alone.
 *
 * The component drawing that comment names itself [FEED_PREVIEW_COMMENT] in its constructor (588
 * `LX/05GX;`, built by the inline comment section `LX/05GV;`). Its render (`A1B`) reads the
 * comment's relevant_contextual_replies model, that model's nodes list, and asks the list
 * isEmpty(). A missing model and an empty list both jump to the branch that draws the comment
 * alone; otherwise the first node is drawn as the reply, with the View more replies row after it.
 * Nothing else in 588 draws from relevant_contextual_replies (its other readers build or compare the
 * model), and the comments sheet and a post's own page draw their comments through other
 * components, so they keep their replies.
 *
 * 588's Android 9 build (minapi28, storeless) moves that read out of the component: its render
 * (`LX/05MI;->A1A`) calls a helper of its own (`LX/05MK;->A01`, called from nowhere else), and the
 * same model, list and isEmpty() sit there. So when the component's own methods hold no check, the
 * methods it calls are read too, one call deep.
 *
 * Right after isEmpty's answer lands in its register, the extension is handed it and its answer
 * replaces it, so a yes takes Facebook's own no-reply branch.
 */

/** What the feed's preview comment names itself in its constructor. */
internal const val FEED_PREVIEW_COMMENT = "FeedBubbledContextualCommentComponent"

internal const val HIDES_PREVIEW_REPLY = "$META_AI_SUMMARIES->hidesPreviewReply(I)Z"

/** The GraphQL field of a comment holding the replies picked to show under it, as its tree keys it. */
internal val RELEVANT_REPLIES_FIELD = "relevant_contextual_replies".hashCode()

/** The GraphQL field of a connection holding its list. */
internal val NODES_FIELD = "nodes".hashCode()

/** Whether [classDef] names itself [FEED_PREVIEW_COMMENT] in its constructor. */
internal fun isFeedPreviewComment(classDef: ClassDef): Boolean =
    classDef.methods.any { it.name == "<init>" && holdsString(it, FEED_PREVIEW_COMMENT) }

/** The registers an invoke names, in order: the five-register form's or the range's. */
private fun invokeRegisters(instruction: Instruction): List<Int> = when (instruction) {
    is FiveRegisterInstruction -> listOf(
        instruction.registerC, instruction.registerD, instruction.registerE, instruction.registerF, instruction.registerG,
    ).take(instruction.registerCount)
    is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
    else -> emptyList()
}

/** The method [instruction] calls, or null when it calls none. */
private fun calledMethod(instruction: Instruction): MethodReference? =
    (instruction as? ReferenceInstruction)?.reference as? MethodReference

/**
 * The literal [register] holds at [index] when one of the few instructions before it loads one
 * there, or null when something else wrote it last or none is close.
 */
private fun literalLoaded(code: List<Instruction>, index: Int, register: Int): Int? {
    for (at in index - 1 downTo maxOf(0, index - 6)) {
        val instruction = code[at]
        if (instruction !is OneRegisterInstruction || !instruction.opcode.setsRegister()) continue
        if (instruction.registerA != register) continue
        return (instruction as? NarrowLiteralInstruction)?.narrowLiteral
    }
    return null
}

/** The register the object a call at [index] answers is moved into, or null when it isn't kept. */
private fun objectKept(code: List<Instruction>, index: Int): Int? =
    code.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT }?.let { (it as OneRegisterInstruction).registerA }

/**
 * The index of each move-result in [method] taking the answer of isEmpty() asked of a comment's
 * relevant replies list: a getCachedModel of [RELEVANT_REPLIES_FIELD], a getCachedModelList of
 * [NODES_FIELD] on the model it answered, and an isEmpty()Z on that list, its answer moved straight
 * into a register.
 */
internal fun previewReplyChecks(method: Method): List<Int> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    val sites = mutableListOf<Int>()
    var model: Int? = null
    var list: Int? = null
    for ((index, instruction) in code.withIndex()) {
        val call = calledMethod(instruction) ?: continue
        val registers = invokeRegisters(instruction)
        when {
            call.name == "getCachedModel" && registers.size > 1 &&
                literalLoaded(code, index, registers[1]) == RELEVANT_REPLIES_FIELD -> model = objectKept(code, index)
            call.name == "getCachedModelList" && model != null && registers.size > 1 && registers[0] == model &&
                literalLoaded(code, index, registers[1]) == NODES_FIELD -> list = objectKept(code, index)
            call.name == "isEmpty" && call.parameterTypes.isEmpty() && call.returnType == "Z" &&
                list != null && registers == listOf(list) -> {
                if (code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT) sites += index + 1
                list = null
            }
        }
    }
    return sites
}

/**
 * Each check of a comment's relevant replies the [preview] component makes, as the method holding
 * it and the index [previewReplyChecks] gives. Its own methods come first; only when none holds one
 * are the app methods they call read, one call deep, through [classOf].
 */
internal fun previewReplySites(preview: ClassDef, classOf: (String) -> ClassDef?): List<Pair<Method, Int>> {
    val own = preview.methods.flatMap { method -> previewReplyChecks(method).map { method to it } }
    if (own.isNotEmpty()) return own
    val called = preview.methods.asSequence()
        .flatMap { it.implementation?.instructions?.asSequence() ?: emptySequence() }
        .mapNotNull(::calledMethod)
        .filter { it.definingClass != preview.type && !it.definingClass.startsWith(EXTENSION_PACKAGE) }
        .distinctBy { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" }
        .toList()
    return called.mapNotNull { call ->
        classOf(call.definingClass)?.methods?.firstOrNull { MethodUtil.methodSignaturesMatch(it, call) }
    }.distinct().flatMap { method -> previewReplyChecks(method).map { method to it } }
}

/**
 * Right after the preview comment's render (or the helper it reads its replies in) reads whether
 * its relevant replies list is empty, the extension gets that answer and its answer replaces it. A
 * build where the component or its check can't be found keeps the summaries hidden, with a warning
 * that the comment in a summary's place keeps its reply there.
 */
internal fun hideFeedPreviewReplies(patch: String) {
    fun skip(why: String) =
        patchLog.warning("$patch: $why. The comment shown under a post keeps the reply Facebook picks for it in this build")
    val previews = classDefByStrings(FEED_PREVIEW_COMMENT, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }.filter(::isFeedPreviewComment)
    val preview = previews.singleOrNull()
        ?: return skip("expected one component naming itself $FEED_PREVIEW_COMMENT as it's built, found ${previews.size}")
    val sites = previewReplySites(preview) { classDefByOrNull(it) }
    val (render, index) = sites.singleOrNull()
        ?: return skip("expected one check of a comment's relevant replies in or under ${preview.type}, found ${sites.size}")
    val method = mutableClassDefBy(render.definingClass).findMutableMethodOf(render)
    val code = method.implementation!!.instructions
    // A branch onto what follows the answer would go past the hook.
    if (code.any { (it as? BuilderOffsetInstruction)?.target?.location?.index == index + 1 }) {
        return skip("something in ${render.definingClass}->${render.name} jumps past its relevant replies check")
    }
    val answer = (code[index] as OneRegisterInstruction).registerA
    val ask = if (answer > 15) {
        "invoke-static/range { v$answer .. v$answer }, $HIDES_PREVIEW_REPLY"
    } else {
        "invoke-static { v$answer }, $HIDES_PREVIEW_REPLY"
    }
    method.addInstructions(
        index + 1,
        """
            $ask
            move-result v$answer
        """,
    )
}
