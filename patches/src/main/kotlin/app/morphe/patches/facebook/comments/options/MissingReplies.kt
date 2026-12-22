/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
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
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Replies Facebook counts and doesn't send (D#336). Read from 589 and 591, 2026-12-21, arm64, with
 * the senders the same in 591's armeabi; the obfuscated names are for reviewers, the code never
 * writes one down.
 *
 * View replies: the sender behind the row (589 `LX/0IJp;->invoke`, 591 `LX/0AEg;->invoke`, a sponsored
 * post's in `LX/0eKM;` and `LX/0cNs;`) asks its section context for the section, stops when there's
 * none, and sends [EXPAND_REPLIES] or [EXPAND_ADS_REPLIES]. That section keeps the comment in the
 * feed props it was handed.
 *
 * The answer: ExpandedReplySection has one (event, Object)Object method (589 `LX/0Aqt;->A0q`, 591
 * `LX/0Dpx;->A0n`). What its loader hands over holds the loader's state, where the answer came from
 * and the answer. Once the state is IDLE_STATE it goes from the answer over three calls to the model
 * holding the page of replies, returning nothing at all when one of them is null, and lays out the
 * page's `list`. 590 and 591 read that page's `hasNextPage` in the same method. 589's model hands over
 * a PaginableList, a class made from the page's, and `hasNextPage` is read elsewhere. The query takes
 * the comment's feedback id and `replies_expansion_token`, a string the server made, and nothing
 * else, so an empty list can't be asked for another way from here.
 *
 * 591 adds a line of text for the case, "comment_replies_unavailable": drawn when the answer came
 * from the network, the list is empty, there are no more pages and the comment still counts replies,
 * behind a test some accounts are in. So the server does send these answers on purpose or not, and
 * Facebook knows the app shows nothing for them.
 */

/** The name a comment's open reply thread gives itself in its constructor. */
internal const val EXPANDED_REPLIES = "ExpandedReplySection"

/** The update a tap on View replies sends under a sponsored post. */
internal const val EXPAND_ADS_REPLIES = "updateState:AdsCommentSection.expandReplySection"

private const val MISSING_REPLIES = "$EXTENSION_PACKAGE/comments/MissingReplies;"
internal const val THREAD_TAPPED = "$MISSING_REPLIES->threadTapped(Ljava/lang/Object;)V"
internal const val THREAD_STARTS = "$MISSING_REPLIES->threadStarts(Ljava/lang/Object;)V"
internal const val THREAD_ANSWERED =
    "$MISSING_REPLIES->threadAnswered(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)V"

private const val PATCH = "Comment sheet options"
private const val OBJECT = "Ljava/lang/Object;"
private const val IMMUTABLE_LIST = "Lcom/google/common/collect/ImmutableList;"

private fun refuse(why: String): Nothing = throw PatchException("$PATCH: $why")

private fun Method.code() = implementation?.instructions?.toList().orEmpty()
private fun Instruction.call() = (this as? ReferenceInstruction)?.reference as? MethodReference
private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference
private fun Instruction.string() = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string

private val CALLS = setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

/**
 * Where [sender] has the section a tap on View replies is about to open: the index of the `if-eqz`
 * on it, and its register. It's the last no-argument call whose object the sender checks for null
 * before loading [update].
 */
internal fun tappedSection(sender: Method, update: String): Pair<Int, Int> {
    val where = sender.descriptor()
    val code = sender.code()
    val sent = code.indices.filter { code[it].string() == update }.singleOrNull() ?: refuse("$where doesn't load \"$update\" once")
    val check = (sent downTo maxOf(2, sent - 16)).firstOrNull { index ->
        val made = code[index - 1]
        val call = code[index - 2]
        code[index].opcode == Opcode.IF_EQZ && made.opcode == Opcode.MOVE_RESULT_OBJECT && call.opcode in CALLS &&
            call.call()?.let { it.parameterTypes.isEmpty() && it.returnType.startsWith("L") } == true &&
            (made as OneRegisterInstruction).registerA == (code[index] as OneRegisterInstruction).registerA
    } ?: refuse("$where doesn't check its section before \"$update\"")
    if (!ranIntoOnlyFromBefore(sender, check)) refuse("$where has a jump to its section's check")
    return check to (code[check] as OneRegisterInstruction).registerA
}

/** The method an open thread takes its loader's answer in, and the calls from the answer down to its page of replies. */
internal class ThreadAnswer(val method: Method, val path: List<String>)

/**
 * [ThreadAnswer] from [sections], the classes loading [EXPANDED_REPLIES], with [classes] to look
 * others up in. The page is the class with a `hasNextPage` whose `list` the method reads, or one
 * made from it. The last call is the one that hands such a page over from a model the method gets
 * to, and the others are followed back from there, each time to the one no-argument interface call
 * returning the type the last was made on.
 */
internal fun threadAnswer(sections: List<ClassDef>, classes: (Set<String>) -> Map<String, ClassDef>): ThreadAnswer {
    val section = sectionNamed(sections, EXPANDED_REPLIES)
    val takers = section.methods.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == OBJECT && it.parameterTypes.size == 2 &&
            it.parameterTypes[1].toString() == OBJECT
    }
    val taker = takers.singleOrNull() ?: refuse("expected one method of ${section.type} taking an answer, found ${takers.size}")
    val where = taker.descriptor()
    val lists = taker.code().mapNotNull { it.field() }.filter { it.name == "list" && it.type == IMMUTABLE_LIST }
        .map { it.definingClass }.toSet()
    val pages = classes(lists).values.filter { page -> page.fields.any { it.name == "hasNextPage" && it.type == "Z" } }
    val page = pages.singleOrNull()?.type ?: refuse("$where reads its replies from ${pages.size} kinds of page, not one")
    val calls = taker.code().filter { it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_INTERFACE_RANGE }
        .mapNotNull { it.call() }.filter { it.parameterTypes.isEmpty() && it.returnType.startsWith("L") }
        .distinctBy { "${it.definingClass}->${it.name}:${it.returnType}" }
    val getters = classes(calls.map { it.returnType }.toSet()).values.flatMap { it.methods }
        .filter { it.parameterTypes.isEmpty() && it.returnType.startsWith("L") }
    val made = classes(getters.map { it.returnType }.toSet()).values.filter { it.superclass == page }.map { it.type }
    val last = getters.filter { it.returnType == page || it.returnType in made }
        .let { it.singleOrNull() ?: refuse("$where gets to ${it.size} models with a page of replies, not one") }
    val path = ArrayDeque(listOf(last.name))
    var wanted = last.definingClass
    while (true) {
        val into = calls.filter { it.returnType == wanted }
        if (into.isEmpty()) break
        val call = into.singleOrNull() ?: refuse("$where reaches its replies ${into.size} ways")
        path.addFirst(call.name)
        wanted = call.definingClass
        if (path.size > 6) refuse("$where goes round in circles on the way to its replies")
    }
    if (path.size < 2) refuse("$where has no way from its answer to its replies")
    if (taker.localRegisterCount() < 3) refuse("$where has no three local registers for the hook")
    return ThreadAnswer(taker, path.toList())
}

/** Hands the extension the section a tap on View replies opens, in front of the sender's own check of it. */
internal fun MutableMethod.noteReplyTap(update: String) {
    val (check, section) = tappedSection(this, update)
    addInstructions(check, "invoke-static/range { v$section .. v$section }, $THREAD_TAPPED")
}

/** First thing where an open thread takes its loader's answer, hands the extension the section, the answer and its calls. */
internal fun MutableMethod.noteReplyAnswer(answer: ThreadAnswer) {
    addInstructions(
        0,
        """
            move-object/from16 v0, p0
            move-object/from16 v1, p2
            const-string v2, "${answer.path.joinToString(",")}"
            invoke-static { v0, v1, v2 }, $THREAD_ANSWERED
        """,
    )
}

/** First thing as a comment's state is set up, hands the extension its section. */
internal fun MutableMethod.noteReplyStart() {
    if (AccessFlags.STATIC.isSet(accessFlags)) refuse("${descriptor()} is static, with no section to hand on")
    addInstructions(0, "invoke-static/range { p0 .. p0 }, $THREAD_STARTS")
}

/**
 * The hooks behind Open missing replies on the web, and the debug log's word on what became of a
 * tap on View replies. [starts] are the methods Open every reply thread already hooks, and [holders]
 * finds the classes loading a string. A build this doesn't fit warns and keeps the rest of the patch.
 */
internal fun watchMissingReplies(starts: List<Method>, holders: (String) -> List<ClassDef>) {
    fun mutable(method: Method) = mutableClassDefBy(method.definingClass).methods.single { it.descriptor() == method.descriptor() }
    try {
        val answer = threadAnswer(holders(EXPANDED_REPLIES)) { types ->
            types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type }
        }
        val senders = listOf(EXPAND_REPLIES, EXPAND_ADS_REPLIES).associateWith { update ->
            holders(update).flatMap { methodsHolding(it, update) }.distinctBy { it.descriptor() }
        }
        val own = senders.getValue(EXPAND_REPLIES).singleOrNull()
            ?: refuse("expected one sender of \"$EXPAND_REPLIES\", found ${senders.getValue(EXPAND_REPLIES).size}")
        tappedSection(own, EXPAND_REPLIES)
        mutable(answer.method).noteReplyAnswer(answer)
        mutable(own).noteReplyTap(EXPAND_REPLIES)
        starts.forEach { mutable(it).noteReplyStart() }
        val ads = senders.getValue(EXPAND_ADS_REPLIES).singleOrNull()
        if (ads == null) {
            patchLog.warning("$PATCH: no one sender of \"$EXPAND_ADS_REPLIES\". Open missing replies on the web leaves sponsored posts alone in this build")
        } else {
            mutable(ads).noteReplyTap(EXPAND_ADS_REPLIES)
        }
    } catch (failure: PatchException) {
        patchLog.warning("${failure.message}. Open missing replies on the web does nothing in this build")
    }
}
