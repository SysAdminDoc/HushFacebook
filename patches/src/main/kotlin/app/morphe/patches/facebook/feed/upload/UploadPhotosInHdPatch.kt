/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.patches.facebook.feed.upload

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.facebook.feed.aidetected.EXTENSION_CLASSES
import app.morphe.patches.facebook.layout.theme.branchTargets
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.enableStatus
import app.morphe.patches.facebook.misc.extension.requireStatusMethod
import app.morphe.patches.facebook.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.classDefForEachReferencing
import app.morphe.util.executeBytecode
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

/*
 * Where a photo's upload gets its size, read from 589 and 590 (#725).
 *
 * Before a photo goes up, Facebook's Spectrum resizer (com.facebook.bitmaps.SpectrumImageResizerImpl,
 * a kept name) re-encodes it with a small settings object: the JPEG quality, the longest side it
 * may keep, and whether to skip the encode ("Transcoding skipped" when it does). The resizer's
 * entry takes (FbUserSession, settings, UploadFile, String), so the settings class is the one
 * between the session and the UploadFile.
 *
 * One builder makes those settings for every photo upload:
 *
 *     (FbUserSession, mode enum, scale F, width I, height I, hd Z, Z, Z, Z, Z) -> settings
 *
 * With its hd flag set it allows 6144 pixels on the longest side and asks for the HD quality,
 * Facebook's own HD upload. Otherwise the longest side stops at 2048 (or a server number). The feed's
 * upload handler sets the flag only when the photo's UploadPhotoParams say HD, and the mode enum is
 * PRIMARY there. A Story's photo is built with the DISABLED mode, and it's left alone.
 *
 * The hook goes first in the builder, before anything reads a parameter. It hands the extension the
 * mode, the scale, the size and the flag, the five parameters in a row, and puts the answer back in
 * the flag's own register.
 */

internal const val PHOTO_UPLOAD_PATCH = "Upload photos in HD"

internal const val SPECTRUM_RESIZER = "Lcom/facebook/bitmaps/SpectrumImageResizerImpl;"
internal const val TRANSCODING_SKIPPED = "Transcoding skipped"
internal const val FB_USER_SESSION = "Lcom/facebook/auth/usersession/FbUserSession;"
internal const val UPLOAD_FILE = "Lcom/facebook/media/upload/photo/model/UploadFile;"

/** The longest side Facebook's HD photo upload keeps, and the one its plain upload stops at. */
internal const val HD_SIDE = 6144
internal const val PLAIN_SIDE = 2048

internal const val PHOTO_HD_CALL = "$EXTENSION_PACKAGE/feed/PhotoUpload;->hd(Ljava/lang/Object;FIII)Z"

/** The builder's parameters after the session: the mode enum (any class), then these. */
internal val BUILDER_TAIL = listOf("F", "I", "I", "Z", "Z", "Z", "Z", "Z")

private fun refuse(detail: String): Nothing = throw PatchException("$PHOTO_UPLOAD_PATCH: $detail")

private fun Method.strings() = implementation?.instructions?.toList().orEmpty().mapNotNull {
    ((it as? ReferenceInstruction)?.reference as? StringReference)?.string
}

private fun Method.literals() = implementation?.instructions?.toList().orEmpty().mapNotNull {
    (it as? NarrowLiteralInstruction)?.narrowLiteral
}

/** The resizer's entry: (FbUserSession, settings, UploadFile, String), the one that can skip the encode. */
internal fun isResizerEntry(method: Method) =
    method.definingClass == SPECTRUM_RESIZER && method.implementation != null &&
        method.parameterTypes.map { it.toString() }.let {
            it.size == 4 && it[0] == FB_USER_SESSION && it[2] == UPLOAD_FILE && it[3] == "Ljava/lang/String;"
        } && TRANSCODING_SKIPPED in method.strings()

/** The settings class: the resizer entry's second parameter. */
internal fun settingsClassOf(resizer: Method) = resizer.parameterTypes[1].toString()

/** The builder of [settings]: its shape, and both sides it may pick. */
internal fun isSizeBuilder(method: Method, settings: String): Boolean {
    if (method.returnType != settings || method.implementation == null) return false
    if (AccessFlags.STATIC.isSet(method.accessFlags)) return false
    val types = method.parameterTypes.map { it.toString() }
    if (types.size != 10 || types[0] != FB_USER_SESSION || !types[1].startsWith("L")) return false
    if (types.drop(2) != BUILDER_TAIL) return false
    val literals = method.literals()
    return HD_SIDE in literals && PLAIN_SIDE in literals
}

/** The first register of the builder's mode parameter: this takes one, the session one. */
internal fun Method.modeRegister() = implementation!!.registerCount - 11 + 2

/** Finds the resizer entry, then the one builder of its settings. */
internal fun BytecodePatchContext.findSizeBuilder(): Method {
    val resizers = classDefByStrings(TRANSCODING_SKIPPED, StringComparisonType.EQUALS)
        .filter { it.type == SPECTRUM_RESIZER }
        .flatMap { owner -> owner.methods.filter(::isResizerEntry) }
    val resizer = resizers.singleOrNull()
        ?: refuse("expected one $SPECTRUM_RESIZER entry that can skip the encode, found ${resizers.size}")
    val settings = settingsClassOf(resizer)
    val builders = mutableListOf<Method>()
    classDefForEachReferencing(types = listOf(settings)) { owner: ClassDef ->
        if (owner.type.startsWith(EXTENSION_CLASSES)) return@classDefForEachReferencing
        owner.methods.filterTo(builders) { isSizeBuilder(it, settings) }
    }
    return builders.singleOrNull() ?: refuse("expected one builder of $settings, found ${builders.size}")
}

/** Checks the builder can take the hook at its start: nothing jumps there. */
internal fun Method.checkSizeBuilder() {
    val code = implementation?.instructions?.toList() ?: refuse("$name has no code")
    if (0 in branchTargets(code)) refuse("$definingClass->$name jumps back to its start")
}

/** Asks the extension first, with the mode through the hd flag, and keeps its answer in the flag. */
internal fun MutableMethod.askBeforeSizing() {
    checkSizeBuilder()
    val mode = modeRegister()
    val hd = mode + 4
    addInstructions(
        0,
        """
            invoke-static/range { v$mode .. v$hd }, $PHOTO_HD_CALL
            move-result v$hd
        """,
    )
}

/**
 * Photos you post go up through Facebook's own HD path. See the notes above for where, and the
 * extension's PhotoUpload for when.
 *
 * In Morphe Manager's default selection with the switch off, so nothing changes until it's turned on.
 */
@Suppress("unused")
val uploadPhotosInHdPatch = patch(
    name = "Upload photos in HD",
    description = "Photos you post to your feed go up through Facebook's own HD upload, up to 6144 pixels on the " +
        "long side instead of 2048. Starts off. Turn it on in Hushfacebook settings > Stories.",
) {
    category("Stories")
    dependsOn(settingsPatch)
    compatibleWith(*AppCompatibilities.facebook())

    executeBytecode {
        requireStatusMethod("photoUploadHd")
        val builder = findSizeBuilder()
        mutableClassDefBy(builder.definingClass).findMutableMethodOf(builder).askBeforeSizing()
        enableStatus("photoUploadHd")
    }
}
