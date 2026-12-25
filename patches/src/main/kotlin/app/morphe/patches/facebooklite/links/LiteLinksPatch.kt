/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite.links

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebooklite.liteExtensionPatch
import app.morphe.patches.facebooklite.markLitePatched
import app.morphe.patches.facebooklite.ownLifecycleMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.ControlFlow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Facebook's in-app browser, a name Lite's manifest keeps. Lite's two browser activities extend it. */
internal const val LITE_BROWSER_ACTIVITY = "Lcom/facebook/browser/lite/BrowserLiteActivity;"

internal const val LITE_LINKS = "Lapp/morphe/extension/facebooklite/links/LiteLinks;"

@Suppress("unused")
val liteLinksPatch = patch(
    name = "Open links in external browser in Lite",
    description = "Opens links to other websites in your own browser instead of Facebook Lite's, out of " +
        "Facebook's link redirect when there is one. Facebook's own pages still open in Lite. On by default. " +
        "Turn it off on Lite's Hushfacebook settings page: hold Lite's icon and tap Hushfacebook.",
    default = true,
) {
    category("Navigation")
    dependsOn(liteExtensionPatch)
    compatibleWith(*AppCompatibilities.facebookLite())
    execute {
        hookLiteBrowser()
        markLitePatched("linksPatched")
    }
}

/** Where each hook went: the index of the hook's call in the patched method. */
internal data class LiteBrowserHooks(val onCreate: Int, val onNewIntent: Int)

/**
 * Hands the link to [LITE_LINKS] right after the browser activity's own superclass onCreate and
 * onNewIntent, before it builds the browser. When the link went to the phone's browser the method
 * returns there; otherwise it goes on from the instruction after the superclass call, as before.
 */
internal fun hookLiteBrowser(): LiteBrowserHooks {
    val browser = mutableClassDefBy(LITE_BROWSER_ACTIVITY)
    val onCreate = browser.ownLifecycleMethod("onCreate", "Landroid/os/Bundle;")
    val onNewIntent = browser.ownLifecycleMethod("onNewIntent", "Landroid/content/Intent;")
    return LiteBrowserHooks(
        onCreate.hookAfterSuper("onCreate(Landroid/app/Activity;Landroid/os/Bundle;)Z"),
        onNewIntent.hookAfterSuper("onNewIntent(Landroid/app/Activity;Landroid/content/Intent;)Z"),
    )
}

private fun MutableMethod.hookAfterSuper(hook: String): Int {
    val what = "Open links in external browser in Lite"
    val code = implementation!!.instructions.toList()
    val supers = code.withIndex().filter { (_, instruction) ->
        val call = (instruction as? ReferenceInstruction)?.reference as? MethodReference
        (instruction.opcode == Opcode.INVOKE_SUPER || instruction.opcode == Opcode.INVOKE_SUPER_RANGE) &&
            call != null && call.name == name && call.returnType == "V" &&
            call.parameterTypes.map { it.toString() } == parameterTypes.map { it.toString() }
    }
    val call = supers.singleOrNull()?.index
        ?: throw PatchException("$what: $definingClass->$name calls its superclass's $name ${supers.size} times, not once")
    if (call + 1 >= code.size) throw PatchException("$what: $definingClass->$name ends at its superclass call")
    // The superclass gets this activity and the method's own parameter, unchanged.
    val self = implementation!!.registerCount - 2
    val passed = when (val instruction = code[call]) {
        is FiveRegisterInstruction -> listOf(instruction.registerC, instruction.registerD).take(instruction.registerCount)
        is RegisterRangeInstruction -> (instruction.startRegister until instruction.startRegister + instruction.registerCount).toList()
        else -> emptyList()
    }
    if (passed != listOf(self, self + 1)) {
        throw PatchException("$what: $definingClass->$name hands its superclass $passed, not its own p0 and p1")
    }
    // Only the call itself may lead onto the instruction after it, or another path would skip the hook.
    val flow = ControlFlow.of(this)
    val jumps = code.indices.filter { (it != call && (call + 1) in flow.normal[it]) || (call + 1) in flow.exceptional[it] }
    if (jumps.isNotEmpty()) {
        throw PatchException("$what: $definingClass->$name reaches the instruction after its superclass call from $jumps too")
    }
    val answer = freeLocalsAt(what, call + 1, 1, highest = 255).single()
    addInstructionsWithLabels(
        call + 1,
        """
            invoke-static/range { p0 .. p1 }, $LITE_LINKS->$hook
            move-result v$answer
            if-eqz v$answer, :keep
            return-void
        """,
        ExternalLabel("keep", getInstruction(call + 1)),
    )
    return call + 1
}
