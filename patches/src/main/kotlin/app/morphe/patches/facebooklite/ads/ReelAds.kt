/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/** Counts a reel Lite marks as an ad, from the arguments of the action that marks it. */
internal const val LITE_REEL_AD_REPORTED =
    "Lapp/morphe/extension/facebooklite/ads/ReelAds;->reported([Ljava/lang/Object;)V"

private const val RECYCLER_VIEW = "Landroidx/recyclerview/widget/RecyclerView;"
private const val OBJECT = "Ljava/lang/Object;"

/** What the action asks Android for: where the reel and its list sit, and the list's own padding. */
private val PLACES = mapOf(
    "Landroid/view/View;->getLocationInWindow([I)V" to 2,
    "Landroid/view/View;->getPaddingTop()I" to 1,
    "Landroid/view/View;->getPaddingBottom()I" to 1,
)

/**
 * The action that reports where a reel ad sits: [action], the place of its arguments among its
 * parameters in [argumentsAt], and the field of theirs that holds the values.
 */
internal data class LiteReelAdSites(val action: Method, val argumentsAt: Int, val values: FieldReference)

/**
 * Hands the action's arguments to [LITE_REEL_AD_REPORTED] first thing, so a reel counts whether or
 * not this account reports ads. It only counts, so a Lite where the action isn't found gets a line in
 * the patch log and loses nothing else. Null then.
 */
internal fun hookLiteReelAds(): LiteReelAdSites? {
    val sites = findLiteReelAds()
    if (sites == null) {
        patchLog.info("Hide sponsored posts in Lite: reel ads aren't counted, since this Lite's report of them wasn't found.")
        return null
    }
    val method = mutableClassDefBy(sites.action.definingClass).findMutableMethodOf(sites.action)
    val self = if (AccessFlags.STATIC.isSet(method.accessFlags)) 0 else 1
    // Nothing has written a local yet, so v0 is free until the action's own first instruction.
    method.addInstructions(
        0,
        """
            move-object/from16 v0, p${self + sites.argumentsAt}
            if-eqz v0, :stock
            iget-object v0, v0, ${sites.values.smali()}
            invoke-static { v0 }, $LITE_REEL_AD_REPORTED
        """,
        ExternalLabel("stock", method.getInstruction(0)),
    )
    return sites
}

/**
 * Lite names the action only in the table the server's screens pick from, by a number, so the action
 * is found by what it does: with two parameters it answers an Object, looks for the RecyclerView
 * around the reel's view, and asks Android for [PLACES]. Redex writes it as a static method in one
 * build and as a method of its own class in the other, with the two parameters swapped, so the
 * arguments are the parameter whose class holds one array of Objects.
 */
internal fun findLiteReelAds(): LiteReelAdSites? {
    val found = mutableListOf<LiteReelAdSites>()
    classDefForEachReferencing(types = listOf(RECYCLER_VIEW)) { classDef ->
        for (method in classDef.methods) {
            if (method.returnType != OBJECT || method.parameterTypes.size != 2) continue
            if (method.parameterTypes.any { it[0] != 'L' } || !method.reportsAPlace()) continue
            val holders = method.parameterTypes.withIndex().flatMap { (index, type) ->
                classDefByOrNull(type.toString())?.fields
                    ?.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == "[$OBJECT" }
                    ?.map { LiteReelAdSites(method, index, it) }
                    ?: emptyList()
            }
            holders.singleOrNull()?.let { found += it }
        }
    }
    return found.singleOrNull()
}

private fun Method.reportsAPlace(): Boolean {
    val body = implementation ?: return false
    val code = body.instructions.toList()
    val parameters = parameterTypes.size + if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
    if (body.registerCount <= parameters) return false
    val looksForTheList = code.any {
        it.opcode == Opcode.INSTANCE_OF && ((it as ReferenceInstruction).reference as TypeReference).type == RECYCLER_VIEW
    }
    val calls = code.mapNotNull { it.methodCall()?.descriptor() }
    return looksForTheList && PLACES.all { (call, times) -> calls.count { it == call } == times }
}
