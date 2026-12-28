/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.profile

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.confirm.methodsHolding
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Add friend and Follow on people in search results (#778). Read from 591 and 589 arm64,
 * 2026-12-25; the obfuscated names here are for reviewers, the code never writes one down.
 *
 * 591 draws a person in search results with a row of its own (LX/0w6c's render), not with Bloks, so
 * the child walk ProfileButtons feeds never sees its button. The row takes the first action the
 * server lists for the person and builds one button for it, each kind under a test tag Facebook
 * keeps as a string:
 * - the friend action by friendship status: "add_button" for CAN_REQUEST, Add friend;
 *   "cta-user-add-friend-are-friends" for ARE_FRIENDS, and two more buttons for a request either way;
 * - the follow action: "cta-user-can-follow" for CAN_SUBSCRIBE, Follow, and "cta-user-is-following"
 *   for IS_SUBSCRIBED, Following;
 * - a group's, an event's and the rest, each under a "cta-" tag of its own.
 * Every kind's button lands in the one register all of them merge into, null when there is none,
 * and the row then draws no button (it tests that register before reading the button). So the hook
 * goes right after the Add friend button and each follow button are built, and answers null while
 * that button's switch is on. A merge point the other kinds jump to keeps its label on Facebook's
 * own instruction, so only the hooked kind passes through the hook.
 *
 * 589 has no such row: its People results come as native templates (LX/0Cz8, which names
 * SearchResultsNativeTemplateBackgroundParser), so none of this is in it and the patch says so.
 * 591 draws some people that way too; SearchTemplateButtons reaches those.
 */

internal const val SEARCH_ADD_FRIEND_TAG = "add_button"
internal const val SEARCH_CAN_FOLLOW_TAG = "cta-user-can-follow"
internal const val SEARCH_IS_FOLLOWING_TAG = "cta-user-is-following"

internal const val SEARCH_ADD_FRIEND = "$PROFILE_BUTTONS->searchAddFriend(Ljava/lang/Object;)Ljava/lang/Object;"
internal const val SEARCH_FOLLOW = "$PROFILE_BUTTONS->searchFollow(Ljava/lang/Object;)Ljava/lang/Object;"

/** Each tag the row builds a button under that a switch hides, with the hook that asks about it. */
internal val SEARCH_ROW_HOOKS = listOf(
    SEARCH_ADD_FRIEND_TAG to SEARCH_ADD_FRIEND,
    SEARCH_CAN_FOLLOW_TAG to SEARCH_FOLLOW,
    SEARCH_IS_FOLLOWING_TAG to SEARCH_FOLLOW,
)

private const val STRING = "Ljava/lang/String;"

/** Where a button is built after its tag: the index the hook goes in at and the register holding the button. */
internal class BuiltButton(val at: Int, val register: Int)

private fun Method.code(): List<Instruction> = readOnly().implementation?.instructions?.toList().orEmpty()

/** The indexes in [code] that load [tag]. */
private fun loads(code: List<Instruction>, tag: String): List<Int> = code.indices.filter { at ->
    val instruction = code[at]
    (instruction.opcode == Opcode.CONST_STRING || instruction.opcode == Opcode.CONST_STRING_JUMBO) &&
        ((instruction as ReferenceInstruction).reference as StringReference).string == tag
}

/** Whether [instruction] ends the straight run after a tag: a jump, a branch, a switch, a return or a throw. */
private fun endsRun(instruction: Instruction) = instruction is OffsetInstruction || !instruction.opcode.canContinue()

private fun isStaticCall(instruction: Instruction) =
    instruction.opcode == Opcode.INVOKE_STATIC || instruction.opcode == Opcode.INVOKE_STATIC_RANGE

/**
 * The type of the buttons [row] builds: what the static call right after the one load of
 * [SEARCH_CAN_FOLLOW_TAG] answers, handed the tag and its answer taken by the next instruction
 * (591: the row's own static (String, String, Function1, boolean) builder). Null when the row
 * doesn't build Follow that way.
 */
internal fun searchRowButtonType(row: Method): String? {
    val code = row.code()
    val load = loads(code, SEARCH_CAN_FOLLOW_TAG).singleOrNull() ?: return null
    val tag = (code[load] as OneRegisterInstruction).registerA
    for (at in load + 1 until code.size) {
        val instruction = code[at]
        if (isStaticCall(instruction)) {
            val answer = ((instruction as ReferenceInstruction).reference as MethodReference).returnType
            if (tag !in instruction.namedRegisters() || code.getOrNull(at + 1)?.opcode != Opcode.MOVE_RESULT_OBJECT) return null
            return answer.takeIf { it.startsWith("L") && it != STRING }
        }
        if (endsRun(instruction)) return null
    }
    return null
}

/**
 * The [button] [row] builds right after its one load of [tag]: the first static call answering
 * [button] whose answer the next instruction takes, or the first constructor of [button]. Null when
 * the tag isn't loaded exactly once, or a jump, a branch, a return or a throw comes first.
 */
internal fun buttonBuiltAfter(row: Method, tag: String, button: String): BuiltButton? {
    val code = row.code()
    val load = loads(code, tag).singleOrNull() ?: return null
    for (at in load + 1 until code.size) {
        val instruction = code[at]
        val reference = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        if (reference != null && isStaticCall(instruction) && reference.returnType == button) {
            val result = code.getOrNull(at + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } ?: return null
            return BuiltButton(at + 2, (result as OneRegisterInstruction).registerA)
        }
        if (reference != null && (instruction.opcode == Opcode.INVOKE_DIRECT || instruction.opcode == Opcode.INVOKE_DIRECT_RANGE) &&
            reference.definingClass == button && reference.name == "<init>"
        ) {
            return BuiltButton(at + 1, instruction.namedRegisters().first())
        }
        if (endsRun(instruction)) return null
    }
    return null
}

/**
 * Hands the button [built] holds to [hook] and keeps the answer, cast back to [button] so the row
 * reads it as its own type. A null passes the cast.
 */
internal fun MutableMethod.askAboutButton(built: BuiltButton, hook: String, button: String) {
    val register = built.register
    addInstructions(
        built.at,
        """
            invoke-static/range { v$register .. v$register }, $hook
            move-result-object v$register
            check-cast v$register, $button
        """,
    )
}

/**
 * Finds the row search results draw a person with and has its Add friend and follow buttons asked
 * about. Refuses unless the row and each of the three buttons are found.
 */
internal fun hideSearchRowButtons() {
    val rows = methodsHolding(SEARCH_CAN_FOLLOW_TAG)
    val row = rows.singleOrNull() ?: throw PatchException(
        "$PROFILE_NOTES_PATCH: expected one method naming \"$SEARCH_CAN_FOLLOW_TAG\", found ${rows.size}",
    )
    val button = searchRowButtonType(row) ?: throw PatchException(
        "$PROFILE_NOTES_PATCH: ${row.definingClass}->${row.name} doesn't build its Follow button with a static call handed the tag",
    )
    val hooks = SEARCH_ROW_HOOKS.map { (tag, hook) ->
        val built = buttonBuiltAfter(row, tag, button) ?: throw PatchException(
            "$PROFILE_NOTES_PATCH: ${row.definingClass}->${row.name} builds no $button right after \"$tag\"",
        )
        built to hook
    }
    val method = mutableClassDefBy(row.definingClass).findMutableMethodOf(row)
    hooks.sortedByDescending { it.first.at }.forEach { (built, hook) -> method.askAboutButton(built, hook, button) }
}
