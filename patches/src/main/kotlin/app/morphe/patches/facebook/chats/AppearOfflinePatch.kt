/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.media.buffer.jumpTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.readsAfter
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Appear offline (#452): your friends stop seeing you as active while you still see who's active.
 *
 * Facebook ties the two together because one preference, Active status, answers both. It feeds the
 * presence stream that brings other people's status in, and it feeds the places that report yours
 * out, so turning it off in Facebook takes everyone else's green dots away too. The preference is left
 * alone here and only the outbound half is answered, the way HushMessenger's Appear offline does it.
 * Read from 589 and 590, where Facebook reports your status in these places:
 *
 * - the self-report: DefaultPresenceManager's one instance (boolean)V that traces
 *   "UnifiedPresenceMailboxImpl.reportUserStatus" and hands "available" or "unavailable" to Mailbox.
 *   Its boolean is the status, so the hook rewrites it at the start.
 * - the presence stream's write requests: every PresenceWriteRequest the stream sends is built with its
 *   six-parameter constructor, and ACTIVE goes out as IDLE, which is what Facebook writes itself once
 *   the app is in the background. The constructor taking a default mask (the deserializer's) is left
 *   alone, since nothing of ours is read back through it.
 * - the MQTT client setting: both MQTT clients' preference listeners publish /set_client_settings
 *   with make_user_available_when_in_foreground, the Active status preference read once. 590's
 *   mqttlite listener loads both strings through Redex's string table, so the listeners are found by
 *   what they are instead: an onSharedPreferenceChanged(FbSharedPreferences, key) of a class naming one
 *   of the two kept MQTT client types, putting exactly one boolean into a JSON object. The hook goes
 *   right before that put, so the JSON and the analytics event after it agree.
 * - the initial MQTT connection: Xplat's ConnectionConfig.chatOnEnabled and mqttlite's Thrift
 *   makeUserAvailableInForeground carry the same preference even when it hasn't changed. Only the
 *   outgoing field gets the answer. Both clients keep their separate app foreground flags.
 *
 * What brings other people's presence in isn't touched: the stream's subscription, the presence
 * topic Facebook receives (onPresenceTopicReceived) and the Active status preference itself all stay
 * as Facebook wrote them. The stream and Mailbox are alternative transports. Foreground changes
 * needn't trigger a preference update or a fresh connection.
 */

internal const val APPEAR_OFFLINE_PATCH = "Appear offline"

internal const val PRESENCE_MANAGER = "Lcom/facebook/presence/DefaultPresenceManager;"
/** The trace the self-report writes around its Mailbox call, which no other method writes. */
internal const val REPORT_USER_STATUS = "UnifiedPresenceMailboxImpl.reportUserStatus"
internal const val PRESENCE_WRITE_REQUEST = "Lcom/facebook/presence/model/upi/PresenceWriteRequest;"
internal const val PRESENCE_STATUS = "Lcom/facebook/presence/model/upi/PresenceStatus;"
/** The write request's full constructor, which every status the presence stream sends is built with. */
internal val PRESENCE_WRITE_PARAMETERS = listOf(
    "Lcom/facebook/presence/model/upi/AppState;", "Lcom/facebook/presence/model/upi/PresencePollingMode;",
    PRESENCE_STATUS, "Lcom/facebook/presence/model/upi/PresenceWriteRequestType;", "Ljava/lang/Long;",
    "Ljava/lang/String;",
)
/** The status's place among the constructor's parameters. */
internal const val PRESENCE_STATUS_PARAMETER = 2

internal const val FB_SHARED_PREFERENCES = "Lcom/facebook/prefs/shared/FbSharedPreferences;"
internal const val PREFERENCE_CHANGED = "onSharedPreferenceChanged"
internal const val JSON_PUT_BOOLEAN = "Lorg/json/JSONObject;->put(Ljava/lang/String;Z)Lorg/json/JSONObject;"
/** The two MQTT clients whose preference listeners publish the client setting, by their kept names. */
internal val MQTT_CLIENTS = setOf(
    "Lcom/facebook/mqttlite/MqttServiceDelegate;",
    "Lcom/facebook/push/mqtt/service/xplat/MqttXplatServiceDelegate;",
)

private const val XPLAT_CONFIG = "Lcom/facebook/mqtt/service/ConnectionConfig;"
private const val MQTT_AVAILABILITY = "makeUserAvailableInForeground"
private const val BOXED_BOOLEAN = "Ljava/lang/Boolean;"

internal const val APPEAR_OFFLINE_CLASS = "$EXTENSION_PACKAGE/chats/AppearOffline;"
internal const val SELF_REPORT_CALL = "$APPEAR_OFFLINE_CLASS->selfReport(Z)Z"
internal const val PRESENCE_WRITE_CALL = "$APPEAR_OFFLINE_CLASS->presenceWrite(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val CLIENT_SETTING_CALL = "$APPEAR_OFFLINE_CLASS->clientSetting(Z)Z"

@Suppress("unused")
val appearOfflinePatch = patch(
    // The README table check reads this literal; APPEAR_OFFLINE_PATCH carries the same text for the messages.
    name = "Appear offline",
    description = "Your friends don't see you as active while you're using Facebook, and you still see who's " +
        "active. It takes hold the next time Facebook goes to the background or comes back. Starts off. Turn it " +
        "on in Hushfacebook settings > Privacy.",
) {
    category("Privacy")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("appearOffline")
        appearOffline()
        enableStatus("appearOffline")
    }
}

private fun offlineChanged(detail: String): Nothing =
    throw PatchException("$APPEAR_OFFLINE_PATCH: Facebook's own presence report changed ($detail)")

private fun Method.hookId() = "$definingClass->$name"
private fun Instruction.reference() = (this as? ReferenceInstruction)?.reference
private fun Method.code(): List<Instruction> = implementation?.instructions?.toList() ?: emptyList()
private fun Method.parameters() = parameterTypes.map { it.toString() }
private fun Method.isInstance() = !AccessFlags.STATIC.isSet(accessFlags)

/** The self-report: the presence manager's one instance (boolean)V tracing its Mailbox call. */
internal fun isSelfStatusReport(method: Method): Boolean =
    method.definingClass == PRESENCE_MANAGER && method.returnType == "V" && method.implementation != null &&
        method.isInstance() && method.parameters() == listOf("Z") &&
        method.code().any { (it.reference() as? StringReference)?.string == REPORT_USER_STATUS }

/** The presence stream's write request, built with the status it sends. */
internal fun isPresenceWrite(method: Method): Boolean =
    method.definingClass == PRESENCE_WRITE_REQUEST && method.name == "<init>" && method.implementation != null &&
        method.parameters() == PRESENCE_WRITE_PARAMETERS

/** Whether an instruction of [method] names one of the kept MQTT client types. */
private fun namesMqttClient(method: Method): Boolean = method.code().any { instruction ->
    when (val reference = instruction.reference()) {
        is FieldReference -> reference.definingClass in MQTT_CLIENTS || reference.type in MQTT_CLIENTS
        is MethodReference -> reference.definingClass in MQTT_CLIENTS
        is TypeReference -> reference.type in MQTT_CLIENTS
        else -> false
    }
}

/** The indexes of [method]'s boolean puts into a JSON object. */
private fun booleanPuts(method: Method): List<Int> = method.code().withIndex()
    .filter { (_, it) -> it.opcode == Opcode.INVOKE_VIRTUAL && it.reference()?.toString() == JSON_PUT_BOOLEAN }
    .map { it.index }

/**
 * A client-settings publisher: a preference listener of an MQTT client that puts exactly one boolean,
 * the foreground availability flag, into the JSON it publishes.
 */
internal fun isClientSettingsPublisher(method: Method): Boolean =
    method.name == PREFERENCE_CHANGED && method.returnType == "V" && method.implementation != null &&
        method.isInstance() && method.parameterTypes.size == 2 &&
        method.parameterTypes[0].toString() == FB_SHARED_PREFERENCES &&
        booleanPuts(method).size == 1 && namesMqttClient(method)

/** Where the flag goes into the JSON: the put's index and the register holding the flag. */
internal class AvailabilityPut(val index: Int, val register: Int)

/**
 * The one boolean put of a publisher, checked: nothing jumps onto it, and the flag it puts is the
 * preference read itself, one move-result of a no-argument boolean getter on every way in.
 */
internal fun availabilityPut(method: Method): AvailabilityPut {
    val put = booleanPuts(method).singleOrNull() ?: offlineChanged("no single flag put in ${method.hookId()}")
    val call = method.code()[put] as? FiveRegisterInstruction
    if (call == null || call.registerCount != 3) offlineChanged("an unexpected put in ${method.hookId()}")
    val register = call.registerE
    if (put in jumpTargets(method)) offlineChanged("a jump onto the flag put in ${method.hookId()}")
    val definition = method.writersReaching(put, register).singleOrNull()
    val code = method.code()
    if (definition == null || definition < 1 || code[definition].opcode != Opcode.MOVE_RESULT) {
        offlineChanged("the flag isn't read once in ${method.hookId()}")
    }
    val read = code[definition - 1].reference() as? MethodReference
    if (read == null || read.returnType != "Z" || read.parameterTypes.isNotEmpty()) {
        offlineChanged("the flag doesn't come from Facebook's own setting in ${method.hookId()}")
    }
    return AvailabilityPut(put, register)
}

/** The register a hook at the start rewrites: the status parameter, checked to fit a 4-bit call. */
internal fun statusRegister(method: Method): Int {
    val parameter = if (isPresenceWrite(method)) PRESENCE_STATUS_PARAMETER else 0
    val register = method.parameterRegisterNumber(parameter)
    if (register > 15) offlineChanged("the status sits in v$register in ${method.hookId()}")
    if (0 in jumpTargets(method)) offlineChanged("a jump back to the start of ${method.hookId()}")
    if (ControlFlow.of(method).exceptional[0].isNotEmpty()) offlineChanged("${method.hookId()} starts inside a try")
    return register
}

internal class ConnectionPut(val method: Method, val index: Int, val register: Int, val type: String)

/** A single outgoing store. Never change a register still needed by another part of the request. */
private fun connectionPut(owner: ClassDef, name: String, type: String): ConnectionPut {
    val field = "${owner.type}->$name:$type"
    val opcode = if (type == "Z") Opcode.IPUT_BOOLEAN else Opcode.IPUT_OBJECT
    val stores = owner.methods.filter { it.name == "<init>" }.flatMap { method ->
        method.code().mapIndexedNotNull { index, instruction ->
            if (instruction.opcode != opcode || instruction.reference().toString() != field) return@mapIndexedNotNull null
            val source = (instruction as TwoRegisterInstruction).registerA
            if (index in jumpTargets(method) || ControlFlow.of(method).exceptional[index].isNotEmpty() ||
                method.readsAfter(index, source).isNotEmpty()
            ) offlineChanged("no isolated store for $field")
            ConnectionPut(method, index, source, type)
        }
    }
    return stores.singleOrNull() ?: offlineChanged("${stores.size} constructor stores for $field")
}

/** The methods each hook goes on, found and checked before anything changes. */
internal class OfflineTargets(
    val selfReport: Method,
    val presenceWrite: Method,
    val publishers: List<Method>,
    val connections: List<ConnectionPut>,
)

internal fun findOfflineTargets(): OfflineTargets {
    val reports = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(REPORT_USER_STATUS)) { classDef ->
        if (classDef.type == PRESENCE_MANAGER) reports += classDef.methods.filter(::isSelfStatusReport)
    }
    val writes = classDefByOrNull(PRESENCE_WRITE_REQUEST)?.methods?.filter(::isPresenceWrite).orEmpty()
    val publishers = mutableListOf<Method>()
    // A listener's declaration names FbSharedPreferences, so this hands over every class with one.
    classDefForEachReferencing(types = listOf(FB_SHARED_PREFERENCES)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        publishers += classDef.methods.filter(::isClientSettingsPublisher)
    }
    val report = reports.singleOrNull()
        ?: offlineChanged("${reports.size} self-reports in $PRESENCE_MANAGER tracing \"$REPORT_USER_STATUS\"")
    val write = writes.singleOrNull()
        ?: offlineChanged("${writes.size} six-parameter constructors of $PRESENCE_WRITE_REQUEST")
    // One listener per MQTT client: Facebook has had both since 589.
    if (publishers.size != 2) offlineChanged("${publishers.size} client-settings publishers, expected 2")
    statusRegister(report)
    statusRegister(write)
    publishers.forEach(::availabilityPut)
    val config = classDefByOrNull(XPLAT_CONFIG) ?: offlineChanged("no Xplat connection config")
    val thrift = mutableListOf<ClassDef>()
    classDefForEachReferencing(strings = listOf(MQTT_AVAILABILITY)) { owner ->
        if (owner.fields.any { it.name == MQTT_AVAILABILITY && it.type == BOXED_BOOLEAN }) thrift += owner
    }
    val payload = thrift.singleOrNull() ?: offlineChanged("${thrift.size} MQTT connection payloads")
    val connections = listOf(
        connectionPut(config, "chatOnEnabled", "Z"),
        connectionPut(payload, MQTT_AVAILABILITY, BOXED_BOOLEAN),
    )
    return OfflineTargets(report, write, publishers, connections)
}

/** Puts the hooks in: each report asks the extension before it picks a status. */
internal fun appearOffline() {
    val targets = findOfflineTargets()
    fun mutable(method: Method): MutableMethod = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType && it.parameters() == method.parameters()
    }
    val report = mutable(targets.selfReport)
    val status = statusRegister(report)
    report.addInstructions(0, "invoke-static {v$status}, $SELF_REPORT_CALL\nmove-result v$status")

    val write = mutable(targets.presenceWrite)
    val written = statusRegister(write)
    write.addInstructions(
        0,
        "invoke-static {v$written}, $PRESENCE_WRITE_CALL\nmove-result-object v$written\ncheck-cast v$written, $PRESENCE_STATUS",
    )

    for (publisher in targets.publishers.map(::mutable)) {
        val put = availabilityPut(publisher)
        publisher.addInstructions(put.index, "invoke-static {v${put.register}}, $CLIENT_SETTING_CALL\nmove-result v${put.register}")
    }

    for (put in targets.connections) {
        val call = "$APPEAR_OFFLINE_CLASS->connectionSetting(${put.type})${put.type}"
        val move = if (put.type == "Z") "move-result" else "move-result-object"
        mutable(put.method).addInstructions(
            put.index, "invoke-static {v${put.register}}, $call\n$move v${put.register}",
        )
    }
}
