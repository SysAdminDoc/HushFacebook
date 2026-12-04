/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.navigation.bottomtabbar

import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.layout.theme.DarkModeFingerprint
import app.morphe.patches.facebook.layout.theme.hookDarkModeAnswer
import app.morphe.patches.facebook.misc.extension.freeLocalsAt
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

/*
 * Light tab bar in dark mode (#641). Read from 588, 2026-12-03; the obfuscated names are for
 * reviewers, the code never writes one down.
 *
 * The tab bar colour picker (588 arm64 `LX/02N9;->A00`, found as in LightReelsTabBars.kt) builds one
 * of two colour sets from the context it's handed: the Video tab's (`LX/0Cf2;`, a (Context,
 * FbUserSession) constructor, which reads its colours through Facebook's always-dark context) or
 * every other tab's (`LX/02Ij;`, a (Context) constructor, which reads them through the context it's
 * given). Facebook's theme resolver makes an always-light context as well (`LX/0207;->A02`, which
 * loads "fds_theme_resolver_context_with_light_mode"), behind a static (Context)Context
 * (`LX/0206;->A04`).
 *
 * The picker doesn't colour the bar. The tab bar controller (`LX/01yX;->A0R`) only asks it whether
 * the set it builds is the Video tab's, and the bar builds the other tabs' set itself: the tab bar
 * (`LX/02JZ;`) when it's made and on each tab change, TabBarContainerLayout as it inflates, and a
 * merged lambda. So the hook goes first in that set's (Context) constructor, which every one of them
 * calls: the extension is asked whether the bar stays light, and while it says so the context goes
 * through that static before the set keeps it. The picker only names the set's type. The answer goes
 * in a local the constructor writes before it reads; the context is its last register, and `this`
 * isn't touched before Facebook's own first instruction (the super constructor call).
 */

internal const val LIGHT_TAB_BAR = "Lapp/morphe/extension/facebook/navigation/LightTabBar;"

/** What Facebook's theme resolver loads where it makes an always-light context. */
internal const val LIGHT_MODE_CONTEXT = "fds_theme_resolver_context_with_light_mode"

private const val CONTEXT = "Landroid/content/Context;"

private const val HOOK_NAME = "Light tab bar in dark mode"

private fun Method.code(): List<Instruction> = implementation?.instructions?.toList().orEmpty()

private fun Instruction.calledMethod(): MethodReference? = (this as? ReferenceInstruction)?.reference as? MethodReference

private fun Method.takesContextOnly(): Boolean =
    parameterTypes.map(CharSequence::toString) == listOf(CONTEXT) && returnType == CONTEXT

/** Whether [method] is Facebook's always-light context maker: an instance (Context)Context loading [LIGHT_MODE_CONTEXT]. */
internal fun isLightModeContext(method: Method): Boolean =
    !AccessFlags.STATIC.isSet(method.accessFlags) && method.takesContextOnly() &&
        method.code().any { ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == LIGHT_MODE_CONTEXT }

/** Whether [method] is a static (Context)Context that calls [maker]. */
internal fun isLightModeWrapper(method: Method, maker: Method): Boolean =
    AccessFlags.STATIC.isSet(method.accessFlags) && method.takesContextOnly() && method.code().any { instruction ->
        instruction.calledMethod()?.let {
            it.definingClass == maker.definingClass && it.name == maker.name &&
                it.parameterTypes.map(CharSequence::toString) == listOf(CONTEXT) && it.returnType == CONTEXT
        } == true
    }

/**
 * Where [picker] builds the other tabs' colours: the index of the `invoke-direct` of a (Context)
 * constructor right after the `new-instance` of its type, and right before the `return-object` of
 * that instance. Null unless there's exactly one.
 */
internal fun otherTabsColours(picker: Method): Int? {
    val code = picker.code()
    return code.indices.filter { at ->
        val call = code[at].calledMethod() ?: return@filter false
        val made = code.getOrNull(at - 1)
        val next = code.getOrNull(at + 1)
        code[at].opcode == Opcode.INVOKE_DIRECT && call.name == "<init>" &&
            call.parameterTypes.map(CharSequence::toString) == listOf(CONTEXT) &&
            made?.opcode == Opcode.NEW_INSTANCE && ((made as ReferenceInstruction).reference as TypeReference).type == call.definingClass &&
            (made as OneRegisterInstruction).registerA == (code[at] as FiveRegisterInstruction).registerC &&
            next?.opcode == Opcode.RETURN_OBJECT && (next as OneRegisterInstruction).registerA == (made as OneRegisterInstruction).registerA
    }.singleOrNull()
}

/** Everything [hookLightTabBarInDarkMode] changes, found before anything changes. */
internal class LightTabBarSites(
    /** The tab bar colour picker, which names the other tabs' colours' type. */
    val picker: Method,
    /** The other tabs' colours' (Context) constructor, which the hook goes first in. */
    val colours: Method,
    /** A local of [colours]' that nothing reads before writing it, for the extension's answer. */
    val answer: Int,
    /** The static that hands back Facebook's always-light context. */
    val lightContext: Method,
)

/** Whether [method] is an instance constructor taking just a context. */
internal fun isContextConstructor(method: Method): Boolean =
    method.name == "<init>" && !AccessFlags.STATIC.isSet(method.accessFlags) && method.returnType == "V" &&
        method.parameterTypes.map(CharSequence::toString) == listOf(CONTEXT)

private fun skipLightTabBar(why: String): LightTabBarSites? {
    patchLog.warning("$PATCH: $why, so Light tab bar in dark mode does nothing on this build")
    return null
}

/** Finds [LightTabBarSites], or says what's missing and answers null. */
internal fun BytecodePatchContext.lightTabBarSites(): LightTabBarSites? {
    val picker = tabBarPickers().singleOrNull()
        ?: return skipLightTabBar("expected one tab bar colour picker taking $TAB_BAR_PICKER_PARAMETERS")
    val build = otherTabsColours(picker)
        ?: return skipLightTabBar("expected one (Context) colour set the tab bar colour picker builds and returns")
    val setType = picker.code()[build].calledMethod()!!.definingClass
    val colours = classDefByOrNull(setType)?.methods?.singleOrNull(::isContextConstructor)
        ?: return skipLightTabBar("expected $setType to declare one (Context) constructor")
    // The context is the constructor's last register; a move-result-object takes up to v255.
    if (colours.implementation!!.registerCount - 1 > 255) return skipLightTabBar("$setType's constructor keeps its context past v255")
    // The extension's answer goes in a local the constructor writes before it reads.
    val answer = try {
        colours.freeLocalsAt(HOOK_NAME, 0, 1, highest = 255).single()
    } catch (none: PatchException) {
        return skipLightTabBar(none.message ?: "$setType's constructor has no local register to borrow")
    }

    val makers = mutableListOf<Method>()
    classDefForEachReferencing(strings = listOf(LIGHT_MODE_CONTEXT)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(makers, ::isLightModeContext)
    }
    val maker = makers.singleOrNull()
        ?: return skipLightTabBar("expected one (Context)Context loading \"$LIGHT_MODE_CONTEXT\", found ${makers.size}")
    val wrappers = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(maker.definingClass)) { classDef ->
        if (classDef.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        classDef.methods.filterTo(wrappers) { isLightModeWrapper(it, maker) }
    }
    val lightContext = wrappers.singleOrNull()
        ?: return skipLightTabBar("expected one static (Context)Context calling ${maker.definingClass}->${maker.name}, found ${wrappers.size}")
    // Last, so a build missing the rest never matches the fingerprint.
    if (DarkModeFingerprint.methodOrNull == null) return skipLightTabBar("Facebook's dark mode answer isn't in this build")
    return LightTabBarSites(picker, colours, answer, lightContext)
}

/**
 * Has the tab bar's colours for every tab but Reels built from Facebook's always-light context
 * while [LIGHT_TAB_BAR] says so, or changes nothing.
 */
internal fun BytecodePatchContext.hookLightTabBarInDarkMode() {
    val sites = lightTabBarSites() ?: return
    // The switch asks Facebook's own answer for dark mode.
    hookDarkModeAnswer()

    val colours = mutableClassDefBy(sites.colours.definingClass).findMutableMethodOf(sites.colours)
    val context = colours.implementation!!.registerCount - 1
    val answer = sites.answer
    val light = sites.lightContext
    colours.addInstructionsWithLabels(
        0,
        """
            invoke-static { }, $LIGHT_TAB_BAR->lightTabBar()Z
            move-result v$answer
            if-eqz v$answer, :build
            invoke-static/range { v$context .. v$context }, ${light.definingClass}->${light.name}($CONTEXT)$CONTEXT
            move-result-object v$context
        """,
        ExternalLabel("build", colours.getInstruction(0)),
    )
}
