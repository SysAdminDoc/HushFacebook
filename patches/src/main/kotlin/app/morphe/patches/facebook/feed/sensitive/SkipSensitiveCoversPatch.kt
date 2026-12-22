/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.sensitive

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.facebook.downloads.video.GRAPHQL_MEDIA
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.facebookExtensionPatch
import app.morphe.patches.facebook.misc.extension.requireLocals
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val PATCH = "Skip sensitive content covers"

/** The extension class both checks ask, with the stubs the patch fills in. */
internal const val SENSITIVE_COVERS_CLASS = "$EXTENSION_PACKAGE/feed/SensitiveCovers;"

private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"

/**
 * Skip sensitive content covers (#768).
 *
 * A post Facebook covers carries a warning in its media: a category such as GRAPHIC, the kind of
 * cover, its texts and its buttons. The feed, Watch, Reels, stories, the photo viewer and the
 * players all read it through one class, whose last step answers whether there is a warning
 * ([CoverChecks.holds]). That answer goes past the extension, which looks at the warning and says
 * whether it stays. A second check adds the older flags the same post still carries
 * ([CoverChecks.mediaCovered]), so it asks the extension first whether the post's warning is one
 * that was skipped.
 */
@Suppress("unused")
val skipSensitiveCoversPatch = patch(
    // The README table check reads this literal; PATCH carries the same text for the messages.
    name = "Skip sensitive content covers",
    description = "Shows photos and videos right away where Facebook puts a \"Sensitive content\" cover with a Learn " +
        "more or See button over them. Age limits and fact checks keep their covers. Starts off. Turn it on in " +
        "Hushfacebook settings > News feed.",
) {
    category("Feed")
    dependsOn(settingsPatch, facebookExtensionPatch)
    compatibleWith(*AppCompatibilities.facebook())

    execute {
        requireStatusMethod("sensitiveCovers")
        skipSensitiveCovers()
        enableStatus("sensitiveCovers")
    }
}

internal fun skipSensitiveCovers() {
    val getters = coverGetters()
    val checks = coverChecks(getters.warning)
    fillCoverStubs(getters, checks)
    mutable(checks.holds).askWhetherItStays()
    mutable(checks.mediaCovered).askWhetherItWasSkipped()
}

private fun mutable(method: Method): MutableMethod =
    mutableClassDefBy(method.definingClass).findMutableMethodOf(method)

/**
 * The yes becomes the extension's answer. The object holding the warning is still in the register
 * the yes would go into, which is why this takes no register of its own: the method has none.
 */
private fun MutableMethod.askWhetherItStays() {
    val yes = answersYesAt(this) ?: throw PatchException("$PATCH: $definingClass->$name doesn't answer yes the way it did")
    val holder = getInstruction<OneRegisterInstruction>(yes).registerA
    replaceInstruction(yes, "invoke-static/range { v$holder .. v$holder }, $SENSITIVE_COVERS_CLASS->stays($OBJECT)I")
    addInstructions(yes + 1, "move-result v$holder")
}

/** A post whose warning was skipped isn't covered by its older flags either. */
private fun MutableMethod.askWhetherItWasSkipped() {
    requireLocals(PATCH, 1)
    addInstructionsWithLabels(
        0,
        """
            invoke-static/range { p0 .. p0 }, $SENSITIVE_COVERS_CLASS->mediaSkips($OBJECT)I
            move-result v0
            if-eqz v0, :facebook
            const/4 v0, 0x0
            return v0
        """,
        ExternalLabel("facebook", getInstruction(0)),
    )
}

/** The extension's stubs, by name, with the call each one makes. Each has one parameter and uses only its register. */
private fun fillCoverStubs(getters: CoverGetters, checks: CoverChecks) {
    val covers = mutableClassDefBy(SENSITIVE_COVERS_CLASS)
    fun stub(name: String, returnType: String): MutableMethod = covers.methods.singleOrNull {
        it.name == name && it.returnType == returnType && AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes.map { type -> type.toString() } == listOf(OBJECT)
    } ?: throw PatchException("$SENSITIVE_COVERS_CLASS has no static $returnType $name(Object)")

    fun asks(name: String, getter: MethodReference, returnType: String) = stub(name, returnType).addInstructions(
        0,
        """
            check-cast p0, ${getter.definingClass}
            invoke-interface { p0 }, ${smali(getter)}
            move-result-object p0
            return-object p0
        """,
    )
    asks("warningOf", checks.warningOf, OBJECT)
    asks("categoryOf", getters.category, STRING)
    asks("kindOf", getters.kind, OBJECT)
    asks("buttonsOf", getters.buttons, OBJECT)
    asks("actionOf", getters.action, OBJECT)
    asks("triggerOf", getters.trigger, STRING)
    asks("elementOf", getters.element, STRING)
    stub("isCovered", "Z").addInstructions(
        0,
        """
            check-cast p0, $GRAPHQL_MEDIA
            invoke-static { p0 }, ${smali(checks.covered)}
            move-result p0
            return p0
        """,
    )
}
