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
 * (`LX/0206;->A04`). Right before the other tabs' set is built, the extension is asked whether the
 * bar stays light, and while it says so the context goes through that static first.
 *
 * The hook goes on the constructor call, not on the `new-instance` before it, which the picker's
 * branches land on. The extension's answer goes in a local nothing reads from there on.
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
    /** The tab bar colour picker. */
    val picker: Method,
    /** The index in [picker] of the other tabs' colours' constructor call. */
    val build: Int,
    /** A local of [picker]'s that nothing reads from [build] on, for the extension's answer. */
    val answer: Int,
    /** The static that hands back Facebook's always-light context. */
    val lightContext: Method,
)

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
    // The extension's answer goes in a local nothing reads from the constructor call on.
    val answer = try {
        picker.freeLocalsAt(HOOK_NAME, build, 1, highest = 255).single()
    } catch (none: PatchException) {
        return skipLightTabBar(none.message ?: "the tab bar colour picker has no local register to borrow")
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
    return LightTabBarSites(picker, build, answer, lightContext)
}

/**
 * Has the tab bar's colours for every tab but Reels built from Facebook's always-light context
 * while [LIGHT_TAB_BAR] says so, or changes nothing.
 */
internal fun BytecodePatchContext.hookLightTabBarInDarkMode() {
    val sites = lightTabBarSites() ?: return
    // The switch asks Facebook's own answer for dark mode.
    hookDarkModeAnswer()

    val picker = mutableClassDefBy(sites.picker.definingClass).findMutableMethodOf(sites.picker)
    // Found again in the picker as it is now: Light bars on the Reels tab adds its hook at the top.
    val build = otherTabsColours(picker) ?: run {
        skipLightTabBar("the tab bar colour picker changed under another hook")
        return
    }
    val context = picker.getInstruction<FiveRegisterInstruction>(build).registerD
    val answer = sites.answer
    val light = sites.lightContext
    picker.addInstructionsWithLabels(
        build,
        """
            invoke-static { }, $LIGHT_TAB_BAR->lightTabBar()Z
            move-result v$answer
            if-eqz v$answer, :build
            invoke-static/range { v$context .. v$context }, ${light.definingClass}->${light.name}($CONTEXT)$CONTEXT
            move-result-object v$context
        """,
        ExternalLabel("build", picker.getInstruction(build)),
    )
}
