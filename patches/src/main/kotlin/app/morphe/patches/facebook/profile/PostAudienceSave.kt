/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.resignedtrust.FB_USER_SESSION
import app.morphe.util.returnEarly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * Who can see a post, changed from the list of your posts (#635), read from 591 on 2026-12-31.
 *
 * Facebook's own screen for it is EditStoryPrivacyActivity, a kept class. Its Back sends the
 * SetStoryPrivacyCoreMutation: an input holding the post's id as node_id and, as privacy, the
 * audience ("SELF", "FRIENDS", "EVERYONE" as base_state) with empty allow and deny lists. Everything
 * that call is made of sits in that one method, each piece next to a string of Facebook's that names
 * it, and the request itself is made from constants alone. So the code below reads the pieces and
 * the constants there and makes the same call from OwnPosts, with the post and the audience handed
 * in. A build that sends it another way gets no button, and the list goes on deleting.
 */

/** Facebook's screen for who can see a post or an album. */
internal const val AUDIENCE_SCREEN = "Lcom/facebook/privacy/audience/edit/EditStoryPrivacyActivity;"

/** What that screen sends when it's left with another audience. */
internal const val AUDIENCE_MUTATION = "SetStoryPrivacyCoreMutation"

internal const val AUDIENCE_HELPER = "hushfacebookSendAudience"

private const val CALL_INPUT = "Lcom/facebook/graphql/calls/GraphQlCallInput;"
private const val PARAM_SET = "Lcom/facebook/graphql/query/GraphQlQueryParamSet;"
private const val LISTENABLE_FUTURE = "Lcom/google/common/util/concurrent/ListenableFuture;"
private const val AUDIENCE_STRING = "Ljava/lang/String;"
private const val AUDIENCE_OBJECT = "Ljava/lang/Object;"

/** The first register the helper keeps the request and its arguments in. */
private const val REQUEST_AT = 5

/** The pieces of Facebook's call, and [arguments], the lines that load the request's constants. */
internal class AudienceSave(
    val input: MethodReference,
    val inputKind: Int,
    val putList: MethodReference,
    val putString: MethodReference,
    val trees: FieldReference,
    val newTree: MethodReference,
    val putValue: MethodReference,
    val inputTree: MethodReference,
    val putTree: MethodReference,
    val putParam: MethodReference,
    val request: MethodReference,
    val arguments: List<String>,
    val requestParams: FieldReference,
    val call: MethodReference,
    val runner: MethodReference,
    val executor: FieldReference,
    val send: MethodReference,
    val answer: MethodReference,
) {
    /** Registers the request and its arguments take. */
    val words = 1 + request.parameterTypes.sumOf { width(it.toString()) }
}

private fun width(type: String) = if (type == "J" || type == "D") 2 else 1

private fun MethodReference.takes() = parameterTypes.map(CharSequence::toString)

/** Facebook's audience save, or null on a build that doesn't send it from its own screen this way. Changes nothing. */
internal fun findAudienceSave(): AudienceSave? =
    classDefByOrNull(AUDIENCE_SCREEN)?.methods?.singleOrNull { holdsString(it, AUDIENCE_MUTATION) }?.let(::audienceSave)

internal fun audienceSave(save: Method): AudienceSave? {
    val code = save.implementation?.instructions?.toList() ?: return null
    fun reference(at: Int) = (code[at] as? ReferenceInstruction)?.reference
    fun text(at: Int) = (reference(at) as? StringReference)?.string
    fun at(string: String) = code.indices.singleOrNull { text(it) == string }

    /** The nearest call after [from] that [fits], within a few instructions. */
    fun after(from: Int, fits: (MethodReference) -> Boolean): Int? =
        (from + 1..minOf(from + 12, code.lastIndex)).firstOrNull { at -> (reference(at) as? MethodReference)?.let(fits) == true }
    fun method(at: Int) = reference(at) as MethodReference

    val allow = at("allow") ?: return null
    val base = at("base_state") ?: return null
    val node = at("node_id") ?: return null
    val privacy = at("privacy") ?: return null
    val params = at("input") ?: return null
    val mutation = at(AUDIENCE_MUTATION) ?: return null

    // The privacy input: made with the number of its kind, then given two lists and the audience.
    val made = (allow - 1 downTo maxOf(0, allow - 8)).firstOrNull { at ->
        (reference(at) as? MethodReference)?.let { it.name == "<init>" && it.takes() == listOf("I") } == true
    } ?: return null
    fun constant(at: Int, register: Int): Int? {
        var from = at
        var read = register
        repeat(6) {
            val writer = save.writersReaching(from, read).singleOrNull()?.takeIf { it >= 0 } ?: return null
            val moved = code[writer]
            if (moved is TwoRegisterInstruction && moved.opcode.name.startsWith("move")) {
                from = writer
                read = moved.registerB
            } else {
                return writer
            }
        }
        return null
    }
    val kind = (code[made] as? FiveRegisterInstruction)?.registerD?.let { constant(made, it) }
        ?.let { code[it] as? WideLiteralInstruction }?.wideLiteral?.toInt() ?: return null
    val putList = after(allow) { it.definingClass == CALL_INPUT && it.takes() == listOf(AUDIENCE_STRING, "Ljava/util/List;") } ?: return null
    val putString = after(base) { it.definingClass == CALL_INPUT && it.takes() == listOf(AUDIENCE_STRING, AUDIENCE_STRING) } ?: return null

    // The mutation's input: a tree of Facebook's own with the post's id and the privacy input in it.
    val trees = (node - 1 downTo maxOf(0, node - 6)).firstNotNullOfOrNull { at ->
        (reference(at) as? FieldReference)?.takeIf { code[at].opcode == Opcode.SGET_OBJECT && it.definingClass == CALL_INPUT }
    } ?: return null
    val newTree = after(node) { it.definingClass == trees.type && it.takes().isEmpty() } ?: return null
    val tree = method(newTree).returnType
    val putValue = after(newTree) { it.takes() == listOf(tree, AUDIENCE_OBJECT, AUDIENCE_STRING) } ?: return null
    val inputTree = after(privacy) { it.definingClass == CALL_INPUT && it.takes().isEmpty() && it.returnType == tree } ?: return null
    val putTree = after(inputTree) { it.definingClass == tree && it.takes().size == 2 && it.takes()[1] == AUDIENCE_STRING } ?: return null
    val putParam = after(params) { it.takes().drop(1) == listOf(PARAM_SET, AUDIENCE_STRING) } ?: return null

    // The request, made from constants alone, and the way it's sent.
    val request = (mutation + 1..minOf(mutation + 14, code.lastIndex)).firstOrNull {
        code[it] is RegisterRangeInstruction && (reference(it) as? MethodReference)?.name == "<init>"
    } ?: return null
    val takes = method(request).takes()
    var from = (code[request] as RegisterRangeInstruction).startRegister + 1
    var into = REQUEST_AT + 1
    val arguments = takes.map { type ->
        val loaded = constant(request, from)?.let { load(code[it], type, into) } ?: return null
        from += width(type)
        into += width(type)
        loaded
    }
    val requestParams = (request + 1..minOf(request + 6, code.lastIndex)).firstNotNullOfOrNull { at ->
        (reference(at) as? FieldReference)?.takeIf { code[at].opcode == Opcode.IPUT_OBJECT && it.type == PARAM_SET }
    } ?: return null
    val call = after(request) { it.name == "<init>" && it.takes() == listOf(method(request).definingClass) } ?: return null
    val runner = after(call) { it.takes().size == 1 && it.returnType.startsWith("L") } ?: return null
    val executor = (runner + 1..minOf(runner + 6, code.lastIndex)).firstNotNullOfOrNull { at ->
        (reference(at) as? FieldReference)?.takeIf { code[at].opcode == Opcode.SGET_OBJECT }
    } ?: return null
    val send = after(runner) { it.takes().size == 3 && it.takes().first() == method(runner).returnType } ?: return null
    val answer = after(send) { it.takes() == listOf(LISTENABLE_FUTURE) && it.returnType.startsWith("L") } ?: return null
    if (listOf(putValue, putParam, runner, send, answer).any { code[it].opcode != Opcode.INVOKE_STATIC }) return null

    return AudienceSave(
        method(made), kind, method(putList), method(putString), trees, method(newTree), method(putValue),
        method(inputTree), method(putTree), method(putParam), method(request), arguments, requestParams,
        method(call), method(runner), executor, method(send), method(answer),
    )
}

/** The line that puts what [source] loads, a constant for a parameter of [type], into register [into], or null. */
private fun load(source: com.android.tools.smali.dexlib2.iface.instruction.Instruction, type: String, into: Int): String? {
    val number = (source as? WideLiteralInstruction)?.wideLiteral
    if (number != null) return when {
        type == "J" -> "const-wide v$into, ${number}L"
        type.length == 1 -> "const v$into, ${number.toInt()}"
        number == 0L -> "const/16 v$into, 0"
        else -> null
    }
    return when (val held = (source as? ReferenceInstruction)?.reference) {
        is StringReference -> held.string.takeIf { type == AUDIENCE_STRING && it.matches(Regex("[A-Za-z0-9_-]+")) }
            ?.let { "const-string v$into, \"$it\"" }
        is TypeReference -> "const-class v$into, ${held.type}".takeIf { source.opcode == Opcode.CONST_CLASS }
        is FieldReference -> "sget-object v$into, $held".takeIf { source.opcode == Opcode.SGET_OBJECT }
        else -> null
    }
}

/**
 * Facebook's call as a method of OwnPosts: (session, the post's id, the audience) answers its
 * future. A method of its own, since the request alone takes fifteen registers in a row. People
 * tagged in the post aren't added to the audience, as with Facebook's own switch for that off.
 */
internal fun audienceHelper(save: AudienceSave): MutableMethod = ImmutableMethod(
    OWN_POSTS,
    AUDIENCE_HELPER,
    listOf(AUDIENCE_OBJECT, AUDIENCE_STRING, AUDIENCE_STRING).map { ImmutableMethodParameter(it, null, null) },
    AUDIENCE_OBJECT,
    AccessFlags.PRIVATE.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(REQUEST_AT + save.words + 3),
).toMutable().apply {
    addInstructions(
        0,
        """
            new-instance v0, ${save.input.definingClass}
            const v1, ${save.inputKind}
            invoke-direct { v0, v1 }, ${save.input}
            invoke-static {}, Ljava/util/Collections;->emptyList()Ljava/util/List;
            move-result-object v2
            const-string v1, "allow"
            invoke-virtual { v0, v1, v2 }, ${save.putList}
            const-string v1, "deny"
            invoke-virtual { v0, v1, v2 }, ${save.putList}
            const-string v1, "base_state"
            move-object/from16 v2, p2
            invoke-virtual { v0, v1, v2 }, ${save.putString}
            const-string v1, "tag_expansion_state"
            const-string v2, "UNSPECIFIED"
            invoke-virtual { v0, v1, v2 }, ${save.putString}
            sget-object v3, ${save.trees}
            invoke-virtual { v3 }, ${save.newTree}
            move-result-object v3
            const-string v1, "node_id"
            move-object/from16 v2, p1
            invoke-static { v3, v2, v1 }, ${save.putValue}
            invoke-virtual { v0 }, ${save.inputTree}
            move-result-object v2
            const-string v1, "privacy"
            invoke-virtual { v3, v2, v1 }, ${save.putTree}
            new-instance v4, $PARAM_SET
            invoke-direct { v4 }, $PARAM_SET-><init>()V
            const-string v1, "input"
            invoke-static { v3, v4, v1 }, ${save.putParam}
            new-instance v$REQUEST_AT, ${save.request.definingClass}
            ${save.arguments.joinToString("\n            ")}
            invoke-direct/range { v$REQUEST_AT .. v${REQUEST_AT + save.words - 1} }, ${save.request}
            iput-object v4, v$REQUEST_AT, ${save.requestParams}
            new-instance v0, ${save.call.definingClass}
            invoke-direct { v0, v$REQUEST_AT }, ${save.call}
            move-object/from16 v1, p0
            check-cast v1, $FB_USER_SESSION
            invoke-static { v1 }, ${save.runner}
            move-result-object v1
            sget-object v2, ${save.executor}
            invoke-static { v1, v0, v2 }, ${save.send}
            move-result-object v0
            invoke-static { v0 }, ${save.answer}
            move-result-object v0
            return-object v0
        """,
    )
}

/** Fills OwnPosts' audience stubs, or leaves them, and the button out, on a build without [save]. */
internal fun fillAudience(save: AudienceSave?) {
    if (save == null) return
    val extension = mutableClassDefBy(OWN_POSTS)
    val change = extension.methods.single {
        it.name == "sendAudience" && it.parameterTypes.map(CharSequence::toString) ==
            listOf(AUDIENCE_OBJECT, AUDIENCE_STRING, AUDIENCE_STRING)
    }
    extension.methods.add(audienceHelper(save))
    change.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p2 }, $OWN_POSTS->$AUDIENCE_HELPER($AUDIENCE_OBJECT$AUDIENCE_STRING$AUDIENCE_STRING)$AUDIENCE_OBJECT
            move-result-object p0
            return-object p0
        """,
    )
    // Last, so the button never shows over a call this build couldn't fill.
    extension.methods.single { it.name == "audiencePatched" }.returnEarly(true)
}
