/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.namesString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.menu.passListThrough
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * People you may know in the Friends tab (#600). Read from 588, 2026-11-26; the obfuscated names are
 * for reviewers, the code never writes one down.
 *
 * The tab is one section (arm64 LX/0Ar7) naming itself "FriendingJewelContentSection". Its rows come
 * from one paginated GraphQL list ("dynamic_friending_tab_paginating") through a connection section
 * (LX/0ArH), which hands each page to the section's event method (A0m) as a load result (LX/0ArJ: a
 * status, the ImmutableList of rows so far, and a Throwable). The section reads the list off it, runs
 * its own pass that keeps the rows it can draw (by each row's getTypeName(): SectionHeaderFriendingTabRow,
 * FriendRequestsFriendingTabRow, PeopleYouMayKnowFriendingTabRow and others), and maps each kept row's
 * id to its place. A header says which section it opens in its "type" field, read with
 * getCachedNullableStringDef("type".hashCode(), "GraphQLFriendingTabSectionType", ...), which is
 * TreeJNI.getString(key) underneath; the suggestions' header says PEOPLE_YOU_MAY_KNOW.
 *
 * The hook goes right after that read: the list goes through the extension, which leaves out the
 * suggestions' header and the rows under it, and back through ImmutableList.copyOf into the same
 * register, so Facebook's own pass and its id map see only what's drawn. The load result class is
 * shared by other surfaces' sections, so only this section's read is hooked.
 *
 * A tab whose rows are all hidden draws nothing, so its end stays in view and the paging section
 * (LX/0ArH, naming itself "BasePaginableListSection") loads page after page under a spinner. The
 * section builds it from getCachedPaginableTreeList("dynamic_friending_tab_paginating", ...), a
 * PaginableList it stores in the paging section's field, so that list goes through the extension
 * first, which stops it at the suggestions. 591's paging section (LX/0CUO) asks a string table for its
 * name, and its field is typed as PaginableList's superclass (LX/03BF, final hasNextPage and all).
 * And when its own pass kept no rows, the section tells the
 * tab's screen through its callback (LX/0DEx.Jbj, String, String, int, int, then four booleans, the
 * first the state's "has rows" flag LX/0Aqu.A0N, which the rows method sets), and the screen draws
 * its empty screen with Upload Contacts. That boolean goes through the extension too.
 */

/** The name the Friends tab's section gives itself. */
internal const val FRIENDS_TAB_SECTION = "FriendingJewelContentSection"

/** The type name of a section header row, which the section's event method compares rows with. */
internal const val FRIENDS_TAB_HEADER = "SectionHeaderFriendingTabRow"

internal const val FRIENDS_TAB_ROWS =
    "$EXTENSION_PACKAGE/feed/FriendsTabSuggestions;->rows(Ljava/util/List;)Ljava/util/List;"

private const val ROW_LIST = "Lcom/google/common/collect/ImmutableList;"
private const val THROWABLE = "Ljava/lang/Throwable;"

/** Where the Friends tab's section reads its rows: the `iget-object` at [index] in [method], into [register]. */
internal class FriendsTabRowsRead(val method: Method, val index: Int, val register: Int)

/**
 * Each read, in a method of the section naming itself [FRIENDS_TAB_SECTION] that holds
 * [FRIENDS_TAB_HEADER], of an ImmutableList field off a load result: a class that also keeps a
 * Throwable in a field of its own.
 */
internal fun friendsTabRowsReads(): List<FriendsTabRowsRead> =
    friendsTabSections()
        .flatMap { methodsHolding(it, FRIENDS_TAB_HEADER) }
        .flatMap { method -> rowsReads(method) }

/** The classes naming themselves [FRIENDS_TAB_SECTION], the extension's own left out. */
internal fun friendsTabSections(): List<ClassDef> =
    classDefByStrings(FRIENDS_TAB_SECTION, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .distinctBy { it.type }

private fun rowsReads(method: Method): List<FriendsTabRowsRead> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { index ->
        val read = code[index]
        if (read.opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = (read as ReferenceInstruction).reference as? FieldReference ?: return@mapNotNull null
        if (field.type != ROW_LIST) return@mapNotNull null
        val owner = classDefByOrNull(field.definingClass) ?: return@mapNotNull null
        val loadResult = owner.fields.any { it.type == THROWABLE && !AccessFlags.STATIC.isSet(it.accessFlags) }
        if (!loadResult) return@mapNotNull null
        FriendsTabRowsRead(method, index, (read as TwoRegisterInstruction).registerA)
    }
}

/**
 * Hands the Friends tab's rows to the extension right after the section reads them, and copies the
 * answer back into an ImmutableList in the same register. Refuses unless there's one such read.
 */
internal fun hookFriendsTabSuggestions() {
    val reads = friendsTabRowsReads()
    val read = reads.singleOrNull()
        ?: throw PatchException("expected one read of the Friends tab's rows in \"$FRIENDS_TAB_SECTION\", found ${reads.size}")
    mutableClassDefBy(read.method.definingClass).findMutableMethodOf(read.method)
        .passListThrough(read.index, read.register, FRIENDS_TAB_ROWS)
}

/** The cache key of the tab's paginated list. */
internal const val FRIENDS_TAB_LIST = "dynamic_friending_tab_paginating"

/** The name Facebook's paging section gives itself. */
internal const val FRIENDS_TAB_PAGING_SECTION = "BasePaginableListSection"

/** The list the cache hands the section, which Facebook's paging section pages. */
internal const val FRIENDS_TAB_PAGINABLE = "Lcom/facebook/graphservice/interfaces/PaginableList;"

internal const val FRIENDS_TAB_PAGING =
    "$EXTENSION_PACKAGE/feed/FriendsTabSuggestions;->paging(Ljava/lang/Object;)Ljava/lang/Object;"

internal const val FRIENDS_TAB_HAS_ROWS = "$EXTENSION_PACKAGE/feed/FriendsTabSuggestions;->hasRows(Z)Z"

/**
 * What the section's callback to the tab's screen takes, after the screen itself: two Strings, two
 * ints, then four booleans, the first of them whether the list has rows.
 */
internal val FRIENDS_TAB_ROWS_CALLBACK = listOf("Ljava/lang/String;", "Ljava/lang/String;", "I", "I", "Z", "Z", "Z", "Z")

/** The place of the "has rows" boolean among [FRIENDS_TAB_ROWS_CALLBACK]. */
internal const val FRIENDS_TAB_HAS_ROWS_AT = 4

/**
 * Where the tab's section keeps the paginated list it hands Facebook's paging section: the list in
 * [register], set by the `move-result-object` at [index], of the [type] the call answered.
 */
internal class FriendsTabPagingSite(val method: Method, val index: Int, val register: Int, val type: String)

/**
 * Each place, in a method of the tab's section that names [FRIENDS_TAB_LIST], where a call answering a
 * PaginableList is kept and stored, before anything writes its register again, in a field of a class
 * naming itself [FRIENDS_TAB_PAGING_SECTION], by a literal of its own or a string table's. Nothing may
 * jump to the instruction after it, where the hook goes. The same key's list read only to check it's
 * empty is no site.
 */
internal fun friendsTabPagingSites(): List<FriendsTabPagingSite> =
    friendsTabSections()
        .flatMap { methodsHolding(it, FRIENDS_TAB_LIST) }
        .flatMap { pagingSites(it) }

private fun pagingSites(method: Method): List<FriendsTabPagingSite> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    val targets = branchTargets(code)
    return code.indices.mapNotNull { at ->
        val call = code[at].takeIf {
            it.opcode == Opcode.INVOKE_VIRTUAL || it.opcode == Opcode.INVOKE_VIRTUAL_RANGE ||
                it.opcode == Opcode.INVOKE_INTERFACE || it.opcode == Opcode.INVOKE_INTERFACE_RANGE
        } ?: return@mapNotNull null
        val ref = (call as ReferenceInstruction).reference as? MethodReference ?: return@mapNotNull null
        if (ref.returnType != FRIENDS_TAB_PAGINABLE) return@mapNotNull null
        val kept = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: return@mapNotNull null
        val list = (kept as OneRegisterInstruction).registerA
        if (at + 2 !in code.indices || at + 2 in targets) return@mapNotNull null
        val stored = storedIn(code, at + 2, list) ?: return@mapNotNull null
        val owner = classDefByOrNull(stored.definingClass) ?: return@mapNotNull null
        val named = owner.methods.any { member ->
            namesString(member, FRIENDS_TAB_PAGING_SECTION) { table ->
                classDefByOrNull(table.definingClass)?.let { resolveStatic(it, table) }
            }
        }
        if (!named) return@mapNotNull null
        FriendsTabPagingSite(method, at + 1, list, ref.returnType)
    }
}

/**
 * The field the first `iput-object` of [register] from [from] on stores it in, along the straight
 * line of code, before anything writes the register again. Null when there's none.
 */
private fun storedIn(code: List<Instruction>, from: Int, register: Int): FieldReference? {
    for (index in from until code.size) {
        val instruction = code[index]
        if (instruction.opcode == Opcode.IPUT_OBJECT && (instruction as TwoRegisterInstruction).registerA == register) {
            return (instruction as ReferenceInstruction).reference as? FieldReference
        }
        if (writesRegister(instruction, register) || !instruction.opcode.canContinue()) return null
    }
    return null
}

/** Where the tab's section tells the tab's screen whether its list has rows: the call at [index], the answer in [register]. */
internal class FriendsTabRowsAnswer(val method: Method, val index: Int, val register: Int)

/**
 * Each call, in a method of the tab's section, to a callback taking [FRIENDS_TAB_ROWS_CALLBACK], whose
 * "has rows" boolean comes straight from a field the section's rows method (the one holding
 * [FRIENDS_TAB_HEADER]) writes a boolean into. Nothing may jump to the call, where the hook goes.
 */
internal fun friendsTabRowsAnswers(): List<FriendsTabRowsAnswer> {
    val sections = friendsTabSections()
    val written = sections.flatMap { methodsHolding(it, FRIENDS_TAB_HEADER) }
        .flatMap { it.implementation?.instructions?.toList() ?: emptyList() }
        .filter { it.opcode == Opcode.IPUT_BOOLEAN }
        .mapNotNull { ((it as ReferenceInstruction).reference as? FieldReference)?.let(::fieldName) }
        .toSet()
    return sections.flatMap { it.methods }.flatMap { rowsAnswers(it, written) }
}

private fun rowsAnswers(method: Method, written: Set<String>): List<FriendsTabRowsAnswer> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    val targets = branchTargets(code)
    return code.indices.mapNotNull { at ->
        if (!isRowsCallback(code[at]) || at in targets) return@mapNotNull null
        val register = argumentRegisters(code[at]).getOrNull(HAS_ROWS_SLOT) ?: return@mapNotNull null
        val field = booleanFieldRead(code, targets, at, register) ?: return@mapNotNull null
        if (fieldName(field) !in written) return@mapNotNull null
        FriendsTabRowsAnswer(method, at, register)
    }
}

/** Where the "has rows" boolean sits among an invoke's registers: after the receiver and what comes before it. */
private val HAS_ROWS_SLOT =
    1 + FRIENDS_TAB_ROWS_CALLBACK.take(FRIENDS_TAB_HAS_ROWS_AT).sumOf { if (it == "J" || it == "D") 2 else 1 }

private fun isRowsCallback(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.INVOKE_INTERFACE && instruction.opcode != Opcode.INVOKE_INTERFACE_RANGE) return false
    val ref = (instruction as ReferenceInstruction).reference as? MethodReference ?: return false
    return ref.returnType == "V" && ref.parameterTypes.map(Any::toString) == FRIENDS_TAB_ROWS_CALLBACK
}

/** The registers an invoke passes, the receiver first. */
private fun argumentRegisters(call: Instruction): List<Int> = when (call) {
    is RegisterRangeInstruction -> (call.startRegister until call.startRegister + call.registerCount).toList()
    is FiveRegisterInstruction ->
        listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
    else -> emptyList()
}

/**
 * The boolean field [register] holds at [at], read by an `iget-boolean` earlier on the straight line
 * of code that leads there, through any moves. Null when it comes from anywhere else.
 */
private fun booleanFieldRead(code: List<Instruction>, targets: Set<Int>, at: Int, register: Int): FieldReference? {
    var wanted = register
    for (index in at - 1 downTo 0) {
        if (index + 1 in targets) return null
        val instruction = code[index]
        if (!writesRegister(instruction, wanted)) continue
        when (instruction.opcode) {
            Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16 -> wanted = (instruction as TwoRegisterInstruction).registerB
            Opcode.IGET_BOOLEAN -> return (instruction as ReferenceInstruction).reference as? FieldReference
            else -> return null
        }
    }
    return null
}

private fun fieldName(field: FieldReference) = "${field.definingClass}->${field.name}:${field.type}"

/**
 * Hands the tab's paginated list to the extension right after the section gets it from the cache, and
 * keeps the answer, so a tab that has reached the suggestions stops paging. Refuses unless there's
 * one such place.
 */
internal fun hookFriendsTabPaging() {
    val sites = friendsTabPagingSites()
    val found = sites.singleOrNull() ?: throw PatchException(
        "expected one \"$FRIENDS_TAB_LIST\" list handed to \"$FRIENDS_TAB_PAGING_SECTION\" in \"$FRIENDS_TAB_SECTION\", " +
            "found ${sites.size}",
    )
    // The rows hook may have gone into the same method first, so the place is read again off the patched code.
    val method = mutableClassDefBy(found.method.definingClass).findMutableMethodOf(found.method)
    val site = pagingSites(method).singleOrNull()
        ?: throw PatchException("${method.definingClass}->${method.name} no longer hands over one \"$FRIENDS_TAB_LIST\" list")
    method.addInstructions(
        site.index + 1,
        """
            invoke-static/range { v${site.register} .. v${site.register} }, $FRIENDS_TAB_PAGING
            move-result-object v${site.register}
            check-cast v${site.register}, ${site.type}
        """,
    )
}

/**
 * Hands the section's "has rows" answer to the extension right before the section tells the tab's
 * screen, and passes the extension's answer on, so a tab whose every row is hidden stays blank instead
 * of drawing Facebook's empty screen. Refuses unless there's one such call.
 */
internal fun hookFriendsTabRowsAnswer() {
    val answers = friendsTabRowsAnswers()
    val found = answers.singleOrNull() ?: throw PatchException(
        "expected one call telling the Friends tab's screen whether \"$FRIENDS_TAB_SECTION\" has rows, found ${answers.size}",
    )
    val method = mutableClassDefBy(found.method.definingClass).findMutableMethodOf(found.method)
    val code = method.implementation!!.instructions.toList()
    val call = code.indices.singleOrNull { isRowsCallback(code[it]) }
        ?: throw PatchException("${method.definingClass}->${method.name} no longer makes one call telling the tab's screen")
    method.addInstructions(
        call,
        """
            invoke-static/range { v${found.register} .. v${found.register} }, $FRIENDS_TAB_HAS_ROWS
            move-result v${found.register}
        """,
    )
}
