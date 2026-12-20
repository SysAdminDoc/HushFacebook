/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Plain emoji in comments and Hide stickers in comments (#624). Read from 588, 2026-11-28, arm64;
 * the obfuscated names here are for reviewers, the code never writes one down.
 *
 * The comment box's sticker button (and its GIF button) doesn't open a panel itself. It moves the
 * box's state to a drawer type, an enum (588 `LX/05Hf;`: CAMERA, STICKERS, GIFS, ... NONE), and the
 * box's state collector (`LX/0DkA;->BfZ`) opens the drawer through the one static method opening
 * the trace section [DRAWER_OPENS] (`LX/08f3;->A00`). Its manager (`LX/08f3;`) is built by the
 * comment box itself (`SingleLineCommentComposerView`, `LX/08el;`), which it keeps in its one View
 * field (`A08`), the first field the opener reads. The opener builds a SproutsDrawerFragment (a kept
 * class, a dialog over the box) and commits it. 589 inlines the opener into the state collector
 * (`LX/09wc;->Bl9`, manager `LX/08Ha;`, box field `A05`), the same steps from the trace section on:
 * read the box, look up its root view.
 *
 * The drawer is a pager (`LX/0XNT;`) whose pages its init (`A02`) adds in trace sections of their
 * own, each only when a flag of the props says so: [STICKER_PAGE_INIT] adds the stickers' page when
 * an interface's boolean (`LX/0Zbk;->Cdk`) answers yes, the GIF and camera pages after it. A page
 * left out is what Facebook itself does when that flag is off, and the drawer then opens on its first
 * page. Each page is a fragment made in [PAGE_PROVIDER] (`LX/0XNz;->A0I`) by the type's ordinal; the
 * stickers' is the one holding [STICKER_KEYBOARD_PREFS] (`LX/0WRh;`, Redex's original name
 * "SproutsDrawerStickerPageFragment"). Its onCreateView answers a FrameLayout holding a ViewStub the
 * sticker keyboard inflates into later, as the page comes up.
 *
 * Tapping a sticker there posts it straight away (`K5g`, `JVW`). Facebook has no emoji page in that
 * drawer, and its emoji pickers elsewhere (the magic words sheet, Messenger's quick picker) aren't
 * reachable from a comment box, so the plain emoji are the extension's own grid. Three hooks:
 * - Right after the opener reads the comment box, the extension is handed the box the drawer opens from.
 * - Right after the stickers' page flag is read, the extension picks it: no while Hide stickers in
 *   comments is on and Plain emoji in comments is off.
 * - Right before the stickers' page answers its frame, the extension is handed the frame, and while
 *   Plain emoji in comments is on it lays its emoji grid over it. A tap types into the comment box.
 * The sticker and avatar buttons go through the comment box's socket check like the GIF button.
 */

/** The comment box's avatar sticker button, in the socket's name table with the GIF and sticker buttons. */
internal const val AVATAR_BUTTON =
    "com.facebook.feedback.comments.plugins.commentcomposer.attachmentbutton.avatar.AvatarAttachmentButtonPlugin"

/** The trace section the comment box's drawer opens in. */
internal const val DRAWER_OPENS = "SproutsDrawerFragmentManager.showCommentSproutsLayout"

/** The trace section the drawer adds the stickers' page in. */
internal const val STICKER_PAGE_INIT = "SproutsDrawerLayout.maybeInitStickerPage"

/** The trace section the drawer adds the GIF page in, right after the stickers'. */
internal const val GIF_PAGE_INIT = "SproutsDrawerLayout.maybeInitGifPage"

/** The trace section each page of the drawer is made in. */
internal const val PAGE_PROVIDER = "BaseSproutsDrawerPageFragmentProvider.createFragment"

/** The kept class the stickers' page keeps the sticker keyboard's prefs in. */
internal const val STICKER_KEYBOARD_PREFS = "Lcom/facebook/stickers/keyboard/prefs/StickerKeyboardPrefs;"

/** The kept dialog the opener makes. */
internal const val SPROUTS_DRAWER = "Lcom/facebook/feedback/comments/composer/SproutsDrawerFragment;"

private const val BOX_VIEW = "Landroid/view/View;"

internal const val DRAWER_OPENS_FROM = "$COMMENT_SHEET_OPTIONS->drawerOpensFrom(Landroid/view/View;)V"
internal const val KEEPS_STICKER_PAGE = "$COMMENT_SHEET_OPTIONS->keepsStickerPage(I)Z"
internal const val PLAIN_EMOJI_PAGE = "$COMMENT_SHEET_OPTIONS->plainEmojiPage(Landroid/view/View;)V"

private const val ROOT_VIEW = "Landroid/view/View;->getRootView()Landroid/view/View;"

/**
 * The drawer's opener, the place its hook goes ([at], right after the opener reads the comment box),
 * the manager's field holding the box, and the register the box is read into.
 */
internal class DrawerOpener(val method: Method, val at: Int, val box: FieldReference, val register: Int)

/**
 * The opener among [classes]: the one method loading [DRAWER_OPENS] once (588's static opener, or
 * 589's box state collector, which has the opener inlined), whose first View read after that load is
 * the comment box, its root view looked up next. Null unless that's the shape, or something branches
 * onto that lookup, where the hook goes.
 */
internal fun drawerOpener(classes: Iterable<ClassDef>): DrawerOpener? {
    val method = classes.flatMap { it.methods }.filter { it.implementation != null && holdsString(it, DRAWER_OPENS) }
        .singleOrNull() ?: return null
    val code = method.implementation!!.instructions.toList()
    val load = code.indices.singleOrNull { i ->
        ((code[i] as? ReferenceInstruction)?.reference as? StringReference)?.string == DRAWER_OPENS
    } ?: return null
    val read = (load + 1 until code.size).firstOrNull { i ->
        code[i].opcode == Opcode.IGET_OBJECT && ((code[i] as ReferenceInstruction).reference as FieldReference).type == BOX_VIEW
    } ?: return null
    val register = (code[read] as TwoRegisterInstruction).registerA
    val root = code.getOrNull(read + 1) as? FiveRegisterInstruction ?: return null
    if (root.opcode != Opcode.INVOKE_VIRTUAL || (root as ReferenceInstruction).reference.toString() != ROOT_VIEW ||
        root.registerCount != 1 || root.registerC != register
    ) return null
    val offsets = code.runningFold(0) { offset, it -> offset + it.codeUnits }
    if (code.indices.any { i -> code[i] is OffsetInstruction && offsets[i] + (code[i] as OffsetInstruction).codeOffset == offsets[read + 1] }) return null
    return DrawerOpener(method, read + 1, (code[read] as ReferenceInstruction).reference as FieldReference, register)
}

/** Where the stickers' page flag is read: [at] is the instruction after its move-result, into [register]. */
internal class StickerPageFlag(val method: Method, val at: Int, val register: Int)

/**
 * The read of the stickers' page flag among [classes]: in the one method loading [STICKER_PAGE_INIT]
 * and [GIF_PAGE_INIT], the first call between the two answering a boolean from no arguments, and its
 * move-result. Null unless that's the shape, or something branches onto the instruction after it.
 */
internal fun stickerPageFlag(classes: Iterable<ClassDef>): StickerPageFlag? {
    val method = classes.flatMap { it.methods }.filter {
        holdsString(it, STICKER_PAGE_INIT) && holdsString(it, GIF_PAGE_INIT)
    }.singleOrNull() ?: return null
    val code = method.implementation!!.instructions.toList()
    fun loads(string: String) = code.indexOfFirst {
        ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == string
    }
    val from = loads(STICKER_PAGE_INIT)
    val to = loads(GIF_PAGE_INIT)
    if (from < 0 || to <= from) return null
    val ask = (from until to).firstOrNull { i ->
        val called = (code[i] as? ReferenceInstruction)?.reference as? MethodReference
        called != null && called.returnType == "Z" && called.parameterTypes.isEmpty() &&
            code[i].opcode in setOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_VIRTUAL)
    } ?: return null
    val result = code.getOrNull(ask + 1)
    if (result?.opcode != Opcode.MOVE_RESULT) return null
    val at = ask + 2
    val offsets = code.runningFold(0) { offset, it -> offset + it.codeUnits }
    if (code.indices.any { i -> code[i] is OffsetInstruction && offsets[i] + (code[i] as OffsetInstruction).codeOffset == offsets[at] }) return null
    return StickerPageFlag(method, at, (result as OneRegisterInstruction).registerA)
}

/** The types [method] makes with new-instance. */
internal fun typesMadeIn(method: Method): Set<String> = method.implementation?.instructions?.filter {
    it.opcode == Opcode.NEW_INSTANCE
}?.map { ((it as ReferenceInstruction).reference as TypeReference).type }?.toSet() ?: emptySet()

/** [classDef]'s onCreateView(LayoutInflater, ViewGroup, Bundle)View, or null. */
internal fun onCreateViewOf(classDef: ClassDef): Method? = classDef.methods.singleOrNull {
    it.name == "onCreateView" && it.returnType == BOX_VIEW && it.implementation != null &&
        parameterTypeNames(it) == listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;")
}

/**
 * The stickers' page: of the classes [classes] reads, the one [PAGE_PROVIDER]'s method among
 * [providers] makes that keeps [STICKER_KEYBOARD_PREFS] and has an onCreateView with one
 * return-object. Null unless there's exactly one.
 */
internal fun stickerPage(providers: Iterable<ClassDef>, classes: (Set<String>) -> Map<String, ClassDef>): ClassDef? {
    val provider = providers.flatMap { it.methods }.filter { holdsString(it, PAGE_PROVIDER) }.singleOrNull() ?: return null
    val pages = classes(typesMadeIn(provider)).values.filter { page ->
        page.fields.any { it.type == STICKER_KEYBOARD_PREFS } && onCreateViewOf(page)?.let { view ->
            view.implementation!!.instructions.count { it.opcode == Opcode.RETURN_OBJECT } == 1
        } == true
    }
    return pages.singleOrNull()
}

/**
 * Hands the comment box's drawer to the extension in three places (#624): the comment box as the
 * drawer opens, the stickers' page flag as the drawer adds its pages, and the stickers' page frame
 * as it's made. A build missing one part keeps the others and warns.
 */
internal fun plainCommentEmoji(patch: String) {
    fun skip(what: String, why: String) = patchLog.warning("$patch: $why. $what does nothing in this build")
    fun holders(string: String) = classDefByStrings(string, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }

    val opener = drawerOpener(holders(DRAWER_OPENS))
    val page = stickerPage(holders(PAGE_PROVIDER)) { types -> types.mapNotNull { classDefByOrNull(it) }.associateBy { it.type } }
    if (opener == null) skip("Plain emoji in comments", "expected one opener of $DRAWER_OPENS reading the comment box from its manager")
    if (page == null) skip("Plain emoji in comments", "expected one page made in $PAGE_PROVIDER keeping $STICKER_KEYBOARD_PREFS")
    if (opener != null && page != null) {
        mutableClassDefBy(opener.method.definingClass).findMutableMethodOf(opener.method).addInstructions(
            opener.at,
            "invoke-static/range { v${opener.register} .. v${opener.register} }, $DRAWER_OPENS_FROM",
        )
        val view = mutableClassDefBy(page.type).findMutableMethodOf(onCreateViewOf(page)!!)
        val at = view.implementation!!.instructions.indexOfFirst { it.opcode == Opcode.RETURN_OBJECT }
        val frame = (view.implementation!!.instructions[at] as OneRegisterInstruction).registerA
        view.addInstructionsAtControlFlowLabel(at, "invoke-static/range { v$frame .. v$frame }, $PLAIN_EMOJI_PAGE")
    }

    val flag = stickerPageFlag(holders(STICKER_PAGE_INIT))
        ?: return skip("Hide stickers in comments", "expected one read of a flag between $STICKER_PAGE_INIT and $GIF_PAGE_INIT")
    mutableClassDefBy(flag.method.definingClass).findMutableMethodOf(flag.method).addInstructions(
        flag.at,
        """
            invoke-static/range { v${flag.register} .. v${flag.register} }, $KEEPS_STICKER_PAGE
            move-result v${flag.register}
        """,
    )
}
