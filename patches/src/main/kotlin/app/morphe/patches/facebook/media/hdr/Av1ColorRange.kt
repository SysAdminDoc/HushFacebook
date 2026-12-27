/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 *
 * The decoder setting this hooks and the value that fixes pale AV1 videos follow taqee's pull
 * request 785 and his measurements in issue 784 (#784, #785).
 */
package app.morphe.patches.facebook.media.hdr

import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.facebook.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.facebook.misc.extension.patchLog
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/**
 * The settings object of Facebook's AV1 decoder (dav1d). Its name and its fields' names are kept
 * through Redex: the decoder hands the fields to native code by name.
 */
internal const val AV1_SETTINGS = "Lexoplayer2/av1/src/Dav1dMediaCodecAdapterSetting;"

/**
 * The flag that makes the decoder leave an SDR frame's color range unlabeled, from the server flag
 * dav1d_skip_set_data_space_for_sdr (the name its toLoggable gives it). The decoder passes it to
 * its native render of each frame (`Dav1dDecoder.renderYuvFrameToSurfaceAndReportOutcome`).
 */
internal const val SKIP_DATA_SPACE = "skipSetDataSpaceForSDR"

internal const val OWN_AV1_SKIP = "$EXTENSION_PACKAGE/media/Av1ColorRange;->skip(Z)Z"

/** The one store of [SKIP_DATA_SPACE] on the object being built: where, and the register stored. */
internal class Av1SkipWrite(val init: Method, val index: Int, val register: Int)

/** The register `this` sits in, in [method]'s frame. */
private fun thisRegister(method: Method): Int = method.implementation!!.registerCount - 1 -
    method.parameterTypes.map(CharSequence::toString).sumOf { if (it == "J" || it == "D") 2 else 1 }

/**
 * The [Av1SkipWrite] in [settings]' constructors, or null with why in [why]. A constructor that
 * hands its arguments on to another (Kotlin's defaults constructor) stores nothing itself.
 */
internal fun av1SkipWrite(settings: ClassDef, why: (String) -> Unit): Av1SkipWrite? {
    val writes = settings.methods.filter { it.name == "<init>" }.flatMap { init ->
        init.implementation?.instructions?.toList().orEmpty().withIndex().filter { (_, instruction) ->
            instruction.opcode == Opcode.IPUT_BOOLEAN &&
                ((instruction as ReferenceInstruction).reference as FieldReference).let {
                    it.definingClass == settings.type && it.name == SKIP_DATA_SPACE && it.type == "Z"
                }
        }.map { (index, instruction) -> Triple(init, index, instruction as TwoRegisterInstruction) }
    }
    val (init, index, put) = writes.singleOrNull()
        ?: return null.also { why("expected one constructor write of $SKIP_DATA_SPACE, found ${writes.size}") }
    if (put.registerB != thisRegister(init)) return null.also { why("$SKIP_DATA_SPACE is written on another object than the one built") }
    if (put.registerA > 255) return null.also { why("$SKIP_DATA_SPACE is written from v${put.registerA}, past what a result can go to") }
    return Av1SkipWrite(init, index, put.registerA)
}

/** The write [hookAv1ColorRange] changes, found before anything is changed; null (with a warning) when there's none. */
internal fun av1ColorRangeWrite(patch: String): Av1SkipWrite? {
    fun skip(why: String) = patchLog.warning("$patch: $why. Fix pale AV1 videos does nothing in this build")
    val settings = classDefByOrNull(AV1_SETTINGS) ?: return null.also { skip("this build has no $AV1_SETTINGS") }
    return av1SkipWrite(settings, ::skip)
}

/**
 * Right before the AV1 decoder settings' constructor stores [SKIP_DATA_SPACE], the extension picks
 * the value (#784): false while Fix pale AV1 videos is on, Facebook's own otherwise. At the store's
 * own label, so a branch landing on the store runs the hook as well.
 */
internal fun hookAv1ColorRange(write: Av1SkipWrite) {
    val register = write.register
    mutableClassDefBy(AV1_SETTINGS).findMutableMethodOf(write.init).addInstructionsAtControlFlowLabel(
        write.index,
        """
            invoke-static/range { v$register .. v$register }, $OWN_AV1_SKIP
            move-result v$register
        """,
    )
}
