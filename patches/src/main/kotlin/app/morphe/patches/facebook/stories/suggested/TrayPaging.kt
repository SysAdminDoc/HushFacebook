/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.stories.suggested

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.shared.readsMobileConfig
import app.morphe.util.singleOrPatchException
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter

/*
 * Home's tray pages forward on its own when the filters leave it short (issue #317). While the
 * tray has a next page its row ends in three gray placeholder tiles. On 585 every tile of the tray
 * reports coming into view to one handler (LX/02fs;, the only LX/0hx9;), whose I0l(bucket id,
 * position) the placeholder tile (LX/04p7;) calls with "placeholder_bucket_id". For a placeholder,
 * I0l returns while a fetch is running, then loads the tray's next page only when a MobileConfig
 * flag is on (0x101029900041f52), which it isn't on the S22's account. Otherwise the tray loads
 * its next page when one of its last buckets comes into view. A row the filters cut to one bucket
 * shows that bucket once, before the tray knows it has a next page, and the placeholders after it,
 * so the next page never loaded and the placeholders stayed until a drag (S22, 2026-10-31).
 *
 * The flag's read answers through the extension, which lets it through while the filters are
 * leaving buckets out, so a placeholder coming into view loads the next page the way it does for
 * accounts with the flag on. Facebook's own checks still run: nothing loads while a fetch is
 * running or when the tray has no next page. A page whose buckets are all filtered out changes
 * nothing in view, so no placeholder comes into view again. I0l hands the extension each tile
 * coming into view, the placeholder tile's leaving view (IlM) tells it so, and the handler is made a
 * StoriesTrayPaging.Pager whose method shows I0l a placeholder again after such a page settles.
 *
 * An earlier version made the tray's scroll listener (LX/0CYa;) the pager. That listener belongs to
 * a tray Home doesn't draw on 585 (Home's tray is LX/02ft;, whose listener LX/02g0; never pages),
 * so it never ran.
 */

internal const val TRAY_PAGING = "$EXTENSION_PACKAGE/stories/StoriesTrayPaging;"
internal const val TRAY_PAGER = "$EXTENSION_PACKAGE/stories/StoriesTrayPaging\$Pager;"
internal const val TILE_SHOWN = "$TRAY_PAGING->tileShown(Ljava/lang/Object;Ljava/lang/String;I)V"
internal const val PLACEHOLDER_HIDDEN = "$TRAY_PAGING->placeholderHidden()V"
internal const val PLACEHOLDER_PAGES = "$TRAY_PAGING->placeholderPages(Z)Z"
internal const val SHOW_PLACEHOLDER_METHOD = "hushShowPlaceholder"

/** The bucket id the tray's placeholder tiles hand the tile handler. */
internal const val PLACEHOLDER_BUCKET = "placeholder_bucket_id"

/**
 * The tray's tile [handler] and its [shown] method, the index of the move-result of the flag the
 * placeholder path checks before loading, and the placeholder tile's [hidden] method.
 */
internal class TrayPagingAnchors(
    val handler: String,
    val shown: Method,
    val flagResult: Int,
    val hidden: Method,
)

/** Whether [method] is the tile handler's: (String, int) to void, holding [PLACEHOLDER_BUCKET]. */
internal fun isTileShown(method: Method): Boolean =
    method.returnType == "V" && method.parameterTypes.map { it.toString() } == listOf("Ljava/lang/String;", "I") &&
        trayBody(method).any { it.stringReference() == PLACEHOLDER_BUCKET }

/**
 * Reads the tray's tile handler: the one class outside the extension with an [isTileShown] method.
 * In it, the register holding whether the bucket is [PLACEHOLDER_BUCKET], the first branch that
 * skips the placeholder path when it isn't, and the first MobileConfig boolean read after it, which
 * 588 makes through a static helper taking the config as an Object.
 * Then the placeholder tile: the class calling the handler's interface method with
 * [PLACEHOLDER_BUCKET], and its other method holding the string, which hands it on as a String, or
 * with none, its method named as the one holding the string in a story tile answering the same
 * interface.
 */
internal fun BytecodePatchContext.trayPagingAnchors(): TrayPagingAnchors {
    val holders = classDefByStrings(PLACEHOLDER_BUCKET, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val handler = holders.filter { classDef -> classDef.methods.any(::isTileShown) }
        .singleOrPatchException("$PATCH: the tray's tile handler holding \"$PLACEHOLDER_BUCKET\"")
    val shown = handler.methods.single(::isTileShown)
    val body = trayBody(shown)

    val compare = body.indexOfFirst { it.stringReference() == PLACEHOLDER_BUCKET }
    val equals = body.drop(compare).indexOfFirst { it.methodRef()?.name == "equals" } + compare
    val isPlaceholder = (body.getOrNull(equals + 1) as? OneRegisterInstruction)
        ?.takeIf { body[equals + 1].opcode == Opcode.MOVE_RESULT }?.registerA
        ?: throw PatchException("$PATCH: ${handler.type}->${shown.name} doesn't keep whether the tile is a placeholder")
    val skip = (equals + 2 until body.size).firstOrNull { index ->
        body[index].opcode == Opcode.IF_EQZ && (body[index] as OneRegisterInstruction).registerA == isPlaceholder
    } ?: throw PatchException("$PATCH: ${handler.type}->${shown.name} has no placeholder path")
    val read = (skip + 1 until body.size).firstOrNull { index ->
        readsMobileConfig(body[index], "Z") { classDefByOrNull(it) }
    } ?: throw PatchException("$PATCH: ${handler.type}->${shown.name}'s placeholder path reads no MobileConfig flag")
    if (body.getOrNull(read + 1)?.opcode != Opcode.MOVE_RESULT) {
        throw PatchException("$PATCH: ${handler.type}->${shown.name} doesn't keep its placeholder flag")
    }

    val tileInterface = handler.interfaces.singleOrNull()
        ?: throw PatchException("$PATCH: ${handler.type} doesn't answer one tile interface")
    val tile = holders.filter { classDef ->
        classDef.methods.any { method ->
            trayBody(method).any { it.methodRef()?.let { call -> call.definingClass == tileInterface && call.name == shown.name } == true }
        }
    }.singleOrPatchException("$PATCH: the placeholder tile calling $tileInterface->${shown.name}")
    fun leaves(method: Method) = trayBody(method).any { it.stringReference() == PLACEHOLDER_BUCKET } &&
        trayBody(method).mapNotNull { it.methodRef() }.none { it.definingClass == tileInterface }
    val own = tile.methods.filter { method ->
        leaves(method) && trayBody(method).mapNotNull { it.methodRef() }
            .any { it.parameterTypes.map { p -> p.toString() } == listOf("Ljava/lang/String;") && it.returnType == "V" }
    }
    // 589's Android 9 build folds the id into the placeholder tile's leaving method (`LX/04Lg;->Kga`
    // calls `LX/02J5;->A03()V` with no string left), and only the story tile beside it, answering the
    // same tile interface, keeps the string in its own method of that name (`LX/03sm;->Kga`).
    val hidden = own.ifEmpty {
        val siblings = holders.filter { it.type != tile.type && it.type != handler.type && it.interfaces.any(tile.interfaces::contains) }
        val names = siblings.flatMap { sibling -> sibling.methods.filter(::leaves) }
            .map { it.name to it.parameterTypes.map { p -> p.toString() } }.toSet()
        tile.methods.filter { it.implementation != null && (it.name to it.parameterTypes.map { p -> p.toString() }) in names }
    }.singleOrPatchException("$PATCH: ${tile.type}'s method for a placeholder leaving view")

    return TrayPagingAnchors(handler.type, shown, read + 1, hidden)
}

/**
 * Makes the tile handler a StoriesTrayPaging.Pager whose method shows its own tile method a
 * placeholder, hands the extension every tile coming into view first thing in that method, lets
 * its placeholder flag answer through the extension, and tells the extension first thing when a
 * placeholder leaves view.
 */
internal fun BytecodePatchContext.pageShortTrays(anchors: TrayPagingAnchors) {
    val handler = mutableClassDefBy(anchors.handler)
    if (TRAY_PAGER !in handler.interfaces) handler.interfaces.add(TRAY_PAGER)
    val shown = handler.methods.single { it.name == anchors.shown.name && isTileShown(it) }
    if (handler.methods.none { it.name == SHOW_PLACEHOLDER_METHOD }) {
        handler.methods.add(
            ImmutableMethod(
                handler.type, SHOW_PLACEHOLDER_METHOD, listOf(ImmutableMethodParameter("I", null, null)), "V",
                AccessFlags.PUBLIC.value, null, null, MutableMethodImplementation(3),
            ).toMutable().apply {
                addInstructions(0, """
                    const-string v0, "$PLACEHOLDER_BUCKET"
                    invoke-virtual { p0, v0, p1 }, ${handler.type}->${shown.name}(Ljava/lang/String;I)V
                    return-void
                """)
            },
        )
    }
    val flag = (trayBody(shown)[anchors.flagResult] as OneRegisterInstruction).registerA
    shown.addInstructions(anchors.flagResult + 1, """
        invoke-static/range { v$flag .. v$flag }, $PLACEHOLDER_PAGES
        move-result v$flag
    """)
    shown.addInstructions(0, "invoke-static/range { p0 .. p2 }, $TILE_SHOWN")

    val hiddenParameters = anchors.hidden.parameterTypes.map { it.toString() }
    mutableClassDefBy(anchors.hidden.definingClass).methods.single {
        it.name == anchors.hidden.name && it.parameterTypes.map { p -> p.toString() } == hiddenParameters
    }.addInstructions(0, "invoke-static {}, $PLACEHOLDER_HIDDEN")
}

internal const val PLACEHOLDER_TILES = "$TRAY_PAGING->placeholderTiles(I)Z"

/** A literal only the tray's tail tile builder holds, in the event it logs once it has added a page's tiles. */
internal const val APPEND_TAIL_TILES = "ran_append_tail_tiles_"

private const val PLACEHOLDER_LIST_BUILDER = "Lcom/google/common/collect/ImmutableList\$Builder;"

private val BOOLEAN_MOVES = setOf(Opcode.MOVE, Opcode.MOVE_FROM16, Opcode.MOVE_16)

/**
 * Where one of the tray's tile list builders decides on the gray tiles: the index of the `if-eqz`
 * that skips the loop adding them when the tray has no next page, the register it tests, the tray
 * model's boolean field that register holds, and the placeholder tile's class.
 */
internal class PlaceholderGate(val method: Method, val index: Int, val register: Int, val field: String, val tile: String)

/*
 * Issue #717: once paging stops, the three gray tiles never load and stayed in the row for good, so
 * a tray the filters left with nothing showed as a row of gray tiles. The tray controller builds
 * its tile list in two places, the one that sets the whole list (logging "ran_set_tile_list_") and
 * the one that adds a page's tiles at the end (logging "ran_append_tail_tiles_"). Each adds the
 * placeholders in a loop of new tile(position) plus ImmutableList.Builder.add, behind an if-eqz on
 * the tray model's "has next page" boolean (590: iget-boolean of the model's flag, moved to v22 in
 * the first, kept in v7 in the second). The extension answers that boolean before the test. On 589
 * the first builder's test (v21 in `LX/021o;->A07`) jumps back to the list's build, which Redex put
 * ahead of the loop, so a skip may go either way.
 */

/**
 * The gray tiles' gates in the tray's two tile list builders, the one holding [SET_TILE_LIST] and
 * the one holding [APPEND_TAIL_TILES], both in the tray controller. Both have to test the same
 * model field and add the same tile class.
 */
internal fun BytecodePatchContext.placeholderGates(): List<PlaceholderGate> {
    val builders = listOf(SET_TILE_LIST, APPEND_TAIL_TILES).map { literal ->
        classDefByStrings(literal, StringComparisonType.EQUALS)
            .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
            .flatMap { classDef -> classDef.methods.filter { method -> trayBody(method).any { it.stringReference() == literal } } }
            .singleOrPatchException("$PATCH: the tray's tile list builder holding \"$literal\"")
    }
    if (builders.map { it.definingClass }.distinct().size != 1) {
        throw PatchException("$PATCH: the tray's two tile list builders aren't in one class")
    }
    val gates = builders.map(::placeholderGate)
    if (gates.map { it.field }.distinct().size != 1 || gates.map { it.tile }.distinct().size != 1) {
        throw PatchException("$PATCH: the tile list builders' gray tiles don't hang on one flag and one tile class")
    }
    return gates
}

/**
 * Reads [method]'s gray tiles: the one `new-instance` whose class is made from an int and handed
 * straight to ImmutableList.Builder.add, the branch nearest before it, which has to be an `if-eqz`
 * that jumps past the add and that no branch lands on, so a hook in front of it runs on every path,
 * and the boolean field its register was read from, through any moves.
 */
internal fun placeholderGate(method: Method): PlaceholderGate {
    val code = trayBody(method)
    val where = "$PATCH: ${method.definingClass}->${method.name}"
    fun madeType(index: Int): String? = (code[index] as? ReferenceInstruction)
        ?.takeIf { code[index].opcode == Opcode.NEW_INSTANCE }?.let { (it.reference as TypeReference).type }
    val adds = code.indices.filter { index ->
        val tile = madeType(index) ?: return@filter false
        val made = code.getOrNull(index + 1)?.methodRef()
        val added = code.getOrNull(index + 2)?.methodRef()
        made != null && made.definingClass == tile && made.name == "<init>" &&
            made.parameterTypes.map { it.toString() } == listOf("I") &&
            added != null && added.definingClass == PLACEHOLDER_LIST_BUILDER && added.name == "add"
    }
    val add = adds.singleOrNull() ?: throw PatchException("$where adds ${adds.size} tiles made from a position, not one")
    val gate = (add - 1 downTo 0).firstOrNull { code[it] is OffsetInstruction }
        ?.takeIf { code[it].opcode == Opcode.IF_EQZ }
        ?: throw PatchException("$where doesn't test a flag right before it adds the gray tiles")
    if (gate in branchTargets(code)) throw PatchException("$where: a branch lands on the gray tiles' test")
    // The test skips the tiles when it jumps out of the stretch from itself to the add, forward past
    // the add (590) or back to code Redex placed before it (589 jumps back to the list's build).
    val addresses = code.runningFold(0) { address, it -> address + it.codeUnits }
    val skipsTo = addresses[gate] + (code[gate] as OffsetInstruction).codeOffset
    if (skipsTo > addresses[gate] && skipsTo <= addresses[add + 2]) {
        throw PatchException("$where: the gray tiles' test doesn't skip them")
    }

    val tested = (code[gate] as OneRegisterInstruction).registerA
    if (tested > 255) throw PatchException("$where tests the gray tiles' flag in v$tested, past what move-result can name")
    var register = tested
    var field: FieldReference? = null
    for (index in gate - 1 downTo 0) {
        val instruction = code[index]
        if (!instruction.opcode.setsRegister() || (instruction as? OneRegisterInstruction)?.registerA != register) continue
        if (instruction.opcode in BOOLEAN_MOVES) {
            register = (instruction as TwoRegisterInstruction).registerB
            continue
        }
        if (instruction.opcode == Opcode.IGET_BOOLEAN) field = (instruction as ReferenceInstruction).reference as FieldReference
        break
    }
    val flag = field?.takeIf { it.type == "Z" }
        ?: throw PatchException("$where doesn't test a boolean field of the tray model before the gray tiles")
    return PlaceholderGate(method, gate, tested, "${flag.definingClass}->${flag.name}", madeType(add)!!)
}

/**
 * Hands the extension each builder's "has next page" answer just before its gray tiles' test, and
 * tests its answer instead. The gates are read again on the methods being changed, so a hook added
 * earlier in the same method can't move them.
 */
internal fun BytecodePatchContext.leaveOutStuckPlaceholders(gates: List<PlaceholderGate>) {
    for (found in gates) {
        val parameters = found.method.parameterTypes.map { it.toString() }
        val method = mutableClassDefBy(found.method.definingClass).methods.single {
            it.name == found.method.name && it.returnType == found.method.returnType &&
                it.parameterTypes.map { p -> p.toString() } == parameters
        }
        val gate = placeholderGate(method)
        method.addInstructions(gate.index, """
            invoke-static/range { v${gate.register} .. v${gate.register} }, $PLACEHOLDER_TILES
            move-result v${gate.register}
        """)
    }
}

/**
 * [leaveOutStuckPlaceholders] on the tray's builders. Anything not found leaves the gray tiles as
 * Facebook adds them, with a warning, since paging and the filters don't depend on it.
 */
internal fun BytecodePatchContext.endRowsWithoutStuckPlaceholders() {
    try {
        leaveOutStuckPlaceholders(placeholderGates())
    } catch (missing: PatchException) {
        patchLog.warning("${missing.message}. The Stories tray keeps its gray tiles after paging stops in this build")
    }
}

private fun trayBody(method: Method): List<Instruction> = method.implementation?.instructions?.toList().orEmpty()

private fun Instruction.methodRef(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Instruction.stringReference(): String? = ((this as? ReferenceInstruction)?.reference as? StringReference)?.string
