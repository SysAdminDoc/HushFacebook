/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.analytics

import app.morphe.Fixtures
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.reels.watchhistory.callRegisters
import app.morphe.util.ControlFlow
import app.morphe.util.findFreeRegister
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Format
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every anchor of Hold back analytics uploads, on every declared Facebook build, and the facts the
 * hooks rest on: each XAnalytics upload call is the only one in the app, nothing jumps onto it past
 * the check, and the Papaya gate's off path is the one that returns false without starting a job.
 */
class AnalyticsUploadsFixtureTest {
    @Test
    fun `each declared build has every anchor once`() {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                checkPapaya(bundle)
                checkXAnalytics(bundle)
                checkAnalytics2Retry(bundle)
                checkUploadObservers(bundle)
                checkGroupDispatch(bundle)
                checkGroupQueue(bundle)
                checkGroupStream(bundle)
                checkGroupLog(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun checkUploadObservers(bundle: File) {
        val classes = HashMap<String, ClassDef?>()
        fun read(type: String) = classes.getOrPut(type) { FixtureDex.classes(bundle, setOf(type))[type] }
        val sites = uploadObservations(::read)
        val finishes = if ("-589." in bundle.name) 2 else 1
        assertEquals(bundle.name, mapOf(
            "observeAnalytics2Success()V" to 1,
            "observeAnalytics2Failure()V" to 2,
            "observeAnalytics2Job(Z)V" to 1,
            "observeFalcoFlush()V" to 2,
            "observeFalcoJob(Z)V" to finishes,
        ), sites.groupingBy { it.hook }.eachCount())
        for ((method, group) in sites.groupBy { it.method }) {
            val stock = ControlFlow.of(method)
            val patched = MutableMethod(method)
            assertFalse("duplicate site", patched.observeUploads(group + group.first()))
            assertTrue("observer missing in $method", patched.observeUploads(group))
            assertEquals(method.implementation!!.registerCount, patched.implementation!!.registerCount)
            val flow = ControlFlow.of(patched)
            val code = flow.instructions
            val inserted = group.sortedBy { it.index }.mapIndexed { offset, site ->
                val host = site.index + offset
                val observer = code[host + 1]
                val call = (code[host] as ReferenceInstruction).reference as MethodReference
                assertEquals("V", call.returnType)
                assertEquals(site.target, call)
                val extension = (observer as ReferenceInstruction).reference as MethodReference
                assertEquals("Lapp/morphe/extension/facebook/misc/AnalyticsUploads;->${site.hook}", extension.toString())
                if (call.name == "jobFinished") {
                    assertEquals("Landroid/app/job/JobService;->jobFinished(Landroid/app/job/JobParameters;Z)V", call.toString())
                    assertEquals(Opcode.INVOKE_STATIC_RANGE, observer.opcode)
                    assertEquals(listOf(code[host].callRegisters()[2]), observer.callRegisters())
                } else {
                    assertEquals(Opcode.INVOKE_STATIC, observer.opcode)
                    assertTrue(observer.callRegisters().isEmpty())
                    when (site.hook) {
                        "observeAnalytics2Success()V" -> assertEquals("onSuccess", call.name)
                        "observeAnalytics2Failure()V" -> assertEquals(listOf("Ljava/io/IOException;"), call.parameterTypes)
                        else -> assertEquals("triggerUploadFlushDirectlyForInternalUse", call.name)
                    }
                }
                assertEquals(listOf(host + 1), flow.normal[host])
                assertEquals(listOf(host + 2), flow.normal[host + 1])
                host + 1
            }
            val original = code.indices.filterNot { it in inserted }
            assertEquals(stock.instructions.size, original.size)
            for ((i, at) in original.withIndex()) {
                val before = stock.instructions[i]
                assertEquals(before.opcode, code[at].opcode)
                assertEquals(before.namedRegisters(), code[at].namedRegisters())
                assertEquals((before as? ReferenceInstruction)?.reference, (code[at] as? ReferenceInstruction)?.reference)
                assertEquals(stock.exceptional[i].map { original[it] }, flow.exceptional[at])
                if (at + 1 !in inserted) assertEquals(stock.normal[i].map { original[it] }, flow.normal[at])
            }
        }

        // A second response method with the same shape makes the callbacks ambiguous. Keep the job observers.
        val response = sites.single { it.hook == "observeAnalytics2Success()V" }.method
        val owner = read(response.definingClass)!!
        val extra = ImmutableMethod(owner.type, "otherResponse", response.parameters, response.returnType,
            response.accessFlags, null, null, response.implementation)
        val ambiguous = ImmutableClassDef(owner.type, owner.accessFlags, owner.superclass, owner.interfaces,
            null, null, null, owner.methods.toList() + extra)
        val remaining = uploadObservations { if (it == owner.type) ambiguous else read(it) }
        assertEquals(sites.filterNot { it.hook.contains("Success") || it.hook.contains("Failure") }, remaining)
    }

    private fun checkGroupLog(bundle: File) {
        val logger = "Lcom/facebook/falco/fabric/FFSingletonJNILogger;"
        val expected = listOf("logBatched", "logBatched", "logBatchedMixed", "log", "logWithCollectionControlDecision",
            "logWithPlatformSampling", "logWithPlatformSampling", "logWithPlatformSampling", "nativeEnqueueEvent")
        val names = expected.toSet() + "logBatchedCompressed"
        val methods = FixtureDex.methodsWhere(bundle, { dex ->
            dex.methodSection.any { it.definingClass == logger && it.name in names }
        }) { method ->
            method.implementation?.instructions?.any { instruction ->
                val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == logger && ref.name in names
            } == true
        }
        val applied = mutableListOf<String>()
        var compressed = 0
        var nameField: String? = null
        var encodedField: String? = null
        for (method in methods) {
            val patched = MutableMethod(method)
            assertTrue("${bundle.name}: unobserved native route $method", patched.observeGroupLog())
            val flow = ControlFlow.of(patched)
            val code = flow.instructions
            fun ref(i: Int) = (code.getOrNull(i) as? ReferenceInstruction)?.reference as? MethodReference
            val inserted = mutableSetOf<Int>()
            for (at in code.indices) {
                val call = ref(at) ?: continue
                if (call.definingClass != logger || call.name !in expected) continue
                applied += call.name
                val hook = ref(at + 1)!!
                assertEquals("Lapp/morphe/extension/facebook/misc/AnalyticsUploads;", hook.definingClass)
                assertEquals(when (call.name) {
                    "logBatched", "logBatchedMixed" -> "observeGroupBatch"
                    "nativeEnqueueEvent" -> "observeGroupPersistence"
                    else -> "observeGroupLog"
                }, hook.name)
                // Only the first String or String array. The later fields hold other data.
                assertEquals(listOf(code[at].callRegisters()[2]), code[at + 1].callRegisters())
                assertEquals(setOf(at), code.indices.filter { at + 1 in flow.normal[it] }.toSet())
                if (call.name == "nativeEnqueueEvent") {
                    val read = patched.writersReaching(at, code[at].callRegisters()[2]).single()
                    assertEquals(Opcode.IGET_OBJECT, code[read].opcode)
                    nameField = (code[read] as ReferenceInstruction).reference.toString()
                }
                inserted += at + 1
            }
            if (method.returnType == "Z") {
                val report = code.indices.single { ref(it)?.name == "observeGroupCompressed" }
                assertEquals("Lapp/morphe/extension/facebook/misc/AnalyticsUploads;", ref(report)!!.definingClass)
                assertEquals(Opcode.IGET_OBJECT, code[report - 1].opcode)
                val first = code.first { (it as? ReferenceInstruction)?.reference.toString().endsWith(":Ljava/lang/String;") }
                assertEquals((first as ReferenceInstruction).reference, (code[report - 1] as ReferenceInstruction).reference)
                assertEquals(Opcode.RETURN, code[report + 1].opcode)
                assertEquals(report + 2, code.lastIndex)
                encodedField = (code[report - 1] as ReferenceInstruction).reference.toString()
                compressed++
                inserted += report - 1
                inserted += report
            }
            assertEquals(ControlFlow.of(method).instructions.map { it.opcode },
                code.filterIndexed { i, _ -> i !in inserted }.map { it.opcode })
            assertFalse(patched.observeGroupLog())
        }
        assertEquals(bundle.name, expected.sorted(), applied.sorted())
        assertEquals(bundle.name, 1, compressed)
        assertNotNull(nameField)
        assertEquals("only the native enqueue name is counted during compression", nameField, encodedField)
    }

    private fun checkGroupStream(bundle: File) {
        val method = FixtureDex.classesHolding(bundle, START_AMEND).flatMap { it.methods }
            .single { it.name == "handleMessage" && holdsString(it, START_AMEND) }
        val patched = MutableMethod(method)
        assertTrue("${bundle.name}: no observer for a native stream attempt", patched.observeGroupStream())
        val flow = ControlFlow.of(patched)
        val code = flow.instructions
        fun ref(i: Int) = (code[i] as? ReferenceInstruction)?.reference as? MethodReference
        val at = code.indices.single { ref(it).toString() == OBSERVE_GROUP_STREAM }
        assertEquals("nativeAmendWithAck", ref(at - 2)?.name)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, code[at - 1].opcode)
        assertEquals(setOf(at - 1), code.indices.filter { at in flow.normal[it] }.toSet())
        val sent = code.indices.single { ref(it)?.name == "logAmendmentSent" }
        val name = code[at].callRegisters().single()
        // Facebook moves the event name and the separate trace ID into the logger's
        // second and fourth arguments. Only the former may be observed.
        fun loggerSource(arg: Int): Int {
            val write = patched.writersReaching(sent, code[sent].callRegisters()[arg]).single()
            return (code[write] as com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction).registerB
        }
        assertEquals(loggerSource(2), name)
        assertFalse(loggerSource(4) == name)
        // The three-unit invoke moves the switch payload onto or off a four-byte boundary, so the
        // alignment nop after the last return comes or goes (591's Android 9 build has one already).
        val expected = ControlFlow.of(method).instructions.map { it.opcode }
        assertEquals(Opcode.PACKED_SWITCH_PAYLOAD, expected.last())
        assertEquals(expected.filter { it != Opcode.NOP },
            code.filterIndexed { i, _ -> i != at }.map { it.opcode }.filter { it != Opcode.NOP })
        assertFalse(patched.observeGroupStream())
    }

    private fun checkGroupQueue(bundle: File) {
        val method = FixtureDex.classesHolding(bundle, GROUP_CAPTURE).flatMap { it.methods }
            .single { holdsString(it, GROUP_CAPTURE) && holdsString(it, "Expected non null sampling result!") }
        val patched = MutableMethod(method)
        assertTrue("${bundle.name}: no observer for sampled events reaching the queue", patched.observeGroupQueue())
        val flow = ControlFlow.of(patched)
        val code = flow.instructions
        val at = code.indices.single { (code[it] as? ReferenceInstruction)?.reference.toString() == OBSERVE_GROUP_QUEUE }
        val sender = (code[at - 1] as ReferenceInstruction).reference as MethodReference
        assertEquals(Opcode.INVOKE_VIRTUAL, code[at - 1].opcode)
        assertEquals(setOf(at - 1), code.indices.filter { at in flow.normal[it] }.toSet())
        val event = sender.parameterTypes.single().toString()
        val built = code.indices.single {
            ((code[it] as? ReferenceInstruction)?.reference as? MethodReference)?.let { ref ->
                ref.name == "<init>" && ref.definingClass == event
            } == true
        }
        val arguments = code[built].callRegisters()
        assertEquals(arguments.first(), code[at - 1].callRegisters().last())
        assertEquals(listOf(arguments[3]), code[at].callRegisters())
        assertEquals(patched.writersReaching(built, arguments[3]), patched.writersReaching(at, arguments[3]))
        assertEquals(ControlFlow.of(method).instructions.map { it.opcode },
            code.filterIndexed { i, _ -> i != at }.map { it.opcode })
        assertFalse("the queue must not be counted twice", patched.observeGroupQueue())
    }

    private fun checkGroupDispatch(bundle: File) {
        val owner = FixtureDex.classes(bundle, setOf(GRAPHQL_SERVICE_JNI)).getValue(GRAPHQL_SERVICE_JNI)
        val method = owner.methods.single { groupDispatchSite(it) != null }
        val stock = ControlFlow.of(method)
        val spare = method.implementation!!.registerCount - 1
        assertTrue(stock.instructions.none { spare in it.namedRegisters() })
        val patched = MutableMethod(method)
        assertTrue("${bundle.name}: no group query handoff observer", patched.observeGroupDispatch())
        val flow = ControlFlow.of(patched)
        val code = flow.instructions
        val observer = code.indices.single { (code[it] as? ReferenceInstruction)?.reference.toString() == OBSERVE_GROUP_DISPATCH }
        val save = patched.writersReaching(observer, spare).single()
        assertEquals(Opcode.MOVE_OBJECT_16, code[save].opcode)
        assertEquals(Opcode.MOVE_RESULT_OBJECT, code[save - 1].opcode)
        assertEquals("queryName", ((code[save - 2] as ReferenceInstruction).reference as MethodReference).name)
        assertEquals(listOf(spare) + code[save - 1].namedRegisters(), code[save].namedRegisters())
        assertEquals(Opcode.INVOKE_STATIC_RANGE, code[observer].opcode)
        assertEquals(listOf(spare), code[observer].callRegisters())
        assertTrue(flow.exceptional[save].isEmpty() && flow.exceptional[observer].isEmpty())
        assertEquals(Opcode.RETURN_OBJECT, code[observer + 1].opcode)
        val token = code[observer + 1].namedRegisters().single()
        val senders = patched.writersReaching(observer, token).map {
            assertEquals(Opcode.MOVE_RESULT_OBJECT, code[it].opcode)
            ((code[it - 1] as ReferenceInstruction).reference as MethodReference).name
        }
        assertEquals(setOf("handleQueryJNI", "handleQueryPandoJNI"), senders.toSet())
        assertEquals(method.implementation!!.registerCount, patched.implementation!!.registerCount)
        val original = code.indices.filter { it != save && it != observer }
        assertEquals(stock.instructions.size, original.size)
        for ((i, at) in original.withIndex()) {
            val before = stock.instructions[i]
            assertEquals(before.opcode, code[at].opcode)
            assertEquals(before.namedRegisters(), code[at].namedRegisters())
            assertEquals((before as? ReferenceInstruction)?.reference?.toString(),
                (code[at] as? ReferenceInstruction)?.reference?.toString())
            assertEquals(stock.exceptional[i].map { original[it] }, flow.exceptional[at])
            if (before is OffsetInstruction) assertEquals(stock.normal[i].map { original[it] }, flow.normal[at])
        }
        val busy = MutableMethod(method).apply { addInstructions(0, "move-object/16 v$spare, v$spare") }
        assertFalse(busy.observeGroupDispatch())
        val changed = MutableMethod(method).apply {
            addInstructions(stock.instructions.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }, "const/16 v$token, 0")
        }
        assertFalse(changed.observeGroupDispatch())
    }

    private fun checkAnalytics2Retry(bundle: File) {
        val resolve = tableResolver(bundle)
        val matches = FixtureDex.classesHolding(bundle, ANALYTICS2_JOB_RAN).flatMap { owner ->
            owner.methods.mapNotNull { method -> analytics2RetryValue(method, resolve)?.let { method to it } }
        }
        assertEquals("${bundle.name}: Analytics2 retry stores", 1, matches.size)
        val (method, index) = matches.single()
        assertObservationOnly(method, index, resolve)
    }

    /** Finds a static call's method in [bundle], reading each class once: how a string table is asked for its literal. */
    private fun tableResolver(bundle: File): (MethodReference) -> Method? {
        val read = HashMap<String, ClassDef?>()
        return { call ->
            read.getOrPut(call.definingClass) { FixtureDex.classes(bundle, setOf(call.definingClass))[call.definingClass] }
                ?.let { resolveStatic(it, call) }
        }
    }

    private fun assertObservationOnly(method: Method, index: Int, resolve: (MethodReference) -> Method? = { null }) {
        val original = method.implementation!!.instructions.toList()
        val value = original[index].callRegisters()[2]
        val patched = MutableMethod(method).apply { observeAnalytics2Retry(index, resolve) }
        val instructions = patched.implementation!!.instructions.toList()
        val observer = instructions[index + 1]
        assertEquals(method.implementation!!.registerCount, patched.implementation!!.registerCount)
        assertEquals(original.size + 1, instructions.size)
        assertEquals(Opcode.INVOKE_STATIC_RANGE, observer.opcode)
        assertEquals(OBSERVE_ANALYTICS2_RETRY, (observer as ReferenceInstruction).reference.toString())
        assertEquals(listOf(value), observer.callRegisters())
        val retained = instructions.filterIndexed { at, _ -> at != index + 1 }
        assertEquals(original.map { it.opcode }, retained.map { it.opcode })
        assertEquals(original.map { (it as? ReferenceInstruction)?.reference?.toString() },
            retained.map { (it as? ReferenceInstruction)?.reference?.toString() })
    }

    private val retryStore = """
        const-string/jumbo v16, "will_retry"
        invoke-virtual/range {v15 .. v17}, Landroid/os/BaseBundle;->putBoolean(Ljava/lang/String;Z)V
    """.trimIndent()

    private fun retryMethod(store: String = retryStore) = MutableMethod(
        ImmutableMethod("Lfixture/Analytics2;", "finish", emptyList(), "V",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(18, emptyList(), null, null)),
    ).apply {
        addInstructionsWithLabels(0, """
            const-string v0, "$ANALYTICS2_JOB_RAN"
            const-string v0, "exitStateMachine"
            new-instance v15, Landroid/os/Bundle;
            invoke-direct/range {v15 .. v15}, Landroid/os/Bundle;-><init>()V
            const/16 v17, 0x1
            if-eqz v17, :finished
            $store
            :finished
            return-void
        """)
    }

    @Test
    fun `retry observation reads a high register after the store and preserves the bypass branch`() {
        val method = retryMethod()
        val index = analytics2RetryValue(method)!!
        assertObservationOnly(method, index)
        method.observeAnalytics2Retry(index)
        val code = method.implementation!!.instructions.toList()
        val addresses = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        val branch = code.indexOfFirst { it.opcode == Opcode.IF_EQZ }
        assertEquals(addresses[code.lastIndex], addresses[branch] + (code[branch] as OffsetInstruction).codeOffset)
        assertEquals(Opcode.RETURN_VOID, code.last().opcode)
        assertEquals(listOf(17), code[index + 1].callRegisters())
    }

    @Test
    fun `retry observation rejects an ambiguous or differently typed store without changing it`() {
        for (store in listOf(
            "$retryStore\n$retryStore",
            retryStore.replace("will_retry", "other_flag"),
            retryStore.replace("const-string/jumbo v16", "const-string/jumbo v14"),
            retryStore.replace("Ljava/lang/String;Z", "Ljava/lang/String;I"),
        )) {
            assertNull(analytics2RetryValue(retryMethod(store)))
        }
        val method = retryMethod()
        val before = method.implementation!!.instructions.toList()
        assertThrows(PatchException::class.java) { method.observeAnalytics2Retry(0) }
        assertEquals(before.size, method.implementation!!.instructions.count())
    }

    /** A string table answering "will_retry" for 0x1ea, as 587's arm64 `LX/0fSL;->A00` does. */
    private val strings = MutableMethod(
        ImmutableMethod("Lfixture/Strings;", "A00", listOf(ImmutableMethodParameter("I", null, null)), "Ljava/lang/String;",
            AccessFlags.PUBLIC.value or AccessFlags.STATIC.value, null, null,
            ImmutableMethodImplementation(2, emptyList(), null, null)),
    ).apply {
        addInstructionsWithLabels(0, """
            packed-switch p0, :cases
            const-string v0, "unused"
            return-object v0
            :retry
            const-string v0, "will_retry"
            return-object v0
            :cases
            .packed-switch 0x1ea
                :retry
            .end packed-switch
        """)
    }

    private val tableLookup: (MethodReference) -> Method? = { call ->
        strings.takeIf { call.definingClass == it.definingClass && call.name == it.name }
    }

    private fun tableStore(index: String) = """
        const/16 v16, $index
        invoke-static/range {v16 .. v16}, Lfixture/Strings;->A00(I)Ljava/lang/String;
        move-result-object v16
        invoke-virtual/range {v15 .. v17}, Landroid/os/BaseBundle;->putBoolean(Ljava/lang/String;Z)V
    """.trimIndent()

    @Test
    fun `retry observation finds a key the store reads from a string table`() {
        val method = retryMethod(tableStore("0x1ea"))
        val index = analytics2RetryValue(method, tableLookup)
        assertNotNull("the store after the table's answer", index)
        assertNull("without the table the key is unknown", analytics2RetryValue(method))
        assertObservationOnly(method, index!!, tableLookup)
        method.observeAnalytics2Retry(index, tableLookup)
        assertEquals(listOf(17), method.implementation!!.instructions.elementAt(index + 1).callRegisters())
    }

    @Test
    fun `retry observation rejects a table answer that isn't the retry key`() {
        for (store in listOf(
            tableStore("0x1eb"),
            tableStore("0x1ea").replace("move-result-object v16", "move-result-object v14"),
        )) {
            assertNull(analytics2RetryValue(retryMethod(store), tableLookup))
        }
    }

    private fun checkPapaya(bundle: File) {
        // The job's start is the most derived onStartJob along FBPapayaJobService's superclasses.
        var type: String? = PAPAYA_SERVICE
        var start: Method? = null
        while (type != null && start == null) {
            val classDef = FixtureDex.classes(bundle, setOf(type))[type] ?: break
            start = classDef.methods.singleOrNull(::isJobStart)
            type = classDef.superclass
        }
        assertNotNull("${bundle.name}: no Papaya job start", start)
        val job = start!!
        assertTrue("${bundle.name}: the job start isn't synchronized", AccessFlags.DECLARED_SYNCHRONIZED.isSet(job.accessFlags))
        val gate = papayaGate(job) { FixtureDex.classes(bundle, setOf(it))[it] }
        assertNotNull("${bundle.name}: no Papaya gate in ${job.definingClass}->onStartJob", gate)
        val instructions = job.implementation!!.instructions.toList()
        // Nothing is started before the gate: no job is handed to an executor ahead of the answer.
        assertTrue(
            "${bundle.name}: the job start runs work before the gate",
            instructions.take(gate!!).none { executes(it) },
        )
        assertTrue("${bundle.name}: the job start hands nothing to an executor after the gate", instructions.drop(gate).any { executes(it) })
        assertEquals("${bundle.name}: methods loading \"$PAPAYA_CONFIG\"", 1,
            FixtureDex.classesHolding(bundle, PAPAYA_CONFIG).sumOf { c -> c.methods.count { m -> holds(m, PAPAYA_CONFIG) } })
    }

    private fun checkXAnalytics(bundle: File) {
        val kept = FixtureDex.classes(bundle, setOf(APP_JOB_HANDLER, LOW_PRIORITY_INIT))
        val handler = kept[APP_JOB_HANDLER]
        val init = kept[LOW_PRIORITY_INIT]
        assertNotNull("${bundle.name}: no $APP_JOB_HANDLER", handler)
        assertNotNull("${bundle.name}: no $LOW_PRIORITY_INIT", init)
        val built = handler!!.methods.flatMap { method ->
            method.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.NEW_INSTANCE }
                .map { ((it as ReferenceInstruction).reference as TypeReference).type }
        }.toSet()
        val runnables = FixtureDex.classes(bundle, built)
        val uploads = kickOffUploads(handler) { runnables[it] }
        assertEquals("${bundle.name}: foreground uploads", 1, uploads.size)
        val resumes = resumeUploads(init!!)
        assertEquals("${bundle.name}: uploader resumes", 1, resumes.size)

        for ((method, index) in uploads + resumes) {
            val call = method.implementation!!.instructions.elementAt(index)
            val free = method.findFreeRegister(index, call.callRegisters())
            assertFalse("${bundle.name}: ${method.name} borrows a register its call reads", free in call.callRegisters())
            assertFalse("${bundle.name}: a branch in ${method.definingClass}->${method.name} lands on the call", branchedTo(method, index))

            val target = ((call as ReferenceInstruction).reference as MethodReference).name
            val patched = MutableMethod(method).apply { skipUploadWhenHeld(index, target) }
            val flow = ControlFlow.of(patched)
            val code = flow.instructions
            val hook = if (target == KICK_OFF_UPLOAD) "holdXAnalyticsUpload" else "holdXAnalyticsResume"
            assertEquals(hook, ((code[index] as ReferenceInstruction).reference as MethodReference).name)
            assertEquals(Opcode.MOVE_RESULT, code[index + 1].opcode)
            assertEquals(Opcode.IF_NEZ, code[index + 2].opcode)
            assertEquals(setOf(index + 3, index + 4), flow.normal[index + 2].toSet())
            assertEquals(call.reference, (code[index + 3] as ReferenceInstruction).reference)
            assertEquals(call.callRegisters(), code[index + 3].callRegisters())
            if (target == KICK_OFF_UPLOAD) {
                val flush = "Lcom/facebook/xanalytics/XAnalyticsHolder;->flush()V"
                assertEquals(1, code.take(index).count { (it as? ReferenceInstruction)?.reference.toString() == flush })
            }
        }

        // The two calls are the only ones in the app: the hooks cover every upload Java starts.
        for (name in listOf(KICK_OFF_UPLOAD, RESUME_UPLOADING)) {
            val callers = FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
                dex.methodSection.any { it.definingClass == XANALYTICS && it.name == name }
            }) { method ->
                method.implementation?.instructions?.any { instruction ->
                    val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                    ref?.definingClass == XANALYTICS && ref.name == name
                } == true
            }
            assertEquals("${bundle.name}: callers of $name", 1, callers.size)
        }
    }

    /** Whether [instruction] hands a runnable to an executor. */
    private fun executes(instruction: com.android.tools.smali.dexlib2.iface.instruction.Instruction): Boolean {
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return false
        return call.name == "execute" && call.parameterTypes.map { it.toString() } == listOf(RUNNABLE)
    }

    private fun holds(method: Method, literal: String): Boolean =
        method.implementation?.instructions?.any {
            ((it as? ReferenceInstruction)?.reference as? com.android.tools.smali.dexlib2.iface.reference.StringReference)
                ?.string == literal
        } == true

    /** Whether a goto or an if in [method] lands on the instruction at [index]. */
    private fun branchedTo(method: Method, index: Int): Boolean {
        val instructions = method.implementation!!.instructions.toList()
        val addresses = instructions.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        return instructions.indices.any { at ->
            val branch = instructions[at] as? OffsetInstruction ?: return@any false
            instructions[at].opcode.format in BRANCHES && addresses[at] + branch.codeOffset == addresses[index]
        }
    }

    /** The formats of goto (10t, 20t, 30t) and if (21t, 22t); 31t is a switch or array payload. */
    private val BRANCHES = setOf(Format.Format10t, Format.Format20t, Format.Format30t, Format.Format21t, Format.Format22t)
}
