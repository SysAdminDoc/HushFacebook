/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_LIST
import app.morphe.patches.facebook.misc.upsells.definesImmutableCopy
import app.morphe.patches.facebook.misc.upsells.isEnumNaming
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/*
 * The buttons Facebook shows when a reel is held down (D#763), read from 589 and 591 on 2026-12-21.
 * The obfuscated names here are for reviewers; the code finds each by a kept name or by shape.
 *
 * Every button is a constant of one enum whose names Redex keeps, among them SHOW_MORE (Interested),
 * SHOW_LESS (Not interested), CLEAR_MODE and REELS_SOUND_SETTING (591 LX/0VBr, 589 LX/0VYR). One
 * static method decides which buttons a reel gets and in what order: it takes the session, the
 * reel's story and where the player is, and answers an ImmutableList of those constants (591
 * LX/0VFB;->A00, 589 LX/0Vwk;->A00). The opener reads that list to log it, and the drawer builds one
 * button for each constant in it, in the list's order. Each of the method's two returns goes through
 * the extension, which leaves out the picked buttons and puts the rest in 3-dot menu order for
 * reels, and back through ImmutableList.copyOf, so both callers see the type they always did.
 */

/** Constants only the long press's enum of buttons names together. */
internal val LONG_PRESS_BUTTONS = listOf("REELS_SOUND_SETTING", "SHOW_LESS", "SHOW_MORE", "CLEAR_MODE")

internal const val POST_MENU_LONG_PRESS_ROWS = "$POST_MENU_ITEMS->longPressRows(Ljava/util/List;)Ljava/util/List;"

/** What the method that lists the buttons takes first: the session, the reel's story and where its player is. */
internal val LONG_PRESS_TAKES = listOf(
    "Lcom/facebook/auth/usersession/FbUserSession;",
    "Lcom/facebook/graphql/model/GraphQLStory;",
    "Lcom/facebook/video/common/playerorigin/PlayerOrigin;",
)

private fun refuseLongPress(detail: String): Nothing = throw PatchException("Long press on a reel: $detail")

/**
 * Whether [method] lists the buttons of [enum]: a static that takes [LONG_PRESS_TAKES] first, answers
 * an ImmutableList and loads the enum's constants. One with a try block isn't it, since a hook in
 * front of a return in there could be seen by the handler.
 */
internal fun listsLongPressButtons(method: Method, enum: String): Boolean {
    if (!AccessFlags.STATIC.isSet(method.accessFlags) || method.returnType != IMMUTABLE_LIST) return false
    if (method.parameterTypes.map(CharSequence::toString).take(LONG_PRESS_TAKES.size) != LONG_PRESS_TAKES) return false
    val body = method.implementation ?: return false
    return body.tryBlocks.none() && body.instructions.any {
        it.opcode == Opcode.SGET_OBJECT && ((it as ReferenceInstruction).reference as FieldReference).type == enum
    }
}

/** The one method that lists the buttons under a held reel, ready to change. */
internal fun findLongPressRows(): MutableMethod {
    val enums = classDefByStrings(LONG_PRESS_BUTTONS.first(), StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
        .filter { isEnumNaming(it, LONG_PRESS_BUTTONS) }
    val enum = enums.singleOrNull()?.type
        ?: refuseLongPress("expected 1 enum naming ${LONG_PRESS_BUTTONS.joinToString()}, found ${enums.size}")
    val immutableList = classDefByOrNull(IMMUTABLE_LIST)
    if (immutableList == null || !definesImmutableCopy(immutableList)) {
        refuseLongPress("this Facebook build's ImmutableList has no copyOf(Collection)")
    }
    val lists = mutableListOf<Pair<String, Method>>()
    classDefForEachReferencing(types = listOf(enum)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_PACKAGE)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            if (listsLongPressButtons(method, enum)) lists += classDef.type to method
        }
    }
    val list = lists.singleOrNull()
        ?: refuseLongPress("expected 1 method listing the buttons of $enum, found ${lists.map { it.first }}")
    return mutableClassDefBy(list.first).findMutableMethodOf(list.second)
}
