/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.grouporder

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.sponsoredsearch.USER_SESSION
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.util.MethodUtil

internal const val PATCH = "Default group order"

/** The extension class both hooks ask. */
internal const val GROUP_ORDER_CLASS = "$EXTENSION_PACKAGE/feed/DefaultGroupOrder;"

/** What Facebook reports when its memory of a group's order has no key for the group, loaded only by the method that reads it. */
internal const val READS_THE_ORDER = "get_last_set_sort_option_pref_key_is_null"

private const val STRING = "Ljava/lang/String;"
private const val ENUM = "Ljava/lang/Enum;"

/**
 * Default group order (D#763).
 *
 * Facebook keeps the order picked in a group's sort menu under "group_feed_last_set_sort_option"
 * and the group's id, in one class (591 arm64: LX/0FDp). Its reader ([READS_THE_ORDER], A01) turns
 * the saved name into the sort enum (LX/0FAV, through its own A00(String)) and answers null for a
 * group with none. Each of its callers (the group page's fetch and refresh, the background request,
 * and the sort menu's row) asks one MobileConfig flag first (LX/0FCe's A02, taking the session), as
 * do the methods that save and clear the order.
 *
 * The flag asks the extension first, which answers yes while an order is chosen, and each answer of
 * the reader goes past the extension, which names the chosen order for a group with none. The name
 * becomes Facebook's own enum through the call the reader itself makes.
 */
@Suppress("unused")
val defaultGroupOrderPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Default group order",
    description = "Opens groups in the order you choose, Most relevant, Recent activity or New posts, instead of the " +
        "one Facebook picks. A group where you pick another order keeps it. Starts off. Turn it on and pick an " +
        "order in Hushfacebook settings > News feed.",
) {
    category("Navigation")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("defaultGroupOrder")
        openGroupsInTheChosenOrder()
        enableStatus("defaultGroupOrder")
    }
}

private val Instruction.call: MethodReference?
    get() = (this as? ReferenceInstruction)?.reference as? MethodReference

private val STATIC_CALLS = setOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

private fun Method.code(): List<Instruction> = readOnly().implementation?.instructions?.toList().orEmpty()

private fun parametersOf(method: MethodReference) = method.parameterTypes.map { it.toString() }

private fun smali(method: MethodReference) =
    "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

/**
 * How a name becomes the order: [call], which answers the enum itself, or, with a [fallback], the
 * app's shared name lookup, which takes the constant to answer for a name it doesn't know and
 * answers a plain Enum (589's Android 9 build: LX/04sE's A0T, handed LX/0EcC's A0C).
 */
internal class NameToOrder(val call: MethodReference, val fallback: FieldReference?)

/** The call in [method] that turns a name into the type [method] answers, or null when it isn't one single call. */
internal fun nameToOrder(method: Method): NameToOrder? {
    val code = method.code()
    val calls = code.indices.filter { code[it].opcode in STATIC_CALLS }
    val own = calls.mapNotNull { code[it].call }
        .filter { it.returnType == method.returnType && parametersOf(it) == listOf(STRING) }.distinctBy(::smali)
    if (own.isNotEmpty()) return own.singleOrNull()?.let { NameToOrder(it, null) }
    return calls.mapNotNull { at ->
        val call = code[at].call?.takeIf { it.returnType == ENUM && parametersOf(it) == listOf(STRING, ENUM) }
            ?: return@mapNotNull null
        // The constant goes in right before, and the answer is cast to the order right after.
        val load = code.getOrNull(at - 1)?.takeIf { it.opcode == Opcode.SGET_OBJECT } ?: return@mapNotNull null
        val constant = ((load as ReferenceInstruction).reference as FieldReference)
            .takeIf { it.type == method.returnType && it.definingClass == method.returnType } ?: return@mapNotNull null
        val cast = code.getOrNull(at + 2)?.takeIf { it.opcode == Opcode.CHECK_CAST } ?: return@mapNotNull null
        val answer = code[at + 1].takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: return@mapNotNull null
        NameToOrder(call, constant).takeIf {
            code[at].namedRegisters().lastOrNull() == (load as OneRegisterInstruction).registerA &&
                (cast as OneRegisterInstruction).registerA == (answer as OneRegisterInstruction).registerA &&
                ((cast as ReferenceInstruction).reference as TypeReference).type == method.returnType
        }
    }.singleOrNull()
}

/** Whether [method] has the shape of the reader: a group's id in, the order's enum out, made from its saved name. */
internal fun readsAnOrder(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && parametersOf(method) == listOf(STRING) &&
        method.returnType.startsWith("L") && method.returnType != STRING && nameToOrder(method) != null

/**
 * The flag each call of [reader] in [method] waits on: the nearest call before it that takes the
 * session first and answers a boolean. Null stands for a call with none.
 */
internal fun flagsBefore(method: Method, reader: MethodReference): List<MethodReference?> {
    val code = method.code()
    return code.indices.filter { code[it].call?.let(::smali) == smali(reader) }.map { at ->
        (at - 1 downTo 0).firstNotNullOfOrNull { before ->
            code[before].takeIf { it.opcode in STATIC_CALLS }?.call
                ?.takeIf { it.returnType == "Z" && parametersOf(it).firstOrNull() == USER_SESSION }
        }
    }
}

/** The method that reads a group's order. */
internal fun orderReader(): Method {
    val readers = methodsNaming(READS_THE_ORDER, ::readsAnOrder)
    return readers.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method loading \"$READS_THE_ORDER\" that takes a group's id and answers its order, found " +
            readers.joinToString { smali(it) }.ifEmpty { "none" },
    )
}

/** The one flag every caller of [reader] asks first. */
internal fun rememberFlag(reader: Method): MethodReference {
    val flags = mutableListOf<MethodReference?>()
    classDefForEachReferencing(types = listOf(reader.definingClass)) { owner ->
        if (owner.type.startsWith(EXTENSION_CLASSES) || owner.type == reader.definingClass) return@classDefForEachReferencing
        owner.methods.forEach { flags += flagsBefore(it, reader) }
    }
    val flag = flags.filterNotNull().distinctBy(::smali).singleOrNull()
    if (flag == null || flags.any { it == null }) throw PatchException(
        "$PATCH: expected every caller of ${smali(reader)} to ask one flag first, found " +
            flags.groupingBy { it?.let(::smali) ?: "no flag" }.eachCount(),
    )
    return flag
}

internal fun openGroupsInTheChosenOrder() {
    val reader = orderReader()
    val flag = rememberFlag(reader)
    val owner = mutableClassDefBy(flag.definingClass)
    val asked = owner.methods.singleOrNull { MethodUtil.methodSignaturesMatch(it, flag) }
        ?: throw PatchException("$PATCH: ${flag.definingClass} has no ${smali(flag)}")
    asked.askWhetherToRemember()
    mutableClassDefBy(reader.definingClass).findMutableMethodOf(reader).giveTheChosenOrder(nameToOrder(reader)!!)
}

/** The flag answers yes while the extension wants orders remembered, and Facebook's own answer otherwise. */
private fun MutableMethod.askWhetherToRemember() {
    val locals = implementation!!.registerCount - MethodUtil.getParameterRegisterCount(this)
    if (locals < 1) throw PatchException("$PATCH: $definingClass->$name has no register to answer in")
    addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $GROUP_ORDER_CLASS->remembers()Z
            move-result v0
            if-eqz v0, :facebook
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/** Every answer goes past the extension. The name it gives back becomes the order through [toOrder]. */
private fun MutableMethod.giveTheChosenOrder(toOrder: NameToOrder) {
    val answers = implementation!!.instructions.withIndex()
        .filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index }
    if (answers.isEmpty()) throw PatchException("$PATCH: $definingClass->$name answers nothing")
    for (at in answers.asReversed()) {
        val order = getInstruction<OneRegisterInstruction>(at).registerA
        // Nothing is read after an answer but the answer itself, so any other register is free.
        val name = if (order == 0) 1 else 0
        addInstructionsAtControlFlowLabel(
            at,
            """
                invoke-static/range { v$order .. v$order }, $GROUP_ORDER_CLASS->orderFor(Ljava/lang/Object;)$STRING
                move-result-object v$name
                if-eqz v$name, :kept
                ${orderSmali(toOrder, returnType, name, order)}
            """,
            ExternalLabel("kept", getInstruction(at)),
        )
    }
}

/** Smali turning the name in [name] into an [orderType] in [order] the way the reader does. */
private fun orderSmali(toOrder: NameToOrder, orderType: String, name: Int, order: Int): String {
    val fallback = toOrder.fallback ?: return """
        invoke-static { v$name }, ${smali(toOrder.call)}
        move-result-object v$order
    """
    return """
        sget-object v$order, ${fallback.definingClass}->${fallback.name}:${fallback.type}
        invoke-static { v$name, v$order }, ${smali(toOrder.call)}
        move-result-object v$order
        check-cast v$order, $orderType
    """
}
