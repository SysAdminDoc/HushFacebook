/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

/** The trace name of the method that works the tab bar's height out and pads it over the navigation bar. */
internal const val BAR_HEIGHT = "TabBarController.updateTabBarHeight"

internal const val BAR_AFTER_WINDOW = "Lapp/morphe/extension/facebook/navigation/BarAfterWindow;"
internal const val BAR_SIZED = "$BAR_AFTER_WINDOW->sized(Ljava/lang/Object;)V"

/** Facebook's tab bar height update in [holders], the classes holding its trace name. Refuses unless exactly one. */
internal fun barHeightUpdate(holders: List<ClassDef>): Method {
    val updates = holders.flatMap { it.methods }.filter {
        !AccessFlags.STATIC.isSet(it.accessFlags) && AccessFlags.PUBLIC.isSet(it.accessFlags) &&
            it.returnType == "V" && it.parameterTypes.isEmpty() && holdsString(it, BAR_HEIGHT)
    }
    return updates.singleOrNull() ?: throw PatchException("expected one tab bar height update, found ${updates.size}")
}

/**
 * #750. Facebook works the bar's height out as the configuration changes, which on the way back from
 * the picture-in-picture window is before the insets hold the navigation bar again. The extension
 * hears each update, and runs the same one again once they do.
 */
internal fun hookBarAfterWindow(holders: List<ClassDef>) {
    val update = barHeightUpdate(holders)
    val again = mutableClassDefBy(BAR_AFTER_WINDOW).methods.single { it.name == "sizeAgain" }
    mutableClassDefBy(update.definingClass).findMutableMethodOf(update)
        .addInstructions(0, "invoke-static/range { p0 .. p0 }, $BAR_SIZED")
    again.addInstructions(
        0,
        """
            check-cast p0, ${update.definingClass}
            invoke-virtual { p0 }, ${update.definingClass}->${update.name}()V
        """,
    )
}
