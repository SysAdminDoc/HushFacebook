/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.grouporder

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.ads.sponsoredsearch.IMMUTABLE_LIST
import app.morphe.patches.facebook.ads.sponsoredsearch.SearchPages
import app.morphe.patches.facebook.ads.sponsoredsearch.requireSharedPageShape
import app.morphe.patches.facebook.ads.sponsoredsearch.searchPages
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.words.SEARCH_CARD_KEY
import app.morphe.patches.facebook.feed.words.builds
import app.morphe.patches.facebook.feed.words.cardTreeField
import app.morphe.patches.facebook.feed.words.castThenCalled
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.search.filterPageModulesFirst
import app.morphe.patches.facebook.search.pageConstructorOf
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

internal const val PATCH = "Sort group search results"

/** The extension class that puts a page's group results in member order, and its stub this patch fills. */
internal const val GROUP_SEARCH_ORDER_CLASS = "$EXTENSION_PACKAGE/search/GroupSearchOrder;"
internal const val GROUP_LINE_STUB = "groupLine"

/** The key Facebook's search results converter loads as it builds a group result's row (589 arm64: LX/0CyX's run). */
internal const val GROUP_ROW_KEY = "search:viewmodel:group"

/** The GraphQL type name of a group, which the converter switches on by its hash to tell a group from a person or a Page. */
internal const val GROUP_TYPE_NAME = "Group"

/** The registers the filled stub uses: v0 to v7 and its parameter. */
internal const val GROUP_LINE_REGISTERS = 9

private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val CLASS = "Ljava/lang/Class;"
private const val CHAR_SEQUENCE = "Ljava/lang/CharSequence;"

/** A call made with constants after its first argument, or with none: the call, and each constant (an Int, or a class type). */
internal class ConstantCall(val call: MethodReference, val constants: List<Any>)

/** How a build's group results show their lines: [GroupRows] up to 589, [EntityGroupRows] from 590 on. */
internal sealed interface GroupLines {
    val pages: SearchPages
}

/**
 * How 590 shows a group result, named here as on 590 arm64. The search results converter and its
 * lines reader are gone: the page hands a module's [tree] (LX/0E03's A0B) to the method that picks
 * a result's card (LX/0DyQ's render), which casts it to a result and asks it, through [view]
 * (LX/0H2h's APu), for an entity result that the entity card (LX/0vFl, loading the
 * "search-result-" key) draws. The card asks that result for its entity through [entity]
 * (LX/0xyP's GRW, then LX/0xyO's Aoz, an LX/0jnQ). The entity answers what it is through [kind]
 * (GIb, an LX/0jjy) and [typeName], and the lines under its name through [lines], each a call
 * answering something with words and that something's getText (GEY and GS9). The Groups tab shows
 * each group as a result with buttons (its Join) instead, which the same tree answers through
 * another call; [wrapped] holds each such way to the same entity result.
 */
internal class EntityGroupRows(
    override val pages: SearchPages,
    val tree: FieldReference,
    val view: MethodReference,
    val entity: List<MethodReference>,
    val kind: MethodReference,
    val typeName: MethodReference,
    val lines: List<Pair<MethodReference, MethodReference>>,
    val wrapped: List<WrappedResults> = emptyList(),
) : GroupLines

/**
 * A result with buttons on 590 (#683), named here as on 590 arm64: the tree answers it through
 * [result] (LX/0H2h's APr, an LX/0y6j), its card (LX/0vNy) reads its items through [list] (GjV),
 * casts each to [item] (LX/0xyE) and asks it, through [itemResult] (APu), for the entity result
 * [EntityGroupRows.view] answers on a plain result. [listCall] and [itemCall] are the invoke kinds
 * [list] and [itemResult] take.
 */
internal class WrappedResults(
    val result: MethodReference,
    val list: MethodReference,
    val item: String,
    val itemResult: MethodReference,
    val listCall: String,
    val itemCall: String,
)

/**
 * How Facebook builds a group result's row from a search module, named here as on 589 arm64:
 * the module's [edge] (LX/0CyF's A02, an LX/01cL), the edge's [node] (A0r, an LX/0Cyf), the
 * node's [results] (A01, or on the Android 9 build the tree read it wraps, LX/01Bu's A0J with its
 * two keys) and their [items] (A1d), one item's [entity] (A0q) and its [typeName]; the
 * row holder built with [parent] (LX/0D0V's `(01cL, Object, I)`) and the item's row made with
 * [child] (A00); and the row's lines: the lines holder the [reader] singleton (LX/119P's A00) answers
 * through [lines] (A02, an LX/0jLj), its list of lines ([lineList], read the way the reader's
 * meta lines are, LX/119P's A00) and each line's words ([lineTree], LX/01BA's A08, then [lineText],
 * LX/07cp's A0s).
 */
internal class GroupRows(
    override val pages: SearchPages,
    val edge: FieldReference,
    val node: MethodReference,
    val results: ConstantCall,
    val items: MethodReference,
    val entity: MethodReference,
    val typeName: MethodReference,
    val parent: MethodReference,
    val child: MethodReference,
    val reader: FieldReference,
    val lines: MethodReference,
    val lineList: ConstantCall,
    val lineTree: ConstantCall,
    val lineText: MethodReference,
) : GroupLines

/**
 * Sort group search results (#683).
 *
 * A group's member count reaches the app only as the words of the lines under its name in its
 * search result ("Public · 12K members · 10+ posts a day"). Facebook's search results converter
 * builds each result's row from a module of the page (589 arm64: LX/0CyX's run, the redex
 * SearchResultsViewModelFactory's convertResultsInBackgroundInternal): it walks the module's edge to
 * its node, the node's results and each result's entity, makes the item's row holder, and for a
 * group ([GROUP_ROW_KEY], told apart by its type name [GROUP_TYPE_NAME]) hands that holder to a
 * reader singleton for the row's lines, the first shown as the subtitle and the rest as meta lines.
 * The subtitle reader also wants a Context for an icon and a theme color, so the stub reads the
 * lines itself, every one, with the calls the meta line reader makes.
 *
 * The extension's [GROUP_LINE_STUB] is rebuilt to take those same steps for a module holding one
 * result whose entity is a group, and to answer every line's words, one line each, or null for any
 * other module, so nothing else is ever read as a group. The page's modules reach the extension
 * through the hook first in the page constructor that Hide sponsored search results and Hide Meta
 * AI in search share (SearchResultsPageHook.kt), where GroupSearchOrder runs after the filters,
 * behind its own switch. The server sends the page a batch at a time as you scroll, so each batch is
 * put in order as it is built. Facebook then adds the batch to its one list of results for the
 * search, and right after it does, the groups of that list past the furthest row it has had on
 * screen go in order together, the new batch's among them ([ResultsList], #715). A module that
 * holds several results keeps its place.
 *
 * 590 dropped the converter: a group result is an entity card drawn straight from the module's tree
 * ([EntityGroupRows]), so there the stub takes that way to the same lines. 590's Groups tab draws
 * each group as a result with buttons around that same entity result (its Join), which the stub
 * reads too ([WrappedResults]); pass 31 saw that tab keep Facebook's order with no group read.
 * Pass 32 then showed the tab's groups come as modules holding one native template view instead,
 * the member count only in the template's text, so every stub ends by handing a module nothing
 * else read to the extension's template reader ([TemplateRows]).
 */
@Suppress("unused")
val sortGroupSearchResultsPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Sort group search results",
    description = "Puts the groups with the most members first in the search results loaded so far, going by the " +
        "member count under each group's name. Starts off. Turn it on in Hushfacebook settings > Search.",
) {
    category("Navigation")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("groupSearchOrder")
        sortGroupRows(groupLines())
        enableStatus("groupSearchOrder")
    }
}

/**
 * The way this build shows a group result's lines: the converter's ([groupRows]), or, where the
 * converter is gone (590), the entity card's ([entityGroupRows]). Throws, with both reasons, when
 * neither is there.
 */
internal fun groupLines(): GroupLines {
    val converter = try {
        return groupRows()
    } catch (moved: PatchException) {
        moved
    }
    return try {
        entityGroupRows()
    } catch (entity: PatchException) {
        throw PatchException("${converter.message}, and ${entity.message}")
    }
}

/**
 * Fills GroupSearchOrder's groupLine from [rows] and puts the shared page hook first in the page
 * constructor, which the extension then runs GroupSearchOrder in. The hook goes in once whichever
 * search patches ask for it. Then GroupSearchOrder's hooks go on the results list each page is
 * added to ([sortAcrossPages]), found before anything changes.
 */
internal fun sortGroupRows(rows: GroupLines) {
    val list = resultsList(rows.pages)
    fillGroupLine(rows)
    val page = mutableClassDefBy(rows.pages.page)
    val constructor = pageConstructorOf(page.methods, page.superclass, PATCH)
    requireSharedPageShape(constructor, rows.pages.moduleList)
    constructor.filterPageModulesFirst(PATCH)
    sortAcrossPages(list)
}

private fun parametersOf(method: MethodReference) = method.parameterTypes.map { it.toString() }

private fun callOf(instruction: Instruction, vararg opcodes: Opcode): MethodReference? =
    if (instruction.opcode in opcodes) (instruction as ReferenceInstruction).reference as? MethodReference else null

private fun virtualCall(instruction: Instruction) = callOf(instruction, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

private fun staticCall(instruction: Instruction) = callOf(instruction, Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE)

private fun directCall(instruction: Instruction) = callOf(instruction, Opcode.INVOKE_DIRECT, Opcode.INVOKE_DIRECT_RANGE)

private fun stringOf(instruction: Instruction): String? =
    if (instruction.opcode == Opcode.CONST_STRING || instruction.opcode == Opcode.CONST_STRING_JUMBO) {
        ((instruction as ReferenceInstruction).reference as StringReference).string
    } else {
        null
    }

private fun castsTo(instruction: Instruction, type: String) =
    instruction.opcode == Opcode.CHECK_CAST && ((instruction as ReferenceInstruction).reference as TypeReference).type == type

/** One call or field as smali names it. */
private fun smali(method: MethodReference) =
    "${method.definingClass}->${method.name}(${method.parameterTypes.joinToString("")})${method.returnType}"

private fun smali(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

/** The registers [call] hands its arguments in, the object first for an instance call. */
private fun argumentRegisters(call: Instruction): List<Int> = when (call) {
    is RegisterRangeInstruction -> (call.startRegister until call.startRegister + call.registerCount).toList()
    is FiveRegisterInstruction ->
        listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
    else -> emptyList()
}

private val NARROW_CONSTANTS = setOf(Opcode.CONST_4, Opcode.CONST_16, Opcode.CONST, Opcode.CONST_HIGH16)

/**
 * The constant the last write of [register] before [index] in [code] put there: an Int for a
 * const, a class type for a const-class, or null when something else wrote it.
 */
private fun constantBefore(code: List<Instruction>, index: Int, register: Int): Any? {
    for (at in index - 1 downTo 0) {
        val instruction = code[at]
        if (!instruction.opcode.setsRegister() || (instruction as? OneRegisterInstruction)?.registerA != register) continue
        return when (instruction.opcode) {
            Opcode.CONST_CLASS -> ((instruction as ReferenceInstruction).reference as TypeReference).type
            in NARROW_CONSTANTS -> (instruction as NarrowLiteralInstruction).narrowLiteral
            else -> null
        }
    }
    return null
}

/** Whether [type] is [parent] or one of its subclasses. */
private fun inherits(type: String, parent: String): Boolean =
    generateSequence(type) { classDefByOrNull(it)?.superclass }.any { it == parent }

/** [code]'s call at [index] with the constants it hands after its first argument, which have to match its parameters. */
private fun constantCall(code: List<Instruction>, index: Int, call: MethodReference, what: String): ConstantCall {
    val static = code[index].opcode == Opcode.INVOKE_STATIC || code[index].opcode == Opcode.INVOKE_STATIC_RANGE
    val constants = argumentRegisters(code[index]).drop(1).map {
        constantBefore(code, index, it) ?: throw PatchException("$PATCH: ${smali(call)}, $what, isn't handed constants")
    }
    // An instance call's first register is its object, a static call's its first parameter.
    val kinds = if (static) parametersOf(call).drop(1) else parametersOf(call)
    val matches = kinds.size == constants.size && kinds.zip(constants).all { (kind, constant) ->
        (kind == "I" && constant is Int) || (kind == CLASS && constant is String)
    }
    if (!matches) throw PatchException("$PATCH: ${smali(call)}, $what, is handed $constants for ${kinds.joinToString("")}")
    return ConstantCall(call, constants)
}

/**
 * Walks [method]'s code forward, each step the first instruction after the last that [pick] answers.
 * It only reads, so the body gets no editable copy ([readOnly]).
 */
private class Walk(val method: Method) {
    val code = method.readOnly().implementation?.instructions?.toList().orEmpty()

    fun <T : Any> next(after: Int, what: String, until: Int = code.size, pick: (Instruction) -> T?): Pair<Int, T> =
        nextOrNull(after, until, pick) ?: throw PatchException(
            "$PATCH: ${method.definingClass}->${method.name} has no $what where it builds a search result's row",
        )

    fun <T : Any> nextOrNull(after: Int, until: Int = code.size, pick: (Instruction) -> T?): Pair<Int, T>? {
        for (at in after + 1 until until) pick(code[at])?.let { return at to it }
        return null
    }
}

/**
 * The route [GroupRows] names, found in Facebook's search results converter: the one method that
 * loads [GROUP_ROW_KEY] and casts to the search module Hide sponsored search results finds. Each
 * step is the first of its shape after the one before, the way the converter takes them; the
 * group's lines are read in the stretch that builds a group's row, which runs from [GROUP_ROW_KEY]
 * to the next row key. The converter has to switch on [GROUP_TYPE_NAME]'s hash, and every class,
 * field and method the stub reaches has to be public. Throws when any of it has moved.
 */
internal fun groupRows(): GroupRows {
    val pages = searchPages()
    val module = pages.module
    val converters = classDefByStrings(GROUP_ROW_KEY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { methodsHolding(it, GROUP_ROW_KEY) }
        .filter { method -> method.readOnly().implementation?.instructions?.any { castsTo(it, module) } == true }
    val converter = converters.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one method loading \"$GROUP_ROW_KEY\" and casting to the search module $module, found " +
            converters.joinToString { "${it.definingClass}->${it.name}" }.ifEmpty { "none" },
    )
    val walk = Walk(converter)
    val code = walk.code

    val cast = code.indexOfFirst { castsTo(it, module) }
    val castRegister = (code[cast] as OneRegisterInstruction).registerA
    val (edgeAt, edge) = walk.next(cast, "read of the module's edge") { instruction ->
        if (instruction.opcode != Opcode.IGET_OBJECT || (instruction as TwoRegisterInstruction).registerB != castRegister) {
            return@next null
        }
        ((instruction as ReferenceInstruction).reference as FieldReference).takeIf { it.definingClass == module }
    }
    val edgeType = edge.type
    val (nodeAt, node) = walk.next(edgeAt, "call asking the module's edge for its node") { instruction ->
        virtualCall(instruction)?.takeIf { it.definingClass == edgeType && it.parameterTypes.isEmpty() && it.returnType.startsWith("L") }
    }
    val nodeType = node.returnType
    val (parentAt, parent) = walk.next(nodeAt, "row holder built from the edge") { instruction ->
        directCall(instruction)?.takeIf { it.name == "<init>" && parametersOf(it) == listOf(edgeType, OBJECT, "I") }
    }
    val holder = parent.definingClass
    // 589's Android 9 build asks the node with the tree read its getter wraps, handing over the getter's two keys.
    val (resultsAt, results) = walk.nextOrNull(parentAt) { instruction ->
        virtualCall(instruction)?.takeIf { it.definingClass == nodeType && it.parameterTypes.isEmpty() && it.returnType == edgeType }
    }?.let { (at, call) -> at to ConstantCall(call, emptyList()) }
        ?: walk.next(parentAt, "call asking the node for its results") { instruction ->
            staticCall(instruction)?.takeIf {
                val parameters = parametersOf(it)
                parameters.size == 3 && parameters.drop(1) == listOf("I", "I") && it.returnType == edgeType &&
                    inherits(nodeType, parameters.first())
            }
        }.let { (at, call) -> at to constantCall(walk.code, at, call, "the node's results") }
    val (itemsAt, items) = walk.next(resultsAt, "call asking the results for their items") { instruction ->
        virtualCall(instruction)?.takeIf { it.definingClass == edgeType && it.parameterTypes.isEmpty() && it.returnType == IMMUTABLE_LIST }
    }
    val (entityAt, entity) = walk.next(itemsAt, "call asking an item for its entity") { instruction ->
        virtualCall(instruction)?.takeIf { it.definingClass == edgeType && it.parameterTypes.isEmpty() && it.returnType == nodeType }
    }
    val (_, child) = walk.next(entityAt, "call making the item's row") { instruction ->
        virtualCall(instruction)?.takeIf {
            it.definingClass == holder && parametersOf(it) == listOf(OBJECT, "I") && it.returnType == holder
        }
    }

    val typeNames = code.mapNotNull { instruction ->
        virtualCall(instruction)?.takeIf { it.name == "getTypeName" && it.parameterTypes.isEmpty() && it.returnType == STRING }
    }.distinctBy { smali(it) }
    val typeName = typeNames.singleOrNull() ?: throw PatchException(
        "$PATCH: expected the converter to read type names with one call, found " +
            typeNames.joinToString { smali(it) }.ifEmpty { "none" },
    )
    val hashes = code.filter { it.opcode == Opcode.SPARSE_SWITCH_PAYLOAD }
        .flatMap { payload -> (payload as SwitchPayload).switchElements.map { it.key } }
    if (GROUP_TYPE_NAME.hashCode() !in hashes) {
        throw PatchException("$PATCH: the converter no longer switches on the type name \"$GROUP_TYPE_NAME\"")
    }

    // The stretch that builds a group's row: from its key to the next row key.
    val keyAt = code.indexOfFirst { stringOf(it) == GROUP_ROW_KEY }
    val rowKeys = GROUP_ROW_KEY.substringBeforeLast(':') + ":"
    val end = (keyAt + 1 until code.size).firstOrNull { stringOf(code[it])?.startsWith(rowKeys) == true } ?: code.size
    val (_, reader) = walk.next(keyAt, "lines reader read in the group row", end) { instruction ->
        if (instruction.opcode != Opcode.SGET_OBJECT) return@next null
        ((instruction as ReferenceInstruction).reference as FieldReference).takeIf { it.type == it.definingClass }
    }
    val (_, lines) = walk.next(keyAt, "call asking the lines reader for a group row's lines", end) { instruction ->
        virtualCall(instruction)?.takeIf {
            it.definingClass == reader.definingClass && parametersOf(it) == listOf(holder) && it.returnType.startsWith("L")
        }
    }
    val (_, metaLines) = walk.next(keyAt, "call reading a group row's meta lines", end) { instruction ->
        staticCall(instruction)?.takeIf {
            it.definingClass == reader.definingClass && parametersOf(it) == listOf(lines.returnType) &&
                it.returnType == IMMUTABLE_LIST
        }
    }

    // How the reader reads each line's words: its meta lines are lines 1 on, read the way line 0 is.
    val readerClass = classDefByOrNull(reader.definingClass)
        ?: throw PatchException("$PATCH: ${reader.definingClass}, the lines reader, isn't in the app")
    val metaMethod = readerClass.methods.singleOrNull {
        it.name == metaLines.name && it.parameterTypes.map { type -> type.toString() } == parametersOf(metaLines) &&
            it.returnType == metaLines.returnType
    } ?: throw PatchException("$PATCH: ${smali(metaLines)} isn't declared where the converter calls it")
    val meta = Walk(metaMethod)
    val (listAt, list) = meta.next(-1, "read of the lines holder's list") { instruction ->
        virtualCall(instruction)?.takeIf { parametersOf(it) == listOf("I", CLASS, "I") && it.returnType == IMMUTABLE_LIST }
    }
    val lineList = constantCall(meta.code, listAt, list, "the lines holder's list")
    val (treeAt, tree) = meta.next(listAt, "read of a line's words tree") { instruction ->
        staticCall(instruction)?.takeIf {
            val parameters = parametersOf(it)
            parameters.size == 4 && parameters.drop(1) == listOf(CLASS, "I", "I") && it.returnType == parameters.first()
        }
    }
    val lineTree = constantCall(meta.code, treeAt, tree, "a line's words tree")
    val (_, lineText) = meta.next(treeAt, "read of a line's words") { instruction ->
        staticCall(instruction)?.takeIf { parametersOf(it) == listOf(tree.returnType) && it.returnType == STRING }
    }

    requireReadable(edge, "the search module's edge", static = false)
    requireReadable(reader, "the lines reader", static = true)
    listOf(
        node to "the module's node", results.call to "the node's results", items to "the results' items",
        entity to "an item's entity", typeName to "an entity's type name", parent to "the row holder",
        child to "an item's row", lines to "a row's lines", list to "the lines holder's list",
        tree to "a line's words tree", lineText to "a line's words",
    ).forEach { (call, what) -> requireCallable(call, what) }
    (lineList.constants + lineTree.constants).filterIsInstance<String>()
        .forEach { requirePublicType(it, "a class the lines are read as") }
    requirePublicType(parametersOf(tree).first(), "a line")

    return GroupRows(
        pages, edge, node, results, items, entity, typeName, parent, child, reader, lines, lineList, lineTree, lineText,
    )
}

/** The no-argument interface call at [at] in [code] whose answer the next instruction takes, or null. */
private fun answeredCall(code: List<Instruction>, at: Int): MethodReference? {
    val call = code.getOrNull(at)?.let { callOf(it, Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE) } ?: return null
    return call.takeIf { it.parameterTypes.isEmpty() && code.getOrNull(at + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT }
}

/**
 * How [card] reads its entity off the [result] it was built with: in a method that loads
 * [SEARCH_CARD_KEY], the field holding the result read, then right away two calls, the first asked
 * of the result and the second of its answer (590 arm64 LX/0vFl: A04, then GRW and Aoz). Null
 * unless there's exactly one such pair.
 */
private fun entityRead(card: ClassDef, result: String): List<MethodReference>? {
    val reads = card.methods.map(Method::readOnly).filter { method ->
        method.implementation?.instructions?.any { stringOf(it) == SEARCH_CARD_KEY } == true
    }.flatMap { method ->
        val code = method.implementation!!.instructions.toList()
        code.indices.mapNotNull { at ->
            val read = code[at]
            if (read.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
            val field = (read as ReferenceInstruction).reference as FieldReference
            if (field.definingClass != card.type || field.type != result) return@mapNotNull null
            val first = answeredCall(code, at + 1)?.takeIf {
                it.definingClass == result && argumentRegisters(code[at + 1]) == listOf((read as TwoRegisterInstruction).registerA)
            } ?: return@mapNotNull null
            val second = answeredCall(code, at + 3)?.takeIf {
                it.definingClass == first.returnType &&
                    argumentRegisters(code[at + 3]) == listOf((code[at + 2] as OneRegisterInstruction).registerA)
            } ?: return@mapNotNull null
            listOf<MethodReference>(first, second)
        }
    }.distinctBy { calls -> calls.joinToString { smali(it) } }
    return reads.singleOrNull()
}

/** Whether [type] is a class of the app declaring `[name]()String`. */
private fun declaresString(type: String, name: String): Boolean =
    classDefByOrNull(type)?.methods?.any { it.name == name && it.parameterTypes.isEmpty() && it.returnType == STRING } == true

/**
 * The way [EntityGroupRows] names, found where 590 draws a search result: among the methods that
 * build a card loading [SEARCH_CARD_KEY], the one the page hands a module's tree to ([cardTreeField]),
 * which casts the tree to a result ([castThenCalled]) and builds a card from one of the result's
 * answers. That card reads its entity off it ([entityRead]), and the entity has one call answering
 * something with a getTypeName and at least one answering something with a getText, its lines in
 * the order the entity declares them. Every class the stub reaches, and the tree, has to be public.
 * Throws when any of it has moved, or when it isn't exactly one way.
 */
internal fun entityGroupRows(): EntityGroupRows {
    val pages = searchPages()
    val module = classDefBy(pages.module)
    val cards = classDefByStrings(SEARCH_CARD_KEY, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.associateBy { it.type }
    val makers = mutableListOf<Method>()
    classDefForEachReferencing(types = cards.keys) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        // Read only: the makers are only looked at, so none of these bodies gets an editable copy.
        classDef.methods.map(Method::readOnly).filterTo(makers) { builds(it, cards.keys) }
    }

    class Way(val maker: Method, val tree: FieldReference, val view: MethodReference, val entity: List<MethodReference>)
    val ways = makers.distinctBy { "${it.definingClass}->${it.name}(${it.parameterTypes.joinToString("")})" }.flatMap { maker ->
        // Only what the page hands a module's tree to picks a result's card.
        val tree = try {
            cardTreeField(module, maker.definingClass, PATCH)
        } catch (notTheTree: PatchException) {
            return@flatMap emptyList()
        }
        val built = maker.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type }.filter { it in cards }.toSet()
        castThenCalled(maker).flatMap { view ->
            built.mapNotNull { card -> entityRead(cards.getValue(card), view.returnType)?.let { Way(maker, tree, view, it) } }
        }
    }.filter { way ->
        val entity = classDefByOrNull(way.entity.last().returnType) ?: return@filter false
        entity.methods.count { it.parameterTypes.isEmpty() && declaresString(it.returnType, "getTypeName") } == 1 &&
            entity.methods.any { it.parameterTypes.isEmpty() && declaresString(it.returnType, "getText") }
    }
    val way = ways.singleOrNull() ?: throw PatchException(
        "$PATCH: expected one search result card drawing an entity with a type name and lines from a module's tree, found " +
            ways.joinToString { "${it.view.definingClass}->${it.view.name}" }.ifEmpty { "none" },
    )
    val entity = classDefBy(way.entity.last().returnType)
    val kind = entity.methods.single { it.parameterTypes.isEmpty() && declaresString(it.returnType, "getTypeName") }
    val typeName = ImmutableMethodReference(kind.returnType, "getTypeName", emptyList(), STRING)
    val lines = entity.methods.filter { it.parameterTypes.isEmpty() && declaresString(it.returnType, "getText") }
        .map { line -> line to ImmutableMethodReference(line.returnType, "getText", emptyList(), STRING) }

    // The Groups tab's results with buttons, each a way the same picker reads the tree (#683).
    val wrapped = wrappedResults(way.maker, way.view, cards).map { found ->
        WrappedResults(found.result, found.list, found.item, found.itemResult, invokeOf(found.list.definingClass),
            invokeOf(found.item))
    }

    requireReadable(way.tree, "the search module's tree", static = false)
    (listOf(way.view to "a search result", kind to "an entity's kind", typeName to "an entity's type name") +
        way.entity.map { it to "a result's entity" } + lines.flatMap { (line, text) -> listOf(line to "an entity's line", text to "a line's words") } +
        wrapped.flatMap { listOf(it.result to "a result with buttons", it.list to "a result's items", it.itemResult to "an item's result") })
        .forEach { (call, what) -> requireCallable(call, what) }
    wrapped.forEach { requirePublicType(it.item, "an item of a result with buttons") }
    return EntityGroupRows(pages, way.tree, way.view, way.entity, kind, typeName, lines, wrapped)
}

/** How the stub calls a method of [type]: through the interface when it's one. */
private fun invokeOf(type: String): String =
    if (AccessFlags.INTERFACE.isSet(classDefBy(type).accessFlags)) "invoke-interface" else "invoke-virtual"

private val LIST_TYPES = setOf(IMMUTABLE_LIST, "Ljava/util/List;")

private val INSTANCE_CALLS = arrayOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE, Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE)

/**
 * The results with buttons [picker] reads a module's tree for besides [view] (#683, 590 arm64
 * LX/0DyQ's render asks LX/0H2h for APr beside APu). Each is asked of the type [view] is, and one of
 * the cards [picker] builds keeps it in a field and lists its items, asking each for [view]'s result
 * ([listedResults]). The invoke kinds are left blank for the caller.
 */
private fun wrappedResults(picker: Method, view: MethodReference, cards: Map<String, ClassDef>): List<WrappedResults> {
    val built = picker.implementation!!.instructions.filter { it.opcode == Opcode.NEW_INSTANCE }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }.filter { it in cards }.toSet()
    return castThenCalled(picker).filter { smali(it) != smali(view) && it.definingClass == view.definingClass }.flatMap { result ->
        built.map(cards::getValue).filter { card -> card.fields.any { it.type == result.returnType } }.flatMap { card ->
            card.methods.map(Method::readOnly).flatMap { listedResults(it, result, view) }
        }
    }.distinctBy { listOf(it.result, it.list, it.itemResult).joinToString { call -> smali(call) } + it.item }
}

/**
 * Each place in [method] that casts an item to a type and right away asks it, with nothing else,
 * for [view]'s result, where the last call before it asked of [result]'s answer is a list (590 arm64
 * LX/0vNy's render: GjV, then a cast to LX/0xyE and its APu).
 */
private fun listedResults(method: Method, result: MethodReference, view: MethodReference): List<WrappedResults> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { at ->
        if (code[at].opcode != Opcode.CHECK_CAST) return@mapNotNull null
        val item = ((code[at] as ReferenceInstruction).reference as TypeReference).type
        val asked = code.getOrNull(at + 1) ?: return@mapNotNull null
        val ask = callOf(asked, *INSTANCE_CALLS)?.takeIf {
            it.definingClass == item && it.parameterTypes.isEmpty() && it.returnType == view.returnType &&
                argumentRegisters(asked) == listOf((code[at] as OneRegisterInstruction).registerA)
        } ?: return@mapNotNull null
        val list = (at - 1 downTo 0).firstNotNullOfOrNull { before ->
            callOf(code[before], *INSTANCE_CALLS)?.takeIf { it.definingClass == result.returnType }
        }?.takeIf { it.parameterTypes.isEmpty() && it.returnType in LIST_TYPES } ?: return@mapNotNull null
        WrappedResults(result, list, item, ask, "", "")
    }
}

/** Throws unless [type] is a public class of the app, which the stub may cast to and call through. */
private fun requirePublicType(type: String, what: String) {
    val classDef = classDefByOrNull(type) ?: throw PatchException("$PATCH: $type, $what, isn't in the app")
    if (!AccessFlags.PUBLIC.isSet(classDef.accessFlags)) {
        throw PatchException("$PATCH: $type, $what, isn't public, so the extension can't reach it")
    }
}

/** Throws unless [field] is a public field of a public class, static when [static] says so. */
private fun requireReadable(field: FieldReference, what: String, static: Boolean) {
    requirePublicType(field.definingClass, what)
    val declared = classDefBy(field.definingClass).fields.singleOrNull { it.name == field.name && it.type == field.type }
        ?: throw PatchException("$PATCH: ${smali(field)}, $what, isn't declared there")
    if (!AccessFlags.PUBLIC.isSet(declared.accessFlags) || AccessFlags.STATIC.isSet(declared.accessFlags) != static) {
        throw PatchException("$PATCH: ${smali(field)}, $what, isn't a public ${if (static) "static" else "instance"} field")
    }
}

/**
 * Throws unless [call] names a public class and resolves to a public method, declared there or in
 * one of its superclasses, as the runtime finds it.
 */
private fun requireCallable(call: MethodReference, what: String) {
    requirePublicType(call.definingClass, what)
    var type: String? = call.definingClass
    while (type != null && type != OBJECT) {
        val classDef = classDefByOrNull(type) ?: throw PatchException("$PATCH: $type, on the way to $what, isn't in the app")
        val method = classDef.methods.firstOrNull {
            it.name == call.name && it.parameterTypes.map { p -> p.toString() } == parametersOf(call) &&
                it.returnType == call.returnType
        }
        if (method != null) {
            if (!AccessFlags.PUBLIC.isSet(method.accessFlags)) {
                throw PatchException("$PATCH: ${smali(call)}, $what, isn't public, so the extension can't call it")
            }
            return
        }
        type = classDef.superclass
    }
    throw PatchException("$PATCH: nothing declares ${smali(call)}, $what")
}

/** Smali loading [call]'s constants into [registers], one each, in order. */
private fun constantsInto(call: ConstantCall, registers: List<String>): String = buildString {
    call.constants.zip(registers).forEach { (constant, register) ->
        if (constant is Int) appendLine("const $register, $constant") else appendLine("const-class $register, $constant")
    }
}

/**
 * The body of GroupSearchOrder's groupLine for [rows]: for a search module holding exactly one
 * result whose entity's type name is [GROUP_TYPE_NAME], the row's lines the way Facebook reads
 * them, joined by newlines; otherwise whatever [tail] ([templateTailSmali]) answers from `:none`.
 * Uses v0 to v7 and the parameter.
 */
internal fun groupLineSmali(rows: GroupRows, tail: String): String {
    val module = rows.pages.module
    val holder = rows.parent.definingClass
    val line = rows.lineTree.call.parameterTypes.first().toString()
    return buildString {
        appendLine("instance-of v0, p0, $module")
        appendLine("if-eqz v0, :none")
        appendLine("check-cast p0, $module")
        appendLine("iget-object v0, p0, ${smali(rows.edge)}")
        appendLine("if-eqz v0, :none")
        appendLine("invoke-virtual { v0 }, ${smali(rows.node)}")
        appendLine("move-result-object v1")
        appendLine("if-eqz v1, :none")
        if (rows.results.constants.isEmpty()) {
            appendLine("invoke-virtual { v1 }, ${smali(rows.results.call)}")
        } else {
            append(constantsInto(rows.results, listOf("v2", "v3")))
            appendLine("invoke-static { v1, v2, v3 }, ${smali(rows.results.call)}")
        }
        appendLine("move-result-object v2")
        appendLine("if-eqz v2, :none")
        appendLine("invoke-virtual { v2 }, ${smali(rows.items)}")
        appendLine("move-result-object v2")
        appendLine("if-eqz v2, :none")
        // One result only: a module holding several keeps its place.
        appendLine("invoke-interface { v2 }, Ljava/util/List;->size()I")
        appendLine("move-result v3")
        appendLine("const/4 v4, 0x1")
        appendLine("if-ne v3, v4, :none")
        appendLine("const/4 v3, 0x0")
        appendLine("invoke-interface { v2, v3 }, Ljava/util/List;->get(I)Ljava/lang/Object;")
        appendLine("move-result-object v2")
        appendLine("if-eqz v2, :none")
        appendLine("check-cast v2, ${rows.edge.type}")
        appendLine("invoke-virtual { v2 }, ${smali(rows.entity)}")
        appendLine("move-result-object v2")
        appendLine("if-eqz v2, :none")
        appendLine("move-object v4, v2")
        appendLine("check-cast v4, ${rows.typeName.definingClass}")
        appendLine("invoke-virtual { v4 }, ${smali(rows.typeName)}")
        appendLine("move-result-object v4")
        appendLine("const-string v5, \"$GROUP_TYPE_NAME\"")
        appendLine("invoke-virtual { v5, v4 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z")
        appendLine("move-result v4")
        appendLine("if-eqz v4, :none")
        // The module's row holder, as the converter builds it, and the item's row.
        appendLine("new-instance v4, $holder")
        appendLine("const/4 v5, -0x1")
        appendLine("invoke-direct { v4, v0, v1, v5 }, ${smali(rows.parent)}")
        appendLine("const/4 v5, 0x0")
        appendLine("invoke-virtual { v4, v2, v5 }, ${smali(rows.child)}")
        appendLine("move-result-object v4")
        appendLine("sget-object v5, ${smali(rows.reader)}")
        appendLine("invoke-virtual { v5, v4 }, ${smali(rows.lines)}")
        appendLine("move-result-object v4")
        appendLine("if-eqz v4, :none")
        append(constantsInto(rows.lineList, listOf("v0", "v1", "v2")))
        appendLine("invoke-virtual { v4, v0, v1, v2 }, ${smali(rows.lineList.call)}")
        appendLine("move-result-object v4")
        appendLine("if-eqz v4, :none")
        appendLine("invoke-interface { v4 }, Ljava/util/List;->size()I")
        appendLine("move-result v3")
        appendLine("new-instance v5, Ljava/lang/StringBuilder;")
        appendLine("invoke-direct { v5 }, Ljava/lang/StringBuilder;-><init>()V")
        appendLine("const/4 v6, 0x0")
        appendLine(":next")
        appendLine("if-ge v6, v3, :done")
        appendLine("invoke-interface { v4, v6 }, Ljava/util/List;->get(I)Ljava/lang/Object;")
        appendLine("move-result-object v0")
        appendLine("if-eqz v0, :skip")
        appendLine("check-cast v0, $line")
        append(constantsInto(rows.lineTree, listOf("v1", "v2", "v7")))
        appendLine("invoke-static { v0, v1, v2, v7 }, ${smali(rows.lineTree.call)}")
        appendLine("move-result-object v0")
        appendLine("if-eqz v0, :skip")
        appendLine("invoke-static { v0 }, ${smali(rows.lineText)}")
        appendLine("move-result-object v0")
        appendLine("if-eqz v0, :skip")
        appendLine("invoke-virtual { v5 }, Ljava/lang/StringBuilder;->length()I")
        appendLine("move-result v1")
        appendLine("if-eqz v1, :first")
        appendLine("const/16 v1, 0xa")
        appendLine("invoke-virtual { v5, v1 }, Ljava/lang/StringBuilder;->append(C)Ljava/lang/StringBuilder;")
        appendLine(":first")
        appendLine("invoke-virtual { v5, v0 }, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;")
        appendLine(":skip")
        appendLine("add-int/lit8 v6, v6, 0x1")
        appendLine("goto :next")
        appendLine(":done")
        appendLine("return-object v5")
        append(tail)
    }
}

/**
 * The body of GroupSearchOrder's groupLine for 590's [rows]: for a search module whose tree is a
 * result answering an entity whose kind's type name is [GROUP_TYPE_NAME], the entity's lines, each
 * one's words, joined by newlines; otherwise whatever [tail] ([templateTailSmali]) answers from
 * `:none`. A tree answering no plain result is read through each result with buttons in turn
 * ([EntityGroupRows.wrapped]), when that lists exactly one item; one listing several keeps its
 * place. Uses v0 to v3 and the parameter.
 */
internal fun entityGroupLineSmali(rows: EntityGroupRows, tail: String): String {
    val module = rows.pages.module
    val view = rows.view.definingClass
    return buildString {
        appendLine("instance-of v0, p0, $module")
        appendLine("if-eqz v0, :none")
        appendLine("check-cast p0, $module")
        appendLine("iget-object v0, p0, ${smali(rows.tree)}")
        appendLine("instance-of v1, v0, $view")
        appendLine("if-eqz v1, :none")
        appendLine("check-cast v0, $view")
        appendLine("invoke-interface { v0 }, ${smali(rows.view)}")
        appendLine("move-result-object v1")
        appendLine("if-nez v1, :result")
        rows.wrapped.forEachIndexed { index, way ->
            appendLine("invoke-interface { v0 }, ${smali(way.result)}")
            appendLine("move-result-object v2")
            appendLine("if-eqz v2, :wrapped_$index")
            appendLine("${way.listCall} { v2 }, ${smali(way.list)}")
            appendLine("move-result-object v2")
            appendLine("if-eqz v2, :wrapped_$index")
            appendLine("invoke-interface { v2 }, Ljava/util/List;->size()I")
            appendLine("move-result v3")
            appendLine("const/4 v1, 0x1")
            appendLine("if-ne v3, v1, :wrapped_$index")
            appendLine("const/4 v3, 0x0")
            appendLine("invoke-interface { v2, v3 }, Ljava/util/List;->get(I)Ljava/lang/Object;")
            appendLine("move-result-object v2")
            appendLine("instance-of v3, v2, ${way.item}")
            appendLine("if-eqz v3, :wrapped_$index")
            appendLine("check-cast v2, ${way.item}")
            appendLine("${way.itemCall} { v2 }, ${smali(way.itemResult)}")
            appendLine("move-result-object v1")
            appendLine("if-nez v1, :result")
            appendLine(":wrapped_$index")
        }
        appendLine("goto :none")
        appendLine(":result")
        appendLine("move-object v0, v1")
        for (call in rows.entity) {
            appendLine("invoke-interface { v0 }, ${smali(call)}")
            appendLine("move-result-object v0")
            appendLine("if-eqz v0, :none")
        }
        appendLine("invoke-interface { v0 }, ${smali(rows.kind)}")
        appendLine("move-result-object v1")
        appendLine("if-eqz v1, :none")
        appendLine("invoke-interface { v1 }, ${smali(rows.typeName)}")
        appendLine("move-result-object v1")
        appendLine("const-string v2, \"$GROUP_TYPE_NAME\"")
        appendLine("invoke-virtual { v2, v1 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z")
        appendLine("move-result v1")
        appendLine("if-eqz v1, :none")
        appendLine("new-instance v2, Ljava/lang/StringBuilder;")
        appendLine("invoke-direct { v2 }, Ljava/lang/StringBuilder;-><init>()V")
        rows.lines.forEachIndexed { index, (line, text) ->
            appendLine("invoke-interface { v0 }, ${smali(line)}")
            appendLine("move-result-object v1")
            appendLine("if-eqz v1, :skip_$index")
            appendLine("invoke-interface { v1 }, ${smali(text)}")
            appendLine("move-result-object v1")
            appendLine("if-eqz v1, :skip_$index")
            appendLine("invoke-virtual { v2 }, Ljava/lang/StringBuilder;->length()I")
            appendLine("move-result v3")
            appendLine("if-eqz v3, :first_$index")
            appendLine("const/16 v3, 0xa")
            appendLine("invoke-virtual { v2, v3 }, Ljava/lang/StringBuilder;->append(C)Ljava/lang/StringBuilder;")
            appendLine(":first_$index")
            appendLine("invoke-virtual { v2, v1 }, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;")
            appendLine(":skip_$index")
        }
        appendLine("return-object v2")
        append(tail)
    }
}

/**
 * Rebuilds GroupSearchOrder's groupLine with [groupLineSmali], or [entityGroupLineSmali] on 590,
 * each ending in [templateTailSmali] for a group the server draws as a native template, as 590's
 * Groups tab draws every one (#683). D8 builds the stub's `return null` in two registers, so it's
 * replaced by one with [GROUP_LINE_REGISTERS].
 */
internal fun fillGroupLine(rows: GroupLines) {
    val tail = templateTailSmali(rows.pages, templateRows(rows.pages))
    val order = mutableClassDefBy(GROUP_SEARCH_ORDER_CLASS)
    val stubbed = order.methods.singleOrNull {
        it.name == GROUP_LINE_STUB && it.returnType == CHAR_SEQUENCE && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map { type -> type.toString() } == listOf(OBJECT)
    } ?: throw PatchException("$GROUP_SEARCH_ORDER_CLASS has no static CharSequence $GROUP_LINE_STUB(Object)")
    val line = ImmutableMethod(
        GROUP_SEARCH_ORDER_CLASS, stubbed.name, stubbed.parameters, stubbed.returnType, stubbed.accessFlags, null, null,
        MutableMethodImplementation(GROUP_LINE_REGISTERS),
    ).toMutable()
    if (!order.methods.remove(stubbed)) throw PatchException("$GROUP_SEARCH_ORDER_CLASS->$GROUP_LINE_STUB couldn't be replaced")
    order.methods.add(line)
    line.addInstructions(
        0,
        when (rows) {
            is GroupRows -> groupLineSmali(rows, tail)
            is EntityGroupRows -> entityGroupLineSmali(rows, tail)
        },
    )
}
