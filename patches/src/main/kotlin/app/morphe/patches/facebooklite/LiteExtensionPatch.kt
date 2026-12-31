/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebooklite

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import java.util.Locale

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
 * Why this Lite APK can't be patched, or null when the patcher can read Lite's launcher activity.
 * [mainActivity] is that activity as the APK's readable dex carries it, and [readableClasses]
 * counts the classes the patcher could read.
 *
 * APKMirror's Lite APK ships only its start-up code as dex, 782 classes in 545.0.0.8.109 for
 * armeabi-v7a and 763 in 544.0.0.11.106 for arm64-v8a, and packs the rest, MainActivity included,
 * into a Superpack store, `assets/secondary-program-dex-jars/store-0.dex.spo`. Hush Unpacker's copy
 * carries 18,844 and 18,398 (checked 2026-12-31). Without this, a Lite APK that skipped Hush Unpacker
 * stopped with the patcher's own "Could not find class" for MainActivity (#802).
 */
internal fun packedLiteRefusal(mainActivity: ClassDef?, readableClasses: () -> Int): String? {
    if (mainActivity != null) return null
    val classes = readableClasses()
    val noun = if (classes == 1) "class" else "classes"
    return "This Facebook Lite APK still has its code packed. The patcher could read " +
        "${String.format(Locale.US, "%,d", classes)} $noun of code in it, where an unpacked Lite has over 18,000, " +
        "and Lite's MainActivity isn't among them. Lite keeps all but its start-up code in a compressed archive " +
        "(assets/secondary-program-dex-jars/store-0.dex.spo) that the patcher can't read. Run the APK through " +
        "Hush Unpacker first, then patch the APK it saves."
}

/**
 * Calls the settings entry first thing in Lite's launcher activity's onCreate and onNewIntent, each
 * with the activity's own `this` and, for onNewIntent, the new intent. The range form reaches them
 * however many registers the method has, and no local is borrowed. A Lite APK whose code is still
 * packed is refused first, in words ([packedLiteRefusal]).
 */
internal fun hookLiteSettingsEntry() {
    packedLiteRefusal(classDefByOrNull(LITE_MAIN_ACTIVITY)) {
        var classes = 0
        classDefForEach { classes++ }
        classes
    }?.let { throw PatchException(it) }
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
