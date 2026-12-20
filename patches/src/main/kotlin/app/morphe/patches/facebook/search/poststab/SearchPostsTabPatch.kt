/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.search.poststab

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.readOnly
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val PATCH = "Search posts tab"

/** A tab name the chip row's builder switches on to label a chip. */
internal const val CHIP_TAB_NAME = "BLENDED_VIDEOS"

internal const val LIST_BUILDER = "Lcom/google/common/collect/ImmutableList\$Builder;"

internal const val IMMUTABLE_MAP = "Lcom/google/common/collect/ImmutableMap;"

internal const val CONTEXT = "Landroid/content/Context;"

internal const val LIST = "Ljava/util/List;"

internal const val POSTS_TAB_CLASS = "$EXTENSION_PACKAGE/search/SearchPostsTab;"

internal const val CHIPS = "$POSTS_TAB_CLASS->chips($LIST)$LIST"

internal const val STRING = "Ljava/lang/String;"

/** The extension's hook handed each tapped chip's label. */
internal const val TAPPED = "$POSTS_TAB_CLASS->tapped($STRING)V"

/** The extension's stub this patch fills with a call to Facebook's table of tab labels. */
internal const val TAB_LABELS_STUB = "tabLabels"

/**
 * Search posts tab (#339).
 *
 * The chips over search results are built by one method that walks the search answer's tabs and
 * labels each one, switching on the tab's name ([CHIP_TAB_NAME] among them): it makes each chip
 * with a `(selected, id, label)` constructor, adds it to an ImmutableList builder and hands the row
 * to the chip row's static draw method (585 arm64: built in `LX/0Czv;->A00(LX/0D1n;)V`, chips
 * `LX/0Dw4;`, drawn by `LX/0Dw3;->A02(FbUserSession, LX/0Dw3;, List, Z)V`). Every row goes through
 * that draw method: the answer's, the one rebuilt after a tap from a stored list or Facebook's
 * fallback row, and the reset. A tap looks the chip's label up in Facebook's table of tab labels
 * (`LX/0Dvk;->A02(Context)ImmutableMap`, label to tab; 586's `LX/0Dvf;->A02`) to open that tab. Posts (BLENDED_STORIES)
 * is still in that table, but answers stopped listing it.
 *
 * The draw method hands its list of chips to the extension first and draws what comes back. The
 * extension's [TAB_LABELS_STUB] is filled with a call to the table, so with the switch on every
 * row gets a chip labelled as the table labels Posts, after Reels, and a tap on it opens the posts
 * results.
 *
 * Videos (BLENDED_SHOWS_HOME) is in the same table, and its own switch adds it after Posts (#483).
 * A tap runs the row class's handler (588 arm64:
 * `LX/0E7z;->A01(FbUserSession, LX/07qs;, LX/0E7z;, String)V`), which rebuilds the row from the
 * stored chips with the tapped label marked. The added chips are never among the stored ones, so
 * that row comes with none marked. The handler hands its label to the extension first, so with more
 * than one chip added the extension knows which to mark.
 *
 * No Photos chip: on 588 Facebook's server answers both photo tabs its results page can open,
 * BLENDED_PHOTOS (`keywords_blended_photos(%s)`) and PHOTOS (`keywords_photos(%s)`), with "We got
 * nothing" for every search, on the test account and on a second one, and its other photo tabs
 * (PHOTO_STREAM, DENSE_MEDIA) have no query template, so opening them throws "Unsupported
 * displayStyle" (`LX/07qr;->A07`).
 */
@Suppress("unused")
val searchPostsTabPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Search posts tab",
    description = "Puts the Posts chip back in the row over search results, after Reels, so you can see only posts " +
        "for what you searched. A Videos chip can go in next to it too, and the Meta AI chip can come out. Turn each " +
        "on or off in Hushfacebook settings > Search.",
) {
    category("Interface")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("searchPostsTab")
        val holders = classDefByStrings(CHIP_TAB_NAME, StringComparisonType.EQUALS)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        val found = chipRows(holders)
        val (builder, row) = found.singleOrNull()
            ?: throw PatchException(
                "$PATCH: expected one method building the search chip row, found ${found.size}: " +
                    found.joinToString { it.first.descriptor() },
            )
        val rowClass = mutableClassDefBy(row.draw.definingClass)
        val tables = tabLabelTables(rowClass)
        val table = tables.singleOrNull()
            ?: throw PatchException("$PATCH: expected one table of tab labels called from ${rowClass.type}, found $tables")
        val draw = rowClass.methods.singleOrNull { it.descriptor() == row.draw.descriptor() }
            ?: throw PatchException("$PATCH: ${builder.descriptor()} draws its row with ${row.draw.descriptor()}, which isn't there")
        // Read before anything is added, so the handler's registers are Facebook's.
        val (handler, label) = tapHandler(rowClass, table)
            ?: throw PatchException("$PATCH: expected one method of ${rowClass.type} looking a String parameter up in $table")
        val handlerMethod = rowClass.methods.single { it.descriptor() == handler.descriptor() }
        draw.handChipsOver()
        handlerMethod.addInstructions(0, "invoke-static/range { v$label .. v$label }, $TAPPED")
        tabLabelsStub(mutableClassDefBy(POSTS_TAB_CLASS)).fillTabLabels(table)
        enableStatus("searchPostsTab")
    }
}

/** A chip row's builder: what its chips are and the static method that draws the row. */
internal class ChipRow(
    /** The chips' type. */
    val chipType: String,
    /** The chip row class's static method the row goes to, taking that class and the List of chips. */
    val draw: MethodReference,
)

/**
 * Each method of [holders] loading [CHIP_TAB_NAME] that builds a chip row, with its chips and draw
 * method. The builders are only read, so their bodies get no editable copy ([readOnly]).
 */
internal fun chipRows(holders: List<ClassDef>) =
    holders.flatMap { holder -> methodsHolding(holder, CHIP_TAB_NAME) }.map(Method::readOnly)
        .mapNotNull { method -> chipRow(method)?.let { method to it } }

private fun Instruction.methodRef() = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun MethodReference.parameters() = parameterTypes.map { it.toString() }

private val OBJECT_MOVES = setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)

/**
 * [method]'s chip row, or null when it builds none: a chip made with a `(Z, String, String)`
 * constructor and added to a list builder, then, after that, a call to a static void method of a
 * class taking that class and a List, which draws the row. 585's Android 9 build copies the builder
 * into a register of its own between the two (`move-object/from16`), which leaves the chip alone.
 */
internal fun chipRow(method: Method): ChipRow? {
    val code = method.implementation?.instructions?.toList() ?: return null
    fun madeAt(at: Int): Int? {
        val call = code[at].methodRef() ?: return null
        if (code[at].opcode != Opcode.INVOKE_VIRTUAL || call.definingClass != LIST_BUILDER || call.name != "add") return null
        val copy = code[at - 1].opcode in OBJECT_MOVES
        val index = if (copy) at - 2 else at - 1
        val made = code.getOrNull(index)?.methodRef() ?: return null
        if (code[index].opcode != Opcode.INVOKE_DIRECT || made.name != "<init>" ||
            made.parameters() != listOf("Z", "Ljava/lang/String;", "Ljava/lang/String;")
        ) {
            return null
        }
        // The chip the constructor made is the one added, and a copy in between doesn't write over it.
        val chip = (code[index] as FiveRegisterInstruction).registerC
        if ((code[at] as FiveRegisterInstruction).registerD != chip) return null
        if (copy && (code[at - 1] as OneRegisterInstruction).registerA == chip) return null
        return index
    }
    val (add, made) = (1 until code.size).firstNotNullOfOrNull { at -> madeAt(at)?.let { at to it } } ?: return null
    val chipType = code[made].methodRef()!!.definingClass
    val draw = (add + 1 until code.size).firstNotNullOfOrNull { at ->
        code[at].methodRef()?.takeIf {
            code[at].opcode == Opcode.INVOKE_STATIC && it.returnType == "V" &&
                it.definingClass in it.parameters() && it.parameters().count { type -> type == LIST } == 1
        }
    } ?: return null
    return ChipRow(chipType, draw)
}

/**
 * The static `(Context)ImmutableMap` methods [rowClass] calls and looks a chip's label up in, casting
 * the answer to a tab: Facebook's label-to-tab table, the one a tap reads. 586 also calls a
 * tab-to-label table (`LX/0Dvf;->A01`) to name its default chip, which a tap never reads. Every body
 * is read without the patcher's editable copy ([readOnly]), since [rowClass] comes mutable.
 */
internal fun tabLabelTables(rowClass: ClassDef): List<MethodReference> =
    rowClass.methods.flatMap { method ->
        val code = method.readOnly().implementation?.instructions?.toList().orEmpty()
        code.indices.filter { at ->
            val table = code[at].methodRef()
            code[at].opcode == Opcode.INVOKE_STATIC && table != null &&
                table.parameters() == listOf(CONTEXT) && table.returnType == IMMUTABLE_MAP && castsLookup(code, at)
        }.map { code[it].methodRef()!! }
    }.distinctBy { it.toString() }

/** Whether the map the call at [at] returns is asked for a key right away and the answer cast. */
private fun castsLookup(code: List<Instruction>, at: Int): Boolean {
    val map = (code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction)?.registerA
        ?: return false
    val get = code.getOrNull(at + 2) ?: return false
    val lookup = get.methodRef()
    if (lookup?.name != "get" || (get as? FiveRegisterInstruction)?.registerC != map) return false
    val answer = (code.getOrNull(at + 3)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction)?.registerA
        ?: return false
    val cast = code.getOrNull(at + 4) ?: return false
    return cast.opcode == Opcode.CHECK_CAST && (cast as OneRegisterInstruction).registerA == answer
}

/**
 * The method of [rowClass] that looks a tapped chip's label up in [table], and the register its
 * label comes in: the one method whose lookup's key is a String parameter nothing writes before
 * the lookup. Null unless there is exactly one. The method comes back read only ([readOnly]); the
 * caller looks it up again to hook it.
 */
internal fun tapHandler(rowClass: ClassDef, table: MethodReference): Pair<Method, Int>? =
    rowClass.methods.map(Method::readOnly).mapNotNull { method ->
        val implementation = method.implementation ?: return@mapNotNull null
        val code = implementation.instructions.toList()
        val at = code.indices.singleOrNull { at ->
            code[at].opcode == Opcode.INVOKE_STATIC && code[at].methodRef()?.toString() == table.toString() &&
                castsLookup(code, at)
        } ?: return@mapNotNull null
        val key = (code[at + 2] as FiveRegisterInstruction).registerD
        val types = method.parameterTypes.map { it.toString() }
        var register = implementation.registerCount - types.size - types.count { it == "J" || it == "D" }
        val strings = mutableSetOf<Int>()
        for (type in types) {
            if (type == STRING) strings += register
            register += if (type == "J" || type == "D") 2 else 1
        }
        if (key !in strings || method.writersReaching(at, key) != listOf(-1)) return@mapNotNull null
        method to key
    }.singleOrNull()

/** The parameter register holding a static method's one List parameter. */
internal fun Method.listParameter(): Int {
    val types = parameterTypes.map { it.toString() }
    return types.take(types.indexOf(LIST)).map { if (it == "J" || it == "D") 2 else 1 }.sum()
}

/** The draw method hands its chips to the extension first and draws the list that comes back. */
internal fun MutableMethod.handChipsOver() {
    val list = listParameter()
    addInstructions(
        0,
        """
            invoke-static/range { p$list .. p$list }, $CHIPS
            move-result-object p$list
        """,
    )
}

/** The extension's static `Map tabLabels(Context)` stub in [extension]. */
internal fun tabLabelsStub(extension: MutableClass): MutableMethod = extension.methods.singleOrNull {
    it.name == TAB_LABELS_STUB && AccessFlags.STATIC.isSet(it.accessFlags) && it.returnType == "Ljava/util/Map;" &&
        it.parameterTypes.map { type -> type.toString() } == listOf(CONTEXT)
} ?: throw PatchException("$PATCH: $POSTS_TAB_CLASS has no static Map $TAB_LABELS_STUB(Context)")

/** The stub answers [table]'s map for its context. It uses only its parameter register. */
internal fun MutableMethod.fillTabLabels(table: MethodReference) {
    addInstructions(
        0,
        """
            invoke-static { p0 }, $table
            move-result-object p0
            return-object p0
        """,
    )
}
