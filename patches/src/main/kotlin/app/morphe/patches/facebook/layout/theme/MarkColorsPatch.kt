/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.mutableClassDefByOrNull
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.WORDMARK_NAVIGATION_BAR
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.navigation.bottomtabbar.NAVIGATION_BAR
import app.morphe.patches.facebook.navigation.bottomtabbar.markSpecButtonAfter
import app.morphe.patches.facebook.navigation.bottomtabbar.specButtonSite
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal const val MARK_FDS = "Lapp/morphe/extension/facebook/theme/MarkColors;->fds(ILjava/lang/Object;)I"

/** The FDS tokens the extension's MarkColors recolours, by name. */
internal val MARK_TOKENS = listOf("NOTIFICATION_BADGE", "FB_WORDMARK", "FB_LOGO")

/** Gets the Messenger button's count badge as the top bar sets the button up (#721). */
internal const val MESSENGER_BADGE = "Lapp/morphe/extension/facebook/theme/MarkColors;->messengerBadge(Ljava/lang/Object;)V"

/** Gets a count badge and the fill it's about to draw, for the Messenger badge color (#721). */
internal const val BADGE_FILL =
    "Lapp/morphe/extension/facebook/theme/MarkColors;->badgeFill(Ljava/lang/Object;Landroid/graphics/drawable/Drawable;)V"

/** Gets each newer top bar button's glyph and its spec's name, for the Messenger badge color (#721). */
internal const val MESSENGER_BAR_BUTTON =
    "Lapp/morphe/extension/facebook/theme/MarkColors;->barButton(Ljava/lang/Object;Ljava/lang/String;)V"

/** Gets a badgable glyph view and its badge right before the view draws the badge (#721). */
internal const val BADGE_OWNER = "Lapp/morphe/extension/facebook/theme/MarkColors;->badgeOwner(Ljava/lang/Object;Ljava/lang/Object;)V"

/** The traces the top bar sets up its Messenger button between (591 `WordmarkNavigationBar;->A0J`). */
internal const val MESSENGER_GLYPH_VIEW = "WordmarkNavigationBar#setupMessengerGlyphView"
internal const val MESSENGER_GLYPH_DRAWABLE = "WordmarkNavigationBar#setupMessengerGlyphDrawable"

private const val CANVAS = "Landroid/graphics/Canvas;"
internal const val DRAWABLE_DRAW = "Landroid/graphics/drawable/Drawable;->draw($CANVAS)V"

/** A read of the Messenger button's badge where the top bar sets the button up: in [method], at [index], of [field]. */
internal class BadgeRead(val method: Method, val index: Int, val field: FieldReference)

/**
 * The badge draw a badgable glyph view [view] makes from its badge [field] (591 `LX/026j;->onDraw`
 * calls `LX/026v;->A0B(Canvas)V`, 589 `LX/02IJ;` and `LX/02IX;`): the one (Canvas)V method of the
 * field's type its onDraw calls after reading the field, or null when it draws none.
 */
internal fun badgeDrawCall(view: ClassDef, field: FieldReference): MethodReference? {
    val draw = view.methods.firstOrNull {
        it.name == "onDraw" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
    } ?: return null
    val code = draw.implementation?.instructions?.toList() ?: return null
    if (code.none { it.opcode == Opcode.IGET_OBJECT && (it as ReferenceInstruction).reference.toString() == field.toString() }) return null
    return code.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }.filter { call ->
        call.definingClass == field.type && call.returnType == "V" && call.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
    }.distinctBy { it.toString() }.singleOrNull()
}

/**
 * Where the top bar ([bar], WordmarkNavigationBar) reads the Messenger button's count badge as it sets
 * the button up: each iget-object between [MESSENGER_GLYPH_VIEW] and [MESSENGER_GLYPH_DRAWABLE] of a
 * badgable glyph view's field that its onDraw draws ([badgeDrawCall]). The tabs' badges are the same
 * class, so the badge itself is what tells the Messenger one apart. [classOf] looks a class up.
 */
internal fun messengerBadgeReads(bar: ClassDef, classOf: (String) -> ClassDef?): List<BadgeRead> {
    fun Method.loads(string: String) = implementation?.instructions?.any {
        (it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO) &&
            ((it as ReferenceInstruction).reference as StringReference).string == string
    } == true
    val setup = bar.methods.singleOrNull { it.loads(MESSENGER_GLYPH_VIEW) } ?: return emptyList()
    val code = setup.implementation!!.instructions.toList()
    fun at(string: String) = code.indexOfFirst {
        (it.opcode == Opcode.CONST_STRING || it.opcode == Opcode.CONST_STRING_JUMBO) &&
            ((it as ReferenceInstruction).reference as StringReference).string == string
    }
    val start = at(MESSENGER_GLYPH_VIEW)
    val end = at(MESSENGER_GLYPH_DRAWABLE).takeIf { it > start } ?: code.size
    val views = HashMap<String, ClassDef?>()
    return (start + 1 until end).mapNotNull { index ->
        if (code[index].opcode != Opcode.IGET_OBJECT) return@mapNotNull null
        val field = (code[index] as ReferenceInstruction).reference as FieldReference
        val view = views.getOrPut(field.definingClass) { classOf(field.definingClass) } ?: return@mapNotNull null
        if (badgeDrawCall(view, field) == null) null else BadgeRead(setup, index, field)
    }
}

/** Where a badgable glyph view's onDraw draws its badge: the call's [index], and the registers holding the [view] (p0) and the [badge]. */
internal class BadgeOwnerSite(val index: Int, val view: Int, val badge: Int)

/**
 * Where a badgable glyph view [view] draws its badge through [drawCall] (591 `LX/026j;->onDraw`
 * calls `LX/026v;->A0B` with the badge it read from `A05`). Null when its onDraw makes no one such
 * call, a register is past v15, or onDraw writes p0 before the call.
 */
internal fun badgeOwnerSite(view: ClassDef, drawCall: MethodReference): BadgeOwnerSite? {
    val draw = view.methods.firstOrNull {
        it.name == "onDraw" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
    } ?: return null
    val code = draw.implementation?.instructions?.toList() ?: return null
    val at = code.indices.singleOrNull {
        code[it].opcode == Opcode.INVOKE_VIRTUAL && ((code[it] as ReferenceInstruction).reference as MethodReference).toString() == drawCall.toString()
    } ?: return null
    val self = draw.implementation!!.registerCount - 2
    val badge = (code[at] as FiveRegisterInstruction).registerC
    if (self > 15 || badge > 15 || draw.writersReaching(at, self).any { it >= 0 }) return null
    return BadgeOwnerSite(at, self, badge)
}

/**
 * Issue #721: a color for the unread count on the Messenger button at the top of Home of its own.
 * Every count badge, the tabs' and Messenger's, draws through one badge class from the same token,
 * so Badge color can't tell them apart. Right after the top bar reads the Messenger button's badge
 * ([messengerBadgeReads]), [MESSENGER_BADGE] gets it, and right before the badge class's draw puts
 * each fill on the canvas, [BADGE_FILL] gets the badge and the fill, and paints the Messenger one.
 *
 * The newer top bar (NavigationBar, the S22's account on 591, pass 7 2026-12-28) never runs that
 * setup: it makes every button's glyph, the same badgable view class, from a spec ([specButtonSite]).
 * There [MESSENGER_BAR_BUTTON] gets each glyph with its spec's name, and right before a glyph's
 * onDraw draws its badge, [BADGE_OWNER] gets the glyph and the badge, so the Messenger glyph's badge
 * is the one painted. Every site is found before anything goes in.
 */
internal fun hookMessengerBadge() {
    val bar = classDefByOrNull(WORDMARK_NAVIGATION_BAR) ?: throw PatchException("This build has no $WORDMARK_NAVIGATION_BAR")
    val reads = messengerBadgeReads(bar) { classDefByOrNull(it) }
    if (reads.isEmpty()) throw PatchException("The top bar's Messenger button reads no count badge")
    val field = reads.map { it.field.toString() }.distinct().singleOrNull()?.let { reads.first().field }
        ?: throw PatchException("The top bar's Messenger button reads more than one badge")
    val view = classDefByOrNull(field.definingClass) ?: throw PatchException("This build has no ${field.definingClass}")
    val drawCall = badgeDrawCall(view, field) ?: throw PatchException("${field.definingClass} draws no badge")
    // Read off the class as patched so far, where the hook goes.
    val glyphClass = mutableClassDefBy(field.definingClass)
    val owner = badgeOwnerSite(glyphClass, drawCall)
        ?: throw PatchException("${field.definingClass}'s onDraw has no one badge draw a hook can go before")
    val newerBar = mutableClassDefByOrNull(NAVIGATION_BAR)
    val spec = newerBar?.let { specButtonSite(it) }
    if (spec != null && spec.glyphType != field.definingClass) {
        throw PatchException("$NAVIGATION_BAR makes ${spec.glyphType} glyphs, not ${field.definingClass}")
    }
    val draw = mutableClassDefBy(field.type).methods.singleOrNull {
        it.name == drawCall.name && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS) && it.implementation != null
    } ?: throw PatchException("${field.type} has no $drawCall")
    val self = draw.implementation!!.registerCount - 2
    val code = draw.implementation!!.instructions.toList()
    val fills = code.indices.filter { at ->
        code[at].opcode == Opcode.INVOKE_VIRTUAL && ((code[at] as ReferenceInstruction).reference as MethodReference).toString() == DRAWABLE_DRAW
    }
    if (fills.isEmpty()) throw PatchException("$drawCall draws no fill")
    val hooks = fills.map { at ->
        val fill = (code[at] as FiveRegisterInstruction).registerC
        if (self > 15 || fill > 15) throw PatchException("$drawCall keeps its badge or a fill past v15")
        // The badge is still in its parameter register where each fill is drawn.
        if (draw.writersReaching(at, self).any { it >= 0 }) throw PatchException("$drawCall reuses its own register")
        at to "invoke-static { v$self, v$fill }, $BADGE_FILL"
    }
    // From the last, so the earlier indices stay where they were. At the draw's label: a jump to the
    // draw runs the hook too.
    for ((at, hook) in hooks.asReversed()) draw.addInstructionsAtControlFlowLabel(at, hook)

    val setup = mutableClassDefBy(WORDMARK_NAVIGATION_BAR).findMutableMethodOf(reads.first().method)
    for (read in reads.sortedByDescending { it.index }) {
        val badge = (setup.getInstruction(read.index) as TwoRegisterInstruction).registerA
        setup.addInstructions(read.index + 1, "invoke-static/range { v$badge .. v$badge }, $MESSENGER_BADGE")
    }

    // At the call's label: a jump to the badge's draw runs the hook too.
    val onDraw = glyphClass.methods.first {
        it.name == "onDraw" && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(CANVAS)
    }
    onDraw.addInstructionsAtControlFlowLabel(owner.index, "invoke-static { v${owner.view}, v${owner.badge} }, $BADGE_OWNER")
    if (newerBar != null && spec != null) newerBar.findMutableMethodOf(spec.method).markSpecButtonAfter(spec, MESSENGER_BAR_BUTTON)
}

/** Which of [MARK_TOKENS] the token enum's [constants] lack. */
internal fun missingMarkTokens(constants: TokenConstants): List<String> =
    MARK_TOKENS - constants.fields.values.toSet()

/**
 * Colours of your own for the count badges on the tabs and the Facebook logo at the top of Home
 * (#263). Both are FDS tokens (NOTIFICATION_BADGE, FB_WORDMARK and FB_LOGO), so this rides the
 * themes' FDS colour resolvers: the extension answers Facebook's colour unchanged for every other
 * token, while a row is blank, and while Hushfacebook is paused.
 *
 * The selected tab (#297) isn't one token: Facebook picks TAB_BAR_ACTIVE_ICON, PRIMARY_ICON or
 * ACCENT by its own switches, and PRIMARY_ICON colours far more than the tab. So it takes Material
 * You's selected tab hook ([selectedTabColourHook]), which goes in once whichever of the two asks.
 *
 * In Morphe Manager's default selection: with every row blank, nothing changes.
 */
@Suppress("unused")
val markColorsPatch = patch(
    // The README table check reads this literal.
    name = "Badge and logo colors",
    description = "Paints the count badges on the tabs, the Messenger button's count, the Facebook logo at the top of Home " +
        "and the selected tab in colors you pick. Nothing changes until you type a color. Set them in Hushfacebook settings > Appearance.",
) {
    category("Theme")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    dependsOn(facebookExtensionPatch)

    execute {
        requireStatusMethod("markColors")
        // The extension goes by the tokens' names, so a rename would leave the rows doing nothing.
        val missing = missingMarkTokens(fdsTokens().second)
        if (missing.isNotEmpty()) throw PatchException("The FDS token enum has no ${missing.joinToString()}")
        enableStatus("markColors")
    }

    // After every patch's execute, as the themes do, so these hooks go after theirs and a picked
    // colour is the last word for its token.
    finalize {
        // First, so a build without the selected tab's reads fails before any hook goes in.
        selectedTabColourHook()()
        hookFdsColorsResolvers(target = MARK_FDS)
        hookFdsThemeColours(target = MARK_FDS)
        try {
            hookMessengerBadge()
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. Messenger badge color leaves the Messenger button's count in Badge color.")
        }
    }
}
