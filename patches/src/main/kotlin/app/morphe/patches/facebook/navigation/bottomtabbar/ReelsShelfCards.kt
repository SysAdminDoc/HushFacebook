/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * Keeping the Home Reels shelf to a phone's cards on a tablet is Arnab11's idea from pull request
 * 680 (#531, #680), which scaled the shelf's views down. This sizes the cards at their source instead.
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.resolveStatic
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * The Home feed's Reels shelf on a big screen (#531). Read from 589 (2026-12-09): the shelf's
 * section builder (LX/05t0;->A08) names its sideways list's scroll trace "ifu_tray_hscroll_perf"
 * and takes the cards' size, a class of two floats (LX/05t8;: A01 the width, A00 the height, in
 * dp), which one lambda (LX/06tC;->A00) makes from the screen's width: it turns the width in
 * pixels into dp through a static (Context, float) -> int helper, takes off 12 dp of padding and
 * 8 dp per gap, divides by the cards that show across (2.25, or 1.5 under a rollout flag) and
 * makes each card 16 by 9 tall. On a tablet that's a card 460 dp wide and 820 dp tall, more than
 * a tablet on its side shows. The extension gets that width in dp right after the helper answers
 * and hands back a phone's on a big screen, so the cards come out as a phone has them.
 *
 * 591 (read 2026-12-22) takes the size as 589 does (`LX/05z2;->A09` taking `LX/08oQ;`), but the
 * lambda (`LX/06cN;->A0B`) asks a static of another class for the card's height (`LX/04pQ;->A00`,
 * the Context, a screen reader and how many cards show across), and that static makes the width
 * call. The one other method asking it (`LX/05YX;->A01`) sizes the same cards' images in pixels for
 * the preload, so the hook goes into the static and the images are loaded at the size the cards have.
 */

/** What the Home feed's Reels shelf names its sideways list's scroll trace, in the method that builds the shelf. */
internal const val REELS_SHELF_TRACE = "ifu_tray_hscroll_perf"

internal const val SHELF_WIDTH = "$EXTENSION_PACKAGE/navigation/CenteredFeed;->shelfWidth(Landroid/content/Context;I)I"

private const val SHELF_CONTEXT = "Landroid/content/Context;"

/** The shelf's width call in its card size maker: the move-result after it and the registers the hook reads. */
internal class ShelfWidthSite(val method: Method, val resultIndex: Int, val context: Int, val width: Int)

/** Whether [classDef] is the shelf's card size: two float fields and nothing else, both set by its one (float, float) constructor. */
internal fun isCardSize(classDef: ClassDef): Boolean {
    val fields = classDef.fields.toList()
    if (fields.size != 2 || fields.any { it.type != "F" }) return false
    val constructors = classDef.methods.filter { it.name == "<init>" }
    return constructors.size == 1 && constructors.single().parameterTypes.map(CharSequence::toString) == listOf("F", "F")
}

/**
 * The classes [builder] takes the card size as: its parameters', and the ones it casts to. 590 made
 * the shelf builder a render (arm64 `LX/065x;->render`, read 2026-12-13) that casts the answer of the
 * card size lambda (`LX/071p;->invoke`, making `LX/0664;`) instead of taking the size.
 */
internal fun shelfBuilderTypes(builder: Method): List<String> =
    (builder.parameterTypes.map(CharSequence::toString) +
        builder.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.CHECK_CAST }
            .map { ((it as ReferenceInstruction).reference as TypeReference).type })
        .filter { it.startsWith("L") }.distinct()

/** The card size type [builder] takes: its one [shelfBuilderTypes] class that [isCardSize]. Null with none or several. */
internal fun cardSizeType(builder: Method): String? =
    shelfBuilderTypes(builder).filter { type -> classDefByOrNull(type)?.let(::isCardSize) == true }.singleOrNull()

/** Whether [method] makes a [cardSize]. */
internal fun makesCardSize(method: Method, cardSize: String): Boolean = method.implementation?.instructions?.any {
    it.opcode == Opcode.NEW_INSTANCE && ((it as ReferenceInstruction).reference as TypeReference).type == cardSize
} == true

/** The statics [maker] asks for a float with a Context first, where 591 works out the card's height. */
internal fun cardHeightAsks(maker: Method): List<MethodReference> =
    maker.implementation?.instructions?.toList().orEmpty().filter { it.opcode == Opcode.INVOKE_STATIC }
        .map { (it as ReferenceInstruction).reference as MethodReference }
        .filter { it.returnType == "F" && it.parameterTypes.firstOrNull()?.toString() == SHELF_CONTEXT }
        .distinctBy { it.toString() }

/**
 * The width call behind [maker], when [maker] makes [cardSize]: its own ([widthCall]), or the one in
 * the static it asks for the card's height ([cardHeightAsks], looked up through [resolve]), which
 * only 591 has. Null for any other method.
 */
internal fun shelfWidthSite(
    maker: Method,
    cardSize: String,
    resolve: (MethodReference) -> Method? = { null },
): ShelfWidthSite? {
    if (!makesCardSize(maker, cardSize)) return null
    return widthCall(maker) ?: cardHeightAsks(maker).mapNotNull(resolve).mapNotNull(::widthCall).singleOrNull()
}

/**
 * [maker]'s one static call taking a Context and a float and answering an int, the screen's width
 * turned into dp, followed by its move-result. Null for a method without exactly one.
 */
private fun widthCall(maker: Method): ShelfWidthSite? {
    val code = maker.implementation?.instructions?.toList() ?: return null
    val calls = code.indices.filter { index ->
        val reference = (code[index] as? ReferenceInstruction)?.reference as? MethodReference
        code[index].opcode == Opcode.INVOKE_STATIC && reference != null && reference.returnType == "I" &&
            reference.parameterTypes.map(CharSequence::toString) == listOf(SHELF_CONTEXT, "F")
    }
    val index = calls.singleOrNull() ?: return null
    val result = code.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } as? OneRegisterInstruction ?: return null
    return ShelfWidthSite(maker, index + 1, (code[index] as FiveRegisterInstruction).registerC, result.registerA)
}

/**
 * The shelf's card size maker and its width call. Throws when this build doesn't have one card
 * size type taken by the methods naming [REELS_SHELF_TRACE], or one maker of it with one width call.
 */
internal fun reelsShelfWidthSite(): ShelfWidthSite {
    val builders = classDefByStrings(REELS_SHELF_TRACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter { holdsString(it, REELS_SHELF_TRACE) } }
    val cardSizes = builders.mapNotNull { cardSizeType(it) }.distinct()
    val cardSize = cardSizes.singleOrNull()
        ?: throw PatchException("$PATCH: expected one Reels shelf card size, found ${cardSizes.size} in ${builders.size} shelf builders")
    val sites = mutableListOf<ShelfWidthSite>()
    val resolve: (MethodReference) -> Method? = { call -> classDefByOrNull(call.definingClass)?.let { resolveStatic(it, call) } }
    classDefForEachReferencing(types = listOf(cardSize)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.mapNotNullTo(sites) { shelfWidthSite(it, cardSize, resolve) }
    }
    val site = sites.singleOrNull()
        ?: throw PatchException("$PATCH: expected one maker of the Reels shelf's card size with one width call, found ${sites.size}")
    if (site.context > 15 || site.width > 15) throw PatchException("$PATCH: the Reels shelf's width call uses high registers")
    return site
}

/**
 * Hands the shelf's width in dp to the extension with the Context it was worked out in, right after
 * Facebook's helper answers, and makes the cards from the extension's answer.
 */
internal fun hookReelsShelfCards(site: ShelfWidthSite) {
    val method = mutableClassDefBy(site.method.definingClass).findMutableMethodOf(site.method)
    method.addInstructions(
        site.resultIndex + 1,
        """
            invoke-static { v${site.context}, v${site.width} }, $SHELF_WIDTH
            move-result v${site.width}
        """,
    )
}
