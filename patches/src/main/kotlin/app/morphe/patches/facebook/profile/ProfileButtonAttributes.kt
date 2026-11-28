/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction

/*
 * The Message, Add friend and Follow buttons at the top of profiles and Pages (#564). Read from 588,
 * 2026-11-28, arm64 and armv7; the obfuscated names here are for reviewers, the code never writes one
 * down.
 *
 * - The header is server Bloks. A tap runs bk.action.HandleProfileAction (function id 0x43d8, LX/0XxM;->A00),
 *   whose first argument is a GraphQL tree (LX/08bh;). It reads the tree's profile_action
 *   (getCachedNullableTree of that name's hash), and that action's profile_action_type string is the
 *   type the profile action handler (LX/0Hpy;->A02, the one holding
 *   ProfileDynamicActionBarHandler:NullActionType) switches on. Its FRIEND arm reads the action's
 *   entity and that user's friendship_status.
 * - Those trees reach Bloks as the layout's GraphQL attributes. The one method holding "Unsupported GQL
 *   attribute with type " (LX/05t0;->A06) turns an attribute list into a map from each attribute's
 *   name to its tree. Both of its callers feed it, and the map becomes the layout's parameters, read
 *   by name from its scripts.
 *
 * The patch hands that map to ProfileButtons.attributes right before the method returns it, at the
 * return's own label so the branch past the empty map goes through it too. Nothing else in the method
 * moves, and the map is never changed. ProfileNotes.children, already on every Bloks child getter,
 * then leaves out a node whose own scripts name only actions a switch hides.
 */

/** The parser's error for an attribute it can't read, held only by the map builder. */
internal const val GQL_ATTRIBUTE_ERROR = "Unsupported GQL attribute with type "

/** The tag the map builder logs that error under. */
internal const val GQL_PARSER = "FbBloksGraphQLParser"

internal const val PROFILE_BUTTONS = "$EXTENSION_PACKAGE/profile/ProfileButtons;"
internal const val PROFILE_BUTTONS_ATTRIBUTES = "$PROFILE_BUTTONS->attributes(Ljava/util/Map;)V"

private const val MAP = "Ljava/util/Map;"

/** Whether [method] is the attribute map builder: static, answering a Map, holding both of the parser's strings. */
internal fun isAttributeMapBuilder(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.implementation != null && method.returnType == MAP &&
        holdsString(method, GQL_ATTRIBUTE_ERROR) && holdsString(method, GQL_PARSER)

/** The one attribute map builder in the app. */
internal fun BytecodePatchContext.attributeMapBuilder(): Method {
    val found = methodsHolding(GQL_ATTRIBUTE_ERROR).filter(::isAttributeMapBuilder)
    return found.singleOrNull() ?: throw PatchException(
        "$PROFILE_NOTES_PATCH: expected one static method answering a Map and holding \"$GQL_ATTRIBUTE_ERROR\" " +
            "and \"$GQL_PARSER\", found ${found.size}",
    )
}

/**
 * Hands the map each return answers to ProfileButtons.attributes first. The call goes in at the
 * return's own label, so a branch that jumps straight to the return goes through it too.
 */
internal fun MutableMethod.reportAttributes() {
    val returns = implementation!!.instructions.withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index }
    if (returns.isEmpty()) throw PatchException("$PROFILE_NOTES_PATCH: $definingClass->$name never returns")
    for (index in returns.asReversed()) {
        val map = getInstruction<OneRegisterInstruction>(index).registerA
        addInstructionsAtControlFlowLabel(index, "invoke-static/range { v$map .. v$map }, $PROFILE_BUTTONS_ATTRIBUTES")
    }
}

/** Lets the extension read the actions of the buttons at the top of profiles and Pages. */
internal fun BytecodePatchContext.hideProfileButtons() {
    val builder = attributeMapBuilder()
    mutableClassDefBy(builder.definingClass).methods.single {
        it.name == builder.name && it.returnType == builder.returnType &&
            it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
    }.reportAttributes()
}
