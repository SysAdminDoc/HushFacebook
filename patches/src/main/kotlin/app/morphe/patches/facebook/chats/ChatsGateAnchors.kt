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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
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
 * "security_rejection" when Android refuses the start.
 */
internal class MessengerLaunchers(val withLink: Method, val plain: Method)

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
    val other = plain.singleOrNull() ?: throw PatchException(
        "$ICON_PATCH: expected one instance Messenger launch beside ${link.definingClass}->${link.name}, found ${plain.size}",
    )
    return MessengerLaunchers(link, other)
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
