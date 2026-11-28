/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.confirm

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

/*
 * The buttons at the top of a profile or Page (#564). Read from 588, 2026-11-28, arm64 and armv7;
 * the obfuscated names here are for reviewers, the code never writes one down.
 *
 * - The header is drawn with Bloks, but a tap on any of its buttons ends in one static handler
 *   (LX/0Hpy;->A02, taking the tapped view first, the action, six strings and a boolean), the one
 *   method holding the "ProfileDynamicActionBarHandler:NullActionType" log line. Its first string
 *   is the action's type, which it hashes and switches on: FRIEND, FOLLOWING_STATUS, LIKE, MESSAGE
 *   and about forty more.
 * - Add friend, Friends, Requested and Respond are all the FRIEND type. Its arm reads the
 *   friendship status through the action (LX/0IRP;->B3A, LX/0IR6;->DS9, LX/0IQd;->ATS,
 *   LX/0IRE;->Drp) and switches on the ordinal of that enum (LX/02iD;): CAN_REQUEST sends a
 *   request, the others open a sheet. So the extension asks for FRIEND only while the status is
 *   CAN_REQUEST, which it reads through a stub the patch fills with those same getters.
 * - Follow, Following and the Subscribe some languages call it are FOLLOWING_STATUS, and a Page's
 *   Like is LIKE.
 *
 * The hook goes first thing, as the Like handlers' do. It hands the extension the descriptor and
 * every argument, and returns at once when the extension holds the tap. Continue calls the same
 * handler again by reflection, which the extension lets through. Nothing here sends anything.
 */

/** The log line only the profile header's action handler holds. */
internal const val PROFILE_ACTION_LOG = "ProfileDynamicActionBarHandler:NullActionType"

/** AskBeforeLike's kind for a tap at the top of a profile or Page, its own constant. */
internal const val PROFILE_ACTION = 14

/** AskBeforeLike's stub that reads an action's friendship status, filled by [fillFriendshipStub]. */
internal const val FRIENDSHIP_OF = "friendshipOf"

private const val FRIEND = "FRIEND"
private const val CAN_REQUEST = "CAN_REQUEST"
private const val VIEW = "Landroid/view/View;"
private const val STRING = "Ljava/lang/String;"
private const val HASH_CODE = "Ljava/lang/String;->hashCode()I"
private const val ORDINAL = "Ljava/lang/Enum;->ordinal()I"
private const val ENUM = "Ljava/lang/Enum;"

/** How far the FRIEND arm's status read may be from the action, in getters. */
private const val MAX_GETTERS = 8

private val INVOKES = setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL_RANGE)

private fun Instruction.loads(string: String) =
    (opcode == Opcode.CONST_STRING || opcode == Opcode.CONST_STRING_JUMBO) &&
        ((this as ReferenceInstruction).reference as StringReference).string == string

private fun Instruction.invokes(descriptor: String) =
    (this as? ReferenceInstruction)?.reference?.let { it is MethodReference && it.toString() == descriptor } == true

/** The first register an invoke hands over, range or not. */
private fun Instruction.firstRegister() = when (this) {
    is FiveRegisterInstruction -> registerC
    is RegisterRangeInstruction -> startRegister
    else -> -1
}

/**
 * The profile header's action handler: static, void, taking the tapped view first, and switching on
 * the hash of its first string parameter, held in place or moved to a local first.
 */
internal fun isProfileActionHandler(method: Method): Boolean {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != "V") return false
    val types = method.parameterTypes.map(Any::toString)
    if (types.firstOrNull() != VIEW) return false
    val type = types.indexOf(STRING).takeIf { it >= 0 } ?: return false
    val code = method.code()
    val hash = code.indexOfFirst { it.opcode == Opcode.INVOKE_VIRTUAL && it.invokes(HASH_CODE) }
    if (hash < 0) return false
    val hashed = code[hash].firstRegister()
    val held = method.parameterRegisterNumber(type)
    if (hashed == held) return true
    val moved = (0 until hash).lastOrNull { index ->
        val it = code[index]
        it is OneRegisterInstruction && it.registerA == hashed && it.opcode != Opcode.IF_EQZ && it.opcode != Opcode.IF_NEZ
    } ?: return false
    val move = code[moved]
    return move.opcode in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16) &&
        (move as TwoRegisterInstruction).registerB == held
}

/** The one action handler holding [PROFILE_ACTION_LOG], checked for the hook. */
internal fun BytecodePatchContext.profileActionHandler(): LikeHandler {
    val found = methodsHolding(PROFILE_ACTION_LOG).filter(::isProfileActionHandler)
    val method = found.singleOrNull()
        ?: refuse("expected one profile action handler holding \"$PROFILE_ACTION_LOG\", found ${found.size}")
    return LikeHandler(PROFILE_ACTION, method).also { checkHandler(it, "the profile action handler") }
}

/** How the FRIEND arm reads the friendship status: from [action] through [getters] to the enum [status]. */
internal data class FriendshipRoute(val action: String, val getters: List<MethodReference>, val status: String)

/**
 * The getters [handler]'s FRIEND arm reads the friendship status through before it switches on its
 * ordinal, from the action the handler takes to the status enum naming CAN_REQUEST. The stub
 * calls them from the extension's package, so every class on the way has to be public.
 */
internal fun BytecodePatchContext.friendshipRoute(handler: Method): FriendshipRoute {
    val name = descriptorOf(handler)
    val code = handler.code()
    val friend = code.indexOfFirst { it.loads(FRIEND) }
    if (friend < 0) refuse("$name has no $FRIEND arm")
    val ordinal = (friend until code.size).firstOrNull { code[it].opcode == Opcode.INVOKE_VIRTUAL && code[it].invokes(ORDINAL) }
        ?: refuse("$name's $FRIEND arm reads no ordinal")
    val receiver = code[ordinal].firstRegister()
    val result = (friend until ordinal).lastOrNull {
        code[it].opcode == Opcode.MOVE_RESULT_OBJECT && (code[it] as OneRegisterInstruction).registerA == receiver
    } ?: refuse("$name's $FRIEND arm switches on a status no getter answered")

    fun getterAt(index: Int) = ((code[index] as? ReferenceInstruction)?.reference as? MethodReference)
        ?.takeIf { code[index].opcode in INVOKES && it.parameterTypes.isEmpty() && it.returnType.startsWith("L") }

    val last = getterAt(result - 1) ?: refuse("$name's $FRIEND arm reads its status through something other than a getter")
    val getters = mutableListOf(last)
    var at = result - 1
    val parameters = handler.parameterTypes.map(Any::toString)
    while (getters.first().definingClass !in parameters) {
        if (getters.size == MAX_GETTERS) refuse("$name's $FRIEND arm reads its status more than $MAX_GETTERS getters from the action")
        val want = getters.first().definingClass
        at = (friend until at).lastOrNull { getterAt(it)?.returnType == want }
            ?: refuse("$name's $FRIEND arm reads $want from nothing the handler takes")
        getters.add(0, getterAt(at)!!)
    }
    val route = FriendshipRoute(getters.first().definingClass, getters, last.returnType)

    for (getter in getters) {
        val owner = classDefByOrNull(getter.definingClass) ?: refuse("${getter.definingClass} isn't in the app")
        val declared = owner.methods.singleOrNull { it.name == getter.name && it.parameterTypes.isEmpty() && it.returnType == getter.returnType }
        if (!AccessFlags.PUBLIC.isSet(owner.accessFlags) || declared == null || !AccessFlags.PUBLIC.isSet(declared.accessFlags) ||
            AccessFlags.STATIC.isSet(declared.accessFlags)
        ) {
            refuse("$getter isn't a public getter of a public class")
        }
    }
    val status = classDefByOrNull(route.status) ?: refuse("${route.status} isn't in the app")
    if (status.superclass != ENUM || !AccessFlags.PUBLIC.isSet(status.accessFlags) || status.methods.none { holdsString(it, CAN_REQUEST) }) {
        refuse("${route.status} isn't a public enum naming $CAN_REQUEST")
    }
    return route
}

/**
 * Fills AskBeforeLike's friendship stub with [route]: anything but the action answers null, and
 * the action answers its status's name, or null when a getter on the way answers null.
 */
internal fun BytecodePatchContext.fillFriendshipStub(route: FriendshipRoute) {
    val extension = mutableClassDefBy(ASK_BEFORE_LIKE)
    val stubbed = extension.methods.singleOrNull { it.name == FRIENDSHIP_OF && AccessFlags.STATIC.isSet(it.accessFlags) }
        ?: refuse("$ASK_BEFORE_LIKE has no static $FRIENDSHIP_OF")
    // D8 builds the stub in the one register its parameter needs, so it's rebuilt with a second to work in.
    val method = ImmutableMethod(
        ASK_BEFORE_LIKE, stubbed.name, stubbed.parameters, stubbed.returnType, stubbed.accessFlags, null, null,
        MutableMethodImplementation(2),
    ).toMutable()
    val walk = buildString {
        route.getters.forEachIndexed { index, getter ->
            val interfaced = classDefByOrNull(getter.definingClass)?.let { AccessFlags.INTERFACE.isSet(it.accessFlags) } == true
            val from = if (index == 0) "p0" else "v0"
            appendLine("${if (interfaced) "invoke-interface" else "invoke-virtual"} { $from }, $getter")
            appendLine("move-result-object v0")
            appendLine("if-eqz v0, :none")
        }
    }
    if (!extension.methods.remove(stubbed)) refuse("$ASK_BEFORE_LIKE->$FRIENDSHIP_OF couldn't be replaced")
    extension.methods.add(method)
    method.addInstructionsWithLabels(
        0,
        """
            instance-of v0, p0, ${route.action}
            if-eqz v0, :none
            check-cast p0, ${route.action}
            $walk
            invoke-virtual { v0 }, $ENUM->name()$STRING
            move-result-object v0
            return-object v0
            :none
            const/4 v0, 0x0
            return-object v0
        """,
    )
}

/**
 * Hooks the profile header's action handler and fills the friendship stub, both found first, so a
 * build missing either refuses before any code changes.
 */
internal fun BytecodePatchContext.askBeforeProfileAction() {
    val handler = profileActionHandler()
    val route = friendshipRoute(handler.method)
    hookAll(listOf(handler))
    fillFriendshipStub(route)
}
