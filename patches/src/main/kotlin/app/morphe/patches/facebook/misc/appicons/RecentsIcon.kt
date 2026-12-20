/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.misc.appicons

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.coexist.TASK_LABEL
import app.morphe.patches.facebook.coexist.forEachTaskDescriptionClass
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.settings.EXTENSION_ROOT
import app.morphe.util.RegisterLiveness
import app.morphe.util.findMutableMethodOf
import app.morphe.util.readOnly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** AppIcon's answer for the picture on Facebook's card in recent apps (#697). */
internal const val TASK_ICON =
    "$EXTENSION_PACKAGE/misc/AppIcon;->taskIcon(Landroid/graphics/Bitmap;)Landroid/graphics/Bitmap;"

private const val TASK_DESCRIPTION = "Landroid/app/ActivityManager\$TaskDescription;"

private const val BITMAP = "Landroid/graphics/Bitmap;"

/** A task description Facebook makes with a picture: the [method], the constructor at [at] and the picture's register. */
internal class TaskIcon(val method: Method, val at: Int, val picture: Int)

/**
 * Every place in [holder] that makes a task description with a picture, the one the recent apps
 * screen shows on Facebook's card: a TaskDescription constructor taking a Bitmap. 589 makes its
 * tasks' in TaskDescriptionUtil (`LX/02VA;->run`) from Facebook's gray logo, and the camera's in its
 * own onPostCreate. Refuses a range call, whose registers aren't read here, a call whose picture
 * register is another of its arguments too, and one whose picture register is read again
 * afterwards, since the swap writes the icon into it.
 */
internal fun taskIcons(holder: ClassDef): List<TaskIcon> = holder.methods.flatMap { method ->
    val code = method.readOnly().implementation?.instructions?.toList().orEmpty()
    code.indices.mapNotNull { at ->
        val called = (code[at] as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
        if (called.definingClass != TASK_DESCRIPTION || called.name != "<init>") return@mapNotNull null
        val types = called.parameterTypes.map { it.toString() }
        val slot = types.indexOf(BITMAP)
        if (slot < 0) return@mapNotNull null
        val where = "$ICON_PATCH: ${holder.type}->${method.name}"
        if (code[at].opcode != Opcode.INVOKE_DIRECT) {
            throw PatchException("$where makes a task description with ${code[at].opcode.name}") // opcode-name-ok
        }
        val call = code[at] as FiveRegisterInstruction
        val registers = listOf(call.registerC, call.registerD, call.registerE, call.registerF, call.registerG).take(call.registerCount)
        // The new task description first, then each parameter, a long or a double taking two.
        val picture = registers[1 + types.take(slot).sumOf { if (it == "J" || it == "D") 2L else 1L }.toInt()]
        if (registers.count { it == picture } > 1) throw PatchException("$where passes its task's picture register as another argument too")
        if (at + 1 < code.size && picture in RegisterLiveness.of(method).liveInto(at + 1)) {
            throw PatchException("$where reads its task's picture register again after the task description")
        }
        TaskIcon(method, at, picture)
    }
}

/**
 * Right before the constructor at [at], or before App name's swap of the label when that's there
 * (the settings patch puts it in first), so App name's swap stays next to the constructor, where
 * Clone install looks for it: the picture in [picture] goes through [TASK_ICON] and comes back as
 * the home screen icon while App icon in recent apps is on. Refuses a jump straight to where it goes
 * in, which would skip it.
 */
internal fun MutableMethod.iconsTaskWithLauncherIcon(at: Int, picture: Int) {
    val code = implementation!!.instructions
    val labelled = ((code.getOrNull(at - 2) as? ReferenceInstruction)?.reference as? MethodReference)?.toString() == TASK_LABEL
    val index = if (labelled) at - 2 else at
    if ((code[index] as BuilderInstruction).location.labels.isNotEmpty()) {
        throw PatchException("$ICON_PATCH: $definingClass->$name jumps straight to its task description")
    }
    val call = if (picture > 15) "invoke-static/range { v$picture .. v$picture }" else "invoke-static { v$picture }"
    addInstructions(
        index,
        """
            $call, $TASK_ICON
            move-result-object v$picture
        """,
    )
}

/**
 * Hands the picture of every task description Facebook makes to AppIcon (#697), and answers how
 * many. Each holder is read again as patched so far, so a site App name already changed is seen at
 * its new index. Refuses when there's none, since then the build draws its recent apps card some
 * other way.
 */
internal fun BytecodePatchContext.iconTasks(): Int {
    val holders = mutableListOf<String>()
    forEachTaskDescriptionClass { if (!it.type.startsWith(EXTENSION_ROOT) && taskIcons(it).isNotEmpty()) holders += it.type }
    var hooked = 0
    for (type in holders.distinct()) {
        val holder = mutableClassDefBy(type)
        // Highest index first, so the ones before it in the same method stay where they were.
        for (icon in taskIcons(holder).sortedByDescending { it.at }) {
            holder.findMutableMethodOf(icon.method).iconsTaskWithLauncherIcon(icon.at, icon.picture)
            hooked++
        }
    }
    if (hooked == 0) throw PatchException("$ICON_PATCH: Facebook makes no task description with a picture")
    return hooked
}
