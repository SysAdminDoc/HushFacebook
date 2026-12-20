/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.shared.MOBILE_CONFIG
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.util.EnumSet

/*
 * Search tab (#706), read from 589 and 590 arm64 on 2026-12-12. The obfuscated names here are for
 * reviewers; the code never writes one down.
 *
 * Facebook has a Search tab of its own, SearchTab (a kept TabTag, id 391724414624676), that some
 * accounts get behind one MobileConfig flag (589 0x101001e01250156, 590 0x101001e01250153). The
 * tab bar's list builder (589 LX/01Jf;->A00, 590 LX/01PI;->A00), the static method that turns the
 * server's tab ids into the list of TabTags, reads the flag after its loop over those ids and, while
 * it's on, puts SearchTab's instance (its static field of its own type) in front of the last tab
 * unless the list already holds one, and skips adding a Notifications tab the server left out.
 * The same flag is read in five more places (6 on each build): the classic top bar's two builders
 * (WordmarkNavigationBar's A0A and A0J on 590) leave the search button out while it's on, the newer
 * bar's button list and its Litho render do the same, and the search screen (GraphSearchFragment's
 * A0F) treats itself as a tab's root when it's opened as one.
 *
 * The patch finds the flag from the builder: the one MobileConfig boolean read whose answer alone
 * decides a branch past the SearchTab load. It then finds every load of that id in the classes
 * naming MobileConfigUnsafeContext or the helper the builder reads it through, and hands each read's
 * answer to the extension, which says yes while Search tab is on. Every load there has to be a read
 * the patch knows, and nothing may jump to the instruction after a read, or the patch goes on
 * without the switch and says so.
 */

internal const val SEARCH_TAB_CLASS = "Lcom/facebook/search/tab/SearchTab;"
internal const val SEARCH_TAB_FLAG_HOOK = "$EXTENSION_PACKAGE/navigation/SearchTab;->flag(I)Z"

private const val SEARCH_TAB_LIST = "Lcom/google/common/collect/ImmutableList;"

/** The most instructions from the id's load to the read taking it: the config's cast between them. */
private const val SEARCH_TAB_READ_REACH = 3

private val SEARCH_TAB_WIDE_CONSTS = EnumSet.of(Opcode.CONST_WIDE, Opcode.CONST_WIDE_32, Opcode.CONST_WIDE_16, Opcode.CONST_WIDE_HIGH16)

private fun refuseSearchTab(detail: String): Nothing = throw PatchException("$PATCH: Search tab: $detail")

private fun searchTabBody(method: Method): List<Instruction> = method.readOnly().implementation?.instructions?.toList().orEmpty()

/** One read of the search tab's flag: the read call, and the move-result keeping its answer in [register]. */
internal class SearchTabRead(val method: Method, val call: Int, val result: Int, val register: Int)

/** Whether [instruction] loads SearchTab's own instance, the static field of its own type. */
private fun loadsSearchTab(instruction: Instruction): Boolean {
    if (instruction.opcode != Opcode.SGET_OBJECT) return false
    val field = (instruction as ReferenceInstruction).reference as FieldReference
    return field.definingClass == SEARCH_TAB_CLASS && field.type == SEARCH_TAB_CLASS
}

/** The tab bar's list builder: a static method answering an ImmutableList that loads SearchTab's instance. */
internal fun isSearchTabBuilder(method: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == SEARCH_TAB_LIST &&
        searchTabBody(method).any(::loadsSearchTab)

/** Where [code]'s branch at [at] lands, by index, or null. */
private fun searchTabJump(code: List<Instruction>, at: Int): Int? {
    val offset = (code[at] as? OffsetInstruction)?.codeOffset ?: return null
    val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
    return addresses.indexOf(addresses[at] + offset).takeIf { it in code.indices }
}

/**
 * The read that takes the id [code] loads at [load]: a MobileConfig boolean read within
 * [SEARCH_TAB_READ_REACH] instructions, passing that id's register pair last, its move-result right
 * after. Null when there's none.
 */
private fun searchTabReadAt(
    method: Method,
    code: List<Instruction>,
    load: Int,
    classOf: (String) -> ClassDef?,
): SearchTabRead? {
    val id = (code[load] as OneRegisterInstruction).registerA
    val ask = (load + 1..minOf(load + SEARCH_TAB_READ_REACH, code.size - 2))
        .firstOrNull { readsMobileConfig(code[it], "Z", classOf) } ?: return null
    if (code[ask].namedRegisters().takeLast(2) != listOf(id, id + 1)) return null
    val result = code[ask + 1]
    if (result.opcode != Opcode.MOVE_RESULT) return null
    return SearchTabRead(method, ask, ask + 1, (result as OneRegisterInstruction).registerA)
}

/** Every MobileConfig boolean read in [method] that loads its id with a wide const, by the id. */
private fun searchTabReads(method: Method, classOf: (String) -> ClassDef?): List<Pair<Long, SearchTabRead>> {
    val code = searchTabBody(method)
    return code.indices.mapNotNull { at ->
        if (code[at].opcode !in SEARCH_TAB_WIDE_CONSTS) return@mapNotNull null
        val read = searchTabReadAt(method, code, at, classOf) ?: return@mapNotNull null
        (code[at] as WideLiteralInstruction).wideLiteral to read
    }
}

/**
 * The search tab's flag in [builder]: the one MobileConfig boolean read whose answer, and nothing
 * else, reaches an if-eqz before the SearchTab load that jumps past it.
 */
internal fun searchTabGate(builder: Method, classOf: (String) -> ClassDef?): Pair<Long, SearchTabRead> {
    val code = searchTabBody(builder)
    val load = code.indexOfFirst(::loadsSearchTab)
    val reads = searchTabReads(builder, classOf).associateBy { it.second.result }
    val gates = (0 until load).filter { at ->
        code[at].opcode == Opcode.IF_EQZ && (searchTabJump(code, at) ?: -1) > load
    }.mapNotNull { at ->
        val register = (code[at] as OneRegisterInstruction).registerA
        builder.writersReaching(at, register).singleOrNull()?.let(reads::get)
    }.distinctBy { it.first }
    return gates.singleOrNull() ?: refuseSearchTab(
        "expected one MobileConfig flag in ${builder.definingClass}->${builder.name} deciding whether it adds " +
            "$SEARCH_TAB_CLASS, found ${gates.size}",
    )
}

/** The search tab's flag, and every method that reads it, the tab list builder first. */
internal class SearchTabFlag(val id: Long, val readers: List<Method>)

/** [method]'s reads of [flag], or a refusal when one of its loads of [flag] isn't a read the patch knows. */
private fun searchTabFlagReadsIn(method: Method, flag: Long, classOf: (String) -> ClassDef?): List<SearchTabRead> {
    val code = searchTabBody(method)
    return code.indices.filter {
        code[it].opcode in SEARCH_TAB_WIDE_CONSTS && (code[it] as WideLiteralInstruction).wideLiteral == flag
    }.map { load ->
        searchTabReadAt(method, code, load, classOf)
            ?: refuseSearchTab("${method.definingClass}->${method.name} loads the flag at $load without reading it")
    }
}

/**
 * The search tab's flag from the tab list builder, and every method reading it in the classes
 * naming MobileConfigUnsafeContext or the helper the builder reads it through.
 */
internal fun searchTabFlag(): SearchTabFlag {
    val builders = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(SEARCH_TAB_CLASS)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(builders, ::isSearchTabBuilder)
    }
    val builder = builders.singleOrNull() ?: refuseSearchTab(
        "expected one static method building the tab list with $SEARCH_TAB_CLASS, found " +
            builders.joinToString { "${it.definingClass}->${it.name}" }.ifEmpty { "none" },
    )
    val classOf = { type: String -> classDefByOrNull(type) }
    val (flag, gate) = searchTabGate(builder, classOf)
    val helper = (searchTabBody(builder)[gate.call] as ReferenceInstruction).reference as MethodReference

    val readers = mutableListOf(builder)
    classDefForEachReferencing(types = listOf(MOBILE_CONFIG, helper.definingClass).distinct()) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.forEach { method ->
            if (method != builder && searchTabFlagReadsIn(method, flag, classOf).isNotEmpty()) readers += method
        }
    }
    return SearchTabFlag(flag, readers)
}

/**
 * Hands each read of [flag]'s answer to the extension, the later ones in a method first so the
 * earlier indices still hold. Each method's reads are found again in its body as it is now, since
 * a hook of this patch may have gone in first, and every one is checked before any changes, so a
 * refusal leaves the tab bar and the top bar as Facebook has them.
 */
internal fun hookSearchTabFlag(flag: SearchTabFlag) {
    val classOf = { type: String -> classDefByOrNull(type) }
    val sites = flag.readers.map { method ->
        val mutable = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
        val reads = searchTabFlagReadsIn(mutable, flag.id, classOf)
        val instructions = mutable.implementation!!.instructions
        reads.forEach { read ->
            if ((instructions[read.result + 1] as BuilderInstruction).location.labels.isNotEmpty()) {
                refuseSearchTab("${method.definingClass}->${method.name} has a jump to ${read.result + 1}, right after a read of the flag")
            }
        }
        mutable to reads
    }
    sites.forEach { (mutable, reads) ->
        for (read in reads.sortedByDescending { it.result }) {
            mutable.addInstructions(
                read.result + 1,
                """
                    invoke-static/range { v${read.register} .. v${read.register} }, $SEARCH_TAB_FLAG_HOOK
                    move-result v${read.register}
                """,
            )
        }
    }
}

