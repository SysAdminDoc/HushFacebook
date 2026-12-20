/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.postmenu

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.downloads.story.STORY_VIEWER_MORE_MENU
import app.morphe.patches.facebook.feed.methodsHolding
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_COPY
import app.morphe.patches.facebook.misc.upsells.IMMUTABLE_LIST
import app.morphe.patches.facebook.misc.upsells.definesImmutableCopy
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * A story's 3-dot menu (#475), read from 589 and 590 (both ABIs) on 2026-12-12. The obfuscated
 * names here are for reviewers; the code finds each by a kept name or by shape.
 *
 * The story viewer's More button callback keeps its name. One static method of it builds the menu
 * and logs "more_button_clicked" (590 A0A, 589 A09). Its items go into an ImmutableList.Builder,
 * the builder becomes an ImmutableList through a static Guava helper Redex renames (590 01BR.A0T,
 * 589 038t.A03 and 0Amo.A0b) or through build(), and every way the method takes ends with that list
 * in one register at one instruction (590 index 657, 589 index 904, v13 on both): a goto lands
 * there from one branch, the last builder falls through into it, and the menu's shortcut paths
 * branch onto it. From there the list becomes the menu's rows. Each item is one class (590 0YFs,
 * 589 0cNq) with exactly one icon enum field and one int field, and the two together name the row.
 *
 * A sub-list the method builds and adds to another builder (590 index 3880) also has two writers
 * that answer lists and lands on a branch, but the instruction there reads the list. The meet never
 * reads it, so that's what tells them apart.
 *
 * At the meet, the list goes through the extension, which leaves out the rows picked in 3-dot menu
 * items to hide, and back through ImmutableList.copyOf on its own register, so the code after it
 * sees the type it always did. The code goes in at the meet's control flow label, so every branch
 * onto it runs it too.
 */

/** The string the story menu's builder logs, once, when its More button is tapped. */
private const val MORE_BUTTON_CLICKED = "more_button_clicked"

private const val IMMUTABLE_LIST_BUILDER = "Lcom/google/common/collect/ImmutableList\$Builder;"

internal const val POST_MENU_STORY_ROWS = "$POST_MENU_ITEMS->storyRows(Ljava/util/List;)Ljava/util/List;"

/** The instruction at [index] where every path of the story menu's builder has its item list in [register]. */
internal data class StoryMenuMeet(val index: Int, val register: Int)

/** What [findStoryMenu] found: the builder, ready to change, and its meet. */
internal class StoryMenu(val builder: MutableMethod, val meet: StoryMenuMeet)

private fun refuseStoryMenu(detail: String): Nothing = throw PatchException("Story menu: $detail")

private fun Instruction.methodCalled() = (this as? ReferenceInstruction)?.reference as? MethodReference

/** Whether [instruction] makes an ImmutableList out of a Builder through a static helper. */
private fun buildsList(instruction: Instruction): Boolean {
    val call = instruction.methodCalled() ?: return false
    return (instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE) &&
        call.returnType == IMMUTABLE_LIST &&
        call.parameterTypes.map(CharSequence::toString) == listOf(IMMUTABLE_LIST_BUILDER)
}

/** Whether the instruction at [index] keeps the answer of a call that answers an ImmutableList. */
private fun keepsList(code: List<Instruction>, index: Int): Boolean =
    index >= 1 && code[index].opcode == Opcode.MOVE_RESULT_OBJECT && code[index - 1].methodCalled()?.returnType == IMMUTABLE_LIST

/** Whether a try block covers the instruction at [index], so a handler could see what the hook leaves in a register. */
private fun insideTry(method: Method, index: Int): Boolean {
    val implementation = method.implementation ?: return false
    val address = implementation.instructions.take(index).sumOf { it.codeUnits }
    return implementation.tryBlocks.any { address >= it.startCodeAddress && address < it.startCodeAddress + it.codeUnitCount }
}

/**
 * Every instruction of [builder] where its paths meet with an ImmutableList in one register: a
 * branch lands on it, the instructions before it make a list from a builder and keep it, every
 * write of that register that can reach it keeps a call's ImmutableList, it doesn't read the list
 * itself, and no try block covers it. The story menu's builder has one.
 */
internal fun storyMenuMeets(builder: Method): List<StoryMenuMeet> {
    val code = builder.implementation?.instructions?.toList() ?: return emptyList()
    val landings = branchTargets(code)
    return (2 until code.size).mapNotNull { index ->
        if (index !in landings || !buildsList(code[index - 2]) || code[index - 1].opcode != Opcode.MOVE_RESULT_OBJECT) {
            return@mapNotNull null
        }
        val register = (code[index - 1] as OneRegisterInstruction).registerA
        if (register in code[index].namedRegisters() || insideTry(builder, index)) return@mapNotNull null
        val writers = builder.writersReaching(index, register)
        if (writers.size < 2 || writers.any { !keepsList(code, it) }) return@mapNotNull null
        StoryMenuMeet(index, register)
    }
}

/**
 * The story menu's builder and its meet, read from the class as it is now, so a patch that changed
 * the builder first moves nothing under the hook.
 */
internal fun findStoryMenu(): StoryMenu {
    val menu = classDefByOrNull(STORY_VIEWER_MORE_MENU) ?: refuseStoryMenu("this Facebook build has no $STORY_VIEWER_MORE_MENU")
    val immutableList = classDefByOrNull(IMMUTABLE_LIST)
    if (immutableList == null || !definesImmutableCopy(immutableList)) {
        refuseStoryMenu("this Facebook build's ImmutableList has no copyOf(Collection)")
    }
    val builders = methodsHolding(menu, MORE_BUTTON_CLICKED)
    if (builders.size != 1) refuseStoryMenu("expected 1 menu builder logging $MORE_BUTTON_CLICKED, found ${builders.size}")
    val builder = mutableClassDefBy(STORY_VIEWER_MORE_MENU).findMutableMethodOf(builders.single())
    val meets = storyMenuMeets(builder)
    if (meets.size != 1) {
        refuseStoryMenu("expected 1 place where every path of ${builder.name} has its item list, found ${meets.size}: " +
            meets.joinToString { "${it.index} v${it.register}" })
    }
    return StoryMenu(builder, meets.single())
}

/** At the meet, the item list goes through the extension and back through copyOf on its own register. */
internal fun hookStoryMenu(menu: StoryMenu) {
    val list = menu.meet.register
    menu.builder.addInstructionsAtControlFlowLabel(
        menu.meet.index,
        """
            invoke-static/range { v$list .. v$list }, $POST_MENU_STORY_ROWS
            move-result-object v$list
            invoke-static/range { v$list .. v$list }, $IMMUTABLE_COPY
            move-result-object v$list
        """,
    )
}
