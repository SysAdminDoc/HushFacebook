/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.seen

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.ads.affiliate.writesRegister
import app.morphe.patches.facebook.comments.options.reachableFrom
import app.morphe.patches.facebook.downloads.video.MENU
import app.morphe.patches.facebook.downloads.video.VIEW
import app.morphe.patches.facebook.downloads.video.callAfterMenuFill
import app.morphe.patches.facebook.downloads.video.postMenu
import app.morphe.patches.facebook.downloads.video.postMenuHelper
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.feed.hook.feedFilterHookPatch
import app.morphe.patches.facebook.media.resume.videoStartsPatch
import app.morphe.patches.facebook.misc.account.viewerAccountPatch
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.facebook.navigation.bottomtabbar.REELS_SHELF_TRACE
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

internal const val PATCH = "Hide seen posts"

/**
 * What the viewport logger names itself in its trace, a literal Redex keeps. The method it labels
 * is `persistSeenState`, and that name is kept too.
 */
internal const val SEEN_TRACE = "VPVDLOGGING.ViewportLoggingHandler.persistSeenState"

/** The method Facebook calls with a feed unit once it counts as seen. Its name is kept. */
internal const val SEEN_METHOD = "persistSeenState"

/** What the method reads the unit's id with, an interface method whose name is kept. */
internal const val CACHE_ID_READER = "getCacheId"

/** The trace of the runnable that times a post's view and is persistSeenState's one caller. */
internal const val DWELL_TRACE = "VPVDLOGGING.ViewportLoggingHandler.logFeedUnitDurationInternal"

internal const val SEEN_POSTS = "Lapp/morphe/extension/facebook/feed/SeenPosts;"
internal const val SEEN = "$SEEN_POSTS->seen(Ljava/lang/Object;)V"

/** The extension call that adds Mark as read to a post's menu once Facebook has filled it. */
internal const val ADD_MARK_AS_READ = "$SEEN_POSTS->addMenuRow(${MENU}${VIEW}Ljava/lang/Object;I)V"

/** The helper this patch adds to the class that builds every post menu, beside the other patches'. */
internal const val MARK_AS_READ_MENU_HELPER = "hushfacebookMarkAsReadMenuItem"

/**
 * Posts you've already scrolled past can stay out of the feed on later loads. Facebook's viewport
 * logger decides a post was seen: when a post leaves the screen, a runnable works out how long it
 * was on screen, and from 250 ms on it calls `ViewportLoggingHandler.persistSeenState(session,
 * feedUnit)`. That call is skipped on the News Feed itself (577 to 581 check the surface for
 * native_newsfeed, friendly_feed and the most recent tab first), so the hook can't sit inside
 * persistSeenState. It goes in the runnable, right after the dwell check passes and before the
 * surface check, and hands the extension the unit persistSeenState would get. The extension
 * remembers the unit's cache id. The feed guard drops a remembered post before Facebook adds it, so
 * the rule lives with the other feed rules. Reels in a group are checked individually when the
 * row builds its display list, since the guard only sees the whole row. A build that moved that row
 * keeps the rest of the patch. This patch brings the guard
 * ([feedFilterHookPatch]) itself, so picked alone it hides as well as remembers.
 */
@Suppress("unused")
val hideSeenPostsPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Hide seen posts",
    description = "Keeps posts you've already scrolled past out of the feed when it loads again, for 1, 3, 7, " +
        "30 or 90 days, so you see something new. The list stays on your phone. Starts off. Turn it on in Hushfacebook " +
        "settings > News feed.",
) {
    category("Feed")
    dependsOn(settingsPatch, feedFilterHookPatch, videoStartsPatch, viewerAccountPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        val gate = findDwellGate(findSeenMethod())
        try {
            findReelShelf().hook()
        } catch (moved: PatchException) {
            patchLog.warning("${moved.message}. Reels you've watched stay in Home's Reels row, and the rest of the patch goes on.")
        }
        mutableClassDefBy(gate.runner.definingClass).findMutableMethodOf(gate.runner).addInstructions(
            gate.index,
            // A range call takes any register, where a plain one only reaches v0 to v15.
            "invoke-static/range { v${gate.unitRegister} .. v${gate.unitRegister} }, $SEEN",
        )
        addMarkAsReadToPostMenu()
        enableStatus("seenPosts")
    }
}

/**
 * Mark as read in a post's three-dot menu (#790), added where Download any video adds its row
 * ([postMenu]). The extension asks the switch first. A build missing a part of the menu keeps its
 * menus as they were, with a warning, rather than failing the patch.
 */
internal fun addMarkAsReadToPostMenu() {
    try {
        val menu = postMenu()
        callAfterMenuFill(menu, postMenuHelper(menu, MARK_AS_READ_MENU_HELPER, ADD_MARK_AS_READ, emptyList()))
    } catch (failure: PatchException) {
        patchLog.warning("$PATCH: ${failure.message}. Mark as read in post menus does nothing in this build")
    } catch (failure: IllegalStateException) {
        // postMenu() checks what it reads with check(), which throws this.
        patchLog.warning("$PATCH: ${failure.message}. Mark as read in post menus does nothing in this build")
    }
}

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private const val ARRAY_LIST = "Ljava/util/ArrayList;"

/**
 * Whether the list [copy] makes goes straight into an immutable one. 591's Android 9 build adds a card to a
 * copy of its own that way, ahead of the display copy; the phone builds do it in a method the renderer calls.
 */
private fun madeImmutable(code: List<Instruction>, copy: Int): Boolean {
    val list = (code[copy + 1] as OneRegisterInstruction).registerA
    for (instruction in code.drop(copy + 2)) {
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (call?.definingClass == "Lcom/google/common/collect/ImmutableList;" && call.name == "copyOf" &&
            list in instruction.namedRegisters()) return true
        if (instruction is OffsetInstruction || !instruction.opcode.canContinue() || writesRegister(instruction, list)) return false
    }
    return false
}

/**
 * The Home Reels row: its [render] copies the cards for display into [cards] at [copy]. A card of
 * type [card] holds its video's ID behind [model], [story], [video] and [id], in that order.
 */
private class ReelShelf(
    val render: Method,
    val copy: Int,
    val cards: Int,
    val card: String,
    val model: FieldReference,
    val story: MethodReference,
    val video: MethodReference,
    val id: MethodReference,
)

/**
 * Home counts the reels against a minimum before it copies the cards for display. That copy is the
 * one to filter, so one watched reel doesn't take its remaining neighbors below the minimum, and a
 * later render after Pause can still see the original row. The same list feeds the cells and their
 * taps. Changes nothing.
 */
private fun findReelShelf(): ReelShelf {
    val owner = methodsHolding(REELS_SHELF_TRACE).singleOrNull()?.definingClass
        ?: refuse("expected one Home Reels shelf")
    val render = classDefBy(owner).methods.singleOrNull { it.name == "render" }
        ?: refuse("no unique renderer on the Home Reels shelf")
    val code = render.implementation!!.instructions.toList()
    val copy = code.indices.singleOrNull { index ->
        val instruction = code[index]
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
            call?.returnType == ARRAY_LIST && call.parameterTypes.singleOrNull()?.toString() == "Ljava/util/Collection;" &&
            code.getOrNull(index + 1)?.opcode == Opcode.MOVE_RESULT_OBJECT && !madeImmutable(code, index)
    } ?: refuse("expected one display copy of the Home Reels cards")
    val cards = (code[copy + 1] as OneRegisterInstruction).registerA

    // Take the video ID from the native tap handler. A card's cache ID belongs to its story.
    val click = methodsHolding("reelsIfuClickEvent").singleOrNull()?.takeIf { holdsString(it, "video_id") }
        ?: refuse("no unique Home Reels tap handler")
    val path = click.implementation!!.instructions.toList().windowed(8).singleOrNull { part ->
        val getId = (part.last() as? ReferenceInstruction)?.reference as? MethodReference
        getId?.name == "getId" && getId.returnType == "Ljava/lang/String;" && getId.parameterTypes.isEmpty() &&
            part[0].opcode == Opcode.IGET_OBJECT && part[1].opcode == Opcode.MOVE_OBJECT_FROM16 &&
            part[2].opcode == Opcode.INVOKE_INTERFACE_RANGE && part[3].opcode == Opcode.MOVE_RESULT_OBJECT &&
            part[4].opcode == Opcode.INVOKE_STATIC && part[5].opcode == Opcode.MOVE_RESULT_OBJECT &&
            part[6].opcode == Opcode.IF_EQZ && part[7].opcode == Opcode.INVOKE_INTERFACE
    } ?: refuse("the Home Reels video ID reader changed")
    val model = (path[0] as ReferenceInstruction).reference as FieldReference
    val story = (path[2] as ReferenceInstruction).reference as MethodReference
    val video = (path[4] as ReferenceInstruction).reference as MethodReference
    val id = (path[7] as ReferenceInstruction).reference as MethodReference
    val card = model.definingClass
    // The count runs before the copy, wherever the build wrote it down (589's Android 9 build puts its loop
    // at the method's end).
    val counted = code.indices.any { index ->
        code[index].opcode == Opcode.INSTANCE_OF &&
            ((code[index] as ReferenceInstruction).reference as TypeReference).type == card && copy in reachableFrom(render, index)
    }
    if (!counted || model.type != story.definingClass || story.parameterTypes.isNotEmpty() ||
        video.parameterTypes.singleOrNull()?.toString() != story.returnType || video.returnType != id.definingClass
    ) refuse("the tapped reel doesn't match the cards counted in the Home row")
    return ReelShelf(render, copy, cards, card, model, story, video, id)
}

private fun ReelShelf.hook() {
    val extension = mutableClassDefBy(SEEN_POSTS)
    val stub = extension.methods.single { it.name == "reelVideoId" }
    val reader = ImmutableMethod(
        SEEN_POSTS, stub.name, stub.parameters, stub.returnType, stub.accessFlags, null, null,
        MutableMethodImplementation(2),
    ).toMutable()
    reader.addInstructions(
        0,
        """
            instance-of v0, p0, $card
            if-eqz v0, :none
            check-cast p0, $card
            iget-object v0, p0, $model
            if-eqz v0, :none
            invoke-interface { v0 }, $story
            move-result-object v0
            if-eqz v0, :none
            invoke-static { v0 }, $video
            move-result-object v0
            if-eqz v0, :none
            invoke-interface { v0 }, $id
            move-result-object v0
            return-object v0
            :none
            const/4 v0, 0x0
            return-object v0
        """,
    )
    if (!extension.methods.remove(stub)) refuse("couldn't replace the reel ID stub")
    extension.methods.add(reader)
    mutableClassDefBy(render.definingClass).findMutableMethodOf(render).addInstructions(
        copy + 2,
        """
            invoke-static/range { v$cards .. v$cards }, $SEEN_POSTS->reelCards($ARRAY_LIST)$ARRAY_LIST
            move-result-object v$cards
        """,
    )
}

/**
 * Where the seen signal goes: the instruction [index] of [runner] that runs once the view lasted
 * long enough to count, with the feed unit in [unitRegister].
 */
internal class DwellGate(val runner: Method, val index: Int, val unitRegister: Int)

/**
 * The runnable's spot right after its own seen check: the last `cmp-long` and `if-ltz` before its
 * call to [seen], so the instruction after them runs only when the view lasted long enough, on
 * every surface. Refuses when that instruction is a branch target (a jump could skip the call) or
 * when anything between it and the call writes the unit's register. Changes nothing.
 */
internal fun findDwellGate(seen: Method): DwellGate {
    val runners = classDefByStrings(DWELL_TRACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
        .flatMap { classDef -> classDef.methods.filter { isDwellRunner(it, seen) } }
    val runner = runners.singleOrNull()
        ?: refuse("expected one run() loading \"$DWELL_TRACE\" and calling $SEEN_METHOD, found ${runners.size}")
    return dwellGateIn(runner, seen) ?: refuse("the dwell check before $SEEN_METHOD in ${runner.definingClass} changed")
}

/** Whether [method] is a `run()V` that calls [seen]. */
internal fun isDwellRunner(method: Method, seen: Method): Boolean =
    method.name == "run" && method.returnType == "V" && method.parameterTypes.isEmpty() &&
        callIndex(method.implementation?.instructions?.toList().orEmpty(), seen) >= 0

private fun callIndex(code: List<Instruction>, seen: Method): Int = code.indexOfFirst {
    val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
    it.opcode == Opcode.INVOKE_VIRTUAL && reference != null && reference.definingClass == seen.definingClass &&
        reference.name == seen.name && reference.parameterTypes.map(CharSequence::toString) == seen.parameterTypes.map(CharSequence::toString)
}

/** The gate in [runner] before its call to [seen], or null when the code isn't shaped as expected. */
internal fun dwellGateIn(runner: Method, seen: Method): DwellGate? {
    val code = runner.implementation?.instructions?.toList() ?: return null
    val call = callIndex(code, seen)
    if (call < 0) return null
    // this, the session and the feed unit.
    val invoke = code[call] as? FiveRegisterInstruction ?: return null
    if (invoke.registerCount != 3) return null
    val unit = invoke.registerE
    val check = (call - 1 downTo 1).firstOrNull { code[it].opcode == Opcode.IF_LTZ } ?: return null
    if (code[check - 1].opcode != Opcode.CMP_LONG) return null
    val index = check + 1
    if (index >= call) return null
    val written = (index until call).any { at ->
        val instruction = code[at]
        val target = (instruction as? OneRegisterInstruction)?.registerA
        target != null && instruction.opcode.setsRegister() &&
            (target == unit || (instruction.opcode.setsWideRegister() && target + 1 == unit))
    }
    if (written) return null
    val addresses = IntArray(code.size)
    for (at in 1 until code.size) addresses[at] = addresses[at - 1] + code[at - 1].codeUnits
    val targets = code.indices.mapNotNull { at -> (code[at] as? OffsetInstruction)?.let { addresses[at] + it.codeOffset } }
    if (addresses[index] in targets) return null
    return DwellGate(runner, index, unit)
}

/**
 * Whether [method] is the viewport logger's seen-state saver: an instance method of two parameters
 * that returns nothing, loads [SEEN_TRACE], and reads the unit's id through [CACHE_ID_READER].
 */
internal fun isSeenMethod(method: Method): Boolean =
    method.name == SEEN_METHOD && !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.size == 2 && holdsString(method, SEEN_TRACE) && readsCacheId(method)

private fun readsCacheId(method: Method): Boolean = method.implementation?.instructions?.any {
    val reference = (it as? ReferenceInstruction)?.reference as? MethodReference
    reference != null && reference.name == CACHE_ID_READER && reference.returnType == "Ljava/lang/String;" &&
        reference.parameterTypes.isEmpty()
} == true

/** The one method that saves the seen state. Changes nothing. */
internal fun findSeenMethod(): Method {
    val holders = classDefByStrings(SEEN_TRACE, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_CLASSES) }
    val methods = holders.flatMap { classDef -> classDef.methods.filter(::isSeenMethod) }
    return methods.singleOrNull()
        ?: refuse("expected one $SEEN_METHOD loading \"$SEEN_TRACE\" and reading $CACHE_ID_READER, found ${methods.size}")
}
