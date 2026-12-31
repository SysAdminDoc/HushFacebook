/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.ads.sponsoredposts

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_FIELD
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_STUB
import app.morphe.patches.facebook.ads.sponsoredprofile.SPONSORED_DATA_TYPE
import app.morphe.patches.facebook.ads.sponsoredprofile.storyInterfaces
import app.morphe.patches.facebook.feed.GRAPHQL_STORY
import app.morphe.patches.facebook.feed.fillStoryModelStub
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.feed.storyModelAccessors
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.requireThisIntact
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * The ads between friends' posts on the page a tapped notification opens, the one titled "From
 * Notifications" and further down "More from your friends" (#163). Read from both 591 builds,
 * 2026-12-31; the obfuscated names are for reviewers, the code never writes one down.
 *
 * That page is com.facebook.notifications.minifeed's own feed. It asks MiniFeedQuery for
 * mini_feed_stories_paginating and keeps the answer in a PaginableList of nodes, never in
 * GraphQLFeedUnitEdges, so nothing on it passes addNewEdgeToCollection and the feed guard can't see
 * it. It isn't the Bloks footer NotificationFooter.kt holds back either: that one hangs under a
 * post's comments, and this page never asks for it.
 *
 * Each node is one row, drawn by the component that names itself "MiniFeedStoryComponent" (591
 * LX/0aIj;). Its render takes the unit it was handed, or converts the node's story when it was
 * handed none, and either way tests that register once: with nothing in it, it answers no component
 * for a row it can't draw. An ad is a GraphQLStory with sponsored_data, Facebook's own mark for a
 * story delivered as an ad and the one Hide sponsored profile posts reads. The question goes right in
 * front of that test, and an ad gets the same answer as a row Facebook can't draw. The row keeps its
 * place in the list, so the page asks for more when it's scrolled to the end, as before.
 *
 * Two rows stay whatever they are. The first is the post the notification was about, which can be a
 * boosted one. The other kind is a row of the all-ads list under an ad's own page, which the same
 * component draws and which hands it "permalink_ads_subfeed": with every row gone that list would
 * keep loading pages of nothing.
 */

/** The extension class that judges a row, and the stubs [hookNotificationFeedAds] fills in beside `sponsoredData`. */
internal const val NOTIFICATION_FEED_ADS = "$EXTENSION_PACKAGE/ads/NotificationFeedAds;"
internal const val HIDE_NOTIFICATION_FEED_AD =
    "$NOTIFICATION_FEED_ADS->hide(Ljava/lang/Object;Ljava/lang/Object;)Z"
internal const val ROW_POSITION_STUB = "position"
internal const val ROW_SURFACE_STUB = "surface"

/** Kept literals: the name the row component gives itself, and the name it logs its rows under. */
internal const val MINI_FEED_ROW_NAME = "MiniFeedStoryComponent"
internal const val MINI_FEED_LOG_NAME = "fb_minifeed"

/** Kept literal: the surface the all-ads list under an ad's own page hands its rows. */
internal const val ADS_SUBFEED_SURFACE = "permalink_ads_subfeed"

/** Where the row's render tests the unit it's about to draw: the register it's in and the `if-nez`. */
internal data class UnitTest(val register: Int, val at: Int)

/** What the hook needs of the row component. */
internal class NotificationFeedRow(
    val render: Method,
    val unit: UnitTest,
    val position: FieldReference,
    val surface: FieldReference,
    val sponsoredData: Method,
)

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.field() = (this as? ReferenceInstruction)?.reference as? FieldReference

private fun Instruction.writes(register: Int) =
    opcode.setsRegister() && (this as? OneRegisterInstruction)?.registerA == register

/** Whether [method] is the mini feed row's render: an instance method answering an object that holds both its names. */
internal fun isMiniFeedRowRender(method: Method): Boolean =
    method.implementation != null && !AccessFlags.STATIC.isSet(method.accessFlags) &&
        method.returnType.startsWith("L") && method.parameterTypes.size == 1 &&
        holdsString(method, MINI_FEED_ROW_NAME) && holdsString(method, MINI_FEED_LOG_NAME)

/**
 * Every place [render] settles on the unit it draws: a static converter of one argument answers one
 * of [storyTypes], the interfaces GraphQLStory implements, into a register that was tested before it
 * with `if-nez`, to skip the conversion for a unit handed over ready, and is tested again after it
 * with nothing written to it in between. The second test is where both ways meet.
 */
internal fun unitTests(render: Method, storyTypes: Set<String>): List<UnitTest> {
    val code = render.code()
    return code.indices.mapNotNull { index ->
        val call = (code[index] as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        if (code[index].opcode != Opcode.INVOKE_STATIC || call.parameterTypes.size != 1 || call.returnType !in storyTypes) {
            return@mapNotNull null
        }
        val answer = code.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: return@mapNotNull null
        val register = (answer as OneRegisterInstruction).registerA
        fun tests(at: Int) = code[at].opcode == Opcode.IF_NEZ && (code[at] as OneRegisterInstruction).registerA == register
        if ((0 until index).none(::tests)) return@mapNotNull null
        val next = (index + 2 until code.size).firstOrNull { tests(it) || code[it].writes(register) } ?: return@mapNotNull null
        next.takeIf(::tests)?.let { UnitTest(register, it) }
    }
}

/** The field [method] stores [literal] in, right after loading it. */
internal fun fieldGiven(method: Method, literal: String): FieldReference? {
    val code = method.code()
    val at = code.indexOfFirst { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == literal }
    val store = code.getOrNull(at + 1)?.takeIf { at >= 0 && it.opcode == Opcode.IPUT_OBJECT } ?: return null
    return store.field().takeIf { (store as OneRegisterInstruction).registerA == (code[at] as OneRegisterInstruction).registerA }
}

/** The fields of [row] that [method] copies [from] into: read into a register, then stored from it unchanged. */
internal fun fieldsHanded(method: Method, from: FieldReference, row: String): List<FieldReference> {
    val code = method.code()
    return code.indices.filter { code[it].opcode == Opcode.IGET_OBJECT && code[it].field() == from }.mapNotNull { read ->
        val register = (code[read] as OneRegisterInstruction).registerA
        fun stores(at: Int) = code[at].opcode == Opcode.IPUT_OBJECT && code[at].field()?.definingClass == row &&
            (code[at] as OneRegisterInstruction).registerA == register
        (read + 1 until code.size).firstOrNull { stores(it) || code[it].writes(register) }?.takeIf(::stores)?.let { code[it].field() }
    }
}

/** The one instance field of [row] holding an int: the row's place in the list. */
internal fun positionField(row: ClassDef): FieldReference {
    val numbers = row.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "I" }
    return numbers.singleOrNull()
        ?: throw PatchException("expected one int field for the row's place in ${row.type}, found ${numbers.size}")
}

/** The field of the row component [row] holding the surface it's drawn on, followed there from [ADS_SUBFEED_SURFACE]. */
internal fun surfaceField(row: String): FieldReference {
    val sections = classDefByStrings(ADS_SUBFEED_SURFACE, StringComparisonType.EQUALS)
        .distinctBy { it.type }
        .flatMap { methodsHolding(it, ADS_SUBFEED_SURFACE) }
        .mapNotNull { fieldGiven(it, ADS_SUBFEED_SURFACE) }
        .distinct()
    val section = sections.singleOrNull()
        ?: throw PatchException("expected one field given \"$ADS_SUBFEED_SURFACE\", found ${sections.size}")
    val handed = classDefBy(section.definingClass).methods.flatMap { fieldsHanded(it, section, row) }.distinct()
    return handed.singleOrNull()
        ?: throw PatchException("expected $section handed to one field of $row, found ${handed.size}")
}

/** The mini feed's row component, held to everything the rule rests on. */
internal fun notificationFeedRow(): NotificationFeedRow {
    val renders = classDefByStrings(MINI_FEED_ROW_NAME, StringComparisonType.EQUALS)
        .distinctBy { it.type }
        .flatMap { it.methods.filter(::isMiniFeedRowRender) }
    val render = renders.singleOrNull()
        ?: throw PatchException("expected one $MINI_FEED_ROW_NAME render method, found ${renders.size}")
    val where = "${render.definingClass}->${render.name}"

    val tests = unitTests(render, storyInterfaces())
    val unit = tests.singleOrNull() ?: throw PatchException("expected $where to settle on its unit once, found ${tests.size}")
    val accessors = storyModelAccessors(classDefBy(GRAPHQL_STORY), SPONSORED_DATA_FIELD, SPONSORED_DATA_TYPE)
    val sponsoredData = accessors.singleOrNull()
        ?: throw PatchException("GraphQLStory has ${accessors.size} accessors of $SPONSORED_DATA_FIELD, expected one")
    return NotificationFeedRow(
        render, unit, positionField(classDefBy(render.definingClass)), surfaceField(render.definingClass), sponsoredData,
    )
}

/** Fills the extension's static [name] with a read of [field] off the row component it's handed. */
private fun fillRowStub(name: String, returnType: String, field: FieldReference) {
    val stub = mutableClassDefBy(NOTIFICATION_FEED_ADS).methods.singleOrNull {
        it.name == name && it.returnType == returnType && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/Object;")
    } ?: throw PatchException("$NOTIFICATION_FEED_ADS has no static $returnType $name(Object)")
    val kind = if (returnType == "I") "" else "-object"
    stub.addInstructions(
        0,
        """
            check-cast p0, ${field.definingClass}
            iget$kind p0, p0, ${field.definingClass}->${field.name}:${field.type}
            return$kind p0
        """,
    )
}

/**
 * Right in front of the render's test of the unit it settled on: hands the extension the row and the
 * unit, and answers no component when it says the row goes. A jump that landed on the test lands on
 * the question.
 */
internal fun MutableMethod.skipNotificationFeedAds(unit: UnitTest) {
    if (unit.register > 15) throw PatchException("$definingClass->$name keeps its unit in v${unit.register}, past v15")
    requireThisIntact(SPONSORED_POSTS_PATCH, listOf(unit.at))
    val free = freeLocalsAt(SPONSORED_POSTS_PATCH, unit.at, 1).single()
    addInstructionsAtControlFlowLabel(
        unit.at,
        """
            move-object/from16 v$free, p0
            invoke-static { v$free, v${unit.register} }, $HIDE_NOTIFICATION_FEED_AD
            move-result v$free
            if-eqz v$free, :draw
            const/4 v$free, 0x0
            return-object v$free
        """,
        ExternalLabel("draw", getInstruction(unit.at)),
    )
}

/** Leaves the ads out of the list a tapped notification opens. Everything is found before anything is changed. */
internal fun hookNotificationFeedAds() {
    val row = notificationFeedRow()
    fillStoryModelStub(NOTIFICATION_FEED_ADS, SPONSORED_DATA_STUB, row.sponsoredData)
    fillRowStub(ROW_POSITION_STUB, "I", row.position)
    fillRowStub(ROW_SURFACE_STUB, "Ljava/lang/Object;", row.surface)
    mutableClassDefBy(row.render.definingClass).findMutableMethodOf(row.render).skipNotificationFeedAds(row.unit)
}
