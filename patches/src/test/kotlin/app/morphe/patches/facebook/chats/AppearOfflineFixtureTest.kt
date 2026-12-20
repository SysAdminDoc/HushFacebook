/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.ExtensionDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.facebook.feed.FixtureDex
import app.morphe.patches.facebook.misc.extension.SETTINGS_STATUS
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Appear offline on each declared Facebook build (#452): the self-report, the presence stream's write
 * request and both MQTT clients' client-settings publishers each ask the extension about your own
 * status, and only that. The hooks read the status each method was handed or the Active status flag it
 * read, never anything about other people, and every other method of the presence manager, the
 * presence topic Facebook receives included, stays as Facebook wrote it.
 */
class AppearOfflineFixtureTest {
    private fun bundles(check: (File) -> Unit) {
        val versions = Fixtures.versions()
        val checked = mutableSetOf<String>()
        for (version in versions) {
            for (bundle in Fixtures.files { it.extension == "apkm" && it.name.contains("-$version-") }) {
                check(bundle)
                checked += version
            }
        }
        assertEquals("a declared build has no fixture", versions, checked)
    }

    private fun same(a: Method, b: Method) = a.name == b.name && a.returnType == b.returnType &&
        a.parameterTypes.map(CharSequence::toString) == b.parameterTypes.map(CharSequence::toString)

    /** A goto at any width, and no payload padding: an insert can widen a goto or move a nop. */
    private fun kinds(code: List<Instruction>) = code.filter { it.opcode != Opcode.NOP }.map {
        if (it.opcode == Opcode.GOTO_16 || it.opcode == Opcode.GOTO_32) Opcode.GOTO else it.opcode
    }

    private fun code(method: Method) = method.implementation!!.instructions.toList()

    private fun ClassDef.method(like: Method) = methods.single { same(it, like) }

    private fun call(instruction: Instruction) = ((instruction as ReferenceInstruction).reference as MethodReference).toString()

    private fun Instruction.reads() = (this as FiveRegisterInstruction).let { listOf(it.registerC, it.registerD, it.registerE).take(it.registerCount) }

    private fun writes(code: List<Instruction>) = code.mapNotNull { instruction ->
        val field = (instruction as? ReferenceInstruction)?.reference as? FieldReference ?: return@mapNotNull null
        val registers = instruction as? TwoRegisterInstruction ?: return@mapNotNull null
        Triple(field.toString(), registers.registerA, registers.registerB)
    }

    /** Only the client's availability goes through the hook. Keep every other field and its source. */
    private fun checkConnection(stock: ClassDef, patched: ClassDef, field: String, type: String) {
        val target = "${stock.type}->$field:$type"
        val opcode = if (type == "Z") Opcode.IPUT_BOOLEAN else Opcode.IPUT_OBJECT
        fun store(it: Instruction) = it.opcode == opcode &&
            (it as ReferenceInstruction).reference.toString() == target
        val constructor = stock.methods.single { it.name == "<init>" && code(it).any(::store) }
        val before = code(constructor)
        val at = before.indices.single { store(before[it]) }
        val source = (before[at] as TwoRegisterInstruction).registerA
        val body = code(patched.method(constructor))
        val ask = "$APPEAR_OFFLINE_CLASS->connectionSetting($type)$type"
        assertEquals("$field on connect", 1, body.count { (it as? ReferenceInstruction)?.reference.toString() == ask })
        assertEquals("$field just before the store", ask, call(body[at]))
        assertEquals("$field reads the outgoing value", listOf(source), body[at].reads())
        val move = if (type == "Z") Opcode.MOVE_RESULT else Opcode.MOVE_RESULT_OBJECT
        assertEquals("$field answer", move, body[at + 1].opcode)
        assertEquals("$field register", source, (body[at + 1] as OneRegisterInstruction).registerA)
        assertTrue("$field stored next", store(body[at + 2]))
        assertEquals("$field leaves the other flags alone", writes(before), writes(body))
        assertEquals("$field leaves the constructor intact", kinds(before), kinds(body.take(at) + body.drop(at + 2)))
        for (method in stock.methods.filter { it.implementation != null && !same(it, constructor) }) {
            assertEquals("$field leaves ${method.name} alone", kinds(code(method)), kinds(code(patched.method(method))))
        }
    }

    @Test
    fun `each declared build reports only your own status through the extension`() = bundles { bundle ->
        // Probed on the arm64 589 and 590 builds (2026-12-13).
        val managers = FixtureDex.classesHolding(bundle, REPORT_USER_STATUS).filter { it.type == PRESENCE_MANAGER }
        assertEquals("${bundle.name}: the presence manager", 1, managers.size)
        val manager = managers.single()
        val reports = manager.methods.filter(::isSelfStatusReport)
        assertEquals("${bundle.name}: the self-report", 1, reports.size)
        val report = reports.single()

        val writeRequest = FixtureDex.classes(bundle, setOf(PRESENCE_WRITE_REQUEST)).getValue(PRESENCE_WRITE_REQUEST)
        val write = writeRequest.methods.single(::isPresenceWrite)

        val publishers = FixtureDex.methodsWhere(bundle, dexFilter = { dex ->
            dex.typeSection.any { it.toString() == FB_SHARED_PREFERENCES }
        }, wanted = ::isClientSettingsPublisher)
        assertEquals("${bundle.name}: one client-settings publisher per MQTT client", 2, publishers.size)
        val publisherClasses = FixtureDex.classes(bundle, publishers.map { it.definingClass }.toSet())

        val thrift = FixtureDex.classesHolding(bundle, "makeUserAvailableInForeground").single()
        val config = FixtureDex.classes(bundle, setOf("Lcom/facebook/mqtt/service/ConnectionConfig;")).values.single()
        val puts = publishers.associate { it.definingClass to availabilityPut(it) }
        val read = publishers.map { method ->
            val put = puts.getValue(method.definingClass)
            val result = method.writersReaching(put.index, put.register).single()
            (code(method)[result - 1] as ReferenceInstruction).reference as MethodReference
        }.distinctBy { it.toString() }.single()
        val preferences = FixtureDex.classes(bundle, setOf(read.definingClass)).getValue(read.definingClass)

        val context = PatchContexts.of(
            listOf(manager, writeRequest, thrift, config, preferences, ExtensionDex.classDef(SETTINGS_STATUS)) +
                publisherClasses.values,
        )
        val found = findOfflineTargets()
        assertTrue("${bundle.name}: the patch finds the same self-report", same(found.selfReport, report))
        assertEquals("${bundle.name}: the patch finds the same publishers",
            publishers.map { it.definingClass }.toSet(), found.publishers.map { it.definingClass }.toSet())
        appearOfflinePatch.execute(context)

        // The self-report: its boolean parameter, the status, goes through the extension first.
        val reportBody = code(context.mutableClassDefBy(PRESENCE_MANAGER).method(report))
        val status = report.implementation!!.registerCount - 1
        val where = "${bundle.name}: ${report.definingClass}->${report.name}"
        assertEquals("$where: the ask", SELF_REPORT_CALL, call(reportBody[0]))
        assertEquals("$where: the ask reads the status parameter", listOf(status), reportBody[0].reads())
        assertEquals("$where: the answer", Opcode.MOVE_RESULT, reportBody[1].opcode)
        assertEquals("$where: the answer goes back in the status", status, (reportBody[1] as OneRegisterInstruction).registerA)
        assertEquals("$where: the rest as Facebook wrote it", kinds(code(report)), kinds(reportBody.drop(2)))

        // Every other method of the presence manager, the presence topic it receives included, is unchanged.
        val patchedManager = context.mutableClassDefBy(PRESENCE_MANAGER)
        assertTrue("${bundle.name}: the presence manager receives the presence topic",
            manager.methods.any { it.name == "onPresenceTopicReceived" })
        for (method in manager.methods) {
            if (same(method, report) || method.implementation == null) continue
            assertEquals("${bundle.name}: ${method.name} isn't touched",
                code(method).map { it.opcode }, code(patchedManager.method(method)).map { it.opcode })
        }

        // The write request: the status parameter, typed PresenceStatus, goes through the extension.
        val writeBody = code(context.mutableClassDefBy(PRESENCE_WRITE_REQUEST).method(write))
        // this, then AppState, PresencePollingMode, PresenceStatus.
        val written = write.implementation!!.registerCount - 7 + 3
        assertEquals("${bundle.name}: the write request's ask", PRESENCE_WRITE_CALL, call(writeBody[0]))
        assertEquals("${bundle.name}: the ask reads the status", listOf(written), writeBody[0].reads())
        assertEquals("${bundle.name}: the answer", Opcode.MOVE_RESULT_OBJECT, writeBody[1].opcode)
        assertEquals("${bundle.name}: the answer goes back in the status", written, (writeBody[1] as OneRegisterInstruction).registerA)
        assertEquals("${bundle.name}: the answer is a PresenceStatus again", PRESENCE_STATUS,
            ((writeBody[2] as ReferenceInstruction).reference as TypeReference).type)
        assertEquals("${bundle.name}: the rest of the write request", kinds(code(write)), kinds(writeBody.drop(3)))
        // The constructor the deserializer uses, for requests read back, is left alone.
        for (other in writeRequest.methods.filter { it.name == "<init>" && !isPresenceWrite(it) && it.implementation != null }) {
            assertEquals("${bundle.name}: ${other.parameterTypes.size}-parameter constructor isn't touched",
                code(other).map { it.opcode },
                code(context.mutableClassDefBy(PRESENCE_WRITE_REQUEST).method(other)).map { it.opcode })
        }

        // Each publisher: the flag the put reads goes through the extension right before the put.
        for (publisher in publishers) {
            val put = puts.getValue(publisher.definingClass)
            val stock = code(publisher)
            val body = code(context.mutableClassDefBy(publisher.definingClass).method(publisher))
            val at = "${bundle.name}: ${publisher.definingClass}->${publisher.name}"
            assertEquals("$at: the ask", CLIENT_SETTING_CALL, call(body[put.index]))
            assertEquals("$at: the ask reads the flag the put reads", listOf(put.register), body[put.index].reads())
            assertEquals("$at: the answer goes back in the flag", put.register, (body[put.index + 1] as OneRegisterInstruction).registerA)
            assertEquals("$at: then the put", call(stock[put.index]), call(body[put.index + 2]))
            assertEquals("$at: the put still reads the flag", stock[put.index].reads(), body[put.index + 2].reads())
            // The flag comes from a no-argument boolean getter, the Active status setting, and that
            // read is as Facebook wrote it: the subscription to other people's status isn't asked.
            assertEquals("$at: the rest", kinds(stock), kinds(body.take(put.index) + body.drop(put.index + 2)))
        }

        checkConnection(config, context.mutableClassDefBy(config.type), "chatOnEnabled", "Z")
        checkConnection(thrift, context.mutableClassDefBy(thrift.type), "makeUserAvailableInForeground", "Ljava/lang/Boolean;")
        val getter = preferences.methods.single { it.toString() == read.toString() }
        assertEquals("Facebook still reads the real preference", kinds(code(getter)),
            kinds(code(context.mutableClassDefBy(preferences.type).method(getter))))

        val statusMethod = context.mutableClassDefBy(SETTINGS_STATUS).methods.single { it.name == "appearOffline" }
            .implementation!!.instructions.toList()
        assertEquals("${bundle.name}: SettingsStatus answers first", listOf(Opcode.CONST_4, Opcode.RETURN),
            statusMethod.take(2).map { it.opcode })
        assertEquals("${bundle.name}: SettingsStatus says the patch is in", 1L,
            (statusMethod.first() as WideLiteralInstruction).wideLiteral)
    }
}
