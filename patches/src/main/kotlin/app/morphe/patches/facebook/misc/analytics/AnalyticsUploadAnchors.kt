/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.tableStringAt
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.util.ControlFlow
import app.morphe.util.findFreeRegister
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Where Facebook uploads its app analytics, on the 577 to 582 builds.
 *
 * XAnalytics is the native event logger much of the app logs through. Its Java side keeps its
 * names: XAnalyticsNative's kickOffUpload() and resumeUploading(String) are native methods, and each
 * has one caller. NativeXAnalyticsAppJobHandler schedules a runnable every three minutes while the
 * app is in the foreground, and its run() flushes the buffer and then calls kickOffUpload().
 * NativeXAnalyticsLowPriorityInit sets the uploader's network stack during start-up and then calls
 * resumeUploading(). The hook goes just before each call and skips it on a yes.
 *
 * Papaya is Meta's on-device learning. FBPapayaJobService keeps its name; onStartJob is declared on
 * it (577, 580) or on its renamed superclass (581, 582's `LX/PFS;`). It asks Facebook's config whether Papaya is on
 * and, when it isn't, returns false straight away with nothing started. The hook passes that answer
 * through the extension, so a held job takes Facebook's own off path.
 */
internal const val PATCH = "Hold back analytics uploads"

internal const val PAPAYA_SERVICE = "Lcom/facebook/papaya/fb/client/services/FBPapayaJobService;"

/** The config the Papaya job's start reads before it asks whether Papaya is on. */
internal const val PAPAYA_CONFIG = "papayaConfig"

internal const val JOB_PARAMETERS = "Landroid/app/job/JobParameters;"

internal const val XANALYTICS = "Lcom/facebook/xanalytics/XAnalyticsNative;"
internal const val APP_JOB_HANDLER = "Lcom/facebook/xanalytics/provider/NativeXAnalyticsAppJobHandler;"
internal const val LOW_PRIORITY_INIT = "Lcom/facebook/xanalytics/provider/NativeXAnalyticsLowPriorityInit;"
internal const val KICK_OFF_UPLOAD = "kickOffUpload"
internal const val RESUME_UPLOADING = "resumeUploading"
internal const val RUNNABLE = "Ljava/lang/Runnable;"

private const val ANALYTICS_UPLOADS = "$EXTENSION_PACKAGE/misc/AnalyticsUploads;"
internal const val HOLD_XANALYTICS = "$ANALYTICS_UPLOADS->holdXAnalyticsUpload()Z"
internal const val HOLD_XANALYTICS_RESUME = "$ANALYTICS_UPLOADS->holdXAnalyticsResume()Z"
internal const val PAPAYA_ON = "$ANALYTICS_UPLOADS->papayaOn(Z)Z"
internal const val ANALYTICS2_JOB_RAN = "com.facebook.analytics2.action.UPLOAD_JOB_RAN"
internal const val OBSERVE_ANALYTICS2_RETRY = "$ANALYTICS_UPLOADS->observeAnalytics2Retry(Z)V"
internal const val START_AMEND = "event.streaming.started.amend"
internal const val OBSERVE_GROUP_STREAM = "$ANALYTICS_UPLOADS->observeGroupStream(Ljava/lang/String;)V"
internal const val GROUP_LOGGER = "Lcom/facebook/falco/fabric/FFSingletonJNILogger;"
private const val EVENT = "(JLjava/lang/String;JZJZJJLjava/lang/String;Ljava/lang/String;)V"
private const val BATCH = "([JI[Ljava/lang/String;[J[J[J[Ljava/lang/String;[Ljava/lang/String;[I"
private const val DECISION = "Lcom/facebook/falco/fabric/FFSingletonJNILogger\$CollectionControlDecision;"
private const val ENQUEUE = "$GROUP_LOGGER->nativeEnqueueEvent(JLjava/lang/String;JJJLjava/lang/String;Ljava/lang/String;IZZ)V"
private const val COMPRESSED = "$GROUP_LOGGER->logBatchedCompressed(ILjava/nio/ByteBuffer;I)V"
private val groupObservers = mapOf(
    "$GROUP_LOGGER->logWithPlatformSampling$EVENT" to "observeGroupLog",
    "$GROUP_LOGGER->log$EVENT" to "observeGroupLog",
    "$GROUP_LOGGER->logWithCollectionControlDecision(JLjava/lang/String;JZJJLjava/lang/String;${DECISION}Ljava/lang/String;)V" to "observeGroupLog",
    "$GROUP_LOGGER->logBatched${BATCH})V" to "observeGroupBatch",
    "$GROUP_LOGGER->logBatchedMixed${BATCH}[Z)V" to "observeGroupBatch",
    ENQUEUE to "observeGroupPersistence",
)

private fun Method.groupLogCalls() = voidCalls(Opcode.INVOKE_STATIC_RANGE).filter { it.second.toString() in groupObservers }
internal fun Method.logsGroupEvents() = if (returnType == "Z") voidCalls(Opcode.INVOKE_STATIC).any { it.second.toString() == COMPRESSED }
    else groupLogCalls().isNotEmpty()

/** Verify the compressed record's field against the name passed to the native queue. */
internal fun Method.groupQueueName(): String? {
    val at = groupLogCalls().singleOrNull { it.second.toString() == ENQUEUE }?.first ?: return null
    val code = implementation!!.instructions.toList()
    val field = writersReaching(at, code[at].callRegisters()[2]).singleOrNull() ?: return null
    val read = code.getOrNull(field)?.takeIf { it.opcode == Opcode.IGET_OBJECT } ?: return null
    return (read as ReferenceInstruction).reference.toString()
}

/** The third argument word is the event name or names. Only pass those after a normal return.
 * OneFabric's handler contains several alternative calls in each method. */
internal fun MutableMethod.observeGroupLog(): Boolean {
    val code = implementation?.instructions?.toList() ?: return false
    if (code.any { (it as? ReferenceInstruction)?.reference.toString().startsWith("$ANALYTICS_UPLOADS->observeGroup") }) return false
    if (returnType == "Z") return observeGroupCompression(code)
    val calls = groupLogCalls()
    if (calls.isEmpty()) return false
    for ((at, call) in calls.asReversed()) {
        val name = code[at].callRegisters()[2]
        val hook = groupObservers.getValue(call.toString())
        val type = if (hook == "observeGroupBatch") "[Ljava/lang/String;" else "Ljava/lang/String;"
        addInstructions(at + 1, "invoke-static/range {v$name .. v$name}, $ANALYTICS_UPLOADS->${hook}($type)V")
    }
    return true
}

/** A compressed send has no separate event names. Count only a successful append, using the
 * first String encoded (the name). Never read the second String or anything in the buffer.
 * 591 (LX/08sq;->A02) checks the event's own bytes in front of the first String. */
private fun MutableMethod.observeGroupCompression(code: List<Instruction>): Boolean {
    if (!logsGroupEvents() || code.size < 12 || parameterTypes.size != 1) return false
    fun ref(at: Int) = (code[at] as? ReferenceInstruction)?.reference?.toString()
    val encoded = code.indices.filter { ref(it) == "Ljava/lang/String;->getBytes(Ljava/nio/charset/Charset;)[B" }
    if (encoded.size != 2) return false
    fun source(call: Int) = writersReaching(call, code[call].callRegisters().first()).singleOrNull()?.takeIf { it >= 0 }
    val first = source(encoded[0]) ?: return false
    val second = source(encoded[1]) ?: return false
    val read = code[first] as? TwoRegisterInstruction ?: return false
    val field = ref(first) ?: return false
    val at = code.lastIndex - 1
    val result = code[at] as? OneRegisterInstruction ?: return false
    if (read.opcode != Opcode.IGET_OBJECT || read.registerB != implementation!!.registerCount - 1 ||
        !field.startsWith("${parameterTypes[0]}->") || !field.endsWith(":Ljava/lang/String;") ||
        code[second].opcode != Opcode.IGET_OBJECT || ref(second) == field || writersReaching(at, read.registerB) != listOf(-1) ||
        result.opcode != Opcode.RETURN || read.registerA == result.registerA || code.last().opcode != Opcode.RETURN ||
        code[at - 1].opcode != Opcode.IPUT || code[at - 2].opcode != Opcode.ADD_INT_LIT8 ||
        (code[at - 3] as? NarrowLiteralInstruction)?.narrowLiteral != 1 ||
        writersReaching(at, result.registerA) != listOf(at - 3) ||
        ref(at - 5) != "Ljava/nio/ByteBuffer;->put([B)Ljava/nio/ByteBuffer;"
    ) return false
    addInstructions(at, """
        iget-object v${read.registerA}, v${read.registerB}, $field
        invoke-static { v${read.registerA} }, $ANALYTICS_UPLOADS->observeGroupCompressed(Ljava/lang/String;)V
    """)
    return true
}

private const val STREAM_REF = "Lcom/facebook/realtime/requeststream/streamref/"
private const val AMEND = "${STREAM_REF}NativeStream;->nativeAmendWithAck([BLjava/lang/String;" +
    "${STREAM_REF}AmendmentOptions;)Lcom/google/common/util/concurrent/ListenableFuture;"

/** Match both uses of the event name. The adjacent trace ID and the native call's arguments
 * never reach the observer. Keep the returned future and both of its callbacks intact. */
internal fun MutableMethod.observeGroupStream(): Boolean {
    if (name != "handleMessage" || returnType != "V" || parameterTypes.singleOrNull()?.toString() != "Landroid/os/Message;") return false
    val code = implementation?.instructions?.toList() ?: return false
    fun ref(i: Int) = (code.getOrNull(i) as? ReferenceInstruction)?.reference as? MethodReference
    if (code.indices.any { ref(it)?.toString() == OBSERVE_GROUP_STREAM }) return false
    val marker = code.indices.singleOrNull {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == START_AMEND
    } ?: return false
    val stamp = code.getOrNull(marker + 1) ?: return false
    val labels = stamp.callRegisters()
    if (stamp.opcode != Opcode.INVOKE_STATIC || labels.size != 4 ||
        labels[1] != (code[marker] as? OneRegisterInstruction)?.registerA || labels[2] == labels[3]) return false
    val send = code.indices.singleOrNull { ref(it).toString() == AMEND } ?: return false
    val result = code.getOrNull(send + 1) ?: return false
    if (send <= marker + 1 || code[send].opcode != Opcode.INVOKE_VIRTUAL ||
        result.opcode != Opcode.MOVE_RESULT_OBJECT) return false
    val log = code.indices.singleOrNull { i ->
        val method = ref(i) ?: return@singleOrNull false
        method.definingClass == "Lcom/facebook/realtime/falco/FalcoRequestStreamE2ELogger;" &&
            method.name == "logAmendmentSent"
    } ?: return false
    val event = labels[2]
    val logged = code[log].callRegisters().getOrNull(2) ?: return false
    val moved = writersReaching(log, logged).singleOrNull() ?: return false
    if (moved <= send + 1 || code[moved].opcode != Opcode.MOVE_OBJECT ||
        (code[moved] as TwoRegisterInstruction).registerB != event) return false
    val source = writersReaching(marker, event).singleOrNull() ?: return false
    if (source < 0 || code[source].opcode != Opcode.IGET_OBJECT ||
        writersReaching(send + 2, event) != listOf(source) || writersReaching(moved, event) != listOf(source)) return false
    addInstructions(send + 2, "invoke-static/range {v$event .. v$event}, $OBSERVE_GROUP_STREAM")
    return true
}

internal const val GROUP_CAPTURE = "event.captured"
internal const val OBSERVE_GROUP_QUEUE = "$ANALYTICS_UPLOADS->observeGroupQueue(Ljava/lang/String;)V"
internal const val OBSERVE_GROUP_DISPATCH = "$ANALYTICS_UPLOADS->observeGroupFeedDispatch(Ljava/lang/String;)V"
internal const val GRAPHQL_SERVICE_JNI = "Lcom/facebook/graphservice/fb/GraphQLServiceJNI;"
private const val GRAPH_INTERFACES = "Lcom/facebook/graphservice/interfaces"
private const val QUERY_TYPE = "$GRAPH_INTERFACES/GraphQLQuery;"
private const val TOKEN_TYPE = "$GRAPH_INTERFACES/GraphQLService\$Token;"

/**
 * Falco builds one record after its size check, then passes it to a local Handler. Read
 * only the name that also labels event.captured. The next String is a trace ID and must
 * never reach the extension. Nothing here identifies an upload or a Seen by update.
 */
internal fun MutableMethod.observeGroupQueue(): Boolean {
    if (returnType != "V" || parameterTypes.isNotEmpty() || !holdsString(this, "event.filters.exceeded_size")) return false
    val code = implementation?.instructions?.toList() ?: return false
    fun ref(i: Int) = (code.getOrNull(i) as? ReferenceInstruction)?.reference as? MethodReference
    if (code.indices.any { ref(it)?.toString() == OBSERVE_GROUP_QUEUE }) return false
    val captured = code.indices.singleOrNull {
        ((code[it] as? ReferenceInstruction)?.reference as? StringReference)?.string == GROUP_CAPTURE
    } ?: return false
    // The capture count takes the event name last, then the same accessor supplies
    // the record's first String. No value comes from the payload or the trace ID.
    val stamp = captured + 1
    val getter = ref(stamp + 1) ?: return false
    val name = (code.getOrNull(stamp + 2) as? OneRegisterInstruction)?.registerA ?: return false
    if (code[stamp].opcode != Opcode.INVOKE_DIRECT || code[stamp + 1].opcode != Opcode.INVOKE_STATIC ||
        code[stamp + 2].opcode != Opcode.MOVE_RESULT_OBJECT || getter.definingClass != definingClass ||
        getter.returnType != "Ljava/lang/String;" || getter.parameterTypes.map { it.toString() } != listOf(definingClass)) return false
    val before = code[stamp].callRegisters().lastOrNull() ?: return false
    val first = writersReaching(stamp, before).singleOrNull() ?: return false
    if (first < 1 || code[first].opcode != Opcode.MOVE_RESULT_OBJECT || ref(first - 1) != getter) return false
    val build = code.indices.singleOrNull { i ->
        val init = ref(i) ?: return@singleOrNull false
        i > stamp + 2 && code[i].opcode == Opcode.INVOKE_DIRECT_RANGE && init.name == "<init>" &&
            init.parameterTypes.size == 8 && init.parameterTypes.drop(2).map { it.toString() } ==
            listOf("Ljava/lang/String;", "Ljava/lang/String;", "J", "J", "J", "Z") &&
            code[i].callRegisters().getOrNull(3) == name
    } ?: return false
    val record = code[build].callRegisters().first()
    val type = ref(build)!!.definingClass
    val send = (build + 1 until code.lastIndex).singleOrNull { i ->
        val call = ref(i) ?: return@singleOrNull false
        code[i].opcode == Opcode.INVOKE_VIRTUAL && call.returnType == "V" &&
            call.parameterTypes.singleOrNull()?.toString() == type && code[i].callRegisters().lastOrNull() == record
    } ?: return false
    if (writersReaching(build, name) != listOf(stamp + 2) || writersReaching(send, name) != listOf(stamp + 2)) return false
    addInstructions(send + 1, "invoke-static/range {v$name .. v$name}, $OBSERVE_GROUP_QUEUE")
    return true
}

internal data class GroupDispatchSite(val saveAt: Int, val returnAt: Int, val name: Int, val spare: Int)

/**
 * Both overloads go through this dispatcher. It already reads queryName before the first try.
 * The fallback handler reuses that register, so keep the name in the unused final String slot.
 * Count only the normal return where both native calls hand back a token, outside every try.
 */
internal fun groupDispatchSite(method: Method): GroupDispatchSite? {
    if (method.definingClass != GRAPHQL_SERVICE_JNI || method.name != "handleQuery" ||
        AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != TOKEN_TYPE ||
        method.parameterTypes.map(Any::toString) != listOf(QUERY_TYPE, "$GRAPH_INTERFACES/GraphQLService\$DataCallbacks;",
            "Ljava/util/concurrent/Executor;", "Ljava/lang/String;")) return null
    val spare = (method.implementation ?: return null).registerCount - 1
    val flow = ControlFlow.of(method)
    val code = flow.instructions
    if (code.any { spare in it.namedRegisters() ||
            (it.opcode.setsWideRegister() && (it as? OneRegisterInstruction)?.registerA == spare - 1) }) return null
    fun call(at: Int) = (code.getOrNull(at) as? ReferenceInstruction)?.reference as? MethodReference
    val read = code.indices.firstOrNull {
        call(it)?.toString() == "$QUERY_TYPE->queryName()Ljava/lang/String;" &&
            code[it].callRegisters() == listOf(spare - 3)
    } ?: return null
    if (code.getOrNull(read + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT ||
        (0..(read + 1)).any { code[it] is OffsetInstruction || flow.exceptional[it].isNotEmpty() } ||
        method.writersReaching(read, spare - 3) != listOf(-1)) return null
    val end = code.indices.singleOrNull { code[it].opcode == Opcode.RETURN_OBJECT } ?: return null
    if (end <= read + 2 || flow.exceptional[end].isNotEmpty() || flow.exceptional[end - 1].isNotEmpty() ||
        code[end - 1] is OffsetInstruction || flow.exceptional.any { end in it } ||
        flow.normal.withIndex().any { (from, to) -> from != end - 1 && end in to }) return null
    val writers = method.writersReaching(end, (code[end] as OneRegisterInstruction).registerA)
    val senders = writers.map { at ->
        if (at <= read + 2 || code[at].opcode != Opcode.MOVE_RESULT_OBJECT) return null
        val sender = call(at - 1) ?: return null
        if (sender.definingClass != GRAPHQL_SERVICE_JNI || sender.returnType != TOKEN_TYPE) return null
        sender.name
    }
    if (senders.sorted() != listOf("handleQueryJNI", "handleQueryPandoJNI")) return null
    return GroupDispatchSite(read + 2, end, (code[read + 1] as OneRegisterInstruction).registerA, spare)
}

/** The two extra instructions leave all of Facebook's arguments, branch targets and return values alone. */
internal fun MutableMethod.observeGroupDispatch(): Boolean {
    val site = groupDispatchSite(this) ?: return false
    val saved = "v${site.spare}"
    addInstructions(site.returnAt, "invoke-static/range { $saved .. $saved }, $OBSERVE_GROUP_DISPATCH")
    addInstructions(site.saveAt, "move-object/16 $saved, v${site.name}")
    return true
}

/**
 * The unique framework store of Analytics2's retry flag, after the state machine finishes. Its key
 * is "will_retry", loaded straight before the store or read from a string table into the key
 * register: 587's arm64 `LX/064q;->A00` asks `LX/0fSL;->A00` for index 0x1ea, which [resolve] finds.
 */
internal fun analytics2RetryValue(method: Method, resolve: (MethodReference) -> Method? = { null }): Int? {
    if (method.returnType != "V" || method.parameterTypes.isNotEmpty() ||
        !holdsString(method, ANALYTICS2_JOB_RAN) || !holdsString(method, "exitStateMachine")) return null
    val instructions = method.implementation?.instructions?.toList() ?: return null
    return (1 until instructions.lastIndex).filter { index ->
        val call = instructions[index]
        val ref = (call as? ReferenceInstruction)?.reference as? MethodReference
        val registers = call.callRegisters()
        call.opcode in listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE) &&
            ref?.definingClass == "Landroid/os/BaseBundle;" && ref.name == "putBoolean" &&
            ref.returnType == "V" && ref.parameterTypes.map(Any::toString) == listOf("Ljava/lang/String;", "Z") &&
            registers.size == 3 && registers.toSet().size == 3 &&
            loadsRetryKey(instructions, index - 1, registers[1], resolve)
    }.singleOrNull()
}

/** Whether the instruction at [index] puts "will_retry" in [register], as a literal or a string table's answer. */
private fun loadsRetryKey(code: List<Instruction>, index: Int, register: Int, resolve: (MethodReference) -> Method?): Boolean {
    val key = code[index]
    if ((key as? OneRegisterInstruction)?.registerA != register) return false
    return when (key.opcode) {
        Opcode.CONST_STRING, Opcode.CONST_STRING_JUMBO ->
            ((key as ReferenceInstruction).reference as? StringReference)?.string == "will_retry"
        Opcode.MOVE_RESULT_OBJECT -> tableStringAt(code, index - 1, resolve) == "will_retry"
        else -> false
    }
}

/** One void call after the existing store, borrowing no registers and changing no host values. */
internal fun MutableMethod.observeAnalytics2Retry(index: Int, resolve: (MethodReference) -> Method? = { null }) {
    if (analytics2RetryValue(this, resolve) != index) throw PatchException("$PATCH: Analytics2's retry store moved in $definingClass->$name")
    val value = getInstruction(index).callRegisters()[2]
    addInstructions(index + 1, "invoke-static/range { v$value .. v$value }, $OBSERVE_ANALYTICS2_RETRY")
}

private const val HTTP_UPLOADER = "Lcom/facebook/analytics2/uploader/fbhttp/FbHttpUploader;"
private const val LEGACY = "Lcom/facebook/analytics2/logger/legacy/uploader"
private const val DELEGATE = "$LEGACY/LollipopUploadServiceDelegate;"
private const val FALCO_JOB = "Lcom/facebook/analytics2/fabric/onefabric/FFAlarmUploadJobService;"
private const val FALCO_FLUSH =
    "Lcom/facebook/falco/fabric/FFSingletonJNILogger;->triggerUploadFlushDirectlyForInternalUse()V"
private const val JOB_FINISHED = "Landroid/app/job/JobService;->jobFinished(${JOB_PARAMETERS}Z)V"

internal data class UploadObservation(val method: Method, val index: Int, val target: MethodReference, val hook: String)

/** All observed calls return void. Only JobService's retry bit crosses into the extension. */
private fun Method.voidCalls(opcode: Opcode): List<Pair<Int, MethodReference>> =
    implementation?.instructions?.mapIndexedNotNull { index, instruction ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (instruction.opcode == opcode && call?.returnType == "V") index to call else null
    }.orEmpty()

private fun Method.constructors(vararg parameters: String): Set<String> =
    voidCalls(Opcode.INVOKE_DIRECT).mapNotNull { (_, call) ->
        call.definingClass.takeIf { call.name == "<init>" && call.parameterTypes.map(Any::toString) == parameters.toList() }
    }.toSet()

/** The HTTP sender can report an IOException itself. Its response wrapper also has a success path. */
private fun analytics2Callbacks(classOf: (String) -> ClassDef?): List<UploadObservation>? {
    val controlled = classOf("$LEGACY/PrivacyControlledUploader;")?.methods?.singleOrNull {
        it.returnType == "V" && it.parameterTypes.size == 3
    } ?: return null
    val sender = classOf(HTTP_UPLOADER)?.methods?.singleOrNull {
        it.name == controlled.name && it.returnType == "V" && it.parameterTypes == controlled.parameterTypes
    } ?: return null
    val (early, failure) = sender.voidCalls(Opcode.INVOKE_INTERFACE).singleOrNull { (_, call) ->
        call.parameterTypes.map(Any::toString) == listOf("Ljava/io/IOException;")
    } ?: return null
    val wrapper = sender.constructors(sender.parameterTypes.first().toString()).singleOrNull() ?: return null
    val response = classOf(wrapper)?.methods?.singleOrNull {
        it.returnType == "Ljava/lang/Object;" && it.parameterTypes.size == 2 &&
            it.parameterTypes.last().toString() == "Ljava/lang/Object;"
    } ?: return null
    val callbacks = response.voidCalls(Opcode.INVOKE_INTERFACE).filter { it.second.definingClass == failure.definingClass }
    if (callbacks.size != 2) return null
    val (ok, success) = callbacks.singleOrNull { it.second.name == "onSuccess" && it.second.parameterTypes.isEmpty() }
        ?: return null
    val (error, _) = callbacks.singleOrNull { it.second == failure } ?: return null
    return listOf(
        UploadObservation(sender, early, failure, "observeAnalytics2Failure()V"),
        UploadObservation(response, ok, success, "observeAnalytics2Success()V"),
        UploadObservation(response, error, failure, "observeAnalytics2Failure()V"),
    )
}

private fun Method.jobFinishes(hook: String) = voidCalls(Opcode.INVOKE_VIRTUAL).mapNotNull { (index, call) ->
    if (call.toString() == JOB_FINISHED) UploadObservation(this, index, call, hook) else null
}

private fun analytics2Job(classOf: (String) -> ClassDef?): UploadObservation? {
    val start = classOf(DELEGATE)?.methods?.singleOrNull {
        it.returnType == "Z" && it.parameterTypes.map(Any::toString) == listOf(JOB_PARAMETERS)
    } ?: return null
    val callback = start.constructors(JOB_PARAMETERS, DELEGATE).singleOrNull() ?: return null
    val finish = classOf(callback)?.methods?.singleOrNull {
        it.returnType == "V" && it.parameterTypes.map(Any::toString) == listOf("Z")
    } ?: return null
    return finish.jobFinishes("observeAnalytics2Job(Z)V").singleOrNull()
}

/** 589 finishes in both workers. On 590 they construct one shared completion runnable instead. */
private fun falcoJobs(classOf: (String) -> ClassDef?): List<UploadObservation>? {
    fun worker(type: String): Method? {
        val owner = classOf(type) ?: return null
        if (RUNNABLE !in owner.interfaces || owner.methods.count { it.name == "<init>" } != 1) return null
        return owner.methods.singleOrNull { it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() }
    }
    fun flushes(method: Method) = method.voidCalls(Opcode.INVOKE_STATIC).mapNotNull { (index, call) ->
        if (call.toString() == FALCO_FLUSH) UploadObservation(method, index, call, "observeFalcoFlush()V") else null
    }
    val start = classOf(FALCO_JOB)?.methods?.singleOrNull(::isJobStart) ?: return null
    val types = start.constructors(JOB_PARAMETERS, FALCO_JOB)
    if (types.size != 2) return null
    val workers = types.map { worker(it) ?: return null }
    val direct = flushes(start).singleOrNull() ?: return null
    val deferred = workers.flatMap(::flushes).singleOrNull() ?: return null
    val nested = workers.map { it.constructors(JOB_PARAMETERS, FALCO_JOB) - types }
    val finishers = if (nested.all { it.isEmpty() }) workers else {
        val shared = nested.distinct().singleOrNull()?.singleOrNull() ?: return null
        if (workers.any { it.jobFinishes("observeFalcoJob(Z)V").isNotEmpty() }) return null
        listOf(worker(shared) ?: return null)
    }
    return listOf(direct, deferred) + finishers.map { it.jobFinishes("observeFalcoJob(Z)V").singleOrNull() ?: return null }
}

/** A missing or ambiguous route never changes the other observers or Facebook's upload work. */
internal fun uploadObservations(classOf: (String) -> ClassDef?): List<UploadObservation> =
    analytics2Callbacks(classOf).orEmpty() + listOfNotNull(analytics2Job(classOf)) + falcoJobs(classOf).orEmpty()

internal fun MutableMethod.observeUploads(sites: List<UploadObservation>): Boolean {
    val code = implementation?.instructions?.toList() ?: return false
    if (sites.map { it.index }.distinct().size != sites.size || sites.any { site ->
            val call = code.getOrNull(site.index) ?: return@any true
            (call as? ReferenceInstruction)?.reference != site.target ||
                (site.target.toString() == JOB_FINISHED && call.callRegisters().size != 3)
        }) return false
    for (site in sites.sortedByDescending { it.index }) {
        val invoke = if (site.target.toString() == JOB_FINISHED) {
            val flag = code[site.index].callRegisters().last()
            "invoke-static/range { v$flag .. v$flag }"
        } else "invoke-static { }"
        addInstructions(site.index + 1, "$invoke, $ANALYTICS_UPLOADS->${site.hook}")
    }
    return true
}

/** Whether [method] is the Papaya job's start: onStartJob(JobParameters)Z with a body. */
internal fun isJobStart(method: Method): Boolean =
    method.name == "onStartJob" && method.returnType == "Z" && method.implementation != null &&
        method.parameterTypes.map { it.toString() } == listOf(JOB_PARAMETERS)

/**
 * The index of the move-result that takes the Papaya gate's answer in [method], or null when it
 * isn't the job's start or the gate isn't exactly once in it. The gate is a MobileConfig boolean
 * read (MobileConfigUnsafeContext's own on 581, 582's `LX/3gg;->A1I` helper, which [classOf] looks
 * into), its result tested by if-nez, whose fall-through releases the lock and returns a register
 * last set to 0.
 */
internal fun papayaGate(method: Method, classOf: (String) -> ClassDef?): Int? {
    if (!isJobStart(method) || !holdsString(method, PAPAYA_CONFIG)) return null
    val instructions = method.implementation?.instructions?.toList() ?: return null
    val gates = (0 until instructions.size - 4).filter { index ->
        val result = instructions[index + 1]
        val test = instructions[index + 2]
        readsMobileConfig(instructions[index], "Z", classOf) &&
            result.opcode == Opcode.MOVE_RESULT && test.opcode == Opcode.IF_NEZ &&
            (test as OneRegisterInstruction).registerA == (result as OneRegisterInstruction).registerA &&
            instructions[index + 3].opcode == Opcode.MONITOR_EXIT && instructions[index + 4].opcode == Opcode.RETURN &&
            returnsZero(instructions, index, (instructions[index + 4] as OneRegisterInstruction).registerA)
    }
    return gates.singleOrNull()?.plus(1)
}

/** Whether the last write to [register] before [index] sets it to the literal 0. */
private fun returnsZero(instructions: List<Instruction>, index: Int, register: Int): Boolean {
    val write = (index - 1 downTo 0).map { instructions[it] }.firstOrNull {
        it.opcode.setsRegister() && (it as? OneRegisterInstruction)?.registerA == register
    } ?: return false
    return write.opcode.name.startsWith("const") && (write as? NarrowLiteralInstruction)?.narrowLiteral == 0
}

/** Whether [instruction] calls XAnalyticsNative's [name] with [parameters]. */
private fun calls(instruction: Instruction, name: String, parameters: List<String>): Boolean {
    if (instruction.opcode != Opcode.INVOKE_VIRTUAL && instruction.opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
    return call.definingClass == XANALYTICS && call.name == name && call.returnType == "V" &&
        call.parameterTypes.map { it.toString() } == parameters
}

/** Every index in [method] where it calls XAnalyticsNative's [name] with [parameters]. */
private fun callsIn(method: Method, name: String, parameters: List<String>): List<Int> {
    val instructions = method.implementation?.instructions?.toList() ?: return emptyList()
    return instructions.indices.filter { calls(instructions[it], name, parameters) }
}

/**
 * The kickOffUpload() calls in the run() of each Runnable [handler] makes, as (run(), index). The
 * foreground task is the one runnable the handler builds that makes the call; [classOf] looks a
 * class up by its type.
 */
internal fun kickOffUploads(handler: ClassDef, classOf: (String) -> ClassDef?): List<Pair<Method, Int>> {
    val built = handler.methods.flatMap { method ->
        method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.NEW_INSTANCE }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type }
    }.toSet()
    return built.mapNotNull(classOf).filter { runnable -> runnable.interfaces.any { it.toString() == RUNNABLE } }
        .flatMap { runnable ->
            runnable.methods.filter { it.name == "run" && it.returnType == "V" && it.parameterTypes.isEmpty() }
                .flatMap { run -> callsIn(run, KICK_OFF_UPLOAD, emptyList()).map { run to it } }
        }
}

/** The resumeUploading(String) calls in [init]'s methods, as (method, index). */
internal fun resumeUploads(init: ClassDef): List<Pair<Method, Int>> =
    init.methods.flatMap { method -> callsIn(method, RESUME_UPLOADING, listOf("Ljava/lang/String;")).map { method to it } }

/**
 * Asks the matching hook just before the XAnalytics call at [index] and jumps past the call on a
 * yes. The answer goes in a register the call doesn't read and nothing after it reads unwritten.
 */
internal fun MutableMethod.skipUploadWhenHeld(index: Int, name: String) {
    val call = getInstruction(index)
    val parameters = if (name == RESUME_UPLOADING) listOf("Ljava/lang/String;") else emptyList()
    if (!calls(call, name, parameters)) throw PatchException("$PATCH: instruction $index of $definingClass->${this.name} isn't $name")
    val answer = findFreeRegister(index, call.callRegisters())
    val hook = if (name == RESUME_UPLOADING) HOLD_XANALYTICS_RESUME else HOLD_XANALYTICS
    addInstructions(
        index,
        """
            invoke-static { }, $hook
            move-result v$answer
            if-nez v$answer, :held
        """,
        ExternalLabel("held", getInstruction(index + 1)),
    )
}

/** Passes the Papaya gate's answer, taken by the move-result at [index], through [PAPAYA_ON]. */
internal fun MutableMethod.passPapayaGate(index: Int) {
    val answer = (getInstruction(index) as? OneRegisterInstruction)?.takeIf { getInstruction(index).opcode == Opcode.MOVE_RESULT }
        ?.registerA ?: throw PatchException("$PATCH: instruction $index of $definingClass->$name isn't the gate's move-result")
    addInstructions(
        index + 1,
        """
            invoke-static/range { v$answer .. v$answer }, $PAPAYA_ON
            move-result v$answer
        """,
    )
}
