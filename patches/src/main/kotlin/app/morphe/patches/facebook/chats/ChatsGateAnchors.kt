/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Where Facebook decides whether a chat opens inside Facebook (its own Chats, Messaging in Blue)
 * or goes to the Messenger app (#392).
 *
 * One static question over the user session, an instance of its own class and a flag answers it:
 * true when MobileConfig, a stored preference or Facebook's own Messenger check puts this
 * account's chats in Facebook. About two dozen callers ask it, among them the Message button's
 * thread routing, chat deep links, the chat list's router, the jewel count and the chat push
 * handlers. InboxOrMessengerRouterActivity, the one of them that keeps its name, asks it with the
 * flag set and, on false, logs "intent_handler_prepare_to_launch_messenger" and starts Messenger
 * instead of Facebook's Chats. An account Meta hasn't moved into Facebook's Chats gets false
 * everywhere, which is how its Message buttons already open Messenger.
 *
 * Facebook's Messenger check counts Messenger only when it's signed with Facebook's own key, so a
 * re-signed Facebook never sees Meta's Messenger there. The gate's class and method are Redex
 * names (`02MU.A02` on 585), so the gate is found from the router's onCreate by its shape.
 */
internal const val INBOX_ROUTER = "Lcom/facebook/messaginginblue/inbox/activities/InboxOrMessengerRouterActivity;"
private const val GATE_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"

/** What the patch log and its messages call Open chats in Messenger. */
internal const val CHATS_SWITCH = "Open chats in Messenger"

private fun MethodReference.parameters() = parameterTypes.map(CharSequence::toString)

private fun MethodReference.key() =
    definingClass + "->" + name + parameterTypes.joinToString("", "(", ")") + returnType

/**
 * Whether [call] has the gate's shape: answering a boolean over the session, an instance of the
 * class declaring it, and a boolean.
 */
internal fun isChatsGateCall(call: MethodReference): Boolean =
    call.returnType == "Z" && call.parameters() == listOf(GATE_SESSION, call.definingClass, "Z")

/** The distinct static calls of the gate's shape in [onCreate]. */
internal fun chatsGateCalls(onCreate: Method): List<MethodReference> =
    (onCreate.implementation?.instructions ?: emptyList())
        .filter { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
        .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter(::isChatsGateCall)
        .distinctBy { it.key() }

/** The router's onCreate(Bundle), or null when [methods] has none. */
internal fun routerOnCreate(methods: Iterable<Method>): Method? = methods.singleOrNull {
    it.name == "onCreate" && it.returnType == "V" &&
        it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Bundle;")
}

private const val CONTEXT = "Landroid/content/Context;"
private const val INTENT = "Landroid/content/Intent;"
private const val STRING = "Ljava/lang/String;"

/** What Facebook's Messenger launch with a link logs as it starts Messenger. */
internal const val LAUNCH_MESSENGER = "launch_messenger"

/** What both of Facebook's Messenger launches log when Android refuses the start. */
private const val SECURITY_REJECTION = "security_rejection"

internal const val OPEN_IN_COPY = "$HANDOFF->openInCopy($CONTEXT$INTENT$STRING)Z"

/**
 * Facebook's two Messenger launch methods (#614), in the class the chat router builds Messenger's
 * intent with (`0Utg` on 588). Each starts whatever intent it's handed: Meta's Messenger, the Play
 * Store page for it, or its web page, and only Meta's Messenger, so a copy of Messenger under another
 * package name never opens. The router, the Message buttons' thread routing and a few other callers
 * go through one of them. [withLink] is static over a context, the intent, the session, an instance
 * of its own class, the chat's link and what started it, and logs "launch_messenger"; [plain] is an
 * instance method over a context, the intent, the session and what started it. Both log
 * "security_rejection" when Android refuses the start. 590 has no [plain] launch: its two callers
 * run its body themselves (arm64 `LX/0X45;->A0B` and `LX/0Ygt;->A0B`, read 2026-12-13), and those
 * places are [inlined].
 */
internal class MessengerLaunchers(val withLink: Method, val plain: Method?, val inlined: List<InlinedLaunch> = emptyList())

/**
 * A place in [method] that runs the plain launch's body itself: [log] is the index of its call of the
 * launch's log, right before the start that takes the context in [context] and the intent in [intent].
 */
internal class InlinedLaunch(val method: Method, val log: Int, val context: Int, val intent: Int)

private val STATIC_INVOKES = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

/** The log [link] makes as it launches: the one static (session, String)V of its own class it calls. */
internal fun launchLog(link: Method): MethodReference? {
    val logs = link.implementation?.instructions?.toList().orEmpty().filter { it.opcode in STATIC_INVOKES }
        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
        .filter { call ->
            call.definingClass == link.definingClass && call.returnType == "V" &&
                call.parameterTypes.map(CharSequence::toString) == listOf(GATE_SESSION, STRING)
        }
    return logs.distinctBy { it.toString() }.singleOrNull()
}

/** Each call in [method] of the launch's [log] right before a static (Context, Intent)V start. */
internal fun inlinedLaunches(method: Method, log: MethodReference): List<InlinedLaunch> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
        if (code[at].opcode !in STATIC_INVOKES || call?.toString() != log.toString()) return@mapNotNull null
        val start = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.INVOKE_STATIC } as? FiveRegisterInstruction
            ?: return@mapNotNull null
        val started = (start as ReferenceInstruction).reference as? MethodReference ?: return@mapNotNull null
        if (started.returnType != "V" || started.parameterTypes.map(CharSequence::toString) != listOf(CONTEXT, INTENT)) {
            return@mapNotNull null
        }
        InlinedLaunch(method, at, start.registerC, start.registerD)
    }
}

/** Whether [method] is Facebook's Messenger launch with a link. */
internal fun isLinkLaunch(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null && method.returnType == "V" &&
        method.parameters() == listOf(CONTEXT, INTENT, GATE_SESSION, method.definingClass, STRING, STRING) &&
        holdsString(method, LAUNCH_MESSENGER) && holdsString(method, SECURITY_REJECTION)

/** Whether [method] is Facebook's plain Messenger launch. */
internal fun isPlainLaunch(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null && method.returnType == "V" &&
        method.parameters() == listOf(CONTEXT, INTENT, GATE_SESSION, STRING) && holdsString(method, SECURITY_REJECTION)

/** Both of Facebook's Messenger launches, in one class, or a PatchException naming what this build lacks. */
internal fun BytecodePatchContext.messengerLaunchers(): MessengerLaunchers {
    val withLink = mutableListOf<Method>()
    val plain = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(LAUNCH_MESSENGER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        val launches = classDef.methods.filter(::isLinkLaunch)
        if (launches.isEmpty()) return@classDefForEachReferencing
        withLink += launches
        plain += classDef.methods.filter(::isPlainLaunch)
    }
    val link = withLink.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected one static Messenger launch logging \"$LAUNCH_MESSENGER\", found ${withLink.size}",
    )
    if (plain.size == 1) return MessengerLaunchers(link, plain.single())
    // 590 runs the plain launch's body in its callers, outside the launch's class.
    val log = launchLog(link)
    val inlined = mutableListOf<InlinedLaunch>()
    if (plain.isEmpty() && log != null) {
        classDefForEachReferencing(types = listOf(link.definingClass)) { classDef ->
            if (classDef.type.startsWith(EXTENSION_PACKAGE) || classDef.type == link.definingClass) return@classDefForEachReferencing
            classDef.methods.flatMapTo(inlined) { inlinedLaunches(it, log) }
        }
    }
    if (inlined.isEmpty()) {
        throw PatchException(
            "$ICON_PATCH: expected one instance Messenger launch beside ${link.definingClass}->${link.name}, " +
                "or callers running its body, found ${plain.size} launches",
        )
    }
    return MessengerLaunchers(link, null, inlined.distinctBy {
        "${it.method.definingClass}->${it.method.name}${it.method.parameterTypes.joinToString("")}@${it.log}"
    })
}

/**
 * The kept name of a method in the class that answers whether this account's chats live in
 * Facebook (`01u9` on 588), which is how that class is told apart (#614).
 */
internal const val LOW_END_DEVICE = "isLowEndDevice\$fbandroid_java_com_facebook_messaginginblue_common_util_messenger_messenger"

/**
 * Facebook's own question of whether this account's chats live in Facebook (#614): an instance
 * method answering a boolean over the user session, in the class declaring [LOW_END_DEVICE]. It
 * answers true when MobileConfig says so, or when Facebook doesn't count Messenger as installed.
 * Facebook counts it only when it's signed with Facebook's own key (`isSameSignature`, through
 * `PackageManager.checkSignatures`), so next to a re-signed Facebook, Meta's Messenger, a Messenger
 * patched with another key and a copy under another package name all leave this true. The chats
 * gate asks it, but so do the profile Message button and other routes directly, which kept those
 * chats in Facebook with the gate's hook in place. Found through the gate, which calls it.
 */
internal fun BytecodePatchContext.chatsInFacebookQuestion(gate: Method): Method {
    val calls = (gate.implementation?.instructions?.toList() ?: emptyList())
        .filter { it.opcode == Opcode.INVOKE_VIRTUAL || it.opcode == Opcode.INVOKE_VIRTUAL_RANGE }
        .mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        .filter { it.returnType == "Z" && it.parameters() == listOf(GATE_SESSION) }
        .distinctBy { it.key() }
    val asked = calls.mapNotNull { call ->
        classDefByOrNull(call.definingClass)?.takeIf { owner -> owner.methods.any { it.name == LOW_END_DEVICE } }?.let { it to call }
    }
    val (owner, call) = asked.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected the chats gate to ask one (FbUserSession)Z question of the class declaring " +
            "$LOW_END_DEVICE, found ${asked.size}",
    )
    return owner.methods.singleOrNull {
        !AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null && it.name == call.name &&
            it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == listOf(GATE_SESSION)
    } ?: throw PatchException("$ICON_PATCH: ${call.key()} has no body in this build")
}

/** What the profile Message button names itself as when it opens a chat (#614). */
internal const val PROFILE_MESSAGE_TRIGGER = "fb_profile:message_button"

private const val FEED_INTENT_BUILDER = "Lcom/facebook/intent/feed/IFeedIntentBuilder;"
private const val LINK_FORMAT = "Lcom/facebook/common/stringformat/StringFormatUtil;->formatStrLocaleSafe"
private const val NUMBER_LONG = "Ljava/lang/Number;->longValue()J"

internal const val OPEN_PROFILE_CHAT = "$HANDOFF->openProfileChat(Landroid/content/Context;Ljava/lang/Object;)Z"

/**
 * Where the profile Message button has the chat's id and hasn't picked a route yet (#614): [at] is
 * the instruction right after the `move-result-wide` of the id's `Number.longValue()`, with the
 * button's context in [context] and the id, a Long, still in [target].
 */
internal class ProfileMessageRoute(val method: Method, val at: Int, val context: Int, val target: Int)

private fun Instruction.methodCall(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

/** Whether a branch, a goto or a switch case in [code] lands on the instruction at [at]. */
private fun jumpedTo(code: List<Instruction>, at: Int): Boolean {
    val address = IntArray(code.size + 1)
    for (index in code.indices) address[index + 1] = address[index] + code[index].codeUnits
    fun lands(index: Int): Int? = (code[index] as? OffsetInstruction)?.let { address[index] + it.codeOffset }
    if (code.indices.any { lands(it) == address[at] }) return true
    // A switch's cases land relative to the switch, through the payload it names.
    val switchAt = code.indices.filter { code[it].opcode == Opcode.PACKED_SWITCH || code[it].opcode == Opcode.SPARSE_SWITCH }
        .associate { lands(it) to address[it] }
    return code.indices.any { index ->
        val payload = code[index] as? SwitchPayload ?: return@any false
        val from = switchAt[address[index]] ?: return@any false
        payload.switchElements.any { from + it.offset == address[at] }
    }
}

/**
 * [method]'s [ProfileMessageRoute], or null when it isn't the profile Message button's routing
 * (ProfileActionBarMessagingHelper, 589 `LX/0ZE8;->A03`, 590 arm64 `LX/0MOr;->A03`). That method
 * names [PROFILE_MESSAGE_TRIGGER], reads the chat's id with one `Number.longValue()`, and only then
 * asks which way the chat goes. Every way but one stays in Facebook: Facebook's own chat screen
 * when MobileConfig, a stored preference or a no from Facebook's chats question says so, which
 * Open chats in Messenger's answer there gives (#614). The one left is a compose link, built with
 * `formatStrLocaleSafe` over the id and opened through Facebook's intent builder with the
 * button's context, which ends on Get Messenger beside a re-signed Facebook.
 */
internal fun profileMessageRoute(method: Method): ProfileMessageRoute? {
    if (method.returnType != "V" || !holdsString(method, PROFILE_MESSAGE_TRIGGER)) return null
    val code = method.implementation?.instructions?.toList() ?: return null
    val opens = code.indices.filter { at ->
        code[at].methodCall()?.let { it.definingClass == FEED_INTENT_BUILDER && it.name == "getIntentForUri" } == true
    }
    val open = opens.singleOrNull() ?: return null
    val openCall = code[open] as? FiveRegisterInstruction ?: return null
    if (openCall.registerCount != 4) return null
    val context = openCall.registerE
    val link = openCall.registerF
    val format = (open - 1 downTo 0).firstOrNull { code[it].methodCall()?.toString()?.startsWith(LINK_FORMAT) == true }
        ?: return null
    val formatted = code.getOrNull(format + 1)
    if (formatted?.opcode != Opcode.MOVE_RESULT_OBJECT || (formatted as OneRegisterInstruction).registerA != link) return null
    val formatCall = code[format] as? FiveRegisterInstruction ?: return null
    if (formatCall.registerCount < 2) return null
    val target = formatCall.registerD
    val longs = code.indices.filter { at ->
        code[at].methodCall()?.toString() == NUMBER_LONG && (code[at] as? FiveRegisterInstruction)?.registerC == target
    }
    val long = longs.singleOrNull() ?: return null
    val id = code.getOrNull(long + 1)
    if (id?.opcode != Opcode.MOVE_RESULT_WIDE) return null
    val idPair = (id as OneRegisterInstruction).registerA.let { setOf(it, it + 1) }
    val at = long + 2
    if (at >= format || at >= code.size || target in idPair || context in idPair || context > 15 || target > 15) return null
    // Every way to the spot comes through the id's read, so the ask in front of it runs on each.
    if (jumpedTo(code, at)) return null
    // The context the hook hands over is the one the compose link opens with, on every way there.
    val contextAt = method.writersReaching(at, context).toSet()
    if (contextAt.isEmpty() || contextAt != method.writersReaching(open, context).toSet()) return null
    return ProfileMessageRoute(method, at, context, target)
}

/** The profile Message button's [ProfileMessageRoute], or a PatchException naming what this build lacks. */
internal fun BytecodePatchContext.profileMessageButton(): ProfileMessageRoute {
    val routes = mutableListOf<ProfileMessageRoute>()
    classDefForEachReferencing(strings = listOf(PROFILE_MESSAGE_TRIGGER)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        classDef.methods.mapNotNullTo(routes, ::profileMessageRoute)
    }
    return routes.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected one method naming \"$PROFILE_MESSAGE_TRIGGER\" that reads the chat's id once and " +
            "opens a compose link through $FEED_INTENT_BUILDER, found ${routes.size}",
    )
}

/** Facebook's chats gate, found through the router, or a PatchException naming what this build lacks. */
internal fun BytecodePatchContext.chatsGate(): Method {
    val router = classDefByOrNull(INBOX_ROUTER) ?: throw PatchException("$ICON_PATCH: $INBOX_ROUTER isn't in this build")
    val onCreate = routerOnCreate(router.methods)
        ?: throw PatchException("$ICON_PATCH: $INBOX_ROUTER has no onCreate(Bundle)")
    val calls = chatsGateCalls(onCreate)
    val call = calls.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected $INBOX_ROUTER.onCreate to ask one static (FbUserSession, its own class, Z)Z gate, " +
            "found ${calls.size}",
    )
    val owner = classDefByOrNull(call.definingClass)
        ?: throw PatchException("$ICON_PATCH: the chats gate's class ${call.definingClass} isn't in this build")
    return owner.methods.singleOrNull {
        AccessFlags.STATIC.isSet(it.accessFlags) && it.implementation != null && it.name == call.name &&
            it.returnType == "Z" && it.parameterTypes.map(CharSequence::toString) == call.parameters()
    } ?: throw PatchException("$ICON_PATCH: ${call.key()} has no static body in this build")
}

/** Facebook's Get Messenger screen, by its kept manifest name (#614). */
internal const val DIODE_SCREEN = "Lcom/facebook/katana/orca/diode/DiodeMessengerActivity;"

internal const val LEAVE_DIODE = "$HANDOFF->leaveDiode(Landroid/app/Activity;)Z"

internal const val LEAVE_DIODE_BEFORE_SIGN_IN = "$HANDOFF->leaveDiodeBeforeSignIn(Landroid/content/Context;Landroid/content/Intent;)Z"

private fun Instruction.diodeCall(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

/**
 * Where Facebook's Get Messenger screen lays itself out (#614): [layout] is the index of the first
 * `setContentView(I)V` in its onActivityCreate, called on [screen], right after the `const` of the
 * layout's resource id. [started] holds whether Facebook's own start of Messenger just before went
 * through: that start answers a boolean over (Context, Intent), and an `if-eqz` on its answer jumps
 * to the resource id, as every route that starts nothing does. Those routes still hold the 0
 * Facebook put in [started] before its first branch (588: v4, from `const/4 v4 0x0`).
 * [signIn] is that start itself, or null when the patch can't go in right before it.
 */
internal class DiodeLayout(val method: Method, val layout: Int, val screen: Int, val started: Int, val signIn: DiodeStart?)

/**
 * Facebook's own start of Messenger in its Get Messenger screen (#614), at [call], passing [context]
 * and [intent]: on 588 Messenger's sign-in handoff, laid out after even when Messenger dropped it.
 * Nothing jumps onto the call, and the call reads no register of [DiodeLayout.started].
 */
internal class DiodeStart(val call: Int, val context: Int, val intent: Int)

/** [method]'s [DiodeLayout], or null when it doesn't lay out the way that describes. */
internal fun diodeLayout(method: Method): DiodeLayout? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val address = IntArray(code.size + 1)
    for (at in code.indices) address[at + 1] = address[at] + code[at].codeUnits
    fun lands(at: Int): Int? = (code[at] as? OffsetInstruction)?.let { address[at] + it.codeOffset }
    // A switch's cases land relative to the switch, through the payload it names.
    val switchAt = code.indices.filter { code[it].opcode == Opcode.PACKED_SWITCH || code[it].opcode == Opcode.SPARSE_SWITCH }
        .associate { lands(it) to address[it] }
    val cases = code.indices.flatMap { at ->
        val payload = code[at] as? SwitchPayload ?: return@flatMap emptyList()
        val from = switchAt[address[at]] ?: return@flatMap emptyList()
        payload.switchElements.map { from + it.offset }
    }
    val layout = code.indexOfFirst { instruction ->
        instruction.opcode == Opcode.INVOKE_VIRTUAL && instruction.diodeCall()?.let { call ->
            call.name == "setContentView" && call.returnType == "V" && call.parameterTypes.map(CharSequence::toString) == listOf("I")
        } == true
    }
    if (layout < 1) return null
    val view = code[layout] as FiveRegisterInstruction
    val id = code[layout - 1]
    if (id.opcode != Opcode.CONST && id.opcode != Opcode.CONST_HIGH16) return null
    if ((id as OneRegisterInstruction).registerA != view.registerD) return null
    // Code put in just before the call runs on every route to the layout: nothing jumps to the call itself.
    if (code.indices.any { lands(it) == address[layout] } || address[layout] in cases) return null
    val starts = code.indices.filter { at ->
        at >= 2 && code[at].opcode == Opcode.IF_EQZ && lands(at) == address[layout - 1] &&
            code[at - 1].opcode == Opcode.MOVE_RESULT &&
            (code[at - 1] as OneRegisterInstruction).registerA == (code[at] as OneRegisterInstruction).registerA &&
            code[at - 2].diodeCall()?.let { call ->
                call.returnType == "Z" && call.parameterTypes.map(CharSequence::toString) == listOf(CONTEXT, INTENT)
            } == true
    }
    val start = starts.singleOrNull() ?: return null
    val started = (code[start] as OneRegisterInstruction).registerA
    // Facebook zeroes [started] where no earlier branch can pass it by, and only the start's answer
    // writes it again before the layout, so every route there holds a boolean the hook can read.
    val zero = code.indices.firstOrNull { at ->
        code[at].opcode == Opcode.CONST_4 && (code[at] as OneRegisterInstruction).registerA == started &&
            (code[at] as NarrowLiteralInstruction).narrowLiteral == 0
    } ?: return null
    if (zero > start - 2 || (0 until zero).any { at -> (lands(at) ?: 0) > address[zero] }) return null
    fun writes(at: Int): Boolean {
        val instruction = code[at]
        if (!instruction.opcode.setsRegister() || instruction !is OneRegisterInstruction) return false
        return instruction.registerA == started || (instruction.opcode.setsWideRegister() && instruction.registerA + 1 == started)
    }
    if ((zero + 1 until layout).any { it != start - 1 && writes(it) }) return null
    // The start itself takes a guard of its own, which borrows [started] before the call writes it.
    val call = start - 2
    val arguments = (code[call] as? FiveRegisterInstruction)?.let { invoke ->
        listOf(invoke.registerC, invoke.registerD, invoke.registerE, invoke.registerF, invoke.registerG).take(invoke.registerCount)
    }
    val signIn = if (arguments == null || arguments.size < 2 || started in arguments ||
        code.indices.any { lands(it) == address[call] } || address[call] in cases
    ) null else DiodeStart(call, arguments[arguments.size - 2], arguments.last())
    return DiodeLayout(method, layout, view.registerC, started, signIn)
}

/** The Get Messenger screen's [DiodeLayout], or a PatchException naming what this build lacks. */
internal fun BytecodePatchContext.diodeScreen(): DiodeLayout {
    val screen = classDefByOrNull(DIODE_SCREEN) ?: throw PatchException("$ICON_PATCH: $DIODE_SCREEN isn't in this build")
    val create = screen.methods.singleOrNull {
        it.name == "onActivityCreate" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Bundle;")
    } ?: throw PatchException("$ICON_PATCH: $DIODE_SCREEN has no onActivityCreate(Bundle)")
    val layout = diodeLayout(create) ?: throw PatchException(
        "$ICON_PATCH: $DIODE_SCREEN doesn't lay itself out after one (Context, Intent)Z start of Messenger",
    )
    if (layout.screen > 15 || layout.started > 15) {
        throw PatchException("$ICON_PATCH: $DIODE_SCREEN keeps itself or its start's answer past v15")
    }
    return layout
}
