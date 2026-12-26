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
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import app.morphe.patches.facebook.feed.holdsString
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.util.findMutableMethodOf
import app.morphe.util.namedRegisters
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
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

/*
 * The Reels tab's context without the holder, read from 589 and 591 arm64 on 2026-12-25 (#721: Text
 * size on the Reels tab changed nothing on 591).
 *
 * The method holding "VideoHomeFragmentThemedContextHolder is not initialized" (591
 * LX/0BFD;->A00, 589 LX/07UB;->A00) hands the Reels tab its context. While a MobileConfig flag of
 * the player tab's growth config reads yes (disableThemedContextHolderReelsTab, read on both
 * builds), it skips the holder and makes plain android ContextThemeWrappers instead (591 in
 * LX/09cc;->A00(Context, FbUserSession, Z), the only method writing that cache, 589 inline), so
 * the holder's class with its getResources() never comes into it. Those are the constructions the
 * patch swaps for the extension's ReelsThemedContext, a ContextThemeWrapper whose getResources()
 * asks the extension the same way.
 */

/** A string only the method handing out the Reels tab's context holds, both ways included. */
internal const val REELS_CONTEXT_UNSET = "VideoHomeFragmentThemedContextHolder is not initialized"

/** The extension's ContextThemeWrapper with a getResources() that asks [REELS_TEXT_SIZE]. */
internal const val REELS_THEMED_WRAPPER = "$EXTENSION_PACKAGE/misc/ReelsThemedContext;"

private const val CONTEXT = "Landroid/content/Context;"
internal const val CONTEXT_THEME_WRAPPER_INIT = "<init>(Landroid/content/Context;I)V"

/** One plain ContextThemeWrapper made in [method]: its new-instance at [made], its constructor call at [built]. */
internal class PlainReelsContext(val method: Method, val made: Int, val built: Int)

/** Whether [instruction] calls a method returning a Context that isn't Android's own. */
private fun callsForContext(instruction: Instruction): MethodReference? {
    val called = (instruction as? ReferenceInstruction)?.reference as? MethodReference ?: return null
    if (called.returnType != CONTEXT || called.definingClass.startsWith("Landroid/") ||
        called.definingClass.startsWith("Ljava/")) return null
    return called
}

/**
 * The methods that make the Reels tab's context without the holder: [anchors], the methods holding
 * [REELS_CONTEXT_UNSET], and the methods they call that answer a Context, as [classOf] finds them.
 */
internal fun reelsContextMakers(anchors: List<Method>, classOf: (String) -> ClassDef?): List<Method> {
    val callees = anchors.flatMap { anchor ->
        anchor.implementation?.instructions?.mapNotNull(::callsForContext).orEmpty()
    }.distinctBy { "${it.definingClass}->${it.name}${it.parameterTypes}${it.returnType}" }.mapNotNull { called ->
        classOf(called.definingClass)?.methods?.firstOrNull {
            it.name == called.name && it.returnType == called.returnType &&
                it.parameterTypes.map(CharSequence::toString) == called.parameterTypes.map(CharSequence::toString)
        }
    }
    return (anchors + callees).distinctBy { "${it.definingClass}->${it.name}${it.parameterTypes}${it.returnType}" }
}

/**
 * Every plain ContextThemeWrapper [method] makes: each new-instance of it, and the call to its
 * (Context, int) constructor on the same register after it. Refuses one made any other way.
 */
internal fun plainReelsContexts(method: Method): List<PlainReelsContext> {
    val code = method.implementation?.instructions?.toList().orEmpty()
    return code.indices.filter { at ->
        code[at].opcode == Opcode.NEW_INSTANCE &&
            ((code[at] as ReferenceInstruction).reference as TypeReference).type == CONTEXT_THEME_WRAPPER
    }.map { made ->
        val register = (code[made] as OneRegisterInstruction).registerA
        val built = (made + 1 until code.size).firstOrNull { at ->
            val called = (code[at] as? ReferenceInstruction)?.reference as? MethodReference
            called != null && called.definingClass == CONTEXT_THEME_WRAPPER && called.name == "<init>" &&
                code[at].namedRegisters().firstOrNull() == register
        } ?: refuse("${method.definingClass}->${method.name} makes a $CONTEXT_THEME_WRAPPER at $made without building it")
        val called = (code[built] as ReferenceInstruction).reference as MethodReference
        if ("${called.name}(${called.parameterTypes.joinToString("")})${called.returnType}" != CONTEXT_THEME_WRAPPER_INIT) {
            refuse("${method.definingClass}->${method.name} builds its $CONTEXT_THEME_WRAPPER with $called")
        }
        PlainReelsContext(method, made, built)
    }
}

/**
 * Makes the Reels tab's plain ContextThemeWrappers as the extension's [REELS_THEMED_WRAPPER], with
 * the same base context and theme, so Text size on the Reels tab reaches the tab when Facebook skips
 * its holder. Refuses unless one method holds [REELS_CONTEXT_UNSET] and it, or a method it calls for
 * a Context, makes at least one. Answers how many it swapped.
 */
internal fun themePlainReelsContexts(): Int {
    val owners = classDefByStrings(REELS_CONTEXT_UNSET, StringComparisonType.EQUALS)
        .filterNot { it.type.startsWith(EXTENSION_PACKAGE) }.distinctBy { it.type }
    val anchors = owners.flatMap { it.methods }.filter { holdsString(it, REELS_CONTEXT_UNSET) }
    val anchor = anchors.singleOrNull()
        ?: refuse("expected one method holding \"$REELS_CONTEXT_UNSET\", found ${anchors.size}")
    if (classDefByOrNull(REELS_THEMED_WRAPPER) == null) refuse("the extension has no $REELS_THEMED_WRAPPER")
    // Every site is read from the methods as they stand now, and checked before any changes.
    val sites = reelsContextMakers(listOf(anchor)) { classDefByOrNull(it) }.flatMap { maker ->
        plainReelsContexts(mutableClassDefBy(maker.definingClass).findMutableMethodOf(maker))
    }
    if (sites.isEmpty()) {
        refuse("no plain $CONTEXT_THEME_WRAPPER is made by ${anchor.definingClass}->${anchor.name} or the methods it asks for a Context")
    }
    for (site in sites) {
        val method = site.method as MutableMethod
        val made = (method.implementation!!.instructions.elementAt(site.made) as OneRegisterInstruction).registerA
        val built = method.implementation!!.instructions.elementAt(site.built)
        val registers = built.namedRegisters()
        val call = if (built is RegisterRangeInstruction) {
            "invoke-direct/range { v${registers.first()} .. v${registers.last()} }"
        } else {
            "invoke-direct { ${registers.joinToString { "v$it" }} }"
        }
        method.replaceInstruction(site.made, "new-instance v$made, $REELS_THEMED_WRAPPER")
        method.replaceInstruction(site.built, "$call, $REELS_THEMED_WRAPPER->$CONTEXT_THEME_WRAPPER_INIT")
    }
    return sites.size
}
