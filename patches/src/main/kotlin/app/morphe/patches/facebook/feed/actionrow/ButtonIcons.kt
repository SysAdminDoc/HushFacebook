/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.actionrow

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.methodsNaming
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.search.branchTarget
import app.morphe.util.RegisterLiveness
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import app.morphe.util.readsAfter
import app.morphe.util.writersReaching
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Buttons under a post that show their words without their icons (#778). Read from 591 and 589
 * arm64, 2026-12-25; the obfuscated names here are for reviewers, the code never writes one down.
 *
 * Two bars draw the row under a post, both naming themselves "FeedUFIButtonBarComponent". The one
 * with counts (591 LX/03rM;) keeps every icon and drops the words that don't fit. The classic one
 * (591 LX/057q;, 589 LX/04v4;) asks a picker, one case of a shared lambda (591 LX/06Y4; case 5,
 * 589 LX/06qu; case 11), for its layout: an object of an abstract class (591 LX/04Mz;, 589
 * LX/04PA;) built with an icon flag and a words flag. The picker tries icons and words, then the
 * words alone, then the icons alone. With five buttons on a narrow phone (Save and Download added)
 * the words alone fit, so the row loses its icons. That try is the picker's one layout built with
 * no icon and words, behind a compare (if-ge) of the words' width against the room that goes to an
 * icons-only layout when they don't fit. Right before the compare the extension gets both numbers
 * and, while the switch is on, answers a width of at least the room, so the picker goes on to icons
 * only. The layout class is shared by buttons all over the app, so the bar's own picker is the one
 * changed, not the class.
 *
 * Icons only on post buttons skips the tries: every layout of the picker is made with one style
 * object, built before the first try, and the icons-only layout takes nothing else. So right after
 * that style's constructor the extension is asked, and a yes goes straight to the icons-only layout.
 * The bar with counts asks the same through its label candidates (SaveCount.kt).
 */

internal const val POST_BUTTON_ICONS = "$EXTENSION_PACKAGE/feed/PostButtonIcons;"
internal const val WORDS_WIDTH = "$POST_BUTTON_ICONS->wordsWidth(II)I"
internal const val ICONS_ONLY = "$POST_BUTTON_ICONS->iconsOnly()Z"

/** What both bars under a post name themselves. */
internal const val BUTTON_BAR = "FeedUFIButtonBarComponent"

/** In [picker], the compare at [guard] of the words' width in [width] against the room in [room]. */
internal class WordsOnlyGuard(val picker: Method, val guard: Int, val width: Int, val room: Int)

/** In a picker, the first instruction after its layouts' style is made, [at], with [free] unread there, and [icons], where its icons-only layout starts. */
internal class IconsOnlyJump(val at: Int, val free: Int, val icons: Int)

/** The constructor of a layout class: abstract, its one constructor taking two things, then the icon flag and the words flag. */
private fun layoutInit(classDef: ClassDef): Method? {
    if (!AccessFlags.ABSTRACT.isSet(classDef.accessFlags)) return null
    val init = classDef.methods.singleOrNull { it.name == "<init>" } ?: return null
    val parameters = init.parameterTypes.map(CharSequence::toString)
    return init.takeIf { parameters.size == 4 && parameters.takeLast(2) == listOf("Z", "Z") }
}

/**
 * The [WordsOnlyGuard]s of [bar], a method naming [BUTTON_BAR]: where it casts what a call handed a
 * new lambda answers to a layout class, the guard of that lambda's words-only layout. [classOf]
 * looks a class up.
 */
internal fun wordsOnlyGuards(bar: Method, classOf: (String) -> ClassDef?): List<WordsOnlyGuard> {
    val code = bar.code()
    return code.indices.mapNotNull { at ->
        if (at < 3 || code[at].opcode != Opcode.CHECK_CAST || code[at - 1].opcode != Opcode.MOVE_RESULT_OBJECT) return@mapNotNull null
        val layout = code[at].typeName()?.let(classOf)?.let(::layoutInit) ?: return@mapNotNull null
        val handed = code[at - 2].namedRegisters()
        val picker = (at - 3 downTo maxOf(0, at - 12)).firstNotNullOfOrNull { back ->
            val made = code[back]
            if (made.opcode != Opcode.NEW_INSTANCE || (made as OneRegisterInstruction).registerA !in handed) return@firstNotNullOfOrNull null
            classOf(made.typeName()!!)?.methods?.firstOrNull {
                it.name == "invoke" && it.parameterTypes.isEmpty() && it.returnType == OBJECT && it.implementation != null
            }
        } ?: return@mapNotNull null
        pickerGuard(picker, layout)
    }
}

/**
 * In [picker], the compare guarding its one layout made by [layout] with no icon and words: the
 * last branch before it, an if-ge whose target makes an icons-only layout first, with the words'
 * width read nowhere past it. Null when the picker has no such layout.
 */
private fun pickerGuard(picker: Method, layout: Method): WordsOnlyGuard? {
    val code = picker.code()
    val wanted = layout.parameterTypes.map(CharSequence::toString)
    fun flags(at: Int): Pair<Int?, Int?>? {
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference ?: return null
        if (code[at].opcode != Opcode.INVOKE_DIRECT && code[at].opcode != Opcode.INVOKE_DIRECT_RANGE) return null
        if (call.name != "<init>" || call.definingClass != layout.definingClass || call.parameters() != wanted) return null
        val registers = code[at].namedRegisters()
        fun literal(register: Int): Int? {
            val writer = picker.writersReaching(at, register).singleOrNull()?.takeIf { it >= 0 } ?: return null
            return (code[writer] as? NarrowLiteralInstruction)?.takeIf { code[writer].opcode == Opcode.CONST_4 }?.narrowLiteral
        }
        return literal(registers[registers.size - 2]) to literal(registers.last())
    }
    val layouts = code.indices.mapNotNull { at -> flags(at)?.let { at to it } }
    val wordsOnly = layouts.singleOrNull { it.second == (0 to 1) }?.first ?: return null
    val guard = (wordsOnly - 1 downTo 0).firstOrNull { code[it] is OffsetInstruction } ?: return null
    if (code[guard].opcode != Opcode.IF_GE) return null
    if ((guard + 1 until wordsOnly).any { code[it].opcode.name.startsWith("RETURN") || code[it].opcode == Opcode.THROW }) return null
    val target = branchTarget(code, guard) ?: return null
    if (layouts.firstOrNull { it.first >= target }?.second != (1 to 0)) return null
    val compare = code[guard] as TwoRegisterInstruction
    if (compare.registerA == compare.registerB || compare.registerA > 15 || compare.registerB > 15) return null
    if (picker.readsAfter(guard, compare.registerA).isNotEmpty()) return null
    return WordsOnlyGuard(picker, guard, compare.registerA, compare.registerB)
}

/**
 * Where [guard]'s picker can go straight to its icons-only layout: right after the constructor of the
 * one object that layout still needs, with no branch between the object's making and there. Null when
 * the layout needs anything else.
 */
internal fun iconsOnlyJump(guard: WordsOnlyGuard): IconsOnlyJump? {
    val picker = guard.picker
    val code = picker.code()
    val icons = branchTarget(code, guard.guard) ?: return null
    val liveness = RegisterLiveness.of(picker)
    val style = liveness.liveInto(icons).singleOrNull() ?: return null
    val made = picker.writersReaching(icons, style).singleOrNull()?.takeIf { it >= 0 } ?: return null
    if (code[made].opcode != Opcode.NEW_INSTANCE) return null
    val type = code[made].typeName()
    val init = (made + 1 until guard.guard).firstOrNull { at ->
        val call = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
        call?.name == "<init>" && call.definingClass == type
    } ?: return null
    if ((made..init).any { code[it] is OffsetInstruction }) return null
    val at = init + 1
    val taken = liveness.liveInto(at) + style
    val free = (0 until minOf(picker.implementation!!.registerCount, 256)).firstOrNull { it !in taken } ?: return null
    return IconsOnlyJump(at, free, icons)
}

/** Puts both questions into [guard]'s picker: the words' width at the compare and, at [jump], whether to go straight to icons. */
internal fun MutableMethod.askAboutIcons(guard: WordsOnlyGuard, jump: IconsOnlyJump?) {
    // The jump's index is the stock code's, so its instruction is taken before the code grows.
    val icons = jump?.let { ExternalLabel("icons", getInstruction(it.icons)) }
    askWordsWidth(guard)
    if (jump == null || icons == null) return
    addInstructionsAtControlFlowLabel(
        jump.at,
        """
            invoke-static { }, $ICONS_ONLY
            move-result v${jump.free}
            if-nez v${jump.free}, :icons
        """,
        icons,
    )
}

/** Right before [guard]'s compare, the words' width goes through the extension and comes back to its register. */
internal fun MutableMethod.askWordsWidth(guard: WordsOnlyGuard) = addInstructionsAtControlFlowLabel(
    guard.guard,
    """
        invoke-static { v${guard.width}, v${guard.room} }, $WORDS_WIDTH
        move-result v${guard.width}
    """,
)

/**
 * The classic bar's picker asks the extension before it settles on words alone. A build where no
 * bar has such a picker keeps the rest of the patch, with a warning saying the switch does nothing.
 */
internal fun keepIconsWhenWordsOnly() {
    val guards = methodsNaming(BUTTON_BAR) { it.implementation != null }
        .flatMap { bar -> wordsOnlyGuards(bar) { classDefByOrNull(it) } }
        .distinctBy { "${it.picker.definingClass}->${it.picker.name}@${it.guard}" }
    if (guards.isEmpty()) {
        patchLog.warning("Post action buttons: no bar under posts picks a layout of words alone, so Icons when buttons " +
            "don't fit and Icons only on post buttons do nothing on that bar in this build")
        return
    }
    val jumps = guards.associateWith(::iconsOnlyJump)
    if (jumps.values.any { it == null }) {
        patchLog.warning("Post action buttons: the icons-only layout of the bar under posts needs more than its style, so " +
            "Icons only on post buttons does nothing on that bar in this build")
    }
    guards.groupBy { "${it.picker.definingClass}->${it.picker.name}" }.values.forEach { inPicker ->
        val picker = inPicker.first().picker
        val method = mutableClassDefBy(picker.definingClass).findMutableMethodOf(picker)
        inPicker.sortedByDescending { it.guard }.forEach { method.askAboutIcons(it, jumps[it]) }
    }
}

private fun Instruction.typeName() =
    ((this as? ReferenceInstruction)?.reference as? TypeReference)?.type
