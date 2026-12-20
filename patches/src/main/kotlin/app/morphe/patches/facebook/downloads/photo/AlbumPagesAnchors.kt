/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.downloads.photo

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

/**
 * Where Facebook's own GraphQL client runs a query, so Download under a big album's post can fetch
 * the photos the feed didn't send (#702), on 589 and 590.
 *
 * The photo viewer pages an album through kept classes: MediaFetcherConstructionRuleHelper picks
 * SetTokenMediaQuery for an attachment with a media set token, whose `(String, int)` method builds
 * the request for the page after a cursor and whose `(GraphQLResult)` method reads the answer into
 * a PageResult. The extension asks those itself. What it can't reach is the client that runs the
 * request, which lives in obfuscated classes, so the patch copies how the connection controller's
 * kept `startFetchRequest` runs one: a static call turning the query into a request (the class's
 * one static method loading the "Use createMutationRequest() instead." string, 589 `LX/02Cm;->A00`),
 * a static call answering the session's executor (589 `LX/01lP;->A02`, 590 `LX/07aN;->A0F`), and
 * the static call running the request on it, answering a SettableFuture (589 `LX/07co;->A0r`, 590
 * `LX/02nI;->A00`, which also takes the Executor read from a static field right before it).
 */
internal const val START_FETCH_REQUEST = "startFetchRequest"

/** The string only `startFetchRequest` loads. */
internal const val ONGOING_FETCHES = "Operation in %s session not contained in ongoing fetches"

/** The string the request's factory loads when it's handed a mutation. */
internal const val QUERY_REQUEST =
    "Trying to create a GraphQLRequest from a TypedGraphQLMutationString. Use createMutationRequest() instead."

/** The viewer's paginated query, whose `(String, int)` method answers the type the factory takes. */
internal const val PAGINATED_MEDIA_QUERY = "Lcom/facebook/photos/mediafetcher/query/PaginatedMediaQuery;"

internal const val ALBUM_PAGES = "$EXTENSION_PACKAGE/download/AlbumPages;"

/** The extension's stub the patch fills with the client's run, and the one answering it's filled. */
internal const val ALBUM_PAGE_STUB = "runQuery"
internal const val ALBUM_PAGES_FILLED = "filled"

/** The helper the patch adds to `startFetchRequest`'s class, which the stub calls. */
internal const val ALBUM_PAGE_HELPER = "hushfacebookAlbumPage"

private const val SESSION_TYPE = "Lcom/facebook/auth/usersession/FbUserSession;"
private const val FUTURE_TYPE = "Lcom/google/common/util/concurrent/SettableFuture;"
private const val EXECUTOR_TYPE = "Ljava/util/concurrent/Executor;"
private const val ANY = "Ljava/lang/Object;"

/** How `startFetchRequest` runs a request, and the factory that makes one from a query. */
internal data class AlbumPageRun(
    /** `startFetchRequest`'s class, which gets the helper. */
    val owner: String,
    /** The static factory turning a query into a request. */
    val request: MethodReference,
    /** The static call answering the session's executor. */
    val executor: MethodReference,
    /** The static call running a request on it, answering a SettableFuture. */
    val run: MethodReference,
    /** The static field 590's run reads its Executor from; null where the run takes two. */
    val callbacks: FieldReference?,
)

/** The connection controller's fetch: an instance method by the kept name taking a session first. */
internal fun isStartFetchRequest(method: Method): Boolean =
    method.name == START_FETCH_REQUEST && method.returnType == "V" && method.implementation != null &&
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.size == 5 &&
        method.parameterTypes.all { it.toString().startsWith("L") } &&
        method.parameterTypes[0].toString() == SESSION_TYPE && loads(method, ONGOING_FETCHES)

/**
 * The request factory: a public static method of one object parameter answering its own class and
 * loading [QUERY_REQUEST].
 */
internal fun isQueryRequest(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags) &&
        method.parameterTypes.size == 1 && method.parameterTypes[0].toString().startsWith("L") &&
        method.returnType == method.definingClass && loads(method, QUERY_REQUEST)

/**
 * How [fetch] runs its request, with [factory] making one. Null unless the factory makes the
 * request type [fetch] takes fourth from [query], the type the paginated query's builder answers;
 * exactly one static call takes the session alone and its answer goes to exactly one static call
 * that takes it and the request (and, on 590, an Executor read from a static field right before)
 * and answers a SettableFuture.
 */
internal fun albumPageRun(fetch: Method, factory: Method, query: String): AlbumPageRun? {
    val requestType = fetch.parameterTypes[3].toString()
    if (factory.definingClass != requestType || factory.parameterTypes[0].toString() != query) return null
    val implementation = fetch.implementation ?: return null
    val code = implementation.instructions.toList()
    // Every parameter is an object, so `this` and the five take a register each.
    val first = implementation.registerCount - 6
    val session = first + 1
    val request = first + 4

    val asked = code.indices.filter { isSessionCall(code[it], session) && code.getOrNull(it + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT }
        .singleOrNull() ?: return null
    val executor = (code[asked + 1] as OneRegisterInstruction).registerA
    val ran = code.indices.filter { it > asked && isRunCall(code[it], executor, request) }.singleOrNull() ?: return null
    val run = code[ran].called()!!
    val callbacks = if (run.parameterTypes.size == 3) {
        val read = code[ran - 1]
        if (read.opcode != Opcode.SGET_OBJECT || (read as OneRegisterInstruction).registerA != (code[ran] as FiveRegisterInstruction).registerE) {
            return null
        }
        ((read as ReferenceInstruction).reference as? FieldReference)?.takeIf { it.type.startsWith("L") } ?: return null
    } else {
        null
    }
    return AlbumPageRun(fetch.definingClass, factory.reference(), code[asked].called()!!, run, callbacks)
}

/** A static call of one object parameter, [session], answering an object. */
private fun isSessionCall(instruction: Instruction, session: Int): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val method = instruction.called() ?: return false
    val call = instruction as FiveRegisterInstruction
    return call.registerCount == 1 && call.registerC == session && method.returnType.startsWith("L") &&
        method.parameterTypes.single().toString().startsWith("L")
}

/** A static call of ([executor], [request]) or ([executor], [request], Executor) answering a SettableFuture. */
private fun isRunCall(instruction: Instruction, executor: Int, request: Int): Boolean {
    if (instruction.opcode != Opcode.INVOKE_STATIC) return false
    val method = instruction.called() ?: return false
    val call = instruction as FiveRegisterInstruction
    val types = method.parameterTypes.map { it.toString() }
    if (method.returnType != FUTURE_TYPE || call.registerC != executor || call.registerD != request) return false
    return when (call.registerCount) {
        2 -> types.size == 2 && types.all { it.startsWith("L") }
        3 -> types.size == 3 && types[0].startsWith("L") && types[1].startsWith("L") && types[2] == EXECUTOR_TYPE
        else -> false
    }
}

private fun loads(method: Method, string: String): Boolean =
    method.implementation?.instructions?.any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string } == true

private fun Instruction.called() = (this as? ReferenceInstruction)?.reference as? MethodReference

/** [this] as a plain reference, which prints as its descriptor in smali. */
private fun Method.reference(): MethodReference =
    ImmutableMethodReference(definingClass, name, parameterTypes.map(CharSequence::toString), returnType)

/** The type the paginated query's one public `(String, int)` builder answers, or null. */
internal fun pagedQueryType(paginated: ClassDef?): String? =
    paginated?.methods?.filter {
        AccessFlags.PUBLIC.isSet(it.accessFlags) && !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;", "I") && it.returnType.startsWith("L")
    }?.singleOrNull()?.returnType

/** What Download under a big album's post does when the stub stays empty, for the patch log. */
internal const val PHOTO_WITHOUT_PAGES = "Download under a big album's post saves only the photos the post sent"

/**
 * Fills the extension's [ALBUM_PAGE_STUB] with Facebook's own run of a request, through a helper on
 * `startFetchRequest`'s class built the way that method runs one, and makes [ALBUM_PAGES_FILLED]
 * answer true. A build where the run isn't found keeps both as they were: the extension then never
 * asks for a page, and Download under a big album's post saves what the post sent, with the toast
 * saying the rest are in the album.
 */
internal fun fillAlbumPages(patch: String = PHOTO_PATCH) {
    val fetches = mutableListOf<Method>()
    val factories = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(ONGOING_FETCHES, QUERY_REQUEST)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(fetches, ::isStartFetchRequest)
        classDef.methods.filterTo(factories, ::isQueryRequest)
    }
    val query = pagedQueryType(classDefByOrNull(PAGINATED_MEDIA_QUERY))
    val fetch = fetches.singleOrNull()
    val factory = fetch?.let { found -> factories.singleOrNull { it.definingClass == found.parameterTypes[3].toString() } }
    val run = if (fetch != null && factory != null && query != null) albumPageRun(fetch, factory, query) else null
    val owner = run?.let { classDefByOrNull(it.owner) }
    if (run == null || owner == null || !AccessFlags.PUBLIC.isSet(owner.accessFlags)) {
        patchLog.warning(
            "$patch: Facebook's query client wasn't found (${fetches.size} fetches, ${factories.size} request " +
                "factories, paged query ${query ?: "missing"}), so $PHOTO_WITHOUT_PAGES",
        )
        return
    }
    val pages = mutableClassDefByOrNull(ALBUM_PAGES)
    val stub = pages?.methods?.singleOrNull {
        it.name == ALBUM_PAGE_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == ANY &&
            it.parameterTypes.map(CharSequence::toString) == listOf(ANY, ANY)
    }
    val filled = pages?.methods?.singleOrNull {
        it.name == ALBUM_PAGES_FILLED && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Z" &&
            it.parameterTypes.isEmpty()
    }
    if (stub == null || filled == null) {
        patchLog.warning("$patch: $ALBUM_PAGES has no static $ALBUM_PAGE_STUB(Object, Object) or $ALBUM_PAGES_FILLED(), so $PHOTO_WITHOUT_PAGES")
        return
    }
    mutableClassDefBy(run.owner).methods.add(albumPageHelper(run))
    // The answer goes back in p0, used by then.
    stub.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, ${run.owner}->$ALBUM_PAGE_HELPER($ANY$ANY)$ANY
            move-result-object p0
            return-object p0
        """,
    )
    filled.returnEarly(true)
}

/**
 * The helper: the request [found]'s factory makes from the query it's handed, run on the executor
 * of the session it's handed, answering the run's future. Three locals and two parameters.
 */
internal fun albumPageHelper(found: AlbumPageRun) = ImmutableMethod(
    found.owner,
    ALBUM_PAGE_HELPER,
    listOf(ANY, ANY).map { ImmutableMethodParameter(it, null, null) },
    ANY,
    AccessFlags.PUBLIC.value or AccessFlags.STATIC.value,
    null,
    null,
    MutableMethodImplementation(5),
).toMutable().apply {
    val callbacks = found.callbacks
    val run = if (callbacks == null) {
        "invoke-static { v1, v0 }, ${found.run}"
    } else {
        "sget-object v2, $callbacks\n            invoke-static { v1, v0, v2 }, ${found.run}"
    }
    addInstructions(
        0,
        """
            check-cast p0, ${found.request.parameterTypes[0]}
            invoke-static { p0 }, ${found.request}
            move-result-object v0
            check-cast p1, ${found.executor.parameterTypes[0]}
            invoke-static { p1 }, ${found.executor}
            move-result-object v1
            $run
            move-result-object v0
            return-object v0
        """,
    )
}
