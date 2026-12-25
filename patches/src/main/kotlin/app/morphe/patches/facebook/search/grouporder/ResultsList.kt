/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.grouporder

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.sponsoredsearch.SearchPages
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.search.PAGE_MODULES
import app.morphe.patches.facebook.search.pageConstructorOf
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/** GroupSearchOrder's hook for the results list's last row on screen, and its hook for a page just added to it. */
internal const val SHOWN = "$GROUP_SEARCH_ORDER_CLASS->shown(Ljava/util/List;Ljava/lang/Object;)V"
internal const val MERGED = "$GROUP_SEARCH_ORDER_CLASS->merged(Ljava/util/List;)V"

/** What Facebook's results list logs when the rows on screen change, from its viewport callback. */
internal const val VIEWPORT_EVENT = "on_viewport_changed"

/** The viewport callback's argument holding the index of the last row on screen: its second. */
internal const val LAST_SHOWN = 1

private const val ARRAY_LIST = "Ljava/util/ArrayList;"
private const val OBJECT = "Ljava/lang/Object;"
private val ADD_ALL_OWNERS = setOf("Ljava/util/AbstractCollection;", ARRAY_LIST, "Ljava/util/Collection;", "Ljava/util/List;")
private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

/**
 * Facebook's one list of search results for a search, which each page's rows go into (#715),
 * named here as on 591 arm64. [append] (LX/0EU5;->A00, given the page) adds the page's modules to
 * the end of [rows] (LX/0GLw's A02) with the addAll at [added], after it has put modules the list
 * already had in their places; the results list component (LX/0EXv) then draws the whole list
 * from a copy of it. The component's viewport callback ([viewport], the synthetic lambda LX/0GM1's
 * invoke) is handed the indexes of the rows on screen, the last of them its second argument
 * ([LAST_SHOWN]), which it logs as [VIEWPORT_EVENT]'s; it keeps the component in [owner] (A01),
 * cast to [component], whose [holder] field (A05) is the list's holder.
 */
internal class ResultsList(
    val append: Method,
    val added: Int,
    val rows: FieldReference,
    val viewport: Method,
    val owner: FieldReference,
    val component: String,
    val holder: FieldReference,
)

private fun smali(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

private fun Method.code(): List<Instruction> = readOnly().implementation?.instructions?.toList().orEmpty()

private fun fieldOf(instruction: Instruction): FieldReference? = (instruction as? ReferenceInstruction)?.reference as? FieldReference

private fun isAddAll(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.INVOKE_VIRTUAL && instruction.opcode != Opcode.INVOKE_INTERFACE) return false
    val call = (instruction as ReferenceInstruction).reference as? MethodReference ?: return false
    return call.name == "addAll" && call.definingClass in ADD_ALL_OWNERS && call.returnType == "Z" &&
        call.parameterTypes.map { it.toString() } == listOf("Ljava/util/Collection;")
}

/**
 * The field [register] holds as the instruction at [index] starts, on every way in: an
 * `iget-object`, through any copies. Throws when a way in brings anything else.
 */
private fun Method.fieldIn(index: Int, register: Int, what: String): FieldReference {
    val code = code()
    val fields = writersReaching(index, register).map { at ->
        val write = code.getOrNull(at)
        when (write?.opcode) {
            Opcode.IGET_OBJECT -> fieldOf(write)!!
            in OBJECT_MOVES -> fieldIn(at, (write as TwoRegisterInstruction).registerB, what)
            else -> throw PatchException("$PATCH: $definingClass->$name hands $what something other than a field")
        }
    }.distinctBy(::smali)
    return fields.singleOrNull()
        ?: throw PatchException("$PATCH: $definingClass->$name hands $what ${fields.joinToString { smali(it) }.ifEmpty { "nothing" }}")
}

/**
 * The results list, found from the page [pages] names: the one method taking a page that reads
 * its modules and adds a collection to an ArrayList field, and the one viewport callback that casts
 * what it keeps to a class holding that field's holder. Throws when either has moved.
 */
internal fun resultsList(pages: SearchPages): ResultsList {
    val page = pages.page
    val pageClass = classDefBy(page)
    val constructor = pageConstructorOf(pageClass.methods, pageClass.superclass, PATCH)
    val modulesRegister = constructor.parameterRegisterNumber(PAGE_MODULES)
    val modules = constructor.code().filter { it.opcode == Opcode.IPUT_OBJECT && (it as TwoRegisterInstruction).registerA == modulesRegister }
        .mapNotNull(::fieldOf).singleOrNull { it.definingClass == page }
        ?: throw PatchException("$PATCH: $page's constructor doesn't keep its modules in one field of its own")

    val appends = mutableListOf<Pair<Method, Int>>()
    classDefForEachReferencing(types = listOf(page)) { classDef ->
        for (method in classDef.methods) {
            if (method.returnType != "V" || AccessFlags.STATIC.isSet(method.accessFlags)) continue
            if (method.parameterTypes.map { it.toString() } != listOf(page)) continue
            val code = method.code()
            if (code.none { it.opcode == Opcode.IGET_OBJECT && fieldOf(it)?.let(::smali) == smali(modules) }) continue
            code.indices.filter { isAddAll(code[it]) }.forEach { appends += method to it }
        }
    }
    val (append, added) = appends.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method taking a $page, reading its modules and adding them to a list, found " +
            appends.joinToString { (method, at) -> "${method.definingClass}->${method.name} at $at" }.ifEmpty { "none" },
    )
    val receiver = (append.code()[added] as FiveRegisterInstruction).registerC
    val rows = append.fieldIn(added, receiver, "the list it adds the page to")
    if (rows.type != ARRAY_LIST) throw PatchException("$PATCH: ${smali(rows)}, the results list, isn't an ArrayList")
    if (append.code().getOrNull(added + 1)?.opcode?.let { it == Opcode.MOVE_RESULT } == true &&
        (append.code()[added + 1] as OneRegisterInstruction).registerA == receiver
    ) {
        throw PatchException("$PATCH: ${append.definingClass}->${append.name} writes over the list right after adding to it")
    }

    val found = mutableListOf<ResultsList>()
    for (callback in methodsHolding(VIEWPORT_EVENT)) {
        if (callback.name != "invoke" || AccessFlags.STATIC.isSet(callback.accessFlags)) continue
        if (callback.returnType != OBJECT || callback.parameterTypes.map { it.toString() } != List(5) { OBJECT }) continue
        val code = callback.code()
        val self = callback.implementation!!.registerCount - 6
        for (at in 0 until code.size - 1) {
            val read = code[at]
            val owner = fieldOf(read)?.takeIf {
                read.opcode == Opcode.IGET_OBJECT && it.definingClass == callback.definingClass && it.type == OBJECT &&
                    (read as TwoRegisterInstruction).registerB == self
            } ?: continue
            val cast = code[at + 1]
            if (cast.opcode != Opcode.CHECK_CAST || (cast as OneRegisterInstruction).registerA != (read as TwoRegisterInstruction).registerA) continue
            val component = ((cast as ReferenceInstruction).reference as TypeReference).type
            val holders = classDefByOrNull(component)?.fields?.filter { it.type == rows.definingClass }.orEmpty()
            val holder = holders.singleOrNull() ?: continue
            found += ResultsList(append, added, rows, callback, owner, component, holder)
        }
    }
    val list = found.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one viewport callback logging \"$VIEWPORT_EVENT\" that keeps a class holding ${rows.definingClass}, found " +
            found.joinToString { "${it.viewport.definingClass} (${it.component})" }.ifEmpty { "none" },
    )
    requireLastShown(list.viewport)
    return list
}

/**
 * Throws unless the index the viewport callback logs as [VIEWPORT_EVENT]'s comes from its
 * [LAST_SHOWN] argument: the last Integer.valueOf before the event's name is handed the answer of
 * a call that unboxed that argument, holding what the callback was handed there.
 */
private fun requireLastShown(callback: Method) {
    val code = callback.code()
    val event = code.indexOfFirst {
        (it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO) &&
            ((it as ReferenceInstruction).reference as StringReference).string == VIEWPORT_EVENT
    }
    val boxed = (event - 1 downTo 0).firstOrNull { at ->
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
        code[at].opcode == Opcode.INVOKE_STATIC && call?.definingClass == "Ljava/lang/Integer;" && call.name == "valueOf"
    } ?: throw PatchException("$PATCH: ${callback.definingClass}->invoke logs no index as \"$VIEWPORT_EVENT\"'s")
    val index = (code[boxed] as FiveRegisterInstruction).registerC
    val argument = callback.parameterRegisterNumber(LAST_SHOWN)
    val unboxes = callback.writersReaching(boxed, index).map { at ->
        val result = code.getOrNull(at)
        val call = code.getOrNull(at - 1)
        if (result?.opcode != Opcode.MOVE_RESULT || call !is FiveRegisterInstruction || argument !in registersOf(call)) {
            throw PatchException("$PATCH: ${callback.definingClass}->invoke logs an index that isn't its argument ${LAST_SHOWN + 1}")
        }
        at - 1
    }
    if (!unboxes.all { callback.holdsEntryValue(it, argument, code) }) {
        throw PatchException("$PATCH: ${callback.definingClass}->invoke writes over its argument ${LAST_SHOWN + 1} before unboxing it")
    }
}

/**
 * Whether [register] holds what the method was handed in it as the instruction at [index] starts,
 * on every way in: never written, or only checked by a check-cast, which keeps the value.
 */
private fun Method.holdsEntryValue(
    index: Int,
    register: Int,
    code: List<Instruction>,
    seen: MutableSet<Int> = mutableSetOf(),
): Boolean = writersReaching(index, register).all { at ->
    at == -1 || (code[at].opcode == Opcode.CHECK_CAST && (!seen.add(at) || holdsEntryValue(at, register, code, seen)))
}

private fun registersOf(call: FiveRegisterInstruction): List<Int> =
    listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)

/**
 * Puts GroupSearchOrder on the results list: [SHOWN] first in its viewport callback, with the list
 * and the last row on screen, and [MERGED] right after the list takes a page, with the list.
 */
internal fun sortAcrossPages(list: ResultsList) {
    val callback = mutableClassDefBy(list.viewport.definingClass).findMutableMethodOf(list.viewport)
    callback.requireLocals(PATCH, 2)
    callback.addInstructions(
        0,
        """
            iget-object v0, p0, ${smali(list.owner)}
            instance-of v1, v0, ${list.component}
            if-eqz v1, :facebook
            check-cast v0, ${list.component}
            iget-object v0, v0, ${smali(list.holder)}
            if-eqz v0, :facebook
            iget-object v0, v0, ${smali(list.rows)}
            move-object/from16 v1, ${callback.parameterRegister(LAST_SHOWN)}
            invoke-static { v0, v1 }, $SHOWN
        """,
        ExternalLabel("facebook", callback.getInstruction(0)),
    )

    val append = mutableClassDefBy(list.append.definingClass).findMutableMethodOf(list.append)
    val add = append.getInstruction(list.added)
    if (!isAddAll(add)) throw PatchException("$PATCH: ${list.append.definingClass}->${list.append.name} moved its addAll")
    val receiver = when (add) {
        is FiveRegisterInstruction -> add.registerC
        is RegisterRangeInstruction -> add.startRegister
        else -> throw PatchException("$PATCH: ${list.append.definingClass}->${list.append.name}'s addAll names no list")
    }
    append.addInstructions(list.added + 1, "invoke-static/range { v$receiver .. v$receiver }, $MERGED")
}
