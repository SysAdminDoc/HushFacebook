/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags

/** Lite's launcher activity, a name Lite's manifest keeps. Lite keeps one instance of it. */
internal const val LITE_MAIN_ACTIVITY = "Lcom/facebook/lite/MainActivity;"

internal const val LITE_SETTINGS = "Lapp/morphe/extension/facebooklite/settings/LiteSettings;"
internal const val LITE_SETTINGS_ENTRY = "Lapp/morphe/extension/facebooklite/settings/LiteSettingsEntry;"

/**
 * Merge Lite's extension once, whichever of its patches were selected, and open the way to Lite's
 * Hushfacebook settings page: a launcher shortcut, which Lite's launcher activity hands over.
 */
internal val liteExtensionPatch = patch {
    extendWith("extensions/facebooklite.mpe")
    execute { hookLiteSettingsEntry() }
}

/**
 * Calls the settings entry first thing in Lite's launcher activity's onCreate and onNewIntent, each
 * with the activity's own `this` and, for onNewIntent, the new intent. The range form reaches them
 * however many registers the method has, and no local is borrowed.
 */
internal fun hookLiteSettingsEntry() {
    val activity = mutableClassDefBy(LITE_MAIN_ACTIVITY)
    activity.ownLifecycleMethod("onCreate", "Landroid/os/Bundle;")
        .addInstruction(0, "invoke-static/range { p0 .. p0 }, $LITE_SETTINGS_ENTRY->onCreate(Landroid/app/Activity;)V")
    activity.ownLifecycleMethod("onNewIntent", "Landroid/content/Intent;")
        .addInstruction(
            0,
            "invoke-static/range { p0 .. p1 }, $LITE_SETTINGS_ENTRY->onNewIntent(Landroid/app/Activity;Landroid/content/Intent;)V",
        )
}

/** The activity's own [name]([parameter])V, an instance method with a body. */
internal fun MutableClass.ownLifecycleMethod(
    name: String,
    parameter: String,
): MutableMethod = methods.filter {
    it.name == name && it.returnType == "V" && it.parameterTypes.map { type -> type.toString() } == listOf(parameter) &&
        it.implementation != null && !AccessFlags.STATIC.isSet(it.accessFlags)
}.singleOrNull() ?: throw PatchException("$type declares no $name($parameter) of its own")

/**
 * Rewrites the boolean [name]() of LiteSettings to answer true, so the settings page lists the
 * calling patch's switch. Lite's patches depend on [liteExtensionPatch], which merges the class.
 */
internal fun markLitePatched(name: String) {
    val method = mutableClassDefBy(LITE_SETTINGS).methods.singleOrNull {
        it.name == name && it.returnType == "Z" && it.parameterTypes.isEmpty() && AccessFlags.STATIC.isSet(it.accessFlags)
    } ?: throw PatchException("LiteSettings has no static boolean $name()")
    method.returnEarly(true)
}
