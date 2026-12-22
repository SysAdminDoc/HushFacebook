/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels.order

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val SORT_BUTTONS = "Newest reels first (profile reels sort buttons)"

/** The kept name of the section a profile's or a Page's Reels tab is built from. */
internal const val PROFILE_TAB_OUTER_SECTION = "FbReelsProfileTabSection"

/**
 * The MobileConfig parameter that says whether a profile's Reels tab shows its sort buttons
 * (DEFAULT, BY_LIKES_DESC and CHRONOLOGICAL, logged as reels_tab_sort_chip). Read once as the tab's
 * section is built and kept in the tree with Litho's cache. Its id moves with every build, so there's
 * one per declared build: 589's, then 591's, which reads it in the same place (arm64 `LX/0ELz;->A0m`,
 * read 2026-12-21). Only declared builds' ids belong here, since a newer build can hand a dropped
 * build's id to another setting.
 */
internal val SORT_BUTTONS_CONFIGS = setOf(0x10109fd000062cfL, 0x10109e6000064f9L)

private const val BOOLEAN = "Ljava/lang/Boolean;"
private const val BOOLEAN_VALUE = "$BOOLEAN->booleanValue()Z"
private const val BUTTONS_HOOK = "$EXTENSION_PACKAGE/reels/ProfileReelsButtons;->shown(Z)Z"

/** The most instructions from the parameter's id to the unboxing that takes its answer. */
private const val READ_SPAN = 8

/** Where the tab's section unboxes the parameter's answer: its method, the move-result and its register. */
internal class SortButtonsRead(val method: Method, val resultIndex: Int, val register: Int)

/**
 * The unboxing of the answer to one of [SORT_BUTTONS_CONFIGS] in [method]: after the id loads, the call that
 * reads it and returns a Boolean, then within a few instructions `Boolean.booleanValue()` on that
 * register and the move-result that takes it. A cached answer joins at the unboxing, so the hook
 * there sees both a fresh read and a cached one.
 */
internal fun sortButtonsReads(method: Method): List<SortButtonsRead> {
    val code = method.implementation?.instructions?.toList() ?: return emptyList()
    return code.indices.mapNotNull { index ->
        if ((code[index] as? WideLiteralInstruction)?.wideLiteral !in SORT_BUTTONS_CONFIGS) return@mapNotNull null
        val end = minOf(index + READ_SPAN, code.size - 1)
        val call = (index + 1..end).firstOrNull {
            ((code[it] as? ReferenceInstruction)?.reference as? MethodReference)?.returnType == BOOLEAN
        } ?: return@mapNotNull null
        val boxed = code.getOrNull(call + 1)
        if (boxed?.opcode != Opcode.MOVE_RESULT_OBJECT) return@mapNotNull null
        val register = (boxed as OneRegisterInstruction).registerA
        val unbox = (call + 2..end).firstOrNull {
            val instruction = code[it]
            instruction.opcode == Opcode.INVOKE_VIRTUAL &&
                (instruction as ReferenceInstruction).reference.toString() == BOOLEAN_VALUE &&
                (instruction as FiveRegisterInstruction).registerC == register
        } ?: return@mapNotNull null
        val result = code.getOrNull(unbox + 1)
        if (result?.opcode != Opcode.MOVE_RESULT) return@mapNotNull null
        SortButtonsRead(method, unbox + 1, (result as OneRegisterInstruction).registerA)
    }
}

/**
 * The one read of [SORT_BUTTONS_CONFIGS] in the class that loads [PROFILE_TAB_OUTER_SECTION].
 * Refuses unless there's one such class and one such read. Changes nothing.
 */
internal fun findSortButtonsRead(): SortButtonsRead {
    val sections = classDefByStrings(PROFILE_TAB_OUTER_SECTION, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .filter { owner -> owner.methods.any { holdsString(it, PROFILE_TAB_OUTER_SECTION) } }
        .distinctBy { it.type }
    val section = sections.singleOrNull()
        ?: throw PatchException("$SORT_BUTTONS: expected one class loading \"$PROFILE_TAB_OUTER_SECTION\", found ${sections.size}")
    val reads = section.methods.flatMap(::sortButtonsReads)
    return reads.singleOrNull() ?: throw PatchException(
        "$SORT_BUTTONS: ${section.type} unboxes parameter ${SORT_BUTTONS_CONFIGS.joinToString(" or ") { "0x%x".format(it) }} ${reads.size} times, expected once",
    )
}

/** The tab's answer goes through the extension right after it's unboxed, and its answer is what the tab uses. */
internal fun hookSortButtonsRead(read: SortButtonsRead) {
    val method = mutableClassDefBy(read.method.definingClass).findMutableMethodOf(read.method)
    method.addInstructions(
        read.resultIndex + 1,
        """
            invoke-static/range { v${read.register} .. v${read.register} }, $BUTTONS_HOOK
            move-result v${read.register}
        """,
    )
}

/**
 * Facebook's own sort buttons on a profile's Reels tab (#232), for [newestReelsFirstPatch]'s
 * `Sort buttons on profile Reels` switch. The tab's section reads a server setting into the tree
 * prop that decides whether the button row is drawn, and the extension answers that read. The row's
 * own state flag needs nothing: the tab sets it the first time it shows with the prop true, as it
 * does where Facebook turned the buttons on. A build without the read keeps the rest of the patch
 * and only warns.
 */
internal val profileReelsButtonsPatch = patch {
    dependsOn(facebookExtensionPatch)

    execute {
        try {
            hookSortButtonsRead(findSortButtonsRead())
        } catch (exception: PatchException) {
            patchLog.warning("${exception.message}, so a profile's Reels tab keeps Facebook's buttons as they are.")
        }
    }
}
