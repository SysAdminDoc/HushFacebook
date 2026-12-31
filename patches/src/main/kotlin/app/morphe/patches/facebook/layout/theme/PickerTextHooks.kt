/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.comments.options.landsOn
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.parameterRegister
import app.morphe.patches.facebook.misc.extension.parameterRegisterNumber
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.patches.facebook.misc.extension.requireParameterIntact
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Fix dark text in dark mode (#806), read from 591 on 2026-12-31. The obfuscated names are for
 * reviewers; the code finds every spot by a kept name, a framework type or an Android layout id.
 *
 * Every picker on a React Native screen, Dating's and Marketplace's filters among them, is the one
 * native view com.facebook.fbreact.views.picker.ReactPickerManager builds (a kept class, with the
 * kept ReactDialogPickerManager and ReactDropdownPickerManager over it). It's an Android Spinner
 * whose rows come from an ArrayAdapter that manager makes (LX/0ycs; on both ABIs). One private
 * method inflates them, android.R.layout.simple_spinner_item for the picker itself and
 * simple_spinner_dropdown_item for its open list, keeps the color each was inflated in as its tag,
 * and sets another only when the JavaScript named one for the item or the picker.
 *
 * Android draws those layouts in textColorPrimaryDisableOnly. Facebook's screens sit on a Material
 * Light theme, and its dark mode lays one style over it that sets Facebook's own attributes and none
 * of Android's text colors, so that color stays near black on a dark page and in the list's dialog,
 * whose background does follow Facebook. Marketplace's own filter hands its dark mode color over as
 * itemStyle, which the bundle's Android picker never reads (only iOS does).
 *
 * Each row goes to the extension right before the adapter returns it, with the view it's for.
 */

private const val PATCH = "Force dark mode (picker text)"

/** React Native's picker, whose manager class Facebook keeps by name. */
internal const val REACT_PICKER_MANAGER = "Lcom/facebook/fbreact/views/picker/ReactPickerManager;"

private const val ARRAY_ADAPTER = "Landroid/widget/ArrayAdapter;"
private const val VIEW = "Landroid/view/View;"
private const val VIEW_GROUP = "Landroid/view/ViewGroup;"

/** android.R.layout.simple_spinner_item and simple_spinner_dropdown_item: public ids, the same on every Android. */
internal const val SPINNER_ITEM = 0x01090008
internal const val SPINNER_LIST_ITEM = 0x01090009

private const val PICKER_TEXT = "Lapp/morphe/extension/facebook/theme/PickerText;"
internal const val PICKER_CLOSED_ROW = "$PICKER_TEXT->closedRow(${VIEW}${VIEW_GROUP})V"
internal const val PICKER_LIST_ROW = "$PICKER_TEXT->listRow(${VIEW}${VIEW_GROUP})V"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

private fun Method.code() = implementation?.instructions?.toList().orEmpty()

private fun Method.parameters() = parameterTypes.map(CharSequence::toString)

/** The adapter [manager] makes for its rows: the one class it creates that is an ArrayAdapter itself, by [classOf]. */
internal fun pickerAdapter(manager: ClassDef, classOf: (String) -> ClassDef?): ClassDef {
    val made = manager.methods.flatMap { it.code() }.filter { it.opcode == Opcode.NEW_INSTANCE }
        .map { ((it as ReferenceInstruction).reference as TypeReference).type }.distinct()
        .mapNotNull(classOf).filter { it.superclass == ARRAY_ADAPTER }
    return made.singleOrNull() ?: refuse("the picker makes ${made.size} adapters of its own, expected 1")
}

/** The adapter's getView and getDropDownView, each handing on what its one row method answers. */
internal class PickerRows(val closed: Method, val list: Method)

/**
 * The two methods of [adapter] Android asks for a row, checked against the shape the extension
 * relies on: each calls the one method that names both of Android's spinner layouts and returns
 * its answer.
 */
internal fun pickerRows(adapter: ClassDef): PickerRows {
    val rows = adapter.methods.filter { method ->
        val ids = method.code().mapNotNull { (it as? NarrowLiteralInstruction)?.narrowLiteral }
        SPINNER_ITEM in ids && SPINNER_LIST_ITEM in ids
    }
    val row = rows.singleOrNull() ?: refuse("${rows.size} methods of the picker's adapter use Android's spinner rows, expected 1")
    fun asked(name: String): Method {
        val method = adapter.methods.singleOrNull {
            it.name == name && it.returnType == VIEW && it.parameters() == listOf("I", VIEW, VIEW_GROUP)
        } ?: refuse("the picker's adapter has no $name of its own")
        val code = method.code()
        val call = code.singleOrNull { it.opcode.name.startsWith("invoke") }
        val target = (call as? ReferenceInstruction)?.reference as? MethodReference
        if (target?.definingClass != adapter.type || target.name != row.name || target.parameterTypes.map(CharSequence::toString) != row.parameters()) {
            refuse("$name doesn't hand on the picker's row")
        }
        return method
    }
    return PickerRows(asked("getView"), asked("getDropDownView"))
}

/** Hands the row [method] returns, and the view it's for, to the extension's [target] right before the return. */
internal fun MutableMethod.hookPickerRow(target: String) {
    val returns = code().withIndex().filter { it.value.opcode == Opcode.RETURN_OBJECT }
    val (at, last) = returns.singleOrNull() ?: refuse("$name returns ${returns.size} times, expected once")
    val row = (last as OneRegisterInstruction).registerA
    if (maxOf(row, parameterRegisterNumber(2)) > 15) refuse("$name keeps its row out of reach")
    if (landsOn(this, at)) refuse("a branch lands on $name's return")
    requireParameterIntact("$PATCH, $name", 2, listOf(at))
    addInstructions(at, "invoke-static { v$row, ${parameterRegister(2)} }, $target")
}

/**
 * Fix dark text in dark mode's hooks. Nameless, so Force dark mode carries it and its fixture tests
 * run it on its own. Both rows are found before either changes, and a build whose picker looks
 * different keeps it stock, with a warning, instead of stopping Force dark mode.
 */
internal val pickerTextPatch = patch {
    dependsOn(facebookExtensionPatch)

    execute {
        try {
            val manager = classDefByOrNull(REACT_PICKER_MANAGER) ?: refuse("$REACT_PICKER_MANAGER isn't in this build")
            val adapter = pickerAdapter(manager) { classDefByOrNull(it) }
            val rows = pickerRows(adapter)
            val methods = mutableClassDefBy(adapter.type).methods
            fun hook(row: Method, target: String) =
                methods.single { it.name == row.name && it.parameters() == row.parameters() && it.returnType == row.returnType }
                    .hookPickerRow(target)
            hook(rows.closed, PICKER_CLOSED_ROW)
            hook(rows.list, PICKER_LIST_ROW)
        } catch (failure: PatchException) {
            patchLog.warning("${failure.message}. Fix dark text in dark mode does nothing in this build")
        }
    }
}
