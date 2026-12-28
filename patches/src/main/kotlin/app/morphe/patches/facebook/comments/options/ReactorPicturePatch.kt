/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.comments.options

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.ads.sponsoredsearch.invokeRegisters
import app.morphe.patches.facebook.comments.summaries.descriptor
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Hold a profile picture to see it bigger on reaction lists (#796), read from 591 and 589 on
 * 2026-12-28. The obfuscated names are for reviewers; the code finds every spot by a kept name or
 * a literal.
 *
 * The list of people who reacted to a post is TabbedReactorsListFragment, a kept class that both
 * kinds of list extend (the full-screen ReactorsListFragment calls its onViewCreated first, and the
 * bottom sheet's doesn't override it). Its onViewCreated hands the extension the fragment and the
 * list's view on entry, before the method reuses its registers, so the extension can find the
 * list's window and watch its touches.
 *
 * The list's query asks for its pictures at 40 dp, `reactors_profile_image_size` (591
 * LX/0R34;->A01 and LX/0SpJ;->EFV, 589 LX/0YRt;->A00 and LX/0ZQu;->E9B): each gets the size as an
 * Integer from a call (591 boxes it with Integer.valueOf, 589 calls a no-argument static that works
 * it out and boxes it, LX/07cr;->A0d), loads the name and puts the pair in the query's parameters.
 * The boxed size goes to the extension right after it's made and comes back, bigger while the
 * switch is on.
 */

private const val PATCH = "Comment sheet options (hold a reaction list picture)"
private const val PICTURES_CLASS = "$EXTENSION_PACKAGE/download/ReactorPictures;"
private const val LIST_SHOWN_CALL = "$PICTURES_CLASS->listShown(Ljava/lang/Object;Landroid/view/View;)V"
private const val IMAGE_SIZE_CALL = "$PICTURES_CLASS->imageSize(Ljava/lang/Integer;)Ljava/lang/Integer;"

/** The kept base class of every reaction list. */
internal const val REACTORS_LIST = "Lcom/facebook/feedback/reactorslist/TabbedReactorsListFragment;"

/** The query parameter the reaction list asks its pictures' size in. */
internal const val REACTORS_IMAGE_SIZE = "reactors_profile_image_size"

private const val VIEW_CREATED = "onViewCreated"
private const val BOXED_INT = "Ljava/lang/Integer;"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/** The reaction list's own onViewCreated(View, Bundle) in [list], the class [REACTORS_LIST]. */
internal fun reactorsListShown(list: ClassDef): Method {
    val shown = list.methods.filter {
        it.name == VIEW_CREATED && it.returnType == "V" && !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map { type -> type.toString() } == listOf("Landroid/view/View;", "Landroid/os/Bundle;") &&
            it.implementation != null
    }
    return shown.singleOrNull() ?: refuse("expected one onViewCreated in $REACTORS_LIST, found ${shown.size}")
}

/** Where a reaction list query boxes its pictures' size: the register holding the box, right after it's made. */
internal class ImageSizeSite(val method: Method, val at: Int, val register: Int)

/**
 * Every place among [methods] that loads [REACTORS_IMAGE_SIZE] into a register the next
 * instruction passes on beside one other register, whose last write before is the result of
 * a call answering an Integer. [at] is the index right after that result's move. Refuses unless there's
 * at least one and every load of the name has that shape.
 */
internal fun reactorsImageSizes(methods: List<Method>): List<ImageSizeSite> {
    val sites = mutableListOf<ImageSizeSite>()
    var loads = 0
    for (method in methods.distinctBy { it.descriptor() }) {
        val code = method.implementation?.instructions?.toList() ?: continue
        for ((index, instruction) in code.withIndex()) {
            if (instruction.opcode != Opcode.CONST_STRING && instruction.opcode != Opcode.CONST_STRING_JUMBO) continue
            if (((instruction as ReferenceInstruction).reference as? StringReference)?.string != REACTORS_IMAGE_SIZE) continue
            loads++
            val name = (instruction as OneRegisterInstruction).registerA
            val put = code.getOrNull(index + 1) ?: continue
            val values = invokeRegisters(put).filter { it != name }
            if (name !in invokeRegisters(put) || values.size != 2) continue
            // The query's own register and the size: the size is the one a boxing just wrote.
            val site = values.firstNotNullOfOrNull { register -> boxedAt(code, index, register) } ?: continue
            if (site > 255) continue
            sites += ImageSizeSite(method, code.indexOfBoxing(index, site) + 1, site)
        }
    }
    if (sites.isEmpty()) refuse("no reaction list query boxes its pictures' size")
    if (sites.size != loads) refuse("${loads - sites.size} of $loads loads of $REACTORS_IMAGE_SIZE have another shape")
    return sites
}

/** [register] when its last write before [before] in [code] is a move-result-object of a call answering an Integer. */
private fun boxedAt(code: List<Instruction>, before: Int, register: Int): Int? =
    register.takeIf { code.indexOfBoxing(before, it) >= 0 }

/** The index of the move-result-object that boxed [register], when that's its last write before [before], else -1. */
private fun List<Instruction>.indexOfBoxing(before: Int, register: Int): Int {
    for (at in before - 1 downTo 1) {
        val instruction = this[at]
        if (instruction !is OneRegisterInstruction || instruction.registerA != register || !instruction.opcode.setsRegister()) continue
        if (instruction.opcode != Opcode.MOVE_RESULT_OBJECT) return -1
        val call = this[at - 1]
        return if ((call as? ReferenceInstruction)?.reference?.let { it as? MethodReference }?.returnType == BOXED_INT) at else -1
    }
    return -1
}

/** Whether any branch or switch in [method] lands on [index]. */
internal fun landsOn(method: Method, index: Int): Boolean {
    val code = method.implementation?.instructions?.toList() ?: return false
    val addresses = IntArray(code.size + 1)
    for ((i, instruction) in code.withIndex()) addresses[i + 1] = addresses[i] + instruction.codeUnits
    val target = addresses[index]
    return code.withIndex().any { (i, instruction) ->
        instruction is OffsetInstruction && instruction.opcode != Opcode.PACKED_SWITCH &&
            instruction.opcode != Opcode.SPARSE_SWITCH && instruction.opcode != Opcode.FILL_ARRAY_DATA &&
            addresses[i] + instruction.codeOffset == target
    }
}

/**
 * Hold a reaction list picture's hooks go in. Nameless, so Comment sheet options carries it and its
 * fixture tests run it on its own. Everything is found before anything changes, and a build where
 * something isn't found keeps its reaction lists stock, with a warning, instead of stopping Comment
 * sheet options.
 */
internal val reactorPicturePatch = patch {
    dependsOn(facebookExtensionPatch)

    execute {
        try {
            val list = classDefByOrNull(REACTORS_LIST) ?: refuse("$REACTORS_LIST isn't in this build")
            val shown = reactorsListShown(list)
            val methods = mutableListOf<Method>()
            classDefForEachReferencing(strings = listOf(REACTORS_IMAGE_SIZE)) { classDef ->
                if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
                methods += classDef.methods.filter { holdsString(it, REACTORS_IMAGE_SIZE) }
            }
            hookReactorPictures(shown, reactorsImageSizes(methods)) { type -> mutableClassDefBy(type) }
        } catch (failure: PatchException) {
            patchLog.warning("${failure.message}. Holding a picture on reaction lists does nothing in this build")
        }
    }
}

/** Puts the hooks into [shown] and each of [sizes], [mutable] reading the class to change. */
internal fun hookReactorPictures(shown: Method, sizes: List<ImageSizeSite>, mutable: (String) -> ClassDef) {
    sizes.forEach { if (landsOn(it.method, it.at)) refuse("a branch lands where ${it.method.name} would take the size") }
    // The fragment and its view are this and the first parameter, so two registers in a row.
    val list = mutable(shown.definingClass).methods.single { it.descriptor() == shown.descriptor() } as MutableMethod
    list.addInstructions(0, "invoke-static/range {p0 .. p1}, $LIST_SHOWN_CALL")
    // The last site of a method first, so the earlier indexes stay where they were.
    for (site in sizes.sortedByDescending { it.at }) {
        val method = mutable(site.method.definingClass).methods.single { it.descriptor() == site.method.descriptor() } as MutableMethod
        method.addInstructions(
            site.at,
            """
                invoke-static/range {v${site.register} .. v${site.register}}, $IMAGE_SIZE_CALL
                move-result-object v${site.register}
            """,
        )
    }
}
