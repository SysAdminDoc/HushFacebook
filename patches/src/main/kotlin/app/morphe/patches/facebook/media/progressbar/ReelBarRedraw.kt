/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.media.progressbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/*
 * The Reels scrubber Facebook draws nothing for (#575, #715). The scrubber's render returns no
 * component while its reel's player has no video data, and it keeps a count only to be drawn again: an
 * effect that listens to the player raises it, behind a server switch and only with a player there.
 * Read from 591 (arm64 `LX/09Vo;->render`, 2026-12-21): after the video data ([reelVideoRead], v7) comes
 * a Litho `useState` of 0 (232, `LX/028J;->A00(scope, Function0)LX/028d;` into v24), whose value only
 * goes into the effect's list of keys (239 to 241, a `filled-new-array`), then `if-nez v7` over
 * `return-object` of null. 589's `LX/06jJ;->render` is the same with `if-eqz v2` onto its last return.
 * 590's `LX/06sD;->render` (read 2026-12-22) makes the state with the call `useState` leads to, which
 * takes the state's keys too (223, `LX/02L1;->A01(scope, Function0, Object[])LX/02NZ;` into v26), after
 * a `useRef` that answers no state, and loads a constant between the value and the list of keys.
 * So the render hands the extension that state right after it's made, by whether there's data, and the
 * extension raises the count itself once the reel shows with no scrubber. Nothing else keeps the state
 * of a draw that returned null, so it goes over with the render's Litho scope, whose context (591
 * `LX/027x;->CLd()`, 589 `LX/02J8;->CIA()`) names the screen it's kept for.
 */

internal const val REEL_BAR_REDRAW = "Lapp/morphe/extension/facebook/media/ReelBarRedraw;"
internal const val EMPTY_DRAW_IN = "$REEL_BAR_REDRAW->emptyDrawIn(Ljava/lang/Object;)V"
internal const val DRAWS_NOTHING = "$REEL_BAR_REDRAW->drawsNothing(Ljava/lang/Object;)V"
internal const val DRAWS_BAR = "$REEL_BAR_REDRAW->drawsBar(Ljava/lang/Object;)V"

/** The extension's stubs the patch fills: a draw's context, a read of its redraw count, and Litho's update of it. */
internal const val DRAWN_IN_STUB = "drawnIn"
internal const val DRAW_COUNT_STUB = "drawCount"
internal const val SET_DRAW_COUNT_STUB = "setDrawCount"

private const val FUNCTION0 = "Lkotlin/jvm/functions/Function0;"
private const val OBJECT = "Ljava/lang/Object;"
private const val OBJECTS = "[Ljava/lang/Object;"
private const val CONTEXT = "Landroid/content/Context;"

/**
 * The render's redraw count: its state is in register [state] from index [at] on, an instance of
 * [stateClass], whose method [write] takes a new value. [data] is the register of the video data the
 * render tests before it draws, and [scope] the one of its Litho scope, a [scopeClass] whose method
 * [context] answers the Android context it draws for.
 */
internal class ScrubberRedraw(
    val at: Int,
    val state: Int,
    val data: Int,
    val scope: Int,
    val stateClass: String,
    val write: String,
    val scopeClass: String,
    val context: String,
)

/**
 * Finds [ScrubberRedraw] in the render of [read]: the first static `(scope, Function0)` call, with or
 * without an `Object[]` of keys, past the video data's read that answers a state, a public class with `getValue()Object`, two `(Object)V`
 * updates and a `(Function1)V` one, whose value goes into a `filled-new-array` next. The data's own null
 * test has to come after it, on the register the read left, with nothing writing that register on the
 * way. The scope is the call's own first argument, whose class has to have one public `()Context`. Null
 * when any of that is missing.
 */
internal fun scrubberRedraw(read: ReelVideoRead, classDef: (String) -> ClassDef?): ScrubberRedraw? {
    val render = read.method
    val code = render.implementation?.instructions?.toList() ?: return null
    fun call(at: Int) = (code.getOrNull(at) as? ReferenceInstruction)?.reference as? MethodReference
    val jumpedTo = branchTargets(code)
    for (at in read.at + 1 until code.size - 1) {
        if (code[at].opcode != Opcode.INVOKE_STATIC && code[at].opcode != Opcode.INVOKE_STATIC_RANGE) continue
        val makes = call(at) ?: continue
        val takes = makes.parameterTypes.map(CharSequence::toString)
        if (takes.drop(1) != listOf(FUNCTION0) && takes.drop(1) != listOf(FUNCTION0, OBJECTS)) continue
        if (code[at + 1].opcode != Opcode.MOVE_RESULT_OBJECT) continue
        val state = classDef(makes.returnType) ?: continue
        val write = stateWrite(state) ?: continue
        val register = (code[at + 1] as OneRegisterInstruction).registerA
        val scope = receiver(code[at])?.takeIf { it != register } ?: return null
        val scopeClass = classDef(takes[0])?.takeIf { AccessFlags.PUBLIC.isSet(it.accessFlags) } ?: return null
        val context = scopeClass.virtualMethods.singleOrNull {
            it.parameterTypes.isEmpty() && it.returnType == CONTEXT && AccessFlags.PUBLIC.isSet(it.accessFlags)
        } ?: return null
        val value = (at + 2 until code.size).firstOrNull {
            call(it)?.let { ref -> ref.definingClass == state.type && ref.name == "getValue" } == true
        } ?: return null
        val kept = (code.getOrNull(value + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT_OBJECT } as? OneRegisterInstruction)?.registerA
        if (kept == null || receiver(code[value]) != register || !listed(code, value + 2, kept)) return null
        val test = (value until code.size).firstOrNull {
            (code[it].opcode == Opcode.IF_NEZ || code[it].opcode == Opcode.IF_EQZ) && (code[it] as OneRegisterInstruction).registerA == read.own
        } ?: return null
        val next = at + 2
        if (next in jumpedTo || render.writersReaching(next, read.own) != render.writersReaching(test, read.own)) return null
        if (render.writersReaching(next, read.own).none { it == read.at }) return null
        return ScrubberRedraw(next, register, read.own, scope, state.type, write, scopeClass.type, context.name)
    }
    return null
}

/** The register of [call]'s first argument, the instance for an instance call. */
private fun receiver(call: Instruction): Int? = when (call) {
    is FiveRegisterInstruction -> call.registerC
    is RegisterRangeInstruction -> call.startRegister
    else -> null
}

/** Whether [register] goes into a new array at [from] in [code], or right past the constants loaded there into other registers. */
private fun listed(code: List<Instruction>, from: Int, register: Int): Boolean {
    val instruction = code.drop(from).firstOrNull {
        it !is NarrowLiteralInstruction || (it as? OneRegisterInstruction)?.registerA.let { set -> set == null || set == register }
    }
    return when (instruction?.opcode) {
        Opcode.FILLED_NEW_ARRAY -> (instruction as FiveRegisterInstruction).let {
            register in listOf(it.registerC, it.registerD, it.registerE, it.registerF, it.registerG).take(it.registerCount)
        }
        Opcode.FILLED_NEW_ARRAY_RANGE -> (instruction as RegisterRangeInstruction).let {
            register in it.startRegister until it.startRegister + it.registerCount
        }
        else -> false
    }
}

/**
 * The name of the update that gives a Litho state a new value, or null when [state] isn't one the
 * extension can reach. There are two, Litho's async one and its sync one, alike but for the method of
 * the tree's updater they end in. Both draw the component again. The one whose updater method sorts
 * first is taken, the async one on 589 and 591, which is what Facebook's own effect uses.
 */
private fun stateWrite(state: ClassDef): String? {
    if (!AccessFlags.PUBLIC.isSet(state.accessFlags) || AccessFlags.INTERFACE.isSet(state.accessFlags)) return null
    fun takes(method: Method, type: String) = !AccessFlags.STATIC.isSet(method.accessFlags) && AccessFlags.PUBLIC.isSet(method.accessFlags) &&
        !AccessFlags.CONSTRUCTOR.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(type)
    if (state.methods.none { it.name == "getValue" && it.parameterTypes.isEmpty() && it.returnType == OBJECT && AccessFlags.PUBLIC.isSet(it.accessFlags) }) return null
    if (state.methods.none { takes(it, FUNCTION1) }) return null
    val writes = state.methods.filter { takes(it, OBJECT) }.takeIf { it.size == 2 } ?: return null
    fun updater(method: Method) = method.implementation?.instructions?.mapNotNull { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? MethodReference)
            ?.takeIf { instruction.opcode == Opcode.INVOKE_INTERFACE && it.returnType == "V" }?.name
    }?.singleOrNull()
    return writes.minByOrNull { updater(it) ?: return null }?.name
}

/** In the render, right after its redraw count's state is made: hands it to the extension, by whether there's video data to draw. */
internal fun MutableMethod.reportsScrubberDraw(redraw: ScrubberRedraw) {
    addInstructions(
        redraw.at,
        """
            if-eqz v${redraw.data}, :empty
            invoke-static/range { v${redraw.state} .. v${redraw.state} }, $DRAWS_BAR
            goto :drawn
            :empty
            invoke-static/range { v${redraw.scope} .. v${redraw.scope} }, $EMPTY_DRAW_IN
            invoke-static/range { v${redraw.state} .. v${redraw.state} }, $DRAWS_NOTHING
        """,
        ExternalLabel("drawn", getInstruction(redraw.at)),
    )
}

/** Fills the extension's three stubs with calls on [redraw]'s scope and state. False, with nothing changed, when one isn't there. */
internal fun fillDrawCount(redraw: ScrubberRedraw): Boolean {
    val methods = mutableClassDefBy(REEL_BAR_REDRAW).methods
    val drawnIn = methods.singleOrNull {
        it.name == DRAWN_IN_STUB && it.returnType == CONTEXT && it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT)
    } ?: return false
    val reads = methods.singleOrNull {
        it.name == DRAW_COUNT_STUB && it.returnType == OBJECT && it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT)
    } ?: return false
    val writes = methods.singleOrNull {
        it.name == SET_DRAW_COUNT_STUB && it.returnType == "V" && it.parameterTypes.map(CharSequence::toString) == listOf(OBJECT, OBJECT)
    } ?: return false
    drawnIn.addInstructions(
        0,
        """
            check-cast p0, ${redraw.scopeClass}
            invoke-virtual { p0 }, ${redraw.scopeClass}->${redraw.context}()$CONTEXT
            move-result-object p0
            return-object p0
        """,
    )
    reads.addInstructions(
        0,
        """
            check-cast p0, ${redraw.stateClass}
            invoke-virtual { p0 }, ${redraw.stateClass}->getValue()$OBJECT
            move-result-object p0
            return-object p0
        """,
    )
    writes.addInstructions(
        0,
        """
            check-cast p0, ${redraw.stateClass}
            invoke-virtual { p0, p1 }, ${redraw.stateClass}->${redraw.write}($OBJECT)V
        """,
    )
    return true
}
