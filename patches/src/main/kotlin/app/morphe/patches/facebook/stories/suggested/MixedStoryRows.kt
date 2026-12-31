/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * Stories between posts that mix several people (issue #737). 591 draws such a row, a
 * DiscoverFeedUnit, with a component of its own that never goes through the tray's parser, so the
 * tray's filter doesn't reach it, and the feed guard can only take the whole unit.
 *
 * The component's render (LX/08OL;) reads the row's list twice from the unit's content: once for its
 * size, which decides whether the row is drawn at all, and once for the tiles. Facebook drops people
 * from the second itself, and opens the viewer by a person's id, so that one goes through the
 * extension first. The size stays Facebook's own, or a row left with fewer than three would vanish.
 *
 * Each tile has a listener (LX/09Sz;) with one method for the tile coming into view, its whole width
 * and a quarter of its height, and one for it taking the focus, which loads the person's story
 * ahead. The first hands the tile's bucket to the extension, for Hide stories you scrolled past.
 */

/** The extension class both hooks call. */
internal const val FEED_STORIES = "$EXTENSION_PACKAGE/stories/FeedStories;"
internal const val KEPT_IN_ROW = "$FEED_STORIES->keptInRow(Ljava/util/List;)Ljava/lang/Object;"
internal const val TILE_IN_VIEW = "$FEED_STORIES->tileInView(Ljava/lang/Object;)V"

/** The feed unit a row of several people comes as, a GraphQL model that keeps its name. */
internal const val ROW_UNIT = "Lcom/facebook/graphql/model/GraphQLDiscoverFeedUnit;"

/** What the tile listener's focus method names the story it loads ahead with. Only that class holds it. */
internal const val TILE_FOCUS = "mbsu_highlight_focus"

private const val LIST_SIZE = "size"

/** The row's render, where it reads the list its tiles come from, and the register the list lands in. */
internal class RowList(val render: Method, val read: Int, val register: Int)

/** The tile listener's method for coming into view, and the listener's field holding the tile's bucket. */
internal class RowTile(val shown: Method, val bucket: FieldReference)

private fun code(method: Method): List<Instruction> = method.implementation?.instructions?.toList() ?: emptyList()

private fun called(instruction: Instruction): MethodReference? =
    (instruction as? ReferenceInstruction)?.reference as? MethodReference

private fun skip(why: String, costs: String): Nothing? {
    patchLog.warning("$PATCH: $why. $costs in this build")
    return null
}

/** The interface [instruction] turns a row's unit into, when it's the static call taking just the unit. */
private fun rowModel(instruction: Instruction): String? = called(instruction)?.takeIf { call ->
    (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
        call.parameterTypes.map { it.toString() } == listOf(ROW_UNIT) && call.returnType.startsWith("L")
}?.returnType

/** Whether the list read at [read] is only counted: tested for null, then asked its size. */
private fun onlyCounted(body: List<Instruction>, read: Int): Boolean =
    body.getOrNull(read + 2)?.opcode == Opcode.IF_EQZ && body.getOrNull(read + 3)?.let(::called)?.name == LIST_SIZE

/** Where a row of several people reads its tiles, or null with the reason in the log. */
internal fun rowList(): RowList? {
    val costs = "Hide seen stories and Hide stories you scrolled past take out a row of several people only as a whole"
    val renders = mutableListOf<Pair<Method, String>>()
    classDefForEachReferencing(types = listOf(ROW_UNIT)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        for (method in classDef.methods) {
            if (method.name != "render" || AccessFlags.STATIC.isSet(method.accessFlags)) continue
            code(method).firstNotNullOfOrNull(::rowModel)?.let { renders += method to it }
        }
    }
    val (render, model) = renders.singleOrNull()
        ?: return skip("${renders.size} components draw a ${ROW_UNIT.substringAfterLast('/')} row, not one", costs)
    val where = "${render.definingClass}->render"
    val contents = classDefByOrNull(model)?.methods?.filter { it.parameterTypes.isEmpty() }?.map { it.returnType }?.toSet().orEmpty()
    val body = code(render)
    val reads = body.indices.filter { index ->
        val call = called(body[index])
        call != null && call.definingClass in contents && call.returnType == IMMUTABLE_LIST && call.parameterTypes.isEmpty()
    }
    val read = reads.filterNot { onlyCounted(body, it) }.singleOrNull()
        ?: return skip("$where doesn't read its people once for the tiles", costs)
    val result = body.getOrNull(read + 1)
    if (result?.opcode != Opcode.MOVE_RESULT_OBJECT || branchTargets(body).any { it == read + 1 || it == read + 2 }) {
        return skip("$where jumps past the list it just read", costs)
    }
    return RowList(render, read, (result as OneRegisterInstruction).registerA)
}

/** The method a row's tile runs as it comes into view, or null with the reason in the log. */
internal fun rowTile(): RowTile? {
    val costs = "Hide stories you scrolled past doesn't count a tile in a row of several people"
    val listener = classDefByStrings(TILE_FOCUS, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }.singleOrNull()
        ?: return skip("no one class holds \"$TILE_FOCUS\"", costs)
    val steps = listener.methods.filter { method ->
        !AccessFlags.STATIC.isSet(method.accessFlags) && method.name != "<init>" && method.returnType == "V" &&
            method.parameterTypes.isEmpty() && method.implementation != null
    }
    val focused = steps.singleOrNull { holdsString(it, TILE_FOCUS) }
        ?: return skip("no one method of ${listener.type} holds \"$TILE_FOCUS\"", costs)
    val shown = steps.singleOrNull { it != focused }
        ?: return skip("${listener.type} has ${steps.size} steps, not one for the view and one for the focus", costs)
    // The bucket is what the focus method asks for an id first.
    val asked = code(focused).firstNotNullOfOrNull { step ->
        called(step)?.takeIf { it.name == GET_ID && it.returnType == "Ljava/lang/String;" }?.definingClass
    }
    val bucket = listener.instanceFields.singleOrNull { it.type == asked }
        ?: return skip("${listener.type} keeps no one bucket", costs)
    if (shown.localRegisterCount() < 1) return skip("${shown.definingClass}->${shown.name} has no register to spare", costs)
    return RowTile(shown, bucket)
}

/** Sends a row's people through the extension as it's drawn, and tells it which tiles came into view. */
internal fun filterMixedStoryRows() {
    fun hooked(method: Method) = mutableClassDefBy(method.definingClass).methods.single {
        it.name == method.name && it.returnType == method.returnType &&
            it.parameterTypes.map { type -> type.toString() } == method.parameterTypes.map { type -> type.toString() }
    }
    rowList()?.let { row ->
        hooked(row.render).addInstructions(
            row.read + 2,
            """
                invoke-static/range { v${row.register} .. v${row.register} }, $KEPT_IN_ROW
                move-result-object v${row.register}
                check-cast v${row.register}, $IMMUTABLE_LIST
            """,
        )
    }
    rowTile()?.let { tile ->
        hooked(tile.shown).addInstructions(
            0,
            """
                move-object/from16 v0, p0
                iget-object v0, v0, ${tile.bucket.definingClass}->${tile.bucket.name}:${tile.bucket.type}
                invoke-static { v0 }, $TILE_IN_VIEW
            """,
        )
    }
}
