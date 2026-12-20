/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.reels

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefByStrings
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

/*
 * Where the Reels tab's text gets its size, read from 588 and 589 on 2026-12-03 (#649). The
 * obfuscated names are for reviewers; the patch finds the class by a kept string.
 *
 * Facebook builds the Reels tab (Video Home) in a themed context of its own. The one method holding
 * "VideoHomeFragmentThemedContextHolder.getThemedContext" (588 LX/0BhO;->A04) makes it and returns
 * its class (588 LX/02ys, 589 LX/02s9): a final ContextThemeWrapper subclass with no methods of its
 * own. The Reels tab's fragment hands that context out from getContext(), so every view of the tab,
 * its text included, inflates from it and reads its font scale from that context's resources.
 *
 * The patch gives the class a getResources() that asks the extension with what ContextThemeWrapper
 * would return. ContextThemeWrapper's theme is made from getResources() too, so the tab's styles
 * read the same resources. The extension answers Facebook's own resources for Same as Text size,
 * while paused and on any failure.
 */

/** The extension class the new getResources() asks. */
internal const val REELS_TEXT_SIZE = "$EXTENSION_PACKAGE/misc/ReelsTextSize;"
internal const val REELS_RESOURCES =
    "$REELS_TEXT_SIZE->resources(Landroid/content/Context;Landroid/content/res/Resources;)Landroid/content/res/Resources;"

/** A log string only the method that makes the Reels tab's themed context holds. */
internal const val REELS_THEMED_CONTEXT = "VideoHomeFragmentThemedContextHolder.getThemedContext"

internal const val CONTEXT_THEME_WRAPPER = "Landroid/view/ContextThemeWrapper;"
private const val RESOURCES = "Landroid/content/res/Resources;"

private const val PATCH = "Clean up Reels (Text size on the Reels tab)"

private fun refuse(detail: String): Nothing = throw PatchException("$PATCH: $detail")

/** The methods of [holders] holding the themed context string. */
internal fun reelsThemedContextMakers(holders: List<ClassDef>): List<Method> =
    holders.flatMap { it.methods }.filter { holdsString(it, REELS_THEMED_CONTEXT) }

/**
 * Why [themed], the class the maker returns, can't take the new getResources(), or null when it
 * can. It has to be a final direct ContextThemeWrapper subclass, so nothing else overrides the
 * method between them, and mustn't have a getResources() of its own yet.
 */
internal fun themedContextRefusal(themed: ClassDef): String? = when {
    themed.superclass != CONTEXT_THEME_WRAPPER ->
        "${themed.type} extends ${themed.superclass}, not $CONTEXT_THEME_WRAPPER"
    !AccessFlags.FINAL.isSet(themed.accessFlags) ->
        "${themed.type} isn't final, so a subclass could answer for its resources"
    themed.methods.any { it.name == "getResources" && it.parameterTypes.isEmpty() } ->
        "${themed.type} has a getResources() of its own"
    else -> null
}

/**
 * Gives the Reels tab's themed context a getResources() that hands ContextThemeWrapper's answer to
 * the extension and returns what comes back. Refuses unless one method holds the anchor string and
 * returns a class that passes [themedContextRefusal].
 */
internal fun scaleReelsText() {
    val holders = classDefByStrings(REELS_THEMED_CONTEXT, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val makers = reelsThemedContextMakers(holders).distinctBy { it.returnType }
    val maker = makers.singleOrNull()
        ?: refuse("expected one return type from the methods holding \"$REELS_THEMED_CONTEXT\", found ${makers.size}")
    val themedType = maker.returnType
    val themed = classDefByOrNull(themedType) ?: refuse("this build has no $themedType")
    themedContextRefusal(themed)?.let(::refuse)
    if (classDefByOrNull(REELS_TEXT_SIZE) == null) refuse("the extension has no $REELS_TEXT_SIZE")

    val mutable = mutableClassDefBy(themedType)
    ImmutableMethod(
        themedType,
        "getResources",
        emptyList(),
        RESOURCES,
        AccessFlags.PUBLIC.value,
        null,
        null,
        MutableMethodImplementation(2),
    ).toMutable().apply {
        addInstructions(
            0,
            """
                invoke-super { p0 }, $CONTEXT_THEME_WRAPPER->getResources()$RESOURCES
                move-result-object v0
                invoke-static { p0, v0 }, $REELS_RESOURCES
                move-result-object v0
                return-object v0
            """,
        )
        mutable.methods.add(this)
    }
}
