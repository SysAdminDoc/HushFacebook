/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.p0Register
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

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
internal fun attributeMapBuilder(): Method {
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
internal fun hideProfileButtons() {
    val builder = attributeMapBuilder()
    mutableClassDefBy(builder.definingClass).methods.single {
        it.name == builder.name && it.returnType == builder.returnType &&
            it.parameterTypes.map(CharSequence::toString) == builder.parameterTypes.map(CharSequence::toString)
    }.reportAttributes()
}

/*
 * People and Pages in search results drawn as Bloks (#778, the S22 pass 10, 2026-12-29). Read from
 * 591 arm64 and armv7 and 589 arm64; the obfuscated names here are for reviewers, the code never
 * writes one down.
 *
 * Their Add friend and Follow name no action or event. Every Bloks node keeps its view extensions in
 * one list attribute, and after layout the node class reads that list through one of its own child
 * getters (591 LX/01In;->A08 calling F0G, 589 LX/01HJ;->A09 calling Esq, both with 0x85), right
 * before it throws "Trying to apply View attributes to a Drawable Node is not yet supported" for a
 * drawable, and binds each extension to the drawn view. The accessibility extension's binder (591
 * LX/05rf;->A0F) sets the view's content description from the extension's 0x23, which holds "Add
 * friend" on a person's button and "Name, Follow" on a Page's. Pass 10 showed the child lists leaving
 * that extension out by its label took only the button's role and tap, so the extension now reads
 * which key that list sits under, and leaves out the node holding a hidden button's extension.
 */

/** What the node class throws for a drawable, held only by the step that binds a node's view extensions. */
internal const val VIEW_ATTRIBUTES_ERROR = "Trying to apply View attributes to a Drawable Node is not yet supported"

/** The extension method the key goes into. */
internal const val VIEW_EXTENSIONS_KEY = "viewExtensionsKey"

/**
 * The key [method], a Bloks node class's view attribute step, reads its view extensions under: the
 * constant handed to the one call, before the drawable error, to a child getter of its own class on
 * the node itself, set right before that call. Null unless there's exactly one such call.
 */
internal fun viewExtensionsKeyIn(method: Method): Int? {
    val code = method.implementation?.instructions?.toList() ?: return null
    val error = code.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == VIEW_ATTRIBUTES_ERROR
    }
    if (error < 0 || AccessFlags.STATIC.isSet(method.accessFlags)) return null
    val self = method.p0Register
    val reads = (0 until error).filter { at ->
        val call = code[at]
        val getter = (call as? ReferenceInstruction)?.reference as? MethodReference
        call.opcode == Opcode.INVOKE_VIRTUAL && getter != null && getter.definingClass == method.definingClass &&
            getter.returnType == LIST && getter.parameterTypes.map(Any::toString) == listOf("I") &&
            (call as FiveRegisterInstruction).registerCount == 2 && call.registerC == self
    }
    val read = reads.singleOrNull() ?: return null
    val key = (code[read] as FiveRegisterInstruction).registerD
    val set = code.getOrNull(read - 1) ?: return null
    if (set.opcode !in setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST)) return null
    if ((set as OneRegisterInstruction).registerA != key) return null
    return (set as NarrowLiteralInstruction).narrowLiteral
}

/**
 * Hands ProfileButtons the key every Bloks node keeps its view extensions under (#778). Refuses
 * unless one method of a Bloks node class holds the drawable error and reads one such key.
 */
internal fun fillViewExtensionsKey(): Int {
    val holders = classDefByStrings(VIEW_ATTRIBUTES_ERROR, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }.filter(::isBloksNode)
        .flatMap { node -> node.methods.filter { holdsString(it, VIEW_ATTRIBUTES_ERROR) } }
    val holder = holders.singleOrNull() ?: throw PatchException(
        "$PROFILE_NOTES_PATCH: expected one Bloks node method holding \"$VIEW_ATTRIBUTES_ERROR\", found ${holders.size}",
    )
    val key = viewExtensionsKeyIn(holder) ?: throw PatchException(
        "$PROFILE_NOTES_PATCH: ${holder.definingClass}->${holder.name} reads no one view extensions list",
    )
    val stub = mutableClassDefBy(PROFILE_BUTTONS).methods.singleOrNull {
        it.name == VIEW_EXTENSIONS_KEY && it.parameterTypes.isEmpty() && it.returnType == "I"
    } ?: throw PatchException("$PROFILE_NOTES_PATCH: ProfileButtons has no $VIEW_EXTENSIONS_KEY()")
    stub.returnEarly(key)
    return key
}
