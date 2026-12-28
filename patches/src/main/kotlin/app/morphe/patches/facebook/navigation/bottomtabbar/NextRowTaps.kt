/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.misc.extension.localRegisterCount
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

/** AndroidX's list, a name Redex keeps: Facebook's Reels lists and the full-screen viewer's are one. */
internal const val REEL_LIST_CLASS = "Landroidx/recyclerview/widget/RecyclerView;"

internal const val NEXT_ROW_TAPS = "Lapp/morphe/extension/facebook/navigation/NextRowTaps;"
internal const val TAKES_TOUCH = "$NEXT_ROW_TAPS->takesTouch(Landroid/view/ViewGroup;Landroid/view/MotionEvent;)Z"

/** [list]'s own onInterceptTouchEvent(MotionEvent), a framework override whose name stays. Refuses unless it has one with a body. */
internal fun recyclerIntercept(list: ClassDef): Method = list.methods.singleOrNull {
    it.name == "onInterceptTouchEvent" && it.returnType == "Z" && !AccessFlags.STATIC.isSet(it.accessFlags) &&
        it.parameterTypes.map(Any::toString) == listOf("Landroid/view/MotionEvent;") && it.implementation != null
} ?: throw PatchException("${list.type} has no onInterceptTouchEvent(MotionEvent) of its own")

/**
 * #795. Asks the extension first thing in RecyclerView's onInterceptTouchEvent whether the list takes
 * the touch itself. A yes answers true, so the press goes to the list and never to a row: the next
 * reel's row, in the strip under the reel on screen. A no runs Facebook's code from its first
 * instruction. A list method's locals start out unset, so v0 is free there.
 */
internal fun MutableMethod.asksNextRowTaps() {
    if (localRegisterCount() < 1) throw PatchException("$definingClass->$name has no local register for the hook")
    addInstructions(
        0,
        """
            invoke-static/range { p0 .. p1 }, $TAKES_TOUCH
            move-result v0
            if-eqz v0, :intercept
            const/4 v0, 0x1
            return v0
        """,
        ExternalLabel("intercept", getInstruction(0)),
    )
}
