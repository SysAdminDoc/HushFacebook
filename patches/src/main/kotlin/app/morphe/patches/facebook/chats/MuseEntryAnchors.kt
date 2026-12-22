/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.chats

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/**
 * Where Meta's Muse agent gets into Facebook's own Chats (#715), read on 589 and 591.
 *
 * Muse has two ways in on the chat list, and an account gets one or the other. The first is a round
 * button floating over the bottom corner. The thread list's controller mounts it from one static
 * method of its own that takes the controller alone, builds the button's host (a class whose name is
 * kept) and adds the button's view to the screen's frame, once the list has its frame and Facebook
 * has settled that the account may have it. Nothing else builds that host, and the controller already
 * copes with a button that was never mounted, so the patch returns first thing from that method while
 * the switch is on.
 *
 * The second is a row in the list. Facebook keeps it as an item of its own and one static method puts
 * it among the chats: given the item, the list and a flag, it takes the server's Muse chats out and
 * puts the item in; given no item, it takes the server's Muse chats out when the flag says so, and
 * else hands the list back. So the patch hands it no item and the flag set, which is Facebook's own
 * way to leave the row out without a second Muse chat showing in its place. A list with no item to
 * begin with is Facebook's. The method has no text of its own, but it asks the row module's helper
 * which chats are Muse's, and that helper carries a method whose name is kept ([MUSE_ROW_GATE]).
 */
internal const val MUSE_BUTTON_HOST = "Lcom/facebook/messaginginblue/musekit/fab/FacebookMuseInboxFabHost;"

/** The method that names the Muse row's helper class: Facebook's own name, its module spelled out behind it. */
internal const val MUSE_ROW_GATE = "hideIfGated\$fbandroid_java_com_facebook_messaginginblue_inbox_muserow_muserow"

/** Whether [method] is the chat list controller's own method that mounts Muse's floating button. */
internal fun mountsMuseButton(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(method.definingClass) &&
        method.implementation?.instructions?.any {
            it.opcode == Opcode.NEW_INSTANCE && (it as ReferenceInstruction).reference.toString() == MUSE_BUTTON_HOST
        } == true

/** The class whose [MUSE_ROW_GATE] [method] is or calls, or null. */
internal fun museRowHelper(method: Method): String? {
    if (method.name == MUSE_ROW_GATE) return method.definingClass
    return method.implementation?.instructions?.firstNotNullOfOrNull {
        ((it as? ReferenceInstruction)?.reference as? MethodReference)?.takeIf { call -> call.name == MUSE_ROW_GATE }?.definingClass
    }
}

/** Whether [method] puts the Muse row's item among the chats, asking [helper] which chats are Muse's. */
internal fun insertsMuseRow(method: Method, helper: String): Boolean {
    val takes = method.parameterTypes.map(CharSequence::toString)
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != LIST_TYPE) return false
    if (takes.size != 3 || takes[1] != LIST_TYPE || takes[2] != "Z") return false
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.any { it.opcode == Opcode.INSTANCE_OF && (it as ReferenceInstruction).reference.toString() == takes[0] } &&
        code.any {
            it.opcode == Opcode.INVOKE_STATIC &&
                ((it as ReferenceInstruction).reference as MethodReference).definingClass == helper
        }
}

private const val LIST_TYPE = "Ljava/util/List;"
